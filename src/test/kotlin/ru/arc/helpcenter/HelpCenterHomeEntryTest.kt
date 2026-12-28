@file:Suppress("INVISIBLE_MEMBER", "INVISIBLE_REFERENCE") // Use Core's headless presenter with real history and dispatch.

package ru.arc.helpcenter

import io.mockk.every
import io.mockk.mockk
import io.mockk.spyk
import io.papermc.paper.connection.PlayerGameConnection
import net.kyori.adventure.key.Key
import org.bukkit.command.Command
import org.bukkit.command.CommandSender
import org.bukkit.entity.Player
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertSame
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import ru.arc.config.ConfigManager
import ru.arc.core.BukkitTaskScheduler
import ru.arc.core.Tasks
import ru.arc.gui.ArcMenus
import ru.arc.gui.MenuEscapeBehavior
import ru.arc.hooks.HookRegistry
import ru.arc.paper.menu.PaperDialogRuntime
import ru.arc.paper.menu.PaperDialogScreen
import ru.arc.paper.menu.PaperDialogSessionRegistration
import ru.arc.paper.testing.MockBukkitTestRuntime
import java.nio.file.Path
import java.util.UUID
import java.util.concurrent.CompletableFuture

class HelpCenterHomeEntryTest {
    @TempDir
    lateinit var directory: Path

    @Test
    fun `home marker entry reopens after the default history footer ends the flow`() {
        assertRepeatedHomeEntry("back")
    }

    @Test
    fun `home marker entry reopens after the close preference ends the flow`() {
        assertRepeatedHomeEntry("close")
    }

    @Test
    fun `home publicity uses actor command dispatch once and reopens with default history`() {
        assertRepeatedHomeEntry("back", changeVisibility = true)
    }

    @Test
    fun `home publicity uses actor command dispatch once and reopens with close preference`() {
        assertRepeatedHomeEntry("close", changeVisibility = true)
    }

    @Test
    fun `back cancels a pending privacy check and a late provider response does not run the action`() {
        assertRepeatedHomeEntry("back", changeVisibility = true, cancelPending = true)
    }

