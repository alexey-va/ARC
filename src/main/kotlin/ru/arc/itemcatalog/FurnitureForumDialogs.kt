package ru.arc.itemcatalog

import net.kyori.adventure.text.Component
import net.kyori.adventure.text.format.TextColor
import net.kyori.adventure.text.format.TextDecoration
import ru.arc.paper.menu.DialogTables
import ru.arc.paper.menu.DialogTextLayout
import ru.arc.paper.menu.PaperDialogActionId
import ru.arc.paper.menu.PaperDialogBody
import ru.arc.paper.menu.PaperDialogButton
import ru.arc.paper.menu.PaperDialogClickContext
import ru.arc.paper.menu.PaperDialogInputId
import ru.arc.paper.menu.PaperDialogNumberRangeInput
import ru.arc.paper.menu.PaperDialogScreen
import ru.arc.paper.menu.PaperDialogTextInput
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale
import java.util.UUID
import ru.arc.itemcatalog.FurnitureForumStore.Companion.MAX_TEXT_LENGTH

/** Player writing is always a literal text component. It never passes through MiniMessage. */
internal object FurnitureForumDialogs {
    const val REVIEWS = "furniture.forum.reviews"
    const val BOARD = "furniture.forum.ideas"
    const val THREAD = "furniture.forum.thread"
    const val EDIT = "furniture.forum.write"
    const val REMOVE = "furniture.forum.remove"
    const val MANAGE = "furniture.forum.posts"
    const val WIDTH = 300
    private const val HALF = 148
    private val amber = TextColor.color(0xFFCA72)
    private val cream = TextColor.color(0xFFEAC9)
    private val mint = TextColor.color(0x85DFC4)
    private val dim = TextColor.color(0xBDB4B0)
    private val violet = TextColor.color(0xC4A7E7)
    private val green = TextColor.color(0x9BD48D)
    private val red = TextColor.color(0xFF796B)
    private val blue = TextColor.color(0x92BED8)
    private val posted = DateTimeFormatter.ofPattern("dd.MM · HH:mm").withZone(ZoneId.of("Europe/Moscow"))
    val message = PaperDialogInputId.of("message")
    val rating = PaperDialogInputId.of("stars")

    fun text(value: String, color: TextColor = cream): Component =
        Component.text(value, color).decoration(TextDecoration.ITALIC, false)

    private fun stars(count: Int) = text("★".repeat(count), amber).append(text("★".repeat(5 - count), dim))

    private fun panel(content: Component, accent: Boolean = false): PaperDialogBody =
        DialogTables.filledBody(listOf(listOf(content)), null, WIDTH, listOf(1),
            if (accent) DialogTables.PanelSkin.EVERGREEN else DialogTables.PanelSkin.COCOA)

    private fun entry(post: FurniturePost, viewer: UUID): PaperDialogBody {
        val by = if (post.author == viewer) "Вы" else post.name
        val time = posted.format(Instant.ofEpochMilli(post.updatedAt))
        var line = text(by, mint)
        post.rating?.let { line = line.append(text("   ")).append(stars(it)) }
        line = line.append(text("   $time" + if (post.version > 1) " · изм." else "", dim))
        if (post.text.isNotBlank()) line = line.appendNewline().append(text(post.text))
        return panel(line, post.author == viewer)
    }

    private fun button(
        key: String, label: String, color: TextColor = cream, width: Int = HALF,
        hint: Component = Component.empty(), leave: Boolean = false, click: (PaperDialogClickContext) -> Unit,
    ) = PaperDialogButton(PaperDialogActionId.of(key), text(label, color), hint, width, leave, onClick = click)

    private fun inspect(preview: () -> Unit) =
        button("preview", "Осмотреть в 3D", violet, leave = true,
            hint = ru.arc.ui.ControlIcons.render(text("Мебель увидишь только ты. Shift — вернуться к отзывам."))) { preview() }

    private fun book(back: () -> Unit) =
        button("book", "К книге", leave = true, hint = text("Вернуться на ту же страницу")) { back() }

    private fun MutableList<PaperDialogButton>.pages(page: FurniturePage, move: (Int) -> Unit) {
        if (page.page > 0) add(button("previous", "‹ Предыдущая страница", blue) { move(page.page - 1) })
        if (page.page + 1 < page.pages) add(button("next", "Следующая страница ›", blue) { move(page.page + 1) })
    }

