package ru.arc.weaving

import org.bukkit.Material.*
import org.bukkit.Sound
import kotlin.math.abs
import kotlin.math.floor
import kotlin.math.roundToInt

internal object SalonKeys {
    const val STEP = .168
    const val SEAT_X = .76
    const val SEAT_Y = .64
    const val SEAT_Z = 1.08
    val whites = listOf(0, 2, 4, 5, 7, 9, 11, 12, 14, 16, 17, 19, 21, 23)

    fun note(x: Double, z: Double): Int {
        val key = x / STEP + whites.size / 2
        val edge = key.roundToInt()
        if (edge in 1 until whites.size && whites[edge] - whites[edge - 1] == 2 &&
            z < .385 && abs(key - edge) <= .34
        ) return whites[edge] - 1
        return whites[floor(key).toInt().coerceIn(whites.indices)]
    }
}

internal class SalonPiano : SalonPerformance(24) {
    override val metal = true
    override val faceZ = .357
    override val tableY = 1.25
    override val hint = "ПКМ по клавишам · ЛКМ по нотам записывает дуэт"
    private val pressedAt = LongArray(24) { -100 }

    override fun click(c: ExhibitContext, a: ExhibitClick) {
        when {
            a.z > 1.0 || a.y < .85 && !a.player.isInsideVehicle -> {
                val x = if (a.x < 0) -SalonKeys.SEAT_X else SalonKeys.SEAT_X
                val seated = c.sit(a.player, x, SalonKeys.SEAT_Y, SalonKeys.SEAT_Z)
                c.tell(a.player, if (!seated) "Проверь, свободна ли банкетка" else
                    if (x < 0) "Бас слева · ПКМ по клавишам" else "Мелодия справа · ПКМ по клавишам")
            }
            a.y > 1.51 || abs(a.x) > 1.19 -> control(c, a)
            else -> {
                val key = SalonKeys.note(a.x, a.z)
                play(c, a, key)
                if (!score.playing && !score.recording) c.tell(a.player, "По нотам · ЛКМ записать, ПКМ повторить")
            }
        }
    }

    override fun perform(c: ExhibitContext, action: Int) {
        motion(c, 9)
        pressedAt[action] = c.now
        c.sound(Sound.BLOCK_NOTE_BLOCK_HARP, pitch(action), .68f)
        if (action < 12) c.sound(Sound.BLOCK_NOTE_BLOCK_BASS, pitch(action + 12), .36f)
    }

