package ru.arc.commands.arc

import io.mockk.every
import io.mockk.justRun
import io.mockk.mockk
import io.mockk.mockkObject
import io.mockk.verify
import org.bukkit.GameMode
import org.bukkit.Material
import org.bukkit.inventory.ItemStack
import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test
import ru.arc.commands.CommandDispatchTestBase
import ru.arc.itemcatalog.*
import ru.arc.meteor.MeteorModule
import ru.arc.meteor.MeteorType

class CatalogAndMeteorRootTest : CommandDispatchTestBase() {
    @Test
    fun `public catalog keeps rewards and never exposes staff actions or grants by ID`() {
        val viewer = server.addPlayer("Reader")
        val rights = viewer.addAttachment(plugin, "arc.items.catalog.use", true)
        val command = requireNotNull(plugin.getCommand("arcitems"))
        val rewards = mockk<RewardCatalogSettings>()
        every { rewards.visibleEntryCount } returns 1
        mockkObject(ItemsCatalogModule) {
            every { ItemsCatalogModule.isAvailable() } returns true
            every { ItemsCatalogModule.activeRewardSettings() } returns rewards
            justRun { ItemsCatalogModule.open(viewer) }
            justRun { ItemsCatalogModule.openRewards(viewer) }
            for (root in listOf("arcitems", "arc items")) {
                server.dispatchCommand(viewer, root)
                server.dispatchCommand(viewer, "$root rewards")
            }
            server.dispatchCommand(viewer, "arcitems catalog")
            assertEquals(setOf("catalog", "rewards"), command.tabComplete(viewer, "arcitems", arrayOf("")).toSet())
            assertTrue(command.tabComplete(viewer, "arcitems", arrayOf("admin", "")).isEmpty())
            server.dispatchCommand(viewer, "arcitems admin rewards")
            server.dispatchCommand(viewer, "arcitems give test:hat")
            rights.setPermission("arc.items.catalog.use", false)
            server.dispatchCommand(viewer, "arcitems")
            assertTrue(command.tabComplete(viewer, "arcitems", arrayOf("")).isEmpty())
            verify(exactly = 3) { ItemsCatalogModule.open(viewer) }
            verify(exactly = 2) { ItemsCatalogModule.openRewards(viewer) }
            assertEquals(0, viewer.inventory.firstEmpty())
        }
    }

    @Test
    fun `only the current visible registry can issue a single item to self in either game mode`() {
        val staff = server.addPlayer("Designer")
        val rights = staff.addAttachment(plugin, "arc.items.catalog.use", true)
        rights.setPermission("arc.items.catalog.give", true)
        rights.setPermission("arc.items.catalog.all", false)
        val settings = ItemsCatalogModuleConfig.load(dataPath).snapshot().copy(
            showAll = true, allPermission = "arc.items.catalog.all", homeLoom = true)
        val service = mockk<ItemsCatalogService>()
        val gateway = mockk<ItemsAdderCatalogGateway>()
        val plan = ItemsCatalogSnapshot(listOf("test:chair", "test:hat"), emptySet(), emptyList(), emptyList(), emptyList(),
            mapOf("test:chair" to FurnitureRecipe(emptyList(), 1, "private.chair")))
        var snapshot: ItemsCatalogSnapshot? = plan
        every { service.currentSnapshot() } answers { snapshot }
        every { service.gateway } returns gateway
        every { gateway.itemStack("test:hat") } answers { ItemStack(Material.LEATHER_HELMET) }
        val controller = ItemsCatalogGuiController(settings, service)
        val command = requireNotNull(plugin.getCommand("arcitems"))
        fun suggest(vararg args: String) = command.tabComplete(staff, "arcitems", arrayOf(*args))
        fun run(action: String) = assertTrue(server.dispatchCommand(staff, "arcitems $action"))
        mockkObject(ItemsCatalogModule) {
            every { ItemsCatalogModule.isAvailable() } returns true
            every { ItemsCatalogModule.catalogController } returns controller
            every { ItemsCatalogModule.currentSnapshot() } answers { snapshot }
            run("give test:hat")
            assertFalse("give" in suggest(""))
            rights.setPermission("arc.items.catalog.all", true)
            assertEquals(listOf("test:hat"), suggest("ADMIN", "GiVe", "TeSt:"))
            run("give unknown:hat")
            run("give test:chair")
            run("give test:hat NotMe")
            assertEquals(0, staff.inventory.firstEmpty())
            verify(exactly = 0) { gateway.itemStack(any()) }
            for (mode in listOf(GameMode.CREATIVE, GameMode.SURVIVAL)) {
                staff.gameMode = mode
                staff.inventory.clear()
                run("admin give TEST:HAT")
                assertEquals(Material.LEATHER_HELMET, staff.inventory.getItem(0)?.type)
                assertEquals(1, staff.inventory.firstEmpty())
                for (i in 1..35) staff.inventory.setItem(i, ItemStack(Material.STONE, 64))
                val before = staff.inventory.storageContents.toList()
                run("give test:hat")
                assertEquals(before, staff.inventory.storageContents.toList())
            }
            staff.inventory.clear()
            snapshot = plan.copy(furnitureRecipes = emptyMap())
            run("give test:hat")
            assertTrue(suggest("give", "").isEmpty())
            snapshot = null
            run("give test:hat")
            snapshot = plan
            rights.setPermission("arc.items.catalog.give", false)
            run("give test:hat")
            assertTrue(suggest("give", "").isEmpty())
            assertEquals(0, staff.inventory.firstEmpty())
        }
    }

