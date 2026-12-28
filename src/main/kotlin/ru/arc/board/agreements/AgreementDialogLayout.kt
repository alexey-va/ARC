package ru.arc.board.agreements

import net.kyori.adventure.text.Component
import net.kyori.adventure.text.format.NamedTextColor
import net.kyori.adventure.text.format.TextColor
import net.kyori.adventure.text.format.TextDecoration
import ru.arc.paper.menu.DialogDecoration
import ru.arc.paper.menu.DialogTables
import ru.arc.paper.menu.DialogTextLayout
import ru.arc.paper.menu.PaperDialogActionId
import ru.arc.paper.menu.PaperDialogBody
import ru.arc.paper.menu.PaperDialogButton
import ru.arc.paper.menu.PaperDialogClickContext
import ru.arc.paper.menu.PaperDialogClickHandler
import ru.arc.paper.menu.PaperDialogNavigation
import ru.arc.paper.menu.PaperDialogScreen
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

/** The agreement amount is a whole coin count. Never abbreviate a price or a refund. */
internal fun agreementCoins(amount: Number): Component =
    agreementText(String.format(Locale.US, "%,d", amount).replace(',', ' '), GOLD)
        .append(Component.text("💰", NamedTextColor.WHITE))

internal const val GOLD = 0xF4D87A
internal const val LIGHT = 0xE8DFD2
internal const val WHITE = 0xFFFFFF
internal const val PERSON = 0xF3A2C9
internal const val TIME = 0x86DCF1
internal const val GOOD = 0x9BD48D
internal const val EDIT = 0xC4A7E7
internal const val KINDS = 0xE5BA73
internal const val WARN = 0xFFB277
internal const val RED = 0xFF6B61

internal fun agreementText(value: String, rgb: Int = LIGHT): Component =
    Component.text(value, TextColor.color(rgb)).decoration(TextDecoration.ITALIC, false)

private val stamp = DateTimeFormatter.ofPattern("dd.MM.yyyy HH:mm 'МСК'").withZone(ZoneId.of("Europe/Moscow"))
internal fun agreementDate(millis: Long): Component = agreementText(stamp.format(Instant.ofEpochMilli(millis)), TIME)

/** ARC's decoration setting also controls our headings, panels and pack-only spacing. */
internal class AgreementDialogLayout(private val theme: DialogDecoration?) {
    fun screen(
        key: String, heading: String, body: List<PaperDialogBody> = emptyList(),
        buttons: List<PaperDialogButton> = emptyList(), columns: Int = 1,
    ): PaperDialogScreen {
        val title = agreementText(heading, GOLD)
        val width = DialogTextLayout.naturalWidth(title)
        val decorated = if (theme != null && width != null && width in 1..128)
            theme.headingBody(title, width + 152, DialogDecoration.HeadingStyle.DIAMOND).text else title
        return PaperDialogScreen(
            id = "board.agreement.$key", title = decorated, externalTitle = title,
            body = body, buttons = buttons, columns = columns,
        )
    }

    fun panel(vararg lines: Component): PaperDialogBody {
        if (theme == null) return PaperDialogBody(lines.reduce { a, b -> a.appendNewline().append(b) }, WIDTH)
        return DialogTables.filledBody(lines.map { listOf(it) }, null, WIDTH, listOf(1), DialogTables.PanelSkin.NAVY)
    }

    fun amounts(a: Agreement): PaperDialogBody {
        val days = when {
            a.days % 100 in 11..14 -> "дней"
            a.days % 10 == 1 -> "день"
            a.days % 10 in 2..4 -> "дня"
            else -> "дней"
        }
        val facts = listOf(
            agreementText("Оплата") to agreementCoins(a.payment),
            agreementText("Срок") to agreementText("${a.days} $days", TIME),
            agreementText("Неустойка") to if (a.penalty > 0) agreementCoins(a.penalty) else agreementText("Нет", WHITE),
        )
        return if (theme == null) panel(*facts.map { (label, value) -> label.append(agreementText("  ")).append(value) }.toTypedArray())
        else DialogTables.factsBody(facts, DialogTables.FactsLayout.METRICS,
            DialogTables.PanelSpec(DialogTables.PanelSkin.NAVY, WIDTH, 3, false))
    }

    fun button(
        id: String, caption: Component, icon: Int, width: Int = ACTION_WIDTH,
        hint: Component = Component.empty(), accent: Boolean = false, click: PaperDialogClickHandler,
    ): PaperDialogButton {
        val frame = if (accent) DialogDecoration.ButtonFrame(
            DialogDecoration.Glyph(0xF9000, 16), DialogDecoration.Glyph(0xF9001, 17), DialogDecoration.Glyph(0xF9003, 15),
        ) else null
        val label = theme?.iconButtonLabel(caption, width, icon, frame) ?: caption
        return PaperDialogButton(PaperDialogActionId.of(id), label, hint, width, onClick = click)
    }

    /** One keyboard stop for the whole row. The name and price never merge into the status. */
    fun entry(
        id: String, name: String, status: Component, amount: Component, hint: Component,
        click: PaperDialogClickHandler,
    ): PaperDialogButton {
        val who = agreementText(name, WHITE)
        val price = amount.append(agreementText(" ›", WHITE))
        val nameWidth = DialogTextLayout.naturalWidth(who)
        val middleWidth = DialogTextLayout.naturalWidth(status)
        val endWidth = DialogTextLayout.naturalWidth(price)
        val label = if (theme != null && nameWidth != null && nameWidth <= 98 && middleWidth != null &&
            endWidth != null && 116 + middleWidth + 6 <= ROW_WIDTH - 14 - endWidth) {
            theme.buttonLabel(ROW_WIDTH) {
                at(10, who, nameWidth)
                at(116, status, middleWidth)
                at(ROW_WIDTH - 14 - endWidth, price, endWidth)
            }
        } else who.append(agreementText("  ")).append(status).append(agreementText("  ")).append(price)
        return PaperDialogButton(PaperDialogActionId.of(id), label, hint, ROW_WIDTH, onClick = click)
    }

    fun paged(screen: PaperDialogScreen, page: Int, lastPage: Int, width: Int, show: (PaperDialogClickContext, Int) -> Unit): PaperDialogScreen {
        fun turn(id: String, target: Int) = PaperDialogButton(PaperDialogActionId.of(id), Component.empty(), width = width) {
            show(it, target)
        }
        val previous = if (page > 0) PaperDialogNavigation.previous(turn("previous", page - 1), agreementText("Предыдущая страница")) else null
        val next = if (page < lastPage) PaperDialogNavigation.next(turn("next", page + 1), agreementText("Следующая страница")) else null
        return PaperDialogNavigation.bottom(screen, previous, next)
    }

    companion object {
        const val WIDTH = 300
        const val ROW_WIDTH = 288
        const val ACTION_WIDTH = 206
        const val HALF_WIDTH = 144
    }
}
