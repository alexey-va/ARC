@file:Suppress("INVISIBLE_MEMBER", "INVISIBLE_REFERENCE") // Core's non-interactive grid cells.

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
import org.bukkit.entity.Player
import org.bukkit.event.player.PlayerResourcePackStatusEvent.Status
import org.bukkit.inventory.ItemStack
import org.bukkit.plugin.Plugin
import org.junit.jupiter.api.Test
import org.mockbukkit.mockbukkit.ServerMock
import org.mockbukkit.mockbukkit.entity.PlayerMock
import ru.arc.gui.ArcMenus
import ru.arc.paper.menu.PaperDialogClickContext
import ru.arc.paper.menu.PaperDialogScreen
import ru.arc.paper.testing.MockBukkitTestRuntime

class HelpCenterPylonControllerTest {
    @Test
    fun `filters and page positions survive three trips through a card and a short final page`() = dialog {
        val many = (1..19).map { PylonItem("pylon:part_$it", "Деталь $it", "Part $it") }
        snapshot = PylonSnapshot(2, (1..19).map { baking.copy(id = "pylon:group_$it", name = "Группа $it", items = many) } +
            listOf(baking.copy(cost = 3), tape.copy(learned = true)))
        open()
        click("search")
        click("available")
        results().size shouldBe 18
        ids().takeLast(4) shouldBe listOf("search", "guide", "fill_previous", "next")
        label("fill_previous") shouldBe ""
        click("next")
        repeat(3) {
            results() shouldBe listOf("Группа 19 ›")
            ids().takeLast(2) shouldBe listOf("previous", "fill_next")
            click("result_0")
            ids().count { it.startsWith("item_") } shouldBe 18
            ids().takeLast(2) shouldBe listOf("fill_previous", "next")
            click("next")
            ids().takeLast(2) shouldBe listOf("previous", "fill_next")
            click("item_0")
            plain(screen.title) shouldBe "Деталь 19"
            click("back")
            label("item_0") shouldBe "Деталь 19 ›"
            click("back")
        }
        click("search")
        click("learned")
        results() shouldBe listOf("✔ Измерения ›")
        click("result_0")
        ids().contains("learn") shouldBe false
        click("back")
        click("search")
        click("learned")
        results().size shouldBe 20
        click("back")
        click("back")
        click("back")
        returns shouldBe 1
        payments shouldBe emptyList()
    }

    @Test
    fun `returning through native dialog history keeps both the submitted filter and the query`() = dialog {
        open()
        click("search")
        val resume = requireNotNull(navigation.returnTarget(player))
        click("available", "  Тесто ")
        resume()
        screen.inputs.single().initial shouldBe "Тесто"
        label("available") shouldContain "Снять фильтр"
        click("search")
        results().size shouldBe 1
        click("back")
        click("available", "")
        results().size shouldBe 2
        payments shouldBe emptyList()
    }

    @Test
    fun `one purchase from an item unlocks the whole group and stale callbacks cannot charge twice`() = dialog {
        open()
        click("all")
        click("result_0")
        click("item_1")
        val pay = button("learn")
        label("learn") shouldBe "Изучить технологию за 2 очка"
        click("learn")
        payments shouldBe listOf("pylon:baking" to 2L)
        plain(screen.title) shouldBe "Тесто"
        body() shouldContain "Изучено"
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
        click("all")
        click("result_0")
        snapshot = PylonSnapshot(20, listOf(baking.copy(cost = 11)))
        click("learn")
        body() shouldContain "изменились"
        click("refresh")
        label("learn") shouldBe "Изучить за 11 очков"
        snapshot = PylonSnapshot(20, listOf(baking.copy(cost = 11, items = baking.items.take(1))))
        click("learn")
        body() shouldContain "изменились"
        click("refresh")
        snapshot = snapshot!!.copy(points = 8)
        click("learn")
        body() shouldContain "Не хватает"
        click("refresh")
        label("guide") shouldContain "3 очка"
        ids().contains("learn") shouldBe false
        click("guide")
        body() shouldContain "3 секунды"
        click("recipe")
        body() shouldContain "Стеклянная панель"
        click("back")
        click("back")
        payments shouldBe emptyList()
        snapshot = PylonSnapshot(2, listOf(baking.copy(cost = null)))
        navigation.returnTarget(player)!!.invoke()
        body() shouldContain "Цена неизвестна"
        ids().contains("learn") shouldBe false
    }

