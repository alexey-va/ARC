package ru.arc.weaving

import org.bukkit.Material
import org.bukkit.Material.*
import org.bukkit.Sound
import kotlin.math.PI
import kotlin.math.abs

internal fun gothicExhibit(n: Int): Exhibit = when (n) {
    25 -> GothicWindow()
    26 -> GothicStasis()
    27 -> GothicCouncil()
    28 -> GothicScribe()
    30 -> GothicDock()
    31 -> GothicOaths()
    32 -> GothicGuards()
    else -> error("Unknown gothic exhibit $n")
}

internal fun gothicEase(x: Double): Double = x.coerceIn(0.0, 1.0).let { it * it * (3 - 2 * it) }

internal class GothicWindow : Exhibit() {
    override val metal = true
    override val publicUse = true
    override val hint = "Оставь перед окнами пол 5×2 · ПКМ покажет полдень"
    private var daylight = 0.0
    private var clear = true
    private var shining = true
    private var checkAt = 0L
    private var preview: Long? = null

    override fun load(c: ExhibitContext) {
        clear = hasFloor(c)
        daylight = sunlight(c.base.world.time)
        shining = c.base.world.time !in 13300L..22800L
        checkAt = c.now + 20
    }

    private fun hasFloor(c: ExhibitContext): Boolean {
        val world = c.base.world
        if (c.base.y <= world.minHeight) return false
        for (z in 1..2) for (x in -2..2) {
            val p = c.at(x, 0, z)
            if (!world.isChunkLoaded(p.blockX shr 4, p.blockZ shr 4)) return false
            val space = p.block
            if (!space.type.isAir) return false
            val support = space.getRelative(0, -1, 0)
            if (!support.type.isSolid || abs(support.boundingBox.maxY - c.base.y) > .001) return false
        }
        return true
    }

    override fun click(c: ExhibitContext, a: ExhibitClick) {
        clear = hasFloor(c)
        if (!clear) return c.tell(a.player, "Освободи пол 5×2 перед витражом")
        if (preview == null) {
            shining = true
            preview = c.now
            c.sound(Sound.BLOCK_AMETHYST_BLOCK_CHIME, 1.35f)
        }
        c.tell(a.player, "Посмотри на пол · в полдень крылья сходятся")
    }

    override fun tick(c: ExhibitContext): Boolean {
        val before = clear && shining
        if (c.now >= checkAt) {
            clear = hasFloor(c)
            checkAt = c.now + 20
        } else if (preview == null) return false
        val age = preview?.let { c.now - it }
        if (age != null && age >= 112) preview = null
        val show = if (age == null) 0.0 else gothicEase(minOf(age, 112 - age) / 22.0)
        val next = sunlight(c.base.world.time) * (1 - show)
        shining = preview != null || c.base.world.time !in 13300L..22800L
        val changed = before != (clear && shining) || clear && shining && next != daylight
        daylight = next
        return changed
    }

    override fun draw(f: ExhibitFrame) {
        f.box("sill", POLISHED_BLACKSTONE_BRICKS, 0, 1.07, -.15, 4.86, .18, .67)
        f.box("sill-edge", GOLD_BLOCK, 0, 1.14, .20, 4.66, .044, .044)
        for (i in -1..1) {
            val x = i * 2.19
            if (i != 0) {
                f.box("foot$i", CHISELED_DEEPSLATE, x, .584, -.14, .50, .912, .74)
                f.box("foot-cap$i", NETHERITE_BLOCK, x, .112, -.14, .607, .224, .90)
            }
            f.box("post$i", POLISHED_DEEPSLATE, x, 2.38, -.20, .238, 2.58, .48)
            f.box("flute$i", POLISHED_BLACKSTONE, x, 2.38, .06, .147, 2.48, .182)
            f.box("reed$i", GOLD_BLOCK, x, 2.38, .167, .027, 2.39, .037)
            f.box("capital$i", CHISELED_POLISHED_BLACKSTONE, x, 3.60, -.121, .363, .246, .579)
            f.box("crown$i", GOLD_BLOCK, x, 3.735, -.121, .336, .047, .521)
            f.box("pinnacle$i", POLISHED_DEEPSLATE, x, 3.976, -.136, .105, .463, .20)
            f.box("finial$i", GOLD_BLOCK, x, 4.23, -.137, .138, .138, .162, roll = PI / 4)
        }
        for (side in listOf(-1, 1)) lancet(f, side)
        if (clear && shining) projection(f, daylight, if (preview == null) 18 else 4)
    }

    // Positive and negative offsets move the light east and west. Leave a short noon
    // alignment window so the two halves meet even when the display skips tick 6000.
    internal fun sunlight(time: Long): Double {
        val d = Math.floorMod(time, 24000L) - 6000L
        val phase = if (d > 12000) d - 24000 else d
        return (if (phase < 0) -1 else 1) * ((abs(phase) - 90) / 5960.0).coerceIn(0.0, 1.0)
    }

