package ru.arc.helpcenter

import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldContain
import io.kotest.matchers.string.shouldNotContain
import io.mockk.every
import io.mockk.mockk
import net.kyori.adventure.key.Key
import net.kyori.adventure.text.Component
import net.kyori.adventure.text.TranslatableComponent
import net.kyori.adventure.text.event.HoverEvent
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer
import org.bukkit.GameMode
import org.bukkit.Material
import org.bukkit.NamespacedKey
import org.bukkit.entity.Player
import org.bukkit.event.inventory.ClickType
import org.bukkit.event.inventory.InventoryAction
import org.bukkit.event.inventory.InventoryClickEvent
import org.bukkit.event.inventory.InventoryType
import org.bukkit.event.player.PlayerResourcePackStatusEvent.Status
import org.bukkit.inventory.ItemStack
import org.bukkit.persistence.PersistentDataType
import org.bukkit.plugin.Plugin
import org.junit.jupiter.api.Test
import org.mockbukkit.mockbukkit.ServerMock
import org.mockbukkit.mockbukkit.entity.PlayerMock
import ru.arc.gui.ArcMenuConfiguration
import ru.arc.gui.ArcMenus
import java.nio.file.Files
import ru.arc.paper.menu.PaperDialogClickContext
import ru.arc.paper.menu.PaperDialogScreen
import ru.arc.paper.testing.MockBukkitTestRuntime

class HelpCenterPylonControllerTest {
    @Test
    fun `without the registry the getting started page has no fabricated balance or paid action`() = dialog {
        snapshot = null
        controller.open(player)
        screen.exitButton shouldBe null
        screen.buttons shouldBe emptyList()
        screen.inputs shouldBe emptyList()
        val guide = body()
        listOf("Survival", "лупу на верстаке", "стеклянную панель", "4 медных слитка", "крестом",
            "ПКМ 3 секунды", "обычный блок", "выброшенный предмет", "блок или предмет расходуется",
            "разные типы").forEach { guide shouldContain it }
        guide shouldNotContain "Лупа расходуется"
        guide shouldNotContain "0 очков"
        open()
        click("back")
        returns shouldBe 1
        payments shouldBe emptyList()
    }

    @Test
    fun `technology names in Russian and English both open the same research and preserve the search`() = dialog {
        open()
        for (query in listOf("вЫпеЧКа", "BAKING")) {
            click("search", "  $query  ")
            results() shouldBe listOf("Выпечка · 2 оч. ›")
            click("result_0")
            screen.id shouldBe "help.pylon.research"
            plain(screen.title) shouldBe "Выпечка"
            body() shouldContain "Baking"
            body() shouldContain "3 предмета"
            click("back")
            screen.inputs.single().initial shouldBe query
        }
        click("search", "нет такого")
        results() shouldBe emptyList()
        body() shouldContain "Совпадений нет"
        click("search", "")
        results().size shouldBe 2
        payments shouldBe emptyList()
    }

    @Test
    fun `both item languages open the matching card with the native stack and its actual return path`() = dialog {
        val hover = HoverEvent.showItem(Key.key("minecraft:paper"), 1)
        icon = mockk<ItemStack> { every { asHoverEvent() } returns hover }
        open()
        for (query in listOf("вяленое мясо", "MoNsTeR JeRkY")) {
            click("search", query)
            results().single() shouldContain "Вяленое мясо"
            click("result_0")
            screen.id shouldBe "help.pylon.match"
            body() shouldContain "Из него можно сделать кожу."
            body() shouldContain "Выпечка"
            body() shouldContain "3 предмета"
            screen.body.first().text.hoverEvent() shouldBe hover
            iconRequests.last() shouldBe "pylon:monster_jerky"
            label("learn") shouldBe "Изучить за 2 очка"
            click("research")
            click("item_1")
            screen.id shouldBe "help.pylon.item"
            plain(screen.title) shouldBe "Тесто"
            click("back")
            screen.id shouldBe "help.pylon.research"
            click("back")
            screen.id shouldBe "help.pylon.match"
            click("back")
            screen.inputs.single().initial shouldBe query
        }
        payments shouldBe emptyList()
    }

