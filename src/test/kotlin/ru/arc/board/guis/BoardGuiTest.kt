@file:Suppress("INVISIBLE_MEMBER", "INVISIBLE_REFERENCE") // Core's test presenter still runs the actual history and nonce dispatcher.

package ru.arc.board.guis

import com.google.gson.GsonBuilder
import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldContain
import io.mockk.every
import io.mockk.mockk
import io.mockk.mockkObject
import io.mockk.mockkStatic
import io.mockk.spyk
import io.mockk.unmockkObject
import io.mockk.unmockkStatic
import io.mockk.verify
import io.papermc.paper.connection.PlayerGameConnection
import io.papermc.paper.dialog.DialogResponseView
import net.kyori.adventure.key.Key
import net.kyori.adventure.text.Component
import net.kyori.adventure.text.ComponentIteratorType
import net.kyori.adventure.text.event.ClickEvent
import net.kyori.adventure.text.serializer.gson.GsonComponentSerializer
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer
import org.bukkit.Material
import org.bukkit.boss.BarColor
import org.bukkit.entity.Player
import org.bukkit.plugin.ServicePriority
import ru.arc.ARC
import ru.arc.board.BoardActions
import ru.arc.board.BoardDraft
import ru.arc.board.BoardEntryData
import ru.arc.board.BoardEntryType
import ru.arc.board.BoardManager
import ru.arc.board.BoardQuote
import ru.arc.board.BoardResult
import ru.arc.board.ContractBoardCard
import ru.arc.board.ContractBoardCards
import ru.arc.board.ItemIcon
import ru.arc.board.agreements.AgreementDialogs
import ru.arc.config.BoardConfig
import ru.arc.config.ConfigManager
import ru.arc.contracts.api.ArcContractsService
import ru.arc.gui.ArcMenus
import ru.arc.gui.MenuEscapeBehavior
import ru.arc.paper.menu.PaperDialogActionId
import ru.arc.paper.menu.PaperDialogButton
import ru.arc.paper.menu.PaperDialogRuntime
import ru.arc.paper.menu.PaperDialogScreen
import ru.arc.paper.menu.PaperDialogSessionRegistration
import ru.arc.paper.testing.MockBukkitTestRuntime
import java.nio.file.Files
import java.nio.file.Path
import java.util.UUID

