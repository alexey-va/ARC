package ru.arc.hooks.cmi

import com.github.retrooper.packetevents.PacketEvents
import com.github.retrooper.packetevents.event.EventManager
import com.github.retrooper.packetevents.event.PacketListenerAbstract
import com.github.retrooper.packetevents.event.PacketListenerPriority
import com.github.retrooper.packetevents.event.PacketSendEvent
import com.github.retrooper.packetevents.netty.buffer.ByteBufHelper
import com.github.retrooper.packetevents.protocol.packettype.PacketType.Play.Server
import com.github.retrooper.packetevents.wrapper.play.server.WrapperPlayServerAttachEntity
import com.github.retrooper.packetevents.wrapper.play.server.WrapperPlayServerBlockBreakAnimation
import com.github.retrooper.packetevents.wrapper.play.server.WrapperPlayServerCamera
import com.github.retrooper.packetevents.wrapper.play.server.WrapperPlayServerCollectItem
import com.github.retrooper.packetevents.wrapper.play.server.WrapperPlayServerDamageEvent
import com.github.retrooper.packetevents.wrapper.play.server.WrapperPlayServerEntityAnimation
import com.github.retrooper.packetevents.wrapper.play.server.WrapperPlayServerEntityEffect
import com.github.retrooper.packetevents.wrapper.play.server.WrapperPlayServerEntityEquipment
import com.github.retrooper.packetevents.wrapper.play.server.WrapperPlayServerEntityHeadLook
import com.github.retrooper.packetevents.wrapper.play.server.WrapperPlayServerEntityMetadata
import com.github.retrooper.packetevents.wrapper.play.server.WrapperPlayServerEntityPositionSync
import com.github.retrooper.packetevents.wrapper.play.server.WrapperPlayServerEntityRelativeMove
import com.github.retrooper.packetevents.wrapper.play.server.WrapperPlayServerEntityRelativeMoveAndRotation
import com.github.retrooper.packetevents.wrapper.play.server.WrapperPlayServerEntityRotation
import com.github.retrooper.packetevents.wrapper.play.server.WrapperPlayServerEntitySoundEffect
import com.github.retrooper.packetevents.wrapper.play.server.WrapperPlayServerEntityStatus
import com.github.retrooper.packetevents.wrapper.play.server.WrapperPlayServerEntityTeleport
import com.github.retrooper.packetevents.wrapper.play.server.WrapperPlayServerEntityVelocity
import com.github.retrooper.packetevents.wrapper.play.server.WrapperPlayServerFacePlayer
import com.github.retrooper.packetevents.wrapper.play.server.WrapperPlayServerHurtAnimation
import com.github.retrooper.packetevents.wrapper.play.server.WrapperPlayServerPlayerInfoUpdate
import com.github.retrooper.packetevents.wrapper.play.server.WrapperPlayServerRemoveEntityEffect
import com.github.retrooper.packetevents.wrapper.play.server.WrapperPlayServerSetPassengers
import com.github.retrooper.packetevents.wrapper.play.server.WrapperPlayServerSpawnEntity
import com.github.retrooper.packetevents.wrapper.play.server.WrapperPlayServerSystemChatMessage
import com.github.retrooper.packetevents.wrapper.play.server.WrapperPlayServerUpdateAttributes
import net.kyori.adventure.key.Key
import net.kyori.adventure.text.Component
import net.kyori.adventure.text.TranslatableComponent
import net.kyori.adventure.text.event.HoverEvent
import ru.arc.util.Logging.warn
import java.util.EnumSet
import java.util.UUID
import java.util.concurrent.atomic.AtomicLong

