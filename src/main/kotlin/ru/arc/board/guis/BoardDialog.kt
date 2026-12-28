package ru.arc.board.guis

import net.kyori.adventure.key.Key
import net.kyori.adventure.text.Component
import net.kyori.adventure.text.format.ShadowColor
import net.kyori.adventure.text.format.TextColor
import net.kyori.adventure.text.format.TextDecoration
import org.bukkit.entity.Player
import ru.arc.board.BoardEntryType
import ru.arc.board.BoardManager
import ru.arc.board.BoardQuote
import ru.arc.board.BoardResult
import ru.arc.contracts.api.ArcContractPresentation
import ru.arc.gui.ArcMenus
import ru.arc.menu.MenuPageState
import ru.arc.paper.menu.DialogDecoration
import ru.arc.paper.menu.DialogHeading
import ru.arc.paper.menu.DialogTables
import ru.arc.paper.menu.DialogTextLayout
import ru.arc.paper.menu.PaperDialogActionId
import ru.arc.paper.menu.PaperDialogBody
import ru.arc.paper.menu.PaperDialogButton
import ru.arc.paper.menu.PaperDialogClickHandler
import ru.arc.paper.menu.PaperDialogNavigation
import ru.arc.paper.menu.PaperDialogScreen

internal const val WIDTH = 286
// The pack's night strip fills a 143px cell. A pair with the native gutter is 288px.
internal const val GRID_WIDTH = 143
internal const val PROSE = 0xe8dfd2
internal const val WHITE = 0xffffff
internal const val GOLD = 0xf4d87a
internal const val VIOLET = 0xc4a7e7
internal const val SECTION = 0xe5ba73
internal const val GREEN = 0x9bd48d
internal const val RED = 0xff6b61

/** Points measured in the installed arc:dialog_button_icons, not the larger action atlas. */
internal enum class BoardIcon(val point: Int) {
    APPROVE(0xf9060), ADD(0xf9062), SAVE(0xf9065), FIND(0xf9066), STAR(0xf9068),
    DELETE(0xf9071), PLAYER(0x10a000), RANK(0x10a001),
    MESSAGE(0x10a006), PEOPLE(0x10a012), MARKET(0x10a013), CONTRACT(0x10a018),
    STYLE(0x10a01b), BOOK(0x10a01c), BID(0xe51b),
}

internal fun label(value: String, color: Int = PROSE): Component =
    Component.text(value, TextColor.color(color)).decoration(TextDecoration.ITALIC, false)

internal fun coins(minor: Long): Component =
    label(ArcContractPresentation.formatMoney(minor).replace('.', ','), GOLD).append(label("💰", WHITE))

internal fun duration(seconds: Long): String {
    val total = seconds.coerceAtLeast(0)
    val days = total / 86400
    val hours = (total / 3600) % 24
    val minutes = (total / 60) % 60
    return when {
        days > 0 -> "$days д." + if (hours > 0) " $hours ч." else ""
        hours > 0 -> "$hours ч." + if (minutes > 0) " $minutes мин." else ""
        minutes > 0 -> "$minutes мин."
        else -> "$total с."
    }
}

internal fun boardAccess(player: Player, requireAdmin: Boolean = false): Boolean {
    val denial = when {
        !player.hasPermission("arc.board") -> "У вас нет доступа к доске объявлений."
        requireAdmin && !player.hasPermission("arc.board.admin") -> "У вас нет доступа к разбору жалоб."
        !BoardManager.isAvailable() -> "Доска объявлений временно недоступна."
        else -> return true
    }
    ArcMenus.openDialog(player, PaperDialogScreen(
        id = "board.unavailable", title = heading("Объявления игроков"), body = listOf(panel(label(denial, RED))),
        buttons = emptyList(),
    ).withBoardHeading())
    return false
}

internal fun rankButton(player: Player) =
    gridLink(ArcMenus.dialogDecoration, "unlock", label("Как повысить ранг", VIOLET), BoardIcon.RANK.point) {
        if (!player.hasPermission("arcranks.use") || !player.performCommand("rank dialog")) {
            BoardPage().show(player, label("Меню рангов сейчас недоступно.", RED))
        }
    }

internal fun BoardQuote.publicationGate(): Component =
    if (costMinor <= 0) label("Публикация временно недоступна.", RED)
    else label("Публикация с ранга ").append(label(unlockRank, VIOLET))
        .append(label(" · ")).append(coins(costMinor)).append(label(" на ${duration(lifetimeSeconds.toLong())}"))

