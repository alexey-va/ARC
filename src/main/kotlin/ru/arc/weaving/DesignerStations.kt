package ru.arc.weaving

import org.bukkit.Material.*
import org.bukkit.Sound

internal fun designerExhibit(n: Int): Exhibit = when (n) {
    37 -> DesignerTapestry()
    38 -> DesignerChair()
    39 -> DesignerAutomaton()
    40 -> DesignerCabinet()
    else -> error("Unknown designer station $n")
}

/** A placed product never becomes a workshop, even when its old data is unreadable. */
internal abstract class DesignerStation : Exhibit() {
    protected var finished = false
        private set
    final override val publicUse: Boolean get() = finished
    private var valid = true

    final override fun load(c: ExhibitContext) {
        val product = c.product
        restore(product ?: c.read("designer"), product != null)
    }

    internal fun restore(data: String?, product: Boolean) {
        finished = product
        valid = decode(data.orEmpty()) || !product
    }

    protected abstract fun decode(data: String): Boolean
    protected abstract fun encode(): String
    protected abstract fun work(c: ExhibitContext, a: ExhibitClick)
    protected abstract fun use(c: ExhibitContext, a: ExhibitClick)

    final override fun click(c: ExhibitContext, a: ExhibitClick) {
        if (a.sneaking) return
        if (!valid) return c.tell(a.player, "Не удалось прочитать чертёж")
        if (finished) return use(c, a)
        if (c.owner != a.player.uniqueId) return
        val before = encode()
        work(c, a)
        val after = encode()
        if (before != after) c.write("designer", after)
    }
}

private data class Crest(val name: String, val rows: List<String>)

private val crests = listOf(
    Crest("Корона", listOf(
        "....#....", "#..###..#", "##..#..##", ".#..#..#.", ".#######.",
        ".##.#.##.", ".#######.", ".........", ".#######.",
    )),
    Crest("Полярная звезда", listOf(
        "....#....", ".#..#..#.", "..#####..", "..##.##..", "###...###",
        "..##.##..", "..#####..", ".#..#..#.", "....#....",
    )),
    Crest("Дуб", listOf(
        "...###...", "..#####..", ".###.###.", "#########", "##.###.##",
        "..#.#.#..", "...###...", "....#....", "..#####..",
    )),
)
private val cloth = listOf(RED_WOOL, BLUE_WOOL, CYAN_WOOL)
private val clothEdges = listOf(RED_NETHER_BRICKS, BLUE_TERRACOTTA, WARPED_WART_BLOCK)
private val clothNames = listOf("Бордо", "Индиго", "Бирюза")
private const val courses = 9

/** A course is laid from the current shuttle bank to the opposite bank. */
internal data class DesignerWeave(val motif: Int = 0, val tone: Int = -1, val rows: Int = 0) {
    val nextBank: Int get() = if (rows % 2 == 0) 1 else -1
    val complete: Boolean get() = rows == courses

    fun touch(x: Double, left: Boolean): DesignerWeave = when {
        left && rows > 0 -> copy(rows = rows - 1)
        left && tone >= 0 -> copy(tone = -1)
        left -> copy(motif = (motif + 1) % crests.size)
        tone < 0 -> copy(tone = if (x < -.38) 0 else if (x > .38) 2 else 1)
        complete || nextBank * x < .20 -> this
        else -> copy(rows = rows + 1)
    }

    fun code() = "w1$motif${tone + 1}$rows"

    companion object {
        fun read(code: String): DesignerWeave? {
            if (code.length != 5 || !code.startsWith("w1") || code[2] !in '0'..'2' ||
                code[3] !in '0'..'3' || code[4] !in '0'..'9' || (code[3] == '0' && code[4] != '0')) return null
            return DesignerWeave(code[2] - '0', code[3] - '1', code[4] - '0')
        }
    }
}

