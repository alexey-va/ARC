package ru.arc.landsui

import me.angeschossen.lands.api.LandsIntegration
import me.angeschossen.lands.api.blockworks.BlockCoordinate
import me.angeschossen.lands.api.flags.type.Flags
import me.angeschossen.lands.api.land.Land
import me.angeschossen.lands.api.land.enums.LandType
import me.angeschossen.lands.api.memberholder.CMDTarget
import net.kyori.adventure.text.Component
import net.kyori.adventure.text.format.TextDecoration
import net.kyori.adventure.text.minimessage.MiniMessage
import net.kyori.adventure.text.minimessage.tag.resolver.Placeholder
import org.bukkit.entity.Player
import ru.arc.gui.ArcMenus
import ru.arc.paper.menu.DialogTables
import ru.arc.paper.menu.PaperDialogActionId
import ru.arc.paper.menu.PaperDialogBody
import ru.arc.paper.menu.PaperDialogButton
import ru.arc.paper.menu.PaperDialogClickContext
import ru.arc.paper.menu.PaperDialogInputId
import ru.arc.paper.menu.PaperDialogScreen
import ru.arc.paper.menu.PaperDialogTextInput
import java.util.UUID

data class LandsPlotTarget(val id: String, val name: String, val owner: UUID, val chunks: Int)

enum class LandsPlotAuto { OFF, CLAIM, UNCLAIM }

data class LandsPlotSnapshot(
    val land: LandsPlotTarget,
    val world: UUID,
    val worldName: String,
    val x: Int,
    val z: Int,
    val here: String?,
    val facing: Int,
    val distance: Int,
    val heights: IntRange,
    val selection: Selection?,
    val mayClaim: Boolean,
    val auto: LandsPlotAuto?,
    val inherit: Boolean,
) {
    data class Point(val world: UUID, val x: Int, val y: Int, val z: Int)
    data class Selection(val first: Point?, val second: Point?, val valid: Boolean, val fullHeight: Boolean?)
}

// Neither state is exposed by LandsAPI 7.25.4. Use only the two audited readers.
// An unknown state must never be treated as OFF: both native commands are toggles.
private const val LAND_IMPL = "me.angeschossen.lands.Dgduf.RLHXh"
private inline fun <T> readPlotMode(version: String?, read: (LandsNativeVersion) -> T): T? {
    val names = LandsNativeVersion.find(version) ?: return null
    return try {
        read(names)
    } catch (_: ReflectiveOperationException) {
        null
    } catch (_: LinkageError) {
        null
    } catch (_: SecurityException) {
        null
    }
}

internal fun plotAutoMode(version: String?, actor: Any): LandsPlotAuto? = readPlotMode(version) {
    val read = actor.javaClass.getMethod(it.autoMode)
    if (read.declaringClass.name != "$LAND_IMPL.lGdKv.RLHXh.Dgduf" ||
        read.returnType.name != "$LAND_IMPL.lGdKv.UhzX") return@readPlotMode null
    val type = read.returnType.getField("RLHXh")
    if (type.type.name != "$LAND_IMPL.lGdKv.Dgduf" || !type.type.isEnum) return@readPlotMode null
    val mode = read.invoke(actor) ?: return@readPlotMode LandsPlotAuto.OFF
    when ((type.get(mode) as? Enum<*>)?.name) {
        "CLAIM" -> LandsPlotAuto.CLAIM
        "UNCLAIM" -> LandsPlotAuto.UNCLAIM
        else -> null
    }
}

internal fun plotFullHeight(version: String?, selection: Any): Boolean? = readPlotMode(version) {
    val read = selection.javaClass.getMethod(it.fullHeight)
    if (read.declaringClass.name != "$LAND_IMPL.OvlG.pdjAO" || read.returnType != Boolean::class.javaPrimitiveType)
        return@readPlotMode null
    read.invoke(selection) as? Boolean
}

private fun Land.plotTarget() = LandsPlotTarget(ulid.toString(), name, ownerUID, chunksAmount)
private fun BlockCoordinate.point() = LandsPlotSnapshot.Point(world.uid, x, y, z)

