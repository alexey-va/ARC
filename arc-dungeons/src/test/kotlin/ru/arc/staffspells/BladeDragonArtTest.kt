package ru.arc.staffspells

import io.kotest.core.spec.style.FreeSpec
import io.kotest.matchers.shouldBe
import org.joml.Intersectionf
import org.joml.Quaternionf
import org.joml.Vector2f
import org.joml.Vector3f
import kotlin.math.abs
import kotlin.math.hypot

class BladeDragonArtTest : FreeSpec({
    val group = listOf(Vector3f(.35f, 0f, 3.1f), Vector3f(-2.15f, 0f, 1.55f), Vector3f(2.25f, 0f, 1.25f))
    val attacker = Vector3f(0f, 0f, 2.4f)
    fun frame(t: Int, move: BladeMove) =
        bladeDragonArt(t, move, if (move == BladeMove.COUNTER) listOf(attacker) else group, Vector3f())
    fun List<StaffDisplayPart>.part(id: String) = single { it.identity == "embrace:$id" }
    fun List<StaffDisplayPart>.coil() = (5..18).map { part("body:$it").center }

    "each dragon keeps a bounded set of rigid pieces and disappears before removal" {
        for (move in BladeMove.entries) {
            frame(-1, move).isEmpty() shouldBe true
            frame(move.duration, move).isEmpty() shouldBe true
            val first = frame(0, move)
            (first.size in 1..48 && first.mapNotNull { it.identity }.distinct().size == first.size) shouldBe true
            for (t in 0 until move.duration step 2) {
                val parts = frame(t, move)
                parts.map { it.identity to it.material } shouldBe first.map { it.identity to it.material }
                parts.all {
                    it.center.isFinite && it.scale.isFinite && minOf(it.scale.x, it.scale.y, it.scale.z) > 0f &&
                        abs(it.rotation.lengthSquared() - 1f) < .001f
                } shouldBe true
            }
            frame(move.duration - 2, move).all { it.scale.length() < .04f } shouldBe true
        }
    }

    "the sweep surrounds the caster before gathering at two blocks, then the awakened head dives" {
        for (move in listOf(BladeMove.NORMAL, BladeMove.AWAKENED)) {
            val sweep = frame(8, move).coil()
            (sweep.minOf { it.z } < -2.5f && sweep.maxOf { it.z } > 2.5f) shouldBe true
            val gathered = frame(if (move == BladeMove.NORMAL) 10 else 16, move).coil()
            gathered.all { hypot(it.x, it.z - 2f) in .95f..1.55f } shouldBe true
            val contact = if (move == BladeMove.NORMAL) 10 else 22
            (frame(contact, move).part("nose").center.distance(Vector3f(0f, 1.4f, 2f)) < .65f) shouldBe true
            (frame(contact, move).part("bite:1").scale.y > 1.8f) shouldBe true
            (frame(contact - 2, move).part("bite:1").scale.y < .01f) shouldBe true
        }
        val high = frame(16, BladeMove.AWAKENED).part("nose").center
        val low = frame(22, BladeMove.AWAKENED).part("nose").center
        (high.y - low.y > 2.8f) shouldBe true
    }

    "the counter bites immediately at the actual attacker and tightens without moving the inputs" {
        val point = Vector3f(-.48f, .32f, 2.2f)
        val before = Vector3f(point)
        val first = bladeDragonArt(0, BladeMove.COUNTER, listOf(point), Vector3f())
        (first.part("nose").center.distance(Vector3f(point).add(0f, 1.4f, 0f)) < .65f) shouldBe true
        (first.part("bite:1").scale.y > 1.8f) shouldBe true
        fun radius(t: Int) = bladeDragonArt(t, BladeMove.COUNTER, listOf(point), Vector3f()).coil()
            .map { hypot(it.x - point.x, it.z - point.z) }.average()
        (radius(0) - radius(4) > .2) shouldBe true
        point shouldBe before
    }

    "no body segment crosses the eye or aim line, including interpolated ticks during the ascent" {
        val eye = Vector3f(0f, 1.62f, 0f)
        for (move in BladeMove.entries) {
            val z = if (move == BladeMove.COUNTER) attacker.z else 2f
            val aim = Vector3f(0f, eye.y - .16f * z, z)
            for (t in 0 until move.duration - 2 step 2) {
                val next = frame(t + 2, move)
                for (p in frame(t, move).filter { it.identity!!.startsWith("embrace:body:") }) {
                    val q = next.single { it.identity == p.identity }
                    for (step in 0..7) {
                        val u = step / 8f
                        val center = Vector3f(p.center).lerp(q.center, u)
                        val inverse = Quaternionf(p.rotation).slerp(q.rotation, u).invert()
                        val half = Vector3f(p.scale).lerp(q.scale, u).mul(.5f)
                        fun local(v: Vector3f) = Vector3f(v).sub(center).rotate(inverse)
                        Intersectionf.intersectLineSegmentAab(local(eye), local(aim), Vector3f(half).negate(), half,
                            Vector2f()) shouldBe Intersectionf.OUTSIDE
                    }
                }
            }
        }
    }
})
