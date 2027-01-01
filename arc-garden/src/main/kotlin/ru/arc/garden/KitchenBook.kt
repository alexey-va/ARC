package ru.arc.garden

import net.kyori.adventure.key.Key
import net.kyori.adventure.text.Component
import net.kyori.adventure.text.JoinConfiguration
import net.kyori.adventure.text.format.ShadowColor
import net.kyori.adventure.text.format.Style
import net.kyori.adventure.text.format.TextColor
import net.kyori.adventure.text.format.TextDecoration
import org.bukkit.GameMode
import org.bukkit.entity.Player
import ru.arc.paper.menu.DialogDecoration
import ru.arc.paper.menu.DialogTables
import ru.arc.paper.menu.DialogTextLayout
import ru.arc.paper.menu.PaperDialogActionId
import ru.arc.paper.menu.PaperDialogBody
import ru.arc.paper.menu.PaperDialogButton
import ru.arc.paper.menu.PaperDialogRuntime
import ru.arc.paper.menu.PaperDialogScreen

private const val WIDTH = 300
private const val BUTTON = 149
private const val GOLD = 0xF4D87A
private const val GREEN = 0x9BD48D
private const val MINT = 0x85DFC4
private const val WHITE = 0xFFFFFF

private fun text(value: String, rgb: Int = 0xE8DFD2): Component =
    Component.text(value, TextColor.color(rgb)).decoration(TextDecoration.ITALIC, false)

private fun panel(vararg lines: Component?) = DialogTables.filledBody(
    lines.filterNotNull().map { listOf(it) }, null, WIDTH, listOf(1), DialogTables.PanelSkin.EVERGREEN,
)

// ArcGarden's Core 2.7.100 predates iconButtonLabel. Use its native row layout and the pack's advances.
internal enum class KitchenIcon(val point: Int, val advance: Int) {
    POT(0xE508, 15), GRILL(0xE5C1, 16), TABLE(0x10A021, 17), GUIDE(0x10A01C, 16), SHOP(0x10A013, 17),
    VAT(0xE521, 15), STILL(0xE506, 16), CASK(0x10A01F, 17), BUILDER(0xE519, 16),
    SINK(0x10A01D, 15), HERBS(0x10A003, 17), ACCEPT(0xF9060, 14), CANCEL(0xF9063, 14);

    fun label(caption: Component, width: Int = BUTTON, suffix: Component? = null): Component {
        val fallback = if (suffix == null) caption else caption.append(Component.space()).append(suffix)
        val length = DialogTextLayout.naturalWidth(caption) ?: return fallback
        val right = if (suffix == null) 0 else DialogTextLayout.naturalWidth(suffix) ?: return fallback
        if (length + right + (if (suffix == null) 0 else 12) > width - 34) return fallback
        val icon = text(Character.toString(point), WHITE).font(Key.key("arc:dialog_button_icons"))
            .decoration(TextDecoration.BOLD, false).shadowColor(ShadowColor.none())
        return DialogDecoration.library().buttonLabel(width) {
            at(if (advance == 14) 11 else 10, icon, advance)
            at(30, caption, length)
            if (suffix != null) at(width - 10 - right, suffix, right)
        }
    }
}

private fun link(id: String, icon: KitchenIcon, label: Component, hint: String, action: () -> Unit) =
    PaperDialogButton(PaperDialogActionId.of(id), icon.label(label.append(text(" ›", WHITE))), text(hint), BUTTON) { action() }

