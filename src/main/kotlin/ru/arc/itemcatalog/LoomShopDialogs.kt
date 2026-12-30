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
    private const val CHOICE_WIDTH = 208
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

    fun catalog(
        balance: Long?,
        submit: ((Player) -> Unit)? = null,
        choose: (Player, LoomType) -> Unit,
    ): PaperDialogScreen =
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
                    columnWeights = listOf(112, 44, 56, 67, 56),
                    skin = DialogTables.PanelSkin.COCOA,
                ))
                if (balance != null) add(PaperDialogBody(Component.text("Баланс  ", linen).append(money(balance)), WIDTH))
            },
            buttons = buildList {
                for (type in LoomType.entries) add(PaperDialogButton(
                    id = PaperDialogActionId.of("loom_${type.name.lowercase()}"),
                    label = Component.text(type.label, linen).append(Component.text("  ›", gold)),
                    tooltip = Component.text("${type.title}  ·  ", linen).append(money(type.price.toLong()))
                        .appendNewline().append(Component.text(type.instruction, thread)),
                    width = if (type == LoomType.ASSEMBLY && submit == null) CHOICE_WIDTH * 2 + 2 else CHOICE_WIDTH,
                    onClick = { choose(it.player, type) },
                ))
                if (submit != null) add(PaperDialogButton(
                    id = PaperDialogActionId.of("loom_materials"),
                    label = Component.text("Сдать материалы", thread).append(Component.text("  ›", gold)),
                    tooltip = Component.text("Брёвна, доски, нити, шерсть и кожа", linen),
                    width = CHOICE_WIDTH,
                    onClick = { submit(it.player) },
                ))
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
                    rows = listOf(listOf(instructions(type))),
                    headers = null,
                    width = WIDTH,
                    columnWeights = listOf(1),
                    skin = DialogTables.PanelSkin.COCOA,
                ),
            ),
            buttons = listOf(PaperDialogButton(
                id = PaperDialogActionId.of("loom_buy"),
                label = Component.text("Купить за ", thread).append(money(type.price.toLong())),
                tooltip = Component.text("Понадобится свободная ячейка в инвентаре", linen),
                width = 200,
                onClick = { buy(it.player) },
            )),
        )

    private fun instructions(type: LoomType): Component {
        if (type == LoomType.ASSEMBLY) {
            return Component.text("Вся мебель из книги собирается здесь. Обычный верстак не подойдёт.", gold)
                .appendNewline().append(Component.text("ПКМ по основанию", thread))
                .append(Component.text(" откроет книгу. Наведи курсор на изделие.", linen))
                .appendNewline().append(Component.text("В подсказке видно, какие материалы нужны и сколько не хватает.", linen))
                .appendNewline().append(Component.text("ЛКМ по изделию", thread))
                .append(Component.text(" запустит сборку. Затем ", linen)).append(Component.text("ЛКМ или ПКМ", thread))
                .append(Component.text(" по золотой метке.", linen))
                .appendNewline().append(Component.text("Затяни зажим справа, когда бегунок между скобками.", linen))
                .appendNewline().append(Component.text("Кликни по мебели. Ты возьмёшь её в руку, а материалы спишутся.", linen))
                .appendNewline().append(Component.text("Shift + ПКМ", thread))
                .append(Component.text(" — отмена. В креативе материалы не нужны.", linen))
        }
        return Component.text("ПКМ по основанию даже с пустой рукой", thread)
            .append(Component.text(if (type.isTextile) " → выбери цвет ткани." else " → проверь рецепт.", linen))
            .appendNewline().append(Component.text("Начни работу, затем нажимай ЛКМ или ПКМ по золотой метке.", linen))
            .appendNewline().append(Component.text(type.instruction, linen))
            .appendNewline().append(Component.text("В выживании сырьё спишется после победы. В креативе оно не нужно.", linen))
    }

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
