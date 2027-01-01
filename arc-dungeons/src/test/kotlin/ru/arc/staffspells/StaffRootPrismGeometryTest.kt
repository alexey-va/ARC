package ru.arc.staffspells

import io.kotest.core.spec.style.FreeSpec
import io.kotest.matchers.shouldBe
import org.joml.Vector3f

class StaffRootPrismGeometryTest : FreeSpec({
    "thorn fan has raised outside hooks, a low sight line and illuminated perimeter buds" {
        val fan = staffNovaFanParts(10, STAFF_NOVA_FIELD_TICKS, 18.0, staffNovaFanPaths(18.0))
        fun thorn(lane: Int) = fan.single { it.identity == "root:fan:lane-$lane:hook:1" }
        listOf(0, 6).all { thorn(it).center.y > thorn(3).center.y + .5f } shouldBe true
        val buds = staffNovaSnareParts(0, STAFF_NOVA_FIELD_TICKS, staffNovaSnarePaths(4.5))
            .filter { it.identity!!.endsWith(":hook:leaf") }
        buds.size shouldBe 8
        buds.all { part ->
            val p = part.center
            part.material == org.bukkit.Material.VERDANT_FROGLIGHT && part.scale.y >= .2f &&
                kotlin.math.abs(kotlin.math.hypot(p.x, p.z) - 4.5f) < .001f
        } shouldBe true
    }

    "both root fields use stable thick ground paths and only accepted victims receive wraps" {
        val fanPaths = staffNovaFanPaths(STAFF_NOVA_FAN_REACH)
        val snarePaths = staffNovaSnarePaths(4.5)
        val fan = staffNovaFanParts(STAFF_NOVA_CONTACT_TICK, STAFF_NOVA_FIELD_TICKS, STAFF_NOVA_FAN_REACH, fanPaths)
        val snare = staffNovaSnareParts(STAFF_NOVA_CONTACT_TICK, STAFF_NOVA_FIELD_TICKS, snarePaths)
        (fan.size <= 96) shouldBe true
        (snare.size <= 96) shouldBe true
        fanPaths.count { it.parentKey == null } shouldBe 7
        fanPaths.count { it.parentKey != null } shouldBe 3
        (fan.maxOf { it.center.x } - fan.minOf { it.center.x } > 15f) shouldBe true
        fan.filter { it.identity!!.endsWith(":0") && !it.identity!!.contains(":twig") }.all { it.scale.x >= .23f } shouldBe true
        fan.map { it.identity } shouldBe staffNovaFanParts(6, STAFF_NOVA_FIELD_TICKS, STAFF_NOVA_FAN_REACH, fanPaths).map { it.identity }
        snare.map { it.identity } shouldBe staffNovaSnareParts(8, STAFF_NOVA_FIELD_TICKS, snarePaths).map { it.identity }
        staffNovaFanFront(2, 18.0) shouldBe .75
        staffNovaFanFront(STAFF_NOVA_CONTACT_TICK, 18.0) shouldBe 18.0
        staffNovaFanParts(STAFF_NOVA_FIELD_TICKS, STAFF_NOVA_FIELD_TICKS, 18.0, fanPaths) shouldBe emptyList()
        staffNovaSnareParts(STAFF_NOVA_FIELD_TICKS, STAFF_NOVA_FIELD_TICKS, snarePaths) shouldBe emptyList()
        (fan + snare).none { it.identity!!.startsWith("root:wrap:") } shouldBe true

        val targets = (0 until 16).map { StaffRootWrap("target-$it", Vector3f(it.toFloat(), 0f, 12f), .6, 1.8) }
        val wraps = targets.chunked(8).map { staffNovaWrapParts(8, STAFF_NOVA_HOLD_TICKS, it) }
        wraps.map { it.size } shouldBe listOf(48, 48)
        (fan.size + wraps.sumOf { it.size } <= StaffSpellDisplayEffects.MAX_PARTS_PER_CASTER) shouldBe true
        targets.forEach { target -> wraps.flatten().count { it.identity!!.startsWith("root:wrap:${target.key}:") } shouldBe 6 }
        (fan + snare + wraps.flatten()).all { part ->
            listOf(part.center.x, part.center.y, part.center.z, part.scale.x, part.scale.y, part.scale.z,
                part.rotation.x, part.rotation.y, part.rotation.z, part.rotation.w).all(Float::isFinite)
        } shouldBe true
        val fading = staffNovaWrapParts(68, STAFF_NOVA_HOLD_TICKS, targets.take(8))
        fading.map { it.identity } shouldBe wraps.first().map { it.identity }
        val leaves = fading.filter { it.identity!!.endsWith(":2") }
        leaves.size shouldBe 16
        leaves.all { it.center.y < .1f && it.scale.y < .08f && it.scale.x > .4f } shouldBe true
        fading.zip(wraps.first()).filterNot { it.first in leaves }
            .all { (late, held) -> late.scale.x < held.scale.x * .3f } shouldBe true
        staffNovaWrapParts(STAFF_NOVA_HOLD_TICKS, STAFF_NOVA_HOLD_TICKS, targets).isEmpty() shouldBe true
        val later = targets.first().copy(ageOffset = 10)
        staffNovaWrapParts(8, STAFF_NOVA_HOLD_TICKS, listOf(later)) shouldBe emptyList()
        staffNovaWrapParts(70, STAFF_NOVA_HOLD_TICKS, listOf(later)).size shouldBe 6
        staffNovaWrapParts(80, STAFF_NOVA_HOLD_TICKS, listOf(later)) shouldBe emptyList()
    }

    "a cast seed changes root structure while retaining deterministic geometry and its part budget" {
        val first = staffNovaFanPaths(18.0, 871L)
        val next = staffNovaFanPaths(18.0, 1251L)
        first shouldBe staffNovaFanPaths(18.0, 871L)
        (first == next) shouldBe false
        first.filter { it.parentKey == null }.zip(next.filter { it.parentKey == null }).all { (a, b) ->
            a.points.zip(b.points).any { (x, y) -> x.distance(y) > .2f }
        } shouldBe true
        val frame = staffNovaFanParts(14, 26, 18.0, first)
        frame shouldBe staffNovaFanParts(14, 26, 18.0, first)
        listOf(first, next).forEach { paths ->
            (0..26).forEach { age -> (staffNovaFanParts(age, 26, 18.0, paths).size <= 96) shouldBe true }
        }
        val snare = staffNovaSnarePaths(4.5, 871L)
        (snare == staffNovaSnarePaths(4.5, 1251L)) shouldBe false
        (0..26).forEach { age -> (staffNovaSnareParts(age, 26, snare).size <= 96) shouldBe true }
    }

    "refraction grows serially through fixed visible mirrors and keeps stable part identities" {
        val points = listOf(Vector3f(0f, 1.6f, 0f), Vector3f(2f, 1.6f, 4f),
            Vector3f(-2f, 1.6f, 8f), Vector3f(1f, 1.6f, 11f))
        val early = staffPrismRefractionParts(2, 30, points)
        val full = staffPrismRefractionParts(14, 30, points)
        early.map { it.identity } shouldBe full.map { it.identity }
        early.filter { it.identity!!.endsWith(":pane") }.map { it.center } shouldBe points.subList(1, 3)
        early.count { it.identity!!.contains(":head:") && it.visible } shouldBe 1
        val earlyBeams = early.filter { it.identity!!.contains(":beam:") }
        (earlyBeams.first().scale.z > 1f) shouldBe true
        (earlyBeams.last().scale.z <= .0011f) shouldBe true
        full.filter { it.identity!!.contains(":beam:") }.all { it.scale.z > 4f } shouldBe true
        (full.size <= 48) shouldBe true
        staffPrismRefractionParts(30, 30, points).isEmpty() shouldBe true
    }

    "prism focus follows the clipped endpoints and a full six-target route fits one pool" {
        val ends = listOf(Vector3f(0f, 1f, 0f), Vector3f(-3f, 1f, 4f), Vector3f(3f, 1f, 6f))
        val rays = staffPrismRayParts(16, 0f, ends).filter { it.identity!!.startsWith("prism:ray:") }
        rays.size shouldBe ends.size
        rays.zip(ends).forEach { (ray, end) ->
            val tip = ray.rotation.transform(Vector3f(0f, 0f, ray.scale.z * .5f)).add(ray.center)
            (tip.distance(end) < .001f) shouldBe true
        }
        val route = List(8) { i -> Vector3f(if (i % 2 == 0) -2f else 2f, 1f, i * 2f) }
        val hits = List(3) { StaffPrismImpact(route[1], 12, 1) }
        for (tick in 0..29) {
            val frame = staffPrismRefractionParts(tick, 30, route, hits)
            (frame.size <= 48) shouldBe true
            frame.map { it.identity }.distinct().size shouldBe frame.size
            frame.all { it.center.isFinite && it.scale.isFinite && it.rotation.isFinite } shouldBe true
        }
        val fired = staffPrismRefractionParts(14, 30, route, hits)
        fired.count { it.identity!!.startsWith("prism:hit:") } shouldBe 4
        fired.count { it.identity!!.startsWith("prism:refract:beam:") } shouldBe 7
    }
})
