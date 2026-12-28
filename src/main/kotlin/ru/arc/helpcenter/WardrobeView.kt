package ru.arc.helpcenter

import net.kyori.adventure.key.Key
import net.kyori.adventure.text.Component
import net.kyori.adventure.text.ComponentIteratorType
import net.kyori.adventure.text.JoinConfiguration
import net.kyori.adventure.text.ObjectComponent
import net.kyori.adventure.text.TextComponent
import net.kyori.adventure.text.event.ClickEvent
import net.kyori.adventure.text.format.TextColor
import net.kyori.adventure.text.format.TextDecoration
import net.kyori.adventure.text.`object`.ObjectContents
import net.kyori.adventure.text.`object`.PlayerHeadObjectContents
import org.bukkit.inventory.ItemFlag
import ru.arc.cosmetics.CosmeticCategory
import ru.arc.cosmetics.CosmeticEntry
import ru.arc.cosmetics.SkinPreset
import ru.arc.cosmetics.SkinResult
import ru.arc.cosmetics.WardrobeCollection
import ru.arc.gui.DialogVillageFiller
import ru.arc.paper.menu.DialogDecoration
import ru.arc.paper.menu.DialogTables
import ru.arc.paper.menu.DialogTextLayout
import ru.arc.paper.menu.PaperDialogBody
import ru.arc.paper.menu.PaperDialogButton
import ru.arc.text.TextAlignment
import ru.arc.text.TextLayoutResult
import java.util.UUID

/** A single opaque canvas for the visit. The footer and all hit areas stay native. */
internal class WardrobeView(settings: HelpCenterSettings) {
    private val presentation = HelpCenterPresentation(settings)
    private val decoration = if (settings.decorationFont.isBlank()) null else DialogDecoration.library()

    /** Text, atlas objects and the signed advances of a progress bar need different measurements. */
    class Section(val plain: Component, val layout: (Int) -> Component?)

    fun title(caption: Component): Component {
        val art = decoration ?: return caption
        val width = DialogTextLayout.naturalWidth(caption) ?: return caption
        if (width !in 1..212) return caption
        return art.buttonLabel(caption, (width + 60).coerceAtLeast(190), frame(TITLE))
    }

    fun card(sections: List<Section>, width: Int): List<PaperDialogBody> {
        if (sections.isEmpty()) return emptyList()
        fun plain() = listOf(PaperDialogBody(lines(sections.map { it.plain }), width + 10))
        if (decoration == null) return plain()
        val content = lines(sections.map { it.layout(width) ?: return plain() }, separated = true)
        // A table cell cannot measure an atlas sprite or negative progress spacing. Reserve all
        // native baselines together, then draw the aligned foreground over one Core background.
        val breaks = content.iterable(ComponentIteratorType.DEPTH_FIRST).filterIsInstance<TextComponent>()
            .sumOf { part -> part.content().count { it == '\n' } }
        val panel = presentation.panel(Component.text("\n".repeat(breaks)), width + 10, DialogTables.PanelSkin.ORNATE)
        val rows = panel.text.children()
        if (rows.size < 5) return plain()
        // 26.3 measures height at the widest line's final advance. The last 16px background
        // tile advances 17px before its compensation, so reserve that extra pixel on the inset.
        val foreground = panel.text.children(rows.take(2) + content + rows.takeLast(2)).append(pad(1))
        return listOf(panel.copy(text = foreground))
    }