    @Test
    fun `rejected commits and disappeared data stay inside the dialog and never auto retry`() = dialog {
        open()
        click("all")
        click("result_0")
        for ((rejection, message) in listOf(
            PylonLearnResult.UNAVAILABLE to "Не удалось подтвердить",
            PylonLearnResult.CHANGED to "изменились",
            PylonLearnResult.INSUFFICIENT to "Не хватает очков",
            PylonLearnResult.ALREADY_LEARNED to "уже изучили",
        )) {
            outcome = rejection
            click("learn")
            body() shouldContain message
            ids() shouldBe listOf("refresh")
            click("refresh")
        }
        payments.size shouldBe 4
        snapshot = null
        click("learn")
        ids() shouldBe listOf("refresh")
        body() shouldContain "загрузить исследования"
        snapshot = PylonSnapshot(0, listOf(tape))
        click("refresh")
        body() shouldContain "Состав технологий изменился"
        payments.size shouldBe 4
        click("back")
        results().single() shouldContain "Измерения"
    }

    @Test
    fun `prices and remaining points agree with the number in Russian`() {
        listOf(1L, 2L, 5L, 11L, 21L, 22L).map(::pylonPoints) shouldBe
            listOf("1 очко", "2 очка", "5 очков", "11 очков", "21 очко", "22 очка")
    }

    @Test
    fun `a stale paid action cannot study or show a shortage after the shared profile disappears`() = dialog {
        snapshot = snapshot!!.copy(remote = true)
        open()
        click("search")
        click("available")
        click("result_0")
        snapshot = snapshot!!.copy(points = 999, initialized = false)
        click("learn")
        ids().contains("learn") shouldBe false
        body() shouldNotContain "999"
        body() shouldContain "зайдите на Выживание"
        snapshot = snapshot!!.copy(points = 0)
        click("item_0")
        body() shouldNotContain "Нужно ещё"
        click("back")
        click("back")
        results().size shouldBe 2
        payments shouldBe emptyList()
    }

    @Test
    fun `vanilla sulfur stays in the grid without an ingredient button even when it has a factory recipe`() = dialog(packed = true) {
        val smelting = PylonSharedCatalog(pylonDescriptions()).entries.getValue("pylon:smelting_2")
        snapshot = PylonSnapshot(20, listOf(smelting))
        open()
        click("all")
        click("result_0")
        plain(screen.title) shouldContain "Плавка II"
        label("item_2") shouldContain "Серный порошок"
        click("item_2")
        click("recipe")
        body() shouldContain "144 мВ"
        click("variant")
        body() shouldContain "Серный порошок ×9"
        body() shouldContain "Сера"
        ids().none { it.startsWith("part_") } shouldBe true
        ids().contains("variant") shouldBe true
        click("back")
        plain(screen.title) shouldContain "Серный порошок"
        payments shouldBe emptyList()
    }

    @Test
    fun `basic items and uses keep their last page after opening an entry`() = dialog {
        open()
        click("basics")
        ids().count { it.startsWith("basic_") } shouldBe 20
        ids().takeLast(2) shouldBe listOf("fill_previous", "next")
        click("next")
        ids().count { it.startsWith("basic_") } shouldBe 20
        ids().takeLast(2) shouldBe listOf("previous", "fill_next")
        val lastItem = tip("basic_19")
        click("basic_19")
        click("back")
        tip("basic_19") shouldBe lastItem
        click("back")
        click("search")
        click("search", "Mixing Pot")
        click("basic_0")
        click("uses")
        ids().count { it.startsWith("use_") } shouldBe 20
        ids().takeLast(2) shouldBe listOf("fill_previous", "next")
        click("next")
        ids().takeLast(2) shouldBe listOf("previous", "next")
        click("next")
        ids().takeLast(4) shouldBe listOf("use_4", "fill_tail", "previous", "fill_next")
        val lastRecipe = tip("use_4")
        click("use_4")
        click("back")
        tip("use_4") shouldBe lastRecipe
        payments shouldBe emptyList()
    }

