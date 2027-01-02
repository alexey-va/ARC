package ru.arc.garden

import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.shouldBe
import net.kyori.adventure.text.Component
import org.bukkit.GameMode
import org.bukkit.Location
import org.bukkit.Material
import org.bukkit.NamespacedKey
import org.bukkit.event.player.PlayerItemConsumeEvent
import org.bukkit.inventory.EquipmentSlot
import org.bukkit.inventory.ItemStack
import org.bukkit.persistence.PersistentDataType
import org.bukkit.potion.PotionEffect
import org.bukkit.potion.PotionEffectType
import ru.arc.paper.testing.MockBukkitTestRuntime
import ru.arc.paper.testing.failOnUnsupportedMockBukkitOperation

class KitchenEffectsTest : FunSpec({
    test("consuming each actual serving grants precisely the advertised effects and never edits the item") {
        pantryPlayer {
            go("vanilla")
            for (recipe in KitchenRecipe.entries) {
                val marks = recipe.stages.size * KitchenBeat.entries.size
                val expected = recipe.benefits(marks, recipe.maxQuality)
                val meal = KitchenFood.serve(recipe, marks, recipe.maxQuality)
                val dish = meal.clone()
                val event = eating(meal)
                event.isCancelled shouldBe false
                event.item shouldBe dish
                player.inventory.itemInOffHand shouldBe dish
                player.activePotionEffects.map { it.type }.toSet() shouldBe expected.effects.map { it.type }.toSet()
                for (bonus in expected.effects) {
                    val active = requireNotNull(player.getPotionEffect(bonus.type))
                    active.amplifier shouldBe 0
                    active.duration shouldBe expected.minutes * 60 * 20
                    player.removePotionEffect(bonus.type)
                }
            }
        }
    }

    test("only the declared Survival worlds and game mode allow eating a new serving") {
        pantryPlayer {
            val meal = KitchenFood.serve(KitchenRecipe.CARP)
            for (id in listOf("vanilla", "world_iris_survival", "mining", "survival_nether", "vanilla_nether",
                "world_nether", "world_the_end")) {
                go(id)
                eating(meal).isCancelled shouldBe false
                player.getPotionEffect(PotionEffectType.FIRE_RESISTANCE)?.amplifier shouldBe 0
                player.removePotionEffect(PotionEffectType.FIRE_RESISTANCE)
            }
            go("rc_origin_spawn")
            eating(meal).isCancelled shouldBe true
            eating(ItemStack(meal.type)).isCancelled shouldBe false
            player.activePotionEffects.isEmpty() shouldBe true
            go("vanilla")
            for (mode in GameMode.entries.filterNot { it == GameMode.SURVIVAL }) {
                player.gameMode = mode
                eating(meal).isCancelled shouldBe true
                player.activePotionEffects.isEmpty() shouldBe true
            }
        }
    }

    test("cancelled consumption, swapped hands and substituted metadata never grant effects") {
        pantryPlayer {
            go("mining")
            val food = KitchenFood.serve(KitchenRecipe.PERCH_SOUP)
            eating(food, cancelled = true).isCancelled shouldBe true
            eating(food, hand = ItemStack(food.type))
            val old = food.clone().apply { editMeta {
                it.persistentDataContainer.set(kitchenTag, PersistentDataType.STRING, "1:perch_soup")
            } }
            eating(old)
            eating(ItemStack(food.type))
            player.activePotionEffects.isEmpty() shouldBe true
            eating(food, slot = EquipmentSlot.HAND)
            player.hasPotionEffect(PotionEffectType.WATER_BREATHING) shouldBe true
        }
    }

    test("another portion refreshes a shorter matching effect only, with no accumulation") {
        pantryPlayer {
            go("vanilla")
            val recipe = KitchenRecipe.OCTOPUS_BURGER
            val meal = KitchenFood.serve(recipe)
            val first = recipe.benefits(0).effects.first().type
            val ticks = recipe.benefits(0).minutes * 60 * 20
            fun apply(t: Int, level: Int) {
                player.removePotionEffect(first)
                player.addPotionEffect(PotionEffect(first, t, level))
                eating(meal)
            }
            apply(ticks + 1, 0)
            player.getPotionEffect(first)?.duration shouldBe ticks + 1
            apply(3, 1)
            player.getPotionEffect(first)?.amplifier shouldBe 1
            player.getPotionEffect(first)?.duration shouldBe 3
            apply(PotionEffect.INFINITE_DURATION, 0)
            player.getPotionEffect(first)?.isInfinite shouldBe true
            apply(8, 0)
            player.getPotionEffect(first)?.duration shouldBe ticks
            eating(meal)
            player.getPotionEffect(first)?.duration shouldBe ticks
            player.getPotionEffect(recipe.benefits(0).effects.last().type)?.duration shouldBe ticks
        }
    }

    test("the versioned dish rejects transferred tags, impossible quality and altered or noncanonical fields") {
        pantryPlayer {
            val dish = KitchenFood.serve(KitchenRecipe.PERCH_SOUP)
            KitchenFood.servingBenefits(dish.clone().apply { amount = 0 }) shouldBe null
            KitchenFood.servingBenefits(ItemStack(Material.APPLE).apply { itemMeta = dish.itemMeta }) shouldBe null
            KitchenFood.servingBenefits(ItemStack(dish.type).apply { editMeta {
                it.persistentDataContainer.set(kitchenTag, PersistentDataType.STRING, "2:perch_soup:0:0")
            } }) shouldBe null
            KitchenFood.servingBenefits(dish.clone().apply { editMeta { it.itemName(Component.text("Уха")) } }) shouldBe null
            KitchenFood.servingBenefits(dish.clone().apply { editMeta { it.lore(emptyList<Component>()) } }) shouldBe null
            KitchenFood.servingBenefits(dish.clone().apply { editMeta {
                it.persistentDataContainer.set(kitchenTag, PersistentDataType.INTEGER, 1)
            } }) shouldBe null
            for (value in listOf("1:perch_soup", "1:perch_soup:2:0", "2:unknown:0:0", "2:perch_soup:1:0:more",
                "2:perch_soup:00:0", "2:perch_soup:+0:0", "2:perch_soup:1:-1", "2:perch_soup:-1:0",
                "2:perch_soup:3:0", "2:perch_soup:0:3", "2:perch_soup:0:2", "2:perch_soup:2:0", "2:perch_soup:0:0".repeat(10))) {
                KitchenFood.servingBenefits(dish.clone().apply { editMeta {
                    it.persistentDataContainer.set(kitchenTag, PersistentDataType.STRING, value)
                } }) shouldBe null
            }
            KitchenFood.servingBenefits(KitchenFood.serve(KitchenRecipe.APPLE_PIE, 6, 0).apply {
                editMeta { it.persistentDataContainer.set(kitchenTag, PersistentDataType.STRING, "2:apple_pie:6:2") }
            }) shouldBe null
        }
    }
})

private val kitchenTag = NamespacedKey("arcgarden", "dish")

private fun pantryPlayer(check: MealFixture.() -> Unit) = failOnUnsupportedMockBukkitOperation {
    MockBukkitTestRuntime.open().use { MealFixture(it).check() }
}

private class MealFixture(val runtime: MockBukkitTestRuntime) {
    val player = runtime.addPlayer("Diner")

    init {
        runtime.server.pluginManager.registerEvents(KitchenEffects, runtime.createSimplePlugin("KitchenEffectsTest"))
        player.gameMode = GameMode.SURVIVAL
    }

    fun go(name: String) {
        val world = runtime.server.getWorld(name) ?: runtime.addSimpleWorld(name)
        player.teleport(Location(world, .5, 65.0, .5))
    }

    fun eating(
        item: ItemStack, cancelled: Boolean = false, hand: ItemStack = item, slot: EquipmentSlot = EquipmentSlot.OFF_HAND,
    ): PlayerItemConsumeEvent {
        player.inventory.setItem(slot, hand)
        val event = PlayerItemConsumeEvent(player, item, slot)
        event.isCancelled = cancelled
        runtime.callEvent(event)
        return event
    }
}
