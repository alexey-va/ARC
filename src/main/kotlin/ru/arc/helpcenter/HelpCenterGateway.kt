package ru.arc.helpcenter

import com.Zrips.CMI.CMI
import com.olziedev.playerwarps.api.PlayerWarpsAPI
import com.olziedev.playerwarps.api.events.warp.PlayerWarpTeleportEvent
import com.olziedev.playerwarps.api.player.WPlayer
import com.olziedev.playerwarps.api.warp.Warp
import dev.lone.itemsadder.api.CustomStack
import me.angeschossen.lands.api.LandsIntegration
import net.william278.huskhomes.BukkitHuskHomes
import net.william278.huskhomes.position.Home
import net.william278.huskhomes.user.User
import net.william278.huskhomes.teleport.TeleportRequest
import net.william278.huskhomes.api.HuskHomesAPI
import org.bukkit.Bukkit
import org.bukkit.GameMode
import org.bukkit.entity.Player
import ru.arc.ARC
import ru.arc.adapt.AdaptSkills
import ru.arc.board.BoardManager
import ru.arc.chat.ChatModeService
import ru.arc.core.modules.EconomyModule
import ru.arc.dungeons.dungeonService
import ru.arc.hooks.CachedPlayerWarps
import ru.arc.hooks.HomePlacementPolicy
import ru.arc.hooks.HookRegistry
import ru.arc.itemcatalog.ItemsCatalogModule
import ru.arc.lands.currentLands
import ru.arc.rtp.RtpReturnAvailability
import ru.arc.util.TextUtil
import ru.arc.util.displayNamePlain
import ru.arc.xserver.playerlist.PlayerManager
import ru.arc.xserver.playerlist.displayOnline
import java.util.UUID
import java.util.concurrent.CompletableFuture
import java.util.concurrent.TimeUnit
import kotlin.math.floor

interface HelpCenterGateway {
    val serverName: String?

    fun loadHomes(player: Player, timeoutSeconds: Long): CompletableFuture<HelpCenterHomes>

    fun loadPublicHomes(player: Player, timeoutSeconds: Long): CompletableFuture<List<HelpCenterHome>>

    fun loadHome(id: UUID, timeoutSeconds: Long): CompletableFuture<HelpCenterHome?>

    fun loadHomeOwners(player: Player, timeoutSeconds: Long): CompletableFuture<List<HelpCenterHomeOwner>>

    fun loadOwnerHomes(owner: HelpCenterHomeOwner, timeoutSeconds: Long): CompletableFuture<List<HelpCenterHome>>

    fun hasSetHomeCommand(): Boolean

    fun acceptsHomeName(name: String): Boolean

    fun canReturnToRtp(player: Player, selector: String, world: String): CompletableFuture<Boolean>

    fun loadWarps(player: Player): List<HelpCenterWarp>

    fun loadShopWarps(player: Player): List<HelpCenterWarp>

    fun serverWarps(player: Player): List<ServerWarp>

    fun travelTo(player: Player, place: ServerWarp): Boolean

    fun teleportWarp(player: Player, expected: HelpCenterWarp): Boolean

    fun loadWarpReviews(player: Player, expected: HelpCenterWarp): HelpCenterWarpReviews?

    fun submitWarpReview(player: Player, expected: HelpCenterWarp, rating: Int, comment: String): Boolean

    fun loadProfile(player: Player, timeoutSeconds: Long): CompletableFuture<HelpCenterProfile>

    fun pendingRequests(player: Player): HelpCenterPendingRequests

    fun features(): Set<HelpCenterFeature>

    fun onlinePlayers(): List<HelpCenterPlayer>

    fun context(player: Player): HelpCenterContext

    fun settings(player: Player): HelpCenterSettingSnapshot

    fun selectChatMode(player: Player, mode: HelpCenterChatMode): CompletableFuture<Unit>

    fun execute(player: Player, command: String): Boolean

    fun openDungeons(player: Player): Boolean

    fun openBackpack(player: Player): Boolean

    fun openSkillsDialog(player: Player): Boolean

    fun canOpenGardenBook(player: Player): Boolean

    fun canOpenFishingAtlas(player: Player): Boolean

    fun canOpenFarmingShop(player: Player): Boolean

    fun canOpenFurnitureRecipes(): Boolean

    fun openFurnitureRecipes(player: Player, back: () -> Unit)
}

internal val HelpCenterGateway.canPlaceHome: Boolean
    get() = HomePlacementPolicy.canPlace(serverName)

