package ru.arc.hooks.packetevents

import com.github.retrooper.packetevents.PacketEvents
import com.github.retrooper.packetevents.protocol.entity.data.EntityData
import com.github.retrooper.packetevents.protocol.entity.data.EntityDataTypes
import com.github.retrooper.packetevents.wrapper.play.server.WrapperPlayServerEntityMetadata
import com.github.retrooper.packetevents.wrapper.play.server.WrapperPlayServerSetPassengers
import net.kyori.adventure.util.TriState
import org.bukkit.Bukkit
import org.bukkit.entity.Display
import org.bukkit.entity.LivingEntity
import org.bukkit.entity.Player
import org.bukkit.event.HandlerList
import ru.arc.core.sync
import ru.arc.ARC
import ru.arc.paper.entity.PaperViewerEntityGlow
import java.util.concurrent.CompletableFuture
import java.util.function.Consumer

class PacketEventsHook internal constructor(private val glow: PaperViewerEntityGlow) : AutoCloseable {
    constructor() : this(PaperViewerEntityGlow(ARC.instance, "entity-highlights")) {
        ARC.instance.server.pluginManager.registerEvents(targets, ARC.instance)
    }
    private val targets = ViewerGlowTargets(glow)
    private var retirement: CompletableFuture<Void>? = null


    /**
     * Native mounted-entity visibility correction. Keep it ordered with passenger
     * synchronization; it is not an independent cosmetic display frame.
     */
    fun setEntityInvisibleFor(entity: LivingEntity, player: Player, invisible: Boolean) {
        runOnMainThread {
            if (!player.isOnline || !entity.isValid) return@runOnMainThread
            val metadata =
                WrapperPlayServerEntityMetadata(
                    entity.entityId,
                    listOf(EntityData(0, EntityDataTypes.BYTE, commonEntityFlags(entity, invisibleForViewer = invisible))),
                )
            PacketEvents.getAPI().playerManager.sendPacket(player, metadata)
        }
    }

    /** Replays native riding links after every entity in a nested seat has been tracked. */
    fun synchronizePassengersFor(player: Player, vehicles: List<LivingEntity>) {
        runOnMainThread {
            if (!player.isOnline || vehicles.any { !it.isValid }) return@runOnMainThread
            vehicles.forEach { vehicle ->
                val packet = WrapperPlayServerSetPassengers(
                    vehicle.entityId,
                    vehicle.passengers.map { it.entityId }.toIntArray(),
                )
                PacketEvents.getAPI().playerManager.sendPacket(player, packet)
            }
        }
    }

    /** Budgeted, latest-state viewer highlight with native metadata restoration. */
    fun setEntityGlowingFor(entity: LivingEntity, player: Player, glowing: Boolean, source: String = "onboarding") {
        runOnMainThread { if (retirement == null) targets.set(player, entity, glowing, source) }
    }

    internal fun bindFigure(entity: LivingEntity, viewer: Player, outline: Consumer<Boolean>): AutoCloseable {
        check(Bukkit.isPrimaryThread()) { "Figure binding must run on Paper" }
        if (retirement != null) return AutoCloseable {}
        return targets.bind(viewer, entity, outline)
    }

    internal fun clearEntityGlow(source: String): CompletableFuture<Void> {
        check(Bukkit.isPrimaryThread()) { "Glow retirement must run on Paper" }
        return retirement?.copy() ?: targets.clearAsync(source)
    }

    internal fun untrackEntityGlow(entity: LivingEntity, viewer: Player, source: String = "onboarding") {
        if (retirement == null) targets.untrack(viewer, entity, source)
    }

    fun setDisplayGlowingFor(entity: Display, player: Player, glowing: Boolean) {
        runOnMainThread { glow.set(player, entity, glowing) }
    }

    /** Exact old hook owner: a retiring Core owner already restores this pair itself. */
    internal fun restoreEntityGlowingFor(entity: LivingEntity, player: Player, source: String = "onboarding") {
        check(Bukkit.isPrimaryThread()) { "Glow retirement must run on Paper" }
        if (retirement == null) targets.set(player, entity, false, source)
    }

    internal fun glowCleanupDrained(): CompletableFuture<Void> = retirement?.copy() ?: glow.cleanupDrained()

    fun closeAsync(): CompletableFuture<Void> {
        retirement?.let { return it.copy() }
        val result = CompletableFuture<Void>()
        retirement = result
        fun attempt(action: () -> CompletableFuture<Void>): CompletableFuture<Void> =
            try { action() } catch (failure: Throwable) { CompletableFuture.failedFuture(failure) }
        val detached = attempt {
            try { HandlerList.unregisterAll(targets) } finally { targets.close() }
            CompletableFuture.completedFuture(null)
        }
        CompletableFuture.allOf(detached, attempt { glow.closeAsync() }).whenComplete { _, failure ->
            if (failure == null) result.complete(null) else result.completeExceptionally(failure)
        }
        return result.copy()
    }

    override fun close() { closeAsync() }

    private fun runOnMainThread(action: () -> Unit) {
        if (Bukkit.isPrimaryThread()) action()
        else sync(action)
    }
}

internal fun commonEntityFlags(
    entity: LivingEntity,
    invisibleForViewer: Boolean? = null,
    glowingForViewer: Boolean? = null,
): Byte {
    var flags = 0
    val invisible = invisibleForViewer ?: entity.isInvisible
    val glowing = glowingForViewer ?: entity.isGlowing
    if (entity.fireTicks > 0 || entity.visualFire == TriState.TRUE) flags = flags or 0x01
    if (entity.isSneaking) flags = flags or 0x02
    if (entity.isSwimming) flags = flags or 0x10
    if (invisible) flags = flags or 0x20
    if (!invisible && glowing) flags = flags or 0x40
    if (entity.isGliding) flags = flags or 0x80
    return flags.toByte()
}
