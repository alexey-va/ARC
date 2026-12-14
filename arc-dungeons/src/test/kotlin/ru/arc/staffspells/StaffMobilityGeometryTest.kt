package ru.arc.staffspells

import io.kotest.core.spec.style.FreeSpec
import io.kotest.matchers.shouldBe
import org.bukkit.util.Vector
import org.joml.Quaternionf
import org.joml.Vector3f
import kotlin.math.PI

class StaffMobilityGeometryTest : FreeSpec({
    "departure details stay planted, full height portals frame the departure and all expire" {
        StaffSpell.available.forEach { spell ->
            val frames = listOf(0, 2, 4, 6).map { age ->
                staffMobilityAfterimageParts(spell, age, Vector(0.0, 0.0, 1.0))
            }
            frames.map { parts -> parts.map { it.identity } }.distinct().size shouldBe 1
            val height = when (spell) {
                StaffSpell.MARK, StaffSpell.LUNAR, StaffSpell.REQUIEM, StaffSpell.NECROMANCER -> 0f..2.5f
                StaffSpell.ICICLE -> -.5f..0.5f // The four shards fall away from the first step.
                else -> 0f..0.5f
            }
            frames.forEach { parts ->
                (parts.size in 1..32) shouldBe true
                parts.all { it.center.y in height && it.scale.x > 0f && it.scale.y > 0f && it.scale.z > 0f } shouldBe true
            }
            staffMobilityAfterimageParts(spell, STAFF_MOBILITY_AFTERIMAGE_TICKS, Vector(0.0, 0.0, 1.0)) shouldBe emptyList()
        }
    }

    "a shortened lightning blink starts at the release foot and ends at the actual higher landing" {
        val direction = Vector(0, 0, 1)
        val path = StaffMobilityPath(direction, Vector(3, 64, 5))
        path.sample(0, Vector(3, 65, 9), 12)
        val parts = staffMobilityDisplayParts(StaffSpell.CHAIN, 4, 12, direction, path)
        fun end(id: String, sign: Float): Vector3f {
            val part = parts.single { it.identity == "mobility:chain:spark-1-$id" }
            return part.rotation.transform(Vector3f(0f, sign * .5f * part.scale.y, 0f)).add(part.center)
        }
        (end("1", -1f).distance(Vector3f(0f, -.91f, -3.86f)) < .001f) shouldBe true
        (end("11", 1f).distance(Vector3f(0f, .09f, -.16f)) < .001f) shouldBe true
    }

    "gravity stones hold a world position at the sampled apex while the player descends" {
        val direction = Vector(0, 0, 1)
        val path = StaffMobilityPath(direction)
        fun stone(t: Int, y: Int, z: Int): Vector3f {
            path.sample(t, Vector(0, y, z), 24)
            val body = staffMobilityDisplayParts(StaffSpell.GRAVITY, t, 24, direction, path)
            return Vector3f(body.first().center).add(path.feet)
        }
        val apex = stone(10, 4, 6)
        (apex.distance(stone(14, 3, 8)) < .001f) shouldBe true
        (stone(24, 0, 13).y < .3f) shouldBe true
    }

    "a stop keeps the same joints through the braking frames and has a hard end" {
        val heading = Vector(.6, 0.0, .8)
        StaffSpell.available.forEach { spell ->
            val duration = requireNotNull(staffMobilityProfile(spell)).durationTicks
            val path = StaffMobilityPath(heading)
            path.sample(4, Vector(1, 0, 2), duration)
            val frames = (4 until 4 + STAFF_MOBILITY_AFTERIMAGE_TICKS step 2).map {
                staffMobilityDisplayParts(spell, it, 4, heading, path)
            }
            frames.map { frame -> frame.map { it.identity } }.distinct().size shouldBe 1
            frames.flatten().all { it.center.isFinite && it.rotation.isFinite && it.scale.isFinite } shouldBe true
            staffMobilityDisplayParts(spell, 4 + STAFF_MOBILITY_AFTERIMAGE_TICKS, 4, heading, path) shouldBe emptyList()
        }
    }

    "mobility assemblies and elongated cube models follow the same travel heading" {
        val quarterTurn = Quaternionf().rotationY((PI / 2.0).toFloat())
        StaffSpell.available.forEach { spell ->
            val duration = requireNotNull(staffMobilityProfile(spell)).durationTicks
            val forward = staffMobilityDisplayParts(spell, 4, duration, Vector(0.0, 0.0, 1.0))
            val turned = staffMobilityDisplayParts(spell, 4, duration, Vector(1.0, 0.0, 0.0))
            forward.zip(turned).all { (a, b) ->
                quarterTurn.transform(Vector3f(a.center)).distance(b.center) < .001f
            } shouldBe true
        }
        val nose = staffMobilityDisplayParts(StaffSpell.FROST, 4, 12, Vector(1.0, 0.0, 0.0))
            .single { it.identity == "mobility:frost:frost-nose" }
        (nose.rotation.transform(Vector3f(0f, 0f, 1f)).distance(Vector3f(1f, 0f, 0f)) < .001f) shouldBe true
    }

    "LANCE vault and OSSUARY ram keep every transformed part below the level caster sightline" {
        listOf(StaffSpell.LANCE, StaffSpell.OSSUARY).forEach { spell ->
            val duration = requireNotNull(staffMobilityProfile(spell)).durationTicks
            listOf(0, duration / 2, duration).forEach { age ->
                val parts = staffMobilityDisplayParts(spell, age, duration, Vector(0.0, 0.0, 1.0))
                val corners = parts.flatMap { part ->
                    listOf(-.5f, .5f).flatMap { x -> listOf(-.5f, .5f).flatMap { y ->
                        listOf(-.5f, .5f).map { z ->
                            part.rotation.transform(Vector3f(x * part.scale.x, y * part.scale.y, z * part.scale.z))
                                .add(part.center)
                        }
                    } }
                }
                (corners.maxOf { it.y } < 1.25f) shouldBe true
            }
        }
    }
})
