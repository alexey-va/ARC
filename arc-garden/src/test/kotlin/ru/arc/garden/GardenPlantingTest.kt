package ru.arc.garden

import dev.lone.itemsadder.api.CustomBlock
import dev.lone.itemsadder.api.CustomStack
import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.shouldBe
import io.mockk.every
import io.mockk.mockk
import io.mockk.mockkObject
import io.mockk.mockkStatic
import io.mockk.verify
import org.bukkit.GameMode
import org.bukkit.Location
import org.bukkit.Material
import org.bukkit.block.BlockFace
import org.bukkit.event.block.Action
import org.bukkit.event.player.PlayerInteractEvent
import org.bukkit.inventory.EquipmentSlot
import org.bukkit.inventory.ItemStack
import org.bukkit.plugin.ServicePriority
import ru.arc.core.LifecycleTaskScope
import ru.arc.paper.api.ArcBlockProtectionService
import ru.arc.paper.testing.MockBukkitTestRuntime
import ru.arc.paper.testing.failOnUnsupportedMockBukkitOperation
import ru.arc.text.LocalizedMiniMessage

class GardenPlantingTest : FunSpec({
    test("cancelled and protected clicks neither spend the last apple nor unlock the book") {
        orchard {
            val protection = ArcBlockProtectionService { world, x, y, z ->
                world == at.world.uid && x == at.blockX && y == at.blockY && z == at.blockZ
            }
            val services = paper.server.servicesManager
            services.register(ArcBlockProtectionService::class.java, protection, owner, ServicePriority.Normal)
            click()
            services.unregister(protection)
            paper.performTicks(1)
            click(cancel = true)
            hand.type shouldBe Material.APPLE
            listener.discoveries(player) shouldBe emptySet()
            bed.plant shouldBe null
            verify(exactly = 0) { GardenModels.spawn(any(), any(), any()) }
        }
    }

    test("a refused model preserves the seed, a successful retry plants once and records the discovery") {
        orchard {
            every { GardenModels.spawn(any(), any(), any()) } returnsMany listOf(false, true)
            click()
            hand.type shouldBe Material.APPLE
            listener.discoveries(player) shouldBe emptySet()
            paper.performTicks(1)
            click()
            hand.type.isAir shouldBe true
            listener.discoveries(player) shouldBe setOf("apple")
            bed.plant shouldBe GardenPlant("apple")
            click()
            verify(exactly = 2) { GardenModels.spawn(any(), "customcrops:apple_stage_1", true) }
            verify(exactly = 1) { store.save(any(), data) }
        }
    }

    test("creative sowing retains the apple and cannot plant twice in the same bed") {
        orchard {
            player.gameMode = GameMode.CREATIVE
            click()
            paper.performTicks(1)
            click()
            hand.amount shouldBe 1
            bed.plant shouldBe GardenPlant("apple")
            verify(exactly = 1) { GardenModels.spawn(any(), any(), true) }
        }
    }
})

private fun orchard(check: Orchard.() -> Unit) = failOnUnsupportedMockBukkitOperation {
    MockBukkitTestRuntime.open().use { paper ->
        mockkObject(GardenModels) {
            mockkStatic(CustomStack::class, CustomBlock::class) {
                Orchard(paper).check()
            }
        }
    }
}

private class Orchard(val paper: MockBukkitTestRuntime) {
    val owner = paper.createSimplePlugin("GardenTest")
    private val world = paper.server.addSimpleWorld("vanilla")
    val player = paper.addPlayer("Gardener")
    val at = Location(world, 4.0, 65.0, 9.0)
    val hand get() = player.inventory.itemInMainHand
    val store = mockk<GardenStore>(relaxUnitFun = true)
    val bed = GardenBed(water = 3)
    val data = GardenChunk(mutableMapOf(GardenPos(at) to bed))
    private val placement = mockk<GardenPlacement>()
    val listener = GardenListener(owner, mockk<LifecycleTaskScope>(), mockk<LocalizedMiniMessage>(relaxed = true), placement, store, null)

    init {
        GardenAccess.install(owner)
        player.teleport(at)
        world.loadChunk(0, 0)
        player.world.name shouldBe "vanilla"
        GardenAccess.allowed(player, at) shouldBe true
        at.block.type = Material.NOTE_BLOCK
        player.inventory.setItemInMainHand(ItemStack(Material.APPLE))
        every { store.get(any()) } returns data
        every { placement.blocked(any(), any()) } returns null
        every { GardenModels.pot(any()) } returns WET
        every { GardenModels.find(any(), any()) } returns mockk()
        every { GardenModels.spawn(any(), any(), any()) } returns true
    }

    fun click(cancel: Boolean = false) {
        val event = PlayerInteractEvent(player, Action.RIGHT_CLICK_BLOCK, hand, at.block, BlockFace.UP, EquipmentSlot.HAND)
        if (cancel) event.isCancelled = true
        listener.interact(event)
    }
}
