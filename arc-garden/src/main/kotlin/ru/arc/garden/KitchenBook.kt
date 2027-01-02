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
import ru.arc.paper.menu.PaperDialogNavigation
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
    SEARCH(0x10A022, 17), MASTER(0x10A001, 17), TRAY(0x10A01E, 17),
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

private fun link(
    id: String, icon: KitchenIcon, label: Component, hint: String, width: Int = BUTTON, action: () -> Unit,
) = PaperDialogButton(
    PaperDialogActionId.of(id), icon.label(label.append(text(" ›", WHITE)), width), text(hint), width,
) { action() }

private val KitchenStation.icon get() = when (this) {
    KitchenStation.POT -> KitchenIcon.POT
    KitchenStation.GRILL -> KitchenIcon.GRILL
    KitchenStation.TABLE -> KitchenIcon.TABLE
}

private val KitchenRecipe.seconds get() = stages.sumOf { it.seconds }

// The complete name stays on the card and in its tooltip. A two-column button has 115 px after the icon.
private val KitchenRecipe.caption get() = when (this) {
    KitchenRecipe.EGG_DROP_SOUP -> "Яичный суп"
    KitchenRecipe.CHERRY_TOAST -> "Тост с вишней"
    KitchenRecipe.GRILLED_SUNFISH -> "Рыба-луна"
    KitchenRecipe.PEPPER_SOUP -> "Суп из перцев"
    KitchenRecipe.SALMON_TOAST -> "Тост из Пустоты"
    KitchenRecipe.SHCHI -> "Капустные щи"
    KitchenRecipe.SARDINE_SANDWICH -> "Сэндвич с сардиной"
    KitchenRecipe.STUFFED_PEPPER -> "Перец с начинкой"
    KitchenRecipe.VARENYKY -> "Вареники"
    KitchenRecipe.OCTOPUS_BURGER -> "Морской бургер"
    KitchenRecipe.BRUSCHETTA -> "Брускетта"
    KitchenRecipe.PINK_SALAD -> "Розовый риф"
    else -> title
}

private enum class ProductGroup(val title: String, val icon: KitchenIcon) {
    FISH("Улов", KitchenIcon.POT), HARVEST("Урожай", KitchenIcon.HERBS), PANTRY("Бакалея", KitchenIcon.SHOP)
}

private fun productGroup(id: String) = when {
    kitchenFishLabel(id) != null -> ProductGroup.FISH
    id in GardenRules.crops -> ProductGroup.HARVEST
    else -> ProductGroup.PANTRY
}

private fun products(ids: List<String>, selected: Collection<String> = emptyList()): Component =
    Component.join(JoinConfiguration.separator(text(" + ")), ids.map { id ->
        if (id in selected) text(kitchenLabel(id), GREEN) else text(kitchenLabel(id))
    })

// Compact /privat panorama. This ArcCore version exposes decoration slots but no village helper.
private fun village(slot: String): PaperDialogButton {
    val bottom = text(Character.toString(0xF2003), 0).font(Key.key("arc:pylon"))
    val matte = text(Character.toString(0xF5015), 0).font(Key.key("arc:skills"))
    val scene = DialogDecoration.library().buttonLabel(BUTTON) {
        at(-2, bottom, 87)
        at(BUTTON - 88, bottom, 87)
        at(-2, matte, 142)
        at(BUTTON - 143, matte, 142)
        at((BUTTON - 143) / 2 - 1, DialogDecoration.Glyph(0xF9091, 142))
    }.shadowColor(ShadowColor.none())
    return PaperDialogButton.decoration(PaperDialogActionId.of("fill_$slot"), scene, BUTTON)
}

private fun control(key: String, fallback: String, glyph: String) = Component.translatable(
    "arc.ui.control.$key", fallback, text(glyph, WHITE).font(Style.DEFAULT_FONT).decoration(TextDecoration.BOLD, false),
)

private val shift = control("shift", "Shift", "\uE53D")
private val shiftRight get() = shift.append(text(" + ")).append(GardenWaterCan.RMB)
internal val fittingsGesture get() = shiftRight.append(text(" Пустой рукой по низу своей тумбы."))

/** Reading recipes keeps the original visit and never reserves items or starts a batch. */
internal fun kitchenBook(
    player: Player, dialogs: PaperDialogRuntime, station: KitchenStation? = null, selected: List<String> = emptyList(),
    brewing: Boolean = true, builtIn: Boolean = false,
) {
    val book = KitchenBook(player, dialogs, brewing, builtIn)
    if (station == null) book.home() else book.station(station, selected)
}

