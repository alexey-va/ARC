package ru.arc.onboarding

import org.bukkit.util.Transformation
import org.joml.Quaternionf
import org.joml.Vector3f
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt

/** Centre in world X/Z and relative to the grid in Y. Only pulsing transforms change between poses. */
internal data class WallPanel(
    val x: Double,
    val y: Double,
    val z: Double,
    val rgb: Int,
    val alpha: Int,
    val transform: Transformation,
    val pulse: Boolean = false,
)

private const val WALL_HEIGHT = 3.10
private data class WallColors(val ink: Int, val base: Int, val line: Int, val trim: Int, val light: Int, val glass: Int)
private val protectedWall = WallColors(0x064c49, 0x04df84, 0x56ffae, 0x93ffc2, 0xeaffd6, 0x17ea95)
private val neighborWall = WallColors(0x781c34, 0xff4846, 0xff6859, 0xffac86, 0xffdfb4, 0xff443b)

private fun panel(
    x: Double, y: Double, z: Double, yaw: Double,
    width: Double, height: Double, rgb: Int, alpha: Int,
    tilt: Double = 0.0, pulse: Boolean = false,
): WallPanel {
    // The background of a single space is 5 x 10 pixels, centred half a pixel to the right of the anchor.
    val rotation = Quaternionf().rotationY(-yaw.toFloat()).rotateZ(tilt.toFloat())
    val scale = Vector3f(width.toFloat() / .125f, height.toFloat() / .25f, 1f)
    val offset = rotation.transform(Vector3f(-.0125f, -.125f, 0f).mul(scale))
    return WallPanel(x, y, z, rgb, alpha, Transformation(offset, rotation, scale, Quaternionf()), pulse)
}

/** One chunk edge. Keep the raised layers on the viewer's side without reversing the world-space pattern. */
internal fun claimWallSpan(
    edge: GuideEdge,
    red: Boolean,
    positiveSide: Boolean,
    detailed: Boolean,
    startCorner: Boolean,
    endCorner: Boolean,
): List<WallPanel> = buildList {
    val colors = if (red) neighborWall else protectedWall
    val side = if (positiveSide) 1.0 else -1.0
    val yaw = if (edge.alongX) (if (positiveSide) 0.0 else PI) else -side * PI / 2
    fun strip(at: Double, y: Double, w: Double, h: Double, color: Int, alpha: Int, layer: Int = 0, tilt: Double = 0.0) {
        val depth = side * layer * (if (detailed) .004 else .005)
        val x = edge.x + if (edge.alongX) at else depth
        val z = edge.z + if (edge.alongX) depth else at
        add(panel(x, y, z, yaw, w, h, color, alpha, tilt))
    }

    if (detailed) {
        strip(8.0, WALL_HEIGHT / 2, 16.0, WALL_HEIGHT, colors.glass, 30)
        strip(8.0, .31, 16.0, .62, colors.base, 23, 1)
        strip(8.0, .15, 16.0, .30, colors.base, 44, 2)
        strip(8.0, WALL_HEIGHT - .078, 16.0, .158, colors.base, 38, 1)
        strip(8.0, WALL_HEIGHT + .008, 16.0, .078, colors.ink, 205, 2)
        strip(8.0, WALL_HEIGHT + .012, 16.0, .044, colors.trim, 255, 3)
        strip(8.0, .077, 16.0, .153, colors.ink, 220, 3)
        strip(8.0, .084, 16.0, .116, colors.line, 255, 4)
        strip(8.0, .087, 16.0, .043, colors.light, 255, 5)

        for (at in 2..14 step 2) {
            val height = if (at == 8) .42 else if (at % 4 == 0) .24 else .13
            strip(at.toDouble(), .156 + height / 2, .062, height, colors.trim, 201, 4)
        }
        if (red) {
            val tilt = (if (edge.alongX) -side else side) * PI / 5
            for (at in 2..14 step 3) strip(at.toDouble(), 1.56, .155, 3.55, 0xff6457, 73, 2, tilt)
        } else {
            fun reflection(at: Double, h: Double) {
                strip(at, .095 + h / 2, .075, h, colors.line, 52, 2)
                strip(at + .11, .11 + h * .26, .10, h * .52, colors.line, 43, 2)
            }
            reflection(1.35, 1.04)
            reflection(10.8, .88)
            strip(4.1, WALL_HEIGHT / 2, .13, WALL_HEIGHT, colors.trim, 28, 2)
            strip(8.85, WALL_HEIGHT / 2, .13, WALL_HEIGHT, colors.trim, 28, 2)
        }
    } else {
        strip(8.0, WALL_HEIGHT / 2, 16.0, WALL_HEIGHT, if (red) colors.glass else 0x0ffa9b, 54)
        strip(8.0, 3.08, 16.0, .245, if (red) colors.trim else 0x8dffc1, 255, 3)
        strip(8.0, .165, 16.0, .32, if (red) colors.line else 0x54ffaf, 255, 3)
    }

    fun corner(end: Double, inward: Double) {
        if (detailed) {
            strip(end + inward * .048, WALL_HEIGHT / 2, .096, WALL_HEIGHT, colors.trim, 170, 3)
            for (top in listOf(false, true)) {
                val y = if (top) WALL_HEIGHT - .205 else .29
                strip(end + inward * .40, y, .54, .07, colors.light, 245, 6)
                strip(end + inward * .17, y + (if (top) -.18 else .18), .08, .36, colors.light, 245, 6)
            }
        } else {
            strip(end + inward * .13, WALL_HEIGHT / 2, .26, WALL_HEIGHT, if (red) colors.trim else 0xabffcb, 255, 4)
        }
    }
    if (startCorner) corner(0.0, 1.0)
    if (endCorner) corner(16.0, -1.0)
}

