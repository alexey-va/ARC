package ru.arc.hooks.zauction

import fr.maxlego08.zauctionhouse.api.AuctionPlugin
import fr.maxlego08.zauctionhouse.api.cache.PlayerCacheKey
import fr.maxlego08.zauctionhouse.api.item.ItemStatus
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
    private var prepared: Pair<SupplyLot, ItemStack>? = null
    private val unavailable = mutableSetOf<SpecialOffer>()

    override fun verifySeller(): CompletableFuture<Boolean> {
        val storage = plugin.storageManager
        // Name lookup is ambiguous for migrated accounts. Verify the pinned UUID on the provider's worker.
        return CompletableFuture.supplyAsync({ storage.getPlayerName(seller.id) == seller.name }, plugin.executorService)
    }

    private fun economy() = requireNotNull(plugin.economyManager.getDefaultEconomy(ItemType.AUCTION)).also {
        check(it.name == "vault" && it.isAutoClaim && !it.mustBeOnline())
    }

    override fun snapshot(): MarketStock {
        check(ARC.instance.runtimeState() == "ready" && ARC.serverName == "spawn")
        check(plugin.isEnabled && plugin.configuration.serverName == "spawn")
        // In zAuctionHouseRedis 3.0.5 even ClusterUnavailableBridge reports isDistributed=true.
        check(plugin.auctionClusterBridge.javaClass.name == "fr.maxlego08.zauctionhouse.redis.RedisAuctionClusterBridge")
        val listed = plugin.auctionManager.getItems(StorageType.LISTED)
        // The entire LISTED collection counts, including lots reserved on a confirmation screen.
        if (listed.size > STOCK_TARGET) return MarketStock(listed.size, emptySet())
        val occupied = mutableSetOf<Material>()
        val specialties = mutableSetOf<Specialty>()
        for (item in listed) {
            if (item !is AuctionItem) continue
            for (stack in item.itemStacks) {
                val offer = SpecialOffer.identify(stack)
                if (offer == null) occupied.add(stack.type) else specialties.add(offer.kind)
            }
        }
        return MarketStock(listed.size, occupied, specialties)
    }

    override fun isAllowed(lot: SupplyLot): Boolean {
        // The preflight, return receipt and final reservation must see the same book odds.
        val staged = prepared?.takeIf { it.first == lot }?.second
        prepared = null
        val currency = economy()
        val min = currency.getMinPrice(ItemType.AUCTION)
        val max = currency.getMaxPrice(ItemType.AUCTION)
        if (lot.coins.toBigDecimal() !in min..max) return false
        val special = lot.offer
        val stack = staged ?: if (special == null) lot.stack() else {
            val result = runCatching { special.create() }
            val native = result.getOrNull()
            if (native == null) {
                if (unavailable.add(special)) warn("Auction product unavailable key={} reason={}", special.key,
                    result.exceptionOrNull()?.javaClass?.simpleName ?: "missing or restricted item")
                return false
            }
            unavailable.remove(special)
            native
        }
        if (!plugin.itemRuleManager.isAllowed(stack)) return false
        prepared = lot to stack
        return true
    }

    private fun matches(item: AuctionItem, exchange: StockExchange) =
        item.id == exchange.id && item.sellerUniqueId == seller.id && item.sellerName == seller.name &&
            item.serverName == "spawn" && item.buyerUniqueId == null &&
            item.createdAt.time / 1000 == exchange.createdAt && item.economyName == "vault" &&
            item.price.compareTo(exchange.original.coins.toBigDecimal()) == 0 &&
            item.itemStacks.singleOrNull() == exchange.original.stack()

    override fun retire(exchange: StockExchange): Boolean {
        val manager = plugin.auctionManager
        val item = manager.getItems(StorageType.LISTED).singleOrNull { it.id == exchange.id } as? AuctionItem
            ?: return false
        if (item.status != ItemStatus.AVAILABLE || !item.isActivelyListed || !matches(item, exchange)) return false
        // 4.0.1.6 locks and re-reads AVAILABLE and the buyer in the shared database.
        // Completion is asynchronous. Never treat a missing listing as a successful return.
        manager.expireService.processExpiredItem(item, StorageType.LISTED)
        return true
    }

    override fun returned(exchange: StockExchange): Boolean {
        val manager = plugin.auctionManager
        if (manager.getItems(StorageType.LISTED).any { it.id == exchange.id }) return false
        val item = manager.getItems(StorageType.EXPIRED).singleOrNull { it.id == exchange.id } as? AuctionItem
        return item != null && item.status in setOf(ItemStatus.REMOVED, ItemStatus.AVAILABLE) && matches(item, exchange)
    }

    override fun list(lot: SupplyLot, expiresAt: Long): CompletableFuture<Int> {
        val token = hookTasks.token()
        val storage = plugin.storageManager
        val expected = checkNotNull(prepared?.takeIf { it.first == lot }).second
        prepared = null
        val stored = storage.createAuctionItem(
            seller.id, seller.name, lot.coins.toBigDecimal(), expiresAt, listOf(expected.clone()), economy(),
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
                    check(saved.itemStacks.singleOrNull() == expected) { "stack" }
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

internal fun SupplyLot.stack(): ItemStack {
    require(offer == null) { "A custom product requires its native factory" }
    return ItemStack(type, count).also { stack ->
        if (type == Material.FIREWORK_ROCKET) {
            val meta = stack.itemMeta as FireworkMeta
            meta.power = 1
            stack.itemMeta = meta
        }
    }
}
