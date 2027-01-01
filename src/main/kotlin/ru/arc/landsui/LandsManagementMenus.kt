package ru.arc.landsui

import net.kyori.adventure.text.Component
import net.kyori.adventure.text.format.TextColor
import net.kyori.adventure.text.format.TextDecoration
import net.kyori.adventure.text.minimessage.MiniMessage
import net.kyori.adventure.text.minimessage.tag.resolver.Placeholder
import org.bukkit.entity.Player
import ru.arc.core.LifecycleTaskScope
import ru.arc.core.whenCompleteSync
import ru.arc.gui.ArcMenus
import ru.arc.ui.ControlIcons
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
    private val tasks: LifecycleTaskScope,
    private val openRoot: (Player) -> Unit,
) {
    fun execute(player: Player, context: LandsUiContext, change: LandsUiChange) =
        apply(player, context, change) { open(player, context) }

    fun openPanelAction(player: Player, context: LandsUiContext, action: LandsUiPanelAction) {
        when (action) {
            LandsUiPanelAction.CLAIM -> openClaimRadius(player, context.landId)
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

    fun open(player: Player, context: LandsUiContext) {
        if (context.areaOnly) return openDefaultArea(player, context)
        withView(player, context) { showOverview(player, it) }
    }

    private fun showOverview(player: Player, view: LandsUiManagementView) {
        val context = view.context
        val land = view.land
        val rows = listOf(
            text("table-owner-label") to value(gateway.playerName(land.ownerId) ?: settings.text("owner-unknown")),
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
        val overview = managementCard(rows, view, ArcMenus.dialogDecoration != null)
        val buttons = buildList {
            if (context.access == LandsUiAccess.MEMBER && !land.selected && player.hasPermission("lands.command.edit")) {
                add(button("select", "select-for-expansion-label") {
                    if (!player.hasPermission("lands.command.edit") || !gateway.select(player, land.id)) {
                        player.sendMessage(text("land-gone"))
                        openRoot(player)
                    } else {
                        open(player, context)
                    }
                })
            }
            if (LandsUiPermission.SPAWN in view.permissions) {
                add(actionButton(player, context, "spawn", "spawn-label", LandsUiChange.Spawn)
                    .copy(tooltip = text("spawn-tooltip")))
            }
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
            if (context.access != LandsUiAccess.CURRENT && (view.canEditMotto(player.uniqueId) || view.permissions.any { it in SETTINGS_PERMISSIONS })) {
                add(button("settings", "management-settings-label") { openSettings(player, context) })
            }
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
            body = listOf(overview) +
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
            body = listOf(table(
                *locationRows(view),
                text("table-members-label") to text("management-member-count",
                    "count" to members.size.toString(), "online" to members.count { it.online }.toString()),
                pageRow(paging),
            ), PaperDialogBody(text(if (assigning) "assign-member-body" else "management-members-body"))),
            buttons = paging.items.mapIndexed { index, member ->
                button("member_$index", text("management-member-label", "player" to member.displayName(),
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
            title = text("member-title", "player" to member.displayName()),
            body = listOf(table(
                *locationRows(view),
                text("table-role-label") to value(member.role),
                text("member-status-label") to text(if (member.online) "member-online" else "member-offline"),
            )),
            buttons = buildList {
                if (member.assignableRoleIds.isNotEmpty()) add(button("role", "assign-role-label") {
                    openAssignRole(player, context, memberId, page)
                })
                if (member.removable) add(button("remove", "remove-member-label") {
                    confirm(player, context, "remove", text("remove-title"),
                        text(if (context.areaOnly || view.isSubarea) "remove-area-body" else "remove-body",
                            "land" to view.land.name, "area" to view.areaName, "player" to member.displayName()),
                        text("remove-confirm-label", "player" to member.displayName()), LandsUiChange.Remove(memberId),
                        backTo = { openMember(player, context, memberId, page) })
                })
                if (!member.owner && LandsUiPermission.TRANSFER in view.permissions) add(button("transfer", "transfer-label") {
                    confirm(player, context, "transfer", text("transfer-title"),
                        text("transfer-body", "land" to view.land.name, "player" to member.displayName()),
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
            id = "lands.assign-role", title = text("assign-role-title", "player" to member.displayName()),
            body = listOf(table(*locationRows(view), text("table-role-label") to value(member.role)),
                PaperDialogBody(text("assign-role-body"))),
            buttons = view.roles.filter { it.id in member.assignableRoleIds }.mapIndexed { index, role ->
                actionButton(player, context, "role_$index", text("assign-role-entry", "role" to role.name),
                    LandsUiChange.AssignRole(memberId, role.id, member.roleId), backTo)
            }, exitButton = back(backTo), columns = 2,
        )) { openAssignRole(player, context, memberId, page, fromRoles) }
    }

    fun openAddMember(
        player: Player, context: LandsUiContext, page: Int = 0, invalid: Boolean = false, initial: String = "",
    ): Unit = withView(player, context) { view ->
        if (LandsUiPermission.TRUST !in view.permissions) return@withView denied(player, context)
        val candidates = LandsUiPlanner.addablePlayers(player.uniqueId,
            view.land.copy(memberIds = view.members.mapTo(linkedSetOf()) { it.id }), gateway.onlinePlayers(player))
        // Leave room for the name field, the section header and an inline error at standard UI scale.
        val paging = page(candidates, page, settings.maxListedPlayers.coerceAtMost(6))
        show(player, PaperDialogScreen(
            id = "lands.add", title = text("add-title", "land" to view.land.name),
            body = listOf(table(
                text("table-area-label") to value(view.areaName),
                text("add-available") to value(candidates.size.toString()),
                pageRow(paging),
            )),
            inputs = listOf(PaperDialogTextInput(INPUT, text(when {
                invalid -> "invalid-player"
                candidates.isEmpty() -> "add-empty"
                else -> "add-body"
            }), initial = initial, maxLength = 16)),
            buttons = LandsHomeLayout(ArcMenus.dialogDecoration).apply {
                add(inputButton("add_submit", "add-submit-label") { click ->
                    val name = click.text(INPUT).orEmpty().trim()
                    if (runCatching { LandsUiCommands.member(name) }.isFailure) {
                        openAddMember(player, context, paging.index, invalid = true, initial = name.take(16))
                    } else apply(player, context, LandsUiChange.Trust(name)) { openMembers(player, context) }
                })
                if (paging.items.isNotEmpty()) {
                    finishSection("candidates")
                    paging.items.forEachIndexed { index, candidate ->
                        add(actionButton(player, context, "candidate_$index", text("candidate-label", "player" to candidate.name),
                            LandsUiChange.Trust(candidate.name, candidate.id)) { openMembers(player, context) })
                    }
                    finishSection("online")
                    pagination(paging) { openAddMember(player, context, it) }.forEach(::add)
                }
            }.buttons(),
            exitButton = back { openMembers(player, context) }, columns = 2,
        )) { openAddMember(player, context, paging.index, invalid, initial) }
    }

    private fun openRules(player: Player, context: LandsUiContext, page: Int = 0): Unit = withView(player, context) { view ->
        val paging = page(view.effectiveRules, page, RULES_PER_PAGE)
        show(player, PaperDialogScreen(
            id = "lands.rules", title = text("rules-title", "area" to view.areaName),
            body = listOf(PaperDialogBody(text("rules-body", "role" to view.viewerRole).withPage(paging))) +
                rulesTable(paging.items),
            buttons = listOf(button("roles", "roles-label") { openRoles(player, context) },
                button("environment", "environment-label") { openEnvironment(player, context) }) +
                pagination(paging) { openRules(player, context, it) },
            exitButton = back { open(player, context) }, columns = 2,
        )) { openRules(player, context, paging.index) }
    }

    private fun openRoles(player: Player, context: LandsUiContext): Unit = withView(player, context) { view ->
        show(player, PaperDialogScreen(
            id = "lands.roles", title = text("roles-title", "area" to view.areaName),
            body = listOf(table(
                *locationRows(view),
                text("table-role-label") to value(view.viewerRole),
                text("roles-count") to value(view.roles.size.toString()),
            ), PaperDialogBody(text("roles-body"))),
            buttons = LandsHomeLayout(ArcMenus.dialogDecoration).apply {
                val assignable = view.members.any { it.assignableRoleIds.isNotEmpty() }
                if (LandsUiPermission.CREATE_ROLE in view.permissions || assignable) {
                    section("role_actions", text("roles-actions"))
                }
                if (LandsUiPermission.CREATE_ROLE in view.permissions) {
                    add(actionButton(player, context, "create_role", text("create-role-label"), LandsUiChange.NativeRoles) {
                        openRoles(player, context)
                    }.copy(tooltip = text("create-role-tooltip", "area" to view.areaName)))
                }
                if (assignable) {
                    add(button("assign_role", "assign-role-label") { openMembers(player, context, assigning = true) })
                }
                if (view.roles.isNotEmpty()) section("role_list", text("roles-list"), highlighted = true)
                view.roles.forEachIndexed { index, role ->
                    add(button("role_$index", text(if (role.visitor) "visitor-role-entry" else "role-entry", "role" to role.name)) {
                        openRole(player, context, role.id)
                    })
                }
                finishSection("roles")
            }.buttons(), exitButton = back { open(player, context) }, columns = 2,
        )) { openRoles(player, context) }
    }

    private fun openRole(player: Player, context: LandsUiContext, roleId: String, page: Int = 0): Unit = withView(player, context) { view ->
        val role = view.roles.firstOrNull { it.id == roleId } ?: return@withView openRoles(player, context)
        val rules = gateway.roleRules(player, context, roleId)
        val paging = page(rules, page, RULES_PER_PAGE)
        show(player, PaperDialogScreen(
            id = "lands.role", title = text("role-title", "role" to role.name),
            body = listOf(PaperDialogBody(text(if (paging.items.any { it.editable }) "role-body" else "role-readonly-body",
                "area" to view.areaName).withPage(paging))) + rulesTable(paging.items.filterNot { it.editable }),
            buttons = paging.items.filter { it.editable }.mapIndexed { index, rule ->
                button("flag_$index", ruleText(rule)) {
                    apply(player, context, LandsUiChange.RoleFlag(roleId, rule.key, rule.enabled)) {
                        openRole(player, context, roleId, paging.index)
                    }
                }
            } + listOfNotNull(if (role.deletable && LandsUiPermission.CREATE_ROLE in view.permissions)
                button("delete_role", "role-delete-label") { openRoleDeletion(player, context, roleId) }
                    .copy(tooltip = text("role-delete-tip", "role" to role.name)) else null) +
                pagination(paging) { openRole(player, context, roleId, it) },
            exitButton = back { openRoles(player, context) }, columns = 2,
        )) { openRole(player, context, roleId, paging.index) }
    }

    // Lands handles the final target, role constraints and deletion. This screen never deletes a role by name.
    private fun openRoleDeletion(player: Player, context: LandsUiContext, roleId: String): Unit = withView(player, context) { view ->
        val role = view.roles.firstOrNull { it.id == roleId && it.deletable }
        if (role == null || LandsUiPermission.CREATE_ROLE !in view.permissions) return@withView openRoles(player, context)
        show(player, PaperDialogScreen(
            id = "lands.role-delete", title = text("role-title", "role" to role.name),
            body = listOf(table(*locationRows(view)), PaperDialogBody(text("role-delete-how",
                "area" to view.areaName, "role" to role.name))),
            buttons = listOf(actionButton(player, context, "native_roles", "role-delete-list", LandsUiChange.NativeRoles)),
            exitButton = back { openRole(player, context, roleId) },
        )) { openRoleDeletion(player, context, roleId) }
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

    private fun openClaimRadius(player: Player, landId: String, radius: Int = if (gateway.currentLandId(player) == null) 0 else 1) {
        val tool = LandsUiModule.claimTool
        val preview = tool?.preview(player, landId, radius)
        if (preview == null) {
            ArcMenus.closeDialog(player)
            player.sendMessage(text("claim-radius-stale"))
            return
        }
        val center = preview.center
        val count = if (preview.additional > 0 || preview.problem == "claim-radius-owned") preview.additional.toString() else "—"
        val cost = when (val price = preview.price) {
            null -> value("—")
            0.0 -> text("claim-radius-free")
            else -> text("table-coins-value", "value" to java.math.BigDecimal.valueOf(price).stripTrailingZeros().toPlainString())
        }
        val choices = LandsHomeLayout(ArcMenus.dialogDecoration)
        for (r in 0..4) {
            val option = if (r == 0) settings.text("claim-radius-current") else settings.text("claim-radius-ring")
                .replace("<radius>", r.toString()).replace("<size>", (r * 2 + 1).toString())
            val label = text(if (r == radius) "claim-radius-selected" else "claim-radius-option", "option" to option)
            choices.add(button("radius_$r", label) { openClaimRadius(player, landId, r) })
        }
        // Keep the five radii under the cursor even when confirmation is unavailable.
        if (preview.problem == null) choices.add(button("claim_confirm", "claim-radius-confirm") {
            tool.confirm(player, preview)
        }.copy(closeDialogBeforeAction = true)) else choices.finishSection("claim")
        show(player, PaperDialogScreen(
            id = "lands.claim-radius", title = text("claim-radius-title"),
            body = listOf(table(
                text("table-land-label") to value(preview.landName),
                text("claim-radius-center") to value("${center.chunkX}, ${center.chunkZ}"),
                text("claim-radius-new") to value(count),
                text("claim-radius-cost") to cost,
            ), PaperDialogBody(text(preview.problem ?: "claim-radius-body"))),
            buttons = choices.buttons(),
            exitButton = button("close", "close-label") {}.copy(width = 200, closeDialogBeforeAction = true),
            columns = 2,
        )) { openClaimRadius(player, landId, radius) }
    }

    private fun openTerritory(player: Player, context: LandsUiContext): Unit = withView(player, context) { view ->
        val area = text("table-area-label") to value(view.areaName)
        val territory = text("table-territory-label") to if (context.access == LandsUiAccess.CURRENT)
            text("inspect-chunks", "chunks" to view.land.chunks.toString())
        else text("table-territory-value", "used" to view.land.chunks.toString(), "maximum" to view.land.maxChunks.toString())
        val map = gateway.territoryMap(player, view.context)
        show(player, PaperDialogScreen(
            id = "lands.territory", title = text("territory-title", "land" to view.land.name),
            body = listOf(map?.body(settings, area, territory) ?: table(area, territory)),
            buttons = buildList {
                if (LandsUiPermission.CLAIM in view.permissions) add(actionButton(player, context, "claim", "claim-label", LandsUiChange.Claim))
                if (LandsUiPermission.UNCLAIM in view.permissions && view.currentClaim != null) add(button("unclaim", "unclaim-label") {
                    openUnclaim(player, context)
                })
                if (LandsUiPermission.SET_SPAWN in view.permissions) add(button("setspawn", "setspawn-label") {
                    confirm(player, context, "setspawn", text("setspawn-label"),
                        text("setspawn-confirm-body", "land" to view.land.name).let { body ->
                            gateway.spawnChangeCost()?.takeIf { it > 0.0 }?.let { cost ->
                                body.appendNewline().append(text("spawn-change-cost", "value" to DecimalFormat("#,##0.##").format(cost)))
                            } ?: body
                        }, text("save-label"), LandsUiChange.SetSpawn,
                        backTo = { openTerritory(player, context) })
                })
                if (LandsUiPermission.CLAIM in view.permissions) add(button("mainblock", "mainblock-label") {
                    show(player, PaperDialogScreen(id = "lands.mainblock", title = text("mainblock-title", "land" to view.land.name),
                        body = listOf(DialogTables.framedBody(text("mainblock-body"), DialogTables.Frame.COMMON, width = 400)),
                        buttons = listOf(button("lands", "my-lands-label") { openRoot(player) }),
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
        if (context.access == LandsUiAccess.CURRENT || (!view.canEditMotto(player.uniqueId) && view.permissions.none { it in SETTINGS_PERMISSIONS })) {
            return@withView denied(player, context)
        }
        show(player, PaperDialogScreen(
            id = "lands.settings", title = text("management-settings-title", "land" to view.land.name),
            body = listOf(table(
                text("table-land-label") to value(view.land.name),
                text("table-owner-label") to value(gateway.playerName(view.land.ownerId) ?: settings.text("owner-unknown")),
                text("table-members-label") to text("management-member-count",
                    "count" to view.members.size.toString(), "online" to view.members.count { it.online }.toString()),
                text("settings-entry") to value(view.description.ifBlank { settings.text("settings-no-entry") }),
            ), PaperDialogBody(text("management-settings-body"), width = LandsHomeLayout.TOTAL_WIDTH)),
            buttons = buildList {
                if (LandsUiPermission.RENAME in view.permissions) add(button("rename", "rename-label") { openEditText(player, context, false) })
                if (view.canEditMotto(player.uniqueId)) add(button("motto", "motto-label") { openMotto(player, context) })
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
            body = listOf(table(
                text("table-land-label") to value(view.land.name),
                text("areas-count") to value(view.areas.count { !it.main }.toString()),
                pageRow(paging),
            ), PaperDialogBody(text("management-areas-body"))),
            buttons = buildList {
                if (LandsUiPermission.CREATE_REGION in view.permissions) {
                    add(actionButton(player, context, "create_region", text("create-region-label"), LandsUiChange.RegionTool) {
                        openAreas(player, context, paging.index)
                    }.copy(tooltip = text("create-region-tooltip", "land" to view.land.name)))
                }
            } + paging.items.mapIndexed { index, area ->
                button("area_$index", text(if (area.main) "main-area-entry" else "region-entry", "area" to area.name)) {
                    val selected = context.copy(areaId = area.id)
                    if (area.main) openDefaultArea(player, selected.copy(areaOnly = true)) else open(player, selected)
                }
            } + pagination(paging) { openAreas(player, context, it) },
            exitButton = back { open(player, context) }, columns = 2,
        )) { openAreas(player, context, paging.index) }
    }

    private fun openDefaultArea(player: Player, context: LandsUiContext): Unit = withView(player, context) { view ->
        if (context.access == LandsUiAccess.CURRENT || view.areas.none { it.main && it.id == context.areaId }) {
            return@withView denied(player, context.copy(areaOnly = false))
        }
        show(player, PaperDialogScreen(
            id = "lands.area-default", title = text("area-default-title", "area" to view.areaName),
            body = listOf(table(
                *locationRows(view),
                text("table-members-label") to value(view.members.size.toString()),
                text("roles-count") to value(view.roles.size.toString()),
            ), PaperDialogBody(text("area-default-body"), width = LandsHomeLayout.TOTAL_WIDTH)),
            buttons = buildList {
                add(button("members", "members-label") { openMembers(player, context) })
                if (LandsUiPermission.TRUST in view.permissions) add(button("add_member", "add-member-label") {
                    openAddMember(player, context)
                })
                add(button("roles", "roles-label") { openRoles(player, context) })
                add(button("rules", "rules-label") { openRules(player, context) })
                add(button("environment", "environment-label") { openEnvironment(player, context) })
            }, exitButton = back { openAreas(player, context.copy(areaOnly = false)) }, columns = 2,
        )) { openDefaultArea(player, context) }
    }

    private fun openMotto(
        player: Player, context: LandsUiContext, draft: String? = null, notice: String? = null,
    ): Unit = withView(player, context) { view ->
        if (!view.canEditMotto(player.uniqueId)) return@withView denied(player, context)
        val current = view.motto
        val title = text("motto-title", "land" to view.land.name)
        val caption = PaperDialogBody(text("motto-body", "limit" to LAND_MOTTO_LIMIT.toString()), width = 340)
        fun save(value: String?) {
            // The async write may outlive this particular visit, e.g. after Back or a module reload.
            var waiting = true
            ArcMenus.openDialog(player, PaperDialogScreen(
                id = "lands.motto", title = title, body = listOf(PaperDialogBody(text("motto-saving"))),
                buttons = emptyList(), exitButton = back { openSettings(player, context) },
            ), onDismiss = { waiting = false })
            gateway.saveMotto(player, context, current, value).whenCompleteSync(tasks) { result, failure ->
                if (!waiting || !player.isOnline) return@whenCompleteSync
                when (if (failure == null) result else null) {
                    LandsUiChangeResult.APPLIED -> open(player, context)
                    LandsUiChangeResult.DENIED -> denied(player, context)
                    LandsUiChangeResult.NOT_FOUND -> openRoot(player)
                    LandsUiChangeResult.STALE -> openMotto(player, context, notice = "motto-stale")
                    else -> openMotto(player, context, value.orEmpty(), "motto-failed")
                }
            }
        }
        show(player, PaperDialogScreen(
            id = "lands.motto", title = title,
            body = listOfNotNull(
                settlementCard(caption, view.panorama, current, large = false, decorated = ArcMenus.dialogDecoration != null),
                notice?.let { PaperDialogBody(text(it)) },
            ),
            inputs = listOf(PaperDialogTextInput(INPUT, text("motto-input"),
                initial = draft ?: current.orEmpty(), maxLength = LAND_MOTTO_LIMIT)),
            buttons = buildList {
                add(inputButton("save", "save-label") { click ->
                    val entered = click.text(INPUT)?.trim()
                    when {
                        entered == null || entered.isNotEmpty() && !validLandMotto(entered) ->
                            openMotto(player, context, entered?.filterNot(Char::isISOControl)?.take(LAND_MOTTO_LIMIT), "motto-invalid")
                        entered == current.orEmpty() -> open(player, context)
                        else -> save(entered.ifEmpty { null })
                    }
                })
                if (current != null) add(button("clear_motto", "motto-remove") { save(null) })
            },
            exitButton = back { openSettings(player, context) }, columns = if (current == null) 1 else 2,
        )) { openMotto(player, context) }
    }

    private fun openEditText(
        player: Player, context: LandsUiContext, description: Boolean, invalid: Boolean = false, initial: String? = null,
    ): Unit = withView(player, context) { view ->
        val permission = if (description) LandsUiPermission.DESCRIPTION else LandsUiPermission.RENAME
        if (permission !in view.permissions) return@withView denied(player, context)
        val maxLength = if (description) 160 else 24
        val costs = if (description) emptyArray() else listOfNotNull(
            gateway.renameCost()?.takeIf { it > 0.0 }?.let { price ->
                text("rename-cost") to text("table-coins-value", "value" to DecimalFormat("#,##0.##").format(price))
            },
        ).toTypedArray()
        show(player, PaperDialogScreen(
            id = if (description) "lands.description" else "lands.rename",
            title = text(if (description) "description-title" else "rename-title", "land" to view.land.name),
            body = listOf(table(
                text("table-land-label") to value(view.land.name),
                text(if (description) "settings-entry" else "creation-name") to
                    if (description) value(view.description.ifBlank { settings.text("settings-no-entry") })
                    else text("creation-name-value"),
                *costs,
            ), PaperDialogBody(text(if (description) "description-body" else "rename-body"))) +
                if (invalid) listOf(PaperDialogBody(text("invalid-name"))) else emptyList(),
            inputs = listOf(PaperDialogTextInput(INPUT, text(if (description) "description-input" else "name-input"),
                initial = (initial ?: if (description) view.description else view.land.name).take(maxLength), maxLength = maxLength)),
            buttons = listOf(inputButton("save", "save-label") { click ->
                val entered = click.text(INPUT).orEmpty().trim()
                if (!description && runCatching { LandsUiCommands.landName(entered) }.isFailure) {
                    openEditText(player, context, false, invalid = true, initial = entered)
                } else apply(player, context, if (description) LandsUiChange.Description(entered) else LandsUiChange.Rename(entered)) {
                    openSettings(player, context)
                }
            }), exitButton = back { openSettings(player, context) },
        )) { openEditText(player, context, description, invalid, initial) }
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
                    "owner" to (gateway.playerName(land.ownerId) ?: settings.text("owner-unknown")))) {
                    open(player, LandsUiContext(land.id, LandsUiAccess.ADMIN))
                }
            } + pagination(paging) { openSearch(player, query, it) },
            exitButton = back { openRoot(player) }, columns = 2,
        )) { openSearch(player, query, paging.index) }
    }

    private fun confirm(
        player: Player, context: LandsUiContext, id: String, title: Component, body: Component, label: Component,
        change: LandsUiChange, backTo: () -> Unit, typedName: String? = null, invalid: Boolean = false,
    ): Unit = withView(player, context) {
        show(player, PaperDialogScreen(
            id = "lands.confirm-$id", title = title,
            body = listOfNotNull(PaperDialogBody(body),
                typedName?.let { PaperDialogBody(text("confirm-type-name", "land" to it)) },
                if (invalid) PaperDialogBody(text("confirm-name-mismatch")) else null),
            inputs = if (typedName == null) emptyList() else listOf(PaperDialogTextInput(INPUT, text("name-input"), maxLength = 64)),
            buttons = listOf(inputButton("confirm", label) { click ->
                if (typedName != null && click.text(INPUT).orEmpty().trim() != typedName) {
                    confirm(player, context, id, title, body, label, change, backTo, typedName, invalid = true)
                } else apply(player, context, change) { open(player, context) }
            }), exitButton = back(backTo),
        )) { confirm(player, context, id, title, body, label, change, backTo, typedName) }
    }

    private fun apply(player: Player, context: LandsUiContext, change: LandsUiChange, refresh: () -> Unit) {
        when (val result = gateway.change(player, context, change)) {
            LandsUiChangeResult.APPLIED -> { player.sendMessage(text("management-saved")); refresh() }
            LandsUiChangeResult.DISPATCHED -> when (change) {
                // Validate while this visit is still live. Only an accepted command leaves the form.
                is LandsUiChange.Trust, is LandsUiChange.Rename, is LandsUiChange.Description,
                is LandsUiChange.Delete, is LandsUiChange.Transfer, is LandsUiChange.Remove, is LandsUiChange.Unclaim,
                LandsUiChange.SetSpawn, LandsUiChange.Leave -> ArcMenus.closeDialog(player)
                else -> Unit
            }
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

    private fun Component.withPage(paging: Page<*>): Component =
        if (paging.pages == 1) this else appendNewline().append(text("rules-page",
            "page" to (paging.index + 1).toString(), "pages" to paging.pages.toString()))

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
        button(id, label) { apply(player, context, change, refresh) }.copy(
            closeDialogBeforeAction = change == LandsUiChange.RegionTool || change == LandsUiChange.NativeRoles ||
                change == LandsUiChange.Spawn || change == LandsUiChange.Claim || change is LandsUiChange.AssignRole,
        )

    private fun <T> page(items: List<T>, requested: Int, limit: Int = settings.maxListedPlayers): Page<T> {
        val pages = ((items.size + limit - 1) / limit).coerceAtLeast(1)
        val index = requested.coerceIn(0, pages - 1)
        return Page(items.drop(index * limit).take(limit), index, pages)
    }

    private fun pagination(page: Page<*>, open: (Int) -> Unit): List<PaperDialogButton> = buildList {
        if (page.index > 0) add(button("previous", "previous-page") { open(page.index - 1) })
        if (page.index + 1 < page.pages) add(button("next", "next-page") { open(page.index + 1) })
    }

    private fun inputButton(id: String, label: String, close: Boolean = false, action: (PaperDialogClickContext) -> Unit) =
        inputButton(id, text(label), close, action)

    private fun inputButton(id: String, label: Component, close: Boolean = false, action: (PaperDialogClickContext) -> Unit) =
        PaperDialogButton(PaperDialogActionId.of(id), label, width = LandsHomeLayout.WIDTH,
            closeDialogBeforeAction = close, onClick = { action(it) })

    private fun button(id: String, label: String, action: () -> Unit) = button(id, text(label), action)
    private fun button(id: String, label: Component, action: () -> Unit) = inputButton(id, label, close = false) { action() }
    private fun back(action: () -> Unit) = button("back", "back-label", action).copy(width = 200)
    private fun value(value: String) = text("inspect-value", "value" to value)

    private fun table(vararg rows: Pair<Component, Component>) = DialogTables.filledBody(
        rows = rows.map { listOf(it.first, it.second) }, headers = null,
        width = LandsHomeLayout.TOTAL_WIDTH, columnWeights = listOf(2, 3),
    )

    private fun LandsUiMember.displayName() = name.takeUnless { it.isBlank() || it.equals(id.toString(), ignoreCase = true) }
        ?: settings.text("owner-unknown")

    private fun locationRows(view: LandsUiManagementView) = arrayOf(
        text("table-land-label") to value(view.land.name),
        text("table-area-label") to value(view.areaName),
    )

    private fun pageRow(page: Page<*>) = text("page-label") to text("page-value",
        "page" to (page.index + 1).toString(), "pages" to page.pages.toString())

    private fun show(player: Player, screen: PaperDialogScreen, reopen: (() -> Unit)? = null) {
        val layout = LandsHomeLayout(ArcMenus.dialogDecoration)
        val decorated = screen.buttons.map { item ->
            val id = item.id.value
            when {
                id == "select" -> layout.decorated(item, 0xF9060, accent = true)
                id == "claim_confirm" || id == "add_submit" || id == "create_role" || id == "create_region" ->
                    layout.decorated(item, 0xF9062, accent = true)
                id.startsWith("role_") && id.removePrefix("role_").toIntOrNull() != null -> layout.decorated(item, 0x10A001)
                id.startsWith("area_") -> layout.decorated(item, 0x10A003)
                else -> ICONS[id]?.let { layout.decorated(item, it) } ?: item
            }
        }
        ArcMenus.openDialog(player, screen.copy(buttons = decorated),
            closeButton = button("close", "close-label") {}.copy(width = 200, closeDialogBeforeAction = true), reopen = reopen)
    }

    private fun text(key: String, vararg values: Pair<String, String>): Component {
        val fields = values.map { (name, value) -> Placeholder.component(name, Component.text(value)) }.toTypedArray()
        val template = settings.text(key)
        val message = when (key) {
            "role-delete-tip", "role-delete-how", "create-region-tooltip" -> ControlIcons.instruction(template, *fields)
            else -> MiniMessage.miniMessage().deserialize(template, *fields)
        }
        return message.decoration(TextDecoration.ITALIC, false)
    }

    private data class Page<T>(val items: List<T>, val index: Int, val pages: Int)
    companion object {
        private val INPUT = PaperDialogInputId.of("value")
        private val ICONS = mapOf(
            "members" to 0x10A012, "add_member" to 0xF9062, "rules" to 0x10A01C, "roles" to 0x10A001,
            "territory" to 0x10A004, "areas" to 0x10A003, "spawn" to 0x10A011, "admin" to 0xF9069,
            "role" to 0x10A001, "assign_role" to 0x10A000, "remove" to 0x10A000, "transfer" to 0x10A012,
            "claim" to 0xF9062, "unclaim" to 0x10A005, "setspawn" to 0x10A002, "mainblock" to 0x10A004,
            "rename" to 0x10A003, "motto" to 0x10A006, "description" to 0x10A006, "leave" to 0x10A011, "environment" to 0x10A004,
            "lands" to 0x10A003, "delete_role" to 0x10A001, "native_roles" to 0x10A001,
        )
        private const val RULES_PER_PAGE = 10
        private const val ADMIN_PERMISSION = "lands.admin.command.edit"
        private val SETTINGS_PERMISSIONS = setOf(
            LandsUiPermission.RENAME, LandsUiPermission.DESCRIPTION, LandsUiPermission.TRANSFER,
            LandsUiPermission.LEAVE, LandsUiPermission.DELETE,
        )
    }
}
