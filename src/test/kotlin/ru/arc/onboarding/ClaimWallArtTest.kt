package ru.arc.onboarding

import io.kotest.core.spec.style.StringSpec
import io.kotest.matchers.shouldBe
import org.joml.Vector3f
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin

class ClaimWallArtTest : StringSpec({
    val flags = listOf(false, true)

    "the one-space background covers the full edge from the grid up on either side of both axes" {
        for (alongX in flags) for (positive in flags) for (detailed in flags) {
            val edge = GuideEdge(-32, -16, alongX)
            val span = claimWallSpan(edge, false, positive, detailed, false, false)
            val face = span.first()
            val side = if (positive) 1f else -1f
            val expectedNormal = if (alongX) Vector3f(0f, 0f, side) else Vector3f(side, 0f, 0f)
            for (p in span) {
                val normal = p.transform.leftRotation.transform(Vector3f(0f, 0f, 1f))
                (normal.distance(expectedNormal) < .00001f) shouldBe true
                val depth = if (alongX) p.z - edge.z else p.x - edge.x
                (depth * side >= 0.0) shouldBe true
                p.checkCentre()
            }
            val corners = listOf(face.vertex(-.05f, 0f), face.vertex(.075f, .25f))
            val along = corners.map { if (alongX) it.x else it.z }.sorted()
            val start = if (alongX) edge.x else edge.z
            (abs(along.first() - start) < .00001f) shouldBe true
            (abs(along.last() - start - 16f) < .00001f) shouldBe true
            (abs(corners.first().y) < .00001f) shouldBe true
            (abs(corners.last().y - 3.10f) < .00001f) shouldBe true
        }
    }

    "a straight join has neither a post nor a bracket and distant edges keep only tint and two rails" {
        for (red in flags) for (detailed in flags) {
            fun span(start: Boolean, end: Boolean) =
                claimWallSpan(GuideEdge(0, 0, true), red, true, detailed, start, end)
            val straight = span(false, false)
            if (detailed) {
                (straight.size in 15..24) shouldBe true
                straight.first().rgb shouldBe if (red) 0xff443b else 0x17ea95
                straight.count { it.alpha == 201 } shouldBe 7
            } else {
                straight.size shouldBe 3
                straight.count { it.alpha == 255 && it.transform.scale.y * .25f >= .24f } shouldBe 2
            }
            straight.all { it.x in .5..15.5 && !it.pulse } shouldBe true
            val extras = if (detailed) 5 else 1
            span(true, false).count { it.x < .5 } shouldBe extras
            span(false, true).count { it.x > 15.5 } shouldBe extras
            span(true, true).size shouldBe straight.size + 2 * extras
        }
    }

    "red warning stripes keep the same world slope when crossing the boundary" {
        for (alongX in flags) for (positive in flags) {
            val edge = GuideEdge(0, 0, alongX)
            val stripes = claimWallSpan(edge, true, positive, true, false, false).filter { it.rgb == 0xff6457 }
            stripes.size shouldBe 5
            for (stripe in stripes) {
                stripe.checkCentre()
                val bottom = stripe.vertex(.0125f, 0f)
                val top = stripe.vertex(.0125f, .25f)
                val run = if (alongX) top.x - bottom.x else top.z - bottom.z
                (abs(run - 3.55 * sin(PI / 5)) < .00001) shouldBe true
                (bottom.y > 0f && top.y < 3.1f) shouldBe true
            }
        }
    }

    "the jewel pulses around a fixed centre without changing part identity or animating distant ornaments" {
        for (red in flags) for (detailed in flags) for (diagonal in listOf(-3, -1, 1, 3)) {
            val yaw = diagonal * PI / 4
            val rest = claimWallJewel(-16, 32, red, yaw, detailed, false)
            val peak = claimWallJewel(-16, 32, red, yaw, detailed, true)
            peak.size shouldBe rest.size
            rest.count { it.pulse } shouldBe if (!detailed) 0 else if (red) 4 else 5
            for ((before, after) in rest.zip(peak)) {
                before.copy(transform = after.transform) shouldBe after
                before.checkCentre()
                after.checkCentre()
                val depth = -(before.x + 16) * sin(yaw) + (before.z - 32) * cos(yaw)
                (depth > 0) shouldBe true
                if (before.pulse) {
                    (after.transform.scale.x > before.transform.scale.x) shouldBe true
                    (after.transform.scale.y > before.transform.scale.y) shouldBe true
                } else {
                    after.transform shouldBe before.transform
                }
            }
        }
    }
})

private fun WallPanel.vertex(u: Float, v: Float): Vector3f = with(transform) {
    val scaled = rightRotation.transform(Vector3f(u, v, 0f)).mul(scale)
    leftRotation.transform(scaled).add(translation).add(x.toFloat(), y.toFloat(), z.toFloat())
}

private fun WallPanel.checkCentre() {
    val centre = vertex(.0125f, .125f)
    (centre.distance(Vector3f(x.toFloat(), y.toFloat(), z.toFloat())) < .00001f) shouldBe true
}
