package ru.arc.helpcenter

import com.Zrips.CMI.CMI
import com.olziedev.playerwarps.api.PlayerWarpsAPI
import com.olziedev.playerwarps.api.events.warp.PlayerWarpTeleportEvent
import dev.lone.itemsadder.api.CustomStack
import me.angeschossen.lands.api.LandsIntegration
import net.william278.huskhomes.BukkitHuskHomes
import net.william278.huskhomes.teleport.TeleportRequest
import net.william278.huskhomes.api.HuskHomesAPI
import org.bukkit.Bukkit
import org.bukkit.entity.Player
import ru.arc.ARC
import ru.arc.adapt.AdaptSkills
import ru.arc.config.ArcRuntimeProfile
import ru.arc.chat.ChatModeService
import ru.arc.core.modules.EconomyModule
import ru.arc.hooks.HookRegistry
import ru.arc.hooks.CachedPlayerWarps
import ru.arc.hooks.HomePlacementPolicy
import ru.arc.itemcatalog.ItemsCatalogModule
import ru.arc.lands.currentLands
import ru.arc.slimefunmenu.SlimefunMenuModule
import ru.arc.util.TextUtil
import ru.arc.util.displayNamePlain
import ru.arc.xserver.playerlist.PlayerManager
import java.util.concurrent.CompletableFuture
import java.util.concurrent.TimeUnit
import kotlin.math.floor

interface HelpCenterGateway {
    val serverName: String?

    fun loadHomes(player: Player, timeoutSeconds: Long): CompletableFuture<HelpCenterHomes>

    fun loadPublicHomes(player: Player, timeoutSeconds: Long): CompletableFuture<List<HelpCenterPublicHome>>

    fun loadWarps(player: Player): List<HelpCenterWarp>

    fun teleportWarp(player: Player, expected: HelpCenterWarp): Boolean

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

    fun canOpenIslandsMenu(): Boolean = false

    fun openIslandsMenu(player: Player): Boolean = false
}

internal val HelpCenterGateway.canPlaceHome: Boolean
    get() = HomePlacementPolicy.canPlace(serverName)

class BukkitHelpCenterGateway : HelpCenterGateway {
    private val playerWarps = CachedPlayerWarps()
    override val serverName: String? get() = ARC.serverName

    override fun loadWarps(player: Player): List<HelpCenterWarp> {
        check(Bukkit.getPluginManager().isPluginEnabled("PlayerWarps")) { "PlayerWarps is unavailable" }
        val api = playerWarps.readyApi()
        val owners = playerWarps.playersById(api)
        val viewer = checkNotNull(owners[player.uniqueId]) { "PlayerWarps viewer is not ready" }
        val consoleId = api.consoleUUID
        return api.getPlayerWarps(false, player).map { warp ->
            val location = warp.warpLocation
            // Warp.getWarpPlayer() can hydrate an offline owner; getName retains its native fallback.
            val ownerId = warp.uuid
            val ownerName = if (ownerId == null || ownerId == consoleId) api.consoleName else {
                checkNotNull(owners[ownerId]) { "PlayerWarps warp owner is not ready" }.name ?: api.consoleName
            }
            val price = warp.getTeleportPrice(viewer, java.util.function.Function.identity())
            HelpCenterWarp(
                id = warp.id,
                name = warp.warpName,
                owner = ownerName,
                server = location.warpServer,
                world = location.world,
                x = location.x, y = location.y, z = location.z,
                description = warp.getWarpDescription(false)?.trim()?.takeIf(String::isNotEmpty),
                price = price.price,
                currencies = price.currencyNames.toMap(),
                priceLabel = org.bukkit.ChatColor.stripColor(org.bukkit.ChatColor.translateAlternateColorCodes(
                    '&', price.getPrefix(TextUtil.formatAmount(price.price)),
                )).orEmpty(),
            )
        }.sortedWith(compareBy(String.CASE_INSENSITIVE_ORDER) { it.name })
    }

    override fun teleportWarp(player: Player, expected: HelpCenterWarp): Boolean {
        // Keep the confirmed destination and quote; PlayerWarps owns the normal
        // access, cooldown, safety, payment and network-transfer checks.
        val current = loadWarps(player).firstOrNull { it.id == expected.id } ?: return false
        if (current != expected || !player.hasPermission("pw.warp")) return false
        val warp = PlayerWarpsAPI.getInstance().getPlayerWarp(current.name, player) ?: return false
        if (warp.id != expected.id) return false
        warp.warpLocation.teleportWarp(player, PlayerWarpTeleportEvent.Cause.TELEPORT_COMMAND)
        return true
    }

