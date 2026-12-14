package ru.arc.weaving

import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer
import org.bukkit.Material
import org.bukkit.Material.*
import org.bukkit.Sound
import kotlin.math.abs

private const val sidePanel = 1.418
private const val panelMid = 2.179
private val fields = listOf("Ножки", "Корпус", "Ручки", "Отделка")
private val legs = listOf("Точёные", "Косые", "Полозья")
private val bodies = listOf("Комод", "Буфет", "Витрина")
private val handles = listOf("Кнопки", "Скобы", "Кольца")
private val finishes = listOf("Янтарь", "Вишня", "Прилив", "Орех")
private val woods = listOf(STRIPPED_OAK_WOOD, STRIPPED_MANGROVE_WOOD, STRIPPED_WARPED_HYPHAE, STRIPPED_SPRUCE_WOOD)
private val panels = listOf(STRIPPED_BIRCH_WOOD, CHERRY_PLANKS, WARPED_PLANKS, STRIPPED_DARK_OAK_WOOD)
private val fittings = listOf(GOLD_BLOCK, COPPER_BLOCK, IRON_BLOCK, GOLD_BLOCK)

internal data class DesignerModel(val leg: Int = 0, val body: Int = 0, val handle: Int = 0, val finish: Int = 0) {
    fun code() = "$leg$body$handle$finish"
    fun select(part: Int, left: Boolean): DesignerModel {
        fun next(i: Int, count: Int) = (i + if (left) count - 1 else 1) % count
        return when (part) {
            0 -> copy(leg = next(leg, legs.size))
            1 -> copy(body = next(body, bodies.size))
            2 -> copy(handle = next(handle, handles.size))
            3 -> copy(finish = next(finish, finishes.size))
            else -> this
        }
    }

    fun label(part: Int): String = when (part) {
        0 -> legs[leg]
        1 -> bodies[body]
        2 -> handles[handle]
        else -> finishes[finish]
    }

    companion object {
        fun read(code: String): DesignerModel? {
            if (code.length != 4 || code.take(3).any { it !in '0'..'2' } || code[3] !in '0'..'3') return null
            return DesignerModel(code[0] - '0', code[1] - '0', code[2] - '0', code[3] - '0')
        }

        fun panel(x: Double, y: Double): Int? {
            if (abs(x) < sidePanel) return null
            return (if (x > 0) 2 else 0) + (if (y > panelMid) 1 else 0)
        }
    }
}

internal data class DesignerPrint(val model: DesignerModel, val maker: String, val name: String) {
    fun code() = "d1|${model.code()}|$maker|$name"
    val title: String get() = "${bodies[model.body]} «$name»"

    companion object {
        private fun clean(text: String, length: Int): String =
            text.filter { it.isLetterOrDigit() || it in " ._-" }.take(length).trim()

        fun sign(model: DesignerModel, player: String, title: String?) =
            DesignerPrint(model, clean(player, 16).ifEmpty { "Мастер" },
                clean(title.orEmpty(), 22).ifEmpty { finishes[model.finish] })

        fun read(code: String): DesignerPrint? {
            val p = code.split('|', limit = 4)
            if (p.size != 4 || p[0] != "d1") return null
            val model = DesignerModel.read(p[1]) ?: return null
            return sign(model, p[2], p[3]).takeIf { it.code() == code }
        }
    }
}

/** The drawing and the last sealed copy are kept separately. Editing does not destroy a saved series. */
internal data class DesignerDesk(val draft: DesignerModel = DesignerModel(), val saved: DesignerPrint? = null) {
    fun code() = "s1${draft.code()}|${saved?.code().orEmpty()}"
    fun recall() = if (saved == null) this else copy(draft = saved.model)
    fun seal(player: String, name: String?) = if (saved?.model == draft && name == null) this
        else copy(saved = DesignerPrint.sign(draft, player, name))

    companion object {
        fun read(code: String): DesignerDesk? {
            if (code.length < 7 || !code.startsWith("s1") || code[6] != '|') return null
            val draft = DesignerModel.read(code.substring(2, 6)) ?: return null
            val saved = if (code.length == 7) null else DesignerPrint.read(code.substring(7)) ?: return null
            return DesignerDesk(draft, saved)
        }
    }
}

