package ru.arc.ui

import com.github.retrooper.packetevents.PacketEvents
import com.github.retrooper.packetevents.event.PacketListenerAbstract
import com.github.retrooper.packetevents.event.PacketReceiveEvent
import com.github.retrooper.packetevents.event.UserDisconnectEvent
import com.github.retrooper.packetevents.event.UserConnectEvent
import com.github.retrooper.packetevents.protocol.packettype.PacketType
import com.github.retrooper.packetevents.wrapper.play.client.WrapperPlayClientPong
import com.github.retrooper.packetevents.wrapper.play.server.WrapperPlayServerPing
import io.netty.channel.Channel
import io.netty.channel.ChannelHandlerContext
import io.netty.channel.ChannelOutboundHandlerAdapter
import io.netty.channel.ChannelPromise
import org.bukkit.GameMode
import org.bukkit.entity.Player
import org.bukkit.event.EventHandler
import org.bukkit.event.EventPriority
import org.bukkit.event.HandlerList
import org.bukkit.event.Listener
import org.bukkit.event.inventory.InventoryCloseEvent
import org.bukkit.event.inventory.InventoryCreativeEvent
import org.bukkit.event.player.PlayerGameModeChangeEvent
import org.bukkit.event.player.PlayerJoinEvent
import org.bukkit.plugin.Plugin
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.ThreadLocalRandom
import java.util.concurrent.atomic.AtomicBoolean
import java.util.logging.Level

/** Only the outbound view is simplified. Minecraft still handles clicks on the real inventory. */
internal class ShulkerPreviews(private val plugin: Plugin) : PacketListenerAbstract(), Listener, AutoCloseable {
    private val api = PacketEvents.getAPI()
    private val packets = ShulkerPackets()
    private val handlers = ConcurrentHashMap<Channel, View>()
    private val warned = AtomicBoolean()

    init {
        api.eventManager.registerListener(this)
        plugin.server.pluginManager.registerEvents(this, plugin)
        plugin.server.onlinePlayers.forEach { attach(it) }
    }

    // PlayerJoinEvent and PacketEvents UserLoginEvent are both too late for the first inventory.
    override fun onUserConnect(event: UserConnectEvent) {
        install(event.user.channel as? Channel ?: return)
    }

    override fun onUserDisconnect(event: UserDisconnectEvent) {
        remove(event.user.channel as? Channel ?: return)
    }

    @EventHandler
    fun join(event: PlayerJoinEvent) = attach(event.player)

    private fun attach(player: Player) {
        val channel = api.playerManager.getChannel(player) as? Channel ?: return
        val view = install(channel)
        val creative = player.gameMode == GameMode.CREATIVE
        channel.eventLoop().execute { view.projection.creative = creative }
    }

    // Creative slot edits contain an entire client-authored stack. Restore the authoritative
    // inventory *before* the client enters Creative, and refresh the view on the return trip.
    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    fun gameMode(event: PlayerGameModeChangeEvent) {
        val channel = api.playerManager.getChannel(event.player) as? Channel ?: return
        val view = handlers[channel] ?: return
        val creative = event.newGameMode == GameMode.CREATIVE
        if (creative == (event.player.gameMode == GameMode.CREATIVE)) return
        // Order the change after any abilities packets that are still queued on this connection.
        channel.eventLoop().execute {
            view.projection.creative = creative
            view.waiting = creative
            view.confirmation = 0
            view.previewOpen = false
        }
        packets.refresh(event.player)
        if (creative) confirmInventory(event.player, channel, view)
    }

    // A quick close can discard a correction addressed to the previous window. Window zero
    // remains addressable, even if the client has already opened its Creative inventory.
    @EventHandler(priority = EventPriority.MONITOR)
    fun closeWindow(event: InventoryCloseEvent) {
        val viewer = event.player as? Player ?: return
        if (viewer.gameMode != GameMode.CREATIVE) return
        val channel = api.playerManager.getChannel(viewer) as? Channel ?: return
        val view = handlers[channel] ?: return
        if (!view.waiting) return
        channel.eventLoop().execute { view.previewOpen = false }
        packets.refreshPersonal(viewer)
        confirmInventory(viewer, channel, view)
    }

    // A Creative pickup and placement are independent client writes, including EMPTY for
    // the source. Never apply half a move while the client can still be holding a preview.
    // Vanilla handles the ping on its game thread, after applying the full personal inventory.
    private fun confirmInventory(viewer: Player, channel: Channel, view: View) {
        val user = api.playerManager.getUser(viewer) ?: return
        channel.eventLoop().execute {
            // Changing mode can also refresh a still-open chest. Its preview stays guarded
            // until the next window-zero refresh on close, even if an earlier pong arrives.
            if (view.previewOpen || !view.projection.creative) return@execute
            val token = ThreadLocalRandom.current().nextInt(1, Int.MAX_VALUE)
            view.confirmation = token
            user.sendPacket(WrapperPlayServerPing(token))
        }
    }

    override fun onPacketReceive(event: PacketReceiveEvent) {
        val type = event.packetType
        if (type != PacketType.Play.Client.CREATIVE_INVENTORY_ACTION && type != PacketType.Play.Client.PONG) return
        val view = handlers[event.user.channel as? Channel ?: return] ?: return
        if (!view.waiting) return
        if (type == PacketType.Play.Client.CREATIVE_INVENTORY_ACTION) {
            event.isCancelled = true
        } else if (view.confirmation != 0 && WrapperPlayClientPong(event).id == view.confirmation) {
            view.waiting = false
            view.confirmation = 0
        }
    }

    // Reject a stale client echo even if a saved Creative toolbar outlives the mode change.
    @EventHandler(priority = EventPriority.LOWEST)
    fun creativeEdit(event: InventoryCreativeEvent) {
        if (event.cursor.persistentDataContainer.has(ShulkerTooltip.marker)) event.isCancelled = true
    }

    private fun install(channel: Channel): View = handlers.computeIfAbsent(channel) {
        val view = View()
        channel.pipeline().addLast("arc_shulker_preview", view)
        view
    }

    private fun remove(channel: Channel) {
        val view = handlers.remove(channel) ?: return
        val pipeline = channel.pipeline()
        if (pipeline.context(view) != null) pipeline.remove(view)
    }

    override fun close() {
        api.eventManager.unregisterListener(this)
        HandlerList.unregisterAll(this)
        handlers.keys.forEach(::remove)
        plugin.server.onlinePlayers.forEach(packets::refresh)
    }

    private inner class View : ChannelOutboundHandlerAdapter() {
        val projection = packets.View()
        @Volatile var waiting = false
        var previewOpen = false
        var confirmation = 0

        override fun write(ctx: ChannelHandlerContext, msg: Any, promise: ChannelPromise) {
            val outgoing = try {
                projection.project(msg)
            } catch (failure: Exception) {
                if (warned.compareAndSet(false, true)) {
                    plugin.logger.log(Level.WARNING, "Could not simplify shulker tooltip, sending vanilla inventory", failure)
                }
                msg
            }
            if (outgoing !== msg && projection.creative) {
                previewOpen = true
                confirmation = 0
                waiting = true
            }
            ctx.write(outgoing, promise)
        }
    }
}
