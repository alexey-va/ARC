package ru.arc.staffspells

import io.kotest.core.spec.style.FreeSpec
import io.kotest.matchers.shouldBe
import org.joml.Vector3f
import kotlin.math.abs

class StaffLunarGeometryTest : FreeSpec({
    "secondary crescents crumble after contact while the bounded shard field remains" {
        listOf(0.0, .5, 1.0).forEach { charge ->
            fun frame(age: Int) = staffArsenalParts(StaffSpell.LUNAR, age, 40, 12.0, 2.2,
                impact = false, secondary = true, input = StaffCastInput.SECONDARY, charge = charge)
            val contact = frame(16)
            val breaking = frame(19)
            val collapsed = frame(22)
            val damageEnd = frame(24)
            val identities = contact.map { it.identity }
            identities.size shouldBe 48
            identities.distinct().size shouldBe identities.size
            listOf(0, 19, 22, 24, 30, 38).forEach { frame(it).map { part -> part.identity } shouldBe identities }

            fun blades(parts: List<StaffDisplayPart>) = parts.filter {
                it.identity?.startsWith("moon:shard:") == false
            }
            val intactHeight = blades(contact).maxOf { it.center.y }
            (blades(breaking).maxOf { it.center.y } < intactHeight * .65f) shouldBe true
            blades(collapsed).all { it.scale.x <= .002f && it.scale.y <= .002f && it.scale.z <= .002f } shouldBe true
            (blades(collapsed).maxOf { it.center.y } < .5f) shouldBe true

            val contactShards = contact.filter { it.identity?.startsWith("moon:shard:") == true }
            val remainingShards = damageEnd.filter { it.identity?.startsWith("moon:shard:") == true }
            remainingShards.size shouldBe 14
            // A cross spreads to both sides of the target. It stays lit to the end of damage, then recedes.
            val ground = remainingShards.filter { it.center.y < .13f }
            ground.size shouldBe 6
            ground.all { it.scale.x > 2.5f } shouldBe true
            ground.map { it.rotation.y > 0f }.toSet() shouldBe setOf(true, false)
            remainingShards.zip(contactShards).any { (after, before) ->
                after.center.distance(before.center) > .3f
            } shouldBe true
            remainingShards.all { it.center.length() < 2.91f } shouldBe true
            frame(30).all { it.scale.length() < .01f } shouldBe true
            val terminalParticles = staffArsenalParticles(StaffSpell.LUNAR, 24, 40, 2.2, true, charge)
            terminalParticles.size shouldBe 14
            terminalParticles.all { it.offset.y < 1.0 } shouldBe true
        }
    }

    "the scythe sweeps across both flanks without pausing or stretching at contact" {
        fun pose(age: Int) = staffMeleeDisplayParts(StaffSpell.LUNAR, age, staffMeleeDuration(StaffSpell.LUNAR), 7.0)
            .associateBy { it.identity }
        val frames = (0..10 step 2).map(::pose)
        val x = frames.map { (it.getValue("lunar:arc:4").center.x + it.getValue("lunar:arc:5").center.x) / 2 }
        (x.first() < -3.5f && x.last() > 3.5f && x.zipWithNext().all { (a, b) -> b > a }) shouldBe true
        (abs(x[2]) < .25f && x[2] - x[1] > 2.5f && x[3] - x[2] > 2.5f) shouldBe true
        val windup = frames[1]
        (windup.getValue("lunar:edge:0").center.length() > windup.getValue("lunar:edge:7").center.length()) shouldBe true
        val lengths = frames.take(5).map { frame ->
            val hinge = frame.getValue("lunar:star:v").center
            (hinge.distance(frame.getValue("lunar:arc:0").center) < .5f) shouldBe true
            hinge.distance(frame.getValue("lunar:haft:grip").center)
        }
        (lengths.min() > 3f && lengths.max() - lengths.min() < .001f) shouldBe true
    }

    "the silver trail joins the moving blade tip and crosses the target below the reticle" {
        fun end(part: StaffDisplayPart, side: Float) =
            part.rotation.transform(Vector3f(0f, 0f, side * part.scale.z)).add(part.center)
        for (age in 0..8 step 2) {
            val parts = staffMeleeDisplayParts(StaffSpell.LUNAR, age, 20, 7.0).associateBy { it.identity }
            val tip = end(parts.getValue("lunar:arc:9"), -.5f)
            val trail = (0..3).map { parts.getValue("lunar:wake:$it") }
            trail.all { it.visible } shouldBe true
            if (age == 0) trail.all { it.scale.x < .001f && it.scale.y < .001f } shouldBe true
            (tip.distance(end(trail.first(), -.5f)) < .03f) shouldBe true
            trail.zipWithNext().all { (a, b) -> end(a, .5f).distance(end(b, -.5f)) < .001f } shouldBe true
            if (age == STAFF_MELEE_PEAK_TICK) {
                val cut = end(trail[1], .5f)
                (abs(cut.x) < .12f && cut.y in -1f..-.3f && abs(cut.z - 4.5f) < .1f) shouldBe true
            }
        }
    }

    "the tip recedes toward the socket for the last glint" {
        fun arc(age: Int) = staffMeleeDisplayParts(StaffSpell.LUNAR, age, 20, 7.0)
            .filter { it.identity?.startsWith("lunar:arc:") == true }
        val contact = arc(6)
        val fading = arc(14)
        fading.map { it.identity } shouldBe contact.map { it.identity }
        (fading.first().scale.length() > .5f) shouldBe true
        (fading.last().scale.length() < .01f) shouldBe true
        (fading.first().scale.distance(contact.first().scale) < .001f) shouldBe true
    }

    "an early wall turn lights the same gold hinge and reverses the two blade colours" {
        val early = staffLunarBoomerangParts(0f, 4, turnAge = 0)
        val planned = staffLunarBoomerangParts(0f, 10)
        fun light(parts: List<StaffDisplayPart>) = parts.single { it.identity == "lunar:boomerang:turn:v" }
        light(early).scale.y shouldBe light(planned).scale.y
        (light(early).scale.y > 2f) shouldBe true
        val back = staffLunarBoomerangParts(Math.PI.toFloat(), 6, turnAge = 2)
        fun rib(parts: List<StaffDisplayPart>) = parts.first { it.identity!!.contains(":rib:") }
        (rib(early).material != rib(back).material) shouldBe true
        (rib(early).center.x * rib(back).center.x < 0f) shouldBe true
    }
})
