package ru.arc.hooks.elitemobs

import net.kyori.adventure.key.Key
import net.kyori.adventure.text.Component
import net.kyori.adventure.text.format.NamedTextColor
import net.kyori.adventure.text.format.TextDecoration
import ru.arc.paper.menu.DialogDecoration
import ru.arc.paper.menu.DialogTables
import ru.arc.paper.menu.DialogTextLayout
import ru.arc.paper.menu.PaperDialogButton

/** Shared pack assets. Only the bitmap span uses its custom font; the native label stays editable. */
internal object DungeonDialogStyle {
    private val decoration = DialogDecoration.library()
    private val fields = Key.key("arc:dialog_field_icons")
    private val actions = Key.key("arc:dialog_ui")
    private val native = Key.key("minecraft:default")
    private val plain = TextDecoration.values().associateWith { TextDecoration.State.FALSE }

    fun facts(rows: List<Pair<Component, Component>>, maxWidth: Int = 400) =
        DialogTables.factsBody(rows, DialogTables.FactsLayout.ROWS,
            DialogTables.PanelSpec(DialogTables.PanelSkin.NAVY, maxWidth, 1, true))

    // Same section icons and left inset as /menu. A long label can use the space on the right.
    private val sections = mapOf(
        "catalog" to 0x10A015, "quests" to 0x10A018, "party" to 0x10A012,
        "classes" to 0x10A000, "skills" to 0x10A019, "gear" to 0xE184,
        "bosses" to 0xE5B1, "shop" to 0x10A013, "lost_loot" to 0x10A01E,
        "travel" to 0x10A011, "stats" to 0x10A001, "guide" to 0x10A01C,
        "current" to 0xE524, "filter_open" to 0x10A004, "filter_instanced" to 0x10A015,
        "filter_level" to 0x10A001, "search" to 0xF9066, "reset_search" to 0xF9072,
        "filter_all" to 0x10A015, "bestiary" to 0x10A01C, "lobbies" to 0x10A012,
    )

    fun section(button: PaperDialogButton): PaperDialogButton =
        sections[button.id.value]?.let { icon(button, it) } ?: button

    // Numeric mode IDs are package-local. Use the same resolved mode as the visible caption.
    fun difficulty(button: PaperDialogButton, mode: DungeonDifficultyInfo): PaperDialogButton =
        badge(mode)?.let { icon(button, it) } ?: button

    fun modeHint(mode: DungeonDifficultyInfo): Component {
        val label = Component.text(mode.name, NamedTextColor.WHITE)
        val point = badge(mode) ?: return label
        return bitmap(point).append(Component.space()).append(label)
    }

    private fun badge(mode: DungeonDifficultyInfo) = when (mode.name) {
        "Лёгкая" -> 0xE5B3 // shield
        "Обычная", "Средняя" -> 0xE18B // sword
        "Сложная" -> 0xE524 // crossed blades
        "Мифическая" -> 0xE5B1 // horned skull
        "Легендарная" -> 0xE50B // trophy
        "Истребление" -> 0xE5B2 // soul
        else -> null
    }

    private fun bitmap(point: Int): Component {
        val font = when (point) {
            in 0x10A000..0x10A01F -> fields
            in 0xF9060..0xF9073 -> actions
            else -> native
        }
        return Component.text(String(Character.toChars(point)), NamedTextColor.WHITE).font(font).decorations(plain)
    }

    private fun icon(button: PaperDialogButton, point: Int): PaperDialogButton {
        decoration.iconButtonLabel(button.label, button.width, point)?.let { label ->
            return if (label === button.label) button else button.copy(label = label)
        }
        // A dungeon-only glyph may have no dedicated button face. Retain its native provider.
        val width = button.width - 4
        val text = DialogTextLayout.naturalWidth(button.label) ?: return button
        val start = DialogDecoration.BUTTON_TEXT_X
        if (text !in 1..(width - start)) return button
        val advance = when (point) {
            0xE524, 0xE18B -> 10
            0xF9066, 0xF9072 -> 11
            else -> 9
        }
        val spacing = DialogTextLayout.spacing
        return button.copy(label = Component.empty()
            .append(spacing.padding(14)).append(bitmap(point)).append(spacing.padding(start - 14 - advance))
            .append(button.label).append(spacing.padding(width - start - text)))
    }

    /** Dialogue actions 24 and 25. Arrows point outwards on a pair of full native buttons. */
    fun page(button: PaperDialogButton, next: Boolean): PaperDialogButton {
        val base = if (next) 0xF9010 else 0xF900C
        val frame = DialogDecoration.ButtonFrame(DialogDecoration.Glyph(base, 16),
            DialogDecoration.Glyph(base + 1, 17), DialogDecoration.Glyph(base + 3, 15))
        val arrow = DialogDecoration.Glyph(if (next) 0xF9064 else 0xF9063, 11)
        return button.copy(label = decoration.iconButtonLabel(button.label, button.width, arrow.codePoint, frame, next)
            ?: decoration.buttonLabel(button.label, button.width, frame, arrow, next))
    }
}
