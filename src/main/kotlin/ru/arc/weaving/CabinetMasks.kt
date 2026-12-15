package ru.arc.weaving

import com.github.retrooper.packetevents.PacketEvents
import com.github.retrooper.packetevents.event.PacketListenerAbstract
import com.github.retrooper.packetevents.event.PacketListenerPriority
import com.github.retrooper.packetevents.event.PacketSendEvent
import com.github.retrooper.packetevents.protocol.packettype.PacketType
import com.github.retrooper.packetevents.protocol.world.states.type.StateTypes
import com.github.retrooper.packetevents.wrapper.play.server.WrapperPlayServerBlockChange
import com.github.retrooper.packetevents.wrapper.play.server.WrapperPlayServerMultiBlockChange
import io.papermc.paper.event.packet.PlayerChunkLoadEvent
import io.papermc.paper.event.packet.PlayerChunkUnloadEvent
import org.bukkit.Chunk
import org.bukkit.Material
import org.bukkit.block.Block
import org.bukkit.entity.Player
import org.bukkit.event.EventHandler
import org.bukkit.event.EventPriority
import org.bukkit.event.HandlerList
import org.bukkit.event.Listener
import org.bukkit.event.block.BlockBreakEvent
import org.bukkit.event.block.BlockDamageAbortEvent
import org.bukkit.event.block.BlockDamageEvent
import org.bukkit.event.player.PlayerChangedWorldEvent
import org.bukkit.event.player.PlayerQuitEvent
import org.bukkit.plugin.Plugin
import ru.arc.core.LifecycleTaskScope
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap

/**
 * Keep the real barrel, inventory and block collision. Only replace its client model, for viewers
 * who received this chunk. The packet listener reads positions only, never Bukkit world state.
 */
internal class CabinetMasks(private val plugin: Plugin) : Listener, AutoCloseable {
    private data class Column(val world: UUID, val key: Long)
    private fun Chunk.column() = Column(world.uid, chunkKey)
    private fun Block.column() = Column(world.uid, Chunk.getChunkKey(x shr 4, z shr 4))
    private val anchors = mutableMapOf<Column, MutableMap<Block, UUID>>()
    private val visible = ConcurrentHashMap<UUID, MutableSet<Long>>()
    private val barrier = Material.BARRIER.createBlockData()
    private val tasks = LifecycleTaskScope()
    private class Dig(val base: Block)
    private val digging = mutableMapOf<UUID, Dig>()
    private val packets = PacketEvents.getAPI().eventManager
    private val listener = object : PacketListenerAbstract(PacketListenerPriority.HIGHEST) {
        override fun onPacketSend(event: PacketSendEvent) {
            if (event.isCancelled || visible.isEmpty()) return
            val type = event.packetType
            if (type != PacketType.Play.Server.BLOCK_CHANGE && type != PacketType.Play.Server.MULTI_BLOCK_CHANGE) return
            val cells = visible[event.user.uuid ?: return] ?: return
            // Opening, closing, placement and denied interactions can all resend the real state.
            val version = event.serverVersion.toClientVersion()
            if (type == PacketType.Play.Server.BLOCK_CHANGE) {
                val p = WrapperPlayServerBlockChange(event)
                val pos = p.blockPosition
                if (Block.getBlockKey(pos.x, pos.y, pos.z) in cells && p.blockState.type == StateTypes.BARREL) {
                    p.blockState = StateTypes.BARRIER.createBlockState(version)
                    event.markForReEncode(true)
                }
            } else {
                val p = WrapperPlayServerMultiBlockChange(event)
                for (b in p.blocks) {
                    if (Block.getBlockKey(b.x, b.y, b.z) in cells && b.getBlockState(version).type == StateTypes.BARREL) {
                        b.setBlockState(StateTypes.BARRIER.createBlockState(version))
                        event.markForReEncode(true)
                    }
                }
            }
        }
    }

    init {
        plugin.server.pluginManager.registerEvents(this, plugin)
        packets.registerListener(listener)
    }

    fun show(base: Block, owner: UUID) {
        anchors.getOrPut(base.column()) { mutableMapOf() }[base] = owner
        base.chunk.playersSeeingChunk.forEach { cover(it, base) }
    }

    private fun cover(player: Player, base: Block) {
        if (digging[player.uniqueId]?.base == base) return
        visible.computeIfAbsent(player.uniqueId) { ConcurrentHashMap.newKeySet() }.add(base.blockKey)
        player.sendBlockChange(base.location, barrier)
    }

    private fun forget(player: Player, base: Block): Boolean {
        val cells = visible[player.uniqueId] ?: return false
        val removed = cells.remove(base.blockKey)
        if (cells.isEmpty()) visible.remove(player.uniqueId, cells)
        return removed
    }

    @EventHandler
    fun load(event: PlayerChunkLoadEvent) {
        anchors[event.chunk.column()]?.keys?.forEach { cover(event.player, it) }
    }

    @EventHandler
    fun unload(event: PlayerChunkUnloadEvent) {
        anchors[event.chunk.column()]?.keys?.forEach { forget(event.player, it) }
    }

    // A client cannot finish mining a barrier in survival. Reveal the actual block only to its
    // owner during a real sneak-dig. Paper still controls tool speed, cancellations and drops.
    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    fun damage(event: BlockDamageEvent) {
        val base = event.block
        val player = event.player
        if (!player.isSneaking || anchors[base.column()]?.get(base) != player.uniqueId) return
        val prior = digging[player.uniqueId]
        if (prior?.base == base) return
        if (prior != null) finish(player, prior.base)
        val dig = Dig(base)
        digging[player.uniqueId] = dig
        forget(player, base)
        player.sendBlockChange(base.location, base.blockData)
        tasks.runLater(200) { if (digging[player.uniqueId] === dig) finish(player, base) }
    }

    @EventHandler(priority = EventPriority.MONITOR)
    fun abort(event: BlockDamageAbortEvent) = finish(event.player, event.block)

    @EventHandler(priority = EventPriority.MONITOR)
    fun broken(event: BlockBreakEvent) {
        if (event.isCancelled) finish(event.player, event.block)
        else if (digging[event.player.uniqueId]?.base == event.block) digging.remove(event.player.uniqueId)
    }

    private fun finish(player: Player, base: Block) {
        if (digging[player.uniqueId]?.base != base) return
        digging.remove(player.uniqueId)
        if (player.world == base.world && player.isChunkSent(base.column().key) &&
            anchors[base.column()]?.get(base) == player.uniqueId && base.cabinetBarrel() != null
        ) cover(player, base)
    }

    @EventHandler fun leave(event: PlayerQuitEvent) = clear(event.player)
    @EventHandler fun change(event: PlayerChangedWorldEvent) = clear(event.player)
    private fun clear(player: Player) {
        digging.remove(player.uniqueId)
        visible.remove(player.uniqueId)
    }

    fun remove(base: Block) {
        val column = base.column()
        val bucket = anchors[column] ?: return
        val owner = bucket.remove(base) ?: return
        if (bucket.isEmpty()) anchors.remove(column)
        if (digging[owner]?.base == base) digging.remove(owner)
        if (!base.world.isChunkLoaded(base.x shr 4, base.z shr 4)) return
        for (player in base.chunk.playersSeeingChunk) {
            if (forget(player, base)) player.sendBlockChange(base.location, base.blockData)
        }
    }

    override fun close() {
        HandlerList.unregisterAll(this)
        tasks.close()
        packets.unregisterListener(listener)
        anchors.values.flatMap { it.keys }.forEach(::remove)
        visible.clear()
        digging.clear()
    }
}
