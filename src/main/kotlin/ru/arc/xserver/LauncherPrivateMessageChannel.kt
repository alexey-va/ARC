package ru.arc.xserver

import com.Zrips.CMI.CMI
import net.kyori.adventure.text.Component
import org.bukkit.entity.Player
import org.bukkit.plugin.Plugin
import org.bukkit.plugin.messaging.PluginMessageListener
import ru.arc.network.NetworkPlayerName
import ru.arc.network.NetworkPlayerNamePolicy
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.IOException
import java.util.UUID

/**
 * Velocity owns the channel and sends requests over the recipient's current backend connection.
 * Paper dispatches play payloads on the primary thread. The receipt acknowledges local submission
 * to the player audience, which remains subject to the server's outbound chat filters.
 */
internal class LauncherPrivateMessageChannel(
    private val plugin: Plugin,
    private val backendName: () -> String?,
) : PluginMessageListener, AutoCloseable {
    private val server = plugin.server
    private val messenger = server.messenger
    private val recent = mutableMapOf<Long, Receipt>()
    private var closed = false

    init {
        messenger.registerOutgoingPluginChannel(plugin, CHANNEL)
        messenger.registerIncomingPluginChannel(plugin, CHANNEL, this)
    }

    override fun onPluginMessageReceived(channel: String, player: Player, message: ByteArray) {
        if (channel != CHANNEL || !server.isPrimaryThread || closed || !plugin.isEnabled) return
        val now = System.currentTimeMillis()
        val request = LauncherPrivateMessageRequest.decode(message, now) ?: return
        if (player.uniqueId != request.recipientId || !player.isOnline || server.getPlayer(request.recipientId) !== player) return
        if (CHANNEL !in player.listeningPluginChannels) return

        val accepted = backendName() in CLASSIC_BACKENDS && acceptOnce(player, request, now)
        try {
            player.sendPluginMessage(plugin, CHANNEL, request.acknowledgement(accepted))
        } catch (failure: RuntimeException) {
            reportFailure("receipt", request.id, failure)
        }
    }

    private fun acceptOnce(player: Player, request: LauncherPrivateMessageRequest, now: Long): Boolean {
        recent.entries.removeIf { it.value.expiresAt <= now }
        recent[request.id]?.let { return it.recipientId == request.recipientId && it.accepted }
        if (recent.size >= MAX_RECENT_REQUESTS) return false

        val accepted = try {
            submit(player, request)
        } catch (failure: RuntimeException) {
            reportFailure("submission", request.id, failure)
            false
        } catch (failure: LinkageError) {
            reportFailure("submission", request.id, failure)
            false
        }
        recent[request.id] = Receipt(request.recipientId, request.expiresAt, accepted)
        return accepted
    }

    private fun submit(player: Player, request: LauncherPrivateMessageRequest): Boolean {
        val cmi = server.pluginManager.getPlugin("CMI")?.takeIf(Plugin::isEnabled) ?: return false
        if (!CmiLauncherPrivateMessagePolicy.permits(cmi, request.recipientId, request.senderId)) return false
        player.sendMessage(Component.text("ЛС из лаунчера · ${request.senderName}: ${request.content}"))
        return true
    }

    private fun reportFailure(stage: String, id: Long, failure: Throwable) {
        plugin.logger.warning("Launcher PM $stage failed for request $id (${failure.javaClass.simpleName})")
    }

    override fun close() {
        if (closed) return
        closed = true
        recent.clear()
        messenger.unregisterIncomingPluginChannel(plugin, CHANNEL, this)
        messenger.unregisterOutgoingPluginChannel(plugin, CHANNEL)
    }

    private data class Receipt(val recipientId: UUID, val expiresAt: Long, val accepted: Boolean)

    companion object {
        const val CHANNEL = "arc:launcher_pm"
        private val CLASSIC_BACKENDS = setOf("spawn", "survival", "parkour")
        private const val MAX_RECENT_REQUESTS = 2_048
    }
}

internal object CmiLauncherPrivateMessagePolicy {
    fun permits(provider: Plugin, recipientId: UUID, senderId: UUID): Boolean {
        val cmi = provider as? CMI ?: return false
        if (!cmi.isFullyLoaded) return false
        // Read the live manager's user map without invoking the offline user lookup path.
        val user = cmi.playerManager?.allUsers?.get(recipientId) ?: return false
        return !user.isVanished && !user.isSilenceMode && user.isAcceptingPM && !user.isIgnoring(senderId)
    }
}

internal class LauncherPrivateMessageRequest private constructor(
    val id: Long,
    val expiresAt: Long,
    val senderId: UUID,
    val senderName: NetworkPlayerName,
    val recipientId: UUID,
    val content: String,
) {
    fun acknowledgement(accepted: Boolean): ByteArray = ByteArrayOutputStream(27).also { bytes ->
        DataOutputStream(bytes).use { output ->
            output.writeByte(VERSION)
            output.writeByte(ACKNOWLEDGEMENT)
            output.writeLong(id)
            output.writeLong(recipientId.mostSignificantBits)
            output.writeLong(recipientId.leastSignificantBits)
            output.writeByte(if (accepted) 1 else 0)
        }
    }.toByteArray()

    companion object {
        private const val VERSION = 1
        private const val REQUEST = 1
        private const val ACKNOWLEDGEMENT = 2
        private const val MAX_REQUEST_BYTES = 1_024
        private const val MAX_CONTENT_LENGTH = 300
        private const val MAX_SAFE_REQUEST_ID = 9_007_199_254_740_991L
        private const val MAX_FUTURE_EXPIRY_MILLIS = 55_000L
        private val NIL_UUID = UUID(0, 0)
        private val SENDER_NAME_POLICY = NetworkPlayerNamePolicy(bedrockPrefixes = emptySet())

        fun decode(message: ByteArray, now: Long): LauncherPrivateMessageRequest? {
            if (message.size > MAX_REQUEST_BYTES) return null
            return try {
                DataInputStream(ByteArrayInputStream(message)).use { input ->
                    if (input.readUnsignedByte() != VERSION || input.readUnsignedByte() != REQUEST) return null
                    val id = input.readLong()
                    val expiresAt = input.readLong()
                    if (id !in 1..MAX_SAFE_REQUEST_ID || expiresAt <= now || expiresAt - now > MAX_FUTURE_EXPIRY_MILLIS) return null

                    val senderId = UUID(input.readLong(), input.readLong())
                    val senderName = NetworkPlayerName.parseOrNull(input.readUTF(), SENDER_NAME_POLICY) ?: return null
                    if (senderName.value.length < 3) return null
                    val recipientId = UUID(input.readLong(), input.readLong())
                    if (senderId == NIL_UUID || recipientId == NIL_UUID || senderId == recipientId) return null

                    val content = input.readUTF()
                    if (input.available() != 0 || !validContent(content)) return null
                    LauncherPrivateMessageRequest(id, expiresAt, senderId, senderName, recipientId, content)
                }
            } catch (_: IOException) {
                null
            }
        }

        private fun validContent(content: String): Boolean =
            content.length in 1..MAX_CONTENT_LENGTH && content.isNotBlank() &&
                content.codePoints().noneMatch { codePoint ->
                    Character.isISOControl(codePoint) || codePoint == 0x2028 || codePoint == 0x2029 ||
                        codePoint in 0xD800..0xDFFF
                }
    }
}
