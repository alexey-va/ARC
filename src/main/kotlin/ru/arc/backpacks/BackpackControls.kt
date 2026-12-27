package ru.arc.backpacks

import net.kyori.adventure.text.Component
import net.kyori.adventure.text.JoinConfiguration
import net.kyori.adventure.text.format.TextColor
import org.bukkit.entity.Player
import ru.arc.gui.ArcMenus
import ru.arc.gui.MenuShortcutAction
import ru.arc.gui.MenuShortcutGesture
import ru.arc.helpcenter.HelpCenterModule
import ru.arc.hooks.HookRegistry
import ru.arc.paper.menu.DialogTables
import ru.arc.paper.menu.DialogTextLayout
import ru.arc.paper.menu.PaperDialogBody

internal object BackpackControls {
    fun body(player: Player, detailed: Boolean = false): PaperDialogBody {
        val enabled = HelpCenterModule.personalHotkeysEnabled && MenuShortcutGesture.enabled(
            HookRegistry.luckPermsHook?.getCachedMeta(player.uniqueId, MenuShortcutGesture.ENABLED_META_KEY),
        )
        val shortcuts = if (enabled) MenuShortcutGesture.entries.filter { it.selected(player) == MenuShortcutAction.BACKPACK }
            else emptyList()
        return panel(shortcuts, detailed, ArcMenus.dialogDecoration != null)
    }

    fun panel(shortcuts: List<MenuShortcutGesture>, detailed: Boolean, decorated: Boolean): PaperDialogBody {
        val lines = mutableListOf<Component>()
        fun heading(title: String) {
            if (detailed && lines.isNotEmpty()) lines += Component.empty()
            lines += Component.text(title, TextColor.color(0xf4bd6a))
        }
        val actionOffset = 162
        fun row(keys: String, action: String) {
            val label = Component.text(keys, TextColor.color(0x85dfc4))
            val width = if (decorated) DialogTextLayout.naturalWidth(label) else null
            val space = if (width == null) Component.space() else DialogTextLayout.spacing.padding((actionOffset - width).coerceAtLeast(4))
            lines += label.append(space).append(Component.text("—  $action", TextColor.color(0xe8dfd2)))
        }
        if (detailed) {
            heading("Рюкзак в руке")
            row("ПКМ в воздухе", "меню рюкзака")
            row("Shift + ПКМ в воздухе", "открыть содержимое")
            row("Shift + ПКМ по верху блока", "поставить на землю")
            heading("Рюкзак на земле")
            row("ПКМ по рюкзаку", "открыть содержимое")
            row("ЛКМ по рюкзаку", "настройки")
            row("Shift + ПКМ по рюкзаку", "забрать в инвентарь")
            heading("Надетый рюкзак · пустая рука")
            row("Shift + ЛКМ в воздухе", "открыть содержимое")
            row("Shift + ПКМ по верху блока", "поставить на землю")
        } else {
            row("Shift + ЛКМ в воздухе", "открыть надетый пустой рукой")
            row("Shift + ПКМ по верху блока", "поставить из руки или со спины")
            row("Shift + ПКМ по рюкзаку", "забрать в инвентарь")
        }
        if (shortcuts.isNotEmpty()) {
            if (detailed) heading("Ваши сочетания")
            for (gesture in if (detailed) shortcuts else shortcuts.take(1)) {
                val keys = when (gesture) {
                    MenuShortcutGesture.SNEAK_SWAP -> "Shift + F"
                    MenuShortcutGesture.JUMP_SWAP -> "Прыжок + F"
                    MenuShortcutGesture.SPRINT_SWAP -> "Бег + F"
                    else -> "Shift + ${checkNotNull(gesture.slot) + 1}"
                }
                row(keys, "открыть надетый рюкзак")
            }
        }
        val text = Component.join(JoinConfiguration.newlines(), lines)
        return if (!decorated) PaperDialogBody(text, 396) else
            DialogTables.filledBody(listOf(listOf(text)), null, 396, listOf(1), DialogTables.PanelSkin.NAVY)
    }
}
