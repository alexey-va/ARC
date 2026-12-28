package ru.arc.commands

import io.mockk.every
import io.mockk.mockkObject
import io.mockk.mockkStatic
import io.mockk.verify
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertSame
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import ru.arc.board.BoardActions
import ru.arc.board.BoardManager
import ru.arc.board.guis.BoardGuiFactory

class BoardCommandTest : CommandDispatchTestBase() {
    @Test
    fun `short command shares dispatch permissions and completion with arc board`() {
        val player = server.addPlayer("Visitor")
        val board = requireNotNull(plugin.getCommand("board"))
        val arc = requireNotNull(plugin.getCommand("arc"))
        assertSame(board, server.commandMap.getCommand("board"))
        mockkStatic(BoardManager::class) {
            mockkObject(BoardGuiFactory) {
                every { BoardManager.isAvailable() } returns true
                every { BoardGuiFactory.open(player) } returns Unit
                every { BoardGuiFactory.openMine(player) } returns Unit
                assertTrue(server.dispatchCommand(player, "board"))
                assertTrue(board.tabComplete(player, "board", arrayOf("")).isEmpty())
                verify(exactly = 0) { BoardGuiFactory.open(player) }
                player.addAttachment(plugin, "arc.board", true)
                assertTrue(server.dispatchCommand(player, "board"))
                assertTrue(server.dispatchCommand(player, "arc board"))
                assertTrue(server.dispatchCommand(player, "board mine"))
                verify(exactly = 2) { BoardGuiFactory.open(player) }
                verify(exactly = 1) { BoardGuiFactory.openMine(player) }
                val candidates = board.tabComplete(player, "board", arrayOf(""))
                assertEquals(arc.tabComplete(player, "arc", arrayOf("board", "")), candidates)
                assertTrue("offer" in candidates)
                assertFalse("disputes" in candidates || "reports" in candidates)
            }
        }
    }

    @Test
    fun `administrator can publish at the normal price without buying a rank`() {
        val player = server.addPlayer("Staff")
        val access = player.addAttachment(plugin, "arc.board", true)
        val ordinary = BoardActions.quote(player)
        assertFalse(ordinary.allowed)
        for (permission in listOf("arc.admin", "group.admin", "arc.board.publish")) {
            access.setPermission(permission, true)
            val quote = BoardActions.quote(player)
            assertTrue(quote.allowed, permission)
            assertEquals(ordinary.costMinor, quote.costMinor)
            assertEquals(ordinary.lifetimeSeconds, quote.lifetimeSeconds)
            access.unsetPermission(permission)
            assertFalse(BoardActions.quote(player).allowed)
        }
        access.setPermission("arc.admin", true)
        access.setPermission("arc.board", false)
        assertFalse(BoardActions.quote(player).allowed)
    }
}
