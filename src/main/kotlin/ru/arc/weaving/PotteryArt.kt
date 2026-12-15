package ru.arc.weaving

import org.bukkit.Material
import org.bukkit.Material.*
import ru.arc.weaving.PotteryField.*
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.min
import kotlin.math.sin

private class Glaze(val clay: Material, val shade: Material, val belt: Material, val inside: Material)

private val glazes = arrayOf(
    Glaze(OXIDIZED_COPPER, DARK_PRISMARINE, CYAN_CONCRETE, CYAN_TERRACOTTA),
    Glaze(QUARTZ_BLOCK, LIGHT_BLUE_CONCRETE, WHITE_CONCRETE, LIGHT_BLUE_TERRACOTTA),
    Glaze(TERRACOTTA, RED_TERRACOTTA, ORANGE_TERRACOTTA, BROWN_TERRACOTTA),
    Glaze(BLUE_CONCRETE, BLACK_TERRACOTTA, BLUE_TERRACOTTA, BLACK_CONCRETE),
    Glaze(WHITE_TERRACOTTA, PINK_TERRACOTTA, PINK_CONCRETE, RED_TERRACOTTA),
    Glaze(HONEYCOMB_BLOCK, ORANGE_TERRACOTTA, YELLOW_TERRACOTTA, BROWN_TERRACOTTA),
    Glaze(GREEN_TERRACOTTA, DARK_PRISMARINE, LIME_TERRACOTTA, CYAN_TERRACOTTA),
    Glaze(PURPUR_BLOCK, PURPLE_TERRACOTTA, MAGENTA_TERRACOTTA, BLUE_TERRACOTTA),
)
private val accents = arrayOf(GOLD_BLOCK, BLUE_CONCRETE, WHITE_TERRACOTTA, RED_CONCRETE,
    CYAN_CONCRETE, BLACK_CONCRETE, OXIDIZED_COPPER, COPPER_BLOCK)

/** Diameters, shoulder position and open depth are independent of the player's seven-step adjustments. */
private class Form(
    val height: Double, val base: Double, val belly: Double, val shoulder: Double,
    val neck: Double, val lip: Double, val shoulderAt: Double, val depth: Double,
)

private val forms = arrayOf(
    Form(1.26, .39, .76, .68, .29, .41, .66, .113), // amphora
    Form(.72, .46, .74, .83, .90, .96, .77, .237), // bowl
    Form(1.05, .50, .79, .61, .38, .56, .61, .143), // jug
    Form(1.27, .57, .67, .54, .26, .35, .50, .094), // bottle
    Form(1.18, .43, .56, .39, .47, .77, .53, .151), // flared vase
    Form(.88, .53, .84, .77, .59, .66, .70, .149), // crock
)

internal const val POTTERY_WHEEL_BASE = 1.382

// Fit even the tallest/widest variation of each form inside its one native block.
// Fix scale per form so raising the neck or adding handles never shrinks the rest.
private val firedScales = floatArrayOf(.625f, .76f, .70f, .625f, .66f, .76f)

/** The shelf miniatures and both full-sized views use the same eleven levels. */
private class Profile(d: PotteryDesign) {
    val glaze = glazes[d[GLAZE]]
    val accent = accents[d[ACCENT]]
    val handles = d[HANDLES]
    val w: DoubleArray
    val y: DoubleArray

    init {
        val form = forms[d[SHAPE]]
        val h = form.height + (d[HEIGHT] - 3) * .098
        val base = form.base + (d[BASE] - 3) * .051
        val belly = form.belly + (d[BELLY] - 3) * .061
        val shoulder = form.shoulder + (d[SHOULDERS] - 3) * .059 + (belly - form.belly) * .19
        val neck = form.neck + (d[NECK] - 3) * .041
        val lip = form.lip + (d[RIM] - 3) * .047 + (neck - form.neck) * .18
        val foot = d[FOOT]
        val root = h * doubleArrayOf(.073, .116, .218, .171)[foot]
        val well = h * (1 - form.depth)
        val lower = (well - root) * form.shoulderAt
        val upper = well - root - lower
        y = doubleArrayOf(0.0, root * if (foot < 2) .50 else .28, root,
            root + lower * .15, root + lower * .37, root + lower * .76, root + lower,
            well - upper * .70, well - upper * .45, well, h * .955, h)
        w = doubleArrayOf(
            base * doubleArrayOf(.942, 1.074, 1.234, 1.298)[foot],
            base * doubleArrayOf(1.023, .85, .473, .71)[foot],
            base * .69 + belly * .31, base * .26 + belly * .74, belly,
            belly * .60 + shoulder * .40, shoulder, shoulder * .36 + neck * .64,
            neck * .83 + lip * .17, lip - min(.045, lip * .12), lip,
        )
        // Consecutive discs overlap vertically. Never leave their exposed side faces coplanar.
        for (i in 1..8) if (abs(w[i] - w[i - 1]) < .006) w[i] = w[i - 1] + .006
    }

