package ru.arc.backpacks

import net.kyori.adventure.text.Component
import net.kyori.adventure.text.JoinConfiguration
import net.kyori.adventure.text.format.TextColor
import net.kyori.adventure.text.format.TextDecoration
import org.bukkit.entity.Player
import ru.arc.gui.ArcMenus
import ru.arc.helpcenter.HelpCenterModule
import ru.arc.paper.menu.DialogDecoration
import ru.arc.paper.menu.DialogTables
import ru.arc.paper.menu.PaperDialogActionId
import ru.arc.paper.menu.PaperDialogBody
import ru.arc.paper.menu.PaperDialogButton
import ru.arc.paper.menu.PaperDialogNavigation
import ru.arc.paper.menu.PaperDialogScreen
import java.util.UUID

internal class BackpackScreens(
    private val runtime: BackpacksRuntime,
    private val openHotkeys: (Player, () -> Unit) -> Boolean = HelpCenterModule::openBackpackHotkeys,
    private val show: (Player, PaperDialogScreen, () -> Unit, () -> Unit) -> Unit = { player, screen, reopen, dismiss ->
        ArcMenus.openDialog(player, screen, reopen = reopen, onDismiss = dismiss)
    },
) {
    private class PositionSave(var onResult: ((Boolean) -> Unit)? = null)
    private val positionSaves = mutableMapOf<UUID, PositionSave>()

    fun syncing(player: Player) {
        positionSaves[player.uniqueId]?.onResult = null
        show(player, PaperDialogScreen(
            id = "backpacks.equipment", title = text("Рюкзак", GOLD),
            body = listOf(prose("Рюкзак ещё синхронизируется. Повторите через несколько секунд.")),
            buttons = listOf(button("retry", "Повторить") { reopenEquipment(player) }, settingsButton(player, null)), columns = 2,
        ), { runtime.openManagement(player) }, {})
    }

    fun open(player: Player, state: BackpackSlots) {
        positionSaves[player.uniqueId]?.onResult = null
        val worn = runtime.wornKind(state)
        val held = runtime.heldKind(player)
        val next = worn?.tier?.next()
        val placed = state.ground != null && runtime.groundPlaced(player)
        val body = buildList {
            when {
                worn != null -> {
                    add(card(worn.design.label, buildList {
                        add(fact("Положение", BackpackPosition.forPlayer(player).label, DialogDecoration.FieldIcon.PLAYER))
                        add(fact("Уровень ${worn.tier.label}", "${worn.tier.size} ячеек", DialogDecoration.FieldIcon.RANK))
                        if (next != null) add(fact(
                            "Улучшение до ${next.size} ячеек", "Кожа ×${next.leather}  ·  Железные слитки ×${next.iron}",
                        ))
                    }))
                }
                state.worn != null -> add(prose("Слот рюкзака занят. Снимите предмет, чтобы проверить его."))
                held != null -> {
                    add(card(held.design.label, listOf(
                        fact("В руке", "Уровень ${held.tier.label}  ·  ${held.tier.size} ячеек", DialogDecoration.FieldIcon.PLAYER),
                    )))
                }
                state.ground == null -> {
                    add(card("Рецепт рюкзака", listOf(
                        fact("В центре", "Сундук"), fact("Над сундуком", "Нить"), fact("Остальные семь ячеек", "Кожа"),
                    )))
                    add(prose("Слот рюкзака свободен. Возьмите готовый рюкзак в руку, чтобы надеть."))
                }
            }
            if (state.ground != null) add(prose(if (placed) "Рюкзак стоит на земле."
                else "Поставленный ранее рюкзак сохранён. Его можно вернуть в инвентарь."))
        }
        val buttons = buildList {
            if (worn != null) add(button("open", "Открыть рюкзак ›", close = true) { runtime.openEquipped(player) })
            if (state.worn != null) add(button("unequip", "Снять в инвентарь") {
                runtime.take(player, ground = false)
                runtime.openManagement(player)
            })
            if (state.worn == null && held != null) add(button("equip", "Надеть", color = GREEN) { runtime.equip(player) })
            if (worn != null && next != null) add(button("upgrade", "Улучшить до ${next.size} ячеек",
                "Будут израсходованы кожа ×${next.leather} и железные слитки ×${next.iron}.", color = VIOLET) {
                runtime.upgrade(player, worn.tier)
            })
            if (placed) add(button("placed_settings", "Настройки рюкзака на земле ›") {
                if (!runtime.openCurrentPlacedSettings(player)) reopenEquipment(player)
            }) else if (state.ground != null) add(button("recover", "Вернуть в инвентарь") {
                runtime.take(player, ground = true)
                runtime.openManagement(player)
            })
            val appearance = when {
                worn != null -> appearanceButton(player, worn.design) { runtime.changeDesign(player, it) }
                state.worn == null && held != null -> {
                    val slot = player.inventory.heldItemSlot
                    val expected = player.inventory.itemInMainHand.clone()
                    appearanceButton(player, held.design) { runtime.changeHeldDesign(player, slot, expected, it) }
                }
                else -> null
            }
            add(settingsButton(player, appearance))
        }
        show(player, PaperDialogScreen(
            id = "backpacks.equipment", title = text("Рюкзак", GOLD), body = body, buttons = buttons, columns = 2,
        ), { runtime.openManagement(player) }, {})
    }

    fun placed(player: Player, kind: BackpackKind, anchor: BackpackDisplays.Placed, canWear: Boolean) {
        positionSaves[player.uniqueId]?.onResult = null
        val details = card(kind.design.label, listOf(
            fact("Уровень ${kind.tier.label}", "${kind.tier.size} ячеек", DialogDecoration.FieldIcon.RANK),
        ))
        val reopen = { if (!runtime.openPlacedSettings(player, anchor)) reopenEquipment(player) }
        val columns = if (canWear) 3 else 2
        val width = if (canWear) 150 else 196
        val actions = buildList {
            if (canWear) add(button("equip", "Надеть", close = true) {
                runtime.reclaimPlaced(player, anchor, wear = true)
            }.placedStyle(width, GREEN, EQUIP_FRAME, EQUIP_ICON))
            val open = button("open", "Открыть рюкзак ›", close = true) { runtime.openPlacedContents(player, anchor) }
            add(if (canWear) open.placedStyle(width, WHITE) else open.placedStyle(width, 0x85dfc4, OPEN_FRAME))
            add(button("recover", "Забрать в инвентарь", "Рюкзак займёт одну свободную ячейку.", close = true) {
                runtime.reclaimPlaced(player, anchor, wear = false)
            }.placedStyle(width, GOLD))
            appearanceButton(player, kind.design) { runtime.changePlacedDesign(player, anchor, it) }
                ?.let { add(it.placedStyle(width, VIOLET, SETTINGS_FRAME)) }
            add(positionButton(player).placedStyle(width, 0x92bed8, SETTINGS_FRAME))
            add(controlsButton(player, reopen).placedStyle(width, WHITE, SETTINGS_FRAME, SETTINGS_ICON))
        }
        show(player, PaperDialogScreen(
            id = "backpacks.placed", title = text("Рюкзак на земле", GOLD), body = listOf(details),
            buttons = actions, columns = columns,
        ), reopen, {})
    }

    private fun PaperDialogButton.placedStyle(
        width: Int, color: Int, frame: DialogDecoration.ButtonFrame? = null, icon: DialogDecoration.Glyph? = null,
    ): PaperDialogButton {
        val caption = label.color(TextColor.color(color))
        val decorated = frame?.let { ArcMenus.dialogDecoration?.buttonLabel(caption, width, it, icon) }
        return copy(label = decorated ?: caption, width = width)
    }

    private fun reopenEquipment(player: Player) {
        if (!runtime.openManagement(player)) ArcMenus.closeDialog(player)
    }

    private fun settingsButton(player: Player, appearance: PaperDialogButton?) =
        button("settings", "Настройки ›") { openSettings(player, appearance) }

    private fun openSettings(player: Player, appearance: PaperDialogButton?) {
        val reopen = { openSettings(player, appearance) }
        val actions = buildList {
            if (appearance != null) add(appearance)
            add(positionButton(player))
            add(controlsButton(player, reopen))
        }
        show(player, PaperDialogScreen(
            id = "backpacks.settings", title = text("Настройки рюкзака", GOLD), buttons = actions,
            columns = 2, exitButton = back { reopenEquipment(player) },
        ), reopen, {})
    }

    private fun controlsButton(player: Player, parent: () -> Unit) =
        button("controls", "Управление ›") { openControls(player, parent) }

    private fun openControls(player: Player, parent: () -> Unit, unavailable: Boolean = false) {
        val reopen = { openControls(player, parent) }
        val hints = Component.join(JoinConfiguration.newlines(), listOf(
            text("С рюкзаком в руке", GOLD),
            backpackGesture("ПКМ в воздухе", "— снаряжение"),
            backpackGesture("Shift + ПКМ в воздухе", "— открыть вещи"),
            Component.empty(),
            text("На земле", GOLD),
            backpackGesture("Shift + ПКМ по верху блока", "— поставить рюкзак из руки"),
            text("С пустой рукой ставится надетый рюкзак."),
            backpackGesture("ПКМ по рюкзаку", "— открыть вещи, в том числе в присяде"),
            backpackGesture("ЛКМ по рюкзаку", "— настройки"),
        ))
        val body = buildList {
            add(if (ArcMenus.dialogDecoration == null) PaperDialogBody(hints, WIDTH)
                else DialogTables.filledBody(listOf(listOf(hints)), null, WIDTH, listOf(1), DialogTables.PanelSkin.COCOA))
            if (unavailable) add(PaperDialogBody(text("Выбор сочетания сейчас недоступен.", RED), WIDTH))
        }
        show(player, PaperDialogScreen(
            id = "backpacks.controls", title = text("Управление рюкзаком", GOLD), body = body,
            buttons = listOf(button("hotkey", "Сочетание для надетого рюкзака ›", color = VIOLET) {
                if (!openHotkeys(player, reopen)) openControls(player, parent, unavailable = true)
            }), columns = 1, exitButton = back(parent),
        ), reopen, {})
    }

    private fun appearanceButton(player: Player, current: BackpackDesign, change: (BackpackDesign) -> Unit): PaperDialogButton? {
        if (runtime.availableDesigns().none { it != current }) return null
        return button("appearance", "Внешний вид ›", color = VIOLET) { openDesigns(player, current, change) }
    }

    private fun openDesigns(
        player: Player, current: BackpackDesign, change: (BackpackDesign) -> Unit, requestedPage: Int? = null,
    ) {
        val designs = runtime.availableDesigns()
        // Keep small installations on one page and skip collections missing from the current pack.
        val groups = if (designs.size <= DESIGNS_PER_PAGE) listOf(designs) else
            designs.groupBy { it.collection }.toSortedMap().values.flatMap { it.chunked(DESIGNS_PER_PAGE) }
        val pages = groups.size
        val page = (requestedPage ?: groups.indexOfFirst { current in it }).coerceIn(groups.indices)
        fun caption(index: Int) = groups[index].first().collection.title
        fun open(index: Int) = openDesigns(player, current, change, index)

        val status = text("Сейчас — ").append(text("«${current.label}»", GOLD))
        val summary = (if (pages > 1) status.append(text("  ·  Страница ${page + 1} из $pages")) else status)
            .appendNewline().append(if (designs.any { it != current }) text("Вид изменится сразу. Вещи и вместимость сохранятся.")
                else text("Другие модели сейчас недоступны."))
        val panel = if (ArcMenus.dialogDecoration == null) PaperDialogBody(summary, WIDTH)
            else DialogTables.filledBody(listOf(listOf(summary)), null, 340, listOf(1), DialogTables.PanelSkin.COCOA)
        val screen = PaperDialogScreen(
            id = "backpacks.appearance",
            title = text(if (pages == 1) "Внешний вид рюкзака" else "Внешний вид · ${caption(page)}", WHITE),
            body = listOf(panel), columns = 2, exitButton = back(),
            buttons = groups[page].map { design ->
                choice("design_${design.id}", design.label, design == current) {
                    if (design == current) open(page) else change(design)
                }
            },
        )
        val previous = if (page > 0) PaperDialogNavigation.previous(
            button("previous", caption(page - 1)) { open(page - 1) }, text(caption(page - 1)),
        ) else null
        val next = if (page + 1 < pages) PaperDialogNavigation.next(
            button("next", caption(page + 1)) { open(page + 1) }, text(caption(page + 1)),
        ) else null
        show(player, PaperDialogNavigation.bottom(screen, previous, next), { open(page) }, {})
    }

    private fun positionButton(player: Player) =
        button("position", "Положение рюкзака ›", "Выберите, как носить рюкзак.") { openPosition(player) }

    private fun openPosition(player: Player, failed: Boolean = false) {
        val pending = positionSaves[player.uniqueId]
        val current = BackpackPosition.forPlayer(player)
        val onResult: (Boolean) -> Unit = { accepted -> if (player.isOnline) openPosition(player, failed = !accepted) }
        if (pending != null) pending.onResult = onResult
        val body = buildList {
            add(card(null, listOf(fact("Сейчас", current.label, DialogDecoration.FieldIcon.PLAYER))))
            when {
                pending != null -> add(prose("Сохраняем положение рюкзака…"))
                failed -> add(PaperDialogBody(text("Не удалось сохранить положение. Выберите его ещё раз.", RED), WIDTH))
                else -> add(prose("На верёвке рюкзак тянется за вами.\nВыбор сохраняется между серверами."))
            }
        }
        show(player, PaperDialogScreen(
            id = "backpacks.position", title = text("Положение рюкзака", GOLD), body = body,
            buttons = if (pending != null) emptyList() else BackpackPosition.entries.map { position ->
                choice("backpack_position_${position.id}", position.label, position == current) {
                    if (position == current) openPosition(player) else savePosition(player, position)
                }
            }, columns = 2, exitButton = back(),
        ), { openPosition(player) }, {
            if (pending != null && pending.onResult === onResult) pending.onResult = null
        })
    }

    private fun savePosition(player: Player, position: BackpackPosition) {
        val id = player.uniqueId
        if (id in positionSaves) return openPosition(player)
        positionSaves[id] = PositionSave()
        openPosition(player)
        runtime.setPosition(player, position) { saved -> positionSaves.remove(id)?.onResult?.invoke(saved) }
    }

    private fun card(title: String?, facts: List<Pair<Component, Component>>): PaperDialogBody {
        val heading = title?.let { text(it, GOLD) }
        if (ArcMenus.dialogDecoration == null) {
            val lines = listOfNotNull(heading) + facts.map { (label, value) -> label.append(text("  ")).append(value) }
            return PaperDialogBody(Component.join(JoinConfiguration.newlines(), lines), WIDTH)
        }
        val spec = DialogTables.PanelSpec(DialogTables.PanelSkin.COCOA, WIDTH, 1, true)
        return if (heading == null) DialogTables.factsBody(facts, DialogTables.FactsLayout.CAPSULES, spec)
            else DialogTables.groupedFactsBody(listOf(DialogTables.FactsGroup(heading, facts)), spec)
    }

    private fun fact(label: String, value: String, icon: DialogDecoration.FieldIcon? = null): Pair<Component, Component> {
        val name = text(label)
        val field = if (icon != null && ArcMenus.dialogDecoration != null) DialogDecoration.fieldLabel(icon, name) else name
        return field to text(value, WHITE)
    }

    private fun back(action: () -> Unit = {}) = button("back", "‹ Назад", "Вернуться к рюкзаку.", action = action)
    private fun prose(value: String) = PaperDialogBody(text(value), WIDTH)
    private fun choice(id: String, label: String, selected: Boolean, action: () -> Unit) =
        button(id, if (selected) "✔ $label" else label, color = if (selected) GREEN else WHITE, action = action)

    private fun button(id: String, label: String, tooltip: String = "", color: Int = WHITE, close: Boolean = false, action: () -> Unit) =
        PaperDialogButton(PaperDialogActionId.of(id), text(label, color), text(tooltip), width = 196,
            closeDialogBeforeAction = close, onClick = { action() })

    private fun text(value: String, color: Int = PROSE): Component =
        Component.text(value, TextColor.color(color)).decoration(TextDecoration.ITALIC, false)

    private companion object {
        const val DESIGNS_PER_PAGE = 8

        // arc:dialog_ui confirmation, double-corner and Settings frames from the Dialogue library.
        val EQUIP_FRAME = frame(0xF9000)
        val EQUIP_ICON = DialogDecoration.Glyph(0xF9060, 11)
        val OPEN_FRAME = frame(0xF9080)
        val SETTINGS_FRAME = frame(0xF9024)
        val SETTINGS_ICON = DialogDecoration.Glyph(0xF9069, 11)
        fun frame(base: Int) = DialogDecoration.ButtonFrame(
            DialogDecoration.Glyph(base, 16), DialogDecoration.Glyph(base + 1, 17), DialogDecoration.Glyph(base + 3, 15),
        )

        const val WIDTH = 396
        const val WHITE = 0xffffff
        const val PROSE = 0xe8dfd2
        const val GOLD = 0xf4bd6a
        const val VIOLET = 0xc4a7e7
        const val GREEN = 0x9bd48d
        const val RED = 0xff6b61
    }
}
