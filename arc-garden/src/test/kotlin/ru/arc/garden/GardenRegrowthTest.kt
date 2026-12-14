package ru.arc.garden

import com.flowpowered.nbt.CompoundMap
import com.flowpowered.nbt.StringTag
import dev.lone.itemsadder.api.CustomFurniture
import io.kotest.core.spec.style.StringSpec
import io.kotest.matchers.shouldBe
import io.mockk.every
import io.mockk.mockk
import io.mockk.mockkStatic
import io.mockk.unmockkStatic
import io.mockk.verify
import net.momirealms.customcrops.api.BukkitCustomCropsAPI
import net.momirealms.customcrops.api.CustomCropsAPI
import net.momirealms.customcrops.api.action.Action
import net.momirealms.customcrops.api.action.builtin.ActionQualityCrops
import net.momirealms.customcrops.api.context.ContextKeys
import net.momirealms.customcrops.api.core.block.CropBlock
import net.momirealms.customcrops.api.core.mechanic.crop.CropConfig
import net.momirealms.customcrops.api.core.mechanic.crop.CropStageConfig
import net.momirealms.customcrops.api.core.world.CustomCropsBlockState
import net.momirealms.customcrops.api.core.world.CustomCropsWorld
import net.momirealms.customcrops.api.core.world.Pos3
import net.momirealms.customcrops.api.event.CropInteractEvent
import org.bukkit.Location
import org.bukkit.World
import org.bukkit.entity.ItemDisplay
import org.bukkit.entity.Player
import org.bukkit.inventory.EquipmentSlot
import java.util.Optional

class GardenRegrowthTest : StringSpec({
    "right click keeps the cultivar, triggers only the configured fruit once and can regrow for shears" {
        withPlant {
            GardenRegrowth.regrowthStage(config)?.point() shouldBe 2
            GardenRegrowth.harvest(event, fruit = true) shouldBe true
            crop.point(state) shouldBe 2
            modelId shouldBe species.stage(2)
            GardenRegrowth.harvest(event, fruit = true) shouldBe false

            crop.point(state, 8)
            modelId = species.stage(4)
            GardenRegrowth.harvest(event, fruit = false) shouldBe true
            crop.point(state) shouldBe 2
            (state.get("arcgarden:variety") as StringTag).value shouldBe "retained"
            verify(exactly = 1) {
                fruit.trigger(match { it.holder() == player && it.arg(ContextKeys.LOCATION) == location &&
                    it.arg(ContextKeys.SLOT) == EquipmentSlot.HAND })
            }
            verify(exactly = 0) { seed.trigger(any()) }
        }
    }

    "a missing plant, mismatched model or failed model replacement gives no harvest" {
        withPlant {
            loaded = false
            GardenRegrowth.harvest(event, fruit = true) shouldBe false
            loaded = true
            modelId = species.stage(3)
            GardenRegrowth.harvest(event, fruit = false) shouldBe false
            verify(exactly = 0) { furniture.replaceFurniture(any()) }
            modelId = species.stage(4)
            every { furniture.replaceFurniture(any()) } returns Unit
            GardenRegrowth.harvest(event, fruit = true) shouldBe false
            crop.point(state) shouldBe 8
            verify(exactly = 0) { fruit.trigger(any()) }
            verify(exactly = 0) { seed.trigger(any()) }
        }
    }
})

private fun withPlant(check: Plant.() -> Unit) {
    mockkStatic(BukkitCustomCropsAPI::class, CustomFurniture::class)
    try {
        Plant().check()
    } finally {
        unmockkStatic(BukkitCustomCropsAPI::class, CustomFurniture::class)
    }
}

private class Plant {
    val species = GardenSpecies.CHERRY
    val world = mockk<World>()
    val location = Location(world, -3.0, 64.0, 1.0)
    val player = mockk<Player>()
    val fruit = mockk<ActionQualityCrops<Player>>(relaxUnitFun = true)
    val seed = mockk<Action<Player>>()
    val config: CropConfig = CropConfig.builder().id(species.id).maxPoints(8).stages(
        listOf(0, 2, 5, 8).mapIndexed { index, point ->
            CropStageConfig.builder().point(point).stageID(species.stage(index + 1)).apply {
                if (point == 8) breakActions(arrayOf(seed, fruit))
            }
        },
    ).build()
    val crop = object : CropBlock() {
        override fun config(state: CustomCropsBlockState) = this@Plant.config
    }
    val state = CustomCropsBlockState.create(crop, CompoundMap())
    val event = CropInteractEvent(player, mockk(), location, state, EquipmentSlot.HAND, config, species.stage(4))
    val furniture = mockk<CustomFurniture>()
    var modelId = species.stage(4)
    var loaded = true

    init {
        crop.point(state, 8)
        state.set("arcgarden:variety", StringTag("arcgarden:variety", "retained"))
        val api = mockk<CustomCropsAPI>()
        val crops = mockk<CustomCropsWorld<World>>()
        every { BukkitCustomCropsAPI.get() } returns api
        every { api.getCustomCropsWorld(world) } returns crops
        every { crops.getLoadedBlockState(Pos3.from(location)) } answers { Optional.ofNullable(state.takeIf { loaded }) }
        every { player.name } returns "Gardener"
        every { player.location } returns location.clone().add(1.0, 0.0, 0.0)
        every { world.name } returns "vanilla"
        val root = mockk<ItemDisplay>()
        every { root.isValid } returns true
        every { root.location } returns location.clone().add(0.5, 0.0, 0.5)
        every { world.getNearbyEntities(any<Location>(), any(), any(), any()) } returns listOf(root)
        every { CustomFurniture.byAlreadySpawned(root) } returns furniture
        every { furniture.namespacedID } answers { modelId }
        every { furniture.entity } returns root
        every { furniture.replaceFurniture(any()) } answers { modelId = firstArg() }
    }
}
