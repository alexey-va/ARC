package ru.arc.staffspells

import io.kotest.core.spec.style.FreeSpec
import io.kotest.matchers.shouldBe
import org.bukkit.Particle
import org.joml.Vector3f
import kotlin.math.abs
import kotlin.math.hypot

class StaffSpellTimelineTest : FreeSpec({
    "chain keeps 47 fixed slots and only draws the route already traveled" {
        fun route(count: Int) = (0 until count).map { index -> Vector3f(0f, 0f, index * 2f) }
        fun visibleIndexes(parts: List<StaffDisplayPart>) = parts.indices.filter { parts[it].visible }

        val muzzle = staffLightningTrailParts(route(1))
        val firstStep = staffLightningTrailParts(route(2))
        val firstBend = staffLightningTrailParts(route(3))
        val secondBend = staffLightningTrailParts(route(5))
        val full = staffLightningTrailParts(route(41))

        muzzle.size shouldBe 47
        visibleIndexes(muzzle) shouldBe listOf(44, 45, 46)
        firstStep.size shouldBe 47
        visibleIndexes(firstStep) shouldBe listOf(0, 44, 45, 46)
        visibleIndexes(firstBend) shouldBe listOf(0, 1, 40, 41, 42, 43, 44, 45, 46)
        visibleIndexes(secondBend) shouldBe listOf(0, 1, 2, 3, 40, 41, 42, 43, 44, 45, 46)
        val tip = firstBend[45].let { it.rotation.transform(Vector3f(0f, 0f, it.scale.z / 2f)).add(it.center) }
        (tip.distance(route(3).last()) < 1e-5f) shouldBe true
        val contact = staffLightningTrailParts(route(3), fade = .75)
        val instant = staffLightningTrailParts(route(3), contact = true)
        instant.subList(31, 40).all { it.visible } shouldBe true
        firstBend.subList(31, 40).none { it.visible } shouldBe true
        val fading = staffLightningTrailParts(route(3), fade = .25)
        contact.size shouldBe firstBend.size
        contact.subList(31, 40).all { it.visible } shouldBe true
        fading.subList(31, 40).none { it.visible } shouldBe true
        val far = staffLightningTrailParts(route(41), fade = .75)
        far.map { it.center } shouldBe full.map { it.center }
        full.size shouldBe 47
        visibleIndexes(full).size shouldBe 47
        full.map { it.material } shouldBe muzzle.map { it.material }

        val trimmedStart = Vector3f(0f, 0f, -firstStep[0].scale.z / 2f)
        firstStep[0].rotation.transform(trimmedStart).add(firstStep[0].center)
        (abs(trimmedStart.z - 1.45f) < 0.0001f) shouldBe true
        (abs(trimmedStart.x) < 0.0001f && abs(trimmedStart.y) < 0.0001f) shouldBe true
        (firstStep[0].scale.x / firstStep[0].center.z < 0.065f) shouldBe true
        (abs(firstStep[44].center.x) > 0.15f) shouldBe true
        (firstStep[0].center.length() - firstStep[0].scale.length() / 2f >= 1.30f) shouldBe true
        firstStep[44].center.z shouldBe 2f
        firstStep.take(40).filter { it.visible }.all { part ->
            val end = Vector3f(0f, 0f, part.scale.z / 2f)
            part.rotation.transform(end).add(part.center)
            end.z <= 2.001f
        } shouldBe true

        firstBend.take(2).zip(secondBend.take(2)).forEach { (old, grown) ->
            old.center shouldBe grown.center
            (grown.scale.x <= old.scale.x) shouldBe true
            grown.scale.z shouldBe old.scale.z
            old.rotation shouldBe grown.rotation
        }
        secondBend[44].center.z shouldBe 8f
        staffLightningTrailParts(route(43)).map { it.center } shouldBe full.map { it.center }
        staffLightningTrailParts(route(4), fade = 0.0).isEmpty() shouldBe true

        (muzzle + firstStep + firstBend + secondBend + full).all { part ->
            listOf(part.center.x, part.center.y, part.center.z,
                part.scale.x, part.scale.y, part.scale.z,
                part.rotation.x, part.rotation.y, part.rotation.z, part.rotation.w).all(Float::isFinite) &&
                part.scale.x > 0f && part.scale.y > 0f && part.scale.z > 0f
        } shouldBe true
    }

    "mark impact starts at the charged shape and keeps its spin clock" {
        fun mark(age: Int, impact: Boolean, animationAge: Int) = staffDisplayParts(
            StaffSpell.MARK, age, if (impact) 20 else 40, 0.0, 4.5, impact,
            animationAgeTicks = animationAge,
        )

        val charged = mark(age = 12, impact = false, animationAge = 30)
        val firstImpact = mark(age = 0, impact = true, animationAge = 30)
        charged.size shouldBe 17
        firstImpact.size shouldBe charged.size
        charged.zip(firstImpact).forEach { (chargePart, impactPart) ->
            chargePart.center shouldBe impactPart.center
            chargePart.scale shouldBe impactPart.scale
            chargePart.rotation shouldBe impactPart.rotation
        }

        val rotated = mark(age = 0, impact = true, animationAge = 32)
        (abs(rotated[0].rotation.z - firstImpact[0].rotation.z) > 0.001f) shouldBe true
        val radii = (0..12 step 2).map { age ->
            mark(age = age, impact = true, animationAge = 30).drop(5).maxOf {
                it.center.length().toDouble()
            }
        }
        radii.zipWithNext().all { (before, after) -> after >= before } shouldBe true
        (mark(age = 18, impact = true, animationAge = 48).maxOf { it.scale.x } < 0.01f) shouldBe true
    }

    "the mark frames the body and its six moving tips bound the selected radius until contact" {
        for (radius in listOf(1.6, 3.5, 5.25)) for (age in listOf(4, 12, 24)) {
            val parts = staffDisplayParts(StaffSpell.MARK, age, 40, 0.0, radius, impact = false)
            parts.size shouldBe 17
            (parts.first().center.y > 1.2f) shouldBe true
            parts.subList(1, 5).all { abs(it.center.x) > .55f } shouldBe true
            val tips = parts.filter { it.identity?.endsWith(":tip") == true }
            tips.size shouldBe 6
            tips.all { part ->
                val tip = part.rotation.transform(Vector3f(0f, 0f, part.scale.z * .5f)).add(part.center)
                abs(hypot(tip.x, tip.z) - radius) < .001
            } shouldBe true
        }
    }

    "secondary singularity starts fully charged and collapses without reopening" {
        fun mark(age: Int, animationAge: Int) = staffDisplayParts(
            StaffSpell.MARK, age, 20, 0.0, 4.5, impact = true, secondary = true,
            animationAgeTicks = animationAge,
        )
        fun cloudRadius(parts: List<StaffDisplayPart>) = parts.drop(7).maxOf {
            hypot(it.center.x.toDouble(), it.center.z.toDouble())
        }

        val full = mark(age = 0, animationAge = STAFF_BLACK_HOLE_TICKS)
        val sameCharge = staffDisplayParts(StaffSpell.MARK, STAFF_BLACK_HOLE_TICKS, STAFF_BLACK_HOLE_TICKS,
            0.0, 4.5, impact = false, secondary = true)
        full.size shouldBe 35
        full.zip(sameCharge).forEach { (impactPart, chargePart) ->
            impactPart.center shouldBe chargePart.center
            impactPart.scale shouldBe chargePart.scale
            impactPart.rotation shouldBe chargePart.rotation
        }

        val radii = (0..18 step 2).map { age -> cloudRadius(mark(age, 24)) }
        radii.zipWithNext().all { (before, after) -> after <= before } shouldBe true
        (radii.last() < radii.first() * 0.30) shouldBe true
    }

    "grove fields close at contact and wither on their own ground-field clock" {
        val radius = 4.5
        fun field(age: Int, secondary: Boolean) = staffArsenalParts(StaffSpell.NOVA, age, 90, 18.0, radius,
            false, secondary, StaffCastInput.of(secondary, false), 1.0)
        fun volume(parts: List<StaffDisplayPart>) = parts.sumOf { (it.scale.x * it.scale.y * it.scale.z).toDouble() }

        // The attack controller outlives the 26-tick ground field to retain accepted victim wraps.
        listOf(false, true).forEach { secondary ->
            val contact = field(14, secondary)
            val ids = contact.map { it.identity }
            (contact.size in 1..StaffSpellDisplayEffects.MAX_PARTS * 2) shouldBe true
            contact.mapNotNull { it.identity }.distinct().size shouldBe contact.size
            contact.count { it.identity?.endsWith(":hook:1") == true } shouldBe if (secondary) 8 else 7
            contact.none { it.identity?.startsWith("root:wrap:") == true } shouldBe true
            listOf(0, 8, 20, 24, 25).forEach { age -> field(age, secondary).map { it.identity } shouldBe ids }
            (volume(field(0, secondary)) < volume(field(8, secondary))) shouldBe true
            (volume(field(8, secondary)) < volume(contact)) shouldBe true
            // The fan's barbs curl back after the front stops. The grounded stems stay planted.
            val settled = field(18, secondary)
            field(20, secondary) shouldBe settled
            if (secondary) settled shouldBe contact else {
                settled.filterNot { ":hook:" in it.identity.orEmpty() } shouldBe
                    contact.filterNot { ":hook:" in it.identity.orEmpty() }
                settled.zip(contact).filter { (tip, _) -> tip.identity?.endsWith(":hook:1") == true }
                    .all { (tip, straight) -> tip.center.y < straight.center.y } shouldBe true
            }
            field(24, secondary).zip(contact).all { (fading, grown) -> fading.scale.x < grown.scale.x } shouldBe true
            (field(25, secondary).maxOf { it.scale.x } < contact.maxOf { it.scale.x } * .1f) shouldBe true
            field(26, secondary) shouldBe emptyList()
            field(44, secondary) shouldBe emptyList()
        }

        fun tips(age: Int) = field(age, true).filter { it.identity?.endsWith(":hook:1") == true }
        // Eight ticks of perimeter warning precede the inward close and contact at tick fourteen.
        tips(8).all { hypot(it.center.x.toDouble(), it.center.z.toDouble()) > radius * .5 } shouldBe true
        val closed = tips(14)
        closed.all { hypot(it.center.x.toDouble(), it.center.z.toDouble()) in .45..1.85 } shouldBe true
        (closed.maxOf { it.center.y } - closed.minOf { it.center.y } > .95f) shouldBe true
        fun pollen(age: Int) = staffArsenalParticles(StaffSpell.NOVA, age, 90, radius, true, 1.0)
        listOf(2, 8).forEach { age -> pollen(age).size shouldBe 8 }
        pollen(14).groupingBy { it.particle }.eachCount() shouldBe mapOf(
            Particle.DUST_COLOR_TRANSITION to 8, Particle.HAPPY_VILLAGER to 8, Particle.CRIT to 8)
        pollen(1) shouldBe emptyList()
        pollen(15) shouldBe emptyList()
        (pollen(14).maxOf { hypot(it.offset.x, it.offset.z) } <
            pollen(8).maxOf { hypot(it.offset.x, it.offset.z) }) shouldBe true
    }

    "lunar crescents leave a stable afterimage and shatter inside the tick sixteen damage footprint" {
        fun frame(age: Int, secondary: Boolean, charge: Double): List<StaffDisplayPart> {
            val radius = 2.2 + charge
            return staffArsenalParts(StaffSpell.LUNAR, age, 40, 0.0, radius,
                false, secondary, StaffCastInput.of(secondary, false), charge)
        }
        fun radialBounds(parts: List<StaffDisplayPart>) = parts.maxOf { part ->
            listOf(-0.5f, 0.5f).maxOf { x -> listOf(-0.5f, 0.5f).maxOf { y ->
                listOf(-0.5f, 0.5f).maxOf { z ->
                    val corner = part.rotation.transform(Vector3f(x * part.scale.x, y * part.scale.y, z * part.scale.z))
                        .add(part.center)
                    hypot(corner.x.toDouble(), corner.z.toDouble())
                }
            } }
        }

        listOf(0.0, 1.0).forEach { charge ->
            listOf(false, true).forEach { secondary ->
                val start = frame(0, secondary, charge)
                val sweep = frame(8, secondary, charge)
                val contact = frame(16, secondary, charge)
                val settle = frame(24, secondary, charge)
                val ids = contact.map { it.identity }
                contact.size shouldBe 48
                start.map { it.identity } shouldBe ids
                sweep.map { it.identity } shouldBe ids
                settle.map { it.identity } shouldBe ids
                contact.mapNotNull { it.identity }.distinct().size shouldBe 48
                contact.count { it.identity?.startsWith("moon:shard:") == true } shouldBe 14
                (radialBounds(contact) <= 2.2 + charge + .7 + .04) shouldBe true

                if (secondary) {
                    val oldSweepDepth = maxOf(
                        kotlin.math.abs(sweep.single { it.identity == "moon:0:8" }.center.z),
                        kotlin.math.abs(sweep.single { it.identity == "moon:1:8" }.center.z),
                    )
                    val contactDepth = maxOf(
                        kotlin.math.abs(contact.single { it.identity == "moon:0:8" }.center.z),
                        kotlin.math.abs(contact.single { it.identity == "moon:1:8" }.center.z),
                    )
                    (oldSweepDepth > 0.5f && contactDepth < .01f) shouldBe true
                } else {
                    val echoesAtContact = contact.filter { it.identity?.startsWith("moon:echo:") == true }
                    val echoesAfterSettle = settle.filter { it.identity?.startsWith("moon:echo:") == true }
                    (echoesAtContact.maxOf { it.scale.x } > echoesAfterSettle.maxOf { it.scale.x }) shouldBe true
                }
                val shards = staffArsenalParticles(StaffSpell.LUNAR, 16, 40,
                    2.2 + charge, secondary, charge)
                // The secondary stops replenishing its intact crescents on contact; only the 14 shards remain.
                shards.size shouldBe if (secondary) 14 else 30
                (shards.maxOf { hypot(it.offset.x, it.offset.z) } <= 2.9 + charge + .04) shouldBe true
            }
        }
    }

    "lunar and prism sequences retain identities and shrink before cleanup" {
        listOf(StaffSpell.LUNAR, StaffSpell.PRISM).forEach { spell ->
            fun frame(age: Int) = staffArsenalParts(spell, age, 40, 8.0, 3.0,
                false, false, StaffCastInput.PRIMARY)
            val steady = frame(20)
            val dissolve = frame(36)
            val expired = frame(38)
            (steady.size in 1..48) shouldBe true
            dissolve.map { it.identity } shouldBe steady.map { it.identity }
            expired.map { it.identity } shouldBe steady.map { it.identity }
            (dissolve.maxOf { it.scale.x } < steady.maxOf { it.scale.x }) shouldBe true
            (expired.maxOf { it.scale.x } <= 0.001f) shouldBe true
        }
    }
})
