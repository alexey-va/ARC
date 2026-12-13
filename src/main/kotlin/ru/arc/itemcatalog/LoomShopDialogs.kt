package ru.arc.itemcatalog

import net.kyori.adventure.key.Key
import net.kyori.adventure.text.Component
import net.kyori.adventure.text.format.NamedTextColor
import net.kyori.adventure.text.format.TextColor
import net.kyori.adventure.text.format.TextDecoration
import org.bukkit.entity.Player
import ru.arc.paper.menu.DialogTables
import ru.arc.paper.menu.PaperDialogActionId
import ru.arc.paper.menu.PaperDialogBody
import ru.arc.paper.menu.PaperDialogButton
import ru.arc.paper.menu.PaperDialogScreen
import ru.arc.weaving.LoomType
import java.util.Locale

internal object LoomShopDialogs {
    private const val WIDTH = 428
    private val linen = TextColor.color(0xffe6bc)
    private val thread = TextColor.color(0x92e4cb)
    private val gold = TextColor.color(0xffca62)

    private fun money(coins: Long) =
        Component.text(String.format(Locale.US, "%,d", coins).replace(',', ' '), gold)
            .append(Component.text("💰", NamedTextColor.WHITE).font(Key.key("minecraft:default")))
            .decoration(TextDecoration.ITALIC, false)

    private val LoomType.label get() = title.removeSuffix(" станок")
    private val LoomType.size get() = "${width}×${depth}×${height}"
    private val LoomType.output get() = Component.text("$product ×$batch", thread)

    fun catalog(balance: Long?, choose: (Player, LoomType) -> Unit): PaperDialogScreen =
        PaperDialogScreen(
            id = "loom.shop",
            title = Component.text("Станки Макара", linen),
            body = buildList {
                add(DialogTables.filledBody(
                    rows = LoomType.entries.map { type ->
                        listOf(
                            Component.text(type.label, linen), Component.text(type.size),
                            type.output, Component.text(type.gameTitle), money(type.price.toLong()),
                        )
                    },
                    headers = listOf("Станок", "Размер", "Изделие", "Игра", "Цена").map { Component.text(it, gold) },
                    width = WIDTH,
                    columnWeights = listOf(90, 48, 55, 72, 57),
                    skin = DialogTables.PanelSkin.COCOA,
                ))
                if (balance != null) add(PaperDialogBody(Component.text("Баланс  ", linen).append(money(balance)), WIDTH))
            },
            buttons = LoomType.entries.map { type ->
                PaperDialogButton(
                    id = PaperDialogActionId.of("loom_${type.name.lowercase()}"),
                    label = Component.text(type.label, linen).append(Component.text("  ›", gold)),
                    tooltip = Component.text("${type.title}  ·  ", linen).append(money(type.price.toLong()))
                        .appendNewline().append(Component.text(type.instruction, thread)),
                    width = 208,
                    onClick = { choose(it.player, type) },
                )
            },
            columns = 2,
        )

    /** Looking down from the player's side. The last row is always the near edge. */
    fun detail(type: LoomType, buy: (Player) -> Unit): PaperDialogScreen =
        PaperDialogScreen(
            id = "loom.detail",
            title = Component.text(type.title, linen),
            body = listOf(
                DialogTables.filledBody(
                    rows = listOf(listOf(
                        Component.text("${type.width}×${type.depth}"), Component.text(type.height.toString()),
                        Component.text(type.gameTitle), type.output,
                    )),
                    headers = listOf("Пол", "Высота", "Игра", "Изделие").map { Component.text(it, gold) },
                    width = WIDTH,
                    columnWeights = listOf(48, 62, 76, 62),
                    skin = DialogTables.PanelSkin.COCOA,
                ),
                PaperDialogBody(floorPlan(type), WIDTH),
                PaperDialogBody(Component.text("Нужен сплошной ровный пол и воздух над всей площадкой.", linen)
                    .appendNewline().append(Component.text("На схеме "))
                    .append(Component.text("золотым", gold))
                    .append(Component.text(" отмечен блок для установки. Нажми ПКМ сверху.")), WIDTH),
                DialogTables.filledBody(
                    rows = listOf(listOf(Component.text("ПКМ по основанию даже с пустой рукой", thread)
                        .append(Component.text(if (type.isTextile) " → выбери цвет ткани." else " → проверь рецепт.", linen))
                        .appendNewline().append(Component.text("Нажми «Начать», затем ПКМ по подсвеченным деталям станка.", linen))
                        .appendNewline().append(Component.text(type.instruction, linen))
                        .appendNewline().append(Component.text("В выживании сырьё спишется после победы. В креативе оно не нужно.", linen)))),
                    headers = null,
                    width = WIDTH,
                    columnWeights = listOf(1),
                    skin = DialogTables.PanelSkin.COCOA,
                ),
            ),
            buttons = listOf(PaperDialogButton(
                id = PaperDialogActionId.of("loom_buy"),
                label = Component.text("Купить за ", thread).append(money(type.price.toLong())),
                tooltip = Component.text("Один станок в свободную ячейку инвентаря", linen),
                width = 200,
                onClick = { buy(it.player) },
            )),
        )

    private fun floorPlan(type: LoomType): Component {
        val plan = Component.text()
        for (row in 0 until type.depth) {
            if (row > 0) plan.append(Component.newline())
            for (column in 0 until type.width) {
                if (column > 0) plan.append(Component.space())
                val anchor = row == type.depth - 1 && column == type.width / 2
                plan.append(Component.text("■", if (anchor) gold else NamedTextColor.GRAY))
            }
        }
        return plan.build()
    }

    // Replace the confirmation visit, so Back never restores a paid offer.
    fun notice(type: LoomType, message: String, color: TextColor = linen) = PaperDialogScreen(
        id = "loom.detail",
        title = Component.text(type.title, linen),
        body = listOf(PaperDialogBody(Component.text(message, color), WIDTH)),
        buttons = emptyList(),
    )
}
