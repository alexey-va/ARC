package ru.arc.staffspells

import io.kotest.core.spec.style.FreeSpec
import io.kotest.assertions.withClue
import io.kotest.matchers.shouldBe
import org.bukkit.Material
import org.bukkit.Particle
import org.bukkit.util.BoundingBox
import org.bukkit.util.Vector
import org.joml.Quaternionf
import org.joml.Vector3f
import java.util.UUID
import kotlin.math.abs
import kotlin.math.hypot

private val ossuaryCastId = UUID.fromString("c63cb6d2-8030-4e93-9ac7-71cfdc57a38c")
private val ossuaryRecastId = UUID.fromString("334e032b-92e2-4751-9301-1caf2a631eda")
private val ossuaryShapes = (0 until 11).map { staffOssuaryShape(ossuaryCastId, it) } +
    staffOssuaryShape(ossuaryRecastId)

private fun ossuaryPartsFinite(parts: List<StaffDisplayPart>) = parts.all { part ->
    listOf(part.center.x, part.center.y, part.center.z,
        part.scale.x, part.scale.y, part.scale.z,
        part.rotation.x, part.rotation.y, part.rotation.z, part.rotation.w).all(Float::isFinite) &&
        part.scale.x > 0f && part.scale.y > 0f && part.scale.z > 0f && part.identity != null
}

private fun ossuaryMaxRadius(parts: List<StaffDisplayPart>): Double = parts.maxOfOrNull { part ->
    listOf(-0.5f, 0.5f).maxOf { x ->
        listOf(-0.5f, 0.5f).maxOf { y ->
            listOf(-0.5f, 0.5f).maxOf { z ->
                val corner = part.rotation.transform(Vector3f(x * part.scale.x, y * part.scale.y, z * part.scale.z))
                    .add(part.center)
                hypot(corner.x.toDouble(), corner.z.toDouble())
            }
        }
    }
} ?: 0.0