class BukkitHelpCenterGateway : HelpCenterGateway, AutoCloseable {
    private val homeDirectory = HelpCenterHomeDirectory()

    override fun close() = homeDirectory.close()

    override fun hasSetHomeCommand() = Bukkit.getCommandMap().getCommand("huskhomes:sethome") != null

    override fun acceptsHomeName(name: String): Boolean {
        val plugin = Bukkit.getPluginManager().getPlugin("HuskHomes") as? BukkitHuskHomes ?: return false
        return runCatching { plugin.validateName(name) }.isSuccess
    }

    private val playerWarps = CachedPlayerWarps()
    override val serverName: String? get() = ARC.serverName

    override fun canReturnToRtp(player: Player, selector: String, world: String): CompletableFuture<Boolean> =
        RtpReturnAvailability.canReturn(player, selector, world)

    override fun serverWarps(player: Player): List<ServerWarp> {
        if (!player.isOnline || player.isDead || player.gameMode == GameMode.SPECTATOR ||
            HookRegistry.huskHomesHook == null || !Bukkit.getPluginManager().isPluginEnabled("HuskHomes")) return emptyList()
        // The adventure guild is a public lobby. Do not let a visit bypass a running dungeon's exit.
        if (player.world.name != ServerWarp.DUNGEONS.destination.world && dungeonService()?.usesMenuShortcut(player) == true) {
            return emptyList()
        }
        return ServerWarp.entries.filter { place ->
            val target = place.destination
            serverName != target.server || Bukkit.getWorld(requireNotNull(target.world)) != null
        }
    }

    override fun travelTo(player: Player, place: ServerWarp): Boolean =
        HookRegistry.huskHomesHook?.teleport(player, place.destination, viaPortal = place != ServerWarp.CASINO) == true

    override fun loadWarps(player: Player) = loadWarps(player, shopsOnly = false)

    override fun loadShopWarps(player: Player) = loadWarps(player, shopsOnly = true)

    private fun loadWarps(player: Player, shopsOnly: Boolean): List<HelpCenterWarp> {
        val directory = warpDirectory(player, shopsOnly) ?: return emptyList()
        return directory.warps.mapNotNull(directory::card).sortedWith(compareBy(String.CASE_INSENSITIVE_ORDER) { it.name })
    }

    private fun warpDirectory(player: Player, shopsOnly: Boolean): WarpDirectory? {
        if (shopsOnly && (!player.hasPermission("pw.open") || !player.hasPermission("pw.warp"))) return null
        check(Bukkit.getPluginManager().isPluginEnabled("PlayerWarps")) { "PlayerWarps is unavailable" }
        val api = playerWarps.readyApi()
        val shops = if (shopsOnly) {
            val category = checkNotNull(api.getWarpCategory("shops")) { "PlayerWarps shops category is unavailable" }
            check(!category.isAll) { "PlayerWarps shops category includes all warps" }
            if (!category.hasPermission(player)) return null
            category
        } else null
        val owners = playerWarps.playersById(api)
        check(player.uniqueId in owners) { "PlayerWarps viewer is not ready" }
        // WCategory uses the same cached, viewer-specific list and adds its own membership filter.
        val warps = if (shops != null) shops.getWarps(false, player) else api.getPlayerWarps(false, player)
        return WarpDirectory(api, owners, warps, shopsOnly)
    }

    // One cache snapshot per interaction. Revalidating a single destination must not rebuild the whole menu.
    private class WarpDirectory(
        val api: PlayerWarpsAPI,
        val players: Map<UUID, WPlayer>,
        val warps: List<Warp>,
        val shopsOnly: Boolean,
    ) {
        private val consoleId = api.consoleUUID

        fun card(warp: Warp): HelpCenterWarp? {
            // Warp.getWarpPlayer() can hydrate an offline owner; getName retains its native fallback.
            val ownerId = warp.uuid
            val serverOwned = ownerId == null || ownerId == consoleId
            if (shopsOnly && serverOwned) return null
            val ownerName = when {
                serverOwned -> api.consoleName
                // A missing shopkeeper must not hide the rest of the catalog or appear as the console.
                shopsOnly -> players[ownerId]?.name ?: return null
                else -> checkNotNull(players[ownerId]) { "PlayerWarps warp owner is not ready" }.name ?: api.consoleName
            }
            val location = warp.warpLocation
            return HelpCenterWarp(
                id = warp.id,
                name = warp.warpName,
                owner = ownerName,
                server = location.warpServer,
                world = location.world,
                x = location.x, y = location.y, z = location.z,
                description = warp.getWarpDescription(false)?.trim()?.takeIf(String::isNotEmpty),
                ownerId = ownerId,
                serverOwned = serverOwned,
                fromShops = shopsOnly,
            ).takeIf { !shopsOnly || it.visibleInPlayerSection }
        }
    }

