package ru.arc.backpacks

import org.bukkit.GameMode
import org.bukkit.entity.Player
import org.bukkit.event.block.Action
import org.bukkit.event.player.PlayerInteractEvent
import org.bukkit.inventory.EquipmentSlot
import java.util.UUID

/** Paper reports only actual Shift transitions. Releasing the second press before swinging is fine. */
internal class WornBackpackGesture {
    private data class Press(val tick: Int, val doubled: Boolean)
    private val presses = mutableMapOf<UUID, Press>()

    fun press(player: Player) {
        val tick = player.ticksLived
        val previous = presses[player.uniqueId]
        presses[player.uniqueId] = Press(tick, previous != null && tick - previous.tick in 0..DOUBLE_TAP_TICKS)
    }

    fun reset(player: Player) {
        presses.remove(player.uniqueId)
    }

    fun consume(event: PlayerInteractEvent): Boolean {
        if (event.hand != EquipmentSlot.HAND) return false
        val player = event.player
        val press = presses.remove(player.uniqueId) ?: return false
        return event.action == Action.LEFT_CLICK_AIR && press.doubled &&
            player.ticksLived - press.tick in 0..SWING_TICKS &&
            player.gameMode != GameMode.SPECTATOR && !player.isInsideVehicle &&
            !player.hasMetadata("arcbuilder-display-editor")
    }

    private companion object {
        const val DOUBLE_TAP_TICKS = 10
        const val SWING_TICKS = 12
    }
}
