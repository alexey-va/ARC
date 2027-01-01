package ru.arc.hooks.elitemobs

import com.magmaguy.elitemobs.config.contentpackages.ContentPackagesConfigFields.ContentType
import com.magmaguy.elitemobs.config.custombosses.CustomBossesConfig
import com.magmaguy.elitemobs.dungeons.EMPackage
import com.magmaguy.elitemobs.playerdata.database.PlayerData
import org.bukkit.entity.Player
import kotlin.math.floor

internal data class DungeonLootWait(val remainingMillis: Long)

/** Detail view only, on the server thread. An empty result makes no promise of loot. */
internal fun dungeonLootWaits(
    player: Player,
    contentId: String,
    nowMillis: Long = System.currentTimeMillis(),
): List<DungeonLootWait> {
    val playerId = player.uniqueId
    if (!PlayerData.isDataLoaded(playerId)) return emptyList()
    // The static lockout getter can query SQL. Native time checks also delete expired records.
    val timers = PlayerData.getPlayerData(playerId)?.dungeonBossLockout?.lockouts ?: return emptyList()
    if (timers.isEmpty()) return emptyList()

    val pkg = EMPackage.getEmPackages()[contentId]?.takeIf { it.isInstalled() } ?: return emptyList()
    val fields = pkg.contentPackagesConfigFields ?: return emptyList()
    if (fields.filename != contentId || fields.dungeonLockoutMinutes <= 0) return emptyList()
    if (fields.contentType != ContentType.INSTANCED_DUNGEON && fields.contentType != ContentType.DYNAMIC_DUNGEON)
        return emptyList()
    val world = fields.worldName?.takeIf(String::isNotBlank) ?: return emptyList()

    // One config can have many spawn points. Resolve it once per detail view, only for live timers.
    val spawns = mutableMapOf<String, Set<String>>()
    return timers.mapNotNull { (key, expiresAt) ->
        if (expiresAt <= nowMillis) return@mapNotNull null
        val filename = key.substringBefore(':')
        val blocks = spawns.getOrPut(filename) { dungeonSpawnBlocks(filename, world) }
        if (key.substringAfter(':', "") !in blocks) return@mapNotNull null
        // Party credit can create a timer without a personal bestiary discovery.
        DungeonLootWait(expiresAt - nowMillis)
    }
}

// Native keys contain the phase-one filename and block coordinates, without the package or world.
private fun dungeonSpawnBlocks(filename: String, world: String): Set<String> {
    val boss = CustomBossesConfig.getCustomBoss(filename) ?: return emptySet()
    if (boss.filename != filename || !boss.isRegionalBoss || !boss.isInstanced) return emptySet()
    val prefix = "$world,"
    return boss.spawnLocations.orEmpty().mapNotNullTo(hashSetOf()) { spawn ->
        if (!spawn.startsWith(prefix)) return@mapNotNullTo null
        val parts = spawn.substringBefore(':').split(',')
        if (parts.size != 4 && parts.size != 6) return@mapNotNullTo null
        val blocks = (1..3).map { index ->
            val value = parts[index].toDoubleOrNull()?.takeIf(Double::isFinite) ?: return@mapNotNullTo null
            floor(value).toInt()
        }
        blocks.joinToString(",")
    }
}
