package ru.arc.garden

import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.shouldBe
import net.kyori.adventure.text.Component
import org.bukkit.Material
import org.bukkit.NamespacedKey
import org.bukkit.inventory.ItemStack
import org.bukkit.persistence.PersistentDataType
import ru.arc.paper.testing.MockBukkitTestRuntime
import ru.arc.paper.testing.failOnUnsupportedMockBukkitOperation
import java.io.ByteArrayOutputStream
import java.io.DataOutputStream
import java.util.Base64

class LegacyBrewTest : FunSpec({
    test("all distinct Alcohol.yml payloads retain the recipe, quality and original item") {
        withBottles {
            for ((recipe, encoded) in shopBottles) {
                val stack = bottle(Base64.getDecoder().decode(encoded))
                stack.editMeta { it.customName(Component.text("Переименовано")) }
                val original = stack.clone()
                LegacyBrew.read(stack) shouldBe BrewDrink(recipe, 10)
                stack shouldBe original
            }
        }
    }

    test("sealed bottles in the old namespace retain the saved quality across all recipes") {
        withBottles {
            val names = mapOf(
                "Wheatbeer" to "wheatbeer", "Beer" to "beer", "Darkbeer" to "darkbeer",
                "Red Wine" to "wine", "Mead" to "mead", "Sweet Apple Mead" to "ap_mead",
                "Apple Cider" to "cidre", "Apple Liquor" to "apple_liquor", "Whiskey" to "whiskey",
                "Spicy Rum" to "rum", "Vodka" to "vodka", "Mushroom Vodka" to "shroom_vodka",
                "Gin" to "gin", "Tequila" to "tequila", "Absinthe" to "absinthe",
                "Green Absinthe" to "gr_absinthe", "Potato soup" to "potato_soup", "Coffee" to "coffee",
                "Eggnog" to "eggnog", "&6Golden Vodka" to "g_vodka", "Burning Whiskey" to "fire_whiskey",
                "Hot Chocolate" to "hot_choc", "Iced Coffee" to "iced_coffee",
                "&eПряный Ром" to "rum", "&eТекила" to "tequila", "Суп из картошки" to "potato_soup",
                "&eГоголь-моголь" to "eggnog",
            )
            for ((name, id) in names) {
                val stack = bottle(sealedDrink(name), "brewery")
                LegacyBrew.read(stack) shouldBe BrewDrink(checkNotNull(BrewRecipe.find(id)), 6)
            }
            val playerBeer = shopBytes(BrewRecipe.BEER).apply {
                this[4] = 1
                this[5] = 0x0e // Mutable, aged and unsealed
            }
            LegacyBrew.read(bottle(playerBeer)) shouldBe BrewDrink(BrewRecipe.BEER, 1)
        }
    }

    test("reject wrong materials, name-only items and string markers even with a stale old tag") {
        withBottles {
            val beer = shopBytes(BrewRecipe.BEER)
            LegacyBrew.read(bottle(beer, type = Material.GLASS_BOTTLE)) shouldBe null
            val fake = ItemStack(Material.POTION)
            fake.editMeta { it.customName(Component.text("&eПиво")) }
            LegacyBrew.read(fake) shouldBe null
            val tagged = bottle(beer, "brewery")
            tagged.editMeta {
                it.persistentDataContainer.set(NamespacedKey("breweryx", "brewdata"), PersistentDataType.STRING, "beer")
            }
            LegacyBrew.read(tagged) shouldBe null
        }
    }

    test("reject malformed headers, invalid ingredient records and every truncated gin prefix") {
        withBottles {
            val gin = shopBytes(BrewRecipe.GIN)
            for (size in gin.indices) LegacyBrew.read(bottle(gin.copyOf(size))) shouldBe null
            for (bytes in listOf(
                gin + 0.toByte(), gin.copyOf(65537),
                gin.clone().apply { this[0] = 0 },
                gin.clone().apply { this[1] = 2 },
                gin.clone().apply { this[3] = 1 },
                gin.clone().apply { this[4] = 0 },
                gin.clone().apply { this[4] = 11 },
                gin.clone().apply { this[5] = 0x25 }, // No recipe flag
                gin.clone().apply { this[6] = -1 }, // Negative distillation count
                gin.clone().apply { this[11] = -1 }, // Oversized recipe name
                gin.clone().apply { this[27] = -1 }, // Negative ingredient count
                gin.clone().apply { this[45] = 'X'.code.toByte() }, // Unknown ingredient codec
                gin.clone().apply { this[47] = 2 }, // Invalid material flag
                gin.clone().apply { this[61] = 127 }, // More lore lines than fit
                gin.clone().apply { this[lastIndex] = 0 }, // Zero ingredient amount
                shopBytes(BrewRecipe.BEER).apply { fill(-1, 6, 10) }, // NaN age
                sealedDrink("Example"), sealedDrink("Fine Beer"), sealedDrink("Вишнёвое вино"),
                sealedDrink("Beer").apply { this[5] = 0x78 }, // Missing ingredient list on an unsealed brew
            )) LegacyBrew.read(bottle(bytes)) shouldBe null
        }
    }
})