class BoardGuiTest : FunSpec({
    test("live list, own entries, type filters, stale cards and long labels share one visit") {
        board {
            BoardGuiFactory.open(player)
            screen.columns shouldBe 2
            PlainTextComponentSerializer.plainText().serialize(screen.externalTitle) shouldBe "Объявления игроков"
            ids() shouldBe listOf("create", "mine", "agreements", "orders", "filter", "fill_actions")
            screen.buttons.all { it.width == GRID_WIDTH } shouldBe true
            screen.buttons.last().isDecoration shouldBe true
            text("orders") shouldContain "Заказы"
            text("orders").contains("NPC") shouldBe false
            text("create") shouldContain "5000💰"
            tip("create") shouldContain "3 д."
            export("empty")
            val examples = examples()
            entries += examples.take(4)
            entries[1] = entries[1].copy(playerName = "Tihon", title = "Продам кирку с починкой")
            BoardGuiFactory.open(player)
            export("showcase")
            text("mine") shouldContain "Мои объявления"
            text("mine") shouldContain Character.toString(0x10A023)
            ids().take(4) shouldBe (0..3).map { "entry_$it" }
            entries.forEachIndexed { index, ad ->
                val id = "entry_$index"
                text(id) shouldContain ad.title
                tip(id) shouldContain ad.title
                tip(id) shouldContain ad.playerName
            }
            entries[1] = entries[1].copy(title = "木材".repeat(12))
            BoardGuiFactory.open(player)
            text("entry_1") shouldContain "木材"
            text("entry_1") shouldContain "…"
            tip("entry_1") shouldContain entries[1].title
            entries[1] = examples[1]
            entries += examples.last()
            BoardGuiFactory.openForPlayer(player)
            export("board")
            text("entry_0") shouldContain "Куплю 4 стака дуба"
            text("entry_1") shouldContain "Продам"
            tip("entry_1") shouldContain "W".repeat(16)
            text("entry_1") shouldContain "…"
            ids().takeLast(2) shouldBe listOf("filter", "next")
            val old = click("next")
            export("last")
            ids().last() shouldBe "previous"
            screen.buttons[1].isDecoration shouldBe true
            ids().count { it.startsWith("entry_") } shouldBe 1
            dispatch(old)
            click("previous")
            click("filter")
            export("filters")
            screen.columns shouldBe 2
            screen.buttons.last().isDecoration shouldBe true
            click("buy")
            ids().count { it.startsWith("entry_") } shouldBe 1
            click("entry_0")
            export("card")
            ids() shouldBe listOf("contact", "contract", "up", "down", "report")
            click("exit")
            ids().count { it.startsWith("entry_") } shouldBe 1
            click("mine")
            export("mine")
            text("mine") shouldContain "Все объявления"
            text("mine") shouldContain Character.toString(BoardIcon.BOOK.point)
            click("entry_0")
            export("owner")
            ids() shouldBe listOf("edit", "remove")
            click("exit")
            entries.clear()
            click("entry_0")
            screen.id shouldBe "board.list"
            ids().none { it.startsWith("entry_") } shouldBe true
            closes shouldBe 0
            canPublish = false
            BoardGuiFactory.open(player)
            export("locked")
            ids() shouldBe listOf("unlock", "mine", "agreements", "orders", "filter", "fill_actions")
            body() shouldContain "Барон"
            every { player.hasPermission("arcranks.use") } returns true
            every { player.performCommand("rank dialog") } returns true
            click("unlock")
            verify(exactly = 1) { player.performCommand("rank dialog") }
            BoardGuiFactory.open(player)
            every { AgreementDialogs.open(player) } returns Unit
            click("agreements")
            verify(exactly = 1) { AgreementDialogs.open(player) }
            BoardGuiFactory.open(player)
            click("orders")
            verify(exactly = 1) { contracts.openList(player, "all") }
            ArcMenus.configureDialogDecoration("")
            BoardGuiFactory.open(player)
            text("unlock") shouldBe "Как повысить ранг ›"
            text("mine") shouldBe "Мои объявления ›"
            export("plain")
            every { BoardActions.quote(player, null) } returns BoardQuote(0L, 259200, false, "Барон")
            BoardGuiFactory.open(player)
            ids().none { it == "create" || it == "unlock" } shouldBe true
            body() shouldContain "Публикация временно недоступна"
            hasAccess = false
            BoardGuiFactory.openCreate(player)
            screen.id shouldBe "board.unavailable"
            ids() shouldBe emptyList()
        }
    }

    test("a template preserves both inputs, validates and takes money only at the quoted final action") {
        board {
            val submitted = mutableListOf<Pair<BoardDraft, BoardQuote>>()
            var finish: ((BoardResult) -> Unit)? = null
            var valid: (() -> Boolean)? = null
            every { BoardActions.submit(player, any(), any(), any(), any()) } answers {
                submitted += secondArg<BoardDraft>() to thirdArg<BoardQuote>()
                valid = arg(3)
                finish = arg(4)
            }
            root()
            repeat(3) { i ->
                click("create")
                if (i == 0) export("templates")
                click("sell")
                screen.inputs.first().initial shouldBe "Продам "
                val title = "Продам кирку с починкой"
                val details = "Встреча на спавне, после 19 часов."
                if (i == 0) {
                    click("preview", " ", details)
                    body() shouldContain "Введите заголовок"
                    click("preview", "Продам ", details)
                    body() shouldContain "Допишите"
                    click("preview", "Кирка\nспам", details)
                    screen.id shouldBe "board.form"
                    click("color", title, details)
                    export("colors")
                    click("color_blue")
                    screen.inputs.map { it.initial } shouldBe listOf(title, details)
                    export("compose")
                    click("preview")
                    export("preview")
                    body() shouldContain "/board"
                    text("publish") shouldContain "5000💰"
                    click("exit")
                    screen.inputs.map { it.initial } shouldBe listOf(title, details)
                }
                click("preview", title, details)
                submitted.size shouldBe i
                val key = click("publish")
                valid!!.invoke() shouldBe true
                dispatch(key)
                submitted.size shouldBe i + 1
                val (draft, quote) = submitted.last()
                draft.title shouldBe title
                draft.text shouldBe details
                quote.costMinor shouldBe 500000L
                if (i == 0) draft.color shouldBe BarColor.BLUE
                finish!!.invoke(BoardResult.SUCCESS)
                screen.id shouldBe "board.list"
                valid!!.invoke() shouldBe false
            }
            closes shouldBe 0
            click("exit")
            screen.id shouldBe "test.parent"
            click("board")
            click("create")
            click("buy")
            click("preview", "Куплю дуб", "Два стака.")
            click("publish")
            finish!!.invoke(BoardResult.MODERATION_REJECTED)
            screen.id shouldBe "board.form"
            body() shouldContain "Модерация"
            screen.inputs.last().initial shouldBe "Два стака."
            export("rejected")
            click("preview")
            click("publish")
            click("exit")
            valid!!.invoke() shouldBe false
            screen.id shouldBe "board.form"
            finish!!.invoke(BoardResult.SUCCESS)
            screen.id shouldBe "board.form"
            back = false
            click("preview")
            click("publish")
            click("exit")
            closes shouldBe 1
            valid!!.invoke() shouldBe false
            finish!!.invoke(BoardResult.SUCCESS)
            dialogs.hasCurrentVisit(player) shouldBe false

            BoardGuiFactory.openCreate(player)
            click("info")
            click("preview", "Ш".repeat(40), "Щ".repeat(200))
            export("max")
            body() shouldContain "/board"
            body().substringBefore("На доске") shouldContain "…"
            body().substringAfter("На доске").count { it == 'Ш' } shouldBe 40
            body().substringAfter("На доске").count { it == 'Щ' } shouldBe 200
            click("publish")
            valid!!.invoke() shouldBe true
            ArcMenus.openDialog(player, PaperDialogScreen(id = "test.another", title = label("Меню"), buttons = emptyList()))
            valid!!.invoke() shouldBe false
            finish!!.invoke(BoardResult.SUCCESS)
            screen.id shouldBe "test.another"
        }
    }

    test("the quoted edit retains its original icon, report and removal require explicit confirmation") {
        board {
            entries += examples()
            val own = entries.single { it.playerUuid == player.uniqueId }
            val other = entries.first()
            val votes = mutableListOf<Int>()
            every { BoardActions.rate(player, any(), any(), any()) } answers {
                val entry = secondArg<BoardEntryData>()
                val vote = thirdArg<Int>()
                votes += vote
                if (vote == 0) entry.report(player.name) else entry.rate(player.name, vote)
                arg<(BoardResult) -> Unit>(3)(BoardResult.SUCCESS)
            }
            every { BoardActions.remove(player, any(), any()) } answers {
                entries.remove(secondArg<BoardEntryData>())
                thirdArg<(BoardResult) -> Unit>()(BoardResult.SUCCESS)
            }
            BoardGuiFactory.open(player)
            click("entry_0")
            click("up")
            click("up")
            click("down")
            votes shouldBe listOf(1, -1)
            click("report")
            votes.size shouldBe 2
            export("report")
            click("report_confirm")
            votes shouldBe listOf(1, -1, 0)
            ids().contains("report") shouldBe false
            click("contract")
            verify(exactly = 1) { AgreementDialogs.create(player, other.playerName, other.title, other.playerUuid) }
            BoardGuiFactory.openMine(player)
            click("entry_0")
            click("edit")
            click("preview")
            body() shouldContain "Изменений нет"
            click("preview", "Встреча у старого маяка")
            export("edit")
            text("publish") shouldContain "1000💰"
            var accepted: BoardDraft? = null
            every { BoardActions.submit(player, any(), any(), any(), any()) } answers {
                accepted = secondArg()
                thirdArg<BoardQuote>().original shouldBe own
                arg<(BoardResult) -> Unit>(4)(BoardResult.INSUFFICIENT_FUNDS)
            }
            click("publish")
            accepted!!.icon shouldBe own.icon
            body() shouldContain "Недостаточно монет"
            click("exit")
            screen.id shouldBe "board.card"
            click("remove")
            entries.contains(own) shouldBe true
            export("remove")
            click("remove_confirm")
            screen.id shouldBe "board.list"
            entries.contains(own) shouldBe false
            closes shouldBe 0
            entries += other.copy(entryUuid = UUID.randomUUID(), playerName = "Alice /op")
            BoardGuiFactory.openEntry(player, entries.last().entryUuid)
            ids().none { it == "contact" || it == "contract" } shouldBe true
        }
    }

    test("contact suggests a safe private message, and a changed author cannot redirect a contract") {
        board {
            val other = examples().first().copy(playerName = ".Lantern")
            entries += other
            BoardGuiFactory.openEntry(player, other.entryUuid)
            var message: Component? = null
            every { player.sendMessage(any<Component>()) } answers { message = firstArg(); Unit }
            click("contact")
            message?.clickEvent() shouldBe ClickEvent.suggestCommand("/msg .Lantern ")
            verify(exactly = 0) { player.performCommand(any()) }
            BoardGuiFactory.openEntry(player, other.entryUuid)
            entries[0] = other.copy(playerUuid = UUID.randomUUID())
            click("contract")
            verify(exactly = 0) { AgreementDialogs.create(player, any(), any(), any()) }
            body() shouldContain "Объявление или условия изменились"
            click("board")
            screen.id shouldBe "board.list"
        }
    }

    test("only moderators see other players' reported listings and only the complaints they reviewed are closed") {
        board {
            val sample = examples()
            val first = sample[0].apply { report("Witness1"); report("Witness2") }
            val second = sample[2].apply { report("Witness3") }
            val own = sample[3].apply { report("Witness4") }
            val reported = sample[4].apply { report(player.name) }
            val expired = sample[1].copy(timestamp = 1L).apply { report("Witness5") }
            val reviewed = examples().last().apply { report("Witness7"); reviewedReports = 1 }
            entries += listOf(first, second, own, reported, expired, reviewed)
            BoardGuiFactory.open(player)
            click("filter")
            ids().contains("reports") shouldBe false
            BoardGuiFactory.openEntry(player, first.entryUuid)
            ids().contains("keep") shouldBe false
            body().contains("Открытых жалоб") shouldBe false
            BoardGuiFactory.openReports(player)
            screen.id shouldBe "board.unavailable"
            ids() shouldBe emptyList()

            staff = true
            BoardGuiFactory.openEntry(player, own.entryUuid)
            ids() shouldBe listOf("board", "edit", "remove")
            body().contains("Открытых жалоб") shouldBe false
            BoardGuiFactory.openEntry(player, reported.entryUuid)
            ids().contains("keep") shouldBe false
            body().contains("Открытых жалоб") shouldBe false
            BoardGuiFactory.openEntry(player, first.entryUuid)
            ids().containsAll(listOf("keep", "remove", "contact", "contract")) shouldBe true
            body() shouldContain "Открытых жалоб · 2"
            BoardGuiFactory.open(player)
            click("filter")
            text("reports") shouldContain "Жалобы"
            text("reports") shouldContain "2 ›"
            ids().last() shouldBe "reports"
            export("reports-filter")
            click("reports")
            export("reports")
            ids() shouldBe listOf("entry_0", "entry_1", "board")
            text("entry_0") shouldContain first.title
            text("entry_0") shouldContain "Жалобы · 2"
            click("entry_0")
            ids() shouldBe listOf("keep", "remove")
            body() shouldContain "Открытых жалоб · 2"
            export("review")
            click("keep")
            ids() shouldBe listOf("keep_confirm")
            body() shouldContain "Жалоб к закрытию · 2"
            export("keep")
            click("exit")
            screen.id shouldBe "board.card"
            verify(exactly = 0) { BoardActions.dismissReports(player, any(), any()) }
            click("keep")
            entries[0] = first.snapshot().apply { report("Witness6") }
            every { BoardActions.dismissReports(player, any(), any()) } answers {
                val shown = secondArg<BoardEntryData>()
                shown.reports shouldBe setOf("Witness1", "Witness2")
                entries[0] = entries[0].copy(reviewedReports = shown.reports.size)
                thirdArg<(BoardResult) -> Unit>()(BoardResult.SUCCESS)
            }
            val oldKey = click("keep_confirm")
            dispatch(oldKey)
            verify(exactly = 1) { BoardActions.dismissReports(player, any(), any()) }
            screen.id shouldBe "board.reports"
            body() shouldContain "Объявление оставлено на доске"
            entries[0].pendingReports shouldBe 1
            ids().count { it.startsWith("entry_") } shouldBe 2
            click("exit")
            screen.id shouldBe "board.filter"
            click("exit")
            screen.id shouldBe "board.list"
        }
    }

    test("moderation rechecks staff rights, the author and the revision at each step") {
        board {
            val ad = examples().first().apply { report("Witness") }
            entries += ad
            staff = true
            BoardGuiFactory.openReports(player)
            staff = false
            click("entry_0")
            screen.id shouldBe "board.unavailable"
            staff = true
            BoardGuiFactory.openReports(player)
            click("entry_0")
            entries[0] = ad.copy(playerUuid = player.uniqueId)
            click("keep")
            screen.id shouldBe "board.reports"
            ids() shouldBe listOf("board")
            entries[0] = ad
            BoardGuiFactory.openReports(player)
            click("entry_0")
            click("keep")
            entries[0] = ad.copy(revision = ad.revision + 1)
            click("keep_confirm")
            screen.id shouldBe "board.card"
            body() shouldContain "Объявление или условия изменились"
            click("keep")
            staff = false
            click("keep_confirm")
            screen.id shouldBe "board.unavailable"
            click("exit")
            screen.id shouldBe "board.unavailable"
            ids() shouldBe emptyList()
            verify(exactly = 0) { BoardActions.dismissReports(player, any(), any()) }
            staff = true
            BoardGuiFactory.openReports(player)
            click("entry_0")
            click("remove")
            staff = false
            click("remove_confirm")
            screen.id shouldBe "board.unavailable"
            verify(exactly = 0) { BoardActions.remove(player, any(), any()) }
            staff = true
            BoardGuiFactory.openReports(player)
            click("entry_0")
            click("remove")
            every { BoardActions.remove(player, any(), any()) } answers {
                entries.clear()
                thirdArg<(BoardResult) -> Unit>()(BoardResult.SUCCESS)
            }
            click("remove_confirm")
            screen.id shouldBe "board.reports"
            ids() shouldBe listOf("board")
            body() shouldContain "Открытых жалоб нет"
            export("reports-empty")
        }
    }

    test("large publication quotes remain visible and optional controls cannot strand a page turn") {
        board {
            val cost = 1_234_567_890_123L
            every { BoardActions.quote(player, null) } returns BoardQuote(cost, 259200, true, "Барон")
            every { contracts.isAvailable } returns false
            entries += examples()
            BoardGuiFactory.open(player)
            body() shouldContain PlainTextComponentSerializer.plainText().serialize(coins(cost))
            ids().contains("orders") shouldBe false
            ids().takeLast(3) shouldBe listOf("fill_actions", "filter", "next")
            export("large-quote")
            click("next")
            ids().takeLast(2) shouldBe listOf("filter", "previous")
            click("filter")
            click("sell")
            ids().count { it.startsWith("entry_") } shouldBe 2
        }
    }

    test("order pages finish the grid including all orders and the available page turns") {
        board {
            val names = listOf("Камень для тракта", "Дубовые доски", "Морковь", "Медные слитки", "Сено", "Железо", "Кирпичи")
            for (count in listOf(2, 8, 15, 16)) {
                val cards = List(count) { i -> order(1_000L, "order_$i", names[i % names.size], 250L + i * 95L) }
                every { ContractBoardCards.current() } returns cards
                BoardGuiFactory.open(player)
                click("orders")
                val last = (count - 1) / 7
                for (page in 0..last) {
                    if (page > 0) click("next")
                    (screen.buttons.size % 2) shouldBe 0
                    ids().count { it.startsWith("order_") } shouldBe minOf(7, count - page * 7)
                    ids().contains("previous") shouldBe (page > 0)
                    ids().contains("next") shouldBe (page < last)
                    if (page == 0 && last > 0) ids().takeLast(3) shouldBe listOf("fill_actions", "all_orders", "next")
                    if (page > 0 && page < last) ids().takeLast(3) shouldBe listOf("all_orders", "previous", "next")
                    export("orders-$count-$page")
                }
                if (last > 0) click("previous")
                click("all_orders")
            }
            verify(exactly = 4) { contracts.openList(player, "all") }
        }
    }

    test("an NPC order discloses its base and premium, and only opens the advertised trading window") {
        board {
            var active = order(1_000L)
            every { ContractBoardCards.current() } answers { listOf(active) }
            BoardGuiFactory.open(player)
            click("orders")
            export("orders")
            screen.columns shouldBe 2
            PlainTextComponentSerializer.plainText().serialize(screen.externalTitle) shouldBe "Заказы"
            ids() shouldBe listOf("order_0", "all_orders")
            text("order_0") shouldContain "2,5💰 ›"
            text("all_orders").contains("NPC") shouldBe false
            val tip = screen.buttons.first().tooltip
            val content = PlainTextComponentSerializer.plainText().serialize(tip)
            content shouldContain "Староста Григорий"
            content shouldContain "Базовая цена  2💰"
            content shouldContain "2,5💰  +25%"
            active = order(2_000L)
            click("order_0")
            body() shouldContain "Заказ больше недоступен"
            verify(exactly = 0) { contracts.openDetail(player, any(), any()) }
            click("order_0")
            verify(exactly = 1) { contracts.openDetail(player, "guild_orders", "road_stone") }
        }
    }
})

