package ru.arc.garden

import net.kyori.adventure.key.Key
import net.kyori.adventure.text.Component
import net.kyori.adventure.text.JoinConfiguration
import net.kyori.adventure.text.format.TextColor
import net.kyori.adventure.text.format.TextDecoration
import org.bukkit.GameMode
import org.bukkit.entity.Player
import ru.arc.paper.menu.DialogTables
import ru.arc.paper.menu.PaperDialogActionId
import ru.arc.paper.menu.PaperDialogBody
import ru.arc.paper.menu.PaperDialogButton
import ru.arc.paper.menu.PaperDialogRuntime
import ru.arc.paper.menu.PaperDialogScreen

private const val WIDTH = 300
private const val GOLD = 0xFFD680
private const val MINT = 0x85DFC4
private const val WHITE = 0xFFFFFF
private const val GREEN = 0x9BD48D
private const val RED = 0xFF8275

private fun text(value: String, color: Int = 0xE8DFD2): Component =
    Component.text(value, TextColor.color(color)).decoration(TextDecoration.ITALIC, false)

private fun panel(vararg lines: Component) = DialogTables.filledBody(
    lines.map { listOf(it) }, null, WIDTH, listOf(1), DialogTables.PanelSkin.COCOA,
)

private fun facts(rows: List<Pair<Component, Component>>) = DialogTables.factsBody(
    rows, DialogTables.FactsLayout.ROWS, DialogTables.PanelSpec(DialogTables.PanelSkin.COCOA, WIDTH, 1, false),
)

private fun button(
    id: String, icon: KitchenIcon, caption: String, hint: String, color: Int = WHITE, width: Int = 149,
    suffix: Component? = null, close: Boolean = false, extraHint: Component? = null, action: () -> Unit,
) = PaperDialogButton(
    PaperDialogActionId.of(id), icon.label(text(caption, color), width, suffix),
    if (extraHint == null) text(hint) else text(hint).append(Component.newline()).append(extraHint), width,
    closeDialogBeforeAction = close,
) { action() }

private val BrewStation.icon get() = when (this) {
    BrewStation.KETTLE -> KitchenIcon.POT
    BrewStation.VAT -> KitchenIcon.VAT
    BrewStation.STILL -> KitchenIcon.STILL
    BrewStation.CASK -> KitchenIcon.CASK
    BrewStation.HOB, BrewStation.GRILL -> KitchenIcon.GRILL
    BrewStation.PREP -> KitchenIcon.TABLE
    BrewStation.COUNTER -> KitchenIcon.BUILDER
}

private val BrewStation.shortTitle get() = title.substringAfterLast(' ').replaceFirstChar { it.titlecase() }
private val BrewStation.cost get() = text(price.toString(), GOLD).append(text("💰", WHITE))
private val BrewRecipe.products get() = ingredients.groupingBy { it }.eachCount().entries.joinToString(" + ") { (id, count) ->
    if (count == 1) brewLabel(id) else "${brewLabel(id)} × $count"
}

private val BrewRecipe.effect get() = when {
    alcohol < 0 -> "Опьянение −${-alcohol}"
    alcohol > 0 -> "Опьянение +$alcohol"
    else -> "Без алкоголя"
}

// Keep the catalogue tied to the actual equipment rather than maintaining a second list of drinks.
private enum class Chapter(val title: String, val station: BrewStation, val route: String) {
    HOT("Только котёл", BrewStation.KETTLE, "Котёл → розлив"),
    FERMENTED("Брожение", BrewStation.VAT, "Котёл → чан → иногда бочка"),
    DISTILLED("Перегонка", BrewStation.STILL, "Котёл → чан → куб"),
    AGED("Куб и бочка", BrewStation.CASK, "Котёл → чан → куб → бочка");
}

private val BrewRecipe.chapter get() = when {
    BrewStation.VAT !in stages -> Chapter.HOT
    BrewStation.STILL !in stages -> Chapter.FERMENTED
    BrewStation.CASK !in stages -> Chapter.DISTILLED
    else -> Chapter.AGED
}