private fun withBottles(check: () -> Unit) = failOnUnsupportedMockBukkitOperation {
    MockBukkitTestRuntime.open().use { check() }
}

private fun bottle(bytes: ByteArray, namespace: String = "breweryx", type: Material = Material.POTION) =
    ItemStack(type).apply {
        editMeta { it.persistentDataContainer.set(NamespacedKey(namespace, "brewdata"), PersistentDataType.BYTE_ARRAY, bytes) }
    }

private fun sealedDrink(name: String) = ByteArrayOutputStream().apply {
    DataOutputStream(this).use {
        it.writeInt(0x56010000)
        it.writeByte(6)
        it.writeByte(0xf8)
        it.writeShort(-6)
        it.writeUTF(name)
        it.writeInt(0)
        it.writeByte(0)
    }
}.toByteArray()

private fun shopBytes(recipe: BrewRecipe) = Base64.getDecoder().decode(shopBottles.getValue(recipe))

// Original breweryx:brewdata arrays from both Alcohol.yml files. Each lists green absinthe twice.
private val shopBottles = mapOf(
    BrewRecipe.COFFEE to "VgEAAAosAAAAAAAmJmXQkNC80LXRgNC40LrQsNC90L4g0YEg0LzQvtC70L7QutC+0LwAAAACAgACU0kAC0NPQ09BX0JFQU5TAAAADAACU0kAC01JTEtfQlVDS0VUAAAAAg==",
    BrewRecipe.BEER to "VgEAAAouQEAAAAAAAAAACiZl0J/QuNCy0L4AAAAIAQACU0kABVdIRUFUAAAABg==",
    BrewRecipe.GR_ABSINTHE to "VgEAAAotBgAAAAAAHSY00JfQtdC70LXQvdGL0Lkg0JDQsdGB0LXQvdGCAAAABQIAAlNJAAtTSE9SVF9HUkFTUwAAABEAAlNJABBQT0lTT05PVVNfUE9UQVRPAAAAAg==",
    BrewRecipe.WHISKEY to "VgEAAAovAkGQAABAgAAAAAwmZdCS0LjRgdC60LgAAAAKAQACU0kABVdIRUFUAAAACg==",
    BrewRecipe.VODKA to "VgEAAAotAwAAAAAADCZl0JLQvtC00LrQsAAAAA8BAAJTSQAGUE9UQVRPAAAACg==",
    BrewRecipe.SHROOM_VODKA to "VgEAAAotBQAAAAAAGyZl0JPRgNC40LHQvdCw0Y8g0JLQvtC00LrQsAAAABIDAAJTSQAGUE9UQVRPAAAACgACU0kADFJFRF9NVVNIUk9PTQAAAAMAAlNJAA5CUk9XTl9NVVNIUk9PTQAAAAM=",
    BrewRecipe.GIN to "VgEAAAotAgAAAAAACiZl0JTQttC40L0AAAAGAwACU0kABVdIRUFUAAAACQACQ0kBAApDT1JORkxPV0VSAAAAAAAGAAJTSQAFQVBQTEUAAAAB",
    BrewRecipe.MEAD to "VgEAAAouQIAAAEAAAAAAEiZl0JzQtdC00L7QstGD0YXQsAAAAAMBAAJTSQAKU1VHQVJfQ0FORQAAAAY=",
    BrewRecipe.CIDRE to "VgEAAAouQEAAAAAAAAAAGyZl0K/QsdC70L7Rh9C90YvQuSDQodC40LTRgAAAAAcBAAJTSQAFQVBQTEUAAAAO",
    BrewRecipe.APPLE_LIQUOR to "VgEAAAovA0DAAABAoAAAACEmZdCv0LHQu9C+0YfQvdGL0Lkg0L3QsNC/0LjRgtC+0LoAAAAQAQACU0kABUFQUExFAAAADA==",
    BrewRecipe.DARKBEER to "VgEAAAouQQAAAEDAAAAAFyZl0KLQtdC80L3QvtC1INC/0LjQstC+AAAACAEAAlNJAAVXSEVBVAAAAAY=",
    BrewRecipe.AP_MEAD to "VgEAAAouQIAAAEAAAAAAMiZl0KHQu9Cw0LTQutCw0Y8g0Y/QsdC70L7Rh9C90LDRjyDQvNC10LTQvtCy0YPRhdCwAAAABAIAAlNJAApTVUdBUl9DQU5FAAAABgACU0kABUFQUExFAAAAAg==",
    BrewRecipe.WHEATBEER to "VgEAAAouQAAAAD+AAAAAHSZl0J/RiNC10L3QuNGH0L3QvtC1INC/0LjQstC+AAAACAEAAlNJAAVXSEVBVAAAAAM=",
    BrewRecipe.WINE to "VgEAAAouQaAAAAAAAAAAGSY00JrRgNCw0YHQvdC+0LUg0JLQuNC90L4AAAAFAQACU0kADVNXRUVUX0JFUlJJRVMAAAAF",
)
