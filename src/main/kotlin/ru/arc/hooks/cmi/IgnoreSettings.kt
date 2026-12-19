package ru.arc.hooks.cmi

import org.bukkit.entity.Player
import java.nio.ByteBuffer
import java.util.UUID

/** Explicit per-player choices. A native /ignore entry without saved choices hides all three. */
internal data class IgnoreOptions(
    val chat: Boolean = false,
    val tab: Boolean = false,
    val world: Boolean = false,
) {
    companion object {
        val NONE = IgnoreOptions()
        val FULL = IgnoreOptions(chat = true, tab = true, world = true)
    }
}

internal interface IgnoreSettings {
    fun available(viewer: Player): Boolean
    fun configured(viewer: Player): Map<UUID, String>
    fun options(viewer: Player, target: UUID): IgnoreOptions
    fun update(viewer: Player, target: UUID, options: IgnoreOptions): Boolean
}

internal typealias IgnoreRules = Map<UUID, IgnoreOptions>

// CMI PlayerManager.emptyUserUUID. Keep individual settings when /ignore all is toggled.
internal val IGNORE_ALL = UUID(-1L, -1L)
internal fun IgnoreRules.effective(id: UUID): IgnoreOptions = get(IGNORE_ALL) ?: get(id) ?: IgnoreOptions.NONE
internal fun IgnoreRules.chatTargets(): Set<UUID> = keys.filterTo(mutableSetOf()) { getValue(it).chat }

/** Send only the two proxy-facing choices, never the owner's UUID, names or world-only settings. */
internal fun ignorePayload(rules: IgnoreRules): ByteArray {
    val entries = if (IGNORE_ALL in rules) mapOf(IGNORE_ALL to IgnoreOptions.FULL) else rules.filterValues { it.chat || it.tab }
    val payload = ByteBuffer.allocate(1 + 17 * entries.size).put(1)
    entries.forEach { (id, options) ->
        val mask = (if (options.chat) 1 else 0) or (if (options.tab) 2 else 0)
        payload.putLong(id.mostSignificantBits).putLong(id.leastSignificantBits).put(mask.toByte())
    }
    return payload.array()
}