    private fun currentWarp(player: Player, expected: HelpCenterWarp): Pair<Warp, WarpDirectory>? {
        if (!player.hasPermission("pw.warp") || !expected.visibleInPlayerSection) return null
        val directory = warpDirectory(player, expected.fromShops) ?: return null
        if (directory.warps.none { it.id == expected.id }) return null
        val warp = directory.api.getPlayerWarp(expected.name, player) ?: return null
        if (directory.card(warp) != expected) return null
        return warp to directory
    }

    override fun teleportWarp(player: Player, expected: HelpCenterWarp): Boolean {
        val (warp, directory) = currentWarp(player, expected) ?: return false
        // Never dispatch an unexpected paid travel request, even if the price listener is unavailable.
        val viewer = directory.players[player.uniqueId] ?: return false
        if (warp.getTeleportPrice(viewer, java.util.function.Function.identity()).price != 0.0) return false
        warp.warpLocation.teleportWarp(player, PlayerWarpTeleportEvent.Cause.TELEPORT_COMMAND)
        return true
    }

    override fun loadWarpReviews(player: Player, expected: HelpCenterWarp): HelpCenterWarpReviews? {
        val (warp, directory) = currentWarp(player, expected) ?: return null
        val reviews = warp.warpRate.rates.mapNotNull { (id, entry) ->
            val rating = entry.rate.takeIf { it in 1..5 } ?: return@mapNotNull null
            val comment = entry.description?.lineSequence()?.joinToString(" ")?.trim()?.takeIf(String::isNotEmpty)
            HelpCenterWarpReview(directory.players[id]?.name ?: "Игрок", rating, comment, id == player.uniqueId)
        }.sortedWith(compareByDescending<HelpCenterWarpReview> { it.mine }.thenBy(String.CASE_INSENSITIVE_ORDER) { it.author })
        return HelpCenterWarpReviews(reviews, canReview(player, warp))
    }

    private fun canReview(player: Player, warp: Warp): Boolean =
        player.hasPermission("pw.rate") && warp.uuid != player.uniqueId

    override fun submitWarpReview(player: Player, expected: HelpCenterWarp, rating: Int, comment: String): Boolean {
        val body = comment.trim()
        if (rating !in 1..5 || body.length !in 1..HelpCenterWarpReview.MAX_COMMENT_LENGTH ||
            comment.any(Char::isISOControl)) return false
        val (warp, directory) = currentWarp(player, expected) ?: return false
        if (!canReview(player, warp)) return false
        // PlayerWarps uses underscores for spaces. Check its actual one-argument lookup before dispatch.
        val name = warp.warpName.replace(' ', '_')
        if (name.isBlank() || name.any { it.isWhitespace() || it.isISOControl() }) return false
        if (name != expected.name && directory.api.getPlayerWarp(name, player)?.id != expected.id) return false
        // The player's own command enforces bans, filters and rate limits. A dispatch is not a storage receipt.
        return player.performCommand("pwarp rate $name $rating $body")
    }

    override fun loadHomes(player: Player, timeoutSeconds: Long): CompletableFuture<HelpCenterHomes> {
        if (!Bukkit.getPluginManager().isPluginEnabled("HuskHomes")) {
            return CompletableFuture.failedFuture(IllegalStateException("HuskHomes is unavailable"))
        }
        return runCatching {
            val api = HuskHomesAPI.getInstance()
            val user = api.adaptUser(player)
            val ownerId = player.uniqueId
            val maxSlots = api.getMaxHomeSlots(user).coerceAtLeast(0)
            val warpSlots = runCatching {
                if (!Bukkit.getPluginManager().isPluginEnabled("PlayerWarps")) return@runCatching null
                val warpsApi = playerWarps.readyApi()
                val warpPlayer = checkNotNull(playerWarps.playersById(warpsApi)[player.uniqueId]) {
                    "PlayerWarps viewer is not ready"
                }
                warpPlayer.getUsedWarps(player) to warpPlayer.maximumWarps
            }.getOrNull()
            api.getUserHomes(user)
                .orTimeout(timeoutSeconds, TimeUnit.SECONDS)
                .thenApply { homes ->
                    val snapshots = homes.filter { it.owner.uuid == ownerId }.map { it.snapshot() }
                    HelpCenterHomes(
                        snapshots,
                        snapshots.size,
                        maxOf(maxSlots, snapshots.size),
                        warpSlots?.first,
                        warpSlots?.second,
                    )
                }
        }.getOrElse(CompletableFuture<HelpCenterHomes>::failedFuture)
    }

