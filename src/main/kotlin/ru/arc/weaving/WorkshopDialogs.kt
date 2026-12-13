package ru.arc.weaving

import net.kyori.adventure.text.Component
import net.kyori.adventure.text.format.NamedTextColor
import net.kyori.adventure.text.format.TextColor
import org.bukkit.entity.Player
import org.bukkit.inventory.ItemStack
import ru.arc.paper.menu.DialogTables
import ru.arc.paper.menu.PaperDialogActionId
import ru.arc.paper.menu.PaperDialogBody
import ru.arc.paper.menu.PaperDialogButton
import ru.arc.paper.menu.PaperDialogScreen

/** Key instructions stay visible without hovering, even for an empty inventory. */
internal object WorkshopDialogs {
    private const val WIDTH = 352
    private val gold = TextColor.color(0xffd385)
    private val mint = TextColor.color(0x93e7c4)
    private val linen = TextColor.color(0xffebce)
    private val peach = TextColor.color(0xff9385)
    private fun line(value: String, ink: TextColor = linen) = PaperDialogBody(Component.text(value, ink), WIDTH)
    private fun WorkshopProduct.title() = Component.text(label, TextColor.color(tint))

    fun fabrics(
        type: LoomType,
        patterns: List<LoomPattern>,
        storage: Array<ItemStack?>,
        select: (Player, LoomPattern) -> Unit,
    ): PaperDialogScreen {
        val thread = patterns.first().requirements(storage).first()
        return PaperDialogScreen(
            id = "workshop.fabrics",
            title = Component.text("Выбери цвет ткани", gold),
            body = listOf(
                line("${type.title}  ·  за партию × ${patterns.first().recipe.amount}", mint),
                line("Нить × ${thread.need}   ·   есть ${thread.have}   ·   не хватает ${thread.missing}",
                    if (thread.missing > 0) peach else mint),
                line("К нити добавь один из материалов ниже.", linen),
                line("Для аметистовой ткани вместо красителя нужны осколки.", gold),
            ),
            columns = 2,
            buttons = patterns.map { pattern ->
                val needs = pattern.requirements(storage)
                val details = needs.joinToString("\n") { "${it.supply.label}  ${it.have} / ${it.need}" }
                PaperDialogButton(
                    id = PaperDialogActionId.of("fabric_${pattern.product.name.lowercase()}"),
                    label = Component.text("${pattern.product.second.label} × ${needs[1].need}",
                        TextColor.color(pattern.product.tint)),
                    tooltip = pattern.product.title().append(Component.newline()).append(Component.text(details, linen)),
                    width = 162,
                    onClick = { select(it.player, pattern) },
                )
            },
        )
    }

    fun recipe(
        type: LoomType,
        pattern: LoomPattern,
        storage: Array<ItemStack?>,
        result: ItemStack?,
        start: (Player) -> Unit,
    ): PaperDialogScreen {
        val needs = pattern.requirements(storage)
        val product = pattern.product
        val warning = when {
            result == null || result.isEmpty -> "Сейчас это изделие недоступно."
            needs.any { it.missing > 0 } -> "Собери недостающее и снова нажми ПКМ по основанию."
            pattern.exchange(storage, result) !is LoomPattern.Exchange.Ready -> "Освободи место в инвентаре для результата."
            else -> null
        }
        val table = DialogTables.filledBody(
            rows = needs.map { need ->
                listOf(
                    Component.text(need.supply.label, linen),
                    Component.text(need.need, NamedTextColor.WHITE),
                    Component.text(need.have, if (need.missing == 0) mint else linen),
                    Component.text(if (need.missing == 0) "✔" else need.missing.toString(), if (need.missing == 0) mint else peach),
                )
            },
            headers = listOf("Материал", "Нужно", "Есть", "Не хватает").map { Component.text(it, gold) },
            columnWeights = listOf(128, 45, 37, 76), width = WIDTH,
            skin = DialogTables.PanelSkin.COCOA,
        )
        return PaperDialogScreen(
            id = "workshop.recipe",
            title = product.title().append(Component.text("  × ${pattern.recipe.amount}", gold)),
            body = buildList {
                add(table)
                when (product) {
                    WorkshopProduct.AMETHYST -> add(line("Осколки заменяют краситель.", mint))
                    WorkshopProduct.PANEL -> add(line("Щит нужен для дворцовых столов и алого стула.", mint))
                    WorkshopProduct.HINGE -> add(line("Петля нужна для дворцового панно, длинного стола и алого стула.", mint))
                    else -> Unit
                }
                add(line("${type.gameTitle}  ·  ${type.instruction}", gold))
                if (warning == null) add(line("ПКМ по подсвеченным деталям на самом станке.", linen))
                if (warning != null) add(line(warning, peach))
                else add(line("Материалы спишутся, когда изделие будет готово.", mint))
            },
            buttons = if (warning == null) listOf(PaperDialogButton(
                id = PaperDialogActionId.of("workshop_start"),
                label = Component.text("Начать  ·  ${type.gameTitle}", mint),
                tooltip = Component.text(type.instruction, linen), width = 204, closeDialogBeforeAction = true,
                onClick = { start(it.player) },
            )) else emptyList(),
        )
    }
}