private fun order(start: Long, id: String = "road_stone", name: String = "Камень для тракта", price: Long = 250L) =
    ContractBoardCard.Order(ArcContractsService.ContractView(
        id, name, "minecraft:cobblestone", "server_envelope", "open",
        start, start + 3600000, price, 50000L, 12500L, 1250L, 200L, 50L, 5L, 145L, 3,
        "guild_orders", 200L, 1, price,
    ), true, "Староста Григорий")

internal open class BoardMenuTestPlugin : ARC() {
    override fun onLoad() { ARC.plugin = this }
    override fun onEnable() = Unit
    override fun onDisable() { ARC.plugin = null }
}

private fun board(block: BoardVisit.() -> Unit) {
    ConfigManager.clear()
    MockBukkitTestRuntime.open().use { paper ->
        val plugin = paper.loadSimplePlugin(BoardMenuTestPlugin::class.java)
        val player: Player = spyk(paper.addPlayer("Klever"))
        val visit = BoardVisit(player)
        val field = ArcMenus.javaClass.getDeclaredField("dialogRuntime").apply { isAccessible = true }
        val previous = field.get(ArcMenus)
        mockkStatic(BoardManager::class)
        mockkObject(BoardManager, BoardActions, ContractBoardCards, MenuEscapeBehavior, AgreementDialogs, BoardConfig)
        try {
            every { player.isOnline } returns true
            every { player.resourcePackStatus } returns org.bukkit.event.player.PlayerResourcePackStatusEvent.Status.SUCCESSFULLY_LOADED
            every { player.hasPermission(any<String>()) } answers {
                when (firstArg<String>()) {
                    "arc.board" -> visit.hasAccess
                    "arc.board.admin" -> visit.staff
                    else -> false
                }
            }
            every { player invokeNoArgs "closeDialog" } answers { visit.closes++; Unit }
            every { MenuEscapeBehavior.goesBack(player) } answers { visit.back }
            every { BoardManager.isAvailable() } returns true
            every { BoardManager.entries() } answers { visit.entries }
            every { BoardManager.getEntry(any()) } answers { visit.entries.find { it.entryUuid == firstArg<UUID>() } }
            every { BoardConfig.secondsLifetime } returns 259200
            every { BoardConfig.shortNameLength } returns 40
            every { ContractBoardCards.current() } returns emptyList()
            every { AgreementDialogs.create(player, any(), any(), any()) } returns Unit
            every { visit.contracts.isAvailable } returns true
            every { BoardActions.quote(player, any()) } answers {
                val entry = secondArg<BoardEntryData?>()
                BoardQuote(if (entry == null) 500000 else 100000, 259200, visit.canPublish, "Барон", entry)
            }
            paper.server.servicesManager.register(ArcContractsService::class.java, visit.contracts, plugin, ServicePriority.Normal)
            ArcMenus.configureDialogDecoration("arc:dialog_ui")
            PaperDialogRuntime(plugin) { _, screen, registration ->
                visit.screen = screen
                visit.registration = registration
            }.use { runtime ->
                field.set(ArcMenus, runtime)
                visit.dialogs = runtime
                visit.block()
            }
        } finally {
            field.set(ArcMenus, previous)
            ArcMenus.configureDialogDecoration("")
            paper.server.servicesManager.unregister(ArcContractsService::class.java, visit.contracts)
            unmockkObject(BoardManager, BoardActions, ContractBoardCards, MenuEscapeBehavior, AgreementDialogs, BoardConfig)
            unmockkStatic(BoardManager::class)
            ARC.plugin = null
            ConfigManager.clear()
        }
    }
}

