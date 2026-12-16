package ru.arc.landsui

import net.kyori.adventure.text.Component
import net.kyori.adventure.text.format.TextColor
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
import java.text.DecimalFormat

/** Native menu pages; the gateway resolves the target and authorizes every click again. */
internal class LandsManagementMenus(
    private val settings: LandsUiSettings,
    private val gateway: LandsUiGateway,
    private val openRoot: (Player) -> Unit,
    private val claimBlockButton: (Player) -> PaperDialogButton,
) {
    fun execute(player: Player, context: LandsUiContext, change: LandsUiChange) =
        apply(player, context, change) { open(player, context) }

    fun openPanelAction(player: Player, context: LandsUiContext, action: LandsUiPanelAction) {
        when (action) {
            LandsUiPanelAction.ADD_MEMBER -> openAddMember(player, context)
            LandsUiPanelAction.MEMBERS -> openMembers(player, context)
            LandsUiPanelAction.RULES -> openRules(player, context)
            LandsUiPanelAction.TERRITORY -> openTerritory(player, context)
            LandsUiPanelAction.SETTINGS -> openSettings(player, context)
            LandsUiPanelAction.OVERVIEW -> open(player, context)
        }
    }

    fun openDestination(player: Player, context: LandsUiContext, destination: LandsUiDestination) {
        when (destination) {
            LandsUiDestination.OVERVIEW -> open(player, context)
            LandsUiDestination.ADD_MEMBER -> openAddMember(player, context)
            LandsUiDestination.MEMBERS -> openMembers(player, context)
            LandsUiDestination.RULES -> openRules(player, context)
            LandsUiDestination.ROLES -> openRoles(player, context)
            LandsUiDestination.ENVIRONMENT -> openEnvironment(player, context)
            LandsUiDestination.TERRITORY -> openTerritory(player, context)
            LandsUiDestination.SETTINGS -> openSettings(player, context)
            LandsUiDestination.RENAME -> openEditText(player, context, false)
            LandsUiDestination.DESCRIPTION -> openEditText(player, context, true)
            LandsUiDestination.LEAVE -> openLeave(player, context)
            LandsUiDestination.DELETE -> openDelete(player, context)
            LandsUiDestination.AREAS -> openAreas(player, context)
            LandsUiDestination.ROOT, LandsUiDestination.CURRENT, LandsUiDestination.INVITES,
            LandsUiDestination.CREATE, LandsUiDestination.GUIDE -> openRoot(player)
        }
    }

    fun openCurrent(player: Player, landId: String): Unit =
        withView(player, LandsUiContext(landId, LandsUiAccess.CURRENT)) { view ->
            // Retain the actual subarea while resolving the member's existing authority.
            if (gateway.land(player, landId) == null) showOverview(player, view)
            else open(player, view.context.copy(access = LandsUiAccess.MEMBER))
        }

    fun open(player: Player, context: LandsUiContext): Unit = withView(player, context) { view ->
        showOverview(player, view)
    }

    private fun showOverview(player: Player, view: LandsUiManagementView) {
        val context = view.context
        val land = view.land
        val rows = listOf(
            text("table-owner-label") to value(gateway.playerName(land.ownerId) ?: land.ownerId.toString()),
            text("table-role-label") to value(view.viewerRole),
            text("table-area-label") to value(view.areaName),
            text("table-territory-label") to if (context.access == LandsUiAccess.CURRENT)
                text("inspect-chunks", "chunks" to land.chunks.toString())
            else text("table-territory-value", "used" to land.chunks.toString(), "maximum" to land.maxChunks.toString()),
            text("table-members-label") to text("management-member-count",
                "count" to view.members.size.toString(), "online" to view.members.count { it.online }.toString()),
        ) + if (context.access == LandsUiAccess.CURRENT) emptyList() else listOf(
            text("table-balance-label") to text("table-coins-value", "value" to DecimalFormat("#,##0.##").format(land.balance)),
        ) + if (context.access != LandsUiAccess.MEMBER) emptyList() else listOf(
            text("table-expansion-label") to text(if (land.selected) "expansion-selected" else "expansion-not-selected"),
        )
        val buttons = buildList {
            add(button("members", "members-label") { openMembers(player, context) })
            if (LandsUiPermission.TRUST in view.permissions) {
                add(button("add_member", "add-member-label") { openAddMember(player, context) })
            }
            add(button("rules", "rules-label") { openRules(player, context) })
            add(button("roles", "roles-label") { openRoles(player, context) })
            add(button("territory", "territory-label") { openTerritory(player, context) })
            if (context.access != LandsUiAccess.CURRENT) {
                add(button("areas", "areas-label") { openAreas(player, context) })
            }
            if (LandsUiPermission.SPAWN in view.permissions) {
                add(actionButton(player, context, "spawn", "spawn-label", LandsUiChange.Spawn))
            }
            if (context.access != LandsUiAccess.CURRENT && view.permissions.any { it in SETTINGS_PERMISSIONS }) {
                add(button("settings", "management-settings-label") { openSettings(player, context) })
            }
            if (LandsUiPermission.NATIVE_MENU in view.permissions) {
                add(actionButton(player, context, "native_menu", "native-management-label", LandsUiChange.NativeMenu))
            }
            if (context.access == LandsUiAccess.MEMBER && !land.selected && player.hasPermission("lands.command.edit")) {
                add(button("select", "select-for-expansion-label") {
                    if (!player.hasPermission("lands.command.edit") || !gateway.select(player, land.id)) {
                        player.sendMessage(text("land-gone"))
                        openRoot(player)
                    } else {
                        player.sendMessage(text("selected-for-expansion", "land" to land.name))
                        open(player, context)
                    }
                })
            }
            add(claimBlockButton(player))
            if (context.access != LandsUiAccess.ADMIN && player.hasPermission(ADMIN_PERMISSION)) add(button("admin", "admin-panel-label") {
                withView(player, context) { open(player, it.context.copy(access = LandsUiAccess.ADMIN)) }
            })
        }
        show(player, PaperDialogScreen(
            id = when (context.access) {
                LandsUiAccess.MEMBER -> if (view.isSubarea) "lands.area-details" else "lands.details"
                LandsUiAccess.CURRENT -> "lands.inspect"
                LandsUiAccess.ADMIN -> if (view.isSubarea) "lands.area-admin" else "lands.admin"
            },
            title = text(if (context.access == LandsUiAccess.ADMIN) "admin-title" else "details-title", "land" to land.name),
            body = listOf(DialogTables.filledBody(rows.map { (label, value) -> listOf(label, value) },
                headers = null, width = 360, columnWeights = listOf(2, 3))) +
                listOfNotNull(view.description.takeIf { it.isNotBlank() }?.let {
                    PaperDialogBody(text("management-description", "description" to it), width = 460)
                }) + if (context.access == LandsUiAccess.ADMIN) listOf(PaperDialogBody(text("admin-body"))) else emptyList(),
            buttons = buttons,
            exitButton = back { openRoot(player) },
            columns = 2,
        )) { open(player, context) }
    }

    private fun openMembers(player: Player, context: LandsUiContext, page: Int = 0, assigning: Boolean = false): Unit = withView(player, context) { view ->
        val members = view.members.filter { !assigning || it.assignableRoleIds.isNotEmpty() }
            .sortedWith(compareByDescending<LandsUiMember> { it.owner }
            .thenByDescending { it.online }.thenBy(String.CASE_INSENSITIVE_ORDER) { it.name })
        if (assigning && members.isEmpty()) return@withView openRoles(player, context)
        val paging = page(members, page)
        show(player, PaperDialogScreen(
            id = if (assigning) "lands.assign-member" else "lands.members",
            title = if (assigning) text("assign-member-title", "area" to view.areaName) else text("members-title", "land" to view.land.name),
            body = listOf(PaperDialogBody(text(if (assigning) "assign-member-body" else "management-members-body", "area" to view.areaName,
                "members" to members.size.toString(), "online" to members.count { it.online }.toString(),
                "page" to (paging.index + 1).toString(), "pages" to paging.pages.toString()))),
            buttons = paging.items.mapIndexed { index, member ->
                button("member_$index", text("management-member-label", "player" to member.name,
                    "role" to member.role, "status" to settings.text(if (member.online) "status-online" else "status-offline"))) {
                    if (assigning) openAssignRole(player, context, member.id, paging.index, true)
                    else openMember(player, context, member.id, paging.index)
                }
            } + pagination(paging) { openMembers(player, context, it, assigning) } +
                if (!assigning && LandsUiPermission.TRUST in view.permissions) listOf(button("add_member", "add-member-label") {
                    openAddMember(player, context)
                }) else emptyList(),
            exitButton = back { if (assigning) openRoles(player, context) else open(player, context) }, columns = 2,
        )) { openMembers(player, context, paging.index, assigning) }
    }

    private fun openMember(player: Player, context: LandsUiContext, memberId: UUID, page: Int = 0): Unit = withView(player, context) { view ->
        val member = view.members.firstOrNull { it.id == memberId } ?: return@withView openMembers(player, context, page)
        show(player, PaperDialogScreen(
            id = "lands.member",
            title = text("member-title", "player" to member.name),
            body = listOf(PaperDialogBody(text("member-body", "player" to member.name, "role" to member.role,
                "status" to settings.text(if (member.online) "status-online" else "status-offline"),
                "land" to view.land.name, "area" to view.areaName))),
            buttons = buildList {
                if (member.assignableRoleIds.isNotEmpty()) add(button("role", "assign-role-label") {
                    openAssignRole(player, context, memberId, page)
                })
                if (member.removable) add(button("remove", "remove-member-label") {
                    confirm(player, context, "remove", text("remove-title"),
                        text(if (view.isSubarea) "remove-area-body" else "remove-body",
                            "land" to view.land.name, "area" to view.areaName, "player" to member.name),
                        text("remove-confirm-label", "player" to member.name), LandsUiChange.Remove(memberId),
                        backTo = { openMember(player, context, memberId, page) })
                })
                if (!member.owner && LandsUiPermission.TRANSFER in view.permissions) add(button("transfer", "transfer-label") {
                    confirm(player, context, "transfer", text("transfer-title"),
                        text("transfer-body", "land" to view.land.name, "player" to member.name),
                        text("transfer-confirm"), LandsUiChange.Transfer(memberId, view.land.ownerId),
                        backTo = { openMember(player, context, memberId, page) }, typedName = view.land.name)
                })
            },
            exitButton = back { openMembers(player, context, page) }, columns = 2,
        )) { openMember(player, context, memberId, page) }
    }

    private fun openAssignRole(player: Player, context: LandsUiContext, memberId: UUID, page: Int, fromRoles: Boolean = false): Unit = withView(player, context) { view ->
        val member = view.members.firstOrNull { it.id == memberId && it.assignableRoleIds.isNotEmpty() }
            ?: return@withView openMembers(player, context, page, fromRoles)
        val backTo = {
            if (fromRoles) openMembers(player, context, page, true) else openMember(player, context, memberId, page)
        }
        show(player, PaperDialogScreen(
            id = "lands.assign-role", title = text("assign-role-title", "player" to member.name),
            body = listOf(PaperDialogBody(text("assign-role-body", "role" to member.role, "area" to view.areaName))),
            buttons = view.roles.filter { it.id in member.assignableRoleIds }.mapIndexed { index, role ->
                actionButton(player, context, "role_$index", text("assign-role-entry", "role" to role.name),
                    LandsUiChange.AssignRole(memberId, role.id, member.roleId), backTo)
            }, exitButton = back(backTo), columns = 2,
        )) { openAssignRole(player, context, memberId, page, fromRoles) }
    }

    fun openAddMember(player: Player, context: LandsUiContext, page: Int = 0): Unit = withView(player, context) { view ->
        if (LandsUiPermission.TRUST !in view.permissions) return@withView denied(player, context)
        val candidates = LandsUiPlanner.addablePlayers(player.uniqueId,
            view.land.copy(memberIds = view.members.mapTo(linkedSetOf()) { it.id }), gateway.onlinePlayers())
        val paging = page(candidates, page)
        show(player, PaperDialogScreen(
            id = "lands.add", title = text("add-title", "land" to view.land.name),
            body = listOf(PaperDialogBody(text("add-body", "limit" to settings.maxListedPlayers.toString(),
                "page" to (paging.index + 1).toString(), "pages" to paging.pages.toString()))),
            inputs = listOf(PaperDialogTextInput(INPUT, text("player-input"), maxLength = 16)),
            buttons = listOf(inputButton("add_submit", "add-submit-label") { click ->
                val name = click.text(INPUT).orEmpty().trim()
                if (runCatching { LandsUiCommands.member(name) }.isFailure) {
                    player.sendMessage(text("invalid-player")); openAddMember(player, context, paging.index)
                } else apply(player, context, LandsUiChange.Trust(name)) { openMembers(player, context) }
            }) + paging.items.mapIndexed { index, candidate ->
                actionButton(player, context, "candidate_$index", text("candidate-label", "player" to candidate.name),
                    LandsUiChange.Trust(candidate.name)) { openMembers(player, context) }
            } + pagination(paging) { openAddMember(player, context, it) },
            exitButton = back { openMembers(player, context) }, columns = 2,
        )) { openAddMember(player, context, paging.index) }
    }

    private fun openRules(player: Player, context: LandsUiContext): Unit = withView(player, context) { view ->
        show(player, PaperDialogScreen(
            id = "lands.rules", title = text("rules-title", "area" to view.areaName),
            body = listOf(PaperDialogBody(text("rules-body", "role" to view.viewerRole))) +
                rulesTable(view.effectiveRules),
            buttons = listOf(button("roles", "roles-label") { openRoles(player, context) },
                button("environment", "environment-label") { openEnvironment(player, context) }),
            exitButton = back { open(player, context) }, columns = 2,
        )) { openRules(player, context) }
    }

    private fun openRoles(player: Player, context: LandsUiContext): Unit = withView(player, context) { view ->
        show(player, PaperDialogScreen(
            id = "lands.roles", title = text("roles-title", "area" to view.areaName),
            body = listOf(PaperDialogBody(text("roles-body"))),
            buttons = buildList {
                if (LandsUiPermission.CREATE_ROLE in view.permissions) {
                    add(actionButton(player, context, "create_role", text("create-role-label"), LandsUiChange.NativeRoles) {
                        openRoles(player, context)
                    }.copy(tooltip = text("create-role-tooltip", "area" to view.areaName)))
                }
                if (view.members.any { it.assignableRoleIds.isNotEmpty() }) {
                    add(button("assign_role", "assign-role-label") { openMembers(player, context, assigning = true) })
                }
            } + view.roles.mapIndexed { index, role ->
                button("role_$index", text(if (role.visitor) "visitor-role-entry" else "role-entry", "role" to role.name)) {
                    openRole(player, context, role.id)
                }
            }, exitButton = back { open(player, context) }, columns = 2,
        )) { openRoles(player, context) }
    }

    private fun openRole(player: Player, context: LandsUiContext, roleId: String): Unit = withView(player, context) { view ->
        val role = view.roles.firstOrNull { it.id == roleId } ?: return@withView openRoles(player, context)
        val rules = gateway.roleRules(player, context, roleId)
        show(player, PaperDialogScreen(
            id = "lands.role", title = text("role-title", "role" to role.name),
            body = listOf(PaperDialogBody(text(if (rules.any { it.editable }) "role-body" else "role-readonly-body", "area" to view.areaName))) +
                rulesTable(rules.filterNot { it.editable }),
            buttons = rules.filter { it.editable }.mapIndexed { index, rule ->
                button("flag_$index", ruleText(rule)) {
                    apply(player, context, LandsUiChange.RoleFlag(roleId, rule.key, rule.enabled)) { openRole(player, context, roleId) }
                }
            },
            exitButton = back { openRoles(player, context) }, columns = 2,
        )) { openRole(player, context, roleId) }
    }

    private fun openEnvironment(player: Player, context: LandsUiContext): Unit = withView(player, context) { view ->
        show(player, PaperDialogScreen(
            id = "lands.environment", title = text("environment-title", "area" to view.areaName),
            body = listOf(PaperDialogBody(text("environment-body"))) +
                rulesTable(view.naturalRules.filterNot { it.editable }),
            buttons = view.naturalRules.filter { it.editable }.mapIndexed { index, rule ->
                button("flag_$index", ruleText(rule)) {
                    apply(player, context, LandsUiChange.NaturalFlag(rule.key, rule.enabled)) { openEnvironment(player, context) }
                }
            }, exitButton = back { openRules(player, context) }, columns = 2,
        )) { openEnvironment(player, context) }
    }

    private fun openTerritory(player: Player, context: LandsUiContext): Unit = withView(player, context) { view ->
        show(player, PaperDialogScreen(
            id = "lands.territory", title = text("territory-title", "land" to view.land.name),
            body = listOf(PaperDialogBody(text("management-territory-body", "area" to view.areaName,
                "chunks" to view.land.chunks.toString(), "max_chunks" to view.land.maxChunks.toString()))),
            buttons = buildList {
                if (LandsUiPermission.CLAIM in view.permissions) add(actionButton(player, context, "claim", "claim-label", LandsUiChange.Claim))
                if (LandsUiPermission.UNCLAIM in view.permissions && view.currentClaim != null) add(button("unclaim", "unclaim-label") {
                    openUnclaim(player, context)
                })
                if (LandsUiPermission.SET_SPAWN in view.permissions) add(button("setspawn", "setspawn-label") {
                    confirm(player, context, "setspawn", text("setspawn-label"),
                        text("setspawn-confirm-body", "land" to view.land.name), text("save-label"), LandsUiChange.SetSpawn,
                        backTo = { openTerritory(player, context) })
                })
                if (LandsUiPermission.CLAIM in view.permissions) add(button("mainblock", "mainblock-label") {
                    show(player, PaperDialogScreen(id = "lands.mainblock", title = text("mainblock-title", "land" to view.land.name),
                        body = listOf(DialogTables.framedBody(text("mainblock-body"), DialogTables.Frame.COMMON, width = 400)),
                        buttons = listOf(claimBlockButton(player)),
                        exitButton = back { openTerritory(player, context) }))
                })
            }, exitButton = back { open(player, context) }, columns = 2,
        )) { openTerritory(player, context) }
    }

    private fun openUnclaim(player: Player, context: LandsUiContext): Unit = withView(player, context) { view ->
        val claim = view.currentClaim
        if (claim == null || claim.landId != view.land.id) {
            player.sendMessage(text("unclaim-no-claim")); return@withView openTerritory(player, context)
        }
        confirm(player, context, "unclaim", text("unclaim-title", "land" to view.land.name),
            text("unclaim-body", "land" to view.land.name, "chunk_x" to claim.chunkX.toString(), "chunk_z" to claim.chunkZ.toString()),
            text("unclaim-confirm-label"), LandsUiChange.Unclaim(claim), backTo = { openTerritory(player, context) })
    }

    private fun openSettings(player: Player, context: LandsUiContext): Unit = withView(player, context) { view ->
        if (context.access == LandsUiAccess.CURRENT || view.permissions.none { it in SETTINGS_PERMISSIONS }) {
            return@withView denied(player, context)
        }
        show(player, PaperDialogScreen(
            id = "lands.settings", title = text("management-settings-title", "land" to view.land.name),
            body = listOf(PaperDialogBody(text("management-settings-body"))),
            buttons = buildList {
                if (LandsUiPermission.RENAME in view.permissions) add(button("rename", "rename-label") { openEditText(player, context, false) })
                if (LandsUiPermission.DESCRIPTION in view.permissions) add(button("description", "description-label") { openEditText(player, context, true) })
                if (LandsUiPermission.TRANSFER in view.permissions) add(button("transfer", "transfer-label") { openMembers(player, context) })
                if (LandsUiPermission.LEAVE in view.permissions) add(button("leave", "leave-label") { openLeave(player, context) })
                if (LandsUiPermission.DELETE in view.permissions) add(button("delete", "delete-label") { openDelete(player, context) })
            }, exitButton = back { open(player, context) }, columns = 2,
        )) { openSettings(player, context) }
    }

    private fun openLeave(player: Player, context: LandsUiContext): Unit = withView(player, context) { view ->
        if (LandsUiPermission.LEAVE !in view.permissions) return@withView denied(player, context)
        confirm(player, context, "leave", text("leave-label"), text("leave-body", "land" to view.land.name),
            text("leave-confirm"), LandsUiChange.Leave, backTo = { openSettings(player, context) })
    }

    private fun openDelete(player: Player, context: LandsUiContext): Unit = withView(player, context) { view ->
        if (LandsUiPermission.DELETE !in view.permissions) return@withView denied(player, context)
        confirm(player, context, "delete", text("danger-title", "land" to view.land.name),
            text("danger-body", "land" to view.land.name), text("delete-confirm-label"),
            LandsUiChange.Delete(view.land.ownerId), backTo = { openSettings(player, context) }, typedName = view.land.name)
    }

    private fun openAreas(player: Player, context: LandsUiContext, requestedPage: Int = 0): Unit = withView(player, context) { view ->
        val paging = page(view.areas, requestedPage)
        show(player, PaperDialogScreen(
            id = "lands.areas", title = text("region-list-title", "land" to view.land.name),
            body = listOf(PaperDialogBody(text("management-areas-body"))),
            buttons = buildList {
                if (LandsUiPermission.CREATE_REGION in view.permissions) {
                    add(actionButton(player, context, "create_region", text("create-region-label"), LandsUiChange.RegionTool) {
                        openAreas(player, context, paging.index)
                    }.copy(tooltip = text("create-region-tooltip", "land" to view.land.name)))
                }
            } + paging.items.mapIndexed { index, area ->
                button("area_$index", text(if (area.main) "main-area-entry" else "region-entry", "area" to area.name)) {
                    open(player, context.copy(areaId = area.id))
                }
            } + pagination(paging) { openAreas(player, context, it) },
            exitButton = back { open(player, context) }, columns = 2,
        )) { openAreas(player, context, paging.index) }
    }

    private fun openEditText(player: Player, context: LandsUiContext, description: Boolean): Unit = withView(player, context) { view ->
        val permission = if (description) LandsUiPermission.DESCRIPTION else LandsUiPermission.RENAME
        if (permission !in view.permissions) return@withView denied(player, context)
        val maxLength = if (description) 160 else 24
        show(player, PaperDialogScreen(
            id = if (description) "lands.description" else "lands.rename",
            title = text(if (description) "description-title" else "rename-title", "land" to view.land.name),
            body = listOf(PaperDialogBody(text(if (description) "description-body" else "rename-body"))),
            inputs = listOf(PaperDialogTextInput(INPUT, text(if (description) "description-input" else "name-input"),
                initial = (if (description) view.description else view.land.name).take(maxLength), maxLength = maxLength)),
            buttons = listOf(inputButton("save", "save-label") { click ->
                val entered = click.text(INPUT).orEmpty().trim()
                if (!description && runCatching { LandsUiCommands.landName(entered) }.isFailure) {
                    player.sendMessage(text("invalid-name")); openEditText(player, context, false)
                } else apply(player, context, if (description) LandsUiChange.Description(entered) else LandsUiChange.Rename(entered)) {
                    openSettings(player, context)
                }
            }), exitButton = back { openSettings(player, context) },
        )) { openEditText(player, context, description) }
    }

    fun openSearch(player: Player, query: String = "", page: Int = 0) {
        if (!player.hasPermission(ADMIN_PERMISSION)) {
            player.sendMessage(text("admin-denied")); return openRoot(player)
        }
        val results = if (query.isBlank()) emptyList() else gateway.searchLands(player, query)
        val paging = page(results, page)
        show(player, PaperDialogScreen(
            id = "lands.search", title = text("admin-search-title"),
            body = listOf(PaperDialogBody(text("admin-search-body"))) + if (query.isBlank()) emptyList() else
                listOf(PaperDialogBody(text("admin-search-results", "count" to results.size.toString(),
                    "page" to (paging.index + 1).toString(), "pages" to paging.pages.toString()))),
            inputs = listOf(PaperDialogTextInput(INPUT, text("admin-search-input"), initial = query.take(64), maxLength = 64)),
            buttons = listOf(inputButton("search", "search-submit", close = false) {
                openSearch(player, it.text(INPUT).orEmpty().trim().take(64))
            }) + paging.items.mapIndexed { index, land ->
                button("result_$index", text("admin-search-entry", "land" to land.name,
                    "owner" to (gateway.playerName(land.ownerId) ?: land.ownerId.toString()))) {
                    open(player, LandsUiContext(land.id, LandsUiAccess.ADMIN))
                }
            } + pagination(paging) { openSearch(player, query, it) },
            exitButton = back { openRoot(player) }, columns = 2,
        )) { openSearch(player, query, paging.index) }
    }

    private fun confirm(
        player: Player, context: LandsUiContext, id: String, title: Component, body: Component, label: Component,
        change: LandsUiChange, backTo: () -> Unit, typedName: String? = null,
    ): Unit = withView(player, context) {
        show(player, PaperDialogScreen(
            id = "lands.confirm-$id", title = title,
            body = listOf(PaperDialogBody(body)) + listOfNotNull(typedName?.let { PaperDialogBody(text("confirm-type-name", "land" to it)) }),
            inputs = if (typedName == null) emptyList() else listOf(PaperDialogTextInput(INPUT, text("name-input"), maxLength = 64)),
            buttons = listOf(inputButton("confirm", label) { click ->
                if (typedName != null && click.text(INPUT).orEmpty().trim() != typedName) {
                    player.sendMessage(text("confirm-name-mismatch"))
                    confirm(player, context, id, title, body, label, change, backTo, typedName)
                } else apply(player, context, change) { open(player, context) }
            }), exitButton = back(backTo),
        )) { confirm(player, context, id, title, body, label, change, backTo, typedName) }
    }

    private fun apply(player: Player, context: LandsUiContext, change: LandsUiChange, refresh: () -> Unit) {
        when (val result = gateway.change(player, context, change)) {
            LandsUiChangeResult.APPLIED -> { player.sendMessage(text("management-saved")); refresh() }
            LandsUiChangeResult.DISPATCHED -> Unit // Lands reports the actual command result to the player.
            else -> {
                player.sendMessage(text(when (result) {
                    LandsUiChangeResult.DENIED -> "management-denied"
                    LandsUiChangeResult.NOT_FOUND -> "land-gone"
                    LandsUiChangeResult.STALE -> "management-stale"
                    LandsUiChangeResult.INVALID -> "management-invalid"
                    LandsUiChangeResult.ACTIVE_SELECTION -> "unclaim-selection-active"
                    else -> "action-failed"
                }))
                refresh()
            }
        }
    }

    private fun withView(player: Player, context: LandsUiContext, action: (LandsUiManagementView) -> Unit) {
        val view = gateway.managementView(player, context)
        if (view == null) {
            player.sendMessage(text(if (context.access == LandsUiAccess.CURRENT) "inspect-moved" else "land-gone"))
            openRoot(player)
        } else action(view)
    }

    private fun denied(player: Player, context: LandsUiContext) {
        player.sendMessage(text("management-denied")); open(player, context)
    }

    private fun ruleText(rule: LandsUiRule): Component = if (rule.key == "arc_no_pvp") {
        text(if (rule.enabled) "pvp-denied" else "pvp-allowed")
    } else text(if (rule.enabled) "rule-enabled" else "rule-disabled", "rule" to settings.text("rule-${rule.key}"))

    private fun rulesTable(rules: List<LandsUiRule>): List<PaperDialogBody> =
        if (rules.isEmpty()) emptyList() else listOf(DialogTables.body(
            rows = rules.map {
                text("rule-${it.key}").colorIfAbsent(TextColor.color(0xe8dfd2)) to
                    text(if (if (it.key == "arc_no_pvp") !it.enabled else it.enabled) "rules-allowed" else "rules-denied")
            },
            headers = text("rules-action-heading") to text("rules-access-heading"),
            frame = DialogTables.Frame.LEGENDARY,
            width = 320,
            columns = DialogTables.Columns.LABEL_WIDE,
        ))

    private fun actionButton(player: Player, context: LandsUiContext, id: String, label: String, change: LandsUiChange): PaperDialogButton =
        actionButton(player, context, id, text(label), change) { open(player, context) }

    private fun actionButton(player: Player, context: LandsUiContext, id: String, label: Component,
        change: LandsUiChange, refresh: () -> Unit): PaperDialogButton =
        button(id, label) { apply(player, context, change, refresh) }.copy(closeDialogBeforeAction = true)

    private fun <T> page(items: List<T>, requested: Int): Page<T> {
        val pages = ((items.size + settings.maxListedPlayers - 1) / settings.maxListedPlayers).coerceAtLeast(1)
        val index = requested.coerceIn(0, pages - 1)
        return Page(items.drop(index * settings.maxListedPlayers).take(settings.maxListedPlayers), index, pages)
    }

    private fun pagination(page: Page<*>, open: (Int) -> Unit): List<PaperDialogButton> = buildList {
        if (page.index > 0) add(button("previous", "previous-page") { open(page.index - 1) })
        if (page.index + 1 < page.pages) add(button("next", "next-page") { open(page.index + 1) })
    }

    private fun inputButton(id: String, label: String, close: Boolean = true, action: (PaperDialogClickContext) -> Unit) =
        inputButton(id, text(label), close, action)

    private fun inputButton(id: String, label: Component, close: Boolean = true, action: (PaperDialogClickContext) -> Unit) =
        PaperDialogButton(PaperDialogActionId.of(id), label, width = 230, closeDialogBeforeAction = close, onClick = { action(it) })

    private fun button(id: String, label: String, action: () -> Unit) = button(id, text(label), action)
    private fun button(id: String, label: Component, action: () -> Unit) = inputButton(id, label, close = false) { action() }
    private fun back(action: () -> Unit) = button("back", "back-label", action).copy(width = 200)
    private fun value(value: String) = text("inspect-value", "value" to value)

    private fun show(player: Player, screen: PaperDialogScreen, reopen: (() -> Unit)? = null) =
        ArcMenus.openDialog(player, screen,
            closeButton = button("close", "close-label") {}.copy(width = 200, closeDialogBeforeAction = true), reopen = reopen)

    private fun text(key: String, vararg values: Pair<String, String>): Component = MiniMessage.miniMessage()
        .deserialize(settings.text(key), *values.map { (name, value) -> Placeholder.component(name, Component.text(value)) }.toTypedArray())
        .decoration(TextDecoration.ITALIC, false)

    private data class Page<T>(val items: List<T>, val index: Int, val pages: Int)
    companion object {
        private val INPUT = PaperDialogInputId.of("value")
        private const val ADMIN_PERMISSION = "lands.admin.command.edit"
        private val SETTINGS_PERMISSIONS = setOf(
            LandsUiPermission.RENAME, LandsUiPermission.DESCRIPTION, LandsUiPermission.TRANSFER,
            LandsUiPermission.LEAVE, LandsUiPermission.DELETE,
        )
    }
}