internal fun panel(content: Component, width: Int = 300): PaperDialogBody =
    if (ArcMenus.dialogDecoration == null) PaperDialogBody(content, width)
    else DialogTables.filledBody(listOf(listOf(content)), null, width, listOf(1), DialogTables.PanelSkin.NAVY)

internal fun heading(title: String): Component = label(title, GOLD)

/** Minecraft centers the title together with a 10px gap and a 20px warning button on its right. */
internal fun PaperDialogScreen.withBoardHeading(theme: DialogDecoration? = ArcMenus.dialogDecoration): PaperDialogScreen {
    if (theme == null) return this
    val text = sequenceOf(DialogHeading.H2, DialogHeading.H3).map { it.apply(title) }
        .firstOrNull { (DialogTextLayout.naturalWidth(it) ?: Int.MAX_VALUE) <= 240 } ?: title
    val width = DialogTextLayout.naturalWidth(text) ?: return this
    if (width !in 1..240) return this
    val centered = if (width <= 128) theme.headingBody(text, minOf(width + 152, 248),
        DialogDecoration.HeadingStyle.DIAMOND).text else text
    return copy(title = DialogTextLayout.spacing.padding(30).append(centered))
}

internal fun action(
    id: String,
    caption: Component,
    icon: BoardIcon,
    width: Int = WIDTH,
    tip: Component = Component.empty(),
    onClick: PaperDialogClickHandler,
): PaperDialogButton {
    val marked = ArcMenus.dialogDecoration?.iconButtonLabel(caption, width, icon.point)
    return PaperDialogButton(PaperDialogActionId.of(id), marked ?: caption, tip, width, onClick = onClick)
}

/** Match the icon inset on both menus and finish every value at the same pixel before the chevron. */
internal fun gridLink(
    theme: DialogDecoration?, id: String, title: Component, icon: Int,
    value: Component? = null, tip: Component = Component.empty(), onClick: PaperDialogClickHandler,
): PaperDialogButton {
    val arrow = Component.text("›").color(title.color())
    val end = value?.append(Component.space())?.append(arrow) ?: arrow
    val leftWidth = DialogTextLayout.naturalWidth(title)
    val rightWidth = DialogTextLayout.naturalWidth(end)
    val gap = if (theme != null && leftWidth != null && rightWidth != null)
        GRID_WIDTH - 12 - DialogDecoration.BUTTON_TEXT_X - leftWidth - rightWidth else 0
    val plain = title.append(Component.space()).append(end)
    val caption = if (gap >= 4) title.append(Component.space()).append(DialogTextLayout.spacing.padding(gap - 4)).append(end) else plain
    val face = theme?.iconButtonLabel(caption, GRID_WIDTH, icon) ?: plain
    return PaperDialogButton(PaperDialogActionId.of(id), face, tip, GRID_WIDTH, onClick = onClick)
}

internal fun MutableList<PaperDialogButton>.finishBoardRow(theme: DialogDecoration?, section: String) {
    if (size % 2 == 0) return
    // Same 141×18 inscription and night motif as ArcRanks' QuestJournalLayout.filler.
    val ornament = theme?.buttonLabel(GRID_WIDTH) {
        val strip = label(Character.toString(0xF5015), WHITE).font(Key.key("arc:skills"))
        // Cover the native hover outline on this non-action, including the bottom 6px.
        val base = label(Character.toString(0xF2003), 0).font(Key.key("arc:pylon"))
        at(-2, base, 87)
        at(GRID_WIDTH - 2 - 86, base, 87)
        val frame = strip.color(TextColor.color(0))
        at(0, frame, 142)
        // The inscription sits one pixel high on 26.3. Extend its bottom edge inside the frame.
        at(-2, frame.shadowColor(ShadowColor.shadowColor(0xFFFFFFFF.toInt())), 142)
        at(-1, strip, 142)
        val star = label("⋆", 0xA49ACD)
        val dot = label("·", 0x786EA4)
        at(35, dot, 2)
        at(49, star, 4)
        at(65, label("☽", 0xE2CC93), 9)
        at(86, star, 4)
        at(102, dot, 2)
    }?.shadowColor(ShadowColor.none()) ?: Component.empty()
    add(PaperDialogButton.decoration(PaperDialogActionId.of("fill_$section"), ornament, GRID_WIDTH))
}

