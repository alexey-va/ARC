package ru.arc.gui

import net.kyori.adventure.key.Key
import net.kyori.adventure.text.Component
import net.kyori.adventure.text.ComponentIteratorType
import net.kyori.adventure.text.TextComponent
import net.kyori.adventure.text.format.NamedTextColor
import net.kyori.adventure.text.format.ShadowColor
import net.kyori.adventure.text.format.TextDecoration
import ru.arc.board.guis.withBoardHeading
import ru.arc.paper.menu.DialogDecoration
import ru.arc.paper.menu.DialogDecoration.HeadingStyle
import ru.arc.paper.menu.DialogHeading
import ru.arc.paper.menu.DialogTextLayout
import ru.arc.paper.menu.PaperDialogBody
import ru.arc.paper.menu.PaperDialogButton
import ru.arc.paper.menu.PaperDialogNavigation
import ru.arc.paper.menu.PaperDialogScreen
import ru.arc.ui.ControlIcons

/** Opt-in headings, section icons, selected actions and the history footer. Native paging stays quiet. */
internal class ArcDialogPresentation(font: String) {
    private val useHeadings = font == "arc:dialog_ui"
    val decoration = font.takeIf(String::isNotEmpty)?.let {
        DialogDecoration(Key.key(it), 0xF9F00, 0xF9F10)
    }

    fun isHomeScreen(screen: PaperDialogScreen) = screen.id in homeScreens

    fun screen(screen: PaperDialogScreen, footerIsBack: Boolean): PaperDialogScreen {
        val ordered = paginationIds.fold(screen) { current, (previous, next) ->
            PaperDialogNavigation.bottom(current,
                current.buttons.firstOrNull { it.id.value == previous || it.id.value == "fill_$previous" },
                current.buttons.firstOrNull { it.id.value == next || it.id.value == "fill_$next" })
        }
        val enchantments = ordered.id == "help.enchantments" || ordered.id.startsWith("help.enchantments.")
        val grid = if (enchantments && ordered.columns == 2 && ordered.buttons.size % 2 == 1) {
            val gap = when {
                ordered.id == "help.enchantments" -> 1 // The random book is only sold at the enchanter.
                ordered.buttons.last().id.value == "next" ->
                    ordered.buttons.indexOfFirst { it.id.value == "previous" || it.id.value == "next" }
                else -> ordered.buttons.size
            }
            ordered.buttons.toMutableList().apply { add(gap, DialogVillageFiller.compact(decoration, "fill_end")) }
        } else if (ordered.id in orderGrids &&
            ordered.buttons.any { it.id.value == "contracts" || it.id.value == "command_contracts_inventory" }
        ) {
            val missing = (ordered.columns - ordered.buttons.size % ordered.columns) % ordered.columns
            ordered.buttons + List(missing) { DialogVillageFiller.inCell(decoration, "fill_end_$it", ordered.buttons.last().width) }
        } else ordered.buttons
        if (decoration == null) return if (grid === ordered.buttons) ordered else ordered.copy(buttons = grid)
        val icons = when (val id = ordered.id) {
            "help.root" -> rootIcons
            "help.guide.resource-contracts" -> buyerGuideIcons
            "help.travel.warps" -> placeIcons
            in homeScreens -> homeIcons
            "help.highlights" -> highlightIcons
            "help.help", "help.catalog", "help.commands", "help.now", "help.now.failure",
            "help.category.activities", "help.category.trade" -> directoryIcons
            "help.category.settings", "backpacks.controls.hotkeys" -> settingsIcons
            "backpacks.equipment", "backpacks.settings", "backpacks.placed",
            "backpacks.position", "backpacks.controls" -> backpackIcons
            else -> when {
                id.startsWith("help.settings.") && !id.startsWith("help.settings.ignore") &&
                    !id.startsWith("help.settings.grave") -> settingsIcons
                id == "help.dungeons.guide" || id.startsWith("help.dungeons.guide.") -> dungeonIcons
                else -> emptyMap()
            }
        }
        val compact = icons === directoryIcons || icons === settingsIcons || icons === dungeonIcons
        return ordered.copy(
            title = if (compact && useHeadings) ordered.withBoardHeading(decoration).title else heading(ordered, decoration),
            body = if (ordered.id == "help.highlights") listOf(highlightArt) + ordered.body else ordered.body,
            buttons = grid.map { item ->
                val point = icons[item.id.value] ?: orderIcons[item.id.value]
                    ?: if (icons === settingsIcons) settingChoiceIcon(item.id.value) else null
                when {
                    enchantments -> enchantmentButton(item)
                    point == null -> button(item)
                    icons === settingsIcons && useHeadings && isBinding(item.id.value) -> bindingButton(item, point, decoration)
                    compact -> libraryButton(item, point)
                    ordered.id.startsWith("backpacks.") -> backpackButton(ordered, item, point)
                    icons === homeIcons -> homeButton(ordered, item, point)
                    else -> sectionButton(item, point)
                }
            },
            // Core supplies a missing footer using actual history, so a root cannot acquire a false Back.
            exitButton = ordered.exitButton?.let {
                when {
                    footerIsBack -> decorateButton(it, 24, back = true)
                    compact && it.id.value == "close_menu" -> libraryButton(it, 0xF9064)
                    icons === homeIcons -> sectionButton(it, 0xF9060)
                    else -> it
                }
            },
        )
    }