private val LandsPlotSnapshot.adjustableHeight: IntRange?
    get() {
        if (selection?.fullHeight != false) return null
        val a = selection.first?.y ?: return null
        val b = selection.second?.y ?: return null
        // Full height mode rewrites both Y values whenever either point changes.
        val current = minOf(a, b)..maxOf(a, b)
        return current.takeIf { it.first in heights && it.last in heights && it != heights }
    }

internal fun landsPlotSnapshot(integration: LandsIntegration, player: Player): LandsPlotSnapshot? {
    val location = player.location
    val world = location.world ?: return null
    if (integration.getWorld(world) == null) return null
    val actor = integration.getLandPlayer(player.uniqueId) ?: return null
    val land = actor.getEditLand(false)?.takeIf { it.exists() && it.isTrusted(player.uniqueId) } ?: return null
    val x = location.blockX shr 4
    val z = location.blockZ shr 4
    val here = integration.getLandByUnloadedChunk(world, x, z)?.ulid?.toString()
    val config = integration.configuration.mainConfig
    if (config.getBoolean("general.edit-by-loc") && here != land.ulid.toString()) return null
    val version = player.server.pluginManager.getPlugin("Lands")?.pluginMeta?.version
    val selection = actor.selection?.let {
        val first = it.pos1?.point()
        val second = it.pos2?.point()
        LandsPlotSnapshot.Selection(first, second, first?.world == world.uid && second?.world == world.uid &&
            it.isValid(false), plotFullHeight(version, it))
    }
    // Lands 8.9.6 expands in eight directions and clamps both radius and expansion to server view distance.
    val facing = (((location.yaw % 360f + 360f) % 360f + 22.5f) % 360f / 45f).toInt()
    return LandsPlotSnapshot(land.plotTarget(), world.uid, world.name, x, z, here, facing, player.server.viewDistance,
        world.minHeight until world.maxHeight, selection, land.defaultArea.hasRoleFlag(actor, Flags.LAND_CLAIM, null, false),
        if (config.getBoolean("chunk.auto-action.enabled")) plotAutoMode(version, actor) else null,
        config.getBoolean("command.inherit-perm.claim"))
}

private val plotName = Regex("[\\p{L}\\p{N}_ -]{1,32}")

internal fun landsPlotMergeTarget(integration: LandsIntegration, name: String): LandsPlotTarget? {
    if (!plotName.matches(name)) return null
    val land = integration.getLandByName(name) ?: return null
    if (!land.exists() || land.landType != LandType.LAND || !land.name.equals(name, ignoreCase = true)) return null
    val token = CMDTarget.parseCMDName(land.name)
    if (!plotName.matches(token) || token.any(Char::isWhitespace)) return null
    return land.plotTarget()
}

// No command argument comes directly from a text field. Lands owns charging, limits and final authorization.
internal class LandsPlotMenus(private val settings: LandsUiSettings, private val gateway: LandsUiGateway) {
    private enum class Action(val command: String) {
        ON("selection"), OFF("selection"), HEIGHT("selection expand"), FULL("selection expand"),
        CLAIM_SELECTION("claim"), UNCLAIM_SELECTION("unclaim"),
        CLAIM_RADIUS("claim radius"), UNCLAIM_RADIUS("unclaim radius"),
        CLAIM_AUTO("claim auto"), UNCLAIM_AUTO("unclaim auto"),
        FILL("claim fill"), EXPAND("claim expand"), MERGE("claim merge"), ALL("unclaim all");

        val id get() = name.lowercase()
        val numeric get() = this == CLAIM_RADIUS || this == UNCLAIM_RADIUS || this == EXPAND
        val form get() = numeric || this == MERGE || this == HEIGHT
        val byRadius get() = this == CLAIM_RADIUS || this == UNCLAIM_RADIUS
        fun maximum(s: LandsPlotSnapshot) = if (byRadius) minOf(s.distance, (SCAN_WIDTH - 1) / 2) else s.distance
        fun stopping(s: LandsPlotSnapshot) = when (this) {
            CLAIM_AUTO -> s.auto == LandsPlotAuto.CLAIM
            UNCLAIM_AUTO -> s.auto == LandsPlotAuto.UNCLAIM
            FULL -> s.selection?.fullHeight == true
            else -> false
        }
    }