    private fun assertRepeatedHomeEntry(escapePreference: String, changeVisibility: Boolean = false, cancelPending: Boolean = false) {
        MockBukkitTestRuntime.open().use { paper ->
            val plugin = paper.createSimplePlugin("HomeEntry")
            val player: Player = spyk(paper.addPlayer("HomeOwner"))
            every { player.isOnline } returns true
            player.addAttachment(plugin).also {
                it.setPermission("huskhomes.command.edithome", true)
                it.setPermission("huskhomes.command.edithome.privacy", true)
            }
            var closes = 0
            var isPublic = false
            val id = UUID.randomUUID()
            fun currentHome() = HelpCenterHome(id, player.uniqueId, player.name, "home", "survival", "world", 10.0, 64.0, 20.0, isPublic)
            val gateway = spyk(BukkitHelpCenterGateway())
            every { gateway.loadHome(id, any()) } answers { CompletableFuture.completedFuture(currentHome()) }
            val commands = mutableListOf<List<String>>()
            paper.server.commandMap.register("huskhomes", object : Command("edithome") {
                override fun execute(sender: CommandSender, label: String, args: Array<String>): Boolean {
                    assertSame(player, sender, "Home privacy must be changed as the owner, never as console")
                    assertEquals("huskhomes:edithome", label)
                    assertEquals(commands.size + 1, closes, "Close the consumed dialog before handing off to HuskHomes")
                    val target = if (isPublic) "private" else "public"
                    assertEquals(listOf(id.toString(), "privacy", target), args.toList())
                    commands += args.toList()
                    isPublic = target == "public"
                    return true
                }
            })
            // HuskHomes shades a pre-dialog Audience on the test compile path; the test runtime uses Paper's API.
            every { player invokeNoArgs "closeDialog" } answers { closes++; Unit }
            val connection = mockk<PlayerGameConnection> { every { this@mockk.player } returns player }
            val rendered = mutableListOf<PaperDialogScreen>()
            lateinit var registration: PaperDialogSessionRegistration
            val controllerField = HelpCenterModule.javaClass.getDeclaredField("controller").apply { isAccessible = true }
            val dialogField = ArcMenus.javaClass.getDeclaredField("dialogRuntime").apply { isAccessible = true }
            val previousController = controllerField.get(HelpCenterModule)
            val previousRuntime = dialogField.get(ArcMenus)
            val previousLuckPerms = HookRegistry.luckPermsHook

            ConfigManager.clear()
            Tasks.install(BukkitTaskScheduler(plugin))
            val inventoryReturn = HelpCenterInventoryReturnRuntime(plugin)
            val controller = HelpCenterController(
                settings = HelpCenterConfig.load(directory).snapshot(),
                gateway = gateway,
                openLands = {},
                inventoryReturn = inventoryReturn,
                inviteToLand = { _, _ -> },
                navigation = HelpCenterNavigation(plugin, inventoryReturn::cancel),
                enchantmentsGuide = HelpCenterEnchantmentsGuideConfig.load(directory).snapshot(),
            )
            try {
                HookRegistry.luckPermsHook = mockk {
                    every { getCachedMeta(player.uniqueId, MenuEscapeBehavior.META_KEY) } returns escapePreference
                }
                PaperDialogRuntime(plugin) { _, screen, registered ->
                    rendered += screen
                    registration = registered
                }.use { dialogs ->
                    controllerField.set(HelpCenterModule, controller)
                    dialogField.set(ArcMenus, dialogs)
                    assertTrue(player.isOnline, "The fixture player must be online before opening a dialog")

                    fun clickTwice(key: String) {
                        // Only the first native click may consume the live registration.
                        repeat(2) {
                            dialogs.onCustomClick(mockk {
                                every { commonConnection } returns connection
                                every { identifier } returns Key.key(key)
                                every { dialogResponseView } returns null
                            })
                        }
                        paper.performTicks(2)
                    }
                    repeat(3) { attempt ->
                        val before = rendered.size
                        val home = currentHome()
                        assertTrue(HelpCenterModule.openHomeSettings(player, home))
                        assertEquals(before + 1, rendered.size, "Each marker entry must render a fresh home dialog")
                        val screen = rendered.last()
                        assertEquals("help.home", screen.id)
                        assertTrue(requireNotNull(screen.exitButton).closeDialogBeforeAction, "The marker has no parent")
                        if (!changeVisibility) {
                            clickTwice(registration.key(requireNotNull(screen.exitButton).id))
                        } else {
                            clickTwice(registration.key(screen.buttons.single { it.id.value == "visibility" }.id))
                            assertEquals("help.home.privacy", rendered.last().id)
                            assertEquals(if (cancelPending) 0 else attempt, commands.size)
                            val pending = CompletableFuture<HelpCenterHome?>()
                            if (cancelPending) every { gateway.loadHome(id, any()) } returns pending
                            clickTwice(registration.key(rendered.last().buttons.single { it.id.value == "privacy_confirm" }.id))
                            if (cancelPending) {
                                assertTrue(rendered.last().buttons.isEmpty())
                                every { gateway.loadHome(id, any()) } answers { CompletableFuture.completedFuture(currentHome()) }
                                clickTwice(registration.key(requireNotNull(rendered.last().exitButton).id))
                                assertEquals("help.home", rendered.last().id)
                                val restored = rendered.last()
                                pending.complete(home)
                                paper.performTicks(2)
                                assertSame(restored, rendered.last())
                                assertEquals(attempt, closes)
                                clickTwice(registration.key(requireNotNull(restored.exitButton).id))
                            }
                        }
                        assertEquals(attempt + 1, closes, "A stale repeated click must not close or execute twice")
                        if (!cancelPending) assertEquals(before + (if (changeVisibility) 2 else 1), rendered.size)
                        assertEquals(if (changeVisibility && !cancelPending) attempt + 1 else 0, commands.size)
                    }
                }
            } finally {
                controllerField.set(HelpCenterModule, previousController)
                dialogField.set(ArcMenus, previousRuntime)
                HookRegistry.luckPermsHook = previousLuckPerms
                controller.close()
                Tasks.reset()
                ConfigManager.clear()
            }
        }
    }
}