    @Test
    fun `fluid recipes show volume and the whole press list can be filtered by the input`() = dialog(packed = true) {
        open()
        click("guide")
        click("fluids")
        screen.id shouldBe "help.pylon.fluids"
        ids().count { it.startsWith("basic_") } shouldBe 20
        ids().takeLast(2) shouldBe listOf("fill_previous", "next")
        click("next")
        ids().count { it.startsWith("basic_") } shouldBe 6
        ids().takeLast(2) shouldBe listOf("previous", "fill_next")
        click("back")
        click("back")
        click("search")
        click("search", "Plant Oil")
        click("basic_0")
        click("recipe")
        click("variant")
        screen.id shouldBe "help.pylon.sources.0"
        ids().count { it.startsWith("source_") } shouldBe 16
        ids().takeLast(4) shouldBe listOf("search", "fill_tail", "fill_previous", "next")
        val first = label("source_0")
        click("next")
        ids().takeLast(4) shouldBe listOf("search", "fill_tail", "previous", "next")
        label("previous") shouldContain "Страница 1"
        label("next") shouldContain "Страница 3"
        repeat(3) { click("next") }
        ids().count { it.startsWith("source_") } shouldBe 3
        ids().takeLast(2) shouldBe listOf("previous", "fill_next")
        repeat(4) { click("previous") }
        label("source_0") shouldBe first
        click("search", "Листва джунглей")
        tip("source_0") shouldContain "Листья тропического дерева"
        click("search", "пшениц")
        label("source_0") shouldContain "100 мВ"
        label("source_1") shouldContain "30 мВ"
        click("source_1")
        body() shouldContain "Семена пшеницы"
        body() shouldContain "Растительное масло · 30 мВ"
        click("back")
        screen.id shouldBe "help.pylon.basic"
        payments shouldBe emptyList()
    }

    @Test
    fun `every visible technology belongs to one named group and has a specific explanation`() {
        val catalog = PylonSharedCatalog(pylonDescriptions())
        val all = catalog.entries.values.toList()
        val groups = PylonGuide.groups(all.reversed())
        groups.size shouldBe 8
        groups.values.flatten().map { it.id }.sorted() shouldBe all.map { it.id }.sorted()
        groups.values.all { it.size <= PylonAtlas.SIZE } shouldBe true
        for ((group, studies) in groups) {
            (PylonArt.width(group.name) <= PylonArt.NAME_WIDTH) shouldBe true
            for (research in studies) {
                val purpose = requireNotNull(PylonGuide.purpose(research)) { research.id }
                purpose.isNotBlank() shouldBe true
                (PylonArt.wrap(purpose, 220).size <= 2) shouldBe true
                (PylonArt.wrap(purpose, 147).size <= 5) shouldBe true
                if (research.items.size > 8) (PylonArt.width(purpose) <= 220) shouldBe true
            }
        }
        val visible = all.first().copy(cost = 27)
        val newEntry = visible.copy(id = "pylon:not_in_guide")
        val partial = PylonGuide.groups(listOf(newEntry, visible))
        partial.values.flatten() shouldBe listOf(visible, newEntry)
        partial.keys.last().name shouldBe "Другие"
    }

