package ru.arc.backpacks

import org.bukkit.Location
import org.bukkit.attribute.Attribute
import org.bukkit.block.Block
import org.bukkit.block.BlockFace
import org.bukkit.entity.Interaction
import org.bukkit.entity.Player
import org.bukkit.entity.Pose
import org.bukkit.util.Transformation
import org.joml.Quaternionf
import org.joml.Vector3f
import ru.arc.ARC
import ru.arc.core.LifecycleTaskScope
import ru.arc.paper.display.PacketItemDisplay
import ru.arc.paper.display.PaperPacketDisplays
import java.util.UUID
import java.util.concurrent.CompletableFuture

/** One packet display per worn or placed bag. Only a placed bag has a native interaction entity. */
internal class BackpackDisplays(plugin: ARC, private val items: BackpackItems) {
    private val displays = PaperPacketDisplays(plugin, "wearable-backpacks", plugin.nativeWork)
    private val work = plugin.nativeWork
    private val tasks = LifecycleTaskScope()
    private val worn = mutableMapOf<UUID, Worn>()
    private var frame: CompletableFuture<Unit>? = null

    init {
        tasks.runTimer(1L, 2L) {
            if (worn.isEmpty() || frame?.isDone == false) return@runTimer
            val pending = worn.values.toList().iterator()
            frame = work.submit({ pending.hasNext() }) {
                val wearer = pending.next()
                if (worn[wearer.player.uniqueId] === wearer) wearer.update()
                !pending.hasNext()
            }
        }
    }

    fun wear(player: Player, design: BackpackDesign?) {
        val previous = worn[player.uniqueId]
        if (previous?.player === player && previous.design == design) {
            previous.update()
            return
        }
        worn.remove(player.uniqueId)?.display?.remove()
        if (design == null) return
        val model = items.model(design) ?: return
        val display = displays.spawnItem(player.location.apply { yaw = 0f; pitch = 0f }, model)
        display.interpolationDuration = 2
        val wearer = Worn(player, design, display)
        worn[player.uniqueId] = wearer
        wearer.update()
        display.attachTo(player)
    }

    fun place(support: Block, surface: Location, design: BackpackDesign, facing: Float): Placed? {
        val model = items.model(design) ?: return null
        val fit = design.fit()
        val visualAt = surface.clone().apply { y += fit.groundY; yaw = 0f; pitch = 0f }
        val display = displays.spawnItem(visualAt, model)
        display.transformation = fit.transform(Vector3f(), facing)
        return try {
            val hitbox = support.world.spawn(surface, Interaction::class.java) {
                it.isPersistent = false
                it.interactionWidth = HITBOX_SIZE
                it.interactionHeight = HITBOX_SIZE
                it.isResponsive = true
            }
            Placed(support, surface, hitbox, display)
        } catch (failure: Exception) {
            display.remove()
            throw failure
        }
    }

    fun close(): CompletableFuture<Void> {
        tasks.close()
        worn.clear()
        return displays.closeAsync()
    }

    internal class Placed(
        val support: Block,
        private val surface: Location,
        val hitbox: Interaction,
        private val display: PacketItemDisplay,
    ) {
        fun stillSupported(): Boolean = hitbox.isValid && surface == groundSurface(support)
        fun inReach(player: Player): Boolean =
            player.world === surface.world && player.eyeLocation.distanceSquared(surface) <= 25.0 &&
                player.hasLineOfSight(hitbox.location.add(0.0, 0.35, 0.0))

        fun remove() {
            hitbox.remove()
            display.remove()
        }
    }

    private inner class Worn(val player: Player, val design: BackpackDesign, val display: PacketItemDisplay) {
        private var previous: WornPose? = null

        fun update() {
            if (!player.isOnline || player.isDead) return
            val pose = WornPose(
                player.bodyYaw, player.height.toFloat(),
                (player.getAttribute(Attribute.SCALE)?.value ?: 1.0).toFloat(),
                player.pose == Pose.SNEAKING,
            )
            if (previous == pose) return
            previous = pose
            val fit = design.fit()
            val lean = if (pose.sneaking) 0.5f else 0f
            val local = if (pose.sneaking) Vector3f(0f, fit.crouchY, fit.crouchZ)
                else Vector3f(0f, fit.wornY, fit.wornZ)
            local.mul(pose.scale).sub(0f, pose.height, 0f).rotateY(radians(-pose.yaw))
            display.transformation = fit.transform(local, pose.yaw, pose.scale, lean)
        }
    }

    private data class WornPose(val yaw: Float, val height: Float, val scale: Float, val sneaking: Boolean)

    companion object {
        private const val HITBOX_SIZE = 0.96f

        /** Support is the actual full-footprint collision box, including bottom slabs. */
        fun groundSurface(support: Block): Location? {
            if (!support.getRelative(BlockFace.UP).isEmpty) return null
            val box = support.collisionShape.boundingBoxes.singleOrNull() ?: return null
            val edge = (1.0 - HITBOX_SIZE) / 2.0
            if (box.minX > edge || box.maxX < 1.0 - edge || box.minZ > edge || box.maxZ < 1.0 - edge ||
                box.maxY !in 0.25..1.0) return null
            return support.location.add(0.5, box.maxY, 0.5)
        }

        private fun radians(degrees: Float): Float = Math.toRadians(degrees.toDouble()).toFloat()
    }

    private data class Fit(
        val scale: Float,
        val yawOffset: Float,
        val groundY: Double,
        val wornY: Float,
        val wornZ: Float,
        val crouchY: Float,
        val crouchZ: Float,
    ) {
        fun transform(offset: Vector3f, yaw: Float, playerScale: Float = 1f, lean: Float = 0f): Transformation {
            val rotation = Quaternionf().rotateY(radians(-yaw)).rotateX(lean).rotateY(radians(-yawOffset))
            return Transformation(offset, rotation, Vector3f(scale * playerScale), Quaternionf())
        }
    }

    private fun BackpackDesign.fit(): Fit = when (this) {
        BackpackDesign.BEAR -> Fit(1.17f, 180f, 0.23765625, 0.82665625f, -0.303005335f, 0.577792529f, -0.627653749f)
        BackpackDesign.CAT -> Fit(1.30f, 0f, 0.406209375, 1.036209375f, -0.213085938f, 0.794055142f, -0.407046338f)
        BackpackDesign.PUMPKIN -> Fit(1.30f, 0f, 0.4671875, 0.9531875f, -0.286210938f, 0.746601176f, -0.516296051f)
        BackpackDesign.GOTHIC -> Fit(0.884f, 0f, 0.456833998, 0.937833998f, -0.236810938f, 0.643624897f, -0.516261248f)
    }
}
