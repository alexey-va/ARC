package ru.arc.staffspells

import io.kotest.core.spec.style.FreeSpec
import io.kotest.matchers.shouldBe
import org.joml.Vector3f
import kotlin.math.abs

class BladePhoenixArtTest : FreeSpec({
    val end = Vector3f(0f, 0f, 2.4f)
    val target = Vector3f(.25f, .15f, 3.65f)
    fun frame(t: Int, move: BladeMove) = bladePhoenixArt(t, move, listOf(target), end)

    "each move has a bounded stable display rig that fades before removal" {
        for (move in BladeMove.entries) {
            frame(-1, move).isEmpty() shouldBe true
            frame(move.duration, move).isEmpty() shouldBe true
            val ids = frame(0, move).map { it.identity }
            (ids.size in 1..48 && ids.filterNotNull().distinct().size == ids.size) shouldBe true
            for (age in 0 until move.duration step 2) {
                val parts = frame(age, move)
                parts.map { it.identity } shouldBe ids
                parts.all { it.center.isFinite && it.scale.isFinite && it.rotation.isFinite &&
                    minOf(it.scale.x, it.scale.y, it.scale.z) > 0f &&
                    abs(it.rotation.lengthSquared() - 1f) < .001f } shouldBe true
            }
            frame(move.duration - 2, move).all { it.scale.length() < .08f } shouldBe true
        }
    }

    "the fire fan reaches each hit band from the landing feet and the awakened bird flies out of it" {
        for (move in listOf(BladeMove.NORMAL, BladeMove.AWAKENED)) {
            for ((tick, depth) in listOf(12 to 1.5f, 14 to 2.2f, 16 to 3.2f, 18 to 3.8f)) {
                val fire = frame(tick, move).single { it.identity == "phoenix:blaze:4" }
                (abs(fire.center.z - end.z + .17f - depth) < .01f && fire.scale.x > .2f) shouldBe true
            }
            val wings = frame(6, move).filter { it.identity!!.contains(":quill:") }
            (wings.maxOf { it.center.x } - wings.minOf { it.center.x } > 3f) shouldBe true
        }
        fun head(t: Int) = frame(t, BladeMove.AWAKENED).single { it.identity == "phoenix:bird:head" }
        (head(24).center.z > head(16).center.z + 1f && head(24).center.y > head(16).center.y) shouldBe true
    }

    "counter crosses at the chosen target on the first frame" {
        val blades = frame(0, BladeMove.COUNTER).filter { it.identity!!.startsWith("phoenix:cross:") }
        blades.size shouldBe 2
        blades.all { abs(it.center.x - target.x) < .1f && abs(it.center.y - target.y - 1f) < .15f &&
            abs(it.center.z - target.z) < .45f && it.scale.x > 1.9f } shouldBe true
    }
})
