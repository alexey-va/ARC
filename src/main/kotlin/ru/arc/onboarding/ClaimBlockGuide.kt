package ru.arc.onboarding

import me.angeschossen.lands.api.LandsIntegration
import me.angeschossen.lands.api.land.Land
import net.kyori.adventure.text.Component
import org.bukkit.Bukkit
import org.bukkit.Color
import org.bukkit.FluidCollisionMode
import org.bukkit.GameMode
import org.bukkit.Location
import org.bukkit.Material
import org.bukkit.entity.Display
import org.bukkit.entity.Player
import org.bukkit.entity.TextDisplay
import org.bukkit.event.EventHandler
import org.bukkit.event.Listener
import org.bukkit.event.EventPriority
import org.bukkit.event.player.PlayerInteractEvent
import org.bukkit.event.entity.PlayerDeathEvent
import org.bukkit.event.player.PlayerChangedWorldEvent
import org.bukkit.event.player.PlayerQuitEvent
import org.bukkit.event.player.PlayerTeleportEvent
import org.joml.Matrix4f
import ru.arc.ARC
import ru.arc.backpacks.BackpacksModule
import ru.arc.core.BudgetedTaskQueue
import ru.arc.core.LifecycleTaskScope
import ru.arc.landsui.LandsUiModule
import ru.arc.landsui.RegionToolItem
import ru.arc.paper.display.PaperPacketDisplays
import ru.arc.util.Logging.error
import java.util.UUID

