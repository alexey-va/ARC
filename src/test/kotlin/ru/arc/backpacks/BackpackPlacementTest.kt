package ru.arc.backpacks

import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldContain
import io.mockk.every
import io.mockk.mockk
import io.mockk.mockkObject
import io.mockk.verify
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer
import org.bukkit.Location
import org.bukkit.Material
import org.bukkit.NamespacedKey
import org.bukkit.World
import org.bukkit.block.Block
import org.bukkit.inventory.ItemStack
import org.bukkit.persistence.PersistentDataType
import ru.arc.core.Tasks
import ru.arc.core.TestTaskScheduler
import ru.arc.gui.ArcDialogPresentation
import ru.arc.gui.ArcMenus
import ru.arc.paper.menu.PaperDialogClickContext
import ru.arc.paper.menu.PaperDialogScreen
import ru.arc.paper.testing.MockBukkitTestRuntime
import java.util.UUID
import java.util.concurrent.CompletableFuture
import java.util.concurrent.Executor

class BackpackPlacementTest : FunSpec({
    test("a marked ground item survives checkout, content changes and redesign, then loses the mark only on pickup") {
        MockBukkitTestRuntime.open().use { paper ->
            val clock = TestTaskScheduler()
            Tasks.withScheduler(clock) {
                val plugin = paper.createSimplePlugin("BackpackPlacement")
                val owner = paper.addPlayer("Traveller")
                val admin = paper.addPlayer("Collector")
                admin.addAttachment(plugin, "arc.admin", true)
                val items = BackpackItems { ItemStack(Material.PAPER) }
                val kind = BackpackKind(BackpackDesign.BEAR, BackpackTier.ONE)
                val bare = checkNotNull(items.create(kind))
                val point = BackpackPlacement("survival", owner.world.uid, owner.world.name, -17, 64, 31, 65, -105.5f)
                val marked = bare.clone().also(point::mark)
                BackpackPlacement.read(bare) shouldBe null
                val contents = arrayOfNulls<ItemStack>(9).apply { this[5] = ItemStack(Material.DIAMOND, 3) }
                val edited = items.withContents(marked, contents)
                BackpackPlacement.read(edited) shouldBe point
                val redesigned = checkNotNull(items.remodel(edited, kind.copy(design = BackpackDesign.CAT)))
                BackpackPlacement.read(redesigned) shouldBe point
                val slots = BackpackSlotStore(plugin, null, "survival", Executor { it.run() }, { task ->
                    task()
                    CompletableFuture.completedFuture(Unit)
                }, savedReceipt = { _, _, _ -> {} }, onReady = {})
                slots.track(owner)
                slots.placedLocation(owner) shouldBe null
                slots.replace(owner, BackpackSlots(worn = bare, ground = redesigned))
                slots.placedLocation(owner) shouldBe point
                slots.placedLocation(admin) shouldBe null
                slots.quit(owner)
                slots.placedLocation(owner) shouldBe null
                slots.track(owner)
                slots.placedLocation(owner) shouldBe point
                BackpackPlacement.read(slots.get(owner)?.ground) shouldBe point
                BackpackPlacement.read(slots.get(owner)?.worn) shouldBe null
                repeat(36) { owner.inventory.setItem(it, ItemStack(Material.STONE)) }
                slots.collect(owner, ground = true) shouldBe false
                slots.placedLocation(owner) shouldBe point
                BackpackPlacement.read(slots.get(owner)?.ground) shouldBe point
                owner.inventory.setItem(7, null)
                slots.collect(owner, ground = true) shouldBe true
                slots.collect(owner, ground = true) shouldBe false
                val collected = checkNotNull(owner.inventory.getItem(7))
                slots.placedLocation(owner) shouldBe null
                BackpackPlacement.read(collected) shouldBe null
                val collectedKind = checkNotNull(items.kind(collected))
                collectedKind.design shouldBe BackpackDesign.CAT
                items.contents(collected, collectedKind).toList() shouldBe contents.toList()

                val carried = checkNotNull(owner.inventory.getItem(7))
                owner.inventory.setItem(7, null)
                point.mark(carried)
                slots.replace(owner, BackpackSlots(ground = carried))
                var delivered = false
                slots.collectAsAdmin(owner, admin, { true }) { delivered = it }
                clock.tick()
                delivered shouldBe true
                slots.get(owner)?.ground shouldBe null
                slots.placedLocation(owner) shouldBe null
                val received = checkNotNull(admin.inventory.getItem(0))
                BackpackPlacement.read(received) shouldBe null
                items.contents(received, collectedKind).toList() shouldBe contents.toList()
                clock.tick(7200)
                slots.close().join()
            }
        }
    }

    test("only the original backend and world may read a loaded support, including negative chunk coordinates") {
        MockBukkitTestRuntime.open().use {
            val id = UUID.randomUUID()
            val point = BackpackPlacement("survival", id, "farm", -17, 64, 31, 64, 45f)
            val world = mockk<World> {
                every { uid } returns id
                every { name } returns "farm"
                every { minHeight } returns -64
                every { maxHeight } returns 320
                every { isChunkLoaded(-2, 1) } returns false
            }
            val nearby = Location(world, -13.5, 64.0, 35.5)
            point.touchesChunk(-2, 1) shouldBe true
            point.touchesChunk(-1, 2) shouldBe true
            point.touchesChunk(-3, 1) shouldBe false
            point.touchesChunk(0, 2) shouldBe false
            point.distance("spawn", nearby) shouldBe null
            point.distance("survival", nearby) shouldBe 5
            point.loadedSupport("spawn", world) shouldBe null
            point.copy(worldId = UUID.randomUUID()).loadedSupport("survival", world) shouldBe null
            point.copy(worldName = "farm_2").loadedSupport("survival", world) shouldBe null
            point.copy(supportY = 319, y = 320).loadedSupport("survival", world) shouldBe null
            point.loadedSupport("survival", world) shouldBe null
            verify(exactly = 0) { world.getBlockAt(any<Int>(), any<Int>(), any<Int>()) }
            val support = mockk<Block>()
            every { support.world } returns world
            every { support.x } returns -17
            every { support.y } returns 64
            every { support.z } returns 31
            val slab = Location(world, -16.5, 64.5, 31.5)
            BackpackPlacement.capture("survival", support, slab, 45f) shouldBe point
            BackpackPlacement.capture("survival", support, slab.clone().add(0.0, .5, 0.0), 45f) shouldBe point.copy(y = 65)
            every { world.isChunkLoaded(-2, 1) } returns true
            every { world.getBlockAt(-17, 64, 31) } returns support
            point.loadedSupport("survival", world) shouldBe support
        }
    }

    test("unknown and corrupt marks leave the old recovery action available") {
        MockBukkitTestRuntime.open().use { paper ->
            val player = paper.addPlayer("LegacyPack")
            val runtime = mockk<BackpacksRuntime>(relaxed = true)
            val bag = ItemStack(Material.PAPER)
            val key = NamespacedKey("arc", "wearable_backpack_placement_v1")
            val point = BackpackPlacement("survival", player.world.uid, player.world.name, 12, 72, -4, 73, 45f)
            point.mark(bag)
            val valid = checkNotNull(bag.persistentDataContainer.get(key, PersistentDataType.STRING))
            for (bad in listOf("", "old", "$valid\nextra", valid.substringBeforeLast('\n') + "\nNaN", "x".repeat(321))) {
                bag.editPersistentDataContainer { it.set(key, PersistentDataType.STRING, bad) }
                BackpackPlacement.read(bag) shouldBe null
            }
            bag.editPersistentDataContainer { it.set(key, PersistentDataType.INTEGER, 1) }
            BackpackPlacement.read(bag) shouldBe null
            lateinit var screen: PaperDialogScreen
            val screens = BackpackScreens(runtime) { _, value, _, _ -> screen = value }
            screens.open(player, BackpackSlots(ground = bag))
            screen.buttons.single { it.id.value == "recover" }.onClick.handle(mockk<PaperDialogClickContext>())
            verify(exactly = 1) { runtime.take(player, ground = true) }
            BackpackPlacement.clearMark(bag)
            bag.persistentDataContainer.has(key) shouldBe false
        }
    }

    test("equipment shows the grave world alias, actual surface and local distance without remote settings") {
        MockBukkitTestRuntime.open().use { paper ->
            val player = paper.addPlayer("Explorer")
            val runtime = mockk<BackpacksRuntime>(relaxed = true)
            val bag = ItemStack(Material.PAPER)
            val point = BackpackPlacement("survival", player.world.uid, player.world.name, -120, 63, 81, 64, -90f)
            val alias = mapOf(player.world.name to "&aМир с биомами")
            val plain = PlainTextComponentSerializer.plainText()
            lateinit var screen: PaperDialogScreen
            val screens = BackpackScreens(runtime, serverName = "survival", worldNames = alias) { _, value, _, _ -> screen = value }
            fun body() = screen.body.joinToString("\n") { plain.serialize(it.text) }
            fun ids() = screen.buttons.map { it.id.value }
            var active = true
            var near = false
            every { runtime.groundPlaced(player) } answers { active }
            every { runtime.groundInReach(player) } answers { near }
            mockkObject(ArcMenus) {
                for (decorated in listOf(false, true)) {
                    every { ArcMenus.dialogDecoration } returns if (decorated) ArcDialogPresentation("arc:dialog_ui").decoration else null
                    active = true
                    near = false
                    point.mark(bag)
                    screens.open(player, BackpackSlots(ground = bag))
                    body() shouldContain "Мир с биомами"
                    body() shouldContain "survival"
                    body() shouldContain "-120, 64, 81"
                    body() shouldContain "${point.distance("survival", player.location)} м"
                    ids().contains("recover") shouldBe false
                    ids().contains("placed_settings") shouldBe false
                    near = true
                    screens.open(player, BackpackSlots(ground = bag))
                    ids().contains("placed_settings") shouldBe true
                    screens.placed(player, BackpackKind(BackpackDesign.CAT, BackpackTier.ONE), mockk(), true, point)
                    body() shouldContain "-120, 64, 81"
                    active = false
                    point.copy(server = "spawn").mark(bag)
                    screens.open(player, BackpackSlots(ground = bag))
                    body() shouldContain "spawn"
                    body() shouldContain "-120, 64, 81"
                    body().contains("${point.distance("survival", player.location)} м") shouldBe false
                    ids().contains("recover") shouldBe true
                    ids().contains("placed_settings") shouldBe false
                }
            }
        }
    }
})
