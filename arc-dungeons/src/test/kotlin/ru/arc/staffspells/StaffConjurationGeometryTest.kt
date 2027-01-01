package ru.arc.staffspells

import io.kotest.core.spec.style.FreeSpec
import io.kotest.matchers.shouldBe
import org.joml.Matrix4f
import org.joml.Vector3f
import kotlin.math.PI

class StaffConjurationGeometryTest : FreeSpec({
    "FAULT Q exposes five charged tips on the same angled footprint from admission to recast" {
        val yaw = PI / 5
        val first = staffFaultBarrierParts(0, yaw)
        val settled = staffFaultBarrierParts(12, yaw)
        val forward = Vector3f(kotlin.math.sin(yaw).toFloat(), 0f, kotlin.math.cos(yaw).toFloat())
        val across = Vector3f(forward.z, 0f, -forward.x)
        val seam = settled.filter { it.identity!!.startsWith("fault:q:seam:") }
        val tips = settled.filter { it.identity!!.endsWith(":tip") && it.identity.contains(":tooth:") }
        (seam.first().center.dot(across) < -1.7f && seam.last().center.dot(across) > 1.7f) shouldBe true
        tips.size shouldBe 5
        tips.all { it.center.dot(forward) > .85f } shouldBe true
        (tips.maxOf { it.center.y } > 2.45f && tips[2].center.y < 1.1f) shouldBe true
        (first.filterNot { it.identity == "fault:q:veil" }.maxOf { it.center.y } < 1f) shouldBe true
        val veil = settled.single { it.identity == "fault:q:veil" }
        veil.visible shouldBe true
        veil.scale.x shouldBe 4.4f
        veil.scale.y shouldBe 2.8f
        veil.center.y shouldBe 1.4f
        val ids = first.mapNotNull { it.identity }
        (ids.distinct().size == first.size && first.size <= 48) shouldBe true
        val breakFrame = staffFaultBarrierShatterParts(0, yaw)
        breakFrame.single { it.identity == veil.identity }.visible shouldBe false
        settled.map { it.identity } shouldBe ids
        breakFrame.map { it.identity } shouldBe ids
        val launched = staffFaultBarrierShatterParts(5, yaw)
        launched.map { it.identity } shouldBe ids
        for (i in 0..4) {
            val name = "fault:q:tooth:$i:tip"
            val rest = settled.single { it.identity == name }
            val release = breakFrame.single { it.identity == name }
            val shot = launched.single { it.identity == name }
            (rest.center.distance(release.center) < .001f) shouldBe true
            (Vector3f(shot.center).sub(release.center).dot(forward) > 1.2f) shouldBe true
            (shot.scale.x < release.scale.x) shouldBe true
        }
        (first + settled + breakFrame + launched).all { part ->
            Matrix4f().translationRotateScale(part.center, part.rotation, part.scale).get(FloatArray(16)).all(Float::isFinite) &&
                part.scale.x > 0 && part.scale.y > 0 && part.scale.z > 0
        } shouldBe true
    }

    "FROST Q opens the shell on impact and leaves the snowflake after the ice clears" {
        fun pose(age: Int, group: String) = staffFrostThawParts(age).filter {
            it.identity!!.startsWith("frost:q:$group:") && it.visible
        }
        pose(0, "shell").size shouldBe 8
        pose(0, "shard").size shouldBe 0
        val burst = pose(4, "shard")
        burst.size shouldBe 8
        (burst.maxOf { it.center.y } > 2.1f) shouldBe true
        (pose(4, "shell").maxOf { it.center.x } > 1.8f) shouldBe true
        pose(10, "shell").size shouldBe 0
        pose(14, "shard").size shouldBe 0
        pose(14, "rime").size shouldBe 6
        (pose(14, "rime").first().scale.z < pose(4, "rime").first().scale.z) shouldBe true
    }

    "radial conjurations surround their anchors instead of rotating their centers into one column" {
        listOf(staffFrostThawParts(7), staffNovaSeedParts(12), staffRequiemImpactParts(5)).forEach { parts ->
            (parts.minOf { it.center.x } < -0.3f && parts.maxOf { it.center.x } > 0.3f) shouldBe true
            (parts.minOf { it.center.z } < -0.3f && parts.maxOf { it.center.z } > 0.3f) shouldBe true
        }
        val target = org.bukkit.util.Vector(1.0, 0.2, -3.0)
        val along = Vector3f(1f, 0f, -3f).normalize()
        val across = Vector3f(-along.z, 0f, along.x)
        val tight = staffMarkTetherParts(0, target)
        val snapped = staffMarkTetherBreakParts(4, target, 0)
        repeat(2) { band ->
            fun ring(parts: List<StaffDisplayPart>) = parts.filter { it.identity!!.startsWith("mark:q:ring:$band:") }
            val cuff = ring(tight)
            cuff.size shouldBe 8
            fun span(axis: Vector3f) = cuff.maxOf { it.center.dot(axis) } - cuff.minOf { it.center.dot(axis) }
            (span(along) > span(across) * 1.8f) shouldBe true
            val recoil = ring(snapped).map { it.center.dot(along) }.average() - cuff.map { it.center.dot(along) }.average()
            (recoil * (if (band == 0) -1 else 1) > .85) shouldBe true
        }
    }

    "TIDE capsule spirals up around an empty interior and drains from its last held pose" {
        val initial = staffTideCapsuleParts(0)
        initial.size shouldBe 48
        (initial.maxOf { it.center.y } < .42f) shouldBe true
        listOf(6, 12, 24).forEach { age ->
            val parts = staffTideCapsuleParts(age)
            parts.map { it.identity } shouldBe initial.map { it.identity }
            parts.mapNotNull { it.identity }.distinct().size shouldBe parts.size
            val body = parts.filter { it.identity!!.contains(":body:") }
            body.size shouldBe 42
            body.all { it.material.name.endsWith("STAINED_GLASS") } shouldBe true
            body.all { it.center.distance(Vector3f(0f, 1.29f, 0f)) in .96f..1.48f } shouldBe true
            repeat(7) { strand ->
                val jet = body.filter { it.identity!!.contains(":body:$strand:") }
                (jet.first().center.y < .24f && jet.last().center.y > 2.25f) shouldBe true
                jet.zipWithNext().all { (a, b) -> a.center.y < b.center.y } shouldBe true
            }
        }
        for (held in listOf(2, 12, STAFF_TIDE_CAPSULE_TICKS)) {
            staffTideCapsuleParts(held).map { it.center } shouldBe staffTideCapsuleReleaseParts(0, held).map { it.center }
        }
        (staffTideCapsuleReleaseParts(8).maxOf { it.center.y } < .14f) shouldBe true
        staffTideCapsuleReleaseParts(10) shouldBe emptyList()
    }

    "Q aftermaths remain bounded and retain their authored identities while opening or recoiling" {
        val sequences = listOf(
            (0 until 12).map { staffMarkTetherBreakParts(it, org.bukkit.util.Vector(4.5, .2, 0.0)) },
            (0 until 18).map { staffFrostThawParts(it) },
            (0 until 14).map { staffNovaSeedBloomParts(it) },
            (0 until 10).map(::staffTideCapsuleReleaseParts),
            (0 until 14).map { staffRequiemImpactParts(it, 4.1) },
        )
        sequences.forEach { frames ->
            frames.forEach { parts ->
                (parts.size in 1..48) shouldBe true
                parts.map { it.identity } shouldBe frames.first().map { it.identity }
                parts.mapNotNull { it.identity }.distinct().size shouldBe parts.size
                parts.all { listOf(it.center.x, it.center.y, it.center.z, it.scale.x, it.scale.y, it.scale.z,
                    it.rotation.x, it.rotation.y, it.rotation.z, it.rotation.w).all(Float::isFinite) &&
                    it.scale.x > 0f && it.scale.y > 0f && it.scale.z > 0f } shouldBe true
            }
        }
        val flower = staffNovaSeedBloomParts(6)
        (flower.maxOf { it.center.y } > 2.3f) shouldBe true
        (flower.maxOf { it.center.x } - flower.minOf { it.center.x } > 3f) shouldBe true
        val glass = staffRequiemHourglassParts(18)
        glass.none { it.material == org.bukkit.Material.BELL || it.identity!!.contains(":clapper:") } shouldBe true
        val body = glass.filter { it.identity!!.startsWith("requiem:q:glass:") }
        (body.maxOf { it.center.x } - body.minOf { it.center.x } > 2.5f) shouldBe true
        (body.minOf { it.center.y - it.scale.y / 2 } > 2.2f) shouldBe true
        glass.count { it.identity!!.startsWith("requiem:q:clock:") } shouldBe 12
        val sand = glass.single { it.identity!!.endsWith("sand:1") }
        (staffRequiemHourglassParts(46).single { it.identity == sand.identity }.scale.x < sand.scale.x) shouldBe true
        val water = staffTideCapsuleReleaseParts(5, held = 12)
        (water.maxOf { it.center.x } > staffTideCapsuleParts(12).maxOf { it.center.x } * 1.5f) shouldBe true
    }

    "OSSUARY arms, snaps on the first closing keyframe and kicks stone chips off its lips" {
        val armed = staffOssuaryJawParts(8)
        val closed = staffOssuaryJawClosingParts(2)
        val rebound = staffOssuaryJawClosingParts(4)
        val ids = armed.mapNotNull { it.identity }
        (ids.distinct().size == ids.size && ids.size <= StaffSpellDisplayEffects.MAX_PARTS) shouldBe true
        for (age in 0..8) staffOssuaryJawClosingParts(age).mapNotNull { it.identity } shouldBe ids
        (staffOssuaryJawParts(0).maxOf { it.center.y } < armed.maxOf { it.center.y }) shouldBe true
        armed shouldBe staffOssuaryJawParts(18)
        armed shouldBe staffOssuaryJawClosingParts(0)
        fun width(parts: List<StaffDisplayPart>) = parts.filter { ":bone:" in it.identity!! }
            .maxOf { kotlin.math.abs(it.center.x) }
        (width(armed) > 1.9f && width(closed) < .5f) shouldBe true
        (width(rebound) > width(closed) + .25f) shouldBe true
        val chips = rebound.filter { ":stud:" in it.identity!! }
        chips.size shouldBe 8
        (chips.maxOf { it.center.y } > closed.maxOf { it.center.y } + .6f) shouldBe true
        staffOssuaryJawClosingParts(8).all { it.center.y < 0f } shouldBe true
    }

    "GALE gust visibly crosses along local positive X through contact and dissipates inside its fixed corridor" {
        val initial = staffGaleCorridorParts(0)
        val contact = staffGaleCorridorParts(7)
        contact.map { it.identity } shouldBe initial.map { it.identity }
        (contact.map { it.center.x }.average() - initial.map { it.center.x }.average() > 1.8) shouldBe true
        listOf(0, 7, 10, 20).forEach { age ->
            val parts = staffGaleCorridorParts(age)
            parts.all { kotlin.math.abs(it.center.x) < 2f } shouldBe true
        }
        staffGaleCorridorParts(20).all { it.scale.length() < .002f } shouldBe true
    }
})
