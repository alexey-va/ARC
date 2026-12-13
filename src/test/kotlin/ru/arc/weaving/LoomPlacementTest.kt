package ru.arc.weaving

import dev.lone.itemsadder.api.CustomBlock
import dev.lone.itemsadder.api.Events.CustomBlockBreakEvent
import dev.lone.itemsadder.api.Events.CustomBlockInteractEvent
import dev.lone.itemsadder.api.Events.CustomBlockPlaceEvent
import dev.lone.itemsadder.api.Events.ItemsAdderLoadDataEvent
import dev.lone.itemsadder.api.ItemsAdder
import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.shouldBe
import io.mockk.every
import io.mockk.mockk
import io.mockk.mockkStatic
import io.mockk.unmockkStatic
import io.mockk.verify
import net.kyori.adventure.text.Component
import net.kyori.adventure.text.TextComponent
import org.bukkit.GameMode
import org.bukkit.Material
import org.bukkit.NamespacedKey
import org.bukkit.block.Block
import org.bukkit.block.BlockFace
import org.bukkit.block.data.type.Light
import org.bukkit.entity.Player
import org.bukkit.event.HandlerList
import org.bukkit.event.block.Action
import org.bukkit.event.block.BlockPlaceEvent
import org.bukkit.event.player.PlayerInteractEvent
import org.bukkit.inventory.EquipmentSlot
import org.bukkit.inventory.ItemStack
import org.bukkit.persistence.PersistentDataType
import org.bukkit.plugin.ServicePriority
import org.mockito.Mockito
import ru.arc.core.Tasks
import ru.arc.core.TestTaskScheduler
import ru.arc.paper.api.ArcBlockProtectionService
import ru.arc.paper.testing.MockBukkitTestRuntime

