package ru.arc.garden

import com.flowpowered.nbt.CompoundMap
import dev.lone.itemsadder.api.CustomStack
import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldContain
import io.mockk.every
import io.mockk.mockk
import io.mockk.mockkStatic
import io.mockk.unmockkStatic
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer
import net.momirealms.customcrops.api.BukkitCustomCropsAPI
import net.momirealms.customcrops.api.CustomCropsAPI
import net.momirealms.customcrops.api.core.mechanic.crop.CropConfig
import net.momirealms.customcrops.api.core.mechanic.crop.CropStageConfig
import net.momirealms.customcrops.api.core.world.CustomCropsBlockState
import net.momirealms.customcrops.api.core.world.CustomCropsWorld
import net.momirealms.customcrops.api.core.world.Pos3
import net.momirealms.customcrops.api.event.CropInteractEvent
import net.momirealms.customcrops.api.event.CropPlantEvent
import org.bukkit.Location
import org.bukkit.Material
import org.bukkit.NamespacedKey
import org.bukkit.World
import org.bukkit.entity.Player
import org.bukkit.inventory.EquipmentSlot
import org.bukkit.inventory.ItemStack
import org.bukkit.persistence.PersistentDataType
import org.bukkit.plugin.ServicePriority
import ru.arc.paper.api.ArcBlockProtectionService
import ru.arc.paper.testing.MockBukkitTestRuntime
import ru.arc.paper.testing.failOnUnsupportedMockBukkitOperation
import java.util.Optional

class GardenPlantingTest : FunSpec({
    test("the pot beneath the plant can veto sowing until its owner releases it") {
        withOrchard {
            val protection = ArcBlockProtectionService { world, x, y, z ->
                world == at.world.uid && x == at.blockX && y == at.blockY - 1 && z == at.blockZ
            }
            val services = paper.server.servicesManager
            services.register(ArcBlockProtectionService::class.java, protection, garden, ServicePriority.Normal)
            plant().isCancelled shouldBe true
            nextHint() shouldContain "грядка защищена"
            paper.performTicks(1)
            discoveries() shouldBe null

            services.unregister(protection)
            plant().isCancelled shouldBe false
            paper.performTicks(1)
            discoveries() shouldBe "apple"
        }
    }

    test("late cancellation and a different apple tree at the same spot do not unlock the book") {
        withOrchard {
            val cancelled = plant()
            cancelled.isCancelled shouldBe false
            cancelled.isCancelled = true
            paper.performTicks(1)
            discoveries() shouldBe null

            plant().isCancelled shouldBe false
            live = plantState()
            paper.performTicks(1)
            discoveries() shouldBe null

            plant().isCancelled shouldBe false
            discoveries() shouldBe null
            paper.performTicks(1)
            discoveries() shouldBe "apple"
            nextHint() shouldContain "Яблоня"
        }
    }

    test("using the last apple blocks a second empty-hand pick only for this player and tick") {
        withOrchard {
            val neighbour = paper.addPlayer("Neighbour")
            plant().isCancelled shouldBe false
            // CustomCrops consumes the last apple before IA dispatches a second interaction.
            player.inventory.setItemInMainHand(ItemStack.empty())
            emptyHandPick(player).isCancelled shouldBe true
            emptyHandPick(neighbour).isCancelled shouldBe false
            paper.performTicks(1)
            emptyHandPick(player).isCancelled shouldBe false
        }
    }
})

private fun withOrchard(check: Orchard.() -> Unit) = failOnUnsupportedMockBukkitOperation {
    MockBukkitTestRuntime.open().use { paper ->
        mockkStatic(CustomStack::class, BukkitCustomCropsAPI::class)
        try {
            Orchard(paper).check()
        } finally {
            unmockkStatic(CustomStack::class, BukkitCustomCropsAPI::class)
        }
    }
}

private class Orchard(val paper: MockBukkitTestRuntime) {
    val garden = paper.loadGarden()
    val player = paper.addPlayer("Gardener")
    val at = Location(player.world, 4.0, 65.0, 9.0)
    private val stage = "customcrops:apple_stage_1"
    private val apple = CropConfig.builder().id("apple").maxPoints(8).stages(
        listOf(CropStageConfig.builder().point(0).stageID(stage)),
    ).build()
    var live = plantState()

    init {
        val api = mockk<CustomCropsAPI>()
        val crops = mockk<CustomCropsWorld<World>>()
        every { BukkitCustomCropsAPI.get() } returns api
        every { api.getCustomCropsWorld(player.world) } returns crops
        every { crops.getLoadedBlockState(Pos3.from(at)) } answers { Optional.of(live) }
        every { CustomStack.isInRegistry(stage) } returns true
    }

    fun plantState() = CustomCropsBlockState.create(null, CompoundMap())

    fun plant(): CropPlantEvent {
        player.inventory.setItemInMainHand(ItemStack(Material.APPLE))
        live = plantState()
        return paper.callEvent(CropPlantEvent(
            player, player.inventory.itemInMainHand, EquipmentSlot.HAND, at, apple, live, 0,
        ))
    }

    fun emptyHandPick(who: Player) = paper.callEvent(CropInteractEvent(
        who, who.inventory.itemInMainHand, at.clone().add(1.0, 0.0, 0.0), plantState(), EquipmentSlot.HAND, apple, stage,
    ))

    fun discoveries() = player.persistentDataContainer.get(NamespacedKey("arcgarden", "discoveries"), PersistentDataType.STRING)
    fun nextHint() = PlainTextComponentSerializer.plainText().serialize(checkNotNull(player.nextActionBar()))
}
