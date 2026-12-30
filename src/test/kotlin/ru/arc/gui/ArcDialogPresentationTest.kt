package ru.arc.gui

import io.kotest.assertions.withClue
import io.kotest.core.spec.style.FreeSpec
import io.kotest.matchers.shouldBe
import net.kyori.adventure.key.Key
import net.kyori.adventure.text.Component
import net.kyori.adventure.text.ComponentIteratorType
import net.kyori.adventure.text.TextComponent
import net.kyori.adventure.text.format.NamedTextColor
import net.kyori.adventure.text.format.ShadowColor
import net.kyori.adventure.text.format.Style
import net.kyori.adventure.text.format.TextDecoration
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer
import ru.arc.helpcenter.HelpCenterCategory
import ru.arc.helpcenter.HelpCenterDungeonsController
import ru.arc.helpcenter.HelpCenterPresentation
import ru.arc.paper.menu.DialogHeading
import ru.arc.paper.menu.DialogTextLayout
import ru.arc.paper.menu.PaperDialogActionId
import ru.arc.paper.menu.PaperDialogBody
import ru.arc.paper.menu.PaperDialogButton
import ru.arc.paper.menu.PaperDialogScreen
import ru.arc.sidebar.SidebarSection
import ru.arc.tablist.TablistSection