    @Test
    fun `meteor only starts on explicit valid input and never outside the enabled module`() {
        val admin = server.addPlayer("Admin").apply { addAttachment(plugin, "arc.admin", true) }
        val visitor = server.addPlayer("Visitor")
        val command = requireNotNull(plugin.getCommand("arcmeteor"))
        assertSame(command, server.commandMap.getCommand("arcmeteors"))
        fun run(line: String) = assertTrue(server.dispatchCommand(admin, line))
        mockkObject(MeteorModule) {
            every { MeteorModule.available() } returns false
            every { MeteorModule.command(any(), any()) } returns "ok"
            assertEquals(listOf("admin"), command.tabComplete(admin, "arcmeteor", arrayOf("")))
            run("arcmeteor start")
            every { MeteorModule.available() } returns true
            run("arcmeteor")
            run("arcmeteor admin")
            run("arcmeteor start extra")
            run("arcmeteors types")
            run("arcmeteors stArt unknown")
            run("arcmeteors start void extra")
            run("arcmeteors stop frost")
            server.dispatchCommand(visitor, "arcmeteors start void")
            assertEquals(setOf("ember", "frost", "void"), command.tabComplete(admin, "arcmeteors", arrayOf("start", "")).toSet())
            assertEquals(listOf("frost"), command.tabComplete(admin, "arcmeteors", arrayOf("admin", "start", "F")))
            server.dispatchCommand(visitor, "arcmeteor start")
            assertEquals(setOf("status", "start", "stop"), command.tabComplete(admin, "arcmeteor", arrayOf("admin", "s")).toSet())
            verify(exactly = 0) {
                MeteorModule.command("start", any())
                MeteorModule.command("stop", any())
            }
            verify(exactly = 0) { MeteorModule.command("start", any(), any()) }
            every { MeteorModule.command("start", any(), any()) } returns "ok"
            run("arcmeteors start VoId")
            run("arc meteor start frost")
            run("arcmeteor ADMIN StArT")
            run("arcmeteor status")
            run("arc meteor status")
            server.dispatchCommand(server.consoleSender, "arcmeteor stop")
            verify(exactly = 1) {
                MeteorModule.command("start", admin, MeteorType.VOID)
                MeteorModule.command("start", admin, MeteorType.FROST)
                MeteorModule.command("start", admin)
                MeteorModule.command("stop", null)
            }
            verify(exactly = 2) { MeteorModule.command("status", admin) }
        }
    }
}
