package ru.arc.backpacks

import net.kyori.adventure.text.Component
import net.kyori.adventure.text.format.TextColor
import net.kyori.adventure.text.format.TextDecoration
import org.bukkit.entity.Player
import ru.arc.gui.ArcMenus
import ru.arc.paper.menu.PaperDialogActionId
import ru.arc.paper.menu.PaperDialogBody
import ru.arc.paper.menu.PaperDialogButton
import ru.arc.paper.menu.PaperDialogScreen

internal class BackpackScreens(
    private val runtime: BackpacksRuntime,
    private val show: (Player, PaperDialogScreen, () -> Unit) -> Unit = { player, screen, reopen ->
        ArcMenus.openDialog(player, screen, reopen = reopen)
    },
) {
    fun syncing(player: Player) {
        show(player, PaperDialogScreen(
            id = "backpacks.equipment", title = text("Рюкзак", GOLD),
            body = listOf(PaperDialogBody(text("Рюкзак ещё синхронизируется. Повторите через несколько секунд."), WIDTH)),
            buttons = listOf(button("retry", "Повторить") {
                if (!runtime.openManagement(player)) ArcMenus.closeDialog(player)
            }), columns = 1,
        )) { runtime.openManagement(player) }
    }

    fun open(player: Player, state: BackpackSlots) {
        val worn = runtime.wornKind(state)
        val held = runtime.heldKind(player)
        val next = worn?.tier?.next()
        val placed = state.ground != null && runtime.groundPlaced(player)
        val body = buildList {
            add(PaperDialogBody(when {
                worn != null -> text(worn.design.label, GOLD).appendNewline()
                    .append(text("Надет  ·  Уровень ${worn.tier.label}  ·  ${worn.tier.size} ячеек"))
                state.worn != null -> text("Слот рюкзака занят. Снимите предмет, чтобы проверить его.", GOLD)
                held != null -> text("Слот рюкзака свободен", GOLD).appendNewline()
                    .append(text("В руке — ${held.design.label}, уровень ${held.tier.label}, ${held.tier.size} ячеек."))
                else -> text("Слот рюкзака свободен", GOLD)
            }, WIDTH))
            if (worn != null && state.ground == null) add(PaperDialogBody(
                text("Чтобы поставить рюкзак, освободите основную руку и нажмите Shift + ПКМ по верхней грани блока."), WIDTH,
            ))
            if (state.worn == null && held == null && state.ground == null) {
                add(PaperDialogBody(text("На верстаке положите сундук в центр, нить над ним, а в остальные семь ячеек — кожу. ")
                    .append(text("Возьмите готовый рюкзак в руку, чтобы надеть.", WHITE)), WIDTH))
            }
            if (next != null) add(PaperDialogBody(
                text("Улучшение до ${next.size} ячеек", VIOLET).appendNewline()
                    .append(text("Кожа ×${next.leather}  ·  Железные слитки ×${next.iron}")),
                WIDTH,
            ))
            if (state.ground != null) add(PaperDialogBody(text(if (placed)
                "Один рюкзак стоит на земле. Подойдите к нему, чтобы забрать."
            else "Поставленный ранее рюкзак сохранён. Его можно вернуть в инвентарь."), WIDTH))
        }
        val buttons = buildList {
            if (worn != null) add(button("open", "Открыть рюкзак ›", close = true) { runtime.openEquipped(player) })
            if (state.worn != null) add(button("unequip", "Снять в инвентарь") {
                runtime.take(player, ground = false)
                runtime.openManagement(player)
            })
            if (state.worn == null && held != null) add(button("equip", "Надеть из руки", color = GREEN) {
                runtime.equip(player)
            })
            if (worn != null && runtime.availableDesigns().any { it != worn.design }) {
                add(button("appearance", "Внешний вид ›", color = VIOLET) { openDesigns(player, worn.design) })
            }
            if (worn != null && next != null) add(button("upgrade", "Улучшить до ${next.size} ячеек",
                "Будут израсходованы кожа ×${next.leather} и железные слитки ×${next.iron}.", color = VIOLET) {
                runtime.upgrade(player, worn.tier)
            })
            if (state.ground != null) add(button("recover", if (placed) "Забрать с земли" else "Вернуть в инвентарь") {
                runtime.take(player, ground = true)
                runtime.openManagement(player)
            })
        }
        show(player, PaperDialogScreen(
            id = "backpacks.equipment", title = text("Рюкзак", GOLD), body = body, buttons = buttons, columns = 2,
        )) { runtime.openManagement(player) }
    }

    private fun openDesigns(player: Player, current: BackpackDesign) {
        val buttons = runtime.availableDesigns().map { design ->
            val selected = design == current
            button("design_${design.id}", if (selected) "✔ ${design.label}" else design.label,
                color = if (selected) GREEN else WHITE) {
                if (selected) openDesigns(player, current) else runtime.changeDesign(player, design)
            }
        }
        show(player, PaperDialogScreen(
            id = "backpacks.appearance", title = text("Внешний вид рюкзака", VIOLET),
            body = listOf(PaperDialogBody(text("Сейчас — ${current.label}. Вещи и вместимость сохранятся."), WIDTH)),
            buttons = buttons, columns = 2,
            exitButton = button("back", "‹ Назад") { runtime.openManagement(player) },
        )) { openDesigns(player, current) }
    }

    private fun button(id: String, label: String, tooltip: String = "", color: Int = WHITE, close: Boolean = false, action: () -> Unit) =
        PaperDialogButton(PaperDialogActionId.of(id), text(label, color), text(tooltip), width = 196,
            closeDialogBeforeAction = close, onClick = { action() })

    private fun text(value: String, color: Int = PROSE): Component =
        Component.text(value, TextColor.color(color)).decoration(TextDecoration.ITALIC, false)

    private companion object {
        const val WIDTH = 396
        const val WHITE = 0xffffff
        const val PROSE = 0xe8dfd2
        const val GOLD = 0xf4bd6a
        const val VIOLET = 0xc4a7e7
        const val GREEN = 0x9bd48d
    }
}
