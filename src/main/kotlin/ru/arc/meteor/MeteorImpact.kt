package ru.arc.meteor

import org.bukkit.Material
import org.bukkit.util.Transformation
import org.joml.Quaternionf
import org.joml.Vector3f
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

/** Visual offsets only. A single shock front precedes six tumbling chips from the same impact. */
internal object MeteorImpact {
    const val RANGE = 48.0
    const val FRONT_TICKS = 12
    const val SECTORS = 8
    const val SHARDS = 6

    class Piece(val block: Material, val lifetime: Int, val pose: (Int) -> Transformation)

    fun front(type: MeteorType): List<Piece> {
        val material = when (type) {
            MeteorType.EMBER -> Material.SHROOMLIGHT
            MeteorType.FROST -> Material.SEA_LANTERN
            MeteorType.VOID -> Material.AMETHYST_BLOCK
        }
        return List(SECTORS) { i ->
            val theta = (i + .31) * 2 * PI / SECTORS
            Piece(material, FRONT_TICKS) { tick ->
                val t = tick.toFloat() / FRONT_TICKS
                val radius = 1.02f + 3.13f * t * (2f - t)
                // Narrow gaps widen as the low crest breaks up. Never raise an opaque wall around the fight.
                val strength = 1f - t * t
                val width = radius * (.39f + .38f * strength)
                val size = Vector3f(.04f + .33f * strength, .025f + .22f * strength, width)
                val center = radial(theta, radius, .055f + .105f * strength)
                val rotation = Quaternionf().rotateY(-theta.toFloat()).rotateZ(-.32f)
                MeteorSceneGeometry.cuboid(center, rotation, size)
            }
        }
    }

    fun shards(type: MeteorType): List<Piece> = List(SHARDS) { i ->
        val even = i % 2 == 0
        val material = when (type) {
            MeteorType.EMBER -> if (even) Material.MAGMA_BLOCK else Material.GILDED_BLACKSTONE
            MeteorType.FROST -> if (even) Material.BLUE_ICE else Material.PACKED_ICE
            MeteorType.VOID -> if (even) Material.CRYING_OBSIDIAN else Material.AMETHYST_BLOCK
        }
        val theta = (i + if (even) .12 else .28) * 2 * PI / SHARDS
        val lifetime = 16 + (i * 3 % 4) * 2
        val distance = 2.25f + (i * 5 % 6) * .28f
        val size = when (type) {
            MeteorType.EMBER -> Vector3f(.37f, .34f, .41f)
            MeteorType.FROST -> Vector3f(.24f, .64f, .22f)
            MeteorType.VOID -> Vector3f(.46f, .35f, .26f)
        }.mul(if (even) 1f else .83f)
        Piece(material, lifetime) { tick ->
            val t = tick.toFloat() / lifetime
            // Constant horizontal speed and gravity. The last pose cuts the plane as the chip vanishes.
            val height = .54f * (1f - t) + .022f * tick * (lifetime - tick)
            val center = radial(theta, .50f + distance * t, height)
            val rotation = Quaternionf().rotateY(theta.toFloat() + 3.4f * t)
                .rotateZ(if (even) 5.7f * t else -4.4f * t).rotateX(.43f + t)
            MeteorSceneGeometry.cuboid(center, rotation, Vector3f(size).mul(1f - .28f * t * t))
        }
    }

    private fun radial(angle: Double, radius: Float, y: Float) =
        Vector3f(cos(angle).toFloat() * radius, y, sin(angle).toFloat() * radius)
}