    override fun loadPublicHomes(player: Player, timeoutSeconds: Long) = withHomes(timeoutSeconds) { api ->
        api.publicHomes.thenApply { homes ->
            homes.filter { it.isPublic }.map { it.snapshot() }
                .sortedWith(compareBy<HelpCenterHome, String>(String.CASE_INSENSITIVE_ORDER) { it.name }
                    .thenBy(String.CASE_INSENSITIVE_ORDER) { it.owner }.thenBy { it.id })
        }
    }

    override fun loadHome(id: UUID, timeoutSeconds: Long) = withHomes(timeoutSeconds) { api ->
        api.getHome(id).thenApply { it.orElse(null)?.snapshot() }
    }

    override fun loadHomeOwners(player: Player, timeoutSeconds: Long) = homeDirectory.load(player, timeoutSeconds)

    override fun loadOwnerHomes(owner: HelpCenterHomeOwner, timeoutSeconds: Long) = withHomes(timeoutSeconds) { api ->
        api.getUserHomes(User.of(owner.id, owner.name)).thenApply { homes ->
            homes.filter { it.owner.uuid == owner.id }.map { it.snapshot() }
        }
    }

    private fun <T> withHomes(timeoutSeconds: Long, load: (HuskHomesAPI) -> CompletableFuture<T>): CompletableFuture<T> =
        runCatching {
            check(Bukkit.getPluginManager().isPluginEnabled("HuskHomes")) { "HuskHomes is unavailable" }
            load(HuskHomesAPI.getInstance()).orTimeout(timeoutSeconds, TimeUnit.SECONDS)
        }.getOrElse { CompletableFuture.failedFuture(it) }

    private fun Home.snapshot() = HelpCenterHome(
        uuid, owner.uuid, owner.name, name, server, world.name, x, y, z, isPublic,
        meta.description.trim().ifEmpty { null },
    )

    override fun loadProfile(player: Player, timeoutSeconds: Long): CompletableFuture<HelpCenterProfile> {
        val location = player.location
        val landsSnapshot = runCatching {
            if (!Bukkit.getPluginManager().isPluginEnabled("Lands")) return@runCatching null
            LandsIntegration.of(ARC.instance).getLandPlayer(player.uniqueId)?.currentLands().orEmpty()
                .filter { it.exists() }.toList()
        }.getOrNull()
        val base = HelpCenterProfile(
            playerName = player.name,
            server = serverName?.takeIf(String::isNotBlank) ?: "—",
            world = location.world.name,
            x = floor(location.x).toInt(),
            y = floor(location.y).toInt(),
            z = floor(location.z).toInt(),
            balance = runCatching {
                currencyBalance(player, "vault")
            }.getOrNull(),
            rank = runCatching {
                if (!Bukkit.getPluginManager().isPluginEnabled("PlaceholderAPI")) return@runCatching null
                me.clip.placeholderapi.PlaceholderAPI.setPlaceholders(player, "%arcranks_rank_name%")
                    .trim()
                    .replace(Regex("(?i)[&§][0-9A-FK-OR]"), "")
                    .takeUnless { it.isBlank() || it.startsWith("%") || it in setOf("…", "?", "unknown") }
            }.getOrNull(),
            homes = null,
            lands = landsSnapshot?.size,
            chatMode = if (ChatModeService.getMode(player.uniqueId).name == "GLOBAL") {
                HelpCenterChatMode.GLOBAL
            } else {
                HelpCenterChatMode.LOCAL
            },
            onlinePlayers = displayOnline(player),
            tokens = runCatching { currencyBalance(player, "tokens") }.getOrNull(),
            claimedChunks = landsSnapshot?.sumOf { it.chunksAmount },
            worldKind = helpCenterWorldKind(location.world.name),
        )
        return loadHomes(player, timeoutSeconds).handle { homes, _ -> base.copy(homes = homes) }
    }

