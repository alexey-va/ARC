package ru.arc.staffspells

import io.kotest.core.spec.style.FreeSpec
import io.kotest.matchers.shouldBe
import org.joml.Vector3f
import kotlin.math.abs

class BladeWolfArtTest : FreeSpec({
    val route = listOf(Vector3f(-.7f, 0f, 2.3f), Vector3f(1.6f, 0f, 3.8f), Vector3f(-1.3f, 0f, 5.45f))
    val end = Vector3f(-.56f, 0f, 4.85f)

    "each move has a stable, finite rig on the two-tick clock and releases it on time" {
        for (move in BladeMove.entries) for (count in 1..3) {
            val marks = route.take(count)
            val snapshot = marks.map { Vector3f(it) }
            val stop = Vector3f(end)
            fun frame(age: Int) = bladeWolfArt(age, move, marks, stop)
            frame(-1).isEmpty() shouldBe true
            frame(move.duration).isEmpty() shouldBe true
            val first = frame(0)
            val handles = first.map { it.identity to it.material }
            (handles.size in 1..48 && first.mapNotNull { it.identity }.distinct().size == first.size) shouldBe true
            var previous = first
            for (age in 0 until move.duration step 2) {
                val parts = frame(age)
                parts.map { it.identity to it.material } shouldBe handles
                parts.zip(previous).all { (p, old) ->
                    p.center.isFinite && p.scale.isFinite && p.rotation.isFinite &&
                        minOf(p.scale.x, p.scale.y, p.scale.z) > 0f && abs(p.rotation.lengthSquared() - 1f) < .001f &&
                        abs(p.rotation.dot(old.rotation)) > .5f
                } shouldBe true
                previous = parts
            }
            marks shouldBe snapshot
            stop shouldBe end
        }
        bladeWolfArt(2, BladeMove.NORMAL, emptyList(), end).isEmpty() shouldBe true
        bladeWolfArt(2, BladeMove.NORMAL, listOf(Vector3f(Float.NaN, 0f, 0f)), end).isEmpty() shouldBe true
    }

    "each contact flashes at the victim's chest on ticks 4, 10 and 16" {
        for (move in listOf(BladeMove.NORMAL, BladeMove.AWAKENED)) route.forEachIndexed { index, target ->
            val t = 4 + 6 * index
            fun cut(age: Int) = bladeWolfArt(age, move, route, end).single { it.identity == "hunt:hit:$index:0" }
            (cut(t - 2).scale.length() < .01f && cut(t).scale.y > 1.5f) shouldBe true
            (cut(t).center.distance(Vector3f(target).add(0f, 1.12f, 0f)) < .72f) shouldBe true
            (cut(t + 4).scale.y < .33f) shouldBe true
        }
    }

    "three wolves flank even a single opponent and close their jaws together" {
        fun pack(t: Int) = bladeWolfArt(t, BladeMove.AWAKENED, route.take(1), Vector3f(-.42f, 0f, 1.39f))
        val bodies = pack(4).filter { it.identity!!.endsWith(":body") }
        bodies.size shouldBe 3
        (bodies.maxOf { it.center.x } - bodies.minOf { it.center.x } > 2.4f) shouldBe true
        (bodies.maxOf { it.center.y } - bodies.minOf { it.center.y } > .75f) shouldBe true
        for (wolf in 0..2) {
            fun gap(t: Int): Float {
                val pose = pack(t).associateBy { it.identity }
                val id = "hunt:pack:$wolf"
                return pose.getValue("$id:jaw").center.distance(pose.getValue("$id:fang").center)
            }
            (gap(4) < gap(2)) shouldBe true
        }
    }

    "the counter already has open fangs and three raking cuts at the accepted hit" {
        val at = Vector3f(0f, 0f, 2.4f)
        val counter = bladeWolfArt(0, BladeMove.COUNTER, listOf(at), Vector3f())
        counter.count { it.identity!!.startsWith("hunt:claw:") && it.scale.z > .1f } shouldBe 12
        counter.any { it.identity == "wolf:fang:front" && it.scale.x > .2f } shouldBe true
        (counter.maxOf { it.center.z } < 2.8f && counter.minOf { it.center.z } > .95f) shouldBe true
    }
})
