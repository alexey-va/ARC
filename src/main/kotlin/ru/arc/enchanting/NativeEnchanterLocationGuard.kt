package ru.arc.enchanting

import org.bukkit.entity.Player
import org.bukkit.event.EventHandler
import org.bukkit.event.EventPriority
import org.bukkit.event.Listener
import org.bukkit.event.inventory.InventoryClickEvent
import org.bukkit.event.inventory.InventoryOpenEvent
import org.bukkit.inventory.Inventory
import org.bukkit.plugin.Plugin
import ru.arc.ARC
import java.lang.reflect.Modifier

/** Both verified seller and confirmation handlers ignore cancelled clicks. */
internal typealias SellerInventory = (Player, Inventory) -> Boolean

internal fun sellerHolders(holders: Set<Class<*>>): SellerInventory = { _, inventory ->
    inventory.getHolder(false)?.let { it.javaClass in holders } == true
}

internal fun sellerMaps(seller: Map<*, *>, confirmation: Map<*, *>): SellerInventory = { player, inventory ->
    // Paper can wrap the same inventory twice. Match the native handlers' equals check.
    inventory == seller[player.uniqueId] || inventory == confirmation[player.uniqueId]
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
    return sellerMaps(shops.invoke(null) as Map<*, *>, confirmations.get(null) as Map<*, *>)
}

internal class NativeEnchanterLocationGuard(
    private val config: EnchantingConfig,
    private val matches: SellerInventory,
    private val serverName: () -> String = { ARC.serverName.orEmpty() },
) : Listener {
    constructor(provider: Plugin, config: EnchantingConfig) :
        this(config, nativeSellerInventory(provider.javaClass.classLoader, provider.description.version))

    @EventHandler(priority = EventPriority.LOWEST, ignoreCancelled = true)
    fun onOpen(event: InventoryOpenEvent) {
        val player = event.player as? Player ?: return
        if (blocked(player, event.inventory)) {
            event.isCancelled = true
            player.sendMessage(config.text("shop.messages.spawn-only"))
        }
    }

    @EventHandler(priority = EventPriority.LOWEST, ignoreCancelled = true)
    fun onClick(event: InventoryClickEvent) {
        val player = event.whoClicked as? Player ?: return
        if (blocked(player, event.view.topInventory)) {
            event.isCancelled = true
            player.sendMessage(config.text("shop.messages.spawn-only"))
        }
    }

    private fun blocked(player: Player, inventory: Inventory): Boolean =
        matches(player, inventory) &&
            (serverName() != config.shopServerName || player.world.name != config.shopWorldName)
}
