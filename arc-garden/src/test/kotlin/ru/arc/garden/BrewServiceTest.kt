package ru.arc.garden

import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.shouldBe
import io.mockk.every
import io.mockk.mockk
import io.mockk.slot
import io.mockk.verify
import org.bukkit.FluidCollisionMode
import org.bukkit.GameMode
import org.bukkit.Location
import org.bukkit.Material
import org.bukkit.NamespacedKey
import org.bukkit.block.Block
import org.bukkit.block.BlockFace
import org.bukkit.block.TileState
import org.bukkit.block.data.Directional
import org.bukkit.entity.Player
import org.bukkit.inventory.ItemStack
import org.bukkit.persistence.PersistentDataType
import org.bukkit.util.RayTraceResult
import org.bukkit.util.Vector
import org.mockbukkit.mockbukkit.world.WorldMock
import ru.arc.paper.testing.MockBukkitTestRuntime
import ru.arc.paper.testing.failOnUnsupportedMockBukkitOperation

class BrewServiceTest : FunSpec({
    test("an inaccessible corner opens from its neighbour, rechecks identity and joins two open shelves") {
        onLine {
            val base = install(4, 4, BrewStation.COUNTER, BlockFace.SOUTH)
            val hidden = install(3, 4, BrewStation.PREP, BlockFace.EAST)
            install(3, 5, BrewStation.GRILL, BlockFace.EAST)
            val corners = slot<Map<String, () -> Unit>>()
            val edit = slot<(KitchenFittings) -> Unit>()
            every { book.fittings(eq(owner), any(), any(), capture(corners), any(), capture(edit)) } returns Unit
            fun open(): () -> Unit {
                paper.server.scheduler.performTicks(4L)
                checkNotNull(service.blocks.decorate)(owner, base)
                corners.captured.keys.toList() shouldBe listOf("Угол слева")
                return corners.captured.getValue("Угол слева")
            }
            val first = open()
            edit.captured(KitchenFittings(wall = KitchenWall.SPICES))
            wall = true
            first()
            verify(exactly = 0) { book.fittings(eq(owner), eq(BrewStation.PREP), any(), any(), any(), any()) }
            wall = false
            open().invoke()
            edit.captured(KitchenFittings(wall = KitchenWall.HERBS))
            val a = BrewModule(hidden, BrewStation.PREP, mutableMapOf())
            val b = BrewModule(base, BrewStation.COUNTER, mutableMapOf())
            a.fittings.wall shouldBe KitchenWall.HERBS
            a.wallReturnTo(b)?.board shouldBe true
            val old = open()
            service.blocks.removed(hidden)
            service.blocks.added(hidden, BrewStation.PREP)
            old()
            verify(exactly = 1) { book.fittings(eq(owner), eq(BrewStation.PREP), any(), any(), any(), any()) }
        }
    }

    test("a counter can change its sink and rack independently and restore both without a tap left running") {
        onLine {
            val block = install(4, 4, BrewStation.COUNTER)
            val basin = KitchenFittings(sink = true)
            val complete = basin.copy(wall = KitchenWall.DRYER)
            change(block)(basin)
            change(block)(complete)
            val restored = BrewModule(block, BrewStation.COUNTER, mutableMapOf())
            restored.fittings shouldBe complete
            restored.toggleTap(now) shouldBe true
            restored.toggleTap(now + 500L) shouldBe false
            restored.toggleTap(now + 750L) shouldBe true
            restored.toggleTap(now + 3_750L) shouldBe true
            service.blocks.removed(block)
            service.blocks.added(block, BrewStation.COUNTER)
            use(owner, block)
            verify(exactly = 0) { book.kitchen(owner, any(), any(), any()) }
            change(block)(complete.copy(sink = false))
            change(block)(KitchenFittings())
            use(owner, block)
            verify(exactly = 1) { book.kitchen(owner, null, emptyList(), false) }
            BrewModule(block, BrewStation.COUNTER, mutableMapOf()).fittings shouldBe KitchenFittings()
        }
    }

    test("a stale editor cannot replace a newer fitting, a ceiling, a purchased brew or a new installation") {
        onLine {
            val block = install(4, 4, BrewStation.KETTLE)
            val rack = KitchenFittings(wall = KitchenWall.CUPBOARD)
            val above = block.getRelative(0, 2, 0)
            fun read() = KitchenFittings.read((block.state as TileState).persistentDataContainer, BrewStation.KETTLE)
            val edit = change(block)
            above.type = Material.STONE
            edit(rack)
            read() shouldBe KitchenFittings()
            above.type shouldBe Material.STONE
            above.type = Material.AIR
            wall = true
            edit(rack)
            read() shouldBe KitchenFittings()
            wall = false
            edit(KitchenFittings(sink = true))
            read() shouldBe KitchenFittings()
            edit(rack)
            read() shouldBe rack
            edit(KitchenFittings(wall = KitchenWall.SPICES))
            read() shouldBe rack
            val old = change(block)
            service.blocks.removed(block)
            // Re-register the same tile after unload. Its persisted rack must remain unchanged.
            service.blocks.added(block, BrewStation.KETTLE)
            read() shouldBe rack
            old(KitchenFittings())
            read() shouldBe rack
            val activeEditor = change(block)
            owner.inventory.setItem(2, ItemStack(Material.COCOA_BEANS, 2))
            start(block, BrewRecipe.COFFEE)
            val paid = checkNotNull(tile(block))
            activeEditor(KitchenFittings())
            read() shouldBe rack
            tile(block) shouldBe paid
        }
    }

    test("only the installer can change a section and an open page expires on moving away or changing mode") {
        onLine {
            val block = install(4, 4, BrewStation.PREP)
            val option = KitchenFittings(wall = KitchenWall.HERBS)
            checkNotNull(service.blocks.decorate)(guest, block)
            verify(exactly = 0) { book.fittings(eq(guest), any(), any(), any(), any(), any()) }
            val edit = change(block)
            owner.gameMode = GameMode.CREATIVE
            edit(option)
            owner.gameMode = GameMode.SURVIVAL
            val previous = owner.location
            owner.teleport(Location(owner.world, 12.5, 65.0, 5.5))
            edit(option)
            owner.teleport(previous)
            val tile = block.state as TileState
            KitchenFittings.read(tile.persistentDataContainer, BrewStation.PREP) shouldBe KitchenFittings()
            tile.persistentDataContainer.set(NamespacedKey("arcgarden", "brew_owner"), PersistentDataType.STRING, guest.uniqueId.toString())
            tile.update(false, false) shouldBe true
            edit(option)
            BrewModule(block, BrewStation.PREP, mutableMapOf()).fittings shouldBe KitchenFittings()
        }
    }

    test("kettle, real corner, vat, unload and single serving with an untrusted visitor") {
        onLine {
            val pot = install(4, 4, BrewStation.KETTLE)
            val vat = install(5, 5, BrewStation.VAT)
            owner.inventory.setItem(2, ItemStack(Material.APPLE, 6))
            start(pot, BrewRecipe.CIDRE)
            owner.inventory.getItem(2)?.amount shouldBe 6
            val corner = install(5, 4, BrewStation.COUNTER)
            start(pot, BrewRecipe.CIDRE)
            callback.captured(BrewRecipe.CIDRE)
            owner.inventory.getItem(2)?.amount shouldBe 3
            val initial = checkNotNull(BrewReceipt.read(owner))
            initial.station shouldBe BrewStation.KETTLE
            use(owner, vat)
            BrewReceipt.read(owner) shouldBe initial
            now += 18_000L
            service.blocks.removed(corner)
            use(owner, vat)
            BrewReceipt.read(owner) shouldBe initial
            service.blocks.added(corner, BrewStation.COUNTER)
            use(owner, vat)
            val next = checkNotNull(BrewReceipt.read(owner))
            next.station shouldBe BrewStation.VAT
            service.blocks.busy(pot) shouldBe false
            service.blocks.busy(vat) shouldBe true
            tile(vat) shouldBe next
            service.blocks.removed(vat)
            now += 90_000L
            service.blocks.added(vat, BrewStation.VAT)
            tile(vat) shouldBe next
            service.blocks.busy(vat) shouldBe true
            guest.inventory.setItemInMainHand(ItemStack(Material.GLASS_BOTTLE))
            use(guest, vat)
            guest.inventory.itemInMainHand.type shouldBe Material.GLASS_BOTTLE
            use(owner, vat)
            BrewReceipt.read(owner) shouldBe next
            owner.inventory.setItemInMainHand(ItemStack(Material.GLASS_BOTTLE, 2))
            use(owner, vat)
            use(owner, vat)
            BrewReceipt.read(owner) shouldBe null
            service.blocks.busy(vat) shouldBe false
            owner.inventory.itemInMainHand.amount shouldBe 1
            owner.inventory.storageContents.mapNotNull { it?.let(BrewItems::read) } shouldBe listOf(BrewDrink(BrewRecipe.CIDRE, 3))
        }
    }

    test("an old book cannot spend ingredients after walking away or replacing the kettle") {
        onLine {
            val pot = install(4, 4, BrewStation.KETTLE)
            owner.inventory.setItem(2, ItemStack(Material.COCOA_BEANS, 2))
            use(owner, pot)
            owner.teleport(Location(owner.world, 13.0, 65.0, 12.0))
            callback.captured(BrewRecipe.COFFEE)
            owner.teleport(Location(owner.world, 4.5, 65.0, 6.5))
            service.blocks.removed(pot)
            install(4, 4, BrewStation.KETTLE)
            callback.captured(BrewRecipe.COFFEE)
            owner.inventory.getItem(2)?.amount shouldBe 2
            BrewReceipt.present(owner) shouldBe false
        }
    }

    test("a queued source cannot be cloned and recovery after a day releases its previous reservation") {
        onLine {
            val pot = install(4, 4, BrewStation.KETTLE)
            val spare = install(7, 4, BrewStation.KETTLE)
            owner.inventory.setItem(2, ItemStack(Material.COCOA_BEANS, 2))
            start(pot, BrewRecipe.COFFEE)
            val paid = checkNotNull(BrewReceipt.read(owner))
            tile(pot) shouldBe paid
            service.blocks.removed(pot)
            use(owner, spare)
            tile(pot) shouldBe paid
            service.blocks.busy(spare) shouldBe false
            service.blocks.added(pot, BrewStation.KETTLE)
            service.blocks.busy(pot) shouldBe true
            now += 86_400_000L
            use(owner, spare)
            service.blocks.busy(pot) shouldBe false
            service.blocks.busy(spare) shouldBe true
            BrewReceipt.read(owner)?.cell shouldBe BrewCell(spare.location)
        }
    }
})

