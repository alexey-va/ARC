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
import ru.arc.weaving.Weaving.Stroke
import kotlin.math.ceil
import kotlin.math.roundToInt

class WeavingTest : FunSpec({
    test("five alternating passes finish once, including at a signed server tick wrap") {
        val start = Int.MAX_VALUE - 40
        val game = Weaving(start)
        val travel = game.type.travel
        game.shuttle(start) shouldBe 0.0
        game.shuttle(start + travel) shouldBe 1.0
        game.shuttle(start + travel * 2) shouldBe 0.0
        repeat(5) { pass ->
            val distance = if (pass % 2 == 0) game.target else 1 - game.target
            val tick = start + pass * travel + (travel * distance).roundToInt()
            game.click(tick, 0) shouldBe if (pass == 4) Stroke.FINISHED else Stroke.HIT
            game.click(tick, 0) shouldBe Stroke.IGNORED
            game.progress shouldBe pass + 1
        }
        game.click(start + 180, 0) shouldBe Stroke.IGNORED
        game.progress shouldBe 5
    }

    test("a late displayed hit counts, a miss removes one pass and holding use cannot keep the loom busy") {
        val game = Weaving(0)
        val late = ceil((game.target + game.type.radius) * game.type.travel).toInt() + 3
        game.click(late, 200) shouldBe Stroke.HIT
        game.click(game.type.travel * 2, 0) shouldBe Stroke.MISSED
        game.progress shouldBe 0
        val held = Weaving(0)
        for (tick in 4 until 600 step 4) held.click(tick, 200) shouldBe Stroke.IGNORED
        held.expired(599) shouldBe false
        held.expired(600) shouldBe true
        held.click(620, 0) shouldBe Stroke.IGNORED
    }

    val red = "furnituresplus:redfabric"
    val recipe = FurnitureRecipe(listOf("STRING", "RED_DYE"), 1, null, LOOM_ID, listOf(24, 2))

    test("use the current recipe quantities, free the smallest stack first and preserve exact output metadata") {
        MockBukkitTestRuntime.open().use {
            val color = ItemStack(Material.RED_DYE, 3)
            val pattern = checkNotNull(LoomPattern.select(mapOf(red to recipe.copy(costs = listOf(17, 2))), color))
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
            val pattern = checkNotNull(LoomPattern.select(mapOf(red to recipe), color))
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
            LoomPattern.select(mapOf(red to recipe), color) shouldBe null
            storage[0] = ItemStack(Material.STRING, 24)
            pattern.exchange(storage, output) shouldBe Exchange.Missing
            storage.map { it?.amount } shouldBe listOf(24, 3, 63)
        }
    }

    test("select a single machine recipe by plain catalyst and reject ambiguous or incomplete input") {
        MockBukkitTestRuntime.open().use {
            val color = ItemStack(Material.RED_DYE)
            LoomPattern.select(mapOf(red to recipe.copy(machine = null)), color) shouldBe null
            LoomPattern.select(mapOf(red to recipe.copy(costs = listOf(24))), color) shouldBe null
            LoomPattern.select(mapOf(red to recipe.copy(costs = listOf(0, 2))), color) shouldBe null
            LoomPattern.select(mapOf(red to recipe, "other:fabric" to recipe), color) shouldBe null
            val shard = recipe.copy(slots = listOf("STRING", "AMETHYST_SHARD"))
            val patterns = mapOf(red to recipe, "furnituresplus:amethystfabric" to shard)
            LoomPattern.select(patterns, color)?.color shouldBe DyeColor.RED
            LoomPattern.select(patterns, ItemStack(Material.AMETHYST_SHARD))?.color shouldBe DyeColor.PURPLE
            val modeled = color.clone().apply { editMeta { it.setCustomModelData(12001) } }
            LoomPattern.select(patterns, modeled) shouldBe null
            val tagged = color.clone().apply {
                editMeta { it.persistentDataContainer.set(NamespacedKey.minecraft("quest"), PersistentDataType.INTEGER, 1) }
            }
            LoomPattern.select(patterns, tagged) shouldBe null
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
