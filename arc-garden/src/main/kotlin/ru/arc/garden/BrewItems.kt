package ru.arc.garden

import net.kyori.adventure.text.Component
import net.kyori.adventure.text.format.TextColor
import net.kyori.adventure.text.format.TextDecoration
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer
import org.bukkit.Color
import org.bukkit.Material
import org.bukkit.NamespacedKey
import org.bukkit.block.Crafter
import org.bukkit.event.EventHandler
import org.bukkit.event.EventPriority
import org.bukkit.event.Listener
import org.bukkit.event.block.CrafterCraftEvent
import org.bukkit.event.inventory.BrewEvent
import org.bukkit.event.inventory.ClickType
import org.bukkit.event.inventory.CraftItemEvent
import org.bukkit.event.inventory.InventoryAction
import org.bukkit.event.inventory.InventoryClickEvent
import org.bukkit.event.inventory.InventoryDragEvent
import org.bukkit.event.inventory.InventoryMoveItemEvent
import org.bukkit.event.inventory.InventoryType
import org.bukkit.event.inventory.PrepareAnvilEvent
import org.bukkit.event.inventory.PrepareGrindstoneEvent
import org.bukkit.event.inventory.PrepareItemCraftEvent
import org.bukkit.inventory.ItemFlag
import org.bukkit.inventory.ItemStack
import org.bukkit.inventory.meta.PotionMeta
import org.bukkit.persistence.PersistentDataType
import org.bukkit.potion.PotionType

internal object BrewItems : Listener {
    private val drinkKey = NamespacedKey("arcgarden", "brew")
    private val sample = NamespacedKey("arcgarden", "brew_sample")
    private val compatibility = NamespacedKey("breweryx", "brewdata")
    private val legacy = NamespacedKey("brewery", "brewdata")
    private const val MARKER = "arcgarden:v1"

    fun create(drink: BrewDrink, crafted: Boolean = true): ItemStack {
        val recipe = drink.recipe
        val quality = when (drink.quality) {
            in 1..3 -> 0xffaa8c
            in 4..7 -> 0xffedc4
            else -> 0xffd469
        }
        val effect = when {
            recipe.alcohol < 0 -> text("Отрезвляет на ").append(text("${-recipe.alcohol}", 0x98e7cd))
            recipe.alcohol == 0 -> text("Без алкоголя")
            else -> text("Опьянение  ").append(text("+${recipe.alcohol}", 0xffedc4))
        }
        val bottle = ItemStack(Material.POTION)
        bottle.editMeta(PotionMeta::class.java) { meta ->
            // A mundane potion has no vanilla effect and cannot water a cauldron or turn dirt into mud.
            meta.basePotionType = PotionType.MUNDANE
            meta.color = Color.fromRGB(recipe.color)
            meta.addItemFlags(ItemFlag.HIDE_ADDITIONAL_TOOLTIP)
            // The tavern reads the custom display name. Keep the title and the tier on the issued bottle.
            meta.customName(text(title(drink), quality))
            meta.lore(listOf(
                text(""),
                text("Качество  ").append(text("${drink.quality}/10", quality)),
                effect,
            ))
            val tags = meta.persistentDataContainer
            tags.set(drinkKey, PersistentDataType.STRING, encode(drink))
            if (!crafted) tags.set(sample, PersistentDataType.BYTE, 1)
            // ARC, ArcOrigin and Denizen test the key. A string is distinct from BreweryX's binary records.
            tags.set(compatibility, PersistentDataType.STRING, MARKER)
        }
        return bottle
    }

    fun read(stack: ItemStack): BrewDrink? {
        if (stack.type != Material.POTION || stack.amount <= 0) return null
        val meta = stack.itemMeta as? PotionMeta ?: return null
        val tags = meta.persistentDataContainer
        if (!tags.has(drinkKey)) return LegacyBrew.read(stack)
        if (!tags.has(drinkKey, PersistentDataType.STRING) || !tags.has(compatibility, PersistentDataType.STRING)) return null
        if (tags.get(compatibility, PersistentDataType.STRING) != MARKER) return null
        if (tags.has(sample) && (!tags.has(sample, PersistentDataType.BYTE) ||
                tags.get(sample, PersistentDataType.BYTE) != 1.toByte())) return null
        val raw = tags.get(drinkKey, PersistentDataType.STRING) ?: return null
        val parts = raw.split(':', limit = 4)
        if (parts.size != 3 || parts[0] != "1") return null
        val recipe = BrewRecipe.find(parts[1]) ?: return null
        val quality = parts[2].toIntOrNull()?.takeIf { it in 1..10 } ?: return null
        val drink = BrewDrink(recipe, quality)
        if (raw != encode(drink) || meta.basePotionType != PotionType.MUNDANE ||
            meta.hasCustomEffects() || meta.color?.asRGB() != recipe.color) return null
        val name = meta.customName() ?: return null
        return drink.takeIf { PlainTextComponentSerializer.plainText().serialize(name) == title(drink) }
    }

