package ru.arc.travelanchors

import com.destroystokyo.paper.event.player.PlayerJumpEvent
import com.jeff_media.customblockdata.CustomBlockData
import dev.lone.itemsadder.api.CustomStack
import io.papermc.paper.event.player.PlayerPickBlockEvent
import net.kyori.adventure.text.Component
import org.bukkit.Bukkit
import org.bukkit.Color
import org.bukkit.FluidCollisionMode
import org.bukkit.GameMode
import org.bukkit.Location
import org.bukkit.Material
import org.bukkit.NamespacedKey
import org.bukkit.Particle
import org.bukkit.Sound
import org.bukkit.SoundCategory
import org.bukkit.World
import org.bukkit.block.Block
import org.bukkit.entity.BlockDisplay
import org.bukkit.entity.Display
import org.bukkit.entity.Entity
import org.bukkit.entity.Player
import org.bukkit.entity.TextDisplay
import org.bukkit.event.EventHandler
import org.bukkit.event.EventPriority
import org.bukkit.event.HandlerList
import org.bukkit.event.Listener
import org.bukkit.event.block.Action
import org.bukkit.event.block.BlockBreakEvent
import org.bukkit.event.block.BlockExplodeEvent
import org.bukkit.event.block.BlockPistonExtendEvent
import org.bukkit.event.block.BlockPistonRetractEvent
import org.bukkit.event.block.BlockPlaceEvent
import org.bukkit.event.entity.EntityExplodeEvent
import org.bukkit.event.player.PlayerChangedWorldEvent
import org.bukkit.event.player.PlayerInteractEvent
import org.bukkit.event.player.PlayerItemHeldEvent
import org.bukkit.event.player.PlayerQuitEvent
import org.bukkit.event.player.PlayerToggleSneakEvent
import org.bukkit.event.world.ChunkLoadEvent
import org.bukkit.event.world.EntitiesLoadEvent
import org.bukkit.event.world.WorldLoadEvent
import org.bukkit.inventory.EquipmentSlot
import org.bukkit.inventory.ItemStack
import org.bukkit.persistence.PersistentDataType
import org.bukkit.util.Transformation
import org.joml.AxisAngle4f
import org.joml.Vector3f
import ru.arc.ARC
import ru.arc.BukkitPortalOriginGate
import ru.arc.OriginGateOpeningCurve
import ru.arc.PortalOriginGateHandle
import ru.arc.PortalOriginGateSettings
import ru.arc.PortalVisualStyle
import ru.arc.board.BoardManager
import ru.arc.commands.arc.SubCommand
import ru.arc.commands.arc.tabComplete
import ru.arc.commands.arc.tabCompletePlayers
import ru.arc.config.Config
import ru.arc.config.ConfigManager
import ru.arc.common.ServerLocation
import ru.arc.core.PluginModule
import ru.arc.core.ScheduledTask
import ru.arc.core.Tasks
import ru.arc.core.repeating
import ru.arc.core.ticks
import ru.arc.gui.ArcMenus
import ru.arc.hooks.HookRegistry
import ru.arc.network.NetworkPlayerName
import ru.arc.ops.OpsItemHandlers
import ru.arc.paper.display.DisplayGeometry
import ru.arc.paper.display.PacketBlockDisplay
import ru.arc.paper.display.PacketItemDisplay
import ru.arc.paper.display.PacketTextDisplay
import ru.arc.paper.display.PaperPacketDisplays
import ru.arc.paper.menu.PaperDialogScreen
import ru.arc.util.ItemStackDslBuilder
import ru.arc.util.Logging.info
import ru.arc.util.Logging.warn
import ru.arc.util.TextUtil
import ru.arc.ui.ControlIcons
import ru.arc.util.itemStack
import ru.arc.originGateClosingScale
import java.nio.file.Path
import java.nio.charset.StandardCharsets
import java.util.Base64
import java.util.Locale
import java.util.UUID
import java.util.concurrent.CompletableFuture
import kotlin.math.cos
import kotlin.math.acos
import kotlin.math.atan2
import kotlin.math.floor
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.sqrt

private val ANCHOR_BLOCK_KEY = NamespacedKey("arc", "travel_anchor")
private val ANCHOR_INDEX_KEY = NamespacedKey("arc", "travel_anchor_index")
private val ANCHOR_NAMES_KEY = NamespacedKey("arc", "travel_anchor_names")
private val ANCHOR_OWNERS_KEY = NamespacedKey("arc", "travel_anchor_owners")
private val ANCHOR_MATERIALS_KEY = NamespacedKey("arc", "travel_anchor_materials")
private val ANCHOR_ACCESS_KEY = NamespacedKey("arc", "travel_anchor_access")
private val ANCHOR_PUBLICS_KEY = NamespacedKey("arc", "travel_anchor_publics")
private val ANCHOR_SHARED_KEY = NamespacedKey("arc", "travel_anchor_shared")
private val ANCHOR_SHAREDS_KEY = NamespacedKey("arc", "travel_anchor_shared_anchors")
private val ANCHOR_NAME_KEY = NamespacedKey("arc", "travel_anchor_name")
private val ANCHOR_OWNER_KEY = NamespacedKey("arc", "travel_anchor_owner")
private val ANCHOR_MATERIAL_KEY = NamespacedKey("arc", "travel_anchor_material")
private val ANCHOR_PUBLIC_KEY = NamespacedKey("arc", "travel_anchor_public")
private val ANCHOR_ITEM_KEY = NamespacedKey("arc", "travel_anchor_item")
private val SHARED_ANCHOR_ITEM_KEY = NamespacedKey("arc", "travel_anchor_shared_item")
private val STAFF_ITEM_KEY = NamespacedKey("arc", "travel_anchor_staff")
private val ITEM_OWNER_KEY = NamespacedKey("arc", "travel_anchor_item_owner")
private const val TELEPORT_COOLDOWN_MILLIS = 500L
internal const val MAX_ANCHOR_NAME_LENGTH = 32
internal const val MAX_ACCESS_INPUT_LENGTH = 1024
private const val MAX_GIVE_AMOUNT = 4096
private const val ADMIN_PERMISSION = "arc.travelanchors.admin"
private const val PROXY_DEPTH = 0.03f
private const val OCCLUDED_PROXY_CLEARANCE = 0.06
private const val PLAYER_HALF_WIDTH = 0.3
private const val DISPLAY_VIEW_RANGE = 16f
internal const val TRAVEL_ANCHOR_DISPLAY_SHELL_EPSILON = 0.01f
internal const val LEGACY_TRAVEL_ANCHOR_PREVIEW_TAG = "arc_travel_anchor_preview"
internal const val LEGACY_TRAVEL_ANCHOR_LABEL_TAG = "arc_travel_anchor_label"

internal fun isLegacyTravelAnchorPreview(tags: Set<String>): Boolean =
    LEGACY_TRAVEL_ANCHOR_PREVIEW_TAG in tags

internal fun isLegacyTravelAnchorLabel(tags: Set<String>): Boolean =
    LEGACY_TRAVEL_ANCHOR_LABEL_TAG in tags

private fun packetDisplayTransformation(
    x: Float,
    y: Float,
    z: Float,
): Transformation =
    Transformation(
        Vector3f(),
        AxisAngle4f(),
        Vector3f(x, y, z),
        AxisAngle4f(),
    )

private const val DEFAULT_TELEPORT_PORTAL_ITEM = "origin_gate_portals:origin_portal"
private val DEFAULT_DISPLAY_MATERIALS = listOf(
    Material.LODESTONE,
    Material.RESPAWN_ANCHOR,
    Material.CRYING_OBSIDIAN,
    Material.OBSIDIAN,
    Material.AMETHYST_BLOCK,
    Material.SEA_LANTERN,
    Material.END_STONE_BRICKS,
    Material.PURPUR_BLOCK,
    Material.PRISMARINE,
    Material.DEEPSLATE_TILES,
    Material.NETHER_BRICKS,
    Material.MOSS_BLOCK,
)
private const val TELEPORT_PORTAL_TINY_SCALE = 0.02f
private const val TELEPORT_PORTAL_REPLACEMENT_DISTANCE_SQUARED = 2.25
private const val TELEPORT_PORTAL_PARTICLE_RANGE_SQUARED = 48.0 * 48.0
private val RIGHT_CLICK_ACTIONS = setOf(Action.RIGHT_CLICK_AIR, Action.RIGHT_CLICK_BLOCK)

internal data class AimCandidate<T>(
    val target: T,
    val distanceSquared: Double,
    val dot: Double,
    val minimumSelectionDot: Double? = null,
)

internal fun <T> chooseTravelAnchorTarget(
    candidates: Iterable<AimCandidate<T>>,
    maxDistanceSquared: Double,
    minimumDot: Double,
): AimCandidate<T>? =
    candidates
        .asSequence()
        .filter { it.distanceSquared <= maxDistanceSquared && it.dot >= (it.minimumSelectionDot ?: minimumDot) }
        .maxWithOrNull(compareBy<AimCandidate<T>> { it.dot }.thenBy { -it.distanceSquared })

internal fun travelAnchorScale(
    dot: Double,
    minimumVisibleDot: Double,
    minimumScale: Float,
    maximumScale: Float,
    distance: Double = Double.POSITIVE_INFINITY,
    scaleStartDistance: Double = 0.0,
    fullScaleDistance: Double = 0.0,
): Float {
    val aimProgress = ((dot - minimumVisibleDot) / (1.0 - minimumVisibleDot)).coerceIn(0.0, 1.0)
    val distanceProgress = if (fullScaleDistance > scaleStartDistance) {
        ((distance - scaleStartDistance) / (fullScaleDistance - scaleStartDistance)).coerceIn(0.0, 1.0)
    } else {
        1.0
    }
    val effectiveMaximum = minimumScale + (maximumScale - minimumScale) * distanceProgress.toFloat()
    return minimumScale + (effectiveMaximum - minimumScale) * aimProgress.toFloat()
}

internal fun travelAnchorTeleportPortalScale(
    tick: Int,
    openingTicks: Int,
    holdTicks: Int,
    closingTicks: Int,
): Float? = when {
    tick < 0 -> null
    tick <= openingTicks -> {
        val progress = (tick.toFloat() / openingTicks).coerceIn(0f, 1f)
        val remaining = 1f - progress
        val fastEaseOut = 1f - (remaining * remaining * remaining)
        TELEPORT_PORTAL_TINY_SCALE + ((1f - TELEPORT_PORTAL_TINY_SCALE) * fastEaseOut)
    }
    tick <= openingTicks + holdTicks -> 1f
    tick <= openingTicks + holdTicks + closingTicks ->
        originGateClosingScale(tick - openingTicks - holdTicks, closingTicks)
    else -> null
}

internal fun travelAnchorExpandedSelectionDot(
    baseMinimumDot: Double,
    displayDistance: Double,
    scale: Float,
    groupRadius: Double = 0.0,
): Double {
    val baseAngle = acos(baseMinimumDot.coerceIn(-1.0, 1.0))
    val halfDiagonal = (groupRadius + (1.0 / sqrt(2.0))) * scale
    val apparentRadius = atan2(halfDiagonal, displayDistance.coerceAtLeast(0.01))
    return cos((baseAngle + apparentRadius).coerceAtMost(Math.PI))
}

internal fun travelAnchorAccessDecision(shared: Boolean, ordinaryAccess: Boolean): Boolean =
    shared || ordinaryAccess

internal fun travelAnchorEditDecision(shared: Boolean, isAdmin: Boolean, ownerMatches: Boolean): Boolean =
    if (shared) isAdmin else ownerMatches

internal fun travelAnchorBreakAllowed(ownsAnchor: Boolean, ownsLand: Boolean): Boolean = ownsAnchor || ownsLand

internal fun parseTravelAnchorGiveAmount(raw: String?): Int? =
    (raw ?: "1").toIntOrNull()?.takeIf { it in 1..MAX_GIVE_AMOUNT }

internal fun travelAnchorElevatorTargetY(sourceY: Int, candidateYs: Iterable<Int>, upward: Boolean): Int? =
    candidateYs
        .filter { if (upward) it > sourceY else it < sourceY }
        .minByOrNull { kotlin.math.abs(it - sourceY) }

internal fun travelAnchorTargetMessage(hasAnchorBelow: Boolean, staffHeld: Boolean): String? =
    when {
        hasAnchorBelow -> "target-anchor"
        staffHeld -> "target-staff"
        else -> null
    }

internal data class TravelAnchorSneakTarget<T>(val target: T, val enforceCooldown: Boolean)

internal fun <T> travelAnchorSneakTarget(aimed: T?, elevatorDown: T?): TravelAnchorSneakTarget<T>? =
    aimed?.let { TravelAnchorSneakTarget(it, enforceCooldown = true) }
        ?: elevatorDown?.let { TravelAnchorSneakTarget(it, enforceCooldown = false) }

internal fun travelAnchorDenialMessage(featureAvailable: Boolean, ownerAllowed: Boolean): String? =
    when {
        !featureAvailable -> "wrong-world"
        !ownerAllowed -> "no-permission"
        else -> null
    }

internal fun travelAnchorDisplayDistance(actualDistance: Double, proxyDistance: Double): Double =
    min(actualDistance, proxyDistance)

internal fun travelAnchorOccludedProxyDistance(actualDistance: Double, hitDistance: Double): Double =
    DisplayGeometry.clipDistance(actualDistance, hitDistance, OCCLUDED_PROXY_CLEARANCE, OCCLUDED_PROXY_CLEARANCE)

internal fun travelAnchorOccludedProxyScale(scale: Float, actualDistance: Double, displayDistance: Double): Float =
    if (actualDistance <= 0.0 || displayDistance >= actualDistance) scale
    else DisplayGeometry.distanceCompensatedScale(scale, actualDistance, displayDistance)

internal fun travelAnchorSupportColumns(x: Double, z: Double): List<Pair<Int, Int>> {
    val centerX = floor(x).toInt()
    val centerZ = floor(z).toInt()
    val minX = floor(x - PLAYER_HALF_WIDTH).toInt()
    val maxX = floor(x + PLAYER_HALF_WIDTH).toInt()
    val minZ = floor(z - PLAYER_HALF_WIDTH).toInt()
    val maxZ = floor(z + PLAYER_HALF_WIDTH).toInt()
    if (minX == maxX && minZ == maxZ) return listOf(centerX to centerZ)
    return buildList(4) {
        add(centerX to centerZ)
        for (columnX in minX..maxX) for (columnZ in minZ..maxZ) {
            if (columnX != centerX || columnZ != centerZ) add(columnX to columnZ)
        }
    }
}

internal fun travelAnchorBelow(
    location: Location,
    anchors: Set<TravelAnchorPosition>,
    isAnchor: (Block) -> Boolean,
): TravelAnchorPosition? {
    if (anchors.isEmpty()) return null
    val world = location.world
    val worldId = world.uid
    val columns = travelAnchorSupportColumns(location.x, location.z)
    // Both samples often land on the same floor. Resolve blocks only at registered positions.
    for (y in floor(location.y - 0.08).toInt() downTo floor(location.y - 0.4).toInt()) {
        for ((x, z) in columns) {
            val position = TravelAnchorPosition(worldId, x, y, z)
            if (position in anchors && isAnchor(world.getBlockAt(x, y, z))) return position
        }
    }
    return null
}

internal fun travelAnchorLabelScale(distance: Double, minimumScale: Float, maximumScale: Float): Float =
    (distance / 8.0).toFloat().coerceIn(minimumScale, maximumScale)
        .coerceAtMost((distance * 0.16).toFloat())

internal fun travelAnchorDisplayCenter(eye: Location, target: Location, distance: Double): Location =
    eye.clone().add(target.toVector().subtract(eye.toVector()).normalize().multiply(distance)).apply {
        yaw = 0f
        pitch = 0f
    }

internal fun travelAnchorTeleportPortalCenter(
    location: Location,
    verticalOffset: Double,
    behindPlayerOffset: Double,
    yawOffsetDegrees: Float,
): Location {
    val yawRadians = Math.toRadians(location.yaw.toDouble())
    return location.clone().apply {
        x += sin(yawRadians) * behindPlayerOffset
        y += verticalOffset
        z -= cos(yawRadians) * behindPlayerOffset
        yaw = ((location.yaw + yawOffsetDegrees + 540f) % 360f) - 180f
        pitch = 0f
    }
}

internal data class TravelAnchorTeleportPortalOffsets(
    val vertical: Double,
    val behindPlayer: Double,
    val yawDegrees: Float,
)

internal fun Config.travelAnchorTeleportPortalOffsets(
    path: String = "visual.teleport-portal",
): TravelAnchorTeleportPortalOffsets = TravelAnchorTeleportPortalOffsets(
    vertical = real("$path.vertical-offset", 1.65).coerceIn(-6.0, 12.0),
    behindPlayer = real("$path.behind-player-offset", 0.35).coerceIn(0.0, 4.0),
    yawDegrees = real("$path.yaw-offset-degrees", 180.0).toFloat().coerceIn(-360f, 360f),
)

internal fun Config.travelAnchorDestinationPortalVisibleToTeleportedPlayer(
    path: String = "visual.teleport-portal",
): Boolean = bool("$path.destination-visible-to-teleported-player", true)

