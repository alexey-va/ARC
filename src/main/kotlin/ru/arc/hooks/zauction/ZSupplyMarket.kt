package ru.arc.hooks.zauction

import fr.maxlego08.zauctionhouse.api.AuctionPlugin
import fr.maxlego08.zauctionhouse.api.cache.PlayerCacheKey
import fr.maxlego08.zauctionhouse.api.item.ItemType
import fr.maxlego08.zauctionhouse.api.item.StorageType
import fr.maxlego08.zauctionhouse.api.item.items.AuctionItem
import org.bukkit.Material
import org.bukkit.inventory.ItemStack
import org.bukkit.inventory.meta.FireworkMeta
import ru.arc.ARC
import ru.arc.core.LifecycleTaskScope
import ru.arc.util.Logging.warn
import java.util.concurrent.CancellationException
import java.util.concurrent.CompletableFuture
import java.util.concurrent.TimeUnit

/** Uses the native administrative listing path. Player sales, payments and expiry remain vendor-owned. */
internal class ZSupplyMarket(
    private val plugin: AuctionPlugin,
    private val seller: AuctionSeller,
    private val hookTasks: LifecycleTaskScope,
) : SupplyMarket {
    override fun verifySeller(): CompletableFuture<Boolean> {
        val storage = plugin.storageManager
        // Name lookup is ambiguous for migrated accounts. Verify the pinned UUID on the provider's worker.
        return CompletableFuture.supplyAsync({ storage.getPlayerName(seller.id) == seller.name }, plugin.executorService)
    }

    private fun economy() = requireNotNull(plugin.economyManager.getDefaultEconomy(ItemType.AUCTION)).also {
        check(it.name == "vault" && it.isAutoClaim && !it.mustBeOnline())
    }

    override fun available(): List<SupplyLot> {
        check(ARC.instance.runtimeState() == "ready" && ARC.serverName == "spawn")
        check(plugin.isEnabled && plugin.configuration.serverName == "spawn")
        // In zAuctionHouseRedis 3.0.5 even ClusterUnavailableBridge reports isDistributed=true.
        check(plugin.auctionClusterBridge.javaClass.name == "fr.maxlego08.zauctionhouse.redis.RedisAuctionClusterBridge")
        val listed = plugin.auctionManager.getItems(StorageType.LISTED)
        // The entire LISTED collection counts, including lots reserved on a confirmation screen.
        if (listed.size > 512) return emptyList()
        val sellerListings = listed.count { it.sellerUniqueId == seller.id }
        val occupied = mutableSetOf<Material>()
        for (item in listed) {
            if (item !is AuctionItem) continue
            for (stack in item.itemStacks) occupied.add(stack.type)
        }
        val currency = economy()
        val min = currency.getMinPrice(ItemType.AUCTION)
        val max = currency.getMaxPrice(ItemType.AUCTION)
        return SupplyLot.missing(sellerListings, occupied).filter { lot ->
            lot.coins.toBigDecimal() in min..max && plugin.itemRuleManager.isAllowed(lot.stack())
        }
    }

    override fun list(lot: SupplyLot, expiresAt: Long): CompletableFuture<Int> {
        val token = hookTasks.token()
        val storage = plugin.storageManager
        val stored = storage.createAuctionItem(
            seller.id, seller.name, lot.coins.toBigDecimal(), expiresAt, listOf(lot.stack()), economy(),
        )
        // 4.0.1.6 inserts the listing and the stack separately. A positive ID alone is not a receipt.
        return stored.thenCompose { created ->
            val id = created.id
            check(id > 0 && created.sellerUniqueId == seller.id)
            readStoredLot { storage.selectItem(id) }.thenCompose { saved ->
                hookTasks.callSync(token) {
                    check(plugin.isEnabled && saved is AuctionItem && saved.id == id && saved.isActivelyListed) { "listing status" }
                    check(saved.sellerUniqueId == seller.id && saved.sellerName == seller.name) { "seller" }
                    check(saved.economyName == "vault" && saved.price.compareTo(lot.coins.toBigDecimal()) == 0) { "price" }
                    check(kotlin.math.abs(saved.expiredAt.time - expiresAt) < 1_000) { "expiration" }
                    check(saved.itemStacks.singleOrNull() == lot.stack()) { "stack" }
                    announce(saved)
                }.thenCompose { it }
            }.whenComplete { _, failure ->
                if (failure != null) warn("Auction rotation could not confirm publication of id={}, check storage and cluster", id, failure)
            }
        }
    }

    private fun announce(item: AuctionItem): CompletableFuture<Int> {
        plugin.categoryManager.applyCategories(item)
        val manager = plugin.auctionManager
        manager.addItem(StorageType.LISTED, item)
        manager.clearPlayersCache(PlayerCacheKey.ITEMS_LISTED, PlayerCacheKey.ITEMS_SELLING, PlayerCacheKey.ITEMS_SEARCH)
        manager.updateListedItems(item, true, null)
        return plugin.auctionClusterBridge.notifyItemListed(item).thenApply { item.id }
    }
}

/** Only re-read the same ID. A lost receipt must never result in a second create. */
internal fun <T : Any> readStoredLot(read: () -> CompletableFuture<T?>): CompletableFuture<T> {
    fun attempt() = read().copy().orTimeout(5, TimeUnit.SECONDS)
    return attempt().handle { value, error ->
        if (error is CancellationException || error?.cause is CancellationException) throw error
        if (value != null) CompletableFuture.completedFuture(value) else attempt()
    }.thenCompose { it }.thenApply { checkNotNull(it) { "Missing auction item" } }
}

internal fun SupplyLot.stack(): ItemStack = ItemStack(type, count).also { stack ->
    if (type == Material.FIREWORK_ROCKET) {
        val meta = stack.itemMeta as FireworkMeta
        meta.power = 1
        stack.itemMeta = meta
    }
}