/** Pair a lone page turn with the last service button. Core keeps both page turns at the end. */
internal fun MutableList<PaperDialogButton>.boardFooter(page: MenuPageState, button: PaperDialogButton) {
    val singleTurn = page.hasPrevious != page.hasNext
    if (singleTurn) finishBoardRow(ArcMenus.dialogDecoration, "actions")
    add(button)
    if (!singleTurn) finishBoardRow(ArcMenus.dialogDecoration, "actions")
}

internal fun PaperDialogScreen.paged(page: MenuPageState, show: (Int) -> Unit): PaperDialogScreen {
    val width = if (columns == 2) GRID_WIDTH else 186
    fun nav(id: String, target: Int) = PaperDialogButton(PaperDialogActionId.of(id), Component.empty(), width = width) {
        show(target)
    }
    return PaperDialogNavigation.bottom(
        this,
        if (page.hasPrevious) PaperDialogNavigation.previous(nav("previous", page.pageIndex - 1), label("Предыдущая страница")) else null,
        if (page.hasNext) PaperDialogNavigation.next(nav("next", page.pageIndex + 1), label("Следующая страница")) else null,
    )
}

internal fun MenuPageState.suffix() = if (pageCount > 1) " · $displayPage / $pageCount" else ""

internal fun BoardResult.feedback(): Component = label(when (this) {
    BoardResult.SUCCESS -> error("Successful board actions supply their own receipt")
    BoardResult.STALE -> "Объявление или условия изменились. Проверьте их ещё раз."
    BoardResult.DENIED -> "Это действие вам больше недоступно."
    BoardResult.INVALID -> "Проверьте длину текста и уберите служебные символы."
    BoardResult.MODERATION_REJECTED -> "Модерация отклонила текст. Измените формулировку."
    BoardResult.UNAVAILABLE -> "Сейчас доска недоступна. Попробуйте позже."
    BoardResult.INSUFFICIENT_FUNDS -> "Недостаточно монет. Пополните баланс и попробуйте снова."
    BoardResult.BUSY -> "Дождитесь завершения предыдущей операции."
    BoardResult.REVIEW -> "Платёж проверяется. Не повторяйте оплату."
    BoardResult.ALREADY_APPLIED -> "Вы уже отправили этот отзыв."
    BoardResult.UNCHANGED -> "Изменений нет. Оплата не нужна."
}, if (this == BoardResult.UNCHANGED || this == BoardResult.ALREADY_APPLIED) PROSE else RED)

/** One inactive waiting visit per operation. Dismissing its footer invalidates a late completion. */
internal fun pending(
    player: Player,
    screenId: String,
    message: String,
    start: (current: () -> Boolean, done: (BoardResult) -> Unit) -> Unit,
    complete: (BoardResult) -> Unit,
) {
    var active = true
    val wait = PaperDialogScreen(id = screenId, title = heading(message), buttons = emptyList()).withBoardHeading()
    ArcMenus.openDialog(player, wait, onDismiss = { active = false })
    val isCurrent = ArcMenus.dialogGuard(player)
    val current = { active && isCurrent() }
    start(current) { result ->
        if (current()) {
            active = false
            complete(result)
        }
    }
}

internal enum class BoardTemplate(
    val type: BoardEntryType,
    val category: String,
    val prefix: String,
    val example: String,
    val hint: String,
    val color: Int,
    val icon: BoardIcon,
) {
    BUY(BoardEntryType.BUY, "Куплю", "Куплю ", "Куплю 4 стака дуба", "Укажите цену и место встречи.", 0x85dfc4, BoardIcon.BID),
    SELL(BoardEntryType.SELL, "Продам", "Продам ", "Продам зачарованную кирку", "Укажите количество, цену и место встречи.", GOLD, BoardIcon.MARKET),
    LOOKING(BoardEntryType.LOOKING_FOR, "Ищу", "Ищу ", "Ищу строителя для маяка", "Укажите задачу, срок и награду.", 0xf3a2c9, BoardIcon.PEOPLE),
    INFO(BoardEntryType.INFO, "Другое", "", "Открыта ферма опыта", "Расскажите, как вас найти.", 0x86dcf1, BoardIcon.MESSAGE),
}

internal val BoardEntryType.template get() = BoardTemplate.entries.first { it.type == this }
