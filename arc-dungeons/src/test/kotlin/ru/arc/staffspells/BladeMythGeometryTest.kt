package ru.arc.staffspells

import io.kotest.core.spec.style.FreeSpec
import io.kotest.matchers.shouldBe
import org.bukkit.Material
import org.joml.Intersectionf
import org.joml.Quaternionf
import org.joml.Vector3f
import kotlin.math.abs
import kotlin.math.hypot

class BladeMythGeometryTest : FreeSpec({
    "mythic hits flash on contact, keep the same handles and dissolve before removal" {
        for (make in listOf(::bladePhoenixParts, ::bladeDragonParts)) {
            make(-1).isEmpty() shouldBe true
            make(16).isEmpty() shouldBe true
            val frames = (0..15).map(make)
            val ids = frames.first().map { it.identity }
            (ids.size in 1..36 && ids.filterNotNull().distinct().size == ids.size) shouldBe true
            frames.first().any { it.center.length() < .5f && it.scale.x > 1f } shouldBe true
            for (frame in frames) {
                frame.map { it.identity } shouldBe ids
                frame.all { p ->
                    p.center.isFinite && p.scale.isFinite && p.rotation.isFinite &&
                        minOf(p.scale.x, p.scale.y, p.scale.z) > 0f && abs(p.rotation.lengthSquared() - 1f) < .001f
                } shouldBe true
                for (p in frame) for (i in 0..7) {
                    fun half(bit: Int) = if (i and bit == 0) -.5f else .5f
                    val v = Vector3f(half(1), half(2), half(4)).mul(p.scale).rotate(p.rotation).add(p.center)
                    (v.y in -.95f..1.85f && hypot(v.x, v.z) < 1.65f) shouldBe true
                }
            }
            for (tick in 2..14 step 2) {
                frames[tick].zip(frames[tick - 2]).all { (a, b) ->
                    a.center.distance(b.center) < .9f && abs(a.rotation.dot(b.rotation)) > .6f
                } shouldBe true
            }
            frames[14].all { it.scale.length() < .06f } shouldBe true
        }
    }

    "after the flash the attacker can still aim through the center at close range" {
        for (make in listOf(::bladePhoenixParts, ::bladeDragonParts)) for (t in 4..14 step 2) {
            for (distance in listOf(1.55f, 2.45f)) {
                val eye = Vector3f(0f, .62f, -distance)
                make(t).none { p ->
                    val inverse = Quaternionf(p.rotation).invert()
                    val from = Vector3f(eye).sub(p.center).rotate(inverse)
                    val ray = Vector3f(eye).negate().rotate(inverse)
                    val half = Vector3f(p.scale).mul(.5f)
                    Intersectionf.testRayAab(from, ray, Vector3f(half).negate(), half)
                } shouldBe true
            }
        }
    }

    "both phoenix wings sweep down before the detached golden tips rise" {
        for (side in listOf(-1, 1)) {
            fun tip(t: Int, i: Int) = bladePhoenixParts(t).single { it.identity == "phoenix:$side:tip:$i" }
            (tip(4, 0).center.x * side > 1.2f) shouldBe true
            (tip(4, 0).center.y - tip(8, 0).center.y > .38f) shouldBe true
            tip(8, 4).material shouldBe Material.GOLD_BLOCK
            (tip(12, 4).center.y - tip(8, 4).center.y > .8f) shouldBe true
        }
    }

    "the jade coil passes in front and behind the target while its head escapes to the side" {
        val coil = bladeDragonParts(8).filter { it.identity!!.startsWith("dragon:spine:") }
        (coil.minOf { it.center.z } < -.55f && coil.maxOf { it.center.z } > .45f) shouldBe true
        fun head(t: Int) = bladeDragonParts(t).single { it.identity == "dragon:skull" }.center
        (head(12).y - head(4).y > .7f && head(12).x < -.4f) shouldBe true
        (head(12).x - head(8).x > .25f && head(12).z > head(8).z) shouldBe true
    }
})
