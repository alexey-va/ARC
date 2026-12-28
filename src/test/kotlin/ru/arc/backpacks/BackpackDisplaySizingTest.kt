package ru.arc.backpacks

import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.shouldBe
import io.mockk.every
import io.mockk.mockk
import org.bukkit.Location
import org.bukkit.World
import org.bukkit.block.Block
import org.bukkit.util.BoundingBox
import org.bukkit.util.VoxelShape
import org.joml.Vector3f
import kotlin.math.abs

class BackpackDisplaySizingTest : FunSpec({
    test("each viewer gets a single evenly spaced hologram with their own actions and a literal name") {
        val json = net.kyori.adventure.text.serializer.gson.GsonComponentSerializer.gson()
        val label = BackpackDisplays.groundOwner("Shift")
        val name = json.serialize(label)
        name.contains("Shift") shouldBe true
        name.contains("arc.ui.control.") shouldBe false
        val admin = json.serialize(BackpackDisplays.adminHint(label)).split("\\n")
        admin.size shouldBe 2
        admin.last().contains("Shift") shouldBe true
        val collect = admin.first()
        collect.contains("забрать") shouldBe true
        collect.contains("arc.ui.control.shift") shouldBe true
        collect.contains("arc.ui.control.rmb") shouldBe true
        collect.contains("arc.ui.control.lmb") shouldBe false
        val lines = json.serialize(BackpackDisplays.ownerHint(label)).split("\\n")
        lines.size shouldBe 4
        lines[0].contains("arc.ui.control.rmb") shouldBe true
        lines[0].contains("открыть") shouldBe true
        lines[1].contains("arc.ui.control.lmb") shouldBe true
        lines[1].contains("настройки") shouldBe true
        lines[2].contains("arc.ui.control.shift") shouldBe true
        lines[2].contains("arc.ui.control.rmb") shouldBe true
        lines[2].contains("надеть") shouldBe true
        lines[3].contains("Shift") shouldBe true
        lines[3].contains("arc.ui.control.") shouldBe false
    }

    test("the four original packs stay close without pushing straps through the other side") {
        // Model units from the pivot to the backplate and the far end of each strap.
        val profile = mapOf(
            BackpackDesign.BEAR to (1.9375f to 4.1635f),
            BackpackDesign.CAT to (1f to 3.75f),
            BackpackDesign.PUMPKIN to (1.9f to 4.9f),
            BackpackDesign.GOTHIC to (1.9f to 5.4f),
        )
        for ((design, depths) in profile) for (tier in BackpackTier.entries) {
            val kind = BackpackKind(design, tier)
            val pose = WornPose(tier, 0f, 0f, 1.8f, 1f, false)
            for (position in listOf(BackpackPosition.BACK, BackpackPosition.FRONT)) {
                val transform = kind.wearTransform(position, pose)
                val pivot = abs(transform.translation.z)
                val unit = transform.scale.x / 16f
                val halfDepth = 2f * .9375f / 16f
                val gap = pivot - depths.first * unit - halfDepth
                // The tall gothic lid needs extra room behind the head.
                val limit = when (design) {
                    BackpackDesign.BEAR -> .045f
                    BackpackDesign.GOTHIC -> .135f
                    else -> .10f
                }
                (gap in 0f..limit) shouldBe true
                (pivot - depths.second * unit > -halfDepth) shouldBe true
            }
        }
    }

    test("the original chest accessories clear the floor when crouched") {
        // Lowest corners of the visible meshes after the client item flip, in model units.
        val corners = mapOf(
            BackpackDesign.BEAR to Vector3f(-2.665508f, -3.25f, 5.053763f),
            BackpackDesign.CAT to Vector3f(-2.5f, -4.9995f, -3f),
            BackpackDesign.PUMPKIN to Vector3f(-3f, -5.75f, -4.5f),
            BackpackDesign.GOTHIC to Vector3f(.781062f, -8.268485f, -2.725f),
        )
        for ((design, corner) in corners) for (tier in BackpackTier.entries) for (size in listOf(.4f, 1f)) {
            val pose = WornPose(tier, 0f, 0f, 1.5f * size, size, true)
            val front = BackpackKind(design, tier).wearTransform(BackpackPosition.FRONT, pose)
            val lowest = Vector3f(corner).mul(front.scale.x / 16f).rotate(front.leftRotation)
            ((lowest.y + front.translation.y + pose.height) / size > .018f) shouldBe true
        }
    }

    test("the lowest chest accessory clears the floor even when crouching at tier three") {
        for (size in listOf(.75f, 1f, 1.4f)) {
            val tier = BackpackTier.THREE
            val pose = WornPose(tier, 0f, 0f, 1.5f * size, size, true)
            val front = BackpackKind(BackpackDesign.COTTAGE, tier).wearTransform(BackpackPosition.FRONT, pose)
            // Lowest corner of the cottage doorstep in the model's fixed display frame.
            val corner = Vector3f(0f, 1.53f - 8f, 8f - 13.43f).mul(front.scale.x / 16f)
            val y = corner.rotate(front.leftRotation).y + front.translation.y + pose.height
            (y / size in 0.018f..0.03f) shouldBe true
        }
    }

    test("opening a stationary mimic raises the rope with its handle but keeps the same clearance") {
        for (tier in BackpackTier.entries) for (yaw in listOf(0f, 90f, -135f)) {
            val kind = BackpackKind(BackpackDesign.MIMIC, tier)
            val shut = kind.trailPose(yaw)
            val open = kind.trailPose(yaw, true)
            val scale = .875f * tier.displayScale / 16f
            val handle = Vector3f(0f, 12.225f, .54f).mul(scale).rotateY(Math.toRadians(-yaw.toDouble()).toFloat())
            (open.eyelet.distance(handle) < .00001f) shouldBe true
            (open.eyelet.y > shut.eyelet.y) shouldBe true
            open.height shouldBe shut.height
            open.halfX shouldBe shut.halfX
            open.halfZ shouldBe shut.halfZ
        }
    }

    test("Mimic bounds a hop and settles on the sole even when the owner stops midway") {
        var step = nextMimicStep(0, false)
        step shouldBe 0
        for (tick in 1..10) {
            step = nextMimicStep(step, tick < 4)
            (mimicLift(step) in 0.0..0.2) shouldBe true
            if (tick == 5) mimicLift(step) shouldBe .2
        }
        step shouldBe 0
        mimicLift(step) shouldBe 0.0
    }

    test("the placement hint clears the measured top of every model at every tier") {
        val tops = mapOf(BackpackDesign.BEAR to 0.916807384, BackpackDesign.CAT to 0.934334375,
            BackpackDesign.PUMPKIN to 0.889687500, BackpackDesign.GOTHIC to 0.913667996,
            BackpackDesign.LEATHER to .7109375, BackpackDesign.HIKER to .76904296875,
            BackpackDesign.EXPRESS to .7109375, BackpackDesign.PIZZA to .7109375,
            BackpackDesign.MIMIC to 0.685234375,
            BackpackDesign.AQUARIUM to 0.7,
            BackpackDesign.SNAIL to 0.70109375,
            BackpackDesign.MINECART to 0.6825,
            BackpackDesign.PORTAL to 0.70109375,
            BackpackDesign.COTTAGE to 0.70875,
            BackpackDesign.SCHOOL to 0.68359375,
            BackpackDesign.TACTICAL to 0.69671875,
            BackpackDesign.SUITCASE to 0.70546875,
            BackpackDesign.COSMOS to 0.695078125,
            BackpackDesign.GROCERIES to 0.707109375,
            BackpackDesign.CARRIER to 0.70109375,
            BackpackDesign.LUMBER to 0.69125,
            BackpackDesign.HARVEST to 0.697265625,
            BackpackDesign.ENCHANTER to 0.6715625,
            BackpackDesign.OUTBREAK to 0.69015625,
            BackpackDesign.WAYSTONE to 0.67921875,
            BackpackDesign.HIVE to 0.7021875,
            BackpackDesign.SAMOKAT to 0.681953125,
            BackpackDesign.WILDBERRIES to 0.68140625,
            BackpackDesign.OZON to 0.68796875,
            BackpackDesign.CDEK to 0.67921875,
            BackpackDesign.TAXI to 0.67484375,
            BackpackDesign.MEDIC to 0.646953125,
            BackpackDesign.IKEA to 0.65625,
            BackpackDesign.SHUTTLE to 0.65953125,
            BackpackDesign.PARCEL to 0.675390625,
            BackpackDesign.ADIDAS to 0.691796875,
            BackpackDesign.DODO to 0.66828125,
            BackpackDesign.POSTMAN to 0.648046875,
            BackpackDesign.ENDER_DELIVERY to 0.6978125,
            BackpackDesign.CREEPER_MARKET to 0.6846875,
            BackpackDesign.END_POST to 0.6890625,
        )
        tops.keys shouldBe BackpackDesign.entries.toSet()
        for ((design, top) in tops) for (tier in BackpackTier.entries) {
            val clearance = BackpackKind(design, tier).groundHintY - top * tier.displayScale
            (abs(clearance - 0.14) < 0.000001) shouldBe true
        }
    }

    test("all designs grow evenly up to tier three in both torso positions and on the head") {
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

    test("extra storage tiers keep the same fit as tier three for every model and pose") {
        for (design in BackpackDesign.entries) {
            val base = BackpackKind(design, BackpackTier.THREE)
            for (tier in listOf(BackpackTier.FOUR, BackpackTier.FIVE, BackpackTier.SIX)) {
                val kind = base.copy(tier = tier)
                tier.displayScale shouldBe base.tier.displayScale
                kind.groundHintY shouldBe base.groundHintY
                kind.trailPose(35f).eyelet shouldBe base.trailPose(35f).eyelet
                for (crouch in listOf(false, true)) {
                    val pose = WornPose(tier, 35f, -20f, if (crouch) 1.5f else 1.8f, 1f, crouch)
                    for (position in listOf(BackpackPosition.BACK, BackpackPosition.FRONT, BackpackPosition.HEAD)) {
                        val actual = kind.wearTransform(position, pose)
                        val expected = base.wearTransform(position, pose.copy(tier = base.tier))
                        actual.scale shouldBe expected.scale
                        actual.translation shouldBe expected.translation
                        actual.leftRotation shouldBe expected.leftRotation
                    }
                }
            }
        }
    }

    test("passenger torso turns with the mount, accounting for look limits and the yaw seam") {
        seatedBodyYaw(18f, 3f) shouldBe 3f
        seatedBodyYaw(50f, 0f) shouldBe 0f
        seatedBodyYaw(55f, 0f) shouldBe 11f
        seatedBodyYaw(90f, 0f) shouldBe 22f
        seatedBodyYaw(-90f, 0f) shouldBe -22f
        seatedBodyYaw(90f, 60f) shouldBe 60f
        Location.normalizeYaw(seatedBodyYaw(-179f, 179f)) shouldBe 179f
    }

    test("both the attachment offset and mesh follow the rider the carrier actually sees") {
        for (design in BackpackDesign.entries) for (tier in BackpackTier.entries) {
            val kind = BackpackKind(design, tier)
            for (position in listOf(BackpackPosition.BACK, BackpackPosition.FRONT, BackpackPosition.HEAD)) {
                for (scale in listOf(.25f, .4f, .75f, 1f, 1.5f)) for (crouch in listOf(false, true)) {
                    val pose = WornPose(tier, 123f, -39f, (if (crouch) 1.5f else 1.8f) * scale, scale, crouch)
                    val ratio = minOf(1f, .4f / scale)
                    val normal = kind.wearTransform(position, pose)
                    val small = kind.wearTransform(position, pose.forSeat())
                    (Vector3f(normal.scale).mul(ratio).distance(small.scale) < 1e-5f) shouldBe true
                    (Vector3f(normal.translation).mul(ratio).distance(small.translation) < 1e-5f) shouldBe true
                    small.leftRotation shouldBe normal.leftRotation
                    if (scale <= .4f) (pose === pose.forSeat()) shouldBe true
                }
            }
        }
    }

    test("each headpiece rests on its own base through turns, pitch, scale and crouching") {
        val scales = mapOf(BackpackDesign.BEAR to .47f, BackpackDesign.CAT to .49f,
            BackpackDesign.PUMPKIN to .485f, BackpackDesign.GOTHIC to .64f,
            BackpackDesign.LEATHER to .64f, BackpackDesign.HIKER to .60f,
            BackpackDesign.EXPRESS to .56f, BackpackDesign.PIZZA to .56f,
            BackpackDesign.MIMIC to 0.66f,
            BackpackDesign.AQUARIUM to 0.66f,
            BackpackDesign.SNAIL to 0.66f,
            BackpackDesign.MINECART to 0.66f,
            BackpackDesign.PORTAL to 0.66f,
            BackpackDesign.COTTAGE to 0.66f,
            BackpackDesign.SCHOOL to 0.66f,
            BackpackDesign.TACTICAL to 0.66f,
            BackpackDesign.SUITCASE to 0.66f,
            BackpackDesign.COSMOS to 0.66f,
            BackpackDesign.GROCERIES to 0.66f,
            BackpackDesign.CARRIER to 0.66f,
            BackpackDesign.LUMBER to 0.66f,
            BackpackDesign.HARVEST to 0.66f,
            BackpackDesign.ENCHANTER to 0.66f,
            BackpackDesign.OUTBREAK to 0.66f,
            BackpackDesign.WAYSTONE to 0.66f,
            BackpackDesign.HIVE to 0.63f,
            BackpackDesign.SAMOKAT to 0.66f,
            BackpackDesign.WILDBERRIES to 0.66f,
            BackpackDesign.OZON to 0.66f,
            BackpackDesign.CDEK to 0.66f,
            BackpackDesign.TAXI to 0.66f,
            BackpackDesign.MEDIC to 0.66f,
            BackpackDesign.IKEA to 0.66f,
            BackpackDesign.SHUTTLE to 0.66f,
            BackpackDesign.PARCEL to 0.66f,
            BackpackDesign.ADIDAS to 0.66f,
            BackpackDesign.DODO to 0.66f,
            BackpackDesign.POSTMAN to 0.66f,
            BackpackDesign.ENDER_DELIVERY to 0.66f,
            BackpackDesign.CREEPER_MARKET to 0.66f,
            BackpackDesign.END_POST to 0.66f,
        )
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

    test("tether follows each strapless mesh through turns and tier changes") {
        for (design in BackpackDesign.entries) for (tier in BackpackTier.entries) {
            val kind = BackpackKind(design, tier)
            val straight = kind.trailPose(0f)
            val turn = kind.trailPose(90f)
            (abs(turn.halfX - straight.halfZ) < .00001) shouldBe true
            (abs(turn.halfZ - straight.halfX) < .00001) shouldBe true
            (straight.eyelet.y > 0 && straight.eyelet.y < straight.height) shouldBe true
            (straight.eyelet.z > 0 && straight.eyelet.z <= straight.halfZ + .00001) shouldBe true
            (turn.eyelet.distance(Vector3f(-straight.eyelet.z, straight.eyelet.y, 0f)) < .00001f) shouldBe true
            (kind.trailPose(-180f).eyelet.distance(kind.trailPose(180f).eyelet) < .00001f) shouldBe true
            if (design == BackpackDesign.GOTHIC) {
                val scale = tier.displayScale
                (abs(straight.height - .388538 * scale) < .00001) shouldBe true
                (abs(straight.halfX - .437261 * scale) < .00001) shouldBe true
                (abs(straight.eyelet.y - .1964f * scale) < .00001f) shouldBe true
            }
        }
    }

    test("the leather handle and the bedroll stay at the tow end of the flat packs") {
        for (tier in BackpackTier.entries) {
            val scale = .875f * tier.displayScale / 16f
            val leather = BackpackKind(BackpackDesign.LEATHER, tier).trailPose(0f)
            val hiker = BackpackKind(BackpackDesign.HIKER, tier).trailPose(0f)
            (leather.eyelet.distance(Vector3f(0f, 1.75f, 6.25f).mul(scale)) < .00001f) shouldBe true
            (hiker.eyelet.distance(Vector3f(0f, 2.5f, 6.5f).mul(scale)) < .00001f) shouldBe true
            (abs(leather.height - 7.4375 * scale) < .00001) shouldBe true
            (abs(hiker.height - 7.0 * scale) < .00001) shouldBe true
        }
    }

    test("courier straps touch the torso and flat boxes tow from the top handle") {
        for (design in listOf(BackpackDesign.EXPRESS, BackpackDesign.PIZZA)) for (tier in BackpackTier.entries) {
            val kind = BackpackKind(design, tier)
            val pose = WornPose(tier, 0f, 0f, 1.8f, 1f, false)
            val back = kind.wearTransform(BackpackPosition.BACK, pose)
            val scale = back.scale.x / 16f
            (abs(back.translation.z + 6.25f * scale + .119f) < .00001f) shouldBe true
            val trail = kind.trailPose(0f)
            (trail.eyelet.distance(Vector3f(0f, 5f, 6.25f).mul(scale)) < .00001f) shouldBe true
            (abs(trail.height - 10.0 * scale) < .00001) shouldBe true
        }
    }

    test("the tether climbs only when the turned mesh reaches the next tread") {
        fun support(height: Double): Block {
            val box = BoundingBox(0.0, 0.0, 0.0, 1.0, height, 1.0)
            val shape = mockk<VoxelShape>()
            every { shape.boundingBoxes } returns listOf(box)
            every { shape.overlaps(any()) } answers { box.overlaps(firstArg<BoundingBox>()) }
            return mockk {
                every { isEmpty } returns false
                every { collisionShape } returns shape
            }
        }
        val world = mockk<World>()
        val air = mockk<Block> { every { isEmpty } returns true }
        val ground = support(1.0)
        val slab = support(.5)
        every { world.minHeight } returns -64
        every { world.maxHeight } returns 320
        every { world.isChunkLoaded(any<Int>(), any<Int>()) } returns true
        every { world.getBlockAt(any<Int>(), any<Int>(), any<Int>()) } answers {
            when {
                secondArg<Int>() == 63 -> ground
                secondArg<Int>() == 64 && thirdArg<Int>() >= 1 -> slab
                else -> air
            }
        }
        fun level(kind: BackpackKind, z: Double, yaw: Float = 0f) =
            BackpackDisplays.trailFloor(Location(world, .5, 64.0, z), 64.0, kind.trailPose(yaw))?.y

        for (design in BackpackDesign.entries) for (tier in BackpackTier.entries) {
            val kind = BackpackKind(design, tier)
            val edge = 1.0 - kind.trailPose(0f).halfZ
            level(kind, edge - .01) shouldBe 64.0
            level(kind, edge + .01) shouldBe 64.5
            level(kind, 1.25) shouldBe 64.5
        }
        val gothic = BackpackKind(BackpackDesign.GOTHIC, BackpackTier.ONE)
        level(gothic, .67) shouldBe 64.0
        level(gothic, .67, 90f) shouldBe 64.5
        every { world.isChunkLoaded(any<Int>(), any<Int>()) } returns false
        level(gothic, .67) shouldBe null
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