    private data class Request(
        val action: Action,
        val n: Int = 0,
        val heights: IntRange? = null,
        val merge: LandsPlotTarget? = null,
    ) {
        fun command(snapshot: LandsPlotSnapshot): String {
            val suffix = when {
                action.numeric -> " $n"
                heights != null -> {
                    // The form shows absolute Y, while Lands expects blocks down and up.
                    val old = requireNotNull(snapshot.adjustableHeight)
                    " ${old.first - heights.first} ${heights.last - old.last}"
                }
                merge != null -> " ${CMDTarget.parseCMDName(merge.name)}"
                action == Action.ALL -> " confirm"
                else -> ""
            }
            return "lands ${action.command}$suffix"
        }
    }

    fun open(player: Player) {
        val snap = gateway.plotSnapshot(player)
        if (snap == null) {
            player.sendMessage(text("plot-changed"))
            ArcMenus.closeDialog(player)
            return
        }
        val buttons = Action.entries.filter { available(player, snap, it) }.map { action ->
            button(action.id, text(if (action.stopping(snap)) "plot-${action.id}-stop" else "plot-${action.id}")) {
                if (!fresh(player, snap, action)) return@button stale(player)
                if (action.form) form(player, snap, action) else review(player, snap, Request(action))
            }
        }
        val selection = snap.selection
        val body = summary(snap) + when {
            buttons.isEmpty() -> listOf(PaperDialogBody(text("plot-empty")))
            selection != null && !selection.valid -> listOf(PaperDialogBody(text(
                if (selection.first == null || selection.second == null) "plot-incomplete" else "plot-invalid")))
            else -> emptyList()
        }
        show(player, PaperDialogScreen(text("plot-title", "land" to snap.land.name), body = body, buttons = buttons,
            exitButton = back(), columns = 2, id = "lands.plots")) { open(player) }
    }

    private fun available(player: Player, s: LandsPlotSnapshot, action: Action): Boolean {
        val root = action.command.substringBefore(' ')
        if (!player.hasPermission("lands.command.$root")) return false
        if (root == "selection") return when (action) {
            Action.ON -> s.selection == null
            Action.OFF -> s.selection != null
            Action.HEIGHT -> s.selection?.valid == true && s.adjustableHeight != null
            else -> s.selection?.valid == true && s.selection.fullHeight != null
        }
        if (action == Action.MERGE) return s.land.owner == player.uniqueId && player.hasPermission("lands.command.claim.merge")
        if (!s.mayClaim) return false
        if (!s.inherit && ' ' in action.command && !player.hasPermission("lands.command." + action.command.replace(' ', '.'))) return false
        return when (action) {
            Action.CLAIM_SELECTION, Action.UNCLAIM_SELECTION -> s.selection?.valid == true
            // Radius replaces the active Selection. Successful native claims also disable it.
            Action.CLAIM_RADIUS, Action.UNCLAIM_RADIUS, Action.FILL, Action.EXPAND -> s.selection == null
            Action.CLAIM_AUTO -> action.stopping(s) || s.auto == LandsPlotAuto.OFF && s.selection == null
            Action.UNCLAIM_AUTO -> action.stopping(s) || s.auto == LandsPlotAuto.OFF
            Action.ALL -> s.land.chunks > 0
            else -> true
        }
    }

    private fun fresh(player: Player, expected: LandsPlotSnapshot, action: Action) =
        gateway.plotSnapshot(player) == expected && available(player, expected, action)

