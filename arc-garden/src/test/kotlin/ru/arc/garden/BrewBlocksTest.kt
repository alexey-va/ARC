package ru.arc.garden

import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.shouldBe
import io.mockk.every
import io.mockk.mockk
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer
import org.bukkit.Chunk
import org.bukkit.GameMode
import org.bukkit.Location
import org.bukkit.Material
import org.bukkit.NamespacedKey
import org.bukkit.block.Barrel
import org.bukkit.block.Block
import org.bukkit.block.BlockFace
import org.bukkit.block.data.Directional
import org.bukkit.entity.Item
import org.bukkit.entity.Player
import org.bukkit.event.Event
import org.bukkit.event.block.Action
import org.bukkit.event.block.BlockBreakEvent
import org.bukkit.event.block.BlockDropItemEvent
import org.bukkit.event.block.BlockPistonExtendEvent
import org.bukkit.event.block.BlockPlaceEvent
import org.bukkit.event.entity.EntityExplodeEvent
import org.bukkit.event.inventory.InventoryMoveItemEvent
import org.bukkit.event.inventory.InventoryOpenEvent
import org.bukkit.event.player.PlayerInteractEvent
import org.bukkit.event.world.ChunkLoadEvent
import org.bukkit.event.world.ChunkUnloadEvent
import org.bukkit.inventory.EquipmentSlot
import org.bukkit.inventory.ItemStack
import org.bukkit.inventory.InventoryView
import org.bukkit.persistence.PersistentDataType
import org.bukkit.plugin.ServicePriority
import org.mockbukkit.mockbukkit.world.WorldMock
import ru.arc.core.BudgetedTaskQueue
import ru.arc.core.LifecycleTaskScope
import ru.arc.core.TestTaskScheduler
import ru.arc.paper.api.ArcBlockProtectionService
import ru.arc.paper.testing.MockBukkitTestRuntime
import ru.arc.paper.testing.failOnUnsupportedMockBukkitOperation
import java.util.UUID

