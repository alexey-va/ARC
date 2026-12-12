package ru.arc.weaving

import dev.lone.itemsadder.api.CustomBlock
import dev.lone.itemsadder.api.ItemsAdder
import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.shouldBe
import io.mockk.every
import io.mockk.mockk
import io.mockk.mockkStatic
import io.mockk.unmockkStatic
import io.mockk.verify
import org.bukkit.Material
import org.bukkit.NamespacedKey
import org.bukkit.block.BlockFace
import org.bukkit.persistence.PersistentDataType
import ru.arc.core.BudgetedTaskQueue
import ru.arc.core.LifecycleTaskScope
import ru.arc.core.TestTaskScheduler
import ru.arc.paper.testing.MockBukkitTestRuntime

class LoomSitesTest : FunSpec({
    test("all four footprints start at the front centre, rotate and preserve signed legacy HOME records") {
        MockBukkitTestRuntime.open().use { paper ->
            val world = paper.addSimpleWorld("loom-bounds")
            for (height in listOf(world.minHeight + 4, 101)) {
                val base = world.getBlockAt(-17, height, 31)
                for ((i, face) in listOf(BlockFace.NORTH, BlockFace.EAST, BlockFace.SOUTH, BlockFace.WEST).withIndex()) {
                    val legacy = (height shl 10) or (15 shl 6) or (15 shl 2) or i
                    for ((code, type) in listOf(LoomType.HOME, LoomType.TABLE, LoomType.BROAD, LoomType.JACQUARD).withIndex()) {
                        val record = LoomSites.encode(base, face, type)
                        record shouldBe (legacy xor (code shl 30))
                        LoomSites.entryType(record) shouldBe type
                        LoomSites.blockAt(base.chunk, record)?.location shouldBe base.location
                        val cells = LoomSites.footprint(base, face, type)
                        cells.toSet().size shouldBe type.width * type.depth * type.height
                        cells.map { it.y - height }.toSet() shouldBe (0 until type.height).toSet()
                        cells.map { (base.x - it.x) * face.modX + (base.z - it.z) * face.modZ }.toSet() shouldBe
                            (0 until type.depth).toSet()
                        cells.map { (it.x - base.x) * face.modZ - (it.z - base.z) * face.modX }.toSet() shouldBe
                            (-type.width / 2..type.width / 2).toSet()
                    }
                }
            }
        }
    }

    test("a large loom rejects an unloaded corner without loading it, then checks the floor, ceiling and border") {
        MockBukkitTestRuntime.open().use { paper ->
            val plugin = paper.createSimplePlugin("LoomPlacement")
            val world = paper.addSimpleWorld("loom-placement")
            val player = paper.addPlayer("Weaver")
            val base = world.getChunkAt(0, 0).getBlock(15, 100, 8)
            player.teleport(base.location)
            val sites = LoomSites(plugin, mockk(), mockk()) {}
            fun issue() = sites.issue(player, base, BlockFace.SOUTH, LoomType.JACQUARD)
            world.isChunkLoaded(1, 0) shouldBe false
            (issue() != null) shouldBe true
            world.isChunkLoaded(1, 0) shouldBe false
            world.getChunkAt(1, 0)
            for (x in -3..3) for (z in -2..0) base.getRelative(x, -1, z).type = Material.STONE
            issue() shouldBe null
            val rear = base.getRelative(3, -1, -2)
            rear.type = Material.AIR
            (issue() != null) shouldBe true
            rear.type = Material.STONE
            val high = base.getRelative(-3, 3, -2)
            high.type = Material.STONE
            (issue() != null) shouldBe true
            high.type = Material.AIR
            world.worldBorder.setCenter(15.5, 8.5)
            world.worldBorder.size = 2.0
            (issue() != null) shouldBe true
        }
    }

    test("partial unloading and missing supports stop work without releasing the wings or changing the machine") {
        MockBukkitTestRuntime.open().use { paper ->
            val plugin = paper.createSimplePlugin("LoomProtection")
            paper.createSimplePlugin("ItemsAdder")
            val world = paper.addSimpleWorld("loom-protection")
            val player = paper.addPlayer("Weaver")
            val base = world.getBlockAt(15, 100, 8)
            player.teleport(base.location)
            val anchor = base.chunk
            val wing = world.getChunkAt(1, 0)
            val rear = base.getRelative(3, 3, -2)
            val type = LoomType.JACQUARD
            for (x in -3..3) for (z in -2..0) base.getRelative(x, -1, z).type = Material.STONE
            val display = mockk<LoomDisplay>(relaxUnitFun = true)
            val custom = mockk<CustomBlock>()
            every { custom.namespacedID } returns type.id
            val clock = TestTaskScheduler()
            var stops = 0
            mockkStatic(CustomBlock::class, ItemsAdder::class)
            try {
                every { ItemsAdder.areItemsLoaded() } returns true
                every { CustomBlock.byAlreadyPlaced(base) } returns custom
                every { CustomBlock.isInRegistry(type.id) } returns true
                LifecycleTaskScope(clock).use { tasks ->
                    BudgetedTaskQueue(tasks).use { work ->
                        val sites = LoomSites(plugin, work, display) { stops++ }
                        sites.place(base, BlockFace.SOUTH, type)
                        sites.refresh(base) shouldBe true
                        sites.occupied(rear) shouldBe true
                        sites.occupied(base.getRelative(0, 0, 1)) shouldBe false
                        sites.unload(wing)
                        stops shouldBe 1
                        sites.occupied(rear) shouldBe true
                        sites.discover(wing)
                        clock.tick()
                        val support = base.getRelative(3, -1, -2)
                        support.type = Material.AIR
                        sites.usable(player, base) shouldBe false
                        stops shouldBe 2
                        sites.occupied(rear) shouldBe true
                        support.type = Material.STONE
                        sites.refresh(base) shouldBe true
                        sites.unload(anchor)
                        stops shouldBe 3
                        sites.occupied(rear) shouldBe true
                        val overlap = base.getRelative(5, 0, 0)
                        for (x in -2..2) for (z in -1..0) overlap.getRelative(x, -1, z).type = Material.STONE
                        (sites.issue(player, overlap, BlockFace.SOUTH, LoomType.BROAD) != null) shouldBe true
                        sites.unloadWorld(world)
                        sites.occupied(rear) shouldBe false
                        sites.issue(player, overlap, BlockFace.SOUTH, LoomType.BROAD) shouldBe null
                        every { ItemsAdder.areItemsLoaded() } returns false
                        every { CustomBlock.byAlreadyPlaced(base) } returns null
                        sites.discover(anchor)
                        // No race between ChunkLoadEvent and the first queued display step.
                        sites.occupied(rear) shouldBe true
                        clock.tick()
                        sites.type(base) shouldBe type
                        every { ItemsAdder.areItemsLoaded() } returns true
                        every { CustomBlock.byAlreadyPlaced(base) } throws IllegalStateException("registry is reloading")
                        sites.refresh(base) shouldBe false
                        sites.type(base) shouldBe type
                        every { CustomBlock.byAlreadyPlaced(base) } returns custom
                        sites.refresh(base) shouldBe true
                        verify(exactly = 4) { display.show(base, BlockFace.SOUTH, type) }
                        every { custom.namespacedID } returns LoomType.TABLE.id
                        sites.refresh(base) shouldBe false
                        stops shouldBe 4
                        sites.type(base) shouldBe null
                        sites.occupied(rear) shouldBe false
                        anchor.persistentDataContainer.has(NamespacedKey(plugin, "home_looms"), PersistentDataType.INTEGER_ARRAY) shouldBe false
                    }
                }
            } finally {
                unmockkStatic(CustomBlock::class, ItemsAdder::class)
            }
        }
    }
})
