package ru.arc.staffspells

import io.kotest.core.spec.style.FreeSpec
import io.kotest.matchers.shouldBe
import org.joml.Vector3f
import kotlin.math.abs
import kotlin.math.hypot

class BladeFrostGeometryTest : FreeSpec({
    "both blade scenes flash immediately and retain bounded, continuous handles until the last frame" {
        for (make in listOf(::bladeWolfParts, ::bladeLotusParts)) {
            make(-1).isEmpty() shouldBe true
            make(16).isEmpty() shouldBe true
            val frames = (0..15).map(make)
            val ids = frames.first().map { it.identity }
            (ids.size in 1..36 && ids.filterNotNull().distinct().size == ids.size) shouldBe true
            frames.first().any { it.center.length() < .6f && it.scale.length() > .45f } shouldBe true
            for (frame in frames) {
                frame.map { it.identity } shouldBe ids
                frame.all { part ->
                    part.center.isFinite && part.scale.isFinite && part.rotation.isFinite &&
                        abs(part.rotation.lengthSquared() - 1f) < .001f &&
                        minOf(part.scale.x, part.scale.y, part.scale.z) > 0f
                } shouldBe true
                // Include tilted corners. A center-only check misses petals under the floor.
                for (part in frame) for (i in 0..7) {
                    fun sign(bit: Int) = if (i and bit == 0) -.5f else .5f
                    val p = Vector3f(sign(1), sign(2), sign(4)).mul(part.scale).rotate(part.rotation).add(part.center)
                    (p.y in -.95f..1.85f && hypot(p.x, p.z) < 1.7f) shouldBe true
                }
            }
            for (age in 2..14 step 2) {
                frames[age].zip(frames[age - 2]).all { (a, b) ->
                    a.center.distance(b.center) < .86f && abs(a.rotation.dot(b.rotation)) > .60f
                } shouldBe true
            }
            (frames[14].maxOf { it.scale.length() } < .18f) shouldBe true
        }
    }

    "the wolf lunges across the target and closes its fangs before the last discharge" {
        fun part(t: Int, id: String) = bladeWolfParts(t).single { it.identity == "wolf:$id" }
        fun gap(t: Int) = part(t, "fang:front").center.distance(part(t, "jaw:fang").center)
        (part(4, "eye").center.x - part(8, "eye").center.x > .3f) shouldBe true
        (part(4, "ear:rim").center.y > part(4, "eye").center.y) shouldBe true
        (gap(4) > .3f && gap(8) < .16f) shouldBe true
        (part(12, "mask").scale.length() < .01f && part(12, "flash:0:2").scale.length() > .32f) shouldBe true
    }

    "the lotus opens from the ground in two tiers, then releases the same crystal tips" {
        fun part(t: Int, id: String) = bladeLotusParts(t).single { it.identity == "lotus:$id" }
        (part(2, "0:0:point").scale.length() > part(2, "1:0:point").scale.length() * 3) shouldBe true
        for (i in 0..5) {
            val bloom = part(8, "0:$i:point")
            val shard = part(12, "0:$i:point")
            (hypot(bloom.center.x, bloom.center.z) > .98f) shouldBe true
            (bloom.center.y + .15f < part(8, "1:$i:point").center.y) shouldBe true
            (part(10, "0:$i:point").center.y > bloom.center.y + .24f) shouldBe true
            (shard.center.y > bloom.center.y && shard.scale.x < bloom.scale.x * .45f) shouldBe true
        }
    }
})
