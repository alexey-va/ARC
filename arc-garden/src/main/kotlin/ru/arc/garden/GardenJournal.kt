package ru.arc.garden

import net.kyori.adventure.text.Component
import net.kyori.adventure.text.format.TextColor
import net.kyori.adventure.text.format.TextDecoration
import net.luckperms.api.LuckPerms
import org.bukkit.entity.Player
import org.bukkit.plugin.java.JavaPlugin
import ru.arc.paper.menu.DialogDecoration
import ru.arc.paper.menu.DialogTables
import ru.arc.paper.menu.PaperDialogActionId
import ru.arc.paper.menu.PaperDialogBody
import ru.arc.paper.menu.PaperDialogButton
import ru.arc.paper.menu.PaperDialogInputId
import ru.arc.paper.menu.PaperDialogNavigation
import ru.arc.paper.menu.PaperDialogRuntime
import ru.arc.paper.menu.PaperDialogScreen
import ru.arc.paper.menu.PaperDialogTextInput

private const val GREEN = 0x9BD48D
private const val GOLD = 0xF4D87A
private const val MINT = 0x85DFC4
private const val PURPLE = 0xC4ABFF
private const val BLUE = 0x86DCF1
private const val WHITE = 0xFFFFFF
private const val WARM = 0xE8DFD2
private const val RED = 0xFF6B61
private const val WIDTH = 314
private const val BUTTON = 151

private fun text(value: String, color: Int = WARM): Component =
    Component.text(value, TextColor.color(color)).decoration(TextDecoration.ITALIC, false)

private fun panel(vararg rows: Component) = DialogTables.filledBody(
    rows.map { listOf(it) }, null, WIDTH, listOf(1), DialogTables.PanelSkin.EVERGREEN,
)

private typealias GardenPage = GardenPages.() -> PaperDialogScreen

internal class GardenJournal(
    plugin: JavaPlugin,
    private val discoveries: (Player) -> Set<String>,
    private val heldVariety: (Player) -> String? = { null },
    private val rename: (Player, String, String) -> Boolean = { _, _, _ -> false },
    private val worker: GardenerService? = null,
    private val brewing: Boolean = true,
) : AutoCloseable {
    private val dialogs = PaperDialogRuntime(plugin)

    fun open(player: Player) {
        dialogs.beginFlow(player)
        cover(player)
    }

    fun kitchen(
        player: Player, station: KitchenStation? = null, selected: List<String> = emptyList(), builtIn: Boolean = false,
    ) {
        dialogs.beginFlow(player)
        kitchenBook(player, dialogs, station, selected, brewing, builtIn)
    }

    fun brew(player: Player, start: ((BrewRecipe) -> Unit)? = null) {
        if (!brewing) return
        dialogs.beginFlow(player)
        BrewBook(player, dialogs, start).home()
    }

    fun fittings(
        player: Player, station: BrewStation, current: KitchenFittings,
        corners: Map<String, () -> Unit>, tap: (() -> Unit)?, change: (KitchenFittings) -> Unit,
    ) {
        if (!brewing) return
        dialogs.beginFlow(player)
        BrewBook(player, dialogs).fittings(station, current, corners, tap, change)
    }

    fun trophy(player: Player, ingredient: KitchenIngredient, accept: () -> Unit) =
        confirmTrophy(player, dialogs, ingredient, accept)

    fun gardener(player: Player) {
        dialogs.beginFlow(player)
        worker?.let { gardenerBook(player, dialogs, it) }
    }

    private fun cover(player: Player): Unit = show(player) {
        home(heldVariety(player), { kitchenBook(player, dialogs, brewing = brewing) }, {
            worker?.let { gardenerBook(player, dialogs, it) }
        }) { expected ->
            if (heldVariety(player) == expected) nameVariety(player, expected, dialogs, rename)
            else cover(player)
        }
    }

    private fun show(player: Player, page: GardenPage) {
        val seconds = GROWTH_SECONDS.takeIf { gardenWorld(player.world) }
        val pages = GardenPages(gardenCrops(), discoveries(player), canShop(player), seconds) { show(player, it) }
        dialogs.openInFlow(player, pages.page(), { show(player, page) }, {}, closeOnEscape(player))
    }

    override fun close() = dialogs.close()
}

