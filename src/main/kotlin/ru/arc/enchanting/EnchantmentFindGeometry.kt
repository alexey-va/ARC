package ru.arc.enchanting

import org.bukkit.block.BlockFace
import org.bukkit.Material
import org.joml.Quaternionf
import org.joml.Vector3f

internal enum class EnchantmentFindSource { MINING, FARMING }
internal enum class EnchantmentFindReward { LOOTBOX, KEY }

/** World-axis translation from the host's centre; rotation precedes the native item Y correction. */
internal data class EnchantmentFindPose(
    val offset: Vector3f,
    val rotation: Quaternionf,
    val scale: Float,
    val thickness: Float = 1f,
) {
    fun itemScale() = Vector3f(scale, scale, scale * thickness)
}

/** Shared by the packet renderer and the source-driven visual export. No animation or particles. */
internal object EnchantmentFindGeometry {
    fun mining(face: BlockFace, reward: EnchantmentFindReward): List<EnchantmentFindPose> {
        require(face in FACES) { "A mining find needs one exposed cardinal block face" }
        val normal = Vector3f(face.modX.toFloat(), face.modY.toFloat(), face.modZ.toFloat())
        // Local -Z points out of the host. The generated item presents its inventory art on +Z.
        val surface = Quaternionf().rotationTo(Vector3f(0f, 0f, -1f), normal)
        if (reward == EnchantmentFindReward.KEY) {
            // The native daily key's broad silhouette lies in its YZ plane.
            return listOf(EnchantmentFindPose(
                normal.mul(.515f), surface.rotateY(radians(-9f)).rotateZ(radians(-22f)).rotateY(radians(90f)), .88f,
            ))
        }

        // Scatter one find across the whole face, leaving bare stone under the crosshair.
        // Each item cuts through the stone at its own angle and stays fixed as the player moves.
        fun crystal(x: Float, y: Float, depth: Float, size: Float, roll: Float, yaw: Float, pitch: Float) =
            EnchantmentFindPose(
                surface.transform(Vector3f(x, y, -depth)),
                Quaternionf(surface).rotateZ(radians(roll)).rotateY(radians(yaw)).rotateX(radians(pitch)).rotateY(radians(180f)),
                size, thickness = 2.25f,
            )
        return listOf(
            crystal(.353f, .324f, .484f, .21f, 19f, -31f, -16f),
            crystal(-.12f, .374f, .486f, .197f, -29f, 16f, -14f),
            crystal(-.381f, .065f, .482f, .208f, 7f, -35f, -20f),
            crystal(.145f, .072f, .489f, .188f, -31f, 29f, -16f),
            crystal(.359f, -.295f, .484f, .205f, 29f, -26f, -18f),
            crystal(-.175f, -.372f, .485f, .2f, -43f, 13f, -16f),
        )
    }

    /** 26.1.2 block/crop mesh top is 15/16; subtract each mature texture's transparent top rows. */
    fun cropVisualTop(material: Material): Float? = when (material) {
        Material.WHEAT, Material.POTATOES -> 15f / 16f
        Material.CARROTS -> 12f / 16f
        Material.BEETROOTS -> 9f / 16f
        Material.NETHER_WART -> 13f / 16f
        else -> null
    }

    /** Hang near the actual visible plant top, not the often shorter crop collision box. */
    fun farming(cropTop: Float, reward: EnchantmentFindReward, face: BlockFace = BlockFace.NORTH): List<EnchantmentFindPose> {
        require(cropTop.isFinite() && cropTop in 0f..1f)
        val yaw = when (face) {
            BlockFace.NORTH -> 0f
            BlockFace.EAST -> -90f
            BlockFace.SOUTH -> 180f
            BlockFace.WEST -> 90f
            else -> throw IllegalArgumentException("A crop find needs a horizontal exposed face")
        }
        val surface = Quaternionf().rotationY(radians(yaw))
        val key = reward == EnchantmentFindReward.KEY
        val scale = if (key) 0.68f else 0.46f
        val rotation = if (key) Quaternionf().rotationXYZ(radians(-8f), radians(18f), radians(-62f)).rotateY(radians(90f))
            else Quaternionf().rotationXYZ(radians(14f), radians(7f), radians(-6f)).rotateY(radians(180f))
        return listOf(EnchantmentFindPose(
            surface.transform(Vector3f(0f, cropTop - 0.5f - (if (key) .13f else .08f), if (key) -.20f else -.27f)),
            Quaternionf(surface).mul(rotation),
            scale,
        ))
    }

    private fun radians(degrees: Float): Float = Math.toRadians(degrees.toDouble()).toFloat()
    private val FACES = setOf(BlockFace.NORTH, BlockFace.EAST, BlockFace.SOUTH, BlockFace.WEST, BlockFace.UP, BlockFace.DOWN)
}
