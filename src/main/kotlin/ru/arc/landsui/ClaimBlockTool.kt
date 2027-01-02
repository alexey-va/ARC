package ru.arc.landsui

import io.papermc.paper.event.player.PlayerArmSwingEvent
import io.papermc.paper.event.player.PrePlayerAttackEntityEvent
import me.angeschossen.lands.api.LandsIntegration
import me.angeschossen.lands.api.events.land.claiming.selection.LandClaimSelectionEvent
import me.angeschossen.lands.api.flags.type.Flags
import me.angeschossen.lands.api.land.Land
import me.angeschossen.lands.api.land.enums.LandType
import me.angeschossen.lands.api.limits.Limit
import me.angeschossen.lands.api.player.Selection
import me.angeschossen.lands.api.player.claiming.ClaimResult
import org.bukkit.Location
import org.bukkit.GameMode
import org.bukkit.Material
import org.bukkit.Bukkit
import org.bukkit.event.EventHandler
import org.bukkit.event.EventPriority
import org.bukkit.event.Event
import org.bukkit.event.HandlerList
import org.bukkit.event.Listener
import org.bukkit.event.block.Action
import org.bukkit.event.player.PlayerInteractEvent
import org.bukkit.event.player.PlayerInteractEntityEvent
import org.bukkit.event.player.PlayerInteractAtEntityEvent
import org.bukkit.event.player.PlayerQuitEvent
import org.bukkit.event.player.PlayerTeleportEvent
import org.bukkit.event.player.PlayerChangedWorldEvent
import org.bukkit.event.entity.PlayerDeathEvent
import org.bukkit.inventory.EquipmentSlot
import ru.arc.board.BoardManager
import ru.arc.lands.bypassesClaimLimits
import ru.arc.lands.claimedChunkCount
import ru.arc.onboarding.ClaimBlockIdentity
import ru.arc.onboarding.OnboardingModule
import org.bukkit.entity.Player
import ru.arc.ARC
import ru.arc.backpacks.BackpacksModule
import ru.arc.core.LifecycleTaskScope
import ru.arc.core.whenCompleteSync
import ru.arc.util.Logging.error
import ru.arc.util.TextUtil
import net.kyori.adventure.text.Component
import ru.arc.ui.ControlIcons
import net.kyori.adventure.text.minimessage.tag.resolver.Placeholder
import java.util.UUID
import java.util.concurrent.CompletableFuture

internal data class ClaimRadiusPreview(
    val center: LandsUiClaim,
    val landName: String,
    val radius: Int,
    val additional: Int = 0,
    val price: Double? = null,
    val problem: String? = null,
)

