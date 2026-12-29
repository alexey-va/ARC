package ru.arc.blokbank.ui

import io.kotest.core.spec.style.FreeSpec
import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldContain
import io.mockk.mockk
import net.kyori.adventure.text.Component
import net.kyori.adventure.text.ComponentIteratorType
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer
import ru.arc.blokbank.BANK_LIMIT
import ru.arc.blokbank.BANK_SLOTS
import ru.arc.blokbank.BankCommand
import ru.arc.blokbank.BankDepositView
import ru.arc.blokbank.BankMarket
import ru.arc.blokbank.BankPlan
import ru.arc.blokbank.BankStatus
import ru.arc.blokbank.BankView
import ru.arc.paper.menu.DialogDecoration
import ru.arc.paper.menu.PaperDialogClickContext
import ru.arc.paper.menu.PaperDialogScreen
import java.util.UUID

class BankDialogsTest : FreeSpec({
    val ui = BankLayout(DialogDecoration.library())
    val plain = BankLayout(null)
    val context = mockk<PaperDialogClickContext>()
    val empty = BankView(4, emptyList(), "Ремонт моста.", 7, 0, 0L, emptyList())
    fun term(i: Int, plan: BankPlan = BankPlan.FARM, sum: Int = 500) = BankDepositView(
        plan, sum, sum * 100L, 0, 1800580000000L, emptyList(), UUID(0, i.toLong()), 1800493600000L, 0L)
    val pair = empty.copy(revision = 8, deposits = listOf(term(1), term(2)))
    val full = empty.copy(deposits = List(BANK_SLOTS) { term(it, BankPlan.offers[it]) })
    fun string(c: Component) = PlainTextComponentSerializer.plainText().serialize(c)
    fun body(s: PaperDialogScreen) = s.body.joinToString("\n") { string(it.text) }
    fun ids(s: PaperDialogScreen) = s.buttons.map { it.id.value }
    fun home(v: BankView) = ui.home(v, null, open = {}, {}, {}, {})
    fun click(s: PaperDialogScreen, id: String) = s.buttons.single { it.id.value == id }.onClick.handle(context)

    "only the six industries accept new deposits, with a final debit and explicit risk" {
        var choice: BankPlan? = null
        var amount = 0
        val sent = mutableListOf<BankCommand>()
        val plans = ui.plans { choice = it }
        ids(plans) shouldBe listOf("plan_farm", "plan_forest", "plan_build", "plan_market", "plan_mine", "plan_port")
        click(plans, "plan_port")
        val amounts = ui.amounts(empty, requireNotNull(choice)) { amount = it }
        ids(amounts) shouldBe BankPlan.AMOUNTS.map { "amount_$it" }
        click(amounts, "amount_10000")
        val confirm = plain.opening(empty, requireNotNull(choice), amount) { sent += it }
        body(confirm) shouldContain "9 650💰 — 11 050💰"
        body(confirm) shouldContain "убыток до 350💰"
        string(confirm.buttons.single().label) shouldBe "Внести 10 000💰"
        sent.isEmpty() shouldBe true
        click(confirm, "commit_open")
        sent shouldBe listOf(BankCommand.Open(4, BankPlan.PORT, 10000))
        body(plain.opening(empty, BankPlan.FARM, 100) {}).contains("убыток") shouldBe false
    }

    "selecting the second identical deposit binds both the inspection and new confirmation to its id" {
        val sent = mutableListOf<BankCommand>()
        var selected: BankDepositView? = null
        val home = plain.home(pair, null, open = {}, { selected = it }, {}, {})
        ids(home) shouldBe listOf("deposit_1", "deposit_2", "plans", "statement", "news")
        string(home.buttons[0].label) shouldContain "№1  Фермы"
        string(home.buttons[1].label) shouldContain "№2  Фермы"
        click(home, "deposit_2")
        val term = requireNotNull(selected)
        term.id shouldBe pair.deposits[1].id
        val inspection = plain.inspection(pair, term) { sent += it }
        body(inspection) shouldContain "Вклад №2  Фермы"
        click(inspection, "answer_3")
        val fresh = pair.copy(revision = 9)
        val close = plain.closing(fresh, term, BankStory.CHECK.replies[3].second) { sent += it }
        string(close.title) shouldContain "Закрыть вклад №2?"
        body(close) shouldContain "Проверка пройдена"
        body(close) shouldContain string(date(term.openedAt))
        sent shouldBe listOf(BankCommand.Explain(8, term.id, 3))
        click(close, "commit_close")
        sent.last() shouldBe BankCommand.Close(9, term.id, 50000)
        ids(ui.problem(BankStatus.PENDING) {}) shouldBe listOf("read")
    }

    "slot and aggregate limits independently hide new deposits and oversize amounts" {
        ids(home(empty)) shouldBe listOf("plans", "statement", "news")
        ids(home(full)) shouldBe (1..BANK_SLOTS).map { "deposit_$it" } + listOf("statement", "news")
        ids(ui.amounts(full, BankPlan.FARM) {}) shouldBe emptyList()
        val legacy = term(1, BankPlan.RISK, 10000)
        val old = empty.copy(deposits = listOf(legacy))
        ids(home(old)).contains("plans") shouldBe true
        body(plain.closing(old, legacy, null) {}) shouldContain "Рискованный"
        val almost = old.copy(deposits = listOf(legacy, term(2, sum = 5000), term(3, sum = 2500)))
        val remaining = BANK_LIMIT - 17500
        ids(ui.amounts(almost, BankPlan.FARM) {}) shouldBe BankPlan.AMOUNTS.filter { it <= remaining }.map { "amount_$it" }
        body(home(almost)) shouldContain string(coins(remaining * 100L))
        val atLimit = old.copy(deposits = listOf(legacy, term(2, sum = 10000)))
        ids(home(atLimit)).contains("plans") shouldBe false
        ids(ui.amounts(atLimit, BankPlan.MINE) {}) shouldBe emptyList()
    }

    "bulletin rates cover all industries without suggesting discontinued plans" {
        for (day in BankMarket.entries) {
            val today = body(plain.news(empty.copy(news = day.headline)))
            for (plan in BankPlan.offers) today shouldContain "${plan.title}  ${string(rate(day.rate(plan)))}"
            today.contains("…") shouldBe false
            today.contains(BankPlan.SAFE.title) shouldBe false
        }
        body(plain.news(empty)) shouldContain "+0,1% … +0,3%"
    }

    "only three demo scenes remain and all replies work without text input" {
        val scenes = mutableListOf<BankStory>()
        val demo = ui.demo(null) { scenes += it }
        ids(demo).forEach { click(demo, it) }
        scenes shouldBe listOf(BankStory.CHECK, BankStory.CARD, BankStory.MISTAKE)
        for (scene in BankStory.entries) {
            val answers = mutableListOf<Int>()
            val dialog = ui.story(scene) { answers += it }
            dialog.inputs.isEmpty() shouldBe true
            dialog.numberInputs.isEmpty() shouldBe true
            ids(dialog).forEach { click(dialog, it) }
            answers shouldBe scene.replies.indices.toList()
            scene.replies.all { it.second.isNotBlank() } shouldBe true
        }
    }

    "every action fits with its pack icon, including the long amount and conditional choices" {
        val screens = listOf(home(empty), home(full), ui.demo(null) {}, ui.plans {}, ui.amounts(empty, BankPlan.PORT) {},
            ui.opening(empty, BankPlan.MINE, 10000) {}, ui.closing(pair, pair.deposits.last(), null) {},
            ui.problem(BankStatus.PENDING) {}) + BankStory.entries.map { ui.story(it) {} }
        screens.forEach { screen ->
            screen.buttons.forEach { button ->
                button.closeDialogBeforeAction shouldBe false
                button.label.iterable(ComponentIteratorType.DEPTH_FIRST).count {
                    it.font()?.asString() == "arc:dialog_button_icons"
                } shouldBe 1
            }
        }
        string(coins(-1)) shouldBe "−0,01💰"
        string(coins(10005)) shouldBe "100,05💰"
    }
})