    @Test
    fun `getting started without Rebar gives the loupe steps but never invents a balance`() = dialog {
        snapshot = null
        controller.open(player)
        screen.exitButton shouldBe null
        screen.buttons shouldBe emptyList()
        for (s in listOf("Survival", "лупу на верстаке", "стеклянную панель", "4 медных слитка",
            "ПКМ 3 секунды", "выброшенный предмет", "Блок или предмет расходуется")) body() shouldContain s
        body() shouldNotContain "0 очков"
        open()
        click("back")
        returns shouldBe 1
        payments shouldBe emptyList()
    }

    @Test
    fun `the factory shows eight groups and one illustrated button per technology or item`() = dialog(true) {
        snapshot = PylonSharedCatalog(pylonDescriptions()).snapshot(PylonProgress(0, emptySet()))
        open()
        plain(screen.title) shouldContain "ЗАВОД"
        plain(requireNotNull(screen.externalTitle)) shouldBe "Завод"
        val sign = (screen.title as TranslatableComponent).arguments()[1].value() as Component
        sign.children().any { it.font() == Key.key("arc:h3") && plain(it) == "ЗАВОД" } shouldBe true
        body() shouldContain "лупой"
        body() shouldContain "0 из 72"
        body() shouldContain POINT
        body() shouldContain "\uE190"
        ids().count { it.startsWith("group_") } shouldBe 8
        ids().take(2) shouldBe listOf("search", "guide")
        ids().takeLast(2) shouldBe listOf("all", "basics")
        tip("group_home") shouldContain "Всё напоказ"
        click("group_home")
        body() shouldContain "\uE190"
        results().size shouldBe 10
        ids().contains("next") shouldBe false
        tip("result_0") shouldContain "пьедестале"
        tip("result_0") shouldContain "Хлопушка с конфетти"
        tip("result_0") shouldContain "Цена 2"
        tip("result_0") shouldContain "У вас 0"
        label("result_0") shouldContain POINT
        label("result_0") shouldNotContain "оч."
        click("result_0")
        body() shouldContain "пьедестале"
        body() shouldContain Character.toString(0xF2007)
        body() shouldContain Character.toString(0xF3200)
        body() shouldContain "Цена "
        body() shouldContain "У вас "
        useArt = false
        body() shouldContain "Цена 2 очка"
        body() shouldNotContain Character.toString(0xF2007)
        useArt = true
        ids().filterNot { it.startsWith("fill_") } shouldBe listOf("item_0", "item_1", "guide")
        tip("item_1") shouldContain "Выпускает конфетти"
        tip("item_1") shouldNotContain "Confetti"
        click("item_1")
        body() shouldContain "Выпускает конфетти"
        body() shouldNotContain "Popper"
        label("guide") shouldContain POINT
        tip("guide") shouldContain "3 секунды"
        tip("guide") shouldContain "израсходуется"
        click("recipe")
        body() shouldContain "Хлопушка с конфетти ×1"
        click("back")
        click("back")
        click("back")
        plain(screen.title) shouldContain "Быт и лечение"
        payments shouldBe emptyList()
    }

    @Test
    fun `the largest technology shows eighteen items then ten with its learned status on the compact panel`() = dialog(true) {
        val largest = PylonSharedCatalog(pylonDescriptions()).entries.values.maxBy { it.items.size }
        snapshot = PylonSnapshot(0, listOf(largest))
        open()
        click("all")
        click("result_0")
        ids().count { it.startsWith("item_") } shouldBe 18
        ids().takeLast(2) shouldBe listOf("fill_previous", "next")
        body() shouldContain "\uE190"
        body() shouldContain requireNotNull(PylonGuide.purpose(largest))
        body() shouldContain POINT
        body().lines().size shouldBe 2
        snapshot = snapshot!!.copy(researches = listOf(largest.copy(learned = true)))
        click("next")
        ids().count { it.startsWith("item_") } shouldBe 10
        ids().takeLast(2) shouldBe listOf("previous", "fill_next")
        body() shouldContain "\uE190"
        body() shouldContain "Изучено"
        body() shouldNotContain "Цена "
        body().lines().size shouldBe 2
        payments shouldBe emptyList()
    }

