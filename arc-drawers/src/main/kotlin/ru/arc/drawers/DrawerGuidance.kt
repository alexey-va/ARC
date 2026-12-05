package ru.arc.drawers

import org.bukkit.FluidCollisionMode
import org.bukkit.GameMode
import org.bukkit.Material
import org.bukkit.NamespacedKey
import org.bukkit.attribute.Attribute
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

internal class DrawerGuidance(
    plugin: Plugin,
    private val store: DrawerStore,
    private val visuals: DrawerFocusVisuals,
) : Listener {
    data class Target(val block: Block, val front: BlockFace, val drawer: Drawer, val slot: Int)

    private val clicksKey = NamespacedKey(plugin, "guide_clicks")

    fun target(player: Player, nearbyOnly: Boolean = false): Target? {
        if (player.isDead || player.gameMode == GameMode.SPECTATOR) return null
        val reach = player.getAttribute(Attribute.BLOCK_INTERACTION_RANGE)?.value ?: return null
        val eye = player.eyeLocation
        if (reach <= 0.0 || (nearbyOnly && !store.hasDrawersNear(eye, reach))) return null
        val hit = eye.world.rayTraceBlocks(eye, eye.direction, reach, FluidCollisionMode.NEVER) ?: return null
        val block = hit.hitBlock ?: return null
        if (block.type != Material.BARREL) return null
        val front = (block.blockData as Barrel).facing
        if (front != hit.hitBlockFace || front.modY != 0) return null
        val drawer = store.find(block)?.drawer ?: return null
        return Target(block, front, drawer, slotAt(block, front, hit.hitPosition, drawer.layout))
    }

    fun refresh(player: Player) {
        val target = target(player, nearbyOnly = true) ?: return visuals.clear(player.uniqueId)
        visuals.show(player.uniqueId, target.block, target.front, target.drawer.layout, target.slot, clicks(player) < GUIDE_CLICKS)
    }

    fun recordClick(player: Player) {
        val next = clicks(player) + 1
        if (next > GUIDE_CLICKS) return
        player.persistentDataContainer.set(clicksKey, PersistentDataType.INTEGER, next)
        if (next == GUIDE_CLICKS) refresh(player)
    }

    @EventHandler
    fun quit(event: PlayerQuitEvent) = visuals.clear(event.player.uniqueId)

    @EventHandler
    fun changedWorld(event: PlayerChangedWorldEvent) = visuals.clear(event.player.uniqueId)

    private fun clicks(player: Player): Int =
        player.persistentDataContainer.getOrDefault(clicksKey, PersistentDataType.INTEGER, 0).coerceIn(0, GUIDE_CLICKS)

    private companion object {
        const val GUIDE_CLICKS = 100
    }
}
