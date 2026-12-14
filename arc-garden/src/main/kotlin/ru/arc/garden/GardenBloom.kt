package ru.arc.garden

import org.bukkit.Color
import org.bukkit.Location
import org.bukkit.entity.Player
import org.bukkit.util.Vector
import org.bukkit.Particle
import org.bukkit.Sound
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.pow
import kotlin.math.sin

/** Tiny public effect, confined to an interaction. No world/chunk polling or permanent displays. */
internal object GardenBloom {
    fun show(player: Player, at: Location, species: GardenSpecies, variety: GardenVariety?, harvest: Boolean = false) {
        val center = at.block.location.add(.5, species.height, .5)
        val world = center.world ?: return
        val primary = Particle.DustOptions(Color.fromRGB((variety?.pigment ?: species).rgb), .82f)
        val secondary = variety?.accent?.let { Particle.DustOptions(Color.fromRGB(it.rgb), .9f) }
        val points = if (species == GardenSpecies.STRAWBERRY) 10 else 16
        // Keep the motif above the canopy and facing the gardener, even on a tall cherry tree.
        val front = player.eyeLocation.toVector().subtract(center.toVector())
        if (front.lengthSquared() < .0001) front.setZ(1.0)
        front.normalize()
        val right = Vector(front.z, 0.0, -front.x)
        if (right.lengthSquared() < .0001) right.setX(1.0)
        right.normalize()
        val up = front.clone().crossProduct(right).normalize()
        repeat(points) { i ->
            val t = 2 * PI * i / points
            val radius = if (species == GardenSpecies.STRAWBERRY && i % 2 == 0) .17 else .36
            val dx = if (species == GardenSpecies.CHERRY) .39 * sin(t).pow(3) else radius * sin(t)
            val dy = if (species == GardenSpecies.CHERRY) {
                .024 * (13*cos(t) - 5*cos(2*t) - 2*cos(3*t) - cos(4*t))
            } else radius * cos(t)
            val point = center.clone().add(right.clone().multiply(dx)).add(up.clone().multiply(dy))
            world.spawnParticle(Particle.DUST, point,
                1, 0.0, 0.0, 0.0, 0.0, if (secondary != null && i % 2 == 1) secondary else primary)
        }
        world.playSound(center, if (harvest) Sound.BLOCK_SWEET_BERRY_BUSH_PICK_BERRIES else Sound.BLOCK_AMETHYST_BLOCK_CHIME, .5f, 1.3f)
    }
}