/** Only the in-world kettle supplies a start callback. Browsing and buying never create an order. */
internal class BrewBook(
    private val player: Player, private val dialogs: PaperDialogRuntime,
    private val start: ((BrewRecipe) -> Unit)? = null,
) {
    private fun show(
        id: String, title: String, body: List<PaperDialogBody>, buttons: List<PaperDialogButton> = emptyList(),
        columns: Int = 2, color: Int = GOLD, reopen: (() -> Unit)? = null,
    ) {
        val name = text(title, color)
        val screen = PaperDialogScreen(
            id = "garden.brew.$id", title = name.font(Key.key("arc:h2")), externalTitle = name,
            body = body, buttons = buttons, columns = columns,
        )
        dialogs.openInFlow(player, screen, reopen, {}, closeOnEscape(player))
    }

    private fun guideLink() = button("guide", KitchenIcon.GUIDE, "Как варить ›",
        "Золотая зона, переходы между модулями и розлив") { guide() }

    fun moduleLink(id: String = "modules") = button(id, KitchenIcon.BUILDER, "Собрать кухню ›",
        "Гарнитур для блюд и напитков. Поставьте модули в ряд или углом", GOLD) { modules() }

    fun home() {
        val chapters = Chapter.entries.map { chapter ->
            val drinks = BrewRecipe.entries.filter { it.chapter == chapter }
            button(chapter.name.lowercase(), chapter.station.icon, chapter.title,
                drinks.joinToString("\n") { it.title }, suffix = text("${drinks.size} ›", MINT)) { recipes(chapter, drinks) }
        }
        show("home", "Книга напитков", listOf(panel(
            if (start == null) text("Нажмите пустой рукой на ").append(text("медный котёл.", GOLD))
            else text("Выберите рецепт для этого котла.", GOLD),
            if (player.gameMode == GameMode.CREATIVE) text("Проба без расхода продуктов и выдачи.", MINT)
            else text("Для розлива нужна ").append(text("пустая бутылочка.", MINT)),
        )), chapters + listOf(guideLink(), moduleLink()))
    }

    private fun recipes(chapter: Chapter, drinks: List<BrewRecipe>) {
        val route = panel(text(chapter.route, MINT))
        val links = drinks.map { recipe ->
            val seconds = recipe.stages.sumOf { it.seconds }
            button(recipe.id, KitchenIcon.POT, "${recipe.title} ›",
                "${recipe.products}\n${recipe.effect} · $seconds с", tint(recipe)) { detail(recipe) }
        }
        show("chapter.${chapter.name.lowercase()}", chapter.title, listOf(route), links)
    }

    private fun tint(recipe: BrewRecipe) =
        TextColor.lerp(0.58f, TextColor.color(recipe.color), TextColor.color(WHITE)).value()

    private fun detail(recipe: BrewRecipe) {
        val seconds = recipe.stages.sumOf { it.seconds }
        val summary = panel(
            text(recipe.products, GOLD),
            text("Варка · $seconds с     ").append(text(recipe.effect, MINT)),
        )
        val steps = facts(recipe.stages.mapIndexed { index, stage ->
            text("${index + 1}. ${stage.title}", GOLD) to text(stage.action).append(text(" · ${stage.seconds} с", MINT))
        })
        val action = if (start == null) moduleLink() else button(
            "order", KitchenIcon.GRILL, "К варке ›", "Проверить состав перед началом варки", GOLD,
        ) { confirm(recipe, start) }
        show("recipe.${recipe.id}", recipe.title, listOf(summary, steps), listOf(action, guideLink()), color = tint(recipe))
    }

    private fun confirm(recipe: BrewRecipe, begin: (BrewRecipe) -> Unit) {
        val mode = player.gameMode
        val demo = mode == GameMode.CREATIVE
        val notice = if (demo) text("Проба без расхода продуктов и выдачи.", MINT)
            else text("Все продукты спишутся сразу.", GOLD)
        val confirm = button("start", KitchenIcon.ACCEPT, if (demo) "Начать пробу" else "Начать варку",
            if (demo) "Опробовать этапы без выдачи напитка" else "Использовать продукты для одной партии", GREEN, close = true,
        ) {
            if (player.gameMode == mode) begin(recipe)
            else player.sendMessage(text("Режим сменился. Откройте котёл заново.", GOLD))
        }
        val cancel = button("cancel", KitchenIcon.CANCEL, "Отмена", "Вернуться к рецепту без расхода продуктов") {
            dialogs.back(player)
        }
        show("confirm", recipe.title, listOf(panel(
            text(recipe.products, MINT), notice, text("Одновременно можно варить одну партию."),
        )), listOf(confirm, cancel))
    }

    private fun guide() {
        fun press(line: String) = GardenWaterCan.RMB.append(text(" $line"))
        val demo = player.gameMode == GameMode.CREATIVE
        val hands = PaperDialogBody(Component.join(JoinConfiguration.newlines(),
            press("Пустой рукой по котлу — к рецептам."),
            press("Метка в золотой зоне — по модулю."),
            press("Этап готов — по следующему модулю."),
            if (demo) press("На последнем модуле — завершить пробу.")
            else press("В конце — по модулю с пустой бутылочкой."),
        ), WIDTH)
        show("guide", "Как варить", listOf(
            panel(
                text("Пока идёт варка, держите руку пустой."),
                text("Точные нажатия", GOLD).append(text(" повышают качество напитка.")),
                text("Можно пропустить и дождаться конца этапа."),
            ),
            hands,
            panel(
                text("/brew info", MINT).append(text(if (demo) " — проверить опьянение." else " — найти свою партию.")),
                text("/brew quiet", MINT).append(text(" — приглушить личные эффекты.")),
            ),
        ))
    }

    private fun canTry() = player.isOnline && player.gameMode == GameMode.CREATIVE && gardenWorld(player.world)

    fun fittings(
        station: BrewStation, current: KitchenFittings, corners: Map<String, () -> Unit> = emptyMap(),
        tap: (() -> Unit)? = null, change: (KitchenFittings) -> Unit,
    ) {
        val counter = station == BrewStation.COUNTER
        val columns = if (tap != null || corners.size + (if (counter) 1 else 0) > 1) 2 else 1
        val width = if (columns == 1) 208 else 149
        val title = if (counter && current.sink) "Мойка" else station.title
        val state = panel(
            text("✔ ", GREEN).append(text(current.wall.title, MINT)).append(text("   ·   Оформление бесплатно")),
            text("Оставьте над тумбой два свободных блока."),
        )
        val adjacent = corners.entries.sortedBy { it.key }.mapIndexed { index, (caption, open) ->
            button("corner_$index", KitchenIcon.BUILDER, "$caption ›", "Оформить угловую секцию", GOLD, width, action = open)
        }
        val surface = if (!counter) null else {
            val sink = !current.sink
            button("surface", if (sink) KitchenIcon.SINK else KitchenIcon.BUILDER,
                if (sink) "Установить мойку" else if (columns == 1) "Вернуть столешницу" else "Снять мойку",
                if (sink) "Врезать мойку в столешницу" else "Убрать мойку, сохранив верх", MINT, width, close = true,
                extraHint = GardenWaterCan.RMB.append(text(" Пустой рукой — струя.")),
            ) { change(current.copy(sink = sink)) }
        }
        val options = buildList {
            addAll(adjacent)
            if (surface != null && adjacent.size < 2) {
                // Leave the left or right slot for the corresponding neighbour.
                add(if ("Угол слева" in corners) 1 else 0, surface)
            }
            if (tap != null && current.sink) {
                add(button("tap", KitchenIcon.SINK, "Кран", "Открыть или закрыть воду", MINT, width,
                    close = true, action = tap))
            }
            // The installed upper unit is shown above. Offer only different finishes.
            for (wall in KitchenWall.entries) {
                if (wall == current.wall) continue
                val (icon, hint) = when (wall) {
                    KitchenWall.NONE -> KitchenIcon.CANCEL to "Снять навесную секцию"
                    KitchenWall.CUPBOARD -> KitchenIcon.CASK to "Повесить шкаф над тумбой"
                    KitchenWall.DRYER -> KitchenIcon.VAT to "Повесить сушилку для посуды"
                    KitchenWall.SPICES -> KitchenIcon.POT to "Добавить полку с пряностями"
                    KitchenWall.HERBS -> KitchenIcon.HERBS to "Повесить полку с зеленью"
                }
                add(button(wall.name.lowercase(), icon, wall.title, hint, width = width, close = true) {
                    change(current.copy(wall = wall))
                })
            }
            if (surface != null && adjacent.size == 2) add(surface)
        }
        show("fittings", title, listOf(state), options, columns = columns)
    }

    fun modules(notice: Component? = null) {
        val demo = canTry()
        val buy = canBuyGardenService(player)
        val options = text("Полки для всех тумб · Мойка для столешницы", MINT)
        val plan = panel(
            if (demo || buy) text("Ставьте тумбы ").append(text("бок к боку", GOLD)).append(text(" в ряд или углом."))
            else options,
            notice ?: when {
                demo -> text("Проба · Полки и мойка для столешницы.", MINT)
                buy -> options
                else -> text("Покупка в режиме выживания в мирах огорода.", GOLD)
            },
        )
        val (food, drinks) = BrewStation.entries.partition { it.kitchen != null || it == BrewStation.COUNTER }
        val stations = (0 until maxOf(food.size, drinks.size)).flatMap { i -> listOfNotNull(food.getOrNull(i), drinks.getOrNull(i)) }
        val body = if (demo || buy) listOf(plan, PaperDialogBody(fittingsGesture, WIDTH))
            else listOf(plan, facts(stations.map { text(it.title) to it.cost }))
        val links = if (!demo && !buy) emptyList() else stations.map { station ->
            val hint = when {
                station == BrewStation.COUNTER -> "В углу повернётся сама\nМойка по выбору"
                station.kitchen != null -> "Цельтесь в ромбы · ${station.seconds} с"
                else -> "${station.action} · ${station.seconds} с"
            }
            val next = if (demo) "Взять для пробы" else "Перейти к покупке"
            button(station.name.lowercase(), station.icon, station.shortTitle, "${station.title}\n$hint\n$next",
                suffix = if (demo) text("Взять", MINT) else station.cost,
            ) {
                when {
                    demo && canTry() -> giveDemo(station)
                    buy && canBuyGardenService(player) -> buyStation(player, dialogs, station)
                    else -> modules()
                }
            }
        }
        show("modules", "Собрать кухню", body, links, reopen = { modules() })
    }

    private fun giveDemo(station: BrewStation) {
        val slot = FurnitureSlot.find(player, BrewBlocks.demoItem(station))
            ?: return modules(text("Освободите место в инвентаре.", RED))
        player.inventory.setItem(slot.index, slot.after)
        modules(text("${station.title} · В инвентаре", GREEN))
    }
}
