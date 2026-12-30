package ru.arc.hooks.packetevents

import org.bukkit.Bukkit
import org.bukkit.entity.LivingEntity
import org.bukkit.entity.Player
import org.bukkit.event.EventHandler
import org.bukkit.event.EventPriority
import org.bukkit.event.Listener
import org.bukkit.event.player.PlayerChangedWorldEvent
import org.bukkit.event.player.PlayerQuitEvent
import ru.arc.paper.api.ArcNativeCleanupService
import ru.arc.paper.entity.PaperViewerEntityGlow
import java.util.UUID
import java.util.concurrent.CancellationException
import java.util.concurrent.CompletableFuture
import java.util.function.Consumer

/**
 * Paper-thread selection for the logical actor. Core owns the native override only while
 * the actor is actually shown. Citizens may reuse a UUID for a different client entity.
 */
internal class ViewerGlowTargets(private val native: PaperViewerEntityGlow) : Listener {
    private class Generation {
        val targets = linkedSetOf<Target>()
    }

    private class Target(val viewer: Player, val entity: LivingEntity) {
        val sources = mutableMapOf<String, Generation>()
        var figure: Figure? = null
    }

    /** A renderer failure belongs to this lease, including during another plugin's teardown. */
    private class Figure(private val outline: Consumer<Boolean>) {
        var failed = false
            private set

        fun accept(wanted: Boolean) {
            try {
                outline.accept(wanted)
                failed = false
            } catch (failure: RuntimeException) {
                if (failure is CancellationException) throw failure
                if (!failed) Bukkit.getLogger().warning("NPC outline update failed: ${failure.javaClass.simpleName}")
                failed = true
            }
        }
    }

    private val targets = mutableMapOf<UUID, MutableMap<Int, Target>>()
    private val sources = mutableMapOf<String, Generation>()
    private val retirements = mutableMapOf<String, CompletableFuture<Void>>()
    private var closed = false

    private fun get(viewer: Player, entity: LivingEntity): Target? =
        targets[viewer.uniqueId]?.get(entity.entityId)?.takeIf { it.viewer === viewer && it.entity === entity }

    private fun add(viewer: Player, entity: LivingEntity): Target {
        val active = targets.getOrPut(viewer.uniqueId) { mutableMapOf() }
        val previous = active[entity.entityId]
        if (previous != null && previous.viewer === viewer && previous.entity === entity) return previous
        if (previous != null && previous.sources.isNotEmpty()) {
            unlink(previous)
            previous.figure?.accept(false) ?: native.set(previous.viewer, previous.entity, false)
        }
        return Target(viewer, entity).also { active[entity.entityId] = it }
    }

    private fun forget(target: Target) {
        unlink(target)
        val id = target.viewer.uniqueId
        val active = targets[id] ?: return
        if (active.remove(target.entity.entityId, target) && active.isEmpty()) targets.remove(id)
    }

    private fun unlink(target: Target) {
        for ((source, generation) in target.sources) {
            generation.targets.remove(target)
            if (generation.targets.isEmpty()) sources.remove(source, generation)
        }
        target.sources.clear()
    }

    fun set(viewer: Player, entity: LivingEntity, glowing: Boolean, source: String) {
        if (!glowing || !viewer.isOnline || !entity.isValid || viewer.world !== entity.world) {
            get(viewer, entity)?.let { clear(it, source) }
            return
        }
        val target = add(viewer, entity)
        val first = target.sources.isEmpty()
        val generation = sources.getOrPut(source) {
            if (retirements[source]?.isDone == true) retirements.remove(source)
            Generation()
        }
        val previous = target.sources.put(source, generation)
        if (previous !== generation) {
            previous?.targets?.remove(target)
            generation.targets.add(target)
        }
        val figure = target.figure
        // A DESTROY_ENTITIES packet drops the native override. A caller can replay it on tracking.
        if (figure == null) native.set(viewer, entity, true)
        else if (first || figure.failed) figure.accept(true)
    }

    fun untrack(viewer: Player, entity: LivingEntity, source: String) {
        get(viewer, entity)?.let { clear(it, source, tracked = false) }
    }