    @Test
    fun `a shared technology and item name gives one direct match without changing the catalog`() = dialog {
        val name = "Дизельный ускоритель"
        val original = "Diesel Booster"
        val booster = PylonItem("pylon:diesel_booster", name, original)
        snapshot = PylonSnapshot(10, listOf(tape.copy(name = name, originalName = original, items = listOf(booster))))
        open()
        click("result_0")
        screen.id shouldBe "help.pylon.research"
        click("back")
        for (query in listOf(name, original)) {
            click("search", query)
            results().single() shouldContain name
            click("result_0")
            screen.id shouldBe "help.pylon.match"
            iconRequests.last() shouldBe booster.id
            click("back")
        }
        payments shouldBe emptyList()
    }

    @Test
    fun `filters and page positions survive three trips through a card and a short final page`() = dialog {
        val many = (1..9).map { PylonItem("pylon:part_$it", "Деталь $it", "Part $it") }
        snapshot = PylonSnapshot(2, (1..9).map { baking.copy(id = "pylon:group_$it", name = "Группа $it", items = many) } +
            listOf(baking.copy(cost = 3), tape.copy(learned = true)))
        open()
        click("available")
        results().size shouldBe 8
        click("next")
        repeat(3) {
            results() shouldBe listOf("Группа 9 · 2 оч. ›")
            ids().last() shouldBe "previous"
            click("result_0")
            click("next")
            ids().last() shouldBe "previous"
            click("item_0")
            plain(screen.title) shouldBe "Деталь 9"
            click("back")
            label("item_0") shouldBe "Деталь 9 ›"
            click("back")
        }
        click("learned")
        results() shouldBe listOf("✔ Измерения ›")
        click("result_0")
        ids().contains("learn") shouldBe false
        click("back")
        click("learned")
        results().size shouldBe 8
        click("back")
        returns shouldBe 1
        payments shouldBe emptyList()
    }

    @Test
    fun `one purchase from an item unlocks the whole group and stale callbacks cannot charge twice`() = dialog {
        open()
        click("result_0")
        click("item_1")
        val pay = button("learn")
        label("learn") shouldBe "Изучить за 2 очка"
        click("learn")
        payments shouldBe listOf("pylon:baking" to 2L)
        plain(screen.title) shouldBe "Тесто"
        body() shouldContain "Вы изучили"
        body() shouldContain "0 очков"
        ids().contains("learn") shouldBe false
        pay.onClick.handle(context)
        payments.size shouldBe 1
        click("back")
        ids().contains("learn") shouldBe false
        click("item_2")
        body() shouldContain "Изучено"
        click("back")
        click("back")
        results().first() shouldBe "✔ Выпечка ›"
        body() shouldContain "1 из 2"
    }

    @Test
    fun `changed price or unlock list requires another click and lost balance hides payment`() = dialog {
        open()
        click("result_0")
        snapshot = PylonSnapshot(20, listOf(baking.copy(cost = 11)))
        click("learn")
        body() shouldContain "изменились"
        label("learn") shouldBe "Изучить за 11 очков"
        snapshot = PylonSnapshot(20, listOf(baking.copy(cost = 11, items = baking.items.take(1))))
        click("learn")
        body() shouldContain "изменились"
        snapshot = snapshot!!.copy(points = 8)
        click("learn")
        body() shouldContain "3 очка"
        ids().contains("learn") shouldBe false
        click("guide")
        body() shouldContain "8 очков"
        click("recipe")
        body() shouldContain "Стеклянная панель"
        click("back")
        click("back")
        payments shouldBe emptyList()
        snapshot = PylonSnapshot(2, listOf(baking.copy(cost = null)))
        navigation.returnTarget(player)!!.invoke()
        body() shouldContain "Недоступна"
        ids().contains("learn") shouldBe false
    }

    @Test
    fun `rejected commits and disappeared data stay inside the dialog and never auto retry`() = dialog {
        open()
        click("result_0")
        for ((rejection, message) in listOf(
            PylonLearnResult.UNAVAILABLE to "Не удалось подтвердить",
            PylonLearnResult.CHANGED to "изменились",
            PylonLearnResult.INSUFFICIENT to "Недостаточно очков",
            PylonLearnResult.ALREADY_LEARNED to "уже изучена",
        )) {
            outcome = rejection
            click("learn")
            body() shouldContain message
        }
        payments.size shouldBe 4
        snapshot = null
        click("learn")
        ids() shouldBe listOf("refresh")
        body() shouldContain "Survival"
        snapshot = PylonSnapshot(0, listOf(tape))
        click("refresh")
        body() shouldContain "Состав технологий изменился"
        payments.size shouldBe 4
        click("back")
        results().single() shouldContain "Измерения"
    }

