package ru.arc.hooks.elitemobs

import com.magmaguy.elitemobs.config.contentpackages.ContentPackagesConfig
import com.magmaguy.elitemobs.config.contentpackages.ContentPackagesConfigFields
import com.magmaguy.elitemobs.config.contentpackages.ContentPackagesConfigFields.ContentType
import com.magmaguy.elitemobs.config.custombosses.CustomBossesConfig
import com.magmaguy.elitemobs.dungeons.EMPackage
import com.magmaguy.elitemobs.instanced.dungeons.DungeonKillTargetObjective
import com.magmaguy.elitemobs.instanced.dungeons.DungeonInstance
import com.magmaguy.elitemobs.instanced.dungeons.DynamicDungeonInstance
import com.magmaguy.elitemobs.utils.ConfigurationLocation
import com.magmaguy.elitemobs.wormhole.WormholeEntry
import com.magmaguy.elitemobs.economy.EconomyHandler
import org.bukkit.Location
import org.bukkit.World
import java.util.UUID
import java.util.WeakHashMap
import org.bukkit.entity.Player
import kotlin.math.floor

internal data class DungeonVisit(
    val run: String,
    val waiting: Boolean = false,
    val canResume: Boolean = true,
    val entry: Location? = null,
    val members: Set<UUID>? = null,
    val instanced: Boolean = false,
    val name: String? = null,
    val stats: DungeonVisitStats? = null,
    val contentId: String? = null,
    val lore: List<String> = emptyList(),
    val permission: String? = null,
    val objective: String? = null,
    val starting: Boolean = false,
    val secondaryWorld: Boolean = false,
)

internal data class DungeonVisitStats(
    val playerCount: Int? = null,
    val difficulty: String? = null,
    val level: Int? = null,
    val levelRange: IntRange? = null,
) {
    val levelLabel: String?
        get() = levelRange?.let { if (it.first == it.last) it.first.toString() else "${it.first}–${it.last}" }
            ?: level?.takeIf { it > 0 }?.toString()
}

internal data class NativeWormholeVolume(val location: Location, val radiusSquared: Double)

/** Combat membership only: periodic mastery refresh must not probe checkpoint geometry. */
internal fun nativeDungeonSkillArea(player: Player): Boolean {
    val instance = DungeonInstance.getDungeonInstances().firstOrNull { it.world == player.world }
    if (instance != null) return !instance.isCancelled && instance.state.name == "ONGOING" && player in instance.players
    return openDungeonPackage(ContentPackagesConfig.getDungeonPackages().values, player.world.name) != null
}

// The dynamic template and a still accessible open map can share a world name.
internal fun openDungeonPackage(packages: Collection<ContentPackagesConfigFields>, worldName: String) =
    packages.firstOrNull { it.worldName == worldName && it.contentType == ContentType.OPEN_DUNGEON }

private val storyPackages = listOf("primis_adventure.yml", "oasis_adventure.yml")

/** Story rooms share the adventure's UI and bestiary. Native portals still own all travel. */
internal fun nativeSecondaryDungeonVisit(world: World): DungeonVisit? {
    val installed = EMPackage.getEmPackages()
    val fields = storyPackages.mapNotNull { id ->
        installed[id]?.takeIf { it.isInstalled() }?.contentPackagesConfigFields
    }.singleOrNull {
        it.contentType == ContentType.OPEN_DUNGEON && !it.worldName.isNullOrBlank() &&
            it.worldName != world.name && it.wormholeWorldName == world.name
    } ?: return null
    return fields.openVisit(entry = null, secondary = true)
}

private fun ContentPackagesConfigFields.openVisit(entry: Location?, secondary: Boolean = false) =
    DungeonVisit(if (secondary) "secondary:$filename" else "open", entry = entry,
        canResume = !secondary, secondaryWorld = secondary,
        name = dungeonName(filename, name), contentId = filename.removeSuffix(".yml"),
        lore = dungeonLore(), permission = permission,
        stats = DungeonVisitStats(
            level = contentLevel.takeIf { it > 0 },
            levelRange = dungeonCard(filename)?.levels,
        ))

