package ru.arc.staffspells

import io.kotest.core.spec.style.FreeSpec
import io.kotest.matchers.shouldBe
import org.joml.Vector3f
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.hypot

class BladeLotusArtTest : FreeSpec({
    val feet = listOf(Vector3f(0f, 0f, 2.45f), Vector3f(-1.8f, 0f, 1.15f),
        Vector3f(1.8f, 0f, -1.15f), Vector3f(-.22f, .4f, -2.35f))
    fun frame(t: Int, move: BladeMove, points: List<Vector3f> = feet) = bladeLotusArt(t, move, points, Vector3f())
    fun corners(part: StaffDisplayPart) = List(8) { i ->
        fun half(bit: Int) = if (i and bit == 0) -.5f else .5f
        Vector3f(half(1), half(2), half(4)).mul(part.scale).rotate(part.rotation).add(part.center)
    }

    "the flower keeps its display slots and clears every part at the end of each move" {
        val original = feet.map { Vector3f(it) }
        for (move in BladeMove.entries) {
            frame(-1, move) shouldBe emptyList()
            frame(move.duration, move) shouldBe emptyList()
            val ids = frame(0, move).map { requireNotNull(it.identity) }
            ids.distinct().size shouldBe ids.size
            ids.size shouldBe if (move == BladeMove.COUNTER) 40 else 48
            for (age in 0 until move.duration step 2) {
                val parts = frame(age, move)
                parts.map { it.identity } shouldBe ids
                parts.all {
                    it.center.isFinite && it.scale.isFinite && it.rotation.isFinite &&
                        minOf(it.scale.x, it.scale.y, it.scale.z) > 0f &&
                        abs(it.rotation.lengthSquared() - 1f) < .001f
                } shouldBe true
                parts.all { p -> corners(p).all { it.y >= -.01f } } shouldBe true
            }
            frame(move.duration - 2, move).all { it.scale.length() < .01f } shouldBe true
        }
        feet shouldBe original
    }

    "a travelling cut opens the same two whorls to the slow radius at tick ten" {
        fun petals(t: Int) = frame(t, BladeMove.NORMAL).filter { it.identity!!.endsWith(":point") }
        val grown = listOf(0, 2, 4, 6, 10).map { t -> petals(t).count { it.scale.x > .25f } }
        grown.zipWithNext().all { (before, after) -> after > before } shouldBe true
        grown.last() shouldBe 8
        frame(0, BladeMove.NORMAL).any { it.identity!!.endsWith(":edge") && it.scale.z > .8f } shouldBe true
        petals(10) shouldBe frame(10, BladeMove.AWAKENED).filter { it.identity!!.endsWith(":point") }
        fun edge(t: Int, move: BladeMove) = frame(t, move).single { it.identity == "lotus:art:leaf:0:edge" }.scale.x
        (edge(10, BladeMove.NORMAL) > 2 * edge(10, BladeMove.AWAKENED)) shouldBe true
        (edge(20, BladeMove.AWAKENED) > 1.5f * edge(18, BladeMove.AWAKENED)) shouldBe true
        val radius = petals(10).flatMap(::corners).maxOf { hypot(it.x, it.z) }
        (radius in 3.18f..3.25f) shouldBe true
    }

    "the bud closes around each target and breaks outward at twenty without crossing the caster's sight line" {
        fun tips(t: Int) = frame(t, BladeMove.AWAKENED).filter { it.identity!!.endsWith(":point") }
        fun radius(p: StaffDisplayPart) = hypot(p.center.x, p.center.z)
        val open = tips(10)
        val held = tips(18)
        val broken = tips(20)
        held.indices.forEach { i ->
            (radius(open[i]) - radius(held[i]) > .7f) shouldBe true
            (radius(broken[i]) - radius(held[i]) > .80f) shouldBe true
            (broken[i].scale.x < held[i].scale.x * .50f) shouldBe true
        }
        val buds = frame(18, BladeMove.AWAKENED)
        feet.forEachIndexed { index, foot ->
            val leaves = buds.filter { it.identity!!.startsWith("lotus:art:bud:$index:") }
            leaves.size shouldBe 4
            leaves.all { it.center.distance(foot) < 1.25f && it.center.y > foot.y } shouldBe true
        }
        // Consider the full rotated bounds of the caster's two whorls, including the first flight frames.
        for (age in 0..30 step 2) {
            frame(age, BladeMove.AWAKENED).filter { ":leaf:" in it.identity!! }.none { part ->
                val vertices = corners(part)
                vertices.maxOf { it.z } > 0 && vertices.minOf { it.x } < .16f && vertices.maxOf { it.x } > -.16f &&
                    vertices.maxOf { it.y } > 1.24f && vertices.minOf { it.y } < 1.76f
            } shouldBe true
        }
    }

    "the counter hits immediately then fans out in the actual victim's frame" {
        val first = frame(0, BladeMove.COUNTER)
        val chest = Vector3f(feet.first()).add(0f, .92f, 0f)
        first.any { ":cut:" in it.identity!! && it.center.distance(chest) < .43f && it.scale.x > .5f } shouldBe true
        val spread = frame(4, BladeMove.COUNTER)
        (spread.maxOf { it.center.x } > 1.3f && spread.minOf { it.center.x } < -1.3f) shouldBe true
        val turned = frame(4, BladeMove.COUNTER, listOf(Vector3f(2.45f, .5f, 0f)))
        spread.zip(turned).all { (a, b) ->
            val expected = Vector3f(a.center).rotateY((PI / 2).toFloat()).add(0f, .5f, 0f)
            b.center.distance(expected) < .001f
        } shouldBe true
    }
})
