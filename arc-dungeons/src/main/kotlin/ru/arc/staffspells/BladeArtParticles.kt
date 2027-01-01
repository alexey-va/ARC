package ru.arc.staffspells

import org.bukkit.Particle
import org.bukkit.util.Vector
import ru.arc.eliteloot.BladeStyle
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

/** Wind-up and travel only. Offsets use the original cast yaw, including after a dash or a turn. */
internal fun bladeArtTrail(plan: BladeArtPlan, age: Int): List<StaffParticleSample> {
    if (plan.move == BladeMove.COUNTER || age !in 0 until plan.move.duration || plan.contacts.isEmpty()) return emptyList()
    val forward = plan.frame.forward
    val end = plan.finish.z
    val hit = plan.contacts.first().tick
    val tint = staffFade(plan.style.color, 0xFFFFFF, .92f)
    return buildList {
        fun mark(x: Double, z: Double, y: Double = .095, type: Particle = Particle.DUST_COLOR_TRANSITION) {
            val offset = Vector(x * forward.z + z * forward.x, y, z * forward.z - x * forward.x)
            add(StaffParticleSample(type, offset, data = if (type == Particle.DUST_COLOR_TRANSITION) tint else null))
        }
        when (plan.style) {
            BladeStyle.RIFT -> {
                if (age != 0 && age != hit - 4) return@buildList
                // The two lips run from the cast feet to the checked stop, even on a shortened dash.
                for (s in -1..1 step 2) for (i in 0..12) {
                    val z = RIFT_START + (end - RIFT_START) * (i / 12.0)
                    mark(s * RIFT_HALF_WIDTH.toDouble(), z, .13 + .09 * (i % 3),
                        if (i % 4 == 0) Particle.ELECTRIC_SPARK else Particle.DUST_COLOR_TRANSITION)
                }
            }
            BladeStyle.PHOENIX -> {
                if (age == 0 || age == 6) {
                    // Burn the two sides of the fan before the dive, leaving the center open.
                    for (s in -1..1 step 2) for (i in 0..12) {
                        val r = phoenixFront(18) * (i / 12f)
                        mark(s * phoenixHalfWidth(r).toDouble(), (end + r).toDouble(), .12,
                            if (i % 3 == 0) Particle.SMALL_FLAME else Particle.DUST_COLOR_TRANSITION)
                    }
                } else if (age in 12..18) {
                    val r = phoenixFront(age)
                    for (i in -10..10) {
                        val wave = sin(i * 2.4 + age)
                        mark(phoenixHalfWidth(r) * (i / 10.0), (end + r).toDouble(),
                            .19 + .48 * wave * wave, Particle.SMALL_FLAME)
                    }
                }
            }
            BladeStyle.LOTUS, BladeStyle.DRAGON -> {
                if (age >= hit || age % 6 != 0) return@buildList
                val lotus = plan.style == BladeStyle.LOTUS
                val radius = if (lotus) LOTUS_RADIUS else DRAGON_RADIUS
                // Eight frosted cusps stay fixed. Jade sparks chase the moving coil in the opposite direction.
                repeat(40) { i ->
                    val angle = i * (PI / 20) - if (lotus) 0.0 else age * .28
                    val y = if (lotus) (if (i % 5 == 0) .27 else .09) else .24 + .15 * sin(3 * angle - age * .44)
                    val spark = if (lotus) i % 5 == 0 else i % 10 == 0
                    mark(radius * sin(angle), radius * cos(angle), y,
                        if (spark) Particle.ELECTRIC_SPARK else Particle.DUST_COLOR_TRANSITION)
                }
            }
            BladeStyle.WOLF -> {
                // This is a chain, never a 7.5-block area hit. Reveal only the next planned leg.
                val i = plan.contacts.indexOfFirst { it.tick > age }
                if (i < 0 || plan.contacts[i].tick - age !in 2..4) return@buildList
                val from = plan.contacts.getOrNull(i - 1)?.landing ?: plan.frame.origin
                val start = plan.frame.local(from)
                val target = plan.contacts[i].point
                for (j in 0..12) {
                    val u = j / 12.0
                    val y = .18 + .19 * sin(PI * u) + .08 * (j % 2)
                    mark(start.x + (target.x - start.x) * u, start.z + (target.z - start.z) * u, y,
                        if (j % 3 == 0) Particle.ELECTRIC_SPARK else Particle.DUST_COLOR_TRANSITION)
                }
            }
        }
    }
}

/** Short directional fragments around the actual hit, never around a rejected or vanished target. */
internal fun bladeContactSparks(style: BladeStyle, move: BladeMove): List<StaffParticleSample> {
    val rays = if (move == BladeMove.AWAKENED) 10 else 7
    val shard = when (style) {
        BladeStyle.PHOENIX -> Particle.SMALL_FLAME
        BladeStyle.LOTUS -> Particle.SNOWFLAKE
        BladeStyle.WOLF -> Particle.ELECTRIC_SPARK
        else -> Particle.CRIT
    }
    val dust = staffFade(0xFFFFFF, style.color, 1.15f)
    return buildList(rays * 2) {
        repeat(rays) { i ->
            val angle = 2 * PI * i / rays
            val x = cos(angle)
            val z = sin(angle)
            val at = Vector(.38 * x, .63 + .16 * (i % 3), .38 * z)
            add(StaffParticleSample(Particle.DUST_COLOR_TRANSITION, at, data = dust))
            val speed = if (shard == Particle.SMALL_FLAME || shard == Particle.SNOWFLAKE) .067 else .52
            add(StaffParticleSample(shard, at, count = 0, spread = Vector(x, .38 + .29 * (i % 3), z), speed = speed))
        }
    }
}
