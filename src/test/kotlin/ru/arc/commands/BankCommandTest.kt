package ru.arc.commands

import io.mockk.every
import io.mockk.mockkObject
import io.mockk.verify
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertSame
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import ru.arc.blokbank.BankActions
import ru.arc.blokbank.ui.BankDialogs

class BankCommandTest : CommandDispatchTestBase() {
    @BeforeEach
    override fun setUpBase() {
        mockkObject(BankActions) {
            every { BankActions.available() } returns true
            super.setUpBase()
        }
    }

    @Test
    fun `bank owns the direct route and shares the cashier and access checks with arc bank`() {
        val player = server.addPlayer("Depositor")
        val shortcut = requireNotNull(plugin.getCommand("bank"))
        assertSame(shortcut, server.commandMap.getCommand("bank"))
        assertNull(server.commandMap.getCommand("blokbank"))
        mockkObject(BankActions, BankDialogs) {
            every { BankActions.available() } returns true
            every { BankDialogs.open(player, any()) } returns Unit
            val access = player.addAttachment(plugin, "arc.board", false)
            assertTrue(server.dispatchCommand(player, "bank"))
            verify(exactly = 0) { BankDialogs.open(player, any()) }
            access.setPermission("arc.board", true)
            assertEquals(listOf("demo"), shortcut.tabComplete(player, "bank", arrayOf("")))
            for (route in listOf("bank", "arc bank")) {
                assertTrue(server.dispatchCommand(player, route))
                assertTrue(server.dispatchCommand(player, "$route demo"))
            }
            verify(exactly = 2) { BankDialogs.open(player, false) }
            verify(exactly = 2) { BankDialogs.open(player, true) }
            every { BankActions.available() } returns false
            assertTrue(server.dispatchCommand(player, "bank"))
            verify(exactly = 4) { BankDialogs.open(player, any()) }
        }
    }
}