    private fun currencyBalance(player: Player, currencyName: String): String? {
        val amount = HookRegistry.redisEcoHook?.getCachedBalance(player.uniqueId, currencyName)
            ?: if (currencyName == "vault") EconomyModule.getEconomy()?.getBalance(player)?.takeIf(Double::isFinite) else null
        return amount?.takeIf(Double::isFinite)?.let(TextUtil::formatAmount)
    }

    override fun pendingRequests(player: Player): HelpCenterPendingRequests {
        val plugins = Bukkit.getPluginManager()
        val teleport = if (plugins.isPluginEnabled("HuskHomes")) {
            val user = HuskHomesAPI.getInstance().adaptUser(player)
            val request = (plugins.getPlugin("HuskHomes") as BukkitHuskHomes).manager.requests().getLastTeleportRequest(user).orElse(null)
            request != null && request.status == TeleportRequest.Status.PENDING && !request.hasExpired()
        } else false
        val duels = plugins.getPlugin("ArcDuels")?.takeIf { it.isEnabled }
        // Optional public bridge uses JDK types, without inspecting the other plugin's private state.
        val duel = duels?.javaClass?.getMethod("hasIncomingChallenge", java.util.UUID::class.java)
            ?.invoke(duels, player.uniqueId) == true
        return HelpCenterPendingRequests(teleport, duel)
    }

    override fun selectChatMode(player: Player, mode: HelpCenterChatMode): CompletableFuture<Unit> =
        ChatModeService.selectMode(player.uniqueId, ru.arc.chat.ChatMode.valueOf(mode.name)).thenApply { Unit }

    override fun execute(player: Player, command: String): Boolean = Bukkit.dispatchCommand(player, command)

    override fun openDungeons(player: Player): Boolean {
        val service = ru.arc.dungeons.dungeonService()?.takeIf { it.nativeReady() } ?: return false
        service.dungeonAction(player, "menu", emptyList())
        return true
    }

    override fun canOpenGardenBook(player: Player): Boolean =
        ARC.serverName == "survival" && Bukkit.getPluginCommand("garden")?.let { command ->
            command.plugin.name == "ArcGarden" && command.plugin.isEnabled && command.testPermissionSilent(player)
        } == true

    override fun canOpenFishingAtlas(player: Player): Boolean =
        Bukkit.getPluginCommand(HelpCenterCommands.FISHING_ATLAS)?.let { command ->
            command.plugin.name == "ArcFishing" && command.plugin.isEnabled &&
                command.testPermissionSilent(player) && player.hasPermission("arcfishing.use")
        } == true

    override fun canOpenFarmingShop(player: Player): Boolean =
        (ARC.serverName == "spawn" || ARC.serverName == "survival") &&
            Bukkit.getPluginManager().isPluginEnabled("EconomyShopGUI-Premium") &&
            player.hasPermission("economyshopgui.shop") &&
            (player.hasPermission("economyshopgui.shop.all") || player.hasPermission("economyshopgui.shop.farming"))

    override fun canOpenFurnitureRecipes(): Boolean = ItemsCatalogModule.furnitureRecipesEnabled()

    override fun openFurnitureRecipes(player: Player, back: () -> Unit) = ItemsCatalogModule.openFurnitureRecipes(player, back)

    override fun openBackpack(player: Player): Boolean = ru.arc.backpacks.BackpacksModule.openManagement(player)

    override fun openSkillsDialog(player: Player): Boolean {
        if (!AdaptSkills.isAvailable()) return false
        AdaptSkills.open(player)
        return true
    }

