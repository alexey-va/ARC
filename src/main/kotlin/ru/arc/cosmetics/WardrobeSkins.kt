package ru.arc.cosmetics

import org.bukkit.entity.Player
import org.bukkit.plugin.Plugin
import org.bukkit.plugin.messaging.PluginMessageListener
import ru.arc.core.LifecycleTaskScope
import java.io.ByteArrayOutputStream
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.IOException
import java.util.Base64
import java.util.UUID
import java.util.concurrent.CompletableFuture

internal data class SkinPreset(val id: String, val name: String, val texture: String)
internal sealed interface SkinChoice {
    data class Preset(val id: String) : SkinChoice
    data class Nickname(val name: String) : SkinChoice
    data class Upload(val url: String) : SkinChoice
    data object Clear : SkinChoice
}

internal enum class SkinResult {
    APPLIED, CLEARED, DENIED, INVALID_NAME, INVALID_URL, NOT_FOUND, COOLDOWN, UNAVAILABLE, TIMEOUT, SAVED, CONFLICT
}

internal interface WardrobeSkins : AutoCloseable {
    fun allowed(player: Player): Boolean
    fun canUpload(player: Player): Boolean
    fun canClear(player: Player): Boolean
    fun presets(): List<SkinPreset>
    fun apply(player: Player, choice: SkinChoice): CompletableFuture<SkinResult>
    override fun close() = Unit

    object Unavailable : WardrobeSkins {
        override fun allowed(player: Player) = false
        override fun canUpload(player: Player) = false
        override fun canClear(player: Player) = false
        override fun presets() = emptyList<SkinPreset>()
        override fun apply(player: Player, choice: SkinChoice) = CompletableFuture.completedFuture(SkinResult.UNAVAILABLE)
    }
}

/** Paper owns the dialog and its nonce. Only the current Velocity connection can change a skin. */
internal class WardrobeSkinChannel(private val plugin: Plugin) : WardrobeSkins, PluginMessageListener {
    private val messenger = plugin.server.messenger
    private val tasks = LifecycleTaskScope()
    private val pending = mutableMapOf<UUID, Pending>()
    private var closed = false
    private class Pending(val player: Player, val id: UUID, val result: CompletableFuture<SkinResult>)

    init {
        messenger.registerOutgoingPluginChannel(plugin, CHANNEL)
        messenger.registerIncomingPluginChannel(plugin, CHANNEL, this)
    }

    override fun allowed(player: Player) = !closed && player.hasPermission("skinsrestorer.command") &&
        player.hasPermission("skinsrestorer.command.gui") && player.hasPermission("skinsrestorer.command.set")

    override fun canUpload(player: Player) = allowed(player) && player.hasPermission("skinsrestorer.command.set.url")
    override fun canClear(player: Player) = allowed(player) && player.hasPermission("skinsrestorer.command.clear")
    override fun presets() = wardrobePresets

    override fun apply(player: Player, choice: SkinChoice): CompletableFuture<SkinResult> {
        fun done(result: SkinResult) = CompletableFuture.completedFuture(result)
        if (!allowed(player) || choice is SkinChoice.Upload && !canUpload(player) ||
            choice == SkinChoice.Clear && !canClear(player)) return done(SkinResult.DENIED)
        if (!player.isOnline || CHANNEL !in player.listeningPluginChannels) return done(SkinResult.UNAVAILABLE)
        val uuid = player.uniqueId
        pending[uuid]?.let { previous ->
            if (previous.player === player) return done(SkinResult.COOLDOWN)
            pending.remove(uuid)
            previous.result.complete(SkinResult.UNAVAILABLE)
        }
        val request = Pending(player, UUID.randomUUID(), CompletableFuture())
        val bytes = encodeSkinChoice(request.id, choice) ?: return done(when (choice) {
            is SkinChoice.Nickname -> SkinResult.INVALID_NAME
            is SkinChoice.Upload -> SkinResult.INVALID_URL
            else -> SkinResult.NOT_FOUND
        })
        pending[uuid] = request
        val timeout = tasks.runLater(20L * 65) {
            if (pending.remove(uuid, request)) request.result.complete(SkinResult.TIMEOUT)
        }
        request.result.whenComplete { _, _ -> timeout?.cancel() }
        try {
            player.sendPluginMessage(plugin, CHANNEL, bytes)
        } catch (_: RuntimeException) {
            pending.remove(uuid, request)
            request.result.complete(SkinResult.UNAVAILABLE)
        }
        return request.result
    }

