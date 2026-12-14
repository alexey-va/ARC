package ru.arc.staffspells

import io.kotest.core.spec.style.FreeSpec
import io.kotest.matchers.shouldBe
import org.bukkit.Material
import org.bukkit.Particle
import org.joml.Vector3f
import kotlin.math.sqrt

class StaffRequiemGeometryTest : FreeSpec({
    "primary bell repeats three bounded radius-five fronts over its extended lifetime" {
        staffArsenalLifetime(StaffSpell.REQUIEM, false) shouldBe STAFF_REQUIEM_PRIMARY_DURATION_TICKS
        STAFF_REQUIEM_PRIMARY_CLANG_TICKS shouldBe listOf(16, 40, 64)
        staffRequiemPulse(15, secondary = false) shouldBe null
        staffRequiemPulse(16, secondary = false)?.progress shouldBe 0.0
        staffRequiemPulse(30, secondary = false)?.progress shouldBe 1.0
        staffRequiemPulse(32, secondary = false) shouldBe null

        val opening = staffRequiemBellParts(0, 36, secondary = false)
        val assembled = staffRequiemBellParts(8, 36, secondary = false)
        (opening.minOf { it.center.y } > assembled.minOf { it.center.y } + 1.0f) shouldBe true
        val parts = staffRequiemBellParts(10, 36, secondary = false)
        (parts.size in 1..48) shouldBe true
        parts.mapNotNull { it.identity }.distinct().size shouldBe parts.size
        parts.any { it.material == Material.COPPER_BLOCK } shouldBe true
        parts.any { it.material == Material.OXIDIZED_COPPER } shouldBe true
        parts.any { it.material == Material.GOLD_BLOCK } shouldBe true
        parts.any { it.material == Material.DEEPSLATE } shouldBe true
        parts.all { it.center.y in 2.45f..7.1f } shouldBe true
        (parts.maxOf { it.center.x + it.scale.x / 2 } -
            parts.minOf { it.center.x - it.scale.x / 2 } > 2.0f) shouldBe true
        (staffRequiemBellParts(34, 36, false).first().scale.x <
            staffRequiemBellParts(30, 36, false).first().scale.x) shouldBe true

        val front = staffRequiemParticles(30, 36, secondary = false, radius = STAFF_REQUIEM_PRIMARY_RADIUS)
        val maxRadius = front.maxOf { sqrt(it.offset.x * it.offset.x + it.offset.z * it.offset.z) }
        (maxRadius in 4.7..5.001) shouldBe true
        staffRequiemParticles(36, 36, secondary = false, radius = 5.0).isEmpty() shouldBe true
    }

    "the secondary cast opens with the two pipe banks and no miniature bell" {
        for (age in 0 until 10) {
            val cue = staffPreparationParts(StaffSpell.REQUIEM, true, age)
            cue.none { it.material == Material.BELL } shouldBe true
            cue.count { it.material == Material.IRON_BLOCK && it.center.x < 0 } shouldBe 3
            cue.count { it.material == Material.IRON_BLOCK && it.center.x > 0 } shouldBe 3
        }
    }

    "organ schedules five bounded radius-seven fronts and emits notes on the beats" {
        staffArsenalLifetime(StaffSpell.REQUIEM, true) shouldBe STAFF_REQUIEM_SECONDARY_DURATION_TICKS
        STAFF_REQUIEM_SECONDARY_CLANG_TICKS shouldBe listOf(16, 40, 64, 88, 112)
        listOf(16, 40, 64, 88, 112).forEachIndexed { index, tick ->
            staffRequiemPulse(tick, secondary = true)?.index shouldBe index
            staffRequiemPulse(tick + STAFF_REQUIEM_SECONDARY_FRONT_TICKS, secondary = true)?.progress shouldBe 1.0
            staffRequiemPulse(tick + STAFF_REQUIEM_SECONDARY_FRONT_TICKS + 2, secondary = true) shouldBe null
        }
        STAFF_REQUIEM_COLLISION_RAY_COUNT shouldBe 24

        val idle = staffRequiemParticles(8, 134, secondary = true, radius = 7.0)
        val front = staffRequiemParticles(30, 134, secondary = true, radius = STAFF_REQUIEM_SECONDARY_RADIUS)
        idle.size shouldBe 32
        front.size shouldBe 48
        for (start in STAFF_REQUIEM_SECONDARY_CLANG_TICKS) {
            val notes = staffRequiemParticles(start, 134, secondary = true, radius = 7.0)
            notes.count { it.particle == Particle.NOTE } shouldBe 2
            notes.all { it.offset.y > 2.0 } shouldBe true
        }
        val maxRadius = front.maxOf { sqrt(it.offset.x * it.offset.x + it.offset.z * it.offset.z) }
        (maxRadius in 6.5..7.001) shouldBe true
        val allowed = setOf(Particle.SOUL, Particle.SOUL_FIRE_FLAME, Particle.DUST_COLOR_TRANSITION)
        (idle + front).all { it.particle in allowed } shouldBe true
        val clipped = staffRequiemParticles(30, 134, secondary = true, radius = 7.0,
            rayLimits = List(STAFF_REQUIEM_COLLISION_RAY_COUNT) { if (it == 0) 2.0 else 7.0 })
        clipped.take(2).all { sqrt(it.offset.x * it.offset.x + it.offset.z * it.offset.z) <= 2.001 } shouldBe true
        staffRequiemBellParts(134, 134, secondary = true).isEmpty() shouldBe true
    }

    "pendulum reaches alternating inner lips on all three client contact frames" {
        for ((beat, clang) in STAFF_REQUIEM_PRIMARY_CLANG_TICKS.withIndex()) {
            val side = if (beat % 2 == 0) -1 else 1
            for (age in listOf(clang - 2, clang)) {
                val parts = staffRequiemBellParts(age, 86, false)
                val head = parts.single { it.identity == "bell:clapper:bell" }
                val lip = parts.single { it.identity == "bell:gold-rim:${if (side < 0) 6 else 2}" }
                val corner = head.rotation.transform(Vector3f(side * head.scale.x / 2, head.scale.y / 2, 0f)).add(head.center)
                val edge = lip.rotation.transform(Vector3f(0f, -lip.scale.y / 2, -lip.scale.z / 2)).add(lip.center)
                (corner.distance(edge) < .001f) shouldBe true
            }
        }
    }

    "keyboard keys coincide with the advancing sweep and vanish behind a blocked ray" {
        fun keys(tick: Int, limits: List<Double> = emptyList()) =
            staffRequiemBellParts(tick, 134, true, radius = 7.0, rayLimits = limits)
                .filter { it.identity!!.startsWith("organ:key:") && it.visible }
        keys(14).isEmpty() shouldBe true
        for (start in STAFF_REQUIEM_SECONDARY_CLANG_TICKS) {
            val early = keys(start + 2).single { it.identity == "organ:key:0:false" }
            val late = keys(start + 12).single { it.identity == early.identity }
            (early.center.x < late.center.x && late.center.x + late.scale.z * .5f <= 7.001f) shouldBe true
            keys(start + 6).size shouldBe 24
            val clipped = keys(start + 6, List(24) { if (it == 0) 1.0 else 7.0 })
            clipped.none { it.identity == early.identity } shouldBe true
            clipped.any { it.identity == "organ:key:7:false" } shouldBe true
        }
    }

    "hourglass shatters from its actual orientation and fill at either end of the Q window" {
        for (age in listOf(18, 30, 46)) {
            val held = staffRequiemHourglassParts(age, 1.17).filter { it.identity!!.contains(":glass:") }
            val hit = staffRequiemImpactParts(0, 4.1, age, 1.17)
            hit.take(held.size) shouldBe held
            hit.count { it.identity!!.contains(":crack:") } shouldBe 8
            val broken = staffRequiemImpactParts(7, 4.1, age, 1.17)
            (broken.first().center.distance(held.first().center) > .5f) shouldBe true
        }
        staffRequiemImpactParts(14).isEmpty() shouldBe true
    }

    "all three instruments keep finite transforms and stable identities across the complete animation" {
        fun verify(length: Int, frame: (Int) -> List<StaffDisplayPart>) {
            val keys = frame(0).mapNotNull { it.identity }
            (keys.size in 1..48 && keys.distinct().size == keys.size) shouldBe true
            repeat(length) { tick ->
                val parts = frame(tick)
                parts.map { it.identity } shouldBe keys
                parts.all { it.center.isFinite && it.scale.isFinite && it.rotation.isFinite &&
                    minOf(it.scale.x, it.scale.y, it.scale.z) > 0f } shouldBe true
            }
        }
        verify(86) { staffRequiemBellParts(it, 86, false, 1.0) }
        verify(134) { staffRequiemBellParts(it, 134, true, 1.0) }
        verify(74) { staffRequiemHourglassParts(it) }
        verify(14) { staffRequiemImpactParts(it) }
    }
})
