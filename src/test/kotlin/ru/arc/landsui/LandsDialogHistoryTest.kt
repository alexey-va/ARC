@file:Suppress("INVISIBLE_MEMBER", "INVISIBLE_REFERENCE") // Core headless presenter, real history and click dispatch.

package ru.arc.landsui

import io.mockk.every
import io.mockk.mockk
import io.mockk.spyk
import io.mockk.verify
import io.papermc.paper.connection.PlayerGameConnection
import net.kyori.adventure.key.Key
import org.bukkit.entity.Player
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test
import ru.arc.core.BukkitTaskScheduler
import ru.arc.core.Tasks
import ru.arc.gui.ArcMenus
import ru.arc.gui.MenuEscapeBehavior
import ru.arc.hooks.HookRegistry
import ru.arc.paper.menu.PaperDialogRuntime
import ru.arc.paper.menu.PaperDialogScreen
import ru.arc.paper.menu.PaperDialogSessionRegistration
import ru.arc.paper.testing.MockBukkitTestRuntime

class LandsDialogHistoryTest {
    @Test
    fun `invalid submit keeps the actual referring card or members visit for either Escape preference`() {
        MockBukkitTestRuntime.open().use { paper ->
            val plugin = paper.createSimplePlugin("LandsHistory")
            val player: Player = spyk(paper.addPlayer("LandOwner"))
            every { player.isOnline } returns true
            var closes = 0
            every { player invokeNoArgs "closeDialog" } answers { closes++; Unit }
            val connection = mockk<PlayerGameConnection> { every { this@mockk.player } returns player }
            val owner = player.uniqueId
            val land = LandsUiLand("land", "Judas", owner, 5, 64, setOf(owner), 32, 0.0, true)
            val context = LandsUiContext(land.id, LandsUiAccess.MEMBER)
            val gateway = mockk<LandsUiGateway>(relaxed = true)
            every { gateway.lands(player) } returns listOf(land)
            every { gateway.inspectedLand(player) } returns null
            every { gateway.onlinePlayers(player) } returns emptyList()
            every { gateway.managementView(player, context) } returns landsUiTestView(context, land, setOf(LandsUiPermission.TRUST))
            val field = ArcMenus.javaClass.getDeclaredField("dialogRuntime").apply { isAccessible = true }
            val previous = field.get(ArcMenus)
            val luckPerms = HookRegistry.luckPermsHook
            Tasks.install(BukkitTaskScheduler(plugin))
            val controller = LandsUiController(LandsUiConfig.defaults(), gateway)
            lateinit var shown: PaperDialogScreen
            lateinit var registration: PaperDialogSessionRegistration
            try {
                PaperDialogRuntime(plugin) { _, screen, registered ->
                    shown = screen
                    registration = registered
                }.use { dialogs ->
                    field.set(ArcMenus, dialogs)
                    fun press(id: String?, expected: String, input: String? = null) {
                        val button = if (id == null) requireNotNull(shown.exitButton) else shown.buttons.single { it.id.value == id }
                        val key = Key.key(registration.key(button.id))
                        dialogs.onCustomClick(mockk {
                            every { commonConnection } returns connection
                            every { identifier } returns key
                            every { dialogResponseView } returns if (input == null) null else mockk {
                                every { getText("value") } returns input
                            }
                        })
                        assertEquals(expected, shown.id)
                    }
                    for (preference in listOf("back", "close")) {
                        HookRegistry.luckPermsHook = mockk {
                            every { getCachedMeta(player.uniqueId, MenuEscapeBehavior.META_KEY) } returns preference
                        }
                        ArcMenus.beginDialogFlow(player)
                        controller.openRoot(player)
                        val initialCloses = closes
                        repeat(3) { attempt ->
                            press("land_0", "lands.details")
                            val viaMembers = attempt == 1
                            if (viaMembers) press("members", "lands.members")
                            press("add_member", "lands.add")
                            press("add_submit", "lands.add", "")
                            press("add_submit", "lands.add", "bad-name!")
                            if (viaMembers) press(null, "lands.members")
                            press(null, "lands.details")
                            press(null, "lands.home")
                            assertEquals(initialCloses, closes)
                        }
                    }
                    verify(exactly = 0) { gateway.change(player, any(), any()) }
                }
            } finally {
                field.set(ArcMenus, previous)
                HookRegistry.luckPermsHook = luckPerms
                controller.close()
                Tasks.reset()
            }
        }
    }
}