internal data class TravelAnchorDisplayTuning(
    val minimumScale: Float,
    val maximumScale: Float,
    val scaleStartDistance: Double,
    val fullScaleDistance: Double,
    val maximumGroupBlocks: Int,
)

internal fun Config.travelAnchorDisplayTuning(): TravelAnchorDisplayTuning {
    val minimumScale = real("visual.minimum-scale", 1.0).toFloat().coerceIn(1.0f, 6.0f)
    val maximumScale = real("visual.maximum-scale", 3.0).toFloat().coerceIn(minimumScale, 6.0f)
    val scaleStartDistance = real("visual.scale-start-distance", 15.0).coerceIn(0.0, 4095.0)
    return TravelAnchorDisplayTuning(
        minimumScale = minimumScale,
        maximumScale = maximumScale,
        scaleStartDistance = scaleStartDistance,
        fullScaleDistance = real("visual.full-scale-distance", 48.0)
            .coerceIn(1.0, 4096.0)
            .coerceAtLeast(scaleStartDistance + 1.0),
        maximumGroupBlocks = integer("visual.maximum-group-blocks", 10).coerceIn(1, 32),
    )
}

internal data class TravelAnchorDisplayShape(val cameraFacing: Boolean, val depth: Float)

internal fun travelAnchorDisplayShape(
    actualDistance: Double,
    proxyDistance: Double,
    scale: Float,
    occluded: Boolean = false,
): TravelAnchorDisplayShape =
    if (occluded || actualDistance > proxyDistance) TravelAnchorDisplayShape(cameraFacing = true, depth = PROXY_DEPTH)
    else TravelAnchorDisplayShape(cameraFacing = false, depth = scale)

internal enum class TravelAnchorInteraction { IGNORE, RENAME, TELEPORT }

internal fun travelAnchorInteraction(clickedAnchor: Boolean, staffHeld: Boolean): TravelAnchorInteraction =
    when {
        staffHeld -> TravelAnchorInteraction.TELEPORT
        clickedAnchor -> TravelAnchorInteraction.RENAME
        else -> TravelAnchorInteraction.IGNORE
    }

internal fun normalizeTravelAnchorName(raw: String): String? {
    val name = raw.trim()
    return name.takeIf {
        it.isNotEmpty() &&
            it.codePointCount(0, it.length) <= MAX_ANCHOR_NAME_LENGTH &&
            it.none(Character::isISOControl)
    }
}

internal fun normalizeTravelAnchorAccessNames(raw: String): List<String>? {
    if (raw.length > MAX_ACCESS_INPUT_LENGTH) return null
    if (raw.isBlank()) return emptyList()
    val names = raw.split(',', '\n', ' ', '\t').filter(String::isNotBlank).distinctBy { it.lowercase() }
    return names.takeIf { it.isNotEmpty() && it.all { name -> name.matches(Regex("[A-Za-z0-9_]{3,16}")) } }
}

internal data class TravelAnchorNameEntry(val x: Int, val y: Int, val z: Int, val name: String)

internal data class TravelAnchorOwnerEntry(val x: Int, val y: Int, val z: Int, val owner: String)

internal data class TravelAnchorMaterialEntry(val x: Int, val y: Int, val z: Int, val material: Material)

internal data class TravelAnchorAccessEntry(val owner: String, val players: Set<String>)

internal fun travelAnchorIdentityAllows(
    owner: String?,
    playerName: String,
    playerId: UUID,
    legacyName: (UUID) -> String? = { null },
): Boolean {
    if (owner == null || owner.equals(playerName, ignoreCase = true)) return true
    val legacyId = runCatching { UUID.fromString(owner) }.getOrNull() ?: return false
    return legacyId == playerId || legacyName(legacyId)?.equals(playerName, ignoreCase = true) == true
}

internal fun normalizeTravelAnchorOwner(owner: String, legacyName: (UUID) -> String?): String {
    val legacyId = runCatching { UUID.fromString(owner) }.getOrNull() ?: return owner
    return legacyName(legacyId)?.takeIf(String::isNotBlank) ?: owner
}

internal fun travelAnchorAccessAllows(
    owner: String?,
    playerName: String,
    playerId: UUID,
    sharedPlayers: Set<String>,
    legacyName: (UUID) -> String? = { null },
): Boolean =
    travelAnchorIdentityAllows(owner, playerName, playerId, legacyName) ||
        sharedPlayers.any { travelAnchorIdentityAllows(it, playerName, playerId, legacyName) }

internal fun encodeTravelAnchorNames(entries: Iterable<TravelAnchorNameEntry>): String =
    entries
        .sortedWith(compareBy(TravelAnchorNameEntry::x, TravelAnchorNameEntry::y, TravelAnchorNameEntry::z))
        .joinToString("\n") { entry ->
            val name = Base64.getUrlEncoder().withoutPadding()
                .encodeToString(entry.name.toByteArray(StandardCharsets.UTF_8))
            "${entry.x},${entry.y},${entry.z}|$name"
        }

internal fun decodeTravelAnchorNames(encoded: String): List<TravelAnchorNameEntry> =
    encoded.lineSequence().mapNotNull { line ->
        runCatching {
            val (coordinates, encodedName) = line.split('|', limit = 2).takeIf { it.size == 2 } ?: return@runCatching null
            val parts = coordinates.split(',').takeIf { it.size == 3 } ?: return@runCatching null
            val name = normalizeTravelAnchorName(
                String(Base64.getUrlDecoder().decode(encodedName), StandardCharsets.UTF_8),
            ) ?: return@runCatching null
            TravelAnchorNameEntry(parts[0].toInt(), parts[1].toInt(), parts[2].toInt(), name)
        }.getOrNull()
    }.toList()

internal fun encodeTravelAnchorOwners(entries: Iterable<TravelAnchorOwnerEntry>): String =
    entries
        .sortedWith(compareBy(TravelAnchorOwnerEntry::x, TravelAnchorOwnerEntry::y, TravelAnchorOwnerEntry::z))
        .joinToString("\n") { entry -> "${entry.x},${entry.y},${entry.z}|${entry.owner}" }

internal fun decodeTravelAnchorOwners(encoded: String): List<TravelAnchorOwnerEntry> =
    encoded.lineSequence().mapNotNull { line ->
        runCatching {
            val (coordinates, owner) = line.split('|', limit = 2).takeIf { it.size == 2 } ?: return@runCatching null
            val parts = coordinates.split(',').takeIf { it.size == 3 } ?: return@runCatching null
            TravelAnchorOwnerEntry(parts[0].toInt(), parts[1].toInt(), parts[2].toInt(), owner)
        }.getOrNull()
    }.toList()

internal fun encodeTravelAnchorMaterials(entries: Iterable<TravelAnchorMaterialEntry>): String =
    entries
        .sortedWith(compareBy(TravelAnchorMaterialEntry::x, TravelAnchorMaterialEntry::y, TravelAnchorMaterialEntry::z))
        .joinToString("\n") { entry -> "${entry.x},${entry.y},${entry.z}|${entry.material.name}" }

internal fun travelAnchorDisplayMaterial(raw: String): Material? =
    Material.getMaterial(raw.trim().uppercase(Locale.ROOT))
        ?.takeIf(Material::isBlock)

internal fun decodeTravelAnchorMaterials(encoded: String): List<TravelAnchorMaterialEntry> =
    encoded.lineSequence().mapNotNull { line ->
        runCatching {
            val (coordinates, rawMaterial) = line.split('|', limit = 2).takeIf { it.size == 2 } ?: return@runCatching null
            val parts = coordinates.split(',').takeIf { it.size == 3 } ?: return@runCatching null
            val material = travelAnchorDisplayMaterial(rawMaterial)
                ?: return@runCatching null
            TravelAnchorMaterialEntry(parts[0].toInt(), parts[1].toInt(), parts[2].toInt(), material)
        }.getOrNull()
    }.toList()

internal fun encodeTravelAnchorAccess(entries: Iterable<TravelAnchorAccessEntry>): String =
    entries
        .filter { it.players.isNotEmpty() }
        .sortedBy { it.owner.lowercase() }
        .joinToString("\n") { entry ->
            "${entry.owner}|${entry.players.sortedWith(String.CASE_INSENSITIVE_ORDER).joinToString(",")}"
        }

internal fun decodeTravelAnchorAccess(encoded: String): List<TravelAnchorAccessEntry> =
    encoded.lineSequence().mapNotNull { line ->
        runCatching {
            val (owner, players) = line.split('|', limit = 2).takeIf { it.size == 2 } ?: return@runCatching null
            TravelAnchorAccessEntry(
                owner,
                players.split(',').filter(String::isNotBlank).toCollection(linkedSetOf()),
            )
        }.getOrNull()
    }.toList()

internal data class TravelAnchorPosition(val worldId: UUID, val x: Int, val y: Int, val z: Int) {
    fun distanceFrom(eye: Location): Int {
        val dx = x + 0.5 - eye.x
        val dy = y + 0.5 - eye.y
        val dz = z + 0.5 - eye.z
        return sqrt(dx * dx + dy * dy + dz * dz).roundToInt()
    }

    val chunkX: Int get() = x shr 4
    val chunkZ: Int get() = z shr 4

    fun block(): Block? = Bukkit.getWorld(worldId)?.takeIf { it.isChunkLoaded(chunkX, chunkZ) }?.getBlockAt(x, y, z)

    companion object {
        fun of(block: Block) = TravelAnchorPosition(block.world.uid, block.x, block.y, block.z)

        fun of(worldId: UUID, x: Int, y: Int, z: Int) = TravelAnchorPosition(worldId, x, y, z)
    }
}

internal fun clusterTravelAnchorPositions(
    positions: Iterable<TravelAnchorPosition>,
): List<List<TravelAnchorPosition>> {
    val remaining = positions.toMutableSet()
    val order = compareBy<TravelAnchorPosition>({ it.worldId.toString() }, { it.y }, { it.x }, { it.z })
    return buildList {
        while (remaining.isNotEmpty()) {
            val seed = checkNotNull(remaining.minWithOrNull(order))
            remaining.remove(seed)
            val group = mutableListOf(seed)
            val queue = ArrayDeque<TravelAnchorPosition>().apply { add(seed) }
            while (queue.isNotEmpty()) {
                val current = queue.removeFirst()
                for (deltaX in -1..1) {
                    for (deltaZ in -1..1) {
                        if (deltaX == 0 && deltaZ == 0) continue
                        val neighbour = TravelAnchorPosition(
                            current.worldId,
                            current.x + deltaX,
                            current.y,
                            current.z + deltaZ,
                        )
                        if (remaining.remove(neighbour)) {
                            group += neighbour
                            queue += neighbour
                        }
                    }
                }
            }
            add(group.sortedWith(order))
        }
    }
}

internal fun travelAnchorDisplayMembers(
    positions: List<TravelAnchorPosition>,
    maximumBlocks: Int,
): List<TravelAnchorPosition> = positions.take(maximumBlocks.coerceAtLeast(1))

internal fun travelAnchorGroupContainsSource(
    positions: List<TravelAnchorPosition>,
    source: TravelAnchorPosition?,
): Boolean = source != null && source in positions

internal fun travelAnchorGroupRadius(positions: List<TravelAnchorPosition>): Double {
    if (positions.isEmpty()) return 0.0
    val centerX = positions.sumOf { it.x + 0.5 } / positions.size
    val centerZ = positions.sumOf { it.z + 0.5 } / positions.size
    return positions.maxOf { position ->
        val x = position.x + 0.5 - centerX
        val z = position.z + 0.5 - centerZ
        sqrt(x * x + z * z)
    }
}

internal data class TravelAnchorDisplayOffset(val x: Double, val y: Double, val z: Double)

internal fun travelAnchorDisplayOffset(
    position: TravelAnchorPosition,
    centerX: Double,
    centerY: Double,
    centerZ: Double,
    scale: Float,
): TravelAnchorDisplayOffset = TravelAnchorDisplayOffset(
    x = (position.x + 0.5 - centerX) * scale,
    y = (position.y + 0.5 - centerY) * scale,
    z = (position.z + 0.5 - centerZ) * scale,
)

internal data class TravelAnchorDisplayShell(
    val width: Float,
    val height: Float,
    val depth: Float,
) {
    val originX: Float get() = -width / 2f
    val originY: Float get() = -height / 2f
    val originZ: Float get() = -depth / 2f
}

internal fun travelAnchorDisplayShell(
    logicalScale: Float, logicalDepth: Float, projectionRatio: Float = 1f,
): TravelAnchorDisplayShell {
    val epsilon = TRAVEL_ANCHOR_DISPLAY_SHELL_EPSILON * projectionRatio
    return TravelAnchorDisplayShell(logicalScale + epsilon, logicalScale + epsilon, logicalDepth + epsilon)
}

private data class TravelAnchorDisplayKey(
    val group: TravelAnchorPosition,
    val member: TravelAnchorPosition,
)

// Assign slots before testing the view cone. Turning, walking and changing altitude
// must never move a destination out from under the crosshair.
internal fun travelAnchorDimensionMarker(
    eye: Location, environment: World.Environment, index: Int, count: Int, distance: Double,
): Location {
    val elevation = Math.toRadians(when (environment) {
        World.Environment.NETHER -> -50.0
        World.Environment.THE_END -> 50.0
        else -> 24.0
    })
    val yaw = Math.toRadians((index - (count - 1) / 2.0) * min(24.0, 360.0 / count))
    val horizontal = cos(elevation) * distance
    return eye.clone().add(-sin(yaw) * horizontal, sin(elevation) * distance, cos(yaw) * horizontal)
}

private data class TravelAnchorRenderCandidate(
    val key: TravelAnchorPosition,
    val destination: TravelAnchorPosition,
    val members: List<TravelAnchorPosition>,
    val center: Location,
    val distanceSquared: Double,
    val dot: Double,
    val minimumSelectionDot: Double,
    val displayDistance: Double,
    val displayScale: Float,
    val occluded: Boolean,
    val remoteWorld: String? = null,
)

private data class TravelAnchorTeleportPortalSettings(
    val gate: PortalOriginGateSettings,
    val holdTicks: Int,
    val behindPlayerOffset: Double,
    val destinationVisibleToTeleportedPlayer: Boolean,
)

private class ActiveTravelAnchorTeleportPortal(
    val centers: List<Location>,
    val handles: List<PortalOriginGateHandle>,
) {
    var task: ScheduledTask? = null
}

private class TravelAnchorPacketPortalHandle(
    private val display: PacketItemDisplay,
    private val soundLocation: Location,
    private val settings: PortalOriginGateSettings,
) : PortalOriginGateHandle {
    override val isValid: Boolean
        get() = display.isValid

    override fun updateScale(multiplier: Float) {
        if (!isValid) return
        display.transformation = packetDisplayTransformation(
            settings.width * multiplier,
            settings.height * multiplier,
            1f,
        )
    }

    override fun playOpeningSound() {
        if (settings.openingSoundEnabled && isValid) {
            soundLocation.world?.playSound(
                soundLocation,
                settings.openingSoundId,
                SoundCategory.BLOCKS,
                settings.openingSoundVolume,
                settings.openingSoundPitch,
            )
        }
    }

    override fun remove() {
        if (isValid) display.remove()
    }
}

private data class TravelAnchorSettings(
    val worlds: Set<String>,
    val worldNames: Map<String, String>,
    val range: Double,
    val maximumTargets: Int,
    val visibleDot: Double,
    val selectionDot: Double,
    val minimumScale: Float,
    val maximumScale: Float,
    val scaleStartDistance: Double,
    val fullScaleDistance: Double,
    val maximumGroupBlocks: Int,
    val labelMinimumScale: Float,
    val labelMaximumScale: Float,
    val proxyDistance: Double,
    val updateTicks: Long,
    val teleportPortal: TravelAnchorTeleportPortalSettings?,
    val anchorMaterial: Material,
    val displayMaterial: Material,
    val displayMaterials: List<Material>,
    val staffMaterial: Material,
    val anchorModelData: Int,
    val staffModelData: Int,
    private val source: Config,
) {
    fun allowsWorld(name: String): Boolean = worlds.isEmpty() || name in worlds

    fun anchorItem(ownerName: String): ItemStack =
        anchorStack(ownerName).withOwner(ownerName)

    fun tradeAnchorPair(): ItemStack? =
        anchorStack("тот, кто установит").takeIf { it.maxStackSize >= 2 }?.apply { amount = 2 }

    fun sharedAnchorItem(): ItemStack =
        anchorStack(source.string("items.anchor.shared-owner", "Общий")).withMarker(SHARED_ANCHOR_ITEM_KEY)

    private fun anchorStack(ownerLabel: String): ItemStack =
        itemStack(anchorMaterial) {
            configuredItem("anchor", anchorModelData, ownerLabel)
        }.withMarker(ANCHOR_ITEM_KEY)

    fun staffItem(ownerName: String): ItemStack =
        itemStack(staffMaterial) {
            configuredItem("staff", staffModelData)
            glowing()
        }.withMarker(STAFF_ITEM_KEY).withOwner(ownerName)

    fun message(key: String, vararg replacements: Pair<String, String>): Component {
        var text = TextUtil.mm(source.string("messages.$key", ""), true)
        replacements.forEach { (placeholder, value) ->
            text = text.replaceText { it.matchLiteral(placeholder).replacement(Component.text(value)) }
        }
        return text
    }

    val hud = TravelAnchorHud(source, worldNames)
    val prompts = TravelAnchorPrompts()
    val dialogs = TravelAnchorDialogs(source, worldNames)

    fun defaultAnchorName(): String = source.string("naming.default-name", "Путевой якорь")

    private fun ItemStackDslBuilder.configuredItem(key: String, modelData: Int, ownerName: String? = null) {
        display(source.string("items.$key.name", ""))
        loreComponents(source.stringList("items.$key.lore").map { line ->
            ControlIcons.render(TextUtil.mm(line, true)).replaceText {
                it.matchLiteral("%owner%").replacement(Component.text(ownerName.orEmpty()))
            }
        })
        if (modelData > 0) modelData(modelData)
        hideAll()
    }
}

