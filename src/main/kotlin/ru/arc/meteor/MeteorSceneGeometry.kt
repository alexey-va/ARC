package ru.arc.meteor

import org.bukkit.Material
import org.bukkit.util.Transformation
import org.joml.Quaternionf
import org.joml.Vector3f
import kotlin.math.PI

/** Coordinates relative to the centre of the landing surface. The same eight pieces fly, land and split. */
internal object MeteorSceneGeometry {
    const val OPEN_TICKS = 7
    const val PRIZE_Y = 1.27
    const val FALL_STEP = 2.0 / 120.0

    // The local axes follow the tilted seam. Off-centre plates leave the hot interior exposed.
    private val tilt = Quaternionf().rotateY(-.32f).rotateZ(-.49f).rotateX(.16f)
    private val pivot = Vector3f(0f, .60f, 0f)
    private val approach = Vector3f(21f, 44f, -12f)
    private val wakeDirection = Vector3f(approach).normalize()

    class Fragment(val material: Material, val sealed: Transformation, val released: Transformation)

    // Slot zero carries the luminous core. Every shell breaks onto the same checked 3×3 pad.
    private val released = listOf(
        rock(.00f, .12f, .00f, 1.03f, .25f, .96f, yaw = -.32f),
        rock(-.72f, .13f, -.02f, .54f, .43f, .85f, .26f, -.30f),
        rock(.77f, .14f, -.13f, .54f, .35f, .81f, -.32f, .07f),
        rock(.53f, .14f, -.72f, .67f, .46f, .48f, -.11f, .41f),
        rock(-.29f, .09f, -.73f, .85f, .32f, .50f, -.10f, -.21f),
        rock(-.45f, .12f, .64f, .77f, .38f, .49f, .17f, .54f),
        rock(.43f, .13f, .67f, .70f, .45f, .39f, -.13f, -.29f),
        rock(-.87f, .08f, -.58f, .45f, .31f, .36f, -.26f, .61f),
    )

    private fun assemble(parts: List<Pair<Material, Transformation>>) =
        parts.mapIndexed { i, (material, pose) -> Fragment(material, pose, released[i]) }

    private val ember = assemble(listOf(
        Material.SHROOMLIGHT to shell(.00f, .02f, .00f, 1.00f, 1.43f, .985f),
        Material.BLACKSTONE to shell(-.53f, -.14f, -.07f, .40f, 1.07f, .91f, .14f, -.21f),
        Material.SMOOTH_BASALT to shell(.54f, -.11f, -.08f, .37f, 1.09f, .83f, -.24f, .23f),
        Material.GILDED_BLACKSTONE to shell(-.09f, .67f, -.11f, .76f, .76f, .73f, -.19f, -.10f),
        Material.BLACKSTONE to shell(-.14f, .00f, -.52f, .87f, 1.06f, .35f, -.46f, .10f),
        Material.SMOOTH_BASALT to shell(-.28f, .05f, .51f, .43f, 1.21f, .29f, -.16f, -.26f),
        Material.GILDED_BLACKSTONE to shell(.30f, -.04f, .53f, .47f, 1.13f, .36f, -.28f, .17f),
        Material.BLACKSTONE to shell(.42f, .48f, -.35f, .38f, .71f, .46f, .17f, -.18f),
    ))

    // A fan of unequal cleaved crystals, rooted in blue ice around a luminous seam.
    private val frost = assemble(listOf(
        Material.SEA_LANTERN to rock(.00f, .57f, .00f, .81f, 1.24f, .83f, -.21f, -.31f),
        Material.BLUE_ICE to rock(-.47f, .62f, -.02f, .42f, 1.51f, .49f, .52f, .18f),
        Material.PACKED_ICE to rock(.47f, .52f, -.04f, .45f, 1.21f, .48f, -.64f, -.12f),
        Material.PACKED_ICE to rock(.12f, .87f, -.21f, .51f, 1.69f, .57f, -.17f, .52f),
        Material.BLUE_ICE to rock(-.19f, .55f, -.45f, .47f, 1.43f, .43f, .47f, -1.14f),
        Material.PACKED_ICE to rock(-.27f, .38f, .37f, .43f, .95f, .44f, .49f, .81f),
        Material.BLUE_ICE to rock(.24f, .41f, .44f, .41f, 1.13f, .45f, -.55f, -.91f),
        Material.SNOW_BLOCK to rock(.51f, .26f, -.37f, .51f, .78f, .47f, -.31f, .72f),
    ))