    // Only authored screen families. Player names, custom phrases and unknown screens keep their native titles.
    private fun heading(screen: PaperDialogScreen, theme: DialogDecoration): Component {
        val style = when (val id = screen.id) {
            "help.category.settings", "help.commands", "help.search", "help.now", "help.now.failure",
            "help.travel", "help.travel.warps", "help.players", "help.homes", "help.homes.players",
            "help.travel.public-homes", "help.home.create", "help.home.rename", "help.home.description" -> HeadingStyle.PLAIN
            "help.travel.rtp", "help.travel.rtp.mode" -> return worldHeading(screen.title, theme)
            "help.root", "help.highlights", "help.help", "help.catalog", "help.guide", "help.rules",
            "help.goals", "help.goal", "lands.home", "lands.guide", "onboarding.quest" -> HeadingStyle.DIAMOND
            else -> when {
                id.startsWith("furniture.forum.") || id.startsWith("help.settings.") || id.startsWith("backpacks.") ||
                    id.startsWith("travel-anchors.") -> HeadingStyle.PLAIN
                id.startsWith("help.category.") || id.startsWith("help.guide.") ||
                    id.startsWith("help.guides.") || id.startsWith("help.role.") || id.startsWith("lands.guide-") -> HeadingStyle.DIAMOND
                else -> return screen.title
            }
        }
        val width = DialogTextLayout.naturalWidth(screen.title) ?: return screen.title
        // 36px mint or 48px diamond arms, 12px gaps/insets and the helper's 8px body allowance.
        // Leave the native warning control and margins room even at a 320px GUI width.
        val extra = if (style == HeadingStyle.DIAMOND) 152 else 128
        if (width !in 1..(280 - extra)) return screen.title
        return theme.headingBody(screen.title, width + extra, style).text
    }

    private fun worldHeading(title: Component, theme: DialogDecoration): Component {
        if (!useHeadings) return title
        // A 240px frame plus 30px on each side centers the text opposite the native warning button.
        for (face in listOf(DialogHeading.H2, DialogHeading.H3)) {
            val label = face.apply(title)
            if ((DialogTextLayout.naturalWidth(label) ?: continue) !in 1..128) continue
            val frame = theme.headingBody(label, 248, HeadingStyle.DIAMOND).text
            return DialogTextLayout.spacing.padding(30).append(frame)
        }
        return title
    }

