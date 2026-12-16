package ru.arc.weaving

import io.papermc.paper.event.player.PrePlayerAttackEntityEvent
import org.bukkit.GameMode
import org.bukkit.Location
import org.bukkit.block.Block
import org.bukkit.block.BlockFace
import org.bukkit.entity.Interaction
import org.bukkit.entity.Player
import org.bukkit.event.EventHandler
import org.bukkit.event.EventPriority
import org.bukkit.event.HandlerList
import org.bukkit.event.Listener
import org.bukkit.plugin.Plugin
import org.bukkit.util.Vector
import ru.arc.paper.display.PaperPacketDisplays
import ru.arc.paper.scene.PaperSpatialControls
import ru.arc.paper.scene.SceneAudience
import ru.arc.paper.scene.SpatialControl
import ru.arc.paper.scene.SpatialControlController
import ru.arc.paper.scene.SpatialControlFrame
import ru.arc.paper.scene.SpatialHitPlane
import ru.arc.paper.scene.SpatialInputProfile
import ru.arc.paper.scene.SpatialNativeTarget
import ru.arc.paper.scene.SpatialReach
import ru.arc.paper.scene.SpatialSceneKey
import ru.arc.paper.scene.SpatialSceneScope
import java.util.UUID

/** Keep the right-click profile: ENTITY_BOTH also accepts cancelled uses. Route a real hit
 * through the same reach, visibility, current-frame and duplicate checks as a right click. */
internal fun PaperSpatialControls<*, *>.workshopHit(scene: SpatialSceneKey, event: PrePlayerAttackEntityEvent) {
    val entity = event.attacked as? Interaction ?: return
    // Paper starts non-damaging Interaction hits cancelled when willAttack is false.
    if (event.willAttack() && event.isCancelled || !ownsNative(scene, entity)) return
    event.isCancelled = true
    intercept(scene, event.player)
}

/** Center in model space. Step distinguishes consecutive actions on the very same part. */
internal data class WorkshopTarget(val x: Double, val y: Double, val z: Double, val size: Double, val step: Int) {
    fun center(base: Block, facing: BlockFace) = Location(base.world, base.x + .5 + x * facing.modZ + z * facing.modX,
        base.y + y, base.z + .5 + z * facing.modZ - x * facing.modX)

    /** Use the nearest face of the actual native interaction box, including extended creative reach. */
    fun outOfReach(player: Player, base: Block, facing: BlockFace): Boolean {
        val delta = player.eyeLocation.subtract(center(base, facing))
        fun gap(offset: Double) = (kotlin.math.abs(offset) - size / 2).coerceAtLeast(0.0)
        val reach = SpatialReach.NativeInteraction.distance(player)
        return Vector(gap(delta.x), gap(delta.y), gap(delta.z)).lengthSquared() > reach * reach
    }
}

internal class WorkshopControls(
    plugin: Plugin,
    displays: PaperPacketDisplays,
    private val activate: (Player, Block, WorkshopTarget) -> Unit,
) : Listener, AutoCloseable {
    private data class Pose(val base: Block, val owner: UUID, val facing: BlockFace, val target: WorkshopTarget) {
        var consumed = false
    }

    private val frames = mutableMapOf<SpatialSceneKey, SpatialControlFrame<Pose, WorkshopTarget>>()
    // HomeLoom allows one active machine per worker.
    private val byOwner = mutableMapOf<UUID, SpatialSceneKey>()
    private val controls = PaperSpatialControls(plugin, displays, object : SpatialControlController<Pose, WorkshopTarget>() {
        override fun current(player: Player, scene: SpatialSceneKey) = frames[scene]?.takeIf {
            val pose = it.context
            val base = pose.base
            !pose.consumed && player.uniqueId == pose.owner && player.gameMode != GameMode.SPECTATOR &&
                player.world == base.world && base.world.isChunkLoaded(base.x shr 4, base.z shr 4)
        }

        // Only the ItemsAdder anchor is part of the machine. Keep ray tracing past it.
        override fun blocksRay(player: Player, context: Pose, block: Block) = block != context.base

        override fun activate(player: Player, scene: SpatialSceneKey, context: Pose, action: WorkshopTarget) {
            if (current(player, scene)?.context !== context || context.target != action) return
            consume(player, scene, context)
        }
    })

    init { plugin.server.pluginManager.registerEvents(this, plugin) }

    @EventHandler(priority = EventPriority.HIGH)
    fun hit(event: PrePlayerAttackEntityEvent) {
        if (event.player.isSneaking) return // Only Shift + right click cancels work.
        val scene = byOwner[event.player.uniqueId] ?: return
        controls.workshopHit(scene, event)
    }

    private fun consume(player: Player, scene: SpatialSceneKey, pose: Pose) {
        pose.consumed = true
        try {
            activate(player, pose.base, pose.target)
        } finally {
            // A synchronous callback may already have presented the next step.
            if (frames[scene]?.context === pose) controls.clear(scene)
        }
    }

    private fun key(base: Block) = SpatialSceneKey("workshop:${base.world.uid}:${base.x}:${base.y}:${base.z}")

    fun show(base: Block, owner: UUID, facing: BlockFace, target: WorkshopTarget) {
        val key = key(base)
        val pose = Pose(base, owner, facing, target)
        val previous = frames[key]?.context
        if (previous == pose && (previous.consumed || controls.contains(key))) return
        val frame = SpatialControlFrame(pose, SceneAudience.Private(owner), SpatialSceneScope.Viewer(owner),
            listOf(pose.control()), SpatialInputProfile.ENTITY_RIGHT, SpatialReach.NativeInteraction)
        if (previous != null && previous.owner != owner) byOwner.remove(previous.owner, key)
        byOwner[owner] = key
        frames[key] = frame
        controls.apply(key, frame)
    }

    /** Test exactly the six faces of the native cube, including clicks from the side or above. */
    private fun Pose.control(): SpatialControl<WorkshopTarget> {
        val center = target.center(base, facing)
        val width = target.size.toFloat()
        val side = width.toDouble()
        val x = Vector(1, 0, 0)
        val y = Vector(0, 1, 0)
        val z = Vector(0, 0, 1)
        val planes = listOf(-side / 2, side / 2).flatMap { shift -> listOf(
            SpatialHitPlane(center.clone().add(shift, 0.0, 0.0), z, y, side, side),
            SpatialHitPlane(center.clone().add(0.0, shift, 0.0), x, z, side, side),
            SpatialHitPlane(center.clone().add(0.0, 0.0, shift), x, y, side, side),
        ) }
        return SpatialControl("part", target, planes, SpatialNativeTarget(center.subtract(0.0, side / 2, 0.0), width, width))
    }

    fun hide(base: Block) {
        val key = key(base)
        frames.remove(key)?.let { byOwner.remove(it.context.owner, key) }
        controls.clear(key)
    }

    override fun close() {
        HandlerList.unregisterAll(this)
        byOwner.clear()
        frames.clear()
        controls.close()
    }
}