private val ENTRY_OFFSETS = buildList {
    for (x in -8..8) for (z in -8..8) for (y in -4..4) add(Triple(x, y, z))
}.sortedWith(compareBy({ it.first * it.first * 0.25 + it.second * it.second + it.third * it.third * 0.25 }, { it.first }, { it.second }, { it.third }))

internal class NativeDungeonVisits(
    private val volumes: () -> List<NativeWormholeVolume> = ::nativeWormholeVolumes,
    private val safe: (Location) -> Boolean = ::safeDungeonTerrain,
) {
    private val runs = WeakHashMap<DungeonInstance, String>()
    private val normalized = object : LinkedHashMap<String, Location>(64, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, Location>): Boolean = size > 64
    }
    fun resolve(world: World): DungeonVisit? {
        val instance = DungeonInstance.getDungeonInstances().firstOrNull { it.world == world }
        if (instance != null) {
            val fields = instance.contentPackagesConfigFields
            val state = instance.state.name
            val starting = state == "STARTING" && !instance.isCancelled
            val ongoing = state == "ONGOING" && !instance.isCancelled
            // Same conversion as DynamicDungeonInstance.generate: blueprint coordinates,
            // rebound to this exact clone. Never use the blueprint world as the target.
            val entry = runCatching {
                ConfigurationLocation.serialize(fields.startLocationString)?.clone()?.also { it.world = world }
            }.getOrNull()
            return DungeonVisit(runs.getOrPut(instance) { UUID.randomUUID().toString() },
                waiting = state == "WAITING" && !instance.isCancelled,
                canResume = ongoing,
                entry = cachedEntry(entry, world),
                members = instance.players.map { it.uniqueId }.toSet(), instanced = true,
                name = dungeonName(fields.filename, fields.name),
                contentId = fields.filename.removeSuffix(".yml"),
                lore = fields.dungeonLore(),
                stats = nativeDungeonStats(instance),
                objective = if (starting || ongoing) NativeDungeonObjectives.current(instance) else null,
                starting = starting)
        }
        val fields = openDungeonPackage(ContentPackagesConfig.getDungeonPackages().values, world.name) ?: return null
        return fields.openVisit(cachedEntry(fields.teleportLocation, world))
    }

    private fun cachedEntry(authored: Location?, world: World): Location? {
        val entry = authored?.clone()?.takeIf { it.world == world } ?: return null
        val volumes = volumes()
        val key = "${world.uid}:${entry.x}:${entry.y}:${entry.z}:${entry.yaw}:${entry.pitch}"
        normalized[key]?.takeIf { safe(it) && !isNativeWormholeTrigger(it, volumes) }?.let { return it.clone() }
        val resolved = normalizeDungeonEntry(entry, world, volumes, safe)
        if (resolved == null) normalized.remove(key) else normalized[key] = resolved.clone()
        return resolved?.clone()
    }

}

private fun ContentPackagesConfigFields.dungeonLore(): List<String> =
    dungeonCard(filename)?.let { listOf(it.goal) } ?: customInfo.orEmpty()

internal fun nativeDungeonStats(instance: DungeonInstance): DungeonVisitStats {
    val fields = instance.contentPackagesConfigFields
    val id = instance.difficultyID?.trim()?.takeIf(String::isNotBlank)
    val difficulty = id?.let { selected ->
        val raw = fields.difficulties.orEmpty().firstOrNull { it["id"]?.toString()?.trim() == selected }
        dungeonDifficultyLabel(fields.filename, selected, raw?.get("name")?.toString() ?: selected)
            .takeIf { it.isNotBlank() && it.toIntOrNull() == null }
    }
    // levelSync caps equipment; the party fights at the selected or authored combat level.
    val level = if (instance is DynamicDungeonInstance) instance.selectedLevel
        else dungeonCard(fields.filename)?.levels?.first ?: fields.contentLevel
    return DungeonVisitStats(instance.players.size, difficulty, level.takeIf { it > 0 })
}

