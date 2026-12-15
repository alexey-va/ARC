package ru.arc.weaving

import org.bukkit.Material.*
import org.bukkit.Sound
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

/** The four editable bands are the belly, pull, neck and lip, in order from the wheel up. */
internal class MakerPottery : MakerBench("v1-", "Ваза ручной работы", "3212") {
    override val faceZ = .224
    override val hint = "ЛКМ и ПКМ по глине · ПКМ по золоту справа — обжиг"
    override val workSound get() = Sound.BLOCK_MUD_PLACE
    override val cost = "8 комков глины"
    override fun supplies() = mapOf(CLAY_BALL to 8)
    override fun valid(value: String) = value.length == 4 && value.all { it in '0'..'4' }
    override val missing get() = if (profile == "3212") "Измени форму вазы · ЛКМ или ПКМ по глине" else null
    private val step get() = .088 + .008 * profile[1].digitToInt()

    override fun edit(left: Boolean, x: Double, y: Double, z: Double, now: Long): String {
        if (x !in -.7.. .7 || y < 1.27) return "Наведи на глину · ЛКМ уже, ПКМ шире"
        val level = (y - 1.381) / step
        val band = when {
            level < 5 -> 0
            level < 8 -> 1
            level < 10.6 -> 2
            else -> 3
        }
        val value = profile[band].digitToInt() + if (left) -1 else 1
        if (value !in 0..4) return if (left) "Дальше не сжать · ПКМ по глине" else "Достигнут предел · ЛКМ по глине"
        profile = profile.replaceRange(band, band + 1, value.toString())
        turn(now)
        val name = when (band) {
            0 -> "Бока"
            1 -> "Высота"
            2 -> "Горлышко"
            else -> "Край"
        }
        return "$name · ${value + 1}/5   ПКМ по золоту — обжиг"
    }

    private var design: PotteryDesign? = null

    override fun restore(data: String?, finished: Boolean) {
        super.restore(data, finished)
        // The home wheel edits only v1. A v2 pattern is a finished piece, never a new work order.
        design = if (finished && data != null) PotteryDesign.decode(data) else null
    }

    override fun blueprint() = design?.encode() ?: super.blueprint()

    override fun draw(f: ExhibitFrame): Unit = with(f) {
        design?.let { return it.draw(f, product, phase) }
        potteryBase(product, phase, pressed)
        val belly = .61 + .107 * profile[0].digitToInt()
        val neck = .225 + .078 * profile[2].digitToInt()
        val lip = .329 + .087 * profile[3].digitToInt()
        val widths = doubleArrayOf(.496, .34 + belly * .34, .17 + belly * .67, .93 * belly, belly,
            .97 * belly, .82 * belly + .18 * neck, .47 * belly + .53 * neck, .14 * belly + .86 * neck,
            neck, neck * .72 + .28 * lip)
        val base = if (product) 1.169 else 1.381
        val h = step * if (product) 1.18 else 1.0
        for ((i, width) in widths.withIndex()) {
            val mat = when (i) {
                0, 8 -> OXIDIZED_COPPER
                2, 6, 10 -> WHITE_TERRACOTTA
                4 -> WARPED_PLANKS
                else -> TERRACOTTA
            }
            makerDisc("clay$i", mat, 0.0, base + h * (i + .5), 0.0, width, h + .014, phase, 4)
        }
        // Open lip and dark recess, looking down from either side of the wheel.
        makerDisc("inside", BROWN_TERRACOTTA, 0.0, base + h * 11 + .001, 0.0, lip - .073, .038, phase, 4)
        for (i in 0..7) {
            val theta = phase + i * PI / 4
            val rim = lip / 2 - .025
            box("rim$i", ORANGE_TERRACOTTA, rim * sin(theta), base + h * 11.5, rim * cos(theta),
                lip * .414214, h + .012 - i % 2 * .005, .05, yaw = theta, ticks = 4)
            val r = belly / 2 + .005
            box("lozenge$i", if (i % 2 == 0) GOLD_BLOCK else WHITE_TERRACOTTA, r * sin(theta),
                base + h * 4.5, r * cos(theta), h * .72, h * .72, .024, roll = PI / 4, yaw = theta, ticks = 4)
        }
    }
}

internal fun ExhibitFrame.potteryBase(product: Boolean, phase: Double, pressed: Boolean = false) {
    if (product) {
        makerDisc("platter", STRIPPED_DARK_OAK_WOOD, 0.0, 1.08, 0.0, .852, .098)
        makerDisc("foot", OXIDIZED_COPPER, 0.0, 1.148, 0.0, .676, .053)
    } else {
        makerWorktop(STRIPPED_SPRUCE_WOOD, DARK_OAK_PLANKS)
        makerStamp(pressed)
        makerDisc("wheel-bed", DARK_OAK_PLANKS, 0.0, 1.142, 0.0, .948, .104)
        makerDisc("wheel-pivot", COPPER_BLOCK, 0.0, 1.232, 0.0, .486, .096)
        makerDisc("wheel", STRIPPED_OAK_WOOD, 0.0, 1.33, 0.0, 1.163, .12, phase, 4)
        for (i in 0..3) {
            val theta = phase + i * PI / 2
            box("wheel-key$i", COPPER_BLOCK, .584 * sin(theta), 1.33, .584 * cos(theta),
                .103, .066, .017, yaw = theta, ticks = 4)
        }
        makerDisc("slip-pot", BROWN_TERRACOTTA, -1.032, 1.204, .1, .563, .237)
        makerDisc("slip-rim", TERRACOTTA, -1.032, 1.335, .1, .606, .054)
        makerDisc("slip", LIGHT_BLUE_TERRACOTTA, -1.032, 1.363, .1, .492, .029)
        box("sponge", YELLOW_TERRACOTTA, -1.117, 1.405, .166, .212, .098, .137, yaw = -.31)
        for (s in listOf(-1, 1)) {
            box("rib$s", STRIPPED_BIRCH_WOOD, .944 + s * .108, 1.415, -.206,
                .088, .587, .068, roll = -.23 * s)
        }
        box("tool-pot", CYAN_TERRACOTTA, .944, 1.236, -.206, .351, .288, .351)
        box("tool-cuff", OXIDIZED_COPPER, .944, 1.374, -.206, .37, .045, .37)
    }
}