    fun material(band: Int) = when (band) {
        0, 7 -> glaze.shade
        4 -> if (glaze.belt == accent) glaze.shade else glaze.belt
        10 -> accent
        else -> glaze.clay
    }

    fun middle(i: Int) = (y[i] + y[i + 1]) * .5
    fun height(i: Int) = y[i + 1] - y[i]
}

internal fun PotteryDesign.wheelProfile(): Pair<DoubleArray, DoubleArray> = Profile(this).let { it.w to it.y }

internal fun ExhibitFrame.fitFiredVessel(first: Int, scale: Float) {
    for (i in first until boxes.size) {
        val p = boxes[i]
        boxes[i] = p.copy(x = p.x * scale, y = p.y * scale, z = p.z * scale,
            width = p.width * scale, height = p.height * scale, depth = p.depth * scale, ticks = 0)
    }
}

internal fun PotteryDesign.drawVessel(f: ExhibitFrame, product: Boolean, phase: Double) = with(f) {
    val first = boxes.size
    val p = Profile(this@drawVessel)
    // The longest foot bar extends half the .012 overlap below the first course.
    val base = if (product) .006 else POTTERY_WHEEL_BASE
    for (i in 0..8) {
        // A slight spiral keeps overlapping facets apart, even with a straight neck or a very short foot.
        // The middle course stays square to the painted panels.
        val angle = phase + (i - 4) * PI / 180
        makerDisc("pot-$i", p.material(i), 0.0, base + p.middle(i), 0.0, p.w[i], p.height(i) + .012, angle, 4)
    }
    makerDisc("well", p.glaze.inside, 0.0, base + p.y[9], 0.0, p.w[9] - .027, .031, phase, 4)
    // Separate walls leave a real opening and a recessed floor, especially visible on the shallow bowl.
    for (i in 0..7) {
        val a = phase + i * PI / 4
        for (j in 9..10) {
            val diameter = p.w[j]
            val wall = min(.068, diameter * .15)
            val r = (diameter - wall) * .5
            val spout = if (this@drawVessel[SHAPE] == 2 && j == 10 && i == 7) diameter * .16 else 0.0
            box("lip-$j-$i", p.material(j), (r + spout * .47) * sin(a),
                base + p.middle(j) + spout * .12, (r + spout * .47) * cos(a),
                diameter * .414214, p.height(j) + .009 - i % 2 * .005, wall + spout,
                tilt = if (spout > 0) -.24 else 0.0, yaw = a, ticks = 4)
        }
    }
    p.handles(f, base, phase)
    p.paint(f, this@drawVessel[PATTERN], base, phase)
    if (product) fitFiredVessel(first, firedScales[this@drawVessel[SHAPE]])
}

private fun Profile.handles(f: ExhibitFrame, base: Double, phase: Double) {
    val style = handles
    if (style == 0) return
    val low = if (style < 3) 5 else 4
    val high = if (style < 3) 8 else 6
    val a = middle(low)
    val b = middle(high)
    val edge = (low..high).maxOf { w[it] } * .5
    val reach = min(.590, edge + if (style == 3) .115 else .18)
    val rise = b - a
    val bracket = style == 4
    val radius = doubleArrayOf(w[low] * .5 - .018, reach - .059, reach, reach, reach - .074, w[high] * .5 - .017)
    val levels = if (bracket) doubleArrayOf(a, a + rise * .027, a + rise * .18, b - rise * .18, b + rise * .031, b)
        else doubleArrayOf(a, a + rise * .085, a + rise * .37, b - rise * .12, b + rise * .124, b)
    for (side in 0 until if (style == 1) 1 else 2) {
        val theta = phase + if (side == 0) PI / 2 else -PI / 2
        for (i in 0..4) {
            val dr = radius[i + 1] - radius[i]
            val dy = levels[i + 1] - levels[i]
            val r = (radius[i + 1] + radius[i]) * .5
            val thickness = min(.059, rise * .36) + i * .004
            f.box("handle-$side-$i", if (i == 2) accent else glaze.shade,
                r * sin(theta), base + (levels[i + 1] + levels[i]) * .5, r * cos(theta),
                thickness, hypot(dr, dy) + .016, thickness, tilt = atan2(dr, dy), yaw = theta, ticks = 4)
        }
    }
}

