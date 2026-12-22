package ru.arc.helpcenter

import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldContain
import io.kotest.matchers.string.shouldNotContain
import io.mockk.every
import io.mockk.mockk
import net.kyori.adventure.key.Key
import net.kyori.adventure.text.Component
import net.kyori.adventure.text.event.HoverEvent
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer
import org.bukkit.Material
import org.bukkit.NamespacedKey
import org.bukkit.entity.Player
import org.bukkit.event.inventory.ClickType
import org.bukkit.event.inventory.InventoryAction
import org.bukkit.event.inventory.InventoryClickEvent
import org.bukkit.event.inventory.InventoryType
import org.bukkit.persistence.PersistentDataType
import org.bukkit.inventory.ItemStack
import org.bukkit.plugin.Plugin
import org.junit.jupiter.api.Test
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
        ids() shouldBe listOf("chest")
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
        ids() shouldBe listOf("research")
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
        ids() shouldBe listOf("chest")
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

    private fun chest(test: Fixture.(MockBukkitTestRuntime) -> Unit) {
        MockBukkitTestRuntime.open().use { paper ->
            val plugin = paper.createSimplePlugin("PylonChest")
            val root = Files.createTempDirectory("pylon-chest")
            ArcMenus.initialize(plugin, root, ArcMenuConfiguration.prepare(root))
            try {
                val fixture = Fixture(plugin, paper.addPlayer("Researcher"))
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
            mockk<HelpCenterSettings> { every { decorationFont } returns "" }, navigation, { _, value -> screen = value }, this,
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
        fun plain(value: Component) = PlainTextComponentSerializer.plainText().serialize(value)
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
