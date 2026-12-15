package ru.arc.weaving

import io.papermc.paper.event.player.PrePlayerAttackEntityEvent
import org.bukkit.GameMode
import org.bukkit.Location
import org.bukkit.block.Block
import org.bukkit.entity.Interaction
import org.bukkit.entity.Player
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

/** The pedestal remains a native block. Interactions cover the artwork and the separate piano stools. */
internal class ExhibitControls(
    plugin: Plugin, displays: PaperPacketDisplays, private val use: (Player, ExhibitContext, Boolean, Int?) -> Unit,
) : AutoCloseable {
    private val frames = mutableMapOf<SpatialSceneKey, SpatialControlFrame<ExhibitContext, Int>>()
    private val cells = mutableMapOf<Block, MutableSet<SpatialSceneKey>>()
    private val controls = PaperSpatialControls(plugin, displays, object : SpatialControlController<ExhibitContext, Int>() {
        override fun current(player: Player, scene: SpatialSceneKey) = frames[scene]?.takeIf {
            player.gameMode != GameMode.SPECTATOR && player.world == it.context.base.world && it.context.loaded
        }

        override fun activate(player: Player, scene: SpatialSceneKey, context: ExhibitContext, action: Int) {
            if (frames[scene]?.context === context) use(player, context, false, action)
        }
    })

    fun show(c: ExhibitContext) {
        val radius = c.site.design.radius
        val columns = buildList {
            for (x in -radius..radius) {
                val y = if (x == 0) 1.0 else 0.0
                add(box(c, x, x.toDouble(), y, 0.0, .998f, (c.site.design.height - y).toFloat()))
            }
            if (c.site.design == Cabinet.DUET) {
                for (side in listOf(-1, 1)) add(box(c, side * 10, .76 * side, 0.0, 1.08, .68f, .67f))
            }
        }
        val frame = SpatialControlFrame(c, SceneAudience.Public(), SpatialSceneScope.World, columns,
            SpatialInputProfile.ENTITY_RIGHT, SpatialReach.NativeInteraction)
        frames[c.key] = frame
        columns.forEach { cells.getOrPut(it.nativeTarget!!.location().block) { hashSetOf() }.add(c.key) }
        controls.apply(c.key, frame)
    }

    private fun box(
        c: ExhibitContext, id: Int, x: Double, y: Double, z: Double, width: Float, height: Float,
    ) = exhibitBox(c.at(x, y, z), id, width, height)

    fun left(event: PrePlayerAttackEntityEvent) {
        val entity = event.attacked as? Interaction ?: return
        val key = cells[entity.location.block]?.firstOrNull { controls.ownsNative(it, entity) } ?: return
        if (event.willAttack() && event.isCancelled) return
        event.isCancelled = true
        val target = controls.target(key, event.player) ?: return
        use(event.player, target.context, true, target.action)
    }

    fun hide(c: ExhibitContext) {
        frames.remove(c.key)?.controls?.forEach { control ->
            val block = control.nativeTarget!!.location().block
            cells[block]?.let { it.remove(c.key); if (it.isEmpty()) cells.remove(block) }
        }
        controls.clear(c.key)
    }

    override fun close() {
        frames.clear()
        cells.clear()
        controls.close()
    }
}

/** All six faces, in world space, for both kinds of furniture controls. */
internal fun exhibitBox(foot: Location, id: Int, width: Float, height: Float): SpatialControl<Int> {
    val center = foot.clone().add(0.0, height / 2.0, 0.0)
    val w = width.toDouble()
    val h = height.toDouble()
    val right = Vector(1, 0, 0)
    val up = Vector(0, 1, 0)
    val forward = Vector(0, 0, 1)
    val planes = listOf(-.5, .5).flatMap { face -> listOf(
        SpatialHitPlane(center.clone().add(face * w, 0.0, 0.0), forward, up, w, h),
        SpatialHitPlane(center.clone().add(0.0, face * h, 0.0), right, forward, w, w),
        SpatialHitPlane(center.clone().add(0.0, 0.0, face * w), right, up, w, h),
    ) }
    return SpatialControl("col$id", id, planes, SpatialNativeTarget(foot, width, height))
}
