package ru.arc.landsui

import me.angeschossen.lands.api.LandsIntegration
import me.angeschossen.lands.api.land.Land
import me.angeschossen.lands.api.land.enums.LandType
import net.luckperms.api.LuckPermsProvider
import net.luckperms.api.node.Node
import net.luckperms.api.node.matcher.NodeMatcher
import net.luckperms.api.node.types.InheritanceNode
import ru.arc.ARC
import ru.arc.redis.activity.PlayerActivityStore
import ru.arc.util.Logging.warn
import java.util.UUID
import java.util.concurrent.CompletableFuture
import java.util.concurrent.TimeUnit
import kotlin.math.log2

// The native directory excludes hidden owners. Never substitute integration.lands here.
internal fun publicDirectoryLands(integration: LandsIntegration): Sequence<Land> =
    integration.getSortingContext("land")?.targets.orEmpty().asSequence().filterIsInstance<Land>()
        .filter { it.exists() && it.landType == LandType.LAND }

// Only direct, permanent ArcRanks progression counts. Staff, donor and temporary groups do not.
private val progression = listOf("peasant", "citizen", "artisan", "knight", "baron", "count", "prince", "caesar")
    .mapIndexed { index, name -> "rank_$name" to index + 1 }.toMap()

internal fun directoryRank(nodes: Collection<Node>): Int = nodes.asSequence()
    .filterIsInstance<InheritanceNode>()
    .filter { it.value && !it.hasExpiry() && it.contexts.isEmpty }
    .maxOfOrNull { progression[it.groupName] ?: 0 } ?: 0

internal fun directoryRecency(lastSeen: Long?, now: Long): Double {
    if (lastSeen == null || lastSeen <= 0 || lastSeen > now + TimeUnit.MINUTES.toMillis(5)) return 0.25
    val age = now - lastSeen
    return when {
        age <= TimeUnit.DAYS.toMillis(7) -> 1.0
        age <= TimeUnit.DAYS.toMillis(30) -> 0.75
        age <= TimeUnit.DAYS.toMillis(90) -> 0.5
        else -> 0.25
    }
}

// Size grows logarithmically, so a large abandoned claim cannot dominate on size alone.
internal fun directoryScore(chunks: Int, rank: Int = 0, activity: Double = 1.0): Double =
    log2(1.0 + chunks.coerceAtLeast(0)) * (1.0 + 0.1 * rank) * activity

// The most recent visit sets the baseline. Up to five more active members add 5% each.
internal fun directoryActivity(owner: UUID, trusted: Iterable<*>, recent: Map<UUID, Double>): Double {
    if (recent.isEmpty()) return 1.0
    var best = recent[owner] ?: 0.25
    var active = if (best == 1.0) 1 else 0
    for (id in trusted) {
        if (id !is UUID || id == owner) continue
        val weight = recent[id] ?: continue
        best = maxOf(best, weight)
        if (weight == 1.0) active++
    }
    return best * (1.0 + (active - 1).coerceIn(0, 5) * 0.05)
}

/** Only bulk reads on the periodic refresh. Menu clicks never wait for Redis or LuckPerms. */
internal class LandsDirectoryRanking {
    @Volatile private var ranks: Map<UUID, Int> = emptyMap()
    @Volatile private var activity: Map<UUID, Double> = emptyMap()

    fun refresh(integration: LandsIntegration) {
        // Copy UUIDs on Paper. No live Lands or Bukkit objects are used in completion callbacks.
        val members = linkedSetOf<UUID>()
        val owners = mutableSetOf<UUID>()
        publicDirectoryLands(integration).forEach { land ->
            owners.add(land.ownerUID)
            members.add(land.ownerUID)
            land.trustedPlayers.filterIsInstanceTo<UUID, MutableSet<UUID>>(members)
        }
        if (members.isEmpty()) return
        val ids = members.toList()
        val redis = ARC.redisManager
        if (redis != null) update("activity", {
            redis.loadMapEntries(PlayerActivityStore.REDIS_KEY, *ids.map(UUID::toString).toTypedArray())
        }) { values ->
            check(values.size == ids.size)
            val now = System.currentTimeMillis()
            activity = ids.indices.associate { ids[it] to directoryRecency(values[it]?.toLongOrNull(), now) }
        }
        update("ranks", {
            LuckPermsProvider.get().userManager.searchAll(NodeMatcher.keyStartsWith("group.rank_"))
        }) { found ->
            ranks = owners.associateWith { directoryRank(found[it].orEmpty()) }
        }
    }

    private fun <T> update(source: String, load: () -> CompletableFuture<T>, apply: (T) -> Unit) {
        // Each source keeps its last successful snapshot independently on transient failures.
        fun failed(t: Throwable) = warn("Lands directory {} refresh failed: {}", source, t.javaClass.simpleName)
        try {
            load().orTimeout(15, TimeUnit.SECONDS).thenAccept(apply).exceptionally { failed(it.cause ?: it); null }
        } catch (e: Exception) {
            failed(e)
        } catch (e: LinkageError) {
            failed(e)
        }
    }

    fun snapshot(): (Land) -> Double {
        val recent = activity
        val steps = ranks
        return { land ->
            val owner = land.ownerUID
            val weight = directoryActivity(owner, land.trustedPlayers, recent)
            directoryScore(land.chunksAmount, steps[owner] ?: 0, weight)
        }
    }
}