    private fun form(player: Player, s: LandsPlotSnapshot, action: Action, error: String? = null) {
        val current = s.adjustableHeight
        val inputs = when (action) {
            Action.HEIGHT -> listOf(
                PaperDialogTextInput(VALUE, text("plot-min"), requireNotNull(current).first.toString(), maxLength = 6),
                PaperDialogTextInput(UPPER, text("plot-max"), current.last.toString(), maxLength = 6))
            Action.MERGE -> listOf(PaperDialogTextInput(VALUE, text("plot-target"), maxLength = 32))
            else -> listOf(PaperDialogTextInput(VALUE, text(if (action == Action.EXPAND) "plot-length" else "plot-radius"),
                initial = "1", maxLength = 3))
        }
        val hint = when (action) {
            Action.HEIGHT -> text("plot-height-value", "min" to s.heights.first, "max" to s.heights.last,
                "low" to current?.first, "high" to current?.last)
            Action.MERGE -> null
            else -> text("plot-value", "max" to action.maximum(s))
        }
        val submit = button("review", text("plot-next")) { click ->
            if (!fresh(player, s, action)) return@button stale(player)
            val entered = click.text(VALUE).orEmpty().trim()
            val request = when (action) {
                Action.MERGE -> {
                    val target = entered.takeIf(plotName::matches)?.let(gateway::plotMergeTarget)
                    if (target == null || target.id == s.land.id || !plotName.matches(target.name))
                        return@button form(player, s, action, "plot-bad-target")
                    Request(action, merge = target)
                }
                Action.HEIGHT -> {
                    val min = entered.toIntOrNull()
                    val max = click.text(UPPER)?.trim()?.toIntOrNull()
                    if (current == null || min == null || max == null || min !in s.heights.first..current.first ||
                        max !in current.last..s.heights.last || min..max == current)
                        return@button form(player, s, action, "management-invalid")
                    Request(action, heights = min..max)
                }
                else -> {
                    val n = entered.toIntOrNull()
                    if (n == null || n !in 1..action.maximum(s)) return@button form(player, s, action, "management-invalid")
                    Request(action, n = n)
                }
            }
            review(player, s, request)
        }
        show(player, PaperDialogScreen(text("plot-title", "land" to s.land.name),
            body = summary(s) + listOfNotNull(hint, error?.let { text(it) }).map { PaperDialogBody(it) },
            inputs = inputs, buttons = listOf(submit), exitButton = back(), id = "lands.plots-${action.id}"))
    }

    // Native unclaim by radius or selection may act on several lands where the player has rights.
    // Pin the exact affected chunks, rejecting a different settlement even for a shared owner.
    private fun affected(player: Player, s: LandsPlotSnapshot, request: Request, preview: Boolean = false): Set<Long>? {
        val xs: IntRange
        val zs: IntRange
        when (request.action) {
            Action.UNCLAIM_RADIUS, Action.CLAIM_RADIUS -> {
                xs = s.x - request.n..s.x + request.n
                zs = s.z - request.n..s.z + request.n
            }
            Action.UNCLAIM_SELECTION, Action.CLAIM_SELECTION -> {
                val a = s.selection?.first ?: return null
                val b = s.selection.second ?: return null
                // Lands 8.9.6 excludes the lower X/Z edges before converting blocks to chunks.
                xs = ((minOf(a.x, b.x) + 1) shr 4)..(maxOf(a.x, b.x) shr 4)
                zs = ((minOf(a.z, b.z) + 1) shr 4)..(maxOf(a.z, b.z) shr 4)
            }
            else -> return emptySet()
        }
        // Avoid unbounded main-thread scans even for actors with unlimited selection permissions.
        if ((xs.last - xs.first + 1L) * (zs.last - zs.first + 1L) > MAX_SCAN) {
            if (preview) player.sendMessage(text("plot-large", "limit" to MAX_SCAN))
            return null
        }
        val taking = request.action == Action.CLAIM_RADIUS || request.action == Action.CLAIM_SELECTION
        val result = mutableSetOf<Long>()
        for (x in xs) for (z in zs) {
            val owner = gateway.plotOwner(player, x, z)
            if (owner != null && owner != s.land.id && !taking) {
                if (preview) player.sendMessage(text("plot-other"))
                return null
            }
            if (taking && owner == null || !taking && owner == s.land.id)
                result += (x.toLong() shl 32) or (z.toLong() and 0xffffffffL)
        }
        if (result.isEmpty() && preview) player.sendMessage(text("plot-other"))
        return result.takeIf { it.isNotEmpty() }
    }

