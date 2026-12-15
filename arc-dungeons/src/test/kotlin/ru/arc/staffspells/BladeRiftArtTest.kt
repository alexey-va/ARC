package ru.arc.staffspells

import io.kotest.core.spec.style.FreeSpec
import io.kotest.matchers.shouldBe
import org.joml.Intersectionf
import org.joml.Quaternionf
import org.joml.Vector2f
import org.joml.Vector3f
import kotlin.math.abs

class BladeRiftArtTest : FreeSpec({
    val line = listOf(Vector3f(0f, 0f, 1.8f), Vector3f(-.82f, .1f, 2.85f), Vector3f(.83f, -.1f, 3.6f))
    val end = Vector3f(0f, 0f, 5f)
    val single = listOf(Vector3f(0f, 0f, 2.4f))

    "rift phases retain their slots and finish completely even on a short dash" {
        for (move in BladeMove.entries) for (count in 1..3) {
            val feet = line.take(count)
            val snapshot = feet.map { Vector3f(it) }
            val stop = when {
                move == BladeMove.COUNTER -> Vector3f()
                count == 1 -> Vector3f(0f, 0f, 2.3f)
                else -> end
            }
            fun parts(t: Int) = bladeRiftArt(t, move, feet, stop)
            parts(-1).isEmpty() shouldBe true
            parts(move.duration).isEmpty() shouldBe true
            val ids = parts(0).map { it.identity }
            (ids.size in 1..48 && ids.filterNotNull().distinct().size == ids.size) shouldBe true
            for (age in 0 until move.duration) {
                val frame = parts(age)
                frame.map { it.identity } shouldBe ids
                frame.all { part ->
                    part.center.isFinite && part.scale.isFinite && part.rotation.isFinite &&
                        minOf(part.scale.x, part.scale.y, part.scale.z) > 0f &&
                        abs(part.rotation.lengthSquared() - 1f) < .001f
                } shouldBe true
            }
            parts(move.duration - 2).all { it.scale.length() < .01f } shouldBe true
            feet shouldBe snapshot
        }
        bladeRiftArt(6, BladeMove.NORMAL, emptyList(), end).isEmpty() shouldBe true
        bladeRiftArt(6, BladeMove.NORMAL, listOf(Vector3f(Float.NaN)), end).isEmpty() shouldBe true
        bladeRiftArt(6, BladeMove.NORMAL, line, Vector3f(Float.POSITIVE_INFINITY)).isEmpty() shouldBe true
    }

    "the three suspended cuts collapse on the same tick at their own target heights" {
        for ((move, hit) in listOf(BladeMove.NORMAL to 10, BladeMove.AWAKENED to 16)) {
            val before = bladeRiftArt(hit - 2, move, line, end).associateBy { it.identity }
            val impact = bladeRiftArt(hit, move, line, end).associateBy { it.identity }
            val after = bladeRiftArt(hit + 6, move, line, end).associateBy { it.identity }
            for (i in line.indices) {
                val slit = "rift:cut:$i:void:1"
                val edge = "rift:cut:$i:flash"
                (impact.getValue(slit).scale.x < before.getValue(slit).scale.x * .4f) shouldBe true
                (impact.getValue(edge).scale.z > 3f * before.getValue(edge).scale.z) shouldBe true
                (impact.getValue(edge).center.distance(Vector3f(line[i]).add(0f, 1f, 0f)) < .45f) shouldBe true
                (after.getValue(edge).scale.length() < .01f) shouldBe true
            }
        }
    }

    "three armed shades converge on the first target while the counter meets it immediately" {
        val main = Vector3f(-.14f, .4f, 2.35f)
        fun tip(blade: StaffDisplayPart) = blade.rotation.transform(Vector3f(0f, 0f, blade.scale.z * .5f)).add(blade.center)
        for ((move, hit) in listOf(BladeMove.AWAKENED to 16, BladeMove.COUNTER to 0)) {
            val frame = bladeRiftArt(hit, move, listOf(main) + line.take(2), end)
            val shades = if (move == BladeMove.COUNTER) 1 else 3
            frame.count { it.identity!!.endsWith(":blade") } shouldBe shades
            repeat(shades) { i ->
                fun piece(name: String) = frame.single { it.identity == "rift:shade:$i:$name" }
                (piece("hood").scale.x > .45f && piece("body").scale.y > .65f) shouldBe true
                (piece("leg:1").center.distance(piece("leg:-1").center) > .3f) shouldBe true
                val point = tip(piece("blade")).sub(main)
                (abs(point.x) < .001f && abs(point.z) < .001f && point.y in .7f..1.42f) shouldBe true
            }
        }
        val strike = bladeRiftArt(16, BladeMove.AWAKENED, single, end)
        val heads = strike.filter { it.identity!!.endsWith(":hood") }
        (heads.minOf { it.center.x } < -1f && heads.maxOf { it.center.x } > 1f) shouldBe true
        heads.count { it.center.y > 2.4f } shouldBe 1
    }

    "the target's face stays visible above the meeting blades" {
        for ((move, t) in listOf(BladeMove.COUNTER to 0, BladeMove.NORMAL to 10, BladeMove.AWAKENED to 16)) {
            val eye = Vector3f(0f, 1.62f, if (move == BladeMove.COUNTER) 0f else 5f)
            val goal = Vector3f(single.first()).add(0f, 1.62f, 0f)
            bladeRiftArt(t, move, single, end).none { p ->
                val inverse = Quaternionf(p.rotation).invert()
                val from = Vector3f(eye).sub(p.center).rotate(inverse)
                val to = Vector3f(goal).sub(p.center).rotate(inverse)
                val half = Vector3f(p.scale).mul(.5f)
                // The diving shade can cross the same line behind the target's head.
                Intersectionf.intersectLineSegmentAab(from, to, Vector3f(half).negate(), half, Vector2f()) >= 0
            } shouldBe true
        }
    }
})
