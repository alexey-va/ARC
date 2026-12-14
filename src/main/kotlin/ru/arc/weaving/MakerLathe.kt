package ru.arc.weaving

import org.bukkit.Material.*
import org.bukkit.Sound
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

/** Carve one spindle left to right, then use the same eight cuts on all four legs. */
internal class MakerLathe : MakerBench("t1-", "Столик на точёных ножках", "00000000") {
    override val faceZ = .13
    override val hint = "ЛКМ по дереву — резать · ПКМ — вернуть слой"
    override val workSound get() = Sound.BLOCK_WOOD_HIT
    override val cost = "4 еловые и 2 дубовые доски"
    override fun supplies() = mapOf(SPRUCE_PLANKS to 4, OAK_PLANKS to 2)
    override fun valid(value: String) = value.length == 8 && value.all { it in '0'..'3' }
    override val missing get() = when (profile.count { it != '0' }) {
        0 -> "ЛКМ по заготовке · Вверху образец"
        1 -> "ЛКМ · Сними слой ещё в одном месте"
        else -> null
    }
    override val sample = "13201321"
    private var cursor = 3

    override fun resetTool() {
        cursor = 3
    }

    override fun edit(left: Boolean, x: Double, y: Double, z: Double, now: Long): String {
        if (x !in -.851.. .851 || y < 1.15) return "ЛКМ по заготовке · Вверху образец"
        cursor = ((x + .8) / .2).toInt().coerceIn(0, 7)
        val depth = profile[cursor].digitToInt() + if (left) 1 else -1
        if (depth !in 0..3) return if (left) "Тоньше нельзя · ПКМ вернёт слой" else "ЛКМ по дереву · Снять слой"
        profile = profile.replaceRange(cursor, cursor + 1, depth.toString())
        turn(now)
        val remaining = sample[cursor].digitToInt() - depth
        val cue = when {
            profile == sample -> "Образец повторён"
            remaining > 0 -> "До образца ещё $remaining"
            remaining < 0 -> "Глубже образца на ${-remaining}"
            else -> "Прорезь по образцу"
        }
        return if (missing == null) "$cue · ПКМ по золоту — закрепить" else "$cue · Перемести резец"
    }