    @Test
    fun `chest offers are previews, explicit learning is guarded against repeat and stale clicks`() = chest { paper ->
        val marker = NamespacedKey.fromString("pylon:sample")!!
        icon = ItemStack.of(Material.WHEAT).apply {
            editMeta { it.persistentDataContainer.set(marker, PersistentDataType.STRING, "functional") }
        }
        open()
        handoff("chest")
        player.openInventory.topInventory.size shouldBe 54
        name(10) shouldBe "Выпечка"
        name(11) shouldBe "Измерения"
        slot(10).type shouldBe Material.WHEAT
        slot(10).itemMeta.persistentDataContainer.has(marker) shouldBe false
        name(48) shouldBe "Это первая страница"
        name(50) shouldBe "Это последняя страница"
        paper.press(10, ClickType.SHIFT_LEFT)
        name(10) shouldBe "Выпечка"
        paper.press(10)
        name(10) shouldBe "Мука"
        name(7) shouldBe "Изучить за 2 очка"
        paper.press(7, ClickType.RIGHT)
        payments shouldBe emptyList()
        snapshot = PylonSnapshot(7, listOf(baking.copy(cost = 3)))
        paper.press(7)
        payments shouldBe emptyList()
        name(7) shouldBe "Изучить за 3 очка"
        paper.press(7, tick = false)
        paper.press(7)
        payments shouldBe listOf(baking.id to 3L)
        name(7) shouldBe "Уже изучено"
        name(1) shouldBe "В запасе · 4 очка"
        paper.press(7)
        payments.size shouldBe 1
        paper.press(45)
        paper.press(45)
        screen.id shouldBe "help.pylon"
        results() shouldBe listOf("✔ Выпечка ›")
        screen.exitButton shouldBe null
        click("search", "Выпечка")
        handoff("origin")
        returns shouldBe 1
        player.inventory.contents.filterNotNull() shouldBe emptyList()
    }

    @Test
    fun `chest search and native item cards preserve the match and filter in both languages`() = chest { paper ->
        open()
        handoff("chest", "Dough")
        name(10) shouldBe "Тесто"
        paper.press(7)
        name(7) shouldContain "Доступные"
        paper.press(4)
        screen.id shouldBe "help.pylon.search"
        screen.inputs.single().initial shouldBe "Dough"
        handoff("search", "  вяленое  ")
        name(10) shouldBe "Вяленое мясо монстра"
        paper.press(10)
        name(4) shouldBe "Выпечка"
        name(12) shouldBe "Вяленое мясо монстра"
        paper.press(12)
        screen.id shouldBe "help.pylon.item"
        body() shouldContain "сделать кожу"
        ids() shouldBe listOf("chest", "recipe", "uses")
        click("recipe")
        screen.id shouldBe "help.pylon.recipe.0"
        body() shouldContain "Гнилая плоть"
        click("variant")
        body() shouldContain "Печь"
        click("back")
        handoff("chest")
        paper.press(1)
        screen.id shouldBe "help.pylon.guide"
        handoff("chest")
        name(4) shouldBe "Выпечка"
        paper.press(45)
        paper.press(45)
        screen.inputs.single().initial shouldBe "вяленое"
        label("available") shouldContain "✔"
        handoff("chest")
        paper.press(4, ClickType.RIGHT)
        name(10) shouldBe "Выпечка"
        paper.press(7)
        name(10) shouldBe "Пока ничего не изучено"
        paper.press(7)
        paper.press(11)
        name(7) shouldBe "Нужно ещё 1 очко"
        paper.press(7)
        payments shouldBe emptyList()
    }

    @Test
    fun `page anchor survives the two page sizes and closing before the scheduled click cancels it`() = chest { paper ->
        snapshot = PylonSnapshot(3, (1..33).map { baking.copy(id = "pylon:test_$it", name = "Технология $it") })
        open()
        click("next")
        handoff("chest")
        name(49) shouldBe "Страница 1 из 2"
        paper.press(45)
        results().first() shouldContain "Технология 9 "
        handoff("chest")
        paper.press(50)
        name(10) shouldBe "Технология 29"
        paper.press(10)
        paper.press(45)
        name(49) shouldBe "Страница 2 из 2"
        paper.press(48)
        paper.press(10)
        paper.press(7, tick = false)
        player.closeInventory()
        paper.performTicks(1)
        payments shouldBe emptyList()
    }