    override fun loadHomes(player: Player, timeoutSeconds: Long): CompletableFuture<HelpCenterHomes> {
        if (!Bukkit.getPluginManager().isPluginEnabled("HuskHomes")) {
            return CompletableFuture.failedFuture(IllegalStateException("HuskHomes is unavailable"))
        }
        return runCatching {
            val api = HuskHomesAPI.getInstance()
            val user = api.adaptUser(player)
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
                    val snapshots = homes.map { home ->
                        HelpCenterHome(
                            name = home.name,
                            server = home.server,
                            world = home.world.name,
                            x = floor(home.x).toInt(),
                            y = floor(home.y).toInt(),
                            z = floor(home.z).toInt(),
                            isPublic = home.isPublic,
                        )
                    }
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

    override fun loadPublicHomes(player: Player, timeoutSeconds: Long): CompletableFuture<List<HelpCenterPublicHome>> {
        if (!Bukkit.getPluginManager().isPluginEnabled("HuskHomes")) {
            return CompletableFuture.failedFuture(IllegalStateException("HuskHomes is unavailable"))
        }
        return runCatching {
            HuskHomesAPI.getInstance().publicHomes
                .orTimeout(timeoutSeconds, TimeUnit.SECONDS)
                .thenApply { homes ->
                    homes.asSequence()
                        .filter { it.isPublic }
                        .map { home ->
                            HelpCenterPublicHome(
                                identifier = home.safeIdentifier,
                                name = home.name,
                                owner = home.owner.name,
                                server = home.server,
                                world = home.world.name,
                                x = floor(home.x).toInt(),
                                y = floor(home.y).toInt(),
                                z = floor(home.z).toInt(),
                                description = home.meta.description.trim().takeIf(String::isNotEmpty),
                            )
                        }
                        .sortedWith(compareBy(String.CASE_INSENSITIVE_ORDER) { it.name })
                        .toList()
                }
        }.getOrElse(CompletableFuture<List<HelpCenterPublicHome>>::failedFuture)
    }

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
            onlinePlayers = onlinePlayers().size,
            tokens = runCatching { currencyBalance(player, "tokens") }.getOrNull(),
            claimedChunks = landsSnapshot?.sumOf { it.chunksAmount },
            worldKind = worldKind(location.world.name),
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

    override fun canOpenIslandsMenu(): Boolean =
        ARC.instance.isEnabled && ARC.instance.runtimeProfile == ArcRuntimeProfile.SLIMEFUN

    override fun openBackpack(player: Player): Boolean = ru.arc.backpacks.BackpacksModule.openManagement(player)

    override fun openSkillsDialog(player: Player): Boolean {
        if (!AdaptSkills.isAvailable()) return false
        AdaptSkills.open(player)
        return true
    }

    override fun openIslandsMenu(player: Player): Boolean {
        if (!player.isOnline || !canOpenIslandsMenu()) return false
        SlimefunMenuModule.open(player)
        return true
    }

    override fun features(): Set<HelpCenterFeature> = HelpCenterFeature.entries
        .filterTo(linkedSetOf()) { feature ->
            (feature.pluginName == null || Bukkit.getPluginManager().isPluginEnabled(feature.pluginName)) &&
                when (feature) {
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
            worldKind = worldKind(location.world.name),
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
            particlesEnabled = runCatching {
                me.clip.placeholderapi.PlaceholderAPI.setPlaceholders(player, "%playerparticles_can_see_particles%")
                    .trim().toBooleanStrictOrNull()
            }.getOrNull(),
        )
    }

    private fun worldKind(worldName: String): HelpCenterWorldKind {
        val normalized = worldName.lowercase()
        return when {
            normalized.contains("mining") || normalized.contains("resource") -> HelpCenterWorldKind.MINING
            normalized.contains("biome") || normalized.contains("iris") -> HelpCenterWorldKind.NEW_BIOMES
            normalized == "world" || normalized.contains("survival") || normalized.contains("vanilla") -> HelpCenterWorldKind.VANILLA
            else -> HelpCenterWorldKind.OTHER
        }
    }
}
