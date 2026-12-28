package ru.arc.board.agreements

import com.google.gson.GsonBuilder
import io.kotest.assertions.throwables.shouldThrow
import io.kotest.core.spec.style.FreeSpec
import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldContain
import io.mockk.every
import io.mockk.mockk
import io.mockk.mockkObject
import net.kyori.adventure.text.Component
import net.kyori.adventure.text.ComponentIteratorType
import net.kyori.adventure.text.format.NamedTextColor
import net.kyori.adventure.text.serializer.gson.GsonComponentSerializer
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer
import org.bukkit.entity.Player
import ru.arc.board.BoardReceipt
import ru.arc.board.ReceiptState
import ru.arc.board.guis.GRID_WIDTH
import ru.arc.board.money.BoardTransfer
import ru.arc.gui.ArcMenus
import ru.arc.paper.menu.DialogDecoration
import ru.arc.paper.menu.DialogHeading
import ru.arc.paper.menu.DialogTextLayout
import ru.arc.paper.menu.PaperDialogClickContext
import ru.arc.paper.menu.PaperDialogInputId
import ru.arc.paper.menu.PaperDialogScreen
import java.nio.file.Files
import java.nio.file.Path
import java.time.Instant
import java.util.UUID

class AgreementDialogsTest : FreeSpec({
    val ui = AgreementDialogLayout(DialogDecoration.library())
    val plain = AgreementDialogLayout(null)
    val customer = Party(UUID.randomUUID(), "Kedr")
    val contractor = Party(UUID.randomUUID(), "Sparrow")
    val staff = UUID.randomUUID()
    val now = Instant.parse("2026-12-28T09:00:00Z").toEpochMilli()
    val terms = "Построить каменный мост к мельнице и поставить по фонарю у каждого входа."
    val draft = AgreementDraft(contractor.name, terms, "4500", "300", 3)
    val initial = Agreement(UUID.randomUUID(), 0, customer, contractor, terms, 4500, 300, 3, now)
    val receipt = BoardReceipt(UUID.randomUUID(), customer.id, BoardTransfer.RESERVE, -450000, now, ReceiptState.CONFIRMED)
    val offer = initial.copy(revision = 1, reserve = receipt, phase = AgreementPhase.OFFER)
    val active = checkNotNull(offer.decide(contractor.id, false, AgreementAction.SIGN, now))
    val submitted = checkNotNull(active.decide(contractor.id, false, AgreementAction.SUBMIT, active.dueAt + 1))
    val dispute = checkNotNull(submitted.decide(customer.id, false, AgreementAction.DISPUTE,
        submitted.updatedAt, "Мост построен, но у входа со стороны мельницы нет фонаря."))
    val judged = checkNotNull(dispute.judge(Party(staff, "Merlin"), AgreementAction.SPLIT, 3800,
        "Заказчик сам установил второй фонарь. Ему возвращается стоимость материалов.", dispute.updatedAt))
    val settled = checkNotNull(submitted.decide(customer.id, false, AgreementAction.APPROVE, submitted.updatedAt))
    val cancelled = checkNotNull(offer.decide(contractor.id, false, AgreementAction.DECLINE, now))
    val pending = checkNotNull(settled.beginClaim(contractor.id, submitted.updatedAt, UUID.randomUUID()))
    val review = pending.forDisplay(pending.updatedAt + 180_000L)
    val long = initial.copy(contractor = contractor.copy(name = "NorthWaterMill16"),
        terms = ("Построить каменный мост к мельнице. Ширина прохода — пять блоков. " +
            "Справа и слева поставить по два фонаря, под мостом оставить проход лодкам.").padEnd(140, '.').take(140),
        payment = AgreementLimits.MAX_PAYMENT, penalty = AgreementLimits.maxPenalty(AgreementLimits.MAX_PAYMENT),
        days = AgreementLimits.MAX_DAYS)
    fun ids(s: PaperDialogScreen) = s.buttons.map { it.id.value }
    fun string(c: Component) = PlainTextComponentSerializer.plainText().serialize(c)
    fun body(s: PaperDialogScreen) = s.body.joinToString("\n") { string(it.text) }
    fun card(a: Agreement, actor: UUID, layout: AgreementDialogLayout = ui) =
        layout.card(a, actor, actor == staff, now, a.reserve == null, null, {}, { _, _ -> }, {})
    fun confirm(a: Agreement, actor: UUID, act: AgreementAction) =
        ui.confirmation(a, actor, act, "", null) { _, _ -> }
    fun catalog(a: List<Agreement>, folder: AgreementFolder, actor: UUID, page: Int = 0) =
        ui.catalog(actor, a, folder, actor == staff, page, now, { _, _ -> }, {})

    "private folders exclude outsiders and unsigned or unconfirmed reserves" {
        initial.folderFor(contractor.id) shouldBe null
        initial.copy(reserve = receipt.copy(state = ReceiptState.UNKNOWN)).forDisplay(now).folderFor(contractor.id) shouldBe null
        offer.folderFor(contractor.id) shouldBe AgreementFolder.INCOMING
        offer.folderFor(customer.id) shouldBe AgreementFolder.ACTIVE
        active.folderFor(staff) shouldBe null
        dispute.folderFor(customer.id) shouldBe AgreementFolder.ACTIVE
        settled.folderFor(customer.id) shouldBe AgreementFolder.CLAIMS
        settled.folderFor(contractor.id) shouldBe AgreementFolder.CLAIMS
        cancelled.folderFor(contractor.id) shouldBe AgreementFolder.ARCHIVE
        cancelled.folderFor(customer.id) shouldBe AgreementFolder.CLAIMS
        val list = listOf(offer, active, dispute)
        ids(catalog(list, AgreementFolder.DISPUTES, staff)) shouldBe listOf("entry_0")
        ids(catalog(list, AgreementFolder.DISPUTES, customer.id)) shouldBe emptyList()
        shouldThrow<IllegalArgumentException> { card(offer, staff) }
    }

    "two columns keep counts before the same chevron and leave disputes to staff" {
        val actor = mockk<Player>()
        val ctx = mockk<PaperDialogClickContext> { every { player } returns actor }
        val chosen = mutableListOf<String>()
        val records = listOf(offer, settled) + List(12) { active.copy(id = UUID.randomUUID()) }
        fun home(layout: AgreementDialogLayout, staff: Boolean) = layout.home(contractor.id, records, staff,
            { _, folder -> chosen += folder.name.lowercase() }, { chosen += "create" })
        val screen = home(ui, false)
        val actions = listOf("incoming", "active", "claims", "archive", "create")
        screen.columns shouldBe 2
        string(screen.externalTitle) shouldBe "Мои договоры"
        string(screen.title).startsWith(string(DialogTextLayout.spacing.padding(30))) shouldBe true
        screen.title.iterable(ComponentIteratorType.DEPTH_FIRST).any { it.font() == DialogHeading.H2.font } shouldBe true
        string(screen.buttons.last().label) shouldContain Character.toString(0xF5015)
        string(screen.buttons.last().label) shouldContain "☽"
        screen.buttons.last().tooltip shouldBe Component.empty()
        ids(screen) shouldBe actions + "fill_actions"
        screen.buttons.map { it.width }.distinct() shouldBe listOf(GRID_WIDTH)
        screen.buttons.take(4).zip(listOf(1, 12, 1, 0)).forEach { (button, count) ->
            val caption = button.label.children().single { string(it).endsWith("$count ›") }
            DialogTextLayout.naturalWidth(caption) shouldBe GRID_WIDTH - 12 - DialogDecoration.BUTTON_TEXT_X
        }
        screen.buttons.forEach { it.onClick.handle(ctx) }
        chosen shouldBe actions
        val judge = home(ui, true)
        ids(judge) shouldBe actions + "disputes"
        judge.buttons.last().onClick.handle(ctx)
        chosen.last() shouldBe "disputes"
        val fallback = home(plain, false)
        ids(fallback) shouldBe ids(screen)
        fallback.buttons.last().label shouldBe Component.empty()
        fallback.title shouldBe fallback.externalTitle
        string(fallback.buttons[1].label) shouldBe "Активные 12 ›"
        string(fallback.buttons[3].label) shouldBe "Архив 0 ›"
        exportAgreementScreen("ag-counts", screen)
        exportAgreementScreen("ag-staff", judge)
    }

    "full and short pages have only reachable controls" {
        val records = List(7) { active.copy(id = UUID.randomUUID()) }
        ids(catalog(records, AgreementFolder.ACTIVE, customer.id)) shouldBe (0..5).map { "entry_$it" } + "next"
        ids(catalog(records, AgreementFolder.ACTIVE, customer.id, 9)) shouldBe listOf("entry_0", "previous")
        val empty = catalog(emptyList(), AgreementFolder.CLAIMS, customer.id)
        ids(empty) shouldBe emptyList()
        body(empty) shouldContain "нет выплат"
    }

    "the typed nickname, terms and invalid amounts survive validation and recipient selection" {
        val ctx = mockk<PaperDialogClickContext>()
        every { ctx.player } returns mockk<Player>()
        every { ctx.text(PaperDialogInputId.of("contractor")) } returns "Lira"
        every { ctx.text(PaperDialogInputId.of("terms")) } returns terms
        every { ctx.text(PaperDialogInputId.of("payment")) } returns "4e2"
        every { ctx.text(PaperDialogInputId.of("penalty")) } returns " 30 "
        every { ctx.number(PaperDialogInputId.of("days")) } returns 12f
        var captured: AgreementDraft? = null
        val screen = ui.form(draft, null, { _, value -> captured = value }, { _, _ -> })
        screen.buttons.first().onClick.handle(ctx)
        val invalid = checkNotNull(captured)
        val retry = ui.form(invalid, invalid.problem(), { _, _ -> }, { _, _ -> })
        retry.inputs.map { it.initial } shouldBe listOf(terms, "4e2", " 30 ")
        retry.numberInputs.single().initial shouldBe 12f
        body(retry) shouldContain "целую сумму"
        val names = ui.recipient(invalid.copy(contractorId = contractor.id), listOf("Orchid"), 0, null,
            { _, chosen -> captured = chosen }, { _, _, _ -> })
        string(names.buttons.first().tooltip) shouldContain "видимые игроки этого сервера"
        string(names.buttons.first().tooltip) shouldContain "с другого сервера"
        body(names) shouldContain "точному нику"
        body(names) shouldContain "активного объявления"
        body(names) shouldContain "вне игры"
        names.buttons.first().onClick.handle(ctx)
        captured shouldBe invalid.copy(contractor = "Lira")
        names.buttons.last().onClick.handle(ctx)
        captured shouldBe invalid.copy(contractor = "Orchid")
    }

    "contractor paging keeps the typed name and lets every player be chosen from three complete rows" {
        val actor = mockk<Player>()
        val ctx = mockk<PaperDialogClickContext>()
        every { ctx.player } returns actor
        every { ctx.text(PaperDialogInputId.of("contractor")) } returns "Lira"
        for (total in 1..12) {
            val names = List(total) { "Player$it" }
            val chosen = mutableListOf<String>()
            var page = 0
            do {
                val screen = ui.recipient(draft, names, page, null, { _, value -> chosen += value.contractor },
                    { _, value, target ->
                        value.contractor shouldBe "Lira"
                        target shouldBe page + 1
                        page = target
                    })
                screen.columns shouldBe 2
                (screen.buttons.size in setOf(2, 4, 6)) shouldBe true
                screen.buttons.filter { it.id.value.startsWith("player_") }.forEach { it.onClick.handle(ctx) }
                if (total == 7) exportAgreementScreen("ag-names-$page", screen)
                val next = screen.buttons.singleOrNull { it.id.value == "next" }
                next?.onClick?.handle(ctx)
            } while (next != null)
            chosen shouldBe names
        }
    }

    "validation accepts exact limits and rejects malformed signatures without guessing a monetary value" {
        draft.copy(terms = long.terms, days = long.days, payment = long.payment.toString(),
            penalty = long.penalty.toString()).problem() shouldBe null
        val bedrock = draft.copy(contractor = ".NorthWaterMill16")
        bedrock.problem() shouldBe null
        val recipient = ui.recipient(bedrock, emptyList(), 0, null, { _, _ -> }, { _, _, _ -> })
        recipient.inputs.single().initial shouldBe bedrock.contractor
        recipient.inputs.single().maxLength shouldBe bedrock.contractor.length
        draft.copy(penalty = "").reduction shouldBe 0
        draft.copy(payment = "1", penalty = "").problem() shouldBe null
        for (invalid in listOf(draft.copy(contractor = "UnknownPlayerName"), draft.copy(contractor = "bad name"),
            draft.copy(terms = ""), draft.copy(terms = "§aскрыто"), draft.copy(terms = "я".repeat(141)),
            draft.copy(payment = "0"), draft.copy(payment = "1000001"), draft.copy(penalty = "-1"),
            draft.copy(penalty = draft.payment), draft.copy(days = 0), draft.copy(days = 31))) {
            (invalid.problem() != null) shouldBe true
        }
    }

    "native Back keeps the author and edited fields while dismissed or superseded lookups are ignored" {
        val actor = mockk<Player>()
        every { actor.isOnline } returns true
        every { actor.uniqueId } returns customer.id
        val ctx = mockk<PaperDialogClickContext>()
        every { ctx.player } returns actor
        every { ctx.text(PaperDialogInputId.of("terms")) } returns terms
        every { ctx.text(PaperDialogInputId.of("payment")) } returns draft.payment
        every { ctx.text(PaperDialogInputId.of("penalty")) } returns draft.penalty
        every { ctx.number(PaperDialogInputId.of("days")) } returns draft.days.toFloat()
        mockkObject(ArcMenus, AgreementActions) {
            lateinit var shown: PaperDialogScreen
            lateinit var dismiss: () -> Unit
            lateinit var prepared: (AgreementOutcome) -> Unit
            var reopen: (() -> Unit)? = null
            var visit = 1
            every { ArcMenus.dialogDecoration } returns DialogDecoration.library()
            every { ArcMenus.beginDialogFlow(actor) } returns Unit
            every { ArcMenus.dialogGuard(actor) } answers {
                val captured = visit
                val current = { captured == visit }
                current
            }
            every { ArcMenus.openDialog(actor, any(), any(), any(), any()) } answers {
                shown = secondArg()
                reopen = arg(3)
                dismiss = arg(4)
            }
            every { AgreementActions.canArbitrate(actor) } returns false
            every { AgreementActions.prepare(actor, contractor.name, terms, 4500, 300, 3, contractor.id, any()) } answers {
                prepared = lastArg()
            }
            AgreementDialogs.create(actor, contractor.name, contractorId = contractor.id)
            val restore = checkNotNull(reopen)
            shown.buttons.first().onClick.handle(ctx)
            prepared(AgreementOutcome(AgreementResult.SUCCESS, initial))
            ids(shown) shouldBe listOf("parchment", "sign")
            restore()
            shown.inputs.map { it.initial } shouldBe listOf(terms, draft.payment, draft.penalty)
            shown.numberInputs.single().initial shouldBe 3f
            shown.buttons.first().onClick.handle(ctx)
            dismiss()
            restore()
            prepared(AgreementOutcome(AgreementResult.SUCCESS, initial))
            ids(shown) shouldBe listOf("review", "change")
            shown.buttons.first().onClick.handle(ctx)
            visit++
            restore()
            prepared(AgreementOutcome(AgreementResult.SUCCESS, initial))
            ids(shown) shouldBe listOf("review", "change")
        }
    }

    "signature routes have distinct callbacks and the native alternative requests a final confirmation" {
        val ctx = mockk<PaperDialogClickContext>()
        every { ctx.player } returns mockk<Player>()
        val actions = mutableListOf<String>()
        val screen = ui.card(initial, customer.id, false, now, true, null,
            { actions += "world" }, { _, action -> actions += action.name }, {})
        ids(screen) shouldBe listOf("parchment", "sign")
        string(screen.buttons.first().tooltip) shouldBe "Стол или полка · ПКМ"
        val incoming = card(offer, contractor.id)
        incoming.buttons.first().tooltip shouldBe screen.buttons.first().tooltip
        screen.buttons.forEach { it.onClick.handle(ctx) }
        actions shouldBe listOf("world", "SIGN")
        val check = ui.confirmation(initial, customer.id, AgreementAction.SIGN, "", null) { _, _ -> actions += "apply" }
        ids(check) shouldBe listOf("apply_sign")
        body(check) shouldContain "из кошелька"
        string(check.body.last().text) shouldContain contractor.name
        string(card(long, customer.id).body.last().text) shouldContain long.contractor.name
        string(incoming.body.last().text) shouldContain customer.name
        string(incoming.body.last().text) shouldContain string(agreementDate(offer.expiresAt))
        check.buttons.single().onClick.handle(ctx)
        actions.last() shouldBe "apply"
        ids(incoming) shouldBe listOf("parchment", "sign", "decline", "fill_signing")
        body(incoming) shouldContain "С вас ничего не спишут."
        ids(card(offer, customer.id)) shouldBe listOf("withdraw")
    }

    "late acceptance, claim and dispute render the actual allocation and restrict the available choices" {
        val approval = confirm(submitted, customer.id, AgreementAction.APPROVE)
        body(approval) shouldContain "4 200💰"
        body(approval) shouldContain "300💰"
        ids(card(settled, contractor.id)) shouldBe listOf("claim")
        body(confirm(settled, contractor.id, AgreementAction.CLAIM)) shouldContain "4 200💰"
        body(confirm(cancelled, customer.id, AgreementAction.CLAIM)) shouldContain "4 500💰"
        ids(card(dispute, staff)) shouldBe listOf("award", "split", "return")
        body(card(dispute, staff)) shouldContain "меньше минуты"
        ids(card(dispute, customer.id)) shouldBe listOf("reload")
        ids(card(dispute, contractor.id)) shouldBe listOf("reload")
        ids(card(pending, contractor.id)) shouldBe listOf("reload")
        ids(card(review, contractor.id)) shouldBe listOf("reload")
        body(card(review, contractor.id)) shouldContain "Не повторяйте"
        agreementCoins(1_000_000).children().last().color() shouldBe NamedTextColor.WHITE
        string(agreementCoins(1_000_000)) shouldBe "1 000 000💰"
    }

    "only the independent judge can divide escrow and a reason is mandatory for each outcome" {
        val split = JudgmentDraft.start(dispute, AgreementAction.SPLIT)
        split.share shouldBe "4200"
        (split.problem(dispute) != null) shouldBe true
        val typed = split.copy(share = "3800", reason = judged.verdict)
        typed.problem(dispute) shouldBe null
        for (invalid in listOf("0", "4500", "4501", "-1", "3.5", "x")) {
            (typed.copy(share = invalid).problem(dispute) != null) shouldBe true
        }
        JudgmentDraft.start(dispute, AgreementAction.AWARD).workerAmount(dispute) shouldBe 4500
        JudgmentDraft.start(dispute, AgreementAction.RETURN).workerAmount(dispute) shouldBe 0
        val award = checkNotNull(dispute.judge(Party(staff, "Merlin"), AgreementAction.AWARD, 4500, "Работа выполнена.", dispute.updatedAt))
        string(award.shortState(customer.id, now)) shouldBe "Спор решён"
        ids(card(dispute.copy(payment = 1, penalty = 0), staff)) shouldBe listOf("award", "return")
        val own = ui.card(dispute, customer.id, true, now, false, null, {}, { _, _ -> }, {})
        ids(own) shouldBe listOf("reload")
        val history = body(card(judged, customer.id))
        listOf("Решение судьи", "Merlin", "3 800💰", "700💰", "Заказчик сам").forEach { history shouldContain it }
        shouldThrow<IllegalArgumentException> { card(judged, staff) }
    }

    "editing the suggested split carries both shares and the reason through the real review and final callbacks" {
        val actor = mockk<Player>()
        every { actor.isOnline } returns true
        every { actor.uniqueId } returns staff
        val ctx = mockk<PaperDialogClickContext>()
        every { ctx.player } returns actor
        every { ctx.text(PaperDialogInputId.of("worker_share")) } returns "3800"
        every { ctx.text(PaperDialogInputId.of("verdict")) } returns judged.verdict
        mockkObject(ArcMenus, AgreementActions) {
            lateinit var shown: PaperDialogScreen
            var rulings = 0
            every { ArcMenus.dialogDecoration } returns DialogDecoration.library()
            every { ArcMenus.beginDialogFlow(actor) } returns Unit
            every { ArcMenus.dialogGuard(actor) } returns { true }
            every { ArcMenus.openDialog(actor, any(), any(), any(), any()) } answers { shown = secondArg() }
            every { AgreementActions.canArbitrate(actor) } returns true
            every { AgreementActions.detail(actor, dispute.id, any()) } answers {
                lastArg<(Agreement?) -> Unit>()(dispute)
            }
            every { AgreementActions.judge(actor, dispute, AgreementAction.SPLIT, 3800, judged.verdict, any()) } answers {
                rulings++
            }
            AgreementDialogs.openDetail(actor, dispute.id)
            shown.buttons.single { it.id.value == "split" }.onClick.handle(ctx)
            shown.inputs.map { it.initial } shouldBe listOf("4200", "")
            exportAgreementScreen("ag-judge", shown)
            shown.buttons.single().onClick.handle(ctx)
            ids(shown) shouldBe listOf("apply_verdict")
            val summary = body(shown)
            listOf("Sparrow", "Kedr", "3 800💰", "700💰", "Заказчик сам").forEach { summary shouldContain it }
            exportAgreementScreen("ag-verdict", shown)
            rulings shouldBe 0
            shown.buttons.single().onClick.handle(ctx)
            rulings shouldBe 1
        }
    }

    "decoration opt-out preserves the recipient, literal terms, payment and action IDs" {
        val sample = offer.copy(terms = "<red>буквальный текст")
        val card = card(sample, contractor.id, plain)
        body(card) shouldContain "<red>буквальный текст"
        body(card) shouldContain "4 500💰"
        ids(card) shouldBe listOf("parchment", "sign", "decline", "fill_signing")
        card.buttons.dropLast(1).forEach { string(it.label).contains("›") shouldBe true }
        card.buttons.last().label shouldBe Component.empty()
    }

    "export representative native screen components and check every authored icon" {
        val names = listOf("Sparrow", "Orchid", "NorthWaterMill16", "Lira")
        val examples = linkedMapOf(
            "ag-home" to ui.home(contractor.id, listOf(offer, active, settled), false, { _, _ -> }, {}),
            "ag-empty" to ui.home(customer.id, emptyList(), false, { _, _ -> }, {}),
            "ag-choose" to ui.recipient(draft.copy(contractor = ""), names, 0, null, { _, _ -> }, { _, _, _ -> }),
            "ag-form" to ui.form(draft, null, { _, _ -> }, { _, _ -> }),
            "ag-check" to card(initial, customer.id),
            "ag-max" to card(long, customer.id),
            "ag-sign" to confirm(initial, customer.id, AgreementAction.SIGN),
            "ag-offer" to card(offer, contractor.id),
            "ag-active" to card(active, contractor.id),
            "ag-dispute" to confirm(active, contractor.id, AgreementAction.DISPUTE),
            "ag-arbiter" to card(dispute, staff),
            "ag-history" to card(judged, customer.id),
            "ag-approval" to confirm(submitted, customer.id, AgreementAction.APPROVE),
            "ag-due" to card(settled, contractor.id),
            "ag-review" to card(review, contractor.id),
            "ag-list" to catalog(listOf(active, submitted.copy(customer = customer.copy(name = "Lira")),
                dispute.copy(customer = customer.copy(name = "NorthWaterMill16"))), AgreementFolder.ACTIVE, contractor.id),
        )
        examples.forEach(::exportAgreementScreen)
    }
})