private fun ItemStack.withMarker(key: NamespacedKey): ItemStack = apply {
    editMeta { it.persistentDataContainer.set(key, PersistentDataType.BYTE, 1.toByte()) }
}

private fun ItemStack.withOwner(ownerName: String): ItemStack = apply {
    editMeta { it.persistentDataContainer.set(ITEM_OWNER_KEY, PersistentDataType.STRING, ownerName) }
}

private fun ItemStack?.hasMarker(key: NamespacedKey): Boolean =
    this?.persistentDataContainer?.has(key, PersistentDataType.BYTE) == true

private fun ItemStack?.owner(): String? =
    this?.persistentDataContainer?.get(ITEM_OWNER_KEY, PersistentDataType.STRING)

private object TravelAnchorConfig {
    fun load(dataPath: Path): TravelAnchorSettings {
        val source = ConfigManager.ofModule(dataPath, "teleport-anchors.yml")
        source.mergeMissingFromBundled("modules/teleport-anchors.yml")
        val visibleAngle = source.real("targeting.visible-angle-degrees", 70.0).coerceIn(10.0, 89.0)
        val selectionAngle = source.real("targeting.selection-angle-degrees", 10.0).coerceIn(1.0, visibleAngle)
        val displayMaterial = source.material("visual.block-material", Material.LODESTONE, requireBlock = true)
        val displayMaterials = source.stringList("visual.allowed-block-materials", DEFAULT_DISPLAY_MATERIALS.map(Material::name))
            .mapNotNull { raw ->
                travelAnchorDisplayMaterial(raw) ?: run {
                    warn("TRAVEL_ANCHORS phase=CONFIG reason=invalid-display-material-whitelist value={}", raw)
                    null
                }
            }
            .distinct()
            .let { options -> if (displayMaterial in options) options else listOf(displayMaterial) + options }
        val displayTuning = source.travelAnchorDisplayTuning()
        return TravelAnchorSettings(
            worlds = source.stringList("worlds").toSet(),
            worldNames = ConfigManager.of(dataPath, "modules/misc.yml").map("world-names"),
            range = source.real("targeting.range", 1024.0).coerceIn(8.0, 4096.0),
            maximumTargets = source.integer("targeting.maximum-targets", 24).coerceIn(1, 64),
            visibleDot = cos(Math.toRadians(visibleAngle)),
            selectionDot = cos(Math.toRadians(selectionAngle)),
            minimumScale = displayTuning.minimumScale,
            maximumScale = displayTuning.maximumScale,
            scaleStartDistance = displayTuning.scaleStartDistance,
            fullScaleDistance = displayTuning.fullScaleDistance,
            maximumGroupBlocks = displayTuning.maximumGroupBlocks,
            labelMinimumScale = source.real("visual.label-minimum-scale", 1.8).toFloat().coerceIn(0.5f, 8.0f),
            labelMaximumScale = source.real("visual.label-maximum-scale", 6.0).toFloat().coerceIn(0.5f, 12.0f),
            proxyDistance = source.real("visual.proxy-distance", 48.0).coerceIn(16.0, 96.0),
            updateTicks = source.long("visual.update-ticks", 1L).coerceIn(1L, 20L),
            teleportPortal = source.teleportPortal(),
            anchorMaterial = source.material("items.anchor.material", Material.LODESTONE, requireBlock = true),
            displayMaterial = displayMaterial,
            displayMaterials = displayMaterials,
            staffMaterial = source.material("items.staff.material", Material.BLAZE_ROD, requireBlock = false),
            anchorModelData = source.integer("items.anchor.custom-model-data", 0).coerceAtLeast(0),
            staffModelData = source.integer("items.staff.custom-model-data", 0).coerceAtLeast(0),
            source = source,
        ).let { settings ->
            settings.copy(
                labelMaximumScale = settings.labelMaximumScale.coerceAtLeast(settings.labelMinimumScale),
            )
        }
    }

    private fun Config.material(path: String, fallback: Material, requireBlock: Boolean): Material {
        val raw = string(path, fallback.name)
        val material = Material.matchMaterial(raw)?.takeIf { it.isItem && (!requireBlock || it.isBlock) }
        if (material != null) return material
        warn("TRAVEL_ANCHORS phase=CONFIG reason=invalid-material path={} value={} fallback={}", path, raw, fallback)
        return fallback
    }

    private fun Config.teleportPortal(): TravelAnchorTeleportPortalSettings? {
        val path = "visual.teleport-portal"
        if (!bool("$path.enabled", true)) return null

        val itemId = string("$path.item", DEFAULT_TELEPORT_PORTAL_ITEM).trim().lowercase()
        if (NamespacedKey.fromString(itemId) == null) {
            warn("TRAVEL_ANCHORS phase=CONFIG reason=invalid-teleport-portal-item path={}.item value={}", path, itemId)
            return null
        }
        val openingTicks = integer("$path.opening-ticks", 5).coerceIn(1, 20)
        val holdTicks = integer("$path.hold-ticks", 20).coerceIn(0, 40)
        val closingTicks = integer("$path.closing-ticks", 4).coerceIn(1, 20)
        val width = real("$path.width", 3.6).toFloat().coerceIn(0.1f, 12.0f)
        val height = real("$path.height", 5.0).toFloat().coerceIn(0.1f, 12.0f)
        val offsets = travelAnchorTeleportPortalOffsets(path)
        val viewRange = real("$path.view-range", 2.0).toFloat().coerceIn(0.1f, 4.0f)
        val gate = PortalOriginGateSettings(
            defaultStyle = PortalVisualStyle.ORIGIN,
            itemIds = mapOf(PortalVisualStyle.ORIGIN to itemId),
            openingStartTick = 0,
            openingDurationTicks = openingTicks,
            openingCurve = OriginGateOpeningCurve.DRAMATIC,
            closingDurationTicks = closingTicks,
            width = width,
            height = height,
            verticalOffset = offsets.vertical,
            yawOffsetDegrees = offsets.yawDegrees,
            viewRange = viewRange,
            openingSoundEnabled = false,
            openingSoundDelayTicks = 0,
            openingSoundId = "minecraft:block.end_portal.spawn",
            openingSoundVolume = 1f,
            openingSoundPitch = 1f,
            suctionEnabled = true,
            suctionStreams = 6,
            reducedSuctionStreams = 2,
            suctionPointsPerStream = 2,
            reducedSuctionPointsPerStream = 1,
            suctionRadius = 2.8,
            suctionHeight = 5.0,
            suctionTurns = 1.5,
            suctionParticleSize = 0.55f,
            suctionCoreCount = 6,
        )
        return TravelAnchorTeleportPortalSettings(
            gate = gate,
            holdTicks = holdTicks,
            behindPlayerOffset = offsets.behindPlayer,
            destinationVisibleToTeleportedPlayer = travelAnchorDestinationPortalVisibleToTeleportedPlayer(path),
        )
    }
}

object TravelAnchorsModule : PluginModule, Listener {
    override val name = "TravelAnchors"
    override val priority = 84

    private var settings: TravelAnchorSettings? = null
    private var renderTask: ScheduledTask? = null
    private var packetDisplays: PaperPacketDisplays? = null
    private val activeTeleportPortals = mutableSetOf<ActiveTravelAnchorTeleportPortal>()
    private var networkStore: TravelAnchorNetworkStore? = null
    private val anchors = linkedSetOf<TravelAnchorPosition>()
    private var museum: MuseumAnchorPair? = null
    private val displays = mutableMapOf<UUID, MutableMap<TravelAnchorDisplayKey, PacketBlockDisplay>>()
    private val labels = mutableMapOf<UUID, PacketTextDisplay>()
    private val anchorNames = mutableMapOf<TravelAnchorPosition, String>()
    private val anchorOwners = mutableMapOf<TravelAnchorPosition, String>()
    private val anchorMaterials = mutableMapOf<TravelAnchorPosition, Material>()
    private val publicAnchors = mutableSetOf<TravelAnchorPosition>()
    private val sharedAnchors = mutableSetOf<TravelAnchorPosition>()
    private val routes = mutableMapOf<TravelAnchorPosition, TravelAnchorRoutes>()
    private val guests = TravelAnchorGuests()
    private val sharedAccess = mutableMapOf<String, MutableSet<String>>()
    private val portalDisabledOwners = mutableSetOf<String>()
    private val networkSnapshots = mutableMapOf<String, TravelAnchorNetworkSnapshot>()
    private val pendingAccessGrants = mutableSetOf<Pair<String, String>>()
    private var anchorGroups: List<List<TravelAnchorPosition>>? = null
    private val cooldowns = mutableMapOf<UUID, Long>()
    private class PendingTeleport(val name: String, val started: Long = System.currentTimeMillis())
    private val pendingTeleports = mutableMapOf<UUID, PendingTeleport>()

    val isEnabled: Boolean get() = settings != null

    internal fun diagnostics() = "travelAnchors=$isEnabled indexed=${anchors.size} " +
        "public=${publicAnchors.size} shared=${sharedAnchors.size} networkSnapshots=${networkSnapshots.size}"

    override fun init() {
        shutdown()
        val next = TravelAnchorConfig.load(ARC.instance.dataPath)
        settings = next
        packetDisplays = runCatching { PaperPacketDisplays(ARC.instance, "travel-anchors") }.getOrElse { failure ->
            warn("TRAVEL_ANCHORS phase=DISPLAY reason=packet-service-unavailable", failure)
            settings = null
            return
        }
        Bukkit.getPluginManager().registerEvents(this, ARC.instance)
        removeOrphanDisplays()
        Bukkit.getWorlds().filter { next.allowsWorld(it.name) }.forEach { world ->
            loadAnchorIndex(world)
            if (world.persistentDataContainer.has(ANCHOR_INDEX_KEY, PersistentDataType.INTEGER_ARRAY)) loadSharedAccess(world)
        }
        Bukkit.getWorlds().flatMap { it.loadedChunks.toList() }.forEach(::loadAnchors)
        ARC.redisManager?.let { redis ->
            val localServer = ARC.serverName?.takeIf(String::isNotBlank) ?: run {
                warn("TRAVEL_ANCHORS phase=REDIS reason=missing-local-server-id network catalog is local-only")
                return@let
            }
            networkStore = TravelAnchorNetworkStore(
                redis = redis,
                localServer = localServer,
                runMain = { task ->
                    if (Bukkit.isPrimaryThread()) task.run() else Tasks.scheduler.runSync(task)
                },
                onSnapshot = { snapshot -> networkSnapshots[snapshot.server.lowercase()] = snapshot },
                onAccess = { owner, players ->
                    val key = owner.lowercase()
                    if (players.isEmpty()) sharedAccess.remove(key)
                    else sharedAccess[key] = players.toMutableSet()
                    persistSharedAccess()
                },
                onPortalsEnabled = ::setPortalsEnabledLocal,
            ).also { store ->
                // Local fallback copies must never re-grant a network invitation revoked while offline.
                val legacy = sharedAccess.toMap()
                sharedAccess.clear()
                store.start()
                legacy.forEach { (owner, players) ->
                    val networkOwner = networkPlayerName(owner) ?: return@forEach
                    store.seedAccess(networkOwner, players.mapNotNullTo(linkedSetOf(), ::networkPlayerName))
                }
            }
            publishNetworkSnapshot()
        } ?: warn("TRAVEL_ANCHORS phase=REDIS reason=unavailable network catalog is local-only")
        renderTask = repeating(next.updateTicks.ticks, delay = 1.ticks) { refreshPlayers() }
        info("Travel anchors enabled: anchors={}, range={}, maximum-targets={}", anchors.size, next.range, next.maximumTargets)
    }

    override fun reload() = init()

    override fun shutdown() {
        HandlerList.unregisterAll(this)
        renderTask?.cancel()
        renderTask = null
        activeTeleportPortals.toList().forEach(::removeTeleportPortal)
        networkStore?.close()
        networkStore = null
        displays.values.flatMap { it.values }.forEach { if (it.isValid) it.remove() }
        displays.clear()
        labels.values.forEach { if (it.isValid) it.remove() }
        labels.clear()
        packetDisplays?.close()
        packetDisplays = null
        anchorNames.clear()
        anchorOwners.clear()
        anchorMaterials.clear()
        publicAnchors.clear()
        sharedAnchors.clear()
        routes.clear()
        guests.clear()
        sharedAccess.clear()
        portalDisabledOwners.clear()
        networkSnapshots.clear()
        pendingAccessGrants.clear()
        anchorGroups = null
        anchors.clear()
        museum = null
        cooldowns.clear()
        pendingTeleports.clear()
        settings = null
    }

    fun giveAnchors(player: Player, amount: Int): Int {
        val stacks = createPersonalAnchorStacks(player.name, amount) ?: return 0
        return OpsItemHandlers.giveStacks(player, stacks, dropOverflow = true)
    }

    internal fun createPersonalAnchorStacks(ownerName: String, amount: Int): List<ItemStack>? {
        val current = settings ?: return null
        if (amount !in 1..MAX_GIVE_AMOUNT) return null
        return boundItems(amount) { current.anchorItem(ownerName) }
    }

    internal fun createTradeAnchorPair(): ItemStack? = settings?.tradeAnchorPair()

    fun giveSharedAnchors(player: Player, amount: Int): Int {
        val current = settings ?: return 0
        return giveBoundItems(player, amount, current::sharedAnchorItem)
    }

    fun giveStaffs(player: Player, amount: Int): Int {
        val current = settings ?: return 0
        return giveBoundItems(player, amount) { current.staffItem(player.name) }
    }

    private fun giveBoundItems(player: Player, amount: Int, factory: () -> ItemStack): Int {
        return OpsItemHandlers.giveStacks(player, boundItems(amount, factory), dropOverflow = true)
    }

    private fun boundItems(amount: Int, factory: () -> ItemStack): List<ItemStack> {
        var remaining = amount
        return buildList {
            while (remaining > 0) {
                val stack = factory()
                stack.amount = min(remaining, stack.maxStackSize)
                add(stack)
                remaining -= stack.amount
            }
        }
    }

    fun message(key: String, vararg replacements: Pair<String, String>): Component =
        settings?.message(key, *replacements) ?: Component.empty()

