package ru.arc.landsui

import me.angeschossen.lands.api.LandsIntegration
import me.angeschossen.lands.api.applicationframework.util.ULID
import me.angeschossen.lands.api.land.ChunkCoordinate
import me.angeschossen.lands.api.land.Container
import me.angeschossen.lands.api.land.Land
import net.kyori.adventure.key.Key
import net.kyori.adventure.text.Component
import net.kyori.adventure.text.format.TextColor
import net.kyori.adventure.text.format.TextDecoration
import net.kyori.adventure.text.minimessage.MiniMessage
import net.kyori.adventure.text.minimessage.tag.resolver.Placeholder
import org.bukkit.World
import org.bukkit.entity.Player
import ru.arc.lands.currentLands
import ru.arc.paper.menu.DialogTables
import ru.arc.paper.menu.DialogTextLayout
import ru.arc.paper.menu.PaperDialogBody
import ru.arc.text.PixelSpacing
import kotlin.math.floor
import kotlin.math.roundToInt

private const val RADIUS_X = 19
private const val RADIUS_Z = 8
private const val GRID_WIDTH = (RADIUS_X * 2 + 1) * 9
// A filled panel reserves 10px for native padding and wrap headroom, plus 16px on each side.
private val inset = DialogTextLayout.spacing.padding((LandsHomeLayout.TOTAL_WIDTH - 10 - 32 - GRID_WIDTH) / 2)

// The table measures bitmap glyphs only. Reserve one 9px tile, then insert the client's
// Unihex arrow (7px for N/S and 8px otherwise) in both the map and its key.
private const val MARKER = "◎"
private val onePixel = DialogTextLayout.spacing.padding(1)
private val backOneTile = PixelSpacing(Key.key("minecraft:default"), 0xF0F11).padding(9)
private val you = Component.text(MARKER, TextColor.color(0xFFD45A)).append(onePixel)
private val arrows = listOf("🡻", "🡿", "🡸", "🡼", "🡹", "🡽", "🡺", "🡾")

private fun arrow(yaw: Float, tile: Tile): Component {
    val facing = ((yaw % 360f) / 45f).roundToInt().mod(arrows.size)
    val glyph = Component.text(arrows[facing], TextColor.color(0xFFD45A))
    // Keep the claim visible even when the player occupies its only chunk. Paint the tile
    // first, rewind its 9px advance, then draw the arrow above it in the same slot.
    val overlay = Component.empty().append(tile.underArrow).append(backOneTile)
    return if (facing % 4 == 0) overlay.append(onePixel).append(glyph) else overlay.append(glyph)
}

private enum class Tile(val status: String, symbol: String, rgb: Int, background: Int = rgb) {
    BORDER("territory-map-border", "█", 0xA8EC92, 0x407E39),
    INSIDE("territory-map-inside", "▓", 0x47B99C, 0x216A59),
    OUTSIDE("territory-map-outside", "▒", 0x293F54);

    val icon = Component.text(symbol, TextColor.color(rgb))
    val underArrow = icon.color(TextColor.color(background))
}

/** A read-only projection of one settlement. No live Lands or Bukkit objects reach the dialog. */
class LandsTerritoryMap internal constructor(
    private val grid: Component,
    private val status: String,
    private val marker: Component?,
) {
    fun body(
        settings: LandsUiSettings,
        area: Pair<Component, Component>,
        territory: Pair<Component, Component>,
    ): PaperDialogBody {
        val mm = MiniMessage.miniMessage()
        val position = mm.deserialize(settings.text(status), Placeholder.component("you", you))
        val scale = mm.deserialize(settings.text("territory-map-scale"))
        val legend = mm.deserialize(
            settings.text("territory-map-key"),
            Placeholder.component("edge", Tile.BORDER.icon),
            Placeholder.component("inner", Tile.INSIDE.icon),
            Placeholder.component("outside", Tile.OUTSIDE.icon.color(TextColor.color(0x819EB3))),
        )
        val content = Component.text().decoration(TextDecoration.ITALIC, false)
            .append(header(area.caption(), territory.caption())).appendNewline()
            .append(header(position, scale)).appendNewline().appendNewline()
            .append(grid).appendNewline().appendNewline()
            .append(inset).append(legend).build()
        val panel = DialogTables.filledBody(
            rows = listOf(listOf(content)), headers = null,
            width = LandsHomeLayout.TOTAL_WIDTH, columnWeights = listOf(1),
        )
        if (marker == null) return panel
        return panel.copy(text = panel.text.replaceText {
            it.matchLiteral(MARKER).replacement { _, match ->
                if (match.build().color() == you.color()) marker else match.build()
            }
        })
    }

    private fun Pair<Component, Component>.caption() = first.append(Component.text("  ")).append(second)

    private fun header(left: Component, right: Component): Component {
        val gap = GRID_WIDTH - (DialogTextLayout.naturalWidth(left) ?: GRID_WIDTH) -
            (DialogTextLayout.naturalWidth(right) ?: GRID_WIDTH)
        val separator = if (gap >= 8) DialogTextLayout.spacing.padding(gap) else Component.newline().append(inset)
        return Component.empty().append(inset).append(left).append(separator).append(right)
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
        local.window(at.blockX shr 4, at.blockZ shr 4, yaw = at.yaw)?.let { return it }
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

private fun Container.window(x: Int, z: Int, away: String? = null, yaw: Float? = null): LandsTerritoryMap? {
    // One extra ring distinguishes real borders from the edge of the visible window.
    val claims = Array(2 * RADIUS_Z + 3) { row ->
        BooleanArray(2 * RADIUS_X + 3) { col -> hasChunk(x + col - RADIUS_X - 1, z + row - RADIUS_Z - 1) }
    }
    val centerX = RADIUS_X + 1
    val centerZ = RADIUS_Z + 1
    val rows = 1 until claims.lastIndex
    val columns = 1 until claims.first().lastIndex
    if (rows.none { row -> columns.any { col -> claims[row][col] } }) return null
    fun tile(col: Int, row: Int) = when {
        !claims[row][col] -> Tile.OUTSIDE
        claims[row][col - 1] && claims[row][col + 1] && claims[row - 1][col] && claims[row + 1][col] -> Tile.INSIDE
        else -> Tile.BORDER
    }
    val grid = Component.text()
    for (row in rows) {
        if (row != rows.first) grid.appendNewline()
        grid.append(inset)
        for (col in columns) {
            val here = yaw != null && col == centerX && row == centerZ
            grid.append(if (here) you else tile(col, row).icon)
        }
    }
    val center = tile(centerX, centerZ)
    return LandsTerritoryMap(grid.build(), away ?: center.status, yaw?.let { arrow(it, center) })
}
