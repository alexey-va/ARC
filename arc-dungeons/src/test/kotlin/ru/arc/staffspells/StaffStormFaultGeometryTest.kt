package ru.arc.staffspells

import io.kotest.core.spec.style.FreeSpec
import io.kotest.matchers.shouldBe
import org.joml.Vector3f
import kotlin.math.abs
import kotlin.math.hypot

class StaffStormFaultGeometryTest : FreeSpec({
    fun endpoint(part: StaffDisplayPart): Vector3f =
        part.rotation.transform(Vector3f(0f, 0f, .5f * part.scale.z)).add(part.center)

    "six fault seams converge on the cast point before the eruption" {
        val frames = (0..10 step 2).map { staffFaultWarningParts(it, 4.5) }
        val visible = frames.map { parts -> parts.count { it.visible } }
        (visible[0] < visible[1] && visible[1] < visible[2]) shouldBe true
        val strike = frames[4]
        strike.size shouldBe 30
        strike.all { it.visible } shouldBe true
        val tips = strike.filter { it.identity!!.endsWith(":4") }.map(::endpoint)
        tips.size shouldBe 6
        tips.all { hypot(it.x, it.z) < .001f } shouldBe true
        fun outer(part: StaffDisplayPart): Float {
            val start = part.rotation.transform(Vector3f(0f, 0f, -.5f * part.scale.z)).add(part.center)
            return hypot(start.x, start.z)
        }
        strike.filter { it.identity!!.endsWith(":0") }.all { abs(outer(it) - 4.5f) < .001f } shouldBe true
        val clipped = staffFaultWarningParts(8, 4.5, listOf(.8, 0.0, 7.0))
        (abs(outer(clipped.first()) - .8f) < .001f) shouldBe true
        clipped.take(5).all { hypot(it.center.x, it.center.z) < .8f } shouldBe true
        clipped.subList(5, 10).none { it.visible } shouldBe true
        (abs(outer(clipped[10]) - 4.5f) < .001f) shouldBe true
        frames.forEach { parts -> parts.map { it.identity } shouldBe strike.map { it.identity } }
        staffFaultWarningParts(12, 4.5).isEmpty() shouldBe true
        staffFaultWarningParts(0, Double.NaN).isEmpty() shouldBe true
    }

    "storm spokes follow the contact front and the broken rim cannot bridge cover" {
        val limits = List(STAFF_STORM_NOVA_RAY_COUNT) { 8.0 }
        val early = staffStormNovaParts(6, 8.0, limits)
        val middle = staffStormNovaParts(8, 8.0, limits)
        val late = staffStormNovaParts(10, 8.0, limits)
        middle.size shouldBe StaffSpellDisplayEffects.MAX_PARTS
        fun groundIds(parts: List<StaffDisplayPart>) =
            parts.mapNotNull { it.identity }.filterNot { it.contains(":leader:") }
        groundIds(early) shouldBe groundIds(late)
        middle.count { it.identity!!.endsWith(":rim") && it.visible } shouldBe 12
        fun firstTip(parts: List<StaffDisplayPart>) = endpoint(parts.single { it.identity == "chain:nova:0:tip" })
        (abs(firstTip(early).x - 1.6f) < .001f) shouldBe true
        (abs(firstTip(middle).x - 3.2f) < .001f) shouldBe true

        val covered = staffStormNovaParts(8, 8.0, limits.mapIndexed { i, r -> if (i == 0) .85 else r })
        (abs(firstTip(covered).x - .85f) < .001f) shouldBe true
        covered.filter { it.identity!!.endsWith(":rim") && !it.visible }.map { it.identity } shouldBe
            listOf("chain:nova:0:rim", "chain:nova:11:rim")
        staffStormNovaParts(8, 8.0, limits.drop(1)).isEmpty() shouldBe true
        staffStormNovaParts(16, 8.0, limits).isEmpty() shouldBe true
    }

    "the warning ring marks the full ground footprint before damage and leaders meet the actual strikes" {
        val radius = STAFF_STORM_NOVA_RADIUS
        val limits = List(STAFF_STORM_NOVA_RAY_COUNT) { radius }
        val first = staffStormNovaParts(0, radius, limits)
        val rim = first.filter { it.identity!!.endsWith(":rim") && it.visible }.map(::endpoint)
        rim.size shouldBe 12
        rim.all { abs(hypot(it.x, it.z) - radius) < .001 } shouldBe true
        staffStormNovaFrame(0, radius, limits).count {
            abs(hypot(it.offset.x, it.offset.z) - radius) < .001
        } shouldBe STAFF_STORM_NOVA_RAY_COUNT
        staffStormNovaFront(STAFF_STORM_NOVA_BUILDUP_TICKS, radius) shouldBe 0.0
        for (age in 0..STAFF_STORM_NOVA_END_TICK step 2) {
            val parts = staffStormNovaParts(age, radius, limits)
            (parts.size <= StaffSpellDisplayEffects.MAX_PARTS) shouldBe true
            parts.map { it.identity }.distinct().size shouldBe parts.size
            (staffStormNovaFrame(age, radius, limits).size <= 36) shouldBe true
            val strikes = staffStormNovaStrikes(age, radius, limits)
            if (strikes.isEmpty()) continue
            val before = staffStormNovaParts(age - 2, radius, limits)
            strikes.forEachIndexed { index, at ->
                val key = "chain:nova:leader:$age:$index"
                val base = parts.single { it.identity == "$key:base" }
                val contact = base.rotation.transform(Vector3f(0f, 0f, -.5f * base.scale.z)).add(base.center)
                (abs(contact.x - at.x) < .001 && abs(contact.z - at.z) < .001) shouldBe true
                (abs(at.length() - staffStormNovaFront(age, radius)) < .001) shouldBe true
                (endpoint(before.single { it.identity == "$key:tip" }).y < 1.5f) shouldBe true
                (endpoint(parts.single { it.identity == "$key:tip" }).y > 2.8f) shouldBe true
            }
        }
        staffStormNovaFrame(STAFF_STORM_NOVA_END_TICK + 2, radius, limits) shouldBe emptyList()
    }
})