private class KitchenBook(
    private val player: Player, private val dialogs: PaperDialogRuntime,
    private val brewing: Boolean, private val builtIn: Boolean,
) {
    private val cooked = KitchenReceipt.cooked(player)

    private fun fixture(station: KitchenStation): GardenFixture =
        if (builtIn) BrewStation.entries.single { it.kitchen == station } else station

    private fun show(screen: PaperDialogScreen) =
        dialogs.openInFlow(player, screen, null, {}, closeOnEscape(player))

    private fun controls() = link("controls", KitchenIcon.GUIDE, text("Как готовить", WHITE),
        "Выбор продуктов, помощь друга и мастерская подача") { guide() }

    private fun trayLink(width: Int = BUTTON) = link("tray", KitchenIcon.TRAY, text("Поднос и подача", WHITE),
        "Как перенести блюдо на следующий станок и забрать порцию", width) { trayGuide() }

    fun home() {
        val stations = KitchenStation.entries.map { item ->
            val recipes = item.matches(emptyList())
            val examples = recipes.sortedByDescending { it.name in cooked }.take(3)
                .joinToString("\n") { if (it.name in cooked) "✔ ${it.title}" else it.title }
            link(item.name.lowercase(), item.icon, text(item.title, WHITE),
                "Начните здесь · ${recipes.size} блюд\n$examples") { station(item, emptyList()) }
        }
        val search = link("products", KitchenIcon.SEARCH, text("Подбор блюда", MINT),
            "Найти блюдо по продукту или эффекту") { groups() }
        val advanced = link("advanced", KitchenIcon.MASTER, text("Сложные блюда", MINT),
            "Рецепты на два и три этапа с переносом на подносе") {
            val meals = KitchenRecipe.entries.filter { it.stages.size > 1 }.sortedByDescending { it.stages.size }
            paged("advanced", "Сложные блюда", meals, panel(
                text("Два или три этапа · ").append(text("${meals.size} блюд", MINT)),
                text("Между этапами перенесите блюдо на подносе."),
            )) { recipeLink(it) }
        }
        val drinks = if (!brewing) emptyList() else {
            val book = BrewBook(player, dialogs)
            listOf(
                link("brew", KitchenIcon.POT, text("Напитки", GOLD), "Рецепты напитков и этапы варки") { book.home() },
                book.moduleLink("brew_modules"),
            )
        }
        val tray = kitchenTray(player)
        val title = text("Кухня", GOLD)
        show(PaperDialogScreen(
            id = "garden.kitchen", title = title.font(Key.key("arc:h2")), externalTitle = title, columns = 2,
            body = listOf(panel(
                text("Приготовлено блюд · ").append(text("${cooked.size} / ${KitchenRecipe.entries.size}", GREEN)),
                if (brewing) text("У гарнитура и походной мебели одни рецепты.")
                else text("Мебель можно купить на странице рецептов."),
                tray?.let { text("На подносе · ").append(text(it.recipe.title, GOLD)) },
                tray?.next?.let { text("Дальше · ${it.title} · Этап ${tray.stage + 2} / ${tray.recipe.stages.size}", MINT) },
            )),
            buttons = stations + controls() + search + advanced + drinks,
        ))
    }

    fun station(station: KitchenStation, selected: List<String>, page: Int = 0) {
        val fixture = fixture(station)
        val recipes = station.matches(selected)
        val price = text(fixture.price.toString(), GOLD).append(text("💰", WHITE))
        val buy = if (!canBuyGardenService(player)) null else link(
            "buy", KitchenIcon.SHOP, text("Купить за ", GOLD).append(price), "${fixture.title} · Подтвердить покупку на следующей странице",
        ) {
            if (canBuyGardenService(player)) buyStation(player, dialogs, fixture)
            else this.station(station, selected, page)
        }
        val summary = panel(
            if (selected.isNotEmpty()) text("✔ Выбрано · ", GREEN).append(products(selected, selected))
            else text("${station.action} · ${station.seconds} с", MINT).append(text("  ·  Рецептов · ${recipes.size}")),
            when {
                recipes.isEmpty() -> text("Нет совпадений. Сбросьте выбор на станке.", GOLD)
                player.gameMode == GameMode.CREATIVE -> text("В творческом режиме нет расхода и выдачи.")
                buy != null -> text("На порцию нужен один продукт каждого вида.")
                else -> null
            },
            if (buy == null) price.append(text(" · Покупка в режиме выживания")) else null,
            if (buy == null) text("в обычном мире или в мире новых биомов.") else null,
        )
        paged(station.name.lowercase(), fixture.title, recipes, summary, page, listOf(controls(), buy ?: village("buy"))) {
            recipeLink(it, selected)
        }
    }

    private fun groups() {
        val all = KitchenRecipe.entries.flatMap { it.ingredients }.distinct().sortedBy(::kitchenLabel)
        val groups = ProductGroup.entries.map { group ->
            val items = all.filter { productGroup(it) == group }
            val id = group.name.lowercase()
            link(id, group.icon, text(group.title, WHITE), items.take(5).joinToString(", ", transform = ::kitchenLabel), 202) {
                paged("products.$id", group.title, items, panel(
                    text("Выберите продукт, чтобы найти рецепты."),
                    text("Продуктов в разделе · ${items.size}", MINT),
                )) { ingredient ->
                    val meals = KitchenRecipe.entries.filter { ingredient in it.ingredients }
                    val name = kitchenLabel(ingredient)
                    link("product_$ingredient", group.icon, text(name, WHITE), "Блюд с этим продуктом · ${meals.size}") {
                        paged("ingredient.$ingredient", name, meals, panel(
                            text("Подходящих блюд · ").append(text(meals.size.toString(), MINT)),
                            text("Значок блюда показывает первый станок."),
                        )) { recipeLink(it, listOf(ingredient)) }
                    }
                }
            }
        }
        val effects = link("by_effect", KitchenIcon.MASTER, text("По эффекту", MINT),
            "Найти блюдо для добычи, плавания, путешествий и не только", 202) { effectIndex() }
        article("products", "Подбор блюда", listOf(panel(
            text("Что есть под рукой?", GOLD),
            text("Выберите продукт или нужный эффект."),
        )), groups + effects, 1)
    }

    private fun effectIndex() {
        val buttons = KitchenEffect.entries.map { effect ->
            val id = effect.name.lowercase()
            val meals = KitchenRecipe.entries.filter { effect in it.benefits(0).effects }
            link(id, KitchenIcon.POT, text(effect.title, WHITE), "Блюд с этим эффектом · ${meals.size}") {
                paged("effect.$id", effect.title, meals, panel(
                    text("Подходящих блюд · ").append(text(meals.size.toString(), MINT)),
                    text("Значок блюда показывает первый станок."),
                )) { recipeLink(it) }
            }
        }
        article("by_effect", "По эффекту", listOf(panel(
            text("Выберите нужный эффект.", GOLD),
            text("Блюда в три этапа дают сразу два эффекта."),
        )), buttons)
    }

    /** Keep one screen identity while paging so Esc returns to the preceding chapter. */
    private fun <T> paged(
        id: String, title: String, items: List<T>, summary: PaperDialogBody, page: Int = 0,
        actions: List<PaperDialogButton> = emptyList(), entry: (T) -> PaperDialogButton,
    ) {
        val size = if (actions.isNotEmpty() && player.gameMode == GameMode.CREATIVE) 4 else 8 - actions.size
        val last = (items.size - 1).coerceAtLeast(0) / size
        val buttons = items.drop(page * size).take(size).map(entry)
        val rowEnd = if (buttons.size % 2 == 0) emptyList() else listOf(village("row"))
        val heading = if (last == 0) title else "$title · ${page + 1} / ${last + 1}"
        val screen = PaperDialogScreen(
            id = "garden.kitchen.$id", title = text(heading, GOLD), columns = 2,
            body = listOf(summary), buttons = buttons + rowEnd + actions,
        )
        if (last == 0) return show(screen)
        fun turn(action: String, target: Int) = PaperDialogButton(
            PaperDialogActionId.of(action), Component.empty(), text("Страница ${target + 1} из ${last + 1}"), BUTTON,
        ) { paged(id, title, items, summary, target, actions, entry) }
        show(PaperDialogNavigation.bottom(screen,
            if (page == 0) village("previous")
            else PaperDialogNavigation.previous(turn("previous", page - 1), text("Предыдущая страница")),
            if (page == last) village("next")
            else PaperDialogNavigation.next(turn("next", page + 1), text("Следующая страница")),
        ))
    }

    private fun recipeLink(recipe: KitchenRecipe, selected: List<String> = emptyList()): PaperDialogButton {
        val known = recipe.name in cooked
        val ingredients = recipe.ingredients.joinToString(" + ", transform = ::kitchenLabel)
        val path = recipe.stages.joinToString(" → ") { fixture(it).title }
        return link("dish_${recipe.name.lowercase()}", recipe.station.icon, text(recipe.caption, if (known) GREEN else WHITE),
            (if (known) "✔ " else "") + "${recipe.title}\n$ingredients\n$path · ${recipe.seconds} с") {
            detail(recipe, selected)
        }
    }

    private fun detail(recipe: KitchenRecipe, selected: List<String>) {
        val known = recipe.name in cooked
        val ingredients = products(recipe.ingredients, selected)
        val lines = if ((DialogTextLayout.naturalWidth(ingredients) ?: Int.MAX_VALUE) <= 248) listOf(ingredients)
            else recipe.ingredients.chunked(2).map { products(it, selected) }
        val steps = recipe.stages.mapIndexed { i, station ->
            text("${i + 1}. ${fixture(station).title}", MINT) to text("${station.action} · ${station.seconds} с")
        }
        val serving = when {
            player.gameMode == GameMode.CREATIVE -> "Проба без расхода продуктов и выдачи."
            recipe.stages.last() == KitchenStation.POT -> "Забрать пустой миской"
            else -> "Забрать пустой рукой"
        }
        val grades = listOf(0, 1, recipe.stages.size * KitchenBeat.entries.size).map { recipe.benefits(it) }
        val effects = text(grades.first().effects.joinToString("  ·  ") { "${it.title} I" }, GOLD)
        val duration = grades.joinToString(" / ") { it.minutes.toString() }
        val benefitLink = link("effects", KitchenIcon.MASTER, text("Эффекты блюда", MINT),
            "Как попадания по ромбам и качество урожая влияют на длительность") {
            benefits(recipe, effects, grades)
        }
        article("recipe.${recipe.name.lowercase()}", recipe.title, listOf(
            panel(*lines.toTypedArray(),
                text("${recipe.seconds} с  ·  $serving", MINT), effects,
                text("$duration мин").append(text("  ·  По числу попаданий")),
            ),
            DialogTables.factsBody(steps, DialogTables.FactsLayout.ROWS,
                DialogTables.PanelSpec(DialogTables.PanelSkin.EVERGREEN, WIDTH, 1, false)),
        ), listOf(if (steps.size == 1) controls() else trayLink(), benefitLink), color = if (known) GREEN else GOLD)
    }

    private fun benefits(recipe: KitchenRecipe, effects: Component, grades: List<KitchenBenefits>) {
        val maximum = recipe.stages.size * KitchenBeat.entries.size
        val marks = listOf("0", if (maximum == 2) "1" else "1–${maximum - 1}", maximum.toString())
        val rows = grades.mapIndexed { i, grade ->
            text(grade.grade, MINT) to text("${marks[i]} из $maximum  ·  ${grade.minutes} мин")
        }
        fun bonus(quality: Int) = recipe.benefits(0, quality).minutes - grades.first().minutes
        article("effects.${recipe.name.lowercase()}", "Эффекты блюда", listOfNotNull(
            panel(text(recipe.title, GOLD), effects, text("Попадания по ромбам на всех этапах")),
            DialogTables.factsBody(rows, DialogTables.FactsLayout.ROWS,
                DialogTables.PanelSpec(DialogTables.PanelSkin.EVERGREEN, WIDTH, 1, false)),
            if (recipe.maxQuality > 0) panel(
                text(if ("apple" in recipe.ingredients) "Лучший плод, кроме обычного яблока." else "Учитывается только лучший плод."),
                text("Серебро +${bonus(1)} мин  ·  Золото +${bonus(2)} мин", MINT),
            ) else null,
        ))
    }

    private fun article(
        id: String, title: String, body: List<PaperDialogBody>, buttons: List<PaperDialogButton> = emptyList(),
        columns: Int = 2, color: Int = GOLD,
    ) {
        val name = text(title, color)
        show(PaperDialogScreen(
            id = "garden.kitchen.$id", title = name.font(Key.key("arc:h2")), externalTitle = name,
            body = body, buttons = buttons, columns = columns,
        ))
    }

    private fun guide() {
        val right = GardenWaterCan.RMB
        val click = if (builtIn) right else control("lmb", "ЛКМ", "\uE53B").append(text(" или ")).append(right)
        val reset = if (builtIn) shiftRight else shift.append(text(" + (")).append(click).append(text(")"))
        article("controls", "Как готовить", listOf(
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
                click.append(text(" Для мастерской подачи попадите", GOLD)),
                text("по обоим ромбам на каждом этапе.", GOLD),
            ), WIDTH),
        ), listOf(trayLink(202)), 1)
    }

    private fun trayGuide() {
        val right = GardenWaterCan.RMB
        article("tray", "Поднос и подача", listOf(
            panel(
                text("Между этапами блюдо ждёт на личном подносе.", GOLD),
                text("В выживании оно сохранится после выхода."),
                text("В творческом режиме — до выхода, без выдачи."),
            ),
            PaperDialogBody(Component.join(JoinConfiguration.newlines(),
                text("Когда этап завершён", MINT),
                right.append(text(" Пустой рукой по текущему станку.")),
                text("Блюдо перейдёт на поднос."),
                right.append(text(" Пустой рукой по следующему")),
                text("свободному станку — продолжить."),
                text("После последнего этапа", MINT),
                right.append(text(if (builtIn) " Забрать с плиты миской," else " Забрать из котелка миской,")),
                text("с гриля или стола — пустой рукой."),
            ), WIDTH),
        ))
    }
}
