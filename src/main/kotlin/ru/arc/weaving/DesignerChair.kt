package ru.arc.weaving

import org.bukkit.GameMode
import org.bukkit.Material.*
import org.bukkit.Sound
import kotlin.math.abs
import kotlin.math.roundToInt

private val velvet = listOf(RED_WOOL, CYAN_WOOL, PURPLE_WOOL)
private val seams = listOf(RED_NETHER_BRICKS, WARPED_PLANKS, PURPLE_TERRACOTTA)
private val piping = listOf(GOLD_BLOCK, IRON_BLOCK, COPPER_BLOCK)
private val trimNames = listOf("Золото", "Серебро", "Медь")
private val colors = listOf("Вишня", "Лагуна", "Сирень")
private const val cornerX = .399
private const val middle = 2.203
private const val pitchX = .343
private const val pitchY = .281
private const val seatY = 1.553

internal data class DesignerUpholstery(
    val corners: Int = 0, val buttons: Int = 0, val trim: Int = 0, val fabric: Int = 0,
) {
    val taut: Boolean get() = corners == 15
    val ready: Boolean get() = taut && buttons != 0

    fun touch(x: Double, y: Double, left: Boolean): DesignerUpholstery {
        if (left) return copy(trim = (trim + 1) % piping.size)
        if (x < -.82) return copy(fabric = (fabric + 1) % velvet.size)
        if (abs(x) > .71 || y !in 1.646..2.804) return this
        if (!taut) {
            if (abs(x) < .117 || abs(y - middle) < .091) return this
            val corner = (if (x > 0) 1 else 0) + (if (y > middle) 2 else 0)
            return copy(corners = corners or (1 shl corner))
        }
        val column = (x / pitchX).roundToInt().coerceIn(-1, 1)
        val row = ((y - middle) / pitchY).roundToInt().coerceIn(-1, 1)
        return copy(buttons = buttons xor (1 shl (4 + 3 * row + column)))
    }

    fun code() = "u1$fabric$trim${corners.toString(16)}${buttons.toString(16).padStart(3, '0')}"

    companion object {
        fun read(code: String): DesignerUpholstery? {
            if (code.length != 8 || !code.startsWith("u1") || code[2] !in '0'..'2' ||
                code[3] !in '0'..'2' || code.drop(4).any { it !in "0123456789abcdef" }) return null
            val next = DesignerUpholstery(code[4].digitToInt(16), code.drop(5).toInt(16), code[3] - '0', code[2] - '0')
            return next.takeIf { it.buttons <= 511 && (it.taut || it.buttons == 0) }
        }
    }
}

internal class DesignerChair : DesignerStation() {
    override val faceZ = -.11
    override val hint = "ПКМ по углам и пуговицам · ЛКМ сменить кант"
    private var cover = DesignerUpholstery()
    private var pressUntil = 0L

    internal class Guide(val part: LoomDisplayPart, val stage: String, val action: String, val labelY: Float = .16f)

    /** Suggest one free corner without imposing an order or prescribing a button pattern. */
    fun guide(frame: ExhibitFrame): Guide? {
        if (finished || pressUntil != 0L) return null
        fun part(key: String) = frame.boxes.first { it.key == key }
        val corner = (0..3).firstOrNull { cover.corners and (1 shl it) == 0 }
        return when {
            corner != null -> Guide(part("tack$corner"), "Угол ${cover.corners.countOneBits() + 1}/4", "Натяни обивку")
            !cover.ready -> Guide(part("button4"), "Спинка", "Выбери рисунок пуговиц", .46f)
            else -> Guide(part("press-knob"), "Пресс", "Закрепи обивку")
        }
    }

    override fun tick(c: ExhibitContext): Boolean {
        if (pressUntil == 0L || c.now < pressUntil) return false
        pressUntil = 0L
        return true
    }

    override fun encode() = cover.code()
    override fun decode(data: String): Boolean {
        val next = DesignerUpholstery.read(data) ?: return false
        if (finished && !next.ready) return false
        cover = next
        return true
    }

    override fun use(c: ExhibitContext, a: ExhibitClick) {
        if (a.left) c.tell(a.player, "Кресло «${colors[cover.fabric]}» · ПКМ сесть")
        else c.sit(a.player, 0, seatY, .098)
    }

    override fun work(c: ExhibitContext, a: ExhibitClick) {
        if (c.now < pressUntil) return
        if (!a.left && a.x > .82 && cover.ready) {
            if (c.finish(a.player, encode(), "Кресло «${colors[cover.fabric]}»",
                    mapOf(OAK_PLANKS to 4, WHITE_WOOL to 3))) {
                cover = DesignerUpholstery(trim = cover.trim, fabric = cover.fabric)
                pressUntil = c.now + 6
            }
            return
        }
        val next = cover.touch(a.x, a.y, a.left)
        if (next != cover) {
            c.sound(if (next.buttons != cover.buttons) Sound.BLOCK_TRIPWIRE_CLICK_ON else Sound.BLOCK_WOOL_PLACE, 1.21f)
            cover = next
        }
        c.tell(a.player, when {
            a.left -> "Кант «${trimNames[cover.trim]}» · Ткань на катушках слева"
            a.x < -.82 -> "Ткань «${colors[cover.fabric]}» · ЛКМ сменить кант"
            !cover.taut -> "Углы ${cover.corners.countOneBits()}/4 · ПКМ по золотым меткам"
            !cover.ready -> "ПКМ по спинке · Выбери рисунок пуговиц"
            a.player.gameMode == GameMode.CREATIVE -> "ПКМ по прессу · Материалы не нужны"
            else -> "ПКМ по прессу · 4 дубовые доски и 3 белой шерсти"
        })
    }