private class BoardVisit(val player: Player) {
    lateinit var dialogs: PaperDialogRuntime
    lateinit var screen: PaperDialogScreen
    lateinit var registration: PaperDialogSessionRegistration
    val entries = mutableListOf<BoardEntryData>()
    val contracts = mockk<ArcContractsService>(relaxUnitFun = true)
    var hasAccess = true
    var staff = false
    var canPublish = true
    var closes = 0
    var back = true
    private val connection = mockk<PlayerGameConnection> { every { this@mockk.player } returns this@BoardVisit.player }

    fun root() {
        dialogs.openRoot(player, PaperDialogScreen(id = "test.parent", title = label("Меню"), buttons = listOf(
            PaperDialogButton(PaperDialogActionId.of("board"), label("Доска")) { BoardGuiFactory.open(player) },
        )))
        click("board")
    }

    fun examples(): List<BoardEntryData> {
        val titles = listOf("Куплю 4 стака дуба", "Продам зачарованную кирку с починкой", "Ищу шахтёра в Незер", "Открыта ферма опыта", "Продам 2 маяка")
        val names = listOf("Lira", "WWWWWWWWWWWWWWWW", "Grimm", player.name, "Kedr")
        val types = listOf(BoardEntryType.BUY, BoardEntryType.SELL, BoardEntryType.LOOKING_FOR, BoardEntryType.INFO, BoardEntryType.SELL)
        val now = System.currentTimeMillis()
        return titles.mapIndexed { i, title -> BoardEntryData(
            UUID.randomUUID(), if (i == 3) player.uniqueId else UUID.randomUUID(), names[i], types[i],
            "Встреча на спавне, у фонтана. Буду после 19 часов.", title, ItemIcon.of(Material.DIAMOND, 12),
            BarColor.GREEN, now - (i + 1) * 60000L,
        ) }
    }