class BrewBlocksTest : FunSpec({
    test("each module has a unique native model, consistent horizontal facing and its own PDC marker") {
        withCellar {
            val models = BrewStation.entries.mapIndexed { index, station ->
                val stack = BrewBlocks.item(station)
                owner.teleport(owner.location.apply { yaw = index * 90f; pitch = if (index % 2 == 0) 90f else -90f })
                stack.type shouldBe Material.BARREL
                stack.isSimilar(BrewBlocks.demoItem(station)) shouldBe false
                val meta = stack.itemMeta
                PlainTextComponentSerializer.plainText().serialize(checkNotNull(meta.itemName())) shouldBe station.title
                checkNotNull(meta.lore()).isNotEmpty() shouldBe true
                val cell = root.getRelative(BlockFace.EAST, index % 4).getRelative(BlockFace.SOUTH, index / 4)
                place(stack, cell).isCancelled shouldBe false
                (cell.blockData as Directional).facing shouldBe
                    listOf(BlockFace.NORTH, BlockFace.EAST, BlockFace.SOUTH, BlockFace.WEST)[index % 4]
                BrewBlocks.station(cell) shouldBe station
                BrewBlocks.demo(cell) shouldBe false
                meta.itemModel
            }
            models.toSet().size shouldBe BrewStation.entries.size
            added.map { it.second } shouldBe BrewStation.entries.toList()
            val ordinary = root.getRelative(BlockFace.NORTH)
            place(ItemStack(Material.BARREL), ordinary).isCancelled shouldBe false
            BrewBlocks.station(ordinary) shouldBe null
            click(ordinary).useInteractedBlock() shouldBe Event.Result.ALLOW
            added.size shouldBe BrewStation.entries.size
        }
    }

    test("build veto, missing support, occupied headroom, upper-cell claims, unsupported worlds and modes reject placement") {
        withCellar {
            val item = BrewBlocks.item(BrewStation.VAT)
            place(item, canBuild = false).isCancelled shouldBe true
            below.type = Material.AIR
            place(item).isCancelled shouldBe true
            below.type = Material.STONE
            above.type = Material.GLASS
            place(item).isCancelled shouldBe true
            above.type = Material.AIR
            denied += GardenPos(above.location)
            place(item).isCancelled shouldBe true
            denied.clear()
            denied += GardenPos(below.location)
            place(item).isCancelled shouldBe true
            denied.clear()
            val ceiling = world.getBlockAt(root.x, world.maxHeight - 1, root.z)
            owner.teleport(ceiling.location)
            place(item, ceiling).isCancelled shouldBe true
            BrewBlocks.station(ceiling) shouldBe null
            owner.teleport(Location(world, 4.5, 65.0, 6.5))
            for (mode in listOf(GameMode.SPECTATOR, GameMode.ADVENTURE)) {
                owner.gameMode = mode
                place(item).isCancelled shouldBe true
            }
            owner.gameMode = GameMode.SURVIVAL
            val spawn = paper.addSimpleWorld("spawn")
            val other = spawn.getBlockAt(4, 65, 4)
            other.getRelative(BlockFace.DOWN).type = Material.STONE
            owner.teleport(other.location)
            place(item, other).isCancelled shouldBe true
            added.size shouldBe 0
            BrewBlocks.station(root) shouldBe null
            BrewBlocks.station(other) shouldBe null
        }
    }

    test("all six stock faces route only the main hand, sneaking permits native neighbour placement and the upper cell stays free") {
        withCellar {
            place().isCancelled shouldBe false
            for (face in listOf(BlockFace.UP, BlockFace.DOWN, BlockFace.EAST, BlockFace.WEST, BlockFace.NORTH, BlockFace.SOUTH)) {
                click(face = face).useInteractedBlock() shouldBe Event.Result.DENY
            }
            clicks shouldBe List(6) { owner to root }
            click(hand = EquipmentSlot.OFF_HAND).useInteractedBlock() shouldBe Event.Result.DENY
            denied += GardenPos(above.location)
            click().useInteractedBlock() shouldBe Event.Result.DENY
            clicks.size shouldBe 6
            denied.clear()
            owner.isSneaking = true
            click(held = ItemStack(Material.STONE)).useInteractedBlock() shouldBe Event.Result.ALLOW
            place(ItemStack(Material.STONE), above, Material.STONE).isCancelled shouldBe true
            place(ItemStack(Material.STONE), root.getRelative(BlockFace.NORTH), Material.STONE).isCancelled shouldBe false
            clicks.size shouldBe 6
        }
    }

    test("the player inventory view and hopper transfers into and out of a marked barrel are sealed") {
        withCellar {
            place()
            // MockBukkit's generic inventory location is the world spawn rather than the holder's cell.
            val inventory = object : org.mockbukkit.mockbukkit.inventory.BarrelInventoryMock(root.state as Barrel) {
                override fun getLocation() = root.location
            }
            val other = owner.inventory
            val sample = ItemStack(Material.WHEAT)
            val cold = BrewBlocks({ _, _ -> }, {}, { false }, { _, _ -> })
            val initial = InventoryMoveItemEvent(other, sample, inventory, true)
            cold.move(initial)
            initial.isCancelled shouldBe true
            paper.callEvent(InventoryMoveItemEvent(other, sample, inventory, true)).isCancelled shouldBe true
            paper.callEvent(InventoryMoveItemEvent(inventory, sample, other, true)).isCancelled shouldBe true
            val view = mockk<InventoryView>()
            every { view.topInventory } returns inventory
            every { view.player } returns owner
            paper.callEvent(InventoryOpenEvent(view)).isCancelled shouldBe true
            inventory.isEmpty shouldBe true
            val plain = root.getRelative(BlockFace.EAST).apply { type = Material.BARREL }
            val normal = (plain.state as Barrel).inventory
            paper.callEvent(InventoryMoveItemEvent(other, sample, normal, true)).isCancelled shouldBe false
        }
    }

    test("only the owner's idle empty paid station becomes one matching item after an actual break") {
        withCellar {
            place().isCancelled shouldBe false
            breakEvent(guest).isCancelled shouldBe true
            breakEvent(owner, drops = false).isCancelled shouldBe true
            owner.gameMode = GameMode.CREATIVE
            breakEvent(owner).isCancelled shouldBe true
            owner.gameMode = GameMode.SURVIVAL
            busy = true
            breakEvent(owner).isCancelled shouldBe true
            busy = false
            val state = root.state as Barrel
            state.persistentDataContainer.set(batch, PersistentDataType.STRING, "unknown or damaged batch")
            state.update(false, false)
            breakEvent(owner).isCancelled shouldBe true
            state.persistentDataContainer.remove(batch)
            val meal = NamespacedKey("arcgarden", "meal")
            state.persistentDataContainer.set(meal, PersistentDataType.STRING, "reserved food")
            state.update(false, false)
            breakEvent(owner).isCancelled shouldBe true
            state.persistentDataContainer.remove(meal)
            state.update(false, false)
            denied += GardenPos(above.location)
            breakEvent(owner).isCancelled shouldBe true
            denied.clear()
            breakEvent(owner, below).isCancelled shouldBe true
            removed.size shouldBe 0
            breakEvent(owner).isCancelled shouldBe false
            removed shouldBe listOf(root)
            val snapshot = root.state
            root.type = Material.AIR
            val drops = mutableListOf(vanillaDrop(), vanillaDrop())
            val event = BlockDropItemEvent(root, snapshot, owner, drops)
            paper.callEvent(event)
            paper.callEvent(event)
            drops.size shouldBe 1
            drops.single().itemStack.isSimilar(BrewBlocks.item(BrewStation.KETTLE)) shouldBe true
            drops.single().itemStack.amount shouldBe 1
            drops.single().owner shouldBe owner.uniqueId
            owner.inventory.contains(Material.BARREL) shouldBe false
        }
    }

    test("neither a marked trial nor a paid item placed in creative can become a paid survival drop") {
        withCellar {
            val demo = BrewBlocks.demoItem(BrewStation.CASK)
            place(demo).isCancelled shouldBe true
            for (stack in listOf(demo, BrewBlocks.item(BrewStation.STILL))) {
                owner.gameMode = GameMode.CREATIVE
                place(stack).isCancelled shouldBe false
                BrewBlocks.demo(root) shouldBe true
                click().useInteractedBlock() shouldBe Event.Result.DENY
                clicks.size shouldBe 1
                clicks.clear()
                owner.gameMode = GameMode.SURVIVAL
                click().useInteractedBlock() shouldBe Event.Result.DENY
                clicks.size shouldBe 0
                val event = breakEvent(owner)
                event.isCancelled shouldBe false
                event.isDropItems shouldBe false
                val snapshot = root.state
                root.type = Material.AIR
                val drops = mutableListOf(vanillaDrop())
                paper.callEvent(BlockDropItemEvent(root, snapshot, owner, drops))
                drops.size shouldBe 0
            }
        }
    }

    test("blast filtering preserves the stand and support while a piston cannot push into the upper cell") {
        withCellar {
            place()
            val side = above.getRelative(BlockFace.WEST)
            side.type = Material.STONE
            val piston = side.getRelative(BlockFace.WEST).apply { type = Material.PISTON }
            paper.callEvent(BlockPistonExtendEvent(piston, listOf(side), BlockFace.EAST)).isCancelled shouldBe true
            val destroyed = mutableListOf(root, below, side)
            val explosion = mockk<EntityExplodeEvent>()
            every { explosion.blockList() } returns destroyed
            every { explosion.location } returns root.location
            listener.explosion(explosion)
            destroyed shouldBe listOf(side)
            BrewBlocks.station(root) shouldBe BrewStation.KETTLE
        }
    }

    test("after an empty startup scan ordinary hopper events never need to inspect either inventory") {
        withCellar {
            LifecycleTaskScope(TestTaskScheduler()).use { tasks ->
                BudgetedTaskQueue(tasks).use { queue ->
                    listener.open(world, queue)
                    // This strict event has no answers, so even reading a holder or source would fail.
                    listener.move(mockk<InventoryMoveItemEvent>())
                }
            }
        }
    }

    test("the budgeted startup scan and repeated chunk events restore each loaded module exactly once") {
        withCellar {
            place()
            val discovered = mutableListOf<Block>()
            val gone = mutableListOf<Block>()
            val fresh = BrewBlocks({ block, _ -> discovered += block }, { gone += it }, { false }, { _, _ -> })
            val chunk = mockk<Chunk>()
            every { chunk.world } returns world
            every { chunk.isLoaded } returns true
            every { chunk.chunkKey } returns root.chunk.chunkKey
            // The pinned MockBukkit leaves both getTileEntities overloads unimplemented.
            every { chunk.getTileEntities(any(), false) } returns listOf(root.state)
            scans += chunk
            val scheduler = TestTaskScheduler()
            LifecycleTaskScope(scheduler).use { tasks ->
                BudgetedTaskQueue(tasks).use { work ->
                    fresh.open(world, work)
                    discovered.size shouldBe 0
                    scheduler.tick()
                    discovered shouldBe listOf(root)
                    fresh.loaded(ChunkLoadEvent(chunk, false))
                    discovered.size shouldBe 1
                    fresh.unload(ChunkUnloadEvent(chunk, true))
                    gone shouldBe listOf(root)
                    fresh.loaded(ChunkLoadEvent(chunk, false))
                    discovered shouldBe listOf(root, root)
                }
            }
        }
    }
})

