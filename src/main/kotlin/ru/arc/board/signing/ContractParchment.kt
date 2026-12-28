package ru.arc.board.signing

import net.kyori.adventure.text.Component
import ru.arc.paper.menu.DialogTextLayout
import kotlin.math.cos
import kotlin.math.min
import kotlin.math.sin

/** All values belong to the same immutable proposal. Monetary values are formatted coin counts. */
internal data class SigningSheet(
    val customer: String,
    val contractor: String,
    val terms: String,
    val payment: String,
    val penalty: String,
    val deadline: String,
    val signerIsCustomer: Boolean,
    val otherSigned: Boolean = false,
)

internal enum class SigningPhase(val instruction: String) {
    READ("Наведите на «Подписать»  ·  Пробел — в меню"),
    AIM("Держите Shift 1 секунду и не отводите прицел"),
    ALIGN("Держите Shift и наведите на подпись"),
    HOLD("Держите Shift  ·  Не отводите прицел"),
    RELEASE("Отпустите Shift  ·  Пробел — в меню"),
    PENDING("Проверяем договор…"),
    SUCCESS("Договор заключён"),
    FAILURE("Подпись не подтверждена");

    fun aimHint(blockedByRoller: Boolean, crouching: Boolean) = when {
        !blockedByRoller -> instruction
        crouching -> "Отпустите Shift и подойдите ближе"
        else -> "Подойдите ближе к столу"
    }

    fun instruction(second: Boolean) = if (this == SUCCESS && !second) "Предложение отправлено" else instruction
}

/** Front of the sheet in font pixels, with +x right, +y down and +z towards the reader. */
internal sealed class ParchmentPart(val key: String, val x: Double, val y: Double, val z: Double) {
    class Strip(
        key: String, x: Double, y: Double, z: Double, val w: Double, val h: Double, val rgb: Int,
        val radians: Float = 0f,
    ) : ParchmentPart(key, x, y, z)
    class Roller(key: String, y: Double, z: Double, val w: Double, val h: Double, val d: Double, val material: String) :
        ParchmentPart(key, 0.0, y, z)
    class Artwork(key: String, y: Double, z: Double, val codepoint: Int, val w: Double, val h: Double, val fontHeight: Int) :
        ParchmentPart(key, 0.0, y, z)
    class Text(
        key: String, x: Double, y: Double, val value: String, val rgb: Int, val size: Double,
        val italic: Boolean = false, z: Double = 1.8,
    ) : ParchmentPart(key, x, y, z) {
        // The far edge is foreshortened from eye height at a desk. Keep width and word wrapping unchanged.
        val heightScale = when {
            key == "title" || key == "plainTitle" -> .96
            y < -8 -> 1.20
            y < 30 -> 1.10
            else -> 1.0
        }
    }
    // FEATHER uses the generated item's 7.5..8.5 caps. Seat the rear face on the writing surface.
    class Quill(x: Double, y: Double, surface: Double, val radians: Float = 0f) :
        ParchmentPart("quill", x, y, surface + ContractParchment.QUILL_SIZE / 32)
}

internal class ContractParchment(private val sheet: SigningSheet) {
    private val signer = if (sheet.signerIsCustomer) sheet.customer else sheet.contractor
    private val signX = signatureX(sheet.signerIsCustomer)
    private val signatureSize = signatureSize(signer)
    private val inkStops = signer.runningFold(0.0) { pen, glyph -> pen + width(glyph.toString()) * signatureSize }
    private val signedWidth = inkStops.last()