    fun ids() = screen.buttons.map { it.id.value }
    fun text(id: String) = plain(screen.buttons.single { it.id.value == id }.label)
    fun tip(id: String) = plain(screen.buttons.single { it.id.value == id }.tooltip)
    fun body() = screen.body.joinToString("\n") { plain(it.text) }
    private fun plain(component: Component) = PlainTextComponentSerializer.plainText().serialize(component)

    fun click(id: String, title: String? = null, details: String? = null): String {
        val button = if (id == "exit") requireNotNull(screen.exitButton) else screen.buttons.single { it.id.value == id }
        val key = registration.key(button.id)
        val fields = screen.inputs.associate { it.id.value to it.initial }.toMutableMap()
        if (title != null) fields["title"] = title
        if (details != null) fields["details"] = details
        dispatch(key, mockk {
            every { getText(any()) } answers { fields[firstArg<String>()] }
            every { getFloat(any()) } returns null
        })
        return key
    }

    fun dispatch(key: String, response: DialogResponseView? = null) {
        dialogs.onCustomClick(mockk {
            every { commonConnection } returns connection
            every { identifier } returns Key.key(key)
            every { dialogResponseView } returns response
        })
    }

    /** Source-derived offline fixture. The native client replay supplies its own isolated click sink. */
    fun export(state: String) {
        val serializer = GsonComponentSerializer.gson()
        fun tree(value: Component) = serializer.serializeToTree(value)
        if (screen.columns == 2) {
            (screen.buttons.size % 2) shouldBe 0
            screen.buttons.forEachIndexed { index, button ->
                button.width shouldBe GRID_WIDTH
                if (button.isDecoration) {
                    (index % 2) shouldBe 1
                    button.tooltip shouldBe Component.empty()
                    if (state == "plain") button.label shouldBe Component.empty()
                    else plain(button.label) shouldContain Character.toString(0xF9091)
                }
            }
        }
        val buttons = screen.buttons.map { b ->
            if (state == "colors" && !b.isDecoration) {
                val parts = b.label.iterable(ComponentIteratorType.DEPTH_FIRST)
                (parts.count { it.font()?.asString() == "arc:board" } >= 3) shouldBe true
            } else if (state != "plain" && !b.isDecoration && !b.id.value.startsWith("entry_") && !b.id.value.startsWith("order_") &&
                b.id.value !in setOf("previous", "next")) {
                b.label.iterable(ComponentIteratorType.DEPTH_FIRST).count { it.font()?.asString() == "arc:dialog_button_icons" } shouldBe 1
            }
            mapOf("id" to b.id.value, "label" to tree(b.label), "width" to b.width, "tooltip" to tree(b.tooltip))
        }
        val exit = requireNotNull(screen.exitButton)
        val fixture = mapOf(
            "title-component" to tree(screen.title),
            "external-title-component" to tree(screen.externalTitle),
            "can_close_with_escape" to screen.canCloseWithEscape,
            "components" to screen.body.map { mapOf("text" to tree(it.text), "width" to it.width) },
            "button-components" to buttons + mapOf("id" to exit.id.value, "label" to tree(exit.label), "width" to exit.width),
            "inputs" to screen.inputs.map { mapOf(
                "type" to "minecraft:text", "key" to it.id.value, "label" to tree(it.label), "initial" to it.initial,
                "width" to it.width, "max_length" to it.maxLength, "label_visible" to it.labelVisible,
            ) },
            "dialog" to mapOf("source" to screen.id, "columns" to screen.columns),
        )
        val target = Files.createDirectories(Path.of("build/reports/board-dialog/components"))
        val json = GsonBuilder().disableHtmlEscaping().create().toJson(fixture)
        json.contains("Witness") shouldBe false
        Files.writeString(target.resolve("$state.json"), json)
    }
}
