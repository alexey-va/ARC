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
        frames.forEach { parts -> parts.map { it.identity } shouldBe strike.map { it.identity } }
        staffFaultWarningParts(12, 4.5).isEmpty() shouldBe true
        staffFaultWarningParts(0, Double.NaN).isEmpty() shouldBe true
    }

    "storm spokes follow the contact front and the broken rim cannot bridge cover" {
        val limits = List(STAFF_STORM_NOVA_RAY_COUNT) { 8.0 }
        val early = staffStormNovaParts(6, 8.0, limits)
        val middle = staffStormNovaParts(8, 8.0, limits)
        val late = staffStormNovaParts(10, 8.0, limits)
        middle.size shouldBe 42
        early.map { it.identity } shouldBe late.map { it.identity }
        middle.count { it.identity!!.endsWith(":rim") && it.visible } shouldBe 7
        late.none { it.identity!!.endsWith(":rim") && it.visible } shouldBe true
        fun firstTip(parts: List<StaffDisplayPart>) = endpoint(parts.single { it.identity == "chain:nova:0:tip" })
        (abs(firstTip(early).x - 1.6f) < .001f) shouldBe true
        (abs(firstTip(middle).x - 3.2f) < .001f) shouldBe true

        val covered = staffStormNovaParts(8, 8.0, limits.mapIndexed { i, r -> if (i == 0) .85 else r })
        (abs(firstTip(covered).x - .85f) < .001f) shouldBe true
        covered.filter { it.identity!!.endsWith(":rim") && !it.visible }.map { it.identity } shouldBe
            listOf("chain:nova:0:rim", "chain:nova:6:rim")
        staffStormNovaParts(8, 8.0, limits.drop(1)).isEmpty() shouldBe true
        staffStormNovaParts(16, 8.0, limits).isEmpty() shouldBe true
    }
})
