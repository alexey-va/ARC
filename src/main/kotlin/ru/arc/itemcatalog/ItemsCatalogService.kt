package ru.arc.itemcatalog

import dev.lone.itemsadder.api.Events.ItemsAdderLoadDataEvent
import org.bukkit.Bukkit
import org.bukkit.event.EventHandler
import org.bukkit.event.HandlerList
import org.bukkit.event.Listener
import org.bukkit.plugin.Plugin
import ru.arc.util.Logging.info
import ru.arc.util.Logging.warn
import java.util.concurrent.Executors
import java.util.concurrent.ThreadFactory
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference

class ItemsCatalogService(
    private val plugin: Plugin,
    @Volatile private var settings: ItemsCatalogSettings,
    val gateway: ItemsAdderCatalogGateway,
    private val scanner: ItemsAdderCategoryScanner = ItemsAdderCategoryScanner(),
) {
    private class Edition(val catalog: ItemsCatalogSnapshot?)
    private val edition = AtomicReference(Edition(null))
    private val refreshRequested = AtomicBoolean(false)
    private val refreshRunning = AtomicBoolean(false)
    private val closed = AtomicBoolean(false)
    private val executor = Executors.newSingleThreadExecutor(CatalogThreadFactory)
    private val listener = ItemsCatalogItemsAdderListener { requestRefresh("itemsadder-load") }

    fun start() {
        Bukkit.getPluginManager().registerEvents(listener, plugin)
        requestRefresh("startup")
    }

    fun currentSnapshot(): ItemsCatalogSnapshot? = edition.get().catalog

    fun reconfigure(newSettings: ItemsCatalogSettings) {
        settings = newSettings
        requestRefresh("arc-reload")
    }

    fun requestRefresh(reason: String) {
        if (closed.get()) return
        // Keep ordinary browsing available, but never let a failed or superseded reload
        // approve a weave at the previous prices. A fresh identity also protects the first scan.
        edition.updateAndGet { Edition(it.catalog?.copy(furnitureRecipes = emptyMap())) }
        refreshRequested.set(true)
        if (!refreshRunning.compareAndSet(false, true)) return
        try {
            executor.execute { drainRefreshes(reason) }
        } catch (_: RuntimeException) {
            refreshRunning.set(false)
        }
    }

    fun shutdown() {
        if (!closed.compareAndSet(false, true)) return
        HandlerList.unregisterAll(listener)
        executor.shutdownNow()
        edition.set(Edition(null))
    }

    private fun drainRefreshes(initialReason: String) {
        var reason = initialReason
        while (!closed.get()) {
            refreshRequested.set(false)
            rebuild(reason)
            reason = "coalesced-refresh"
            if (refreshRequested.get()) continue
            refreshRunning.set(false)
            if (!refreshRequested.get() || !refreshRunning.compareAndSet(false, true)) return
        }
        refreshRunning.set(false)
    }

    private fun rebuild(reason: String) {
        val started = edition.get()
        val activeSettings = settings
        if (!activeSettings.enabled || !gateway.available) return
        val contentsRoot = gateway.contentsRoot()
        if (contentsRoot == null) {
            warn("Items catalog refresh skipped because the ItemsAdder contents root is unavailable")
            return
        }

        val registry =
            try {
                gateway.registeredItemIds()
            } catch (_: Exception) {
                warn("Items catalog refresh skipped because the ItemsAdder registry is not ready")
                return
            }
        if (registry.isEmpty() && started.catalog == null) {
            info("Items catalog is waiting for ItemsAdder data")
            return
        }

        val scan =
            try {
                scanner.scan(contentsRoot, activeSettings.furnitureNamespaces)
            } catch (_: Exception) {
                warn("Items catalog refresh failed while reading ItemsAdder categories; previous item list retained")
                return
            }
        val plan =
            try {
                ItemsCatalogPlanner.plan(
                    scan.categories,
                    registry,
                    activeSettings.groups,
                    activeSettings.hiddenCategoryIds,
                    activeSettings.hiddenItemPatterns,
                    scan.recipeResultItemIds,
                )
            } catch (_: Exception) {
                warn("Items catalog refresh failed while planning categories; previous item list retained")
                return
            }
        val published =
            plan.snapshot.copy(
                issues = (scan.issues + plan.snapshot.issues).distinct(),
                furnitureRecipes = filterFurnitureRecipes(
                    scan.furnitureRecipes, plan.snapshot.registryItemIds,
                    includeCabinets = activeSettings.homeLoom && "furnituresplus" in activeSettings.furnitureNamespaces,
                ),
            )
        if (closed.get() || activeSettings !== settings) return
        if (!edition.compareAndSet(started, Edition(published))) return
        info(
            "Items catalog refreshed from {} file(s): {} item(s), {} recipe result(s), {} furniture pattern(s), {} category(ies), {} group(s), {} issue(s); reason={}",
            scan.scannedFiles,
            published.registryItemIds.size,
            published.recipeResultItemIds.size,
            published.furnitureRecipes.size,
            published.categoryCount,
            published.groups.size,
            published.issues.size,
            reason,
        )
    }

    private object CatalogThreadFactory : ThreadFactory {
        override fun newThread(task: Runnable): Thread =
            Thread(task, "ARC-ItemsCatalog-Indexer").apply { isDaemon = true }
    }
}

private class ItemsCatalogItemsAdderListener(
    private val loaded: () -> Unit,
) : Listener {
    @EventHandler
    fun onItemsAdderLoaded(@Suppress("UNUSED_PARAMETER") event: ItemsAdderLoadDataEvent) {
        loaded()
    }
}