    val body = buildList<ParchmentPart> {
        // The small plain sheet, double rule and wax sit under the pack artwork. No missing-glyph boxes.
        add(ParchmentPart.Roller("edge", 0.0, .18, 255.0, 191.0, .36, "BROWN_TERRACOTTA"))
        add(ParchmentPart.Strip("vellum", 0.0, 0.0, .4, 253.0, 190.0, 0xF5DFAB))
        for (side in listOf(-1, 1)) {
            add(ParchmentPart.Strip("margin$side", 119.5 * side, 0.0, .5, 1.5, 175.0, 0xAA743D))
            add(ParchmentPart.Strip("fillet$side", 0.0, 87.0 * side, .55, 240.0, 1.0, 0xAA743D))
            addAll(rollers.getValue(side))
        }
        add(ParchmentPart.Artwork("charter", 0.0, .8, 0xF5400, 256.0, 192.0, 48))
        add(ParchmentPart.Text("title", 0.0, -73.5, "Договор", WINE, .94))
        add(ParchmentPart.Text("plainTitle", 0.0, -73.5, "Договор", WINE, 2.1))
        val lines = wrap(sheet.terms)
        val spacing = min(13.0, 50.0 / lines.size)
        val scale = min(1.0, spacing / 10.3)
        lines.forEachIndexed { index, line ->
            val x = -106.0 + width(line) * scale / 2
            val y = -35.0 + (index - (lines.size - 1) / 2.0) * spacing
            add(ParchmentPart.Text("terms$index", x, y, line, INK, scale))
        }
        add(ParchmentPart.Strip("termsEnd", 0.0, -8.0, 1.12, 210.0, .85, 0xB68D50))
        fun row(key: String, y: Double, caption: String, value: String, rgb: Int) {
            add(ParchmentPart.Text(key + "Label", -106.0 + width(caption) / 2.0, y, caption, INK, 1.0))
            add(ParchmentPart.Text(key, 106.0 - width(value) / 2.0, y, value, rgb, 1.0))
        }
        row("deadline", 1.0, "Срок", sheet.deadline, INK)
        row("payment", 14.0, "Оплата", sheet.payment + COIN, 0x154F67)
        row("penalty", 27.0, "Неустойка за просрочку",
            if (sheet.penalty == "0") "Нет" else "−" + sheet.penalty + COIN, WINE)

        fun party(key: String, x: Double, role: String, name: String) {
            add(ParchmentPart.Text(key + "Role", x, 50.5, role, WINE, .88))
            add(ParchmentPart.Strip(key + "Line", x, 70.0, 1.15, SIGN_W, .85, 0x9F7141))
            add(ParchmentPart.Text(key, x, 78.5, name, INK, min(1.0, 70.0 / width(name))))
        }
        party("customer", -FIELD_X, "Заказчик", sheet.customer)
        party("contractor", FIELD_X, "Исполнитель", sheet.contractor)
        if (sheet.otherSigned) {
            add(ParchmentPart.Text("customerInk", -FIELD_X, SIGN_Y, sheet.customer, BLUE,
                signatureSize(sheet.customer), italic = true))
        }
    }

    /** The contractor inspects this copy. Neither the quill nor a signing gesture is active yet. */
    fun invitation() = listOf(
        ParchmentPart.Text("notice", 0.0, 39.0, "Нажмите на договор, чтобы открыть условия", WINE, .88),
        ParchmentPart.Text("label", signX, SIGN_Y, "Открыть", BLUE, 1.06, italic = true),
        ParchmentPart.Strip("target", signX, 70.0, TARGET_DEPTH, SIGN_W, 1.6, BLUE),
    )