    private fun enchantmentButton(button: PaperDialogButton): PaperDialogButton {
        val point = when (val id = button.id.value) {
            "equipment", "equip_2" -> 0x10A01B
            "search", "search_submit" -> 0xF9066
            "special" -> 0x10A010
            "acquisition", "sources" -> 0xE510
            "enchanter" -> 0x10A01A
            "purchase_book" -> 0x10A013
            "boxes", "item_enchant_supply", "item_enchant_boss_supply" -> 0x10A01F
            "tinkerer", "recycle", "item_randomizer" -> 0xF9072
            "alchemy" -> 0xE508
            "previous" -> 0xF9063
            "next" -> 0xF9064
            "catalog", "equip_0" -> 0x10A01C
            "equip_1", "equip_3", "equip_16", "item_orb_armor", "item_whitescroll", "item_holywhitescroll" -> 0xE5B3
            "equip_4", "equip_17" -> 0xE5C5
            "equip_5", "item_orb_weapon" -> 0xE18B
            "equip_6" -> 0x1FA93
            "equip_7", "equip_9", "item_stattrak" -> 0xE50B
            "equip_8", "equip_14", "equip_15" -> 0xE5C0
            "equip_10", "equip_11", "item_orb_tool", "item_blocktrak" -> 0xE5C7
            "equip_12" -> 0xE509
            "equip_13", "item_fishtrak" -> 0xE504
            "equip_18" -> 0xE506
            "item_secret", "item_magic", "item_mystery" -> 0xF9068
            "item_soulgem", "item_soultracker" -> 0xE5B2
            "item_slotincreaser" -> 0xF9062
            "item_mobtrak" -> 0xE5B1
            "item_itemnametag", "item_blackscroll", "item_transmog" -> 0x10A018
            else -> when {
                id.startsWith("enchant_") -> 0xE507
                id.startsWith("item_ae_lootbox") -> 0x10A01F
                else -> return button
            }
        }
        val base = when (button.id.value) {
            "equipment" -> 0xF901C
            "search", "search_submit" -> 0xF9018
            "enchanter", "purchase_book" -> 0xF9020
            else -> null
        }
        return libraryButton(button, point, base)
    }

    private fun homeButton(screen: PaperDialogScreen, button: PaperDialogButton, point: Int): PaperDialogButton {
        val base = when (button.id.value) {
            "teleport", "save", "relocate_confirm", "privacy_confirm", "rtp_vanilla", "return_world" -> 0xF9000
            "rtp_mining", "rtp_biomes" -> 0xF9008
            "new_place" -> if (screen.columns == 2) 0xF9008 else 0xF9000
            "create_home" -> if (screen.id == "help.home.create") 0xF9000 else null
            "delete_confirm" -> 0xF9044
            else -> null
        }
        val label = decoration?.iconButtonLabel(button.label, button.width, point, base?.let(::frame))
            ?: return sectionButton(button, point)
        return button.copy(label = label)
    }

    private fun backpackButton(screen: PaperDialogScreen, button: PaperDialogButton, point: Int): PaperDialogButton {
        val base = when (button.id.value) {
            "charms", "held_charms" -> 0xF9020
            "modules", "held_modules" -> 0xF9030
            "equip" -> if (screen.id == "backpacks.placed") 0xF9000 else null
            "open" -> if (screen.id == "backpacks.placed" && screen.buttons.first() === button) 0xF9080 else null
            else -> null
        }
        return libraryButton(button, point, base)
    }

    private fun libraryButton(button: PaperDialogButton, point: Int, base: Int? = null): PaperDialogButton {
        val label = decoration?.iconButtonLabel(button.label, button.width, point, base?.let(::frame)) ?: return button
        return if (label === button.label) button else button.copy(label = label)
    }

    private fun isBinding(id: String) = id == "legacy_shortcut" || id == "legacy_escape" ||
        id.startsWith("hotkey_") || id.startsWith("backpack_hotkey_")

    /** Give translated keycaps their own trailing space, just as in an aligned guide cell. */
    private fun bindingButton(button: PaperDialogButton, point: Int, theme: DialogDecoration): PaperDialogButton {
        val room = button.width - 4 - DialogDecoration.BUTTON_TEXT_X
        val width = DialogTextLayout.naturalWidth(button.label) ?: return libraryButton(button, point)
        if (width !in 1 until room) return libraryButton(button, point)
        val cell = Component.empty().append(button.label).append(DialogTextLayout.spacing.padding(room - width))
        val binding = ControlIcons.body(cell)
        if (binding === cell) return libraryButton(button, point)
        return button.copy(label = theme.buttonLabel(button.width) {
            buttonIcon(point)
            at(DialogDecoration.BUTTON_TEXT_X, binding, room)
        })
    }