    @Test
    fun `twenty technologies per page retain their order and position when the resource pack changes`() = dialog(true) {
        val all = PylonSharedCatalog(pylonDescriptions()).entries.values.toList()
        snapshot = PylonSnapshot(10, all)
        open()
        click("all")
        val exit = requireNotNull(screen.exitButton)
        ArcMenus.prepareDialog(screen, true, exit).buttons.map { it.width } shouldBe List(22) { 143 }
        ids().takeLast(2) shouldBe listOf("fill_previous", "next")
        button("fill_previous").isDecoration shouldBe true
        tip("fill_previous") shouldBe ""
        label("fill_previous") shouldContain Character.toString(0xF9091)
        useArt = false
        label("fill_previous") shouldBe ""
        useArt = true
        label("next") shouldContain "Страница 2"
        val titles = buildList {
            repeat(4) { page ->
                results().size shouldBe if (page == 3) 12 else 20
                results().indices.forEach { index -> add(tip("result_$index").substringBefore('\n')) }
                if (page in 1..2) ids().takeLast(2) shouldBe listOf("previous", "next")
                if (page < 3) click("next")
            }
        }
        titles shouldBe all.map { it.name }
        ids().takeLast(2) shouldBe listOf("previous", "fill_next")
        button("fill_next").isDecoration shouldBe true
        tip("fill_next") shouldBe ""
        label("fill_next") shouldContain Character.toString(0xF9091)
        tip("result_0") shouldContain all[60].name
        (player as AtlasPlayer).pack = Status.DECLINED
        player.pylonArtwork(true) shouldBe false
        click("result_0")
        plain(screen.title) shouldContain all[60].name
        click("back")
        tip("result_0") shouldContain all[60].name
        label("fill_next") shouldBe ""
        repeat(3) { click("previous") }
        tip("result_0") shouldContain all.first().name
        ids().takeLast(2) shouldBe listOf("fill_previous", "next")
        payments shouldBe emptyList()
    }

    @Test
    fun `Russian and English queries keep the actual search and show only the Russian article`() = dialog {
        val event = HoverEvent.showItem(Key.key("minecraft:paper"), 1)
        icon = mockk<ItemStack> { every { asHoverEvent() } returns event }
        for (q in listOf("BAKING", "вЫпеЧКа", "Dough", "тЕсТо")) {
            open()
            click("search")
            click("search", "  $q  ")
            results().size shouldBe 1
            click("result_0")
            if (q.lowercase() in listOf("dough", "тесто")) {
                screen.id shouldBe "help.pylon.match"
                body() shouldNotContain "Dough"
                screen.body.first().text.hoverEvent() shouldBe event
                iconRequests.last() shouldBe "pylon:dough"
                click("research")
                click("item_1")
                screen.id shouldBe "help.pylon.item"
                click("back")
                click("back")
                screen.id shouldBe "help.pylon.match"
            } else {
                screen.id shouldBe "help.pylon.research"
                body() shouldNotContain "Baking"
            }
            click("back")
            click("back")
            screen.inputs.single().initial shouldBe q
        }
        click("search", "нет такого")
        results() shouldBe emptyList()
        body() shouldContain "Совпадений нет"
        click("search")
        click("clear")
        screen.inputs.single().initial shouldBe ""
        payments shouldBe emptyList()
    }

    @Test
    fun `an item with the technology name is one direct search hit and a regular catalogue entry`() = dialog {
        val item = PylonItem("pylon:diesel_booster", "Дизельный ускоритель", "Diesel Booster")
        snapshot = PylonSnapshot(10, listOf(tape.copy(name = item.name, originalName = item.originalName, items = listOf(item))))
        open()
        click("all")
        click("result_0")
        screen.id shouldBe "help.pylon.research"
        for (query in listOf(item.name, item.originalName)) {
            open()
            click("search")
            click("search", query)
            results().size shouldBe 1
            click("result_0")
            screen.id shouldBe "help.pylon.match"
        }
    }