    @Test
    fun `prices and remaining points agree with the number in Russian`() {
        listOf(1L, 2L, 5L, 11L, 21L, 22L).map(::pylonPoints) shouldBe
            listOf("1 очко", "2 очка", "5 очков", "11 очков", "21 очко", "22 очка")
    }

    @Test
    fun `a discarded controller cannot reopen a chest from a retained native action`() = chest { paper ->
        open()
        handoff("chest")
        paper.press(4)
        screen.id shouldBe "help.pylon.search"
        val previous = player.openInventory
        val previews = iconRequests.size
        navigation.close()
        handoff("search", "Flour")
        (player.openInventory === previous) shouldBe true
        iconRequests.size shouldBe previews
        payments shouldBe emptyList()
    }

    @Test
    fun `a pending shared profile offers a retry without replaying the previous purchase`() = dialog {
        val ready = snapshot!!.copy(remote = true)
        val waiting = "Загружаем ваш прогресс. Повторите попытку через несколько секунд."
        unavailable = waiting
        snapshot = null
        open()
        body() shouldBe waiting
        label("refresh") shouldBe "Повторить"
        snapshot = ready
        unavailable = null
        click("refresh")
        body() shouldContain "Общие очки"
        label("guide") shouldContain "/rb на Survival"
        click("guide")
        body() shouldContain "2 очка"
        body().split("Survival").size shouldBe 2
        click("back")
        click("result_0")
        snapshot = null
        unavailable = waiting
        click("learn")
        body() shouldBe waiting
        ids() shouldBe listOf("refresh")
        snapshot = ready
        unavailable = null
        click("refresh")
        plain(screen.title) shouldBe "Выпечка"
        label("learn") shouldBe "Изучить за 2 очка"
        payments shouldBe emptyList()
        click("learn")
        payments shouldBe listOf(baking.id to 2L)
        body() shouldContain "Общий баланс"
        body() shouldContain "0 очков"
        body() shouldContain "Вы изучили"
        body().split("Survival").size shouldBe 2
    }

    @Test
    fun `first visit on Spawn keeps both catalogues searchable without asserting progress or accepting payment`() = chest { paper ->
        snapshot = PylonSnapshot(999, listOf(baking.copy(learned = true), tape), remote = true, initialized = false)
        open()
        body() shouldContain "зайдите на Survival"
        body() shouldNotContain "999"
        body() shouldNotContain "Изучено"
        ids().intersect(setOf("available", "learned")) shouldBe emptySet()
        results() shouldBe listOf("Выпечка · 2 оч. ›", "Измерения · 3 оч. ›")
        click("search", "Dough")
        click("result_0")
        body() shouldContain "2 очка"
        body() shouldNotContain "999"
        body() shouldNotContain "Изучено"
        ids() shouldBe listOf("research", "recipe", "uses")
        click("recipe")
        body() shouldContain "Смесительный котёл"
        body() shouldContain "250 мВ"
        click("components")
        click("part_0")
        body() shouldContain "Пшеница"
        click("back")
        click("back")
        click("back")
        click("research")
        ids() shouldBe listOf("item_0", "item_1", "item_2")
        click("back")
        click("back")
        handoff("chest")
        name(1) shouldBe "Как получить очки"
        lore(1) shouldNotContain "Изучено"
        name(7) shouldBe "Только просмотр"
        lore(7) shouldContain "зайдите на Survival"
        name(10) shouldBe "Тесто"
        lore(10) shouldNotContain "Изучено"
        paper.press(7)
        name(10) shouldBe "Тесто"
        paper.press(4)
        handoff("search", "Рулетка")
        name(10) shouldBe "Рулетка"
        paper.press(10)
        name(7) shouldBe "Только просмотр"
        paper.press(7)
        paper.press(10)
        screen.id shouldBe "help.pylon.item"
        ids() shouldBe listOf("chest", "recipe")
        body() shouldNotContain "999"
        handoff("chest")
        paper.press(1)
        body() shouldContain "Сначала зайдите на Survival"
        body() shouldNotContain "999"
        payments shouldBe emptyList()
    }

    @Test
    fun `a stale paid action cannot study or show a shortage after the shared profile disappears`() = dialog {
        snapshot = snapshot!!.copy(remote = true)
        open()
        click("available")
        click("result_0")
        snapshot = snapshot!!.copy(points = 999, initialized = false)
        click("learn")
        ids().contains("learn") shouldBe false
        body() shouldNotContain "999"
        body() shouldContain "зайдите на Survival"
        snapshot = snapshot!!.copy(points = 0)
        click("item_0")
        body() shouldNotContain "Нужно ещё"
        click("back")
        click("back")
        results().size shouldBe 2
        payments shouldBe emptyList()
    }

