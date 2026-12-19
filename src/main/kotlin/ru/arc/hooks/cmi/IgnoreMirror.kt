package ru.arc.hooks.cmi

import com.google.gson.Gson
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.future.await
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import ru.arc.redis.RedisOperations
import ru.arc.redis.safety.BoundedJsonCodec
import ru.arc.redis.safety.JsonObjectContract
import ru.arc.redis.safety.JsonResourceBounds
import ru.arc.redis.safety.RedisHashDecision
import ru.arc.redis.safety.RedisHashUpdateResult
import ru.arc.redis.safety.RedisHashUpdater
import ru.arc.repository.Entity
import ru.arc.repository.redis.RedisStorage
import ru.arc.repository.redis.RedisSyncService
import ru.arc.repository.sealRepositoryOperations
import ru.arc.util.Logging
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap

/**
 * CMI loads SQL asynchronously on Spawn/Survival and uses a startup cache on Parkour.
 * Keep the last explicit choices (including an empty reset) in the existing ARC Redis.
 * A missing record leaves the original CMI list authoritative until its first edit.
 */
internal class IgnoreMirror(redis: RedisOperations, gson: Gson) {
    private val operations = CoroutineScope(Dispatchers.IO + SupervisorJob())
    private val cache = ConcurrentHashMap<String, IgnoreRecord>()
    private val dirty = ConcurrentHashMap<String, IgnoreRecord>()
    private val writer = Mutex()
    private val storage = RedisStorage<IgnoreRecord>(redis, KEY, IgnoreRecord::class.java, gson)
    private val sync = RedisSyncService<IgnoreRecord>(redis, "arc.player_ignores_update", IgnoreRecord::class.java, gson)
    private val updater = RedisHashUpdater(redis, KEY, BoundedJsonCodec(
        gson, IgnoreRecord::class.java, JsonObjectContract(setOf("viewer", "version", "targets")),
        JsonResourceBounds(maxCharacters = 8_000_000, maxDepth = 4, maxContainerEntries = 65_536,
            maxTotalNodes = 400_000, maxStringCharacters = 64),
    ) { record ->
        require(record.version > 0 && UUID.fromString(record.viewer) !in record.targets)
        require(record.targets[IGNORE_ALL]?.let { it == IgnoreOptions.FULL } != false)
    })

    init {
        sync.onUpdate(::accept)
        sync.start()
        try {
            runBlocking { storage.loadAll().getOrThrow().values.forEach(::accept) }
        } catch (failure: Throwable) {
            sync.stop()
            throw failure
        }
    }

    private fun accept(record: IgnoreRecord) {
        cache.merge(record.viewer, record) { old, incoming -> if (incoming.version > old.version) incoming else old }
    }

    fun current(id: UUID): IgnoreRules? = cache[id.toString()]?.targets

    /** Catch missed pub/sub updates on login and periodically for active sessions. */
    fun refresh(ids: Collection<UUID>) {
        if (ids.isEmpty()) return
        val keys = ids.mapTo(mutableSetOf()) { it.toString() }
        operations.launch {
            storage.loadMany(keys).onSuccess { it.values.forEach(::accept) }
                .onError { _, failure -> Logging.warn("Ignore refresh failed, keeping cached choices", failure) }
        }
    }

    fun changed(id: UUID, targets: IgnoreRules) {
        val key = id.toString()
        val change = cache.compute(key) { _, old ->
            IgnoreRecord(key, maxOf(System.currentTimeMillis(), (old?.version ?: 0L) + 1), targets.toMap())
        }!!
        dirty[key] = change
        retry()
    }

    fun retry() {
        if (dirty.isNotEmpty()) operations.launch { flush() }
    }

    private suspend fun flush() = writer.withLock {
        for ((key, record) in dirty) {
            try {
                // A failed write retried after a transfer must not undo the newer server's edit.
                val result = updater.update(key) { stored ->
                    if (stored != null && stored.version >= record.version) RedisHashDecision.Reject
                    else RedisHashDecision.Write(record)
                }.await()
                when (result) {
                    is RedisHashUpdateResult.Rejected -> cache.compute(key) { _, old ->
                        val winner = checkNotNull(result.current)
                        if (old == null || winner.version >= old.version) winner else old
                    }
                    is RedisHashUpdateResult.Contended -> continue
                    else -> sync.broadcastUpdate(record).getOrThrow()
                }
                dirty.remove(key, record)
            } catch (failure: Exception) {
                Logging.warn("Ignore sync failed, retaining local changes for retry", failure)
                break
            }
        }
    }

    fun closeOnWorker() {
        sealRepositoryOperations(operations)
        runBlocking {
            operations.coroutineContext[Job]?.join()
            if (dirty.isNotEmpty()) flush()
        }
        sync.stop()
        check(dirty.isEmpty()) { "Unsaved ignore lists: ${dirty.size}" }
    }

    private companion object {
        const val KEY = "arc.player_ignores"
    }
}

internal data class IgnoreRecord(val viewer: String, val version: Long, val targets: IgnoreRules) : Entity {
    override fun id() = viewer
}
