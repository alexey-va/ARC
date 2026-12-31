package ru.arc.garden

import dev.lone.itemsadder.api.CustomFurniture
import dev.lone.itemsadder.api.CustomStack
import io.kotest.core.spec.style.StringSpec
import io.kotest.matchers.shouldBe
import io.mockk.every
import io.mockk.mockk
import io.mockk.mockkStatic
import io.mockk.verify
import org.bukkit.Location
import org.bukkit.World
import org.bukkit.entity.ItemDisplay

class GardenRegrowthTest : StringSpec({
    "only a confirmed model change commits regrowth, preserving both genetic tags" {
        withPlant {
            every { furniture.replaceFurniture(any()) } answers { model = firstArg() }
            GardenModels.advance(at, plant, 2) shouldBe true
            plant shouldBe GardenPlant("blueberry", 2, "retained", "pollinated")
            model shouldBe "customcrops:blueberry_stage_2"
            GardenRules.drops(GardenBed(plant = plant), true) shouldBe emptyList()
        }
    }

    "a cancelled furniture removal cannot pay a harvest" {
        withPlant {
            every { furniture.remove(false) } returns Unit
            GardenModels.remove(furniture) shouldBe false
            every { furniture.remove(false) } answers { every { entity.isValid } returns false }
            GardenModels.remove(furniture) shouldBe true
            GardenModels.remove(furniture) shouldBe false
            verify(exactly = 2) { furniture.remove(false) }
        }
    }

    "a missing plant, mismatched model or refused replacement keeps the mature state" {
        withPlant {
            every { world.getNearbyEntities(any<Location>(), any(), any(), any()) } returns emptyList()
            GardenModels.advance(at, plant, 2) shouldBe false
            every { world.getNearbyEntities(any<Location>(), any(), any(), any()) } returns listOf(entity)
            model = "customcrops:blueberry_stage_3"
            GardenModels.advance(at, plant, 2) shouldBe false
            verify(exactly = 0) { furniture.replaceFurniture(any()) }
            model = "customcrops:blueberry_stage_4"
            every { furniture.replaceFurniture(any()) } returns Unit
            GardenModels.advance(at, plant, 2) shouldBe false
            plant.point shouldBe 8
        }
    }
})

private fun withPlant(check: Plant.() -> Unit) = mockkStatic(CustomFurniture::class, CustomStack::class) {
    Plant().check()
}

private class Plant {
    val world = mockk<World>()
    val at = Location(world, 2.0, 70.0, 3.0)
    val plant = GardenPlant("blueberry", 8, "retained", "pollinated")
    val entity = mockk<ItemDisplay>()
    val furniture = mockk<CustomFurniture>()
    var model = "customcrops:blueberry_stage_4"

    init {
        every { world.getBlockAt(any<Location>()).location } returns at.clone()
        every { world.getNearbyEntities(any<Location>(), any(), any(), any()) } returns listOf(entity)
        every { entity.isValid } returns true
        every { entity.location } returns at.clone().add(.5, 0.0, .5)
        every { furniture.entity } returns entity
        every { CustomFurniture.byAlreadySpawned(entity) } returns furniture
        every { CustomStack.isInRegistry(any()) } returns true
        every { furniture.namespacedID } answers { model }
    }
}