internal class DesignerCabinet : DesignerStation() {
    override val hint = "Детали сбоку · В центре ПКМ запись, ЛКМ возврат"
    override val faceZ = .384
    private var desk = DesignerDesk()
    private var sealedAt: Long? = null
    private var selected = -1

    override fun encode() = desk.code()
    override fun decode(data: String): Boolean {
        desk = if (finished) {
            val print = DesignerPrint.read(data) ?: return false
            DesignerDesk(print.model, print)
        } else DesignerDesk.read(data) ?: return false
        return true
    }

    override fun use(c: ExhibitContext, a: ExhibitClick) {
        val print = desk.saved ?: return
        c.tell(a.player, "${print.title} · Мастер ${print.maker}")
    }

    override fun tick(c: ExhibitContext): Boolean {
        val at = sealedAt ?: return false
        if (c.now - at <= 240) return false
        sealedAt = null
        return true
    }

    override fun work(c: ExhibitContext, a: ExhibitClick) {
        val part = DesignerModel.panel(a.x, a.y)
        if (part != null) {
            selected = part
            sealedAt = null
            desk = desk.copy(draft = desk.draft.select(part, a.left))
            c.sound(Sound.BLOCK_WOODEN_TRAPDOOR_CLOSE, .86f + .13f * part, .4f)
            c.tell(a.player, "${fields[part]} · ${desk.draft.label(part)} · ПКМ в центре сохранить")
            return
        }
        selected = -1
        if (a.left) {
            sealedAt = null
            desk = desk.recall()
            val print = desk.saved
            c.tell(a.player, if (print == null) "Для имени возьми переименованную бумагу"
                else "${print.title} · ПКМ в центре для сборки")
            return
        }
        val name = if (a.hand.type == PAPER) a.hand.itemMeta?.displayName()
            ?.let { PlainTextComponentSerializer.plainText().serialize(it) } else null
        val next = desk.seal(a.player.name, name)
        val stamp = sealedAt
        if (stamp == null || next != desk || c.now - stamp > 240) {
            desk = next
            sealedAt = c.now
            c.sound(Sound.UI_CARTOGRAPHY_TABLE_TAKE_RESULT, 1.09f)
            c.tell(a.player, "Собрать · ПКМ · 6 дубовых досок и 2 кусочка железа")
            return
        }
        if (c.now - stamp < 5) return
        val print = desk.saved ?: return
        if (c.finish(a.player, print.code(), print.title, mapOf(OAK_PLANKS to 6, IRON_NUGGET to 2))) {
            sealedAt = null
        }
    }

    override fun draw(f: ExhibitFrame) {
        if (!finished) f.worktable(desk, selected, sealedAt != null)
        f.cabinet(desk.draft, finished)
        val print = desk.saved
        if (finished && print != null) {
            f.box("stamp", STRIPPED_DARK_OAK_WOOD, 0, 1.285, .436, 1.435, .161, .043)
            f.text("maker", print.maker, 0, 1.282, .461, .339)
        } else {
            f.text("drawing", print?.title ?: "ПКМ · Сохранить чертёж", 0, 1.173, .603, .267, 0xDCEFFE)
        }
    }
}

