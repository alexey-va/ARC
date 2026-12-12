package ru.arc.backpacks

import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.shouldBe
import org.bukkit.Location
import org.joml.Vector3f
import kotlin.math.abs

class BackpackDisplaySizingTest : FunSpec({
    test("the placement hint clears the measured top of every model at every tier") {
        val tops = mapOf(BackpackDesign.BEAR to 0.916807384, BackpackDesign.CAT to 0.934334375,
            BackpackDesign.PUMPKIN to 0.889687500, BackpackDesign.GOTHIC to 0.913667996)
        for ((design, top) in tops) for (tier in BackpackTier.entries) {
            val clearance = BackpackKind(design, tier).groundHintY - top * tier.displayScale
            (abs(clearance - 0.14) < 0.000001) shouldBe true
        }
    }

    test("all four designs grow evenly in both torso positions and on the head") {
        val expected = mapOf(BackpackTier.ONE to 1f, BackpackTier.TWO to 1.15f, BackpackTier.THREE to 1.3f)
        for (design in BackpackDesign.entries) {
            for (position in listOf(BackpackPosition.BACK, BackpackPosition.FRONT, BackpackPosition.HEAD)) {
                val pose = WornPose(BackpackTier.ONE, 0f, 0f, 1.8f, 1f, false)
                val first = BackpackKind(design, BackpackTier.ONE).wearTransform(position, pose)
                for ((tier, multiplier) in expected) {
                    val current = BackpackKind(design, tier).wearTransform(position, pose.copy(tier = tier))
                    (abs(current.scale.x / first.scale.x - multiplier) < 0.00001f) shouldBe true
                    current.scale.y shouldBe current.scale.x
                    current.scale.z shouldBe current.scale.x
                    if (position == BackpackPosition.FRONT) (current.translation.z > 0) shouldBe true
                    if (position == BackpackPosition.BACK) (current.translation.z < 0) shouldBe true
                }
            }
        }
    }

    test("each headpiece rests on its own base through turns, pitch, scale and crouching") {
        val scales = mapOf(BackpackDesign.BEAR to .47f, BackpackDesign.CAT to .49f,
            BackpackDesign.PUMPKIN to .485f, BackpackDesign.GOTHIC to .64f)
        for (design in BackpackDesign.entries) for (tier in BackpackTier.entries) for (crouch in listOf(false, true)) {
            for (scale in listOf(.75f, 1f, 1.4f)) {
                val pose = WornPose(tier, 70f, 35f, (if (crouch) 1.5f else 1.8f) * scale, scale, crouch)
                val kind = BackpackKind(design, tier)
                val transform = kind.wearTransform(BackpackPosition.HEAD, pose)
                val sole = Vector3f(transform.translation).add(0f, pose.height, 0f)
                val crown = Vector3f(0f, .46f, 0f).rotateX(Math.toRadians(35.0).toFloat())
                    .rotateY(Math.toRadians(-70.0).toFloat()).add(0f, if (crouch) 1.03609375f else 1.4071875f, 0f).mul(scale)
                (sole.distance(crown) < .002f) shouldBe true
                val ratio = transform.scale.x / kind.wearTransform(BackpackPosition.BACK, pose).scale.x
                (abs(ratio - scales.getValue(design)) < .00001f) shouldBe true
                // After the client item flip, only the bear's decorated side points along +Z.
                val face = Vector3f(0f, 0f, if (design == BackpackDesign.BEAR) 1f else -1f).rotate(transform.leftRotation)
                val look = Vector3f(0f, 0f, 1f).rotateX(Math.toRadians(35.0).toFloat()).rotateY(Math.toRadians(-70.0).toFloat())
                (face.distance(look) < .00001f) shouldBe true
            }
        }
    }

    test("turns cross the yaw seam without a reverse spin or jumping through the torso") {
        followYaw(179f, -179f) shouldBe 181f
        followYaw(-179f, 179f) shouldBe -181f
        var yaw = followYaw(null, 0f)
        repeat(5) {
            val next = followYaw(yaw, 180f)
            (abs(next - yaw) <= 36f) shouldBe true
            yaw = next
        }
        abs(yaw) shouldBe 180f
    }

    test("the tether eases a sprint and settles without indefinitely resending tiny movements") {
        val start = Location(null, 0.0, 64.0, -1.7)
        var at = start
        for (tick in 1..16) {
            val feet = Location(null, 0.0, 64.0, tick * .28)
            val target = trailingPoint(feet, at, 1f)
            val next = pullToward(at, target)
            (next.z > at.z && next.z <= target.z && feet.z - next.z <= 1.901) shouldBe true
            at = next
        }
        val goal = trailingPoint(Location(null, 0.0, 64.0, 16 * .28), at, 1f)
        repeat(8) { at = pullToward(at, goal) }
        (at === goal) shouldBe true
        (pullToward(null, goal) === goal) shouldBe true
    }

    test("a trailing backpack keeps its world position on a turn and pulls up to the walking wearer") {
        val feet = Location(null, 0.0, 64.0, 0.0)
        val resting = trailingPoint(feet, null, 1f)
        (abs(resting.z + 1.7) < 0.00001) shouldBe true
        feet.yaw = 90f
        val turned = trailingPoint(feet, resting, 1f)
        turned.x shouldBe resting.x
        turned.z shouldBe resting.z
        feet.z = 2.0
        val pulled = trailingPoint(feet, turned, 1f)
        (abs(pulled.z - 0.3) < 0.00001) shouldBe true
    }
})
