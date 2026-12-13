package ru.arc.weaving

import dev.lone.itemsadder.api.CustomBlock
import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.shouldBe
import io.mockk.every
import io.mockk.mockk
import io.mockk.mockkStatic
import io.mockk.unmockkStatic
import io.mockk.verify
import net.kyori.adventure.text.Component
import org.bukkit.DyeColor
import org.bukkit.Material
import org.bukkit.NamespacedKey
import org.bukkit.block.BlockFace
import org.bukkit.inventory.ItemStack
import org.bukkit.persistence.PersistentDataType
import ru.arc.core.BudgetedTaskQueue
import ru.arc.core.LifecycleTaskScope
import ru.arc.core.TestTaskScheduler
import ru.arc.itemcatalog.FurnitureRecipe
import ru.arc.paper.testing.MockBukkitTestRuntime
import ru.arc.weaving.LoomPattern.Exchange

class WeavingTest : FunSpec({
    val red = "furnituresplus:redfabric"
    val recipe = FurnitureRecipe(listOf("STRING", "RED_DYE"), 1, null, LOOM_ID, listOf(24, 2))

    test("use the current recipe quantities, free the smallest stack first and preserve exact output metadata") {
        MockBukkitTestRuntime.open().use {
            val color = ItemStack(Material.RED_DYE, 3)
            val pattern = LoomPattern.available(mapOf(red to recipe.copy(costs = listOf(17, 2))), LoomType.TABLE).single()
            val output = ItemStack(Material.STICK).apply { editMeta { it.displayName(Component.text("Ткань")) } }
            val storage = arrayOf<ItemStack?>(ItemStack(Material.STRING, 64), color, ItemStack(Material.STRING, 7))
            val result = pattern.exchange(storage, output) as Exchange.Ready
            result.storage.toList() shouldBe listOf(ItemStack(Material.STRING, 54), ItemStack(Material.RED_DYE), output)
            storage.map { it?.amount } shouldBe listOf(64, 3, 7)
            output.amount shouldBe 1
        }
    }

    test("withdrawal and stacking fail atomically with full storage or decorated materials") {
        MockBukkitTestRuntime.open().use {
            val color = ItemStack(Material.RED_DYE, 3)
            val pattern = LoomPattern.available(mapOf(red to recipe), LoomType.HOME).single()
            val output = ItemStack(Material.STICK).apply { editMeta { it.displayName(Component.text("Ткань")) } }
            val storage = arrayOf<ItemStack?>(ItemStack(Material.STRING, 64), color, ItemStack(Material.STICK))
            pattern.exchange(storage, output) shouldBe Exchange.Full
            storage.map { it?.amount } shouldBe listOf(64, 3, 1)
            storage[2] = output.clone().apply { amount = 63 }
            val ready = pattern.exchange(storage, output) as Exchange.Ready
            ready.storage.map { it?.amount } shouldBe listOf(40, 1, 64)
            storage.map { it?.amount } shouldBe listOf(64, 3, 63)
            storage[0]!!.editMeta { it.persistentDataContainer.set(NamespacedKey.minecraft("quest"), PersistentDataType.INTEGER, 1) }
            pattern.exchange(storage, output) shouldBe Exchange.Missing
            color.editMeta { it.displayName(Component.text("Квест")) }
            pattern.requirements(storage)[1].have shouldBe 0
            storage[0] = ItemStack(Material.STRING, 24)
            pattern.exchange(storage, output) shouldBe Exchange.Missing
            storage.map { it?.amount } shouldBe listOf(24, 3, 63)
        }
    }

    test("creative makes each batch without supplies and keeps every existing ingredient") {
        MockBukkitTestRuntime.open().use {
            for (machine in LoomType.entries - LoomType.ASSEMBLY) {
                val product = WorkshopProduct.entries.first { it.machine == machine.recipeMachine }
                val recipeUnit = FurnitureRecipe(product.slots, 1, null, product.machine, listOf(24, 2))
                val pattern = LoomPattern.available(mapOf(product.id to recipeUnit), machine).single()
                val output = ItemStack(Material.PAPER).apply { editMeta { it.displayName(Component.text(product.label)) } }
                val empty = arrayOfNulls<ItemStack>(1)
                val crafted = pattern.exchange(empty, output, creative = true) as Exchange.Ready
                crafted.storage.single() shouldBe output.asQuantity(machine.batch)
                empty.single() shouldBe null
                pattern.exchange(empty, output) shouldBe Exchange.Missing
                val supplies = arrayOf<ItemStack?>(ItemStack(product.first.material, 24), ItemStack(product.second.material, 2), null)
                val stocked = pattern.exchange(supplies, output, creative = true) as Exchange.Ready
                stocked.storage.map { it?.amount } shouldBe listOf(24, 2, machine.batch)
                supplies.map { it?.amount } shouldBe listOf(24, 2, null)
            }
        }
    }

    test("creative needs room for the whole result even when spending inputs would free a slot") {
        MockBukkitTestRuntime.open().use {
            val pattern = LoomPattern.available(mapOf(red to recipe), LoomType.JACQUARD).single()
            val output = ItemStack(Material.PAPER)
            val full = arrayOf<ItemStack?>(ItemStack(Material.STRING, 64), ItemStack(Material.STRING, 8),
                ItemStack(Material.RED_DYE, 6), ItemStack(Material.PAPER, 62))
            pattern.exchange(full, output, creative = true) shouldBe Exchange.Full
            full.map { it?.amount } shouldBe listOf(64, 8, 6, 62)
            (pattern.exchange(full, output) as Exchange.Ready).storage.filterNotNull().sumOf { it.amount } shouldBe 65
            full[3]!!.amount = 61
            val ready = pattern.exchange(full, output, creative = true) as Exchange.Ready
            ready.storage.map { it?.amount } shouldBe listOf(64, 8, 6, 64)
            full.map { it?.amount } shouldBe listOf(64, 8, 6, 61)
        }
    }

    test("bind only the advertised machine, result and ingredients, regardless of held item") {
        fun choices(unit: FurnitureRecipe) = LoomPattern.available(mapOf(red to unit), LoomType.HOME)
        choices(recipe.copy(machine = null)) shouldBe emptyList()
        choices(recipe.copy(costs = listOf(24))) shouldBe emptyList()
        choices(recipe.copy(costs = listOf(0, 2))) shouldBe emptyList()
        choices(recipe.copy(slots = listOf("STRING", "BLUE_DYE"))) shouldBe emptyList()
        choices(recipe.copy(slots = listOf("STRING", "AMETHYST_SHARD"))) shouldBe emptyList()
        val shard = recipe.copy(slots = listOf("STRING", "AMETHYST_SHARD"))
        val patterns = mapOf(red to recipe, "furnituresplus:amethystfabric" to shard, "other:fabric" to recipe)
        LoomPattern.available(patterns, LoomType.HOME).map { it.color } shouldBe listOf(DyeColor.RED, DyeColor.PURPLE)
        LoomPattern.available(patterns, LoomType.PRESS) shouldBe emptyList()
        MockBukkitTestRuntime.open().use {
            val color = ItemStack(Material.RED_DYE)
            val modeled = color.clone().apply { editMeta { it.setCustomModelData(12001) } }
            val tagged = color.clone().apply {
                editMeta { it.persistentDataContainer.set(NamespacedKey.minecraft("quest"), PersistentDataType.INTEGER, 1) }
            }
            val pattern = choices(recipe).single()
            val storage = arrayOf<ItemStack?>(ItemStack(Material.STRING, 24), color, modeled, tagged)
            pattern.requirements(storage).map { it.missing } shouldBe listOf(0, 1)
            pattern.exchange(storage, ItemStack(Material.STICK)) shouldBe Exchange.Missing
        }
    }

    test("unloading frees every cell, recovery keeps the facing and replacement retires the saved anchor") {
        MockBukkitTestRuntime.open().use { paper ->
            val plugin = paper.createSimplePlugin("LoomTest")
            paper.createSimplePlugin("ItemsAdder")
            val world = paper.addSimpleWorld("weaving-reload")
            val base = world.getBlockAt(8, 100, 8)
            for (z in -1..1) base.getRelative(0, -1, z).type = Material.STONE
            val chunk = base.chunk
            val key = NamespacedKey(plugin, "home_looms")
            val model = mockk<LoomDisplay>(relaxUnitFun = true)
            val custom = mockk<CustomBlock>()
            every { custom.namespacedID } returns LoomType.HOME.id
            val clock = TestTaskScheduler()
            mockkStatic(CustomBlock::class, dev.lone.itemsadder.api.ItemsAdder::class)
            try {
                every { dev.lone.itemsadder.api.ItemsAdder.areItemsLoaded() } returns true
                every { CustomBlock.isInRegistry(LoomType.HOME.id) } returns true
                every { CustomBlock.byAlreadyPlaced(base) } returns custom
                LifecycleTaskScope(clock).use { tasks ->
                    BudgetedTaskQueue(tasks).use { work ->
                        val sites = LoomSites(plugin, work, model) {}
                        sites.place(base, BlockFace.EAST, LoomType.HOME)
                        sites.refresh(base) shouldBe true
                        sites.occupied(base.getRelative(0, 1, -1)) shouldBe true
                        sites.unload(chunk)
                        sites.occupied(base.getRelative(0, 1, -1)) shouldBe false
                        chunk.persistentDataContainer.has(key) shouldBe true
                        sites.discover(chunk)
                        clock.tick()
                        verify(exactly = 2) { model.show(base, BlockFace.EAST, LoomType.HOME) }
                        every { CustomBlock.isInRegistry(LoomType.HOME.id) } returns false
                        sites.inspectOne()
                        chunk.persistentDataContainer.has(key) shouldBe true
                        every { CustomBlock.isInRegistry(LoomType.HOME.id) } returns true
                        sites.inspectOne()
                        verify(exactly = 3) { model.show(base, BlockFace.EAST, LoomType.HOME) }
                        every { CustomBlock.byAlreadyPlaced(base) } returns null
                        sites.inspectOne()
                        (base in sites) shouldBe false
                        chunk.persistentDataContainer.has(key) shouldBe false
                        verify(exactly = 3) { model.remove(base) }
                    }
                }
            } finally {
                unmockkStatic(CustomBlock::class, dev.lone.itemsadder.api.ItemsAdder::class)
            }
        }
    }

    test("a six-block footprint rotates at a chunk edge and the anchor round trips below sea level") {
        MockBukkitTestRuntime.open().use { paper ->
            val world = paper.addSimpleWorld("weaving")
            val base = world.getBlockAt(-16, world.minHeight + 5, 15)
            for ((i, face) in listOf(BlockFace.NORTH, BlockFace.EAST, BlockFace.SOUTH, BlockFace.WEST).withIndex()) {
                val encoded = LoomSites.encode(base, face)
                (encoded and 3) shouldBe i
                LoomSites.blockAt(base.chunk, encoded)?.location shouldBe base.location
                val cells = LoomSites.footprint(base, face)
                cells.map { it.location }.toSet().size shouldBe 6
                cells.map { it.y }.toSet() shouldBe setOf(base.y, base.y + 1)
                cells.all { (it.x - base.x) * face.modX + (it.z - base.z) * face.modZ == 0 } shouldBe true
            }
        }
    }
})
