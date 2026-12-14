package ru.arc.weaving

import org.bukkit.Material.*
import org.bukkit.Sound
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

/** Successive breaths shape the six bands from the mouth of the blowpipe to the free end. */
internal class MakerGlass : MakerBench("g1-", "Фонарь из дутого стекла", "") {
    override val metal = true
    override val sample = "123321"
    override val hint = "ПКМ — выдох, чаще — шире · ЛКМ отменяет выдох"
    override val workSound get() = Sound.BLOCK_FIRE_EXTINGUISH
    override val cost = "4 стекла и 1 факел"
    override fun supplies() = mapOf(GLASS to 4, TORCH to 1)
    override fun valid(value: String) = (if (product) value.length == 6 else value.length <= 6) && value.all { it in '0'..'3' }
    override val missing get() = if (profile.length < 6) "ПКМ по трубке · Выдохи ${profile.length}/6" else null
    private var lastBreath: Long? = null

    override fun resetTool() {
        lastBreath = null
    }

    override fun edit(left: Boolean, x: Double, y: Double, z: Double, now: Long): String {
        if (left) {
            profile = profile.dropLast(1)
            lastBreath = if (profile.isEmpty()) null else now
            return "ПКМ · Выдохи ${profile.length}/6   Чаще — шире"
        }
        if (profile.length == 6) return "ЛКМ · Отменить выдох   ПКМ по золоту · Забрать"
        val delay = lastBreath?.let { now - it }
        if (delay != null && delay < 3) return "Сделай паузу между выдохами"
        val breath = when {
            delay == null -> 1
            delay <= 8 -> 3
            delay <= 15 -> 2
            delay <= 24 -> 1
            else -> 0
        }
        profile += breath.toString()
        lastBreath = now
        turn(now)
        return if (profile.length == 6) "Фонарь готов · ПКМ по золоту справа"
        else "Выдох ${profile.length}/6 · Чаще — шире, реже — уже"
    }