private fun withCellar(run: CellarFixture.() -> Unit) = failOnUnsupportedMockBukkitOperation {
    MockBukkitTestRuntime.open().use { paper -> CellarFixture(paper).run() }
}

private class CellarFixture(val paper: MockBukkitTestRuntime) {
    val owner = paper.addPlayer("Brewer")
    val guest = paper.addPlayer("Neighbour")
    val scans = mutableListOf<Chunk>()
    val world = object : WorldMock() {
        override fun getLoadedChunks(): Array<Chunk> = scans.toTypedArray()
    }.apply {
        name = "vanilla"
        paper.server.addWorld(this)
    }
    val root = world.getBlockAt(4, 65, 4)
    val below = root.getRelative(BlockFace.DOWN)
    val above = root.getRelative(BlockFace.UP)
    val batch = NamespacedKey("arcgarden", "brew_batch")
    val denied = mutableSetOf<GardenPos>()
    val added = mutableListOf<Pair<Block, BrewStation>>()
    val removed = mutableListOf<Block>()
    val clicks = mutableListOf<Pair<Player, Block>>()
    var busy = false
    val listener = BrewBlocks({ block, station -> added += block to station }, { removed += it }, { busy },
        { player, block -> clicks += player to block })

    init {
        val plugin = paper.createSimplePlugin("GardenTest")
        GardenAccess.install(plugin)
        val protection = ArcBlockProtectionService { id, x, y, z -> id == world.uid && GardenPos(x, y, z) in denied }
        paper.server.servicesManager.register(ArcBlockProtectionService::class.java, protection, plugin, ServicePriority.Normal)
        world.loadChunk(0, 0)
        for (player in listOf(owner, guest)) {
            player.gameMode = GameMode.SURVIVAL
            player.teleport(Location(world, 4.5, 65.0, 6.5))
        }
        for (x in 3..8) for (z in 3..5) world.getBlockAt(x, 64, z).type = Material.STONE
        paper.server.pluginManager.registerEvents(listener, plugin)
    }

