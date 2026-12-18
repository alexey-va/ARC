package ru.arc.landsui

import me.angeschossen.lands.api.LandsIntegration
import me.angeschossen.lands.api.events.player.role.PlayerToggleRoleFlagEvent
import me.angeschossen.lands.api.flags.enums.RoleFlagCategory
import me.angeschossen.lands.api.framework.holder.Changeable
import me.angeschossen.lands.api.flags.type.Flags
import me.angeschossen.lands.api.flags.type.NaturalFlag
import me.angeschossen.lands.api.flags.type.RoleFlag
import me.angeschossen.lands.api.land.Area
import me.angeschossen.lands.api.land.Land
import me.angeschossen.lands.api.limits.Limit
import me.angeschossen.lands.api.player.LandPlayer
import me.angeschossen.lands.api.role.Role
import me.angeschossen.lands.api.role.enums.RoleType
import me.angeschossen.lands.api.memberholder.CMDTarget
import org.bukkit.Bukkit
import org.bukkit.entity.Player
import ru.arc.lands.currentLands
import ru.arc.lands.trustedPlayerIds
import ru.arc.pvp.LandsPvpFlag
import ru.arc.xserver.playerlist.PlayerManager
import java.util.UUID

/** Lands-backed implementation for the detailed, permission-aware dialog pages. */
internal class LandsUiManagementService(
    private val integration: LandsIntegration,
    private val roleName: (Role) -> String,
    private val roleEditing: LandsRoleEditing = LandsRoleEditing.DISABLED,
    private val nativeMenus: LandsNativeMenus? = null,
    private val playerNames: LandsPlayerNames = LandsPlayerNames(integration),
    private val mottos: LandsMottos? = null,
    private val openSpawnPortal: (Player, (Player) -> LandsUiChangeResult) -> LandsUiChangeResult = LandsUiModule::openSpawnPortal,
) {
    fun commandContext(player: Player, areaName: String?): LandsUiContext? {
        val landPlayer = integration.getLandPlayer(player.uniqueId) ?: return null
        val land = if (editByLocationEnabled()) currentLand(player) else landPlayer.getEditLand(false)
        if (land == null || !land.exists()) return null
        val access = when {
            land.isTrusted(player.uniqueId) -> LandsUiAccess.MEMBER
            player.hasPermission(ADMIN_EDIT_PERMISSION) -> LandsUiAccess.ADMIN
            else -> return null
        }
        val area = if (areaName == null) land.defaultArea else areas(land).singleOrNull {
            it.name.equals(areaName, ignoreCase = true) || areaToken(it).equals(areaName, ignoreCase = true) ||
                CMDTarget.parseCMDName(it.name).equals(areaName, ignoreCase = true)
        } ?: return null
        return LandsUiContext(land.ulid.toString(), access, area.ulid.toString(),
            areaOnly = areaName != null && area.isDefault)
    }

    fun managementView(player: Player, context: LandsUiContext): LandsUiManagementView? {
        val landPlayer = integration.getLandPlayer(player.uniqueId) ?: return null
        val land = resolveLand(player, landPlayer, context) ?: return null
        val area = resolveArea(player, land, context) ?: return null
        val landArea = land.defaultArea
        val viewerRole = area.getRole(player.uniqueId) ?: area.visitorRole
        val permissions = permissions(player, context, landPlayer, land, area, landArea)
        val maySetRoles = LandsUiPermission.SET_ROLE in permissions
        val isAdmin = context.access == LandsUiAccess.ADMIN
        val bypassPriority = maySetRoles && player.hasPermission("lands.bypass.priority")
        val areaRoles = roles(area)
        val assignableRoles = areaRoles
            .filter { maySetRoles && it.type.canBeSet() && (bypassPriority || it.priority < viewerRole.priority) &&
                roleToken(area, it) != null }
            .mapTo(mutableSetOf()) { roleId(it) }
        val mayUntrust = LandsUiPermission.UNTRUST in permissions && canUntrust(player, context, landPlayer, area)
        val memberIds = (trustedIds(area) + area.ownerUID).distinct()
        val members = memberIds.map { memberId ->
            val memberRole = area.getRole(memberId) ?: area.visitorRole
            LandsUiMember(
                id = memberId,
                name = playerNames.knownName(memberId) ?: "неизвестный игрок",
                role = roleName(memberRole),
                roleId = roleId(memberRole),
                online = Bukkit.getPlayer(memberId)?.let { it.uniqueId == player.uniqueId || player.canSee(it) }
                    ?: (PlayerManager.getPlayerData(memberId) != null),
                owner = memberId == area.ownerUID,
                removable = memberId != area.ownerUID && mayUntrust && (isAdmin || memberRole.priority < viewerRole.priority),
                assignableRoleIds = if (memberId != area.ownerUID && maySetRoles && (bypassPriority || memberRole.priority < viewerRole.priority)) {
                    assignableRoles - roleId(memberRole)
                } else emptySet(),
            )
        }.sortedWith(compareBy<LandsUiMember> { !it.owner }.thenBy(String.CASE_INSENSITIVE_ORDER) { it.name })

        val effectiveRules = visibleRoleFlags(area, landPlayer).map { flag ->
            LandsUiRule(flag.name, area.hasRoleFlag(player.uniqueId, flag), false)
        }.toList()
        val naturalRules = integration.flagRegistry.naturalFlags.asSequence().filterIsInstance<NaturalFlag>()
            .filter { isVisibleNaturalFlag(area, landPlayer, it) }
            .map { flag ->
                LandsUiRule(flag.name, area.hasNaturalFlag(flag), canToggleNaturalFlag(player, context, landPlayer, land, area, flag))
            }
            .toList()

        return LandsUiManagementView(
            context = context.copy(areaId = area.ulid.toString()),
            land = uiLand(player, land),
            areaName = area.name,
            viewerRole = roleName(viewerRole),
            description = titleText(land.getTitleMessage(landPlayer)),
            panorama = panoramaStage(land.level),
            motto = mottos?.get(context.landId),
            members = members,
            roles = areaRoles.map {
                LandsUiRole(roleId(it), roleName(it), it.type == RoleType.VISITOR,
                    deletable = LandsUiPermission.CREATE_ROLE in permissions && it.type == RoleType.NORMAL &&
                        (isAdmin || bypassPriority || it.priority < viewerRole.priority) && it.isDeleteable)
            }.sortedWith(compareBy(String.CASE_INSENSITIVE_ORDER) { it.name }),
            areas = areas(land).map { LandsUiArea(it.ulid.toString(), it.name, it.isDefault) }
                .sortedWith(compareBy<LandsUiArea> { !it.main }.thenBy(String.CASE_INSENSITIVE_ORDER) { it.name }),
            effectiveRules = effectiveRules,
            naturalRules = naturalRules,
            permissions = permissions,
            currentClaim = currentClaim(player, land),
        )
    }

    fun roleRules(player: Player, context: LandsUiContext, roleId: String): List<LandsUiRule> {
        val landPlayer = integration.getLandPlayer(player.uniqueId) ?: return emptyList()
        val land = resolveLand(player, landPlayer, context) ?: return emptyList()
        val area = resolveArea(player, land, context) ?: return emptyList()
        val role = roles(area).firstOrNull { roleId(it) == roleId } ?: return emptyList()
        return visibleRoleFlags(area, landPlayer).map { flag ->
            LandsUiRule(flag.name, role.hasFlag(flag), context.access != LandsUiAccess.CURRENT &&
                roleEditing.canEdit(player, landPlayer, land, area, role, flag) && flag.updatePredicate.test(role))
        }.toList()
    }

    private fun visibleRoleFlags(area: Area, landPlayer: LandPlayer): Sequence<RoleFlag> =
        integration.flagRegistry.roleFlags.asSequence().filterIsInstance<RoleFlag>()
            .filter { isVisibleRoleFlag(area, landPlayer, it) }

    private fun isVisibleRoleFlag(area: Area, landPlayer: LandPlayer, flag: RoleFlag): Boolean =
        flag.name in ROLE_RULE_KEYS && flag.category == RoleFlagCategory.ACTION &&
            flag.isDisplay && flag.shouldDisplay(area, landPlayer)

    private fun isVisibleNaturalFlag(area: Area, landPlayer: LandPlayer, flag: NaturalFlag): Boolean =
        if (flag.name == LandsPvpFlag.NAME) area.isDefault
        else flag.name in NATURAL_RULE_KEYS && flag.isDisplay && flag.shouldDisplay(area, landPlayer)

    fun searchLands(player: Player, query: String): List<LandsUiLand> {
        if (!player.hasPermission(ADMIN_EDIT_PERMISSION)) return emptyList()
        val normalizedQuery = query.trim().take(MAX_SEARCH_QUERY_LENGTH)
        if (normalizedQuery.isBlank()) return emptyList()
        val needle = normalizedQuery.lowercase()
        return lands().asSequence()
            .filter { it.exists() }
            .map { land ->
                val nameMatch = land.name.contains(needle, ignoreCase = true)
                val matchingMember = !nameMatch && (land.trustedPlayerIds() + land.ownerUID).any { id ->
                    playerNames.knownName(id)?.contains(needle, ignoreCase = true) == true
                }
                Triple(land, nameMatch, matchingMember)
            }
            .filter { (_, nameMatch, memberMatch) -> nameMatch || memberMatch }
            .sortedWith(compareBy<Triple<Land, Boolean, Boolean>> { !it.second }.thenBy(String.CASE_INSENSITIVE_ORDER) { it.first.name })
            .take(MAX_SEARCH_RESULTS)
            .map { uiLand(player, it.first) }
            .toList()
    }

    fun change(player: Player, context: LandsUiContext, change: LandsUiChange): LandsUiChangeResult =
        change(player, context, change, enteredSpawnPortal = false)

    private fun change(
        player: Player, context: LandsUiContext, change: LandsUiChange, enteredSpawnPortal: Boolean,
    ): LandsUiChangeResult {
        val landPlayer = integration.getLandPlayer(player.uniqueId) ?: return LandsUiChangeResult.NOT_FOUND
        val land = resolveLand(player, landPlayer, context) ?: return LandsUiChangeResult.NOT_FOUND
        val area = resolveArea(player, land, context) ?: return LandsUiChangeResult.NOT_FOUND
        if (context.areaOnly && change !is LandsUiChange.Trust && change !is LandsUiChange.Remove &&
            change !is LandsUiChange.AssignRole && change !is LandsUiChange.RoleFlag &&
            change !is LandsUiChange.NaturalFlag && change != LandsUiChange.NativeRoles
        ) return LandsUiChangeResult.DENIED
        val isAdmin = context.access == LandsUiAccess.ADMIN
        val isMember = context.access == LandsUiAccess.MEMBER && land.isTrusted(player.uniqueId)
        if (context.access == LandsUiAccess.CURRENT) {
            if (change !is LandsUiChange.Borders) return LandsUiChangeResult.DENIED
            if (currentLand(player)?.ulid != land.ulid) return LandsUiChangeResult.STALE
        } else if (isAdmin) {
            if (!player.hasPermission(ADMIN_EDIT_PERMISSION)) return LandsUiChangeResult.DENIED
        } else if (!isMember) {
            return LandsUiChangeResult.DENIED
        }

        return when (change) {
            LandsUiChange.Borders -> {
                if (currentLand(player)?.ulid != land.ulid) return LandsUiChangeResult.STALE
                if (!player.hasPermission("lands.command.view")) return LandsUiChangeResult.DENIED
                if (player.performCommand("lands view")) LandsUiChangeResult.DISPATCHED else LandsUiChangeResult.REJECTED
            }
            LandsUiChange.Spawn -> {
                if (!hasAction(player, context, landPlayer, land.defaultArea, "lands.command.spawn", Flags.SPAWN_TELEPORT)) return LandsUiChangeResult.DENIED
                if (editByLocationEnabled() && currentLand(player)?.ulid != land.ulid) return LandsUiChangeResult.STALE
                if (enteredSpawnPortal) {
                    // Lands owns the current spawn, warm-up, cooldown, safety checks and any charge.
                    dispatch(player, landPlayer, land, "lands spawn")
                } else openSpawnPortal(player) { owner ->
                    // Resolve the original IDs again. No Land, role or edit selection survives the wait.
                    this.change(owner, context, LandsUiChange.Spawn, enteredSpawnPortal = true)
                }
            }
            LandsUiChange.SetSpawn -> {
                if (!hasAction(player, context, landPlayer, land.defaultArea, "lands.command.setspawn", Flags.SPAWN_SET, "lands.admin.setting_edit_land")) {
                    return LandsUiChangeResult.DENIED
                }
                dispatch(player, landPlayer, land, "lands setspawn", locationSensitive = true)
            }
            LandsUiChange.Claim -> {
                if (isAdmin || !hasAction(player, context, landPlayer, land.defaultArea, "lands.command.claim", Flags.LAND_CLAIM)) return LandsUiChangeResult.DENIED
                if (landPlayer.selection != null) return LandsUiChangeResult.ACTIVE_SELECTION
                dispatch(player, landPlayer, land, "lands claim")
            }
            is LandsUiChange.Unclaim -> {
                if (!hasAction(player, context, landPlayer, land.defaultArea, "lands.command.unclaim", Flags.LAND_CLAIM, "lands.admin.land_delete")) {
                    return LandsUiChangeResult.DENIED
                }
                val actual = currentClaim(player, land)
                if (!canConfirmUnclaim(change.expected, actual, currentLand(player)?.ulid?.toString())) {
                    return LandsUiChangeResult.STALE
                }
                if (landPlayer.selection != null) return LandsUiChangeResult.ACTIVE_SELECTION
                dispatch(player, landPlayer, land, "lands unclaim", locationSensitive = true)
            }
            LandsUiChange.Leave -> {
                if (isAdmin || !isMember || land.ownerUID == player.uniqueId ||
                    !player.hasPermission("lands.command.leave")
                ) return LandsUiChangeResult.DENIED
                dispatch(player, landPlayer, land, "lands leave confirm", locationSensitive = true)
            }
            LandsUiChange.NativeRoles -> {
                val menus = nativeMenus ?: return LandsUiChangeResult.REJECTED
                if (!canOpenNative(player, area) || !canCreateRole(player, context, landPlayer, area)) {
                    return LandsUiChangeResult.DENIED
                }
                if (menus.openRoles(landPlayer, area)) LandsUiChangeResult.DISPATCHED else LandsUiChangeResult.REJECTED
            }
            LandsUiChange.RegionTool -> {
                if (!isMember || !canCreateRegion(player, landPlayer, land)) return LandsUiChangeResult.DENIED
                LandsUiModule.giveRegionTool(player, context.landId)
                LandsUiChangeResult.DISPATCHED
            }
            is LandsUiChange.Rename -> {
                if (!hasAction(player, context, landPlayer, land.defaultArea, "lands.command.rename", Flags.SETTING_EDIT_VARIOUS, "lands.admin.setting_edit_land")) {
                    return LandsUiChangeResult.DENIED
                }
                val command = runCatching { LandsUiCommands.rename(change.name) }.getOrNull()
                    ?: return LandsUiChangeResult.INVALID
                dispatch(player, landPlayer, land, command, locationSensitive = true)
            }
            is LandsUiChange.Description -> {
                if (change.text.length > MAX_DESCRIPTION_LENGTH || change.text.any { it == '\n' || it == '\r' }) {
                    return LandsUiChangeResult.INVALID
                }
                if (!canEditLandSettings(player, context, landPlayer, land.defaultArea)) return LandsUiChangeResult.DENIED
                try {
                    land.setTitleMessage(change.text.takeIf { it.isNotEmpty() })
                } catch (_: IllegalArgumentException) {
                    return LandsUiChangeResult.INVALID
                }
                land.saveAndPublishToRedis()
                LandsUiChangeResult.APPLIED
            }
            is LandsUiChange.Trust -> {
                val permission = scopedMemberPermission(area, "trust")
                if (!hasAction(player, context, landPlayer, area, permission, Flags.PLAYER_TRUST)) return LandsUiChangeResult.DENIED
                val name = runCatching { LandsUiCommands.member(change.name) }.getOrNull() ?: return LandsUiChangeResult.INVALID
                if (change.expectedPlayerId != null && !name.equals(playerNames.commandName(change.expectedPlayerId), ignoreCase = true)) {
                    return LandsUiChangeResult.STALE
                }
                val command = runCatching { memberCommand(land, area, context, "trust $name") }.getOrNull()
                    ?: return LandsUiChangeResult.INVALID
                dispatch(player, landPlayer, land, command, locationSensitive = true)
            }
            is LandsUiChange.Remove -> {
                val permission = scopedMemberPermission(area, "untrust")
                if (!hasAction(player, context, landPlayer, area, permission, Flags.PLAYER_UNTRUST)) {
                    return LandsUiChangeResult.DENIED
                }
                if (change.memberId == area.ownerUID || !area.isTrusted(change.memberId)) return LandsUiChangeResult.NOT_FOUND
                val actorRole = area.getRole(player.uniqueId) ?: area.visitorRole
                val targetRole = area.getRole(change.memberId) ?: area.visitorRole
                if (!isAdmin && targetRole.priority >= actorRole.priority) return LandsUiChangeResult.DENIED
                val target = playerNames.commandName(change.memberId) ?: return LandsUiChangeResult.NOT_FOUND
                val command = runCatching { memberCommand(land, area, context, "untrust $target") }.getOrNull()
                    ?: return LandsUiChangeResult.INVALID
                dispatch(player, landPlayer, land, command, locationSensitive = true)
            }
            is LandsUiChange.AssignRole -> {
                val permission = scopedMemberPermission(area, "setrole")
                if (!hasAction(player, context, landPlayer, area, permission, Flags.PLAYER_SETROLE, "lands.admin.setting_edit_role")) {
                    return LandsUiChangeResult.DENIED
                }
                if (change.memberId == area.ownerUID || !area.isTrusted(change.memberId)) return LandsUiChangeResult.NOT_FOUND
                val targetRole = area.getRole(change.memberId) ?: area.visitorRole
                val actorRole = area.getRole(player.uniqueId) ?: area.visitorRole
                val role = roles(area).firstOrNull { roleId(it) == change.roleId } ?: return LandsUiChangeResult.NOT_FOUND
                if (!role.type.canBeSet()) return LandsUiChangeResult.INVALID
                if (roleId(targetRole) != change.expectedRoleId || change.expectedRoleId == change.roleId) return LandsUiChangeResult.STALE
                if (!player.hasPermission("lands.bypass.priority") &&
                    (targetRole.priority >= actorRole.priority || role.priority >= actorRole.priority)) {
                    return LandsUiChangeResult.DENIED
                }
                val target = playerNames.commandName(change.memberId) ?: return LandsUiChangeResult.NOT_FOUND
                val cmdRole = roleToken(area, role) ?: return LandsUiChangeResult.STALE
                val cmdArea = verifiedAreaToken(land, area) ?: return LandsUiChangeResult.STALE
                // In 8.9.6 omitting the optional area assigns this role across the entire land.
                val command = if (area.isDefault) "lands member setrole $target $cmdRole $cmdArea"
                    else "lands area $cmdArea member setrole $target $cmdRole"
                dispatch(player, landPlayer, land, command, locationSensitive = true)
            }
            is LandsUiChange.Transfer -> {
                if (land.ownerUID != change.expectedOwnerId) return LandsUiChangeResult.STALE
                if (change.memberId == land.ownerUID || !land.isTrusted(change.memberId)) return LandsUiChangeResult.NOT_FOUND
                if (!hasAction(player, context, landPlayer, land.defaultArea, "lands.command.member.setowner", Flags.SETTING_EDIT_LAND, "lands.admin.land_setowner")) {
                    return LandsUiChangeResult.DENIED
                }
                if (!isAdmin && land.ownerUID != player.uniqueId) return LandsUiChangeResult.DENIED
                val target = playerNames.commandName(change.memberId) ?: return LandsUiChangeResult.NOT_FOUND
                dispatch(
                    player,
                    landPlayer,
                    land,
                    "lands member setowner $target confirm",
                    locationSensitive = true,
                )
            }
            is LandsUiChange.Delete -> {
                if (land.ownerUID != change.expectedOwnerId) return LandsUiChangeResult.STALE
                if (!player.hasPermission("lands.command.delete")) return LandsUiChangeResult.DENIED
                if (isAdmin) {
                    if (!player.hasPermission("lands.admin.land_delete")) return LandsUiChangeResult.DENIED
                } else if (land.ownerUID != player.uniqueId) {
                    return LandsUiChangeResult.DENIED
                }
                dispatch(player, landPlayer, land, "lands delete confirm")
            }
            is LandsUiChange.NaturalFlag -> changeNaturalFlag(player, context, landPlayer, land, area, change)
            is LandsUiChange.RoleFlag -> changeRoleFlag(player, context, landPlayer, land, area, change)
        }
    }

    private fun hasAction(
        player: Player,
        context: LandsUiContext,
        landPlayer: LandPlayer,
        area: Area,
        commandPermission: String,
        roleFlag: me.angeschossen.lands.api.flags.type.RoleFlag,
        adminPermission: String? = null,
    ): Boolean {
        if (!player.hasPermission(commandPermission)) return false
        return when (context.access) {
            LandsUiAccess.ADMIN -> player.hasPermission(ADMIN_EDIT_PERMISSION) &&
                (adminPermission == null || player.hasPermission(adminPermission))
            LandsUiAccess.MEMBER -> area.hasRoleFlag(landPlayer, roleFlag, null, false)
            LandsUiAccess.CURRENT -> false
        }
    }

    private fun canEditLandSettings(player: Player, context: LandsUiContext, landPlayer: LandPlayer, area: Area): Boolean = when (context.access) {
        LandsUiAccess.ADMIN -> player.hasPermission(ADMIN_EDIT_PERMISSION) && player.hasPermission("lands.admin.setting_edit_land")
        LandsUiAccess.MEMBER -> area.hasRoleFlag(landPlayer, Flags.SETTING_EDIT_LAND, null, false)
        LandsUiAccess.CURRENT -> false
    }

    private fun changeNaturalFlag(
        player: Player,
        context: LandsUiContext,
        landPlayer: LandPlayer,
        land: Land,
        area: Area,
        change: LandsUiChange.NaturalFlag,
    ): LandsUiChangeResult {
        if (change.key !in NATURAL_RULE_KEYS) return LandsUiChangeResult.INVALID
        val flag = integration.flagRegistry.getNatural(change.key) ?: return LandsUiChangeResult.NOT_FOUND
        val current = area.hasNaturalFlag(flag)
        if (current != change.expected) return LandsUiChangeResult.STALE
        if (!isVisibleNaturalFlag(area, landPlayer, flag) ||
            !canToggleNaturalFlag(player, context, landPlayer, land, area, flag)
        ) return LandsUiChangeResult.DENIED
        val changeable = area as? Changeable ?: return LandsUiChangeResult.REJECTED
        area.toggleNaturalFlag(flag)
        if (area.hasNaturalFlag(flag) == change.expected) return LandsUiChangeResult.REJECTED
        changeable.saveAndPublishToRedis()
        return LandsUiChangeResult.APPLIED
    }

    private fun changeRoleFlag(
        player: Player,
        context: LandsUiContext,
        landPlayer: LandPlayer,
        land: Land,
        area: Area,
        change: LandsUiChange.RoleFlag,
    ): LandsUiChangeResult {
        if (change.key !in ROLE_RULE_KEYS) return LandsUiChangeResult.INVALID
        val flag = integration.flagRegistry.getRole(change.key) ?: return LandsUiChangeResult.NOT_FOUND
        val role = roles(area).firstOrNull { roleId(it) == change.roleId } ?: return LandsUiChangeResult.NOT_FOUND
        if (role.hasFlag(flag) != change.expected) return LandsUiChangeResult.STALE
        if (!isVisibleRoleFlag(area, landPlayer, flag) || !roleEditing.canEdit(player, landPlayer, land, area, role, flag) ||
            !flag.updatePredicate.test(role)
        ) return LandsUiChangeResult.DENIED
        val changeable = role as? Changeable ?: return LandsUiChangeResult.REJECTED
        if (roleEditing.isCancelled(PlayerToggleRoleFlagEvent(role, flag, landPlayer))) return LandsUiChangeResult.REJECTED
        // Event listeners may revoke access, replace the role, or alter its state synchronously.
        if (resolveLand(player, landPlayer, context) !== land || resolveArea(player, land, context) !== area ||
            roles(area).none { it === role } || role.hasFlag(flag) != change.expected
        ) return LandsUiChangeResult.STALE
        if (!isVisibleRoleFlag(area, landPlayer, flag) || !roleEditing.canEdit(player, landPlayer, land, area, role, flag) ||
            !flag.updatePredicate.test(role)
        ) return LandsUiChangeResult.DENIED
        role.toggleFlag(flag)
        if (role.hasFlag(flag) == change.expected) return LandsUiChangeResult.REJECTED
        changeable.saveAndPublishToRedis()
        return LandsUiChangeResult.APPLIED
    }

    private fun dispatch(
        player: Player,
        landPlayer: LandPlayer,
        land: Land,
        command: String,
        locationSensitive: Boolean = false,
    ): LandsUiChangeResult {
        if (locationSensitive && editByLocationEnabled() && currentLand(player)?.ulid != land.ulid) {
            return LandsUiChangeResult.STALE
        }
        landPlayer.setEditLand(land)
        return if (player.performCommand(command)) LandsUiChangeResult.DISPATCHED else LandsUiChangeResult.REJECTED
    }

    private fun editByLocationEnabled(): Boolean = runCatching {
        val config = integration.configuration.mainConfig
        !config.hasValue("general.edit-by-loc") || config.getBoolean("general.edit-by-loc")
    }.getOrDefault(true)

    private fun resolveLand(player: Player, landPlayer: LandPlayer, context: LandsUiContext): Land? = when (context.access) {
        LandsUiAccess.MEMBER -> landPlayer.currentLands().firstOrNull {
            it.exists() && it.ulid.toString() == context.landId && it.isTrusted(player.uniqueId)
        }
        LandsUiAccess.CURRENT -> currentLand(player)?.takeIf {
            it.exists() && it.ulid.toString() == context.landId
        }
        LandsUiAccess.ADMIN -> if (!player.hasPermission(ADMIN_EDIT_PERMISSION)) null else lands().firstOrNull {
            it.exists() && it.ulid.toString() == context.landId
        }
    }

    private fun resolveArea(player: Player, land: Land, context: LandsUiContext): Area? {
        val areas = areas(land)
        val selected = context.areaId?.let { id -> areas.firstOrNull { it.ulid.toString() == id } }
        if ((context.areaOnly || context.areaId != null) && selected == null) return null
        return when {
            selected != null -> selected
            context.access == LandsUiAccess.CURRENT -> land.getArea(player.location) ?: land.defaultArea
            else -> land.defaultArea
        }
    }

    private fun permissions(
        player: Player,
        context: LandsUiContext,
        landPlayer: LandPlayer,
        land: Land,
        area: Area,
        landArea: Area,
    ): Set<LandsUiPermission> {
        val admin = context.access == LandsUiAccess.ADMIN
        val member = context.access == LandsUiAccess.MEMBER && land.isTrusted(player.uniqueId)
        val current = currentLand(player)?.ulid == land.ulid
        val actorFlags = { target: Area, flag: me.angeschossen.lands.api.flags.type.RoleFlag ->
            target.hasRoleFlag(landPlayer, flag, null, false)
        }
        val result = mutableSetOf<LandsUiPermission>()
        if (current && player.hasPermission("lands.command.view")) result += LandsUiPermission.BORDERS
        if ((member || admin) && nativeMenus != null && canOpenNative(player, area)) {
            if (canCreateRole(player, context, landPlayer, area)) result += LandsUiPermission.CREATE_ROLE
        }
        if (member && canCreateRegion(player, landPlayer, land)) result += LandsUiPermission.CREATE_REGION

        if (member || admin) {
            val command = { node: String -> player.hasPermission(node) && (!admin || player.hasPermission(ADMIN_EDIT_PERMISSION)) }
            fun allowed(
                commandNode: String,
                target: Area,
                flag: me.angeschossen.lands.api.flags.type.RoleFlag,
                adminNode: String? = null,
            ): Boolean = command(commandNode) &&
                if (admin) adminNode?.let(player::hasPermission) ?: true else actorFlags(target, flag)
            if (allowed("lands.command.spawn", landArea, Flags.SPAWN_TELEPORT)) result += LandsUiPermission.SPAWN
            if (allowed("lands.command.setspawn", landArea, Flags.SPAWN_SET, "lands.admin.setting_edit_land")) result += LandsUiPermission.SET_SPAWN
            if (member && allowed("lands.command.claim", landArea, Flags.LAND_CLAIM)) result += LandsUiPermission.CLAIM
            if (allowed("lands.command.unclaim", landArea, Flags.LAND_CLAIM, "lands.admin.land_delete") && currentClaim(player, land) != null) {
                result += LandsUiPermission.UNCLAIM
            }
            if (allowed(scopedMemberPermission(area, "trust"), area, Flags.PLAYER_TRUST)) result += LandsUiPermission.TRUST
            if (allowed(scopedMemberPermission(area, "untrust"), area, Flags.PLAYER_UNTRUST)) result += LandsUiPermission.UNTRUST
            if (allowed(scopedMemberPermission(area, "setrole"), area, Flags.PLAYER_SETROLE, "lands.admin.setting_edit_role") &&
                verifiedAreaToken(land, area) != null) result += LandsUiPermission.SET_ROLE
            if (allowed("lands.command.rename", landArea, Flags.SETTING_EDIT_VARIOUS, "lands.admin.setting_edit_land")) result += LandsUiPermission.RENAME
            val mayTransfer = allowed("lands.command.member.setowner", landArea, Flags.SETTING_EDIT_LAND, "lands.admin.land_setowner")
            if (mayTransfer && (admin || member && land.ownerUID == player.uniqueId)) result += LandsUiPermission.TRANSFER
            if (command("lands.command.leave") && member && land.ownerUID != player.uniqueId) result += LandsUiPermission.LEAVE
            if (command("lands.command.delete") && (land.ownerUID == player.uniqueId || admin && player.hasPermission("lands.admin.land_delete"))) {
                result += LandsUiPermission.DELETE
            }
        }
        if (canEditLandSettings(player, context, landPlayer, landArea)) {
            result += LandsUiPermission.DESCRIPTION
        }
        if (context.areaOnly) {
            result.retainAll(setOf(LandsUiPermission.TRUST, LandsUiPermission.UNTRUST, LandsUiPermission.SET_ROLE,
                LandsUiPermission.CREATE_ROLE))
            if (verifiedAreaToken(land, area) == null) {
                result -= LandsUiPermission.TRUST
                result -= LandsUiPermission.UNTRUST
            }
        }
        return result
    }

    private fun canOpenNative(player: Player, area: Area): Boolean =
        player.hasPermission("lands.command.menu") && (area.isDefault || player.hasPermission("lands.command.area.menu"))

    private fun canCreateRole(player: Player, context: LandsUiContext, landPlayer: LandPlayer, area: Area): Boolean =
        hasAction(player, context, landPlayer, area, "lands.command.menu", Flags.SETTING_EDIT_ROLE, "lands.admin.setting_edit_role")

    private fun canCreateRegion(player: Player, landPlayer: LandPlayer, land: Land): Boolean =
        player.hasPermission("lands.command.area.assign") && player.hasPermission("lands.command.area.create") &&
            (player.hasPermission("lands.command.edit") || landPlayer.getEditLand(false)?.ulid == land.ulid) &&
            land.defaultArea.hasRoleFlag(landPlayer, Flags.AREA_ASSIGN, null, false)

    private fun roleToken(area: Area, role: Role): String? =
        commandToken(CMDTarget.parseCMDName(role.name))?.takeIf { area.getRole(it)?.ulid == role.ulid }

    private fun verifiedAreaToken(land: Land, area: Area): String? =
        areaToken(area)?.takeIf { (!area.isDefault || !it.equals("all", true)) && land.getArea(it)?.ulid == area.ulid }

    // Unlike role names, the Lands 8.9.6 area resolver removes whitespace.
    private fun areaToken(area: Area): String? = commandToken(area.name.filterNot(Char::isWhitespace))

    private fun canUntrust(player: Player, context: LandsUiContext, landPlayer: LandPlayer, area: Area): Boolean =
        if (context.access == LandsUiAccess.ADMIN) {
            player.hasPermission(ADMIN_EDIT_PERMISSION) && player.hasPermission(scopedMemberPermission(area, "untrust"))
        } else context.access == LandsUiAccess.MEMBER && player.hasPermission(scopedMemberPermission(area, "untrust")) &&
            area.hasRoleFlag(landPlayer, Flags.PLAYER_UNTRUST, null, false)

    private fun canToggleNaturalFlag(
        player: Player,
        context: LandsUiContext,
        landPlayer: LandPlayer,
        land: Land,
        area: Area,
        flag: NaturalFlag,
    ): Boolean {
        if (!player.hasPermission(flag.togglePermission)) return false
        if (!area.isDefault && !flag.isApplyInSubareas) return false
        if (flag.name != LandsPvpFlag.NAME && flag.isActiveInWar && land.isInWar) return false
        return canEditLandSettings(player, context, landPlayer, area)
    }

    private fun currentClaim(player: Player, land: Land): LandsUiClaim? {
        val location = player.location
        val world = location.world ?: return null
        val chunkX = location.blockX shr 4
        val chunkZ = location.blockZ shr 4
        val claim = integration.getLandByUnloadedChunk(world, chunkX, chunkZ) ?: return null
        if (claim.ulid != land.ulid) return null
        return LandsUiClaim(land.ulid.toString(), world.uid, chunkX, chunkZ)
    }

    private fun currentLand(player: Player): Land? {
        val location = player.location
        val world = location.world ?: return null
        return integration.getLandByUnloadedChunk(world, location.blockX shr 4, location.blockZ shr 4)
    }

    private fun uiLand(player: Player, land: Land): LandsUiLand {
        val selected = integration.getLandPlayer(player.uniqueId)?.getEditLand(false)
            ?.takeIf { it.exists() }?.ulid == land.ulid
        return LandsUiLand(
            id = land.ulid.toString(),
            name = land.name,
            ownerId = land.ownerUID,
            chunks = land.chunksAmount,
            maxChunks = land.getLimit(Limit.LAND_SIZE),
            memberIds = land.trustedPlayerIds() + land.ownerUID,
            maxMembers = land.getLimit(Limit.LAND_MEMBERS),
            balance = land.balance,
            selected = selected,
        )
    }

    private fun roleId(role: Role): String = role.ulid.toString()

    private fun roles(area: Area): List<Role> = area.roles.asSequence().filterIsInstance<Role>()
        .filterNot { it.type == RoleType.NATION }.toList()

    private fun areas(land: Land): List<Area> = land.allAreas.asSequence().filterIsInstance<Area>().toList()

    private fun trustedIds(area: Area): Set<UUID> = area.trustedPlayers.asSequence().filterIsInstance<UUID>().toSet()

    private fun lands(): List<Land> = integration.lands.asSequence().filterIsInstance<Land>().toList()

    private fun scopedMemberPermission(area: Area, action: String): String =
        if (area.isDefault) "lands.command.member.$action" else "lands.command.area.member.$action"

    private fun memberCommand(land: Land, area: Area, context: LandsUiContext, arguments: String): String {
        if (area.isDefault && !context.areaOnly) return "lands member $arguments"
        // Untrust without an explicit area removes membership across the entire land in 8.9.6.
        val areaToken = requireNotNull(verifiedAreaToken(land, area)) { "Invalid Lands area command name" }
        return if (area.isDefault) "lands member $arguments $areaToken" else "lands area $areaToken member $arguments"
    }

    private fun commandToken(value: String): String? = value.takeIf(COMMAND_TOKEN::matches)

    private fun titleText(value: String?): String = value.orEmpty()
        .replace(MINI_MESSAGE_TAG, "")
        .replace(LEGACY_COLOR_CODE, "")

    private companion object {
        const val ADMIN_EDIT_PERMISSION = "lands.admin.command.edit"
        const val MAX_DESCRIPTION_LENGTH = 160
        val COMMAND_TOKEN = Regex("[\\p{L}\\p{N}_-]{1,32}")
        val MINI_MESSAGE_TAG = Regex("</?[^>]+>")
        val LEGACY_COLOR_CODE = Regex("(?i)§[0-9a-fk-or]")
        const val MAX_SEARCH_RESULTS = 50
        const val MAX_SEARCH_QUERY_LENGTH = 64
        // Player actions and natural rules in the native Lands menus. Lands still decides visibility and access.
        val ROLE_RULE_KEYS = setOf(
            "block_break", "block_place", "plant", "harvest", "trample_farmland", "block_ignite",
            "interact_general", "interact_container", "interact_door", "interact_trapdoor", "interact_mechanism",
            "interact_villager", "attack_animal", "attack_monster", "shear", "item_pickup",
            "land_enter", "spawn_teleport", "vehicle_use", "ender_pearl", "fly", "elytra",
        )
        val NATURAL_RULE_KEYS = setOf(
            "entity_griefing", "tnt_griefing", "piston_griefing", "monster_spawn", "animal_spawn", "waterflow_allow",
            "fire_spread", "leaf_decay", "plant_growth", "snow_melt", LandsPvpFlag.NAME,
        )
    }
}
