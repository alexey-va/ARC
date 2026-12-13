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
import org.bukkit.block.Block
import org.bukkit.block.BlockFace
import org.bukkit.block.data.type.Light
import org.bukkit.persistence.PersistentDataType
import org.bukkit.plugin.ServicePriority
import org.mockbukkit.mockbukkit.world.WorldMock
import ru.arc.core.BudgetedTaskQueue
import ru.arc.core.LifecycleTaskScope
import ru.arc.core.TestTaskScheduler
import ru.arc.paper.api.ArcBlockProtectionService
import ru.arc.paper.testing.MockBukkitTestRuntime

class LoomSitesTest : FunSpec({
    test("all seven footprints rotate about the front centre and preserve the six previous signed record formats") {
        MockBukkitTestRuntime.open().use { paper ->
            val world = WorldMock(Material.STONE, -64, 320, -32).also(paper.server::addWorld)
            val types = listOf(LoomType.HOME, LoomType.TABLE, LoomType.BROAD, LoomType.JACQUARD, LoomType.CARPENTER, LoomType.PRESS, LoomType.ASSEMBLY)
            for (height in listOf(world.minHeight + 4, -1, 0, 101)) {
                val base = world.getBlockAt(-17, height, 31)
                for ((i, face) in listOf(BlockFace.NORTH, BlockFace.EAST, BlockFace.SOUTH, BlockFace.WEST).withIndex()) {
                    val legacy = (height shl 10) or (15 shl 6) or (15 shl 2) or i
                    for ((code, type) in types.withIndex()) {
                        val record = LoomSites.encode(base, face, type)
                        val extension = if (code < 4) 0 else (1 shl 29)
                        record shouldBe (legacy xor (code shl 30) xor extension)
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

    test("unknown codes stay inert beside a carpenter and a press restored with their own lights and facings") {
        MockBukkitTestRuntime.open().use { paper ->
            val plugin = paper.createSimplePlugin("Workshop")
            paper.createSimplePlugin("ItemsAdder")
            val world = WorldMock(Material.STONE, -64, 320, -32).also(paper.server::addWorld)
            val chunk = world.getChunkAt(0, 0)
            val bench = chunk.getBlock(5, -8, 8)
            val press = chunk.getBlock(10, -8, 8)
            val key = NamespacedKey(plugin, "home_looms")
            val data = chunk.persistentDataContainer
            val unknown = intArrayOf(
                LoomSites.encode(bench, BlockFace.WEST, LoomType.JACQUARD) xor (1 shl 29),
                LoomSites.encode(press, BlockFace.NORTH, LoomType.JACQUARD) xor (1 shl 29),
            )
            unknown.forEach { LoomSites.entryType(it) shouldBe null }
            data.set(key, PersistentDataType.INTEGER_ARRAY, unknown)
            val display = mockk<LoomDisplay>(relaxUnitFun = true)
            val clock = TestTaskScheduler()
            mockkStatic(CustomBlock::class, ItemsAdder::class)
            try {
                @Suppress("DEPRECATION")
                every { ItemsAdder.areItemsLoaded() } returns true
                for ((base, type) in listOf(bench to LoomType.CARPENTER, press to LoomType.PRESS)) {
                    val custom = mockk<CustomBlock>()
                    every { custom.namespacedID } returns type.id
                    every { CustomBlock.byAlreadyPlaced(base) } returns custom
                    every { CustomBlock.isInRegistry(type.id) } returns true
                    base.type = Material.BROWN_MUSHROOM_BLOCK
                    for (x in -1..1) for (z in -1..1) base.getRelative(x, -1, z).type = Material.STONE
                    for (face in listOf(BlockFace.UP, BlockFace.NORTH, BlockFace.WEST)) {
                        base.getRelative(face).blockData = (Material.LIGHT.createBlockData() as Light).also { it.level = 6 }
                    }
                }
                LifecycleTaskScope(clock).use { tasks ->
                    BudgetedTaskQueue(tasks).use { work ->
                        val sites = LoomSites(plugin, work, display) {}
                        sites.discover(chunk)
                        sites.occupied(bench) shouldBe false
                        sites.occupied(press) shouldBe false
                        sites.place(bench, BlockFace.SOUTH, LoomType.CARPENTER)
                        sites.place(press, BlockFace.EAST, LoomType.PRESS)
                        val expected = unknown + intArrayOf(
                            LoomSites.encode(bench, BlockFace.SOUTH, LoomType.CARPENTER),
                            LoomSites.encode(press, BlockFace.EAST, LoomType.PRESS),
                        )
                        sites.unload(chunk)
                        sites.discover(chunk)
                        clock.tick(2)
                        sites.type(bench) shouldBe LoomType.CARPENTER
                        sites.type(press) shouldBe LoomType.PRESS
                        sites.occupied(bench.getRelative(1, 1, -1)) shouldBe true
                        sites.occupied(bench.getRelative(1, 2, -1)) shouldBe false
                        sites.occupied(press.getRelative(-1, 2, 1)) shouldBe true
                        sites.occupied(press.getRelative(1, 2, 1)) shouldBe false
                        verify(exactly = 1) { display.show(bench, BlockFace.SOUTH, LoomType.CARPENTER) }
                        verify(exactly = 1) { display.show(press, BlockFace.EAST, LoomType.PRESS) }
                        data.get(key, PersistentDataType.INTEGER_ARRAY)?.toList() shouldBe expected.toList()
                        every { CustomBlock.byAlreadyPlaced(bench) } returns null
                        sites.refresh(bench) shouldBe false
                        data.get(key, PersistentDataType.INTEGER_ARRAY)?.toList() shouldBe (unknown + expected.last()).toList()
                    }
                }
            } finally {
                unmockkStatic(CustomBlock::class, ItemsAdder::class)
            }
        }
    }

    test("workshop machines check the protected top corner, every support and overlapping wings") {
        MockBukkitTestRuntime.open().use { paper ->
            val plugin = paper.createSimplePlugin("WorkshopProtection")
            val world = paper.addSimpleWorld("workshop-protection")
            val base = world.getChunkAt(0, 0).getBlock(8, 100, 8)
            val player = paper.addPlayer("Carpenter")
            player.teleport(base.location)
            val sites = LoomSites(plugin, mockk(), mockk()) {}
            var protected: Block? = null
            val claim = ArcBlockProtectionService { _, x, y, z -> protected?.let { it.x == x && it.y == y && it.z == z } == true }
            paper.server.servicesManager.register(ArcBlockProtectionService::class.java, claim, plugin, ServicePriority.Normal)
            for (x in -1..3) for (z in -1..0) base.getRelative(x, -1, z).type = Material.STONE
            val rear = base.getRelative(-1, -1, -1)
            for (type in listOf(LoomType.CARPENTER, LoomType.PRESS)) {
                fun issue() = sites.issue(player, base, BlockFace.SOUTH, type)
                val high = base.getRelative(1, type.height - 1, -1)
                protected = high
                issue() shouldBe "Здесь нельзя поставить станок"
                protected = null
                high.type = Material.STONE
                issue() shouldBe "Освободи площадку 3×2 высотой ${type.height} бл."
                high.type = Material.AIR
                rear.type = Material.AIR
                issue() shouldBe "Нужен сплошной пол 3×2 под станком"
                rear.type = Material.STONE
                issue() shouldBe null
            }
            val other = base.getRelative(2, 0, 0)
            fun pressIssue() = sites.issue(player, other, BlockFace.SOUTH, LoomType.PRESS)
            pressIssue() shouldBe null
            sites.place(base, BlockFace.SOUTH, LoomType.CARPENTER)
            pressIssue() shouldBe "Освободи площадку 3×2 высотой 3 бл."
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
