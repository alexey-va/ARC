package ru.arc.hooks.cmi

import com.github.retrooper.packetevents.PacketEvents
import com.github.retrooper.packetevents.PacketEventsAPI
import com.github.retrooper.packetevents.event.EventManager
import com.github.retrooper.packetevents.event.PacketSendEvent
import com.github.retrooper.packetevents.manager.server.ServerVersion
import com.github.retrooper.packetevents.netty.buffer.ByteBufOperator
import com.github.retrooper.packetevents.protocol.ConnectionState
import com.github.retrooper.packetevents.protocol.packettype.PacketType.Play.Server
import com.github.retrooper.packetevents.protocol.player.User
import com.github.retrooper.packetevents.settings.PacketEventsSettings
import com.github.retrooper.packetevents.wrapper.PacketWrapper
import com.github.retrooper.packetevents.wrapper.play.server.WrapperPlayServerAttachEntity
import com.github.retrooper.packetevents.wrapper.play.server.WrapperPlayServerCollectItem
import com.github.retrooper.packetevents.wrapper.play.server.WrapperPlayServerDamageEvent
import com.github.retrooper.packetevents.wrapper.play.server.WrapperPlayServerEntityRelativeMove
import com.github.retrooper.packetevents.wrapper.play.server.WrapperPlayServerPlayerInfoUpdate
import com.github.retrooper.packetevents.wrapper.play.server.WrapperPlayServerPlayerInfoUpdate.Action
import com.github.retrooper.packetevents.wrapper.play.server.WrapperPlayServerPlayerInfoUpdate.PlayerInfo
import com.github.retrooper.packetevents.wrapper.play.server.WrapperPlayServerSetPassengers
import com.github.retrooper.packetevents.wrapper.play.server.WrapperPlayServerSystemChatMessage
import io.kotest.core.spec.style.StringSpec
import io.kotest.matchers.shouldBe
import io.kotest.matchers.types.shouldBeSameInstanceAs
import io.mockk.every
import io.mockk.mockk
import io.mockk.verify
import net.kyori.adventure.key.Key
import net.kyori.adventure.text.Component
import net.kyori.adventure.text.event.HoverEvent
import java.nio.ByteBuffer
import java.util.EnumSet
import java.util.UUID

