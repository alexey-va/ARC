package ru.arc

import com.destroystokyo.paper.ParticleBuilder
import dev.lone.itemsadder.api.CustomStack
import org.bukkit.Bukkit
import org.bukkit.Color
import org.bukkit.Location
import org.bukkit.Particle
import org.bukkit.SoundCategory
import org.bukkit.block.Block
import org.bukkit.entity.Display
import org.bukkit.entity.ItemDisplay
import org.bukkit.entity.Player
import org.bukkit.inventory.ItemStack
import org.bukkit.util.Transformation
import org.joml.AxisAngle4f
import org.joml.Vector3f
import ru.arc.config.Config
import ru.arc.paper.particle.PaperViewerParticles
import ru.arc.util.Logging.warn
import kotlin.math.PI
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.pow
import kotlin.math.sin

internal const val PORTAL_STYLE_META_KEY = "arc-portal-style"

internal enum class PortalVisualStyle(val id: String) {
    LEGACY("legacy"),
    ORIGIN("origin"),
    ASTRAL("astral"),
    VOID("void");

    val usesOriginGate: Boolean
        get() = this != LEGACY

    companion object {
        fun parse(value: String?): PortalVisualStyle? =
            value
                ?.trim()
                ?.takeIf(String::isNotEmpty)
                ?.let { normalized ->
                    when (normalized.lowercase()) {
                        // Preserve old LuckPerms metadata and config values while
                        // keeping removed variants out of the selectable enum.
                        "chaos", "solar" -> ORIGIN
                        else -> entries.firstOrNull { style -> style.id.equals(normalized, ignoreCase = true) }
                    }
                }
    }
}

internal fun resolvePortalVisualStyle(
    defaultStyle: PortalVisualStyle,
    playerPreference: String?,
): PortalVisualStyle = PortalVisualStyle.parse(playerPreference) ?: defaultStyle

internal enum class OriginGateOpeningCurve {
    SMOOTH,
    DRAMATIC;

    companion object {
        fun parse(value: String): OriginGateOpeningCurve? =
            entries.firstOrNull { curve -> curve.name.equals(value.trim(), ignoreCase = true) }
    }
}

