package ru.arc.landsui

import ru.arc.redis.RedisOperations
import ru.arc.util.Logging.warn
import java.util.concurrent.CompletableFuture
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicReference

/** Shared Redis state indexed by the immutable Lands ULID. Menu reads use the local snapshot. */
internal class LandsMottos(private val redis: RedisOperations?) {
    private val mottos = AtomicReference<Map<String, String>>(emptyMap())

    fun get(landId: String): String? = mottos.get()[landId]

    fun refresh(): CompletableFuture<Unit> {
        val source = redis ?: return CompletableFuture.completedFuture(Unit)
        val before = mottos.get()
        return submit { source.loadMap(KEY) }.copy().orTimeout(5, TimeUnit.SECONDS).thenApply { entries ->
            val validated = entries.filter { (id, value) -> LAND_ID.matches(id) && validLandMotto(value) }
            // A read dispatched before an acknowledged edit must never restore the old value.
            mottos.compareAndSet(before, validated)
            Unit
        }.exceptionally {
            warn("Lands motto refresh failed: {}", it.cause?.javaClass?.simpleName ?: it.javaClass.simpleName)
            Unit
        }
    }

    fun save(landId: String, expected: String?, value: String?): CompletableFuture<LandsUiChangeResult> {
        if (!LAND_ID.matches(landId) || expected?.let(::validLandMotto) == false ||
            value?.let(::validLandMotto) == false
        ) return CompletableFuture.completedFuture(LandsUiChangeResult.INVALID)
        val source = redis ?: return CompletableFuture.completedFuture(LandsUiChangeResult.REJECTED)
        val previous = get(landId)
        val saved = submit { source.compareAndSetMapEntry(KEY, landId, expected, value) }.thenCompose { applied ->
            if (applied) {
                mottos.updateAndGet { current ->
                    val cached = current[landId]
                    if (cached == previous || cached == expected || cached == value) current.withMotto(landId, value)
                    else current
                }
                CompletableFuture.completedFuture(LandsUiChangeResult.APPLIED)
            } else {
                // A competing edit should appear on the next visit, without waiting for the periodic refresh.
                val before = mottos.get()
                submit { source.loadMapEntries(KEY, landId) }.copy().orTimeout(3, TimeUnit.SECONDS)
                    .thenApply { fields ->
                        val fresh = fields.single()
                        require(fresh == null || validLandMotto(fresh))
                        mottos.updateAndGet { current ->
                            if (current[landId] == before[landId]) current.withMotto(landId, fresh) else current
                        }
                        LandsUiChangeResult.STALE
                    }
            }
        }
        // Time out only the UI observer. Redis may still acknowledge the accepted write later.
        return saved.copy().orTimeout(8, TimeUnit.SECONDS).exceptionally {
            warn("Lands motto save could not be confirmed: {}", it.cause?.javaClass?.simpleName ?: it.javaClass.simpleName)
            LandsUiChangeResult.REJECTED
        }
    }

    private fun Map<String, String>.withMotto(landId: String, value: String?): Map<String, String> =
        HashMap(this).apply { if (value == null) remove(landId) else put(landId, value) }

    private fun <T> submit(request: () -> CompletableFuture<T>): CompletableFuture<T> =
        try {
            request()
        } catch (failure: Exception) {
            CompletableFuture.failedFuture(failure)
        }

    private companion object {
        const val KEY = "arc.lands.mottos.v1"
        val LAND_ID = Regex("[0-7][0-9A-HJKMNP-TV-Z]{25}", RegexOption.IGNORE_CASE)
    }
}