class IgnorePacketFilterTest : StringSpec({
    val viewer = UUID(0, 1)
    val target = UUID(0, 2)
    val other = UUID(0, 3)
    val previousApi = PacketEvents.getAPI()
    val version = ServerVersion.V_1_21_11
    val api = mockk<PacketEventsAPI<Any>>(relaxed = true)
    val events = mockk<EventManager>(relaxed = true)
    beforeSpec {
        val buffers = mockk<ByteBufOperator>()
        every { buffers.readerIndex(any()) } answers { firstArg<ByteBuffer>().position() }
        every { buffers.readerIndex(any(), any()) } answers { firstArg<ByteBuffer>().position(secondArg<Int>()) }
        every { buffers.readByte(any()) } answers { firstArg<ByteBuffer>().get() }
        every { buffers.readInt(any()) } answers { firstArg<ByteBuffer>().int }
        every { api.nettyManager.byteBufOperator } returns buffers
        every { api.settings } returns PacketEventsSettings().reEncodeByDefault(false)
        every { api.serverManager.version } returns version
        every { api.eventManager } returns events
        PacketEvents.setAPI(api)
    }
    afterSpec { PacketEvents.setAPI(previousApi) }

    fun filter(ids: Set<Int> = setOf(300)) = IgnorePacketFilter(
        targets = { if (it == viewer) ids else emptySet() },
        ignored = { recipient, sender -> recipient == viewer && sender == target },
    ).also { it.start() }

    fun IgnorePacketFilter.send(
        type: Server,
        wrapper: PacketWrapper<*>? = null,
        recipient: UUID = viewer,
        buffer: ByteBuffer = ByteBuffer.allocate(0),
    ): PacketSendEvent {
        val connection = mockk<User> {
            every { uuid } returns recipient
            every { clientVersion } returns version.toClientVersion()
            every { encoderState } returns ConnectionState.PLAY
        }
        val event = object : PacketSendEvent(0, type, version, Any(), connection, Any(), buffer) {}
        event.lastUsedWrapper = wrapper
        onPacketSend(event)
        return event
    }

    "profile batches preserve actions, self and other recipients even before an entity exists" {
        filter(emptySet()).use { listener ->
            val actions = EnumSet.of(Action.ADD_PLAYER, Action.UPDATE_LISTED, Action.UPDATE_HAT)
            val shared = WrapperPlayServerPlayerInfoUpdate(actions, listOf(PlayerInfo(viewer), PlayerInfo(target), PlayerInfo(other)))
            val event = listener.send(Server.PLAYER_INFO_UPDATE, shared)
            event.isCancelled shouldBe false
            event.needsReEncode() shouldBe true
            val edited = event.lastUsedWrapper as WrapperPlayServerPlayerInfoUpdate
            edited.entries.map { it.profileId } shouldBe listOf(viewer, other)
            edited.actions shouldBe actions
            shared.entries.map { it.profileId } shouldBe listOf(viewer, target, other)
            val untouched = listener.send(Server.PLAYER_INFO_UPDATE, shared, recipient = other)
            untouched.lastUsedWrapper shouldBeSameInstanceAs shared
            untouched.needsReEncode() shouldBe false
            val hat = WrapperPlayServerPlayerInfoUpdate(Action.UPDATE_HAT, PlayerInfo(target))
            listener.send(Server.PLAYER_INFO_UPDATE, hat).isCancelled shouldBe true
            listener.send(Server.PLAYER_INFO_UPDATE, hat, recipient = target).isCancelled shouldBe false
        }
    }

    "ignore all keeps self and removing the rule immediately permits profile and entity restoration" {
        var active = true
        val listener = IgnorePacketFilter(
            targets = { if (active) setOf(300) else emptySet() },
            ignored = { _, _ -> active },
        )
        listener.use {
            listener.start()
            val shared = WrapperPlayServerPlayerInfoUpdate(Action.ADD_PLAYER, PlayerInfo(viewer), PlayerInfo(target))
            val move = WrapperPlayServerEntityRelativeMove(300, 0.0, 0.0, 0.0, true)
            val hidden = listener.send(Server.PLAYER_INFO_UPDATE, shared)
            (hidden.lastUsedWrapper as WrapperPlayServerPlayerInfoUpdate).entries.single().profileId shouldBe viewer
            listener.send(Server.ENTITY_RELATIVE_MOVE, move).isCancelled shouldBe true
            active = false
            val restored = listener.send(Server.PLAYER_INFO_UPDATE, shared)
            restored.isCancelled shouldBe false
            restored.lastUsedWrapper shouldBeSameInstanceAs shared
            listener.send(Server.ENTITY_RELATIVE_MOVE, move).isCancelled shouldBe false
        }
    }

    "passenger replacement retains the vehicle and unrelated riders, including an empty dismount" {
        filter().use { listener ->
            val shared = WrapperPlayServerSetPassengers(40, intArrayOf(10, 300, 20))
            val event = listener.send(Server.SET_PASSENGERS, shared)
            val packet = event.lastUsedWrapper as WrapperPlayServerSetPassengers
            packet.entityId shouldBe 40
            packet.passengers.toList() shouldBe listOf(10, 20)
            shared.passengers.toList() shouldBe listOf(10, 300, 20)
            listener.send(Server.SET_PASSENGERS, shared, other).lastUsedWrapper shouldBeSameInstanceAs shared
            val clear = listener.send(Server.SET_PASSENGERS, WrapperPlayServerSetPassengers(40, intArrayOf(300)))
            clear.isCancelled shouldBe false
            clear.needsReEncode() shouldBe true
            (clear.lastUsedWrapper as WrapperPlayServerSetPassengers).passengers.size shouldBe 0
            listener.send(Server.SET_PASSENGERS, WrapperPlayServerSetPassengers(300, intArrayOf(40))).isCancelled shouldBe true
        }
    }

    "visible damage keeps its victim and unrelated source, including the wire offset" {
        filter().use { listener ->
            val hit = WrapperPlayServerDamageEvent(42, mockk(), 301, 300, null)
            val event = listener.send(Server.DAMAGE_EVENT, hit)
            event.isCancelled shouldBe false
            val edited = event.lastUsedWrapper as WrapperPlayServerDamageEvent
            edited.entityId shouldBe 42
            edited.sourceCauseId shouldBe 0
            edited.sourceDirectId shouldBe 300
            hit.sourceCauseId shouldBe 301
            val hiddenHit = WrapperPlayServerDamageEvent(300, mockk(), 0, 0, null)
            listener.send(Server.DAMAGE_EVENT, hiddenHit).isCancelled shouldBe true
            listener.send(Server.COLLECT_ITEM, WrapperPlayServerCollectItem(42, 300, 1)).isCancelled shouldBe true
            listener.send(Server.COLLECT_ITEM, WrapperPlayServerCollectItem(42, 299, 1)).isCancelled shouldBe false
            val leash = listener.send(Server.ATTACH_ENTITY, WrapperPlayServerAttachEntity(42, 300, true))
            (leash.lastUsedWrapper as WrapperPlayServerAttachEntity).holdingId shouldBe 0
        }
    }

    "chat display is suppressed for its hidden owner without touching a neighbouring display" {
        IgnorePacketFilter(
            targets = { setOf(42) },
            ignored = { _, _ -> false },
            hiddenBubble = { id, display -> id == viewer && display == 37 },
        ).use { listener ->
            listener.start()
            for (type in listOf(Server.SPAWN_ENTITY, Server.ENTITY_METADATA)) {
                listener.send(type, buffer = ByteBuffer.wrap(byteArrayOf(37))).isCancelled shouldBe true
                listener.send(type, buffer = ByteBuffer.wrap(byteArrayOf(38))).isCancelled shouldBe false
                listener.send(type, recipient = other, buffer = ByteBuffer.wrap(byteArrayOf(37))).isCancelled shouldBe false
            }
        }
    }

    "raw entity headers leave the reader position unchanged and yield to prior viewer-specific edits" {
        filter().use { listener ->
            val raw = ByteBuffer.wrap(byteArrayOf(99, 0xac.toByte(), 2, 55)).position(1)
            for (type in listOf(Server.ENTITY_RELATIVE_MOVE, Server.ENTITY_EQUIPMENT, Server.SPAWN_ENTITY, Server.ENTITY_METADATA)) {
                listener.send(type, buffer = raw).isCancelled shouldBe true
                raw.position() shouldBe 1
                listener.send(type, recipient = other, buffer = raw).isCancelled shouldBe false
            }
            val status = ByteBuffer.wrap(byteArrayOf(0, 0, 1, 44, 99))
            listener.send(Server.ENTITY_STATUS, buffer = status).isCancelled shouldBe true
            status.position() shouldBe 0
            val remapped = WrapperPlayServerEntityRelativeMove(42, 0.0, 0.0, 0.0, true)
            val event = listener.send(Server.ENTITY_RELATIVE_MOVE, remapped, buffer = raw)
            event.isCancelled shouldBe false
            event.lastUsedWrapper shouldBeSameInstanceAs remapped
            listener.diagnostics().contains("errors=0") shouldBe true
        }
    }

    "native join, rename and quit notices use only the first player hover UUID and the chat rule" {
        fun name(id: UUID, type: String = "minecraft:player") = Component.empty()
            .append(Component.text("OtherQA"))
            .hoverEvent(HoverEvent.showEntity(Key.key(type), id, Component.text("OtherQA")))
        val joined = Component.translatable("multiplayer.player.joined").arguments(name(target))
        val renamed = Component.translatable("multiplayer.player.joined.renamed").arguments(name(target), Component.text("Old"))
        val left = Component.translatable("multiplayer.player.left").arguments(name(target))
        val listener = IgnorePacketFilter(
            targets = { emptySet() },
            ignored = { _, _ -> false },
            ignoresChat = { recipient, sender -> recipient == viewer && sender == target },
        )
        listener.use {
            listener.start()
            for (notice in listOf(joined, renamed, left)) {
                val packet = WrapperPlayServerSystemChatMessage(false, notice)
                listener.send(Server.SYSTEM_CHAT_MESSAGE, packet).isCancelled shouldBe true
                listener.send(Server.SYSTEM_CHAT_MESSAGE, packet, other).isCancelled shouldBe false
                listener.send(Server.SYSTEM_CHAT_MESSAGE, WrapperPlayServerSystemChatMessage(true, notice)).isCancelled shouldBe false
            }
            val unrelated = listOf(
                left.arguments(name(other)), left.arguments(name(target, "minecraft:pig")),
                left.arguments(Component.text("OtherQA")), renamed.arguments(name(other), name(target)),
                Component.translatable("multiplayer.player.left"), Component.text("OtherQA left the game"),
                Component.translatable("chat.type.text").arguments(name(target), Component.text("hello")),
            )
            for (notice in unrelated) {
                val packet = WrapperPlayServerSystemChatMessage(false, notice)
                val event = listener.send(Server.SYSTEM_CHAT_MESSAGE, packet)
                event.isCancelled shouldBe false
                event.needsReEncode() shouldBe false
                event.lastUsedWrapper shouldBeSameInstanceAs packet
            }
            listener.diagnostics().contains("errors=0") shouldBe true
        }
        filter().use { worldOnly ->
            worldOnly.send(Server.SYSTEM_CHAT_MESSAGE, WrapperPlayServerSystemChatMessage(false, left)).isCancelled shouldBe false
        }
    }

    "inactive viewers bypass packet decoding and policy lookups" {
        val listener = IgnorePacketFilter(
            targets = { error("unexpected entity lookup") },
            ignored = { _, _ -> error("unexpected profile lookup") },
            ignoresChat = { _, _ -> error("unexpected chat lookup") },
            active = { false },
        )
        listener.use {
            listener.start()
            // These empty buffers would fail any attempt to decode the packet.
            for (type in listOf(Server.SYSTEM_CHAT_MESSAGE, Server.PLAYER_INFO_UPDATE, Server.ENTITY_METADATA)) {
                listener.send(type).isCancelled shouldBe false
            }
            listener.diagnostics() shouldBe "packets=on dropped=0 edited=0 errors=0"
        }
    }

    "cleanup, world sounds and signed or disguised chat bypass the filter, and lifecycle is idempotent" {
        val listener = filter()
        listener.start()
        val packets = listOf(
            Server.DESTROY_ENTITIES, Server.PLAYER_INFO_REMOVE, Server.SOUND_EFFECT,
            Server.CHAT_MESSAGE, Server.DISGUISED_CHAT,
        )
        for (type in packets) {
            val event = listener.send(type)
            event.isCancelled shouldBe false
            event.needsReEncode() shouldBe false
        }
        listener.close()
        listener.close()
        listener.send(Server.COLLECT_ITEM, WrapperPlayServerCollectItem(42, 300, 1)).isCancelled shouldBe false
        verify(exactly = 1) { events.registerListener(listener) }
        verify(exactly = 1) { events.unregisterListener(listener) }
        listener.diagnostics() shouldBe "packets=off dropped=0 edited=0 errors=0"
    }
})