internal data class PortalOriginGateSettings(
    val defaultStyle: PortalVisualStyle,
    val itemIds: Map<PortalVisualStyle, String>,
    val openingStartTick: Int,
    val openingDurationTicks: Int,
    val openingCurve: OriginGateOpeningCurve,
    val closingDurationTicks: Int,
    val width: Float,
    val height: Float,
    val verticalOffset: Double,
    val yawOffsetDegrees: Float,
    val viewRange: Float,
    val openingSoundEnabled: Boolean,
    val openingSoundDelayTicks: Int,
    val openingSoundId: String,
    val openingSoundVolume: Float,
    val openingSoundPitch: Float,
    val suctionEnabled: Boolean,
    val suctionStreams: Int,
    val reducedSuctionStreams: Int,
    val suctionPointsPerStream: Int,
    val reducedSuctionPointsPerStream: Int,
    val suctionRadius: Double,
    val suctionHeight: Double,
    val suctionTurns: Double,
    val suctionParticleSize: Float,
    val suctionCoreCount: Int,
    val entryDelayTicks: Int = 12,
    val animation: PortalOriginGateAnimation = PortalOriginGateAnimation(),
    val suctionMotion: PortalSuctionMotion = PortalSuctionMotion(),
) {
    val entryTick: Int
        get() = openingStartTick + entryDelayTicks

    companion object {
        private val namespacedId = Regex("[a-z0-9_.-]+:[a-z0-9_./-]+")

        fun load(config: Config): PortalOriginGateSettings? {
            val path = "portal.origin-gate"
            if (!config.bool("$path.enabled", false)) return null

            return validated(
                defaultStyle = config.string("$path.default-style", PortalVisualStyle.ORIGIN.id),
                itemIds =
                    ORIGIN_GATE_STYLES.associateWith { style ->
                        config.string("$path.items.${style.id}", "")
                    },
                openingStartTick = config.integer("$path.opening-start-tick", 0),
                openingDurationTicks = config.integer("$path.opening-duration-ticks", 24),
                openingCurve = config.string("$path.opening-curve", "dramatic"),
                closingDurationTicks = config.integer("$path.closing-duration-ticks", 12),
                width = config.real("$path.width", 6.0).toFloat(),
                height = config.real("$path.height", 8.4).toFloat(),
                verticalOffset = config.real("$path.vertical-offset", 2.75),
                yawOffsetDegrees = config.real("$path.yaw-offset-degrees", 180.0).toFloat(),
                viewRange = config.real("$path.view-range", 1.0).toFloat(),
                openingSoundEnabled = config.bool("$path.sound.enabled", true),
                openingSoundDelayTicks = config.integer("$path.sound.delay-ticks", 6),
                openingSoundId = config.string("$path.sound.id", "minecraft:block.end_portal.spawn"),
                openingSoundVolume = config.real("$path.sound.volume", 1.35).toFloat(),
                openingSoundPitch = config.real("$path.sound.pitch", 0.9).toFloat(),
                suctionEnabled = config.bool("$path.suction.enabled", true),
                suctionStreams = config.integer("$path.suction.streams", 10),
                reducedSuctionStreams = config.integer("$path.suction.reduced-streams", 4),
                suctionPointsPerStream = config.integer("$path.suction.points-per-stream", 3),
                reducedSuctionPointsPerStream = config.integer("$path.suction.reduced-points-per-stream", 1),
                suctionRadius = config.real("$path.suction.radius", 6.0),
                suctionHeight = config.real("$path.suction.height", 7.0),
                suctionTurns = config.real("$path.suction.turns", 2.25),
                suctionParticleSize = config.real("$path.suction.particle-size", 0.8).toFloat(),
                suctionCoreCount = config.integer("$path.suction.core-count", 12),
                entryDelayTicks = config.integer("$path.entry-delay-ticks", 12),
                animation = PortalOriginGateAnimation.load(config, path),
                suctionMotion = PortalSuctionMotion.load(config, "$path.suction"),
            ).also { settings ->
                if (settings == null) {
                    warn("Portal origin-gate config is invalid; falling back to the legacy portal visual")
                }
            }
        }

        internal fun validated(
            defaultStyle: String,
            itemIds: Map<PortalVisualStyle, String>,
            openingStartTick: Int,
            openingDurationTicks: Int,
            openingCurve: String,
            closingDurationTicks: Int,
            width: Float,
            height: Float,
            verticalOffset: Double,
            yawOffsetDegrees: Float,
            viewRange: Float,
            openingSoundEnabled: Boolean,
            openingSoundDelayTicks: Int,
            openingSoundId: String,
            openingSoundVolume: Float,
            openingSoundPitch: Float,
            suctionEnabled: Boolean,
            suctionStreams: Int,
            reducedSuctionStreams: Int,
            suctionPointsPerStream: Int,
            reducedSuctionPointsPerStream: Int,
            suctionRadius: Double,
            suctionHeight: Double,
            suctionTurns: Double,
            suctionParticleSize: Float,
            suctionCoreCount: Int,
            maxHeight: Float = 12.0f,
            entryDelayTicks: Int = 12,
            animation: PortalOriginGateAnimation = PortalOriginGateAnimation(),
            suctionMotion: PortalSuctionMotion = PortalSuctionMotion(),
        ): PortalOriginGateSettings? {
            val normalizedDefaultStyle = PortalVisualStyle.parse(defaultStyle) ?: return null
            val normalizedItemIds =
                ORIGIN_GATE_STYLES.associateWith { style ->
                    itemIds[style]?.trim()?.lowercase().orEmpty()
                }
            val normalizedSound = openingSoundId.trim().lowercase()
            val normalizedOpeningCurve = OriginGateOpeningCurve.parse(openingCurve) ?: return null
            if (normalizedItemIds.values.any { id -> id.length !in 3..128 || !namespacedId.matches(id) }) return null
            if (openingStartTick !in 0..200 || entryDelayTicks !in 0..200) return null
            if (openingDurationTicks !in 1..200 || closingDurationTicks !in 1..60) return null
            if (openingSoundDelayTicks !in 0..openingDurationTicks) return null
            if (!width.isFinite() || width !in 0.1f..12.0f) return null
            if (!maxHeight.isFinite() || maxHeight !in 0.1f..20.0f) return null
            if (!height.isFinite() || height !in 0.1f..maxHeight) return null
            if (!verticalOffset.isFinite() || verticalOffset !in 0.5..12.0) return null
            if (!yawOffsetDegrees.isFinite() || yawOffsetDegrees !in -360f..360f) return null
            if (!viewRange.isFinite() || viewRange !in 0.1f..4.0f) return null
            if (
                openingSoundEnabled &&
                (normalizedSound.length !in 3..128 || !namespacedId.matches(normalizedSound))
            ) {
                return null
            }
            if (!openingSoundVolume.isFinite() || openingSoundVolume !in 0.01f..4.0f) return null
            if (!openingSoundPitch.isFinite() || openingSoundPitch !in 0.5f..2.0f) return null
            if (suctionStreams !in 1..16) return null
            if (reducedSuctionStreams !in 1..suctionStreams) return null
            if (suctionPointsPerStream !in 1..6) return null
            if (reducedSuctionPointsPerStream !in 1..suctionPointsPerStream) return null
            if (suctionStreams * suctionPointsPerStream > MAX_SUCTION_PARTICLES_PER_TICK) return null
            if (reducedSuctionStreams * reducedSuctionPointsPerStream > MAX_SUCTION_PARTICLES_PER_TICK) return null
            if (!suctionRadius.isFinite() || suctionRadius !in 0.25..12.0) return null
            if (!suctionHeight.isFinite() || suctionHeight !in 0.25..12.0) return null
            if (!suctionTurns.isFinite() || suctionTurns !in 0.25..4.0) return null
            if (!suctionParticleSize.isFinite() || suctionParticleSize !in 0.1f..2.0f) return null
            if (suctionCoreCount !in 0..24) return null

            return PortalOriginGateSettings(
                defaultStyle = normalizedDefaultStyle,
                itemIds = normalizedItemIds,
                openingStartTick = openingStartTick,
                openingDurationTicks = openingDurationTicks,
                openingCurve = normalizedOpeningCurve,
                closingDurationTicks = closingDurationTicks,
                width = width,
                height = height,
                verticalOffset = verticalOffset,
                yawOffsetDegrees = yawOffsetDegrees,
                viewRange = viewRange,
                openingSoundEnabled = openingSoundEnabled,
                openingSoundDelayTicks = openingSoundDelayTicks,
                openingSoundId = normalizedSound,
                openingSoundVolume = openingSoundVolume,
                openingSoundPitch = openingSoundPitch,
                suctionEnabled = suctionEnabled,
                suctionStreams = suctionStreams,
                reducedSuctionStreams = reducedSuctionStreams,
                suctionPointsPerStream = suctionPointsPerStream,
                reducedSuctionPointsPerStream = reducedSuctionPointsPerStream,
                suctionRadius = suctionRadius,
                suctionHeight = suctionHeight,
                suctionTurns = suctionTurns,
                suctionParticleSize = suctionParticleSize,
                suctionCoreCount = suctionCoreCount,
                entryDelayTicks = entryDelayTicks,
                animation = animation,
                suctionMotion = suctionMotion,
            )
        }
    }
}

