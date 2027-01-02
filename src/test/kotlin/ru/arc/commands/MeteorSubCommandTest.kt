package ru.arc.commands

import io.mockk.every
import io.mockk.mockk
import io.mockk.mockkObject
import io.mockk.verify
import net.kyori.adventure.text.Component
import org.bukkit.command.ConsoleCommandSender
import org.bukkit.command.RemoteConsoleCommandSender
import org.bukkit.entity.Player
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import ru.arc.commands.arc.CommandConfig
import ru.arc.commands.arc.hasSubcommandAccess
import ru.arc.commands.arc.subcommands.MeteorSubCommand
import ru.arc.meteor.MeteorModule
import ru.arc.paper.testing.MockBukkitTestRuntime

class MeteorSubCommandTest {
    @Test
    fun `only online admins and the local console can start real encounters`() {
        MockBukkitTestRuntime.open().use {
            val admin = mockk<Player>(relaxUnitFun = true)
            val remote = mockk<RemoteConsoleCommandSender>(relaxUnitFun = true)
            val console = mockk<ConsoleCommandSender>(relaxUnitFun = true)
            every { admin.isOnline } returns true
            every { admin.hasPermission("arc.admin") } returns false
            val cmd = MeteorSubCommand
            mockkObject(MeteorModule, CommandConfig) {
                every { CommandConfig.noPermission() } returns Component.text("denied")
                every { CommandConfig.getCommandUsage("meteor", any()) } returns cmd.defaultUsage
                every { CommandConfig.usage(any()) } returns Component.text("usage")
                assertFalse(admin.hasSubcommandAccess(cmd))
                assertFalse(remote.hasSubcommandAccess(cmd))
                assertTrue(console.hasSubcommandAccess(cmd))
                cmd.execute(remote, arrayOf("start"))
                cmd.execute(admin, arrayOf("start"))
                assertEquals(emptyList<String>(), cmd.tabComplete(admin, arrayOf("s")))
                assertTrue(cmd.tabComplete(admin, arrayOf("start", "")).isEmpty())
                every { admin.hasPermission("arc.admin") } returns true
                every { MeteorModule.available() } returns false
                assertTrue(cmd.tabComplete(admin, arrayOf("s")).isEmpty())
                every { MeteorModule.available() } returns true
                cmd.execute(admin, arrayOf("start", "there"))
                verify(exactly = 0) { MeteorModule.command(any(), any()) }
                assertEquals(setOf("start", "status", "stop"), cmd.tabComplete(admin, arrayOf("s")).toSet())
                every { MeteorModule.command(any(), any()) } returns "ok"
                cmd.execute(admin, arrayOf("start"))
                cmd.execute(console, emptyArray())
                cmd.execute(console, arrayOf("stop"))
                verify(exactly = 1) {
                    MeteorModule.command("start", admin)
                    MeteorModule.command("status", null)
                    MeteorModule.command("stop", null)
                }
                every { admin.isOnline } returns false
                assertFalse(admin.hasSubcommandAccess(cmd))
            }
        }
    }
}
