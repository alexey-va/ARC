package ru.arc.weaving

import org.bukkit.Material.*
import org.bukkit.Sound
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlin.math.sin

/** Every cue is absolute. Replaying a scene must not depend on the last visitor's puppet positions. */
internal data class SalonStage(val scene: Int = 0, val prince: Int = 2, val fox: Int = 2) {
    fun cue(gesture: Int) = ((scene * 5 + prince) * 5 + fox) * 4 + gesture
    fun aim(x: Double, scenery: Boolean): Int {
        if (scenery) return copy(scene = (scene + 1) % 3).cue(1)
        val stop = ((abs(x) - .45) / .2).roundToInt().coerceIn(0, 4)
        return if (x < 0) copy(prince = stop).cue(2) else copy(fox = stop).cue(3)
    }

    companion object {
        fun from(cue: Int) = SalonStage(cue / 100, cue / 20 % 5, cue / 4 % 5)
    }
}

internal class SalonTheatre : SalonPerformance(300) {
    override val faceZ = .31
    override val hint = "ПКМ по кукле, ЛКМ меняет фон · Запись на шнуре"
    private var stage = SalonStage()
    private val moved = LongArray(2) { -100 }
    private var pulled = -100L

    override fun initialPose() = stage.cue(0)

    override fun click(c: ExhibitContext, a: ExhibitClick) {
        if (a.x > 1.73) {
            pulled = c.now
            motion(c, 11)
            return control(c, a)
        }
        play(c, a, stage.aim(a.x, a.left || a.x < -1.73))
        if (!score.playing && !score.recording) c.tell(a.player, "Шнур справа · ЛКМ записать, ПКМ показать")
    }

    override fun perform(c: ExhibitContext, action: Int) {
        stage = SalonStage.from(action)
        motion(c, 16)
        when (val gesture = action % 4) {
            0 -> moved.fill(-100)
            1 -> c.sound(Sound.ITEM_BOOK_PAGE_TURN, .76f)
            else -> {
                moved[gesture - 2] = c.now
                c.sound(Sound.BLOCK_NOTE_BLOCK_BANJO, if (gesture == 2) .84f else 1.26f, .34f)
            }
        }
    }