    // The broken belt spins around a tilted amethyst, with gaps between the obsidian plates.
    private val belt = Quaternionf().rotateZ(.37f).rotateX(-.36f)
    private val void = assemble(buildList {
        add(Material.AMETHYST_BLOCK to shell(.00f, .08f, .00f, 1.04f, 1.14f, 1.02f, -.27f, .23f))
        // Match each plate to its nearest landing sector, so the opening never crosses the prize.
        for (i in 1..7) {
            val end = released[i]
            val center = Vector3f(end.scale).mul(.5f).rotate(end.leftRotation).add(end.translation)
            val angle = kotlin.math.atan2(-center.z, center.x)
            val rotation = Quaternionf(belt).rotateY(angle)
            val at = Vector3f(.83f, .00f, .00f).rotate(rotation).add(pivot)
            val size = Vector3f(.48f, if (i % 2 == 0) .59f else .43f, .59f)
            val material = if (i % 2 == 0) Material.CRYING_OBSIDIAN else Material.OBSIDIAN
            add(material to cuboid(at, rotation.rotateZ(if (i % 2 == 0) .14f else -.12f), size))
        }
    })

    fun fragments(type: MeteorType): List<Fragment> = when (type) {
        MeteorType.EMBER -> ember
        MeteorType.FROST -> frost
        MeteorType.VOID -> void
    }

    fun center(progress: Double): Vector3f {
        val t = progress.coerceIn(0.0, 1.0)
        return Vector3f(approach).mul(((1 - t) * (1 + .68 * t)).toFloat()).add(pivot)
    }

    fun fire(progress: Double) = center(progress).fma(1.05f, wakeDirection)
    fun smoke(progress: Double) = center(progress).fma(2.15f, wakeDirection)

    fun falling(type: MeteorType, progress: Double): List<Transformation> {
        val t = progress.coerceIn(0.0, 1.0)
        val remaining = (1 - t).toFloat()
        val spin = when (type) {
            MeteorType.EMBER -> Quaternionf().rotateY(remaining * 5.4f).rotateX(remaining * 3.2f)
            MeteorType.FROST -> Quaternionf().rotateY(remaining * 2.4f).rotateZ(-remaining * .57f)
            MeteorType.VOID -> Quaternionf().rotateY(-remaining * (4 * PI).toFloat())
        }
        val at = center(t)
        return fragments(type).map {
            val pose = it.sealed
            val offset = Vector3f(pose.translation).sub(pivot).rotate(spin).add(at)
            Transformation(offset, Quaternionf(spin).mul(pose.leftRotation), pose.scale, pose.rightRotation)
        }
    }

    // Camera-local translations share one anchor. The row stays face-on, even from the side or above.
    val prizePoses = listOf(
        prize(.00f, .06f, .74f),
        prize(-.625f, -.085f, .42f),
        prize(.625f, -.085f, .42f),
    )

    private fun prize(x: Float, y: Float, scale: Float) =
        Transformation(Vector3f(x, y, 0f), Quaternionf(), Vector3f(scale), Quaternionf(0f, 1f, 0f, 0f))

    private fun shell(x: Float, y: Float, z: Float, w: Float, h: Float, d: Float, roll: Float = 0f, yaw: Float = 0f) =
        cuboid(Vector3f(x, y, z).rotate(tilt).add(pivot), Quaternionf(tilt).rotateY(yaw).rotateZ(roll), Vector3f(w, h, d))

    private fun rock(x: Float, y: Float, z: Float, w: Float, h: Float, d: Float, roll: Float = 0f, yaw: Float = 0f) =
        cuboid(Vector3f(x, y, z), Quaternionf().rotateY(yaw).rotateZ(roll), Vector3f(w, h, d))

    // BlockDisplay rotates around the lower corner. Put the authored centre on the shared pivot first.
    fun cuboid(at: Vector3f, rotation: Quaternionf, size: Vector3f): Transformation {
        val corner = Vector3f(size).mul(-.5f).rotate(rotation).add(at)
        return Transformation(corner, rotation, size, Quaternionf())
    }
}