    override fun features(): Set<HelpCenterFeature> = HelpCenterFeature.entries
        .filterTo(linkedSetOf()) { feature ->
            (feature.pluginName == null || Bukkit.getPluginManager().isPluginEnabled(feature.pluginName)) &&
                when (feature) {
                    HelpCenterFeature.BLOKBANK -> ru.arc.blokbank.BankActions.available() && BoardManager.isAvailable() &&
                        Bukkit.getPluginManager().isPluginEnabled("RedisEconomy")
                    HelpCenterFeature.BOARD -> BoardManager.isAvailable()
                    HelpCenterFeature.WARDROBE_EFFECTS -> ru.arc.cosmetics.WardrobeParticlesGateway.ready("arc_angler")
                    HelpCenterFeature.CONTRACTS -> ru.arc.commands.arc.subcommands.ContractsSubCommand.isAvailable()
                    HelpCenterFeature.PARKOUR -> ru.arc.parkour.ArcParkourModule.isAvailable()
                    HelpCenterFeature.BACKPACKS -> ru.arc.backpacks.BackpacksModule.isAvailable()
                    HelpCenterFeature.SKILLS -> AdaptSkills.isAvailable() ||
                        Bukkit.getPluginManager().run { isPluginEnabled("AuraSkills") && !isPluginEnabled("Adapt") }
                    HelpCenterFeature.FARMS -> ARC.serverName == "spawn" && Bukkit.getPluginCommand("arcfarms")?.let { command ->
                        command.plugin.name == feature.pluginName && command.executor !== command.plugin
                    } == true
                    HelpCenterFeature.MINE_LIFT -> Bukkit.getPluginCommand("arcfarms:minelift")?.let { command ->
                        command.executor !== command.plugin
                    } == true
                    else -> true
                }
        }

    override fun onlinePlayers(): List<HelpCenterPlayer> {
        val networkPlayers = PlayerManager.getPlayerUuids()
            .mapNotNull(PlayerManager::getPlayerData)
            .map { HelpCenterPlayer(it.uuid, it.username, it.server.takeIf(String::isNotBlank)) }
        if (networkPlayers.isNotEmpty()) return networkPlayers

        return Bukkit.getOnlinePlayers().map { player ->
            HelpCenterPlayer(player.uniqueId, player.name, ARC.serverName?.takeIf(String::isNotBlank))
        }
    }

    override fun context(player: Player): HelpCenterContext {
        val location = player.location
        val features = features()
        val item = player.inventory.itemInMainHand.takeUnless { it.type.isAir }?.let { stack ->
            val customId = if (HelpCenterFeature.ITEMS in features) {
                runCatching { CustomStack.byItemStack(stack)?.namespacedID }.getOrNull()
            } else {
                null
            }
            HelpCenterHeldItem(
                displayName = stack.displayNamePlain?.takeIf(String::isNotBlank)
                    ?: stack.type.name.lowercase().replace('_', ' '),
                material = stack.type.name,
                amount = stack.amount.coerceAtLeast(1),
                itemsAdderId = customId,
            )
        }
        val area = if (HelpCenterFeature.LANDS in features) {
            runCatching { LandsIntegration.of(ARC.instance).getArea(location) }.getOrNull()
        } else {
            null
        }
        val land = area?.land
        return HelpCenterContext(
            server = serverName?.takeIf(String::isNotBlank) ?: "—",
            world = location.world.name,
            worldKind = helpCenterWorldKind(location.world.name),
            x = floor(location.x).toInt(),
            y = floor(location.y).toInt(),
            z = floor(location.z).toInt(),
            heldItem = item,
            landName = land?.name,
            landOwner = land?.ownerUID == player.uniqueId,
            features = features,
        )
    }

    override fun settings(player: Player): HelpCenterSettingSnapshot {
        val trails = Bukkit.getPluginManager().getPlugin("Trails")?.takeIf { it.isEnabled }
        fun trailsState(methodName: String): Boolean? = trails?.let { plugin ->
            runCatching {
                val method = plugin.javaClass.methods.single { candidate ->
                    candidate.name == methodName && candidate.parameterTypes.contentEquals(arrayOf(java.util.UUID::class.java))
                }
                method.invoke(plugin, player.uniqueId) as Boolean
            }.getOrNull()
        }
        return HelpCenterSettingSnapshot(
            chatMode = if (ChatModeService.getMode(player.uniqueId).name == "GLOBAL") {
                HelpCenterChatMode.GLOBAL
            } else {
                HelpCenterChatMode.LOCAL
            },
            trailsEnabled = trailsState("trailsEnabled"),
            particlesEnabled = ru.arc.cosmetics.WardrobeParticlesGateway.shownTo(player.uniqueId),
        )
    }
}

internal fun helpCenterWorldKind(worldName: String): HelpCenterWorldKind {
    val normalized = worldName.lowercase()
    return when {
        normalized.contains("mining") || normalized.contains("resource") -> HelpCenterWorldKind.MINING
        normalized.contains("biome") || normalized.contains("iris") -> HelpCenterWorldKind.NEW_BIOMES
        normalized == "world" || normalized.contains("survival") || normalized.contains("vanilla") -> HelpCenterWorldKind.VANILLA
        else -> HelpCenterWorldKind.OTHER
    }
}
