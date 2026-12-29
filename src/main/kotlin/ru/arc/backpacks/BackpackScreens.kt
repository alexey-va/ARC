package ru.arc.backpacks

import net.kyori.adventure.text.Component
import net.kyori.adventure.text.JoinConfiguration
import net.kyori.adventure.text.format.TextColor
import net.kyori.adventure.text.format.TextDecoration
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer
import org.bukkit.entity.Player
import org.bukkit.inventory.ItemStack
import ru.arc.cosmetics.WardrobePreferences
import ru.arc.cosmetics.WardrobeVisibility
import ru.arc.gui.ArcMenus
import ru.arc.helpcenter.CraftGuide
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
    private val openGuide: (Player, String, () -> Unit) -> Unit = CraftGuide.Companion::open,
    private val show: (Player, PaperDialogScreen, () -> Unit, () -> Unit) -> Unit = { player, screen, reopen, dismiss ->
        ArcMenus.openDialog(player, screen, reopen = reopen, onDismiss = dismiss)
    },
) {
    private class SettingSave(var onResult: ((Boolean) -> Unit)? = null)
    private class Target(val kind: BackpackKind, val item: ItemStack, val heldSlot: Int? = null) {
        val location = if (heldSlot == null) "На мне" else "В руке"
    }

    private class Settings(
        val targets: List<Target> = emptyList(),
        val appearance: PaperDialogButton? = null,
        val equipment: List<PaperDialogButton> = emptyList(),
    )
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
            buttons = listOf(button("retry", "Повторить") { reopenEquipment(player) }, recipesButton(player),
                settingsButton(player)), columns = 2,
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
                    add(prose("Слот рюкзака свободен. Соберите рюкзак по схеме в «Рецептах».\n" +
                        "Возьмите его в руку и выберите «Надеть»."))
                }
            }
            if (placement != null) add(card(if (placed) "Рюкзак на земле" else "Место рюкзака", locationFacts(player, placement)))
            else if (state.ground != null) add(prose(if (placed) "Рюкзак стоит на земле."
                else "Поставленный ранее рюкзак сохранён. Его можно вернуть в инвентарь."))
            add(BackpackControls.body(player))
        }
        val expectedWorn = state.worn?.clone()
        val equipped = if (worn != null && expectedWorn != null) Target(worn, expectedWorn) else null
        val hand = held?.let { Target(it, player.inventory.itemInMainHand.clone(), player.inventory.heldItemSlot) }
        val unequip = expectedWorn?.let { item ->
            button("unequip", "Снять", "Нужна одна свободная ячейка в инвентаре.", color = GOLD) {
                runtime.changeEquipment(player, item, null, null)
            }
        }
        // An unreadable occupied slot can be recovered from the main screen but never replaced.
        val equip = if (expectedWorn == null && hand != null) {
            button("equip", "Надеть", "Надеть рюкзак из руки.", color = GREEN) {
                runtime.changeEquipment(player, null, hand.heldSlot, hand.item)
            }
        } else null
        val buttons = buildList {
            if (worn != null) add(button("open", "Открыть рюкзак ›", close = true) { runtime.openEquipped(player) })
            if (unequip != null) add(unequip.copy(label = text("Снять в инвентарь", WHITE)))
            if (equip != null) add(equip)
            if (worn != null && next != null) add(button("upgrade", "Улучшить ${next.upgradeTarget}",
                "Будут израсходованы кожа ×${next.leather} и железные слитки ×${next.iron}.", color = VIOLET) {
                runtime.upgrade(player, worn.tier)
            })
            if (placed) {
                if (placement == null || runtime.groundInReach(player)) add(button("placed_settings", "Рюкзак на земле ›",
                    "Открыть настройки рюкзака на земле.") {
                    if (!runtime.openCurrentPlacedSettings(player)) reopenEquipment(player)
                })
            } else if (state.ground != null) add(button("recover", "Вернуть в инвентарь") {
                runtime.take(player, ground = true)
                runtime.openManagement(player)
            })
            val appearance = when {
                worn != null -> appearanceButton(player, worn.design) { runtime.changeDesign(player, it) }
                state.worn == null && hand != null -> appearanceButton(player, hand.kind.design) {
                    runtime.changeHeldDesign(player, checkNotNull(hand.heldSlot), hand.item, it)
                }
                else -> null
            }
            val equipment = if (equipped == null) listOfNotNull(equip) else listOfNotNull(unequip, hand?.let { other ->
                button("swap", "Поменять местами", "Вы наденете рюкзак из руки.\nПрежний рюкзак вернётся в руку.", color = GREEN) {
                    runtime.changeEquipment(player, equipped.item, other.heldSlot, other.item)
                }
            })
            add(recipesButton(player))
            add(settingsButton(player, Settings(listOfNotNull(equipped, hand), appearance, equipment)))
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
            if (canWear) add(button("equip", "Надеть", color = GREEN, close = true) {
                runtime.reclaimPlaced(player, anchor, wear = true)
            })
            add(button("open", "Открыть рюкзак ›", color = if (canWear) WHITE else MINT, close = true) {
                runtime.openPlacedContents(player, anchor)
            })
            add(button("recover", "Забрать в инвентарь", "Рюкзак займёт одну свободную ячейку.", color = GOLD, close = true) {
                runtime.reclaimPlaced(player, anchor, wear = false)
            })
            for (view in compartments) add(compartmentButton(kind, "На земле", view) {
                if (!runtime.openCompartment(player, view, anchor = anchor)) reopen()
            })
            appearanceButton(player, kind.design) { runtime.changePlacedDesign(player, anchor, it) }?.let { add(it) }
            add(positionButton(player))
            add(controlsButton(player, reopen))
        }.map { it.copy(width = width) }
        show(player, PaperDialogScreen(
            id = "backpacks.placed", title = text("Рюкзак на земле", GOLD), body = listOf(details),
            buttons = actions, columns = columns,
        ), reopen, {})
    }

    private fun reopenEquipment(player: Player) {
        if (!runtime.openManagement(player)) ArcMenus.closeDialog(player)
    }

    private fun recipesButton(player: Player) = button("recipes", "Рецепты ›", color = MINT) {
        openGuide(player, "backpack") { reopenEquipment(player) }
    }.copy(tooltip = text("Как собрать рюкзак на верстаке.", WHITE)
        .appendNewline().append(text("Чармы", VIOLET)).append(text(" помогают плавать и смягчают падение."))
        .appendNewline().append(text("Улучшения", MINT)).append(text(" собирают и переносят вещи."))
        .appendNewline().appendNewline().append(text("Установите их в «Настройках».\nОни работают, пока рюкзак надет.")))

    private fun compartmentButton(
        kind: BackpackKind, location: String, view: BackpackView, distinguish: Boolean = false, prefix: String = "",
        open: () -> Unit,
    ): PaperDialogButton {
        val suffix = if (distinguish) " · ${location.lowercase()}" else ""
        val target = "$location · ${kind.design.label}\n"
        return if (view == BackpackView.CHARMS) button("${prefix}charms", "Чармы$suffix ›",
            target + "До ${BackpackCharm.SLOTS} разных чармов.\nБонусы действуют, пока рюкзак надет.",
            color = VIOLET, close = true, action = open)
        else button("${prefix}modules", "Улучшения$suffix ›",
            target + "Установите до ${BackpackModuleType.SLOTS} разных модулей.\nОни работают, пока рюкзак надет.\nНастройте фильтр автосбора.",
            color = MINT, close = true, action = open)
    }

    private fun settingsButton(player: Player, settings: Settings = Settings()) =
        button("settings", "Настройки ›") { openSettings(player, settings) }

    private fun settingsSummary(targets: List<Target>): PaperDialogBody {
        // Inspect only the two small compartments. A damaged compartment must not block other settings.
        fun occupied(capacity: Int, read: () -> Array<ItemStack?>): Component = try {
            text("${read().count { it != null && !it.isEmpty }} / $capacity", WHITE)
        } catch (_: Exception) {
            text("Нет данных", RED)
        }
        val groups = targets.map { target ->
            val title = text(target.location, GOLD).append(text(" · ")).append(text(target.kind.design.label, WHITE))
            DialogTables.FactsGroup(title, listOf(
                text("Чармы", VIOLET) to occupied(BackpackCharm.SLOTS) { runtime.items.charms(target.item) },
                text("Улучшения", MINT) to occupied(BackpackModuleType.SLOTS) { runtime.items.modules(target.item) },
            ))
        }
        if (ArcMenus.dialogDecoration == null) {
            val lines = groups.flatMap { group ->
                listOf(group.title, Component.join(JoinConfiguration.separator(text("   ·   ")),
                    group.facts.map { (label, amount) -> label.appendSpace().append(amount) }))
            }
            return PaperDialogBody(Component.join(JoinConfiguration.newlines(), lines), WIDTH)
        }
        // Two 195px cards fit the longest 155px model heading, the native gutter and widget insets.
        return DialogTables.groupedFactsBody(groups,
            DialogTables.PanelSpec(DialogTables.PanelSkin.ORNATE, 408, groups.size, groups.size == 1))
    }

    private fun openSettings(player: Player, settings: Settings, failed: Boolean = false) {
        val reopen = { openSettings(player, settings) }
        val pending = visibilitySaves[player.uniqueId]
        val onResult: (Boolean) -> Unit = { saved -> if (player.isOnline) openSettings(player, settings, failed = !saved) }
        pending?.onResult = onResult
        val body = buildList {
            if (settings.targets.isNotEmpty()) add(settingsSummary(settings.targets))
            else add(prose("Наденьте рюкзак или возьмите его в руку, чтобы настроить чармы и улучшения."))
            if (pending != null) add(prose("Сохраняем видимость рюкзака…"))
            else if (failed) add(PaperDialogBody(text("Не удалось изменить видимость. Попробуйте ещё раз.", RED), WIDTH))
        }
        val actions = buildList {
            if (pending != null) return@buildList
            for (view in compartments) for (target in settings.targets) {
                add(compartmentButton(target.kind, target.location, view, distinguish = settings.targets.size > 1,
                    prefix = if (target.heldSlot == null) "" else "held_") {
                    if (!runtime.openCompartment(player, view, heldSlot = target.heldSlot, expected = target.item)) {
                        reopenEquipment(player)
                    }
                })
            }
            if (settings.equipment.size == 2) addAll(settings.equipment)
            settings.appearance?.let { add(it) }
            add(positionButton(player))
            val expected = WardrobeVisibility.preferences(player)
            val hidden = expected.hideOwnBackpack
            add(button("show_own", if (hidden) "○ Видеть свой рюкзак" else "✔ Видеть свой рюкзак",
                (if (hidden) "Показать" else "Скрыть") + " надетый рюкзак для себя.\nДля других игроков ничего не изменится.",
                color = if (hidden) WHITE else GREEN) {
                toggleVisibility(player, settings, expected)
            })
            add(controlsButton(player, reopen))
            settings.equipment.singleOrNull()?.let { add(it) }
        }
        show(player, PaperDialogScreen(
            id = "backpacks.settings", title = text("Настройки рюкзака", GOLD), body = body,
            buttons = actions,
            columns = 2, exitButton = back { reopenEquipment(player) },
        ), reopen, {
            if (pending != null && pending.onResult === onResult) pending.onResult = null
        })
    }

    private fun toggleVisibility(player: Player, settings: Settings, expected: WardrobePreferences) {
        val id = player.uniqueId
        if (id in visibilitySaves || WardrobeVisibility.preferences(player) != expected) return openSettings(player, settings)
        visibilitySaves[id] = SettingSave()
        openSettings(player, settings)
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
            else DialogTables.filledBody(listOf(listOf(summary)), null, 340, listOf(1), DialogTables.PanelSkin.ORNATE)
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
        button("position", "Положение ›", "Выберите, как носить рюкзак.", color = 0x92bed8) { openPosition(player) }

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
        val spec = DialogTables.PanelSpec(DialogTables.PanelSkin.ORNATE, WIDTH, 1, true)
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
        val compartments = listOf(BackpackView.CHARMS, BackpackView.MODULES)

        const val WIDTH = 396
        const val WHITE = 0xffffff
        const val PROSE = 0xe8dfd2
        const val GOLD = 0xf4bd6a
        const val VIOLET = 0xc4a7e7
        const val MINT = 0x85dfc4
        const val GREEN = 0x9bd48d
        const val RED = 0xff6b61
    }
}