    private fun encode(drink: BrewDrink) = "1:${drink.recipe.id}:${drink.quality}"

    // Joe classifies the displayed name. Preserve the old recipe's single names, unrecognised
    // first variants (Poor Cidre / Mezcal) and premium middle variant (Golden Vodka).
    private fun title(drink: BrewDrink): String {
        val recipe = drink.recipe
        val base = recipe.title
        if (recipe.alcohol <= 0 || recipe == BrewRecipe.WINE) return base
        if (drink.quality <= 3) return when (recipe) {
            BrewRecipe.CIDRE -> "Яблочное сусло"
            BrewRecipe.TEQUILA -> "Мескаль"
            BrewRecipe.AP_MEAD, BrewRecipe.SHROOM_VODKA, BrewRecipe.EGGNOG -> base
            BrewRecipe.BEER, BrewRecipe.WHEATBEER, BrewRecipe.DARKBEER, BrewRecipe.CHERRY -> "Кислое ${base.lowercase()}"
            BrewRecipe.MEAD -> "Кислая медовуха"
            BrewRecipe.VODKA, BrewRecipe.G_VODKA -> "Горькая ${base.lowercase()}"
            else -> "Горький ${base.lowercase()}"
        }
        if (recipe == BrewRecipe.G_VODKA) return if (drink.quality >= 8) "Искристая золотая водка" else "Золотая водка"
        if (drink.quality < 8) return base
        return when (recipe) {
            BrewRecipe.TEQUILA -> "Выдержанная текила"
            BrewRecipe.MEAD -> "Золотая медовуха"
            BrewRecipe.AP_MEAD -> "Золотая яблочная медовуха"
            BrewRecipe.VODKA -> "Русская водка"
            BrewRecipe.SHROOM_VODKA -> "Светящаяся грибная водка"
            BrewRecipe.WHEATBEER, BrewRecipe.BEER, BrewRecipe.DARKBEER, BrewRecipe.CHERRY -> "Отличное ${base.lowercase()}"
            else -> "Отличный ${base.lowercase()}"
        }
    }

    private fun text(value: String, rgb: Int = 0xb8b8b8) = Component.text(value, TextColor.color(rgb))
        .decoration(TextDecoration.ITALIC, false)

    // Protect both generations without decoding historical binary payloads on every inventory click.
    private fun marked(item: ItemStack?): Boolean {
        if (item?.type != Material.POTION) return false
        val tags = item.itemMeta.persistentDataContainer
        return tags.has(drinkKey) || tags.has(compatibility) || tags.has(legacy)
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    fun brew(event: BrewEvent) {
        if (event.contents.contents.any(::marked)) event.isCancelled = true
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    fun transfer(event: InventoryMoveItemEvent) {
        if ((event.destination.type == InventoryType.BREWING || event.destination.type == InventoryType.CRAFTER) &&
            marked(event.item)) event.isCancelled = true
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    fun insert(event: InventoryClickEvent) {
        val stand = event.view.topInventory
        if (stand.type != InventoryType.BREWING) return
        val intoStand = event.rawSlot in 0 until stand.size
        val incoming = when {
            event.action == InventoryAction.MOVE_TO_OTHER_INVENTORY && !intoStand -> event.currentItem
            !intoStand -> return
            event.hotbarButton in 0..8 -> event.whoClicked.inventory.getItem(event.hotbarButton)
            event.click == ClickType.SWAP_OFFHAND -> event.whoClicked.inventory.itemInOffHand
            else -> event.cursor
        }
        if (marked(incoming)) event.isCancelled = true
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    fun drag(event: InventoryDragEvent) {
        val stand = event.view.topInventory
        if (stand.type == InventoryType.BREWING && event.rawSlots.any { it in 0 until stand.size } &&
            marked(event.oldCursor)) event.isCancelled = true
    }

    @EventHandler(priority = EventPriority.HIGHEST)
    fun prepare(event: PrepareItemCraftEvent) {
        if (event.inventory.matrix.any(::marked)) event.inventory.result = null
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    fun craft(event: CraftItemEvent) {
        if (event.inventory.matrix.any(::marked)) event.isCancelled = true
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    fun automatic(event: CrafterCraftEvent) {
        val crafter = event.block.state as? Crafter ?: return
        if (crafter.inventory.contents.any(::marked)) event.isCancelled = true
    }

    @EventHandler(priority = EventPriority.HIGHEST)
    fun rename(event: PrepareAnvilEvent) {
        if (marked(event.inventory.getItem(0)) || marked(event.inventory.getItem(1))) event.result = null
    }

    @EventHandler(priority = EventPriority.HIGHEST)
    fun grind(event: PrepareGrindstoneEvent) {
        if (marked(event.inventory.getItem(0)) || marked(event.inventory.getItem(1))) event.result = null
    }
}
