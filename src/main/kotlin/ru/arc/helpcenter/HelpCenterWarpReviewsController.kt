package ru.arc.helpcenter

import net.kyori.adventure.text.Component
import net.kyori.adventure.text.format.TextDecoration
import net.kyori.adventure.text.minimessage.MiniMessage
import net.kyori.adventure.text.minimessage.tag.resolver.Placeholder
import net.kyori.adventure.text.minimessage.tag.resolver.TagResolver
import org.bukkit.entity.Player
import ru.arc.board.guis.BoardIcon
import ru.arc.helpcenter.HelpCenterWarpReview.Companion.MAX_COMMENT_LENGTH
import ru.arc.paper.menu.DialogDecoration
import ru.arc.paper.menu.DialogTables
import ru.arc.paper.menu.PaperDialogActionId
import ru.arc.paper.menu.PaperDialogBody
import ru.arc.paper.menu.PaperDialogButton
import ru.arc.paper.menu.PaperDialogClickContext
import ru.arc.paper.menu.PaperDialogInputId
import ru.arc.paper.menu.PaperDialogNumberRangeInput
import ru.arc.paper.menu.PaperDialogScreen
import ru.arc.paper.menu.PaperDialogTextInput
import ru.arc.util.Logging
import java.util.Locale

/** Shops and player warps share a card. Keep the original destination and catalog return for every action. */
internal class HelpCenterWarpReviewsController(
    private val settings: HelpCenterSettings,
    private val gateway: HelpCenterGateway,
    private val navigation: HelpCenterNavigation,
    private val show: (Player, PaperDialogScreen) -> Unit,
    private val closeDialog: (Player) -> Unit,
    private val destinationWorld: (String) -> String,
) {
    private val presentation = HelpCenterPresentation(settings)
    private val theme = if (settings.decorationFont == "arc:dialog_ui") DialogDecoration.library() else null
    private val miniMessage = MiniMessage.miniMessage()

    fun open(player: Player, warp: HelpCenterWarp, back: (PaperDialogClickContext?) -> Unit) =
        card(player, warp, back, changed = false)

    private fun card(
        player: Player, warp: HelpCenterWarp, back: (PaperDialogClickContext?) -> Unit, changed: Boolean,
    ) {
        fun reopen() = card(player, warp, back, changed)
        navigation.visit(player, ::reopen)
        show(player, PaperDialogScreen(
            id = "help.travel.warp",
            title = text("warp-title", "warp" to warp.name),
            body = buildList {
                add(presentation.compactFacts(listOf(
                    text("warp-owner-label") to text("warp-value", "value" to warp.owner),
                    text("warp-world-label") to text("warp-value", "value" to destinationWorld(warp.world)),
                ), WIDTH, DialogTables.PanelSkin.NAVY))
                warp.description?.takeIf(String::isNotBlank)?.let {
                    add(PaperDialogBody(text("warp-description", "description" to it), WIDTH))
                }
                if (changed) add(PaperDialogBody(text("warp-changed"), WIDTH))
            },
            buttons = if (changed) listOf(action("refresh", "warps-refresh-label", 0xF9072, click = back)) else listOf(
                action("teleport", "warp-teleport-label", 0x10A011, text("warp-teleport-tooltip")) { click ->
                    val sent = try {
                        gateway.teleportWarp(player, warp)
                    } catch (failure: Exception) {
                        Logging.error("Could not request warp {} for {}", warp.id, player.name, failure)
                        null
                    }
                    val target = "warp:${warp.id}"
                    when (sent) {
                        true -> click.reportOutcome("requested", null, target)
                        false -> click.reportOutcome("rejected", "revalidation_failed", target)
                        null -> click.reportOutcome("failed", "warp_request_failed", target)
                    }
                    if (sent == true) closeDialog(player) else card(player, warp, back, changed = true)
                },
                action("reviews", "warp-reviews-label", BoardIcon.STAR.point) {
                    reviews(player, warp, ::reopen, 0, it)
                },
            ),
            exitButton = backButton { back(it) },
        ))
    }

    private data class SubmittedReview(val rating: Int, val comment: String)

    private fun reviews(
        player: Player, warp: HelpCenterWarp, back: () -> Unit, requestedPage: Int,
        context: PaperDialogClickContext? = null, submitted: SubmittedReview? = null,
    ) {
        val data = try {
            gateway.loadWarpReviews(player, warp)
        } catch (failure: Exception) {
            Logging.error("Could not load reviews for warp {}", warp.id, failure)
            null
        }
        val entries = data?.reviews.orEmpty()
        val own = entries.firstOrNull { it.mine }
        // The command can be accepted while PlayerWarps is still checking or storing the review.
        val unconfirmed = submitted != null && (own == null || own.rating != submitted.rating || own.comment != submitted.comment)
        val pages = maxOf(1, (entries.size + PAGE_SIZE - 1) / PAGE_SIZE)
        val page = if (data == null) requestedPage else requestedPage.coerceIn(0, pages - 1)
        fun reopen() = reviews(player, warp, back, page)
        navigation.visit(player, ::reopen)
        show(player, PaperDialogScreen(
            id = "help.travel.warp.reviews",
            title = text("warp-reviews-title", "warp" to warp.name),
            body = buildList {
                if (unconfirmed) add(PaperDialogBody(text("warp-review-unconfirmed"), WIDTH))
                when {
                    data == null -> add(presentation.panel(text("warp-reviews-error"), WIDTH))
                    entries.isEmpty() -> add(presentation.panel(text("warp-reviews-empty"), WIDTH))
                    else -> {
                        val average = entries.sumOf { it.rating }.toDouble() / entries.size
                        val score = text("warp-reviews-summary", "rating" to String.format(Locale.ROOT, "%.1f", average).replace('.', ','),
                            "count" to entries.size.toString())
                        add(PaperDialogBody(if (pages == 1) score else score.append(Component.text("   ·   ")).append(
                            text("warps-page", "page" to (page + 1).toString(), "pages" to pages.toString())), WIDTH))
                        entries.drop(page * PAGE_SIZE).take(PAGE_SIZE).forEach { add(entry(it)) }
                    }
                }
            },
            buttons = buildList {
                if (data == null || unconfirmed) {
                    add(action("retry", "warps-retry-label", 0xF9072) { reviews(player, warp, back, page, it) })
                } else if (data.canReview) {
                    val key = if (own == null) "warp-review-write" else "warp-review-edit"
                    add(action("write_review", key, BoardIcon.MESSAGE.point) {
                        form(player, warp, back, page, own?.comment.orEmpty(), own?.rating ?: 3)
                    })
                }
                if (page > 0 && data != null) add(action("reviews_previous", "warps-page-previous-label", 0xF9063) {
                    reviews(player, warp, back, page - 1, it)
                })
                if (page + 1 < pages) add(action("reviews_next", "warps-page-next-label", 0xF9064) {
                    reviews(player, warp, back, page + 1, it)
                })
            },
            exitButton = backButton { back() },
        ))
        if (data == null) context?.reportOutcome("failed", "reviews_load_failed", "warp:${warp.id}")
        else context?.reportOutcome("succeeded", null, "warp:${warp.id}")
    }

    private fun entry(review: HelpCenterWarpReview): PaperDialogBody {
        val author = if (review.mine) text("warp-review-me") else text("warp-review-author", "author" to review.author)
        val stars = text("warp-review-stars", "filled" to "★".repeat(review.rating), "empty" to "★".repeat(5 - review.rating))
        val heading = author.append(Component.text("   ")).append(stars)
        val comment = review.comment?.takeIf(String::isNotBlank)
        val content = if (comment == null) heading else heading.appendNewline().append(text("warp-review-comment", "comment" to comment))
        return presentation.panel(content, WIDTH, if (review.mine) DialogTables.PanelSkin.EVERGREEN else DialogTables.PanelSkin.NAVY)
    }

    private fun form(
        player: Player, warp: HelpCenterWarp, back: () -> Unit, page: Int, comment: String, rating: Int,
        error: String? = null,
    ) {
        navigation.visit(player)
        val limit = "limit" to MAX_COMMENT_LENGTH.toString()
        show(player, PaperDialogScreen(
            id = "help.travel.warp.review",
            title = text("warp-review-title", "warp" to warp.name),
            body = if (error == null) emptyList() else listOf(PaperDialogBody(text(error, limit), WIDTH)),
            inputs = listOf(PaperDialogTextInput(COMMENT, text("warp-review-input", limit),
                comment.take(MAX_COMMENT_LENGTH), WIDTH, MAX_COMMENT_LENGTH)),
            numberInputs = listOf(PaperDialogNumberRangeInput(RATING, text("warp-review-rating"), 1f, 5f, rating.toFloat(), 1f, WIDTH)),
            buttons = listOf(action("submit_review", "warp-review-submit", BoardIcon.SAVE.point) { click ->
                val input = click.text(COMMENT).orEmpty().trim()
                val stars = click.number(RATING)?.takeIf { it in 1f..5f && it % 1f == 0f }?.toInt()
                val target = "warp:${warp.id}"
                if (stars == null || input.isBlank() || input.length > MAX_COMMENT_LENGTH || input.any(Char::isISOControl)) {
                    click.reportOutcome("rejected", "invalid_review", target)
                    form(player, warp, back, page, input, stars ?: rating,
                        if (stars == null) "warp-review-invalid-rating" else "warp-review-invalid-comment")
                    return@action
                }
                val sent = try {
                    gateway.submitWarpReview(player, warp, stars, input)
                } catch (failure: Exception) {
                    Logging.error("Could not submit review for warp {}", warp.id, failure)
                    null
                }
                when (sent) {
                    true -> {
                        click.reportOutcome("requested", null, target)
                        reviews(player, warp, back, 0, submitted = SubmittedReview(stars, input))
                    }
                    false -> {
                        click.reportOutcome("rejected", "review_rejected", target)
                        form(player, warp, back, page, input, stars, "warp-review-rejected")
                    }
                    null -> {
                        click.reportOutcome("failed", "review_request_failed", target)
                        form(player, warp, back, page, input, stars, "warp-review-failed")
                    }
                }
            }),
            exitButton = backButton { reviews(player, warp, back, page, it) },
        ))
    }

    private fun backButton(click: (PaperDialogClickContext) -> Unit) =
        PaperDialogButton(PaperDialogActionId.of("back"), text("back-label"), width = 200, onClick = click)

    private fun action(
        id: String, key: String, icon: Int, tooltip: Component = Component.empty(), click: (PaperDialogClickContext) -> Unit,
    ): PaperDialogButton {
        val label = text(key)
        return PaperDialogButton(PaperDialogActionId.of(id), theme?.iconButtonLabel(label, 200, icon) ?: label,
            tooltip, width = 200, onClick = click)
    }

    private fun text(key: String, vararg placeholders: Pair<String, String>): Component = miniMessage.deserialize(
        settings.text(key),
        TagResolver.resolver(placeholders.map { (name, value) -> Placeholder.unparsed(name, value) }),
    ).decoration(TextDecoration.ITALIC, false)

    private companion object {
        const val WIDTH = 288
        const val PAGE_SIZE = 2
        val COMMENT = PaperDialogInputId.of("comment")
        val RATING = PaperDialogInputId.of("rating")
    }
}
