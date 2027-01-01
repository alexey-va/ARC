package ru.arc.commands.arc

import io.mockk.every
import io.mockk.mockk
import io.mockk.mockkObject
import io.mockk.verify
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer
import org.bukkit.GameMode
import org.bukkit.Material
import org.bukkit.command.BlockCommandSender
import org.bukkit.command.CommandSender
import org.bukkit.command.RemoteConsoleCommandSender
import org.bukkit.inventory.ItemStack
import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test
import ru.arc.backpacks.BackpacksModule
import ru.arc.commands.CommandDispatchTestBase
import ru.arc.itemcatalog.*
import ru.arc.weaving.*

class OperatorCommandTest : CommandDispatchTestBase() {
    private val roots = mapOf(
        "arcfurniture" to "guardsMissing=", "arcfurnite" to "guardsMissing=", "arcbackpack" to "backpacks=",
        "arcitems" to "items controller=", "arcweapons" to "weapons=", "arcanchors" to "travelAnchors=",
        "arcmeteor" to "meteor available=", "arcnpc" to "originProvider=",
    )
    private val guards = listOf(Cabinet.NIGHT_WATCH, Cabinet.SPEAR_GUARD, Cabinet.FOREST_ARCHER,
        Cabinet.DESERT_GUARD, Cabinet.COPPER_WARDEN)

    @Test
    fun `the real roots and aliases deny diagnostics before resolving services`() {
        val admin = server.addPlayer("Admin").apply { isOp = true }
        val visitor = server.addPlayer("Visitor")
        val remote = mockk<RemoteConsoleCommandSender>(relaxed = true)
        val block = mockk<BlockCommandSender>(relaxed = true)
        for (sender in listOf<CommandSender>(remote, block)) every { sender.hasPermission(any<String>()) } returns true
        mockkObject(ItemsCatalogModule, BackpacksModule) {
            for (root in roots.keys) {
                val command = requireNotNull(plugin.getCommand(if (root == "arcfurnite") "arcfurniture" else root))
                assertSame(command, server.commandMap.getCommand(root))
                assertSame(command, server.commandMap.getCommand("arc:$root"))
                assertTrue(command.executor is OperatorCommand)
                assertEquals(root == "arcitems", command.testPermissionSilent(visitor), root)
                assertTrue(command.testPermissionSilent(admin))
                val handler = command.executor as OperatorCommand
                for (sender in listOf<CommandSender>(admin, visitor, remote, block)) {
                    for (args in listOf(arrayOf("DeBuG"), arrayOf("ADMIN", "dEbUg"))) {
                        assertTrue(handler.onCommand(sender, command, root, args))
                        assertTrue(handler.onTabComplete(sender, command, root, args + "").isEmpty())
                    }
                }
                if (root != "arcitems") assertTrue(handler.onTabComplete(visitor, command, root, arrayOf("")).isEmpty())
                assertTrue(handler.onTabComplete(remote, command, root, arrayOf("")).isEmpty())
            }
            verify(exactly = 0) {
                BackpacksModule.diagnostics()
                BackpacksModule.isAvailable()
                ItemsCatalogModule.catalogController
                ItemsCatalogModule.currentSnapshot()
            }
        }
        val console = server.consoleSender
        for ((root, diagnostic) in roots) {
            val command = requireNotNull(server.commandMap.getCommand(root))
            assertTrue("debug" in command.tabComplete(console, root, arrayOf("")))
            assertFalse("debug" in command.tabComplete(admin, root, arrayOf("")))
            while (console.nextMessage() != null) { /* discard earlier startup messages */ }
            assertTrue(server.dispatchCommand(console, "$root DeBuG"))
            val lines = generateSequence { console.nextMessage() }.joinToString(" ")
            assertTrue(lines.contains("ARC="), lines)
            assertTrue(lines.contains(diagnostic), lines)
            assertTrue(server.dispatchCommand(console, "$root admin"))
        }
    }

