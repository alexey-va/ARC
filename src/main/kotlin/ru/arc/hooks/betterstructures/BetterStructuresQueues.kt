package ru.arc.hooks.betterstructures

import org.bukkit.Bukkit
import org.bukkit.scheduler.BukkitTask
import java.lang.reflect.Modifier
import java.util.ArrayDeque
import java.util.Queue
import java.util.concurrent.ConcurrentLinkedQueue

/** BetterStructures 2.7.17 has no public queue counters. Resolve its private layout only on demand. */
internal object BetterStructuresQueues {
    private const val PACKAGE = "com.magmaguy.betterstructures"
    private const val UNAVAILABLE = "BetterStructuresQueues=unavailable"
    private const val PASTE_LIMIT = 256

    fun read(): String? {
        if (!Bukkit.isPrimaryThread()) return null
        val plugin = Bukkit.getPluginManager().getPlugin("BetterStructures") ?: return null
        if (!plugin.isEnabled || plugin.javaClass.name != "$PACKAGE.BetterStructures") return null
        val loader = plugin.javaClass.classLoader
        return snapshot(plugin.pluginMeta.version) { name ->
            Class.forName(name, false, loader).also { check(it.classLoader === loader) }
        }
    }

    internal fun snapshot(version: String, load: (String) -> Class<*>): String {
        if (version != "2.7.17") return UNAVAILABLE
        return try {
            val schematic = load("$PACKAGE.worldedit.Schematic")
            val terrain = load("$PACKAGE.listeners.TerrainScanQueue")
            val chunks = load("$PACKAGE.listeners.NewChunkLoadEvent")
            val queue = schematic.value("pasteQueue", Queue::class.java.name) as ConcurrentLinkedQueue<*>
            val operation = schematic.value("activePasteOperation", "${schematic.name}\$PasteOperation") != null
            val distributed = schematic.value("isDistributedPasting", Boolean::class.java.name) as Boolean
            val task = schematic.value("activePasteTask", BukkitTask::class.java.name) != null
            val jobs = terrain.value("jobs", Map::class.java.name) as LinkedHashMap<*, *>
            val requests = terrain.value("synchronousRequests", ArrayDeque::class.java.name) as ArrayDeque<*>
            val deferred = chunks.value("deferredNewChunks", Set::class.java.name) as LinkedHashSet<*>
            // ConcurrentLinkedQueue.size traverses the entire backlog.
            val count = queue.asSequence().take(PASTE_LIMIT).count()
            val queued = if (count == PASTE_LIMIT) ">=$PASTE_LIMIT" else "=$count"
            "BetterStructuresQueues pasteQueue$queued activePasteOperation=$operation " +
                "isDistributedPasting=$distributed activePasteTask=$task terrainScanJobs=${jobs.size} " +
                "synchronousRequests=${requests.size} deferredNewChunks=${deferred.size}"
        } catch (_: Exception) {
            UNAVAILABLE
        } catch (_: LinkageError) {
            UNAVAILABLE
        }
    }

    private fun Class<*>.value(name: String, declaredType: String): Any? {
        val field = getDeclaredField(name)
        check(Modifier.isStatic(field.modifiers) && field.type.name == declaredType && field.trySetAccessible())
        return field.get(null)
    }
}
