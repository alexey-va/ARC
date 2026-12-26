package ru.arc.weaving

import net.kyori.adventure.text.Component
import net.kyori.adventure.text.JoinConfiguration
import net.kyori.adventure.text.format.NamedTextColor
import net.kyori.adventure.text.format.TextColor
import net.kyori.adventure.text.format.TextDecoration
import org.bukkit.entity.Player
import org.bukkit.inventory.ItemStack
import ru.arc.gui.ArcMenus
import ru.arc.paper.menu.DialogDecoration
import ru.arc.paper.menu.DialogTables
import ru.arc.paper.menu.DialogTextLayout
import ru.arc.paper.menu.PaperDialogActionId
import ru.arc.paper.menu.PaperDialogBody
import ru.arc.paper.menu.PaperDialogButton
import ru.arc.paper.menu.PaperDialogScreen

internal object WorkshopDialogs {
    private const val BUTTON = 196
    private const val WIDTH = 2 * BUTTON + 2 + 10 // Two native buttons, their gap and the panel's outer padding.
    private const val START = 200
    private val gold = TextColor.color(0xffd385)
    private val mint = TextColor.color(0x93e7c4)
    private val linen = TextColor.color(0xffebce)
    private val peach = TextColor.color(0xff9b90)
    private val skin = DialogTables.PanelSkin.ORNATE
    private val creativeMode = text("Творческий режим", mint) to text("Материалы не нужны")

