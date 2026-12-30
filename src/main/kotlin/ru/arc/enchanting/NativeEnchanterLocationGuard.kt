package ru.arc.enchanting

import org.bukkit.entity.Player
import org.bukkit.event.EventHandler
import org.bukkit.event.EventPriority
import org.bukkit.event.Listener
import org.bukkit.event.inventory.InventoryClickEvent
import org.bukkit.event.inventory.InventoryOpenEvent
import org.bukkit.inventory.Inventory
import org.bukkit.plugin.Plugin
import java.lang.reflect.Modifier
import java.util.UUID

/** Both verified seller and confirmation handlers ignore cancelled clicks. */
internal fun interface SellerInventory {
    fun matches(player: Player, inventory: Inventory): Boolean
    fun forgetCancelledOpen(player: Player, inventory: Inventory) {}
}

internal fun sellerHolders(holders: Set<Class<*>>): SellerInventory = SellerInventory { _, inventory ->
    inventory.getHolder(false)?.let { it.javaClass in holders } == true
}

internal fun sellerMaps(
    seller: MutableMap<UUID, Inventory>,
    confirmation: MutableMap<UUID, Inventory>,
): SellerInventory = object : SellerInventory {
    // Paper can wrap the same inventory twice. Match the native handlers' equals check.
    override fun matches(player: Player, inventory: Inventory): Boolean =
        inventory == seller[player.uniqueId] || inventory == confirmation[player.uniqueId]

    override fun forgetCancelledOpen(player: Player, inventory: Inventory) {
        // AE stores the view before openInventory. A cancelled open has no matching close event.
        seller.remove(player.uniqueId, inventory)
        confirmation.remove(player.uniqueId, inventory)
    }
}

internal fun nativeSellerInventory(loader: ClassLoader, version: String): SellerInventory {
    require(isVerifiedAdvancedEnchantments(version)) { "Unverified AE seller inventory contract: $version" }
    fun type(name: String) = Class.forName("net.advancedplugins.ae.features.enchanter.$name", false, loader)
    if (version == "9.24.15") {
        return sellerHolders(setOf(type("Enchanter\$Holder"), type("ConfirmInventory\$ConfirmInvHolder")))
    }
    // 9.25.1 creates both inventories with null holders. Both final maps are populated
    // before openInventory. AE owns their entries, including cleanup on close.
    val shops = type("Enchanter").getMethod("getInventoryMap")
    val confirmations = type("ConfirmInventory").getDeclaredField("inventoryMap")
    check(Modifier.isStatic(shops.modifiers) && shops.returnType == Map::class.java)
    check(Modifier.isStatic(confirmations.modifiers) && Modifier.isFinal(confirmations.modifiers) &&
        confirmations.type == Map::class.java && confirmations.trySetAccessible())
    @Suppress("UNCHECKED_CAST")
    return sellerMaps(shops.invoke(null) as MutableMap<UUID, Inventory>, confirmations.get(null) as MutableMap<UUID, Inventory>)
}

/** Also catches direct AE calls (e.g. admin open-for-player) which bypass the command map. */
internal class NativeEnchanterLocationGuard(
    private val seller: SellerInventory,
    private val redirect: (Player) -> Unit,
) : Listener {
    constructor(provider: Plugin, redirect: (Player) -> Unit) :
        this(nativeSellerInventory(provider.javaClass.classLoader, provider.description.version), redirect)

    @EventHandler(priority = EventPriority.LOWEST, ignoreCancelled = true)
    fun onOpen(event: InventoryOpenEvent) {
        val player = event.player as? Player ?: return
        if (!seller.matches(player, event.inventory)) return
        event.isCancelled = true
        seller.forgetCancelledOpen(player, event.inventory)
        redirect(player)
    }

    @EventHandler(priority = EventPriority.LOWEST, ignoreCancelled = true)
    fun onClick(event: InventoryClickEvent) {
        val player = event.whoClicked as? Player ?: return
        if (seller.matches(player, event.view.topInventory)) event.isCancelled = true
    }
}
