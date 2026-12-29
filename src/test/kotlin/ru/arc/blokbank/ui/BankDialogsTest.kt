package ru.arc.blokbank.ui

import io.kotest.core.spec.style.FreeSpec
import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldContain
import io.mockk.mockk
import net.kyori.adventure.text.Component
import net.kyori.adventure.text.ComponentIteratorType
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer
import ru.arc.blokbank.BankCommand
import ru.arc.blokbank.BankDepositView
import ru.arc.blokbank.BankEvent
import ru.arc.blokbank.BankMarket
import ru.arc.blokbank.BankPlan
import ru.arc.blokbank.BankStatus
import ru.arc.blokbank.BankView
import ru.arc.paper.menu.DialogDecoration
import ru.arc.paper.menu.PaperDialogClickContext
import ru.arc.paper.menu.PaperDialogScreen

class BankDialogsTest : FreeSpec({
    val ui = BankLayout(DialogDecoration.library())
    val plain = BankLayout(null)
    val context = mockk<PaperDialogClickContext>()
    val empty = BankView(4, null, "Ремонт моста.", 7, 0, 0L, emptyList(), null, 0L)
    val full = empty.copy(revision = 8, event = BankEvent.CALL,
        deposit = BankDepositView(BankPlan.RISK, 10000, 965000L, 7, 0L, List(7) { -50 }))
    fun string(c: Component) = PlainTextComponentSerializer.plainText().serialize(c)
    fun body(s: PaperDialogScreen) = s.body.joinToString("\n") { string(it.text) }
    fun ids(s: PaperDialogScreen) = s.buttons.map { it.id.value }
    fun home(v: BankView) = ui.home(v, null, {}, {}, {}, {})
    fun click(s: PaperDialogScreen, id: String) = s.buttons.single { it.id.value == id }.onClick.handle(context)

    "choose a plan and amount before the only debit action, with the exact loss visible" {
        var choice: BankPlan? = null
        var amount = 0
        val sent = mutableListOf<BankCommand>()
        val plans = ui.plans { choice = it }
        ids(plans) shouldBe listOf("plan_safe", "plan_trade", "plan_risk")
        click(plans, "plan_risk")
        val amounts = ui.amounts(requireNotNull(choice)) { amount = it }
        ids(amounts) shouldBe BankPlan.AMOUNTS.map { "amount_$it" }
        click(amounts, "amount_10000")
        val confirm = plain.opening(empty, requireNotNull(choice), amount) { sent += it }
        body(confirm) shouldContain "9 650💰 — 11 050💰"
        body(confirm) shouldContain "убыток до 350💰"
        string(confirm.buttons.single().label) shouldBe "Внести 10 000💰"
        sent.isEmpty() shouldBe true
        click(confirm, "commit_open")
        sent shouldBe listOf(BankCommand.Open(4, BankPlan.RISK, 10000))
        body(plain.opening(empty, BankPlan.SAFE, 100) {}).contains("убыток") shouldBe false
    }

    "the check and receipt do not submit a withdrawal, the fresh confirmation does" {
        ids(home(empty)) shouldBe listOf("plans", "statement", "news")
        ids(home(full)) shouldBe listOf("close_offer", "event", "statement", "news")
        ids(home(full.copy(checkUntil = 42L))).first() shouldBe "check"
        body(home(full)) shouldContain "Срок истёк"
        var choice = -1
        val check = ui.story(BankStory.CHECK, null) { choice = it }
        val sent = mutableListOf<BankCommand>()
        click(check, "answer_3")
        val close = plain.closing(full, BankStory.CHECK.replies[choice].second) { sent += it }
        body(close) shouldContain "Проверка пройдена"
        body(close) shouldContain "−350💰"
        sent.isEmpty() shouldBe true
        click(close, "commit_close")
        sent shouldBe listOf(BankCommand.Close(8, 965000L))
        ids(ui.problem(BankStatus.PENDING) {}) shouldBe listOf("read")
    }

    "rates belong to the displayed bulletin, including a zero day and a loss" {
        val today = body(plain.news(empty.copy(news = BankMarket.FOG.headline)))
        today shouldContain "Надёжный  +0,12%"
        today shouldContain "Предприниматель  +0,05%"
        today shouldContain "Рискованный  -0,3%"
        today.contains("…") shouldBe false
        body(plain.news(empty.copy(news = BankMarket.GLUT.headline))) shouldContain "Предприниматель  0%"
        body(plain.news(empty)) shouldContain "+0,1% … +0,3%"
    }

    "all four scenes use buttons only and the caller has a second exchange" {
        val scenes = mutableListOf<BankStory>()
        val demo = ui.demo(null) { scenes += it }
        ids(demo).forEach { click(demo, it) }
        scenes shouldBe listOf(BankStory.CHECK, BankStory.CALL, BankStory.CARD, BankStory.MISTAKE)
        BankStory.CALL.next(0) shouldBe BankStory.CALLER
        for (scene in BankStory.entries) {
            val dialog = ui.story(scene, null) {}
            dialog.inputs.isEmpty() shouldBe true
            dialog.numberInputs.isEmpty() shouldBe true
            for ((i, reply) in scene.replies.withIndex()) {
                (scene.next(i) != null || reply.second.isNotBlank()) shouldBe true
            }
        }
        BankStory.CHECK.replies.size shouldBe 4
    }

    "every action fits with its pack icon, including the long amount and conditional choices" {
        val screens = listOf(home(empty), home(full), ui.demo(null) {}, ui.plans {}, ui.amounts(BankPlan.TRADE) {},
            ui.opening(empty, BankPlan.RISK, 10000) {}, ui.closing(full, null) {}, ui.problem(BankStatus.PENDING) {}) +
            BankStory.entries.map { ui.story(it, null) {} }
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