    fun summary(worn: List<Pair<String, String>>, extrasTitle: String, extras: List<Pair<String, String>>): Section {
        val groups = buildList {
            if (worn.isNotEmpty()) add("Украшения" to worn)
            if (extras.isNotEmpty()) add(extrasTitle to extras)
        }
        fun heading(title: String) = listOf(text(title, GOLD), Component.empty())
        val plain = lines(groups.map { (title, rows) -> lines(heading(title) + rows.map(::fact)) }, separated = true)
        return Section(plain) { width ->
            val columns = groups.map { (title, rows) -> heading(title) + aligned(rows) }
            val sizes = columns.map { rows -> rows.maxOf { DialogTextLayout.naturalWidth(it) ?: width } }
            val span = minOf(width - 32, maxOf(360, sizes.sum() + 24))
            if (columns.size < 2 || sizes.sum() + 24 > span) centered(plain, width)
            else {
                val start = (width - span) / 2
                val rightStart = start + span - sizes[1]
                lines(List(columns.maxOf { it.size }) { row ->
                    val left = columns[0].getOrElse(row) { Component.empty() }
                    val right = columns[1].getOrElse(row) { Component.empty() }
                    pad(start).append(left).append(pad(rightStart - start - requireNotNull(DialogTextLayout.naturalWidth(left))))
                        .append(right).append(pad(width - rightStart - requireNotNull(DialogTextLayout.naturalWidth(right))))
                })
            }
        }
    }

    fun progress(label: String, owned: Int, total: Int): Section {
        val value = text("$owned / $total", WHITE)
        return Section(text("$label  ").append(value)) { width ->
            decoration?.progressBody(text(label, VIOLET), owned.toDouble(), total.toDouble().takeIf { it > 0 },
                value, width + 8, minOf(20, (width - 24) / 18), DialogDecoration.ProgressColor.VIOLET)?.text
        }
    }

    fun facts(vararg rows: Pair<String, String>): Section {
        val plain = lines(rows.map(::fact))
        return Section(plain) { width ->
            val content = lines(aligned(rows.toList()))
            val measured = DialogTextLayout.naturalWidth(content)
            if (measured == null || measured > width - 32) centered(plain, width)
            else (DialogTextLayout.layout(content, TextAlignment.LEFT, measured + 8) as? TextLayoutResult.Aligned)?.component
        }
    }

    private fun aligned(rows: List<Pair<String, String>>): List<Component> {
        val labels = rows.map { DialogTextLayout.naturalWidth(text(it.first)) ?: return rows.map(::fact) }
        return rows.mapIndexed { i, (name, value) ->
            text(name, VIOLET).append(pad(labels.max() - labels[i] + 8)).append(text(value, WHITE))
        }
    }

    private fun centered(value: Component, width: Int) =
        (DialogTextLayout.layout(value, TextAlignment.CENTER, width - 32 + 8) as? TextLayoutResult.Aligned)?.component

    fun panel(value: Component) = Section(value) { width -> centered(value, width) }

    fun prose(value: String) = panel(text(value))

    fun skinLabel(preset: SkinPreset, caption: Component): Component {
        val head = ObjectContents.playerHead().id(UUID.nameUUIDFromBytes(preset.texture.toByteArray()))
            .profileProperty(PlayerHeadObjectContents.property("textures", preset.texture)).hat(true).build()
        return Component.`object`(head).color(TextColor.color(WHITE)).decoration(TextDecoration.ITALIC, false)
            .append(text("  ")).append(caption)
    }

    fun skinUpload(): Section {
        val account = text("Открыть личный кабинет", VIOLET).decorate(TextDecoration.UNDERLINED)
            .clickEvent(ClickEvent.openUrl("https://rus-crafting.ru/account"))
            .hoverEvent(text("rus-crafting.ru/account"))
        return panel(lines(listOf(
            account, Component.empty(),
            text("В разделе «Скин Minecraft» — «Выбрать PNG»."),
            text("Нужен привязанный профиль Minecraft."),
            text("PNG 64×64 или 64×32, до 64 КБ.", GOLD),
        )))
    }