internal interface PortalOriginGateHandle {
    val isValid: Boolean

    fun updateScale(multiplier: Float)

    fun updateScale(multiplier: Float, verticalTranslation: Float) = updateScale(multiplier)

    fun playOpeningSound()

    fun remove()
}

internal class PortalOriginGateController(
    private val settings: PortalOriginGateSettings,
    private val spawn: () -> PortalOriginGateHandle?,
) {
    private var handle: PortalOriginGateHandle? = null
    private var spawnAttempted = false
    private var openingSoundPlayed = false
    private var closing = false
    private var closingTicks = 0
    private var currentScale = settings.animation.minimumScale
    private var closingStartScale = currentScale
    private var removed = false

    val isActive: Boolean
        get() = !removed && handle?.isValid == true

    val isPendingOpening: Boolean
        get() = !removed && !closing && !spawnAttempted

    fun tickOpening(phase: Int): Boolean {
        if (removed || closing || phase < settings.openingStartTick) return isActive

        if (handle?.isValid == false) {
            handle = null
            spawnAttempted = false
        }
        if (!spawnAttempted) {
            spawnAttempted = true
            handle = spawn()
        }

        val activeHandle = handle?.takeIf(PortalOriginGateHandle::isValid) ?: return false
        val elapsedTicks = (phase - settings.openingStartTick).coerceAtLeast(0)
        currentScale = originGateOpeningScale(
            elapsedTicks, settings.openingDurationTicks, settings.openingCurve, settings.animation,
        )
        activeHandle.updateScale(currentScale)
        if (!openingSoundPlayed && elapsedTicks >= settings.openingSoundDelayTicks) {
            openingSoundPlayed = true
            activeHandle.playOpeningSound()
        }
        return true
    }

    fun beginClosing() {
        if (handle?.isValid != true || removed || closing) return
        closing = true
        closingTicks = 0
        closingStartScale = currentScale
    }

    fun tickClosing(): Boolean {
        if (removed || !closing || handle?.isValid != true) return false
        if (closingTicks >= settings.closingDurationTicks) return false
        closingTicks++
        handle?.updateScale(originGateClosingScale(
            closingTicks, settings.closingDurationTicks, settings.animation.minimumScale, closingStartScale,
        ))
        return true
    }

    /** Applies a bounded feature-owned idle pulse without exposing the display entity. */
    fun updateScale(multiplier: Float, verticalTranslation: Float = 0f) {
        if (!removed) {
            currentScale = multiplier
            handle?.takeIf(PortalOriginGateHandle::isValid)?.updateScale(multiplier, verticalTranslation)
        }
    }

    fun remove() {
        if (removed) return
        removed = true
        handle?.remove()
        handle = null
    }
}