    @EventHandler(priority = EventPriority.LOWEST, ignoreCancelled = true)
    fun guardPlace(event: BlockPlaceEvent) {
        if (!event.itemInHand.hasMarker(ANCHOR_ITEM_KEY)) return
        val shared = event.itemInHand.hasMarker(SHARED_ANCHOR_ITEM_KEY)
        val denial = travelAnchorDenialMessage(
            isFeatureAvailable(event.player),
            shared || itemOwnerAllows(event.itemInHand, event.player),
        )
        if (denial != null) {
            event.isCancelled = true
            sendDenial(event.player, denial, "%owner%" to displayName(event.itemInHand.owner() ?: "не указан"))
        }
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    fun onPlace(event: BlockPlaceEvent) {
        if (!event.canBuild() || !event.itemInHand.hasMarker(ANCHOR_ITEM_KEY)) return
        val blockData = CustomBlockData(event.blockPlaced, ARC.instance)
        val shared = event.itemInHand.hasMarker(SHARED_ANCHOR_ITEM_KEY)
        blockData.set(ANCHOR_BLOCK_KEY, PersistentDataType.BYTE, 1.toByte())
        val position = TravelAnchorPosition.of(event.blockPlaced)
        guests.remove(position)
        if (shared) {
            blockData.set(ANCHOR_SHARED_KEY, PersistentDataType.BYTE, 1.toByte())
            blockData.remove(ANCHOR_OWNER_KEY)
            sharedAnchors += position
            anchorOwners.remove(position)
        } else {
            // Only the placed block acquires an owner. Any anchors still in hand remain transferable.
            val playerName = event.player.name
            val owner = event.itemInHand.owner()?.takeIf { it.equals(playerName, ignoreCase = true) } ?: playerName
            blockData.set(ANCHOR_OWNER_KEY, PersistentDataType.STRING, owner)
            anchorOwners[position] = owner
        }
        if (anchors.add(position)) persistAnchorIndex(event.blockPlaced.world.uid)
        persistAnchorOwners(event.blockPlaced.world.uid)
        persistAnchorShared(event.blockPlaced.world.uid)
        publishNetworkSnapshot()
        event.player.anchorNotice(settings?.message("placed") ?: Component.empty())
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    fun onPick(event: PlayerPickBlockEvent) {
        if (isMuseumPad(event.block)) {
            event.isCancelled = true
            return
        }
        val player = event.player
        if (player.gameMode == GameMode.SPECTATOR || !isAnchor(event.block)) return
        val current = settings ?: return
        val inventory = player.inventory
        val contents = inventory.storageContents
        val selected = inventory.heldItemSlot
        fun usable(item: ItemStack?) = item.hasMarker(ANCHOR_ITEM_KEY) && itemOwnerAllows(item, player)
        val source = if (usable(contents[selected])) selected else (0..35).firstOrNull { usable(contents[it]) }
        val target = when {
            source != null && source in 0..8 -> source
            event.sourceSlot !in 0..8 && event.targetSlot in 0..8 -> event.targetSlot
            else -> (0..8).firstOrNull { contents[it]?.isEmpty != false } ?: selected
        }
        // Paper performs the normal swap, keeping stack size and all item metadata.
        if (source != null) {
            event.sourceSlot = source
            event.targetSlot = target
            return
        }
        event.isCancelled = true
        if (player.gameMode != GameMode.CREATIVE || !isFeatureAvailable(player)) return
        val displaced = contents[target]
        if (displaced != null && !displaced.isEmpty) {
            val free = (0..35).firstOrNull { contents[it]?.isEmpty != false } ?: return
            inventory.setItem(free, displaced)
        }
        // Picking a public or foreign block never clones its ownership or network privileges.
        inventory.setItem(target, current.anchorItem(player.name))
        inventory.heldItemSlot = target
    }

    @EventHandler(priority = EventPriority.LOWEST, ignoreCancelled = true)
    fun guardBreak(event: BlockBreakEvent) {
        if (isMuseumPad(event.block)) {
            event.isCancelled = true
            return
        }
        if (!isAnchor(event.block)) return
        val position = TravelAnchorPosition.of(event.block)
        val ownsAnchor = ownsAnchor(event.player, position)
        val ownsLand = HookRegistry.landsHook?.isLandOwner(event.player, event.block.location) == true
        if (event.player.hasPermission(ADMIN_PERMISSION) || travelAnchorBreakAllowed(ownsAnchor, ownsLand)) {
            if (ownsAnchor) claimAnchor(event.block, event.player)
            return
        }
        event.isCancelled = true
        sendDenial(event.player, "no-permission", "%owner%" to displayName(anchorOwners[position] ?: "не указан"))
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    fun onBreak(event: BlockBreakEvent) {
        if (!isAnchor(event.block)) return
        val position = TravelAnchorPosition.of(event.block)
        val owner = anchorOwners[position] ?: event.player.name
        val shared = position in sharedAnchors
        event.isDropItems = false
        removeAnchor(event.block)
        if (event.player.gameMode != GameMode.CREATIVE) {
            (if (shared) settings?.sharedAnchorItem() else settings?.anchorItem(owner))
                ?.let { event.block.world.dropItemNaturally(event.block.location.add(0.5, 0.5, 0.5), it) }
        }
        event.player.anchorNotice(settings?.message("removed") ?: Component.empty())
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = false)
    fun onInteract(event: PlayerInteractEvent) {
        if (BoardManager.isSigning(event.player.uniqueId)) return
        if (event.action == Action.RIGHT_CLICK_BLOCK && event.clickedBlock?.let(::isMuseumPad) == true) {
            event.isCancelled = true
            if (event.hand == EquipmentSlot.HAND) {
                event.player.anchorNotice(ControlIcons.render("Встань на плиту, наведи прицел на вторую и нажми Shift"))
            }
            return
        }
        if (event.hand != EquipmentSlot.HAND) return
        val clickedAnchor = event.clickedBlock?.takeIf(::isAnchor)
        if (clickedAnchor != null) {
            val clickedPosition = TravelAnchorPosition.of(clickedAnchor)
            if (clickedPosition in publicAnchors && !canAccess(event.player, clickedPosition)) {
                event.isCancelled = true
                grantPublicAccess(event.player, clickedPosition)
                return
            }
        }
        if (event.action !in RIGHT_CLICK_ACTIONS) return
        val held = event.item ?: event.player.inventory.itemInMainHand
        val staffHeld = held.hasMarker(STAFF_ITEM_KEY)
        if (staffHeld && itemOwnerAllows(held, event.player) && !held.owner().equals(event.player.name, ignoreCase = true)) {
            held.withOwner(event.player.name)
        }
        when (travelAnchorInteraction(clickedAnchor != null, staffHeld)) {
            TravelAnchorInteraction.IGNORE -> return
            TravelAnchorInteraction.RENAME -> {
                event.isCancelled = true
                val position = TravelAnchorPosition.of(checkNotNull(clickedAnchor))
                val denial = travelAnchorDenialMessage(
                    isFeatureAvailable(event.player),
                    canAccess(event.player, position),
                )
                if (denial != null) {
                    sendDenial(
                        event.player,
                        denial,
                        "%owner%" to displayName(anchorOwners[position] ?: "не указан"),
                    )
                    return
                }
                ArcMenus.beginDialogFlow(event.player)
                if (ownsAnchor(event.player, position)) {
                    claimAnchor(checkNotNull(clickedAnchor), event.player)
                    openAnchorMenu(event.player, position)
                } else {
                    openNetworkDialog(event.player, position, fromSettings = false)
                }
                return
            }
            TravelAnchorInteraction.TELEPORT -> Unit
        }
        event.isCancelled = true
        val player = event.player
        val denial = travelAnchorDenialMessage(isFeatureAvailable(player), itemOwnerAllows(held, player))
        if (denial != null) {
            sendDenial(player, denial, "%owner%" to displayName(held.owner() ?: "не указан"))
            return
        }
        val source = anchorBelow(player)
        val target = selectTarget(player, source)
        if (target == null) {
            val liftOnly = routes[source]?.active?.isEmpty() == true
            player.anchorNotice(settings?.message(if (liftOnly) "lift-only" else "no-target") ?: Component.empty())
            return
        }
        teleport(player, target, source = source?.takeUnless { museumPeer(it) != null })
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = false)
    fun onSneak(event: PlayerToggleSneakEvent) {
        if (!event.isSneaking) return
        val player = event.player
        if (!isFeatureAvailable(player)) return
        val source = anchorBelowOrDeny(player) ?: return
        val aimed = selectTarget(player, source)
        // The exhibit has one destination. A miss must never open the personal picker or use a lift.
        if (museumPeer(source) != null) {
            if (aimed != null) teleport(player, aimed)
            else player.anchorNotice(ControlIcons.render("Наведи прицел на вторую плиту и нажми Shift"))
            return
        }
        val elevatorTarget = findVerticalTarget(player, source, upward = false)
        val target = travelAnchorSneakTarget(aimed, elevatorTarget)
        if (target == null) {
            if (routes[source]?.active?.isEmpty() == true) return
            if (!denyBlockedVerticalTarget(player, source, upward = false)) {
                ArcMenus.beginDialogFlow(player)
                openDestinations(player, source)
            }
            return
        }
        teleport(player, target.target, source = source.takeIf { aimed != null },
            liftDelta = (target.target.y - source.y).takeUnless { target.enforceCooldown })
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = false)
    fun onJump(event: PlayerJumpEvent) {
        val player = event.player
        if (!isFeatureAvailable(player)) return
        val source = anchorBelowOrDeny(player, event.from) ?: return
        if (museumPeer(source) != null) return
        val target = findVerticalTarget(player, source, upward = true)
        if (target == null) {
            denyBlockedVerticalTarget(player, source, upward = true)
            return
        }
        teleport(player, target, liftDelta = target.y - source.y)
    }

    @EventHandler
    fun onChangedWorld(event: PlayerChangedWorldEvent) {
        pendingTeleports.remove(event.player.uniqueId)
        settings?.prompts?.leave(event.player.uniqueId, System.currentTimeMillis())?.let(event.player::sendActionBar)
        clearDisplays(event.player.uniqueId)
    }

    @EventHandler
    fun onWorldLoad(event: WorldLoadEvent) {
        val world = event.world
        if (settings?.allowsWorld(world.name) != true) return
        loadAnchorIndex(world)
        if (world.persistentDataContainer.has(ANCHOR_ACCESS_KEY, PersistentDataType.STRING)) {
            persistSharedAccess(listOf(world))
        }
    }

    @EventHandler
    fun onQuit(event: PlayerQuitEvent) {
        clearDisplays(event.player.uniqueId)
        cooldowns.remove(event.player.uniqueId)
        pendingTeleports.remove(event.player.uniqueId)
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    fun onHeldItemChange(event: PlayerItemHeldEvent) {
        val player = event.player
        val next = player.inventory.getItem(event.newSlot)
        if (anchorBelow(player) == null && (!next.hasMarker(STAFF_ITEM_KEY) || !itemOwnerAllows(next, player))) {
            clearDisplays(player)
        }
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    fun onChunkLoad(event: ChunkLoadEvent) = loadAnchors(event.chunk)

    @EventHandler(priority = EventPriority.MONITOR)
    fun onEntitiesLoad(event: EntitiesLoadEvent) = removeLegacyOrphanDisplays(event.entities)

    @EventHandler(ignoreCancelled = true)
    fun onBlockExplode(event: BlockExplodeEvent) {
        event.blockList().removeIf(::isProtectedAnchor)
    }

    @EventHandler(ignoreCancelled = true)
    fun onEntityExplode(event: EntityExplodeEvent) {
        event.blockList().removeIf(::isProtectedAnchor)
    }

    @EventHandler(ignoreCancelled = true)
    fun onPistonExtend(event: BlockPistonExtendEvent) {
        if (event.blocks.any(::isProtectedAnchor)) event.isCancelled = true
    }

    @EventHandler(ignoreCancelled = true)
    fun onPistonRetract(event: BlockPistonRetractEvent) {
        if (event.blocks.any(::isProtectedAnchor)) event.isCancelled = true
    }

    private fun Player.anchorNotice(message: Component) {
        settings?.prompts?.notice(uniqueId, System.currentTimeMillis())
        sendActionBar(message)
    }

    private fun hudName(position: TravelAnchorPosition, lift: Boolean = false): String {
        anchorNames[position]?.let { return it }
        val current = checkNotNull(settings)
        if (museumPeer(position) != null) return current.defaultAnchorName()
        return current.hud.unnamed(position, lift)
    }

    private fun beginPending(player: Player, name: String): PendingTeleport {
        val request = PendingTeleport(name)
        pendingTeleports[player.uniqueId] = request
        clearDisplays(player)
        settings?.prompts?.forget(player.uniqueId)
        return request
    }

    private fun refreshPlayers() {
        Bukkit.getOnlinePlayers().forEach(::refreshPlayer)
    }

    private fun refreshPlayer(player: Player) {
        val current = settings ?: return
        if (!isFeatureAvailable(player)) {
            clearDisplays(player)
            return
        }
        val now = System.currentTimeMillis()
        val id = player.uniqueId
        grantPublicAccessAtFeet(player)
        pendingTeleports[id]?.let { pending ->
            if (now - pending.started >= 300) {
                current.prompts.prompt(id, now, pending, repeat = true) { current.hud.loading(pending.name) }
                    ?.let(player::sendActionBar)
            }
            return
        }
        val source = anchorBelow(player)
        val staff = player.inventory.itemInMainHand
        val staffHeld = staff.hasMarker(STAFF_ITEM_KEY) && itemOwnerAllows(staff, player)
        if (source == null && !staffHeld) {
            clearDisplays(player)
            return
        }
        val renderCandidates = visibleCandidates(player, source)
        val selected = current.chooseTarget(renderCandidates)
        render(player, renderCandidates, selected)
        val line = when {
            selected != null -> {
                val key = travelAnchorTargetMessage(source != null, staffHeld) ?: return
                val otherWorld = selected.remoteWorld?.takeUnless { selected.destination.worldId == player.world.uid }
                val distance = if (otherWorld == null) selected.destination.distanceFrom(player.eyeLocation) else 0
                val aim = TravelAnchorAim(key, distance, otherWorld, hudName(selected.destination))
                current.prompts.prompt(id, now, aim, repeat = true) { current.hud.aim(aim) }
            }
            source != null && museumPeer(source) == null -> current.prompts.prompt(id, now, source, repeat = false) {
                val up = findVerticalTarget(player, source, upward = true) != null
                val down = findVerticalTarget(player, source, upward = false) != null
                val filter = routes[source]?.active
                val picker = !down && filter?.isEmpty() != true && findVerticalTarget(source, upward = false) == null &&
                    routeOptions(player, source, filter, groupLocal = true).isNotEmpty()
                current.hud.idle(up, down, picker)
            }
            else -> current.prompts.leave(id, now)
        }
        line?.let(player::sendActionBar)
    }

    private fun groups(): List<List<TravelAnchorPosition>> =
        anchorGroups ?: clusterTravelAnchorPositions(anchors).also { anchorGroups = it }

    private fun visibleCandidates(player: Player, source: TravelAnchorPosition?): List<TravelAnchorRenderCandidate> {
        val current = settings ?: return emptyList()
        val eye = player.eyeLocation
        val direction = eye.direction.normalize()
        val peer = museumPeer(source)
        val groups = if (peer == null) groups() else {
            if (peer.block()?.let(::isMuseumPad) != true) return emptyList()
            listOf(listOf(peer))
        }
        val allowed = routes[source]?.active
        if (allowed != null && allowed.isEmpty()) return emptyList()
        val remoteGroups = mutableListOf<Pair<TravelAnchorPosition, World>>()
        val local = groups.asSequence()
            .filterNot { travelAnchorGroupContainsSource(it, source) }
            .mapNotNull { positions ->
                val world = Bukkit.getWorld(positions.first().worldId) ?: return@mapNotNull null
                if (!current.allowsWorld(world.name)) return@mapNotNull null
                val members = travelAnchorDisplayMembers(
                    positions.filter { (allowed == null || it.routeKey(world) in allowed) && canAccess(player, it) },
                    current.maximumGroupBlocks,
                )
                if (members.isEmpty()) return@mapNotNull null
                if (world.uid != player.world.uid) {
                    remoteGroups += members.first() to world
                    return@mapNotNull null
                }
                val center = Location(
                    player.world,
                    members.sumOf { it.x + 0.5 } / members.size,
                    members.sumOf { it.y + 0.5 } / members.size,
                    members.sumOf { it.z + 0.5 } / members.size,
                )
                val delta = center.toVector().subtract(eye.toVector())
                val distanceSquared = delta.lengthSquared()
                if (distanceSquared > current.range * current.range) {
                    if (source != null) remoteGroups += members.first() to world
                    return@mapNotNull null
                }
                if (distanceSquared <= 0.01) return@mapNotNull null
                val dot = direction.dot(delta.normalize())
                if (dot < current.visibleDot) return@mapNotNull null
                val actualDistance = sqrt(distanceSquared)
                val scale = travelAnchorScale(
                    dot,
                    current.visibleDot,
                    current.minimumScale,
                    current.maximumScale,
                    actualDistance,
                    current.scaleStartDistance,
                    current.fullScaleDistance,
                )
                val occludedDisplayDistance = if (actualDistance <= current.proxyDistance) {
                    occludedDisplayDistance(eye, center, positions)
                } else {
                    null
                }
                val displayDistance = occludedDisplayDistance
                    ?: travelAnchorDisplayDistance(actualDistance, current.proxyDistance)
                val displayScale = if (occludedDisplayDistance != null) {
                    travelAnchorOccludedProxyScale(scale, actualDistance, displayDistance)
                } else {
                    scale
                }
                val destination = members.minBy { position ->
                    val x = position.x + 0.5 - eye.x
                    val y = position.y + 0.5 - eye.y
                    val z = position.z + 0.5 - eye.z
                    x * x + y * y + z * z
                }
                TravelAnchorRenderCandidate(
                    key = positions.first(),
                    destination = destination,
                    members = members,
                    center = center,
                    distanceSquared = distanceSquared,
                    dot = dot,
                    minimumSelectionDot = travelAnchorExpandedSelectionDot(
                        current.selectionDot,
                        displayDistance,
                        displayScale,
                        travelAnchorGroupRadius(members),
                    ),
                    displayDistance = displayDistance,
                    displayScale = displayScale,
                    occluded = occludedDisplayDistance != null,
                )
            }.toList()

        // Distant destinations join the same fixed sky rows as other worlds.
        // Allocate slots before view-cone filtering so turning never rearranges them.
        val remote = remoteGroups
            .groupBy { (_, world) ->
                when (world.environment) {
                    World.Environment.NETHER, World.Environment.THE_END -> world.environment
                    else -> World.Environment.NORMAL
                }
            }
            .flatMap { (environment, row) ->
                row.mapIndexedNotNull { index, (position, world) ->
                    val distance = min(16.0, current.range)
                    val marker = travelAnchorDimensionMarker(eye, environment, index, row.size, distance)
                    val dot = direction.dot(marker.toVector().subtract(eye.toVector()).normalize())
                    if (dot < current.visibleDot) return@mapIndexedNotNull null
                    val scale = travelAnchorScale(dot, current.visibleDot, current.minimumScale, current.maximumScale,
                        current.proxyDistance, current.scaleStartDistance, current.fullScaleDistance)
                    val size = travelAnchorOccludedProxyScale(scale, current.proxyDistance, distance)
                    TravelAnchorRenderCandidate(
                        key = position, destination = position, members = listOf(position), center = marker,
                        distanceSquared = distance * distance, dot = dot,
                        minimumSelectionDot = travelAnchorExpandedSelectionDot(current.selectionDot, distance, size),
                        displayDistance = distance, displayScale = size, occluded = true, remoteWorld = world.name,
                    )
                }
            }
        val candidates = local + remote
        if (candidates.size <= current.maximumTargets) return candidates
        return candidates.sortedWith(compareByDescending<TravelAnchorRenderCandidate> { it.dot }
            .thenBy { it.distanceSquared }).take(current.maximumTargets)
    }

    private fun selectTarget(player: Player, source: TravelAnchorPosition?): TravelAnchorPosition? {
        val current = settings ?: return null
        return current.chooseTarget(visibleCandidates(player, source))?.destination
    }

    private fun TravelAnchorSettings.chooseTarget(candidates: List<TravelAnchorRenderCandidate>) =
        chooseTravelAnchorTarget(
            candidates.map { AimCandidate(it, it.distanceSquared, it.dot, it.minimumSelectionDot) },
            range * range, selectionDot,
        )?.target

    private fun render(
        player: Player,
        candidates: List<TravelAnchorRenderCandidate>,
        selected: TravelAnchorRenderCandidate?,
    ) {
        val current = settings ?: return
        val playerDisplays = displays.getOrPut(player.uniqueId, ::linkedMapOf)
        val desired = candidates.flatMapTo(hashSetOf()) { candidate ->
            candidate.members.map { member -> TravelAnchorDisplayKey(candidate.key, member) }
        }
        playerDisplays.keys.filterNot { it in desired }.toList().forEach { key ->
            playerDisplays.remove(key)?.let {
                it.hideFrom(player)
                it.remove()
            }
        }
        val eye = player.eyeLocation
        candidates.forEach { candidate ->
            val actualDistance = sqrt(candidate.distanceSquared)
            // A Nether marker usually lies behind the floor. Pull the whole icon
            // forward along its ray, without moving the aim point or enlarging it.
            val distance = if (candidate.remoteWorld != null) {
                // Leave room for the corners of a camera-facing block at an oblique wall.
                occludedDisplayDistance(eye, candidate.center, emptyList())?.times(0.92) ?: candidate.displayDistance
            } else candidate.displayDistance
            val ratio = distance / candidate.displayDistance
            val location = travelAnchorDisplayCenter(eye, candidate.center, distance)
            val scale = candidate.displayScale * ratio.toFloat()
            val shape = travelAnchorDisplayShape(actualDistance, current.proxyDistance, scale, candidate.occluded)
            candidate.members.forEach { member ->
                val key = TravelAnchorDisplayKey(candidate.key, member)
                val memberLocation = if (candidate.remoteWorld != null) location else {
                    val offset = travelAnchorDisplayOffset(
                        member, candidate.center.x, candidate.center.y, candidate.center.z, scale,
                    )
                    location.clone().add(offset.x, offset.y, offset.z)
                }
                val display = playerDisplays[key]?.takeIf { it.isValid } ?: spawnDisplay(player, memberLocation).also {
                    playerDisplays[key] = it
                }
                val material = anchorMaterials[member] ?: current.displayMaterial
                if (display.block.material != material) display.block = material.createBlockData()
                display.teleport(memberLocation)
                display.billboard = if (shape.cameraFacing) Display.Billboard.CENTER else Display.Billboard.FIXED
                val shell = travelAnchorDisplayShell(scale, shape.depth * ratio.toFloat(), ratio.toFloat())
                display.transformation = Transformation(
                    Vector3f(shell.originX, shell.originY, shell.originZ),
                    AxisAngle4f(),
                    Vector3f(shell.width, shell.height, shell.depth),
                    AxisAngle4f(),
                )
                display.glowColorOverride = if (candidate == selected) SELECTED_COLOR else VISIBLE_COLOR
            }
            if (candidate == selected) {
                val labelLocation = travelAnchorLabelLocation(eye, location, scale, distance,
                    candidate.members, candidate.center, shape.cameraFacing)
                renderLabel(player, selected.destination, labelLocation, distance)
            }
        }
        if (selected == null) clearLabel(player)
        if (playerDisplays.isEmpty()) displays.remove(player.uniqueId)
    }

    private fun occludedDisplayDistance(
        eye: Location,
        center: Location,
        group: Collection<TravelAnchorPosition>,
    ): Double? {
        val delta = center.toVector().subtract(eye.toVector())
        val hit = eye.world?.rayTraceBlocks(
            eye,
            delta.clone().normalize(),
            delta.length(),
            FluidCollisionMode.NEVER,
            true,
        ) ?: return null
        val hitBlock = hit.hitBlock ?: return null
        if (TravelAnchorPosition.of(hitBlock) in group) return null
        return travelAnchorOccludedProxyDistance(delta.length(), hit.hitPosition.distance(eye.toVector()))
    }

    private fun spawnDisplay(player: Player, location: Location): PacketBlockDisplay {
        val current = checkNotNull(settings)
        val display = checkNotNull(packetDisplays).spawnBlock(location, current.displayMaterial.createBlockData())
        display.isVisibleByDefault = false
        display.isGlowing = true
        display.glowColorOverride = VISIBLE_COLOR
        display.brightness = Display.Brightness(15, 15)
        display.interpolationDelay = 0
        display.interpolationDuration = 1
        display.teleportDuration = 1
        display.viewRange = DISPLAY_VIEW_RANGE
        display.displayWidth = current.maximumScale + 0.5f
        display.displayHeight = current.maximumScale + 0.5f
        display.showTo(player)
        return display
    }

    private fun renderLabel(
        player: Player, position: TravelAnchorPosition, location: Location, distance: Double,
    ) {
        val current = checkNotNull(settings)
        val label = labels[player.uniqueId]?.takeIf { it.isValid } ?: checkNotNull(packetDisplays)
            .spawnText(location, Component.empty()).also {
            it.isVisibleByDefault = false
            it.billboard = Display.Billboard.CENTER
            it.isSeeThrough = true
            it.isShadowed = true
            it.backgroundColor = Color.fromARGB(134, 13, 23, 35)
            it.brightness = Display.Brightness(15, 15)
            it.alignment = TextDisplay.TextAlignment.CENTER
            it.lineWidth = 220
            it.teleportDuration = 1
            it.viewRange = DISPLAY_VIEW_RANGE
            it.showTo(player)
            labels[player.uniqueId] = it
        }
        label.teleport(location)
        val labelScale = travelAnchorLabelScale(distance, current.labelMinimumScale, current.labelMaximumScale)
        label.transformation = packetDisplayTransformation(labelScale, labelScale, labelScale)
        val owner = anchorOwners[position]
            ?.takeUnless { identityAllows(it, player) }
            ?.let(::displayName)
        val text = current.hud.marker(hudName(position), owner)
        if (label.text() != text) label.text(text)
    }

    private fun clearLabel(playerId: UUID) {
        labels.remove(playerId)?.let { if (it.isValid) it.remove() }
    }

    private fun clearLabel(player: Player) {
        labels.remove(player.uniqueId)?.let {
            it.hideFrom(player)
            if (it.isValid) it.remove()
        }
    }

    private fun openAnchorMenu(player: Player, position: TravelAnchorPosition) {
        val current = settings ?: return
        val block = editableAnchor(player, position) ?: return
        val owner = anchorOwners[position] ?: player.name
        val entry = anchorEntry(position, block.world).copy(owner = displayName(owner))
        val screen = current.dialogs.settings(
            entry, anchorMaterials[position] ?: current.displayMaterial, (guests.players(position, owner) + accessFor(owner)).size,
            portals = portalsEnabled(owner).takeIf { current.teleportPortal != null && networkStore != null },
            rename = { openNameDialog(player, position) },
            appearance = { openMaterialDialog(player, position) },
            access = { openAccessDialog(player, position) },
            sharing = { openPublicDialog(player, position) },
            effects = { openPortalsDialog(player, position) },
            network = { openNetworkDialog(player, position, fromSettings = true) },
            selectedCount = routes[position]?.active?.size,
            routes = { openRoutes(player, position) },
        )
        ArcMenus.openDialog(player, screen, reopen = { openAnchorMenu(player, position) })
    }

    private fun openNameDialog(player: Player, position: TravelAnchorPosition, invalid: Boolean = false, initial: String? = null) {
        val current = settings ?: return
        if (editableAnchor(player, position) == null) return
        val value = initial ?: anchorNames[position].orEmpty()
        ArcMenus.openDialog(player, current.dialogs.name(value, invalid) { raw ->
            val name = raw?.let(::normalizeTravelAnchorName)
            if (name == null) {
                openNameDialog(player, position, invalid = true, initial = raw)
                return@name
            }
            val block = editableAnchor(player, position) ?: return@name
            setAnchorName(block, name)
            player.anchorNotice(current.message("renamed"))
            openAnchorMenu(player, position)
        })
    }

    private fun openMaterialDialog(player: Player, position: TravelAnchorPosition) {
        val current = settings ?: return
        if (editableAnchor(player, position) == null) return
        val selected = anchorMaterials[position] ?: current.displayMaterial
        val refresh = { openMaterialDialog(player, position) }
        ArcMenus.openDialog(player, current.dialogs.material(selected, current.displayMaterials, refresh) { material ->
            val block = editableAnchor(player, position) ?: return@material
            if (material != (anchorMaterials[position] ?: current.displayMaterial)) {
                setAnchorMaterial(block, material)
                player.anchorNotice(current.message("material-changed", "%material%" to current.dialogs.materialName(material)))
            }
            refresh()
        })
    }

    private fun openAccessDialog(
        player: Player, position: TravelAnchorPosition,
        draft: Pair<String, String>? = null,
    ) {
        val current = settings ?: return
        if (editableAnchor(player, position) == null) return
        val owner = anchorOwners[position] ?: return openAnchorMenu(player, position)
        val before = guests.players(position, owner)
        val beforeNetwork = accessFor(owner).toSet()
        val localText = before.sorted().joinToString(", ").takeIf { it.length <= MAX_ACCESS_INPUT_LENGTH }
            ?: before.sorted().joinToString(",")
        val networkText = beforeNetwork.map(::displayName).sortedWith(String.CASE_INSENSITIVE_ORDER).joinToString(", ")
        val name = anchorNames[position] ?: current.defaultAnchorName()
        lateinit var screen: PaperDialogScreen
        screen = current.dialogs.access(name, draft?.first ?: localText, draft?.second ?: networkText,
            draft != null, position in publicAnchors) { local, network ->
            if (settings !== current || editableAnchor(player, position) == null) return@access
            if (local == null || network == null) return@access openAccessDialog(player, position)
            if (position in sharedAnchors || anchorOwners[position] != owner) return@access openAnchorMenu(player, position)
            if (guests.players(position, owner) != before || accessFor(owner) != beforeNetwork) {
                player.anchorNotice(current.message("access-changed"))
                return@access openAccessDialog(player, position)
            }
            val names = normalizeTravelAnchorAccessNames(local)?.mapTo(linkedSetOf(), String::lowercase)
            // Never rewrite the network list on a local edit, including uneditable legacy entries.
            val everyone = if (network == networkText) beforeNetwork
                else normalizeTravelAnchorAccessNames(network)?.mapTo(linkedSetOf(), String::lowercase)
            if (names == null || everyone == null) return@access openAccessDialog(player, position, local to network)
            // An uninvited visitor on an auto-granting anchor would immediately get the whole network.
            if (position in publicAnchors && (before + beforeNetwork).any { it !in names && it !in everyone }) {
                player.anchorNotice(current.message("access-disable-auto"))
                return@access openAnchorMenu(player, position)
            }

            if (before != names) guests.replace(position, owner, names)
            // Saving again also retries a failed guest publication without rewriting network access.
            val localWrite = publishNetworkSnapshot()
            val networkWrite = if (beforeNetwork != everyone) setSharedAccess(owner, everyone)
                else CompletableFuture.completedFuture(networkStore != null)
            var visible = true
            ArcMenus.openDialog(player, current.dialogs.saving(screen), onDismiss = { visible = false })
            networkWrite.thenCombine(localWrite) { synced, _ -> synced }.whenComplete { synced, failure ->
                if (!ARC.instance.isEnabled || settings !== current) return@whenComplete
                Tasks.scheduler.runSync(Runnable {
                    if (!ARC.instance.isEnabled || settings !== current || !player.isOnline) return@Runnable
                    if (failure != null) {
                        warn(
                            "TRAVEL_ANCHORS phase=REDIS reason=access-save-failed owner={} editor={}",
                            owner, player.name, failure,
                        )
                        player.anchorNotice(current.message("network-unavailable"))
                    } else {
                        player.anchorNotice(current.message(if (synced) "access-saved" else "access-saved-local"))
                    }
                    if (visible) openAnchorMenu(player, position)
                })
            }
        }
        ArcMenus.openDialog(player, screen)
    }

    private fun openPublicDialog(player: Player, position: TravelAnchorPosition) {
        val current = settings ?: return
        if (editableAnchor(player, position) == null) return
        if (position in sharedAnchors) return openAnchorMenu(player, position)
        val isPublic = position in publicAnchors
        val owner = anchorOwners[position]
        ArcMenus.openDialog(player, current.dialogs.sharing(isPublic) {
            val block = editableAnchor(player, position) ?: return@sharing
            if (position in sharedAnchors || anchorOwners[position] != owner) {
                openAnchorMenu(player, position)
                return@sharing
            }
            if ((position in publicAnchors) == isPublic) {
                setAnchorPublic(block, !isPublic)
                player.anchorNotice(current.message(if (isPublic) "made-private" else "made-public"))
            }
            openPublicDialog(player, position)
        })
    }

    private fun openPortalsDialog(player: Player, position: TravelAnchorPosition) {
        val current = settings ?: return
        if (editableAnchor(player, position) == null) return
        if (position in sharedAnchors || networkStore == null || current.teleportPortal == null) return openAnchorMenu(player, position)
        val owner = anchorOwners[position] ?: player.name
        val enabled = portalsEnabled(owner)
        lateinit var screen: PaperDialogScreen
        screen = current.dialogs.portals(enabled) {
            if (editableAnchor(player, position) == null) return@portals
            if (position in sharedAnchors || anchorOwners[position] != owner) {
                openAnchorMenu(player, position)
                return@portals
            }
            var visible = true
            ArcMenus.openDialog(player, current.dialogs.saving(screen), onDismiss = { visible = false })
            setNetworkPortalsEnabled(owner, !enabled).whenComplete { savedEnabled, failure ->
                if (!ARC.instance.isEnabled || settings !== current) return@whenComplete
                Tasks.scheduler.runSync(Runnable {
                    if (!ARC.instance.isEnabled || settings !== current || !player.isOnline) return@Runnable
                    if (failure != null) {
                        warn(
                            "TRAVEL_ANCHORS phase=REDIS reason=portal-preference-save-failed owner={} editor={} enabled={}",
                            owner, player.name, !enabled, failure,
                        )
                        player.anchorNotice(current.message("portals-save-failed"))
                    } else {
                        setPortalsEnabledLocal(owner, savedEnabled)
                        player.anchorNotice(current.message(if (savedEnabled) "portals-turned-on" else "portals-turned-off"))
                    }
                    if (visible) openPortalsDialog(player, position)
                })
            }
        }
        ArcMenus.openDialog(player, screen)
    }

    private fun anchorEntry(position: TravelAnchorPosition, world: World) = TravelAnchorNetworkEntry(
        ARC.serverName.orEmpty(), world.name, position.x, position.y, position.z,
        anchorOwners[position].orEmpty(), anchorNames[position] ?: checkNotNull(settings).defaultAnchorName(),
        public = position in publicAnchors, shared = position in sharedAnchors,
    )

    private fun sourceAvailable(player: Player, source: TravelAnchorPosition, atFeet: Boolean): Boolean {
        if (!isFeatureAvailable(player) || source !in anchors || player.world.uid != source.worldId) return false
        if (atFeet) return anchorBelow(player) == source
        return canAccess(player, source) && source.block()?.let(::isAnchor) == true
    }

    private fun routeOptions(
        player: Player, source: TravelAnchorPosition, filter: Set<String>? = null,
        groupLocal: Boolean = false,
    ): List<TravelAnchorNetworkEntry> {
        val current = settings ?: return emptyList()
        fun matches(entry: TravelAnchorNetworkEntry) = filter == null || entry.routeKey in filter

        val entries = buildList {
            for (group in groups()) {
                if (travelAnchorGroupContainsSource(group, source)) continue
                val world = Bukkit.getWorld(group.first().worldId) ?: continue
                if (!current.allowsWorld(world.name)) continue
                for (position in group) {
                    if (!canAccess(player, position)) continue
                    val entry = anchorEntry(position, world)
                    if (!matches(entry)) continue
                    add(entry)
                    if (groupLocal) break
                }
            }
            for (snapshot in networkSnapshots.values) {
                if (snapshot.server.equals(ARC.serverName, ignoreCase = true)) continue
                for (entry in snapshot.anchors) {
                    if (matches(entry) && networkEntryAllows(player, entry)) add(entry)
                }
            }
        }
        return entries.sortedWith(compareBy(TravelAnchorNetworkEntry::server, TravelAnchorNetworkEntry::world, TravelAnchorNetworkEntry::name))
    }

    private fun openRoutes(player: Player, position: TravelAnchorPosition, page: Int = 0) {
        val current = settings ?: return
        val block = editableAnchor(player, position) ?: return
        val source = anchorEntry(position, block.world)
        val options = routeOptions(player, position)
        val previous = routes[position] ?: TravelAnchorRoutes()
        val selected = previous.active?.let { keys -> options.filterTo(linkedSetOf()) { it.routeKey in keys } }
        val missing = previous.active.orEmpty() - selected.orEmpty().map { it.routeKey }

        fun update(next: TravelAnchorRoutes, valid: (List<TravelAnchorNetworkEntry>) -> Boolean = { true }) {
            if (settings !== current) return
            val target = editableAnchor(player, position) ?: return
            if (anchorEntry(position, target.world).owner != source.owner ||
                (routes[position] ?: TravelAnchorRoutes()) != previous ||
                !valid(routeOptions(player, position))) {
                openRoutes(player, position, page)
                return
            }
            next.save(CustomBlockData(target, ARC.instance))
            routes[position] = next
            openRoutes(player, position, page)
        }

        ArcMenus.openDialog(player, current.dialogs.routes(
            source, options, selected, page,
            navigate = { openRoutes(player, position, it) },
            toggleFilter = { update(previous.copy(enabled = !previous.enabled)) },
            toggleEntry = { entry -> update(previous.toggle(entry)) { entry in it } },
            unavailable = missing.size,
            clearUnavailable = {
                update(previous.copy(selected = previous.selected - missing)) { latest ->
                    latest.none { it.routeKey in missing }
                }
            },
        ))
    }

    private fun openDestinations(player: Player, source: TravelAnchorPosition, page: Int = 0) =
        openNetworkDialog(player, source, fromSettings = false, page = page, atFeet = true)

    private fun openNetworkDialog(
        player: Player, source: TravelAnchorPosition, fromSettings: Boolean, page: Int = 0, atFeet: Boolean = false,
    ) {
        val current = settings ?: return
        if (!sourceAvailable(player, source, atFeet)) return ArcMenus.closeDialog(player)
        fun entries() = routeOptions(player, source, routes[source]?.active, groupLocal = atFeet)
        val options = entries()
        if (atFeet && routes[source]?.active != null && options.isEmpty()) return ArcMenus.closeDialog(player)
        val owner = anchorOwners[source]?.takeIf { identity ->
            !atFeet && options.all { it.owner.equals(identity, ignoreCase = true) }
        }
        val screen = current.dialogs.network(
            owner?.let(::displayName), options, page, fromSettings,
            navigate = { openNetworkDialog(player, source, fromSettings, it, atFeet) },
            teleport = { entry ->
                if (settings === current && sourceAvailable(player, source, atFeet) && entry in entries()) {
                    teleportNetwork(player, entry, source, atFeet)
                } else player.anchorNotice(current.message("unavailable"))
            },
        )
        ArcMenus.openDialog(player, screen)
    }

    private fun editableAnchor(player: Player, position: TravelAnchorPosition): Block? {
        val current = settings ?: return null
        if (!isFeatureAvailable(player)) {
            ArcMenus.closeDialog(player)
            sendDenial(player, "wrong-world")
            return null
        }
        val block = position.block()?.takeIf(::isAnchor)
        if (block == null) {
            ArcMenus.closeDialog(player)
            player.anchorNotice(current.message("unavailable"))
            return null
        }
        if (!ownsAnchor(player, position)) {
            ArcMenus.closeDialog(player)
            sendDenial(player, "no-permission", "%owner%" to displayName(anchorOwners[position] ?: "не указан"))
            return null
        }
        claimAnchor(block, player)
        return block
    }

    private fun setAnchorName(block: Block, name: String) {
        CustomBlockData(block, ARC.instance).set(ANCHOR_NAME_KEY, PersistentDataType.STRING, name)
        anchorNames[TravelAnchorPosition.of(block)] = name
        persistAnchorNames(block.world.uid)
        publishNetworkSnapshot()
    }

    private fun setAnchorMaterial(block: Block, material: Material) {
        val current = settings ?: return
        if (material !in current.displayMaterials) return
        val position = TravelAnchorPosition.of(block)
        if (block.type != material) block.setType(material, false)
        val data = CustomBlockData(block, ARC.instance)
        data.set(ANCHOR_BLOCK_KEY, PersistentDataType.BYTE, 1.toByte())
        data.set(ANCHOR_MATERIAL_KEY, PersistentDataType.STRING, material.name)
        anchorMaterials[position] = material
        persistAnchorMaterials(block.world.uid)
    }

    private fun setAnchorPublic(block: Block, enabled: Boolean) {
        val position = TravelAnchorPosition.of(block)
        val data = CustomBlockData(block, ARC.instance)
        if (enabled) {
            data.set(ANCHOR_PUBLIC_KEY, PersistentDataType.BYTE, 1.toByte())
            publicAnchors += position
        } else {
            data.remove(ANCHOR_PUBLIC_KEY)
            publicAnchors -= position
        }
        persistAnchorPublics(block.world.uid)
        publishNetworkSnapshot()
    }

    private fun teleportNetwork(player: Player, entry: TravelAnchorNetworkEntry, source: TravelAnchorPosition, atFeet: Boolean) {
        val current = settings ?: return
        if (entry.server.equals(ARC.serverName.orEmpty(), ignoreCase = true)) {
            val world = Bukkit.getWorld(entry.world)
            val position = world?.let { TravelAnchorPosition.of(it.uid, entry.x, entry.y, entry.z) }
            if (position == null || position !in anchors) {
                player.anchorNotice(current.message("unavailable"))
                return
            }
            teleport(player, position, source = source, atFeet = atFeet)
            return
        }
        if (player.uniqueId in pendingTeleports) return
        if (entry.shared || identityAllows(entry.owner, player)) return transfer(player, entry)
        // A remote catalog may still be showing a guest whose invitation has just been revoked.
        val store = networkStore ?: return
        val request = beginPending(player, entry.name.ifBlank { current.defaultAnchorName() })
        val allowedNow = if (player.name.lowercase() in entry.guests.orEmpty()) store.allowsGuest(entry, player.name)
            else store.allowsNetworkGuest(entry.owner, player.name)
        allowedNow.orTimeout(5, java.util.concurrent.TimeUnit.SECONDS).whenComplete { allowed, failure ->
            if (!ARC.instance.isEnabled || settings !== current) return@whenComplete
            Tasks.scheduler.runSync(Runnable {
                if (!pendingTeleports.remove(player.uniqueId, request)) return@Runnable
                if (!player.isOnline || settings !== current || networkStore !== store) return@Runnable
                if (failure != null || allowed != true || !sourceAvailable(player, source, atFeet) ||
                    entry !in routeOptions(player, source, routes[source]?.active)) {
                    player.anchorNotice(current.message("unavailable"))
                    return@Runnable
                }
                transfer(player, entry)
            })
        }
    }

    private fun transfer(player: Player, entry: TravelAnchorNetworkEntry) {
        val current = settings ?: return
        if (player.isInsideVehicle) {
            player.anchorNotice(current.message("leave-vehicle"))
            return
        }
        val now = System.currentTimeMillis()
        if (now < cooldowns.getOrDefault(player.uniqueId, 0L)) return
        val destination = ServerLocation(
            server = entry.server,
            world = entry.world,
            x = entry.x + 0.5,
            y = entry.y + 1.0,
            z = entry.z + 0.5,
            yaw = player.location.yaw,
            pitch = player.location.pitch,
        )
        // A walk-in portal would allow a second player to use the initiator's access.
        if (HookRegistry.huskHomesHook?.teleport(player, destination, viaPortal = false) != true) {
            player.anchorNotice(current.message("cross-server-unavailable"))
            return
        }
        cooldowns[player.uniqueId] = now + TELEPORT_COOLDOWN_MILLIS
        playEffectsSafely("cross-server-departure") { playDepartureEffects(player.location) }
        player.anchorNotice(current.message("cross-server-started", "%server%" to entry.server))
    }

    private fun teleport(
        player: Player, position: TravelAnchorPosition,
        source: TravelAnchorPosition? = null, atFeet: Boolean = true, liftDelta: Int? = null,
    ) {
        val current = settings ?: return
        val enforceCooldown = liftDelta == null
        val world = Bukkit.getWorld(position.worldId)
        val allowed = routes[source]?.active
        if (world == null || (source != null && !sourceAvailable(player, source, atFeet)) ||
            (allowed != null && position.routeKey(world) !in allowed)) {
            player.anchorNotice(current.message("unavailable"))
            return
        }
        if (!canAccess(player, position)) {
            sendDenial(player, "no-permission", "%owner%" to displayName(anchorOwners[position] ?: "не указан"))
            return
        }
        val now = System.currentTimeMillis()
        if ((enforceCooldown && now < cooldowns.getOrDefault(player.uniqueId, 0L)) || player.uniqueId in pendingTeleports) return
        if (player.isInsideVehicle) {
            player.anchorNotice(current.message("leave-vehicle"))
            return
        }
        if (!world.isChunkLoaded(position.chunkX, position.chunkZ)) {
            val request = beginPending(player, hudName(position, liftDelta != null))
            world.getChunkAtAsync(position.chunkX, position.chunkZ, false).whenComplete { chunk, failure ->
                if (!ARC.instance.isEnabled || settings !== current) return@whenComplete
                Tasks.scheduler.runSync(Runnable {
                    if (!pendingTeleports.remove(player.uniqueId, request)) return@Runnable
                    if (!player.isOnline || !ARC.instance.isEnabled || settings !== current || !isFeatureAvailable(player)) return@Runnable
                    if (failure != null || chunk == null) {
                        warn(
                            "TRAVEL_ANCHORS phase=TELEPORT reason=chunk-load-failed player={} world={} chunk={},{}",
                            player.name,
                            world.name,
                            position.chunkX,
                            position.chunkZ,
                            failure,
                        )
                        player.anchorNotice(current.message("unavailable"))
                        return@Runnable
                    }
                    teleport(player, position, source, atFeet, liftDelta)
                })
            }
            return
        }
        val sourcePad = museumPeer(position)
        val block = position.block()?.takeIf {
            if (sourcePad == null) isAnchor(it)
            else isMuseumPad(it) && rawAnchorBelow(player.location) == sourcePad
        } ?: run {
            if (sourcePad == null) removeAnchor(position)
            player.anchorNotice(current.message("unavailable"))
            return
        }
        if (sourcePad == null && ownsAnchor(player, position)) claimAnchor(block, player)
        if (!isSafeDestination(block)) {
            player.anchorNotice(current.message("unsafe"))
            return
        }
        if (enforceCooldown) cooldowns[player.uniqueId] = now + TELEPORT_COOLDOWN_MILLIS
        val from = player.location.clone()
        val destination = Location(world, position.x + 0.5, position.y + 1.0, position.z + 0.5, from.yaw, from.pitch)
        playEffectsSafely("departure") { playDepartureEffects(from) }
        if (!player.teleport(destination, org.bukkit.event.player.PlayerTeleportEvent.TeleportCause.PLUGIN)) {
            if (enforceCooldown) cooldowns.remove(player.uniqueId)
            player.anchorNotice(current.message("blocked"))
            return
        }
        if (!enforceCooldown) player.velocity = player.velocity.setY(0.0)
        current.teleportPortal?.let { portal ->
            val owner = anchorOwners[position]
            if (owner == null || portalsEnabled(owner)) {
                playEffectsSafely("teleport-portals") { playTeleportPortals(player, from, destination, portal) }
            }
        }
        // A plugin can redirect a successful teleport in PlayerTeleportEvent.
        val arrived = player.location
        if (arrived.world.uid == position.worldId && arrived.blockX == position.x &&
            arrived.blockY == position.y + 1 && arrived.blockZ == position.z) {
            val otherWorld = world.name.takeIf { from.world.uid != world.uid }
            player.anchorNotice(current.hud.arrival(hudName(position, liftDelta != null), otherWorld, liftDelta))
        }
        refreshAfterTeleport(player)
        playEffectsSafely("arrival") { playArrivalEffects(player, destination) }
    }

    private fun refreshAfterTeleport(player: Player) {
        refreshPlayer(player)
        Tasks.scheduler.runLater(2, Runnable {
            if (player.isOnline && settings != null) refreshPlayer(player)
        })
    }

    private inline fun playEffectsSafely(phase: String, effects: () -> Unit) {
        runCatching(effects).onFailure {
            warn("TRAVEL_ANCHORS phase=EFFECTS reason=render-failed stage={}", phase, it)
        }
    }

    private fun playTeleportPortals(
        player: Player,
        departure: Location,
        arrival: Location,
        portal: TravelAnchorTeleportPortalSettings,
    ) {
        val departureCenter = teleportPortalCenter(departure, portal)
        val arrivalCenter = teleportPortalCenter(arrival, portal)
        removeTeleportPortalsNear(listOf(departureCenter, arrivalCenter))

        val departureHandle = spawnTravelAnchorPortal(
            departureCenter,
            portal.gate,
            PortalVisualStyle.ORIGIN,
        ) ?: return
        val arrivalHandle = spawnTravelAnchorPortal(
            arrivalCenter,
            portal.gate,
            PortalVisualStyle.ORIGIN,
            hiddenViewer = player.takeUnless { portal.destinationVisibleToTeleportedPlayer },
        ) ?: run {
            departureHandle.remove()
            return
        }
        val handles = listOf(departureHandle, arrivalHandle)
        val effect = ActiveTravelAnchorTeleportPortal(
            centers = listOf(departureCenter.clone(), arrivalCenter.clone()),
            handles = handles,
        )
        activeTeleportPortals += effect

        var tick = 0
        val initialScale = checkNotNull(
            travelAnchorTeleportPortalScale(
                tick,
                portal.gate.openingDurationTicks,
                portal.holdTicks,
                portal.gate.closingDurationTicks,
            ),
        )
        try {
            handles.forEach { it.updateScale(initialScale) }
            renderTeleportPortalParticles(effect, tick, portal, player.uniqueId)
        } catch (failure: Exception) {
            removeTeleportPortal(effect)
            throw failure
        }
        effect.task = repeating(1.ticks, delay = 1.ticks) {
            tick++
            val scale = travelAnchorTeleportPortalScale(
                tick,
                portal.gate.openingDurationTicks,
                portal.holdTicks,
                portal.gate.closingDurationTicks,
            )
            if (scale == null) {
                removeTeleportPortal(effect)
            } else {
                runCatching {
                    handles.forEach { it.updateScale(scale) }
                    renderTeleportPortalParticles(effect, tick, portal, player.uniqueId)
                }.onFailure {
                    removeTeleportPortal(effect)
                    warn("TRAVEL_ANCHORS phase=EFFECTS reason=portal-animation-failed", it)
                }
            }
        }
    }

    private fun spawnTravelAnchorPortal(
        center: Location,
        settings: PortalOriginGateSettings,
        style: PortalVisualStyle,
        hiddenViewer: Player? = null,
    ): PortalOriginGateHandle? {
        // PortalOriginGate is shared with Portal and OriginPortalsModule; this
        // packet adapter keeps their native visual path and lifecycle intact.
        if (!Bukkit.getPluginManager().isPluginEnabled("ItemsAdder")) return null
        val itemId = settings.itemIds[style] ?: return null
        val portalItem = runCatching { CustomStack.getInstance(itemId)?.itemStack?.clone() }.getOrNull()
            ?: run {
                warn("TRAVEL_ANCHORS phase=EFFECTS reason=missing-teleport-portal-item item={}", itemId)
                return null
            }
        val display = runCatching { checkNotNull(packetDisplays).spawnItem(center, portalItem) }.getOrElse { failure ->
            warn("TRAVEL_ANCHORS phase=EFFECTS reason=packet-portal-spawn-failed", failure)
            return null
        }
        return try {
            display.itemDisplayTransform = org.bukkit.entity.ItemDisplay.ItemDisplayTransform.FIXED
            display.billboard = Display.Billboard.FIXED
            display.brightness = Display.Brightness(15, 15)
            display.shadowRadius = 0f
            display.shadowStrength = 0f
            display.viewRange = settings.viewRange
            display.displayWidth = settings.width * 1.25f
            display.displayHeight = settings.height * 1.25f
            display.interpolationDelay = 0
            display.interpolationDuration = 0
            display.teleportDuration = 0
            display.transformation = packetDisplayTransformation(
                settings.width * TELEPORT_PORTAL_TINY_SCALE,
                settings.height * TELEPORT_PORTAL_TINY_SCALE,
                1f,
            )
            hiddenViewer?.let(display::hideFrom)
            TravelAnchorPacketPortalHandle(display, center.clone(), settings)
        } catch (failure: Exception) {
            display.remove()
            warn("TRAVEL_ANCHORS phase=EFFECTS reason=packet-portal-config-failed", failure)
            null
        }
    }

    private fun teleportPortalCenter(location: Location, portal: TravelAnchorTeleportPortalSettings): Location {
        return travelAnchorTeleportPortalCenter(
            location = location,
            verticalOffset = portal.gate.verticalOffset,
            behindPlayerOffset = portal.behindPlayerOffset,
            yawOffsetDegrees = portal.gate.yawOffsetDegrees,
        )
    }

    private fun removeTeleportPortalsNear(centers: List<Location>) {
        activeTeleportPortals
            .filter { effect ->
                effect.centers.any { existing ->
                    centers.any { current ->
                        existing.world?.uid == current.world?.uid &&
                            existing.distanceSquared(current) <= TELEPORT_PORTAL_REPLACEMENT_DISTANCE_SQUARED
                    }
                }
            }
            .toList()
            .forEach(::removeTeleportPortal)
    }

    private fun removeTeleportPortal(effect: ActiveTravelAnchorTeleportPortal) {
        if (!activeTeleportPortals.remove(effect)) return
        effect.task?.cancel()
        effect.handles.forEach(PortalOriginGateHandle::remove)
    }

    private fun renderTeleportPortalParticles(
        effect: ActiveTravelAnchorTeleportPortal,
        tick: Int,
        portal: TravelAnchorTeleportPortalSettings,
        teleportedPlayerId: UUID,
    ) {
        effect.centers.forEachIndexed { index, center ->
            val receivers = center.world?.players.orEmpty().filter { candidate ->
                (portal.destinationVisibleToTeleportedPlayer || index == 0 || candidate.uniqueId != teleportedPlayerId) &&
                    candidate.location.distanceSquared(center) <= TELEPORT_PORTAL_PARTICLE_RANGE_SQUARED
            }
            BukkitPortalOriginGate.renderSuction(
                center,
                tick,
                portal.gate,
                PortalVisualStyle.ORIGIN,
                receivers,
                emptyList(),
            )
        }
    }

    private fun playDepartureEffects(location: Location) {
        location.world.playSound(location, Sound.BLOCK_RESPAWN_ANCHOR_CHARGE, SoundCategory.PLAYERS, 0.7f, 1.35f)
    }

    private fun playArrivalEffects(player: Player, location: Location) {
        player.playSound(location, Sound.ENTITY_ENDERMAN_TELEPORT, SoundCategory.PLAYERS, 0.9f, 1.15f)
        player.playSound(location, Sound.BLOCK_AMETHYST_BLOCK_CHIME, SoundCategory.PLAYERS, 0.55f, 1.8f)
    }

    private fun anchorBelow(player: Player, location: Location = player.location): TravelAnchorPosition? =
        rawAnchorBelow(location)?.takeIf { canAccess(player, it) }

    private fun anchorBelowOrDeny(player: Player, location: Location = player.location): TravelAnchorPosition? {
        val position = rawAnchorBelow(location) ?: return null
        if (position in publicAnchors && !canAccess(player, position)) grantPublicAccess(player, position)
        if (canAccess(player, position)) return position
        sendDenial(player, "no-permission", "%owner%" to displayName(anchorOwners[position] ?: "не указан"))
        return null
    }

    private fun rawAnchorBelow(location: Location): TravelAnchorPosition? =
        travelAnchorBelow(location, anchors, ::isAnchor) ?: museum?.below(location, ::isMuseumPad)

    private fun museumPeer(position: TravelAnchorPosition?): TravelAnchorPosition? =
        if (position == null || position in anchors) null else museum?.peer(position)

    private fun isMuseumPad(block: Block): Boolean =
        museum?.matches(block) == true && TravelAnchorPosition.of(block) !in anchors && !isAnchor(block)

    private fun isProtectedAnchor(block: Block): Boolean = isMuseumPad(block) || isAnchor(block)

    private fun findVerticalTarget(player: Player, source: TravelAnchorPosition, upward: Boolean): TravelAnchorPosition? =
        findVerticalTarget(source, upward) { canAccess(player, it) }

    private fun findVerticalTarget(
        source: TravelAnchorPosition,
        upward: Boolean,
        predicate: (TravelAnchorPosition) -> Boolean = { true },
    ): TravelAnchorPosition? =
        anchors.asSequence()
            .filter { it.worldId == source.worldId && it.x == source.x && it.z == source.z }
            .filter(predicate)
            .toList()
            .let { candidates ->
                val targetY = travelAnchorElevatorTargetY(source.y, candidates.map(TravelAnchorPosition::y), upward)
                    ?: return@let null
                candidates.firstOrNull { it.y == targetY }
            }

    private fun denyBlockedVerticalTarget(player: Player, source: TravelAnchorPosition, upward: Boolean): Boolean {
        val blocked = findVerticalTarget(source, upward) ?: return false
        if (canAccess(player, blocked)) return false
        sendDenial(player, "no-permission", "%owner%" to displayName(anchorOwners[blocked] ?: "не указан"))
        return true
    }

    private fun grantPublicAccessAtFeet(player: Player) {
        val position = rawAnchorBelow(player.location) ?: return
        if (position in publicAnchors && !canAccess(player, position)) grantPublicAccess(player, position)
    }

    private fun grantPublicAccess(player: Player, position: TravelAnchorPosition) {
        val current = settings ?: return
        val owner = anchorOwners[position] ?: return
        if (identityAllows(owner, player)) return
        val pendingKey = owner.lowercase() to player.name.lowercase()
        if (!pendingAccessGrants.add(pendingKey)) return
        accessForMutable(owner).add(player.name.lowercase())
        persistSharedAccess()
        val store = networkStore
        if (store == null) {
            pendingAccessGrants.remove(pendingKey)
            player.anchorNotice(current.message("public-access-local", "%owner%" to displayName(owner)))
            return
        }
        val networkOwner = networkPlayerName(owner)
        if (networkOwner == null) {
            pendingAccessGrants.remove(pendingKey)
            warn(
                "TRAVEL_ANCHORS phase=REDIS reason=invalid-anchor-owner owner={} player={} world={} x={} y={} z={}",
                owner,
                player.name,
                player.world.name,
                position.x,
                position.y,
                position.z,
            )
            player.anchorNotice(current.message("public-access-local", "%owner%" to displayName(owner)))
            return
        }
        store.grantAccess(networkOwner, player.name).whenComplete { players, failure ->
            if (!ARC.instance.isEnabled || settings !== current) return@whenComplete
            Tasks.scheduler.runSync(Runnable {
                pendingAccessGrants.remove(pendingKey)
                if (!ARC.instance.isEnabled || settings !== current) return@Runnable
                if (failure != null) {
                    warn("TRAVEL_ANCHORS phase=REDIS reason=public-access-grant-failed owner={} player={}", owner, player.name, failure)
                    if (player.isOnline) {
                        player.anchorNotice(current.message("public-access-local", "%owner%" to displayName(owner)))
                    }
                    return@Runnable
                }
                setSharedAccessLocal(owner, players)
                if (player.isOnline) player.anchorNotice(current.message("public-access-granted", "%owner%" to displayName(owner)))
            })
        }
    }

    private fun isSafeDestination(anchor: Block): Boolean =
        anchor.getRelative(0, 1, 0).let { it.isPassable && !it.isLiquid } &&
            anchor.getRelative(0, 2, 0).let { it.isPassable && !it.isLiquid }

    private fun isAnchor(block: Block): Boolean =
        CustomBlockData(block, ARC.instance).has(ANCHOR_BLOCK_KEY, PersistentDataType.BYTE)

    private fun loadAnchors(chunk: org.bukkit.Chunk) {
        if (settings?.allowsWorld(chunk.world.name) != true) return
        var changed = false
        CustomBlockData.getBlocksWithCustomData(ARC.instance, chunk).filter(::isAnchor).forEach { block ->
            val position = TravelAnchorPosition.of(block)
            changed = anchors.add(position) || changed
            val name = CustomBlockData(block, ARC.instance).get(ANCHOR_NAME_KEY, PersistentDataType.STRING)
                ?.let(::normalizeTravelAnchorName)
            if (name != null && anchorNames.put(position, name) != name) changed = true
            val data = CustomBlockData(block, ARC.instance)
            val filter = TravelAnchorRoutes.read(data)
            if (filter == null) routes.remove(position) else routes[position] = filter
            val storedOwner = data.get(ANCHOR_OWNER_KEY, PersistentDataType.STRING)
            val owner = storedOwner?.takeIf(String::isNotBlank)?.let(::normalizeOwnerIdentity)
            if (owner != null && anchorOwners.put(position, owner) != owner) changed = true
            if (owner != null && owner != storedOwner) {
                data.set(ANCHOR_OWNER_KEY, PersistentDataType.STRING, owner)
                changed = true
            }
            if (CustomBlockData(block, ARC.instance).has(ANCHOR_PUBLIC_KEY, PersistentDataType.BYTE)) {
                changed = publicAnchors.add(position) || changed
            }
            if (data.has(ANCHOR_SHARED_KEY, PersistentDataType.BYTE)) {
                changed = sharedAnchors.add(position) || changed
                changed = (anchorOwners.remove(position) != null) || changed
            }
            val storedMaterial = data.get(ANCHOR_MATERIAL_KEY, PersistentDataType.STRING)
            val material = storedMaterial
                ?.let(::travelAnchorDisplayMaterial)
                ?.takeIf { it in checkNotNull(settings).displayMaterials }
            if (material != null) {
                changed = anchorMaterials.put(position, material) != material || changed
            } else {
                changed = (anchorMaterials.remove(position) != null) || changed
                if (storedMaterial != null) {
                    data.remove(ANCHOR_MATERIAL_KEY)
                    changed = true
                }
            }
        }
        if (changed) {
            persistAnchorIndex(chunk.world.uid)
            persistAnchorNames(chunk.world.uid)
            persistAnchorOwners(chunk.world.uid)
            persistAnchorMaterials(chunk.world.uid)
            persistAnchorPublics(chunk.world.uid)
            persistAnchorShared(chunk.world.uid)
            publishNetworkSnapshot()
        }
    }

    // Only bootstrap the shared access list at startup. A world being reloaded
    // can still contain grants that were revoked while it was offline.
    private fun loadSharedAccess(world: World) {
        decodeTravelAnchorAccess(
            world.persistentDataContainer.get(ANCHOR_ACCESS_KEY, PersistentDataType.STRING).orEmpty(),
        ).forEach { entry ->
            val owner = normalizeOwnerIdentity(entry.owner)
            accessForMutable(owner).addAll(entry.players.map(::normalizeOwnerIdentity).map(String::lowercase))
        }
    }

    private fun loadAnchorIndex(world: World) {
        if (ARC.serverName == "spawn" && world.name == "rc_origin_spawn") museum = MuseumAnchorPair(world.uid)
        anchorGroups = null
        val coordinates = world.persistentDataContainer
            .get(ANCHOR_INDEX_KEY, PersistentDataType.INTEGER_ARRAY)
            ?: return
        if (coordinates.size % 3 != 0) {
            warn("TRAVEL_ANCHORS phase=INDEX reason=invalid-coordinate-count world={} count={}", world.name, coordinates.size)
        }
        for (index in 0 until coordinates.size - 2 step 3) {
            anchors += TravelAnchorPosition.of(world.uid, coordinates[index], coordinates[index + 1], coordinates[index + 2])
        }
        decodeTravelAnchorNames(
            world.persistentDataContainer.get(ANCHOR_NAMES_KEY, PersistentDataType.STRING).orEmpty(),
        ).forEach { entry ->
            val position = TravelAnchorPosition.of(world.uid, entry.x, entry.y, entry.z)
            if (position in anchors) anchorNames[position] = entry.name
        }
        var ownersChanged = false
        decodeTravelAnchorOwners(
            world.persistentDataContainer.get(ANCHOR_OWNERS_KEY, PersistentDataType.STRING).orEmpty(),
        ).forEach { entry ->
            val position = TravelAnchorPosition.of(world.uid, entry.x, entry.y, entry.z)
            if (position in anchors) {
                val owner = normalizeOwnerIdentity(entry.owner)
                anchorOwners[position] = owner
                ownersChanged = ownersChanged || owner != entry.owner
            }
        }
        var materialsChanged = false
        decodeTravelAnchorMaterials(
            world.persistentDataContainer.get(ANCHOR_MATERIALS_KEY, PersistentDataType.STRING).orEmpty(),
        ).forEach { entry ->
            val position = TravelAnchorPosition.of(world.uid, entry.x, entry.y, entry.z)
            if (position in anchors && entry.material in checkNotNull(settings).displayMaterials) {
                anchorMaterials[position] = entry.material
            } else {
                materialsChanged = true
            }
        }
        val publicCoordinates = world.persistentDataContainer
            .get(ANCHOR_PUBLICS_KEY, PersistentDataType.INTEGER_ARRAY)
            ?: IntArray(0)
        for (index in 0 until publicCoordinates.size - 2 step 3) {
            val position = TravelAnchorPosition.of(
                world.uid,
                publicCoordinates[index],
                publicCoordinates[index + 1],
                publicCoordinates[index + 2],
            )
            if (position in anchors) publicAnchors += position
        }
        val sharedCoordinates = world.persistentDataContainer
            .get(ANCHOR_SHAREDS_KEY, PersistentDataType.INTEGER_ARRAY)
            ?: IntArray(0)
        for (index in 0 until sharedCoordinates.size - 2 step 3) {
            val position = TravelAnchorPosition.of(
                world.uid,
                sharedCoordinates[index],
                sharedCoordinates[index + 1],
                sharedCoordinates[index + 2],
            )
            if (position in anchors) {
                sharedAnchors += position
                ownersChanged = (anchorOwners.remove(position) != null) || ownersChanged
            }
        }
        guests.load(world, anchorOwners)
        if (ownersChanged) persistAnchorOwners(world.uid)
        if (materialsChanged) persistAnchorMaterials(world.uid)
    }

    private fun persistAnchorIndex(worldId: UUID) {
        anchorGroups = null
        val world = Bukkit.getWorld(worldId) ?: return
        val positions = anchors.filter { it.worldId == worldId }
        val coordinates = IntArray(positions.size * 3)
        positions.forEachIndexed { index, position ->
            coordinates[index * 3] = position.x
            coordinates[index * 3 + 1] = position.y
            coordinates[index * 3 + 2] = position.z
        }
        world.persistentDataContainer.set(ANCHOR_INDEX_KEY, PersistentDataType.INTEGER_ARRAY, coordinates)
    }

    private fun persistAnchorNames(worldId: UUID) {
        val world = Bukkit.getWorld(worldId) ?: return
        val encoded = encodeTravelAnchorNames(anchorNames.mapNotNull { (position, name) ->
            position.takeIf { it.worldId == worldId }?.let { TravelAnchorNameEntry(it.x, it.y, it.z, name) }
        })
        if (encoded.isEmpty()) world.persistentDataContainer.remove(ANCHOR_NAMES_KEY)
        else world.persistentDataContainer.set(ANCHOR_NAMES_KEY, PersistentDataType.STRING, encoded)
    }

    private fun persistAnchorOwners(worldId: UUID) {
        val world = Bukkit.getWorld(worldId) ?: return
        val encoded = encodeTravelAnchorOwners(anchorOwners.mapNotNull { (position, owner) ->
            position.takeIf { it.worldId == worldId }?.let { TravelAnchorOwnerEntry(it.x, it.y, it.z, owner) }
        })
        if (encoded.isEmpty()) world.persistentDataContainer.remove(ANCHOR_OWNERS_KEY)
        else world.persistentDataContainer.set(ANCHOR_OWNERS_KEY, PersistentDataType.STRING, encoded)
    }

    private fun persistAnchorMaterials(worldId: UUID) {
        val world = Bukkit.getWorld(worldId) ?: return
        val encoded = encodeTravelAnchorMaterials(anchorMaterials.mapNotNull { (position, material) ->
            position.takeIf { it.worldId == worldId }?.let { TravelAnchorMaterialEntry(it.x, it.y, it.z, material) }
        })
        if (encoded.isEmpty()) world.persistentDataContainer.remove(ANCHOR_MATERIALS_KEY)
        else world.persistentDataContainer.set(ANCHOR_MATERIALS_KEY, PersistentDataType.STRING, encoded)
    }

    private fun persistAnchorPublics(worldId: UUID) {
        val world = Bukkit.getWorld(worldId) ?: return
        val positions = publicAnchors.filter { it.worldId == worldId }
        val coordinates = IntArray(positions.size * 3)
        positions.forEachIndexed { index, position ->
            coordinates[index * 3] = position.x
            coordinates[index * 3 + 1] = position.y
            coordinates[index * 3 + 2] = position.z
        }
        if (coordinates.isEmpty()) world.persistentDataContainer.remove(ANCHOR_PUBLICS_KEY)
        else world.persistentDataContainer.set(ANCHOR_PUBLICS_KEY, PersistentDataType.INTEGER_ARRAY, coordinates)
    }

    private fun persistAnchorShared(worldId: UUID) {
        val world = Bukkit.getWorld(worldId) ?: return
        val positions = sharedAnchors.filter { it.worldId == worldId }
        val coordinates = IntArray(positions.size * 3)
        positions.forEachIndexed { index, position ->
            coordinates[index * 3] = position.x
            coordinates[index * 3 + 1] = position.y
            coordinates[index * 3 + 2] = position.z
        }
        if (coordinates.isEmpty()) world.persistentDataContainer.remove(ANCHOR_SHAREDS_KEY)
        else world.persistentDataContainer.set(ANCHOR_SHAREDS_KEY, PersistentDataType.INTEGER_ARRAY, coordinates)
    }

    private fun persistSharedAccess(worlds: List<World> = Bukkit.getWorlds()) {
        val encoded = encodeTravelAnchorAccess(sharedAccess.map { (owner, players) ->
            TravelAnchorAccessEntry(owner, players)
        })
        worlds.filter { settings?.allowsWorld(it.name) == true }.forEach { world ->
            if (encoded.isEmpty()) world.persistentDataContainer.remove(ANCHOR_ACCESS_KEY)
            else world.persistentDataContainer.set(ANCHOR_ACCESS_KEY, PersistentDataType.STRING, encoded)
        }
    }

    private fun setSharedAccess(owner: String, players: Set<String>): CompletableFuture<Boolean> {
        val store = networkStore
        if (store == null) {
            setSharedAccessLocal(owner, players)
            return CompletableFuture.completedFuture(false)
        }
        // The store calls onAccess only after a successful write. A failed edit stays retryable.
        val networkOwner = networkPlayerName(owner)
            ?: return CompletableFuture.failedFuture(IllegalArgumentException("Anchor owner is not a valid player name: $owner"))
        val networkPlayers = players.mapNotNullTo(linkedSetOf(), ::networkPlayerName)
        if (networkPlayers.size != players.size) {
            return CompletableFuture.failedFuture(IllegalArgumentException("Anchor access list contains an invalid player name"))
        }
        return store.replaceAccess(networkOwner, networkPlayers).thenApply { true }
    }

    private fun setSharedAccessLocal(owner: String, players: Set<String>) {
        val key = owner.lowercase()
        if (players.isEmpty()) sharedAccess.remove(key)
        else sharedAccess[key] = players.mapTo(linkedSetOf()) { it.lowercase() }
        persistSharedAccess()
    }

    private fun setNetworkPortalsEnabled(owner: String, enabled: Boolean): CompletableFuture<Boolean> {
        val store = networkStore
            ?: return CompletableFuture.failedFuture(IllegalStateException("Travel-anchor Redis network store is unavailable"))
        val networkOwner = networkPlayerName(owner)
            ?: return CompletableFuture.failedFuture(IllegalArgumentException("Anchor owner is not a valid player name: $owner"))
        return store.setPortalsEnabled(networkOwner, enabled)
    }

    private fun setPortalsEnabledLocal(owner: String, enabled: Boolean) {
        val key = owner.lowercase()
        if (enabled) portalDisabledOwners.remove(key) else portalDisabledOwners.add(key)
    }

    private fun portalsEnabled(owner: String): Boolean = owner.lowercase() !in portalDisabledOwners

    private fun accessFor(owner: String): Set<String> = sharedAccess[owner.lowercase()].orEmpty()

    private fun accessForMutable(owner: String): MutableSet<String> =
        sharedAccess.getOrPut(owner.lowercase(), ::linkedSetOf)

    private fun localNetworkSnapshot(): TravelAnchorNetworkSnapshot {
        val server = ARC.serverName.orEmpty().lowercase()
        val current = settings
        return TravelAnchorNetworkSnapshot(
            server = server,
            anchors = anchors.mapNotNull { position ->
                val world = Bukkit.getWorld(position.worldId) ?: return@mapNotNull null
                val shared = position in sharedAnchors
                val owner = if (shared) "" else anchorOwners[position]?.let(::networkPlayerName) ?: return@mapNotNull null
                TravelAnchorNetworkEntry(
                    server = server,
                    world = world.name,
                    x = position.x,
                    y = position.y,
                    z = position.z,
                    owner = owner,
                    name = anchorNames[position] ?: current?.defaultAnchorName().orEmpty(),
                    public = position in publicAnchors,
                    shared = shared,
                    guests = guests.players(position, owner).ifEmpty { null },
                )
            },
        )
    }

    private fun publishNetworkSnapshot(): CompletableFuture<Unit> {
        val store = networkStore ?: return CompletableFuture.completedFuture(Unit)
        val snapshot = localNetworkSnapshot()
        networkSnapshots[snapshot.server.lowercase()] = snapshot
        return store.publish(snapshot)
    }

    private fun removeAnchor(block: Block) {
        CustomBlockData(block, ARC.instance).apply {
            remove(ANCHOR_BLOCK_KEY)
            remove(ANCHOR_NAME_KEY)
            remove(ANCHOR_OWNER_KEY)
            remove(ANCHOR_MATERIAL_KEY)
            remove(ANCHOR_PUBLIC_KEY)
            remove(ANCHOR_SHARED_KEY)
            remove(ANCHOR_ROUTES_KEY)
        }
        removeAnchor(TravelAnchorPosition.of(block))
    }

    private fun removeAnchor(position: TravelAnchorPosition) {
        if (!anchors.remove(position)) return
        anchorNames.remove(position)
        anchorOwners.remove(position)
        anchorMaterials.remove(position)
        publicAnchors.remove(position)
        sharedAnchors.remove(position)
        routes.remove(position)
        guests.remove(position)
        displays.values.forEach { playerDisplays ->
            playerDisplays.keys
                .filter { it.group == position || it.member == position }
                .toList()
                .forEach { key -> playerDisplays.remove(key)?.remove() }
        }
        displays.entries.removeIf { it.value.isEmpty() }
        persistAnchorIndex(position.worldId)
        persistAnchorNames(position.worldId)
        persistAnchorOwners(position.worldId)
        persistAnchorMaterials(position.worldId)
        persistAnchorPublics(position.worldId)
        persistAnchorShared(position.worldId)
        publishNetworkSnapshot()
    }

    private fun clearDisplays(playerId: UUID) {
        settings?.prompts?.forget(playerId)
        displays.remove(playerId)?.values?.forEach { if (it.isValid) it.remove() }
        clearLabel(playerId)
    }

    private fun clearDisplays(player: Player) {
        settings?.prompts?.leave(player.uniqueId, System.currentTimeMillis())?.let(player::sendActionBar)
        displays.remove(player.uniqueId)?.values?.forEach {
            it.hideFrom(player)
            if (it.isValid) it.remove()
        }
        clearLabel(player)
    }

    private fun removeOrphanDisplays() {
        Bukkit.getWorlds().forEach { world ->
            removeLegacyOrphanDisplays(world.getEntitiesByClass(BlockDisplay::class.java))
            removeLegacyOrphanDisplays(world.getEntitiesByClass(TextDisplay::class.java))
        }
    }

    private fun removeLegacyOrphanDisplays(entities: Iterable<Entity>) {
        entities.forEach(::removeLegacyOrphanDisplay)
    }

    internal fun removeLegacyOrphanDisplay(entity: Entity): Boolean {
        val owned = when (entity) {
            is BlockDisplay -> isLegacyTravelAnchorPreview(entity.scoreboardTags)
            is TextDisplay -> isLegacyTravelAnchorLabel(entity.scoreboardTags)
            // ItemDisplay ownership is intentionally absent: origin-gate
            // items are shared with unrelated portal modules.
            else -> false
        }
        if (!owned) return false
        entity.remove()
        return true
    }

    private fun isFeatureAvailable(player: Player): Boolean =
        settings?.allowsWorld(player.world.name) == true

    private fun sendDenial(player: Player, messageKey: String, vararg replacements: Pair<String, String>) {
        player.anchorNotice(
            settings?.message(messageKey, "%world%" to player.world.name, *replacements) ?: Component.empty(),
        )
    }

    private fun itemOwnerAllows(item: ItemStack?, player: Player): Boolean =
        identityAllows(item.owner(), player)

    private fun canAccess(player: Player, position: TravelAnchorPosition): Boolean =
        travelAnchorAccessDecision(
            position in sharedAnchors,
            ordinaryAccess(player, anchorOwners[position]) || isGuest(player, position),
        )

    private fun isGuest(player: Player, position: TravelAnchorPosition): Boolean {
        val names = guests.players(position, anchorOwners[position])
        return names.isNotEmpty() && player.name.lowercase() in names
    }

    private fun ownsAnchor(player: Player, position: TravelAnchorPosition): Boolean =
        travelAnchorEditDecision(
            position in sharedAnchors,
            player.hasPermission(ADMIN_PERMISSION),
            identityAllows(anchorOwners[position], player),
        )

    private fun networkEntryAllows(player: Player, entry: TravelAnchorNetworkEntry): Boolean =
        travelAnchorAccessDecision(entry.shared, ordinaryAccess(player, entry.owner) || player.name.lowercase() in entry.guests.orEmpty())

    private fun ordinaryAccess(player: Player, owner: String?): Boolean =
        travelAnchorAccessAllows(
            owner,
            player.name,
            player.uniqueId,
            owner?.let(::accessFor).orEmpty(),
            ::legacyPlayerName,
        )

    private fun identityAllows(owner: String?, player: Player): Boolean =
        travelAnchorIdentityAllows(owner, player.name, player.uniqueId, ::legacyPlayerName)

    private fun legacyPlayerName(playerId: UUID): String? = Bukkit.getOfflinePlayer(playerId).name

    private fun displayName(identity: String): String =
        runCatching { UUID.fromString(identity) }.getOrNull()?.let(::legacyPlayerName) ?: identity

    private fun normalizeOwnerIdentity(identity: String): String =
        normalizeTravelAnchorOwner(identity, ::legacyPlayerName)

    private fun networkPlayerName(identity: String): String? =
        NetworkPlayerName.parseOrNull(normalizeOwnerIdentity(identity))?.value

    private fun claimAnchor(block: Block, player: Player) {
        val position = TravelAnchorPosition.of(block)
        if (position in sharedAnchors) return
        val previous = anchorOwners[position]
        if (previous != null && !identityAllows(previous, player)) return
        if (previous.equals(player.name, ignoreCase = true)) return
        CustomBlockData(block, ARC.instance).set(ANCHOR_OWNER_KEY, PersistentDataType.STRING, player.name)
        anchorOwners[position] = player.name
        previous?.let { sharedAccess.remove(it.lowercase()) }?.let { inherited ->
            accessForMutable(player.name).addAll(inherited)
        }
        persistAnchorOwners(block.world.uid)
        persistSharedAccess()
        publishNetworkSnapshot()
    }

    private val VISIBLE_COLOR = Color.fromRGB(0x92, 0xBE, 0xD8)
    private val SELECTED_COLOR = Color.fromRGB(0xFF, 0xD1, 0x66)
}

object TravelAnchorSubCommand : SubCommand {
    override val configKey = "anchor"
    override val defaultName = "anchor"
    override val defaultPermission = ADMIN_PERMISSION
    override val defaultDescription = "Управление выдачей путевых якорей"
    override val defaultUsage = "/arc anchor <give|public|staff> <игрок> [количество]"

    override fun isAvailable(): Boolean = TravelAnchorsModule.isEnabled

    override fun execute(sender: org.bukkit.command.CommandSender, args: Array<String>): Boolean {
        val request = resolveTravelAnchorCommand((sender as? Player)?.name, args.toList())
        if (request == null) {
            if (args.size >= 3 && parseTravelAnchorGiveAmount(args[2]) == null) {
                sender.sendMessage(TravelAnchorsModule.message("invalid-amount"))
            }
            sendUsage(sender)
            return true
        }
        val player = getOnlinePlayer(sender, request.playerName) ?: return true
        when (request.kind) {
            TravelAnchorGiveKind.PERSONAL -> {
                TravelAnchorsModule.giveAnchors(player, request.amount)
                sender.sendMessage(TravelAnchorsModule.message("anchor-given", "%player%" to player.name, "%amount%" to request.amount.toString()))
            }
            TravelAnchorGiveKind.PUBLIC -> {
                TravelAnchorsModule.giveSharedAnchors(player, request.amount)
                sender.sendMessage(TravelAnchorsModule.message("shared-anchor-given", "%player%" to player.name, "%amount%" to request.amount.toString()))
            }
            TravelAnchorGiveKind.STAFF -> {
                TravelAnchorsModule.giveStaffs(player, request.amount)
                sender.sendMessage(TravelAnchorsModule.message("staff-given", "%player%" to player.name, "%amount%" to request.amount.toString()))
            }
        }
        return true
    }

    override fun tabComplete(sender: org.bukkit.command.CommandSender, args: Array<String>): List<String>? =
        when (args.size) {
            1 -> listOf("give", "public", "staff").tabComplete(args[0])
            2 -> if (travelAnchorGiveKind(args[0]) != null) tabCompletePlayers(args[1]) else emptyList()
            3 -> if (travelAnchorGiveKind(args[0]) != null) listOf("1", "8", "16", "64").tabComplete(args[2]) else emptyList()
            else -> null
        }
}

object GiveTravelAnchorSubCommand : SubCommand {
    override val configKey = "giveanchor"
    override val defaultName = "giveanchor"
    override val defaultPermission = ADMIN_PERMISSION
    override val defaultDescription = "Выдать путевые якоря"
    override val defaultUsage = "/arc giveanchor <игрок> [количество]"
    override fun isAvailable(): Boolean = TravelAnchorsModule.isEnabled

    override fun execute(sender: org.bukkit.command.CommandSender, args: Array<String>): Boolean {
        val request = resolveTravelAnchorGiveRequest((sender as? Player)?.name, args.toList())
        if (request == null) {
            if (args.getOrNull(1) != null && parseTravelAnchorGiveAmount(args[1]) == null) {
                sender.sendMessage(TravelAnchorsModule.message("invalid-amount"))
            }
            sendUsage(sender)
            return true
        }
        val player = getOnlinePlayer(sender, request.playerName) ?: return true
        TravelAnchorsModule.giveAnchors(player, request.amount)
        sender.sendMessage(TravelAnchorsModule.message("anchor-given", "%player%" to player.name, "%amount%" to request.amount.toString()))
        return true
    }

    override fun tabComplete(sender: org.bukkit.command.CommandSender, args: Array<String>): List<String>? =
        when (args.size) {
            1 -> tabCompletePlayers(args[0])
            2 -> listOf("1", "8", "16", "64").tabComplete(args[1])
            else -> null
        }
}

object GiveTravelStaffSubCommand : SubCommand {
    override val configKey = "givestaff"
    override val defaultName = "givestaff"
    override val defaultPermission = ADMIN_PERMISSION
    override val defaultDescription = "Выдать жезлы перехода"
    override val defaultUsage = "/arc givestaff <игрок> [количество]"
    override fun isAvailable(): Boolean = TravelAnchorsModule.isEnabled

    override fun execute(sender: org.bukkit.command.CommandSender, args: Array<String>): Boolean {
        val request = resolveTravelAnchorGiveRequest((sender as? Player)?.name, args.toList())
        if (request == null) {
            if (args.getOrNull(1) != null && parseTravelAnchorGiveAmount(args[1]) == null) {
                sender.sendMessage(TravelAnchorsModule.message("invalid-amount"))
            }
            sendUsage(sender)
            return true
        }
        val player = getOnlinePlayer(sender, request.playerName) ?: return true
        TravelAnchorsModule.giveStaffs(player, request.amount)
        sender.sendMessage(TravelAnchorsModule.message("staff-given", "%player%" to player.name, "%amount%" to request.amount.toString()))
        return true
    }

    override fun tabComplete(sender: org.bukkit.command.CommandSender, args: Array<String>): List<String>? =
        when (args.size) {
            1 -> tabCompletePlayers(args[0])
            2 -> listOf("1", "8", "16", "64").tabComplete(args[1])
            else -> null
        }
}

internal data class TravelAnchorGiveRequest(val playerName: String, val amount: Int)

internal enum class TravelAnchorGiveKind { PERSONAL, PUBLIC, STAFF }

internal data class TravelAnchorCommandRequest(
    val kind: TravelAnchorGiveKind,
    val playerName: String,
    val amount: Int,
)

internal fun resolveTravelAnchorCommand(senderName: String?, args: List<String>): TravelAnchorCommandRequest? {
    val kind = travelAnchorGiveKind(args.firstOrNull()) ?: return null
    val give = resolveTravelAnchorGiveRequest(senderName, args.drop(1)) ?: return null
    return TravelAnchorCommandRequest(kind, give.playerName, give.amount)
}

private fun travelAnchorGiveKind(action: String?): TravelAnchorGiveKind? =
    when (action?.lowercase()) {
        "give", "personal", "якорь" -> TravelAnchorGiveKind.PERSONAL
        "public", "shared", "общий" -> TravelAnchorGiveKind.PUBLIC
        "staff", "wand", "палка", "жезл" -> TravelAnchorGiveKind.STAFF
        else -> null
    }

internal fun resolveTravelAnchorGiveRequest(senderName: String?, args: List<String>): TravelAnchorGiveRequest? =
    when (args.size) {
        0 -> senderName?.let { TravelAnchorGiveRequest(it, 1) }
        1 -> TravelAnchorGiveRequest(args[0], 1)
        2 -> parseTravelAnchorGiveAmount(args[1])?.let { TravelAnchorGiveRequest(args[0], it) }
        else -> null
    }