    @Test
    fun `vanilla inputs keep their quantities without instructions for the loupe and charcoal block`() = dialog(true) {
        open()
        click("guide")
        click("recipe")
        body() shouldContain "Медный слиток"
        body() shouldContain "Стеклянная панель"
        ids().none { it.startsWith("part_") } shouldBe true
        open()
        click("search")
        click("search", "Block of Charcoal")
        click("basic_0")
        click("recipe")
        ids().none { it.startsWith("part_") } shouldBe true
        body() shouldContain "Блок древесного угля"
        payments shouldBe emptyList()
    }

    @Test
    fun `the illustrated same-name card confirms successful research and remaining points`() = dialog(true) {
        val booster = PylonSharedCatalog(pylonDescriptions()).entries.getValue("pylon:diesel_booster")
        snapshot = PylonSnapshot(100, listOf(booster))
        open()
        click("all")
        click("result_0")
        click("item_0")
        click("learn")
        body() shouldContain "Изучено"
        body() shouldContain "У вас"
        ids().contains("learn") shouldBe false
        payments.size shouldBe 1
        open()
        click("search")
        click("search", booster.name)
        click("result_0")
        label("research") shouldContain "К технологии ›"
        tip("research") shouldContain booster.name
    }

    @Test
    fun `shapeless cleansing potion names the result and opens its ingredient directly`() = dialog(true) {
        snapshot = PylonSharedCatalog(pylonDescriptions()).snapshot(PylonProgress(0, emptySet()))
        open()
        click("group_home")
        click("result_9")
        click("item_0")
        body() shouldNotContain "Cleansing Potion"
        body() shouldContain "25"
        body() shouldContain "У вас"
        label("guide") shouldContain "25"
        tip("guide") shouldContain "лупу"
        click("recipe")
        body() shouldContain "Результат · Зелье очищения ×1"
        body() shouldContain "в любые ячейки верстака"
        ids().contains("method") shouldBe false
        body() shouldContain "Зелье исцеления"
        ids().contains("part_0") shouldBe false
        label("part_1") shouldContain "Антисептик"
        tip("part_1") shouldContain "Смесительный котёл"
        tip("part_1") shouldContain "1 ведро · 1000 мВ"
        val first = body()
        click("part_1")
        screen.id shouldBe "help.pylon.recipe.1"
        click("back")
        body() shouldBe first
        payments shouldBe emptyList()
    }

    @Test
    fun `station steps and ingredient previews do not consume points or lose the return path`() = dialog(true) {
        player.gameMode = GameMode.CREATIVE
        open()
        click("all")
        click("result_0")
        click("item_1")
        click("recipe")
        body() shouldContain "Смесительный котёл"
        tip("part_0") shouldContain "Пшеница"
        tip("part_1") shouldContain "250 мВ"
        click("method")
        body() shouldContain "огонь"
        click("station")
        screen.id shouldBe "help.pylon.recipe.1"
        click("back")
        click("back")
        repeat(3) {
            click("part_0")
            body() shouldContain "Пшеница"
            click("back")
            screen.id shouldBe "help.pylon.recipe.0"
        }
        click("back")
        click("uses")
        click("use_0")
        body() shouldContain "Тесто"
        payments shouldBe emptyList()
    }

    @Test
    fun `the catalogue quotes the price even before a profile exists without inventing a balance`() = dialog {
        snapshot = snapshot!!.copy(remote = true, initialized = false, points = 9999)
        open()
        click("all")
        tip("result_0") shouldContain "Цена 2 очка"
        click("result_0")
        body() shouldContain "Цена 2 очка"
        body() shouldNotContain "9999"
        click("item_0")
        body() shouldContain "Цена 2 очка"
        body() shouldNotContain "У вас"
        ids().contains("learn") shouldBe false
    }