    @Test
    fun `the shared chest acknowledges a successful study once and refreshes the balance and progress`() = chest { paper ->
        snapshot = snapshot!!.copy(remote = true)
        open()
        handoff("chest")
        name(1) shouldBe "В запасе · 2 очка"
        lore(1) shouldContain "Очки общие"
        lore(1) shouldContain "/rb — на Survival"
        paper.press(10)
        paper.press(7)
        name(7) shouldBe "Уже изучено"
        name(1) shouldBe "В запасе · 0 очков"
        lore(1) shouldContain "1 из 2"
        plain(requireNotNull(player.nextComponentMessage())) shouldBe "Вы изучили технологию «Выпечка»."
        paper.press(7)
        player.nextComponentMessage() shouldBe null
        payments shouldBe listOf(baking.id to 2L)
    }

    @Test
    fun `a chest losing its shared data goes to the retry screen with the original query`() = chest { paper ->
        val ready = snapshot!!.copy(remote = true)
        snapshot = ready
        open()
        handoff("chest", "Тесто")
        snapshot = null
        unavailable = "Идёт синхронизация исследований."
        paper.press(10)
        body() shouldBe unavailable
        label("refresh") shouldBe "Повторить"
        player.nextComponentMessage() shouldBe null
        snapshot = ready
        unavailable = null
        click("refresh")
        screen.inputs.single().initial shouldBe "Тесто"
        results() shouldBe listOf("Тесто · 2 оч. ›")
        payments shouldBe emptyList()
    }

    @Test
    fun `the illustrated catalogue opens the recipe or the article and only the stated price is a purchase`() =
        chest(packed = true) { paper ->
            player.gameMode = GameMode.CREATIVE
            open()
            screen.inputs shouldBe emptyList()
            screen.body.single().width shouldBe 300
            screen.buttons.take(4).map { it.width } shouldBe List(4) { 143 }
            val exit = requireNotNull(screen.exitButton)
            exit.width shouldBe 92
            ArcMenus.prepareDialog(screen, true, exit) shouldBe screen
            click("result_0")
            click("recipe_1")
            body() shouldContain "Смесительный котёл"
            body() shouldContain "Мука"
            body() shouldContain "250 мВ"
            click("method")
            body() shouldContain "огонь"
            click("station")
            screen.id shouldBe "help.pylon.recipe.1"
            click("back")
            click("back")
            click("components")
            click("part_0")
            body() shouldContain "Пшеница"
            click("back")
            click("back")
            click("back")
            click("item_1")
            screen.id shouldBe "help.pylon.item"
            click("uses")
            label("use_0") shouldContain "Хлеб"
            click("use_0")
            body() shouldContain "Тесто"
            click("back")
            click("back")
            payments shouldBe emptyList()
            val old = button("learn")
            label("learn") shouldContain "Изучить технологию · 2 очка"
            click("learn")
            old.onClick.handle(context)
            payments shouldBe listOf("pylon:baking" to 2L)
            body() shouldContain "Изучено"
            click("back")
            ids().contains("learn") shouldBe false
            click("back")
            handoff("chest_0")
            name(4) shouldBe "Выпечка"
            paper.press(11)
            ids().contains("learn") shouldBe false
            click("recipe")
            click("back")
            handoff("chest")
            name(4) shouldBe "Выпечка"
        }

    @Test
    fun `base tools and their stations are searchable in either language without a shared profile`() = chest(packed = true) {
        player.gameMode = GameMode.SURVIVAL
        snapshot = snapshot!!.copy(points = 999, remote = true, initialized = false)
        open()
        body() shouldNotContain "999"
        for (query in listOf("жернов", "Grindstone")) {
            click("search")
            ids().intersect(setOf("available", "learned")) shouldBe emptySet()
            click("search", query)
            label("basic_0") shouldContain "Жёрнов"
            click("basic_0")
            screen.id shouldBe "help.pylon.basic"
            body() shouldContain "Исследование не требуется"
            ids().contains("learn") shouldBe false
            click("recipe")
            screen.id shouldBe "help.pylon.recipe.0"
            click("back")
            click("back")
            click("clear")
        }
        click("guide")
        body() shouldContain "расходуется"
        listOf("Камень", "Песок", "Палка на земле", "5 блоков", "3 сек.", "Не уводите прицел").forEach {
            body() shouldContain it
        }
        click("recipe")
        body() shouldContain "Медный слиток"
        body() shouldContain "Стеклянная панель"
        ids().contains("components") shouldBe false
        click("back")
        click("basics")
        ids().takeLast(2) shouldBe listOf("previous", "next")
        label("previous") shouldContain "Страница 8"
        click("previous")
        label("next") shouldContain "Страница 1"
        click("next")
        click("next")
        ids().contains("learn") shouldBe false
        payments shouldBe emptyList()
    }