internal fun closeOnEscape(player: Player) =
    player.server.pluginManager.isPluginEnabled("LuckPerms") &&
        player.server.servicesManager.load(LuckPerms::class.java)?.userManager?.getUser(player.uniqueId)
            ?.cachedData?.metaData?.getMetaValue("arc-menu-escape") == "close"

private fun canShop(player: Player) =
    player.server.pluginManager.isPluginEnabled("EconomyShopGUI-Premium") &&
        player.hasPermission("economyshopgui.shop") &&
        (player.hasPermission("economyshopgui.shop.all") || player.hasPermission("economyshopgui.shop.farming"))

/** Bind all retries to the original seed. Back re-reads the held item and its new name. */
internal fun nameVariety(
    player: Player, before: String, dialogs: PaperDialogRuntime, rename: (Player, String, String) -> Boolean,
) {
    val slot = player.inventory.heldItemSlot
    val seed = player.inventory.itemInMainHand.clone()
    val key = PaperDialogInputId.of("variety")
    fun form(draft: String, error: String? = null) {
        val screen = PaperDialogScreen(
            id = "garden.rename", title = text("Назвать сорт", PURPLE),
            body = listOfNotNull(
                error?.let { PaperDialogBody(text(it, RED), WIDTH) },
                panel(
                    text("От 2 до 22 знаков. Начните с буквы."),
                    text("Подойдут русские и латинские буквы, цифры,"),
                    text("пробелы и дефис. В конце — буква или цифра."),
                ),
            ),
            inputs = listOf(PaperDialogTextInput(key, text("Название сорта"), draft.take(22), 230, 22)),
            buttons = listOf(PaperDialogButton(PaperDialogActionId.of("save"), text("Сохранить название", GREEN),
                text("Изменить название сорта в основной руке"), 200) { click ->
                val value = click.text(key).orEmpty()
                when {
                    player.inventory.heldItemSlot != slot || !seed.isSimilar(player.inventory.itemInMainHand) ->
                        form(value, "Верните исходный предмет в ту же ячейку.")
                    value.length > 22 || !GardenVariety.validName(value.trim()) ->
                        form(value, "Проверьте длину и символы в названии.")
                    !rename(player, before, value) -> form(value, "Не удалось назвать сорт. Проверьте предмет в руке.")
                    else -> dialogs.back(player)
                }
            }),
        )
        dialogs.openInFlow(player, screen, null, {}, closeOnEscape(player))
    }
    form(before)
}

internal data class GardenCrop(
    val id: String, val label: String, val seed: String, val points: Int, val repeatPoints: Int?,
)

private data class GardenBookEntry(val id: String, val label: String, val seed: String)

private val plants = buildList {
    fun plant(id: String, label: String, seed: String) { add(GardenBookEntry(id, label, seed)) }
    GardenSpecies.entries.forEach { plant(it.id, it.label, it.seedTitle) }
    plant("apple", "Яблоня", "Обычное яблоко")
    plant("grape", "Виноград", "Семена винограда")
    plant("pitaya", "Питайя", "Семена питайи")
    plant("tomato", "Томат", "Семена томата")
    plant("pepper", "Перец", "Семена перца")
    plant("cabbage", "Капуста", "Семена капусты")
    plant("chinese_cabbage", "Пекинская капуста", "Семена пекинской капусты")
    plant("eggplant", "Баклажан", "Семена баклажана")
    plant("garlic", "Чеснок", "Семена чеснока")
    plant("hop", "Хмель", "Семена хмеля")
    plant("corn", "Кукуруза", "Семена кукурузы")
    plant("pineapple", "Ананас", "Семена ананаса")
}