class ArcDialogPresentationTest : FreeSpec({
    fun presentation(font: String) = ArcDialogPresentation(font)
    fun button(id: String, width: Int) = PaperDialogButton(
        PaperDialogActionId.of(id), Component.text("Назад"), Component.text("Подсказка"), width,
        onClick = { },
    )
    val iconFont = Key.key("arc:dialog_button_icons")
    fun advance(span: Component): Int {
        if (span.font() != Key.key("arc:dialog_ui")) return requireNotNull(DialogTextLayout.naturalWidth(span))
        return (span as TextComponent).content().codePoints().map { cp ->
            when (cp) {
                in 0xF9F00..0xF9F09 -> 1 shl (cp - 0xF9F00)
                in 0xF9F10..0xF9F19 -> -(1 shl (cp - 0xF9F10))
                in 0xF9000..0xF9053 -> when (cp % 4) {
                    0 -> 16
                    1 -> 17
                    3 -> 15
                    else -> error("Unexpected frame tile: $cp")
                }
                else -> error("Unexpected dialog glyph: $cp")
            }
        }.sum()
    }
    val screen = PaperDialogScreen(title = Component.text("Настройки"),
        buttons = listOf(button("search", 230)), exitButton = button("back", 150), id = "help.settings")

    "empty font is a complete opt-out and decoration preserves domain handlers" {
        presentation("").screen(screen, true) shouldBe screen
        val decorated = presentation("arc:dialog_ui").screen(screen, true)
        decorated.buttons.single().id shouldBe screen.buttons.single().id
        (decorated.buttons.single().onClick === screen.buttons.single().onClick) shouldBe true
        decorated.buttons.single().tooltip shouldBe screen.buttons.single().tooltip
        decorated.buttons.single().closeDialogBeforeAction shouldBe screen.buttons.single().closeDialogBeforeAction
        decorated.exitButton!!.width shouldBe 150
    }

    "custom themes retain original section glyphs and the native handlers" {
        val source = screen.copy(id = "help.highlights",
            buttons = listOf(button("guide_furniture", 166), button("guide_pylon", 166)))
        val actual = presentation("custom:dialog").screen(source, false)
        actual.buttons.zip(listOf(0x10A002, 0x10A01C)).forEachIndexed { index, (shown, point) ->
            val icon = shown.label.children().single { it.font() == Key.key("arc:dialog_field_icons") }
            (icon as TextComponent).content() shouldBe Character.toString(point)
            DialogTextLayout.naturalWidth(shown.label) shouldBe 162
            shown.copy(label = source.buttons[index].label) shouldBe source.buttons[index]
        }
        presentation("").screen(source, false) shouldBe source
    }

    "authored headings frame the native component without changing the externally listed title or content" {
        val theme = presentation("arc:dialog_ui")
        val title = Component.text("Мой ", NamedTextColor.AQUA).append(Component.text("раздел", NamedTextColor.GOLD))
        val original = screen.copy(title = title, externalTitle = Component.text("Открыть"),
            body = listOf(PaperDialogBody(Component.text("Строка игрока"))), buttons = listOf(button("item", 150)))
        for (id in listOf("help.root", "help.guide.earning", "help.category.technology", "lands.home",
            "help.settings.grave", "help.settings.ignore", "backpacks.equipment", "travel-anchors.network")) {
            val source = original.copy(id = id)
            val shown = theme.screen(source, false)
            shown.copy(title = title) shouldBe source
            shown.title.children().contains(title) shouldBe true
            val points = PlainTextComponentSerializer.plainText().serialize(shown.title).codePoints().toArray()
            val diamond = id in listOf("help.root", "help.guide.earning", "help.category.technology", "lands.home")
            points.count { it == '◆'.code } shouldBe if (diamond) 2 else 0
            points.count { it == 0xF9104 } shouldBe if (diamond) 0 else 2
            points.count { it == 0xF9105 } shouldBe if (diamond) 0 else 2
            points.none { it == '\n'.code } shouldBe true
        }
    }

    "world headings fit beside the warning at 320px and keep ordinary external titles" {
        val theme = presentation("arc:dialog_ui")
        for ((id, name) in listOf("help.travel.rtp" to "Куда пойдём?",
            "help.travel.rtp.mode" to "Выживание", "help.travel.rtp.mode" to "Мир добычи")) {
            val title = Component.text(name, NamedTextColor.GOLD)
            val source = PaperDialogScreen(id = id, title = title, buttons = emptyList())
            val shown = theme.screen(source, false)
            shown.externalTitle shouldBe title
            val frame = shown.title.children().single()
            frame.children().contains(DialogHeading.H2.apply(title)) shouldBe true
            frame.children().sumOf(::advance) shouldBe 240
            shown.title.children(emptyList()) shouldBe DialogTextLayout.spacing.padding(30)
            for (font in listOf("", "custom:dialog")) presentation(font).screen(source, false).title shouldBe title
        }
    }

    "title decoration skips unmeasurable, oversized, player-owned and anonymous history titles" {
        val theme = presentation("arc:dialog_ui")
        val source = screen.copy(id = "help.root")
        presentation("").screen(source, true) shouldBe source
        for (title in listOf(Component.translatable("menu.options"), Component.text("W".repeat(32)), Component.empty())) {
            theme.screen(source.copy(title = title), false).title shouldBe title
            theme.screen(source.copy(id = "help.travel.rtp", title = title), false).title shouldBe title
        }
        for (id in listOf("dialog", "help.player", "help.home", "messages.catalog.join", "lands.details", "other")) {
            theme.screen(source.copy(id = id), false).title shouldBe source.title
        }
    }

    "configured Back retains its frame while Close stays native and missing footers stay Core-owned" {
        val theme = presentation("arc:dialog_ui")
        val back = theme.screen(screen, true).exitButton!!
        PlainTextComponentSerializer.plainText().serialize(back.label).codePoints().anyMatch { it == 0xF9050 } shouldBe true
        (back.onClick === screen.exitButton!!.onClick) shouldBe true
        val close = button("close", 200).copy(label = Component.text("Close"), closeDialogBeforeAction = true)
        theme.screen(screen.copy(exitButton = close), false).exitButton shouldBe close
        theme.screen(screen.copy(exitButton = null), true).exitButton shouldBe null
    }

    "every explicit pager family stays native and last on short pages in either font mode" {
        val pairs = listOf("previous" to "next", "previous_page" to "next_page", "items_previous" to "items_next",
            "previous_regions" to "next_regions", "previous_levels" to "next_levels", "network_previous" to "network_next")
        for (font in listOf("", "arc:dialog_ui")) for ((previousId, nextId) in pairs) {
            val previous = button(previousId, 230).copy(label = Component.text("‹ Previous page"))
            val next = button(nextId, 230).copy(label = Component.text("Следующая страница ›"))
            val item = button("item_0", 230).copy(label = Component.text("Дом игрока ›"))
            val source = screen.copy(buttons = listOf(previous, item, next), columns = 2)
            val ordered = presentation(font).screen(source, true)
            ordered.buttons shouldBe listOf(item, previous, next)
            ordered.columns shouldBe 2
            presentation(font).screen(source.copy(buttons = listOf(previous, item)), true).buttons shouldBe listOf(item, previous)
        }
    }

    "only pack primitives use the configured font and supplementary IDs are whole scalars" {
        val label = presentation("example:dialog").screen(screen, true).buttons.single().label
        var custom = 0
        var native = 0
        fun visit(node: Component, inherited: Style) {
            val style = node.style().merge(inherited, Style.Merge.Strategy.IF_ABSENT_ON_TARGET)
            (node as TextComponent).content().codePoints().forEach { point ->
                if (point in 0xF9000..0xF9FFF) {
                    style.font() shouldBe Key.key("example:dialog")
                    custom++
                } else if (point in 0x400..0x4ff) {
                    (style.font() ?: Key.key("minecraft:default")) shouldBe Key.key("minecraft:default")
                    native++
                }
            }
            node.children().forEach { visit(it, style) }
        }
        visit(label, Style.empty())
        (custom > 0) shouldBe true
        native shouldBe 5
    }

    "ordinary categories and dynamic names retain their original vanilla button" {
        val theme = presentation("arc:dialog_ui")
        for ((id, label) in listOf("rank" to "Ранги ›",
            "root_technology" to "Технологии ›", "settings_interface" to "Интерфейс ›",
            "command_builder" to "⚒ Инструменты строителя ›", "home_0" to "⌖ Утёс ›")) {
            val original = button(id, 150).copy(label = Component.text(label))
            val presented = theme.screen(screen.copy(buttons = listOf(original)), true).buttons.single()
            (presented === original) shouldBe true
        }
    }

    "section icons retain the native widget, caption and callbacks with a fixed left inset" {
        val theme = presentation("arc:dialog_ui")
        for ((id, point, caption) in listOf(
            Triple("cosmetics", 0x10A01B, "Косметика"),
            Triple("contracts", 0x10A01E, "Что я могу продать?"),
            Triple("highlights", 0x10A010, "Особенности сервера ›"),
        )) {
            val label = Component.text(caption, NamedTextColor.GOLD)
            val source = button(id, 166).copy(label = label)
            val view = screen.copy(id = "help.root", buttons = listOf(source))
            val shown = theme.screen(view, false).buttons.single()
            shown.copy(label = label) shouldBe source
            val parts = shown.label.children()
            val icon = parts.single { it.font() == iconFont } as TextComponent
            icon.content().codePoints().toArray().single() shouldBe point
            icon.color() shouldBe NamedTextColor.WHITE
            TextDecoration.values().forEach { icon.decoration(it) shouldBe TextDecoration.State.FALSE }
            icon.shadowColor() shouldBe ShadowColor.none()
            parts.takeWhile { it !== icon }.sumOf(::advance) + 2 shouldBe 12
            parts.takeWhile { it != label }.sumOf(::advance) + 2 shouldBe 32
            parts.sumOf(::advance) shouldBe 162
            presentation("").screen(view, false) shouldBe view
        }
    }

    "home rows, service buttons, player names and page controls start at the same pixel" {
        val theme = HelpCenterPresentation("arc:dialog_ui")
        val tag = Component.text("W".repeat(16))
        val name = Component.text("Щ".repeat(16))
        val fallback = Component.text("plain")
        val nick = Component.text("W".repeat(16))
        val rows = listOf(
            button("home_0", 296).copy(label = theme.homeRow(name, tag, 296, fallback)) to name,
            button("player_0", 148).copy(label = theme.homeOwnerRow("W".repeat(16), Component.text("●"), Component.text("12"), 148, fallback)) to nick,
        ) + listOf("teleport" to "Телепортироваться", "create_home" to "Создать дом здесь ›", "filter" to "Только с домами",
            "previous" to "Раньше", "next" to "Дальше").map { (id, value) ->
            val label = Component.text(value)
            button(id, 148).copy(label = label) to label
        }
        val view = screen.copy(id = "help.homes", buttons = rows.map { it.first })
        val shown = presentation("arc:dialog_ui").screen(view, true)
        for ((original, label) in rows) {
            val actual = shown.buttons.single { it.id == original.id }
            val parts = actual.label.children()
            val caption = parts.first { it == label || it.children().firstOrNull() == label }
            parts.takeWhile { it !== caption }.sumOf(::advance) + 2 shouldBe 32
            parts.sumOf(::advance) shouldBe actual.width - 4
            actual.onClick shouldBe original.onClick
        }
    }

    "unpacked homes keep native captions without private font spacing" {
        val theme = HelpCenterPresentation("")
        val fallback = Component.text("База · Личный")
        theme.homeRow(Component.text("База"), Component.text("Личный"), 296, fallback) shouldBe fallback
        theme.homeOwnerRow("Player", Component.text("●"), Component.text("12"), 148, fallback) shouldBe fallback
        val view = screen.copy(id = "help.homes", buttons = listOf(button("create_home", 296), button("next", 296)))
        presentation("").screen(view, true) shouldBe view
    }

    "help grids reserve the same caption inset, including Board actions and conditional settings" {
        val groups = mapOf(
            "help.category.activities" to listOf("command_events", "command_duels", "command_giveaways",
                "command_dungeons", "command_farms", "guide_farms", "command_vote", "command_civs", "command_parkour"),
            "help.category.trade" to listOf("command_blokbank", "command_board", "command_board_deals", "command_contracts_inventory",
                "command_resource_contracts", "command_contracts_hand", "command_shops", "command_auction", "command_loot"),
            "help.help" to listOf("help_features", "help_commands", "help_recovery", "help_guide", "help_rules",
                "help_goals", "help_players", "help_requests", "help_context"),
            "help.catalog" to listOf("highlights") + HelpCenterCategory.entries.map { "category_${it.configId}" },
            "help.now" to listOf("now_homes", "now_lands", "now_backpack"),
            "help.now.failure" to listOf("now_homes", "now_lands"),
            "help.dungeons.guide" to HelpCenterDungeonsController.TOPICS.map { "dungeons_guide_$it" },
            "help.dungeons.guide.start" to listOf("dungeons_portals", "dungeons_menu"),
            "help.category.settings" to listOf("settings_controls", "settings_interface", "settings_world",
                "settings_social", "settings_hotkeys", "settings_grave", "legacy_admin"),
            "help.settings.section.controls" to listOf("legacy_shortcut", "legacy_escape", "legacy_shift_sign_edit", "legacy_stairs_sit"),
            "help.settings.section.world" to listOf("legacy_flight", "legacy_lands", "legacy_portal_style",
                "legacy_portal_by_other", "legacy_portal_for_other", "setting_trails_on", "setting_trails_off"),
            "help.settings.section.interface" to listOf("legacy_tablist", "legacy_scoreboard", "settings_quest_display",
                "legacy_item_info", "legacy_staff_hud", "legacy_container_preview", "setting_particles", "legacy_totem"),
            "help.settings.section.social" to listOf("setting_chat", "settings_ignore", "legacy_notifications", "legacy_tpa", "settings_join_messages"),
            "help.settings.hotkeys" to MenuShortcutGesture.entries.map { "hotkey_${it.id.replace('-', '_')}" } + "hotkeys_toggle",
            "help.settings.hotkeys.sneak-swap" to MenuShortcutAction.entries.filterNot { it == MenuShortcutAction.BACKPACK }.map { "assign_${it.id}" },
            "help.settings.scoreboard" to SidebarSection.entries.map { "scoreboard_section_${it.id.replace('-', '_')}" },
            "help.settings.tablist" to TablistSection.entries.map { "tablist_section_${it.id.replace('-', '_')}" },
        )
        for ((id, actions) in groups) withClue(id) {
            val originals = actions.map { button(it, 230).copy(label = Component.text("Мир и перемещение ›")) }
            for (font in listOf("", "arc:dialog_ui")) {
                val source = HelpCenterPresentation(font).compactScreen(id, screen.title, emptyList(), originals)
                val shown = presentation(font).screen(source, false)
                shown.externalTitle shouldBe screen.title
                if (font.isEmpty()) shown.title shouldBe screen.title else {
                    shown.title.children(emptyList()) shouldBe DialogTextLayout.spacing.padding(30)
                    shown.title.iterable(ComponentIteratorType.DEPTH_FIRST).any { it.font() == DialogHeading.H2.font } shouldBe true
                }
                shown.columns shouldBe 2
                shown.buttons.size shouldBe actions.size + actions.size % 2
                shown.buttons.all { it.width == 143 } shouldBe true
                shown.buttons.zip(originals).forEach { (item, original) -> withClue(item.id.value) {
                    item.copy(label = original.label, width = original.width) shouldBe original
                    if (font.isEmpty()) item.label shouldBe original.label
                    else {
                        item.label.iterable(ComponentIteratorType.DEPTH_FIRST).count { it.font() == iconFont } shouldBe 1
                        item.label.children().takeWhile { it != original.label }.sumOf(::advance) + 2 shouldBe 32
                        item.label.children().sumOf(::advance) shouldBe item.width - 4
                    }
                } }
                if (actions.size % 2 == 1) {
                    val filler = shown.buttons.last()
                    filler.id.value shouldBe "fill_end"
                    filler.tooltip shouldBe Component.empty()
                    if (font.isEmpty()) filler.label shouldBe Component.empty()
                    else PlainTextComponentSerializer.plainText().serialize(filler.label).codePoints()
                        .filter { it == 0xF9091 }.count() shouldBe 1L
                }
            }
        }
    }

    "a long localized setting expands its row without losing its state, icon or action" {
        val caption = Component.text("Предпросмотр контейнера: выключено ›")
        val first = button("legacy_container_preview", 230).copy(label = caption)
        val second = button("legacy_scoreboard", 230)
        for (font in listOf("", "arc:dialog_ui")) {
            val screenWithState = HelpCenterPresentation(font).compactScreen("help.settings.section.interface",
                screen.title, emptyList(), listOf(first, second))
            val view = presentation(font).screen(screenWithState, true)
            view.columns shouldBe 1
            view.buttons.map { it.width } shouldBe listOf(288, 288)
            val actual = view.buttons.first()
            actual.copy(label = caption, width = 230) shouldBe first
            if (font.isEmpty()) actual.label shouldBe caption
            else {
                val icon = actual.label.children().single { it.font() == iconFont } as TextComponent
                icon.content() shouldBe Character.toString(0x10A01F)
                actual.label.children().contains(caption) shouldBe true
            }
        }
    }

    "backpack settings keep one measured pack icon per action and leave unrelated screens alone" {
        val actions = mapOf(
            "charms" to 0x10A010, "held_charms" to 0x10A010, "modules" to 0xE506, "held_modules" to 0xE506,
            "appearance" to 0x10A01B, "position" to 0x10A01E, "show_own" to 0x10A000, "controls" to 0xF9069,
        )
        val source = screen.copy(id = "backpacks.settings", exitButton = null,
            buttons = actions.keys.map { button(it, 196).copy(label = Component.text("Улучшения · в руке ›")) })
        val theme = presentation("arc:dialog_ui")
        val styled = theme.screen(source, false)
        styled.buttons.zip(source.buttons).forEach { (shown, original) ->
            shown.copy(label = original.label) shouldBe original
            val parts = shown.label.children()
            val icon = parts.single { it.font() == iconFont } as TextComponent
            icon.content().codePoints().toArray().single() shouldBe actions.getValue(original.id.value)
            parts.takeWhile { it != original.label }.sumOf(::advance) + 2 shouldBe 32
            parts.sumOf(::advance) shouldBe original.width - 4
        }
        presentation("").screen(source, false) shouldBe source
        for ((id, action) in listOf("backpacks.equipment" to "unequip", "backpacks.placed" to "recover")) {
            val view = source.copy(id = id, buttons = listOf(button(action, 150)))
            val icon = theme.screen(view, false).buttons.single().label.children().single { it.font() == iconFont }
            (icon as TextComponent).content() shouldBe Character.toString(0x10A01F)
        }
        for (id in listOf("backpacks.appearance", "other.settings")) {
            theme.screen(source.copy(id = id), false).buttons shouldBe source.buttons
        }
    }

    "left actions including the longest relocation label preserve frame, hitbox, text and click" {
        val theme = presentation("arc:dialog_ui")
        for ((id, caption, width) in listOf(
            Triple("search", "Поиск", 166), Triple("settings", "Настройки", 166),
            Triple("relocate_confirm", "Перенести точку", 150), Triple("graves", "Мои могилы: 2", 166),
        )) {
            val text = Component.text(caption, NamedTextColor.YELLOW)
            val original = button(id, width).copy(label = text)
            val shown = theme.button(original)
            shown.copy(label = text) shouldBe original
            val parts = shown.label.children()
            val icon = parts.single { it.font() == iconFont }
            icon.shadowColor() shouldBe null
            parts.takeWhile { it !== icon }.sumOf(::advance) + 2 shouldBe 13
            val captionSpan = parts.single { PlainTextComponentSerializer.plainText().serialize(it) == caption }
            captionSpan.font() shouldBe null
            captionSpan.color() shouldBe NamedTextColor.YELLOW
            parts.takeWhile { it !== captionSpan }.sumOf(::advance) + 2 shouldBe 32
            parts.sumOf(::advance) shouldBe width - 4
        }
    }

    "role buttons keep their measured staff icon aligned with public captions" {
        val source = button("role_builder", 166).copy(label = Component.text("Я Билдер"))
        val shown = presentation("arc:dialog_ui").button(source)
        shown.copy(label = source.label) shouldBe source
        val parts = shown.label.children()
        val icon = parts.single { (it as? TextComponent)?.content() == Character.toString(0xF9068) }
        icon.font() shouldBe iconFont
        advance(icon) shouldBe 12
        parts.takeWhile { it !== icon }.sumOf(::advance) + 2 shouldBe 13
        parts.takeWhile { it != source.label }.sumOf(::advance) + 2 shouldBe 32
        parts.sumOf(::advance) shouldBe 162
    }

    "unrecognised routes, narrow buttons and unsupported captions retain the original button" {
        val theme = presentation("arc:dialog_ui")
        val item = button("travel", 166)
        for (original in listOf(
            button("unknown", 166), button("guide_anchors", 166), button("travel", 52),
            item.copy(label = Component.text("W".repeat(23))),
            item.copy(label = Component.translatable("menu.options")),
            item.copy(label = Component.text("First").append(Component.newline()).append(Component.text("Second"))),
        )) {
            val view = screen.copy(id = "help.root", buttons = listOf(original))
            (theme.screen(view, false).buttons.single() === original) shouldBe true
        }
        val other = screen.copy(id = "help.highlights", buttons = listOf(item))
        (theme.screen(other, false).buttons.single() === item) shouldBe true
    }

    "technical controls replace their known ornaments without touching catalog captions" {
        for ((id, caption) in listOf("search" to "✧ Поиск ›", "settings" to "☷ Настройки ›")) {
            val original = button(id, 230).copy(label = Component.text(caption))
            val decorated = presentation("arc:dialog_ui").screen(screen.copy(buttons = listOf(original)), true).buttons.single()
            val points = PlainTextComponentSerializer.plainText().serialize(decorated.label).codePoints().toArray()
            points.count { it in 0xF9060..0xF9073 } shouldBe 1
            points.none { it == '✧'.code || it == '☷'.code || it == '›'.code } shouldBe true
            (decorated.onClick === original.onClick) shouldBe true
        }
    }

    "important commits retain distinct accents while repeated utility controls stay native" {
        for ((id, base) in listOf("save" to 0xF9014, "confirm" to 0xF9000, "delete" to 0xF9044)) {
            val source = button(id, 200).copy(label = Component.text("Действие"))
            val themed = presentation("arc:dialog_ui").button(source)
            PlainTextComponentSerializer.plainText().serialize(themed.label).codePoints().anyMatch { it == base } shouldBe true
            (themed.onClick === source.onClick) shouldBe true
        }
        for (id in listOf("create", "invite", "create_home", "loading_cancel", "previous", "next", "layout_reset")) {
            val source = button(id, 200)
            presentation("arc:dialog_ui").button(source) shouldBe source
        }
    }
})
