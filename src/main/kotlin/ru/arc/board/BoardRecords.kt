package ru.arc.board

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.future.await
import ru.arc.redis.RedisOperations
import ru.arc.redis.safety.BoundedJsonCodec
import ru.arc.redis.safety.JsonObjectContract
import ru.arc.redis.safety.RedisHashDecision
import ru.arc.redis.safety.RedisHashUpdateResult
import ru.arc.redis.safety.RedisHashUpdater
import ru.arc.util.Logging
import java.util.UUID
import java.util.concurrent.TimeUnit

internal val receiptFields = JsonObjectContract(
    allowedFields = setOf("operation", "account", "kind", "amountMinor", "startedAt", "state", "beforeMinor", "afterMinor", "code", "openingBalance"),
    requiredFields = setOf("operation", "account", "kind", "amountMinor", "startedAt", "state", "code"),
)

/** All calls are worker-only. Each mutation compares the entire snapshot, including its revision. */
internal class BoardRecords<T : Any>(
    private val redis: RedisOperations,
    private val key: String,
    private val codec: BoundedJsonCodec<T>,
    private val id: (T) -> UUID,
) {
    private val updater = RedisHashUpdater(redis, key, codec, maxAttempts = 2)
    @Volatile private var lastBadCount = 0

    /** Never treat a corrupt field as absent when reading it for a mutation. */
    suspend fun read(uuid: UUID): T? {
        val raw = redis.loadMapEntries(key, uuid.toString()).orTimeout(5, TimeUnit.SECONDS).await().single() ?: return null
        return codec.decode(raw).also { require(id(it) == uuid) }
    }

    /** Corruption suppresses only that record in lists. Retain the field for operator recovery. */
    suspend fun rows(occupied: MutableSet<String>? = null): Map<UUID, T> {
        val raw = redis.loadMap(key).orTimeout(8, TimeUnit.SECONDS).await()
        occupied?.addAll(raw.keys) // Even an invalid newer record must mask its previous legacy version.
        val rows = LinkedHashMap<UUID, T>(raw.size)
        var invalid = 0
        for ((field, json) in raw) {
            try {
                val value = codec.decode(json)
                require(id(value).toString() == field)
                rows[id(value)] = value
            } catch (_: RuntimeException) {
                invalid++
            }
        }
        if (invalid != lastBadCount) {
            if (invalid != 0) Logging.warn("Board {} isolated {} malformed records", key, invalid)
            else Logging.info("Board {} records recovered", key)
            lastBadCount = invalid
        }
        return rows
    }

    /** The transform can run twice, never put a wallet call inside it. */
    suspend fun change(before: T?, after: T?): Boolean {
        val uuid = id(requireNotNull(before ?: after))
        require(after == null || id(after) == uuid)
        val result = updater.update(uuid.toString()) { current ->
            when {
                current != before -> RedisHashDecision.Reject
                after == null -> RedisHashDecision.Delete
                else -> RedisHashDecision.Write(after)
            }
        }.orTimeout(6, TimeUnit.SECONDS).await()
        return result is RedisHashUpdateResult.Changed
    }

    /** Only the winning writer with an exact readback is allowed to call the provider. */
    suspend fun begin(before: T?, intent: T): Boolean {
        if (!change(before, intent)) return false
        check(read(id(intent)) == intent) { "Board payment intent readback failed" }
        return true
    }

    /** Retry only a snapshot write with the original identity. Never replay a money mutation. */
    suspend fun finish(intent: T, final: T?): Boolean {
        repeat(2) {
            try {
                if (change(intent, final)) return true
                return read(id(intent)) == final
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                // A failed reply could follow a successful write. The next comparison reconciles it.
            }
        }
        return false
    }

    /** A lost reply after a successful CAS must not prompt a second signature or a second ruling. */
    suspend fun decide(before: T, after: T): Boolean = try {
        change(before, after)
    } catch (cancelled: CancellationException) {
        throw cancelled
    } catch (failure: Exception) {
        if (read(id(before)) != after) throw failure
        true
    }
}
