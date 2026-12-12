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
    private const val WIDTH = 344
    private val linen = TextColor.color(0xffe6bc)
    private val thread = TextColor.color(0x92e4cb)
    private val gold = TextColor.color(0xffca62)

    private fun money(coins: Long) =
        Component.text(String.format(Locale.US, "%,d", coins).replace(',', ' '), gold)
            .append(Component.text("💰", NamedTextColor.WHITE).font(Key.key("minecraft:default")))
            .decoration(TextDecoration.ITALIC, false)

    private val LoomType.label get() = title.removeSuffix(" станок")
    private val LoomType.size get() = "${width}×${depth}×${height}"

    fun catalog(balance: Long?, choose: (Player, LoomType) -> Unit): PaperDialogScreen =
        PaperDialogScreen(
            id = "loom.shop",
            title = Component.text("Ткацкие станки", linen),
            body = buildList {
                add(DialogTables.filledBody(
                    rows = LoomType.entries.map { type ->
                        listOf(
                            Component.text(type.label, linen), Component.text(type.size),
                            Component.text("×${type.batch}", thread), money(type.price.toLong()),
                        )
                    },
                    headers = listOf("Станок", "Размер", "Ткань", "Цена").map { Component.text(it, gold) },
                    width = WIDTH,
                    columnWeights = listOf(85, 55, 42, 72),
                    skin = DialogTables.PanelSkin.COCOA,
                ))
                if (balance != null) add(PaperDialogBody(Component.text("Баланс  ", linen).append(money(balance)), WIDTH))
            },
            buttons = LoomType.entries.map { type ->
                PaperDialogButton(
                    id = PaperDialogActionId.of("loom_${type.name.lowercase()}"),
                    label = Component.text(type.label, linen).append(Component.text("  ›", gold)),
                    tooltip = Component.text("${type.size}  ·  ${type.goal} попаданий  ·  ", linen).append(money(type.price.toLong())),
                    width = 158,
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
                        Component.text(type.goal.toString()), Component.text("×${type.batch}", thread),
                    )),
                    headers = listOf("Пол", "Высота", "Попаданий", "Ткань").map { Component.text(it, gold) },
                    width = WIDTH,
                    columnWeights = listOf(48, 62, 92, 52),
                    skin = DialogTables.PanelSkin.COCOA,
                ),
                PaperDialogBody(floorPlan(type), WIDTH),
                PaperDialogBody(Component.text("На схеме ", linen)
                    .append(Component.text("золотым", gold))
                    .append(Component.text(" отмечено место для ПКМ по полу.")), WIDTH),
                PaperDialogBody(Component.text("ПКМ по основанию с красителем или осколком аметиста.", thread), WIDTH),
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