private fun ExhibitFrame.worktable(desk: DesignerDesk, selected: Int, stamped: Boolean) {
    val wood = STRIPPED_DARK_OAK_WOOD
    box("table", STRIPPED_SPRUCE_WOOD, 0, 1.103, 0, 4.837, .207, 1.117)
    box("lip", wood, 0, 1.023, .535, 4.891, .095, .091)
    box("draft", BLUE_TERRACOTTA, 0, 1.175, .526, 2.608, .174, .128)
    box("vellum", SMOOTH_SANDSTONE, 0, 1.22, -.043, 2.731, .036, .929)
    for (s in listOf(-1, 1)) {
        box("trestle$s", wood, s * 1.981, .535, -.083, .252, .965, .734)
        box("tread$s", SPRUCE_PLANKS, s * 1.981, .076, -.064, .491, .152, .938)
        beam("brace$s", SPRUCE_PLANKS, s * 1.101, .999, .057, s * 1.967, .392, .079, .163)
        box("board$s", wood, s * 1.902, 2.201, -.311, .943, 2.07, .197)
        box("cornice$s", STRIPPED_SPRUCE_WOOD, s * 1.902, 3.243, -.283, 1.031, .105, .365)
        box("finial$s", GOLD_BLOCK, s * 1.902, 3.308, -.257, .151, .151, .18, roll = .7854)
        box("roll$s", BONE_BLOCK, s * 1.287, 1.282, -.02, .108, .125, .917)
    }
    for (part in 0..3) {
        val x = if (part < 2) -1.902 else 1.902
        val y = if (part % 2 == 0) 1.704 else 2.688
        val front = if (part == selected) .298 else .194
        box("tile$part", if (part == selected) WARPED_PLANKS else BLUE_TERRACOTTA,
            x, y, (front - .31) / 2, .834, .873, front + .31, ticks = 4)
        text("label$part", fields[part], x, y - .286, front + .014, .377, 0xFFF0CB, ticks = 4)
        when (part) {
            0 -> {
                box("sample-top", STRIPPED_OAK_WOOD, x, y + .271, front + .05, .508, .081, .142, ticks = 4)
                for (s in listOf(-1, 1)) box("foot$s", STRIPPED_BIRCH_WOOD, x + s * .169, y + .028,
                    front + .052, .082, .409, .115, roll = s * .146, ticks = 4)
            }
            1 -> {
                box("mini-case", STRIPPED_OAK_WOOD, x, y + .059, front + .053, .556, .497, .115, ticks = 4)
                for (s in listOf(-1, 1)) box("mini-door$s", STRIPPED_BIRCH_WOOD, x + s * .121,
                    y + .059, front + .127, .217, .382, .062, ticks = 4)
            }
            2 -> {
                for (s in listOf(-1, 1)) box("plug$s", COPPER_BLOCK, x + s * .207, y + .106,
                    front + .09, .125, .149, .204, ticks = 4)
                box("bar", GOLD_BLOCK, x, y + .105, front + .185, .497, .078, .094, ticks = 4)
            }
            else -> for (i in 0..3) box("paint$i", woods[i], x + (i - 1.5) * .14,
                y + .081, front + .085, .127, if (i == desk.draft.finish) .498 else .351, .185, ticks = 4)
        }
    }
    val y = if (stamped) 1.284 else 1.341
    box("ink", wood, 1.101, 1.255, .435, .257, .084, .179)
    box("seal", RED_WOOL, 1.101, y, .437, .136, .097, .129, roll = .422, ticks = 4)
    box("seal-head", GOLD_BLOCK, 1.101, y + .079, .437, .168, .072, .159, ticks = 4)
    box("seal-grip", wood, 1.101, y + .176, .437, .081, .129, .091, ticks = 4)
}

