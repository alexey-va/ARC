package ru.arc.rtp

import org.bukkit.Bukkit
import org.bukkit.World
import org.bukkit.entity.Player
import ru.arc.ARC
import ru.arc.config.ConfigManager
import ru.arc.util.Logging.warn

/** Starts a normal player RTP while preserving provider cooldowns and checks. */
object RegularRtpService {
    fun start(
        player: Player,
        world: World,
        serverTransfer: Boolean,
        onFailure: (String) -> Unit,
    ): FirstRtpResult {
        val config = ConfigManager.of(ARC.instance.dataPath, "modules/misc.yml")
        val configuredProvider = config.string("rtp-respawn.provider", "betterrtp")
        val worlds = config.rtpWorldBinding()
        val provider =
            RtpProvider.parse(configuredProvider)
                ?: return unavailableRtp("Unknown RTP provider '$configuredProvider'")
        if (!Bukkit.getPluginManager().isPluginEnabled(provider.pluginName)) {
            return unavailableRtp("RTP plugin ${provider.pluginName} is disabled")
        }
        return start(
            provider, player, world, serverTransfer,
            worlds = worlds,
            destinationAllowed = {
                Bukkit.getPluginManager().isPluginEnabled("LuckPerms") &&
                    apiAvailable("net.luckperms.api.LuckPerms") &&
                    DestinationRtpPermission.canUse(player, world)
            },
            startLeafTransfer = {
                if (apiAvailable("io.github.dailystruggle.rtp.api.RTPAPI")) {
                    LeafRtpTransfer.start(player, world, worlds.survivalWorld, onFailure)
                } else {
                    FirstRtpResult.Rejected("телепортация временно недоступна")
                }
            },
            dispatch = player::performCommand,
        )
    }

    internal fun start(
        provider: RtpProvider,
        player: Player,
        world: World,
        serverTransfer: Boolean,
        worlds: RtpWorldBinding = RtpWorldBinding(),
        destinationAllowed: () -> Boolean,
        startLeafTransfer: () -> FirstRtpResult,
        dispatch: (String) -> Boolean,
    ): FirstRtpResult {
        if (provider == RtpProvider.LEAFRTP && !player.hasPermission("rtp.use")) {
            // Paper hides /rtp in the End and Nether, even after ARC has resolved a valid destination.
            // A denial inside an open world still applies to direct requests there.
            val transfer = serverTransfer || !worlds.allows(player.world.name)
            if (!transfer || !worlds.allows(world.name) || !destinationAllowed()) {
                return FirstRtpResult.Rejected("нет доступа к выбранному направлению")
            }
            return startLeafTransfer()
        }
        val command = buildCommand(provider, player, world, worlds.survivalWorld)
        val dispatched = try {
            dispatch(command)
        } catch (failure: org.bukkit.command.CommandException) {
            warn("RTP command failed in {} through {}: {}", world.name, provider, failure.message)
            return FirstRtpResult.Rejected("телепортация временно недоступна")
        }
        if (!dispatched) return unavailableRtp("RTP command unavailable for $provider in ${world.name}")
        return FirstRtpResult.Started(provider, command)
    }

    internal fun buildCommand(
        provider: RtpProvider,
        player: Player,
        world: World,
        survivalWorld: String = SURVIVAL_SELECTOR,
    ): String =
        when (provider) {
            RtpProvider.BETTERRTP -> "betterrtp world ${world.name}"
            RtpProvider.LEAFRTP ->
                FirstRtpService.leafRegion(player, world, survivalWorld)
                    ?.let { "rtp region=$it" }
                    ?: "rtp world=${world.name}"
        }

    private fun apiAvailable(name: String): Boolean =
        try {
            Class.forName(name, false, javaClass.classLoader)
            true
        } catch (_: ClassNotFoundException) {
            false
        } catch (_: LinkageError) {
            false
        }
}
