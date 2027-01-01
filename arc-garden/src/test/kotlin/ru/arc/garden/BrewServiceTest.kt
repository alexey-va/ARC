package ru.arc.garden

import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.shouldBe
import io.mockk.every
import io.mockk.mockk
import io.mockk.slot
import org.bukkit.GameMode
import org.bukkit.Location
import org.bukkit.Material
import org.bukkit.NamespacedKey
import org.bukkit.block.Block
import org.bukkit.block.TileState
import org.bukkit.entity.Player
import org.bukkit.inventory.ItemStack
import org.bukkit.persistence.PersistentDataType
import ru.arc.paper.testing.MockBukkitTestRuntime
import ru.arc.paper.testing.failOnUnsupportedMockBukkitOperation

class BrewServiceTest : FunSpec({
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

private class BrewFixture(private val paper: MockBukkitTestRuntime) {
    val owner = paper.addPlayer("Brewer")
    val guest = paper.addPlayer("Visitor")
    val callback = slot<(BrewRecipe) -> Unit>()
    val book = mockk<GardenJournal>(relaxed = true)
    var now = 1_800_000_000_000L
    val service = BrewService(book, KitchenService(book, null), null) { now }
    private val world = paper.addSimpleWorld("vanilla")

    init {
        GardenAccess.install(paper.createSimplePlugin("BrewTest"))
        world.loadChunk(0, 0)
        for (p in listOf(owner, guest)) {
            p.teleport(Location(world, 4.5, 65.0, 6.5))
            p.gameMode = GameMode.SURVIVAL
        }
        every { book.brew(owner, capture(callback)) } returns Unit
    }

    fun install(x: Int, z: Int, station: BrewStation): Block {
        val block = world.getBlockAt(x, 65, z)
        block.type = Material.BARREL
        val tile = block.state as TileState
        tile.persistentDataContainer.set(NamespacedKey("arcgarden", "brew_station"), PersistentDataType.STRING, station.name)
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

    fun start(block: Block, recipe: BrewRecipe) {
        use(owner, block)
        callback.captured(recipe)
    }
}