    private fun settingChoiceIcon(id: String): Int? = when {
        id.startsWith("scoreboard_section_") || id.startsWith("tablist_section_") -> sectionIcons[id.substringAfter("_section_")]
        id.startsWith("skill_") || id.startsWith("tablist_skill_") -> 0x10A019
        id.startsWith("legacy_portal_style_") -> 0x10A01D
        id.startsWith("hotkey_") || id.startsWith("backpack_hotkey_") -> 0xF9069
        else -> null
    }

    private fun frame(base: Int) = DialogDecoration.ButtonFrame(glyph(base, 16), glyph(base + 1, 17), glyph(base + 3, 15))

    private fun sectionButton(button: PaperDialogButton, point: Int): PaperDialogButton {
        val theme = decoration ?: return button
        theme.iconButtonLabel(button.label, button.width, point)?.let { label ->
            return if (label === button.label) button else button.copy(label = label)
        }
        // A custom frame font may predate the separate button sheet.
        // Use the original scalars and face for these unframed sections.
        val start = DialogDecoration.BUTTON_TEXT_X
        val advance = button.width - 4
        val text = DialogTextLayout.naturalWidth(button.label) ?: return button
        if (button.width !in 64..1024 || text !in 1..(advance - start) ||
            button.label.iterable(ComponentIteratorType.DEPTH_FIRST).any { it is TextComponent && '\n' in it.content() }
        ) return button
        val previous = when (point) {
            0x10A021 -> 0x10A002
            0x10A022 -> 0x10A01C
            else -> point
        }
        val icon = Component.text(Character.toString(previous), NamedTextColor.WHITE)
            .font(if (previous in 0xE500..0xE51F) Key.key("minecraft:default") else fieldFont)
            .decorations(undecorated)
        val measured = DialogTextLayout.naturalWidth(icon) ?: 9
        val spaces = DialogTextLayout.spacing
        return button.copy(label = Component.empty()
            .append(spaces.padding(14)).append(icon).append(spaces.padding(start - 14 - measured))
            .append(button.label).append(spaces.padding(advance - start - text)))
    }

    fun button(button: PaperDialogButton): PaperDialogButton {
        val action = when (button.id.value) {
            "search", "find_player", "search_again", "empty_search" -> 27
            "settings" -> 30
            "graves", "placed_backpack" -> 33
            "role_builder", "role_foreman", "role_moderator", "role_admin", "role_helper", "role_tester" -> 29
            "save" -> 26
            "confirm", "relocate_confirm", "tpa_accept", "duel_accept" -> 21
            "delete", "delete_confirm" -> 38
            else -> return button
        }
        return decorateButton(button, action)
    }

    private fun decorateButton(button: PaperDialogButton, action: Int, back: Boolean = false): PaperDialogButton {
        val decoration = decoration ?: return button
        if (button.width !in 64..1024) return button
        val base = if (back) 0xF9050 else 0xF9000 + (action - 21) * 4
        val icon = glyph(0xF9060 + action - 21, if (action == 29 || action == 33 || action == 38) 10 else 11)
        // Replace known ornamental prefixes only on these explicit static controls.
        val prefix = when {
            back -> "‹ "
            action == 27 -> "✧ "
            action == 30 -> "☷ "
            else -> null
        }
        var label = if (prefix == null) button.label else button.label.replaceText {
            it.match("^" + Regex.escape(prefix)).replacement(Component.empty()).once()
        }
        label = label.replaceText {
            it.match(" ?›$").replacement(Component.empty()).once()
        }
        val frame = frame(base)
        val point = if (button.id.value == "placed_backpack") BACKPACK_ICON else icon.codePoint
        return button.copy(label = decoration.iconButtonLabel(label, button.width, point, frame)
            ?: decoration.buttonLabel(label, button.width, frame, icon))
    }

