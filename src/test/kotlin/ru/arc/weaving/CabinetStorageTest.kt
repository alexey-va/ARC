package ru.arc.weaving

import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.shouldBe
import io.mockk.every
import io.mockk.mockk
import io.mockk.verify
import org.bukkit.Material
import org.bukkit.block.Barrel
import org.bukkit.block.Block
import org.bukkit.block.BlockFace
import org.bukkit.block.Crafter
import org.bukkit.event.block.CrafterCraftEvent
import org.bukkit.event.inventory.FurnaceBurnEvent
import org.bukkit.event.inventory.InventoryMoveItemEvent
import org.bukkit.event.inventory.InventoryType
import org.bukkit.event.inventory.PrepareItemCraftEvent
import org.bukkit.inventory.CraftingInventory
import org.bukkit.inventory.Inventory
import org.bukkit.inventory.ItemStack
import org.bukkit.persistence.PersistentDataContainer
import org.bukkit.plugin.ServicePriority
import ru.arc.core.Tasks
import ru.arc.core.TestTaskScheduler
import ru.arc.paper.api.ArcBlockProtectionService
import ru.arc.paper.protection.PaperBlockProtection
import ru.arc.paper.testing.MockBukkitTestRuntime
import java.util.UUID

class CabinetStorageTest : FunSpec({
    test("automated builders cannot take supplies or place inside the complete footprint, including across chunk boundaries") {
        MockBukkitTestRuntime.open().use { paper ->
            val plugin = paper.createSimplePlugin("ProtectedCabinets")
            val world = paper.addSimpleWorld("workshop")
            val base = world.getBlockAt(15, 72, -16)
            val areas = CabinetAreas()
            val services = plugin.server.servicesManager
            services.register(ArcBlockProtectionService::class.java, areas, plugin, ServicePriority.Normal)
            for (face in listOf(BlockFace.EAST, BlockFace.WEST, BlockFace.SOUTH, BlockFace.NORTH)) {
                for (design in Cabinet.entries) {
                    val site = CabinetSite(design, UUID.randomUUID(), face)
                    areas.remember(base, site)
                    site.area(base).toSet().size shouldBe (2 * design.radius + 1) * design.height
                    val span = -design.radius..design.radius
                    for (dx in -3..3) for (dz in -3..3) for (dy in -1..4) {
                        val inside = dy in 0 until design.height && if (face.modX == 0) dx in span && dz == 0
                            else dx == 0 && dz in span
                        PaperBlockProtection.isProtected(base.getRelative(dx, dy, dz)) shouldBe inside
                    }
                    areas.isProtected(UUID.randomUUID(), base.x, base.y, base.z) shouldBe false
                    areas.forget(base)
                    site.area(base).any(areas::overlaps) shouldBe false
                }
            }
            areas.remember(base, null)
            PaperBlockProtection.isProtected(base) shouldBe true
            areas.unload(world)
            PaperBlockProtection.isProtected(base) shouldBe false
            services.unregister(ArcBlockProtectionService::class.java, areas)
        }
    }

    test("the far wing has an independent chunk reservation until the actual barrel is removed") {
        MockBukkitTestRuntime.open().use { paper ->
            val world = paper.addSimpleWorld("edges")
            val base = world.getBlockAt(15, 72, -16)
            val site = CabinetSite(Cabinet.LIBRARY, UUID.randomUUID(), BlockFace.SOUTH)
            val far = base.getRelative(2, 3, 0)
            val near = base.getRelative(-2, 3, 0)
            val edge = far.chunk
            base.type = Material.BARREL
            val barrel = base.state as Barrel
            site.mark(barrel)
            check(barrel.update())
            val areas = CabinetAreas()
            areas.remember(base, site)
            areas.publishWing(base)
            areas.forget(base)
            areas.overlaps(far) shouldBe true
            areas.overlaps(near) shouldBe false
            areas.unloadWings(edge)
            areas.overlaps(far) shouldBe false
            val restored = CabinetAreas()
            restored.loadWings(edge)
            restored.loadWings(edge)
            restored.overlaps(far) shouldBe true
            restored.overlaps(near) shouldBe false
            restored.remember(base, site)
            restored.remember(far, null)
            restored.forget(base)
            restored.dropWing(base)
            restored.overlaps(far) shouldBe true
            restored.forget(far)
            restored.loadWings(edge)
            restored.overlaps(far) shouldBe false
        }
    }

    test("marked barrels block both directions of automation and ordinary barrels still work") {
        withStorage { storage ->
            val barrel = mockk<Barrel>()
            val data = mockk<PersistentDataContainer>()
            every { barrel.persistentDataContainer } returns data
            val chest = mockk<Inventory>()
            every { chest.type } returns InventoryType.BARREL
            every { chest.getHolder(false) } returns barrel
            val hopper = mockk<Inventory>()
            every { hopper.type } returns InventoryType.HOPPER
            for (marked in listOf(false, true)) {
                every { data.has(any()) } returns marked
                for ((from, to) in listOf(chest to hopper, hopper to chest)) {
                    val event = InventoryMoveItemEvent(from, ItemStack(Material.DIAMOND), to, from == hopper)
                    storage.move(event)
                    event.isCancelled shouldBe marked
                }
            }
        }
    }

    test("vanilla crafts, automatic crafters and furnaces cannot consume a kit as raw wood") {
        withStorage { storage ->
            for (kit in listOf(false, true)) {
                val input = if (kit) Cabinet.THRONE.item() else ItemStack(Material.BARREL)
                val grid = mockk<CraftingInventory>(relaxed = true)
                every { grid.matrix } returns arrayOf(null, input, ItemStack(Material.IRON_NUGGET), null)
                val prepare = mockk<PrepareItemCraftEvent>()
                every { prepare.inventory } returns grid
                storage.prepare(prepare)
                verify(exactly = if (kit) 1 else 0) { grid.result = null }

                val block = mockk<Block>()
                val crafter = mockk<Crafter>()
                every { block.getState(false) } returns crafter
                val inventory = mockk<Inventory>()
                every { inventory.contents } returns arrayOf(null, input)
                every { crafter.inventory } returns inventory
                val automatic = mockk<CrafterCraftEvent>(relaxed = true)
                every { automatic.block } returns block
                storage.automate(automatic)
                verify(exactly = if (kit) 1 else 0) { automatic.isCancelled = true }
                val fuel = FurnaceBurnEvent(block, input, 300)
                storage.fuel(fuel)
                fuel.isCancelled shouldBe kit
            }
        }
    }
})

private fun withStorage(run: (CabinetStorage) -> Unit) {
    MockBukkitTestRuntime.open().use { paper ->
        Tasks.withScheduler(TestTaskScheduler()) {
            CabinetStorage(paper.createSimplePlugin("TestCabinets")) { _, _ -> true }.use(run)
        }
    }
}