private fun ExhibitFrame.cabinet(m: DesignerModel, product: Boolean) {
    val frame = woods[m.finish]
    val panel = panels[m.finish]
    val brass = fittings[m.finish]
    val shadow = STRIPPED_DARK_OAK_WOOD
    val scale = if (product) 1.41 else 1.0
    val floor = if (product) .01 else 1.238
    val sill = if (product) 1.292 else 1.755
    val h = (if (m.body == 0) 1.075 else 1.417) * scale
    val w = 1.073 * scale
    val mid = sill + h / 2
    val top = sill + h
    val foot = w * .777
    val rise = sill - floor
    fun detail(key: String, mat: Material, x: Double, y: Double, z: Double, width: Double, height: Double, depth: Double) =
        box(key, mat, x, y, z, width, height, depth, ticks = 5)
    for (s in listOf(-1, 1)) {
        for (z in listOf(-1, 1)) {
            val id = "$s-$z"
            val x = s * foot
            val back = z * .302
            when (m.leg) {
                0 -> {
                    detail("post$id", frame, x, floor + rise * .507, back, .129 * scale, rise, .135)
                    detail("bead$id", brass, x, floor + rise * .667, back, .176 * scale, .076 * scale, .178)
                    detail("ankle$id", panel, x, floor + rise * .273, back, .181 * scale, rise * .23, .171)
                }
                1 -> beam("post$id", frame, s * (foot + .176), floor + .043, back, x, sill, back, .147 * scale, ticks = 5)
                else -> detail("post$id", frame, x, floor + rise * .52, back, .14 * scale, rise * .897, .147)
            }
            if (m.leg != 2) detail("shoe$id", shadow, x + if (m.leg == 1) s * .176 else .0,
                floor + .046, back, .183 * scale, .092, .198)
        }
        if (m.leg == 2) detail("runner$s", shadow, s * foot, floor + .069, .0, .246 * scale, .138, .932)
        detail("side$s", frame, s * (w - .078), mid, -.012, .156, h + .037, .773)
        detail("mullion$s", shadow, s * (w - .102), mid, .365, .078, h - .037, .075)
    }
    detail("rear", shadow, .0, mid, -.36, 2 * w - .03, h, .126)
    detail("sill", frame, .0, sill, .0, 2 * w + .065, .142 * scale, .857)
    detail("top", frame, .0, top, .0, 2 * w + .136, .135 * scale, .959)
    detail("fillet", brass, .0, top - .079 * scale, .0, 2 * w + .084, .046 * scale, .881)
    val span = w - .163
    fun handle(id: String, x: Double, y: Double) {
        when (m.handle) {
            0 -> {
                detail("boss$id", shadow, x, y, .447, .16, .155, .057)
                detail("knob$id", brass, x, y, .501, .105, .107, .099)
            }
            1 -> {
                for (s in listOf(-1, 1)) detail("pivot$id-$s", brass, x + s * .106, y, .468, .046, .075, .129)
                detail("pull$id", brass, x, y, .542, .273, .047, .057)
            }
            else -> {
                detail("hinge$id", brass, x, y + .071, .471, .124, .067, .109)
                for (s in listOf(-1, 1)) detail("link$id-$s", brass, x + s * .074, y, .517, .039, .133, .038)
                detail("ring$id", brass, x, y - .073, .517, .192, .042, .043)
            }
        }
    }
    fun drawer(i: Int, y: Double, height: Double) {
        detail("drawer$i", frame, .0, y, .0, span * 2, height, .736)
        detail("inset$i", panel, .0, y, .391, 2 * span - .082, height - .052, .073)
        for (s in listOf(-1, 1)) handle("drawer$i-$s", s * span * .519, y)
    }
    when (m.body) {
        0 -> {
            val stride = (h - .164 * scale) / 3
            for (i in -1..1) drawer(i, mid + i * stride, stride - .021)
        }
        1 -> {
            for (s in listOf(-1, 1)) {
                detail("door$s", frame, s * span / 2, mid, .313, span - .019, h - .163 * scale, .119)
                detail("field$s", panel, s * span / 2, mid, .391, span - .132, h - .301 * scale, .067)
                handle("door$s", s * .217, mid)
            }
        }
        else -> {
            drawer(0, sill + .243 * scale, .294 * scale)
            detail("shelf", frame, .0, sill + .421 * scale, -.025, 2 * span, .082, .761)
            detail("lining", panel, .0, sill + .902 * scale, -.286, 2 * span, .84 * scale, .055)
            for (s in listOf(-1, 1)) {
                val x = s * span * .49
                val y = sill + .421 * scale + .04
                val clay = if (s == 1) LIGHT_BLUE_TERRACOTTA else WHITE_TERRACOTTA
                detail("bowl$s", clay, x, y + .154 * scale, .0, .428 * scale, .308 * scale, .327)
                detail("vase$s", clay, x, y + .386 * scale, .0, .246 * scale, .191 * scale, .227)
                detail("rim$s", brass, x, y + .487 * scale, .0, .318 * scale, .063 * scale, .278)
            }
        }
    }
}
