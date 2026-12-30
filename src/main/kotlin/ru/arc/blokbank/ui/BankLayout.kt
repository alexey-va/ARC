package ru.arc.blokbank.ui

import net.kyori.adventure.key.Key
import net.kyori.adventure.text.Component
import net.kyori.adventure.text.format.ShadowColor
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
import ru.arc.paper.menu.PaperDialogClickHandler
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
    val color = if (minor < 0) RED else if (signed && minor > 0) GOOD else if (signed) LIGHT else GOLD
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

internal val BankPlan.icon: Int
    get() = when (this) {
        BankPlan.FARM -> 0xE509
        BankPlan.FOREST -> 0x1FA93
        BankPlan.BUILD -> 0xE519
        BankPlan.MARKET -> 0x10A013
        BankPlan.MINE -> 0xE5C7
        BankPlan.PORT -> 0xE504
        BankPlan.CRYPTO -> 0x10A019
        else -> 0x10A01C
    }

/** Reuses the installed ARC pack. Without its font, keep the same text and native click targets. */
internal class BankLayout(val theme: DialogDecoration?) {
    fun screen(
        key: String, title: String, body: List<PaperDialogBody> = emptyList(),
        buttons: List<PaperDialogButton> = emptyList(), columns: Int = 1,
    ): PaperDialogScreen {
        val label = text(title, GOLD)
        val heading = when {
            theme == null -> null
            key == "home" -> cashierHeading(label)
            else -> theme.headingBody(label, 248, DialogDecoration.HeadingStyle.DIAMOND).text
        }
        return PaperDialogScreen(
            id = "blokbank.$key", externalTitle = label,
            title = if (heading == null) label else DialogTextLayout.spacing.padding(30).append(heading),
            body = body, buttons = buttons, columns = columns,
        )
    }

    // Let Minecraft center the emblem and the name as a unit. The external title stays plain.
    private fun cashierHeading(label: Component): Component {
        val emblem = text(Character.toString(0xF9340), WHITE).font(Key.key("arc:bank"))
            .decoration(TextDecoration.BOLD, false).shadowColor(ShadowColor.none())
        val arm = text("─── ◆ ───", 0xD5B58C).shadowColor(ShadowColor.none())
        val gap = DialogTextLayout.spacing.padding(12)
        return Component.empty().append(arm).append(gap)
            .append(emblem).append(DialogTextLayout.spacing.padding(5)).append(label)
            .append(gap).append(arm)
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
        primary: Boolean = false, click: PaperDialogClickHandler,
    ): PaperDialogButton {
        val label = theme?.iconButtonLabel(caption, width, icon, if (primary) ACCEPT else null) ?: caption
        return PaperDialogButton(PaperDialogActionId.of(id), label, hint, width, onClick = click)
    }

    fun columnHeadings(): Component {
        val title = text("Отрасль", TIME)
        val amount = text("Внесено", TIME)
        val change = text("Изменение", TIME)
        val fallback = title.append(text("    ")).append(amount).append(text("    ")).append(change)
        val t = DialogTextLayout.naturalWidth(title) ?: return fallback
        val a = DialogTextLayout.naturalWidth(amount) ?: return fallback
        val c = DialogTextLayout.naturalWidth(change) ?: return fallback
        return theme?.buttonLabel(ROW_WIDTH) {
            at(DialogDecoration.BUTTON_TEXT_X, title, t)
            at(AMOUNT_END - a, amount, a)
            at(ROW_END - c, change, c)
        } ?: fallback
    }

    /** Amounts and daily changes share a right edge, even for repeated deposits in one industry. */
    fun row(
        id: String, icon: Int, title: Component, end: Component, amount: Component? = null,
        hint: Component = Component.empty(), click: () -> Unit,
    ): PaperDialogButton {
        val width = ROW_WIDTH
        val titleWidth = DialogTextLayout.naturalWidth(title)
        val endWidth = DialogTextLayout.naturalWidth(end)
        val amountWidth = amount?.let { DialogTextLayout.naturalWidth(it) }
        val label = if (theme != null && titleWidth != null && endWidth != null &&
            (amount == null || amountWidth != null)) {
            theme.buttonLabel(width) {
                buttonIcon(icon)
                at(DialogDecoration.BUTTON_TEXT_X, title, titleWidth)
                if (amount != null && amountWidth != null) at(AMOUNT_END - amountWidth, amount, amountWidth)
                at(ROW_END - endWidth, end, endWidth)
            }
        } else {
            val left = if (amount == null) title else title.append(text("  ")).append(amount)
            left.append(text("  ")).append(end)
        }
        return PaperDialogButton(PaperDialogActionId.of(id), label, hint, width) { click() }
    }

    fun plans(choose: (BankPlan) -> Unit): PaperDialogScreen {
        val choices = BankPlan.offers.map { plan ->
            val label = text(plan.title, WHITE)
            row("plan_${plan.name.lowercase()}", plan.icon,
                if (plan == BankPlan.CRYPTO) label.append(text("  ·  высокий риск", WARN)) else label,
                plan.range().append(text(" ›", WHITE))) { choose(plan) }
        }
        return screen("plans", "Куда вложить?", listOf(
            panel(text("Ставка за сутки  ·  срок до $BANK_TERM суток", GOLD),
                text("Одну отрасль можно выбрать несколько раз.")),
        ), choices)
    }

    companion object {
        const val WIDTH = 298
        // 290 px of text fit the native body and leave room for a signed seven-digit change.
        private const val ROW_WIDTH = 294
        private const val AMOUNT_END = 194
        private const val ROW_END = 287
        private val ACCEPT = DialogDecoration.ButtonFrame(
            DialogDecoration.Glyph(0xF9000, 16), DialogDecoration.Glyph(0xF9001, 17), DialogDecoration.Glyph(0xF9003, 15),
        )
    }
}
