package ru.arc.weaving

import org.bukkit.Color
import org.bukkit.GameMode
import org.bukkit.Location
import org.bukkit.Particle
import org.bukkit.entity.Player

/** Private sparks close in on the working part, then leave a beat of quiet. */
internal class WorkshopGlint(private val workbench: Boolean = false) {
    private var last: Int? = null
    private var mirrored = false

    // A new step resets the pattern, never the cooldown: rapid retargets cannot stack bursts.
    fun clear() { mirrored = false }

    fun guide(player: Player, at: Location) {
        val now = player.ticksLived
        if (last?.let { now - it in 0 until INTERVAL_TICKS } == true) return
        if (!player.isOnline || player.isDead || player.gameMode == GameMode.SPECTATOR || player.world != at.world) return
        val eye = player.eyeLocation
        val toward = eye.toVector().subtract(at.toVector())
        if (toward.lengthSquared() !in .25..64.0) return
        // Stop just short of the contact, leaving the crosshair and the centre of the model clear.
        val end = at.clone().add(toward.normalize().multiply(.10)).add(.0, .085, .0)
        // Camera right stays horizontal even when the player looks straight down at the table.
        val side = eye.clone().apply { pitch = 0f; yaw += 90f }.direction.multiply(if (mirrored) -.20 else .20)
        val low = end.clone().add(side).add(.0, .13, .0)
        val high = end.clone().subtract(side).add(.0, .27, .0)
        player.spawnParticle(Particle.TRAIL, low, 1, .0, .0, .0, .0, Particle.Trail(end, GOLD, 7))
        player.spawnParticle(Particle.TRAIL, high, 1, .0, .0, .0, .0, Particle.Trail(end, HONEY, 9))
        if (workbench) {
            // Keep the third spark off the crosshair, even looking straight down at the pedal.
            val up = eye.clone().apply { pitch -= 90f }.direction
            val crown = end.clone().add(up.multiply(.32))
            player.spawnParticle(Particle.TRAIL, crown, 1, .0, .0, .0, .0, Particle.Trail(end, PALE_GOLD, 8))
        }
        last = now
        mirrored = !mirrored
    }

    companion object {
        const val INTERVAL_TICKS = 10
        private val GOLD = Color.fromRGB(0xFFE59B)
        private val PALE_GOLD = Color.fromRGB(0xFFF2C2)
        private val HONEY = Color.fromRGB(0xFFBF65)
    }
}
