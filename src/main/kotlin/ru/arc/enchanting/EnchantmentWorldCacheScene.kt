package ru.arc.enchanting

import org.bukkit.Location
import org.bukkit.Material
import org.bukkit.entity.Display
import org.bukkit.entity.ItemDisplay
import org.bukkit.inventory.ItemStack
import org.bukkit.util.Transformation
import org.joml.Quaternionf
import org.joml.Vector3f
import ru.arc.paper.display.PacketDisplay
import ru.arc.paper.display.PaperPacketDisplays
import kotlin.math.hypot

/** A stationary, shared find. The cache owns the click target and the packet owner outlives this scene. */
internal class EnchantmentWorldCacheScene private constructor() : AutoCloseable {
    private val handles = ArrayList<PacketDisplay>(4)

    override fun close() {
        handles.forEach { it.remove() }
        handles.clear()
    }

    private fun track(display: PacketDisplay, pose: Transformation, light: Int) {
        handles += display
        display.viewRange = .5f
        display.displayWidth = 1f
        display.displayHeight = 1f
        display.brightness = Display.Brightness(light, light)
        display.transformation = pose
    }

    companion object {
        private const val PLINTH_HEIGHT = 3f / 16f
        private const val BOX_SCALE = .75f

        // arc:scifichest_4 extends 15/32 below its centre and 1/32 in depth. The rolling
        // lower edge just touches the stone at its lowest point, even when looking down.
        val boxCenterY = PLINTH_HEIGHT + BOX_SCALE * hypot(15.0, 1.0) / 32.0

        fun boxPose() = Transformation(
            Vector3f(), Quaternionf(), Vector3f(BOX_SCALE), Quaternionf(0f, 1f, 0f, 0f),
        )

        fun baseParts() = listOf(
            Material.GILDED_BLACKSTONE to block(-.4375f, 0f, -.4375f, .875f, PLINTH_HEIGHT),
            Material.AMETHYST_CLUSTER to block(-.435f, PLINTH_HEIGHT, .225f, .21f, .33f),
            Material.AMETHYST_CLUSTER to block(.255f, PLINTH_HEIGHT, -.435f, .18f, .24f),
        )

        private fun block(x: Float, y: Float, z: Float, width: Float, height: Float) =
            Transformation(Vector3f(x, y, z), Quaternionf(), Vector3f(width, height, width), Quaternionf())

        /** The sprite pivots about its own centre. Rotating a translation from the feet would swing it away. */
        fun spawn(displays: PaperPacketDisplays, base: Location, reward: ItemStack): EnchantmentWorldCacheScene {
            val scene = EnchantmentWorldCacheScene()
            try {
                val item = displays.spawnItem(base.clone().add(0.0, boxCenterY, 0.0), reward)
                scene.track(item, boxPose(), 15)
                item.itemDisplayTransform = ItemDisplay.ItemDisplayTransform.NONE
                item.billboard = Display.Billboard.CENTER
                for ((material, pose) in baseParts()) {
                    scene.track(displays.spawnBlock(base, material.createBlockData()), pose, 12)
                }
                return scene
            } catch (failure: Throwable) {
                scene.close()
                throw failure
            }
        }
    }
}
