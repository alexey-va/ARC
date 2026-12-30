package ru.arc.onboarding

import io.papermc.paper.event.player.PlayerTrackEntityEvent
import io.papermc.paper.event.player.PlayerUntrackEntityEvent
import net.citizensnpcs.api.CitizensAPI
import net.citizensnpcs.api.event.NPCDespawnEvent
import net.citizensnpcs.api.event.NPCRightClickEvent
import net.citizensnpcs.api.event.NPCSpawnEvent
import net.kyori.adventure.text.Component
import net.kyori.adventure.text.format.TextColor
import net.kyori.adventure.text.format.TextDecoration
import org.bukkit.Color
import org.bukkit.Location
import org.bukkit.entity.Display
import org.bukkit.entity.LivingEntity
import org.bukkit.entity.Player
import org.bukkit.event.EventHandler
import org.bukkit.event.EventPriority
import org.bukkit.event.HandlerList
import org.bukkit.event.Listener
import org.bukkit.event.entity.PlayerDeathEvent
import org.bukkit.event.player.PlayerChangedWorldEvent
import org.bukkit.event.player.PlayerGameModeChangeEvent
import org.bukkit.event.player.PlayerQuitEvent
import org.bukkit.event.player.PlayerRespawnEvent
import org.bukkit.plugin.Plugin
import org.bukkit.util.Transformation
import org.joml.Quaternionf
import org.joml.Vector3f
import ru.arc.core.LifecycleTaskScope
import ru.arc.hooks.HookRegistry
import ru.arc.hooks.packetevents.PacketEventsHook
import ru.arc.paper.display.PacketDisplayAudienceGroup
import ru.arc.paper.display.PaperPacketDisplays
import ru.arc.paper.scene.PacketDisplayScene
import ru.arc.paper.scene.SceneAudience
import ru.arc.paper.scene.SceneDisplayStyle
import ru.arc.paper.scene.SceneFrame
import ru.arc.paper.scene.ScenePart
import ru.arc.paper.scene.ScenePose
import ru.arc.paper.scene.SceneTextStyle
import java.lang.ref.WeakReference
import java.util.UUID
import java.util.concurrent.CancellationException

/** One gold quest cue, above the NPC's own label, with no world entity or persisted NPC change. */
internal fun onboardingQuestMarkerFrame(
    playerId: UUID,
    npcLocation: Location,
    scale: Float = 4f,
    height: Double = 2.65,
    range: Double = 40.0,
    audience: PacketDisplayAudienceGroup? = null,
): SceneFrame<String> {
    require(scale.isFinite() && scale in 0.5f..8f)
    require(height.isFinite() && height in 2.0..8.0)
    require(range.isFinite() && range in 8.0..128.0)
    val anchor = npcLocation.clone().add(0.0, height, 0.0).apply { yaw = 0f; pitch = 0f }
    return SceneFrame(
        listOf(ScenePart.Text(
            key = "quest_offer",
            pose = ScenePose(anchor, Transformation(Vector3f(), Quaternionf(), Vector3f(scale), Quaternionf())),
            style = SceneDisplayStyle(
                billboard = Display.Billboard.CENTER,
                brightness = Display.Brightness(15, 15),
                viewRange = (range / 64.0).toFloat(),
                displayWidth = scale * 0.2f,
                displayHeight = scale * 0.3f,
            ),
            text = Component.text("!", TextColor.color(0xF4D87A)).decorate(TextDecoration.BOLD)
                .decoration(TextDecoration.ITALIC, false),
            textStyle = SceneTextStyle(lineWidth = 32, background = Color.fromARGB(0), shadowed = true),
        )),
        SceneAudience.Private(playerId, audience),
    )
}

