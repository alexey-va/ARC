package ru.arc.landsui

import me.angeschossen.lands.api.levels.Level
import net.kyori.adventure.key.Key
import net.kyori.adventure.text.Component
import net.kyori.adventure.text.format.NamedTextColor
import net.kyori.adventure.text.format.ShadowColor
import net.kyori.adventure.text.format.TextColor
import net.kyori.adventure.text.format.TextDecoration
import ru.arc.paper.menu.DialogTables
import ru.arc.paper.menu.DialogTextLayout
import ru.arc.paper.menu.PaperDialogBody
import java.util.UUID

internal const val LAND_MOTTO_LIMIT = 36

/** One line of ordinary text, never MiniMessage, control characters or pack glyphs. */
internal fun validLandMotto(value: String): Boolean =
    value.length in 1..LAND_MOTTO_LIMIT && value == value.trim() &&
        value.all { it.isLetterOrDigit() || it in " .,!?:;—–-'’«»\"()№+/" }

internal fun LandsUiManagementView.canEditMotto(actor: UUID): Boolean =
    !context.areaOnly && !isSubarea && when (context.access) {
        LandsUiAccess.MEMBER -> actor == land.ownerId
        LandsUiAccess.ADMIN -> LandsUiPermission.DESCRIPTION in permissions
        LandsUiAccess.CURRENT -> false
    }

// Follow Lands' actual progression. Level names and numeric configuration keys are server-owned.
internal fun panoramaStage(level: Level?): Int =
    generateSequence(level) { it.previous }.take(5).count().coerceAtLeast(1) - 1

private val panoramaFont = Key.key("arc:lands_panorama")

private fun panorama(stage: Int, large: Boolean): Component {
    // BitmapProvider trims the right transparent edge. Restore the image to 144 or 288 pixels.
    val code = (if (large) 0x10C010 else 0x10C000) + stage.coerceIn(0, 4)
    return Component.text(Character.toString(code), NamedTextColor.WHITE)
        .font(panoramaFont).shadowColor(ShadowColor.none())
        .decoration(TextDecoration.ITALIC, false).decoration(TextDecoration.BOLD, false)
        .append(DialogTextLayout.spacing.padding(if (large) 9 else 4))
}

private fun quote(text: String): Component =
    Component.text(text, TextColor.color(0xffeda8)).decoration(TextDecoration.ITALIC, false)

/** Keep the controls at their original height by sharing the table's first six lines with the art. */
internal fun managementCard(
    rows: List<Pair<Component, Component>>, view: LandsUiManagementView, decorated: Boolean,
): PaperDialogBody {
    val width = LandsHomeLayout.TOTAL_WIDTH
    val illustrated = decorated && !view.isSubarea
    val panel = DialogTables.filledBody(
        rows.map { listOf(it.first, it.second) }, headers = null,
        width = if (illustrated) width - 152 else width, columnWeights = if (illustrated) listOf(9, 11) else listOf(2, 3),
    )
    if (view.isSubarea) return panel
    if (!illustrated) return settlementCard(panel, view.panorama, view.motto, large = false, decorated = false)

    val caption = view.motto?.takeIf(::validLandMotto)?.let { "«$it»" }
    val lines = caption?.let { captionLines(it) }.orEmpty()
    val spacing = DialogTextLayout.spacing
    val gutter = spacing.padding(152)
    val left = mutableListOf<Component>()
    if (lines.isEmpty()) left += gutter
    left += panorama(view.panorama, false).append(spacing.padding(8))
    repeat(5) { left += gutter }
    if (rows.size >= 7 && lines.isNotEmpty()) left += gutter
    left += lines
    var i = 0
    fun column() = left.getOrElse(i++) { gutter }
    val result = Component.text().append(column()).append(panel.text.replaceText {
        it.matchLiteral("\n").replacement { _, _ -> Component.newline().append(column()) }
    })
    // Short inspection tables may end before a two-line caption. Keep the final line centered in its column.
    while (i < left.size) result.appendNewline().append(column()).append(spacing.padding(width - 162))
    if (caption != null && lines.isEmpty()) result.appendNewline().append(quote(caption))
    return PaperDialogBody(result.build(), width)
}

/** Break at the nearest word boundary. Unmeasured or unbreakable text gets a full-width line. */
private fun captionLines(caption: String): List<Component> {
    fun centered(s: String): Component? {
        val label = quote(s)
        val width = DialogTextLayout.naturalWidth(label) ?: return null
        if (width > 144) return null
        val before = (144 - width) / 2
        return DialogTextLayout.spacing.padding(before).append(label)
            .append(DialogTextLayout.spacing.padding(152 - width - before))
    }
    centered(caption)?.let { return listOf(it) }
    for (i in caption.indices.filter { caption[it] == ' ' }.sortedBy { kotlin.math.abs(2 * it - caption.length) }) {
        val first = centered(caption.substring(0, i)) ?: continue
        val second = centered(caption.substring(i + 1)) ?: continue
        return listOf(first, second)
    }
    return emptyList()
}

/** One native message block keeps the image, caption and facts centered without widget gaps. */
internal fun settlementCard(
    panel: PaperDialogBody,
    stage: Int,
    motto: String?,
    large: Boolean,
    decorated: Boolean,
): PaperDialogBody {
    val result = Component.text()
    if (decorated) {
        result.append(panorama(stage, large)).append(Component.text("\n".repeat(if (large) 12 else 6)))
    }
    if (motto != null && validLandMotto(motto)) {
        result.append(quote("«$motto»"))
            .append(Component.text("\n\n"))
    } else if (decorated) {
        result.appendNewline()
    } else return panel
    return PaperDialogBody(result.append(panel.text).build(), width = maxOf(panel.width, 320))
}