private fun onLine(check: BrewFixture.() -> Unit) = failOnUnsupportedMockBukkitOperation {
    MockBukkitTestRuntime.open().use { paper ->
        val fixture = BrewFixture(paper)
        fixture.service.use { fixture.check() }
    }
}

private class BrewFixture(val paper: MockBukkitTestRuntime) {
    val owner = paper.addPlayer("Brewer")
    val guest = paper.addPlayer("Visitor")
    val callback = slot<(BrewRecipe) -> Unit>()
    val book = mockk<GardenJournal>(relaxed = true)
    var now = 1_800_000_000_000L
    val service = BrewService(book, KitchenService(book, null), null) { now }
    var wall = false
    private val world = object : WorldMock() {
        override fun rayTraceBlocks(
            start: Location, direction: Vector, maxDistance: Double, fluidCollisionMode: FluidCollisionMode,
            ignorePassableBlocks: Boolean,
        ) = if (wall) RayTraceResult(start.toVector()) else null
    }.apply {
        name = "vanilla"
        paper.server.addWorld(this)
    }

    init {
        GardenAccess.install(paper.createSimplePlugin("BrewTest"))
        world.loadChunk(0, 0)
        for (p in listOf(owner, guest)) {
            p.teleport(Location(world, 4.5, 65.0, 6.5))
            p.gameMode = GameMode.SURVIVAL
        }
        every { book.brew(owner, capture(callback)) } returns Unit
    }