    override fun draw(f: ExhibitFrame) = with(f) {
        val wood = STRIPPED_DARK_OAK_WOOD
        val fabric = velvet[cover.fabric]
        val shade = seams[cover.fabric]
        val trim = piping[cover.trim]

        if (!finished) {
            box("bench", SPRUCE_PLANKS, 0, 1.055, -.026, 2.819, .110, 1.114)
            box("apron", wood, 0, 1.049, .527, 2.855, .084, .085)
            // Standing swatches on the left. The right-hand hand press closes only after tufting.
            for (i in 0..2) {
                val y = 1.306 + i * .306
                val x = if (i == cover.fabric) -1.032 else -1.118
                box("bolt$i", velvet[i], x, y, -.062, .36, .261, .574, ticks = 4)
                box("bolt-end$i", STRIPPED_BIRCH_WOOD, x, y, .231, .168, .17, .086, ticks = 4)
                box("bolt-core$i", wood, x, y, .282, .072, .077, .042, ticks = 4)
            }
            for (i in 0..3) box("shelf$i", wood, -1.11, 1.153 + i * .306, -.097, .548, .060, .66)
            box("rack", STRIPPED_SPRUCE_WOOD, -1.11, 1.631, -.417, .565, 1.045, .081)
            box("press-base", POLISHED_BLACKSTONE, 1.11, 1.193, -.075, .536, .177, .827)
            box("press-post", POLISHED_DEEPSLATE, 1.11, 1.686, -.332, .258, .961, .24)
            box("press-jaw", POLISHED_BLACKSTONE, 1.11, 2.129, -.052, .347, .161, .728)
            val travel = if (pressUntil == 0L) .0 else .177
            box("press-spine", IRON_BLOCK, 1.11, 1.990 - travel / 2, .154, .086, .777 + travel, .086, ticks = 4)
            box("press-pad", COPPER_BLOCK, 1.11, 1.598 - travel, .154, .315, .124, .315, ticks = 4)
            box("press-knob", if (cover.ready) GOLD_BLOCK else COPPER_BLOCK,
                1.11, 2.355, .154, .47, .119, .151, roll = if (cover.ready) -.27 else 0, lit = cover.ready, ticks = 4)
            box("press-die", trim, 1.11, 1.314, .154, .252, .091, .197)
        }
        val base = if (finished) 1.0 else 1.105
        val foot = if (finished) .417 else .594
        for (s in listOf(-1, 1)) {
            for (z in listOf(-1, 1)) {
                beam("leg$s-$z", wood, s * foot, base + .027, z * .393, s * .538, 1.376, z * .339, .121)
                box("shoe$s-$z", trim, s * foot, base + .032, z * .393, .132, .064, .129)
            }
        }
        box("seat-rail", wood, 0, 1.311, 0, 1.429, .117, .967)
        box("seat-welt", trim, 0, 1.378, .043, 1.446, .037, .921)
        box("seat", fabric, 0, seatY - .083, .049, 1.395, .166, .942)
        box("back", wood, 0, 2.076, -.438, 1.307, 1.477, .156)
        box("underlay", shade, 0, 2.166, -.320, 1.202, 1.207, .115)
        box("crown", wood, 0, 2.769, -.407, .842, .188, .209)
        box("peak", trim, 0, 2.83, -.406, .139, .139, .156, roll = .7854)
        box("back-top", fabric, 0, 2.655, -.318, 1.05, .170, .174)
        box("forehead", trim, 0, 2.744, -.285, 1.159, .044, .07)
        for (s in listOf(-1, 1)) {
            box("upright$s", wood, s * .64, 2.131, -.391, .132, 1.289, .242)
            box("wing$s", fabric, s * .617, 2.214, -.242, .149, .936, .348, roll = -.048 * s)
            box("back-welt$s", trim, s * .558, 2.219, -.198, .049, 1.063, .095)
            box("arm-rail$s", wood, s * .641, 1.643, .097, .158, .354, .776)
            box("arm-piping$s", trim, s * .641, 1.787, .062, .237, .081, .926)
            box("arm$s", fabric, s * .641, 1.893, .062, .266, .174, .946)
            box("arm-nail$s", trim, s * .641, 1.678, .496, .082, .082, .048, roll = .7854)
        }
        // Each button compresses its own padded tile, leaving the welt and neighbours proud.
        for (row in -1..1) for (col in -1..1) {
            val i = 4 + row * 3 + col
            val pin = cover.buttons and (1 shl i) != 0
            val x = col * pitchX
            val y = middle + row * pitchY
            val z = when {
                pin -> -.252
                !cover.taut && row != 0 && col != 0 -> -.174
                else -> -.209
            }
            box("pad$i", fabric, x, y, z, .336, .276, .178, ticks = 4)
            if (pin || !finished && cover.taut) {
                box("button$i", if (pin) trim else shade, x, y, z + .094,
                    if (pin) .082 else .053, if (pin) .082 else .053, .049, roll = .785, ticks = 4)
            }
        }
        if (!finished) for (i in 0..3) {
            val s = if (i % 2 == 0) -1 else 1
            val h = if (i < 2) -1 else 1
            val set = cover.corners and (1 shl i) != 0
            val x = s * if (set) .534 else cornerX
            val y = middle + h * if (set) .459 else .334
            box("flap$i", fabric, x, y, if (set) -.236 else -.063,
                if (set) .111 else .223, .141, .085, roll = if (set) 0 else -.51 * s * h, ticks = 4)
            box("tack$i", if (set) trim else GOLD_BLOCK, x, y, if (set) -.138 else .003,
                if (set) .047 else .107, if (set) .047 else .107, .066, roll = .7854, lit = !set, ticks = 4)
        }
    }
}