internal fun originGateOpeningScale(
    elapsedTicks: Int,
    durationTicks: Int,
    curve: OriginGateOpeningCurve,
    animation: PortalOriginGateAnimation = PortalOriginGateAnimation(),
): Float {
    if (elapsedTicks <= durationTicks) {
        val progress = (elapsedTicks.toFloat() / durationTicks).coerceIn(0f, 1f)
        val eased =
            when (curve) {
                OriginGateOpeningCurve.SMOOTH -> progress * progress * (3f - 2f * progress)
                OriginGateOpeningCurve.DRAMATIC -> dramaticOriginGateOpening(progress, animation)
            }
        return animation.minimumScale + ((1f - animation.minimumScale) * eased)
    }
    val idleTicks = elapsedTicks - durationTicks
    return 1f + (sin(idleTicks * animation.idleSpeed) * animation.idleAmplitude)
}

private fun dramaticOriginGateOpening(progress: Float, animation: PortalOriginGateAnimation): Float {
    if (progress <= animation.chargeProgress) {
        val charge = (progress / animation.chargeProgress).coerceIn(0f, 1f)
        val easedCharge = charge * charge * (3f - 2f * charge)
        return animation.chargeScale * easedCharge
    }

    val snap =
        ((progress - animation.chargeProgress) / (1f - animation.chargeProgress))
            .coerceIn(0f, 1f)
    val easedSnap = 1f - (1f - snap).pow(animation.snapExponent)
    return animation.chargeScale + ((1f - animation.chargeScale) * easedSnap)
}

internal fun originGateClosingScale(
    elapsedTicks: Int,
    durationTicks: Int,
    minimumScale: Float = 0.02f,
    initialScale: Float = 1f,
): Float {
    val progress = (elapsedTicks.toFloat() / durationTicks).coerceIn(0f, 1f)
    val eased = progress * progress * (3f - 2f * progress)
    return minimumScale + ((initialScale - minimumScale) * (1f - eased))
}