    override fun draw(f: ExhibitFrame) = with(f) {
        if (product) {
            table()
            return@with
        }
        makerWorktop(STRIPPED_DARK_OAK_WOOD, STRIPPED_SPRUCE_WOOD)
        stamp()
        // The silhouette above the spindle is a guide, never a compulsory preset.
        box("guide-back", WARPED_PLANKS, 0, 2.295, -.423, 1.845, .539, .091)
        for (s in listOf(-1, 1)) {
            box("guide-post$s", STRIPPED_DARK_OAK_WOOD, s * .958, 1.86, -.411, .097, 1.54, .125)
            box("guide-trim$s", COPPER_BLOCK, 0, 2.295 + s * .272, -.403, 2.064, .045, .144)
            box("stock$s", OXIDIZED_COPPER, s * 1.077, 1.457, -.073, .332, .731, .612)
            box("cap$s", WAXED_WEATHERED_COPPER, s * 1.077, 1.826, -.073, .301, .13, .533)
            box("chuck$s", POLISHED_BLACKSTONE, s * .895, 1.667, -.048, .175, .318, .318,
                tilt = phase, ticks = 4)
            box("clamp$s", COPPER_BLOCK, s * .82, 1.667, -.048, .076, .284, .284,
                tilt = phase, ticks = 4)
        }
        box("shaft", STRIPPED_SPRUCE_WOOD, 0, 1.667, -.048, 1.707, .127, .127, tilt = phase, ticks = 4)
        for (i in 0..7) {
            val x = -.7 + i * .2
            val guideWidth = .336 - sample[i].digitToInt() * .061
            box("guide$i", if (profile[i] == sample[i]) GOLD_BLOCK else STRIPPED_BIRCH_WOOD,
                x, 2.298, -.361, .196, guideWidth, .039)
            val diameter = .416 - profile[i].digitToInt() * .071
            for (j in 0..2) {
                box("stock-billet-$i-$j", STRIPPED_OAK_WOOD, x, 1.667, -.048, .197 - j * .004,
                    diameter, diameter * .57735, tilt = phase + j * PI / 3, ticks = 4)
            }
        }
        // The tip meets the near face at the actual depth of the selected cut.
        val x = -.7 + cursor * .2
        val contact = -.048 + (.416 - profile[cursor].digitToInt() * .071) / 2
        box("rail", POLISHED_BLACKSTONE, 0, 1.238, .377, 1.969, .135, .111)
        for (s in listOf(-1, 1)) box("foot$s", COPPER_BLOCK, s * .884, 1.157, .377, .127, .145, .203)
        box("slide", COPPER_BLOCK, x, 1.26, .377, .214, .18, .208, ticks = 4)
        box("tool-rest", POLISHED_BLACKSTONE, x, 1.424, .367, .094, .252, .106, ticks = 4)
        beam("chisel", IRON_BLOCK, x, 1.667, contact - .008, x, 1.487, .459, .052, ticks = 4)
        beam("handle", STRIPPED_MANGROVE_WOOD, x, 1.493, .45, x, 1.404, .59, .094, ticks = 4)

        box("pin", COPPER_BLOCK, -1.085, 1.591, .319, .123, .123, .224)
        for (i in 0..7) {
            val theta = phase + i * PI / 4
            box("flywheel$i", CUT_COPPER, -1.085 + .249 * cos(theta), 1.591 + .249 * sin(theta),
                .379, .055, .23, .068 + i % 2 * .006, roll = theta, ticks = 4)
        }
        for (i in 0..1) box("spoke$i", STRIPPED_DARK_OAK_WOOD, -1.085, 1.591, .375,
            .461, .048, .05 + .006 * i, roll = phase + i * PI / 2, ticks = 4)
        box("knob", STRIPPED_SPRUCE_WOOD, -1.085 + .248 * cos(phase), 1.591 + .248 * sin(phase),
            .494, .074, .074, .196, roll = phase, ticks = 4)
    }

    private fun ExhibitFrame.table() {
        for (s in listOf(-1, 1)) for (t in listOf(-1, 1)) {
            val x = s * 1.119
            val z = t * .392
            val key = "leg-$s-$t"
            box("$key-base", STRIPPED_DARK_OAK_WOOD, x, .053, z, .29, .106, .29)
            box("$key-pin", STRIPPED_SPRUCE_WOOD, x, .708, z, .096, 1.244, .096)
            for (i in 0..7) {
                val diameter = .304 - profile[i].digitToInt() * .049
                val wood = if (i == 0 || i == 7) STRIPPED_SPRUCE_WOOD else STRIPPED_OAK_WOOD
                for (j in 0..2) box("$key-$i-$j", wood, x, .171 + i * .15, z,
                    diameter, .147 - j * .004, diameter * .57735, yaw = j * PI / 3)
            }
        }
        box("stretcher", STRIPPED_SPRUCE_WOOD, 0, 1.164, 0, 2.309, .216, .715)
        box("apron", STRIPPED_DARK_OAK_WOOD, 0, 1.311, 0, 2.623, .115, 1.132)
        box("top", OAK_PLANKS, 0, 1.419, 0, 2.782, .114, 1.212)
        box("runner", WARPED_PLANKS, 0, 1.481, 0, .725, .02, 1.227)
        for (s in listOf(-1, 1)) {
            box("runner-border$s", STRIPPED_BIRCH_WOOD, s * .314, 1.493, 0, .049, .008, 1.232)
            box("stretcher$s", STRIPPED_DARK_OAK_WOOD, s * 1.119, .304, 0, .095, .063, .735)
        }
    }
}