class StaffOssuaryGeometryTest : FreeSpec({
    "each seeded node has two interleaved high spines and two delayed outside barbs" {
        val shapes = (0 until 11).map { staffOssuaryShape(ossuaryCastId, it) }
        shapes shouldBe (0 until 11).map { staffOssuaryShape(ossuaryCastId, it) }
        shapes.distinct().size shouldBe 11
        shapes.forEachIndexed { index, shape ->
            (shape != staffOssuaryShape(ossuaryRecastId, index)) shouldBe true
            val (first, second, left, right) = shape.ribs
            (first.x * second.x < 0 && left.x * right.x < 0) shouldBe true
            shape.ribs.all { it.x * it.dx > 0 && it.dz > 0 } shouldBe true
            shape.ribs.zipWithNext().all { (a, b) -> a.delay < b.delay } shouldBe true
            (first.z < second.z && left.z < right.z) shouldBe true
            (minOf(first.height, second.height) > maxOf(left.height, right.height)) shouldBe true
            val firstRise = staffOssuaryRibParts(2, 22, 3.4, false, shape = shape)
            (firstRise.first().scale.x > firstRise.last().scale.x) shouldBe true
        }
    }

    "the full primary wave leaves room for a shield and withdraws without shedding handles" {
        for (charge in listOf(0.0, 1.0)) for (shape in ossuaryShapes) {
            val radius = 3.4 + charge * .35
            fun sample(age: Int) = staffOssuaryRibParts(age, 22, radius, false, charge, shape)
            val peak = sample(6)
            val ids = peak.map { it.identity }
            ids.distinct().size shouldBe 12
            val shield = StaffSpellDisplayEffects.MAX_PARTS
            (12 * peak.size + shield <= StaffSpellDisplayEffects.MAX_PARTS_PER_CASTER) shouldBe true
            (12 * peak.size + shield <= StaffSpellDisplayEffects.MAX_PARTS_PER_VIEWER) shouldBe true
            for (age in 0..20 step 2) {
                val parts = sample(age)
                parts.map { it.identity } shouldBe ids
                ossuaryPartsFinite(parts) shouldBe true
                (ossuaryMaxRadius(parts) <= radius + .04) shouldBe true
            }
            (ossuaryMaxRadius(peak) > radius * .72) shouldBe true
            peak.count { it.material == Material.CALCITE } shouldBe 6
            sample(8) shouldBe peak
            val retreat = (12..20 step 2).map { sample(it).maxOf { part -> part.center.y } }
            retreat.zipWithNext().all { (a, b) -> a > b } shouldBe true
            sample(20).all { it.scale.x <= .001f } shouldBe true
            sample(22) shouldBe emptyList()
        }
    }

    "three advancing points meet at the selected point before the fan breaks through behind it" {
        for (charge in listOf(0.0, 1.0)) for (shape in ossuaryShapes) {
            val radius = 5.5 + charge * .5
            fun sample(age: Int, approach: Double = 10.0, dy: Double = 0.0) =
                staffOssuaryRibParts(age, 36, radius, true, charge, shape, approach, dy)
            val ids = sample(0).map { it.identity }
            (ids.distinct().size == ids.size && ids.size <= StaffSpellDisplayEffects.MAX_PARTS) shouldBe true
            // With a target ten blocks away, the thick trailing shaft must already be clear
            // of the caster's face halfway through the lunge, even before viewer clipping.
            sample(6).filter { it.identity!!.startsWith("bone:thrust:") }.all {
                10f + it.center.z - it.scale.length() * .5f > 2f
            } shouldBe true
            for (age in 0..34 step 2) {
                val parts = sample(age)
                parts.map { it.identity } shouldBe ids
                ossuaryPartsFinite(parts) shouldBe true
                val fan = parts.filter { it.identity!!.startsWith("bone:fan:") }
                (ossuaryMaxRadius(fan) <= radius + .04) shouldBe true
                if (age <= 8) fan.all { it.scale.x <= .001f } shouldBe true
            }
            for (side in -1..1) {
                fun tip(age: Int, distance: Double): Vector3f {
                    val p = sample(age, distance).last { it.identity!!.startsWith("bone:thrust:$side:") }
                    return p.rotation.transform(Vector3f(0f, 0f, p.scale.z / 2f)).add(p.center)
                }
                for (distance in listOf(2.0, 10.0, 56.0)) {
                    val trajectory = (0..10 step 2).map { tip(it, distance) }
                    trajectory.zipWithNext().all { (a, b) -> a.z < b.z } shouldBe true
                    (trajectory.last().distance(Vector3f(0f, 1.025f, 0f)) < .05f) shouldBe true
                }
                if (side != 0) (tip(4, 10.0).x * side > 2f) shouldBe true
            }
            val contact = sample(OSSUARY_SECONDARY_STRIKE_TICK - StaffSpellDisplayEffects.FRAME_TICKS)
            val tusks = contact.filter { it.identity!!.startsWith("bone:tusk:") }
            tusks.size shouldBe 4
            tusks.count { it.center.z < 0f } shouldBe 2
            tusks.count { it.center.x < 0f } shouldBe 2
            (ossuaryMaxRadius(tusks) in radius * .95..radius + .04) shouldBe true
            contact.any { it.identity!!.startsWith("bone:fan:") && it.center.y > 1f } shouldBe true
            val fan = sample(16).filter { it.identity!!.startsWith("bone:fan:") }
            (ossuaryMaxRadius(fan) > radius * .72) shouldBe true
            fan.all { it.center.z > 0f } shouldBe true
            (fan.maxOf { it.center.y } > 3f) shouldBe true
            sample(34).all { it.scale.x <= .001f } shouldBe true
            sample(36) shouldBe emptyList()
            ossuaryPartsFinite(sample(6, .05, 2.0)) shouldBe true
            ossuaryPartsFinite(sample(6, Double.NaN, Double.POSITIVE_INFINITY)) shouldBe true
        }
    }

    "the nearest primary cluster leaves the standing and crouching aim window open through its rise" {
        // Full-length runtime path: launch 2.5 blocks ahead, then eleven evenly spaced nodes to 24.
        val firstNodeZ = (2.5 + (24.0 - 2.5) / 11).toFloat()
        for ((variant, shape) in ossuaryShapes.withIndex())
            for (charge in listOf(0.0, 0.5, 1.0)) for (age in 0..20 step 2) {
            val from = staffOssuaryRibParts(age, 22, 3.4 + charge * .35, false, charge, shape)
            val to = staffOssuaryRibParts(age + 2, 22, 3.4 + charge * .35, false, charge, shape)
                .ifEmpty { from }
            for (blend in listOf(0f, .25f, .5f, .75f)) from.zip(to).forEach { (part, next) ->
                val center = Vector3f(part.center).lerp(next.center, blend).add(0f, 0f, firstNodeZ)
                val scale = Vector3f(part.scale).lerp(next.scale, blend)
                val inverse = Quaternionf(part.rotation).slerp(next.rotation, blend).invert()
                val bounds = BoundingBox(-scale.x / 2.0, -scale.y / 2.0, -scale.z / 2.0,
                    scale.x / 2.0, scale.y / 2.0, scale.z / 2.0)
                for (eyeHeight in listOf(1.27f, 1.62f)) {
                    val origin = inverse.transform(Vector3f(0f, eyeHeight, 0f).sub(center))
                    for (x in listOf(-.04f, 0f, .04f)) for (y in listOf(-.04f, 0f, .04f)) {
                        val ray = inverse.transform(Vector3f(x, y, 1f).normalize())
                        withClue("variant=$variant q=$charge age=$age blend=$blend eye=$eyeHeight ray=($x,$y) part=${part.identity}") {
                            bounds.rayTrace(Vector(origin.x.toDouble(), origin.y.toDouble(), origin.z.toDouble()),
                                Vector(ray.x.toDouble(), ray.y.toDouble(), ray.z.toDouble()), 32.0) shouldBe null
                        }
                    }
                }
            }
        }
    }

    "native particle accents stay in the footprint and do not precede the directed strike" {
        val primary = staffArsenalParticles(StaffSpell.OSSUARY, 6, 22, 2.75, false, 0.0)
        primary.size shouldBe 6
        (primary.maxOf { hypot(it.offset.x, it.offset.z) } in 2.75 * .95..2.75) shouldBe true
        primary.count { it.particle == Particle.SOUL } shouldBe 2
        for (age in 0 until OSSUARY_SECONDARY_STRIKE_TICK)
            staffArsenalParticles(StaffSpell.OSSUARY, age, 36, 5.5, true, 0.0) shouldBe emptyList()
        for (age in listOf(12, 14)) for (q in listOf(0.0, 1.0)) {
            val radius = 5.5 + .5 * q
            val secondary = staffArsenalParticles(StaffSpell.OSSUARY, age, 36, radius, true, q)
            secondary.size shouldBe 11
            secondary.count { it.particle == Particle.SOUL } shouldBe 4
            val rim = secondary.filter { it.particle == Particle.DUST_COLOR_TRANSITION }
            rim.size shouldBe 7
            rim.all { abs(it.offset.distance(Vector(0.0, 1.2, 0.0)) - radius) < .00001 } shouldBe true
            (rim.minOf { it.offset.z } < -.9 * radius && rim.maxOf { it.offset.z } > .9 * radius) shouldBe true
        }
    }
})