    private fun pageNumber(page: FurniturePage) =
        if (page.pages > 1) "   ·   ${page.page + 1} / ${page.pages}" else ""

    fun reviews(
        name: Component, data: FurnitureReviews, viewer: UUID, moderate: Boolean,
        back: () -> Unit, preview: () -> Unit, edit: () -> Unit, manage: () -> Unit, move: (Int) -> Unit,
    ): PaperDialogScreen {
        val page = data.reviews
        val score = data.average?.let {
            text("★  " + String.format(Locale.ROOT, "%.1f", it).replace('.', ',') +
                " из 5  ·  Оценок ${data.ratings}", amber)
        } ?: text("Пока без оценок", dim)
        val summary = score.append(text("  ·  Отзывов ${page.total}" + pageNumber(page), cream))
        return PaperDialogScreen(
            id = REVIEWS, title = name, columns = 2,
            body = buildList {
                add(panel(summary))
                if (page.items.isEmpty()) add(PaperDialogBody(text("Что понравилось? Что стоит изменить?", mint), WIDTH))
                page.items.forEach { add(entry(it, viewer)) }
            },
            buttons = buildList {
                add(inspect(preview))
                add(button("review", if (data.own == null) "Оставить отзыв ›" else "Изменить отзыв ›", violet) { edit() })
                add(book(back))
                if (moderate && page.items.any { it.author != viewer }) {
                    add(button("moderate", "Убрать отзыв ›", red) { manage() })
                }
                pages(page, move)
            },
        )
    }

    /** Keep each topic on one native button. The whole body is visible on hover and inside the thread. */
    private fun excerpt(label: String, width: Int): String {
        val end = label.offsetByCodePoints(0, minOf(60, label.codePointCount(0, label.length)))
        var part = label.substring(0, end)
        while (part.isNotEmpty()) {
            val result = part + if (part.length < label.length) "…" else ""
            if ((DialogTextLayout.naturalWidth(text(result)) ?: (result.length * 10)) <= width) return result
            part = part.substring(0, part.offsetByCodePoints(part.length, -1)).trimEnd()
        }
        return "…"
    }

    fun ideas(
        page: FurniturePage, back: () -> Unit, new: () -> Unit, read: (FurniturePost) -> Unit, move: (Int) -> Unit,
    ): PaperDialogScreen = PaperDialogScreen(
        id = BOARD, title = text("Доска идей", amber),
        body = listOf(panel(text("Какой мебели не хватает?", amber).appendNewline().append(
            if (page.items.isEmpty()) text("Предложи модель, обсуди её с игроками.", cream)
            else text("Открой идею, чтобы обсудить её." + pageNumber(page))))),
        buttons = buildList {
            page.items.forEachIndexed { index, idea ->
                val label = excerpt(idea.text, 205)
                add(button("idea_$index", "$label   ·   ${idea.replyCount} отв.  ›", width = WIDTH - 4,
                    hint = text(idea.name, mint).appendNewline().append(text(idea.text))) { read(idea) })
            }
            add(button("suggest", "Предложить мебель ›", violet, WIDTH - 4) { new() })
            add(book(back))
            pages(page, move)
        },
    )

    fun thread(
        data: FurnitureThread, viewer: UUID, moderator: Boolean, reply: () -> Unit, edit: () -> Unit,
        remove: () -> Unit, manage: () -> Unit, move: (Int) -> Unit,
    ): PaperDialogScreen {
        val page = data.replies
        return PaperDialogScreen(
            id = THREAD, title = text("Обсуждение идеи", amber), columns = 2,
            body = buildList {
                add(entry(data.idea, viewer))
                add(PaperDialogBody(text(if (page.total == 0) "Ответов пока нет" else "Ответы · ${page.total}" + pageNumber(page), mint), WIDTH))
                page.items.forEach { add(entry(it, viewer)) }
            },
            buttons = buildList {
                add(button("reply", "Ответить ›", violet) { reply() })
                if (data.idea.author == viewer) add(button("edit_topic", "Изменить идею ›", violet) { edit() })
                else if (moderator) add(button("remove_topic", "Удалить идею ›", red) { remove() })
                if (page.items.any { moderator || it.author == viewer }) {
                    add(button("posts", if (moderator) "Правка ответов ›" else "Мои ответы ›", violet) { manage() })
                }
                pages(page, move)
            },
        )
    }

