package ru.arc.onboarding

import ru.arc.redis.RedisOperations
import java.util.UUID
import java.util.concurrent.CompletableFuture

/** The deadline follows the player between servers. Polling, reconnects and reopening the journal add no time. */
internal data class StoryGuidance(val questId: String, val progress: Int, val untilMillis: Long) {
    init {
        require(questId.isNotBlank() && questId == validStoryId(questId))
        require(progress in 0..999 && untilMillis > 0)
    }

    fun active(now: Long): Boolean = now < untilMillis

    fun advance(newProgress: Int, now: Long): StoryGuidance =
        if (active(now) && newProgress > progress) start(questId, newProgress, now) else this

    fun encode(): String = "$questId:$progress:$untilMillis"

    companion object {
        const val TIMEOUT_MS = 3 * 60_000L

        fun start(questId: String, progress: Int, now: Long): StoryGuidance =
            StoryGuidance(questId, progress, Math.addExact(now, TIMEOUT_MS))

        fun decode(raw: String): StoryGuidance {
            val parts = raw.split(':', limit = 4)
            require(parts.size == 3)
            return StoryGuidance(parts[0], parts[1].toInt(), parts[2].toLong()).also { require(it.encode() == raw) }
        }
    }
}

internal data class StoryTracking(val selection: String?, val guidance: StoryGuidance?) {
    /** Neither a missing selection nor an explicit opt-out should automatically track a quest. */
    fun effective(now: Long): String? =
        if (guidance != null && !guidance.active(now)) "" else selection
}

private fun validStoryId(value: String): String {
    require(value.isEmpty() || value == "first_home" || OptionalQuestKind.entries.any { it.id == value }) {
        "Unknown tracked story quest"
    }
    return value
}

/** Keep the original UUID field readable by old nodes. Only explicit actions replace both fields. */
internal class StoryQuestTrackingStore(private val redis: RedisOperations) {
    fun load(playerId: UUID): CompletableFuture<StoryTracking> =
        redis.loadMapEntries(KEY, playerId.toString(), deadlineKey(playerId)).thenApply { values ->
            require(values.size == 2)
            val selected = values[0]?.let(::validStoryId)
            val stored = values[1]
            val guidance = stored?.takeIf(String::isNotEmpty)?.let(StoryGuidance::decode)
            // An older node can change only the UUID field during a rolling update. Do not revive
            // an unrelated timer or loop on a missing-field CAS against an existing companion.
            if (stored != null && guidance?.questId != selected) StoryTracking("", null)
            else StoryTracking(selected, guidance)
        }

    fun save(playerId: UUID, tracking: StoryTracking): CompletableFuture<Void> {
        val value = validStoryId(requireNotNull(tracking.selection))
        require(if (value.isEmpty()) tracking.guidance == null else value == tracking.guidance?.questId)
        return redis.saveMapEntries(KEY, playerId.toString(), value,
            deadlineKey(playerId), tracking.guidance?.encode().orEmpty()).thenApply { null }
    }

    /** A late progress event must never re-enable a manually hidden or superseded selection. */
    fun advance(playerId: UUID, previous: StoryGuidance?, next: StoryGuidance): CompletableFuture<Boolean> =
        redis.compareAndSetMapEntry(KEY, deadlineKey(playerId), previous?.encode(), next.encode())

    private fun deadlineKey(playerId: UUID) = "$playerId:guidance"

    companion object { const val KEY = "arc.onboarding.tracking.v1" }
}