    fun place(
        stack: ItemStack = BrewBlocks.item(BrewStation.KETTLE),
        at: Block = root, material: Material = Material.BARREL, canBuild: Boolean = true,
    ): BlockPlaceEvent {
        val before = at.state
        at.type = material
        return paper.callEvent(BlockPlaceEvent(
            at, before, at.getRelative(BlockFace.DOWN), stack, owner, canBuild, EquipmentSlot.HAND,
        ))
    }

    fun click(
        block: Block = root, face: BlockFace = BlockFace.UP,
        hand: EquipmentSlot = EquipmentSlot.HAND, held: ItemStack? = null,
    ) = paper.callEvent(PlayerInteractEvent(owner, Action.RIGHT_CLICK_BLOCK, held, block, face, hand))

    fun breakEvent(player: Player, block: Block = root, drops: Boolean = true) =
        paper.callEvent(BlockBreakEvent(block, player).also { it.isDropItems = drops })

    fun vanillaDrop(): Item {
        val entity = mockk<Item>()
        var stack = ItemStack(Material.BARREL)
        var id: UUID? = null
        every { entity.itemStack } answers { stack }
        every { entity.itemStack = any() } answers { stack = firstArg() }
        every { entity.owner } answers { id }
        every { entity.owner = any() } answers { id = firstArg() }
        return entity
    }
}
