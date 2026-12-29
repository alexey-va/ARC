package ru.arc.blokbank.ui

import net.kyori.adventure.text.Component
import net.kyori.adventure.text.format.TextColor
import net.kyori.adventure.text.format.TextDecoration
import ru.arc.blokbank.BANK_TERM
import ru.arc.blokbank.BankPlan
import ru.arc.paper.menu.DialogDecoration
import ru.arc.paper.menu.DialogTables
import ru.arc.paper.menu.DialogTextLayout
import ru.arc.paper.menu.PaperDialogActionId
import ru.arc.paper.menu.PaperDialogBody
import ru.arc.paper.menu.PaperDialogButton
import ru.arc.paper.menu.PaperDialogScreen
import java.math.BigDecimal
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

internal const val GOLD = 0xF4D87A
internal const val LIGHT = 0xE8DFD2
internal const val WHITE = 0xFFFFFF
internal const val TIME = 0x86DCF1
internal const val GOOD = 0x9BD48D
internal const val WARN = 0xFFB277
internal const val RED = 0xFF6B61
internal const val PERSONAL = 0xC4A7E7

internal fun text(value: String, rgb: Int = LIGHT): Component =
    Component.text(value, TextColor.color(rgb)).decoration(TextDecoration.ITALIC, false)

private val stamp = DateTimeFormatter.ofPattern("dd.MM в HH:mm 'МСК'").withZone(ZoneId.of("Europe/Moscow"))
private val time = DateTimeFormatter.ofPattern("HH:mm:ss 'МСК'").withZone(ZoneId.of("Europe/Moscow"))
internal fun date(ms: Long): Component = text(stamp.format(Instant.ofEpochMilli(ms)), TIME)
internal fun waitUntil(ms: Long) = "Ответьте сейчас или подождите до ${time.format(Instant.ofEpochMilli(ms))}."

internal fun coins(minor: Long, signed: Boolean = false): Component {
    val value = BigDecimal.valueOf(minor, 2)
    val whole = String.format(Locale.US, "%,d", value.abs().toBigInteger()).replace(',', ' ')
    val tail = if (minor % 100 == 0L) "" else "," + value.toPlainString().takeLast(2)
    val sign = if (minor < 0) "−" else if (signed && minor > 0) "+" else ""
    val color = if (minor < 0) RED else if (signed && minor > 0) GOOD else GOLD
    return text(sign + whole + tail, color).append(text("💰", WHITE))
}

internal fun rate(bps: Int): Component {
    val number = BigDecimal.valueOf(bps.toLong(), 2).stripTrailingZeros().toPlainString().replace('.', ',')
    return text((if (bps > 0) "+" else "") + number + "%", when {
        bps < 0 -> RED
        bps > 0 -> GOOD
        else -> LIGHT
    })
}

internal fun BankPlan.range(): Component = rate(minBps).append(text(" … ")).append(rate(maxBps))

/** Reuses the installed ARC pack. Without its font, keep the same text and native click targets. */
internal class BankLayout(val theme: DialogDecoration?) {
    fun screen(
        key: String, title: String, body: List<PaperDialogBody> = emptyList(),
        buttons: List<PaperDialogButton> = emptyList(), columns: Int = 1,
    ): PaperDialogScreen {
        val label = text(title, GOLD)
        val heading = theme?.headingBody(label, 248, DialogDecoration.HeadingStyle.DIAMOND)?.text
        return PaperDialogScreen(
            id = "blokbank.$key", externalTitle = label,
            title = if (heading == null) label else DialogTextLayout.spacing.padding(30).append(heading),
            body = body, buttons = buttons, columns = columns,
        )
    }

    fun prose(vararg lines: Component) = PaperDialogBody(lines.reduce { a, b -> a.appendNewline().append(b) }, WIDTH)

    fun panel(vararg lines: Component): PaperDialogBody {
        if (theme == null) return prose(*lines)
        return DialogTables.filledBody(lines.map { listOf(it) }, null, WIDTH, listOf(1), DialogTables.PanelSkin.EVERGREEN)
    }

    fun facts(vararg pairs: Pair<String, Component>): PaperDialogBody {
        val fields = pairs.map { (name, value) -> text(name) to value }
        if (theme == null) return prose(*fields.map { (k, v) -> k.append(text("  ")).append(v) }.toTypedArray())
        return DialogTables.factsBody(fields, DialogTables.FactsLayout.ROWS,
            DialogTables.PanelSpec(DialogTables.PanelSkin.EVERGREEN, WIDTH, 1, true))
    }

    fun button(
        id: String, caption: Component, icon: Int, width: Int = 206, hint: Component = Component.empty(),
        primary: Boolean = false, click: () -> Unit,
    ): PaperDialogButton {
        val label = theme?.iconButtonLabel(caption, width, icon, if (primary) ACCEPT else null) ?: caption
        return PaperDialogButton(PaperDialogActionId.of(id), label, hint, width) { click() }
    }

    fun plans(choose: (BankPlan) -> Unit): PaperDialogScreen {
        val choices = BankPlan.entries.map { plan ->
            val title = text(plan.title, WHITE)
            val bounds = plan.range().append(text(" ›", WHITE))
            val titleWidth = DialogTextLayout.naturalWidth(title)
            val endWidth = DialogTextLayout.naturalWidth(bounds)
            val label = if (theme != null && titleWidth != null && endWidth != null &&
                DialogDecoration.BUTTON_TEXT_X + titleWidth + 8 <= 268 - endWidth) {
                theme.buttonLabel(282) {
                    buttonIcon(0x10A013)
                    at(DialogDecoration.BUTTON_TEXT_X, title, titleWidth)
                    at(268 - endWidth, bounds, endWidth)
                }
            } else title.append(text("  ")).append(bounds)
            PaperDialogButton(PaperDialogActionId.of("plan_${plan.name.lowercase()}"), label, width = 282) { choose(plan) }
        }
        return screen("plans", "Вклады", listOf(
            panel(text("Ставка за полные сутки", GOLD), text("Проценты считаем от суммы вклада.")),
            prose(text("Срок до $BANK_TERM суток. Забрать можно сразу.")),
        ), choices)
    }

    companion object {
        const val WIDTH = 298
        private val ACCEPT = DialogDecoration.ButtonFrame(
            DialogDecoration.Glyph(0xF9000, 16), DialogDecoration.Glyph(0xF9001, 17), DialogDecoration.Glyph(0xF9003, 15),
        )
    }
}