    private fun review(player: Player, s: LandsPlotSnapshot, request: Request) {
        val pinnedChunks = affected(player, s, request, preview = true) ?: return open(player)
        val action = request.action
        val typed = action == Action.ALL
        val stopping = action.stopping(s)
        val values = arrayOf("n" to request.n, "size" to (2 * request.n + 1), "min" to request.heights?.first,
            "max" to request.heights?.last, "count" to s.land.chunks, "target" to request.merge?.name,
            "land" to s.land.name, "dir" to DIRECTIONS[s.facing])
        val body = summary(s) + buildList {
            val note = if (stopping && action != Action.FULL) "plot-auto-stop-note" else "plot-${action.id}-note"
            add(PaperDialogBody(text(note, *values)))
            if (pinnedChunks.isNotEmpty()) add(PaperDialogBody(text("plot-count", "count" to pinnedChunks.size)))
            if (!stopping && action.command.startsWith("claim") && action != Action.MERGE) add(PaperDialogBody(text("plot-pay")))
            if (typed) add(PaperDialogBody(text("confirm-type-name", "land" to s.land.name)))
        }
        val input = if (typed) listOf(PaperDialogTextInput(VALUE, text("name-input"), maxLength = 64)) else emptyList()
        val label = if (stopping) "plot-${action.id}-stop" else "plot-${action.id}-confirm"
        val confirm = button("confirm", text(label, *values), width = 240) { click ->
            if (!fresh(player, s, action) || pinnedChunks != affected(player, s, request) ||
                request.merge?.let { gateway.plotMergeTarget(it.name) != it } == true) return@button stale(player)
            if (typed && click.text(VALUE) != s.land.name) {
                player.sendMessage(text("confirm-name-mismatch"))
                return@button review(player, s, request)
            }
            ArcMenus.closeDialog(player)
            if (!gateway.execute(player, request.command(s))) player.sendMessage(text("action-failed"))
        }
        show(player, PaperDialogScreen(text("plot-check", "land" to s.land.name), body = body, inputs = input,
            buttons = listOf(confirm), exitButton = back(), id = "lands.plots-confirm"))
    }

    private fun stale(player: Player) {
        player.sendMessage(text("plot-changed"))
        open(player)
    }

    private fun summary(s: LandsPlotSnapshot): List<PaperDialogBody> {
        val lines = mutableListOf(text("plot-position", "world" to s.worldName, "x" to s.x, "z" to s.z))
        val a = s.selection?.first
        val b = s.selection?.second
        if (a != null && b != null) lines += text("plot-points", "first" to "${a.x}, ${a.y}, ${a.z}",
            "second" to "${b.x}, ${b.y}, ${b.z}")
        return listOf(DialogTables.filledBody(lines.map { listOf(it) }, null, 360, listOf(1)))
    }

    private fun text(key: String, vararg values: Pair<String, Any?>): Component = MiniMessage.miniMessage()
        .deserialize(settings.text(key), *values.map { (name, value) ->
            Placeholder.component(name, Component.text(value?.toString().orEmpty()))
        }.toTypedArray()).decoration(TextDecoration.ITALIC, false)

    private fun button(id: String, label: Component, width: Int = 180, action: (PaperDialogClickContext) -> Unit) =
        PaperDialogButton(PaperDialogActionId.of(id), label, width = width, onClick = { action(it) })

    private fun back() = button("back", text("back-label"), width = 200) {}

    private fun show(player: Player, screen: PaperDialogScreen, reopen: (() -> Unit)? = null) =
        ArcMenus.openDialog(player, screen, reopen = reopen)

    private companion object {
        const val SCAN_WIDTH = 32
        const val MAX_SCAN = SCAN_WIDTH * SCAN_WIDTH
        val VALUE = PaperDialogInputId.of("value")
        val UPPER = PaperDialogInputId.of("upper")
        val DIRECTIONS = listOf("↓", "↙", "←", "↖", "↑", "↗", "→", "↘")
    }
}
