package ru.arc.helpcenter

import net.william278.husksync.HuskSync
import net.william278.husksync.api.BukkitHuskSyncAPI
import net.william278.husksync.data.Data
import net.william278.husksync.data.Identifier
import net.william278.husksync.data.Serializer
import net.william278.husksync.data.UserDataHolder
import net.william278.husksync.event.BukkitSyncCompleteEvent
import net.william278.husksync.user.BukkitUser
import org.bukkit.entity.Player
import org.bukkit.event.EventHandler
import org.bukkit.event.EventPriority
import org.bukkit.event.HandlerList
import org.bukkit.event.Listener
import org.bukkit.event.player.PlayerJoinEvent
import org.bukkit.event.player.PlayerQuitEvent
import org.bukkit.event.world.WorldSaveEvent
import org.bukkit.plugin.Plugin
import java.util.UUID
import java.util.logging.Level

/**
 * One optional custom component in the existing inventory transfer. Only Paper callbacks
 * touch Rebar or a player. HuskSync's workers serialize immutable strings, never player PDC.
 */
internal class HuskPylonResearch(
    private val plugin: Plugin,
    private val sync: Plugin,
    private val spawn: Boolean,
    private val native: PylonResearchSource?,
    private val catalog: PylonSharedCatalog,
    private val api: BukkitHuskSyncAPI = BukkitHuskSyncAPI.getInstance(),
) : PylonResearchSource, Listener {
    private val ready = mutableMapOf<UUID, Player>()
    // HuskSync keeps the serializer and its values across ARC reloads. Use the same
    // stateless adapter in both directions so an old payload is never cast by a new loader.
    private val serializer = api.getDataSerializer(KEY).orElseGet {
        api.registerDataSerializer(KEY, Codec)
        Codec
    }

    init {
        plugin.server.pluginManager.registerEvents(this, plugin)
        for (player in plugin.server.onlinePlayers) {
            if (!api.getUser(player).isLocked) guarded(player) { attach(player) }
        }
    }

    // HuskSync 4.1 keeps a custom-data map by UUID even across reconnects. A missing
    // component in the new snapshot must not reuse the previous connection's wallet.
    @EventHandler(priority = EventPriority.LOWEST)
    fun joining(event: PlayerJoinEvent) {
        ready.remove(event.player.uniqueId)
        api.getUser(event.player).customDataStore.remove(KEY)
    }

    @EventHandler(priority = EventPriority.MONITOR)
    fun completed(event: BukkitSyncCompleteEvent) {
        val player = (event.user as? BukkitUser)?.player ?: return
        if (!player.isOnline || plugin.server.getPlayer(player.uniqueId) !== player) return
        guarded(player) { attach(player) }
    }

    private fun attach(player: Player) {
        // HuskSync releases its lock *after* the completion event, even for a new user.
        ready.remove(player.uniqueId)
        val raw = api.getUser(player).customDataStore[KEY]?.let(serializer::serialize)
        val previous = raw?.let(catalog::decode)
        val retired = if (raw != null && previous == null && raw != BLOCKED) {
            if (spawn) return
            catalog.superseded(raw) ?: return
        } else null
        if (spawn) {
            if (raw != BLOCKED) ready[player.uniqueId] = player
            return
        }
        if (native == null) return
        if (retired != null && retired.pending.isNotEmpty()) {
            player.sendMessage("Pylon · Каталог изменился. Проверьте незавершённые покупки и актуальные цены.")
        }
        if (previous != null && previous.pending.isNotEmpty()) {
            val current = native.snapshot(player) ?: return
            // Never assign the balance from the other server. Rebar rechecks current
            // ownership and price and discovers the recipes only on the first grant.
            val rejected = !allowed(player) || !catalog.matches(current) ||
                !settlePylonPurchases(previous, current) { id, cost -> native.learn(player, id, cost) }
            if (rejected) player.sendMessage("Pylon · Часть исследований не подтверждена. Проверьте баланс и цены в каталоге.")
        }
        if (capture(player)) ready[player.uniqueId] = player
    }

    // Quit is locked by HuskSync at LOWEST. Its LOCKSTEP snapshot is taken at MONITOR.
    // Include /rb, the loupe and research packs even if ARC's menu was never opened.
    @EventHandler(priority = EventPriority.HIGHEST)
    fun leaving(event: PlayerQuitEvent) {
        val player = event.player
        if (ready[player.uniqueId] !== player) return
        ready.remove(player.uniqueId)
        if (!spawn && sync.isEnabled) guarded(player) { capture(player) }
    }

    @EventHandler(priority = EventPriority.LOWEST)
    fun saving(event: WorldSaveEvent) {
        if (!spawn && sync.isEnabled) {
            for (player in event.world.players) if (available(player)) guarded(player) { capture(player) }
        }
    }

    fun close() {
        HandlerList.unregisterAll(this)
        if (!spawn && sync.isEnabled) ready.values.toList().forEach { player ->
            if (available(player)) guarded(player) { capture(player) }
        }
        ready.clear()
    }

    private fun capture(player: Player): Boolean {
        val snapshot = native?.snapshot(player)
        if (snapshot == null) {
            ready.remove(player.uniqueId)
            return false
        }
        val raw = if (allowed(player) && catalog.matches(snapshot)) catalog.encode(PylonProgress.from(snapshot)) else BLOCKED
        api.getUser(player).customDataStore[KEY] = serializer.deserialize(raw)
        return true
    }

    private inline fun guarded(player: Player, action: () -> Unit) {
        try {
            action()
        } catch (failure: Exception) {
            ready.remove(player.uniqueId)
            plugin.logger.log(Level.WARNING, "Could not synchronize Pylon research", failure)
        } catch (failure: LinkageError) {
            ready.remove(player.uniqueId)
            plugin.logger.log(Level.SEVERE, "Incompatible Pylon research API", failure)
        }
    }

    private fun available(player: Player) = sync.isEnabled && player.isOnline &&
        ready[player.uniqueId] === player && !api.getUser(player).isLocked

    private fun allowed(player: Player) =
        player.hasPermission(GUIDE) || spawn && !player.isPermissionSet(GUIDE)

    override fun unavailableReason(player: Player): String = when {
        !allowed(player) -> "У вас нет доступа к исследованиям Pylon."
        !sync.isEnabled -> "Синхронизация исследований временно недоступна."
        api.getUser(player).isLocked -> "Загружаем исследования. Попробуйте ещё раз через несколько секунд."
        else -> "Не удалось сверить исследования. Прогресс сохранён. Попробуйте зайти на Survival."
    }

    override fun snapshot(player: Player): PylonSnapshot? {
        if (!available(player) || !allowed(player)) return null
        if (!spawn) return native?.snapshot(player)
        val record = api.getUser(player).customDataStore[KEY] ?: return catalog.snapshot(null)
        val progress = catalog.decode(serializer.serialize(record)) ?: return null
        return catalog.snapshot(progress)
    }

    override fun learn(player: Player, id: String, expectedCost: Long): PylonLearnResult {
        if (!available(player) || !allowed(player)) return PylonLearnResult.UNAVAILABLE
        if (!spawn) {
            val result = native?.learn(player, id, expectedCost) ?: return PylonLearnResult.UNAVAILABLE
            if (result == PylonLearnResult.LEARNED) capture(player)
            return result
        }
        val store = api.getUser(player).customDataStore
        val progress = store[KEY]?.let(serializer::serialize)?.let(catalog::decode) ?: return PylonLearnResult.UNAVAILABLE
        val offer = catalog.entries[id] ?: return PylonLearnResult.CHANGED
        return progress.purchase(offer, expectedCost) { store[KEY] = serializer.deserialize(catalog.encode(it)) }
    }

    override fun icon(player: Player, itemId: String) =
        if (spawn) catalog.icon(itemId) else native?.icon(player, itemId)

    override fun preview(player: Player, itemId: String) =
        if (spawn) catalog.icon(itemId) else native?.preview(player, itemId)

    private class Payload(val raw: String) : Data {
        override fun apply(holder: UserDataHolder, plugin: HuskSync) {
            holder.customDataStore[KEY] = this
        }
    }

    private object Codec : Serializer<Data> {
        override fun serialize(value: Data): String = (value as Payload).raw
        override fun deserialize(value: String): Data = Payload(value)
    }

    private companion object {
        val KEY: Identifier = Identifier.from("arc", "pylon_research")
        const val GUIDE = "rebar.command.guide"
        const val BLOCKED = "1|unavailable"
    }
}
