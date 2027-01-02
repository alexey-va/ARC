package ru.arc.backpacks

import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.doubles.plusOrMinus
import io.kotest.matchers.shouldBe
import io.mockk.every
import io.mockk.mockk
import io.mockk.mockkObject
import io.mockk.verify
import org.bukkit.Location
import org.bukkit.entity.Horse
import org.bukkit.entity.Player
import org.joml.Quaternionf
import org.joml.Vector3f
import ru.arc.cosmetics.WardrobeVisibility
import java.util.UUID
import kotlin.math.abs

class BackpackMotionTest : FunSpec({
    fun actor(id: Long): Player = mockk {
        every { uniqueId } returns UUID(0, id)
        every { height } returns 1.8
    }

    test("a stationary torso ignores independent glances while a head mount follows both axes") {
        val wearer = actor(1)
        every { wearer.bodyYaw } returns 0f
        val look = Location(null, 0.0, 0.0, 0.0)
        every { wearer.location } returns look
        fun pose(position: BackpackPosition) =
            wornPose(wearer, position, BackpackTier.ONE, 1f, false, null, null)
        val still = pose(BackpackPosition.BACK)
        for (yaw in listOf(-50f, 0f, 50f)) for (pitch in listOf(-90f, 0f, 90f)) {
            look.yaw = yaw
            look.pitch = pitch
            pose(BackpackPosition.BACK) shouldBe still
            pose(BackpackPosition.FRONT) shouldBe still
            pose(BackpackPosition.HEAD) shouldBe still.copy(yaw = yaw, pitch = pitch)
        }
        val carrier = actor(2)
        every { carrier.bodyYaw } returns 30f
        wornPose(wearer, BackpackPosition.BACK, BackpackTier.ONE, 1f, false, carrier, still).yaw shouldBe 30f
        val horse = mockk<Horse> { every { bodyYaw } returns 45f }
        wornPose(wearer, BackpackPosition.FRONT, BackpackTier.ONE, 1f, false, horse, still).yaw shouldBe 45f
        wornPose(wearer, BackpackPosition.HEAD, BackpackTier.ONE, 1f, false, horse, still).yaw shouldBe look.yaw
    }

    test("a reversal takes one sample, the yaw seam stays continuous and small drift accumulates") {
        val wearer = actor(1)
        fun turn(yaw: Float, previous: WornPose?): WornPose {
            every { wearer.bodyYaw } returns yaw
            return wornPose(wearer, BackpackPosition.BACK, BackpackTier.THREE, 1f, false, null, previous)
        }
        val first = turn(179f, null)
        first.interpolationFrom(null) shouldBe 0
        val across = turn(-179f, first)
        across.yaw shouldBe 181f
        across.interpolationFrom(first) shouldBe 1
        val stable = turn(-178.8f, across)
        stable shouldBe across
        (turn(-178.5f, stable).yaw > stable.yaw) shouldBe true
        val reverse = turn(1f, across)
        abs(reverse.yaw - across.yaw) shouldBe 180f
        reverse.interpolationFrom(across) shouldBe 0
        turn(7f, reverse).interpolationFrom(reverse) shouldBe 1
        first.copy(height = 1.5f, sneaking = true).interpolationFrom(first) shouldBe 1
        first.copy(height = .6f).interpolationFrom(first) shouldBe 0
    }

    test("strafe, retreat, blocking, swing and teleport use the torso instead of the camera") {
        val torso = BackpackTorso()
        var tick = 0
        fun sample(x: Double, z: Double, head: Float = 0f, paper: Float = 0f, blocking: Boolean = false) =
            torso.sample(Location(null, x, 0.0, z, head, 0f), paper, blocking, tick++)
        sample(0.0, 0.0) shouldBe 0f
        sample(0.0, -.2) shouldBe 0f
        sample(.01, -.2) shouldBe 0f
        sample(.21, -.2).toDouble() shouldBe (-27.0 plusOrMinus .001)
        sample(.41, -.2).toDouble() shouldBe (-45.9 plusOrMinus .001)
        sample(.61, -.2) shouldBe -50f
        sample(.61, -.2, head = -10f) shouldBe -50f
        sample(.61, -.2, blocking = true) shouldBe -15f
        torso.swing(tick)
        repeat(6) { sample(.61, -.2) }
        (abs(sample(.61, -.2)) < 2f) shouldBe true
        torso.reset()
        sample(40.0, 90.0, head = 179f, paper = 179f) shouldBe 179f
        (abs(sample(40.0, 89.8, head = -179f, paper = 179f)) > 178f) shouldBe true
    }

    test("turning a large pack keeps its private shape compact and its public size intact") {
        for (design in BackpackDesign.entries) for (tier in BackpackTier.entries) {
            val kind = BackpackKind(design, tier)
            for (position in listOf(BackpackPosition.BACK, BackpackPosition.FRONT)) for (crouch in listOf(false, true)) {
                val pose = WornPose(tier, 127f, 0f, if (crouch) 1.5f else 1.8f, 1f, crouch)
                val shared = kind.wearTransform(position, pose)
                val own = kind.wearTransform(position, pose, selfView = true)
                own.leftRotation shouldBe shared.leftRotation
                (abs(own.scale.x / shared.scale.x - .8f) < .00001f) shouldBe true
                val local = Vector3f(own.translation).rotateY(Math.toRadians(127.0).toFloat())
                (abs(local.x) < .00001f) shouldBe true
                (local.z < 0f) shouldBe (position == BackpackPosition.BACK)
            }
        }
    }

    test("the nearest straps stay behind the wearer through a full interpolated turn in both directions") {
        // Front edges from the ItemsAdder meshes, in model units after the native item Y flip.
        val tips = mapOf(
            BackpackDesign.BEAR to Vector3f(2.5f, 5.999f, -4.1635f),
            BackpackDesign.CAT to Vector3f(2.5f, 3.5005f, 3.75f),
            BackpackDesign.PUMPKIN to Vector3f(2.5f, 1.58579f, 4.9f),
            BackpackDesign.GOTHIC to Vector3f(2.5f, 1.58579f, 5.4f),
            BackpackDesign.COTTAGE to Vector3f(3.805f, -3.3f, 5.235f),
            BackpackDesign.PIZZA to Vector3f(4f, 3.25f, 6.25f),
        )
        for ((design, tip) in tips) for (tier in BackpackTier.entries) for (crouch in listOf(false, true)) {
            val kind = BackpackKind(design, tier)
            val pose = WornPose(tier, 0f, 0f, if (crouch) 1.5f else 1.8f, 1f, crouch)
            val start = kind.wearTransform(BackpackPosition.BACK, pose, selfView = true)
            for (yaw in listOf(-50f, 50f)) {
                val turned = pose.copy(yaw = yaw)
                turned.interpolationFrom(pose) shouldBe 1
                val end = kind.wearTransform(BackpackPosition.BACK, turned, selfView = true)
                // Minecraft lerps the pivot along a straight line and slerps rotation independently.
                for (step in 0..10) {
                    val u = step / 10f
                    val offset = Vector3f(start.translation).lerp(end.translation, u)
                    val rotation = Quaternionf(start.leftRotation).slerp(end.leftRotation, u)
                    val edge = Vector3f(tip).mul(start.scale.x / 16f).rotate(rotation).add(offset)
                        .rotateY(Math.toRadians((yaw * u).toDouble()).toFloat())
                    (edge.z < -.025f) shouldBe true
                }
            }
        }
    }

    test("the back priority survives a stationary pose and never hides another position") {
        val wearer = actor(1)
        val observer = actor(2)
        every { wearer.isTrackedBy(observer) } returns true
        every { observer.canSee(wearer) } returns true
        mockkObject(WardrobeVisibility) {
            var covered = true
            every { WardrobeVisibility.obscured(wearer) } answers { covered }
            every { WardrobeVisibility.hideOwn(wearer) } returns false
            every { WardrobeVisibility.hideOthers(observer) } returns false
            for (position in BackpackPosition.entries) {
                val gate = WornBackpackAudience(wearer, position)
                gate.refresh()
                gate.allows(wearer) shouldBe (position != BackpackPosition.BACK)
                gate.allows(observer) shouldBe (position != BackpackPosition.BACK)
                covered = false
                gate.refresh()
                gate.allows(observer) shouldBe true
                gate.allows(wearer) shouldBe true
                covered = true
            }
            verify(exactly = 2) { WardrobeVisibility.obscured(wearer) }
        }
    }

    test("owner, late viewer and carrier preferences are independent on an unchanged model") {
        val wearer = actor(1)
        val late = actor(2)
        val carrier = actor(3)
        val gate = WornBackpackAudience(wearer, BackpackPosition.BACK)
        mockkObject(WardrobeVisibility) {
            var hideOwn = true
            var hideOthers = false
            every { WardrobeVisibility.obscured(wearer) } returns false
            every { WardrobeVisibility.hideOwn(wearer) } answers { hideOwn }
            every { WardrobeVisibility.hideOthers(late) } answers { hideOthers }
            every { WardrobeVisibility.hideOthers(carrier) } answers { hideOthers }
            gate.refresh()
            gate.allows(wearer) shouldBe false
            gate.allows(late) shouldBe true
            gate.carriers = setOf(carrier.uniqueId)
            gate.allows(carrier) shouldBe false
            gate.allows(carrier, miniature = true) shouldBe true
            gate.allows(late, miniature = true) shouldBe false
            hideOwn = false
            hideOthers = true
            gate.allows(wearer) shouldBe true
            gate.allows(late) shouldBe false
            gate.allows(carrier, miniature = true) shouldBe false
            gate.carriers = emptySet()
            hideOthers = false
            gate.allows(carrier) shouldBe true
            gate.allows(carrier, miniature = true) shouldBe false
            verify(exactly = 0) { WardrobeVisibility.hideOthers(wearer) }
        }
    }

    test("a world-space tether never reveals an untracked or vanished wearer") {
        val wearer = actor(1)
        val observer = actor(2)
        val gate = WornBackpackAudience(wearer, BackpackPosition.TRAIL)
        mockkObject(WardrobeVisibility) {
            every { WardrobeVisibility.hideOwn(wearer) } returns false
            every { WardrobeVisibility.hideOthers(observer) } returns false
            every { wearer.isTrackedBy(observer) } returns false
            gate.allows(wearer) shouldBe true
            gate.allows(observer) shouldBe false
            every { wearer.isTrackedBy(observer) } returns true
            every { observer.canSee(wearer) } returns false
            gate.allows(observer) shouldBe false
            every { observer.canSee(wearer) } returns true
            gate.allows(observer) shouldBe true
            verify(exactly = 1) { WardrobeVisibility.hideOthers(observer) }
        }
    }
})