/** Yaw is the angle in radians of the panel's right vector in X/Z. Its front normal is (-sin, cos). */
internal fun claimWallJewel(
    x: Int,
    z: Int,
    red: Boolean,
    yaw: Double,
    detailed: Boolean,
    expanded: Boolean,
): List<WallPanel> = buildList {
    val colors = if (red) neighborWall else protectedWall
    val rightX = cos(yaw)
    val rightZ = sin(yaw)
    val size = if (!detailed) 1.0 else if (red) .58 else .81
    val mid = if (detailed) 1.61 else 1.59
    fun mark(
        u: Double, v: Double, w: Double, h: Double, color: Int, alpha: Int, layer: Int,
        tilt: Double = PI / 4, pulse: Boolean = false,
    ) {
        val depth = sqrt(2.0) * (if (detailed) .095 + .006 * layer else .03 + .03 * layer)
        val scale = if (pulse && expanded) size * 1.07 else size
        add(panel(
            x + rightX * u * size - rightZ * depth, mid + v * size, z + rightZ * u * size + rightX * depth,
            yaw, w * scale, h * scale, color, alpha, tilt, pulse,
        ))
    }
    fun diamond(width: Double, color: Int, alpha: Int, layer: Int) =
        mark(0.0, 0.0, width, width, color, alpha, layer, pulse = detailed)

    if (!detailed) {
        diamond(1.26, if (red) colors.ink else 0x006e49, 255, 1)
        diamond(.86, if (red) colors.base else 0xb0ffdb, 255, 2)
        if (red) mark(0.0, 0.0, .82, .18, colors.light, 255, 3, 0.0)
        return@buildList
    }
    if (red) {
        diamond(.82, colors.ink, 250, 1)
        diamond(.73, colors.base, 255, 2)
        diamond(.59, 0x962733, 246, 3)
        mark(0.0, 0.0, .57, .125, colors.light, 255, 4, 0.0, pulse = true)
    } else {
        diamond(.69, colors.ink, 238, 1)
        diamond(.63, colors.line, 255, 2)
        diamond(.51, 0x086751, 255, 3)
        diamond(.36, 0x25d993, 250, 4)
        diamond(.205, colors.light, 255, 5)
        fun glint(u: Double, v: Double, w: Double) {
            mark(u, v, w * .36, w * 1.35, colors.light, 255, 3, 0.0)
            mark(u, v, w, w * .38, colors.light, 255, 4, 0.0)
        }
        glint(-.51, .34, .15)
        glint(.48, -.29, .12)
    }
    mark(0.0, .674, .115, .115, colors.trim, 255, 3)
    mark(0.0, -.674, .115, .115, colors.trim, 255, 3)
}