    private fun lancet(f: ExhibitFrame, side: Int) {
        val center = 1.095 * side
        val blue = if (side > 0) BLUE_CONCRETE else CYAN_CONCRETE
        val ruby = if (side > 0) RED_CONCRETE else PURPLE_CONCRETE
        f.box("glass$side", blue, center, 2.38, -.297, 1.966, 2.469, .093, lit = true)
        f.box("rose$side", ruby, center, 3.60, -.291, 1.438, 1.438, .117, roll = PI / 4, lit = true)
        for (s in listOf(-1, 1)) {
            val k = "$side-$s"
            val x = center + s * 1.077
            val dz = s * .003
            f.beam("arch$k", NETHERITE_BLOCK, x, 3.596, -.103 + dz, center, 4.853, -.103 + dz, .202)
            f.beam("line$k", GOLD_BLOCK, x - s * .12, 3.616, .026 + dz, center, 4.732, .026 + dz, .039)
            f.box("border$k", ruby, center + s * .827, 2.377, -.22, .224, 2.409, .091, lit = true)
            f.box("lead$k", POLISHED_BLACKSTONE, center + s * .676, 2.39, -.13, .052, 2.475, .121)
            f.beam("tracery$k", POLISHED_BLACKSTONE, center + s * .673, 3.6, -.132 + dz, center, 4.32, -.132 + dz, .067)
            for (j in 0..1) {
                val y = 1.74 + j * 1.127
                val z = -.144 + j * .016 + dz
                f.beam("lozenge$k-$j", POLISHED_BLACKSTONE, center + s * .666, y, z,
                    center, y + .565, z, .066)
                f.beam("lozenge-b$k-$j", POLISHED_BLACKSTONE, center + s * .666, y, z + .003,
                    center, y - .565, z + .003, .066)
            }
        }
        for (j in 0..1) {
            val y = 1.74 + j * 1.127
            f.box("gem$side-$j", if (j == 0) ruby else LIGHT_BLUE_CONCRETE, center, y, -.171,
                .59, .59, .132, roll = PI / 4, lit = true)
            f.box("star$side-$j", GOLD_BLOCK, center, y, -.061, .165, .165, .104, roll = PI / 4, lit = true)
        }
        f.box("oculus$side", NETHERITE_BLOCK, center, 3.786, -.142, .57, .57, .16, roll = PI / 4)
        f.box("halo$side", ORANGE_CONCRETE, center, 3.786, -.046, .447, .447, .093, roll = PI / 4, lit = true)
        f.box("sun$side", OCHRE_FROGLIGHT, center, 3.786, .019, .254, .254, .074, lit = true)
    }

    internal fun projection(f: ExhibitFrame, offset: Double, ticks: Int = 4) {
        val gap = abs(offset) * .427
        for (s in listOf(-1, 1)) {
            val dx = s * gap + offset * .233
            val colours = if (s > 0) listOf(RED_STAINED_GLASS, ORANGE_STAINED_GLASS, BLUE_STAINED_GLASS)
                else listOf(PURPLE_STAINED_GLASS, CYAN_STAINED_GLASS, LIGHT_BLUE_STAINED_GLASS)
            for (j in 0..2) {
                f.box("light-pane$s-$j", colours[j], dx + s * (.363 + j * .554), .014 + .002 * j,
                    1.452, .498, .013, 1.555 - .203 * j, yaw = -.079 * s, lit = true, ticks = ticks)
            }
            fun gold(name: String, x: Double, z: Double, w: Double, d: Double, angle: Double = 0.0,
                     y: Double = .036, material: Material = GOLD_BLOCK) {
                f.box("light-$name$s", material, dx + s * x, y, z, w, .006, d,
                    yaw = angle * s, lit = true, ticks = ticks)
            }
            gold("breast", .121, 1.51, .242, .52, y = .043)
            gold("tail", .128, 1.946, .151, .545, .18, .034)
            gold("plume", .263, 1.965, .106, .399, .402, .039)
            gold("neck", .188, 1.13, .155, .512, -.484, .041)
            gold("head", .321, .868, .333, .193, y = .046)
            gold("crest", .238, .79, .273, .075, -.273, .051)
            gold("beak", .527, .872, .191, .098, -.121, .040)
            gold("hook", .608, .933, .063, .142, -.31, .035)
            if (s > 0) gold("eye", .370, .855, .064, .064, y = .057, material = BLACK_CONCRETE)
            gold("wing", .982, 1.215, 1.527, .163, .067, .055)
            gold("covert", .944, 1.376, 1.473, .197, -.042, .049)
            for (i in 0..5) {
                val len = .479 + i * .093
                gold("quill-$i-", .351 + .233 * i, 1.275 + len * .442, .185, len, .149, .031)
            }
        }
    }
}
