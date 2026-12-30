package ru.arc.hooks

import com.olziedev.playerwarps.api.PlayerWarpsAPI
import com.olziedev.playerwarps.api.events.warp.PlayerWarpTeleportCostCalcEvent
import org.bukkit.entity.Player
import org.bukkit.event.EventHandler
import org.bukkit.event.EventPriority
import org.bukkit.event.Listener

class PlayerWarpsHook : Listener {
    fun warpExists(name: String, player: Player): Boolean =
        PlayerWarpsAPI.getInstance().getPlayerWarp(name, player) != null

    // PlayerWarps applies a stored owner price before firing this event, including for direct commands.
    // Leave console-owned destinations and all non-teleport charges to the provider.
    @EventHandler(priority = EventPriority.HIGHEST)
    fun freePlayerWarp(event: PlayerWarpTeleportCostCalcEvent) {
        val owner = event.playerWarp.uuid ?: return
        if (owner != event.playerWarpsAPI.consoleUUID) event.cost = 0.0
    }
}
