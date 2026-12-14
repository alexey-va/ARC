package ru.arc.weaving

import org.bukkit.Material
import org.bukkit.Material.*
import org.bukkit.Sound
import kotlin.math.PI

private const val SAMPLE = "600070006" + "007313700" + "062141260" + "007313700" + "600070006"

/** Cell 0 is bare oak, 1..4 are square insets and 5..8 are lozenges of the same four woods. */
internal class MakerInlay : MakerBench("i1-", "Столик с деревянной мозаикой", SAMPLE) {
    override val tableY = 1.1105
    override val hint = "Слева выбери дерево · ПКМ класть, ЛКМ убирать"
    override val workSound get() = Sound.BLOCK_BAMBOO_WOOD_PLACE
    private val boards = listOf(BIRCH_PLANKS, DARK_OAK_PLANKS, MANGROVE_PLANKS, CHERRY_PLANKS)
    private val colours = listOf(STRIPPED_BIRCH_WOOD, STRIPPED_DARK_OAK_WOOD, STRIPPED_MANGROVE_WOOD, CHERRY_PLANKS)
    private val names = listOf("Берёза", "Тёмный дуб", "Мангровое дерево", "Вишня")
    private var brush = 3

    override val cost = "4 дубовые доски + по 1 каждого цвета"
    override fun supplies(): Map<Material, Int> = buildMap {
        put(OAK_PLANKS, 4)
        for (c in profile) if (c != '0') put(boards[(c - '1') % 4], 1)
    }
    override fun valid(value: String) = value.length == 45 && value.all { it in '0'..'8' }
    override val missing get() = when {
        profile == SAMPLE -> "Измени образец · ПКМ по столешнице"
        profile.all { it == '0' } -> "Выложи узор · Выбери дерево слева"
        else -> null
    }

    override fun resetTool() {
        brush = 3
    }

    override fun edit(left: Boolean, x: Double, y: Double, z: Double, now: Long): String {
        if (x <= -1.032 && z in -.55.. .55) {
            val tint = ((z + .5) * 4).toInt().coerceIn(0, 3)
            brush = tint + if (left) 5 else 1
            val shape = if (left) "ромб" else "квадрат"
            return "${names[tint]}, $shape · ПКМ по столешнице"
        }
        val index = cell(x, z) ?: return "Образцы слева · ЛКМ ромб, ПКМ квадрат"
        val value = if (left) '0' else '0' + brush
        if (profile[index] == value) return "Образцы слева · ЛКМ ромб, ПКМ квадрат"
        profile = profile.replaceRange(index, index + 1, value.toString())
        return "ЛКМ · Убрать   ПКМ по золоту · Собрать"
    }

    internal fun cell(x: Double, z: Double): Int? {
        if (x !in -.9.. .9 || z !in -.5.. .5) return null
        return ((z + .5) * 5).toInt().coerceAtMost(4) * 9 + ((x + .9) * 5).toInt().coerceAtMost(8)
    }

    override fun draw(f: ExhibitFrame) = with(f) {
        if (product) furniture() else {
            makerWorktop(STRIPPED_DARK_OAK_WOOD, STRIPPED_MANGROVE_WOOD)
            stamp()
            for ((i, mat) in colours.withIndex()) {
                val z = -.375 + .25 * i
                box("swatch$i", mat, -1.237, 1.098, z, .315, .024, .232)
                box("sample$i", STRIPPED_OAK_WOOD, -1.237, 1.109, z, .103, .009, .103, yaw = PI / 4)
            }
            box("choice", GOLD_BLOCK, -1.443, 1.114, -.375 + .25 * ((brush - 1) % 4),
                .045, .048, .17, ticks = 3)
            box("piece", colours[(brush - 1) % 4], 1.224, 1.122, -.227,
                .238, .072, .238, yaw = if (brush > 4) PI / 4 else 0.0, ticks = 3)
        }
        val plane = if (product) 1.189 else tableY - .0105
        val scale = if (product) 1.078 else 1.0
        box("border", STRIPPED_BIRCH_WOOD, 0, plane - .019, 0, 1.898 * scale, .036, 1.09 * scale)
        box("oak", STRIPPED_OAK_WOOD, 0, plane - .008, 0, 1.835 * scale, .018, 1.035 * scale)
        for ((i, c) in profile.withIndex()) {
            val diamond = c >= '5'
            val w = if (diamond) .134 * scale else .193 * scale
            val mat = if (c == '0') STRIPPED_OAK_WOOD else colours[(c - '1') % 4]
            box("tile$i", mat, (i % 9 - 4) * .2 * scale, plane + .005, (i / 9 - 2) * .2 * scale,
                w, .011, w, yaw = if (diamond) PI / 4 else 0.0, ticks = 3)
        }
    }

    private fun ExhibitFrame.furniture() {
        // The middle row repeats on the fascia so the player's pattern reads at eye level too.
        box("counter", STRIPPED_DARK_OAK_WOOD, 0, 1.099, 0, 2.854, .139, 1.206)
        box("band", STRIPPED_MANGROVE_WOOD, 0, .989, 0, 2.703, .093, 1.146)
        for (i in 0..8) {
            val c = profile[18 + i]
            if (c == '0') continue
            box("frieze$i", colours[(c - '1') % 4], (i - 4) * .216, 1.102, .612,
                .077, .077, .02, roll = if (c >= '5') PI / 4 else 0.0)
        }
        for (s in listOf(-1, 1)) {
            val x = s * 1.094
            box("side$s", STRIPPED_DARK_OAK_WOOD, x, .505, 0, .329, .892, .87)
            box("base$s", STRIPPED_MANGROVE_WOOD, x, .068, 0, .479, .136, 1.004)
            box("apron$s", STRIPPED_MANGROVE_WOOD, x, .876, 0, .494, .166, 1.013)
            box("flute$s", STRIPPED_BIRCH_WOOD, x, .463, .443, .126, .646, .038)
            box("rivet$s", GOLD_BLOCK, x, .884, .528, .111, .111, .048, roll = PI / 4)
            box("end$s", STRIPPED_MANGROVE_WOOD, s * 1.202, 1.172, 0, .298, .04, 1.15)
            for (i in -1..1) box("star$s-$i", STRIPPED_BIRCH_WOOD, s * 1.202, 1.192, i * .319,
                .129, .013, .129, yaw = PI / 4)
        }
    }
}
