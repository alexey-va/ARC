package ru.arc.garden

import org.bukkit.Material
import org.bukkit.NamespacedKey
import org.bukkit.inventory.ItemStack
import org.bukkit.persistence.PersistentDataType
import java.io.DataInputStream
import java.io.EOFException
import java.io.IOException

/** Read the plaintext v1 bottles used by the two shops and the old player recipes. */
internal object LegacyBrew {
    private val current = NamespacedKey("breweryx", "brewdata")
    private val original = NamespacedKey("brewery", "brewdata")

    fun read(stack: ItemStack): BrewDrink? {
        if (stack.type != Material.POTION || stack.amount <= 0) return null
        val tags = stack.itemMeta.persistentDataContainer
        val key = if (tags.has(current)) current else original
        if (!tags.has(key, PersistentDataType.BYTE_ARRAY)) return null
        val bytes = tags.get(key, PersistentDataType.BYTE_ARRAY) ?: return null
        if (bytes.size > 64 * 1024) return null
        return try {
            DataInputStream(bytes.inputStream()).drink()
        } catch (_: IOException) {
            null
        }
    }

    private fun DataInputStream.drink(): BrewDrink? {
        if (readInt() != 0x56010000) return null // V, version 1, no encoding
        val quality = readUnsignedByte()
        val flags = readUnsignedByte()
        if (quality !in 1..10 || flags and 8 == 0) return null
        if (flags and 64 != 0) readShort() // Stored alcohol can be negative for coffee.
        if (flags and 1 != 0 && readByte() <= 0) return null
        if (flags and 2 != 0 && readFloat() !in Float.MIN_VALUE..Float.MAX_VALUE) return null
        if (flags and 4 != 0 && readFloat() !in 0f..Float.MAX_VALUE) return null
        val recipe = recipe(text()) ?: return null
        if (readInt() < 0) return null // Cooking time
        val count = readByte().toInt()
        val stripped = flags and 128 != 0
        if (count < 0 || (count == 0) != stripped) return null
        repeat(count) {
            when (text()) {
                "SI" -> {
                    if (text().isEmpty()) return null
                    readShort() // Legacy material data
                }
                "CI" -> {
                    if (flag() && text().isEmpty()) return null // Material
                    if (flag()) text() // Custom name
                    val lines = readShort().toInt()
                    if (lines !in 0..available() / 2) return null
                    repeat(lines) { text() }
                    if (flag()) readInt() // Custom model data
                }
                else -> return null
            }
            if (readShort() <= 0) return null
        }
        return if (available() == 0) BrewDrink(recipe, quality) else null
    }

    private fun DataInputStream.flag() = when (readUnsignedByte()) {
        0 -> false
        1 -> true
        else -> throw IOException("Invalid ingredient flag")
    }

    // Check the modified UTF-8 length against the actual buffer before readUTF allocates.
    private fun DataInputStream.text(): String {
        mark(2)
        if (readUnsignedShort() > available()) throw EOFException()
        reset()
        return readUTF()
    }

    // All qualities store the middle recipe name, including its original color prefix.
    private fun recipe(name: String): BrewRecipe? = when (name) {
        "&eПшеничное пиво", "Wheatbeer" -> BrewRecipe.WHEATBEER
        "&eПиво", "Beer" -> BrewRecipe.BEER
        "&eТемное пиво", "Darkbeer" -> BrewRecipe.DARKBEER
        "&4Красное Вино", "Red Wine" -> BrewRecipe.WINE
        "&eМедовуха", "Mead" -> BrewRecipe.MEAD
        "&eСладкая яблочная медовуха", "Sweet Apple Mead" -> BrewRecipe.AP_MEAD
        "&eЯблочный Сидр", "Apple Cider" -> BrewRecipe.CIDRE
        "&eЯблочный напиток", "Apple Liquor" -> BrewRecipe.APPLE_LIQUOR
        "&eВиски", "Whiskey" -> BrewRecipe.WHISKEY
        "&eПряный Ром", "Spicy Rum" -> BrewRecipe.RUM
        "&eВодка", "Vodka" -> BrewRecipe.VODKA
        "&eГрибная Водка", "Mushroom Vodka" -> BrewRecipe.SHROOM_VODKA
        "&eДжин", "Gin" -> BrewRecipe.GIN
        "&eТекила", "Tequila" -> BrewRecipe.TEQUILA
        "Absinthe" -> BrewRecipe.ABSINTHE
        "&4Зеленый Абсент", "Green Absinthe" -> BrewRecipe.GR_ABSINTHE
        "Суп из картошки", "Potato soup" -> BrewRecipe.POTATO_SOUP
        "&eАмерикано с молоком", "Coffee" -> BrewRecipe.COFFEE
        "&eГоголь-моголь", "Eggnog" -> BrewRecipe.EGGNOG
        "&6Golden Vodka" -> BrewRecipe.G_VODKA
        "Burning Whiskey" -> BrewRecipe.FIRE_WHISKEY
        "Hot Chocolate" -> BrewRecipe.HOT_CHOC
        "Iced Coffee" -> BrewRecipe.ICED_COFFEE
        else -> null
    }
}