/** Read-only Lands guidance. All entities are transient and visible to just their owner. */
internal class ClaimBlockGuide(
    private val config: OnboardingConfig,
    particleColors: Set<Int>,
    private val hud: ClaimGuideHud = ClaimGuideHud(),
    private val work: BudgetedTaskQueue = ARC.instance.nativeWork,
    private val displays: PaperPacketDisplays = PaperPacketDisplays(ARC.instance, "claim-guide", work),
) : Listener, AutoCloseable {
    private val integration = LandsIntegration.of(ARC.instance)
    private val tasks = LifecycleTaskScope()
    private val particles = ClaimGuideParticles.create(particleColors)
    private val sessions = mutableMapOf<UUID, Session>()
    private val views = mutableMapOf<UUID, ClaimGuideView>()
    private val failedViewers = mutableSetOf<UUID>()
    private val text = OnboardingConfig.CLAIM_TEXT.keys.associateWith(config::claimText)
    private var tick = 0L

    private class Session(val viewerId: UUID, val world: UUID, displays: PaperPacketDisplays, work: BudgetedTaskQueue) {
        val scene = ClaimGuideScene(displays, viewerId, work)
        var map = ClaimGuideMap(emptyMap(), emptyMap())
        var mapCenter: GuideChunk? = null
        var refreshAt = 0L
        var label: TextDisplay? = null
        var anchor: Location? = null
        var clickAfter = 0L
        var successUntil = 0L
        val confirmed = linkedSetOf<GuideChunk>()
        var aimed: GuideChunk? = null
        var radius = 0
        var expansionCost: Component? = null
        var costLandId: String? = null
    }

    fun start() {
        tasks.runTimer(1L, 1L) {
            tick++
            Bukkit.getOnlinePlayers().forEach { player ->
                try {
                    val glowing = !LandsUiModule.isLookingAtClaimMenu(player)
                    sessions[player.uniqueId]?.let { session ->
                        session.anchor = claimGuideAnchor(session.anchor, player.eyeLocation, player.isSneaking)
                    }
                    if (tick == 1L || tick % 5L == 0L) update(player, glowing)
                    sessions[player.uniqueId]?.let { session ->
                        val eye = session.anchor ?: player.eyeLocation
                        val view = view(player)
                        followClaimGuideDisplay(session.label, claimGuideLabelLocation(eye, view.labelOffset))
                        val y = claimGuideBorderY(player.eyeLocation.y, view.snapBlocks, view.gridOffset)
                        session.scene.move(y, view.snapBlocks > 0, glowing, tick)
                        session.scene.sparkle(player, tick)
                    }
                } catch (failure: Exception) {
                    // Stop this viewer until reconnect, avoiding a 4 Hz error loop.
                    clear(player)
                    failedViewers += player.uniqueId
                    error("Claim guide failed for {} in {}; disabled until reconnect", player.name, player.world.name, failure)
                }
            }
        }
    }

    private fun update(player: Player, glowing: Boolean = !LandsUiModule.isLookingAtClaimMenu(player)) {
        if (player.uniqueId in failedViewers) return
        if (RegionToolItem.matches(player.inventory.itemInMainHand)) { clear(player); return }
        if (!config.allowsWorld(player.world.name) || player.isDead || player.gameMode == GameMode.SPECTATOR) {
            clear(player)
            return
        }
        val heldRadius = ClaimBlockIdentity.radius(player.inventory.itemInMainHand)
            ?: ClaimBlockIdentity.radius(player.inventory.itemInOffHand)
        val holding = heldRadius != null
        particles?.holding(player.uniqueId, holding)
        var session = sessions[player.uniqueId]
        if (session != null && session.world != player.world.uid) {
            clear(player)
            session = null
        }
        if (!holding && (session == null || tick >= session.successUntil)) {
            clear(player)
            return
        }
        if (session == null) {
            session = Session(player.uniqueId, player.world.uid, displays, work).also { it.anchor = player.eyeLocation }
            sessions[player.uniqueId] = session
        }
        if (heldRadius != null && heldRadius != session.radius) {
            session.radius = heldRadius
            session.confirmed.clear()
            session.successUntil = 0
        }
        val world = player.world
        // Lands may be enabled while this world is excluded from claiming. Keep the guide visible.
        val claimsAvailable = integration.getWorld(world) != null
        val hit = if (claimsAvailable) player.rayTraceBlocks(5.0, FluidCollisionMode.NEVER) else null
        val hitBlock = hit?.hitBlock
        val placement = hitBlock?.let { block ->
            if (block.isReplaceable) block else hit.hitBlockFace?.let(block::getRelative)
        }?.takeIf { it.y in player.world.minHeight until player.world.maxHeight }
        val success = claimsAvailable && tick < session.successUntil && (!holding || placement == null ||
            GuideChunk(placement.x shr 4, placement.z shr 4) in session.confirmed)
        val target = if (success) session.aimed?.takeIf { it in session.confirmed } ?: session.confirmed.first()
            else claimGuideTarget(placement?.x, placement?.z, player.location.blockX, player.location.blockZ)
        if (!success && session.aimed != target) {
            session.aimed = target
            session.confirmed.clear()
            session.successUntil = 0
        }
        if (!world.isChunkLoaded(target.x, target.z)) {
            clearVisuals(session)
            return
        }
        val footprint = if (success) session.confirmed.toSet() else claimGuideChunks(target, session.radius)
        val claims = if (claimsAvailable) footprint.associateWith {
            integration.getLandByUnloadedChunk(world, it.x, it.z)
        } else emptyMap()
        val selected = if (claimsAvailable) integration.getLandPlayer(player.uniqueId)?.getEditLand(false) else null
        val own = claims.values.all {
            it != null && (it.ownerUID == player.uniqueId || player.uniqueId in it.trustedPlayers)
        }
        val occupied = claims.values.any {
            it != null && it.ownerUID != player.uniqueId && player.uniqueId !in it.trustedPlayers
        }
        val state = when {
            !claimsAvailable -> "world-unavailable"
            success -> "success"
            own -> "own"
            occupied -> "occupied"
            selected != null -> "expand"
            else -> "free"
        }
        val at = player.location
        val current = GuideChunk(at.blockX shr 4, at.blockZ shr 4)
        val view = view(player)
        if (!claimsAvailable) {
            session.mapCenter = null
            session.map = ClaimGuideMap(emptyMap(), emptyMap())
        } else if (session.mapCenter != current || tick >= session.refreshAt) {
            // Read only Lands' index. Reuse the footprint and classify each settlement once per snapshot.
            val access = mutableMapOf<Land, GuideLand>()
            session.map = claimGuideMap(player.sentChunkKeys) { chunk ->
                val land = if (chunk in claims) claims[chunk]
                    else integration.getLandByUnloadedChunk(world, chunk.x, chunk.z)
                land?.let {
                    access.getOrPut(it) {
                        GuideLand(it.ulid.toString(), it.ownerUID != player.uniqueId && player.uniqueId !in it.trustedPlayers)
                    }
                }
            }
            session.mapCenter = current
            session.refreshAt = tick + 10
        }
        val shapes = claimGuideShapes(session.map, current, at.x, at.z, view,
            config.claimGuideGridMode, config.claimGuideLandWallsEnabled)
        val gridY = claimGuideBorderY(player.eyeLocation.y, view.snapBlocks, view.gridOffset)
        session.scene.refresh(player, shapes, gridY, view.snapBlocks > 0, glowing, tick)
        session.costLandId = selected?.ulid?.toString()
        session.expansionCost = if (holding && !success && selected != null && placement != null) {
            claimGuideCostText(text.getValue("cost"), LandsUiModule.claimExpansionCost(player, placement.location, session.radius))
        } else null
        var message = claimGuideLandText(text.getValue(state), selected?.name?.take(24))
        if (LandsUiModule.isAvailable()) message = message.append(Component.newline()).append(text.getValue("menu"))
        session.expansionCost?.let { message = message.append(Component.newline()).append(it) }
        val menuOpen = LandsUiModule.hasClaimMenu(player)
        if (hud.refresh(player, message, view.labelOffset, menuOpen) || menuOpen) {
            session.label?.remove()
            session.label = null
            return
        }
        val eye = session.anchor ?: player.eyeLocation
        val labelLocation = claimGuideLabelLocation(eye, view.labelOffset)
        val label = session.label?.takeIf { it.isValid } ?: world.spawn(labelLocation, TextDisplay::class.java) {
            configure(it)
            it.billboard = Display.Billboard.CENTER
            it.isSeeThrough = true
            it.isShadowed = true
            it.backgroundColor = Color.fromARGB(255, 15, 23, 30)
            it.lineWidth = 230
            it.teleportDuration = 2
            it.setTransformationMatrix(Matrix4f().scaling(1.30f))
        }.also { session.label = it; player.showEntity(ARC.instance, it) }
        followClaimGuideDisplay(label, labelLocation)
        label.text(message)
    }

    fun isMenuTarget(player: Player): Boolean = LandsUiModule.isClaimMenuTarget(player) || hud.isTarget(player) || (player.isSneaking &&
        sessions[player.uniqueId]?.label?.takeIf { it.isValid }
            ?.let { claimGuideButtonHit(player.eyeLocation, it.location, halfWidth = 3.8, height = 1.3) } == true)

    @EventHandler(priority = EventPriority.HIGHEST)
    fun clickButton(event: PlayerInteractEvent) {
        val player = event.player
        if (LandsUiModule.hasClaimMenu(player)) return
        if (BackpacksModule.isStorageOpen(player)) return
        // Only a Shift-click on a panel consumes placement; other right clicks still place blocks.
        if (RegionToolItem.matches(player.inventory.itemInMainHand)) return
        if (!claimGuideButtonGesture(event.action, event.hand, player.isSneaking)) return
        if (!ClaimBlockIdentity.matches(player.inventory.itemInMainHand) &&
            !ClaimBlockIdentity.matches(player.inventory.itemInOffHand)) return
        val session = sessions[player.uniqueId] ?: return
        if (tick < session.clickAfter || !LandsUiModule.isAvailable()) return
        if (!isMenuTarget(player)) return
        event.isCancelled = true
        session.clickAfter = tick + 10
        LandsUiModule.openCurrent(player)
    }

    private fun configure(display: Display) {
        display.isPersistent = false
        display.isVisibleByDefault = false
        display.setGravity(false)
        display.brightness = Display.Brightness(15, 15)
        display.viewRange = 2.5f
    }

    fun view(player: Player): ClaimGuideView = views[player.uniqueId] ?: ClaimGuideView()

    fun adjustView(
        player: Player,
        gridSteps: Int,
        labelSteps: Int,
        radiusSteps: Int,
        cycleSnap: Boolean,
        cycleColor: Boolean,
        togglePosts: Boolean,
        reset: Boolean,
    ) {
        val before = view(player)
        val after = if (reset) ClaimGuideView() else before.adjust(
            grid = gridSteps,
            label = labelSteps,
            radius = radiusSteps,
            cycleSnap = cycleSnap,
            cycleColor = cycleColor,
            togglePosts = togglePosts,
        )
        views[player.uniqueId] = after
        update(player)
    }

    fun claimed(player: Player, worldName: String, x: Int, z: Int) {
        if (worldName != player.world.name || !config.allowsWorld(worldName)) return
        val session = sessions[player.uniqueId] ?: return
        val chunk = GuideChunk(x, z)
        val aimed = session.aimed ?: return
        if (chunk !in claimGuideChunks(aimed, session.radius)) return
        if (tick >= session.successUntil) {
            session.confirmed.clear()
        }
        session.refreshAt = 0L
        session.confirmed += chunk
        session.successUntil = tick + 100
    }

    private fun clearVisuals(session: Session) {
        try {
            hud.clear(session.viewerId)
        } finally {
            session.expansionCost = null
            session.scene.close()
            session.mapCenter = null
            session.label?.remove()
            session.label = null
        }
    }

    fun hasHologram(player: Player): Boolean = LandsUiModule.hasClaimMenu(player) ||
        hud.hasHologram(player.uniqueId) || sessions[player.uniqueId]?.label?.isValid == true

    fun expansionCostText(player: Player, landId: String): Component? =
        sessions[player.uniqueId]?.takeIf { it.costLandId == landId }?.expansionCost

    private fun clear(player: Player) {
        particles?.holding(player.uniqueId, false)
        sessions.remove(player.uniqueId)?.let {
            clearVisuals(it)
        }
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    fun sneak(event: org.bukkit.event.player.PlayerToggleSneakEvent) {
        if (event.isSneaking) sessions[event.player.uniqueId]?.let { freezeClaimGuideDisplay(it.label) }
    }

    @EventHandler fun quit(event: PlayerQuitEvent) {
        clear(event.player)
        views.remove(event.player.uniqueId)
        failedViewers.remove(event.player.uniqueId)
    }
    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    fun teleported(event: PlayerTeleportEvent) {
        clear(event.player)
        tasks.runLater(1L) { if (event.player.isOnline) update(event.player) }
    }
    @EventHandler fun worldChanged(event: PlayerChangedWorldEvent) = clear(event.player)
    @EventHandler fun died(event: PlayerDeathEvent) = clear(event.entity)

    override fun close() {
        tasks.close()
        particles?.close()
        try {
            sessions.values.forEach(::clearVisuals)
        } finally {
            displays.close()
            hud.close()
        }
        sessions.clear()
        views.clear()
        failedViewers.clear()
    }
}

data class ClaimGuideGridAppearance(val material: Material, val glow: Color)

enum class ClaimGuideGridColor(val appearance: ClaimGuideGridAppearance) {
    ICE(ClaimGuideGridAppearance(Material.LIGHT_BLUE_CONCRETE, Color.fromRGB(120, 210, 255))),
    WHITE(ClaimGuideGridAppearance(Material.WHITE_CONCRETE, Color.WHITE)),
    PURPLE(ClaimGuideGridAppearance(Material.PURPLE_CONCRETE, Color.fromRGB(205, 135, 255))),
    GOLD(ClaimGuideGridAppearance(Material.YELLOW_CONCRETE, Color.fromRGB(255, 205, 75))),
    GRAY(ClaimGuideGridAppearance(Material.LIGHT_GRAY_CONCRETE, Color.fromRGB(165, 190, 205)));

    fun next(): ClaimGuideGridColor = entries[(ordinal + 1) % entries.size]
}

data class ClaimGuideView(
    val gridSteps: Int = 0,
    val labelSteps: Int = 0,
    val gridRadius: Int = 1,
    val snapBlocks: Int = 1,
    val gridColor: ClaimGuideGridColor = ClaimGuideGridColor.ICE,
    val showPosts: Boolean = false,
) {
    val gridOffset: Double get() = gridSteps.toDouble()
    val labelOffset: Double get() = labelSteps * 0.5

    fun adjust(
        grid: Int,
        label: Int,
        radius: Int = 0,
        cycleSnap: Boolean = false,
        cycleColor: Boolean = false,
        togglePosts: Boolean = false,
    ): ClaimGuideView =
        copy(
            gridSteps = (gridSteps + grid).coerceIn(-12, 12),
            labelSteps = (labelSteps + label).coerceIn(-20, 20),
            gridRadius = (gridRadius + radius).coerceIn(1, 5),
            snapBlocks = if (cycleSnap) when (snapBlocks) { 0 -> 1; 1 -> 2; 2 -> 3; else -> 0 } else snapBlocks,
            gridColor = if (cycleColor) gridColor.next() else gridColor,
            showPosts = if (togglePosts) !showPosts else showPosts,
        )
}
