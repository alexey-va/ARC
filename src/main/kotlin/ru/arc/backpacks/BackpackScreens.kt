package ru.arc.backpacks

import net.kyori.adventure.text.Component
import net.kyori.adventure.text.JoinConfiguration
import net.kyori.adventure.text.format.TextColor
import net.kyori.adventure.text.format.TextDecoration
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer
import org.bukkit.entity.Player
import ru.arc.cosmetics.WardrobePreferences
import ru.arc.cosmetics.WardrobeVisibility
import ru.arc.gui.ArcMenus
import ru.arc.helpcenter.HelpCenterModule
import ru.arc.paper.menu.DialogDecoration
import ru.arc.paper.menu.DialogTables
import ru.arc.paper.menu.PaperDialogActionId
import ru.arc.paper.menu.PaperDialogBody
import ru.arc.paper.menu.PaperDialogButton
import ru.arc.paper.menu.PaperDialogScreen
import ru.arc.util.WorldNames
import java.util.UUID

internal class BackpackScreens(
    private val runtime: BackpacksRuntime,
    private val openHotkeys: (Player, () -> Unit) -> Boolean = HelpCenterModule::openBackpackHotkeys,
    private val serverName: String? = null,
    private val worldNames: Map<String, String> = emptyMap(),
    private val show: (Player, PaperDialogScreen, () -> Unit, () -> Unit) -> Unit = { player, screen, reopen, dismiss ->
        ArcMenus.openDialog(player, screen, reopen = reopen, onDismiss = dismiss)
    },
) {
    private class SettingSave(var onResult: ((Boolean) -> Unit)? = null)
    private val positionSaves = mutableMapOf<UUID, SettingSave>()
    private val visibilitySaves = mutableMapOf<UUID, SettingSave>()

    private fun leaveSettings(player: Player) {
        positionSaves[player.uniqueId]?.onResult = null
        visibilitySaves[player.uniqueId]?.onResult = null
    }

    fun syncing(player: Player) {
        leaveSettings(player)
        show(player, PaperDialogScreen(
            id = "backpacks.equipment", title = text("Рюкзак", GOLD),
            body = listOf(prose("Рюкзак ещё синхронизируется. Повторите через несколько секунд.")),
            buttons = listOf(button("retry", "Повторить") { reopenEquipment(player) }, settingsButton(player, null)), columns = 2,
        ), { runtime.openManagement(player) }, {})
    }

    fun open(player: Player, state: BackpackSlots) {
        leaveSettings(player)
        val worn = runtime.wornKind(state)
        val held = runtime.heldKind(player)
        val next = worn?.tier?.next()
        val placed = state.ground != null && runtime.groundPlaced(player)
        val placement = BackpackPlacement.read(state.ground)
        val body = buildList {
            when {
                worn != null -> {
                    add(card(worn.design.label, buildList {
                        add(fact("Положение", BackpackPosition.forPlayer(player).label, DialogDecoration.FieldIcon.PLAYER))
                        add(fact("Уровень ${worn.tier.label}", worn.tier.capacity, DialogDecoration.FieldIcon.RANK))
                        if (next != null) add(fact(
                            "Улучшение ${next.upgradeTarget}", "Кожа ×${next.leather}  ·  Железные слитки ×${next.iron}",
                        ))
                    }))
                }
                state.worn != null -> add(prose("Слот рюкзака занят. Снимите предмет, чтобы проверить его."))
                held != null -> {
                    add(card(held.design.label, listOf(
                        fact("В руке", "Уровень ${held.tier.label}  ·  ${held.tier.capacity}", DialogDecoration.FieldIcon.PLAYER),
                    )))
                }
                state.ground == null -> {
                    add(card("Рецепт рюкзака", listOf(
                        fact("В центре", "Сундук"), fact("Над сундуком", "Нить"), fact("Остальные семь ячеек", "Кожа"),
                    )))
                    add(prose("Слот рюкзака свободен. Возьмите готовый рюкзак в руку, чтобы надеть."))
                }
            }
            if (placement != null) add(card(if (placed) "Рюкзак на земле" else "Место рюкзака", locationFacts(player, placement)))
            else if (state.ground != null) add(prose(if (placed) "Рюкзак стоит на земле."
                else "Поставленный ранее рюкзак сохранён. Его можно вернуть в инвентарь."))
            add(BackpackControls.body(player))
        }
        val buttons = buildList {
            if (worn != null) add(button("open", "Открыть рюкзак ›", close = true) { runtime.openEquipped(player) })
            if (state.worn != null) add(button("unequip", "Снять в инвентарь") {
                runtime.take(player, ground = false)
                runtime.openManagement(player)
            })
            if (state.worn == null && held != null) add(button("equip", "Надеть", color = GREEN) { runtime.equip(player) })
            if (worn != null && next != null) add(button("upgrade", "Улучшить ${next.upgradeTarget}",
                "Будут израсходованы кожа ×${next.leather} и железные слитки ×${next.iron}.", color = VIOLET) {
                runtime.upgrade(player, worn.tier)
            })
            if (placed) {
                if (placement == null || runtime.groundInReach(player)) add(button("placed_settings", "Настройки рюкзака на земле ›") {
                    if (!runtime.openCurrentPlacedSettings(player)) reopenEquipment(player)
                })
            } else if (state.ground != null) add(button("recover", "Вернуть в инвентарь") {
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

    private fun locationFacts(player: Player, point: BackpackPlacement): List<Pair<Component, Component>> {
        val world = if (WorldNames.configured(point.worldName, worldNames) == null) point.worldName else
            PlainTextComponentSerializer.plainText().serialize(WorldNames.display(point.worldName, worldNames))
        val distance = point.distance(serverName, player.location)?.let { "  ·  $it м" }.orEmpty()
        return listOf(
            fact("Мир и сервер", "$world  ·  ${point.server}", DialogDecoration.FieldIcon.WORLD),
            fact("Координаты", "${point.x}, ${point.y}, ${point.z}$distance", DialogDecoration.FieldIcon.COORDINATES),
        )
    }

    fun placed(
        player: Player, kind: BackpackKind, anchor: BackpackDisplays.Placed, canWear: Boolean,
        placement: BackpackPlacement? = null,
    ) {
        leaveSettings(player)
        val details = card(kind.design.label, buildList {
            add(fact("Уровень ${kind.tier.label}", kind.tier.capacity, DialogDecoration.FieldIcon.RANK))
            if (placement != null) addAll(locationFacts(player, placement))
        })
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
        val theme = ArcMenus.dialogDecoration
        val decorated = if (frame == null || theme == null) null else
            icon?.let { theme.iconButtonLabel(caption, width, it.codePoint, frame) }
                ?: theme.buttonLabel(caption, width, frame, icon)
        return copy(label = decorated ?: caption, width = width)
    }

    private fun reopenEquipment(player: Player) {
        if (!runtime.openManagement(player)) ArcMenus.closeDialog(player)
    }

    private fun settingsButton(player: Player, appearance: PaperDialogButton?) =
        button("settings", "Настройки ›") { openSettings(player, appearance) }

    private fun openSettings(player: Player, appearance: PaperDialogButton?, failed: Boolean = false) {
        val reopen = { openSettings(player, appearance) }
        val pending = visibilitySaves[player.uniqueId]
        val onResult: (Boolean) -> Unit = { saved -> if (player.isOnline) openSettings(player, appearance, failed = !saved) }
        pending?.onResult = onResult
        val body = buildList {
            add(BackpackControls.body(player))
            if (pending != null) add(prose("Сохраняем видимость рюкзака…"))
            else if (failed) add(PaperDialogBody(text("Не удалось изменить видимость. Попробуйте ещё раз.", RED), WIDTH))
        }
        val actions = buildList {
            if (pending != null) return@buildList
            if (appearance != null) add(appearance)
            add(positionButton(player))
            val expected = WardrobeVisibility.preferences(player)
            val hidden = expected.hideOwnBackpack
            add(button("show_own", if (hidden) "○ Видеть свой рюкзак" else "✔ Видеть свой рюкзак",
                (if (hidden) "Показать" else "Скрыть") + " надетый рюкзак для себя.\nДля других игроков ничего не изменится.",
                color = if (hidden) WHITE else GREEN) {
                toggleVisibility(player, appearance, expected)
            })
            add(controlsButton(player, reopen))
        }
        show(player, PaperDialogScreen(
            id = "backpacks.settings", title = text("Настройки рюкзака", GOLD), body = body,
            buttons = actions,
            columns = 2, exitButton = back { reopenEquipment(player) },
        ), reopen, {
            if (pending != null && pending.onResult === onResult) pending.onResult = null
        })
    }

    private fun toggleVisibility(player: Player, appearance: PaperDialogButton?, expected: WardrobePreferences) {
        val id = player.uniqueId
        if (id in visibilitySaves || WardrobeVisibility.preferences(player) != expected) return openSettings(player, appearance)
        visibilitySaves[id] = SettingSave()
        openSettings(player, appearance)
        val next = expected.copy(hideOwnBackpack = !expected.hideOwnBackpack)
        WardrobeVisibility.change(player, expected, next).whenComplete { saved, failure ->
            visibilitySaves.remove(id)?.onResult?.invoke(failure == null && saved == true)
        }
    }

    private fun controlsButton(player: Player, parent: () -> Unit) =
        button("controls", "Управление ›") { openControls(player, parent) }

    private fun openControls(player: Player, parent: () -> Unit, unavailable: Boolean = false) {
        val reopen = { openControls(player, parent) }
        val body = buildList {
            add(BackpackControls.body(player, detailed = true))
            if (unavailable) add(PaperDialogBody(text("Выбор сочетания сейчас недоступен.", RED), WIDTH))
        }
        show(player, PaperDialogScreen(
            id = "backpacks.controls", title = text("Управление рюкзаком", GOLD), body = body,
            buttons = listOf(button("hotkey", "Изменить сочетание ›", color = VIOLET) {
                if (!openHotkeys(player, reopen)) openControls(player, parent, unavailable = true)
            }), columns = 1, exitButton = back(parent),
        ), reopen, {})
    }

    private fun appearanceButton(player: Player, current: BackpackDesign, change: (BackpackDesign) -> Unit): PaperDialogButton? {
        if (runtime.availableDesigns().none { it != current }) return null
        return button("appearance", "Внешний вид ›", color = VIOLET) { openDesigns(player, current, change) }
    }

    private fun openDesigns(player: Player, current: BackpackDesign, change: (BackpackDesign) -> Unit) {
        val designs = runtime.availableDesigns()
        val reopen: () -> Unit = { openDesigns(player, current, change) }
        val summary = text("Сейчас — ").append(text("«${current.label}»", GOLD)).appendNewline()
            .append(if (designs.any { it != current }) text("Вид изменится сразу. Вещи и вместимость сохранятся.")
                else text("Другие модели сейчас недоступны."))
        val panel = if (ArcMenus.dialogDecoration == null) PaperDialogBody(summary, 340)
            else DialogTables.filledBody(listOf(listOf(summary)), null, 340, listOf(1), DialogTables.PanelSkin.COCOA)
        show(player, PaperDialogScreen(
            id = "backpacks.appearance", title = text("Внешний вид рюкзака", WHITE),
            body = listOf(panel), columns = 2, exitButton = back(),
            buttons = designs.map { design ->
                choice("design_${design.id}", design.label, design == current) {
                    if (design == current) reopen() else change(design)
                }.copy(width = 164)
            },
        ), reopen, {})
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
        positionSaves[id] = SettingSave()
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