/** Paper owns tracking. Netty only reads published viewer snapshots and filters residual sends. */
internal class IgnorePacketFilter(
    private val targets: (UUID) -> Set<Int>,
    private val ignored: (UUID, UUID) -> Boolean,
    private val ignoresChat: (UUID, UUID) -> Boolean = { _, _ -> false },
    private val active: (UUID) -> Boolean = { true },
    private val hiddenBubble: (UUID, Int) -> Boolean = { _, _ -> false },
) : PacketListenerAbstract(PacketListenerPriority.HIGHEST), AutoCloseable {
    @Volatile private var events: EventManager? = null
    private val dropped = AtomicLong()
    private val edited = AtomicLong()
    private val errors = AtomicLong()

    fun start() {
        if (events != null) return
        events = PacketEvents.getAPI().eventManager.also { it.registerListener(this) }
    }

    override fun close() {
        val manager = events ?: return
        events = null
        manager.unregisterListener(this)
    }

    fun diagnostics(): String =
        "packets=${if (events == null) "off" else "on"} dropped=${dropped.get()} edited=${edited.get()} errors=${errors.get()}"

    override fun onPacketSend(event: PacketSendEvent) {
        if (events == null || event.isCancelled) return
        val type = event.packetType as? Server ?: return
        if (type !in direct && type !in related) return
        val viewer = event.user.uuid ?: return
        if (!active(viewer)) return
        val previous = event.lastUsedWrapper
        var changed = false
        try {
            if (type == Server.SYSTEM_CHAT_MESSAGE) {
                val packet = WrapperPlayServerSystemChatMessage(event)
                if (packet.isOverlay) return
                val player = presencePlayer(packet.message) ?: return
                if (player != viewer && ignoresChat(viewer, player)) drop(event)
                return
            }
            if (type == Server.PLAYER_INFO_UPDATE) {
                // Player info may arrive without a local entity, including after a server switch.
                val packet = WrapperPlayServerPlayerInfoUpdate(event)
                val visible = packet.entries.filterNot { it.profileId != viewer && ignored(viewer, it.profileId) }
                if (visible.size == packet.entries.size) return
                if (visible.isEmpty()) return drop(event)
                packet.entries = visible
            } else {
                val hidden = targets(viewer)
                if (hidden.isEmpty()) return
                when (type) {
                    Server.SET_PASSENGERS -> {
                        val packet = WrapperPlayServerSetPassengers(event)
                        if (packet.entityId in hidden) return drop(event)
                        if (packet.passengers.none { it in hidden }) return
                        // An empty replacement clears the last rider on a still-visible vehicle.
                        packet.passengers = packet.passengers.filterNot { it in hidden }.toIntArray()
                    }
                    Server.ATTACH_ENTITY -> {
                        val packet = WrapperPlayServerAttachEntity(event)
                        if (packet.attachedId in hidden) return drop(event)
                        if (packet.holdingId !in hidden) return
                        packet.holdingId = 0
                    }
                    Server.DAMAGE_EVENT -> {
                        val packet = WrapperPlayServerDamageEvent(event)
                        if (packet.entityId in hidden) return drop(event)
                        // PacketEvents 2.12–2.15 exposes both optional source IDs in wire form (id + 1).
                        val cause = packet.sourceCauseId - 1 in hidden
                        val source = packet.sourceDirectId - 1 in hidden
                        if (!cause && !source) return
                        if (cause) packet.sourceCauseId = 0
                        if (source) packet.sourceDirectId = 0
                    }
                    else -> {
                        val id = when (type) {
                            Server.COLLECT_ITEM -> WrapperPlayServerCollectItem(event).collectorEntityId
                            Server.ENTITY_SOUND_EFFECT -> WrapperPlayServerEntitySoundEffect(event).entityId
                            Server.FACE_PLAYER -> WrapperPlayServerFacePlayer(event).targetEntity?.entityId ?: return
                            Server.BLOCK_BREAK_ANIMATION -> {
                                val packet = WrapperPlayServerBlockBreakAnimation(event)
                                if (packet.destroyStage.toInt() !in 0..9) return
                                packet.entityId
                            }
                            else -> directEntityId(event, type)
                        }
                        if (id in hidden || ((type == Server.SPAWN_ENTITY || type == Server.ENTITY_METADATA) &&
                                hiddenBubble(viewer, id))
                        ) drop(event)
                        return
                    }
                }
            }
            event.markForReEncode(true)
            changed = true
            edited.incrementAndGet()
        } catch (ex: RuntimeException) {
            if (errors.incrementAndGet() == 1L) warn("Ignore packet filter skipped {} ({})", type, ex.javaClass.simpleName)
        } finally {
            // Reading a wrapper sets lastUsedWrapper. Leave earlier listeners' edits intact on a no-op.
            if (!changed && event.lastUsedWrapper !== previous) event.lastUsedWrapper = previous
        }
    }

    private fun drop(event: PacketSendEvent) {
        event.isCancelled = true
        dropped.incrementAndGet()
    }

    private companion object {
        val direct = EnumSet.of(
            Server.SPAWN_ENTITY, Server.ENTITY_METADATA, Server.ENTITY_EQUIPMENT, Server.UPDATE_ATTRIBUTES,
            Server.ENTITY_RELATIVE_MOVE, Server.ENTITY_RELATIVE_MOVE_AND_ROTATION, Server.ENTITY_ROTATION,
            Server.ENTITY_POSITION_SYNC, Server.ENTITY_TELEPORT, Server.ENTITY_HEAD_LOOK, Server.ENTITY_VELOCITY,
            Server.ENTITY_ANIMATION, Server.ENTITY_STATUS, Server.HURT_ANIMATION, Server.ENTITY_EFFECT,
            Server.REMOVE_ENTITY_EFFECT, Server.CAMERA,
        )
        val related = EnumSet.of(
            Server.PLAYER_INFO_UPDATE, Server.SYSTEM_CHAT_MESSAGE, Server.SET_PASSENGERS, Server.ATTACH_ENTITY, Server.DAMAGE_EVENT,
            Server.COLLECT_ITEM, Server.ENTITY_SOUND_EFFECT, Server.FACE_PLAYER, Server.BLOCK_BREAK_ANIMATION,
        )
        val playerType: Key = Key.key("minecraft:player")

        /** Native join/quit notices identify the player on the name argument, even after local removal. */
        fun presencePlayer(message: Component): UUID? {
            if (message !is TranslatableComponent) return null
            when (message.key()) {
                "multiplayer.player.joined", "multiplayer.player.joined.renamed", "multiplayer.player.left" -> Unit
                else -> return null
            }
            val name = message.arguments().firstOrNull()?.value() as? Component ?: return null
            val hover = name.hoverEvent() ?: return null
            if (hover.action() != HoverEvent.Action.SHOW_ENTITY) return null
            val entity = hover.value() as? HoverEvent.ShowEntity ?: return null
            return if (entity.type() == playerType) entity.id() else null
        }

        /** Respect edits already made for this viewer. Otherwise read just the leading ID on hot paths. */
        fun directEntityId(event: PacketSendEvent, type: Server): Int = when (val packet = event.lastUsedWrapper) {
            is WrapperPlayServerSpawnEntity -> packet.entityId
            is WrapperPlayServerEntityMetadata -> packet.entityId
            is WrapperPlayServerEntityEquipment -> packet.entityId
            is WrapperPlayServerUpdateAttributes -> packet.entityId
            is WrapperPlayServerEntityRelativeMove -> packet.entityId
            is WrapperPlayServerEntityRelativeMoveAndRotation -> packet.entityId
            is WrapperPlayServerEntityRotation -> packet.entityId
            is WrapperPlayServerEntityPositionSync -> packet.id
            is WrapperPlayServerEntityTeleport -> packet.entityId
            is WrapperPlayServerEntityHeadLook -> packet.entityId
            is WrapperPlayServerEntityVelocity -> packet.entityId
            is WrapperPlayServerEntityAnimation -> packet.entityId
            is WrapperPlayServerEntityStatus -> packet.entityId
            is WrapperPlayServerHurtAnimation -> packet.entityId
            is WrapperPlayServerEntityEffect -> packet.entityId
            is WrapperPlayServerRemoveEntityEffect -> packet.entityId
            is WrapperPlayServerCamera -> packet.cameraId
            else -> {
                val buffer = event.byteBuf
                val index = ByteBufHelper.readerIndex(buffer)
                try {
                    if (type == Server.ENTITY_STATUS) ByteBufHelper.readInt(buffer) else ByteBufHelper.readVarInt(buffer)
                } finally {
                    ByteBufHelper.readerIndex(buffer, index)
                }
            }
        }
    }
}
