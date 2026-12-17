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
import org.bukkit.World
import org.bukkit.entity.Player
import ru.arc.lands.currentLands
import ru.arc.paper.menu.DialogTables
import ru.arc.paper.menu.PaperDialogBody
import kotlin.math.floor

private const val RADIUS_X = 7
private const val RADIUS_Z = 3

// These vanilla symbols each advance 9 GUI pixels, matching the native line height.
private val you = Component.text("◎", TextColor.color(0xFFD45A)).decorate(TextDecoration.BOLD)

private enum class Tile(val status: String, symbol: String, rgb: Int) {
    BORDER("territory-map-border", "█", 0xA8EC92),
    INSIDE("territory-map-inside", "▓", 0x47B99C),
    OUTSIDE("territory-map-outside", "▒", 0x32485E);

    val icon = Component.text(symbol, TextColor.color(rgb))
}

/** A read-only projection of one settlement. No live Lands or Bukkit objects reach the dialog. */
class LandsTerritoryMap internal constructor(private val grid: Component, private val status: String) {
    fun body(settings: LandsUiSettings): List<PaperDialogBody> {
        val legend = MiniMessage.miniMessage().deserialize(
            settings.text(status) + "<newline><newline>" + settings.text("territory-map-legend"),
            Placeholder.component("you", you),
            Placeholder.component("edge", Tile.BORDER.icon),
            Placeholder.component("inner", Tile.INSIDE.icon),
            Placeholder.component("outside", Tile.OUTSIDE.icon.color(TextColor.color(0x819EB3))),
        ).decoration(TextDecoration.ITALIC, false)
        return listOf(DialogTables.filledBody(
            rows = listOf(listOf(grid, legend)), headers = null,
            width = LandsHomeLayout.TOTAL_WIDTH, columnWeights = listOf(2, 3),
        ))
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
        local.window(at.blockX shr 4, at.blockZ shr 4)?.let { return it }
        land.overview(local, world, "territory-map-far")?.let { return it }
    }
    return land.containers.asSequence().filterIsInstance<Container>().firstNotNullOfOrNull { container ->
        val other = container.world.world
        if (other.uid == world.uid) null else land.overview(container, other, "territory-map-world")
    }
}

// In Lands 8.9.6 getChunks(world) exposes the index view. Container.getChunks() copies the entire
// settlement. Only read the first coordinate, on the main thread, when there is no claimed home.
@Suppress("DEPRECATION")
private fun Land.overview(container: Container, world: World, status: String): LandsTerritoryMap? {
    val home = spawnPosition
    if (home != null && home.worldName == world.name) {
        // UnloadedPosition.getChunkX/Z truncates negative fractions before shifting in 8.9.6.
        val x = floor(home.x).toInt() shr 4
        val z = floor(home.z).toInt() shr 4
        if (container.hasChunk(x, z)) return container.window(x, z, status)
    }
    val first = getChunks(world)?.asSequence()?.filterIsInstance<ChunkCoordinate>()?.firstOrNull() ?: return null
    return container.window(first.x, first.z, status)
}

private fun Container.window(x: Int, z: Int, away: String? = null): LandsTerritoryMap? {
    // One extra ring distinguishes real borders from the edge of the visible window.
    val claims = Array(2 * RADIUS_Z + 3) { row ->
        BooleanArray(2 * RADIUS_X + 3) { col -> hasChunk(x + col - RADIUS_X - 1, z + row - RADIUS_Z - 1) }
    }
    val rows = 1 until claims.lastIndex
    val columns = 1 until claims.first().lastIndex
    if (rows.none { row -> columns.any { col -> claims[row][col] } }) return null
    fun tile(col: Int, row: Int) = when {
        !claims[row][col] -> Tile.OUTSIDE
        claims[row][col - 1] && claims[row][col + 1] && claims[row - 1][col] && claims[row + 1][col] -> Tile.INSIDE
        else -> Tile.BORDER
    }
    val grid = Component.text().decoration(TextDecoration.ITALIC, false)
    for (row in rows) {
        if (row != rows.first) grid.append(Component.newline())
        val line = Component.text()
        for (col in columns) {
            val here = away == null && col == RADIUS_X + 1 && row == RADIUS_Z + 1
            line.append(if (here) you else tile(col, row).icon)
        }
        grid.append(line.build())
    }
    return LandsTerritoryMap(grid.build(), away ?: tile(RADIUS_X + 1, RADIUS_Z + 1).status)
}