    // Producer-owned page roles; never classify translated captions or dynamic domain names.
    private val paginationIds = listOf(
        "previous" to "next", "previous_page" to "next_page", "items_previous" to "items_next",
        "previous_regions" to "next_regions", "previous_levels" to "next_levels", "network_previous" to "network_next",
    )

    private fun glyph(point: Int, advance: Int) = DialogDecoration.Glyph(point, advance)

    private companion object {
        const val BACKPACK_ICON = 0x10A01E
        // The Board shortcuts already receive their icon in HelpCenterPresentation.sizeAction.
        val directoryIcons = mapOf(
            "help_features" to 0x10A01C, "help_commands" to 0xF9066, "help_recovery" to 0xE5C6,
            "help_guide" to 0xE5C5, "help_rules" to 0xE5B3, "help_goals" to 0x10A014,
            "help_players" to 0x10A000, "help_requests" to 0x10A006, "help_context" to 0xE500,
            "search_catalog" to 0x10A01C, "search_main" to 0x10A002,
            "highlights" to 0x10A010, "category_start" to 0xE5C5, "category_travel" to 0x10A011,
            "category_protection" to 0x10A003, "category_activities" to 0x10A014, "category_trade" to 0x10A013,
            "category_progress" to 0x10A001, "category_social" to 0x10A006, "category_technology" to 0xE506,
            "category_settings" to 0xF9069,
            "now_homes" to 0x10A002, "now_lands" to 0x10A003, "now_backpack" to BACKPACK_ICON,
            "command_events" to 0xE521, "command_duels" to 0xE50B, "command_giveaways" to 0xF9068,
            "command_dungeons" to 0x10A015, "command_farms" to 0x10A017, "guide_farms" to 0x10A017,
            "command_civs" to 0x10A002, "command_vote" to 0xF9060, "command_parkour" to 0xE5C5,
            "command_resource_contracts" to 0x10A023, "command_contracts_hand" to 0xF9066,
            "command_shops" to 0x10A013, "command_auction" to 0xE51B, "command_loot" to 0xE510,
        )
        val dungeonIcons = mapOf(
            "dungeons_guide_start" to 0xE500, "dungeons_guide_equipment" to 0x10A01B,
            "dungeons_guide_combat" to 0xE18B, "dungeons_guide_dungeons" to 0x10A015,
            "dungeons_guide_rewards" to 0xF9068, "dungeons_guide_guild" to 0x10A019,
            "dungeons_guide_crafting" to 0xE506, "dungeons_guide_quests" to 0x10A018,
            "dungeons_guide_groups" to 0x10A012, "dungeons_guide_commands" to 0xF9069,
            "dungeons_portals" to 0x10A011, "dungeons_menu" to 0x10A015,
        )
        val settingsIcons = mapOf(
            "settings_controls" to 0xF9069, "settings_interface" to 0x10A023, "settings_social" to 0x10A006,
            "settings_world" to 0x10A004, "settings_hotkeys" to 0xF9073, "settings_grave" to 0xF906C,
            "legacy_admin" to 0x10A001, "legacy_shortcut" to 0xF9069, "legacy_escape" to 0xF9063,
            "legacy_shift_sign_edit" to 0x10A018, "legacy_stairs_sit" to 0x10A021,
            "legacy_scoreboard" to 0x10A023, "legacy_tablist" to 0x10A012, "settings_quest_display" to 0x10A018,
            "legacy_item_info" to 0x10A01C, "legacy_staff_hud" to 0x10A022, "legacy_container_preview" to 0x10A01F,
            "setting_particles" to 0x10A010, "legacy_totem" to 0xE5C6, "setting_chat" to 0x10A006,
            "settings_ignore" to 0xE5B3, "legacy_notifications" to 0x10A023, "legacy_tpa" to 0x10A011,
            "settings_join_messages" to 0x10A018, "setting_trails_on" to 0xE5C5, "setting_trails_off" to 0xE5C5,
            "legacy_flight" to 0xE5C5, "legacy_lands" to 0x10A003, "legacy_portal_style" to 0x10A011,
            "legacy_portal_by_other" to 0xE501, "legacy_portal_for_other" to 0x10A012,
            "setting_chat_local" to 0x10A006, "setting_chat_global" to 0x10A004,
            "legacy_escape_close" to 0xF9064, "legacy_escape_back" to 0xF9063,
            "legacy_lands_show" to 0x10A003, "legacy_lands_hide" to 0x10A004,
            "legacy_flight_toggle" to 0xE5C5, "legacy_flight_recharge" to 0xF9062, "flight_auto" to 0xF9072,
            "legacy_flight_exp" to 0x10A019, "legacy_flight_money" to 0x10A013, "legacy_flight_off" to 0xF9072,
            "hotkeys_toggle" to 0xF9069, "assign_main" to 0x10A002, "assign_mount" to 0x10A016,
            "assign_travel" to 0x10A011, "assign_profile" to 0x10A000, "assign_players" to 0x10A012,
            "assign_requests" to 0x10A006, "assign_activities" to 0x10A014, "assign_search" to 0xF9066,
            "assign_guide" to 0x10A01C, "assign_settings" to 0xF9069, "assign_disabled" to 0xF9072,
            "scoreboard_toggle" to 0x10A023, "tablist_toggle" to 0x10A012,
            "scoreboard_skills_choose" to 0x10A019, "tablist_skills_choose" to 0x10A019,
            "skills_auto" to 0xF9068, "tablist_skills_auto" to 0xF9068,
            "legacy_item_info_hologram" to 0x10A010, "legacy_item_info_bossbar" to 0x10A023,
            "legacy_item_info_off" to 0xF9072, "item_info_id_toggle" to 0x10A01C,
            "item_info_hologram_layout" to 0x10A005, "item_info_layout_apply" to 0xF9060, "item_info_layout_reset" to 0xF9072,
            "staff_hud_mode_hologram" to 0x10A010, "staff_hud_mode_bossbar" to 0x10A023,
            "staff_hud_mode_off" to 0xF9072, "staff_hud_placement_top" to 0x10A005, "staff_hud_placement_bottom" to 0x10A005,
            "container_preview_enabled" to 0x10A01F, "container_preview_layout" to 0x10A005,
            "container_preview_appearance" to 0x10A01B, "container_preview_reset_all" to 0xF9072,
            "container_preview_layout_apply" to 0xF9060, "container_preview_layout_reset" to 0xF9072,
            "container_preview_appearance_apply" to 0xF9060, "container_preview_appearance_reset" to 0xF9072,
            "container_preview_show_counts" to 0x10A018, "container_preview_item_transform" to 0xE506,
        )
        val sectionIcons = mapOf(
            "rank" to 0x10A001, "rank_progress" to 0x10A001, "profile" to 0x10A000,
            "balance" to 0x10A013, "location" to 0x10A004, "coordinates" to 0x10A005,
            "quests" to 0x10A018, "rewards" to 0xF9068, "activity" to 0x10A014,
            "profession" to 0x10A017, "skills" to 0x10A019, "online" to 0x10A012,
            "technical" to 0xE506, "footer" to 0x10A012,
        )
        val backpackIcons = mapOf(
            "recipes" to 0x10A01C,
            "charms" to 0x10A010, "held_charms" to 0x10A010,
            "modules" to 0xE506, "held_modules" to 0xE506,
            "appearance" to 0x10A01B, "position" to BACKPACK_ICON, "show_own" to 0x10A000,
            "controls" to 0xF9069, "hotkey" to 0xF9069,
            "open" to BACKPACK_ICON, "placed_settings" to BACKPACK_ICON, "equip" to 0xF9060,
            "unequip" to 0x10A01F, "recover" to 0x10A01F, "upgrade" to 0xF9062,
            "swap" to 0xF9072, "retry" to 0xF9072,
            "backpack_position_back" to BACKPACK_ICON, "backpack_position_front" to 0x10A000,
            "backpack_position_head" to 0x10A01B, "backpack_position_trail" to 0x10A011,
        )
        val fieldFont: Key = Key.key("arc:dialog_field_icons")
        val undecorated = TextDecoration.values().associateWith { TextDecoration.State.FALSE }
        // A 27px illustration with ascent 26 occupies three native 9px rows, drawn on the last baseline.
        val highlightArt = PaperDialogBody(
            Component.text("\n\n" + String(Character.toChars(0x10A020)), NamedTextColor.WHITE)
                .font(fieldFont).decorations(undecorated).shadowColor(ShadowColor.none()),
            width = 140,
        )
        val homeScreens = setOf(
            "help.travel", "help.travel.rtp", "help.travel.rtp.mode", "help.homes", "help.homes.search",
            "help.homes.players", "help.homes.owner", "help.homes.notice",
            "help.home", "help.home.admin", "help.home.create", "help.home.rename", "help.home.description",
            "help.home.delete", "help.home.relocate", "help.home.privacy",
            "help.travel.public-homes", "help.travel.public-home",
        )
        val homeIcons = mapOf(
            "rtp_vanilla" to 0x10A002, "rtp_mining" to 0xE5C7, "rtp_biomes" to 0x10A004,
            "return_world" to 0xF9072, "new_place" to 0xE500,
            "my_homes" to 0x10A002, "public_homes" to 0x10A012, "manage_homes" to 0x10A000,
            "warps" to 0x10A01D, "rtp" to 0x10A004, "spawn" to 0x10A003, "back_command" to 0xF9072,
            "create_home" to 0x10A002, "teleport" to 0x10A011, "relocate" to 0x10A005,
            "visibility" to 0x10A012, "rename" to 0x10A018, "description" to 0x10A006,
            "delete" to 0xF9071, "delete_confirm" to 0xF9071, "privacy_confirm" to 0xF9060,
            "relocate_confirm" to 0xF9060, "save" to 0xF9060, "filter" to 0x10A000,
            "retry" to 0xF9072, "search" to 0xF9066, "clear" to 0xF9072,
            "previous" to 0xF9063, "next" to 0xF9064,
        )
        val placeIcons = mapOf(
            "place_farm" to 0xE509, "place_dungeons" to 0x10A015,
            "place_forge" to 0xE18B, "place_workshop" to 0x10A021,
            "place_restaurant" to 0x10A014, "place_stables" to 0x10A016,
            "place_auction" to 0xE51B, "place_bank" to 0x10A013,
            "place_museum" to 0x10A01C, "place_guild" to 0x10A017,
            "place_casino" to 0x10A001, "place_end" to 0x10A011,
        )
        val orderGrids = setOf("help.root", "help.category.trade", "help.guide.resource-contracts", "help.guide.earning")
        val orderIcons = mapOf(
            "command_contracts_inventory" to BACKPACK_ICON, "result_contracts_inventory" to BACKPACK_ICON,
            "goal_action_contracts_inventory" to BACKPACK_ICON,
        )
        val buyerGuideIcons = mapOf(
            "command_resource_contracts" to 0x10A01C, "command_contracts_hand" to 0xF9066,
            "command_spawn" to homeIcons.getValue("spawn"),
            "guide_auction" to placeIcons.getValue("place_auction"),
            "guide_crops" to 0xE509, "guide_fishing" to 0xE504,
        )
        val rootIcons = mapOf(
            "contracts" to BACKPACK_ICON,
            "now" to 0x10A000, "privat" to 0x10A003, "rank" to 0x10A001,
            "highlights" to 0x10A010, "travel" to 0x10A011, "teams" to 0x10A012,
            "root_trade" to 0x10A013, "root_activities" to 0x10A014, "dungeons" to 0x10A015,
            "jobs" to 0x10A017, "quests" to 0x10A018, "skills" to 0x10A019,
            "cosmetics" to 0x10A01B, "help" to 0x10A01C,
        )
        val highlightIcons = mapOf(
            "guide_anchors" to 0x10A01D, "guide_backpack" to BACKPACK_ICON, "guide_drawers" to 0x10A01F,
            "guide_furniture" to 0x10A021, "command_enchants" to 0x10A01A, "command_mounts" to 0x10A016,
            "command_farms" to 0x10A017, "guide_farms" to 0x10A017,
            "guide_crops" to 0xE509, "guide_fishing" to 0xE504, "guide_pylon" to 0x10A022,
        )
    }
}