    fun skinNotice(result: SkinResult): Component = when (result) {
        SkinResult.APPLIED -> text("Скин сохранён.", GREEN)
        SkinResult.CLEARED -> text("Выбор скина сброшен.", GREEN)
        SkinResult.SAVED -> text("Изменение сохранено. Перезайдите на сервер.", GOLD)
        SkinResult.DENIED -> text("У вас нет доступа к этому действию.", RED)
        SkinResult.INVALID_NAME -> text("Ник — от 3 до 16 знаков. Латиница, цифры и «_».", RED)
        SkinResult.INVALID_URL -> text("Ссылка должна вести на файл .png по HTTPS.", RED)
        SkinResult.NOT_FOUND -> text("Скин не найден. Попробуйте другой.", RED)
        SkinResult.COOLDOWN -> text("Подождите немного и попробуйте снова.", GOLD)
        SkinResult.UNAVAILABLE -> text("Смена скина недоступна. Попробуйте позже.", RED)
        SkinResult.TIMEOUT -> text("Ответа нет. Проверьте скин перед повтором.", GOLD)
        SkinResult.CONFLICT -> text("Скин уже изменился. Повторите выбор.", GOLD)
    }

    fun marker(subject: String, caption: Component, block: Boolean = false): Component {
        val atlas = if (block) "blocks" else "items"
        val texture = if (block) "block/$subject" else "item/$subject"
        val sprite = ObjectContents.sprite(Key.key("minecraft", atlas), Key.key("minecraft", texture))
        return Component.`object`(sprite).color(TextColor.color(WHITE)).decoration(TextDecoration.ITALIC, false)
            .append(text("  ")).append(caption)
    }

    private fun texture(icon: String?, subject: String, block: Boolean) =
        if (block && icon != null) when (val material = icon.lowercase()) {
            "grass_block", "quartz_block", "melon", "hay_block", "basalt", "polished_basalt" -> "${material}_side"
            "crafting_table" -> "crafting_table_front"
            "magma_block" -> "magma"
            else -> material
        } else subject

    fun itemLabel(entry: CosmeticEntry, caption: Component): Component =
        marker(texture(entry.icon, entry.category.sprite, entry.isBlock), caption, entry.isBlock)

    fun effectLabel(id: String, caption: Component): Component {
        val icon = WardrobeCollection.effectIcon(id)
        return marker(icon.lowercase(), caption, icon == "CHERRY_SAPLING")
    }

    fun detail(name: String, caption: String, icon: String?, subject: String, block: Boolean = false): Section {
        val item = WardrobeCollection.icon(icon)
        val row = marker(texture(icon, subject, block), text(caption, GOLD), block)
        item?.editMeta {
            it.displayName(text(name, WHITE))
            it.addItemFlags(ItemFlag.HIDE_ATTRIBUTES, ItemFlag.HIDE_ADDITIONAL_TOOLTIP)
        }
        val shown = if (item == null) row else row.hoverEvent(item)
        return Section(shown) { shown }
    }

    fun effect(id: String, caption: String): Section {
        val icon = WardrobeCollection.effectIcon(id)
        return detail(WardrobeCollection.effects[id] ?: "Эффект частиц", caption, icon, icon.lowercase(), block = icon == "CHERRY_SAPLING")
    }

    fun item(entry: CosmeticEntry, caption: String): Section =
        detail(entry.name, caption, entry.icon, entry.category.sprite, entry.isBlock)

    /** A sprite occupies the left inset. Its native atlas object has no text font metrics. */
    fun buttonWidth(button: PaperDialogButton): Int {
        val sprite = button.label as? ObjectComponent
        val label = sprite?.children()?.lastOrNull() ?: button.label
        val inset = when {
            sprite?.contents() is PlayerHeadObjectContents -> 21
            button.id.value in skinIcons -> DialogDecoration.BUTTON_TEXT_X + 7
            sprite != null -> 24
            else -> 10
        }
        return (DialogTextLayout.naturalWidth(label) ?: return Int.MAX_VALUE) + inset
    }