    @Test
    fun `page pairs keep their positions and a lost pack switches to readable text on the next visit`() = chest(packed = true) {
        val all = PylonSharedCatalog(pylonDescriptions()).entries.values.toList()
        snapshot = PylonSnapshot(10, all)
        open()
        ids().takeLast(4) shouldBe listOf("search", "guide", "previous", "next")
        val exit = requireNotNull(screen.exitButton)
        ArcMenus.prepareDialog(screen, true, exit).buttons.map { it.width } shouldBe List(12) { 143 }
        label("previous") shouldContain "Страница 18"
        label("next") shouldContain "Страница 2"
        click("previous")
        label("result_0") shouldContain PylonArt.listName("tech/${all[68].id}", all[68].name)
        label("previous") shouldContain "Страница 17"
        label("next") shouldContain "Страница 1"
        click("next")
        label("result_0") shouldContain all.first().name
        click("search")
        click("available")
        click("result_0")
        (player as AtlasPlayer).pack = Status.DECLINED
        click("back")
        screen.inputs.single().initial shouldBe ""
        label("available") shouldContain "✔"
        val visible = body() + plain(screen.title) + screen.buttons.joinToString { plain(it.label) }
        visible.codePoints().anyMatch { it in 0xE000..0xF8FF || it in 0xF0000..0xFFFFD } shouldBe false
        payments shouldBe emptyList()
    }

    @Test
    fun `a failed purchase and a changed offer have a fresh explicit action after retry`() = chest(packed = true) {
        open()
        click("result_0")
        snapshot = snapshot!!.copy(researches = listOf(baking.copy(cost = 1)))
        click("learn")
        body() shouldContain "Цена или состав изменились"
        ids() shouldBe listOf("refresh")
        click("refresh")
        label("learn") shouldContain "1 очко"
        payments shouldBe emptyList()
        outcome = PylonLearnResult.UNAVAILABLE
        click("learn")
        ids() shouldBe listOf("refresh")
        click("refresh")
        payments shouldBe listOf("pylon:baking" to 1L)
        snapshot = null
        unavailable = "Идёт синхронизация исследований."
        click("item_0")
        ids() shouldBe listOf("refresh")
        body() shouldBe unavailable
        screen.body.single().width shouldBe 274
    }

    @Test
    fun `a proxy preference without a downloaded pack sends usable vanilla alternatives`() = chest(packed = true) { paper ->
        (player as AtlasPlayer).pack = null
        player.addAttachment(paper.createSimplePlugin("PackPreference"), "arc.apply-rp", true)
        fun checkVanilla() {
            val components = listOf(screen.title, requireNotNull(screen.exitButton).label) +
                screen.body.map { it.text } + screen.buttons.map { it.label }
            components.forEach { component ->
                val translated = component as TranslatableComponent
                translated.key() shouldBe "arc.ui.pylon.atlas"
                translated.fallback() shouldBe "%s"
                val plain = plain(translated.arguments().first().value() as Component)
                plain.isNotBlank() shouldBe true
                plain.codePoints().anyMatch { it in 0xE000..0xF8FF || it in 0xF0000..0xFFFFD } shouldBe false
            }
        }
        open()
        checkVanilla()
        click("result_0")
        checkVanilla()
        click("item_1")
        checkVanilla()
        click("recipe")
        checkVanilla()
        val recipe = screen.body.single().text as TranslatableComponent
        plain(recipe.arguments()[0].value() as Component) shouldContain "Вода · 250 мВ"
        payments shouldBe emptyList()
    }