/** Owns the reusable claim-block request without touching the held item. */
internal class ClaimBlockTool(
    private val settings: LandsUiSettings,
    private val lands: LandsIntegration = LandsIntegration.of(ARC.instance),
    val pricing: LandsClaimExpansionQuote? = null,
) : AutoCloseable, Listener {
    private val tasks = LifecycleTaskScope()
    private val pending = mutableMapOf<UUID, Pending>()
    private var menu: ClaimLandMenu? = null
    private val menuClickAfter = mutableMapOf<UUID, Long>()
    private val menuRetries = mutableMapOf<UUID, Long>()
    private var tick = 0L

    private data class Pending(
        val player: UUID,
        val target: Location,
        val radius: Int,
        val expected: ClaimRadiusPreview?,
        var selection: Selection? = null,
    )

    fun start() {
        menu = ClaimLandMenu(
            ARC.instance,
            title = { name -> ControlIcons.instruction(
                settings.text("panel-title"), Placeholder.component("land", Component.text(name.take(24))),
            ) },
            labels = LandsUiPanelAction.entries.associateWith {
                TextUtil.mm(settings.text("panel-${it.name.lowercase(java.util.Locale.ROOT).replace('_', '-')}"))
            },
        )
        Bukkit.getPluginManager().registerEvents(this, ARC.instance)
        tasks.runTimer(1L, 1L) {
            tick++
            Bukkit.getOnlinePlayers().forEach { player ->
                if (tick < (menuRetries[player.uniqueId] ?: 0L)) return@forEach
                try {
                    val land = menuLand(player)
                    if (land == null) clearMenu(player) else {
                        val id = land.ulid.toString()
                        menu?.show(player, id, land.name, OnboardingModule.claimGuide?.expansionCostText(player, id))
                    }
                    menuRetries.remove(player.uniqueId)
                } catch (failure: Exception) {
                    clearMenu(player)
                    // Blocked placement is a normal result; only unexpected failures back off.
                    menuRetries[player.uniqueId] = tick + 100L
                    error("Claim land menu failed for {}; retrying in 5 seconds", player.name, failure)
                }
            }
        }
    }

    private fun menuLand(player: Player): Land? {
        if (!player.isOnline || player.isDead || player.gameMode == GameMode.SPECTATOR ||
            player.gameMode == GameMode.ADVENTURE || RegionToolItem.matches(player.inventory.itemInMainHand) ||
            ClaimBlockIdentity.heldRadius(player) == null || lands.getWorld(player.world) == null
        ) return null
        val at = player.location
        // Only wilderness falls back to the selected settlement. A foreign claim always wins.
        val land = lands.getLandByUnloadedChunk(player.world, at.blockX shr 4, at.blockZ shr 4)
            ?: lands.getLandPlayer(player.uniqueId)?.getEditLand(false)
        return land?.takeIf { it.exists() && it.isTrusted(player.uniqueId) }
    }

    fun diagnostics() = "claimPanels=${menu?.activeCount ?: 0} pendingClaims=${pending.size} panelRetries=${menuRetries.size}"

    fun hasMenu(player: Player): Boolean = menu?.contains(player.uniqueId) == true

    fun isLookingAtMenu(player: Player): Boolean = menu?.isLookingAt(player) == true

    fun isMenuTarget(player: Player): Boolean {
        val active = menu ?: return false
        if (active.target(player) == null) return false
        val id = active.landId(player.uniqueId) ?: return false
        return menuLand(player)?.ulid?.toString() == id
    }

    private fun interceptMenu(player: Player, hand: EquipmentSlot?): Boolean {
        if (hand != EquipmentSlot.HAND && hand != EquipmentSlot.OFF_HAND) return false
        val active = menu ?: return false
        val action = active.target(player) ?: return false
        if (BackpacksModule.isStorageOpen(player)) return false
        if (ClaimBlockIdentity.heldRadius(player) == null || RegionToolItem.matches(player.inventory.itemInMainHand)) return false
        // A visible button may outlive its settlement or permissions by one tick. Swallow the
        // stale gesture, including the off-hand duplicate, before it can claim the block behind it.
        val id = active.landId(player.uniqueId) ?: return true
        if (menuLand(player)?.ulid?.toString() != id) return true
        if (hand == EquipmentSlot.HAND && tick >= (menuClickAfter[player.uniqueId] ?: 0L)) {
            menuClickAfter[player.uniqueId] = tick + 5
            LandsUiModule.openPanelAction(player, id, action)
        }
        return true
    }

    @EventHandler(priority = EventPriority.HIGHEST)
    fun interact(event: PlayerInteractEvent) {
        if (BoardManager.isSigning(event.player.uniqueId)) return
        if (event.action != Action.PHYSICAL && interceptMenu(event.player, event.hand)) {
            event.isCancelled = true
            return
        }
        if (event.action != Action.RIGHT_CLICK_BLOCK) return
        val player = event.player
        if (RegionToolItem.matches(player.inventory.itemInMainHand)) return
        if (event.hand == EquipmentSlot.OFF_HAND && ClaimBlockIdentity.matches(player.inventory.itemInMainHand)) {
            event.isCancelled = true
            return
        }
        val item = event.item ?: return
        val radius = ClaimBlockIdentity.radius(item) ?: return
        if (event.useItemInHand() == Event.Result.DENY) return
        // Deny native consumption before optional HUD calls, including incompatible providers.
        event.isCancelled = true
        if (OnboardingModule.claimGuide?.isMenuTarget(player) == true) return
        if (player.gameMode == GameMode.SPECTATOR || player.gameMode == GameMode.ADVENTURE || player.isDead) return
        if (lands.configuration.mainConfig.getBoolean("land.claimblock.only-owner") && !ClaimBlockIdentity.usableBy(item, player)) {
            player.sendMessage(TextUtil.mm(settings.text("claim-place-owner")))
            return
        }
        val block = event.clickedBlock ?: return
        val target = if (block.isReplaceable) block else block.getRelative(event.blockFace)
        if (target.y !in player.world.minHeight until player.world.maxHeight) return
        place(player, target.location, radius)
    }

    /** The dialog targets the chunk underfoot, independently of the block currently under the crosshair. */
    fun preview(player: Player, landId: String, radius: Int): ClaimRadiusPreview? {
        val land = menuLand(player)?.takeIf { it.ulid.toString() == landId } ?: return null
        val at = player.location
        val center = LandsUiClaim(landId, player.world.uid, at.blockX shr 4, at.blockZ shr 4)
        val lp = lands.getLandPlayer(player.uniqueId) ?: return null
        val item = player.inventory.itemInMainHand.takeIf(ClaimBlockIdentity::matches) ?: player.inventory.itemInOffHand
        fun blocked(reason: String, count: Int = 0) = ClaimRadiusPreview(center, land.name, radius, count, problem = reason)
        if (lands.configuration.mainConfig.getBoolean("land.claimblock.only-owner") && !ClaimBlockIdentity.usableBy(item, player))
            return blocked("claim-place-owner")
        if (lp.selection != null) return blocked("claim-place-selection-active")
        if (!land.defaultArea.hasRoleFlag(lp, Flags.LAND_CLAIM, Material.GRASS_BLOCK, false))
            return blocked("claim-place-no-permission")
        val calculator = pricing ?: return blocked("claim-radius-no-price")
        val square = calculator.square(at, radius, land)
        square.problem?.let { return blocked(it) }
        val additional = square.additional
        if (additional == 0) return blocked("claim-radius-owned")
        if (!lp.bypassesClaimLimits()) {
            val playerLimit = lp.getLimit(Limit.PLAYER_CHUNKS)
            if (playerLimit >= 0 && additional > playerLimit - lp.claimedChunkCount())
                return blocked("claim-radius-player-limit", additional)
            if (land.landType == LandType.LAND) {
                val landLimit = land.getLimit(Limit.LAND_SIZE)
                val used = if (lands.configuration.mainConfig.getBoolean("land.claim-limits-per-world"))
                    land.getContainer(player.world)?.chunks?.size ?: 0 else land.chunksAmount
                if (landLimit >= 0 && additional > landLimit - used)
                    return blocked("claim-radius-land-limit", additional)
            }
        }
        val price = calculator.fee(player, lp, land, additional, cached = false) ?: return blocked("claim-radius-no-price", additional)
        return ClaimRadiusPreview(center, land.name, radius, additional, price)
    }

    // Lands filters vetoed chunks before dispatching this event. Only guard our dialog's
    // own selection. Other tools and ordinary placement retain their native behavior.
    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    fun checkClaimSquare(event: LandClaimSelectionEvent) {
        val request = pending.values.firstOrNull { it.selection === event.selection } ?: return
        val expected = request.expected ?: return
        if (event.affectedChunks.size != expected.additional || event.land.ulid.toString() != expected.center.landId)
            event.isCancelled = true
    }

    fun confirm(player: Player, preview: ClaimRadiusPreview) {
        if (preview.problem != null || preview.price == null || preview.additional <= 0) return
        val at = player.location
        val center = preview.center
        if (player.world.uid != center.worldId || at.blockX shr 4 != center.chunkX || at.blockZ shr 4 != center.chunkZ) {
            player.sendMessage(TextUtil.mm(settings.text("claim-radius-stale")))
            return
        }
        place(player, at, preview.radius, preview)
    }

    /** Starts one native, aggregate Lands claim. The item is deliberately unchanged. */
    fun place(player: Player, target: Location, radius: Int, expected: ClaimRadiusPreview? = null) {
        require(radius in 0..4) { "Claim radius must be in 0..4" }
        val snapshot = target.clone()
        tasks.runSync {
            if (!player.isOnline || player.world != snapshot.world || lands.getWorld(player.world) == null) return@runSync
            if (pending.containsKey(player.uniqueId)) {
                player.sendMessage(TextUtil.mm(settings.text("claim-place-working")))
                return@runSync
            }
            val lp = lands.getLandPlayer(player.uniqueId)
            if (lp == null) {
                player.sendMessage(TextUtil.mm(settings.text("claim-place-failed")))
                return@runSync
            }
            if (lp.selection != null) {
                player.sendMessage(TextUtil.mm(settings.text("claim-place-selection-active")))
                return@runSync
            }

            val request = Pending(player.uniqueId, snapshot, radius, expected)
            pending[player.uniqueId] = request
            try {
                val occupied = lands.getLandByUnloadedChunk(
                    snapshot.world,
                    snapshot.blockX shr 4,
                    snapshot.blockZ shr 4,
                )
                // A panel confirmation must never create a new settlement or silently switch targets.
                val selected = if (expected == null) lp.getEditLand(false)?.takeIf { it.exists() }
                    else menuLand(player)?.takeIf { it.ulid.toString() == expected.center.landId }
                if (expected != null && selected == null) {
                    finish(request, player, "claim-radius-stale")
                    return@runSync
                }
                if (occupied != null && (selected == null || occupied.ulid != selected.ulid)) {
                    finish(request, player, "claim-place-occupied")
                    return@runSync
                }

                if (selected != null && !selected.defaultArea.hasRoleFlag(lp, Flags.LAND_CLAIM, Material.GRASS_BLOCK, false)) {
                    finish(request, player, "claim-place-no-permission")
                    return@runSync
                }
                val landFuture = if (selected != null) CompletableFuture.completedFuture<Land?>(selected)
                    else createLand(player, snapshot, lp)
                val token = tasks.token()
                landFuture.whenCompleteSync(tasks, token) { land, failure ->
                    try {
                        if (failure != null || land == null || !land.exists()) {
                            finish(request, player, "claim-place-failed", failure)
                            return@whenCompleteSync
                        }
                        if (!player.isOnline || player.world != snapshot.world || lp.selection != null) {
                            finish(request, player, "claim-place-failed")
                            return@whenCompleteSync
                        }
                        if (expected != null && preview(player, expected.center.landId, radius) != expected) {
                            finish(request, player, "claim-radius-stale")
                            return@whenCompleteSync
                        }
                        if (selected == null && lp.getEditLand(false) == null) lp.setEditLand(land)
                        val selection = Selection.of(lp, false, false, true)
                        request.selection = selection
                        val edge = selectionEdge(snapshot, radius)
                        selection.setPos1(edge.first)
                        selection.setPos2(edge.second)
                        selection.claim(land, false, true).whenCompleteSync(tasks, token) { result, claimFailure ->
                            if (claimFailure != null || result != ClaimResult.SUCCESS && result != ClaimResult.IGNOREABLE) {
                                finish(request, player, "claim-place-failed", claimFailure)
                            } else try {
                                val complete = expected == null || pricing?.square(snapshot, radius, land) == ClaimSquare(0)
                                finish(request, player, if (complete) "claim-place-done" else "claim-radius-incomplete")
                            } catch (failure: Exception) {
                                finish(request, player, "claim-place-failed", failure)
                            }
                        }
                    } catch (failure: Exception) {
                        finish(request, player, "claim-place-failed", failure)
                    }
                }
            } catch (failure: Exception) {
                finish(request, player, "claim-place-failed", failure)
            }
        }
    }

    override fun close() {
        HandlerList.unregisterAll(this)
        menu?.close()
        menu = null
        menuClickAfter.clear()
        menuRetries.clear()
        pending.values.toList().forEach { it.selection?.disable() }
        pending.clear()
        tasks.close()
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    fun swingMenu(event: PlayerArmSwingEvent) {
        if (interceptMenu(event.player, event.hand)) event.isCancelled = true
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = false)
    fun entityMenu(event: PlayerInteractEntityEvent) {
        if (interceptMenu(event.player, event.hand)) event.isCancelled = true
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = false)
    fun entityAtMenu(event: PlayerInteractAtEntityEvent) = entityMenu(event)

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = false)
    fun attackMenu(event: PrePlayerAttackEntityEvent) {
        if (interceptMenu(event.player, EquipmentSlot.HAND)) event.isCancelled = true
    }

    private fun clearMenu(player: Player) {
        menu?.hide(player.uniqueId)
        menuClickAfter.remove(player.uniqueId)
    }

    @EventHandler fun quitMenu(event: PlayerQuitEvent) {
        clearMenu(event.player)
        menuRetries.remove(event.player.uniqueId)
    }
    private fun resetMenu(player: Player) {
        clearMenu(player)
        menuRetries.remove(player.uniqueId)
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    fun teleportMenu(event: PlayerTeleportEvent) = resetMenu(event.player)
    @EventHandler fun worldMenu(event: PlayerChangedWorldEvent) = resetMenu(event.player)
    @EventHandler fun deathMenu(event: PlayerDeathEvent) = resetMenu(event.entity)

    private fun finish(request: Pending, player: Player, key: String?, failure: Throwable? = null) {
        if (pending[request.player] !== request) return
        pending.remove(request.player)
        request.selection?.disable()
        if (failure != null) {
            error("Reusable claim-block request failed for {}", player.name, failure)
        }
        if (key != null && player.isOnline) player.sendMessage(TextUtil.mm(settings.text(key)))
    }

    @Suppress("UNCHECKED_CAST")
    private fun createLand(player: Player, target: Location, lp: me.angeschossen.lands.api.player.LandPlayer): CompletableFuture<Land?> =
        Land.of(player.name, null, LandType.LAND, target, lp, false, false) as CompletableFuture<Land?>

    private fun selectionEdge(target: Location, radius: Int): Pair<Location, Location> {
        val world = requireNotNull(target.world)
        val centerX = target.blockX shr 4
        val centerZ = target.blockZ shr 4
        val min = Location(world, ((centerX - radius) shl 4).toDouble(), world.minHeight.toDouble(), ((centerZ - radius) shl 4).toDouble())
        val max = Location(world, (((centerX + radius + 1) shl 4) - 1).toDouble(), (world.maxHeight - 1).toDouble(), (((centerZ + radius + 1) shl 4) - 1).toDouble())
        return min to max
    }
}