    override fun draw(f: ExhibitFrame) = with(f) {
        box("fallboard", BLACK_CONCRETE, 0, 1.205, -.21, 2.84, .39, .79)
        box("bed", NETHERITE_BLOCK, 0, 1.115, .367, 2.78, .123, .49)
        box("key-lip", GOLD_BLOCK, 0, 1.107, .616, 2.76, .025, .02)
        box("felt", RED_WOOL, 0, 1.32, .178, 2.43, .06, .054)
        box("rail", NETHERITE_BLOCK, 0, 1.392, .166, 2.65, .103, .125)
        box("rail-line", GOLD_BLOCK, 0, 1.402, .231, 2.55, .019, .025)
        for (s in listOf(-1, 1)) {
            val x = s * 1.285
            box("leg$s", BLACK_CONCRETE, x, .558, .187, .13, .872, .19)
            box("shoulder$s", NETHERITE_BLOCK, x, .935, .187, .196, .228, .24)
            box("ferrule$s", GOLD_BLOCK, x, .159, .187, .155, .11, .219)
            box("foot$s", POLISHED_BLACKSTONE, x, .055, .187, .202, .11, .257)
            box("cheek$s", NETHERITE_BLOCK, s * 1.29, 1.251, .38, .188, .175, .453)
            box("ruby-rim$s", GOLD_BLOCK, s * 1.3, 1.276, .612, .108, .108, .03, roll = .785)
            box("ruby$s", if (score.recording) REDSTONE_BLOCK else if (score.playing) SEA_LANTERN else RED_TERRACOTTA,
                s * 1.3, 1.276, .629, .077, .077, .024, roll = .785, lit = score.recording || score.playing)
            val seat = s * SalonKeys.SEAT_X
            for (p in listOf(-1, 1)) for (q in listOf(-1, 1)) {
                box("seat-leg$s-$p-$q", NETHERITE_BLOCK, seat + p * .268, .232, SalonKeys.SEAT_Z + q * .163, .075, .464, .077)
            }
            box("seat-base$s", BLACK_CONCRETE, seat, .474, SalonKeys.SEAT_Z, .739, .103, .508)
            box("seat-piping$s", GOLD_BLOCK, seat, .531, SalonKeys.SEAT_Z, .751, .028, .52)
            box("seat-velvet$s", RED_WOOL, seat, .591, SalonKeys.SEAT_Z, .723, .098, .493)
            box("seat-tuft$s", RED_TERRACOTTA, seat, .636, SalonKeys.SEAT_Z, .056, .015, .056)
        }

        // The wing opens around the left hinge. Strings run from the tuning rail up the exposed harp.
        box("wing", BLACK_CONCRETE, -.041, 2.037, -.235, 2.938, .103, .73, roll = .449)
        box("wing-edge", NETHERITE_BLOCK, -.042, 2.032, .139, 2.949, .122, .078, roll = .449)
        box("wing-inlay", GOLD_BLOCK, -.042, 2.032, .18, 2.907, .022, .017, roll = .449)
        box("hinge", GOLD_BLOCK, -1.352, 1.423, -.239, .102, .089, .669)
        beam("stick", STRIPPED_DARK_OAK_WOOD, .88, 1.392, .04, 1.19, 2.593, .04, .056)
        beam("stick-tip", GOLD_BLOCK, 1.166, 2.498, .04, 1.191, 2.593, .04, .064)
        box("harp-bottom", RAW_GOLD_BLOCK, 0, 1.448, -.44, 2.618, .085, .116)
        beam("harp-top", GOLD_BLOCK, -1.171, 1.46, -.44, 1.174, 2.561, -.44, .063)
        for (i in 0..15) {
            val x = -1.02 + i * .145
            beam("string$i", if (i % 3 == 0) GOLD_BLOCK else WAXED_EXPOSED_COPPER,
                x, 1.47, -.438, x, 2.003 + x * .47, -.438, if (i % 3 == 0) .024 else .015)
        }
        beam("harp-side", GOLD_BLOCK, 1.16, 1.444, -.438, 1.16, 2.552, -.438, .064)
        box("desk", STRIPPED_DARK_OAK_WOOD, 0, 1.482, .08, .893, .054, .263)
        for (s in listOf(-1, 1)) {
            box("page$s", BONE_BLOCK, s * .185, 1.657, .088, .36, .34, .042, tilt = -.184, yaw = s * .15)
            for (i in 0..2) {
                box("staff$s-$i", GRAY_TERRACOTTA, s * .18, 1.704 - i * .062, .129 + i * .012,
                    .227, .013, .013, yaw = s * .15)
            }
            box("note$s", BLACK_CONCRETE, s * .15, 1.655 - s * .044, .158 + s * .008, .041, .042, .022)
        }

        // The front of a struck key dips about the rear rail, then releases independently of its neighbours.
        for ((i, note) in SalonKeys.whites.withIndex()) {
            val x = (i - 6.5) * SalonKeys.STEP
            key(f, note, x, false)
            if (i > 0 && note - SalonKeys.whites[i - 1] == 2) key(f, note - 1, x - SalonKeys.STEP / 2, true)
        }
    }

    private fun key(f: ExhibitFrame, note: Int, x: Double, black: Boolean) {
        val down = ((9 - (clock - pressedAt[note])) / 5.0).coerceIn(0.0, 1.0)
        val depth = if (black) .217 else .402
        val y = if (black) 1.302 else 1.221
        val tilt = down * if (black) .155 else .103
        f.box("key$note", if (black) BLACK_CONCRETE else SMOOTH_QUARTZ,
            x, y - depth * tilt / 2, .183 + depth / 2, if (black) .093 else .161,
            if (black) .088 else .082, depth, tilt = tilt, ticks = 2)
        if (down > 0.0) f.box("touch$note", if (note < 12) GOLD_BLOCK else SEA_LANTERN,
            x, y - depth * tilt, .187 + depth, if (black) .08 else .147, .042, .016, lit = true, ticks = 2)
    }
}