    @Test
    fun `catalogue and item anchors survive switching the pack on later pages`() = chest(packed = true) {
        val items = (1..18).map { PylonItem("pylon:part_$it", "Деталь $it", "Part $it") }
        snapshot = PylonSnapshot(2, (1..18).map { baking.copy(id = "pylon:test_$it", name = "Группа $it", items = items) })
        open()
        click("next")
        click("result_0")
        click("next")
        click("item_0")
        (player as AtlasPlayer).pack = Status.DECLINED
        click("back")
        label("item_4") shouldBe "Деталь 5 ›"
        click("back")
        label("result_4") shouldContain "Группа 5"
        screen.buttons.all { it.width <= 146 } shouldBe true
        click("next")
        click("result_0")
        player.pack = Status.SUCCESSFULLY_LOADED
        click("back")
        label("result_0") shouldContain "Группа 9"
        payments shouldBe emptyList()
    }

    @Test
    fun `the chest search opens a base tool or a fluid and restores the result after reading`() = chest(packed = true) { paper ->
        for ((query, expected) in listOf("Loupe" to "Лупа", "Обскира" to "Обскира")) {
            open()
            click("search")
            handoff("chest", query)
            name(10) shouldBe expected
            paper.press(10)
            screen.id shouldBe "help.pylon.basic"
            ids().contains("learn") shouldBe false
            if (query == "Loupe") {
                body() shouldContain "Палка на земле"
                body() shouldContain "3 сек."
            }
            click("recipe")
            click("back")
            handoff("chest")
            name(10) shouldBe expected
            paper.press(45)
            label("basic_0") shouldContain expected
        }
        payments shouldBe emptyList()
    }

    @Test
    fun `smelting powder links to casting the vanilla block and back without a recipe loop`() = chest(packed = true) {
        val smelting = PylonSharedCatalog(pylonDescriptions()).entries.getValue("pylon:smelting_2")
        snapshot = PylonSnapshot(20, listOf(smelting))
        open()
        click("result_0")
        plain(screen.title) shouldContain "Плавка II"
        label("item_2") shouldContain "Серный порошок"
        click("item_2")
        click("recipe")
        body() shouldContain "144 мВ"
        click("variant")
        repeat(3) {
            body() shouldContain "Выход · 9 шт."
            click("components")
            label("part_0") shouldContain "Сера"
            click("part_0")
            screen.id shouldBe "help.pylon.recipe.1"
            body() shouldContain "Форма для блока"
            body() shouldContain "1296 мВ"
            body() shouldContain "Выход · 1 шт."
            click("variant")
            body() shouldContain "Серный порошок"
            ids().contains("components") shouldBe false
            click("back")
            screen.id shouldBe "help.pylon.materials.1"
            click("back")
            screen.id shouldBe "help.pylon.recipe.0"
        }
        body() shouldContain "Выход · 9 шт."
        click("back")
        plain(screen.title) shouldContain "Серный порошок"
        payments shouldBe emptyList()
    }

    @Test
    fun `fluid recipes show volume and the whole press list can be filtered by the input`() = chest(packed = true) {
        open()
        click("guide")
        click("fluids")
        screen.id shouldBe "help.pylon.fluids"
        click("back")
        click("back")
        click("search")
        click("search", "Plant Oil")
        click("basic_0")
        click("recipe")
        click("variant")
        screen.id shouldBe "help.pylon.sources.0"
        label("previous") shouldContain "Страница 17"
        val first = label("source_0")
        click("previous")
        label("next") shouldContain "Страница 1"
        click("next")
        label("source_0") shouldBe first
        click("search", "Листва джунглей")
        label("source_0") shouldContain "Листья тропического дерева"
        click("search", "пшениц")
        label("source_0") shouldContain "100 мВ"
        label("source_1") shouldContain "30 мВ"
        click("source_1")
        body() shouldContain "Семена пшеницы"
        body() shouldContain "Выход · 30 мВ"
        click("back")
        screen.id shouldBe "help.pylon.basic"
        payments shouldBe emptyList()
    }

    private class AtlasPlayer(server: ServerMock) : PlayerMock(server, "AtlasReader") {
        var pack: Status? = Status.SUCCESSFULLY_LOADED
        override fun getResourcePackStatus() = pack
    }

    private fun chest(packed: Boolean = false, test: Fixture.(MockBukkitTestRuntime) -> Unit) {
        MockBukkitTestRuntime.open().use { paper ->
            val plugin = paper.createSimplePlugin("PylonChest")
            val root = Files.createTempDirectory("pylon-chest")
            ArcMenus.initialize(plugin, root, ArcMenuConfiguration.prepare(root))
            try {
                val player = if (packed) AtlasPlayer(paper.server).also { paper.server.addPlayer(it) }
                    else paper.addPlayer("Researcher")
                val fixture = Fixture(plugin, player)
                fixture.navigation.use { fixture.test(paper) }
            } finally {
                ArcMenus.close()
            }
        }
    }