internal fun originGateFacingYaw(
    fromX: Double,
    fromZ: Double,
    targetX: Double,
    targetZ: Double,
): Float {
    val deltaX = targetX - fromX
    val deltaZ = targetZ - fromZ
    if ((deltaX * deltaX) + (deltaZ * deltaZ) < 1.0e-6) return 0f
    return Math.toDegrees(atan2(-deltaX, deltaZ)).toFloat()
}

internal fun originGateDisplayYaw(
    fromX: Double,
    fromZ: Double,
    targetX: Double,
    targetZ: Double,
    yawOffsetDegrees: Float,
): Float {
    var yaw = (originGateFacingYaw(fromX, fromZ, targetX, targetZ) + yawOffsetDegrees) % 360f
    if (yaw < -180f) yaw += 360f
    if (yaw > 180f) yaw -= 360f
    return if (yaw == -180f) 180f else yaw
}

internal data class OriginGateParticleOffset(
    val stream: Int,
    val trailPoint: Int,
    val x: Double,
    val y: Double,
    val z: Double,
)

internal fun originGateParticleOffsets(
    tick: Int,
    streams: Int,
    pointsPerStream: Int,
    radius: Double,
    height: Double,
    turns: Double,
    motion: PortalSuctionMotion = PortalSuctionMotion(),
): List<OriginGateParticleOffset> {
    val advance = Math.floorMod(tick, motion.cycleTicks) / motion.cycleTicks.toDouble()
    return buildList(streams * pointsPerStream) {
        repeat(streams) { stream ->
            repeat(pointsPerStream) { trailPoint ->
                val travel =
                    (advance + (stream / streams.toDouble()) + (trailPoint * motion.trailSpacing)) % 1.0
                val remaining = 1.0 - travel
                val currentRadius = radius * remaining.pow(motion.radiusExponent)
                val angle =
                    (tick * motion.rotationSpeed) +
                        ((2.0 * PI * stream) / streams) +
                        (travel * turns * 2.0 * PI)
                add(
                    OriginGateParticleOffset(
                        stream = stream,
                        trailPoint = trailPoint,
                        x = cos(angle) * currentRadius,
                        y = sin((angle * motion.verticalFrequency) + (stream * motion.streamPhase)) * (height * 0.5) * remaining.pow(motion.heightExponent),
                        z = sin(angle) * currentRadius,
                    ),
                )
            }
        }
    }
}

internal fun PortalOriginGateSettings.pose(multiplier: Float, verticalTranslation: Float = 0f) =
    Transformation(
        Vector3f(0f, verticalTranslation, 0f),
        AxisAngle4f(),
        Vector3f(width * multiplier, height * multiplier, 1f),
        AxisAngle4f(),
    )

internal object BukkitPortalOriginGate {
    fun spawn(
        base: Block,
        settings: PortalOriginGateSettings,
        style: PortalVisualStyle,
        viewerLocation: Location,
    ): PortalOriginGateHandle? =
        spawn(
            base.location.clone().add(0.5, settings.verticalOffset, 0.5),
            settings,
            style,
            viewerLocation,
        )

    /** Spawns a gate at an already resolved visual center, preserving its configured yaw. */
    fun spawn(
        center: Location,
        settings: PortalOriginGateSettings,
        style: PortalVisualStyle,
        hiddenViewer: Player? = null,
    ): PortalOriginGateHandle? {
        return spawn(center, settings, style, viewerLocation = null, hiddenViewer)
    }