/** Reading recipes keeps the original visit and never reserves items or starts a batch. */
internal fun kitchenBook(
    player: Player, dialogs: PaperDialogRuntime, station: KitchenStation? = null, selected: List<String> = emptyList(),
    brewing: Boolean = true, builtIn: Boolean = false,
) {
    fun show(page: PaperDialogScreen) = dialogs.openInFlow(player, page, null, {}, closeOnEscape(player))
    val cooked = KitchenReceipt.cooked(player)
    val controls = link("controls", KitchenIcon.GUIDE, text("Как готовить", WHITE), "Выбор продуктов, помощь друга и подача") {
        show(cookingGuide(brewing, builtIn))
    }
    if (station == null) {
        val links = KitchenStation.entries.map { item ->
            val icon = when (item) {
                KitchenStation.POT -> KitchenIcon.POT
                KitchenStation.GRILL -> KitchenIcon.GRILL
                KitchenStation.TABLE -> KitchenIcon.TABLE
            }
            val dishes = item.matches(emptyList()).joinToString("\n") { if (it.name in cooked) "✔ ${it.title}" else it.title }
            link(item.name.lowercase(), icon, text(item.title, WHITE), dishes) { kitchenBook(player, dialogs, item, brewing = brewing) }
        }
        val drinks = if (!brewing) emptyList() else {
            val book = BrewBook(player, dialogs)
            listOf(
                link("brew", KitchenIcon.POT, text("Напитки", GOLD), "Рецепты напитков и этапы варки") { book.home() },
                book.moduleLink("brew_modules"),
            )
        }
        return show(PaperDialogScreen(
            id = "garden.kitchen", title = text("Кухня", GOLD), columns = 2,
            body = listOf(panel(
                if (cooked.isEmpty()) text("Готовьте из своего ").append(text("улова и урожая", MINT)).append(text("."))
                else text("Приготовлено блюд · ").append(text("${cooked.size} / ${KitchenRecipe.entries.size}", GREEN)),
                if (brewing) text("У гарнитура и походной мебели одни рецепты.")
                else text("Мебель можно купить на странице рецептов."),
            )),
            buttons = links + controls + drinks,
        ))
    }

    val menu = station.matches(emptyList())
    val chosen = selected.intersect(menu.flatMap { it.ingredients }.toSet())
    val recipes = menu.map { recipe ->
        val products = recipe.ingredients.map { id ->
            if (id in chosen) text(kitchenLabel(id), GREEN) else text(kitchenLabel(id))
        }
        text(recipe.title, if (recipe.name in cooked) GREEN else GOLD) to Component.join(JoinConfiguration.separator(text(" + ")), products)
    }
    val fixture: GardenFixture = if (builtIn) BrewStation.entries.single { it.kitchen == station } else station
    val price = text(fixture.price.toString(), GOLD).append(text("💰", WHITE))
    val buy = if (!canBuyGardenService(player)) null else link(
        "buy", KitchenIcon.SHOP, text("Купить за ", GOLD).append(price), "${fixture.title} · Подтвердить покупку на следующей странице",
    ) {
        if (canBuyGardenService(player)) buyStation(player, dialogs, fixture)
        else kitchenBook(player, dialogs, station, selected, brewing, builtIn)
    }
    val serving = when {
        player.gameMode == GameMode.CREATIVE -> text("В творческом режиме нет расхода и выдачи.")
        station == KitchenStation.POT -> text("Для подачи возьмите ").append(text("пустую миску", MINT)).append(text("."))
        else -> text("Заберите порцию ").append(text("пустой рукой", MINT)).append(text("."))
    }
    show(PaperDialogScreen(
        id = "garden.kitchen.${station.name.lowercase()}", title = text("${fixture.title} · ${station.seconds} с", GOLD),
        body = listOf(
            DialogTables.factsBody(recipes, DialogTables.FactsLayout.ROWS,
                DialogTables.PanelSpec(DialogTables.PanelSkin.EVERGREEN, WIDTH, 1, true)),
            panel(
                if (chosen.isEmpty()) text("На порцию нужен один продукт каждого вида.")
                else text("✔ Выбрано · " + chosen.joinToString(" + ", transform = ::kitchenLabel), GREEN),
                text("${station.action} на 30–80% готовности", MINT).append(text(" — один раз.")),
                serving,
                if (buy == null) price.append(text(" · Покупка в режиме выживания")) else null,
                if (buy == null) text("в обычном мире или в мире новых биомов.") else null,
            ),
        ),
        columns = if (buy == null) 1 else 2, buttons = listOfNotNull(controls, buy),
    ))
}

private fun control(key: String, fallback: String, glyph: String) = Component.translatable(
    "arc.ui.control.$key", fallback, text(glyph, WHITE).font(Style.DEFAULT_FONT).decoration(TextDecoration.BOLD, false),
)

private val shift = control("shift", "Shift", "\uE53D")
private val shiftRight get() = shift.append(text(" + ")).append(GardenWaterCan.RMB)
internal val fittingsGesture get() = shiftRight.append(text(" Пустой рукой по низу своей тумбы."))

private fun cookingGuide(brewing: Boolean, builtIn: Boolean): PaperDialogScreen {
    val right = GardenWaterCan.RMB
    val click = if (builtIn) right else control("lmb", "ЛКМ", "\uE53B").append(text(" или ")).append(right)
    val reset = if (builtIn) shiftRight
        else shift.append(text(" + (")).append(click).append(text(")"))
    return PaperDialogScreen(
        id = "garden.kitchen.controls", title = text("Как готовить", GOLD), buttons = emptyList(),
        body = listOf(
            panel(
                text("До старта продукты остаются в инвентаре."),
                text("Для трофейной рыбы нужно подтверждение.", GOLD),
                if (brewing && !builtIn) text("На гарнитуре работает правая кнопка мыши.", MINT) else null,
            ),
            PaperDialogBody(Component.join(JoinConfiguration.newlines(),
                right.append(text(" Пустой рукой по мебели — рецепты.")),
                click.append(text(" По очереди выберите каждый продукт.")),
                reset.append(text(" Пустая рука — сбросить выбор.")),
                click.append(text(" Пустой рукой — начать готовку.", MINT)),
                click.append(text(" На 30–80% — ускорить пустой рукой.")),
                text("Ускорить можно один раз. Друг тоже может помочь."),
                click.append(text(" Попадите по обоим ромбам", GOLD)),
                text("для мастерской подачи.", GOLD),
                click.append(text(if (builtIn) " Забрать с плиты миской," else " Забрать из котелка миской,")),
                text("с гриля или стола — пустой рукой."),
            ), WIDTH),
        ),
    )
}
