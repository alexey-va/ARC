package ru.arc.weaving

import org.bukkit.Location
import org.bukkit.block.Block
import org.bukkit.block.BlockFace
import org.bukkit.entity.Player
import org.bukkit.plugin.Plugin
import ru.arc.core.BudgetedTaskQueue
import ru.arc.paper.npc.PacketNpcInteraction
import ru.arc.paper.npc.PacketPlayerNpc
import ru.arc.paper.npc.PaperPacketNpcs
import java.util.logging.Level

/** A packet-only skeleton on a packet-only seat. No Citizens record, AI or server-side NPC inventory. */
internal class ThroneRegents(
    private val plugin: Plugin,
    work: BudgetedTaskQueue,
    sit: (Player, Block) -> Unit,
) : AutoCloseable {
    private val byBase = mutableMapOf<Block, PacketPlayerNpc>()
    private val byActor = mutableMapOf<PacketPlayerNpc, Block>()
    private val renderer = lazy(LazyThreadSafetyMode.NONE) {
        PaperPacketNpcs(plugin, "furniture-regents", work).apply {
            onInteract = { player, npc, action ->
                if (action == PacketNpcInteraction.INTERACT) byActor[npc]?.let { sit(player, it) }
            }
        }
    }

    fun show(base: Block, facing: BlockFace) {
        if (base in byBase) return
        val feet = feet(base, facing)
        val actor = renderer.value.spawnSkeleton(feet)
        try {
            actor.viewRange = 20.0
            actor.scale = SCALE
            actor.sit(feet)
            byBase[base] = actor
            byActor[actor] = base
        } catch (failure: Exception) {
            actor.remove()
            throw failure
        }
    }

    fun hide(base: Block) {
        val actor = byBase.remove(base) ?: return
        byActor.remove(actor)
        actor.remove()
    }

    override fun close() {
        byActor.clear()
        byBase.clear()
        if (!renderer.isInitialized()) return
        renderer.value.closeAsync().whenComplete { _, cause ->
            if (cause != null) plugin.logger.log(Level.WARNING, "Could not retire throne NPCs", cause)
        }
    }

    companion object {
        const val SCALE = 1.171875

        internal fun feet(base: Block, facing: BlockFace): Location =
            Location(base.world, base.x + .5 + facing.modX * .075, base.y + .32,
                base.z + .5 + facing.modZ * .075, facing.throneYaw, 0f)
    }
}

internal val BlockFace.throneYaw: Float
    get() = when (this) {
        BlockFace.SOUTH -> 0f
        BlockFace.WEST -> 90f
        BlockFace.NORTH -> 180f
        BlockFace.EAST -> -90f
        else -> error("Expected a cardinal throne direction")
    }