@Suppress("DEPRECATION")
class LoomPlacementTest : FunSpec({
    test("IA placement coexists with native checks and an unrecorded REAL anchor recovers on an allowed click") {
        MockBukkitTestRuntime.open().use { paper ->
            val plugin = paper.createSimplePlugin("LoomPlacement")
            paper.createSimplePlugin("ItemsAdder")
            val world = paper.addSimpleWorld("weaving")
            val chunk = world.getChunkAt(0, 0)
            val base = chunk.getBlock(8, 100, 8)
            val old = chunk.getBlock(8, 108, 8)
            val type = LoomType.JACQUARD
            for (block in listOf(base, old)) for (x in -3..3) for (z in -2..0) {
                block.getRelative(x, -1, z).type = Material.STONE
            }
            fun light(cell: Block, level: Int = 6, wet: Boolean = false) {
                cell.blockData = (Material.LIGHT.createBlockData() as Light).also {
                    it.level = level
                    it.isWaterlogged = wet
                }
            }
            val weaver = paper.addPlayer("Weaver")
            val inv = weaver.inventory
            inv.setItemInMainHand(ItemStack(Material.PAPER, 2))
            val player = mockk<Player>(relaxed = true)
            every { player.uniqueId } returns weaver.uniqueId
            every { player.inventory } returns inv
            every { player.persistentDataContainer } returns weaver.persistentDataContainer
            every { player.world } returns world
            every { player.eyeLocation } returns old.location.clone().add(.5, 1.6, 2.0)
            every { player.isOnline } returns true
            every { player.isDead } returns false
            every { player.gameMode } returns GameMode.SURVIVAL
            val messages = mutableListOf<Component>()
            every { player.sendActionBar(capture(messages)) } returns Unit
            every { player.facing } returns BlockFace.NORTH
            val key = NamespacedKey(plugin, "home_looms")
            fun anchors() = chunk.persistentDataContainer.get(key, PersistentDataType.INTEGER_ARRAY)?.size ?: 0
            fun place(block: Block) = paper.callEvent(
                BlockPlaceEvent(block, block.state, block.getRelative(BlockFace.DOWN), ItemStack(Material.STONE),
                    player, true, EquipmentSlot.HAND),
            ).isCancelled
            fun click(cancel: Boolean = false) = paper.callEvent(
                PlayerInteractEvent(player, Action.RIGHT_CLICK_BLOCK, inv.itemInMainHand, old, BlockFace.SOUTH, EquipmentSlot.HAND)
                    .also { if (cancel) it.isCancelled = true },
            ).isCancelled
            val api = arrayOf(CustomBlock::class, ItemsAdder::class, CustomBlockPlaceEvent::class,
                CustomBlockInteractEvent::class, CustomBlockBreakEvent::class, ItemsAdderLoadDataEvent::class)
            mockkStatic(*api)
            try {
                val places = HandlerList()
                every { CustomBlockPlaceEvent.getHandlerList() } returns places
                every { CustomBlockInteractEvent.getHandlerList() } returns HandlerList()
                every { CustomBlockBreakEvent.getHandlerList() } returns HandlerList()
                every { ItemsAdderLoadDataEvent.getHandlerList() } returns HandlerList()
                every { ItemsAdder.areItemsLoaded() } returns true
                val custom = mockk<CustomBlock>()
                every { custom.namespacedID } returns type.id
                every { CustomBlock.isInRegistry(type.id) } returns true
                every { CustomBlock.byAlreadyPlaced(base) } returns custom
                every { CustomBlock.byAlreadyPlaced(old) } returns null
                val event = mockk<CustomBlockPlaceEvent>(relaxed = true)
                every { event.handlers } returns places
                every { event.namespacedID } returns type.id
                every { event.isCanBuild } returns true
                every { event.isCancelled } returns false
                every { event.block } returns base
                every { event.player } returns player
                val clock = TestTaskScheduler()
                Tasks.withScheduler(clock) {
                    Mockito.mockConstruction(LoomDisplay::class.java).use { displays ->
                        HomeLoom(plugin, { error("Not an assembly station") }) { emptyMap() }.use { loom ->
                            loom.start()
                            val model = displays.constructed().single()
                            place(base) shouldBe false
                            paper.callEvent(event)
                            verify(exactly = 0) { event.isCancelled = true }
                            // ItemsAdder adds light after the placement event, before ARC's first refresh.
                            base.type = Material.BROWN_MUSHROOM_BLOCK
                            light(base.getRelative(BlockFace.UP))
                            light(base.getRelative(BlockFace.WEST))
                            light(base.getRelative(BlockFace.NORTH))
                            place(base) shouldBe false
                            place(base.getRelative(3, 3, -2)) shouldBe true
                            clock.tick(2)
                            Mockito.verify(model).show(base, BlockFace.SOUTH, type)
                            old.type = Material.RED_MUSHROOM_BLOCK
                            val above = old.getRelative(BlockFace.UP)
                            light(above)
                            click() shouldBe false
                            every { CustomBlock.byAlreadyPlaced(old) } returns custom
                            click(cancel = true) shouldBe true
                            anchors() shouldBe 1
                            fun rejectLight(cell: Block, level: Int = 6, wet: Boolean = false) {
                                val previous = cell.blockData
                                light(cell, level, wet)
                                click() shouldBe true
                                anchors() shouldBe 1
                                clock.tick(2)
                                cell.blockData = previous
                            }
                            rejectLight(above, level = 10)
                            rejectLight(above, wet = true)
                            rejectLight(old.getRelative(1, 0, -1))
                            val floor = old.getRelative(3, -1, -2)
                            floor.type = Material.AIR
                            click() shouldBe true
                            (messages.last() as TextComponent).content() shouldBe "Нужен сплошной пол 7×3 под станком"
                            anchors() shouldBe 1
                            clock.tick(2)
                            floor.type = Material.STONE
                            val high = old.getRelative(-3, 3, -2)
                            high.type = Material.STONE
                            click() shouldBe true
                            (messages.last() as TextComponent).content() shouldBe "Освободи площадку 7×3 высотой 4 бл."
                            anchors() shouldBe 1
                            clock.tick(2)
                            high.type = Material.AIR
                            val services = paper.server.servicesManager
                            var protected = true
                            val claim = ArcBlockProtectionService { _, x, y, z -> protected && x == 11 && y == 111 && z == 6 }
                            services.register(ArcBlockProtectionService::class.java, claim, plugin, ServicePriority.Normal)
                            click() shouldBe true
                            anchors() shouldBe 1
                            clock.tick(2)
                            protected = false
                            click() shouldBe true
                            anchors() shouldBe 2
                            Mockito.verify(model).show(old, BlockFace.SOUTH, type)
                            inv.itemInMainHand shouldBe ItemStack(Material.PAPER, 2)
                            old.type shouldBe Material.RED_MUSHROOM_BLOCK
                        }
                    }
                }
            } finally {
                unmockkStatic(*api)
            }
        }
    }
})
