package ru.arc.landsui

import com.google.common.cache.CacheBuilder
import me.angeschossen.lands.api.LandsIntegration
import org.bukkit.Bukkit
import ru.arc.lands.offlineLandPlayer
import ru.arc.xserver.playerlist.PlayerManager
import java.util.UUID
import java.util.concurrent.CompletableFuture
import java.util.concurrent.Semaphore
import java.util.concurrent.TimeUnit

internal class LandsPlayerNames(
    private val integration: LandsIntegration,
    private val directory: LandsPlayerNameDirectory? = null,
) {
    private val names = CacheBuilder.newBuilder().maximumSize(4096).expireAfterWrite(2, TimeUnit.MINUTES)
        .build<UUID, CompletableFuture<String?>>()
    private val offlineReads = Semaphore(16)

    fun knownName(id: UUID): String? {
        currentName(id)?.let { name ->
            names.put(id, CompletableFuture.completedFuture(name))
            return name
        }
        val lookup = names.getIfPresent(id) ?: beginOfflineRead(id)
        return lookup?.getNow(null)
    }

    /** Check only the public owners in the current results, never scan every profile on the server. */
    fun indexedId(name: String, candidates: Set<UUID>): UUID? {
        val token = runCatching { LandsUiCommands.member(name) }.getOrNull() ?: return null
        Bukkit.getPlayerExact(token)?.let { return it.uniqueId.takeIf(candidates::contains) }
        PlayerManager.findByName(token)?.let { return it.uuid.takeIf(candidates::contains) }
        return candidates.singleOrNull { id ->
            val known = PlayerManager.getPlayerData(id)?.username.usableName()
                ?: directory?.name(id).landsName()
            known?.equals(token, ignoreCase = true) == true
        }
    }

    fun commandName(id: UUID): String? {
        val current = currentName(id) ?: return null
        val token = runCatching { LandsUiCommands.member(current) }.getOrNull() ?: return null
        val resolved = if (directory != null) directory.commandTarget(token) else Bukkit.getPlayerExact(token)?.uniqueId
        if (resolved != id) return null
        val networkId = PlayerManager.findByName(token)?.uuid
        return token.takeIf { networkId == null || networkId == id }
    }

    private fun currentName(id: UUID): String? =
        Bukkit.getPlayer(id)?.name.usableName()
            ?: PlayerManager.getPlayerData(id)?.username.usableName()
            ?: directory?.name(id).landsName()
            ?: integration.getLandPlayer(id)?.name.landsName()

    private fun beginOfflineRead(id: UUID): CompletableFuture<String?>? {
        if (!offlineReads.tryAcquire()) return null
        val result = CompletableFuture<String?>()
        val pending = names.asMap().putIfAbsent(id, result)
        if (pending != null) {
            offlineReads.release()
            return pending
        }
        // Lands 8.9.6 schedules this read on its storage executor. A completed result is only a display name.
        try {
            integration.offlineLandPlayer(id)
                .thenApply { player -> player?.takeIf { it.uid == id }?.name.landsName() }
                .whenComplete { name, _ ->
                    result.complete(name)
                    offlineReads.release()
                }
        } catch (_: RuntimeException) {
            result.complete(null)
            offlineReads.release()
        }
        return result
    }

    // A row can exist before Lands has learned the username. It stores a literal sentinel in that case.
    private fun String?.landsName(): String? = usableName()?.takeUnless { it.equals("unresolved", ignoreCase = true) }

    private fun String?.usableName(): String? = this?.takeUnless { name ->
        name.isBlank() || name.length == 36 && runCatching { UUID.fromString(name) }.isSuccess
    }
}