internal class DesignerTapestry : DesignerStation() {
    override val faceZ = .206
    override val hint = "ЛКМ сменить герб · ПКМ по катушке и краям рамы"
    private var weave = DesignerWeave()
    private var movingUntil = 0L

    override fun encode() = weave.code()
    override fun decode(data: String): Boolean {
        val next = DesignerWeave.read(data) ?: return false
        if (finished && !next.complete) return false
        weave = next
        return true
    }

    override fun use(c: ExhibitContext, a: ExhibitClick) {
        c.tell(a.player, "Гобелен «${crests[weave.motif].name}» · ${clothNames[weave.tone]}")
    }

    override fun work(c: ExhibitContext, a: ExhibitClick) {
        if (c.now < movingUntil) return
        if (weave.complete && !a.left) {
            if (c.finish(a.player, encode(), "Гобелен «${crests[weave.motif].name}»",
                    mapOf(WHITE_WOOL to 6, STRING to 4))) {
                weave = DesignerWeave(motif = weave.motif)
                movingUntil = c.now + 6
            }
            return
        }
        val next = weave.touch(a.x, a.left)
        if (next != weave) {
            if (weave.rows != next.rows) movingUntil = c.now + 6
            c.sound(Sound.UI_LOOM_SELECT_PATTERN, .85f + next.rows * .065f)
            weave = next
        }
        val direction = if (weave.nextBank > 0) "справа" else "слева"
        c.tell(a.player, when {
            weave.tone < 0 -> "Герб «${crests[weave.motif].name}» · ПКМ по катушке"
            weave.complete -> "Снять · ПКМ · 6 белой шерсти и 4 нити"
            else -> "Ряд ${weave.rows + 1}/9 · ПКМ $direction · ЛКМ распустить"
        })
    }