    override fun draw(f: ExhibitFrame) = with(f) {
        if (product) {
            makerDisc("lamp-plinth", POLISHED_BLACKSTONE, 0.0, 1.091, 0.0, .957, .111)
            makerDisc("lamp-foot", CUT_COPPER, 0.0, 1.173, 0.0, .843, .083)
            makerDisc("lamp-sill", WAXED_WEATHERED_COPPER, 0.0, 1.24, 0.0,
                maxOf(.681, .494 + .15 * profile.last().digitToInt()), .097)
            makerDisc("lamp-crown", WAXED_WEATHERED_COPPER, 0.0, 2.371, 0.0, .7, .109)
            makerDisc("lamp-cap", CUT_COPPER, 0.0, 2.452, 0.0, .535, .078)
            makerDisc("lamp-boss", POLISHED_BLACKSTONE, 0.0, 2.516, 0.0, .307, .075)
            box("lamp-fire", OCHRE_FROGLIGHT, 0, 1.784, 0, .312, .911, .312, lit = true)
            box("lamp-wick", SHROOMLIGHT, 0, 1.336, 0, .367, .157, .367, lit = true)
            for (i in 0..7) {
                val theta = i * PI / 4
                box("bail$i", COPPER_BLOCK, .197 * cos(theta), 2.715 + .197 * sin(theta), 0,
                    .049, .18, .056 + .005 * (i % 2), roll = theta)
            }
        } else {
            makerWorktop(POLISHED_DEEPSLATE, POLISHED_BLACKSTONE_BRICKS)
            furnace()
            stamp()
            // The spindle and molten end share their horizontal axis. The right rest carries the pipe.
            box("rest", OXIDIZED_COPPER, 1.117, 1.399, -.082, .19, .628, .192)
            box("rest-foot", COPPER_BLOCK, 1.117, 1.15, -.082, .432, .127, .343)
            box("rest-clamp", POLISHED_BLACKSTONE, 1.117, 1.713, -.082, .252, .204, .263)
            box("pipe", IRON_BLOCK, 1.053, 1.78, -.082, .722, .09, .09, tilt = phase, ticks = 4)
            box("grip", STRIPPED_DARK_OAK_WOOD, 1.313, 1.78, -.082, .18, .131, .131, tilt = phase, ticks = 4)
            box("mouth", COPPER_BLOCK, 1.43, 1.78, -.082, .065, .15, .15, tilt = phase, ticks = 4)
            val length = .212 + profile.length * .173
            box("gather", SHROOMLIGHT, .873 - length / 2, 1.78, -.082, length, .248, .248,
                tilt = phase, lit = true, ticks = 4)
            box("drop", ORANGE_STAINED_GLASS, .77 - profile.length * .173, 1.78, -.082,
                .296, .376, .376, tilt = phase, lit = true, ticks = 4)
        }

        // Retain every diameter when the horizontal gather becomes an upright lantern.
        for ((band, value) in profile.withIndex()) {
            val r = .211 + .075 * value.digitToInt() + .004 * (band % 2)
            // Bridge each change in diameter with a glass shoulder.
            if (band > 0 && profile[band - 1] != value) {
                val diameter = .438 + .15 * maxOf(value, profile[band - 1]).digitToInt()
                if (product) {
                    makerDisc("ledge$band", LIGHT_BLUE_STAINED_GLASS, .0, 2.328 - band * .176,
                        0.0, diameter, .029)
                } else for (j in 0..3) {
                    box("ledge$band-$j", ORANGE_STAINED_GLASS, .8585 - band * .173, 1.78, -.082,
                        .029 - j * .0035, diameter, diameter * .414214,
                        tilt = phase + j * PI / 4, lit = true, ticks = 4)
                }
            }
            for (j in 0..7) {
                val theta = phase + j * PI / 4
                val width = (r + .016) * .828427
                val mat = if (product) {
                    if (j % 4 == 2) CYAN_STAINED_GLASS else LIGHT_BLUE_STAINED_GLASS
                } else if (j % 4 == 2) RED_STAINED_GLASS else ORANGE_STAINED_GLASS
                val key = "glass-$band-$j"
                val span = .181 - (j % 2) * .004
                if (product) {
                    box(key, mat, r * sin(theta), 2.24 - band * .176, r * cos(theta),
                        width, span, .035, yaw = theta, lit = true)
                } else {
                    box(key, mat, .772 - band * .173, 1.78 - r * sin(theta), -.082 + r * cos(theta),
                        span, width, .035, tilt = theta, lit = true, ticks = 4)
                }
            }
        }
        if (product) {
            for (s in listOf(-1, 1)) {
                beam("cage-base$s", COPPER_BLOCK, s * .325, 1.241, 0, s * .536, 1.406, 0, .038)
                beam("cage-side$s", COPPER_BLOCK, s * .536, 1.406, 0, s * .536, 2.218, 0, .047)
                beam("cage-top$s", COPPER_BLOCK, s * .536, 2.218, 0, s * .316, 2.38, 0, .038)
            }
        }
    }

    private fun ExhibitFrame.furnace() {
        box("kiln", BRICKS, -.945, 1.701, -.109, .973, 1.229, .882)
        box("kiln-foot", POLISHED_BLACKSTONE, -.945, 1.171, -.016, 1.038, .17, 1.115)
        box("hood", CUT_COPPER, -.945, 2.323, -.076, 1.061, .147, 1.027)
        box("hood-neck", EXPOSED_COPPER, -.945, 2.444, -.126, .791, .143, .779)
        box("flue", POLISHED_BLACKSTONE_BRICKS, -.945, 2.692, -.126, .413, .407, .456)
        box("flue-lip", CUT_COPPER, -.945, 2.887, -.126, .539, .116, .573)
        box("fire-back", BLACK_CONCRETE, -.945, 1.705, .342, .819, .918, .046)
        box("embers", MAGMA_BLOCK, -.945, 1.584, .385, .64, .62, .052, lit = true)
        box("heat", SHROOMLIGHT, -.945, 1.559, .42, .53, .464, .031, lit = true)
        for (s in listOf(-1, 1)) {
            box("jamb$s", POLISHED_TUFF, -.945 + s * .399, 1.527, .422, .147, .571, .233)
            box("arch$s", TUFF_BRICKS, -.945 + s * .32, 1.944, .423, .158, .363, .246, roll = s * .498)
            box("arch-top$s", TUFF_BRICKS, -.945 + s * .147, 2.11, .428, .273, .158, .251, roll = -s * .306)
        }
        box("keystone", CUT_COPPER, -.945, 2.139, .458, .164, .207, .252)
        for (i in -2..2) box("grate$i", POLISHED_BLACKSTONE, -.945 + i * .125, 1.397,
            .507, .041, .315, .059)
        box("grate-rail", POLISHED_BLACKSTONE, -.945, 1.505, .531, .721, .053, .049)
    }
}
