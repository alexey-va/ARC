package ru.arc.landsui

import me.angeschossen.lands.api.LandsIntegration
import me.angeschossen.lands.api.flags.type.Flags
import me.angeschossen.lands.api.land.rental.offer.types.RentedState
import me.angeschossen.lands.api.limits.Limit
import java.util.concurrent.CompletableFuture
import org.bukkit.Bukkit
import org.bukkit.entity.Player
import ru.arc.ARC
import ru.arc.lands.currentLands
import ru.arc.lands.trustedPlayerIds
import ru.arc.onboarding.ClaimBlockIdentity
import ru.arc.xserver.playerlist.PlayerManager

interface LandsUiGateway {
    fun lands(player: Player): List<LandsUiLand>
    fun renameCost(): Double? = null
    fun spawnChangeCost(): Double? = null
    fun publicLands(player: Player): List<LandsDirectoryEntry> = emptyList()
    fun directoryOwner(name: String, candidates: Set<java.util.UUID>): java.util.UUID? = null
    fun territoryMap(player: Player, context: LandsUiContext): LandsTerritoryMap? = null
    fun land(player: Player, id: String): LandsUiLand?
    fun onlinePlayers(viewer: Player): List<LandsUiPlayer>
    fun playerName(id: java.util.UUID): String?
    fun execute(player: Player, command: String): Boolean
    fun select(player: Player, landId: String): Boolean
    fun selectAndExecute(player: Player, landId: String, command: String): LandsUiCommandResult
    fun unclaimCurrent(player: Player, landId: String): LandsUiCommandResult
    fun currentLandId(player: Player): String?
    fun supportsMap(player: Player): Boolean
    fun toolRights(player: Player, landId: String): LandsToolRights? = null
    fun toolPlace(player: Player): LandsToolPlace? = null
    fun plotSnapshot(player: Player): LandsPlotSnapshot? = null
    fun plotMergeTarget(name: String): LandsPlotTarget? = null
    fun plotOwner(player: Player, x: Int, z: Int): String? = null
    fun inspectedLand(player: Player): LandsUiLand?
    fun administerCurrent(player: Player, landId: String, action: LandsUiAdminAction): LandsUiCommandResult
    fun currentClaim(player: Player): LandsUiClaim?
    fun invitations(player: Player): List<LandsUiInvitation>
    fun respondToInvitation(player: Player, invitation: LandsUiInvitation, accept: Boolean): java.util.concurrent.CompletableFuture<LandsUiChangeResult>
    fun commandContext(player: Player, areaName: String?): LandsUiContext?
    fun managementView(player: Player, context: LandsUiContext): LandsUiManagementView?
    fun saveMotto(player: Player, context: LandsUiContext, expected: String?, value: String?): CompletableFuture<LandsUiChangeResult>
    fun roleRules(player: Player, context: LandsUiContext, roleId: String): List<LandsUiRule>
    fun searchLands(player: Player, query: String): List<LandsUiLand>
    fun change(player: Player, context: LandsUiContext, change: LandsUiChange): LandsUiChangeResult
    fun giveClaimBlock(player: Player): LandsUiClaimBlockResult
}

data class LandsUiClaim(val landId: String, val worldId: java.util.UUID, val chunkX: Int, val chunkZ: Int)

internal fun sameClaim(expected: LandsUiClaim, actual: LandsUiClaim?): Boolean = expected == actual

internal fun canConfirmUnclaim(expected: LandsUiClaim, actual: LandsUiClaim?, currentLandId: String?): Boolean =
    sameClaim(expected, actual) && currentLandId == expected.landId

enum class LandsUiCommandResult { EXECUTED, LAND_UNAVAILABLE, COMMAND_REJECTED, ACTIVE_SELECTION }

enum class LandsUiClaimBlockResult { GIVEN, ALREADY_PRESENT, INVENTORY_FULL, UNAVAILABLE }

enum class LandsUiAdminAction(val command: String, private val commandPermission: String) {
    MENU("lands menu", "lands.command.menu"),
    MEMBERS("lands member menu", "lands.command.member.menu");