    override fun onPluginMessageReceived(channel: String, player: Player, message: ByteArray) {
        if (channel != CHANNEL || closed || message.size !in 19..48) return
        val request = pending[player.uniqueId] ?: return
        if (request.player !== player || !player.isOnline) return
        val input = DataInputStream(message.inputStream())
        val result = try {
            if (UUID(input.readLong(), input.readLong()) != request.id) return
            val code = input.readUTF()
            if (input.available() != 0) return
            SkinResult.entries.firstOrNull { it.name == code } ?: return
        } catch (_: IOException) { return }
        pending.remove(player.uniqueId)
        request.result.complete(result)
    }

    override fun close() {
        closed = true
        messenger.unregisterIncomingPluginChannel(plugin, CHANNEL, this)
        messenger.unregisterOutgoingPluginChannel(plugin, CHANNEL)
        tasks.close()
        pending.values.toList().forEach { it.result.complete(SkinResult.UNAVAILABLE) }
        pending.clear()
    }

    private companion object {
        const val CHANNEL = "arc:wardrobe_skin_v1"
    }
}

internal fun encodeSkinChoice(id: UUID, choice: SkinChoice): ByteArray? {
    val (action, value) = when (choice) {
        is SkinChoice.Preset -> "PRESET" to (choice.id.takeIf { key -> wardrobePresets.any { it.id == key } } ?: return null)
        is SkinChoice.Nickname -> "NICKNAME" to (choice.name.trim().takeIf { it.matches(Regex("[A-Za-z0-9_]{3,16}")) } ?: return null)
        is SkinChoice.Upload -> "UPLOAD" to (choice.url.trim().takeIf { it.length <= 512 && it.startsWith("https://") } ?: return null)
        SkinChoice.Clear -> "CLEAR" to ""
    }
    val buffer = ByteArrayOutputStream()
    DataOutputStream(buffer).use {
        it.writeLong(id.mostSignificantBits)
        it.writeLong(id.leastSignificantBits)
        it.writeUTF(action)
        it.writeUTF(value)
    }
    return buffer.toByteArray()
}

// Head previews use just the public texture hashes from SkinsRestorer recommendations.
// The signed property for the actual skin is resolved by ID on the proxy.
private fun preset(id: String, name: String, hash: String): SkinPreset {
    val property = """{"textures":{"SKIN":{"url":"https://textures.minecraft.net/texture/$hash"}}}"""
    return SkinPreset(id, name, Base64.getEncoder().encodeToString(property.toByteArray()))
}

internal val wardrobePresets = listOf(
    preset("knight", "Рыцарь", "4aaee68d3b498eb753f753458124958f17a897703a23d87eba3d3471a5854544"),
    preset("pirate", "Пират", "a84854802dd073632921e8f5732527186a8ac88ae93e646c9e31dce19376a9ca"),
    preset("boy-viking", "Викинг", "e70cf084a040c82859f5e9dfa5f91ff41721196a846f9a4205bfae49518ba962"),
    preset("girl-wizzard", "Волшебница", "68cba595a57d795d3d0338d9f924d0bb8f523904b6d68a38401835389c3e0122"),
    preset("investigator", "Сыщик", "d860b42fa018921ee17ef4c413970ea42d76258046ebe31592c5cab85600e196"),
    preset("space-suit", "Космонавт", "f7f9315248aeb6f0ae9c5028e3bb7fc47db6692edf9f5949fd82a7076f701af9"),
    preset("fox", "Лиса", "c823bceddc2ad07ccbe585ac68a06d8834086869f261d3becb08884633a51f53"),
    preset("panda", "Панда", "33fcffc6da075e8e5d003b483c05886694510e3ae54593dd0670175205a5519b"),
    preset("capybara", "Капибара", "4558a173087511a4a48853de71373ea8f502b04ecc776d4413a45393a0ea995c"),
    preset("frog", "Лягушка", "e0d3fc0838a1009d3c56fd33fddeefabfb1f3ffe2679cff0760b41220f734fc6"),
    preset("pinguin", "Пингвин", "39c88e18ebc1a9da89e148823a8ebbf01e1fc6a9df6534425a2bda3dccf325cf"),
    preset("polar-bear", "Белый медведь", "1e98779e8151814f3c816b7a9712eca996d32427320a19ac80d4a96d59f3e5d4"),
)