    /** Keep Core's own service actions and Back untouched. */
    fun button(button: PaperDialogButton): PaperDialogButton {
        val art = decoration ?: return button
        val id = button.id.value
        if (id in setOf("save", "delete")) return button
        val sprite = button.label as? ObjectComponent
        val label = sprite?.children()?.lastOrNull() ?: button.label
        val advance = DialogTextLayout.naturalWidth(label) ?: return button
        val room = button.width - 4
        val head = sprite?.contents() is PlayerHeadObjectContents
        val inset = when {
            head -> 15
            sprite != null -> 20
            else -> 6
        }
        if (advance > room - inset) return button
        val skin = when {
            sprite?.contents() is PlayerHeadObjectContents -> STEEL
            id == "skin_nickname" || id == "skin_upload" || id == "skin_reset" || id == "skin_wardrobe" -> TEAL
            id == "previous" || id == "next" || id == "skin_previous" || id == "skin_next" -> NAVIGATION
            id == "skins" -> SKY
            label.color()?.value() == RED -> REMOVE
            label.color()?.value() == GREEN -> ACTIVE
            else -> PLUM
        }
        skinIcons[id]?.let { point ->
            art.iconButtonLabel(label, button.width, point, frame(skin))?.let { return button.copy(label = it) }
        }
        val background = art.buttonLabel(Component.empty(), button.width, frame(skin))
        val textX = if (head) minOf(23, room - advance - 2) else maxOf(inset, (room - advance) / 2)
        return button.copy(label = art.buttonLabel(button.width) {
            at(0, background, room)
            if (sprite != null) at(if (head) textX - 12 else 8, sprite.children(emptyList()), 8)
            at(textX, label, advance)
        })
    }

    /** A 320px client leaves 300px for actions. The last two columns fit the exact 202px panorama. */
    fun skinWidths(controls: List<PaperDialogButton>, columns: Int): List<Int> {
        if (columns == 1) return listOf(288)
        if (columns == 3 && controls.size % 3 != 2) {
            val widths = listOf(96, DialogVillageFiller.HALF, DialogVillageFiller.HALF)
            if (controls.withIndex().all { (i, control) -> buttonWidth(control) <= widths[i % 3] }) return widths
        }
        return List(2) { DialogVillageFiller.COMPACT }
    }

    fun skinGrid(controls: List<PaperDialogButton>, widths: List<Int>): List<PaperDialogButton> {
        val buttons = controls.mapIndexed { i, control -> button(control.copy(width = widths[i % widths.size])) }
        return when ((widths.size - buttons.size % widths.size) % widths.size) {
            2 -> buttons + DialogVillageFiller.pair(decoration, "fill_skin")
            1 -> buttons + DialogVillageFiller.compact(decoration, "fill_skin_0")
            else -> buttons
        }
    }

    companion object {
        private val skinIcons = mapOf(
            "skins" to 0x10A000, "skin_nickname" to 0xF9066, "skin_upload" to 0x10A018,
            "skin_reset" to 0xF9072, "skin_clear" to 0xF9072, "skin_apply" to 0xF9060,
            "skin_wardrobe" to 0x10A01B,
        )
        // arc:dialog_ui. Decorative fork, filter, page, enabled and remove frame families.
        private const val TITLE = 0xF9088
        private const val SKY = 0xF9008
        private const val STEEL = 0xF904C
        private const val TEAL = 0xF902C
        private const val PLUM = 0xF901C
        private const val NAVIGATION = 0xF900C
        private const val ACTIVE = 0xF9038
        private const val REMOVE = 0xF9044
        const val WHITE = 0xffffff
        const val PROSE = 0xe8dfd2
        const val PINK = 0xf3a2c9
        const val VIOLET = 0xc4a7e7
        const val GOLD = 0xe5ba73
        const val GREEN = 0x9bd48d
        const val RED = 0xff6b61

        private fun frame(base: Int) = DialogDecoration.ButtonFrame(
            DialogDecoration.Glyph(base, 16), DialogDecoration.Glyph(base + 1, 17), DialogDecoration.Glyph(base + 3, 15),
        )
        private fun pad(width: Int) = DialogTextLayout.spacing.padding(width)
        private fun lines(rows: List<Component>, separated: Boolean = false) =
            Component.join(if (separated) JoinConfiguration.separator(Component.text("\n\n")) else JoinConfiguration.newlines(), rows)
        private fun fact(row: Pair<String, String>) = text("${row.first}  ", VIOLET).append(text(row.second, WHITE))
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