    /** The first signature remains visible for the second party. Only a confirmed result adds new ink or wax. */
    fun controls(phase: SigningPhase, ticks: Int = 0): List<ParchmentPart> = buildList {
        val notice = when {
            phase == SigningPhase.SUCCESS -> if (sheet.otherSigned) null else "Оплата в резерве"
            phase == SigningPhase.PENDING || phase == SigningPhase.FAILURE -> null
            sheet.signerIsCustomer -> "При подписи оплата уйдёт в резерв"
            sheet.penalty == "0" -> "При подписании с вас ничего не спишут"
            else -> "При просрочке оплата уменьшится"
        }
        if (notice != null) add(ParchmentPart.Text("notice", 0.0, 39.0, notice, WINE, .88))
        if (phase == SigningPhase.SUCCESS) {
            // Reveal each glyph as the nib enters it. A narrow i and a wide M take different times.
            val travel = signedWidth * (ticks.toDouble() / INK_TICKS).coerceIn(0.0, 1.0)
            val count = inkStops.indexOfFirst { it >= travel }
            val written = signer.take(count)
            val extent = inkStops[count]
            val center = signX
            if (written.isNotEmpty()) {
                add(ParchmentPart.Text("signature", center + (extent - signedWidth) / 2, SIGN_Y, written, BLUE, signatureSize, italic = true))
            }
            if (ticks <= INK_TICKS) {
                // Keep the tip on painted pixels, before the glyph's trailing space and italic overhang.
                val tip = center - signedWidth / 2 + min(travel, (extent - 1.6 * signatureSize).coerceAtLeast(0.0))
                add(ParchmentPart.Quill(tip + nibX, SIGN_Y - nibY + sin(ticks * 1.7) * 1.15, 1.8, PEN_ANGLE))
            } else if (sheet.otherSigned) {
                addSeal(ticks)
            }
        } else {
            val active = phase == SigningPhase.AIM || phase == SigningPhase.ALIGN || phase == SigningPhase.HOLD
            val label = when (phase) {
                SigningPhase.PENDING -> "Проверка…"
                SigningPhase.FAILURE -> "Без подписи"
                else -> "Подписать"
            }
            val color = if (active) 0xBB3124 else WINE
            add(ParchmentPart.Strip("target", signX, 70.0, TARGET_DEPTH, SIGN_W, if (active) 2.0 else 1.25, color))
            val ready = phase != SigningPhase.PENDING && phase != SigningPhase.FAILURE
            add(ParchmentPart.Text("label", signX + if (ready) 7.0 else 0.0, SIGN_Y, label, color, 1.06, italic = true))
            if (ready) add(ParchmentPart.Quill(signX - 32.5, SIGN_Y - 1, TARGET_DEPTH))
            if (phase == SigningPhase.HOLD && ticks > 0) {
                val w = SIGN_W * ticks / HOLD_TICKS
                add(ParchmentPart.Strip("progress", signX + (w - SIGN_W) / 2, 70.0, 1.65, w, 2.0, 0xE2A12F))
            }
        }
    }

    private fun MutableList<ParchmentPart>.addSeal(ticks: Int) {
        val press = when (ticks - STAMP_TICK) {
            -2 -> 1.14
            -1 -> 1.10
            0 -> 0.89
            1 -> 1.04
            else -> 1.0
        }
        val y = 60.0
        // Keep the fallback wax under the opaque part of the illustrated seal.
        for (side in listOf(-1, 1)) {
            add(ParchmentPart.Strip("ribbon$side", side * 5.0, y + 10, .92, 6.0, 14.0, 0x8B1B26, side * .32f))
        }
        fun octagon(key: String, d: Double, depth: Double, rgb: Int) {
            for (i in 0..1) add(ParchmentPart.Strip(key + i, 0.0, y, depth + .1 * i,
                d * press, d * press, rgb, i * .7853982f))
        }
        octagon("waxRim", 18.0, 1.25, 0xDC3F2B)
        octagon("waxDie", 13.5, 1.5, 0x9E1722)
        add(ParchmentPart.Strip("sealLeft", -3.1 * press, y + 1.2 * press,
            2.2, 5.4 * press, 2.15 * press, 0xFFD16D, -.7853982f))
        add(ParchmentPart.Strip("sealRight", 1.65 * press, y - .15 * press,
            2.3, 9.2 * press, 2.15 * press, 0xFFD16D, .7853982f))
        add(ParchmentPart.Artwork("wax", y + 6 * press, 2.6, 0xF5401, 40 * press, 44 * press, 22))
    }