    fun posts(posts: List<FurniturePost>, viewer: UUID, choose: (FurniturePost) -> Unit) = PaperDialogScreen(
        id = MANAGE, title = text("Выбрать запись", amber),
        buttons = posts.mapIndexed { index, post ->
            val own = post.author == viewer
            val label = if (own) "Изменить" else "Удалить"
            val sample = post.text.ifBlank { "Оценка · ${post.rating} из 5" }
            button("post_$index", "$label  ·  ${excerpt(sample, 185)}  ›", if (own) violet else red, WIDTH - 4,
                text(post.name, mint).appendNewline().append(text(sample))) { choose(post) }
        },
    )

    data class Draft(val text: String = "", val rating: Int? = null)
    enum class Kind(val noun: String, val prompt: String) {
        REVIEW("отзыв", "Что понравилось? Что бы ты изменил?"),
        IDEA("идею", "Какую мебель добавить? Что она делает?"),
        REPLY("ответ", "Что думаешь об этой идее?"),
    }

    fun form(
        kind: Kind, subject: Component?, draft: Draft, editing: Boolean, error: String?,
        save: (Draft) -> Unit, remove: () -> Unit,
    ): PaperDialogScreen {
        val review = kind == Kind.REVIEW
        return PaperDialogScreen(
            id = EDIT, title = text((if (editing) "Изменить " else "Написать ") + kind.noun, violet),
            body = buildList {
                add(panel((subject?.appendNewline() ?: Component.empty()).append(text(kind.prompt))))
                if (review) add(PaperDialogBody(text("Можно оставить только звёзды. 0 — без оценки.", mint), WIDTH))
                if (error != null) add(PaperDialogBody(text(error, red), WIDTH))
            },
            inputs = listOf(PaperDialogTextInput(message,
                text((if (review) "Комментарий" else "Текст") + " · до $MAX_TEXT_LENGTH знаков", cream),
                draft.text, WIDTH - 6, MAX_TEXT_LENGTH)),
            numberInputs = if (!review) emptyList() else listOf(PaperDialogNumberRangeInput(
                rating, text("★ Оценка", amber), 0f, 5f, (draft.rating ?: 0).toFloat(), 1f, WIDTH - 6,
            )),
            buttons = buildList {
                add(button("publish", if (editing) "Сохранить изменения" else "Опубликовать", green, 200) { ctx ->
                    val number = if (review) ctx.number(rating) else null
                    val value = number?.takeIf { it.isFinite() && it in 0f..5f && it % 1f == 0f }?.toInt()
                    val input = ctx.text(message)
                    if (input == null || input.length > MAX_TEXT_LENGTH || (review && value == null)) save(Draft())
                    else save(Draft(input, value?.takeUnless { it == 0 }))
                })
                if (editing) add(button("remove", "Удалить ${kind.noun} ›", red, 200) { remove() })
            },
        )
    }

    fun confirm(post: FurniturePost, remove: () -> Unit) = PaperDialogScreen(
        id = REMOVE, title = text("Удалить запись?", red),
        body = buildList {
            add(panel(text(post.name, mint).appendNewline().append(text(post.text.ifBlank { "Оценка · ${post.rating} из 5" }))))
            if (post.itemId == null && post.parentId == null) {
                add(PaperDialogBody(text("Вместе с идеей исчезнут все ответы.", red), WIDTH))
            }
        },
        buttons = listOf(button("confirm", "Удалить запись", red, 200) { remove() }),
    )

    fun notice(
        id: String, note: String, retry: (() -> Unit)? = null, back: (() -> Unit)? = null, preview: (() -> Unit)? = null,
    ) =
        PaperDialogScreen(id = id, title = text("Мебельная мастерская", amber), body = listOf(panel(text(note))),
            buttons = buildList {
                if (preview != null) add(inspect(preview))
                if (retry != null) add(button("refresh", "Обновить", mint) { retry() })
                if (back != null) add(book(back))
            })
}
