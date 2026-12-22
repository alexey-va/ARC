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
import org.bukkit.entity.Player
import org.bukkit.inventory.ItemStack
import org.bukkit.plugin.Plugin
import org.junit.jupiter.api.Test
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

    private fun dialog(test: Fixture.() -> Unit) {
        MockBukkitTestRuntime.open().use { paper ->
            val fixture = Fixture(paper.createSimplePlugin("PylonHelp"), paper.addPlayer("Researcher"))
            fixture.navigation.use { fixture.test() }
        }
    }

    private class Fixture(plugin: Plugin, val player: Player) : PylonResearchSource {
        val baking = PylonResearch("pylon:baking", "Выпечка", 2, false, listOf(
            PylonItem("pylon:flour", "Мука", "Flour"),
            PylonItem("pylon:dough", "Тесто", "Dough"),
            PylonItem("pylon:monster_jerky", "Вяленое мясо монстра", "Monster Jerky", "Из него можно сделать кожу."),
        ), "Baking")
        val tape = PylonResearch("pylon:tape_measure", "Измерения", 3, false,
            listOf(PylonItem("pylon:tape_measure", "Рулетка", "Tape Measure")), "Measuring")
        var snapshot: PylonSnapshot? = PylonSnapshot(2, listOf(baking, tape))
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

        override fun snapshot(player: Player) = snapshot
        override fun icon(player: Player, itemId: String): ItemStack? {
            iconRequests += itemId
            return icon
        }

        override fun learn(player: Player, id: String, expectedCost: Long): PylonLearnResult {
            payments += id to expectedCost
            if (outcome == PylonLearnResult.LEARNED) {
                val before = requireNotNull(snapshot)
                snapshot = PylonSnapshot(before.points - expectedCost, before.researches.map {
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
        fun click(id: String, value: String = screen.inputs.singleOrNull()?.initial.orEmpty()) {
            input = value
            button(id).also { it.closeDialogBeforeAction shouldBe false }.onClick.handle(context)
        }
    }
}
