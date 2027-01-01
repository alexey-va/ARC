package ru.arc.rtp

import org.bukkit.Bukkit
import org.bukkit.World
import org.bukkit.entity.Player
import ru.arc.ARC
import ru.arc.config.ConfigManager
import ru.arc.util.Logging.error
import ru.arc.util.Logging.warn

enum class RtpProvider(val pluginName: String) {
    BETTERRTP("BetterRTP"),
    LEAFRTP("RTP"),
    ;

    companion object {
        fun parse(value: String): RtpProvider? =
            when (value.trim().lowercase()) {
                "betterrtp" -> BETTERRTP
                "leafrtp" -> LEAFRTP
                else -> null
            }
    }
}

sealed interface FirstRtpResult {
    data class Started(
        val provider: RtpProvider,
        val command: String,
    ) : FirstRtpResult

    data class Rejected(val reason: String) : FirstRtpResult
}

internal fun unavailableRtp(diagnostic: String): FirstRtpResult.Rejected {
    warn(diagnostic)
    return FirstRtpResult.Rejected("телепортация временно недоступна")
}

/**
 * Starts the provider-specific RTP command and, when requested, correlates the
 * provider completion event with ARC's respawn update.
 */
object FirstRtpService {
    fun start(
        player: Player,
        world: World,
        setRespawn: Boolean,
        persist: Boolean = false,
    ): FirstRtpResult {
        val config = ConfigManager.of(ARC.instance.dataPath, "modules/misc.yml")
        val configuredProvider = config.string("rtp-respawn.provider", "betterrtp")
        val survivalWorld = config.survivalRtpWorld()
        val provider =
            RtpProvider.parse(configuredProvider)
                ?: return unavailableRtp("Unknown RTP provider '$configuredProvider'")

        return start(
            provider = provider,
            player = player,
            world = world,
            setRespawn = setRespawn,
            persist = persist,
            survivalWorld = survivalWorld,
            isPluginEnabled = Bukkit.getPluginManager()::isPluginEnabled,
            dispatch = { command -> Bukkit.dispatchCommand(Bukkit.getConsoleSender(), command) },
        )
    }

    internal fun start(
        provider: RtpProvider,
        player: Player,
        world: World,
        setRespawn: Boolean,
        persist: Boolean = false,
        survivalWorld: String = SURVIVAL_SELECTOR,
        isPluginEnabled: (String) -> Boolean,
        dispatch: (String) -> Boolean,
    ): FirstRtpResult {
        if (!isPluginEnabled(provider.pluginName)) {
            return unavailableRtp("RTP plugin ${provider.pluginName} is disabled")
        }

        if ((setRespawn || persist) && RtpRespawnTracker.hasPending(player.name)) {
            return FirstRtpResult.Rejected("предыдущий запрос RTP ещё выполняется")
        }

        val command = buildCommand(provider, player, world, survivalWorld)
        if (setRespawn || persist) {
            RtpRespawnTracker.mark(
                playerName = player.name,
                provider = provider,
                setRespawn = setRespawn,
                persistPlayerId = player.uniqueId.takeIf { persist },
                persistWorldName = world.name.takeIf { persist },
            )
        }

        val dispatched =
            runCatching {
                dispatch(command)
            }.getOrElse { failure ->
                error("Failed to dispatch first RTP command for {}", player.name, failure)
                false
            }

        if (!dispatched) {
            if (setRespawn || persist) RtpRespawnTracker.cancel(player.name)
            return unavailableRtp("First RTP command unavailable for $provider in ${world.name}")
        }

        return FirstRtpResult.Started(provider, command)
    }

    internal fun buildCommand(
        provider: RtpProvider,
        player: Player,
        world: World,
        survivalWorld: String = SURVIVAL_SELECTOR,
    ): String =
        when (provider) {
            RtpProvider.BETTERRTP ->
                "betterrtp player ${player.name} ${world.name} NODELAY NOCOOLDOWN IGNORECOOLDOWN"

            RtpProvider.LEAFRTP -> {
                val region = leafRegion(player, world, survivalWorld)
                // LeafRTP 3.2.x exposes named command parameters as name=value.
                buildString {
                    append("rtp player=${player.name}")
                    if (region != null) {
                        append(" region=$region")
                    } else {
                        append(" world=${world.name}")
                    }
                }
            }
        }

    internal fun leafRegion(
        player: Player,
        world: World,
        survivalWorld: String = SURVIVAL_SELECTOR,
    ): String? =
        when (world.name.lowercase()) {
            "mining" -> "mining"
            "vanilla" -> "vanilla"
            survivalWorld ->
                when {
                    player.hasPermission("rtp.regions.vip") -> "vip"
                    player.hasPermission("rtp.regions.newbie") -> "newbie"
                    else -> "survival"
                }
            else -> null
        }
}