private fun Profile.paint(f: ExhibitFrame, pattern: Int, base: Double, phase: Double) {
    if (pattern == 0) return
    val h = height(4)
    val width = w[4] * .414214
    val y = base + middle(4)
    if (pattern == 5) {
        for (side in intArrayOf(-1, 1)) {
            f.makerDisc("pinstripe-$side", accent, 0.0, y + side * h * .255, 0.0,
                w[4] + .019, h * .14 + .011, phase, 4)
        }
        return
    }
    for (i in 0..7) {
        val a = phase + i * PI / 4
        // Low handle mounts cover the two side panels of the painted band.
        if (handles >= 3 && (i == 2 || i == 6)) continue
        val r = w[4] * .5 + .003
        val size = min(h, width) * .60
        val even = i % 2 == 0
        fun brush(
            id: String, dx: Double, dy: Double, width: Double, height: Double,
            roll: Double = 0.0, ink: Material = accent, lift: Double = 0.0,
        ) {
            f.box("$id-$i", ink, (r + lift) * sin(a) + dx * cos(a), y + dy,
                (r + lift) * cos(a) - dx * sin(a), width, height, .021, roll = roll, yaw = a, ticks = 4)
        }
        when (pattern) {
            1 -> {
                brush("gem", 0.0, 0.0, size, size, PI / 4)
                if (even) brush("glint", 0.0, 0.0, size * .47, size * .47, PI / 4, glaze.shade, .008)
            }
            2 -> brush("wave", 0.0, 0.0, hypot(width * .86, h * .65), min(h, width) * .24,
                (if (even) 1 else -1) * atan2(.65 * h, width * .86))
            3 -> if (even) {
                val petal = min(h * .66, width * .63)
                brush("bud", 0.0, h * .09, petal * .29, h * .65, ink = glaze.shade, lift = .005)
                for (s in intArrayOf(-1, 1)) {
                    brush("petal-$s", s * petal * .36, -h * .07, petal * .32, petal, -s * .58, lift = s * .002)
                }
            }
            4 -> if (even) {
                brush("step", 0.0, 0.0, width * .15, h * .61, lift = .005)
                for (s in intArrayOf(-1, 1)) {
                    brush("meander-$s", s * width * .21, s * h * .25, width * .49, h * .19)
                }
            }
        }
    }
}

/** At most 18 static blocks on a shelf. Flatten the cross-section, keep the outline, glaze and handle count. */
internal fun PotteryDesign.drawSmallVessel(
    f: ExhibitFrame, key: String, x: Double, y: Double, z: Double, scale: Double,
) {
    val p = Profile(this)
    for (i in 0..10) {
        if (i == 7) continue
        val bottom = if (i == 0) 0.0 else p.y[if (i == 8) 7 else i] - .004
        val top = p.y[i + 1]
        val width = p.w[i] * scale
        f.box("$key-body-$i", p.material(i), x, y + (top + bottom) * .5 * scale, z,
            width * .91, (top - bottom) * scale, width * .67)
    }
    f.box("$key-mouth", p.glaze.inside, x, y + p.y.last() * scale, z,
        p.w.last() * scale * .73, .01 * scale, p.w.last() * scale * .52)
    if (this[PATTERN] > 0) {
        val size = min(p.w[4] * .44, p.height(4)) * .60 * scale
        f.box("$key-emblem", p.accent, x, y + p.middle(4) * scale, z + p.w[4] * .335 * scale,
            size, size, .027 * scale, roll = PI / 4)
    }
    val style = this[HANDLES]
    if (style == 0) return
    val low = if (style < 3) 5 else 4
    val high = if (style < 3) 8 else 6
    val reach = min(.584, (low..high).maxOf { p.w[it] } * .455 + .16)
    for (side in 0 until if (style == 1) 1 else 2) {
        val sign = if (side == 0) 1 else -1
        for (i in intArrayOf(low, high)) {
            val start = p.w[i] * .44
            f.box("$key-join-$side-$i", p.glaze.shade, x + sign * (start + reach) * .5 * scale,
                y + p.middle(i) * scale, z, (reach - start) * scale, .062 * scale, .068 * scale)
        }
        f.box("$key-grip-$side", p.accent, x + sign * reach * scale,
            y + (p.middle(low) + p.middle(high)) * .5 * scale, z, .055 * scale,
            (p.middle(high) - p.middle(low) + .038) * scale, .059 * scale)
    }
}
