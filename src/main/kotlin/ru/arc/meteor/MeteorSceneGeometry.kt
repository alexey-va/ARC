package ru.arc.meteor

import org.bukkit.Material
import org.bukkit.util.Transformation
import org.joml.Quaternionf
import org.joml.Vector3f

/** Coordinates relative to the centre of the landing surface. The same eight pieces fly, land and split. */
internal object MeteorSceneGeometry {
    const val OPEN_TICKS = 7
    const val PRIZE_Y = 1.27
    const val PRIZE_SCALE = 1.08f
    const val FALL_STEP = 2.0 / 120.0

    // The local axes follow the tilted seam. Off-centre plates leave the hot interior exposed.
    private val tilt = Quaternionf().rotateY(-.32f).rotateZ(-.49f).rotateX(.16f)
    private val pivot = Vector3f(0f, .60f, 0f)
    private val approach = Vector3f(21f, 44f, -12f)
    private val wakeDirection = Vector3f(approach).normalize()

    class Fragment(val material: Material, val sealed: Transformation, val released: Transformation)

    val fragments = listOf(
        Fragment(
            Material.SHROOMLIGHT,
            shell(.00f, .02f, .00f, 1.00f, 1.43f, .985f),
            rock(.00f, .12f, .00f, 1.03f, .25f, .96f, yaw = -.32f),
        ),
        Fragment(
            Material.BLACKSTONE,
            shell(-.53f, -.14f, -.07f, .40f, 1.07f, .91f, .14f, -.21f),
            rock(-.72f, .13f, -.02f, .54f, .43f, .85f, .26f, -.30f),
        ),
        Fragment(
            Material.SMOOTH_BASALT,
            shell(.54f, -.11f, -.08f, .37f, 1.09f, .83f, -.24f, .23f),
            rock(.77f, .14f, -.13f, .54f, .35f, .81f, -.32f, .07f),
        ),
        Fragment(
            Material.GILDED_BLACKSTONE,
            shell(-.09f, .67f, -.11f, .76f, .76f, .73f, -.19f, -.10f),
            rock(.53f, .14f, -.72f, .67f, .46f, .48f, -.11f, .41f),
        ),
        Fragment(
            Material.BLACKSTONE,
            shell(-.14f, .00f, -.52f, .87f, 1.06f, .35f, -.46f, .10f),
            rock(-.29f, .09f, -.73f, .85f, .32f, .50f, -.10f, -.21f),
        ),
        Fragment(
            Material.SMOOTH_BASALT,
            shell(-.28f, .05f, .51f, .43f, 1.21f, .29f, -.16f, -.26f),
            rock(-.45f, .12f, .64f, .77f, .38f, .49f, .17f, .54f),
        ),
        Fragment(
            Material.GILDED_BLACKSTONE,
            shell(.30f, -.04f, .53f, .47f, 1.13f, .36f, -.28f, .17f),
            rock(.43f, .13f, .67f, .70f, .45f, .39f, -.13f, -.29f),
        ),
        Fragment(
            Material.BLACKSTONE,
            shell(.42f, .48f, -.35f, .38f, .71f, .46f, .17f, -.18f),
            rock(-.87f, .08f, -.58f, .45f, .31f, .36f, -.26f, .61f),
        ),
    )

    fun center(progress: Double): Vector3f {
        val t = progress.coerceIn(0.0, 1.0)
        return Vector3f(approach).mul(((1 - t) * (1 + .68 * t)).toFloat()).add(pivot)
    }

    fun fire(progress: Double) = center(progress).fma(1.05f, wakeDirection)
    fun smoke(progress: Double) = center(progress).fma(2.15f, wakeDirection)

    fun falling(progress: Double): List<Transformation> {
        val t = progress.coerceIn(0.0, 1.0)
        val spin = Quaternionf().rotateY(((1 - t) * 5.4).toFloat()).rotateX(((1 - t) * 3.2).toFloat())
        val at = center(t)
        return fragments.map {
            val pose = it.sealed
            val offset = Vector3f(pose.translation).sub(pivot).rotate(spin).add(at)
            Transformation(offset, Quaternionf(spin).mul(pose.leftRotation), pose.scale, pose.rightRotation)
        }
    }

    fun prizePose() = Transformation(Vector3f(), Quaternionf(), Vector3f(PRIZE_SCALE), Quaternionf(0f, 1f, 0f, 0f))

    private fun shell(x: Float, y: Float, z: Float, w: Float, h: Float, d: Float, roll: Float = 0f, yaw: Float = 0f) =
        cuboid(Vector3f(x, y, z).rotate(tilt).add(pivot), Quaternionf(tilt).rotateY(yaw).rotateZ(roll), Vector3f(w, h, d))

    private fun rock(x: Float, y: Float, z: Float, w: Float, h: Float, d: Float, roll: Float = 0f, yaw: Float = 0f) =
        cuboid(Vector3f(x, y, z), Quaternionf().rotateY(yaw).rotateZ(roll), Vector3f(w, h, d))

    // BlockDisplay rotates around the lower corner. Put the authored centre on the shared pivot first.
    private fun cuboid(at: Vector3f, rotation: Quaternionf, size: Vector3f): Transformation {
        val corner = Vector3f(size).mul(-.5f).rotate(rotation).add(at)
        return Transformation(corner, rotation, size, Quaternionf())
    }
}
