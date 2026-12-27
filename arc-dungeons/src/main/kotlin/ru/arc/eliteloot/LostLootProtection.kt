package ru.arc.eliteloot

import com.destroystokyo.paper.event.entity.EntityAddToWorldEvent
import com.destroystokyo.paper.event.entity.EntityRemoveFromWorldEvent
import org.bukkit.NamespacedKey
import org.bukkit.entity.Item
import org.bukkit.event.EventHandler
import org.bukkit.event.EventPriority
import org.bukkit.event.Listener
import org.bukkit.event.entity.EntityPickupItemEvent
import org.bukkit.event.entity.ItemDespawnEvent
import org.bukkit.event.entity.ItemMergeEvent
import org.bukkit.event.inventory.InventoryPickupItemEvent
import org.bukkit.event.player.PlayerDropItemEvent
import org.bukkit.event.world.WorldUnloadEvent
import org.bukkit.persistence.PersistentDataType
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap

internal val lostLootManualKey = NamespacedKey("arc", "lost_loot_manual")
internal val lostLootCaptureKey = NamespacedKey("arc", "lost_loot_capture")
internal val lostLootSoulbindKey = NamespacedKey("elitemobs", "soulbind")
internal val lostLootSourceKey = NamespacedKey("elitemobs", "itemsource")
internal val lostLootCaseKey = NamespacedKey("arc", "dungeon_case_reward")

/**
 * Registered to the existing ArcCore host, not the disabling consumer. Its only retained state
 * is the last UUID index. Startup/failure/disable additionally holds bound native EliteMobs
 * drops; unrelated vanilla loot and deliberate player drops remain usable.
 */
internal class LostLootProtection(
    private var index: LostLootIndex = LostLootIndex(),
    private val observed: MutableMap<UUID, MutableSet<UUID>> = ConcurrentHashMap(),
) : Listener {
    private var unknown = true

    fun starting() { unknown = true }
    fun attach(ready: LostLootIndex) { index = ready; unknown = false }
    fun handoff(): LostLootProtection = LostLootProtection(index, observed)

    // Native-thread updates. Weakly consistent iterators may live across queue slices.
    // Grouping by world also covers an unload before the first post-reload slice.
    fun observed(world: UUID, id: UUID) {
        observed.getOrPut(world) { ConcurrentHashMap.newKeySet() }.add(id)
    }
    fun retired(world: UUID, id: UUID) {
        val items = observed[world] ?: return
        items.remove(id)
        if (items.isEmpty()) observed.remove(world)
    }
    fun observedIn(world: UUID): Set<UUID> = observed[world].orEmpty()
    fun observedIds() = observed.asSequence().flatMap { (world, ids) -> ids.asSequence().map { world to it } }.iterator()

    fun locked(item: Item): Boolean = index.get(item.uniqueId.toString()) != null ||
        item.persistentDataContainer.has(lostLootCaptureKey) || (unknown && nativeBoundOwner(item) != null)

    // The consumer listeners can be absent while the previous outbox drains.
    // Tags may arrive after the add event, so admit identities and classify later.
    @EventHandler(priority = EventPriority.MONITOR)
    fun added(event: EntityAddToWorldEvent) {
        if (!unknown) return
        val item = event.entity as? Item ?: return
        if (item.thrower == null && !item.persistentDataContainer.has(lostLootManualKey))
            observed(event.world.uid, item.uniqueId)
    }

    @EventHandler(priority = EventPriority.MONITOR)
    fun removed(event: EntityRemoveFromWorldEvent) {
        if (unknown && event.entity is Item) retired(event.world.uid, event.entity.uniqueId)
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    fun unloading(event: WorldUnloadEvent) {
        if (!unknown) return
        val world = event.world
        for (id in observedIn(world.uid)) {
            val item = world.getEntity(id) as? Item ?: continue
            if (item.world === world && item.isValid && !item.isDead && locked(item)) {
                event.isCancelled = true
                return
            }
        }
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    fun pickup(event: EntityPickupItemEvent) { if (locked(event.item)) event.isCancelled = true }
    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    fun hopper(event: InventoryPickupItemEvent) { if (locked(event.item)) event.isCancelled = true }
    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    fun merge(event: ItemMergeEvent) { if (locked(event.entity) || locked(event.target)) event.isCancelled = true }
    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = false)
    fun despawn(event: ItemDespawnEvent) { if (locked(event.entity)) event.isCancelled = true }
    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    fun manual(event: PlayerDropItemEvent) {
        event.itemDrop.persistentDataContainer.set(lostLootManualKey, PersistentDataType.BYTE, 1)
        if (unknown) retired(event.itemDrop.world.uid, event.itemDrop.uniqueId)
    }
}

/** Native namespace and canonical binding identify this feature even before EliteMobs is ready. */
internal fun nativeBoundOwner(item: Item): UUID? {
    if (item.thrower != null || item.persistentDataContainer.has(lostLootManualKey)) return null
    val data = item.itemStack.itemMeta?.persistentDataContainer ?: return null
    if (data.has(lostLootCaseKey) || data.get(lostLootSourceKey, PersistentDataType.STRING).isNullOrBlank()) return null
    return data.get(lostLootSoulbindKey, PersistentDataType.STRING)?.let { raw ->
        runCatching { UUID.fromString(raw).takeIf { it.toString() == raw } }.getOrNull()
    }
}
