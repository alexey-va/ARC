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

    test("the model sole touches the crown at every tier when the head pitches, turns or crouches") {
        val localSole = mapOf(BackpackDesign.BEAR to -0.23765625f / 1.17f,
            BackpackDesign.CAT to -0.406209375f / 1.3f, BackpackDesign.PUMPKIN to -0.4671875f / 1.3f,
            BackpackDesign.GOTHIC to -0.456833998f / 0.884f)
        for ((design, bottom) in localSole) for (tier in BackpackTier.entries) for (crouch in listOf(false, true)) {
            val pose = WornPose(tier, 70f, 35f, if (crouch) 1.5f else 1.8f, 1f, crouch)
            val transform = BackpackKind(design, tier).wearTransform(BackpackPosition.HEAD, pose)
            val sole = Vector3f(0f, bottom, 0f).mul(transform.scale).rotate(transform.leftRotation)
                .add(transform.translation).add(0f, pose.height, 0f)
            val crown = Vector3f(0f, 0.498046875f, 0f).rotateX(Math.toRadians(35.0).toFloat())
                .rotateY(Math.toRadians(-70.0).toFloat()).add(0f, if (crouch) 1.03609375f else 1.4071875f, 0f)
            (sole.distance(crown) < 0.00001f) shouldBe true
        }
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