    companion object {
        const val PLACE = "ПКМ по земле, столу или полке  ·  Shift — в меню"
        const val LIFETIME_TICKS = 3 * 60 * 20
        const val COIN = "💰"
        const val SIGN_W = 84.0
        const val SIGN_H = 17.0
        const val SIGN_Y = 62.0
        const val TARGET_DEPTH = 1.4
        const val HOLD_TICKS = 20
        const val INK_TICKS = 14
        const val STAMP_TICK = INK_TICKS + 3
        const val WIDTH = 284.0
        const val DEPTH = 210.0
        const val HEIGHT = 8.2
        const val ROLL_DEPTH = 12.0
        const val QUILL_SIZE = 17.0
        // The bottom-left nib of vanilla FEATHER is texel (2, 13) of the 16 by 16 sprite.
        const val NIB_OFFSET = QUILL_SIZE * 5.5 / 16
        // Tilt the plume away from the party label, pivoting around the inked texel.
        private const val PEN_ANGLE = -.5235988f
        private val nibX = NIB_OFFSET * (cos(PEN_ANGLE) - sin(PEN_ANGLE))
        private val nibY = NIB_OFFSET * (cos(PEN_ANGLE) + sin(PEN_ANGLE))
        private const val INK = 0x372228
        private const val BLUE = 0x1B3B63
        private const val WINE = 0x792332
        private const val FIELD_X = 59.0

        // The scene and its sight test use the very same stepped profile and raised glint.
        val rollers = listOf(-1, 1).associateWith { side ->
            buildList<ParchmentPart> {
                fun roller(key: String, width: Double, depth: Double, rise: Double, material: String) {
                    add(ParchmentPart.Roller(key + side, side * 99.0, rise / 2, width, depth, rise, material))
                }
                // Narrow, raised layers give the roll a stepped, rounded section while the ends remain solid.
                roller("rod", WIDTH, 4.0, 3.0, "STRIPPED_DARK_OAK_LOG")
                roller("tip", 280.0, 6.0, 3.6, "GOLD_BLOCK")
                roller("grip", 276.0, 8.0, 4.2, "DARK_OAK_PLANKS")
                roller("band", 264.0, 9.0, 4.6, "GOLD_BLOCK")
                roller("roll", 257.0, ROLL_DEPTH, 5.0, "STRIPPED_BIRCH_LOG")
                roller("fold", 256.5, 10.0, 6.8, "STRIPPED_BIRCH_LOG")
                roller("crown", 256.0, 6.0, 8.0, "STRIPPED_BIRCH_LOG")
                add(ParchmentPart.Strip("lip$side", 0.0, side * 92.5, .95, 254.0, 2.0, 0xBE874D))
                add(ParchmentPart.Strip("glint$side", 0.0, side * 99.0 - 1.0, HEIGHT, 255.0, 1.5, 0xFFE7A2))
            }
        }

        fun signatureX(customer: Boolean) = if (customer) -FIELD_X else FIELD_X
        private fun signatureSize(name: String) = min(1.2, 76.0 / width(name))

        private fun width(value: String): Int = DialogTextLayout.naturalWidth(Component.text(value))
            ?: value.sumOf { DialogTextLayout.naturalWidth(Component.text(it)) ?: 9 }

        /** A long unbroken word still fits. Do not elide or interpret any part of the agreement. */
        fun wrap(terms: String): List<String> {
            val lines = mutableListOf<String>()
            var current = ""
            for (word in terms.split(' ')) {
                val next = if (current.isEmpty()) word else "$current $word"
                if (width(next) <= 211) {
                    current = next
                    continue
                }
                if (current.isNotEmpty()) lines += current
                current = ""
                for (cp in word.codePoints().toArray()) {
                    val glyph = Character.toString(cp)
                    if (width(current + glyph) > 211) {
                        lines += current
                        current = ""
                    }
                    current += glyph
                }
            }
            if (current.isNotEmpty()) lines += current
            return lines
        }
    }
}