    private fun dialog(test: Fixture.() -> Unit) {
        MockBukkitTestRuntime.open().use { paper ->
            val fixture = Fixture(paper.createSimplePlugin("PylonHelp"), paper.addPlayer("Researcher"))
            fixture.navigation.use { fixture.test() }
        }
    }

    private class Fixture(plugin: Plugin, val player: PlayerMock) : PylonResearchSource {
        val baking = PylonResearch("pylon:baking", "Выпечка", 2, false, listOf(
            PylonItem("pylon:flour", "Мука", "Flour"),
            PylonItem("pylon:dough", "Тесто", "Dough"),
            PylonItem("pylon:monster_jerky", "Вяленое мясо монстра", "Monster Jerky", "Из него можно сделать кожу."),
        ), "Baking")
        val tape = PylonResearch("pylon:tape_measure", "Измерения", 3, false,
            listOf(PylonItem("pylon:tape_measure", "Рулетка", "Tape Measure")), "Measuring")
        var snapshot: PylonSnapshot? = PylonSnapshot(2, listOf(baking, tape))
        var unavailable: String? = null
        var outcome = PylonLearnResult.LEARNED
        var icon: ItemStack? = null
        val payments = mutableListOf<Pair<String, Long>>()
        val iconRequests = mutableListOf<String>()
        val navigation = HelpCenterNavigation(plugin)
        var returns = 0
        lateinit var screen: PaperDialogScreen
        private var input = ""
        val context = mockk<PaperDialogClickContext> { every { text(any()) } answers { input } }
        val controller = HelpCenterPylonController(
            mockk<HelpCenterSettings> { every { decorationFont } returns if (player is AtlasPlayer) "arc:dialog_ui" else "" },
            navigation, { _, value -> screen = value }, this,
        )

        override fun unavailableReason(player: Player) = unavailable
        override fun snapshot(player: Player) = snapshot
        override fun icon(player: Player, itemId: String): ItemStack? {
            iconRequests += itemId
            return icon
        }

        override fun learn(player: Player, id: String, expectedCost: Long): PylonLearnResult {
            payments += id to expectedCost
            if (outcome == PylonLearnResult.LEARNED) {
                val before = requireNotNull(snapshot)
                snapshot = before.copy(points = before.points - expectedCost, researches = before.researches.map {
                    if (it.id == id) it.copy(learned = true) else it
                })
            }
            return outcome
        }

        fun open() = controller.open(player) { returns++ }
        fun ids() = screen.buttons.map { it.id.value }
        fun results() = screen.buttons.filter { it.id.value.startsWith("result_") }.map { plain(it.label) }
        fun body() = screen.body.joinToString("\n") { plain(it.text) }
        fun plain(value: Component): String {
            val visible = if (value is TranslatableComponent && value.key() == "arc.ui.pylon.atlas")
                value.arguments()[1].value() as Component else value
            return PlainTextComponentSerializer.plainText().serialize(visible)
        }
        fun button(id: String) = (screen.buttons + listOfNotNull(screen.exitButton)).single { it.id.value == id }
        fun label(id: String) = plain(button(id).label)
        fun slot(index: Int) = requireNotNull(player.openInventory.topInventory.getItem(index)) { "Empty slot $index" }
        fun name(index: Int) = plain(requireNotNull(slot(index).itemMeta.displayName()))
        fun lore(index: Int) = slot(index).itemMeta.lore().orEmpty().joinToString("\n") { plain(it) }
        fun MockBukkitTestRuntime.press(index: Int, click: ClickType = ClickType.LEFT, tick: Boolean = true) {
            val event = InventoryClickEvent(player.openInventory, InventoryType.SlotType.CONTAINER, index,
                click, InventoryAction.PICKUP_ALL)
            callEvent(event)
            event.isCancelled shouldBe true
            if (tick) performTicks(1)
        }
        fun handoff(id: String, value: String = screen.inputs.singleOrNull()?.initial.orEmpty()) {
            input = value
            button(id).also { it.closeDialogBeforeAction shouldBe true }.onClick.handle(context)
        }
        fun click(id: String, value: String = screen.inputs.singleOrNull()?.initial.orEmpty()) {
            input = value
            button(id).also { it.closeDialogBeforeAction shouldBe false }.onClick.handle(context)
        }
    }
}