/** Sanitized fixture for the offline client. Core supplies the actual history footer at runtime. */
private fun exportAgreementScreen(name: String, screen: PaperDialogScreen) {
    for (button in screen.buttons.filterNot {
        it.id.value.startsWith("entry_") || it.id.value.startsWith("player_") || it.id.value.startsWith("fill_") ||
            it.id.value == "previous" || it.id.value == "next"
    }) {
        val n = button.label.iterable(ComponentIteratorType.DEPTH_FIRST).count { it.font()?.asString() == "arc:dialog_button_icons" }
        check(n == 1) { "$name / ${button.id.value} has $n icons" }
    }
    val serializer = GsonComponentSerializer.gson()
    fun json(c: Component) = serializer.serializeToTree(c)
    val fields = screen.inputs.map {
        mapOf("type" to "minecraft:text", "key" to it.id.value, "label" to json(it.label),
            "width" to it.width, "initial" to it.initial, "max_length" to it.maxLength, "label_visible" to it.labelVisible)
    } + screen.numberInputs.map {
        mapOf("type" to "minecraft:number_range", "key" to it.id.value, "label" to json(it.label),
            "width" to it.width, "initial" to it.initial, "start" to it.start, "end" to it.end,
            "step" to it.step, "label_format" to it.labelFormat)
    }
    val data = mapOf(
        "dialog" to mapOf("source" to screen.id, "columns" to screen.columns),
        "title-component" to json(screen.title), "external-title-component" to json(screen.externalTitle),
        "components" to screen.body.map { mapOf("text" to json(it.text), "width" to it.width) },
        "inputs" to fields,
        "button-components" to screen.buttons.map { mapOf("id" to it.id.value, "label" to json(it.label),
            "tooltip" to json(it.tooltip), "width" to it.width) } +
            listOf(mapOf("id" to "exit", "label" to json(agreementText("‹ Назад", WHITE)), "width" to 200)),
    )
    val root = Files.createDirectories(Path.of("build/reports/board-agreements"))
    Files.writeString(root.resolve("$name.json"), GsonBuilder().disableHtmlEscaping().create().toJson(data))
}
