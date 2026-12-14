package ru.arc.garden

import com.flowpowered.nbt.CompoundMap
import io.kotest.core.spec.style.FreeSpec
import io.kotest.matchers.shouldBe
import net.momirealms.customcrops.api.core.world.CustomCropsBlockState
import org.bukkit.Material
import org.bukkit.inventory.ItemStack
import ru.arc.paper.testing.MockBukkitTestRuntime
import ru.arc.paper.testing.failOnUnsupportedMockBukkitOperation
import java.util.UUID

class GardenVarietyTest : FreeSpec({
    val gardener = UUID.fromString("2f9d41c2-48f0-47b6-a677-6a1a64cf9e96")
    val strawberry = GardenSpecies.STRAWBERRY
    val blueberry = GardenSpecies.BLUEBERRY
    val cherry = GardenSpecies.CHERRY
    val first = GardenVariety.cross(strawberry, null, GardenPollen(blueberry, false), gardener, "Player_5")

    "all nine crosses retain the mother's species, inherit the pollen hue and travel losslessly" {
        val offspring = GardenSpecies.entries.flatMap { mother ->
            GardenSpecies.entries.map { donor ->
                val seed = GardenVariety.cross(mother, null, GardenPollen(donor, false), gardener, "Player_5")
                seed.species shouldBe mother
                seed.pigment shouldBe donor
                seed.accent shouldBe null
                GardenVariety.decode(seed.encode(), mother) shouldBe seed
                seed
            }
        }
        offspring.map { it.name }.toSet().size shouldBe 9
    }
    "two cultivated parents produce a distinct two-tone bloom even if their base hues match" {
        val other = GardenVariety.cross(cherry, null, GardenPollen(cherry, false), gardener, "Player_5")
        val second = GardenVariety.cross(strawberry, first, other.pollen(), gardener, "Player_5")
        second.pigment shouldBe cherry
        second.accent shouldBe blueberry
        val same = GardenVariety.cross(strawberry, first, first.pollen(), gardener, "Player_5")
        (same.accent != null && same.accent != same.pigment) shouldBe true
        GardenVariety.decode(second.encode(), strawberry) shouldBe second
    }
    "only the breeder may name the correct live variety, with literal plain text" {
        first.rename(gardener, first.name, "  Белые   ночи-2  ") shouldBe first.copy(name = "Белые ночи-2")
        first.rename(UUID.randomUUID(), first.name, "Тайна") shouldBe null
        first.rename(gardener, "Подмена", "Тайна") shouldBe null
        for (bad in listOf("", "Я", "▲", "<red>сорт", "§cсорт", "Путь|поле", "А\nБ", "1-класс", "А".repeat(23), "Сорт-")) {
            first.rename(gardener, first.name, bad) shouldBe null
        }
        GardenVariety.decode(first.encode(), cherry) shouldBe null
        listOf("", first.encode().replace("1|", "2|"), first.encode() + "|x", "z".repeat(10000),
            first.encode().replace("Player_5", "<red>"), first.encode().replace("blueberry", "turnip"),
        ).forEach { GardenVariety.decode(it, strawberry) shouldBe null }
    }

    "a pollinated bud survives a CustomCrops save, clears once, and never contaminates a replacement" {
        val state = CustomCropsBlockState.create(null, CompoundMap())
        GardenSeeds.pollinate(state, first)
        val restored = CustomCropsBlockState.create(null, state.nbtDataAsBytes)
        GardenSeeds.pending(restored, strawberry) shouldBe first
        GardenSeeds.pending(restored, cherry) shouldBe null
        GardenSeeds.planted(restored, strawberry) shouldBe null
        GardenSeeds.clearPollen(restored)
        GardenSeeds.pending(restored, strawberry) shouldBe null
        GardenSeeds.pending(CustomCropsBlockState.create(null, CompoundMap()), strawberry) shouldBe null
    }

    "the last planting seed cannot also pick a neighbouring ripe fruit through the emptied hand" {
        val clicks = GardenClicks()
        val neighbour = UUID.randomUUID()
        clicks.useSupply(gardener, 114)
        clicks.supplyUsed(gardener, 114) shouldBe true
        clicks.begin(gardener, 114) shouldBe false
        clicks.begin(neighbour, 114) shouldBe true
        clicks.begin(neighbour, 114) shouldBe false
        clicks.supplyUsed(gardener, 115) shouldBe false
        clicks.begin(gardener, 115) shouldBe true
        clicks.forget(gardener)
        clicks.begin(gardener, 115) shouldBe true
    }

    "capacity counts IA furniture and vehicles together but ignores players and unrelated entities" {
        failOnUnsupportedMockBukkitOperation {
            MockBukkitTestRuntime.open().use { paper ->
                val key = org.bukkit.NamespacedKey("itemsadder", "placeable_behaviour_type")
                val entities = Array(3) { paper.server.addPlayer() }
                entities[0].persistentDataContainer.set(key, org.bukkit.persistence.PersistentDataType.STRING, "furniture")
                entities[1].persistentDataContainer.set(key, org.bukkit.persistence.PersistentDataType.STRING, "vehicle")
                GardenPlacement.atCapacity(entities, 0) shouldBe false
                GardenPlacement.atCapacity(entities, 2) shouldBe true
                GardenPlacement.atCapacity(entities, 3) shouldBe false
            }
        }
    }

    "hand protection covers only ItemsAdder gardening instruments and seed keys" {
        listOf(BRUSH_ID, SHEARS_ID, strawberry.seedId, "customcrops:soil_surveyor", "customcrops:watering_can_1",
            "customcrops:quality_2", "customcrops:yield_increase_3", "customcrops:soil_retain_1").forEach {
            GardenListener.protectsHand(it) shouldBe true
        }
        listOf(null, "minecraft:wheat_seeds", "customcrops:tomato", "customfishing:stick").forEach {
            GardenListener.protectsHand(it) shouldBe false
        }
    }

    "an ordinary item cannot be renamed as a cultivar, with no change to the player's stack" {
        failOnUnsupportedMockBukkitOperation {
            MockBukkitTestRuntime.open().use { paper ->
                val player = paper.server.addPlayer()
                val plain = ItemStack(Material.STICK, 5)
                player.inventory.setItemInMainHand(plain)
                GardenSeeds.heldName(player) shouldBe null
                GardenSeeds.rename(player, first.name, "Осень") shouldBe false
                player.inventory.itemInMainHand.isSimilar(plain) shouldBe true
                player.inventory.itemInMainHand.amount shouldBe 5
            }
        }
    }
})
