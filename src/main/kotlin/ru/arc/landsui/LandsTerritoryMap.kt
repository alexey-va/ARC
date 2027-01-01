package ru.arc.landsui

import me.angeschossen.lands.api.LandsIntegration
import me.angeschossen.lands.api.applicationframework.util.ULID
import me.angeschossen.lands.api.land.ChunkCoordinate
import me.angeschossen.lands.api.land.Container
import me.angeschossen.lands.api.land.Land
import net.kyori.adventure.text.Component
import net.kyori.adventure.text.format.TextColor
import net.kyori.adventure.text.format.TextDecoration
import net.kyori.adventure.text.minimessage.MiniMessage
import net.kyori.adventure.text.minimessage.tag.resolver.Placeholder
import org.bukkit.Location
import org.bukkit.World
import org.bukkit.entity.Player
import ru.arc.lands.currentLands
import ru.arc.paper.menu.DialogTables
import ru.arc.paper.menu.DialogTextLayout
import ru.arc.paper.menu.PaperDialogBody
import kotlin.math.abs
import kotlin.math.floor
import kotlin.math.roundToInt

private const val RADIUS_X = 11
private const val RADIUS_Z = 5
private const val CLOSE_X = 5
private const val CLOSE_Z = 3

// The table measures bitmap glyphs only. Reserve one 9px tile, then insert the client's
// Unihex arrow (7px for N/S and 8px otherwise) in both the map and its key.
private const val MARKER = "◎"
private val onePixel = DialogTextLayout.spacing.padding(1)
private val you = Component.text(MARKER, TextColor.color(0xFFD45A)).append(onePixel)
private val arrows = listOf("🡻", "🡿", "🡸", "🡼", "🡹", "🡽", "🡺", "🡾")

private fun arrow(yaw: Float): Component {
    val facing = ((yaw % 360f) / 45f).roundToInt().mod(arrows.size)
    val glyph = Component.text(arrows[facing], TextColor.color(0xFFD45A))
    return if (facing % 4 == 0) Component.empty().append(onePixel).append(glyph) else glyph
}

private enum class Tile(val status: String, symbol: String, rgb: Int, shade: Int) {
    BORDER("territory-map-border", "█", 0xA8EC92, 0x79B96D),
    INSIDE("territory-map-inside", "▓", 0x47B99C, 0x30907B),
    OUTSIDE("territory-map-outside", "▒", 0x32485E, 0x243546);

    val icon = Component.text(symbol, TextColor.color(rgb))
    val shaded = Component.text(symbol, TextColor.color(shade))
}

/** A read-only projection of one settlement. No live Lands or Bukkit objects reach the dialog. */
class LandsTerritoryMap internal constructor(
    private val grid: Component,
    private val status: String,
    private val marker: Component?,
    private val zoom: Boolean,
) {
    fun body(settings: LandsUiSettings): List<PaperDialogBody> {
        val legend = MiniMessage.miniMessage().deserialize(
            "<newline>".repeat(if (zoom) 1 else 2) + settings.text(status) +
                "<newline><newline>" + settings.text(if (zoom) "territory-map-legend-close" else "territory-map-legend"),
            Placeholder.component("you", you),
            Placeholder.component("edge", Tile.BORDER.icon),
            Placeholder.component("inner", Tile.INSIDE.icon),
            Placeholder.component("outside", Tile.OUTSIDE.icon.color(TextColor.color(0x819EB3))),
        ).decoration(TextDecoration.ITALIC, false)
        val panel = DialogTables.filledBody(
            rows = listOf(listOf(grid, legend)), headers = null,
            width = LandsHomeLayout.TOTAL_WIDTH, columnWeights = listOf(3, 2),
        )
        if (marker == null) return listOf(panel)
        return listOf(panel.copy(text = panel.text.replaceText { it.matchLiteral(MARKER).replacement(marker) }))
    }
}