internal fun gardenPlantLabel(id: String): String? = plants.firstOrNull { it.id == id }?.label

internal fun gardenCrops() = plants.map { plant ->
    val rule = GardenRules.crops.getValue(plant.id)
    GardenCrop(plant.id, plant.label, plant.seed, rule.max, rule.repeat?.let { rule.max - it })
}

internal class GardenPages(
    private val crops: List<GardenCrop>,
    private val discoveries: Set<String>,
    private val hasShop: Boolean,
    private val stepSeconds: Long? = null,
    private val visit: (GardenPage) -> Unit,
) {
    private val count = crops.count { it.id in discoveries }

    // The full-strength red particle color is hard to read on the dark panel.
    private val GardenSpecies.ink: Int get() = TextColor.lerp(0.25f, TextColor.color(rgb), TextColor.color(WHITE)).value()

    private fun progress() = if (crops.isEmpty()) null else DialogDecoration.library().progressBody(
        text("Открыто культур"), count.toDouble(), crops.size.toDouble(),
        text("$count / ${crops.size}", GREEN), WIDTH, crops.size, DialogDecoration.ProgressColor.MINT,
    )

    private fun link(id: String, label: String, hint: String, color: Int = WHITE, page: GardenPage) =
        PaperDialogButton(PaperDialogActionId.of(id), text("$label ›", color), text(hint), BUTTON) { visit(page) }

    private fun shop() = if (!hasShop || crops.isEmpty()) null else PaperDialogButton(
        PaperDialogActionId.of("shop"), text("В магазин ›", GOLD), text("Открыть «Фермерство» в /shop"), BUTTON,
        closeDialogBeforeAction = true,
    ) { if (canShop(it.player)) it.player.performCommand("shop Farming") }

    private fun article(
        id: String, title: String, color: Int, body: List<PaperDialogBody>, vararg links: PaperDialogButton?,
    ) = PaperDialogScreen(
        id = "garden.$id", title = text(title, color), body = body, columns = 2, buttons = links.filterNotNull(),
    )

    fun home(
        held: String?, kitchen: () -> Unit = {}, gardener: () -> Unit = {}, edit: (String) -> Unit,
    ): PaperDialogScreen {
        val advice = when {
            crops.isEmpty() -> panel(
                text("Список растений временно недоступен.", GOLD),
                text("Загляните в книгу чуть позже."),
            )
            held != null -> panel(
                text("Ваш сорт ").append(text("«$held»", PURPLE)),
                text("Имя можно изменить до посадки или продажи."),
            )
            count == 0 -> panel(
                text("Купите грядку и семена в ").append(text("/shop Farming", GOLD)).append(text(".")),
                text("ПКМ сверху", MINT).append(text(" по грядке с водой, потом с семенами.")),
            )
            else -> panel(
                text("Опылите ").append(text("клубнику, голубику или вишню", GREEN)).append(text(".")),
                text("Возьмите ").append(text("секатор", GOLD)).append(text(" до сбора плодов.")),
            )
        }
        return article("home", "Садовая книга", GREEN, listOfNotNull(advice, progress()),
            held?.let { PaperDialogButton(PaperDialogActionId.of("rename"), text("Назвать сорт ›", 0xC4A7E7),
                text("Имя сохранится на предмете в основной руке"), BUTTON) { edit(held) } },
            link("start", "Первая грядка", "От покупки семян до первого урожая", GREEN) { start() },
            link("catalog", "Энциклопедия", "Что посадить и как собрать урожай", GREEN) { catalog(0) },
            link("breeding", "Селекция", "Как вывести и сохранить свой сорт", PURPLE) { breeding() },
            link("tools", "Инструменты", "Что взять в руку и куда нажать", MINT) { tools() },
            link("care", "Полив и уход", "Что делать, если рост остановился", BLUE) { care() },
            link("trade", "Торговля", "Плоды для Матео и сорта для игроков", GOLD) { trade() },
            PaperDialogButton(PaperDialogActionId.of("kitchen"), text("Кухня ›", GOLD),
                text("Рецептов · ${KitchenRecipe.entries.size} · Подбор по продукту и эффекту"), BUTTON) { kitchen() },
            PaperDialogButton(PaperDialogActionId.of("gardener"), text("Садовник ›", GREEN),
                text("Нанять помощника и выбрать место на ферме"), BUTTON) { gardener() },
        )
    }

    private fun start(): PaperDialogScreen = article("start", "Первая грядка", GREEN, listOf(
        panel(
            text("Выживание · Обычный мир и мир новых биомов."),
            text("В креативе работают все приёмы садовода.", GREEN),
        ),
        steps(
            text("/shop Farming", GOLD).append(text(" · На второй странице купите грядку и семена клубники.")),
            text("Поставьте грядку там, где можете строить."),
            text("ПКМ по грядке", MINT).append(text(" с ведром воды. Затем нажмите ПКМ семенами по верху грядки.")),
            text("Когда ягоды созреют, нажмите ").append(text("ПКМ пустой рукой", MINT)).append(text(". Куст снова даст урожай.")),
        ),
    ), shop(), link("care", "Полив и уход", "Как поддерживать влажность", BLUE) { care() })

    private fun steps(vararg lines: Component) = DialogDecoration.library().stepsBody(
        lines.map { DialogDecoration.Step(DialogDecoration.StepState.PENDING, it) }, WIDTH,
    )

    private fun facts(vararg pairs: Pair<String, Component>) = DialogTables.factsBody(
        pairs.map { text(it.first) to it.second }, DialogTables.FactsLayout.ROWS,
        DialogTables.PanelSpec(DialogTables.PanelSkin.EVERGREEN, WIDTH, 1, true),
    )

    private fun catalog(requested: Int): PaperDialogScreen {
        val pages = crops.chunked(6)
        if (pages.isEmpty()) return article("catalog", "Энциклопедия", GREEN,
            listOf(panel(text("Список растений пока недоступен."))))
        val page = requested.coerceIn(pages.indices)
        val screen = PaperDialogScreen(
            id = "garden.catalog", title = text("Энциклопедия · ${page + 1} / ${pages.size}", GREEN),
            body = listOfNotNull(progress(), panel(
                if (count == crops.size) text("Вы открыли все культуры. Пора вывести свой сорт.", GREEN)
                else text("Посадите культуру, чтобы открыть её в книге."),
            )),
            columns = 2,
            buttons = pages[page].map { crop ->
                val known = crop.id in discoveries
                val name = if (known) "✔ ${crop.label}" else crop.label
                val tip = if (known) "Открыто" else "Для посадки"
                link("crop_${crop.id}", name, "$tip · ${crop.seed}", if (known) GREEN else WHITE) { detail(crop.id) }
            },
        )
        fun pager(id: String, index: Int) = PaperDialogButton(
            PaperDialogActionId.of(id), Component.empty(), text("Страница ${index + 1} из ${pages.size}"), BUTTON,
        ) { visit { catalog(index) } }
        return PaperDialogNavigation.bottom(screen,
            if (page == 0) null else PaperDialogNavigation.previous(pager("previous", page - 1), text("Предыдущая страница")),
            if (page == pages.lastIndex) null else PaperDialogNavigation.next(pager("next", page + 1), text("Следующая страница")),
        )
    }

    private fun detail(id: String): PaperDialogScreen {
        val crop = crops.firstOrNull { it.id == id } ?: return catalog(0)
        val species = GardenSpecies.find(id)
        val status = if (id in discoveries) text("Открыто", GREEN) else text("Ещё не открыто", GOLD)
        val harvest = if (species != null) {
            val seed = if (species == GardenSpecies.STRAWBERRY) "семя" else "саженец"
            val ordinary = if (species == GardenSpecies.STRAWBERRY) "обычное семя" else "обычный саженец"
            panel(
                text("ПКМ пустой рукой", MINT).append(text(" · Снять плод и сохранить сорт.")),
                text("Секатор", GOLD).append(text(" · Срежьте $seed вместо плода у зрелого опылённого или сортового растения.")),
                text("ЛКМ удалит растение.", RED).append(text(" Со спелого вы получите плод и $ordinary без сорта.")),
            )
        } else panel(
            text("ПКМ пустой рукой", MINT).append(text(" по спелому растению.")),
            text(when (id) {
                "apple" -> "Для новой посадки оставьте одно яблоко."
                "tomato" -> "Иногда вырастает золотой томат. Семечко можно посадить снова."
                else -> "Оставьте семечко из урожая для новой посадки."
            }),
        )
        val rows = buildList {
            add("В книге" to status)
            add("Для посадки" to text(crop.seed, GOLD))
            add("До урожая" to text(growth(crop.points), GREEN))
            crop.repeatPoints?.let { add("После сбора" to text(growth(it), GREEN)) }
            species?.let { add("Цветение" to text("${it.hue} · ${it.pattern}", it.ink)) }
            add("Заказ Матео" to text(if (id == "apple") "Свежие яблоки" else "Урожай с грядок", GOLD))
        }
        return article("crop.$id", crop.label, GREEN, listOf(facts(*rows.toTypedArray()), harvest),
            if (species != null) link("breeding", "Селекция", "Вывести сорт этой культуры", PURPLE) { breeding() }
            else link("care", "Полив и уход", "Как помочь растению созреть", BLUE) { care() },
            link("trade", "Торговля", "Как продать урожай", GOLD) { trade() },
        )
    }

    private fun growth(value: Int): String {
        val unit = when {
            value % 100 in 11..14 -> "шагов"
            value % 10 == 1 -> "шаг"
            value % 10 in 2..4 -> "шага"
            else -> "шагов"
        }
        val seconds = stepSeconds?.times(value)
        return if (seconds != null && seconds > 0 && seconds % 60 == 0L)
            "$value $unit · около ${seconds / 60} мин" else "$value $unit"
    }

    private fun breeding(): PaperDialogScreen = article("breeding", "Селекция", PURPLE, listOf(
        panel(
            text("Выберите два разных растения из трёх культур."),
            text("Клубника, голубика и вишня", GREEN).append(text(" подходят в любом сочетании. Можно взять и два куста одного вида.")),
        ),
        steps(
            text("Кисточка", GOLD).append(text(" · ПКМ по цветущему или зрелому растению, чтобы набрать пыльцу.")),
            text("Ещё один ПКМ", MINT).append(text(" по другому цветущему или зрелому растению перенесёт пыльцу.")),
            text("Секатор", GOLD).append(text(" · ПКМ по второму растению, когда оно созреет. Вместо плода вы получите новый сорт.")),
        ),
    ), link("example", "Подобрать пару", "Узнать цвет и узор будущего сорта", PURPLE) {
        example(GardenSpecies.BLUEBERRY, GardenSpecies.CHERRY)
    }, link("propagate", "Сохранить сорт", "Как дать сорту имя и размножить его", GREEN) { propagate() })

    /** A read-only preview. Changing either parent refreshes one visit, with no garden mutation. */
    private fun example(donor: GardenSpecies, mother: GardenSpecies): PaperDialogScreen {
        fun GardenSpecies.next() = GardenSpecies.entries[(ordinal + 1) % GardenSpecies.entries.size]
        fun change(id: String, label: String, hint: String, page: GardenPage) =
            PaperDialogButton(PaperDialogActionId.of(id), text(label, WHITE), text(hint), BUTTON) { visit(page) }
        val child = GardenVariety.cross(mother, null, GardenPollen(donor, false), java.util.UUID(0, 0), "Preview")
        return article("example", "Подобрать пару", PURPLE, listOf(
            facts("Пыльца" to text(donor.label, donor.ink), "Материнское растение" to text(mother.label, mother.ink)),
            facts(
                "Новый сорт" to text("${child.species.label} «${child.name}»", GREEN),
                "От пыльцы" to text("${child.pigment.hue} оттенок", child.pigment.ink),
                "От цветка" to text("Узор «${child.species.pattern}»", GOLD),
            ),
            panel(text("Здесь показана пара обычных растений."), text("Два авторских сорта дадут двухцветное свечение.")),
        ),
            change("donor", "Другая пыльца", "Следующий источник пыльцы — ${donor.next().label}") { example(donor.next(), mother) },
            change("mother", "Другой цветок", "Следующее растение — ${mother.next().label}") { example(donor, mother.next()) },
        )
    }

    private fun propagate(): PaperDialogScreen = article("propagate", "Сохранить сорт", GREEN, listOf(
        panel(
            text("Взять копию", GREEN).append(text(" · Нажмите секатором по зрелому сортовому растению без новой пыльцы.")),
            text("Растение отрастёт, а имя и автор сохранятся."),
        ),
        steps(
            text("В основную руку возьмите семя или саженец сорта."),
            text("/garden", MINT).append(text(" · Нажмите «Назвать сорт». Это может сделать только автор.")),
            text("Посадите сорт или передайте его другому игроку."),
        ),
        panel(text("ЛКМ удалит растение.", RED).append(text(" Со спелого вы получите плод и обычные семена или саженец без сорта."))),
    ), link("trade", "Торговля", "Как выставить сорт на аукцион", GOLD) { trade() })

    private fun tools(): PaperDialogScreen = article("tools", "Инструменты", MINT, listOf(
        facts(
            "Кисточка" to text("ПКМ · Взять или перенести пыльцу", MINT),
            "Сменить донора" to text("Shift + ПКМ кисточкой", MINT),
            "Садовый секатор" to text("ПКМ · Получить семя или саженец", MINT),
            "Осмотр сорта" to text("Shift + ПКМ пустой рукой", MINT),
        ),
        panel(
            text("Для селекции подходят ").append(text("клубника, голубика и вишня.", GREEN)),
            text("Секатор сработает на зрелом растении после опыления или на уже выведенном сорте."),
        ),
    ), shop(), link("breeding", "Селекция", "Как перенести пыльцу", PURPLE) { breeding() })

    private fun care(): PaperDialogScreen = article("care", "Полив и уход", BLUE, listOf(
        panel(
            text("В сухой земле рост останавливается.", GOLD),
            text("Поливайте грядку и оставайтесь поблизости."),
            text("Вода рядом с грядкой не заменит полив."),
        ),
        facts(
            "Индикатор почвы" to text("ПКМ по грядке · Проверить влагу", MINT),
            "Лейка" to text("ПКМ по воде, затем по грядке", MINT),
            "Разбрызгиватель" to text("Пополните ведром воды", MINT),
            "Удобрение" to text("ПКМ по грядке до посадки", MINT),
        ),
        panel(text("Выберите одно удобрение для грядки. Можно ускорить рост, сохранить влагу, увеличить урожай или улучшить качество плодов.")),
    ), shop(), link("tools", "Инструменты", "Что взять для селекции", MINT) { tools() })

    private fun trade(): PaperDialogScreen = article("trade", "Торговля", GOLD, listOf(
        panel(
            text("Плоды", GOLD).append(text(" · В баре на спавне нажмите ПКМ по Матео.")),
            text("Положите плоды в ячейки справа. Проверьте цену и недельный лимит, затем нажмите «Продать»."),
        ),
        facts(
            "Плоды любого качества" to text("Урожай с грядок", GOLD),
            "Яблоки" to text("Свежие яблоки", GOLD),
        ),
        panel(
            text("Сорта для игроков", PURPLE).append(text(" · Возьмите семя или саженец.")),
            text("Введите ").append(text("/ah sell", MINT)).append(text(", выберите предмет и назначьте цену. Покупатель увидит название сорта и автора.")),
        ),
    ), link("propagate", "Сохранить сорт", "Как получить копию для покупателя", GREEN) { propagate() })
}
