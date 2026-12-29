package ru.arc.helpcenter

import net.kyori.adventure.text.Component
import net.kyori.adventure.text.format.TextDecoration
import org.bukkit.Material
import org.bukkit.NamespacedKey
import org.bukkit.inventory.ItemStack
import java.security.MessageDigest
import java.util.Properties

/**
 * On Spawn the Rebar research system is disabled. This projection contains only captions and appearance, never
 * serialized item stacks or plugin data. Prices and unlocks must also match the live registry.
 */
internal class PylonSharedCatalog(descriptions: Properties) {
    private data class Icon(val material: Material, val model: String, val item: PylonItem)
    private val icons = mutableMapOf<String, Icon>()
    val entries: Map<String, PylonResearch>
    private val edition: String

    init {
        val stream = requireNotNull(javaClass.getResourceAsStream("/pylon/research-catalog.tsv"))
        val rows = stream.bufferedReader(Charsets.UTF_8).useLines { lines ->
            lines.map { it.split('\t').also { row -> require(row.size == 9) } }.groupBy { it[0] }
        }
        entries = rows.mapValues { (id, group) ->
            val first = group.first()
            val items = group.map { row ->
                require(row.take(4) == first.take(4))
                val item = PylonItem(row[4], row[5], row[6], descriptions.getProperty("about." + row[4].substringAfter(':')))
                check(icons.put(item.id, Icon(Material.valueOf(row[7]), row[8], item)) == null)
                item
            }
            PylonResearch(id, first[1], first[3].toLong(), false, items, first[2])
        }
        val terms = entries.values.sortedBy { it.id }.joinToString("\n") { entry ->
            entry.id + "=" + entry.cost + ":" + entry.items.map { it.id }.sorted().joinToString(",")
        }
        edition = MessageDigest.getInstance("SHA-256").digest(terms.toByteArray()).toHexString()
    }

    /** Reject disabled, hidden, repriced or reshuffled research on the authority. */
    fun matches(snapshot: PylonSnapshot): Boolean =
        snapshot.researches.size == entries.size && snapshot.researches.all { current ->
            val expected = entries[current.id] ?: return@all false
            expected.cost == current.cost && current.items.map { it.id }.toSet() == expected.items.map { it.id }.toSet()
        }

    fun icon(id: String): ItemStack? {
        val icon = icons[id] ?: return null
        return ItemStack(icon.material).apply {
            editMeta { meta ->
                meta.displayName(Component.text(icon.item.name).decoration(TextDecoration.ITALIC, false))
                if (icon.model != "-") meta.itemModel = NamespacedKey.fromString(icon.model)
                val model = meta.customModelDataComponent
                model.strings = if (id.startsWith("pylon:portable_fluid_tank_")) listOf(id, "pylon:fluid:empty") else listOf(id)
                meta.setCustomModelDataComponent(model)
            }
        }
    }

    fun snapshot(progress: PylonProgress?) = PylonSnapshot(
        progress?.points ?: 0L,
        entries.values.map { entry ->
            if (progress != null && entry.id in progress.learned) entry.copy(learned = true) else entry
        },
        remote = true, initialized = progress != null,
    )

    /** A recognised previous catalogue permits browsing, never a balance or a purchase. */
    fun spawnSnapshot(raw: String?): PylonSnapshot? {
        if (raw == null) return snapshot(null)
        val current = decode(raw)
        if (current == null && superseded(raw) == null) return null
        return snapshot(current)
    }

    fun encode(progress: PylonProgress) =
        listOf("1", edition, progress.points, progress.learned.joinToString(","), progress.pending.joinToString(",")).joinToString("|")

    /** An unrecognised value is kept verbatim by HuskSync. Never turn it into a fresh wallet. */
    fun decode(raw: String): PylonProgress? = parse(raw, oldEdition = false)

    /** A recognised older catalogue can be refreshed by Survival. Its old prices cannot be used. */
    fun superseded(raw: String): PylonProgress? = parse(raw, oldEdition = true)

    private fun parse(raw: String, oldEdition: Boolean): PylonProgress? {
        if (raw.length > 16_384) return null
        val parts = raw.split('|', limit = 6)
        if (parts.size != 5 || parts[0] != "1") return null
        if ((parts[1] != edition) != oldEdition) return null
        if (oldEdition && !parts[1].matches(Regex("[a-f0-9]{64}"))) return null
        val points = parts[2].toLongOrNull() ?: return null
        fun ids(value: String): Set<String>? {
            if (value.isEmpty()) return emptySet()
            val list = value.split(',', limit = 513)
            val unique = list.toSet()
            if (list.size > 512 || unique.size != list.size) return null
            if (oldEdition) {
                val key = Regex("pylon:[a-z0-9_./-]{1,128}")
                if (!list.all(key::matches)) return null
            } else if (!entries.keys.containsAll(list)) return null
            return unique
        }
        val learned = ids(parts[3]) ?: return null
        val pending = ids(parts[4]) ?: return null
        if (!learned.containsAll(pending) || pending.isNotEmpty() && points < 0) return null
        return PylonProgress(points, learned, pending)
    }
}

/**
 * Points here are the remaining balance seen on Spawn. Only the pending IDs travel back
 * as purchase requests. A stale snapshot can never refill or reset Rebar's native wallet.
 */
internal data class PylonProgress(
    val points: Long,
    val learned: Set<String>,
    val pending: Set<String> = emptySet(),
) {
    fun purchase(offer: PylonResearch, expectedCost: Long, save: (PylonProgress) -> Unit): PylonLearnResult {
        if (offer.id in learned) return PylonLearnResult.ALREADY_LEARNED
        if (expectedCost < 0L || expectedCost != offer.cost) return PylonLearnResult.CHANGED
        if (points < expectedCost) return PylonLearnResult.INSUFFICIENT
        save(PylonProgress(points - expectedCost, learned + offer.id, pending + offer.id))
        return PylonLearnResult.LEARNED
    }

    companion object {
        fun from(snapshot: PylonSnapshot) = PylonProgress(
            snapshot.points, snapshot.researches.filter { it.learned }.mapTo(linkedSetOf()) { it.id },
        )
    }
}

/** Repeated delivery and a partially applied batch only charge the still missing unlocks.
 * A changed native balance or a revoked research invalidates the remaining reservation. */
internal fun settlePylonPurchases(
    transfer: PylonProgress,
    current: PylonSnapshot,
    learn: (String, Long) -> PylonLearnResult,
): Boolean {
    val native = PylonProgress.from(current)
    val missing = transfer.pending - native.learned
    if (missing.isEmpty()) return true
    if (native.learned + missing != transfer.learned) return false
    var remaining = native.points
    val prices = current.researches.associate { it.id to it.cost }
    for (id in missing) {
        val cost = prices[id] ?: return false
        if (cost !in 0L..remaining) return false
        remaining -= cost
    }
    if (remaining != transfer.points) return false
    for (id in missing) {
        when (learn(id, requireNotNull(prices[id]))) {
            PylonLearnResult.LEARNED, PylonLearnResult.ALREADY_LEARNED -> Unit
            else -> return false
        }
    }
    return true
}