    override fun draw(f: ExhibitFrame) = with(f) {
        box("apron", STRIPPED_MANGROVE_WOOD, 0, 1.045, 0, 4.68, .325, 1.076)
        box("apron-trim", GOLD_BLOCK, 0, .94, .552, 4.632, .034, .032)
        box("boards", SPRUCE_PLANKS, 0, 1.231, .012, 4.755, .102, 1.147)
        box("footlights", STRIPPED_DARK_OAK_WOOD, 0, 1.278, .508, 3.653, .103, .134)
        for (i in -3..3) {
            box("lamp$i", OCHRE_FROGLIGHT, i * .472, 1.324, .537, .159, .067, .092, lit = true)
        }
        scenery(f)
        for (s in listOf(-1, 1)) {
            val x = s * 2.203
            box("stile$s", DARK_OAK_PLANKS, x, 1.835, -.013, .268, 3.566, .873)
            box("plinth$s", STRIPPED_DARK_OAK_WOOD, x, .115, -.014, .449, .23, 1.007)
            box("flute$s", STRIPPED_MANGROVE_WOOD, x, .557, .431, .17, .66, .071)
            box("capital$s", GOLD_BLOCK, x, 3.515, 0, .388, .132, .966)
            box("finial$s", GOLD_BLOCK, x, 3.772, .0, .195, .195, .221, roll = PI / 4)
            box("side-velvet$s", RED_WOOL, s * 2.059, 2.34, .215, .383, 2.094, .312)
            for (p in 0..1) {
                val offset = .129 * p
                val wool = if (p == 0) RED_WOOL else RED_CONCRETE
                box("pleat$s-$p", wool, s * (1.866 + offset), 2.819, .326 + .061 * p,
                    .269, 1.241, .198, roll = s * .33)
                box("skirt$s-$p", wool, s * (1.895 + offset), 1.779, .308 + .059 * p,
                    .323, .971, .218, roll = -s * .262)
            }
            box("tie$s", GOLD_BLOCK, s * 2.042, 2.229, .373, .465, .123, .264)
            box("rosette$s", RED_TERRACOTTA, s * 2.042, 2.229, .491, .181, .181, .082, roll = PI / 4)
            for (i in 0..2) {
                val dx = s * (.361 + .539 * i)
                val dy = if (i == 1) 3.232 else 3.332
                box("swag$s-$i", GOLD_BLOCK, dx, dy, .338, .544, .074, .161, roll = s * (i - 1) * .32)
                box("valance$s-$i", RED_WOOL, dx, dy + .151, .301 + i * .006, .582, .313, .193, roll = s * (i - 1) * .32)
            }
        }
        box("headrail", STRIPPED_DARK_OAK_WOOD, 0, 3.581, -.012, 4.863, .183, 1.058)
        box("dado", GOLD_BLOCK, 0, 3.572, .527, 4.755, .039, .035)
        box("cartouche", STRIPPED_MANGROVE_WOOD, 0, 3.635, .499, .685, .357, .093)
        box("star", GOLD_BLOCK, 0, 3.669, .555, .383, .383, .073, roll = PI / 4)
        box("star-heart", if (score.recording) REDSTONE_BLOCK else if (score.playing) SEA_LANTERN else RED_WOOL,
            0, 3.669, .602, .233, .233, .041, roll = PI / 4, lit = score.playing || score.recording)
        val tug = ((11 - (clock - pulled)) / 9.0).coerceIn(0.0, 1.0) * .194
        box("rope", YELLOW_WOOL, 2.208, 2.783 - tug / 2, .566, .041, 1.592 + tug, .041, ticks = 3)
        box("tassel", GOLD_BLOCK, 2.208, 1.949 - tug, .559, .164, .164, .11, roll = PI / 4, ticks = 3)
        box("fringe", ORANGE_WOOL, 2.208, 1.778 - tug, .558, .134, .196, .114, ticks = 3)
        performer(f, 0, -.45 - stage.prince * .2)
        performer(f, 1, .45 + stage.fox * .2)
    }

    private fun scenery(f: ExhibitFrame) = with(f) {
        val sky = when (stage.scene) { 0 -> BLUE_TERRACOTTA; 1 -> LIGHT_BLUE_CONCRETE; else -> CYAN_TERRACOTTA }
        box("backcloth", sky, 0, 2.376, -.454, 4.239, 2.268, .117)
        box("moon", if (stage.scene == 0) PEARLESCENT_FROGLIGHT else YELLOW_CONCRETE,
            -1.083, 2.756, -.365, .35, .35, .047, roll = PI / 4, lit = true, ticks = 5)
        when (stage.scene) {
            0 -> {
                for (i in 0..4) {
                    box("spark$i", OCHRE_FROGLIGHT, -1.446 + .671 * i, 3.021 - (i % 3) * .157, -.355,
                        .065, .065, .04, roll = PI / 4, lit = true)
                }
                for (i in -1..1) {
                    val y = if (i == 0) 2.524 else 2.183
                    box("keep$i", LIGHT_BLUE_TERRACOTTA, i * .525, (1.266 + y) / 2, -.278, .574, y - 1.266, .121 + .013 * i)
                    box("turret$i", CYAN_WOOL, i * .525, y, -.282, .417, .417, .094, roll = PI / 4)
                    box("window$i", OCHRE_FROGLIGHT, i * .525, y - .211, -.196, .082, .19, .035, lit = true)
                }
                box("port", PURPLE_TERRACOTTA, 0, 1.539, -.188, .321, .542, .06)
            }
            1 -> {
                for (i in -2..2) {
                    val h = .95 + (i * i % 3) * .325
                    val x = i * .627
                    box("trunk$i", STRIPPED_SPRUCE_WOOD, x, 1.589, -.28, .133, .661, .114)
                    box("tree$i", GREEN_CONCRETE, x, 1.414 + h * .38, -.268 + (i and 1) * .007, .618, .618, .167, roll = PI / 4)
                    box("crown$i", MOSS_BLOCK, x, 1.464 + h * .61, -.25 + (i and 1) * .007, .48, .48, .155, roll = PI / 4)
                }
            }
            else -> {
                box("sea", BLUE_WOOL, 0, 1.619, -.305, 3.948, .748, .125)
                for (i in -2..2) box("swell$i", LIGHT_BLUE_WOOL, i * .781, 1.905, -.265, .558, .428, .109, roll = .396)
                box("hull", DARK_OAK_PLANKS, .202, 2.01, -.201, 1.124, .225, .093)
                box("mast", STRIPPED_OAK_WOOD, .081, 2.444, -.223, .065, .91, .062)
                box("sail", QUARTZ_BLOCK, .367, 2.491, -.205, .457, .557, .079, roll = .131)
                box("flag", RED_WOOL, -.054, 2.833, -.184, .254, .119, .038)
            }
        }
    }

