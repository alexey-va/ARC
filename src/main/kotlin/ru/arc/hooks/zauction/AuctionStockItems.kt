package ru.arc.hooks.zauction

import dev.lone.itemsadder.api.CustomStack
import org.bukkit.Bukkit
import org.bukkit.Material
import org.bukkit.NamespacedKey
import org.bukkit.inventory.ItemStack
import org.bukkit.persistence.PersistentDataType
import ru.arc.contracts.api.ArcContractTrophyMarkers
import ru.arc.itemcatalog.BukkitItemsAdderCatalogGateway
import ru.arc.survival.SurvivalSoulbind
import ru.arc.travelanchors.TravelAnchorsModule
import ru.arc.treasure.core.Treasure
import ru.arc.treasure.core.Treasures
import ru.arc.treasure.core.rewardPrototype
import ru.arc.weaving.Cabinet

internal object AuctionStockItems {
    private val drawerItem = NamespacedKey("arcdrawers", "item")
    private val anchorItem = NamespacedKey("arc", "travel_anchor_item")
    private val restrictedKeys = setOf(
        NamespacedKey("arc", "travel_anchor_name"),
        NamespacedKey("arc", "travel_anchor_public"),
        NamespacedKey("arc", "travel_anchor_staff"),
    )
    private val restrictionWords = setOf(
        "owner", "owners", "owneruuid", "owned", "bound", "soulbind", "soulbound",
        "event", "match", "shared", "temp", "temporary", "expiry", "expiration", "expires",
        "untradeable", "untradable", "nontransferable", "borrowed", "loaned", "preview",
    )

    fun create(key: String): ItemStack? {
        if (!Bukkit.isPrimaryThread()) return null
        val stack = when (key) {
            "gold_guns:gold_five_seven", "gold_guns:gold_g36",
            "gold_guns:gold_vss_vintorez", "gold_guns:gold_mcmillan_new" -> goldGun(key)

            "lootbox_weapons:storm_bow", "lootbox_weapons:dawn_blade",
            "lootbox_weapons:ember_axe", "lootbox_weapons:eclipse_blade" -> treasureWeapon(key.substringAfter(':'))

            "arc:library_cabinet", "arc:tea_cabinet", "arc:herbalist_cabinet",
            "arc:reliquary_cabinet", "arc:gramophone_cabinet", "arc:clock_cabinet" -> Cabinet.byId(key)?.item()

            "arcdrawers:drawer_1", "arcdrawers:drawer_2", "arcdrawers:drawer_4" ->
                drawer(key.substringAfter(':'), Material.BARREL)

            "arcdrawers:controller" -> drawer("controller", Material.BLAST_FURNACE)
            "arc:travel_anchor" -> TravelAnchorsModule.createTradeAnchorPair()?.takeIf {
                it.amount == 2 && it.persistentDataContainer.has(anchorItem, PersistentDataType.BYTE)
            }
            else -> null
        }
        return stack?.takeIf(::isTransferable)
    }

    fun isTransferable(stack: ItemStack): Boolean {
        if (!Bukkit.isPrimaryThread() || stack.isEmpty) return false
        if (SurvivalSoulbind.hasSoulbind(stack) || ArcContractTrophyMarkers.isBound(stack)) return false
        return stack.persistentDataContainer.keys.none { key ->
            key in restrictedKeys || key.key.split('_', '-', '.', '/').any(restrictionWords::contains)
        }
    }

    private fun goldGun(id: String): ItemStack? {
        if (!Bukkit.getPluginManager().isPluginEnabled("ArcEvents")) return null
        return itemsAdderStack(id)
    }

    fun furniture(offer: SpecialOffer): ItemStack? {
        if (offer.kind != Specialty.SEAT && offer.kind != Specialty.FURNITURE && offer.kind != Specialty.OUTDOOR) return null
        return itemsAdderStack(offer.key)
    }

    private fun itemsAdderStack(id: String): ItemStack? {
        val itemsAdder = Bukkit.getPluginManager().getPlugin("ItemsAdder") ?: return null
        val stack = BukkitItemsAdderCatalogGateway(itemsAdder).itemStack(id) ?: return null
        return stack.takeIf { it.type == Material.PAPER && it.amount == 1 && CustomStack.byItemStack(it)?.namespacedID == id }
    }

    private fun treasureWeapon(id: String): ItemStack? {
        if (Treasures.loadedPools() == null) return null
        val treasure = Treasures.getPool("lootbox_weapons")?.findById(id) as? Treasure.Item ?: return null
        if (treasure.min != 1 || treasure.max != 1) return null
        val stack = treasure.rewardPrototype().clone()
        if (stack.isEmpty) return null
        val meta = stack.itemMeta ?: return null
        if ((!meta.hasCustomName() && !meta.hasItemName()) ||
            (!meta.hasItemModel() && !meta.hasCustomModelDataComponent()) || !meta.hasEnchants()
        ) return null
        return stack.apply { amount = 1 }
    }

    private fun drawer(id: String, material: Material): ItemStack? {
        if (!Bukkit.getPluginManager().isPluginEnabled("ArcDrawers")) return null
        val stack = Bukkit.getRecipe(NamespacedKey("arcdrawers", id))?.result?.clone() ?: return null
        if (stack.type != material || stack.amount != 1) return null
        val data = stack.persistentDataContainer
        return stack.takeIf {
            data.has(drawerItem, PersistentDataType.STRING) && data.get(drawerItem, PersistentDataType.STRING) == id
        }
    }
}