internal fun LandsIntegration.territoryMap(player: Player, context: LandsUiContext): LandsTerritoryMap? {
    val land = when (context.access) {
        LandsUiAccess.CURRENT -> return null
        LandsUiAccess.MEMBER -> getLandPlayer(player.uniqueId)?.currentLands()?.firstOrNull {
            it.ulid.toString() == context.landId && it.exists() && it.isTrusted(player.uniqueId)
        }
        LandsUiAccess.ADMIN -> {
            if (!player.hasPermission("lands.admin.command.edit")) return null
            getLandByULID(ULID.fromString(context.landId))?.takeIf { it.exists() }
        }
    } ?: return null
    val at = player.location
    val world = at.world ?: return null
    val local = land.getContainer(world)
    if (local != null) {
        local.window(at.blockX shr 4, at.blockZ shr 4, player = at)?.let { return it }
        land.overview(local, world, "territory-map-far")?.let { return it }
    }
    return land.containers.asSequence().filterIsInstance<Container>().firstNotNullOfOrNull { container ->
        val other = container.world.world
        if (other.uid == world.uid) null else land.overview(container, other, "territory-map-world")
    }
}

// Lands 9 removed Land.getChunks(world). Both versions snapshot the world's chunks on
// Container.getChunks(), so request this only if neither the nearby window nor the home works.
private fun Land.overview(container: Container, world: World, status: String): LandsTerritoryMap? {
    val home = spawnPosition
    if (home != null && home.worldName == world.name) {
        // UnloadedPosition.getChunkX/Z truncates negative fractions before shifting in 8.9.6.
        val x = floor(home.x).toInt() shr 4
        val z = floor(home.z).toInt() shr 4
        if (container.hasChunk(x, z)) return container.window(x, z, status)
    }
    val first = container.chunks.asSequence().filterIsInstance<ChunkCoordinate>().firstOrNull() ?: return null
    return container.window(first.x, first.z, status)
}

private fun Container.window(x: Int, z: Int, away: String? = null, player: Location? = null): LandsTerritoryMap? {
    // One extra ring distinguishes real borders from the edge of the visible window.
    val claims = Array(2 * RADIUS_Z + 3) { row ->
        BooleanArray(2 * RADIUS_X + 3) { col -> hasChunk(x + col - RADIUS_X - 1, z + row - RADIUS_Z - 1) }
    }
    val centerX = RADIUS_X + 1
    val centerZ = RADIUS_Z + 1
    var visible = false
    var zoom = true
    for (row in 1 until claims.lastIndex) for (col in 1 until claims[row].lastIndex) {
        if (!claims[row][col]) continue
        visible = true
        if (abs(col - centerX) > CLOSE_X || abs(row - centerZ) > CLOSE_Z) zoom = false
    }
    if (!visible) return null
    fun tile(col: Int, row: Int) = when {
        !claims[row][col] -> Tile.OUTSIDE
        claims[row][col - 1] && claims[row][col + 1] && claims[row - 1][col] && claims[row + 1][col] -> Tile.INSIDE
        else -> Tile.BORDER
    }
    // Double small settlements only if no visible claim would be lost. In the close view
    // one chunk occupies four glyphs and the arrow sits in the player's 8×8 quadrant.
    val scale = if (zoom) 2 else 1
    val rx = if (zoom) CLOSE_X else RADIUS_X
    val rz = if (zoom) CLOSE_Z else RADIUS_Z
    val grid = Component.text().decoration(TextDecoration.ITALIC, false)
    for (dz in -rz..rz) repeat(scale) { subZ ->
        if (dz != -rz || subZ != 0) grid.appendNewline()
        if (zoom) grid.append(DialogTextLayout.spacing.padding(5))
        for (dx in -rx..rx) {
            val tile = tile(centerX + dx, centerZ + dz)
            val icon = if (zoom && (dx + dz) % 2 != 0) tile.shaded else tile.icon
            repeat(scale) { subX ->
                val here = dx == 0 && dz == 0 && player != null && (!zoom ||
                    (subX == (player.blockX shr 3 and 1) && subZ == (player.blockZ shr 3 and 1)))
                grid.append(if (here) you else icon)
            }
        }
    }
    return LandsTerritoryMap(grid.build(), away ?: tile(centerX, centerZ).status, player?.let { arrow(it.yaw) }, zoom)
}
