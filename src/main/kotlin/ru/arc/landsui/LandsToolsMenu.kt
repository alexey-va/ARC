package ru.arc.landsui

import me.angeschossen.lands.api.land.rental.offer.types.RentedState
import me.angeschossen.lands.api.memberholder.CMDTarget
import net.kyori.adventure.text.Component
import net.kyori.adventure.text.format.TextDecoration
import net.kyori.adventure.text.minimessage.MiniMessage
import net.kyori.adventure.text.minimessage.tag.resolver.Placeholder
import org.bukkit.entity.Player
import ru.arc.gui.ArcMenus
import ru.arc.paper.menu.PaperDialogActionId
import ru.arc.paper.menu.PaperDialogBody
import ru.arc.paper.menu.PaperDialogButton
import ru.arc.paper.menu.PaperDialogClickContext
import ru.arc.paper.menu.PaperDialogInputId
import ru.arc.paper.menu.PaperDialogScreen
import ru.arc.paper.menu.PaperDialogTextInput
import java.util.UUID

/** Player entry points in Lands 8.9.6. A translated label can never supply command text. */
internal class LandsToolsMenu(
    private val settings: LandsUiSettings,
    private val gateway: LandsUiGateway,
    private val directory: LandsDirectoryMenus,
    private val openSpawnPortal: (Player, (Player) -> LandsUiChangeResult) -> LandsUiChangeResult = LandsUiModule::openSpawnPortal,
) {
    private enum class Input(val key: String) {
        PLAYER("player"), NAME("name"), TARGET("target")
    }

    private enum class Page(val selected: Boolean = false) {
        TITLE, SETTLEMENT(true), PEOPLE, BORDERS, TRAVEL, MARKET, DIPLOMACY(true);
        val id get() = name.lowercase()
    }

    private enum class Action(
        val page: Page,
        val command: String,
        val permission: String = command.replace(' ', '.'),
        val input: Input? = null,
        val confirm: Boolean = false,
        val selected: Boolean = page.selected,
        val local: Boolean = false,
    ) {
        NATIVE_MAIN(Page.TITLE, "menu main", "menu"),
        DIRECTORY(Page.TITLE, "list"),
        PREFERENCES(Page.TITLE, "menu personal preferences", "menu"),
        INVITES(Page.TITLE, "invites menu"),
        HELP(Page.TITLE, "help"),

        LEVEL(Page.SETTLEMENT, "menu land level", "menu"),
        CLAIMS(Page.SETTLEMENT, "menu land claims", "menu"),
        INBOX(Page.SETTLEMENT, "menu land inbox", "menu"),
        OPTIONS(Page.SETTLEMENT, "menu land options", "menu"),
        REQUESTS(Page.SETTLEMENT, "menu land requests", "menu"),
        AREAS(Page.SETTLEMENT, "menu land areas", "menu"),

        FIND_LAND(Page.PEOPLE, "info land", input = Input.NAME),
        FIND_PLAYER(Page.PEOPLE, "info player", input = Input.PLAYER),
        MEMBERS(Page.PEOPLE, "member menu", selected = true),
        CHAT(Page.PEOPLE, "chat", selected = true),
        BAN(Page.PEOPLE, "member ban", input = Input.PLAYER, confirm = true, selected = true),
        UNBAN(Page.PEOPLE, "member unban", input = Input.PLAYER, confirm = true, selected = true),
        TRUST(Page.PEOPLE, "member trust", input = Input.PLAYER, confirm = true, selected = true),

        NEARBY(Page.BORDERS, "view"),
        HERE(Page.BORDERS, "view here", "view"),
        STAY(Page.BORDERS, "view stay", "view"),
        DISABLE(Page.BORDERS, "view disable", "view"),

        DESTINATION(Page.TRAVEL, "spawn", input = Input.NAME),
        UNSTUCK(Page.TRAVEL, "unstuck", confirm = true),
        RANDOM(Page.TRAVEL, "rtp", confirm = true),
        CONFIRMTP(Page.TRAVEL, "confirmtp", confirm = true),

        OFFERS(Page.MARKET, "rental list"),
        RENTAL(Page.MARKET, "rental info"),
        CANCEL(Page.MARKET, "rental cancel", confirm = true, local = true),

        WAR(Page.DIPLOMACY, "war menu"),
        WAR_INFO(Page.DIPLOMACY, "war info"),
        FLAG(Page.DIPLOMACY, "war info captureflag"),
        WAR_SPAWN(Page.DIPLOMACY, "war spawn", confirm = true),
        KOTH(Page.DIPLOMACY, "war koth set", confirm = true, local = true),
        DECLARE(Page.DIPLOMACY, "war declare", input = Input.TARGET, confirm = true),
        INDEPENDENCE(Page.DIPLOMACY, "war independence", confirm = true);

        val id get() = name.lowercase()
        fun allowed(player: Player, land: LandsUiLand?) =
            (!selected || land != null) && player.hasPermission("lands.command.$permission")

        fun available(player: Player, land: LandsUiLand?, rights: LandsToolRights?, place: LandsToolPlace?): Boolean {
            if (!allowed(player, land)) return false
            if (this == CANCEL) return place?.rental != null
            if (this == RENTAL) return place?.areaId != null
            if (!selected) return true
            if (land == null || rights == null) return false
            return when (this) {
                TRUST -> rights.canInvite
                BAN, UNBAN -> rights.canBan
                WAR, WAR_INFO, FLAG, WAR_SPAWN -> rights.warId != null
                KOTH -> rights.warId != null && rights.canManageWar
                DECLARE, INDEPENDENCE -> rights.canManageWar && rights.warId == null
                else -> true
            }
        }
    }

    private data class Request(
        val action: Action, val land: LandsUiLand? = null, val rights: LandsToolRights? = null,
        val argument: String? = null, val days: Int? = null,
    ) {
        fun command() = buildString {
            append("lands ").append(action.command)
            if (argument != null) append(' ').append(CMDTarget.parseCMDName(argument))
            if (days != null) append(" all ").append(days).append('d')
        }
    }

    private fun plots(player: Player, land: LandsUiLand?) = land != null && gateway.supportsMap(player) &&
        listOf("selection", "claim", "unclaim").any { player.hasPermission("lands.command.$it") }

    fun available(player: Player, land: LandsUiLand?) = Action.entries.any { it.allowed(player, land) } || plots(player, land)

    fun open(player: Player) = page(player, Page.TITLE)

    private fun page(player: Player, page: Page) {
        val land = gateway.lands(player).singleOrNull { it.selected }
        val rights = land?.let { gateway.toolRights(player, it.id) }
        val place = gateway.toolPlace(player)
        val allowed = Action.entries.filter { it.available(player, land, rights, place) }
        val buttons = buildList {
            for (action in allowed.filter { it.page == page && it != Action.HELP }) {
                val request = if (action.selected) Request(action, land, rights) else Request(action)
                add(button(action.id, text("tools-${action.id}")) {
                    if (!fresh(player, request)) return@button stale(player)
                    when {
                        action == Action.DIRECTORY -> directory.open(player, top = false)
                        action.input != null -> form(player, request)
                        else -> review(player, request)
                    }
                })
            }
            if (page == Page.TITLE) {
                if (plots(player, land)) add(button("plots", text("tools-plots")) {
                    if (!plots(player, land) || !stillSelected(player, land)) return@button stale(player)
                    LandsPlotMenus(settings, gateway).open(player)
                })
                for (child in Page.entries.drop(1)) {
                    if (allowed.none { it.page == child }) continue
                    add(button(child.id, text("tools-${child.id}").append(Component.text(" ›"))) {
                        page(player, child)
                    })
                }
                if (Action.HELP in allowed) add(button("help", text("tools-help")) { run(player, Request(Action.HELP)) })
            }
        }
        if (buttons.isEmpty()) return stale(player)
        val info = buildList {
            if (page == Page.TITLE && land == null) add(text("tools-select"))
            if (land != null && (page.selected || page == Page.TITLE || page == Page.PEOPLE)) add(selected(land))
            if (page == Page.MARKET) add(text("tools-trade"))
        }
        show(player, page.id, text("tools-${page.id}"), info, buttons, reopen = { page(player, page) })
    }

    private fun form(player: Player, request: Request, error: String? = null) {
        val action = request.action
        val input = requireNotNull(action.input)
        val fields = buildList {
            add(PaperDialogTextInput(ARG, text("tools-${input.key}"), maxLength = if (input == Input.PLAYER) 16 else 32))
            if (action == Action.TRUST) add(PaperDialogTextInput(DAYS, text("tools-days"), maxLength = 2))
        }
        val submit = button("next", text("tools-submit")) { click ->
            if (!fresh(player, request)) return@button stale(player)
            val value = click.text(ARG).orEmpty().trim()
            val valid = if (input == Input.PLAYER) runCatching { LandsUiCommands.member(value) }.isSuccess
                else validName(value)
            if (!valid) return@button form(player, request, "tools-invalid")
            val days = if (action == Action.TRUST) click.text(DAYS)?.toIntOrNull()?.takeIf { it in 1..30 }
                ?: return@button form(player, request, "tools-bad-days") else null
            review(player, request.copy(argument = value, days = days))
        }
        show(player, "input-${action.id}", text("tools-${action.id}"),
            listOfNotNull(request.land?.let(::selected), error?.let { text(it) }), listOf(submit), fields)
    }

    private fun review(player: Player, request: Request) {
        val action = request.action
        if (!action.confirm) return run(player, request)
        val place = if (action.local) gateway.toolPlace(player) ?: return stale(player) else null
        val info = buildList {
            request.land?.let { add(selected(it)) }
            request.argument?.let { add(text("tools-argument", "value" to it)) }
            request.days?.let { add(text("tools-duration", "days" to it.toString())) }
            if (place != null) add(text("tools-place", "world" to place.worldName,
                "x" to place.x.toString(), "y" to place.y.toString(), "z" to place.z.toString()))
            if (action == Action.CANCEL) add(text("tools-contract", "area" to place?.areaName.orEmpty()))
            if (action == Action.CONFIRMTP) add(text("tools-confirmtp-hint"))
        }
        val confirm = button("confirm", text("tools-${action.id}")) {
            if (place != null) {
                val current = gateway.toolPlace(player)
                if (current != place || current.rental !== place.rental) return@button stale(player)
            }
            run(player, request)
        }
        show(player, "check-${action.id}", text("tools-check"), info, listOf(confirm))
    }

    private fun stillSelected(player: Player, expected: LandsUiLand?): Boolean {
        if (expected == null) return false
        val land = gateway.land(player, expected.id) ?: return false
        if (!land.selected || land.name != expected.name || land.ownerId != expected.ownerId) return false
        val current = gateway.commandContext(player, null) ?: return false
        return current.access == LandsUiAccess.MEMBER && current.landId == expected.id
    }

    private fun fresh(player: Player, request: Request): Boolean {
        val action = request.action
        val place = if (action.page == Page.MARKET) gateway.toolPlace(player) else null
        val rights = request.land?.let { gateway.toolRights(player, it.id) }
        if (!action.available(player, request.land, rights, place)) return false
        if (action.page == Page.DIPLOMACY && rights != request.rights) return false
        return !action.selected || stillSelected(player, request.land)
    }

    private fun validName(value: String) = NAME.matches(value) && TOKEN.matches(CMDTarget.parseCMDName(value))

    private fun run(player: Player, request: Request) {
        if (!fresh(player, request)) return stale(player)
        ArcMenus.closeDialog(player)
        val sent = if (request.action == Action.DESTINATION) {
            openSpawnPortal(player) { owner ->
                // Lands resolves foreign spawns by name without changing the player's edit land.
                when {
                    !fresh(owner, request) -> LandsUiChangeResult.DENIED
                    !validName(request.argument.orEmpty()) -> LandsUiChangeResult.INVALID
                    gateway.execute(owner, request.command()) -> LandsUiChangeResult.DISPATCHED
                    else -> LandsUiChangeResult.REJECTED
                }
            } == LandsUiChangeResult.DISPATCHED
        } else gateway.execute(player, request.command())
        if (!sent) player.sendMessage(text("action-failed"))
    }

    private fun stale(player: Player) {
        ArcMenus.closeDialog(player)
        player.sendMessage(text("tools-stale"))
    }

    private fun show(player: Player, id: String, title: Component, info: List<Component>, buttons: List<PaperDialogButton>,
        inputs: List<PaperDialogTextInput> = emptyList(), reopen: (() -> Unit)? = null) {
        val back = button("back", text("back-label")) {}.copy(width = 200)
        ArcMenus.openDialog(player, PaperDialogScreen(title, body = info.map { PaperDialogBody(it) },
            inputs = inputs, buttons = buttons, columns = minOf(buttons.size, 2), exitButton = back, id = "lands.tools-$id"),
            reopen = reopen)
    }

    private fun selected(land: LandsUiLand) = text("tools-selected", "land" to land.name)
    private fun text(key: String, vararg args: Pair<String, String>): Component = MiniMessage.miniMessage()
        .deserialize(settings.text(key), *args.map { (k, v) -> Placeholder.component(k, Component.text(v)) }.toTypedArray())
        .decoration(TextDecoration.ITALIC, false)

    private fun button(id: String, label: Component, click: (PaperDialogClickContext) -> Unit) =
        PaperDialogButton(PaperDialogActionId.of(id), label, width = LandsHomeLayout.WIDTH, onClick = { click(it) })

    private companion object {
        val ARG = PaperDialogInputId.of("argument")
        val DAYS = PaperDialogInputId.of("days")
        val NAME = Regex("[\\p{L}\\p{N}_-]+(?: [\\p{L}\\p{N}_-]+)*")
        val TOKEN = Regex("[\\p{L}\\p{N}_-]{1,32}")
    }
}

data class LandsToolRights(
    val canInvite: Boolean, val canBan: Boolean, val canManageWar: Boolean,
    val nationId: String?, val nationName: String?, val warId: String?,
)

data class LandsToolPlace(
    val world: UUID, val worldName: String, val x: Int, val y: Int, val z: Int,
    val areaId: String?, val areaName: String?, val rental: RentedState?, val rentedMinutes: Int?,
)