/** Only the package-private snapshot exposes live completion in EliteMobs 10.9.8–10.9.17. */
internal object NativeDungeonObjectives {
    private val snapshot = runCatching {
        DungeonInstance::class.java.getDeclaredMethod("objectiveSnapshot").apply { isAccessible = true }
    }.getOrNull()

    fun current(instance: DungeonInstance): String? {
        val id = instance.contentPackagesConfigFields.filename
        val fallback = dungeonCard(id)?.goal
        return runCatching {
            val objectives = snapshot?.invoke(instance) as? List<*> ?: return fallback
            dungeonObjectiveText(id, objectives.filterIsInstance<DungeonKillTargetObjective>())
        }.getOrDefault(fallback)
    }
}

private val targetLevel = Regex("""\$\w*[Ll]evel""")

internal fun dungeonObjectiveText(contentId: String, objectives: List<DungeonKillTargetObjective>): String? {
    val pending = objectives.filterNot { it.isCompleted }
    if (pending.isEmpty()) return null
    val goal = dungeonCard(contentId)?.goal
    if (objectives.size == 1 && goal != null) return goal
    val last = pending.singleOrNull()
    if (last != null) {
        val raw = CustomBossesConfig.getCustomBosses()[last.bossFilename]?.name
        val name = raw?.let { plainDungeonText(it.replace(targetLevel, "")) }
        if (name != null && name.any { it in 'А'..'я' || it == 'Ё' || it == 'ё' } && '<' !in name && '$' !in name) {
            return if (last.targetAmount > 1) "$name · ${last.currentAmount} / ${last.targetAmount}" else name
        }
    }
    return goal?.let { "${it.removeSuffix(".")} · ${objectives.size - pending.size} / ${objectives.size}" }
}

internal fun normalizeDungeonEntry(
    entry: Location?,
    world: World,
    volumes: List<NativeWormholeVolume>,
    safe: (Location) -> Boolean,
): Location? {
    val authored = entry?.clone()?.takeIf { it.world == world } ?: return null
    if (safe(authored) && !isNativeWormholeTrigger(authored, volumes)) return authored

    // Native wormholes trigger at their center, so move only when the
    // authored entry is inside one of those volumes or is not a valid floor.
    val yBase = floor(authored.y)
    return ENTRY_OFFSETS.asSequence()
        .map { (x, y, z) -> authored.clone().add(x * 0.5, yBase + y - authored.y, z * 0.5) }
        .firstOrNull { !isNativeWormholeTrigger(it, volumes) && safe(it) }
}

/** Matches EliteMobs 10.9.1's WormholeManager trigger volume. */
internal fun nativeWormholeVolumes(): List<NativeWormholeVolume> =
    WormholeEntry.getWormholeEntries().mapNotNull { entry ->
        val portal = entry.location ?: return@mapNotNull null
        val sizeMultiplier = entry.wormhole.wormholeConfigFields.sizeMultiplier
        if (!sizeMultiplier.isFinite() || sizeMultiplier < 0.0) null
        else NativeWormholeVolume(portal, wormholeTriggerRadiusSquared(sizeMultiplier))
    }

internal fun isNativeWormholeTrigger(location: Location): Boolean =
    isNativeWormholeTrigger(location, nativeWormholeVolumes())

internal fun isNativeWormholeTrigger(location: Location, volumes: List<NativeWormholeVolume>): Boolean =
    volumes.any { it.location.world == location.world && location.distanceSquared(it.location) <= it.radiusSquared }

internal fun wormholeTriggerRadiusSquared(sizeMultiplier: Double): Double =
    (1.5 * sizeMultiplier) * (1.5 * sizeMultiplier)

internal fun readDungeonCrystals(player: Player): String? =
    runCatching {
        EconomyHandler.checkCurrency(player.uniqueId).takeIf { it.isFinite() && it >= 0 }?.toBigDecimal()
            ?.setScale(2, java.math.RoundingMode.DOWN)?.stripTrailingZeros()?.toPlainString()
    }.getOrNull()
