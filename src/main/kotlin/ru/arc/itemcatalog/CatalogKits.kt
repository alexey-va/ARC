package ru.arc.itemcatalog

import dev.lone.itemsadder.api.CustomStack
import org.bukkit.Bukkit
import org.bukkit.Material
import org.bukkit.NamespacedKey
import org.bukkit.inventory.ItemStack
import org.bukkit.persistence.PersistentDataType
import ru.arc.backpacks.BackpackDesign
import ru.arc.backpacks.BackpacksModule
import ru.arc.itemcatalog.RewardCatalogSource.Kit

/** Resolve a complete native kit on the Paper thread before the crate journal freezes it. */
internal object CatalogKits {
    private val drawerItem = NamespacedKey("arcdrawers", "item")
    private val diskHeader = NamespacedKey("arcdrawers", "disk_header")
    private val storage = mapOf(
        "storage_disk" to Material.MUSIC_DISC_OTHERSIDE,
        "disk_rack" to Material.DROPPER,
        "controller" to Material.BLAST_FURNACE,
    )
    private val garden = mapOf("watering_can_1" to 1, "dry_pot" to 4, "tomato_seeds" to 2, "corn_seeds" to 2)

    fun resolve(kit: Kit, grant: Boolean): List<ItemStack>? = when (kit) {
        Kit.DISK_STORAGE -> diskStorage { Bukkit.getRecipe(it)?.result }
        Kit.GARDENER -> gardener { CustomStack.getInstance(it)?.itemStack }
        Kit.BACKPACK_HIKER -> backpack(BackpackDesign.HIKER, grant)
        Kit.BACKPACK_MIMIC -> backpack(BackpackDesign.MIMIC, grant)
        Kit.BACKPACK_HARVEST -> backpack(BackpackDesign.HARVEST, grant)
    }

    private fun backpack(design: BackpackDesign, grant: Boolean): List<ItemStack>? =
        BackpacksModule.activeItems?.starter(preview = !grant, design = design)?.let(::listOf)

    // The recipe owns the empty disk header and the removed jukebox component.
    internal fun diskStorage(recipe: (NamespacedKey) -> ItemStack?): List<ItemStack>? {
        return storage.map { (id, material) ->
            val item = recipe(NamespacedKey("arcdrawers", id)) ?: return null
            val data = item.persistentDataContainer
            if (item.type != material || item.amount != 1 || data.get(drawerItem, PersistentDataType.STRING) != id) return null
            if (id == "storage_disk") {
                if (data.get(diskHeader, PersistentDataType.BYTE_ARRAY)?.isNotEmpty() != true) return null
                if (data.keys.any { it.namespace == "arcdrawers" && it.key.startsWith("disk_sample_") }) return null
            }
            item.clone()
        }
    }

    internal fun gardener(model: (String) -> ItemStack?): List<ItemStack>? {
        return garden.map { (id, amount) ->
            val item = model("customcrops:$id") ?: return null
            if (item.isEmpty || item.maxStackSize < amount) return null
            item.clone().also { it.amount = amount }
        }
    }
}
