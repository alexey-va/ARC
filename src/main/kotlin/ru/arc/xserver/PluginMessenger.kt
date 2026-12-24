package ru.arc.xserver

import net.kyori.adventure.text.Component
import org.bukkit.Bukkit
import org.bukkit.entity.Player
import org.bukkit.plugin.messaging.PluginMessageListener
import org.bukkit.potion.PotionEffect
import org.bukkit.potion.PotionEffectType.BLINDNESS
import ru.arc.ARC
import ru.arc.config.ConfigManager
import ru.arc.core.Tasks
import ru.arc.rtp.BackendRtpRequest
import ru.arc.rtp.BackendRtpReady
import ru.arc.rtp.FirstRtpCoordinator
import ru.arc.rtp.FirstRtpRouteResult
import ru.arc.rtp.FirstRtpResult
import ru.arc.rtp.SURVIVAL_SELECTOR
import ru.arc.rtp.survivalRtpWorld
import ru.arc.rtp.NetworkRtpMode
import ru.arc.rtp.NetworkRtpRequest
import ru.arc.rtp.PlayerRtpState
import ru.arc.rtp.RegularRtpService
import ru.arc.rtp.RtpPlayerRegistry
import ru.arc.util.Logging.error
import ru.arc.util.Logging.info
import ru.arc.util.Logging.warn
import ru.arc.util.TextUtil
import java.io.ByteArrayOutputStream
import java.io.DataOutputStream
import java.util.Locale

class PluginMessenger(private val fullProfile: Boolean = true) : PluginMessageListener {
    private val launcherPrivateMessages = if (fullProfile) LauncherPrivateMessageChannel(ARC.instance) { ARC.serverName } else null

    init {
        Bukkit.getServer().messenger.registerOutgoingPluginChannel(ARC.instance, "BungeeCord")
        if (fullProfile) {
            Bukkit.getServer().messenger.registerOutgoingPluginChannel(
                ARC.instance,
                BackendRtpRequest.CHANNEL,
            )
            Bukkit.getServer().messenger.registerOutgoingPluginChannel(
                ARC.instance,
                BackendRtpReady.CHANNEL,
            )
            Bukkit.getServer().messenger.registerIncomingPluginChannel(
                ARC.instance,
                NetworkRtpRequest.CHANNEL,
                this,
            )
        }
    }

    override fun onPluginMessageReceived(
        channel: String,
        player: Player,
        bytes: ByteArray,
    ) {
        if (channel != NetworkRtpRequest.CHANNEL) return
        val request =
            runCatching { NetworkRtpRequest.decode(bytes) }
                .getOrElse { failure ->
                    warn("Rejected malformed network RTP request for {}: {}", player.name, failure.message)
                    return
                }

        if (request.playerId != player.uniqueId) {
            warn(
                "Rejected network RTP request {}: carrier {} does not match requested player {}",
                request.requestId,
                player.uniqueId,
                request.playerId,
            )
            return
        }
        val currentServer = ARC.serverName?.trim()?.lowercase(Locale.ROOT)
        if (currentServer != request.targetServer) {
            warn(
                "Rejected network RTP request {} for server {} on {}",
                request.requestId,
                request.targetServer,
                currentServer,
            )
            return
        }

        val run = Runnable { handleNetworkRtp(player, request) }
        if (Bukkit.isPrimaryThread()) run.run() else Tasks.scheduler.runSync(run)
    }

    private fun handleNetworkRtp(
        player: Player,
        request: NetworkRtpRequest,
    ) {
        if (!player.isOnline) return
        val config = ConfigManager.of(ARC.instance.dataPath, "modules/misc.yml")
        val allowedWorlds =
            config
                .stringList("rtp-respawn.allowed-worlds", listOf("survival", "mining", "vanilla"))
                .map { it.trim().lowercase(Locale.ROOT) }
                .toSet()
        val worldName = resolveNetworkRtpWorld(request.worldName, player.world.name, config.survivalRtpWorld(), allowedWorlds)
        if (worldName !in allowedWorlds) {
            player.sendMessage(TextUtil.mm("<red>Для этого мира RTP недоступен."))
            warn("Rejected network RTP request {} for disallowed world {}", request.requestId, worldName)
            return
        }
        val world = Bukkit.getWorld(worldName)
        if (world == null) {
            player.sendMessage(TextUtil.mm("<red>Мир временно недоступен. Попробуйте позже."))
            warn("Rejected network RTP request {} because world {} is not loaded", request.requestId, worldName)
            return
        }

        if (request.mode.serverTransfer) {
            applyNetworkTransferBlindness(
                player = player,
                enabled = config.bool("portal.blindness", true),
                durationTicks = config.integer("portal.blindness-duration", 40),
            )
        }

        val state = RtpPlayerRegistry.state(player.uniqueId, world.name)
        if (state == null) {
            player.sendMessage(TextUtil.mm("<yellow>Состояние RTP ещё загружается или сохраняется. Повторите через несколько секунд."))
            warn("Rejected network RTP request {} while player state is unavailable", request.requestId)
            return
        }
        val dispatch =
            selectNetworkRtpDispatch(
                request.mode,
                state,
            )
        when (dispatch) {
            NetworkRtpDispatch.FIRST_ENTRY -> handleFirstEntryRtp(player, request, world, worldName)
            NetworkRtpDispatch.REGULAR -> handleRegularRtp(player, request, world, worldName)
        }
    }

