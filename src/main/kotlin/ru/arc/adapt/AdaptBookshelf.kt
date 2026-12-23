package ru.arc.adapt

import art.arcane.adapt.Adapt
import art.arcane.adapt.AdaptConfig
import org.bukkit.Material
import org.bukkit.block.BlockFace
import org.bukkit.entity.Player
import org.bukkit.event.EventHandler
import org.bukkit.event.EventPriority
import org.bukkit.event.HandlerList
import org.bukkit.event.Listener
import org.bukkit.event.block.Action
import org.bukkit.event.player.PlayerInteractEvent
import org.bukkit.inventory.EquipmentSlot
import org.bukkit.plugin.Plugin

/** Adapt's SkillRegistry opens its own learning UI at MONITOR unless this click was cancelled. */
internal fun bindAdaptBookshelf(
    owner: Plugin,
    adapt: Adapt,
    open: (Player) -> Unit,
    config: () -> AdaptConfig = AdaptConfig::get,
): AutoCloseable {
    val listener = object : Listener {
        @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
        fun onInteract(event: PlayerInteractEvent) {
            if (event.action != Action.RIGHT_CLICK_BLOCK || !adapt.isEnabled) return
            // VolmLib's protection checks dispatch a synthetic interaction under this event name.
            if (event.eventName == "VolmLibProtectionProbe") return
            val block = event.clickedBlock ?: return
            val cfg = config()
            if (block.type != cfg.adaptActivatorMaterial) return
            if (!cfg.isAdaptActivatorAllowVerticalFaces &&
                (event.blockFace == BlockFace.UP || event.blockFace == BlockFace.DOWN)) return

            val player = event.player
            if (player.isSneaking) return
            val inventory = player.inventory
            if (inventory.itemInMainHand.type.isPlaceable() || inventory.itemInOffHand.type.isPlaceable()) return
            val online = adapt.adaptServer?.getOnlineAdaptPlayer(player.uniqueId) ?: return
            if (!online.isRuntimeReady || online.player !== player) return
            val at = block.location
            if (adapt.protectorRegistry.defaultProtectors.any { !it.canInteract(player, at, null) }) return

            // Both hands can trigger SkillRegistry. Show a single ARC dialog for the gesture.
            event.isCancelled = true
            if (event.hand == EquipmentSlot.HAND) open(player)
        }
    }
    owner.server.pluginManager.registerEvents(listener, owner)
    return AutoCloseable { HandlerList.unregisterAll(listener) }
}

private fun Material.isPlaceable() = this != Material.AIR && isBlock
