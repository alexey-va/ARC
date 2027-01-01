package ru.arc.hooks.elitemobs

import net.kyori.adventure.key.Key
import net.kyori.adventure.text.Component
import net.kyori.adventure.text.JoinConfiguration
import net.kyori.adventure.text.format.NamedTextColor
import net.kyori.adventure.text.format.TextDecoration
import ru.arc.paper.menu.DialogTables
import ru.arc.paper.menu.PaperDialogBody
import ru.arc.paper.menu.PaperDialogButton

/** Keep text, values and modes available while the proxy is still delivering the resource pack. */
internal object DungeonDialogStyle {
    fun table(
        rows: List<Pair<Component, Component>>, frame: DialogTables.Frame,
        headers: Pair<Component, Component>? = null,
        columns: DialogTables.Columns = DialogTables.Columns.AUTO,
    ): PaperDialogBody {
        val body = DialogTables.body(rows, headers = headers, frame = frame, width = DungeonAtlas.GRID, columns = columns)
        val plain = Component.join(JoinConfiguration.newlines(), (listOfNotNull(headers) + rows).map { (key, value) ->
            key.append(Component.text("  ·  ")).append(value)
        })
        return body.copy(text = DungeonAtlas.picture(plain, body.text))
    }

    fun framed(text: Component, frame: DialogTables.Frame): PaperDialogBody {
        val body = DialogTables.framedBody(text, frame = frame, width = DungeonAtlas.GRID)
        return body.copy(text = DungeonAtlas.picture(text, body.text))
    }

    // Numeric mode IDs are package-local. Use the same resolved mode as the visible caption.
    fun difficulty(button: PaperDialogButton, mode: DungeonDifficultyInfo): PaperDialogButton =
        DungeonAtlas.action(button, badge(mode) ?: 0xE18B,
            captionOverride = mode.name.takeIf { mode.id.isNotBlank() })

    fun modeHint(mode: DungeonDifficultyInfo): Component {
        val label = Component.text(mode.name, NamedTextColor.WHITE)
        val point = badge(mode) ?: return label
        val font = if (point == 0x10A001) "arc:dialog_field_icons" else "minecraft:default"
        val symbol = Component.text(Character.toString(point), NamedTextColor.WHITE)
            .font(Key.key(font)).decoration(TextDecoration.ITALIC, false)
        // The crown font only contains icons. Keep the space and name outside its style.
        return DungeonAtlas.picture(label, Component.textOfChildren(symbol, Component.space(), label))
    }

    private fun badge(mode: DungeonDifficultyInfo) = when (mode.name) {
        "Лёгкая" -> 0xE5B3
        "Обычная", "Средняя" -> 0xE18B
        "Сложная" -> 0xE50B
        "Мифическая" -> 0xE5B1
        "Легендарная" -> 0x10A001
        "Истребление" -> 0xE5B2
        else -> null
    }
}