    fun allowed(player: Player): Boolean =
        player.hasPermission("lands.admin.command.edit") && player.hasPermission(commandPermission)
}

class BukkitLandsUiGateway internal constructor(
    private val integration: LandsIntegration = LandsIntegration.of(ARC.instance),
    roleName: (me.angeschossen.lands.api.role.Role) -> String = { it.name },
    roleEditing: LandsRoleEditing = LandsRoleEditing.DISABLED,
    private val claimBlockSettings: LandsUiSettings = LandsUiConfig.defaults(),
    nativeMenus: LandsNativeMenus? = null,
    nameDirectory: LandsPlayerNameDirectory? = null,
    private val mottos: LandsMottos? = null,
) : LandsUiGateway {
    private val playerNames = LandsPlayerNames(integration, nameDirectory)
    private val management = LandsUiManagementService(integration, roleName, roleEditing, nativeMenus, playerNames, mottos)
    private val invitations = LandsUiInvitations(integration)

    override fun giveClaimBlock(player: Player): LandsUiClaimBlockResult {
        integration.getLandPlayer(player.uniqueId) ?: return LandsUiClaimBlockResult.UNAVAILABLE
        val inventory = player.inventory
        if (inventory.contents.any { it != null && ClaimBlockIdentity.matches(it) && ClaimBlockIdentity.usableBy(it, player) }) {
            return LandsUiClaimBlockResult.ALREADY_PRESENT
        }
        val slot = inventory.storageContents.indexOfFirst { it == null || it.type.isAir }
        if (slot < 0) return LandsUiClaimBlockResult.INVENTORY_FULL
        inventory.setItem(slot, ClaimBlockItem.create(player.uniqueId, claimBlockSettings))
        return LandsUiClaimBlockResult.GIVEN
    }

    // Display base prices only. Lands applies any exemptions and is the only party charging the player.
    override fun renameCost() = baseCost("land.name.rename.costs_5")
    override fun spawnChangeCost() = baseCost("land.spawn.creation.cost.change")

    private fun baseCost(path: String): Double? = integration.configuration.mainConfig.run {
        if (hasValue(path)) getDouble(path).takeIf { it.isFinite() && it >= 0.0 } else null
    }

    private val directoryRanking = LandsDirectoryRanking()
    internal fun refreshDirectory() = directoryRanking.refresh(integration)

    override fun publicLands(player: Player) = landsDirectoryEntries(integration, player, directoryRanking.snapshot(), mottos)
    override fun directoryOwner(name: String, candidates: Set<java.util.UUID>) = playerNames.indexedId(name, candidates)

    override fun territoryMap(player: Player, context: LandsUiContext) = integration.territoryMap(player, context)

    override fun lands(player: Player): List<LandsUiLand> {
        val landPlayer = integration.getLandPlayer(player.uniqueId) ?: return emptyList()
        val selectedId = landPlayer.editLand?.takeIf { it.exists() }?.ulid?.toString()
        return landPlayer.currentLands()
            .filter { it.exists() }
            .map { land ->
                LandsUiLand(
                    id = land.ulid.toString(),
                    name = land.name,
                    ownerId = land.ownerUID,
                    chunks = land.chunksAmount,
                    maxChunks = land.getLimit(Limit.LAND_SIZE),
                    memberIds = land.trustedPlayerIds() + land.ownerUID,
                    maxMembers = land.getLimit(Limit.LAND_MEMBERS),
                    balance = land.balance,
                    selected = land.ulid.toString() == selectedId,
                )
            }
            .sortedWith(compareBy(String.CASE_INSENSITIVE_ORDER) { it.name })
            .toList()
    }

    override fun land(player: Player, id: String): LandsUiLand? = lands(player).firstOrNull { it.id == id }

    override fun onlinePlayers(viewer: Player): List<LandsUiPlayer> {
        val players = Bukkit.getOnlinePlayers().associateTo(linkedMapOf()) { player ->
            player.uniqueId to LandsUiPlayer(player.uniqueId, player.name)
        }
        PlayerManager.getPlayerUuids().mapNotNull(PlayerManager::getPlayerData).forEach { player ->
            if (player.uuid !in players) players[player.uuid] = LandsUiPlayer(player.uuid, player.username)
        }
        // Filter after merging so a proxy snapshot cannot reveal a locally hidden player.
        return players.values.filter { candidate ->
            Bukkit.getPlayer(candidate.id)?.let(viewer::canSee) != false
        }
    }

    override fun playerName(id: java.util.UUID): String? = playerNames.knownName(id)

    override fun execute(player: Player, command: String): Boolean = player.performCommand(command)

    override fun select(player: Player, landId: String): Boolean {
        val landPlayer = integration.getLandPlayer(player.uniqueId) ?: return false
        val land = landPlayer.currentLands().firstOrNull { it.ulid.toString() == landId && it.exists() } ?: return false
        landPlayer.setEditLand(land)
        return true
    }

    override fun selectAndExecute(player: Player, landId: String, command: String): LandsUiCommandResult {
        val landPlayer = integration.getLandPlayer(player.uniqueId) ?: return LandsUiCommandResult.LAND_UNAVAILABLE
        val land = landPlayer.currentLands().firstOrNull { it.ulid.toString() == landId && it.exists() }
            ?: return LandsUiCommandResult.LAND_UNAVAILABLE
        landPlayer.setEditLand(land)
        return if (player.performCommand(command)) {
            LandsUiCommandResult.EXECUTED
        } else {
            LandsUiCommandResult.COMMAND_REJECTED
        }
    }

    override fun currentLandId(player: Player): String? {
        val location = player.location
        return integration.getLandByUnloadedChunk(location.world, location.blockX shr 4, location.blockZ shr 4)
            ?.ulid?.toString()
    }

    override fun supportsMap(player: Player): Boolean = integration.getWorld(player.world) != null

    override fun toolRights(player: Player, landId: String): LandsToolRights? {
        val viewer = integration.getLandPlayer(player.uniqueId) ?: return null
        val land = viewer.getEditLand(false)?.takeIf {
            it.exists() && it.ulid.toString() == landId && it.isTrusted(player.uniqueId)
        } ?: return null
        val area = land.defaultArea
        val nation = land.nation
        return LandsToolRights(
            canInvite = area.hasRoleFlag(viewer, Flags.PLAYER_TRUST, null, false),
            canBan = area.hasRoleFlag(viewer, Flags.PLAYER_BAN, null, false),
            canManageWar = area.hasRoleFlag(viewer, Flags.WAR_MANAGE, null, false),
            nationId = nation?.ulid?.toString(),
            nationName = nation?.name,
            warId = (nation?.war ?: land.war)?.ulid?.toString(),
        )
    }

    override fun toolPlace(player: Player): LandsToolPlace? {
        val at = player.location
        val world = at.world ?: return null
        val area = integration.getArea(at)
        // SoldState is also an accepted offer. Never route a purchased plot to "cancel rent".
        val rental = (area?.rentalOffer as? RentedState)?.takeIf { area.tenant == player.uniqueId }
        return LandsToolPlace(world.uid, world.name, at.blockX, at.blockY, at.blockZ,
            area?.ulid?.toString(), area?.name, rental, rental?.rentedMinutes)
    }

    override fun plotSnapshot(player: Player): LandsPlotSnapshot? = landsPlotSnapshot(integration, player)

    override fun plotMergeTarget(name: String): LandsPlotTarget? = landsPlotMergeTarget(integration, name)

    override fun plotOwner(player: Player, x: Int, z: Int): String? =
        integration.getLandByUnloadedChunk(player.world, x, z)?.ulid?.toString()

    override fun inspectedLand(player: Player): LandsUiLand? {
        val location = player.location
        val land = integration.getLandByUnloadedChunk(location.world, location.blockX shr 4, location.blockZ shr 4)
            ?.takeIf { it.exists() } ?: return null
        return LandsUiLand(
            id = land.ulid.toString(), name = land.name, ownerId = land.ownerUID,
            chunks = land.chunksAmount, maxChunks = land.getLimit(Limit.LAND_SIZE),
            memberIds = land.trustedPlayerIds() + land.ownerUID, maxMembers = land.getLimit(Limit.LAND_MEMBERS),
            balance = land.balance, selected = false,
        )
    }

    override fun administerCurrent(player: Player, landId: String, action: LandsUiAdminAction): LandsUiCommandResult {
        if (!action.allowed(player)) return LandsUiCommandResult.COMMAND_REJECTED
        val location = player.location
        val land = integration.getLandByUnloadedChunk(location.world, location.blockX shr 4, location.blockZ shr 4)
            ?.takeIf { it.exists() && it.ulid.toString() == landId }
            ?: return LandsUiCommandResult.LAND_UNAVAILABLE
        val landPlayer = integration.getLandPlayer(player.uniqueId) ?: return LandsUiCommandResult.LAND_UNAVAILABLE
        landPlayer.setEditLand(land)
        return if (player.performCommand(action.command)) LandsUiCommandResult.EXECUTED
        else LandsUiCommandResult.COMMAND_REJECTED
    }

    override fun currentClaim(player: Player): LandsUiClaim? {
        val landPlayer = integration.getLandPlayer(player.uniqueId) ?: return null
        val selected = landPlayer.getEditLand(false)?.takeIf { it.exists() } ?: return null
        if (landPlayer.currentLands().none { it.ulid == selected.ulid && it.exists() }) return null
        val chunkX = player.location.blockX shr 4
        val chunkZ = player.location.blockZ shr 4
        val claim = integration.getLandByUnloadedChunk(player.world, chunkX, chunkZ) ?: return null
        if (claim.ulid != selected.ulid) return null
        return LandsUiClaim(claim.ulid.toString(), player.world.uid, chunkX, chunkZ)
    }

    override fun unclaimCurrent(player: Player, landId: String): LandsUiCommandResult {
        val landPlayer = integration.getLandPlayer(player.uniqueId) ?: return LandsUiCommandResult.LAND_UNAVAILABLE
        val land = landPlayer.currentLands().firstOrNull { it.ulid.toString() == landId && it.exists() }
            ?: return LandsUiCommandResult.LAND_UNAVAILABLE
        if (landPlayer.selection != null) return LandsUiCommandResult.ACTIVE_SELECTION
        landPlayer.setEditLand(land)
        return if (player.performCommand("lands unclaim")) {
            LandsUiCommandResult.EXECUTED
        } else {
            LandsUiCommandResult.COMMAND_REJECTED
        }
    }

    override fun invitations(player: Player): List<LandsUiInvitation> = invitations.list(player)

    override fun respondToInvitation(player: Player, invitation: LandsUiInvitation, accept: Boolean) =
        invitations.respond(player, invitation, accept)

    override fun commandContext(player: Player, areaName: String?): LandsUiContext? =
        management.commandContext(player, areaName)

    override fun managementView(player: Player, context: LandsUiContext): LandsUiManagementView? =
        management.managementView(player, context)

    override fun saveMotto(
        player: Player, context: LandsUiContext, expected: String?, value: String?,
    ): CompletableFuture<LandsUiChangeResult> {
        val current = managementView(player, context)
            ?: return CompletableFuture.completedFuture(LandsUiChangeResult.NOT_FOUND)
        if (!current.canEditMotto(player.uniqueId)) return CompletableFuture.completedFuture(LandsUiChangeResult.DENIED)
        return mottos?.save(current.land.id, expected, value)
            ?: CompletableFuture.completedFuture(LandsUiChangeResult.REJECTED)
    }

    override fun roleRules(player: Player, context: LandsUiContext, roleId: String): List<LandsUiRule> =
        management.roleRules(player, context, roleId)

    override fun searchLands(player: Player, query: String): List<LandsUiLand> = management.searchLands(player, query)

    override fun change(player: Player, context: LandsUiContext, change: LandsUiChange): LandsUiChangeResult =
        management.change(player, context, change)
}