    fun install(x: Int, z: Int, station: BrewStation, front: BlockFace = BlockFace.SOUTH): Block {
        val block = world.getBlockAt(x, 65, z)
        block.type = Material.BARREL
        val tile = block.state as TileState
        tile.blockData = (tile.blockData as Directional).apply { facing = front }
        tile.persistentDataContainer.set(NamespacedKey("arcgarden", "brew_station"), PersistentDataType.STRING, station.name)
        tile.persistentDataContainer.set(NamespacedKey("arcgarden", "brew_owner"), PersistentDataType.STRING, owner.uniqueId.toString())
        tile.update(false, false) shouldBe true
        service.blocks.added(block, station)
        GardenPos(block.location) shouldBe GardenPos(x, 65, z)
        return block
    }

    fun tile(block: Block): BrewBatch? {
        val tags = (block.state as TileState).persistentDataContainer
        return tags.get(brewBatchKey, PersistentDataType.STRING)?.let(BrewBatch::read)
    }

    fun use(player: Player, block: Block) {
        paper.server.scheduler.performTicks(4L)
        service.blocks.use(player, block)
    }

    fun change(block: Block): (KitchenFittings) -> Unit {
        val edit = slot<(KitchenFittings) -> Unit>()
        every { book.fittings(eq(owner), any(), any(), any(), any(), capture(edit)) } returns Unit
        paper.server.scheduler.performTicks(4L)
        checkNotNull(service.blocks.decorate)(owner, block)
        return edit.captured
    }

    fun start(block: Block, recipe: BrewRecipe) {
        use(owner, block)
        callback.captured(recipe)
    }
}
