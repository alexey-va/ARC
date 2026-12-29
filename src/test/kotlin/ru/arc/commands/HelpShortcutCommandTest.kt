package ru.arc.commands

import io.mockk.every
import io.mockk.mockkObject
import io.mockk.verify
import org.bukkit.command.Command
import org.bukkit.command.CommandSender
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertSame
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import ru.arc.commands.arc.CommandConfig
import ru.arc.helpcenter.HelpCenterModule
import ru.arc.helpcenter.HelpCenterPage

class HelpShortcutCommandTest : CommandDispatchTestBase() {
    @Test
    fun `a named Russian warp uses the original command with the visiting player's permissions`() {
        val player = server.addPlayer("Visitor")
        val visits = mutableListOf<String>()
        server.commandMap.register("playerwarps", object : Command("warp") {
            override fun execute(sender: CommandSender, label: String, args: Array<out String>): Boolean {
                assertSame(player, sender)
                visits += args.joinToString(" ")
                return true
            }
        })
        assertTrue(server.dispatchCommand(player, "варп Лавка"))
        assertEquals(listOf("Лавка"), visits)
    }

    @Test
    fun `every page has a Russian root and every registered shortcut dispatches its own page`() {
        val player = server.addPlayer("Visitor")
        val command = requireNotNull(plugin.getCommand("справка"))
        val labels = listOf(command.name) + command.aliases
        assertEquals(labels.size, labels.distinct().size)
        val russian = labels.filter { it.matches(Regex("[а-яё-]+")) }
        assertEquals(HelpCenterPage.entries.toSet(), russian.map(HelpCenterPage::from).toSet())
        assertEquals(listOf("warby"), labels - russian.toSet())
        for (alias in listOf("варп", "варпы", "warps", "Warby")) assertEquals(HelpCenterPage.WARPS, HelpCenterPage.from(alias))
        assertTrue(labels.none { it in setOf("помощь", "menu", "skin", "skills", "blokbank", "bank", "pylon") })
        val opened = mutableListOf<HelpCenterPage>()
        mockkObject(HelpCenterModule) {
            every { HelpCenterModule.open(player, capture(opened)) } returns true
            every { HelpCenterModule.search(player, any()) } returns true
            for (label in labels) {
                assertSame(command, server.commandMap.getCommand(label), label)
                assertTrue(server.dispatchCommand(player, label), label)
                assertEquals(listOf(HelpCenterPage.from(label)), opened, label)
                opened.clear()
            }
            verify(exactly = 0) { HelpCenterModule.search(any(), any()) }
        }
    }

    @Test
    fun `factory and legacy commands open the same atlas while only the help root accepts a search`() {
        val player = server.addPlayer("Visitor")
        mockkObject(HelpCenterModule) {
            every { HelpCenterModule.open(player, any()) } returns true
            every { HelpCenterModule.search(player, any()) } returns true
            for (route in listOf("завод", "пилон", "arc:завод", "arc help завод", "arc help pylon", "справка завод")) {
                assertTrue(server.dispatchCommand(player, route), route)
            }
            assertTrue(server.dispatchCommand(player, "справка как найти медь"))
            assertTrue(server.dispatchCommand(player, "завод admin"))
            assertTrue(server.dispatchCommand(server.consoleSender, "мебель"))
            verify(exactly = 6) { HelpCenterModule.open(player, HelpCenterPage.PYLON) }
            verify(exactly = 6) { HelpCenterModule.open(any(), any()) }
            verify(exactly = 1) { HelpCenterModule.search(player, "как найти медь") }
            verify(exactly = 1) { HelpCenterModule.search(any(), any()) }
        }
    }

    @Test
    fun `configured help permission still protects the direct names`() {
        val player = server.addPlayer("Visitor")
        mockkObject(HelpCenterModule, CommandConfig) {
            every { HelpCenterModule.open(player, any()) } returns true
            every { CommandConfig.getCommandPermission("help", null) } returns "arc.test.help"
            player.addAttachment(plugin, "arc.test.help", false)
            assertTrue(server.dispatchCommand(player, "якоря"))
            verify(exactly = 0) { HelpCenterModule.open(any(), any()) }
            player.addAttachment(plugin, "arc.test.help", true)
            assertTrue(server.dispatchCommand(player, "якоря"))
            verify(exactly = 1) { HelpCenterModule.open(player, HelpCenterPage.ANCHORS) }
        }
    }
}
