package ru.arc.landsui

import io.kotest.core.spec.style.FreeSpec
import io.kotest.assertions.throwables.shouldThrow
import io.kotest.matchers.collections.shouldContainExactlyInAnyOrder
import io.kotest.matchers.collections.shouldHaveSize
import io.kotest.matchers.doubles.shouldBeExactly
import io.kotest.matchers.shouldBe

class RegionToolGeometryTest : FreeSpec({
    "right click can start the draft, left click can move its own corner without dropping the other" {
        val a = RegionCorner(RegionPoint(4, -2), 86)
        val b = RegionCorner(RegionPoint(-1, -3), 54)
        val c = RegionCorner(RegionPoint(7, 5), 28)
        val rightFirst = RegionSelection().place(b, left = false)
        rightFirst.first shouldBe null
        rightFirst.second shouldBe b
        rightFirst.box() shouldBe null
        rightFirst.preview(a) shouldBe RegionBox(-1, -3, 4, -2)
        val complete = rightFirst.place(a, left = true)
        complete.preview(c) shouldBe complete.box()
        complete.place(c, left = true) shouldBe RegionSelection(c, b)
        complete.place(c, left = false) shouldBe RegionSelection(a, c)
        complete.place(a, left = true) shouldBe complete
        RegionSelection().preview(c) shouldBe null
    }

    "the cursor marks exactly the targeted voxel while the area keeps its full-height footprint" {
        val p = RegionPoint(-17, 15)
        val box = RegionBox.between(p, p)
        val cursor = regionToolFrame(box, p, halfHeight = .5)
        cursor shouldHaveSize 12
        cursor.map { it.length }.toSet() shouldBe setOf(1.0)
        cursor.map { it.yOffset }.toSet() shouldBe setOf(-.5, .5)
        val low = RegionCorner(p, -64)
        val high = RegionCorner(p, 319)
        RegionSelection(low, high).box() shouldBe box
        RegionSelection(high, low).box() shouldBe box
    }

    "full-height regions reject single-block contact, containment and crossing with no shared corner" {
        val existing = RegionBox(-5, -2, 5, 2)
        listOf(RegionBox(5, 2, 7, 4), RegionBox(0, 0, 0, 0), RegionBox(-1, -8, 1, 8), existing).forEach { box ->
            existing.intersects(box) shouldBe true
            box.intersects(existing) shouldBe true
        }
    }

    "neighboring blocks on any side may share the same face without overlapping" {
        val existing = RegionBox(-5, -2, 5, 2)
        listOf(RegionBox(6, -2, 7, 2), RegionBox(-7, -2, -6, 2),
            RegionBox(-5, 3, 5, 8), RegionBox(-5, -8, 5, -3)).forEach { box ->
            box.placement(8, sequenceOf(existing)) { _, _ -> true } shouldBe RegionPlacement.READY
        }
    }

    "placement checks occupied areas beyond the render budget and every interior chunk" {
        val box = RegionBox(-1, -1, 16, 16)
        val occupied = List(70) { RegionBox(90, 90, 91, 91) } + RegionBox(4, 4, 4, 4)
        box.placement(9, occupied.asSequence()) { _, _ -> true } shouldBe RegionPlacement.OVERLAP
        box.placement(9, emptySequence()) { x, z -> x != 0 || z != 0 } shouldBe RegionPlacement.OUTSIDE
        box.placement(8, emptySequence()) { _, _ -> error("capacity precheck") } shouldBe RegionPlacement.OUTSIDE
        box.placement(9, emptySequence()) { _, _ -> true } shouldBe RegionPlacement.READY
    }

    "covers every interior chunk including negative coordinates" {
        val box = RegionBox.between(RegionPoint(16, 16), RegionPoint(-1, -1))
        box.width shouldBe 18L
        box.depth shouldBe 18L
        box.chunkCount shouldBe 9L
        box.chunks().toSet() shouldBe (-1..1).flatMap { x -> (-1..1).map { z -> x to z } }.toSet()
    }

    "accepts readable names while preventing command arguments and formatting" {
        regionToolName("  Дом_2  ") shouldBe "Дом_2"
        listOf("", "дом друга", "a\nb", "<red>дом", "a;assign", "x".repeat(25)).forEach { name ->
            shouldThrow<IllegalArgumentException> { regionToolName(name) }
        }
    }

    "builds a 12-edge visible cage for a nearby box" {
        val frame = regionToolFrame(RegionBox(0, 0, 1, 1), RegionPoint(1, 1))

        frame shouldHaveSize 12
        frame.count { it.axis == RegionFrameAxis.X } shouldBe 4
        frame.count { it.axis == RegionFrameAxis.Z } shouldBe 4
        frame.count { it.axis == RegionFrameAxis.Y } shouldBe 4
        frame.filter { it.axis == RegionFrameAxis.X || it.axis == RegionFrameAxis.Z }
            .map { it.yOffset }
            .toSet() shouldContainExactlyInAnyOrder setOf(-1.2, 1.2)
        frame.filter { it.axis == RegionFrameAxis.Y }.forEach {
            it.yOffset shouldBeExactly -1.2
            it.length shouldBeExactly 2.4
        }
    }

    "does not invent vertical corners at a distance cutoff" {
        val frame = regionToolFrame(RegionBox(-100, -100, 100, 100), RegionPoint(0, 0))

        frame.none { it.axis == RegionFrameAxis.Y } shouldBe true
    }

    "uses inclusive max plus one coordinates for negative bounds" {
        val frame = regionToolFrame(RegionBox(-17, -33, -16, -32), RegionPoint(-16, -32))

        frame.filter { it.axis == RegionFrameAxis.X }.map { it.z }.toSet() shouldBe setOf(-33.0, -31.0)
        frame.filter { it.axis == RegionFrameAxis.Z }.map { it.x }.toSet() shouldBe setOf(-17.0, -15.0)
        frame.filter { it.axis == RegionFrameAxis.Y }.map { it.x to it.z }
            .toSet() shouldContainExactlyInAnyOrder setOf(
                -17.0 to -33.0,
                -17.0 to -31.0,
                -15.0 to -33.0,
                -15.0 to -31.0,
            )
    }
})
