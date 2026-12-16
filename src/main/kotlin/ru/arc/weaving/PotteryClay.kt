package ru.arc.weaving

import org.bukkit.Material.*
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.min
import kotlin.math.sin

private val lump = doubleArrayOf(.46, .56, .67, .74, .78, .76, .70, .61, .49, .35, .20)
private val pressed = doubleArrayOf(.59, .72, .81, .87, .91, .88, .81, .73, .63, .51, .38)
private val open = doubleArrayOf(.59, .65, .71, .76, .79, .78, .75, .70, .65, .58, .63)

/** The public wheel fires through the personal panel. Only home workbenches have a gold stamp. */
internal fun ExhibitFrame.studioWheel(design: PotteryDesign, phase: Double, clayStep: Int? = null): ClayMark? {
    potteryWheelBody(phase)
    if (clayStep != null) return design.drawClay(this, clayStep, phase)
    design.drawVessel(this, false, phase)
    return null
}

/** One contact on the turning workpiece. Its face is also the centre of the server's aiming plane. */
internal data class ClayMark(val x: Double, val y: Double, val z: Double) {
    fun draw(f: ExhibitFrame) {
        fun diamond(key: String, mat: org.bukkit.Material, size: Double, depth: Double) =
            f.box(key, mat, x, y, z + depth, size, size, .018, roll = PI / 4, lit = true, ticks = 4)
        diamond("touch-shadow", BLACK_TERRACOTTA, .184, -.026)
        diamond("touch-gold", GOLD_BLOCK, .151, -.012)
        diamond("touch-light", OCHRE_FROGLIGHT, .077, .0)
        f.focus = "touch-gold"
    }
}

/** Reuse the finished vessel's levels and display keys so the same clay rises into its final shape. */
internal fun PotteryDesign.drawClay(f: ExhibitFrame, step: Int, phase: Double): ClayMark {
    val (width, y) = wheelProfile()
    val height = y.last()
    val lift = when (step) {
        0 -> .35
        1 -> .265
        2 -> .32
        3 -> .32 + (height - .32) * .38
        4 -> .32 + (height - .32) * .76
        else -> height
    }
    for (i in width.indices) {
        val pull = when (step) {
            0, 1 -> 0.0
            2 -> if (i < 3) .58 else .0
            3 -> if (i < 5) .93 else .25
            4 -> if (i < 7) 1.0 else .60
            else -> if (i < 9) 1.0 else .91
        }
        val raw = when (step) { 0 -> lump; 1 -> pressed; else -> open }
        width[i] = raw[i] + (width[i] - raw[i]) * pull
        val profile = y[i] / height
        val even = i / 11.0
        y[i] = lift * (even + (profile - even) * (step / 5.0))
    }
    y[11] = lift
    fun center(i: Int) = POTTERY_WHEEL_BASE + (y[i] + y[i + 1]) / 2
    for (i in 0..8) {
        val material = if (i == 0) BROWN_TERRACOTTA else TERRACOTTA
        f.makerDisc("pot-$i", material, 0.0, center(i), 0.0, width[i], y[i + 1] - y[i] + .012,
            phase + (i - 4) * PI / 180, 4)
    }
    if (step < 2) {
        for (i in 9..10) f.makerDisc("cap-$i", TERRACOTTA, 0.0, center(i), 0.0, width[i],
            y[i + 1] - y[i] + .012, phase + (i - 4) * PI / 180, 4)
    } else {
        f.makerDisc("well", BROWN_TERRACOTTA, 0.0, POTTERY_WHEEL_BASE + y[9], 0.0,
            width[9] - .027, .031, phase, 4)
        for (i in 0..7) {
            val a = phase + i * PI / 4
            for (j in 9..10) {
                val wall = min(.068, width[j] * .15)
                val r = (width[j] - wall) * .5
                f.box("lip-$j-$i", if (j == 9) TERRACOTTA else ORANGE_TERRACOTTA,
                    r * sin(a), center(j), r * cos(a), width[j] * .414214,
                    y[j + 1] - y[j] + .009 - i % 2 * .005, wall, yaw = a, ticks = 4)
            }
        }
    }

    // The turn carries each mark along a short arc. Opposite sides require a fresh aim, even on a bowl.
    val level = when (step) { 0 -> 3; 1 -> 5; 2 -> 4; 3 -> 6; 4 -> 7; else -> 10 }
    val side = if (step % 2 == 0) -1 else 1
    val radius = width[level] / 2
    val arc = side * .56 + .16 * sin(phase)
    val x = side * .07 + radius * sin(arc) * .74
    val front = radius * cos(arc) + .086
    // At a narrow neck the octagonal shoulder can project past the thumb, especially mid-turn.
    val z = if (step == 4) maxOf(front, width[6] * .542 + .02) else front
    return ClayMark(x, center(level), z).also { it.draw(f) }
}
