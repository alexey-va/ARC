package ru.arc.drawers

import org.bukkit.Chunk
import org.bukkit.FluidCollisionMode
import org.bukkit.GameMode
import org.bukkit.Material
import org.bukkit.NamespacedKey
import org.bukkit.block.Block
import org.bukkit.block.BlockFace
import org.bukkit.block.data.type.Barrel
import org.bukkit.entity.Player
import org.bukkit.event.EventHandler
import org.bukkit.event.Listener
import org.bukkit.event.player.PlayerChangedWorldEvent
import org.bukkit.event.player.PlayerQuitEvent
import org.bukkit.persistence.PersistentDataType
import org.bukkit.plugin.Plugin
import java.util.UUID

internal class DrawerGuidance(
    plugin: Plugin,
    private val store: DrawerStore,
    private val visuals: DrawerGuideVisuals,
    private val controllers: DrawerControllers,
    private val controllerVisuals: ControllerVisuals,
) : Listener {
    private val clicksKey = NamespacedKey(plugin, "guide_clicks")

    private fun target(player: Player, includeDrawers: Boolean): Pair<Block, BlockFace>? {
        if (player.isDead || player.gameMode == GameMode.SPECTATOR) return null
        val reach = player.drawerReach()
        val eye = player.eyeLocation
        if (!reach.isFinite() || reach <= 0.0 || !store.hasGuidanceNear(eye, reach, includeDrawers)) return null
        val direction = eye.direction
        val end = eye.clone().add(direction.clone().multiply(reach))
        // Paper's ray trace can load chunks. Only inspect the corridor the viewer has actually received.
        for (x in (minOf(eye.blockX, end.blockX) shr 4)..(maxOf(eye.blockX, end.blockX) shr 4)) {
            for (z in (minOf(eye.blockZ, end.blockZ) shr 4)..(maxOf(eye.blockZ, end.blockZ) shr 4)) {
                if (!eye.world.isChunkLoaded(x, z) || !player.isChunkSent(Chunk.getChunkKey(x, z))) return null
            }
        }
        val hit = eye.world.rayTraceBlocks(eye, direction, reach, FluidCollisionMode.NEVER) ?: return null
        return (hit.hitBlock ?: return null) to (hit.hitBlockFace ?: return null)
    }

    fun refresh(player: Player) {
        val viewer = player.uniqueId
        val includeDrawers = clicks(player) < GUIDE_CLICKS
        val (block, side) = target(player, includeDrawers) ?: return clear(viewer)
        if (block.type == Material.BLAST_FURNACE) {
            val overview = controllers.overview(block) ?: return clear(viewer)
            visuals.clear(viewer)
            controllerVisuals.show(viewer, block, side, overview)
        } else {
            controllerVisuals.clear(viewer)
            if (includeDrawers && block.type == Material.BARREL && side.modY == 0 &&
                (block.blockData as Barrel).facing == side && store.find(block)?.drawer != null) {
                visuals.show(viewer, block, side)
            } else visuals.clear(viewer)
        }
    }

    fun recordClick(player: Player) {
        val next = clicks(player) + 1
        if (next > GUIDE_CLICKS) return
        player.persistentDataContainer.set(clicksKey, PersistentDataType.INTEGER, next)
        if (next == GUIDE_CLICKS) visuals.clear(player.uniqueId)
    }

    @EventHandler
    fun quit(event: PlayerQuitEvent) = clear(event.player.uniqueId)

    @EventHandler
    fun changedWorld(event: PlayerChangedWorldEvent) = clear(event.player.uniqueId)

    private fun clear(viewer: UUID) {
        visuals.clear(viewer)
        controllerVisuals.clear(viewer)
    }

    private fun clicks(player: Player): Int =
        player.persistentDataContainer.getOrDefault(clicksKey, PersistentDataType.INTEGER, 0).coerceIn(0, GUIDE_CLICKS)

    private companion object {
        const val GUIDE_CLICKS = 100
    }
}
