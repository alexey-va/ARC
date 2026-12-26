package ru.arc.helpcenter

import net.kyori.adventure.key.Key
import net.kyori.adventure.text.Component
import net.kyori.adventure.text.format.TextColor
import net.kyori.adventure.text.format.TextDecoration
import net.kyori.adventure.text.`object`.ObjectContents
import org.bukkit.inventory.ItemFlag
import ru.arc.cosmetics.CosmeticCategory
import ru.arc.cosmetics.CosmeticEntry
import ru.arc.cosmetics.WardrobeCollection
import ru.arc.paper.menu.DialogDecoration
import ru.arc.paper.menu.DialogTables
import ru.arc.paper.menu.DialogTextLayout
import ru.arc.paper.menu.PaperDialogBody

/** Compact cards use the HelpCenter font opt-out. Item sprites come from the vanilla client atlases. */
internal class WardrobeView(settings: HelpCenterSettings) {
    private val presentation = HelpCenterPresentation(settings)
    private val decoration = if (settings.decorationFont.isBlank()) null else DialogDecoration.library()

    fun title(caption: Component): Component {
        val width = DialogTextLayout.naturalWidth(caption) ?: return caption
        return if (decoration != null && width in 1..128)
            decoration.headingBody(caption, width + 152, DialogDecoration.HeadingStyle.DIAMOND).text
        else caption
    }

    fun summary(worn: List<Pair<String, String>>, extrasTitle: String, extras: List<Pair<String, String>>): PaperDialogBody {
        fun group(title: String, rows: List<Pair<String, String>>) =
            DialogTables.FactsGroup(text(title, PINK), rows.map { (name, value) -> fact(name, value) })
        return presentation.groupedFacts(buildList {
            if (worn.isNotEmpty()) add(group("Украшения", worn))
            if (extras.isNotEmpty()) add(group(extrasTitle, extras))
        }, WIDTH, DialogTables.PanelSkin.ORNATE)
    }

    fun progress(label: String, owned: Int, total: Int): PaperDialogBody {
        val value = text("$owned / $total", WHITE)
        // Match the panel's 10px width reserve instead of the native progress body's 8px.
        val progress = decoration?.progressBody(text(label, VIOLET), owned.toDouble(), total.toDouble().takeIf { it > 0 },
            value, WIDTH - 2, 20, DialogDecoration.ProgressColor.VIOLET)
            ?: return PaperDialogBody(text("$label  ").append(value), WIDTH)

        // The bar uses negative spacing, which a table cell cannot measure. Reserve its lines,
        // then keep the panel's background and bottom inset around the already aligned content.
        val breaks = progress.text.children().filter { it == Component.newline() }
        val frame = presentation.panel(Component.empty().children(breaks), WIDTH, DialogTables.PanelSkin.PLUM)
        val rows = frame.text.children()
        if (rows.size < 5) return progress
        return frame.copy(text = frame.text.children(rows.take(2) + progress.text + rows.takeLast(2)))
    }

    fun facts(vararg rows: Pair<String, String>): PaperDialogBody =
        presentation.compactFacts(rows.map { (name, value) -> fact(name, value) }, WIDTH, DialogTables.PanelSkin.PLUM)

    fun panel(value: Component): PaperDialogBody {
        // DialogTables.filledBody reserves 10 native pixels and two 16px content insets.
        val width = DialogTextLayout.naturalWidth(value)?.plus(42)?.coerceIn(148, 348) ?: 348
        return presentation.panel(value, width, DialogTables.PanelSkin.PLUM)
    }

    fun prose(value: String) = panel(text(value))

    fun marker(subject: String, caption: Component, block: Boolean = false): Component {
        val atlas = if (block) "blocks" else "items"
        val texture = if (block) "block/$subject" else "item/$subject"
        val sprite = ObjectContents.sprite(Key.key("minecraft", atlas), Key.key("minecraft", texture))
        return Component.`object`(sprite).color(TextColor.color(WHITE)).decoration(TextDecoration.ITALIC, false)
            .append(text("  ")).append(caption)
    }

    fun detail(name: String, caption: String, icon: String?, subject: String, block: Boolean = false): PaperDialogBody {
        val item = WardrobeCollection.icon(icon)
        val texture = if (block && icon != null) when (val material = icon.lowercase()) {
            "grass_block", "quartz_block", "melon", "hay_block", "basalt", "polished_basalt" -> "${material}_side"
            "crafting_table" -> "crafting_table_front"
            "magma_block" -> "magma"
            else -> material
        } else subject
        val row = marker(texture, text(caption, GOLD), block)
        if (item == null) return PaperDialogBody(row, WIDTH)
        item.editMeta {
            it.displayName(text(name, WHITE))
            it.addItemFlags(ItemFlag.HIDE_ATTRIBUTES, ItemFlag.HIDE_ADDITIONAL_TOOLTIP)
        }
        return PaperDialogBody(row.hoverEvent(item), WIDTH)
    }

    fun effect(id: String, caption: String): PaperDialogBody {
        val icon = WardrobeCollection.effectIcon(id)
        return detail(WardrobeCollection.effects[id] ?: "Эффект частиц", caption, icon, icon.lowercase(), block = icon == "CHERRY_SAPLING")
    }

    fun item(entry: CosmeticEntry, caption: String): PaperDialogBody =
        detail(entry.name, caption, entry.icon, entry.category.sprite, entry.isBlock)

    companion object {
        const val WIDTH = 420
        const val WHITE = 0xffffff
        const val PROSE = 0xe8dfd2
        const val PINK = 0xf3a2c9
        const val VIOLET = 0xc4a7e7
        const val GOLD = 0xe5ba73
        const val GREEN = 0x9bd48d
        const val RED = 0xff6b61

        private fun fact(name: String, value: String) = text(name) to text(value, WHITE)
        fun text(value: String, color: Int = PROSE): Component =
            Component.text(value, TextColor.color(color)).decoration(TextDecoration.ITALIC, false)
    }
}

internal val CosmeticEntry.isBlock: Boolean
    get() = category == CosmeticCategory.BALLOON && id.startsWith("balloon_") &&
        !icon.isNullOrBlank() && icon.all { it in 'A'..'Z' || it == '_' || it in '0'..'9' }

internal val CosmeticCategory.sprite: String get() = when (this) {
    CosmeticCategory.HAT -> "golden_helmet"
    CosmeticCategory.BODY -> "elytra"
    CosmeticCategory.BALLOON -> "lead"
}