    private fun spawn(
        center: Location,
        settings: PortalOriginGateSettings,
        style: PortalVisualStyle,
        viewerLocation: Location?,
        hiddenViewer: Player? = null,
    ): PortalOriginGateHandle? {
        val portalItem = resolveItem(settings, style) ?: return null
        val location = center.clone()
        if (viewerLocation != null) {
            location.yaw =
                originGateDisplayYaw(
                    location.x,
                    location.z,
                    viewerLocation.x,
                    viewerLocation.z,
                    settings.yawOffsetDegrees,
                )
        }
        location.pitch = 0f

        var display: ItemDisplay? = null
        return try {
            val world = location.world ?: return null
            val created = world.spawn(location, ItemDisplay::class.java)
            display = created
            configure(created, portalItem, settings)
            hiddenViewer?.hideEntity(ARC.instance, created)
            BukkitPortalOriginGateHandle(created, location, settings)
        } catch (failure: Exception) {
            display?.remove()
            warn(
                "Could not spawn portal origin-gate display; falling back to the legacy visual: {}",
                failure.message ?: failure.javaClass.simpleName,
            )
            null
        }
    }

    fun resolveItem(settings: PortalOriginGateSettings, style: PortalVisualStyle): ItemStack? {
        if (!Bukkit.getPluginManager().isPluginEnabled("ItemsAdder")) return null
        val itemId = settings.itemIds[style] ?: return null
        return runCatching { CustomStack.getInstance(itemId)?.itemStack?.clone() }.getOrNull().also {
            if (it == null) warn("Portal origin-gate item '{}' is unavailable", itemId)
        }
    }

    private fun playOpeningSound(
        location: Location,
        settings: PortalOriginGateSettings,
    ) {
        if (!settings.openingSoundEnabled) return
        location.world.playSound(
            location,
            settings.openingSoundId,
            SoundCategory.BLOCKS,
            settings.openingSoundVolume,
            settings.openingSoundPitch,
        )
    }

    private fun configure(
        display: ItemDisplay,
        portalItem: ItemStack,
        settings: PortalOriginGateSettings,
    ) {
        display.setItemStack(portalItem)
        display.itemDisplayTransform = ItemDisplay.ItemDisplayTransform.FIXED
        display.billboard = Display.Billboard.FIXED
        display.brightness = Display.Brightness(15, 15)
        display.shadowRadius = 0f
        display.shadowStrength = 0f
        display.viewRange = settings.viewRange
        display.displayWidth = settings.width * 1.25f
        display.displayHeight = settings.height * 1.25f
        display.isPersistent = false
        display.setGravity(false)
        display.isInvulnerable = true
        display.interpolationDelay = 0
        display.interpolationDuration = 0
        display.transformation = settings.pose(settings.animation.minimumScale)
    }

    fun renderSuction(
        center: Location,
        tick: Int,
        settings: PortalOriginGateSettings,
        style: PortalVisualStyle,
        fullReceivers: Collection<Player>,
        reducedReceivers: Collection<Player>,
        particles: PaperViewerParticles? = null,
    ) {
        if (!settings.suctionEnabled) return
        if (tick % settings.suctionMotion.intervalTicks == 0) {
            renderSuction(
                center,
                tick,
                settings.suctionStreams,
                settings.suctionPointsPerStream,
                settings,
                style,
                fullReceivers,
                particles,
            )
        }
        if (tick % settings.suctionMotion.reducedIntervalTicks == 0) {
            renderSuction(
                center,
                tick,
                settings.reducedSuctionStreams,
                settings.reducedSuctionPointsPerStream,
                settings,
                style,
                reducedReceivers,
                particles,
            )
        }
    }