/** Click eligibility is independent of the private cue. Null displays select an outline without a marker. */
internal class OnboardingQuestNpc(
    private val plugin: Plugin,
    private val npcId: Int,
    private val visible: (Player) -> Boolean,
    private val eligible: (Player) -> Boolean,
    private val open: (Player) -> Unit,
    private val scale: Float = 4f,
    private val height: Double = 2.65,
    private val range: Double = 40.0,
    private val displays: PaperPacketDisplays? = PaperPacketDisplays(plugin, "onboarding-quest"),
    private val keepNpcCommand: Boolean = false,
) : Listener, AutoCloseable {
    private data class GlowTarget(val entity: WeakReference<LivingEntity>, val packets: PacketEventsHook)
    private val scenes = mutableMapOf<UUID, PacketDisplayScene<String>>()
    private val glowing = mutableMapOf<UUID, GlowTarget>()
    private val audience = displays?.createAudienceGroup { eligible(it) && visible(it) }
    private var glowEntity: WeakReference<LivingEntity>? = null
    private var glowWarning = false
    private var tasks: LifecycleTaskScope? = null
    private var closed = false

    fun start() {
        check(!closed)
        if (tasks != null) return
        tasks = LifecycleTaskScope()
        plugin.server.pluginManager.registerEvents(this, plugin)
        refreshAll()
    }

    /** Recheck the live Citizens actor when the player confirms a previously opened offer. */
    fun nearby(player: Player): Boolean {
        if (closed || !player.isOnline || !eligible(player)) return false
        val npc = CitizensAPI.getNPCRegistry().getById(npcId)
        val entity = npc?.takeIf { it.isSpawned }?.entity as? LivingEntity ?: return false
        return entity.isValid && entity.world == player.world && entity.isTrackedBy(player) && player.canSee(entity) &&
            entity.location.distanceSquared(player.location) <= 25.0
    }

    /** Call after progress load, accept, restart and stop. Only the marker has its own range replay. */
    fun refresh(player: Player) {
        if (closed) return
        val id = player.uniqueId
        if (!player.isOnline || !eligible(player) || !visible(player)) { clear(id); return }
        val npc = CitizensAPI.getNPCRegistry().getById(npcId)
        val entity = npc?.takeIf { it.isSpawned }?.entity
        if (entity == null || entity.world != player.world) { clear(id); return }
        if (displays != null) {
            val scene = scenes.getOrPut(id) {
                PacketDisplayScene<String>(displays).also { fresh ->
                    fresh.refreshWith {
                        plugin.server.getPlayer(id)?.let(::refresh) ?: clear(id)
                    }
                }
            }
            scene.apply(onboardingQuestMarkerFrame(id, entity.location, scale, height, range, audience))
        }
        refreshGlow(player, entity as? LivingEntity)
    }

    private fun refreshGlow(player: Player, entity: LivingEntity?) {
        if (entity != null && glowEntity?.get() !== entity) glowEntity = WeakReference(entity)
        val packets = HookRegistry.packetEventsHook
        val previous = glowing[player.uniqueId]
        if (packets == null || entity == null || !entity.isValid || !entity.isTrackedBy(player) || !player.canSee(entity)) {
            clearGlow(player.uniqueId)
            return
        }
        if (previous != null && previous.entity.get() === entity && previous.packets === packets) return
        clearGlow(player.uniqueId)
        // The shared owner reapplies the private flag to native metadata and handles disconnects.
        glowing[player.uniqueId] = GlowTarget(WeakReference(entity), packets)
        changeGlow { packets.setEntityGlowingFor(entity, player, true) }
    }

    private fun clearGlow(playerId: UUID) {
        val target = glowing.remove(playerId) ?: return
        val entity = target.entity.get() ?: return
        val player = plugin.server.getPlayer(playerId) ?: return
        changeGlow { target.packets.restoreEntityGlowingFor(entity, player) }
    }

    // An optional packet failure must not interrupt a confirmed quest write, its dialog or the next viewer.
    private inline fun changeGlow(change: () -> Unit) {
        try {
            change()
        } catch (failure: RuntimeException) {
            if (failure is CancellationException) throw failure
            if (!glowWarning) {
                glowWarning = true
                plugin.logger.warning("Quest NPC $npcId outline update failed: ${failure.javaClass.simpleName}")
            }
        }
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    fun onNpcClick(event: NPCRightClickEvent) {
        if (closed || event.npc.id != npcId || !eligible(event.clicker)) return
        // Citizens checks cancellation before dispatching its unchanged CommandTrait.
        if (!keepNpcCommand) event.isCancelled = true
        open(event.clicker)
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    fun onNpcSpawn(event: NPCSpawnEvent) {
        if (!closed && event.npc.id == npcId) refreshAll()
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    fun onNpcDespawn(event: NPCDespawnEvent) {
        if (event.npc.id != npcId) return
        glowEntity = null
        (scenes.keys + glowing.keys).forEach(::clear)
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    fun onTrack(event: PlayerTrackEntityEvent) {
        val entity = event.entity
        if (closed || glowEntity?.get() !== entity) return
        val player = event.player
        if (!eligible(player) || !visible(player)) return
        // Wait for the native spawn packet. A despawn, quit or new session invalidates this replay.
        tasks?.runLater(1L) {
            if (glowEntity?.get() === entity && plugin.server.getPlayer(player.uniqueId) === player) refresh(player)
        }
    }

    @EventHandler(priority = EventPriority.MONITOR)
    fun onUntrack(event: PlayerUntrackEntityEvent) {
        // Core discards this selection on DESTROY_ENTITIES. Do not send metadata for an absent entity.
        val entity = glowEntity?.get() ?: return
        if (entity !== event.entity) return
        val target = glowing.remove(event.player.uniqueId) ?: return
        changeGlow { target.packets.untrackEntityGlow(entity, event.player) }
    }

    @EventHandler
    fun onWorldChange(event: PlayerChangedWorldEvent) { refresh(event.player) }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    fun onModeChange(event: PlayerGameModeChangeEvent) = refreshNextTick(event.player)

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    fun onDeath(event: PlayerDeathEvent) { clear(event.player.uniqueId) }

    @EventHandler(priority = EventPriority.MONITOR)
    fun onRespawn(event: PlayerRespawnEvent) = refreshNextTick(event.player)

    private fun refreshNextTick(player: Player) {
        tasks?.runLater(1L) {
            if (plugin.server.getPlayer(player.uniqueId) === player) refresh(player)
        }
    }

    @EventHandler
    fun onQuit(event: PlayerQuitEvent) { clear(event.player.uniqueId) }

    private fun refreshAll() { plugin.server.onlinePlayers.forEach(::refresh) }

    fun clear(playerId: UUID) {
        try { clearGlow(playerId) } finally { scenes.remove(playerId)?.close() }
    }

    override fun close() {
        if (closed) return
        closed = true
        tasks?.close()
        tasks = null
        glowEntity = null
        HandlerList.unregisterAll(this)
        try {
            glowing.keys.toList().forEach(::clearGlow)
        } finally {
            try {
                scenes.values.forEach { it.close() }
            } finally {
                glowing.clear()
                scenes.clear()
                try { audience?.close() } finally { displays?.close() }
            }
        }
    }
}