    private fun performer(f: ExhibitFrame, id: Int, x: Double) = with(f) {
        val jump = sin(PI * ((clock - moved[id] + 3) / 17.0).coerceIn(0.0, 1.0))
        val y = 1.367 + jump * .302
        val fox = id == 1
        val coat = if (fox) ORANGE_WOOL else PURPLE_WOOL
        val head = if (fox) ORANGE_CONCRETE else STRIPPED_BIRCH_WOOD
        for (s in listOf(-1, 1)) {
            val hand = y + .359 + jump * if (s == 1) .313 else .137
            val hx = x + s * .339
            val foot = x + s * (.105 + .052 * jump)
            beam("leg$id-$s", STRIPPED_SPRUCE_WOOD, foot, y, .085, x + s * .097, y + .273, .075, .096, ticks = 4)
            box("shoe$id-$s", DARK_OAK_PLANKS, foot, y, .113, .132, .095, .21, ticks = 4)
            beam("sleeve$id-$s", coat, x + s * .119, y + .498, .079, hx, hand, .124, .101, ticks = 4)
            box("mitt$id-$s", STRIPPED_BIRCH_WOOD, hx, hand, .123, .108, .108, .118, ticks = 4)
            beam("string$id-$s", STRIPPED_BIRCH_WOOD, hx, hand, .123, hx, 3.522, .116, .012, ticks = 4)
            box("eye$id-$s", BLACK_CONCRETE, x + s * .095, y + .776, .261, .052, .077, .033, ticks = 4)
            if (fox) box("ear$s", ORANGE_WOOL, x + s * .155, y + .915, .087,
                .176, .208, .172, roll = s * .284, ticks = 4)
        }
        box("coat$id", coat, x, y + .396, .075, .326, .371, .242, ticks = 4)
        box("collar$id", BONE_BLOCK, x, y + .568, .086, .347, .073, .288, ticks = 4)
        box("head$id", head, x, y + .764, .082, .416, .329, .348, ticks = 4)
        if (fox) {
            box("muzzle", BONE_BLOCK, x, y + .686, .291, .234, .105, .11, ticks = 4)
            box("nose", BLACK_CONCRETE, x, y + .728, .347, .08, .069, .058, ticks = 4)
            box("bib", WHITE_WOOL, x, y + .42, .199, .16, .16, .042, roll = PI / 4, ticks = 4)
            beam("brush", ORANGE_WOOL, x + .08, y + .247, -.006, x + .424, y + .475 + jump * .168, -.027, .148, ticks = 4)
            box("tail-tip", WHITE_WOOL, x + .424, y + .492 + jump * .168, -.027, .17, .172, .158, roll = .441, ticks = 4)
        } else {
            box("circlet", GOLD_BLOCK, x, y + .942, .072, .438, .092, .358, ticks = 4)
            for (i in -1..1) box("point$i", GOLD_BLOCK, x + i * .167, y + 1.039, .202,
                .089, if (i == 0) .153 else .121, .095, ticks = 4)
            box("brooch", GOLD_BLOCK, x, y + .43, .204, .083, .083, .041, roll = PI / 4, ticks = 4)
            box("smile", BROWN_TERRACOTTA, x, y + .694, .261, .083, .018, .031, ticks = 4)
        }
    }
}
