package ru.arc.xserver.playerlist

import com.google.gson.reflect.TypeToken
import org.bukkit.Bukkit
import org.bukkit.entity.Player
import ru.arc.core.Tasks
import ru.arc.util.Common
import ru.arc.util.Logging.error
import java.util.UUID
import java.util.concurrent.CompletableFuture
import java.util.concurrent.TimeUnit

object PlayerManager {
    private class Snapshot(
        val players: Map<UUID, PlayerData> = emptyMap(),
        val servers: Set<String> = emptySet(),
        val online: OnlineCounts = OnlineCounts(0, emptyMap()),
        val payload: String? = null,
    )

    internal class OnlineCounts(private val players: Int, private val byServer: Map<String, Int>) {
        fun total(localOnline: Int): Int = players.coerceAtLeast(localOnline)

        fun onServer(id: String, localServerId: String, localOnline: Int): Int {
            val count = byServer[id.lowercase()] ?: 0
            return if (count == 0 && id.equals(localServerId, ignoreCase = true)) localOnline else count
        }
    }

    private val snapshotType = object : TypeToken<List<PlayerData>>() {}.type

    @Volatile
    private var snapshot = Snapshot()

    @JvmStatic
    fun getOnlinePlayersThreadSafe(): List<Player> {
        if (Bukkit.isPrimaryThread()) return ArrayList(Bukkit.getOnlinePlayers())
        val future = CompletableFuture<List<Player>>()
        Tasks.scheduler.runSync(Runnable { future.complete(ArrayList(Bukkit.getOnlinePlayers())) })
        return try {
            future.get(MAIN_THREAD_TIMEOUT_SECONDS, TimeUnit.SECONDS)
        } catch (e: Exception) {
            error("Timeout waiting for players", e)
            emptyList()
        }
    }

    @JvmStatic
    fun getPlayerNames(): Set<String> = snapshot.players.values.mapTo(HashSet()) { it.username }

    @JvmStatic
    fun getPlayerUuids(): Set<UUID> = snapshot.players.keys.toSet()

    @JvmStatic
    fun getServerNames(): Set<String> = snapshot.servers.toSet()

    internal fun onlineCounts(): OnlineCounts = snapshot.online

    @JvmStatic
    @Synchronized
    fun readMessage(json: String) {
        if (snapshot.payload == json) return
        val playerData: List<PlayerData>? = Common.gson.fromJson(json, snapshotType)
        if (playerData == null) {
            error("Message {} cannot be parsed!", json)
            return
        }
        val newMap = HashMap<UUID, PlayerData>()
        val newServers = HashSet<String>()
        for (data in playerData) {
            if (!data.server.isNullOrBlank()) {
                newServers.add(data.server)
            }
            newMap[data.uuid] = data
        }
        val names = HashSet<String>()
        val firstByName = HashMap<String, PlayerData>()
        val byServer = HashMap<String, Int>()
        // Keep the distinct displayed names and the first case-insensitive match for each name.
        for (data in newMap.values) {
            val name: String? = data.username
            if (name == null || !names.add(name)) continue
            val server: String? = firstByName.getOrPut(name.lowercase()) { data }.server
            if (server != null) byServer.merge(server.lowercase(), 1, Int::plus)
        }
        snapshot = Snapshot(newMap, newServers, OnlineCounts(names.size, byServer), json)
    }

    @JvmStatic
    fun getPlayerData(uniqueId: UUID): PlayerData? = snapshot.players[uniqueId]

    @JvmStatic
    fun findByName(name: String): PlayerData? = snapshot.players.values.firstOrNull { it.username.equals(name, ignoreCase = true) }

    data class PlayerData(
        val username: String,
        val server: String,
        val uuid: UUID,
        val joinTime: Long,
    )

    private const val MAIN_THREAD_TIMEOUT_SECONDS = 3L
}
