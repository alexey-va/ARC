package ru.arc.weaving

import com.google.gson.Gson
import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.shouldBe
import io.mockk.every
import io.mockk.mockk
import io.mockk.spyk
import org.bukkit.GameMode
import org.bukkit.Material
import org.bukkit.block.Barrel
import org.bukkit.block.BlockFace
import org.bukkit.entity.Item
import org.bukkit.entity.Player
import org.bukkit.event.block.BlockBreakEvent
import org.bukkit.event.block.BlockDropItemEvent
import org.bukkit.event.block.BlockPlaceEvent
import org.bukkit.inventory.EquipmentSlot
import org.bukkit.inventory.ItemStack
import org.bukkit.persistence.PersistentDataType
import ru.arc.core.Tasks
import ru.arc.core.TestTaskScheduler
import ru.arc.paper.testing.MockBukkitTestRuntime
import java.io.File
import java.util.UUID
import kotlin.math.abs

class WatchmanTest : FunSpec({
    val guards = listOf(Cabinet.SPEAR_GUARD, Cabinet.FOREST_ARCHER, Cabinet.NIGHT_WATCH,
        Cabinet.COPPER_WARDEN, Cabinet.DESERT_GUARD)

    test("only the owner can set the gaze, and a moved kit remembers the direction but no private data") {
        MockBukkitTestRuntime.open().use { paper ->
            val owner = paper.addPlayer("Watchmaker")
            val visitor = paper.addPlayer("Visitor")
            val base = paper.addSimpleWorld("guardhouse").getBlockAt(0, 64, 0)
            base.type = Material.BARREL
            val data = (base.state as Barrel).persistentDataContainer
            val c = mockk<ExhibitContext>(relaxUnitFun = true)
            var now = 0L
            every { c.base } returns base
            every { c.owner } returns owner.uniqueId
            every { c.now } answers { now }
            val key = exhibitKey("gaze")
            val string = PersistentDataType.STRING
            every { c.read("gaze") } answers { data.get(key, string) }
            every { c.write("gaze", any()) } answers {
                val value = secondArg<String?>()
                if (value == null) data.remove(key) else data.set(key, string, value)
            }
            data.set(exhibitKey("private"), string, "private")
            for (guard in guards) {
                val model = checkNotNull(guard.exhibit).create()
                fun yaw(piece: Exhibit) = ExhibitFrame().also(piece::draw).boxes.first { it.key.startsWith("head-") }.yaw
                now = 0L
                model.load(c)
                model.publicUse shouldBe false
                yaw(model) shouldBe .58f
                model.click(c, ExhibitClick(visitor, false, .0, 1.6, .0))
                model.click(c, ExhibitClick(owner, true, .0, 1.6, .0))
                data.has(key) shouldBe false
                val click = ExhibitClick(owner, false, .0, 1.6, .0)
                for ((mode, angle) in listOf("FRONT" to 0f, "LEFT" to .58f, "RIGHT" to -.58f)) {
                    model.click(c, click)
                    repeat(10) { now += 4; model.tick(c) }
                    yaw(model) shouldBe angle
                    model.tick(c) shouldBe false
                    val kit = guard.item().apply { editMeta { ExhibitSettings.copy(guard, data, it.persistentDataContainer) } }
                    kit.persistentDataContainer.get(key, string) shouldBe mode
                    kit.persistentDataContainer.has(exhibitKey("private")) shouldBe false
                    data.remove(key)
                    ExhibitSettings.copy(guard, kit.clone().persistentDataContainer, data)
                    yaw(guard.exhibit.create().also { it.load(c) }) shouldBe angle
                }
                model.click(c, click)
                data.has(key) shouldBe false
                val sweep = (0L until 240L step 4).map { tick ->
                    now = tick
                    model.tick(c)
                    yaw(model)
                }
                check(sweep.containsAll(listOf(-.58f, 0f, .58f)))
                check(sweep.zipWithNext().all { (a, b) -> abs(b - a) <= .146f })
            }
        }
    }

    test("a solid ceiling blocks placement, then the owner can place, remove and recover the same guard") {
        MockBukkitTestRuntime.open().use { paper ->
            val owner = mockk<Player>(relaxUnitFun = true)
            val visitor = paper.addPlayer("Visitor")
            val world = paper.addSimpleWorld("gate")
            val base = spyk(world.getChunkAt(0, 0).getBlock(4, 70, 5))
            every { base.getRelative(0, 0, 0) } returns base
            val floor = base.getRelative(BlockFace.DOWN)
            floor.type = Material.STONE
            every { owner.uniqueId } returns UUID.randomUUID()
            every { owner.isOnline } returns true
            every { owner.isDead } returns false
            every { owner.world } returns world
            every { owner.eyeLocation } returns base.location.clone().add(.5, 1.6, 2.5)
            every { owner.facing } returns BlockFace.NORTH
            val design = Cabinet.NIGHT_WATCH
            val kit = design.item()
            val key = exhibitKey("gaze")
            kit.editMeta { it.persistentDataContainer.set(key, PersistentDataType.STRING, "RIGHT") }
            Tasks.withScheduler(TestTaskScheduler()) {
                for (mode in listOf(GameMode.SURVIVAL, GameMode.CREATIVE)) {
                    every { owner.gameMode } returns mode
                    every { owner.isSneaking } returns false
                    base.type = Material.AIR
                    val before = base.state
                    base.type = Material.BARREL
                    // Paper returns the same live tile throughout the placement transaction.
                    every { base.getState(false) } returns (base.state as Barrel)
                    CabinetStorage(paper.createSimplePlugin("Guard$mode")) { _, _ -> true }.use { storage ->
                        fun place() = BlockPlaceEvent(base, before, floor, kit, owner, true, EquipmentSlot.HAND)
                            .also(storage::place).isCancelled
                        val ceiling = base.getRelative(BlockFace.UP, 2)
                        ceiling.type = Material.STONE
                        place() shouldBe true
                        ceiling.type = Material.AIR
                        place() shouldBe false
                        val tile = checkNotNull(base.cabinetBarrel())
                        CabinetSite.read(tile) shouldBe CabinetSite(design, owner.uniqueId, owner.facing.oppositeFace)
                        tile.persistentDataContainer.get(key, PersistentDataType.STRING) shouldBe "RIGHT"
                        visitor.isSneaking = true
                        BlockBreakEvent(base, visitor).also(storage::protect).isCancelled shouldBe true
                        BlockBreakEvent(base, owner).also(storage::protect).isCancelled shouldBe true
                        every { owner.isSneaking } returns true
                        if (mode == GameMode.CREATIVE) {
                            // A saved setting is lost on creative removal, so a second break confirms it.
                            BlockBreakEvent(base, owner).also(storage::protect).isCancelled shouldBe true
                        }
                        BlockBreakEvent(base, owner).also(storage::protect).isCancelled shouldBe false
                        if (mode == GameMode.SURVIVAL) {
                            val drop = world.dropItem(base.location, ItemStack(Material.BARREL))
                            val items = mutableListOf<Item>(drop)
                            storage.drop(BlockDropItemEvent(base, tile, owner, items))
                            items.single().itemStack.isSimilar(kit) shouldBe true
                        }
                    }
                }
            }
        }
    }

    test("each creative assembly fits one kit without consuming supplies or overwriting a full inventory") {
        MockBukkitTestRuntime.open().use {
            for (guard in guards) {
                val plan = checkNotNull(AssemblyPattern.create(guard.id, guard.recipe) { ItemStack(Material.PAPER) })
                val kit = guard.item()
                val empty = arrayOfNulls<ItemStack>(1)
                plan.exchange(empty, kit) shouldBe LoomPattern.Exchange.Missing
                val ready = plan.exchange(empty, kit, creative = true) as LoomPattern.Exchange.Ready
                Cabinet.from(ready.storage.single()) shouldBe guard
                ready.storage.single()!!.amount shouldBe 1
                val full = arrayOf<ItemStack?>(ItemStack(Material.DIRT, 64))
                plan.exchange(full, kit, creative = true) shouldBe LoomPattern.Exchange.Full
                full.single()!!.amount shouldBe 64
            }
        }
    }

    for (guard in guards) test("$guard fits one floor cell as it turns, moving only its head") {
        guard.radius shouldBe 0
        guard.height shouldBe 3
        guard.openFrame shouldBe true
        guard.makesProducts shouldBe false
        val front = ExhibitFrame().also(checkNotNull(guard.prototype)::draw).boxes
        val views = listOf(-.58, 0.0, .58).map { angle ->
            val parts = ExhibitFrame().also { drawWatchman(it, guard, angle) }.boxes
            parts.map { it.key } shouldBe front.map { it.key }
            for ((p, base) in parts.zip(front)) {
                if (p.key.startsWith("head-")) {
                    p.yaw shouldBe angle.toFloat()
                    p.ticks shouldBe 4
                } else p shouldBe base
                for (v in p.corners(BlockFace.SOUTH)) {
                    check(abs(v.x) <= .5001f && abs(v.z) <= .5001f && v.y in -.0001f..3f) {
                        "$guard/${p.key} outside its cell at $v for $angle"
                    }
                }
            }
            parts
        }
        check(views.first() != views.last())
        System.getenv("ARC_EXHIBIT_PREVIEW")?.let {
            File(File(it).parentFile, "${guard.name}.json").writeText(Gson().toJson(views))
        }
    }
})
