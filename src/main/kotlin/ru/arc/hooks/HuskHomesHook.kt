package ru.arc.hooks

import net.kyori.adventure.text.Component
import net.kyori.adventure.text.format.NamedTextColor
import net.william278.huskhomes.api.HuskHomesAPI
import net.william278.huskhomes.position.Home
import net.william278.huskhomes.position.Position
import net.william278.huskhomes.event.HomeCreateEvent
import net.william278.huskhomes.event.HomeEditEvent
import net.william278.huskhomes.event.RandomTeleportEvent
import net.william278.huskhomes.event.TeleportBackEvent
import net.william278.huskhomes.event.TeleportEvent
import net.william278.huskhomes.event.TeleportWarmupEvent
import net.william278.huskhomes.teleport.Teleport
import net.william278.huskhomes.teleport.TimedTeleport
import net.william278.huskhomes.user.BukkitUser
import net.william278.huskhomes.user.OnlineUser
import org.bukkit.Bukkit
import org.bukkit.Location
import org.bukkit.OfflinePlayer
import org.bukkit.entity.Player
import org.bukkit.event.Cancellable
import org.bukkit.event.EventHandler
import org.bukkit.event.EventPriority
import org.bukkit.event.Listener
import org.bukkit.event.player.PlayerQuitEvent
import org.bukkit.event.player.PlayerTeleportEvent
import ru.arc.Portal
import ru.arc.PortalData
import ru.arc.PortalData.ActionType.HUSK
import ru.arc.common.ServerLocation
import ru.arc.core.LifecycleTaskScope
import ru.arc.core.ScheduledTask
import ru.arc.core.TaskScheduler
import ru.arc.core.Tasks
import ru.arc.core.whenCompleteSync
import ru.arc.hooks.lands.LandOwnership
import ru.arc.onboarding.OnboardingService
import ru.arc.util.Logging.error
import ru.arc.util.Logging.info
import ru.arc.util.Logging.warn
import kotlin.math.abs
import java.util.Locale
import java.util.concurrent.CompletableFuture
import java.util.concurrent.TimeUnit
import java.util.UUID

