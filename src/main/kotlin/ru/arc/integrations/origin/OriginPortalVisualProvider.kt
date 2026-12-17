package ru.arc.integrations.origin

import org.bukkit.Bukkit
import org.bukkit.Location
import org.bukkit.entity.Display
import org.bukkit.entity.ItemDisplay
import org.bukkit.entity.Player
import org.bukkit.inventory.ItemStack
import org.bukkit.plugin.Plugin
import ru.arc.ARC
import ru.arc.BukkitPortalOriginGate
import ru.arc.PortalOriginGateSettings
import ru.arc.origin.api.ArcOriginPortalVisuals
import ru.arc.paper.display.PacketItemDisplay
import ru.arc.paper.display.PaperPacketDisplays
import ru.arc.paper.display.PaperVisualAudience
import ru.arc.paper.display.VisualDetail
import ru.arc.paper.particle.PaperViewerParticles
import ru.arc.pose
import ru.arc.util.Logging.warn
import java.util.concurrent.CompletableFuture
import kotlin.math.hypot

/** One lazy capture owner for all permanent Origin portals, including across Origin reloads. */
internal class OriginPortalVisualProvider(
    private val displays: Lazy<PaperPacketDisplays>,
    private val particles: Lazy<PaperViewerParticles>,
) : ArcOriginPortalVisuals {
    constructor(plugin: Plugin) : this(
        lazy(LazyThreadSafetyMode.NONE) { PaperPacketDisplays(plugin, "origin-portals", ARC.instance.nativeWork) },
        lazy(LazyThreadSafetyMode.NONE) { PaperViewerParticles(plugin, "origin-portals") },
    )

    private var closed = false

    override fun open(displayCenter: Location, request: ArcOriginPortalVisuals.Settings): ArcOriginPortalVisuals.Gate? {
        check(Bukkit.isPrimaryThread()) { "Origin portal visuals require the server thread" }
        if (closed || displayCenter.world == null) return null
        val settings = originPortalSettings(request) ?: return null
        val item = BukkitPortalOriginGate.resolveItem(settings, settings.defaultStyle) ?: return null
        return try {
            // ArcOrigin has already applied the anchor's floor inset and vertical offset.
            Gate(displayCenter.clone().apply { pitch = 0f }, settings, item)
        } catch (failure: Exception) {
            warn("Could not create permanent Origin portal display: {}", failure.message ?: failure.javaClass.simpleName)
            null
        }
    }

    fun closeAsync(): CompletableFuture<Void> {
        closed = true
        if (particles.isInitialized()) particles.value.close()
        return if (displays.isInitialized()) displays.value.closeAsync() else CompletableFuture.completedFuture(null)
    }

    private inner class Gate(
        private val center: Location,
        private val settings: PortalOriginGateSettings,
        item: ItemStack,
    ) : ArcOriginPortalVisuals.Gate {
        private val audience = PaperVisualAudience(16.0, 32.0, settings.viewRange * 64.0, reducedPeriodTicks = 4)
        private val radius = hypot(settings.width.toDouble(), settings.height.toDouble()) / 2.0
        private val rest = settings.pose(1f)
        private val group = displays.value.createDetailGroup(audience, center, radius, rest)
        private val display: PacketItemDisplay
        private var removed = false

        init {
            var created: PacketItemDisplay? = null
            try {
                display = displays.value.spawnItem(center, item)
                created = display
                display.audienceGroup = group
                display.itemDisplayTransform = ItemDisplay.ItemDisplayTransform.FIXED
                display.billboard = Display.Billboard.FIXED
                display.brightness = Display.Brightness(15, 15)
                display.shadowStrength = 0f
                display.viewRange = settings.viewRange
                display.displayWidth = settings.width * 1.25f
                display.displayHeight = settings.height * 1.25f
                display.transformation = rest
            } catch (failure: Throwable) {
                created?.remove()
                group.close()
                throw failure
            }
        }

        override fun isActive() = !closed && !removed && display.isValid
        override fun gateSpawned() = isActive()

        // Permanent gates start open. ArcOrigin supplies the sole, floor-aware pulse each tick.
        override fun tick(elapsedTicks: Int) = isActive()
        override fun updateScale(scale: Float) = updateScale(scale, 0.0)
        override fun updateScale(scale: Float, verticalTranslation: Double) {
            if (isActive()) display.transformation = settings.pose(scale, verticalTranslation.toFloat())
        }

        override fun renderSuction(tick: Int, full: List<Player>, reduced: List<Player>) {
            if (!settings.suctionEnabled || !isActive()) return
            val reducedDue = audience.updateDue(VisualDetail.REDUCED, tick.toLong()) &&
                tick % settings.suctionMotion.reducedIntervalTicks == 0
            if (!reducedDue && (full.isEmpty() || tick % settings.suctionMotion.intervalTicks != 0)) return

            val detailed = ArrayList<Player>()
            val limited = ArrayList<Player>()
            for (viewer in full) {
                when (audience.detail(viewer, center, radius)) {
                    VisualDetail.FULL -> detailed.add(viewer)
                    VisualDetail.REDUCED -> if (reducedDue) limited.add(viewer)
                    VisualDetail.HIDDEN, VisualDetail.STATIC -> Unit
                }
            }
            // The caller's reduced list is a ceiling, even if the viewer is now closer.
            if (reducedDue) for (viewer in reduced) {
                when (audience.detail(viewer, center, radius)) {
                    VisualDetail.FULL, VisualDetail.REDUCED -> limited.add(viewer)
                    VisualDetail.HIDDEN, VisualDetail.STATIC -> Unit
                }
            }
            if (detailed.isEmpty() && limited.isEmpty()) return
            BukkitPortalOriginGate.renderSuction(center, tick, settings, settings.defaultStyle, detailed, limited, particles.value)
        }

        override fun close() {
            if (removed) return
            removed = true
            display.remove()
            group.close()
        }
    }
}
