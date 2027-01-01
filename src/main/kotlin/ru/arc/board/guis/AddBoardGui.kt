package ru.arc.board.guis

import net.kyori.adventure.text.Component
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer
import org.bukkit.entity.Player
import ru.arc.board.BoardActions
import ru.arc.board.BoardDraft
import ru.arc.board.BoardEntryData
import ru.arc.board.BoardQuote
import ru.arc.board.BoardResult
import ru.arc.board.BoardStyle
import ru.arc.board.ItemIcon
import ru.arc.board.boardHeadline
import ru.arc.config.BoardConfig
import ru.arc.gui.ArcMenus
import ru.arc.helpcenter.pylonArtwork
import ru.arc.paper.menu.PaperDialogActionId
import ru.arc.paper.menu.PaperDialogBody
import ru.arc.paper.menu.PaperDialogButton
import ru.arc.paper.menu.PaperDialogClickContext
import ru.arc.paper.menu.PaperDialogInputId
import ru.arc.paper.menu.PaperDialogScreen
import ru.arc.paper.menu.PaperDialogTextInput

/** The quote and the immutable draft shown in the preview are the ones submitted for moderation. */
internal class BoardEditor(
    private val player: Player,
    private val origin: BoardPage?,
    private val original: BoardEntryData? = null,
) {
    private val titleId = PaperDialogInputId.of("title")
    private val detailsId = PaperDialogInputId.of("details")
    private val editing get() = original != null
    private val titleLimit get() = BoardConfig.shortNameLength

    fun templates(draft: BoardDraft? = null) {
        if (!boardAccess(player)) return
        val quote = BoardActions.quote(player, original)
        if (!quote.allowed) return denied(quote)
        val buttons = BoardTemplate.entries.map { option ->
            val selected = option.type == draft?.type
            val name = if (option == BoardTemplate.INFO && draft == null) "Свой текст" else option.category
            val text = if (selected) "✔ $name" else "$name ›"
            action(option.name.lowercase(), label(text, if (selected) GREEN else option.color), option.icon, GRID_WIDTH,
                tip = label(option.example)) {
                val type = option.type
                val next = if (draft == null) {
                    BoardDraft(option.prefix, "", type, type.defaultColor, ItemIcon.of(type.icon, 0))
                } else {
                    val untouched = draft.title.trim() == draft.type.template.prefix.trim()
                    draft.copy(
                        type = type,
                        title = if (untouched) option.prefix else draft.title,
                        icon = if (editing) draft.icon else ItemIcon.of(type.icon, 0),
                    )
                }
                form(next)
            }
        }
        val screen = PaperDialogScreen(
            id = if (draft == null) "board.templates" else "board.category",
            title = heading(if (draft == null) "Новое объявление" else "Категория"),
            body = listOf(panel(if (draft == null) {
                label("Заголовок появится вверху экрана.\nПодробности останутся на доске.\n\n")
                    .append(terms(quote))
            } else label("Категория определяет, где игроки найдут объявление."))),
            buttons = buttons, columns = 2,
        )
        ArcMenus.openDialog(player, screen.withBoardHeading(), reopen = { templates(draft) })
    }

    fun edit() {
        val entry = requireNotNull(original)
        form(BoardDraft(entry.title, entry.text, entry.type, entry.color, entry.icon))
    }

    private fun form(draft: BoardDraft, error: Component? = null) {
        if (!boardAccess(player)) return
        val quote = BoardActions.quote(player, original)
        if (!quote.allowed) return denied(quote)
        val template = draft.type.template
        val body = buildList {
            val guide = label("Пример  ").append(label(template.example, template.color))
                .appendNewline().append(label(template.hint))
            add(panel((error?.appendNewline() ?: Component.empty()).append(guide).appendNewline().append(terms(quote))))
        }
        fun submitted(context: PaperDialogClickContext) = draft.copy(
            title = context.text(titleId) ?: draft.title, text = context.text(detailsId) ?: draft.text,
        )
        val screen = PaperDialogScreen(
            id = "board.form", title = heading(if (editing) "Изменить объявление" else "Текст объявления"),
            body = body,
            inputs = listOf(
                input(titleId, "Вверху экрана · до $titleLimit знаков", draft.title, titleLimit),
                input(detailsId, "Подробности на доске · необязательно", draft.text, DETAILS_LIMIT),
            ),
            buttons = listOf(
                action("preview", label("Предпросмотр ›", VIOLET), BoardIcon.FIND, 212) { validate(submitted(it), quote) },
                action("category", label("Категория · ${template.category} ›", WHITE), template.icon, 212) { templates(submitted(it)) },
                action("color", label("Оформление · ", WHITE).append(BoardStyle.from(draft.color).caption).append(label(" ›", WHITE)),
                    BoardIcon.STYLE, 212) { styles(submitted(it)) },
            ),
        )
        // Core restores the actual submitted values when returning from a picker or preview.
        ArcMenus.openDialog(player, screen.withBoardHeading())
    }

    private fun input(id: PaperDialogInputId, name: String, value: String, max: Int): PaperDialogTextInput =
        PaperDialogTextInput(id, label(name), value.take(1024), WIDTH, max.coerceAtLeast(value.length).coerceAtMost(1024))

    private fun artwork() = ArcMenus.dialogDecoration?.takeIf { player.pylonArtwork(true) }

    private fun styles(draft: BoardDraft) {
        val theme = artwork()
        val buttons = BoardStyle.entries.mapTo(mutableListOf()) { style ->
            val selected = style.key == draft.color
            val caption = if (selected) label("✔ ", GREEN).append(style.caption) else style.caption
            PaperDialogButton(PaperDialogActionId.of("color_${style.key.name.lowercase()}"),
                style.frame(caption, theme), Component.empty(), GRID_WIDTH, onClick = {
                    form(draft.copy(color = style.key))
                })
        }
        buttons.finishBoardRow(theme, "colors")
        ArcMenus.openDialog(player, PaperDialogScreen(
            id = "board.color", title = heading("Оформление"), buttons = buttons, columns = 2,
        ).withBoardHeading())
    }

    private fun validate(draft: BoardDraft, quote: BoardQuote) {
        if (draft.title.isBlank()) return form(draft, label("Введите заголовок.", RED))
        if (draft.title.trim() == draft.type.template.prefix.trim()) {
            return form(draft, label("Допишите, что именно вы предлагаете или ищете.", RED))
        }
        val checked = draft.validated(titleLimit) ?: return form(draft, label(
            "Используйте обычный текст. До $titleLimit знаков в заголовке и $DETAILS_LIMIT в подробностях.", RED,
        ))
        if (original != null && checked.matches(original)) return form(checked, BoardResult.UNCHANGED.feedback())
        preview(checked, quote)
    }

    private fun preview(draft: BoardDraft, quote: BoardQuote) {
        if (!boardAccess(player)) return
        val author = original?.playerName ?: player.name
        val style = BoardStyle.from(draft.color)
        val line = boardHeadline(author, draft.title, style = style)
        val headline = style.frame(line, artwork())
        val shortened = draft.title !in PlainTextComponentSerializer.plainText().serialize(line)
        val fullText = listOfNotNull(draft.title.takeIf { shortened }, draft.text.takeIf { it.isNotEmpty() })
            .joinToString("\n")
        val display = if (fullText.isEmpty()) Component.empty() else label("На доске\n", GOLD).append(label(fullText)).appendNewline().appendNewline()
        val cost = terms(quote).appendNewline().append(label("Оформление  ")).append(style.caption)
        val screen = PaperDialogScreen(
            id = "board.preview", title = heading("Предпросмотр"),
            body = listOf(PaperDialogBody(headline, BoardStyle.MAX_FRAME + 8), panel(display.append(cost))),
            buttons = listOf(
                action("publish", label(if (editing) "Сохранить за " else "Опубликовать за ", GREEN)
                    .append(coins(quote.costMinor)), BoardIcon.SAVE, 212) { submit(draft, quote) },
                action("edit_text", label("Изменить текст ›", VIOLET), BoardIcon.BOOK, 212) { form(draft) },
            ),
        )
        ArcMenus.openDialog(player, screen.withBoardHeading())
    }

    private fun submit(draft: BoardDraft, quote: BoardQuote) {
        if (!boardAccess(player)) return
        pending(player, "board.preview", "Проверяем объявление…",
            { current, done -> BoardActions.submit(player, draft, quote, current, done) }) { result ->
            when (result) {
                BoardResult.SUCCESS -> {
                    val message = label(if (editing) "Изменения сохранены" else "Объявление опубликовано", GREEN)
                        .append(label(" · списано ")).append(coins(quote.costMinor))
                    when {
                        original != null -> BoardCard(player, original.entryUuid, origin).show(message)
                        origin != null -> BoardPage(mine = true).show(player, message)
                        else -> {
                            ArcMenus.beginDialogFlow(player)
                            BoardPage(mine = true).show(player, message)
                        }
                    }
                }
                BoardResult.REVIEW -> {
                    if (origin == null) ArcMenus.beginDialogFlow(player)
                    (origin ?: BoardPage(mine = true)).show(player, result.feedback())
                }
                BoardResult.STALE -> if (original != null) BoardCard(player, original.entryUuid, origin).show(result.feedback())
                    else form(draft, result.feedback())
                else -> form(draft, result.feedback())
            }
        }
    }

    private fun denied(quote: BoardQuote) {
        val message = if (editing) label("Объявление больше нельзя изменить.", RED) else quote.publicationGate()
        val actions = if (editing || quote.costMinor <= 0) emptyList() else listOf(rankButton(player))
        ArcMenus.openDialog(player, PaperDialogScreen(
            id = if (editing) "board.form" else "board.templates", title = heading("Публикация"),
            body = listOf(panel(message)), buttons = actions,
        ).withBoardHeading())
    }

    private fun terms(quote: BoardQuote): Component =
        if (original == null) label("Публикация  ").append(coins(quote.costMinor))
            .append(label(" на ${duration(quote.lifetimeSeconds.toLong())}"))
        else label("Изменение  ").append(coins(quote.costMinor))
            .append(label(" · срок не продлевается"))

    private companion object {
        const val DETAILS_LIMIT = 200
    }
}