    private fun renderSuction(
        center: Location,
        tick: Int,
        streams: Int,
        pointsPerStream: Int,
        settings: PortalOriginGateSettings,
        style: PortalVisualStyle,
        receivers: Collection<Player>,
        particles: PaperViewerParticles?,
    ) {
        if (receivers.isEmpty()) return
        val palette = particlePalette(style)
        val primaryDust =
            Particle.DustTransition(palette.primaryStart, palette.primaryEnd, settings.suctionParticleSize)
        val secondaryDust =
            Particle.DustTransition(
                palette.accentStart,
                palette.accentEnd,
                settings.suctionParticleSize * settings.suctionMotion.accentSizeMultiplier,
            )
        val offsets =
            originGateParticleOffsets(
                tick,
                streams,
                pointsPerStream,
                settings.suctionRadius,
                settings.suctionHeight,
                settings.suctionTurns,
                settings.suctionMotion,
            )
        for (offset in offsets) {
            ParticleBuilder(Particle.DUST_COLOR_TRANSITION)
                .count(1)
                .location(center.clone().add(offset.x, offset.y, offset.z))
                .data(if ((offset.stream + offset.trailPoint) % settings.suctionMotion.accentEvery == 0) secondaryDust else primaryDust)
                .sendTo(receivers, particles)
        }
        val fullQuality =
            streams == settings.suctionStreams &&
                pointsPerStream == settings.suctionPointsPerStream
        if (settings.suctionCoreCount > 0 && tick % settings.suctionMotion.coreIntervalTicks == 0) {
            ParticleBuilder(Particle.REVERSE_PORTAL)
                .count(
                    if (fullQuality) {
                        settings.suctionCoreCount
                    } else {
                        (settings.suctionCoreCount / settings.suctionMotion.reducedCoreDivisor).coerceAtLeast(1)
                    },
                )
                .location(center)
                .offset(settings.width * settings.suctionMotion.coreWidthMultiplier, settings.height * settings.suctionMotion.coreHeightMultiplier, settings.width * settings.suctionMotion.coreWidthMultiplier)
                .extra(settings.suctionMotion.coreSpeed)
                .sendTo(receivers, particles)
        }
    }

    /** Temporary teleports retain native delivery. Permanent gates share the same exact samples. */
    private fun ParticleBuilder.sendTo(viewers: Collection<Player>, particles: PaperViewerParticles?) {
        if (particles == null) {
            receivers(viewers).spawn()
            return
        }
        val point = requireNotNull(location())
        for (viewer in viewers) {
            particles.emit(viewer, point, particle(), count(), offsetX(), offsetY(), offsetZ(), extra(), data<Any>(), force())
        }
    }

    private class BukkitPortalOriginGateHandle(
        private val display: ItemDisplay,
        private val soundLocation: Location,
        private val settings: PortalOriginGateSettings,
    ) : PortalOriginGateHandle {
        override val isValid: Boolean
            get() = display.isValid

        override fun updateScale(multiplier: Float) = updateScale(multiplier, 0f)

        override fun updateScale(multiplier: Float, verticalTranslation: Float) {
            if (!isValid) return
            display.transformation = settings.pose(multiplier, verticalTranslation)
        }

        override fun playOpeningSound() {
            if (isValid) playOpeningSound(soundLocation, settings)
        }

        override fun remove() {
            if (isValid) display.remove()
        }
    }

    private data class OriginGateParticlePalette(
        val primaryStart: Color,
        val primaryEnd: Color,
        val accentStart: Color,
        val accentEnd: Color,
    )

    private fun particlePalette(style: PortalVisualStyle): OriginGateParticlePalette =
        when (style) {
            PortalVisualStyle.ORIGIN ->
                OriginGateParticlePalette(
                    rgb(52, 225, 183),
                    rgb(35, 205, 255),
                    rgb(68, 255, 144),
                    rgb(169, 255, 92),
                )
            PortalVisualStyle.ASTRAL ->
                OriginGateParticlePalette(
                    rgb(154, 55, 255),
                    rgb(35, 205, 255),
                    rgb(46, 94, 255),
                    rgb(255, 75, 214),
                )
            PortalVisualStyle.VOID ->
                OriginGateParticlePalette(
                    rgb(135, 42, 255),
                    rgb(34, 7, 82),
                    rgb(223, 64, 255),
                    rgb(48, 63, 255),
                )
            PortalVisualStyle.LEGACY ->
                OriginGateParticlePalette(
                    rgb(121, 56, 163),
                    rgb(0, 0, 0),
                    rgb(74, 38, 117),
                    rgb(20, 20, 35),
                )
        }

    private fun rgb(
        red: Int,
        green: Int,
        blue: Int,
    ): Color = Color.fromRGB(red, green, blue)
}

private const val MAX_SUCTION_PARTICLES_PER_TICK = 64
private val ORIGIN_GATE_STYLES = PortalVisualStyle.entries.filter(PortalVisualStyle::usesOriginGate)