    fun fabrics(
        type: LoomType,
        patterns: List<LoomPattern>,
        storage: Array<ItemStack?>,
        creative: Boolean = false,
        skill: FurnitureSkill = FurnitureSkill(),
        select: (Player, LoomPattern) -> Unit,
    ): PaperDialogScreen {
        val first = patterns.first()
        val amounts = patterns.map { it.quantity(skill) }
        val count = if (amounts.min() == amounts.max()) amounts.first().toString() else "${amounts.min()}–${amounts.max()}"
        val batch = text(type.title, gold) to text("За партию  ·  $count шт.")
        val supply = if (creative) creativeMode else stock(first.requirements(storage).first())
        return PaperDialogScreen(
            id = "workshop.fabrics",
            title = heading(text("Выбери цвет ткани", gold)),
            body = listOf(cards(listOf(batch, supply))),
            columns = 2,
            buttons = patterns.map { pattern ->
                val product = pattern.product
                val caption = if (creative) product.label else "${product.second.label} × ${pattern.recipe.costs[1]}"
                PaperDialogButton(
                    id = PaperDialogActionId.of("fabric_${product.name.lowercase()}"),
                    label = choice(product, caption),
                    tooltip = if (creative) pattern.output(skill) else pattern.tooltip(storage, skill),
                    width = BUTTON,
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
        creative: Boolean = false,
        skill: FurnitureSkill = FurnitureSkill(),
        start: (Player) -> Unit,
    ): PaperDialogScreen {
        val status = if (result == null || result.isEmpty) null else pattern.exchange(storage, result, creative, skill)
        val ready = status is LoomPattern.Exchange.Ready
        val facts = if (creative) listOf(text(type.title, gold) to text("Игра «${type.gameTitle}»"), creativeMode)
            else pattern.requirements(storage).map(::stock)
        val instructions = buildList {
            val heading = when {
                !creative -> type.title
                ready -> "Как работать"
                else -> "Перед началом"
            }
            add(text(heading, gold).decorate(TextDecoration.BOLD))
            if (!creative) {
                val progress = skill.nextXp?.let { "  ·  ${skill.xp} / $it опыта" }.orEmpty()
                add(text("Мебельное дело  ·  Ур. ${skill.level}$progress", mint))
            }
            val bonus = pattern.quantity(skill) - pattern.recipe.amount
            if (skill.bonusPercent > 0) {
                val hint = if (bonus > 0) "В этой партии дополнительно × $bonus"
                    else {
                        val count = skill.batchesUntilBonus(pattern)
                        val word = if (count in 2..4) "такие партии" else "таких партий"
                        "Бонус +1 через $count $word"
                    }
                add(text("+${skill.bonusPercent}%  ·  $hint", gold))
            }
            when (pattern.product) {
                WorkshopProduct.PANEL -> add(text("Для дворцовых столов и алого стула."))
                WorkshopProduct.HINGE -> add(text("Для дворцового панно, длинного стола и алого стула."))
                else -> Unit
            }
            when (status) {
                null -> add(text("Сейчас изделие недоступно.", peach))
                LoomPattern.Exchange.Full -> add(text("Освободи место в инвентаре для изделия.", peach))
                LoomPattern.Exchange.Missing -> add(text("Когда соберёшь материалы, нажми ПКМ по основанию.", mint))
                is LoomPattern.Exchange.Ready -> {
                    add(text(type.instruction))
                    add(text("Нажимай ").append(text("ЛКМ или ПКМ", mint)).append(text(" по золотой метке.")))
                    if (!creative) add(text("Материалы спишутся, когда изделие будет готово.", mint))
                }
            }
        }
        val panel = if (ArcMenus.dialogDecoration == null)
            PaperDialogBody(Component.join(JoinConfiguration.newlines(), instructions), WIDTH)
        else DialogTables.filledBody(instructions.map { listOf(it) }, null, WIDTH, listOf(1), skin)
        return PaperDialogScreen(
            id = "workshop.recipe",
            title = heading(pattern.output(skill)),
            body = listOf(cards(facts), panel),
            buttons = if (ready) listOf(PaperDialogButton(
                id = PaperDialogActionId.of("workshop_start"),
                label = startLabel(type),
                tooltip = text(type.instruction),
                width = START,
                closeDialogBeforeAction = true,
                onClick = { start(it.player) },
            )) else emptyList(),
        )
    }

    private fun stock(need: LoomPattern.Requirement): Pair<Component, Component> {
        val state = if (need.missing > 0) text(" · Не хватает ${need.missing}", peach) else text(" · Хватает", mint)
        return text("${need.supply.label} × ${need.need}", gold) to text("Есть ${need.have}").append(state)
    }

    private fun cards(facts: List<Pair<Component, Component>>): PaperDialogBody {
        val rows = facts.map { (name, value) -> name.decorate(TextDecoration.BOLD) to value }
        if (ArcMenus.dialogDecoration == null) return PaperDialogBody(Component.join(JoinConfiguration.newlines(),
            rows.map { (label, value) -> Component.empty().append(label).append(text("  ")).append(value) }), WIDTH)
        return DialogTables.factsBody(rows, DialogTables.FactsLayout.METRICS, DialogTables.PanelSpec(skin, WIDTH, 2, false))
    }

    private fun text(value: String, ink: TextColor = linen) =
        Component.text(value, ink).decoration(TextDecoration.ITALIC, false)

    private fun LoomPattern.output(skill: FurnitureSkill) =
        text(product.label, TextColor.color(product.tint)).append(text(" × ${quantity(skill)}", gold))

    private fun LoomPattern.tooltip(storage: Array<ItemStack?>, skill: FurnitureSkill): Component {
        val lines = requirements(storage).map { need ->
            text("${need.supply.label}  ").append(text("${need.have} / ${need.need}", if (need.missing == 0) mint else peach))
        }
        return Component.newline().append(output(skill)).appendNewline().appendNewline()
            .append(Component.join(JoinConfiguration.newlines(), lines)).appendNewline()
    }

    private fun heading(label: Component): Component {
        val title = label.decorate(TextDecoration.BOLD)
        return ArcMenus.dialogDecoration?.headingBody(title, 280, DialogDecoration.HeadingStyle.DIAMOND)?.text ?: title
    }

    private fun choice(product: WorkshopProduct, caption: String): Component {
        val tone = TextColor.color(product.tint)
        // The black cloth's caption uses a lighter ink than the actual swatch.
        val fabric = if (product == WorkshopProduct.BLACK) TextColor.color(0x1e1a29) else tone
        val swatch = text("█▓", fabric)
        val line = swatch.append(text("  ")).append(text(caption, TextColor.lerp(.25f, tone, NamedTextColor.WHITE)))
        val arrow = text(" ›", NamedTextColor.WHITE)
        val gap = DialogTextLayout.naturalWidth(line.append(arrow))?.let { BUTTON - 16 - it }
        if (ArcMenus.dialogDecoration == null || gap == null || gap <= 0) return line.append(arrow)
        return line.append(DialogTextLayout.spacing.padding(gap)).append(arrow)
    }

    private fun startLabel(type: LoomType): Component {
        val label = text(when (type) {
            LoomType.CARPENTER -> "Начать строгание"
            LoomType.PRESS -> "Начать штамповку"
            else -> "Начать ткачество"
        }, TextColor.color(0x9bd48d))
        // Dialogue library action 40, «Запустить».
        val frame = DialogDecoration.ButtonFrame(
            DialogDecoration.Glyph(0xF904C, 16), DialogDecoration.Glyph(0xF904D, 17), DialogDecoration.Glyph(0xF904F, 15),
        )
        val theme = ArcMenus.dialogDecoration ?: return label
        return theme.iconButtonLabel(label, START, 0xF9073, frame)
            ?: theme.buttonLabel(label, START, frame, DialogDecoration.Glyph(0xF9073, 10))
    }
}