    @Test
    fun `unknown progress supports basics and fluids but never shows a balance or buy action`() = dialog(true) {
        snapshot = snapshot!!.copy(remote = true, initialized = false, points = 9999)
        for ((name, caption) in listOf("Loupe" to "Лупа", "Лупа" to "Лупа", "Plant Oil" to "Растительное масло")) {
            open()
            body() shouldNotContain "9999"
            click("search")
            ids().intersect(setOf("available", "learned")) shouldBe emptySet()
            click("search", name)
            tip("basic_0") shouldContain caption
            click("basic_0")
            ids().contains("learn") shouldBe false
            click("recipe")
            screen.id shouldBe "help.pylon.recipe.0"
        }
        open()
        click("all")
        click("result_0")
        ids().contains("learn") shouldBe false
        body() shouldContain "зайдите на Выживание"
        payments shouldBe emptyList()
    }

    @Test
    fun `a pending shared profile can reload without retrying a payment`() = dialog {
        val ready = snapshot!!.copy(remote = true)
        val pending = "Загружаем ваш прогресс."
        unavailable = pending
        snapshot = null
        open()
        body() shouldBe pending
        snapshot = ready
        click("refresh")
        click("all")
        click("result_0")
        snapshot = null
        click("learn")
        body() shouldBe pending
        snapshot = ready
        click("refresh")
        payments shouldBe emptyList()
        val old = button("learn")
        click("learn")
        old.onClick.handle(context)
        payments shouldBe listOf(baking.id to 2L)
        body() shouldContain "0 очков"
    }

    @Test
    fun `pending proxy pack has a complete text branch without custom glyphs`() = dialog(true) {
        (player as AtlasPlayer).pack = null
        player.pylonArtwork(false) shouldBe false
        player.pylonArtwork(true) shouldBe true
        useArt = false
        fun readable() {
            val text = listOf(plain(screen.title), body()) + screen.buttons.map { plain(it.label) + plain(it.tooltip) }
            text.joinToString("").codePoints().anyMatch { it in 0xE000..0xF8FF || it in 0xF0000..0xFFFFD } shouldBe false
        }
        open()
        readable()
        body() shouldContain "2 очка"
        click("all")
        readable()
        click("result_0")
        readable()
        label("learn") shouldContain "2 очка"
        click("item_1")
        readable()
        click("recipe")
        readable()
        body() shouldContain "Вода · 250 мВ"
        payments shouldBe emptyList()
    }

    private companion object {
        val POINT = Character.toString(0xF3628)
    }

    private class AtlasPlayer(server: ServerMock) : PlayerMock(server, "AtlasReader") {
        var pack: Status? = Status.SUCCESSFULLY_LOADED
        override fun getResourcePackStatus() = pack
    }

    private fun dialog(packed: Boolean = false, test: Fixture.() -> Unit) {
        MockBukkitTestRuntime.open().use { paper ->
            val player = if (packed) AtlasPlayer(paper.server).also { paper.server.addPlayer(it) }
                else paper.addPlayer("Researcher")
            val fixture = Fixture(paper.createSimplePlugin("PylonHelp"), player)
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
        fun tip(id: String) = plain(button(id).tooltip)
        fun plain(value: Component): String {
            fun resolve(node: Component): Component {
                if (node is TranslatableComponent) {
                    if (node.key() == "arc.ui.pylon.atlas") {
                        return resolve(node.arguments()[if (useArt) 1 else 0].value() as Component)
                    }
                    return Component.text(node.fallback().orEmpty())
                }
                return node.children(node.children().map(::resolve))
            }
            return PlainTextComponentSerializer.plainText().serialize(resolve(value))
        }
        var useArt = true
        fun button(id: String) = (screen.buttons + listOfNotNull(screen.exitButton)).single { it.id.value == id }
        fun label(id: String) = plain(button(id).label)
        fun click(id: String, value: String = screen.inputs.singleOrNull()?.initial.orEmpty()) {
            input = value
            button(id).also { it.closeDialogBeforeAction shouldBe false }.onClick.handle(context)
            ids().any { "chest" in it || it == "components" } shouldBe false
            ids().distinct().size shouldBe screen.buttons.size
        }
    }
}