    private fun clear(target: Target, source: String, tracked: Boolean = true, generation: Generation? = sources[source]) {
        if (generation == null || !target.sources.remove(source, generation)) return
        generation.targets.remove(target)
        if (generation.targets.isEmpty()) sources.remove(source, generation)
        if (target.sources.isNotEmpty()) return
        val figure = target.figure
        if (figure != null) figure.accept(false)
        else {
            forget(target)
            if (tracked) native.set(target.viewer, target.entity, false)
        }
    }

    /** Detach only this source in O(1). A new request always belongs to a fresh generation. */
    fun clearAsync(source: String): CompletableFuture<Void> {
        val previous = retirements[source] ?: CompletableFuture.completedFuture(null)
        val generation = sources[source] ?: return CompletableFuture.allOf(previous, native.cleanupDrained())
        val cleanup = Bukkit.getServicesManager().load(ArcNativeCleanupService::class.java)
            ?: return CompletableFuture.failedFuture(IllegalStateException("ArcCore native cleanup service is unavailable"))
        var failure: Throwable? = null
        var packets: CompletableFuture<Void>? = null
        val accepted = try {
            cleanup.submit("ARC:entity-highlights") {
                // World changes, new requests and quit can remove entries between native steps.
                val target = if (closed) null else generation.targets.firstOrNull()
                if (target == null) {
                    packets = native.cleanupDrained()
                    true
                } else {
                    generation.targets.remove(target)
                    try {
                        clear(target, source, generation = generation)
                    } catch (problem: Throwable) {
                        if (failure == null) failure = problem else if (failure !== problem) failure.addSuppressed(problem)
                    }
                    false
                }
            }.toCompletableFuture()
        } catch (problem: Throwable) {
            CompletableFuture.failedFuture<Void>(problem)
        }
        // A rejected cursor never owned the generation. Keep it available for a later clear.
        if (!accepted.isCompletedExceptionally) sources.remove(source, generation)
        val drained = accepted.thenCompose {
            val error = failure
            val sent = checkNotNull(packets)
            if (error == null) sent else CompletableFuture.allOf(sent, CompletableFuture.failedFuture<Void>(error))
        }
        val result = CompletableFuture.allOf(previous, drained)
        if (!accepted.isCompletedExceptionally) retirements[source] = result
        return result.copy()
    }

    fun bind(viewer: Player, entity: LivingEntity, outline: Consumer<Boolean>): AutoCloseable {
        val target = add(viewer, entity)
        val previous = target.figure
        val wanted = target.sources.isNotEmpty()
        // Distinct lease identity even if a caller reuses the same callback on re-pairing.
        val lease = Figure(outline)
        try {
            if (wanted && previous == null) native.set(viewer, entity, false)
            previous?.accept(false)
            target.figure = lease
            // Report initial failure before the caller can lose an unreturned lease.
            outline.accept(wanted)
        } catch (failure: Throwable) {
            target.figure = previous
            try {
                if (previous != null) previous.accept(wanted)
                else if (wanted) native.set(viewer, entity, true)
                else forget(target)
            } catch (rollback: Throwable) {
                if (failure !== rollback) failure.addSuppressed(rollback)
            }
            throw failure
        }
        return AutoCloseable {
            if (get(viewer, entity) !== target || target.figure !== lease) return@AutoCloseable
            target.figure = null
            if (target.sources.isEmpty() || !viewer.isOnline || !entity.isValid || viewer.world !== entity.world)
                forget(target)
            else native.set(viewer, entity, true)
        }
    }

    @EventHandler(priority = EventPriority.LOWEST)
    fun onWorld(event: PlayerChangedWorldEvent) {
        val viewer = event.player
        val previous = targets[viewer.uniqueId]?.values?.filter { it.entity.world !== viewer.world } ?: return
        for (target in previous) {
            val wanted = target.sources.isNotEmpty()
            forget(target)
            if (!wanted) continue
            target.figure?.accept(false) ?: native.set(viewer, target.entity, false)
        }
    }

    @EventHandler(priority = EventPriority.LOWEST)
    fun onQuit(event: PlayerQuitEvent) {
        // Core forgets the disconnected channel. No restoration can reach this connection.
        targets.remove(event.player.uniqueId)?.values?.forEach { unlink(it); it.figure?.accept(false) }
    }

    fun close() {
        // Native targets are retired separately by Core's budgeted closeAsync.
        closed = true
        try {
            for (active in targets.values) for (target in active.values) target.figure?.accept(false)
        } finally {
            targets.clear()
            sources.clear()
            retirements.clear()
        }
    }
}