class HuskHomesHook internal constructor(
    private val homeConfirmations: HuskHomeCreationConfirmation = HuskHomeCreationConfirmation(),
    private val portalLauncher: (UUID, HuskTeleport) -> Unit,
) : Listener, AutoCloseable {

    private val localTeleports = HuskHomesLocalTeleportObserver()

    constructor() : this(
        portalLauncher = { playerId, teleport -> Portal(playerId, PortalData(HUSK, teleport, null, null)) },
    )

    @EventHandler
    fun husk(event: TeleportWarmupEvent) {
        intercept(event, event.timedTeleport)
    }

    @EventHandler
    fun husk(event: TeleportEvent) {
        intercept(event, event.teleport)
    }

    @EventHandler
    fun husk(event: TeleportBackEvent) {
        intercept(event, event.teleport)
    }

    @EventHandler
    fun husk(event: RandomTeleportEvent) {
        intercept(event, event.teleport)
    }

    private fun intercept(event: Cancellable, teleport: Teleport) {
        if (teleport is ObservedHuskTeleport) {
            localTeleports.nativeEvent(event, teleport)
            return
        }
        val timedTeleport = teleport as? TimedTeleport ?: return
        val teleporter = timedTeleport.teleporter as? BukkitUser ?: return
        if (teleporter.player.hasPermission(PORTAL_BYPASS_PERMISSION)) return

        event.isCancelled = true
        portalLauncher(teleporter.uuid, HuskTeleport(timedTeleport, teleporter.position))
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = false)
    fun observeTeleport(event: PlayerTeleportEvent) = localTeleports.bukkitEvent(event)

    @EventHandler
    fun quit(event: PlayerQuitEvent) {
        localTeleports.quit(event.player)
        homeConfirmations.forget(event.player.uniqueId)
    }

    override fun close() {
        homeConfirmations.close()
        localTeleports.close()
    }

    // Both command events run before persistence. The bed API below uses the same destination check.
    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    fun protectHomeCreate(event: HomeCreateEvent) {
        val denial = homeDenial(event.owner.uuid, event.position) ?: return
        event.isCancelled = true
        event.creator.audience.sendMessage(denial)
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    fun protectHomeEdit(event: HomeEditEvent) {
        val home = event.home
        if (HomePositionSnapshot.from(home) == HomePositionSnapshot.from(event.originalHome)) return
        val denial = homeDenial(home.owner.uuid, home) ?: return
        event.isCancelled = true
        event.editor.audience.sendMessage(denial)
    }

    private fun homeDenial(ownerId: UUID, position: Position): Component? {
        if (!HomePlacementPolicy.canPlace(position.server)) return HomePlacementPolicy.denied
        val plugin = Bukkit.getPluginManager().getPlugin("Lands") ?: return null
        val lands = HookRegistry.landsHook ?: return CHECK_FAILED
        if (!plugin.isEnabled) return CHECK_FAILED
        return runCatching {
            val api = HuskHomesAPI.getInstance()
            if (position.server != api.server) return CHECK_FAILED
            val location = api.getLocation(position) ?: return CHECK_FAILED
            if (location.world == null) return CHECK_FAILED
            if (lands.canSetHome(ownerId, location)) null else HOME_DENIED
        }.onFailure { failure ->
            error("Could not check Lands for HuskHomes home of {}", ownerId, failure)
        }.getOrElse { CHECK_FAILED }
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    fun homeCreate(event: HomeCreateEvent) {
        confirmHome(event.owner.uuid, event.name, HomePositionSnapshot.from(event.position))
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    fun homeEdit(event: HomeEditEvent) {
        val home = event.home
        val expected = HomePositionSnapshot.from(home)
        if (expected.matches(event.originalHome) || (event.editor as? OnlineUser)?.uuid != home.owner.uuid) return
        confirmHome(home.owner.uuid, home.name, expected, relocatedHomeId = home.uuid)
    }

    private fun confirmHome(ownerId: UUID, homeName: String, expected: HomePositionSnapshot, relocatedHomeId: UUID? = null) {
        val questRun = OnboardingService.currentRunId(ownerId)
        if (relocatedHomeId != null && questRun == null) return
        val setRespawn = relocatedHomeId == null && homeName.endsWith("home")

        // HuskHomes 4.9.10 starts its async save after this event; one next-tick read can precede it.
        homeConfirmations.observe(ownerId, homeName, expected, questRun) { player, home ->
            if (relocatedHomeId != null && home.uuid != relocatedHomeId) return@observe
            val world = Bukkit.getWorld(home.world.name) ?: return@observe
            val location = Location(world, home.x, home.y, home.z, home.yaw, home.pitch)
            if (setRespawn) {
                info("Setting respawn location for {} {}", player.name, location)
                player.setRespawnLocation(location, true)
            }
            val ownership = questRun?.let {
                runCatching {
                    HookRegistry.landsHook?.chunkOwnership(ownerId, world, location.blockX shr 4, location.blockZ shr 4)
                }
                    .onFailure { hookFailure ->
                        error("Could not verify Lands ownership for HuskHomes home of {}", player.name, hookFailure)
                    }.getOrNull()
            }
            // Keep the normal home outcome, but withhold quest progress on foreign or unresolved land.
            OnboardingService.recordHomeSaved(
                player, home.world.name, location.blockX, location.blockZ,
                verifiedFoothold = ownership == LandOwnership.OWNED,
                expectedRunId = questRun.takeIf { ownership == LandOwnership.OWNED || ownership == LandOwnership.UNCLAIMED },
                created = relocatedHomeId == null,
            )
        }
    }

    fun teleport(teleport: HuskTeleport, player: Player) {
        val api = HuskHomesAPI.getInstance()
        val onlineUser = api.adaptUser(player)
        val original = teleport.teleport
        val lastPosition =
            if ((original.teleporter as? OnlineUser)?.uuid == player.uniqueId) {
                teleport.departure
            } else {
                onlineUser.position
            }

        val replay = api.teleportBuilder(onlineUser)
            .target(original.target)
            .type(original.type)
            .actions(*original.actions.toTypedArray())
            .updateLastPosition(false)
            .toTeleport()

        val observed = localTeleports.prepare(replay, player) {
            if (original.isUpdateLastPosition && replay.plugin.settings.general.backCommand.canReturnToWorld(lastPosition.world)) {
                api.setUserLastPosition(onlineUser, lastPosition)
            }
        }
        if (observed != null) {
            observed.execute()
            return
        }

        // Username targets and cross-server routing retain HuskHomes' native lifecycle.
        replay.execute()

        if (original.isUpdateLastPosition) {
            api.setUserLastPosition(onlineUser, lastPosition)
        }
    }

    /** ARC turns timed teleports into walk-in portals. Both routes use native HuskHomes server transfers. */
    @JvmOverloads
    fun teleport(player: Player, destination: ServerLocation, viaPortal: Boolean = true): Boolean =
        HuskHomesTeleporter.teleport(player, destination, viaPortal)

    fun hasHome(player: Player): CompletableFuture<Boolean> {
        val user = HuskHomesAPI.getInstance().adaptUser(player)
        return HuskHomesAPI.getInstance().getUserHomes(user)
            .orTimeout(3, TimeUnit.SECONDS)
            .thenApply { it.isNotEmpty() }
    }

    fun createDefaultHome(player: Player, location: Location, onSaved: () -> Unit) {
        // Unlike /sethome, the direct API writes through HomesManager without firing HomeCreateEvent.
        try {
            val api = HuskHomesAPI.getInstance()
            val position = api.adaptPosition(location)
            homeDenial(player.uniqueId, position)?.let {
                player.sendMessage(it)
                return
            }
            api.createHome(api.adaptUser(player), "home", position)
                // HuskHomes can log a failed SQL write and still complete createHome successfully.
                .thenCompose { created -> api.getHome(created.uuid) }
                .orTimeout(5, TimeUnit.SECONDS)
                .whenCompleteSync(homeConfirmations.tasks) { home, failure ->
                    if (!player.isOnline) return@whenCompleteSync
                    if (failure != null || home?.isPresent != true) {
                        error("Error creating default home for player {}", player.name, failure)
                        player.sendMessage(SAVE_FAILED)
                    } else onSaved()
                }
        } catch (e: Exception) {
            error("Error creating default home for player {}", player.name, e)
            player.sendMessage(SAVE_FAILED)
        }
    }

    class HuskTeleport(
        val teleport: TimedTeleport,
        internal val departure: Position,
    ) {
        fun getPlayer(): OfflinePlayer =
            Bukkit.getOfflinePlayer((teleport.teleporter as OnlineUser).uuid)
    }

    companion object {
        private const val PORTAL_BYPASS_PERMISSION = "arc.portal.bypass"
        private val HOME_DENIED = Component.text("В этом привате вам нельзя ставить дом.", NamedTextColor.RED)
        private val CHECK_FAILED = Component.text("Не удалось проверить приват. Попробуйте позже.", NamedTextColor.RED)
        private val SAVE_FAILED = Component.text("Не удалось сохранить дом. Попробуйте позже.", NamedTextColor.RED)
    }
}

/** Main-thread named-home confirmation; 20 serial reads, each with a 3s timeout, 10 ticks apart after completion. */
internal class HuskHomeCreationConfirmation(
    private val scheduler: () -> TaskScheduler = { Tasks.scheduler },
    private val livePlayer: (UUID) -> Player? = Bukkit::getPlayer,
    private val readHome: (Player, String) -> CompletableFuture<Home?> = { player, name ->
        val api = HuskHomesAPI.getInstance()
        api.getHome(api.adaptUser(player), name).thenApply { it.orElse(null) }
    },
    private val diagnostic: (String, Throwable?) -> Unit = { message, failure ->
        if (failure == null) warn(message) else warn(message, failure)
    },
) : AutoCloseable {
    private val scope = lazy { LifecycleTaskScope(scheduler()) }
    val tasks: LifecycleTaskScope get() = scope.value
    private val pending = mutableMapOf<Pair<UUID, String>, Attempt>()
    private var closed = false

    fun observe(playerId: UUID, name: String, expected: HomePositionSnapshot, runId: String?, confirmed: (Player, Home) -> Unit) {
        if (closed) return
        val key = playerId to name.lowercase(Locale.ROOT)
        pending.remove(key)?.scheduled?.cancel()
        val player = livePlayer(playerId)?.takeIf { it.isOnline } ?: return
        val attempt = Attempt(key, player, name, expected, runId, confirmed)
        pending[key] = attempt
        attempt.scheduled = scope.value.runLater(1L) { read(attempt) }
    }

    fun forget(playerId: UUID) {
        pending.values.filter { it.key.first == playerId }.forEach {
            pending.remove(it.key)
            it.scheduled?.cancel()
        }
    }

    override fun close() {
        closed = true
        pending.clear()
        if (scope.isInitialized()) scope.value.close()
    }

    private fun current(attempt: Attempt): Boolean {
        if (closed || pending[attempt.key] !== attempt) return false
        if (!attempt.player.isOnline || livePlayer(attempt.key.first) !== attempt.player) {
            pending.remove(attempt.key)
            return false
        }
        return true
    }

    private fun read(attempt: Attempt) {
        if (!current(attempt)) return
        attempt.reads++
        val result: CompletableFuture<Home?> = try { readHome(attempt.player, attempt.name).orTimeout(3, TimeUnit.SECONDS) }
        catch (failure: Exception) { CompletableFuture.failedFuture(failure) }
        result.whenCompleteSync(scope.value) { home, failure ->
            if (!current(attempt)) return@whenCompleteSync
            if (failure == null && home != null && attempt.expected.matches(home)) {
                pending.remove(attempt.key)
                attempt.confirmed(attempt.player, home)
            } else if (attempt.reads < MAX_READS) {
                attempt.scheduled = scope.value.runLater(RETRY_TICKS) { read(attempt) }
            } else {
                pending.remove(attempt.key)
                diagnostic("HuskHomes home confirmation exhausted: player=${attempt.key.first} home=${attempt.name}" +
                    " run=${attempt.runId} target=${attempt.expected} attempts=${attempt.reads}" +
                    " reason=${if (failure == null) "home_not_confirmed" else "read_failed"}", failure)
            }
        }
    }

    private class Attempt(
        val key: Pair<UUID, String>,
        val player: Player,
        val name: String,
        val expected: HomePositionSnapshot,
        val runId: String?,
        val confirmed: (Player, Home) -> Unit,
    ) {
        var reads = 0
        var scheduled: ScheduledTask? = null
    }

    private companion object {
        const val MAX_READS = 20
        const val RETRY_TICKS = 10L
    }
}

internal data class HomePositionSnapshot(
    val server: String,
    val world: String,
    val x: Double,
    val y: Double,
    val z: Double,
) {
    fun matches(position: Position): Boolean =
        server == position.server &&
            world == position.world.name &&
            abs(x - position.x) < POSITION_EPSILON &&
            abs(y - position.y) < POSITION_EPSILON &&
            abs(z - position.z) < POSITION_EPSILON

    companion object {
        private const val POSITION_EPSILON = 0.000_001

        fun from(position: Position): HomePositionSnapshot =
            HomePositionSnapshot(position.server, position.world.name, position.x, position.y, position.z)
    }
}
