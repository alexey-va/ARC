package ru.arc.commands

import io.mockk.every
import io.mockk.mockk
import io.mockk.verify
import org.bukkit.GameMode
import org.bukkit.Material
import org.bukkit.command.Command
import org.bukkit.command.CommandSender
import org.bukkit.entity.Player
import org.bukkit.inventory.ItemStack
import org.bukkit.plugin.ServicePriority
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.mockbukkit.mockbukkit.entity.PlayerMock
import org.mockito.Mockito.mock
import ru.arc.TestBase
import ru.arc.commands.arc.ArcCommand
import ru.arc.config.ArcRuntimeProfile
import ru.arc.dungeons.api.ArcDungeonsService
import ru.arc.util.TextUtils

class BladeTestCommandTest : TestBase() {
    private val styles = listOf("rift", "phoenix", "lotus", "wolf", "dragon")
    private val command = mock(Command::class.java)
    private val arc by lazy { ArcCommand() }
    private fun runAs(sender: CommandSender, vararg args: String) {
        assertTrue(arc.onCommand(sender, command, "arc", arrayOf("bladetest", *args)))
    }

    private fun tabs(sender: CommandSender, vararg args: String) =
        arc.onTabComplete(sender, command, "arc", arrayOf(*args))

    private fun provider(): ArcDungeonsService {
        val service = mockk<ArcDungeonsService>()
        every { service.nativeReady() } returns true
        every { service.maxTestBladeLevel() } returns 200
        every { service.bladeStyleIds() } returns styles
        every { service.createTestBlades(any(), any(), any()) } answers {
            secondArg<List<String>>().map { ItemStack(Material.DIAMOND_SWORD) }
        }
        server.servicesManager.register(ArcDungeonsService::class.java, service, plugin, ServicePriority.Normal)
        return service
    }

    private fun swords(player: Player) = player.inventory.storageContents.count { it?.type == Material.DIAMOND_SWORD }

    @Test
    fun `permission and profiles gate dispatch and suggestions`() {
        val user = server.addPlayer("Tester")
        val service = provider()
        assertTrue(tabs(user, "bladet").isEmpty())
        assertTrue(tabs(user, "bladetest", "d").isEmpty())
        runAs(user)
        user.addAttachment(plugin, "arc.test", true)
        assertEquals(listOf("bladetest"), tabs(user, "bladet"))
        assertEquals((styles + "all").toSet(), tabs(user, "bladetest", "").toSet())
        assertTrue("60" in tabs(user, "bladetest", "wolf", "6"))
        assertEquals(listOf(user.name), tabs(user, "bladetest", "dragon", "60", "Te"))
        assertTrue(tabs(user, "bladetest", "unknown", "").isEmpty())
        assertTrue(tabs(user, "bladetest", "dragon", "201", "").isEmpty())
        assertFalse(ArcCommand(ArcRuntimeProfile.ISOLATED).availableSubcommands(user).any { it.name == "bladetest" })
        verify(exactly = 0) { service.createTestBlades(any(), any(), any()) }
    }

    @Test
    fun `both game modes get the default set and a single requested style`() {
        val service = provider()
        for (mode in listOf(GameMode.SURVIVAL, GameMode.CREATIVE)) {
            val user = server.addPlayer(mode.name)
            user.gameMode = mode
            user.addAttachment(plugin, "arc.test", true)
            user.inventory.setItem(0, ItemStack(Material.STONE, 32))
            runAs(user)
            verify(exactly = 1) { service.createTestBlades(user, styles, 20) }
            assertEquals(5, swords(user))
            runAs(user, "DRAGON")
            verify(exactly = 1) { service.createTestBlades(user, listOf("dragon"), 20) }
            assertEquals(6, swords(user))
            assertEquals(32, user.inventory.getItem(0)?.amount)
        }
    }

    @Test
    fun `player target is exact and optional level works for console too`() {
        val sender = server.addPlayer("Tester")
        sender.addAttachment(plugin, "arc.test", true)
        val target = server.addPlayer("Recipient")
        val service = provider()
        runAs(sender, "wolf", "60", "Recipient")
        runAs(sender, "phoenix", "Recipient")
        runAs(server.consoleSender, "all", "200", "Recipient")
        verify(exactly = 1) { service.createTestBlades(target, listOf("wolf"), 60) }
        verify(exactly = 1) { service.createTestBlades(target, listOf("phoenix"), 20) }
        verify(exactly = 1) { service.createTestBlades(target, styles, 200) }
        assertEquals(0, swords(sender))
        assertEquals(7, swords(target))
    }

    @Test
    fun `messages reflect each grant and current free slots`() {
        val sender = server.addPlayer("Tester")
        sender.addAttachment(plugin, "arc.test", true)
        val target = server.addPlayer("Recipient")
        provider()
        fun PlayerMock.message() = TextUtils.plain(requireNotNull(nextComponentMessage()))

        runAs(sender, "all", "Recipient")
        assertTrue(sender.message().contains("Recipient · 5 шт. · ур. 20"))
        assertTrue(target.message().contains("5 шт. · ур. 20"))
        assertTrue(target.message().contains("парирование"))
        runAs(sender, "wolf", "60", "Recipient")
        assertTrue(sender.message().contains("Recipient · 1 шт. · ур. 60"))
        assertTrue(target.message().contains("1 шт. · ур. 60"))

        repeat(36) { target.inventory.setItem(it, ItemStack(Material.STONE)) }
        runAs(sender, "wolf", "Recipient")
        assertTrue(sender.message().contains("0, нужно — 1"))
        target.inventory.clear(0)
        runAs(sender, "all", "Recipient")
        assertTrue(sender.message().contains("1, нужно — 5"))
    }

    @Test
    fun `absent provider, invalid input and insufficient space cannot grant or drop items`() {
        val player = server.addPlayer("Tester")
        player.addAttachment(plugin, "arc.test", true)
        runAs(player)
        assertEquals(0, swords(player))
        val service = provider()
        runAs(server.consoleSender)
        runAs(player, "wind")
        runAs(player, "wolf", "19")
        runAs(player, "wolf", "201")
        runAs(player, "wolf", "9999999999999999")
        runAs(player, "all", "invalid", "Tester")
        runAs(player, "wolf", "20", "Test")
        runAs(player, "wolf", "20", "Tester", "extra")
        repeat(32) { player.inventory.setItem(it, ItemStack(Material.STONE)) }
        val before = player.inventory.storageContents.toList()
        runAs(player, "all")
        verify(exactly = 0) { service.createTestBlades(any(), any(), any()) }
        assertEquals(before, player.inventory.storageContents.toList())
        player.inventory.clear(0)
        every { service.createTestBlades(any(), any(), any()) } returns listOf(ItemStack(Material.DIAMOND_SWORD))
        runAs(player)
        assertEquals(0, swords(player))
        assertTrue(player.world.getEntitiesByClass(org.bukkit.entity.Item::class.java).isEmpty())
    }
}