    @Test
    fun `furniture gives use the live catalog and never grant partially or silently target another player`() {
        val staff = server.addPlayer("Staff")
        val player = server.addPlayer("Target")
        val grants = staff.addAttachment(plugin, "arc.items.catalog.give", true)
        grants.setPermission("arc.items.catalog.use", true)
        val command = requireNotNull(plugin.getCommand("arcfurniture"))
        val settings = ItemsCatalogModuleConfig.load(dataPath).snapshot()
        val group = CatalogGroupDefinition("furniture", 10, "Мебель", emptyList(),
            listOf("*furniture*"), CatalogIconStyle("OAK_STAIRS"))
        val material = "furnituresplus:chair"
        val bench = LoomType.ASSEMBLY.id
        val registry = WorkshopProduct.entries.map { it.id }.toSet() + bench + material + "unrelated:weapon"
        val category = RawItemsAdderCategory("private_furniture", true, null, null, null, listOf(material), source = "test")
        val plan = ItemsCatalogPlanner.plan(listOf(category), registry, listOf(group),
            furnitureRecipes = mapOf(material to Cabinet.TEA.recipe.copy(permission = "private.chair")), includeCabinets = true).snapshot
        val service = mockk<ItemsCatalogService>()
        var snapshot: ItemsCatalogSnapshot? = plan
        every { service.currentSnapshot() } answers { snapshot }
        every { service.gateway.itemStack(material) } returns ItemStack(Material.OAK_STAIRS)
        val controller = ItemsCatalogGuiController(settings, service)
        mockkObject(ItemsCatalogModule) {
            every { ItemsCatalogModule.currentSnapshot() } answers { snapshot }
            every { ItemsCatalogModule.catalogController } returns controller
            assertTrue(command.testPermissionSilent(staff))
            fun run(line: String) = assertTrue(server.dispatchCommand(staff, line))
            fun suggest(vararg args: String) = command.tabComplete(staff, "arcfurniture", arrayOf(*args))
            assertTrue("give" in suggest(""))
            assertEquals(listOf("night_watch"), suggest("ADMIN", "gIVe", "NiGhT"))
            assertTrue("guards" in suggest("give", "gu"))
            assertTrue("bench" !in suggest(""))
            assertFalse(material in suggest("give", "furnituresplus:cha"))
            run("arcfurnite give night_watch Target")
            run("arcfurniture give unrelated:weapon")
            run("arcfurniture give $material")
            assertEquals(0, staff.inventory.firstEmpty())
            assertEquals(0, player.inventory.firstEmpty())
            run("arcfurnite admin")
            val help = generateSequence { staff.nextComponentMessage() }.joinToString { PlainTextComponentSerializer.plainText().serialize(it) }
            assertTrue("/arcfurniture give guards" in help, help)
            assertFalse("debug" in help)
            for (mode in listOf(GameMode.SURVIVAL, GameMode.CREATIVE)) {
                staff.gameMode = mode
                staff.inventory.clear()
                run("arc:arcfurnite give guards")
                assertEquals(guards, (0..4).map { Cabinet.from(staff.inventory.getItem(it)) })
                assertEquals(5, staff.inventory.firstEmpty())
                run("arcfurniture admin give arc:night_watch_cabinet")
                assertEquals(2, staff.inventory.storageContents.filterNotNull().filter { Cabinet.from(it) == Cabinet.NIGHT_WATCH }.sumOf { it.amount })
                staff.inventory.clear()
                for (slot in 0..31) staff.inventory.setItem(slot, ItemStack(Material.COBBLESTONE, 64))
                run("arcfurniture give guards")
                assertEquals(32, staff.inventory.firstEmpty())
            }
            staff.inventory.clear()
            grants.setPermission("arc.items.catalog.all", true)
            assertTrue("assembly_bench" in suggest("give", ""))
            assertEquals(listOf("assembly_bench"), suggest("give", "assembly"))
            assertTrue(bench in suggest("give", bench))
            assertTrue(WorkshopProduct.PANEL.id in suggest("give", WorkshopProduct.PANEL.id))
            assertFalse(material in suggest("give", material))
            snapshot = plan.copy(furnitureRecipes = emptyMap())
            assertFalse("give" in suggest(""))
            assertTrue(suggest("give", "").isEmpty())
            run("arcfurnite give $material")
            run("arcfurnite give guards")
            assertEquals(0, staff.inventory.firstEmpty())
            assertTrue(controller.furnitureIds(null).isEmpty())
            snapshot = plan
            grants.setPermission("private.chair", true)
            run("arcfurnite give $material")
            assertEquals(Material.OAK_STAIRS, staff.inventory.getItem(0)?.type)
            assertTrue(server.dispatchCommand(server.consoleSender, "arcfurniture give forest_archer Target"))
            assertEquals(Cabinet.FOREST_ARCHER, Cabinet.from(player.inventory.getItem(0)))
            snapshot = plan.copy(registryItemIds = plan.registryItemIds - Cabinet.NIGHT_WATCH.id)
            assertTrue("guards" !in suggest("give", "gu"))
            run("arcfurniture give guards")
            run("arcfurniture give night_watch")
            snapshot = null
            run("arcfurniture give clock")
            snapshot = plan
            grants.setPermission("arc.items.catalog.give", false)
            grants.setPermission("arc.furniture.admin", true)
            assertFalse("give" in suggest(""))
            run("arcfurnite give guards")
            assertEquals(1, staff.inventory.firstEmpty())
        }
    }
}
