package ru.arc.garden

import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.shouldBe
import io.mockk.every
import io.mockk.mockk
import io.mockk.mockkObject
import io.mockk.verify
import net.kyori.adventure.text.Component
import net.kyori.adventure.text.format.TextDecoration
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer
import org.bukkit.Material
import org.bukkit.NamespacedKey
import org.bukkit.event.inventory.BrewEvent
import org.bukkit.event.inventory.InventoryAction
import org.bukkit.event.inventory.InventoryClickEvent
import org.bukkit.event.inventory.InventoryMoveItemEvent
import org.bukkit.event.inventory.InventoryType
import org.bukkit.event.inventory.PrepareAnvilEvent
import org.bukkit.event.inventory.PrepareItemCraftEvent
import org.bukkit.inventory.Inventory
import org.bukkit.inventory.ItemStack
import org.bukkit.inventory.meta.PotionMeta
import org.bukkit.persistence.PersistentDataType
import org.bukkit.potion.PotionType
import ru.arc.paper.testing.MockBukkitTestRuntime
import ru.arc.paper.testing.failOnUnsupportedMockBukkitOperation

class BrewItemsTest : FunSpec({
    test("each recipe survives inventory copies with its real potion colour, both markers and exact quality") {
        withBottles {
            for (recipe in BrewRecipe.entries) for (quality in 1..10) {
                val drink = BrewDrink(recipe, quality)
                val bottle = BrewItems.create(drink)
                bottle.type shouldBe Material.POTION
                bottle.amount shouldBe 1
                BrewItems.read(bottle.clone()) shouldBe drink
                val meta = bottle.itemMeta as PotionMeta
                meta.basePotionType shouldBe PotionType.MUNDANE
                meta.color?.asRGB() shouldBe recipe.color
                meta.hasCustomEffects() shouldBe false
                val tags = meta.persistentDataContainer
                tags.get(drinkKey, PersistentDataType.STRING) shouldBe "1:${recipe.id}:$quality"
                tags.get(compatibility, PersistentDataType.STRING) shouldBe "arcgarden:v1"
                tags.has(compatibility, PersistentDataType.BYTE_ARRAY) shouldBe false
                tags.has(sample) shouldBe false
                val title = checkNotNull(meta.customName())
                title.decoration(TextDecoration.ITALIC) shouldBe TextDecoration.State.FALSE
                val lore = checkNotNull(meta.lore())
                plain.serialize(lore.first()) shouldBe ""
                plain.serialize(lore[1]) shouldBe "Качество  $quality/10"
                plain.serialize(lore[2]) shouldBe when {
                    recipe.alcohol < 0 -> "Отрезвляет на ${-recipe.alcohol}"
                    recipe.alcohol > 0 -> "Опьянение  +${recipe.alcohol}"
                    else -> "Без алкоголя"
                }
                for (line in lore) line.decoration(TextDecoration.ITALIC) shouldBe TextDecoration.State.FALSE
            }
        }
    }

    test("Joe recognises issued titles at every historical boundary and does not buy nonalcoholic recipes") {
        withBottles {
            for (recipe in BrewRecipe.entries) {
                val tiers = when (recipe) {
                    BrewRecipe.WINE -> listOf(300, 300, 300)
                    BrewRecipe.AP_MEAD, BrewRecipe.SHROOM_VODKA, BrewRecipe.EGGNOG -> listOf(300, 300, 540)
                    BrewRecipe.CIDRE -> listOf(0, 300, 540)
                    BrewRecipe.TEQUILA -> listOf(0, 300, 300)
                    BrewRecipe.G_VODKA -> listOf(150, 540, 540)
                    else -> if (recipe.alcohol <= 0) listOf(0, 0, 0) else listOf(150, 300, 540)
                }
                for ((index, quality) in listOf(1, 3, 4, 7, 8, 10).withIndex()) {
                    val bottle = BrewItems.create(BrewDrink(recipe, quality))
                    val title = plain.serialize(checkNotNull(bottle.itemMeta.customName()))
                    joeOffer(title) shouldBe tiers[index / 2]
                }
            }
        }
    }

    test("command samples stay marked through cloning and never stack with crafted drinks") {
        withBottles {
            val drink = BrewDrink(BrewRecipe.BEER, 5)
            val bottle = BrewItems.create(drink, crafted = false).clone()
            bottle.itemMeta.persistentDataContainer.get(sample, PersistentDataType.BYTE) shouldBe 1.toByte()
            BrewItems.read(bottle) shouldBe drink
            bottle.isSimilar(BrewItems.create(drink)) shouldBe false
            bottle.editMeta { it.persistentDataContainer.set(NamespacedKey("arccasino", "shop_beer"), PersistentDataType.BYTE, 1) }
            BrewItems.read(bottle) shouldBe drink
            bottle.itemMeta.persistentDataContainer.has(sample, PersistentDataType.BYTE) shouldBe true
        }
    }

    test("reject a renamed, altered or partially overwritten drink without falling back to an old record") {
        withBottles {
            val drink = BrewDrink(BrewRecipe.BEER, 5)
            val source = BrewItems.create(drink)
            fun changed(edit: (PotionMeta) -> Unit): ItemStack = source.clone().apply {
                editMeta(PotionMeta::class.java, edit)
            }
            BrewItems.read(ItemStack(Material.POTION)) shouldBe null
            BrewItems.read(ItemStack(Material.GLASS_BOTTLE)) shouldBe null
            BrewItems.read(source.withType(Material.SPLASH_POTION)) shouldBe null
            BrewItems.read(changed { it.customName(Component.text("Отличное пиво")) }) shouldBe null
            BrewItems.read(changed { it.color = org.bukkit.Color.BLACK }) shouldBe null
            BrewItems.read(changed { it.basePotionType = PotionType.WATER }) shouldBe null
            BrewItems.read(changed { it.persistentDataContainer.remove(compatibility) }) shouldBe null
            BrewItems.read(changed { it.persistentDataContainer.set(sample, PersistentDataType.STRING, "1") }) shouldBe null
            BrewItems.read(changed { it.persistentDataContainer.set(sample, PersistentDataType.BYTE, 0) }) shouldBe null
            BrewItems.read(changed { it.persistentDataContainer.set(drinkKey, PersistentDataType.INTEGER, 1) }) shouldBe null
            for (id in listOf("1:beer:0", "1:beer:11", "1:beer:-1", "1:beer:05", "1:beer:5:3", "1:beer:5x",
                "2:beer:5", "1:BEER:5", "1:unknown:5", "1::5", "")) {
                BrewItems.read(changed { it.persistentDataContainer.set(drinkKey, PersistentDataType.STRING, id) }) shouldBe null
            }
            mockkObject(LegacyBrew) {
                every { LegacyBrew.read(any()) } returns drink
                val old = changed {
                    it.persistentDataContainer.remove(drinkKey)
                    it.persistentDataContainer.set(compatibility, PersistentDataType.BYTE_ARRAY, byteArrayOf(1, 2))
                }
                BrewItems.read(old) shouldBe drink
                BrewItems.read(changed {
                    it.persistentDataContainer.set(compatibility, PersistentDataType.BYTE_ARRAY, byteArrayOf(1, 2))
                }) shouldBe null
                verify(exactly = 1) { LegacyBrew.read(any()) }
            }
        }
    }

    test("bottles cannot be converted in a stand or renamed to increase a sale") {
        withBottles {
            val drink = BrewItems.create(BrewDrink(BrewRecipe.BEER, 1))
            val ordinary = ItemStack(Material.POTION)
            val source = mockk<Inventory>()
            val destination = mockk<Inventory>()
            every { destination.type } returns InventoryType.BREWING
            val moved = InventoryMoveItemEvent(source, drink, destination, true)
            BrewItems.transfer(moved)
            moved.isCancelled shouldBe true
            val water = InventoryMoveItemEvent(source, ordinary, destination, true)
            BrewItems.transfer(water)
            water.isCancelled shouldBe false
            every { destination.type } returns InventoryType.CHEST
            val chest = InventoryMoveItemEvent(source, drink, destination, true)
            BrewItems.transfer(chest)
            chest.isCancelled shouldBe false
            val click = mockk<InventoryClickEvent>(relaxed = true)
            every { click.view.topInventory.type } returns InventoryType.BREWING
            every { click.view.topInventory.size } returns 5
            every { click.rawSlot } returns 9
            every { click.action } returns InventoryAction.MOVE_TO_OTHER_INVENTORY
            every { click.currentItem } returns drink
            BrewItems.insert(click)
            verify { click.isCancelled = true }
            val event = mockk<BrewEvent>(relaxed = true)
            every { event.contents.contents } returns arrayOf(null, drink, ordinary)
            BrewItems.brew(event)
            verify { event.isCancelled = true }
            val recipe = mockk<PrepareItemCraftEvent>(relaxed = true)
            every { recipe.inventory.matrix } returns arrayOf(drink, null, null, null)
            BrewItems.prepare(recipe)
            verify { recipe.inventory.result = null }
            val anvil = mockk<PrepareAnvilEvent>(relaxed = true)
            every { anvil.inventory.getItem(0) } returns drink
            BrewItems.rename(anvil)
            verify { anvil.result = null }
        }
    }
})

private val drinkKey = NamespacedKey("arcgarden", "brew")
private val compatibility = NamespacedKey("breweryx", "brewdata")
private val sample = NamespacedKey("arcgarden", "brew_sample")
private val plain = PlainTextComponentSerializer.plainText()

private fun withBottles(check: () -> Unit) = failOnUnsupportedMockBukkitOperation {
    MockBukkitTestRuntime.open().use { check() }
}

// Russian markers from origin_brewery_scene.dsc. Unknown names are rejected before the tier test.
private fun joeOffer(title: String): Int {
    val name = title.lowercase()
    if (listOf("американо", "кофе", "горячий шоколад", "картофельный суп").any(name::contains)) return 0
    if (listOf("пиво", "вино", "медовух", "сидр", "кальвадос", "виски", "скотч", "ром", "водк",
            "джин", "текил", "абсент", "ликёр", "ликер").none(name::contains)) return 0
    if (listOf("плох", "кисл", "горьк", "дрян").any(name::contains)) return 150
    if (listOf("отличн", "замечатель", "золот", "светящ", "светло", "скотч", "русская", "старика тома",
            "кальвадос").any(name::contains)) return 540
    return 300
}