    override fun draw(f: ExhibitFrame) = with(f) {
        val tone = weave.tone.coerceAtLeast(0)
        val field = cloth[tone]
        val border = clothEdges[tone]
        val low = if (finished) 1.49 else 1.74
        val high = 4.47
        val rowHeight = (high - low) / courses
        val raised = if (finished) courses else weave.rows
        val edge = low + rowHeight * raised
        val half = if (finished) 1.08 else .925
        val unit = half * .189
        val side = 1.20
        val wood = STRIPPED_DARK_OAK_WOOD

        box("crown", wood, 0, 4.655, -.025, 2.71, .14, .16)
        box("crown-fillet", STRIPPED_MANGROVE_WOOD, 0, 4.652, .062, 2.53, .058, .026)
        for (s in listOf(-1, 1)) {
            box("cap$s", GOLD_BLOCK, s * 1.355, 4.655, -.025, .105, .194, .205)
            box("finial$s", EXPOSED_COPPER, s * 1.442, 4.655, -.025, .075, .12, .122, roll = .18 * s)
            if (!finished) {
                box("foot$s", wood, s * 1.19, 1.099, 0, .34, .164, 1.03)
                box("post$s", STRIPPED_SPRUCE_WOOD, s * side, 2.95, -.12, .19, 3.74, .235)
                box("post-light$s", STRIPPED_OAK_WOOD, s * side, 2.94, .012, .064, 3.41, .04)
                box("post-head$s", wood, s * side, 4.80, -.12, .27, .112, .31)
                box("post-bead$s", GOLD_BLOCK, s * side, 4.886, -.12, .11, .09, .12, roll = .785)
                beam("brace$s", SPRUCE_PLANKS, s * side, 1.79, -.14, s * side, 1.14, -.44, .105)
            }
        }
        if (finished) {
            box("hanger-mast", wood, 0, 2.828, -.215, .179, 3.65, .195)
            box("hanger-joint", EXPOSED_COPPER, 0, 4.65, -.153, .24, .179, .282)
            box("hanger-base", wood, 0, 1.065, -.21, .781, .13, .449)
            for (s in listOf(-1, 1))
                beam("hanger-brace$s", STRIPPED_SPRUCE_WOOD, 0, 4.12, -.213, s * .77, 4.625, -.078, .087)
            for (i in -2..2) box("loop$i", border, i * .44, 4.562, .045, .171, .26, .132)
            box("hem", border, 0, low - .06, 0, 2 * half, .145, .09)
            box("hem-gold", YELLOW_WOOL, 0, low - .07, .051, 2 * half - .012, .036, .025)
            for (i in -5..5) {
                val h = .13 + .033 * (5 - kotlin.math.abs(i))
                box("fringe$i", if (i % 2 == 0) YELLOW_WOOL else field, i * .201, low - .125 - h / 2, 0, .111, h, .065)
            }
        } else {
            box("sill", wood, 0, 1.089, -.045, 2.79, .178, 1.025)
            box("roll", STRIPPED_OAK_WOOD, 0, 1.674, -.036, 2.45, .146, .177)
            box("comb", wood, 0, 4.515, -.061, 2.39, .107, .139)
            for (i in -8..8) {
                val x = i * .117
                val slack = if (weave.tone < 0) (i % 3) * .036 else 0.0
                beam("warp$i", if (i % 2 == 0) SMOOTH_SANDSTONE else STRIPPED_BIRCH_WOOD,
                    x + slack, 1.691, -.071, x, 4.52, -.071, .024, ticks = 5)
            }
            for (i in 0..2) {
                val x = (i - 1) * .77
                val y = if (i == weave.tone) 1.419 else 1.366
                for (s in listOf(-1, 1)) {
                    box("spool$i-$s", STRIPPED_BIRCH_WOOD, x, y + s * .158, .28, .455, .061, .336, ticks = 4)
                }
                box("thread$i", cloth[i], x, y, .28, .36, .262, .278, ticks = 4)
                box("thread-belt$i", clothEdges[i], x, y + .021, .282, .373, .057, .287, ticks = 4)
            }
            val shuttle = -weave.nextBank * .984
            val y = minOf(edge + .093, 4.50)
            box("rail", STRIPPED_SPRUCE_WOOD, 0, y - .069, .105, 2.473, .045, .117, ticks = 6)
            box("shuttle", STRIPPED_BIRCH_WOOD, shuttle, y, .206, .43, .125, .168, ticks = 6)
            box("bobbin", field, shuttle, y, .261, .226, .149, .104, ticks = 6)
            if (!weave.complete && weave.tone >= 0) {
                box("catch", GOLD_BLOCK, -shuttle, y, .208, .166, .166, .107, roll = .785, lit = true)
            }
        }
        // The muted punched cartoon remains visible above the last laid course.
        if (raised > 0) {
            val h = edge - low
            box("cloth", field, 0, low + h / 2, .006, half * 2, h, .099, ticks = 6)
            for (s in listOf(-1, 1)) {
                box("selvedge$s", border, s * (half - .056), low + h / 2, .01, .126, h + .012, .112, ticks = 6)
                box("piping$s", YELLOW_WOOL, s * (half - .117), low + h / 2, .067, .035, h - .012, .023, ticks = 6)
            }
        }
        val pattern = crests[weave.motif].rows
        for ((r, row) in pattern.withIndex()) {
            val woven = courses - r <= raised
            val y = high - rowHeight * (r + .5)
            var k = 0
            while (k < row.length) {
                if (row[k] != '#') { k++; continue }
                val start = k
                while (k < row.length && row[k] == '#') k++
                val x = (start + k - 9) * unit / 2
                val color = if (!woven) STRIPPED_SPRUCE_WOOD else if (r == 0 || r == 6) WHITE_WOOL else YELLOW_WOOL
                box("crest$r-$start", color, x, y, if (woven) .07 else -.065,
                    (k - start) * unit, if (woven) rowHeight - .006 else rowHeight * .58, .039)
            }
        }
    }
}