    private fun handleFirstEntryRtp(
        player: Player,
        request: NetworkRtpRequest,
        world: org.bukkit.World,
        worldName: String,
    ) {
        val result = FirstRtpCoordinator.route(player, world)
        when (result) {
            FirstRtpRouteResult.ReturnedToWorld -> {
                info(
                    "Network first-entry request {} returned {} to {} without RTP",
                    request.requestId,
                    player.name,
                    worldName,
                )
            }

            is FirstRtpRouteResult.Started ->
                info(
                    "Network RTP request {} started for {} in {} through {}",
                    request.requestId,
                    player.name,
                    worldName,
                    result.result.provider,
                )

            is FirstRtpRouteResult.Rejected -> {
                warn(
                    "Network RTP request {} rejected for {}: {}",
                    request.requestId,
                    player.name,
                    result.reason,
                )
            }
        }
        firstEntryPlayerMessage(result)?.let { player.sendMessage(it) }
    }

    private fun handleRegularRtp(
        player: Player,
        request: NetworkRtpRequest,
        world: org.bukkit.World,
        worldName: String,
    ) {
        fun reportFailure(reason: String) {
            player.sendMessage(TextUtil.mm("<red>Не удалось запустить RTP: <white>$reason"))
            warn(
                "Regular network RTP request {} rejected for {}: {}",
                request.requestId,
                player.name,
                reason,
            )
        }
        when (val result = RegularRtpService.start(player, world, request.mode.serverTransfer, ::reportFailure)) {
            is FirstRtpResult.Started ->
                info(
                    "Regular network RTP request {} submitted for {} in {} through {}",
                    request.requestId,
                    player.name,
                    worldName,
                    result.provider,
                )

            is FirstRtpResult.Rejected -> reportFailure(result.reason)
        }
    }

    fun shutdown() {
        launcherPrivateMessages?.close()
        if (fullProfile) {
            Bukkit.getServer().messenger.unregisterIncomingPluginChannel(
                ARC.instance,
                NetworkRtpRequest.CHANNEL,
                this,
            )
            Bukkit.getServer().messenger.unregisterOutgoingPluginChannel(
                ARC.instance,
                BackendRtpRequest.CHANNEL,
            )
            Bukkit.getServer().messenger.unregisterOutgoingPluginChannel(
                ARC.instance,
                BackendRtpReady.CHANNEL,
            )
        }
        Bukkit.getServer().messenger.unregisterOutgoingPluginChannel(ARC.instance, "BungeeCord")
    }

    fun sendBackendRtpRequest(
        player: Player,
        request: BackendRtpRequest,
    ) {
        player.sendPluginMessage(
            ARC.instance,
            BackendRtpRequest.CHANNEL,
            request.encode(),
        )
    }

    fun sendBackendRtpReady(player: Player) {
        player.sendPluginMessage(
            ARC.instance,
            BackendRtpReady.CHANNEL,
            BackendRtpReady(player.uniqueId).encode(),
        )
    }

    fun sendBungeeCord(player: Player, bytes: ByteArray) {
        player.sendPluginMessage(ARC.instance, "BungeeCord", bytes)
    }

    /** Returns whether this backend accepted the request for local plugin-message delivery. */
    fun sendPlayerToServer(player: Player, server: String): Boolean {
        val bytes = ByteArrayOutputStream()
        val out = DataOutputStream(bytes)
        try {
            out.writeUTF("Connect")
            out.writeUTF(server)
        } catch (e: Exception) {
            error("Error in sendPlayerToServer", e)
            return false
        }
        return runCatching {
            sendBungeeCord(player, bytes.toByteArray())
            true
        }.onFailure { error("Error in sendPlayerToServer", it) }.getOrDefault(false)
    }
}

internal fun resolveNetworkRtpWorld(
    requestedWorld: String,
    playerWorld: String,
    survivalWorld: String = SURVIVAL_SELECTOR,
    allowedWorlds: Set<String> = emptySet(),
): String =
    when (requestedWorld) {
        NetworkRtpRequest.CURRENT_WORLD -> allowedWorlds.singleOrNull() ?: playerWorld.trim().lowercase(Locale.ROOT)
        SURVIVAL_SELECTOR -> survivalWorld
        else -> requestedWorld
    }

internal enum class NetworkRtpDispatch {
    FIRST_ENTRY,
    REGULAR,
}

/** Public RTP starts the tracked first flow once per world, then stays regular. */
internal fun selectNetworkRtpDispatch(
    mode: NetworkRtpMode,
    state: PlayerRtpState,
): NetworkRtpDispatch =
    if (mode.onlyIfFirst || !state.hasTeleportedToWorld) {
        NetworkRtpDispatch.FIRST_ENTRY
    } else {
        NetworkRtpDispatch.REGULAR
    }

internal fun firstEntryPlayerMessage(result: FirstRtpRouteResult): Component? =
    when (result) {
        FirstRtpRouteResult.ReturnedToWorld,
        is FirstRtpRouteResult.Started,
        -> null

        is FirstRtpRouteResult.Rejected ->
            TextUtil.mm("<red>Не удалось запустить RTP: <white>${result.reason}")
    }

internal fun applyNetworkTransferBlindness(
    player: Player,
    enabled: Boolean,
    durationTicks: Int,
): Boolean {
    if (!enabled || durationTicks <= 0) return false
    return player.addPotionEffect(
        PotionEffect(BLINDNESS, durationTicks, 0, false, false, false),
    )
}
