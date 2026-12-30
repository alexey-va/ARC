@file:Suppress("INVISIBLE_MEMBER", "INVISIBLE_REFERENCE") // Core's headless presenter, real history and click dispatch.

package ru.arc.blokbank.ui

import io.kotest.core.spec.style.FreeSpec
import io.kotest.matchers.shouldBe
import io.mockk.every
import io.mockk.mockk
import io.mockk.mockkObject
import io.mockk.spyk
import io.mockk.unmockkObject
import io.papermc.paper.connection.PlayerGameConnection
import io.papermc.paper.dialog.DialogResponseView
import net.kyori.adventure.key.Key
import org.bukkit.entity.Player
import ru.arc.blokbank.BANK_DAY
import ru.arc.blokbank.BankActions
import ru.arc.blokbank.BankCall
import ru.arc.blokbank.BankCommand
import ru.arc.blokbank.BankDepositView
import ru.arc.blokbank.BankPlan
import ru.arc.blokbank.BankReply
import ru.arc.blokbank.BankStatus
import ru.arc.blokbank.BankView
import ru.arc.gui.ArcMenus
import ru.arc.gui.MenuEscapeBehavior
import ru.arc.paper.menu.PaperDialogRuntime
import ru.arc.paper.menu.PaperDialogScreen
import ru.arc.paper.menu.PaperDialogSessionRegistration
import ru.arc.paper.testing.MockBukkitTestRuntime
import java.util.UUID

class BankVisitTest : FreeSpec({
    "native amount forms preserve Back, retire spent confirmations and require a new decision after inspection" {
        MockBukkitTestRuntime.open().use { paper ->
            val player: Player = spyk(paper.addPlayer("Depositor"))
            val connection = mockk<PlayerGameConnection> { every { this@mockk.player } returns player }
            val field = ArcMenus.javaClass.getDeclaredField("dialogRuntime").apply { isAccessible = true }
            val previous = field.get(ArcMenus)
            var closes = 0
            var view = BankView(1, emptyList(), "", 0, 0, 0L, emptyList())
            var status = BankStatus.READY
            val commands = mutableListOf<BankCommand>()
            lateinit var shown: PaperDialogScreen
            lateinit var keys: PaperDialogSessionRegistration
            mockkObject(BankActions, MenuEscapeBehavior)
            try {
                every { player.isOnline } returns true
                every { player invokeNoArgs "closeDialog" } answers { closes++; Unit }
                every { MenuEscapeBehavior.goesBack(player) } returns true
                every { BankActions.request(player, any(), any(), any()) } answers {
                    arg<() -> Boolean>(2).invoke() shouldBe true
                    val action = secondArg<BankCommand>()
                    if (action !== BankCommand.Read) commands += action
                    arg<(BankReply) -> Unit>(3).invoke(BankReply(if (action === BankCommand.Read) BankStatus.READY else status, view))
                }
                PaperDialogRuntime(paper.createSimplePlugin("BankVisits")) { _, screen, registration ->
                    shown = screen
                    keys = registration
                }.use { runtime ->
                    field.set(ArcMenus, runtime)
                    fun dispatch(key: String, raw: String? = null) {
                        val response = raw?.let { mockk<DialogResponseView> { every { getText("coins") } returns raw } }
                        runtime.onCustomClick(mockk {
                            every { commonConnection } returns connection
                            every { identifier } returns Key.key(key)
                            every { dialogResponseView } returns response
                        })
                    }
                    fun press(id: String?, destination: String, raw: String? = null): String {
                        val button = if (id == null) requireNotNull(shown.exitButton) else shown.buttons.single { it.id.value == id }
                        val key = keys.key(button.id)
                        dispatch(key, raw)
                        shown.id shouldBe "blokbank.$destination"
                        return key
                    }
                    BankDialogs.open(player)
                    val now = 1_798_500_000_000L
                    repeat(3) { index ->
                        press("plans", "plans")
                        press("plan_crypto", "amounts")
                        press("custom", "custom")
                        press("review_amount", "custom", "")
                        press("review_amount", "custom", "1a0")
                        shown.inputs.single().initial shouldBe "1a0"
                        press("review_amount", "open", "1 001")
                        press(null, "custom")
                        shown.inputs.single().initial shouldBe "1 001"
                        shown.body.size shouldBe 1
                        press("review_amount", "open", "1 001")
                        commands.size shouldBe index
                        val term = BankDepositView(BankPlan.CRYPTO, 1001, 100100L, 0, now + BANK_DAY, emptyList(),
                            UUID(0, index.toLong()), now, 0)
                        val revision = view.revision
                        view = view.copy(deposits = view.deposits + term, revision = revision + 2)
                        status = BankStatus.OPENED
                        dispatch(press("commit_open", "home"))
                        commands.size shouldBe index + 1
                        commands.last() shouldBe BankCommand.Open(revision, BankPlan.CRYPTO, 1001)
                    }
                    val selected = view.deposits[1]
                    fun resize() {
                        press("resize", "resize_amount")
                        press("review_amount", "resize_amount", "1001")
                        press("review_amount", "resize", "550")
                        press("commit_resize", if (status == BankStatus.CHECK) "close" else "home")
                    }
                    press("deposit_2", "close")
                    status = BankStatus.CHECK
                    view = view.copy(revision = 8)
                    resize()
                    commands.last() shouldBe BankCommand.Resize(7, selected.id, selected.payoutMinor, 550)
                    status = BankStatus.CLEARED
                    view = view.copy(revision = 9)
                    press("answer_2", "close")
                    commands.last() shouldBe BankCommand.Explain(8, selected.id, 2)
                    commands.size shouldBe 5
                    status = BankStatus.BLOCKED
                    view = view.copy(call = BankCall(now, 0, 0), blocked = true)
                    resize()
                    commands.last() shouldBe BankCommand.Resize(9, selected.id, selected.payoutMinor, 550)
                    shown.buttons.map { it.id.value } shouldBe listOf("answer_call", "statement")
                    press("statement", "statement")
                    press(null, "home")
                    closes shouldBe 0
                    dispatch(keys.key(requireNotNull(shown.exitButton).id))
                    closes shouldBe 1
                }
            } finally {
                field.set(ArcMenus, previous)
                unmockkObject(BankActions, MenuEscapeBehavior)
            }
        }
    }
})
