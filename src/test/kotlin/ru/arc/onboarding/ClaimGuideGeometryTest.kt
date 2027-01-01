package ru.arc.onboarding

import io.kotest.core.spec.style.FreeSpec
import io.kotest.matchers.shouldBe
import org.bukkit.Chunk
import org.bukkit.Location
import net.kyori.adventure.text.Component
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer

class ClaimGuideGeometryTest : FreeSpec({
    "current chunk mode draws only four edges and four corners at positive and negative boundaries" {
        for ((block, chunk) in listOf(0 to 0, 15 to 0, 16 to 1, -1 to -1, -16 to -1, -17 to -2)) {
            val current = claimGuideTarget(null, null, block, block)
            current shouldBe GuideChunk(chunk, chunk)
            val grid = claimGuideGridChunks(current, 5, ClaimGuideGridMode.CURRENT_CHUNK)
            grid shouldBe setOf(current)
            claimGuideGridEdges(grid).toSet() shouldBe setOf(
                GuideEdge(chunk * 16, chunk * 16, true),
                GuideEdge(chunk * 16, chunk * 16 + 16, true),
                GuideEdge(chunk * 16, chunk * 16, false),
                GuideEdge(chunk * 16 + 16, chunk * 16, false),
            )
            claimGuideIntersections(grid).size shouldBe 4
        }
    }
    "nearby grid mode preserves the configured neighborhood" {
        val current = GuideChunk(-1, 2)
        val grid = claimGuideGridChunks(current, 2, ClaimGuideGridMode.NEARBY_GRID)
        grid shouldBe claimGuideChunks(current, 2)
        grid.size shouldBe 25
        claimGuideGridEdges(grid).size shouldBe 60
        claimGuideIntersections(grid).size shouldBe 36
    }
    "the center of the default 3x3 lattice moves at negative and positive chunk boundaries" {
        for (center in listOf(GuideChunk(-1, -2), GuideChunk(0, 0), GuideChunk(1, 0))) {
            val shape = claimGuideShapes(ClaimGuideMap(emptyMap(), emptyMap()), center, 0.0, 0.0,
                ClaimGuideView(), ClaimGuideGridMode.NEARBY_GRID, walls = true)
            shape.size shouldBe 24
            val lines = shape.values.filterIsInstance<GuideShape.Line>()
            lines.filter { it.focused }.map { it.edge }.toSet() shouldBe claimGuideEdges(setOf(center)).toSet()
            lines.count { !it.focused } shouldBe 20
        }
    }

    "a sent chunk beyond five rings keeps its true perimeter and never closes a larger land at the cutoff" {
        val center = GuideChunk(0, 0)
        val home = GuideLand("home", false)
        val far = GuideChunk(-8, -2)
        val outer = GuideChunk(-9, -2)
        val map = claimGuideMap(setOf(Chunk.getChunkKey(-8, -2))) { if (it == far || it == outer) home else null }
        map.walls.size shouldBe 3
        map.walls.containsKey(GuideEdge(-128, -32, false)) shouldBe false
        map.corners.keys shouldBe setOf(GuideChunk(-7, -2), GuideChunk(-7, -1))
        for (mode in ClaimGuideGridMode.entries) {
            val shapes = claimGuideShapes(map, center, 0.0, 0.0, ClaimGuideView(), mode, walls = true)
            shapes.values.filterIsInstance<GuideShape.Span>().count { !it.detailed } shouldBe 3
            shapes.values.filterIsInstance<GuideShape.Line>().size shouldBe if (mode == ClaimGuideGridMode.CURRENT_CHUNK) 4 else 24
        }
    }
    "button gesture accepts either mouse button only while sneaking with the main hand" {
        for (action in org.bukkit.event.block.Action.entries) {
            claimGuideButtonGesture(action, org.bukkit.inventory.EquipmentSlot.HAND, false) shouldBe false
            claimGuideButtonGesture(action, org.bukkit.inventory.EquipmentSlot.OFF_HAND, true) shouldBe false
        }
        claimGuideButtonGesture(org.bukkit.event.block.Action.RIGHT_CLICK_BLOCK, org.bukkit.inventory.EquipmentSlot.HAND, true) shouldBe true
        claimGuideButtonGesture(org.bukkit.event.block.Action.RIGHT_CLICK_AIR, org.bukkit.inventory.EquipmentSlot.HAND, true) shouldBe true
        claimGuideButtonGesture(org.bukkit.event.block.Action.LEFT_CLICK_AIR, org.bukkit.inventory.EquipmentSlot.HAND, true) shouldBe true
        claimGuideButtonGesture(org.bukkit.event.block.Action.LEFT_CLICK_BLOCK, org.bukkit.inventory.EquipmentSlot.HAND, true) shouldBe true
    }
    "frozen side button can be targeted but rejects placement crosshair, back and distant clicks" {
        val eye = Location(null, 10.0, 70.0, 20.0, 0f, 0f)
        val button = claimGuideButtonLocation(eye)
        claimGuideButtonHit(eye, button) shouldBe false
        claimGuideButtonHit(eye.clone().subtract(0.0, 0.35, 0.0), button) shouldBe false
        val aimed = eye.clone().setDirection(button.toVector().add(org.bukkit.util.Vector(0.0, 0.44, 0.0)).subtract(eye.toVector()))
        claimGuideButtonHit(aimed, button) shouldBe true
        claimGuideButtonHit(aimed.clone().setDirection(aimed.direction.multiply(-1)), button) shouldBe false
        claimGuideButtonHit(aimed.clone().subtract(aimed.direction.multiply(10)), button) shouldBe false
        claimGuideButtonHit(eye.clone().setDirection(button.toVector().add(org.bukkit.util.Vector(0.0, 3.0, 0.0)).subtract(eye.toVector())), button) shouldBe false
        eye shouldBe Location(null, 10.0, 70.0, 20.0, 0f, 0f)
    }

    "frozen central hologram opens only after aiming at the visible panel" {
        val eye = Location(null, 10.0, 70.0, 20.0, 0f, 0f)
        val label = claimGuideLabelLocation(eye)
        claimGuideButtonHit(eye, label, 3.8, 1.0) shouldBe false
        val aimed = eye.clone().setDirection(label.toVector().add(org.bukkit.util.Vector(0.0, 0.5, 0.0)).subtract(eye.toVector()))
        claimGuideButtonHit(aimed, label, 3.8, 1.0) shouldBe true
    }

    "billboard click follows the camera rather than the frozen spawn yaw" {
        for (yaw in listOf(-170f, -90f, 0f, 90f, 170f)) {
            for (pitch in listOf(-70f, 0f, 70f)) {
                val eye = Location(null, 10.0, 70.0, 20.0, yaw, pitch)
                val right = org.bukkit.util.Vector(kotlin.math.cos(Math.toRadians(yaw.toDouble())), 0.0,
                    kotlin.math.sin(Math.toRadians(yaw.toDouble())))
                val up = eye.direction.crossProduct(right).normalize()
                val anchor = eye.clone().add(eye.direction.multiply(4.0)).subtract(up.clone().multiply(0.44))
                anchor.yaw = yaw + 130f
                claimGuideButtonHit(eye, anchor) shouldBe true
                claimGuideButtonHit(eye, anchor.clone().add(right.clone().multiply(2.6))) shouldBe false
                claimGuideButtonHit(eye, anchor.clone().subtract(up.clone().multiply(1.0))) shouldBe false
                claimGuideButtonHit(eye, anchor.clone().add(up.clone().multiply(1.0))) shouldBe false
            }
        }
    }
    "free grid never gets a thick perimeter while real land has no internal dividers" {
        val visible = claimGuideChunks(GuideChunk(0, 0), 1)
        val sent = visible.mapTo(mutableSetOf()) { Chunk.getChunkKey(it.x, it.z) }
        val home = GuideLand("home", false)
        val occupied = mapOf(GuideChunk(0, 0) to home, GuideChunk(1, 0) to home)
        val map = claimGuideMap(sent) { occupied[it] }
        val shapes = claimGuideShapes(map, GuideChunk(0, 0), 7.0, 7.0, ClaimGuideView(), ClaimGuideGridMode.NEARBY_GRID, true)
        shapes.values.filterIsInstance<GuideShape.Span>().size shouldBe 6
        shapes.values.filterIsInstance<GuideShape.Line>().size shouldBe 18
        shapes.values.filterIsInstance<GuideShape.Jewel>().size shouldBe 4
        (shapes[GuideEdge(16, 0, false)] is GuideShape.Line) shouldBe true
        (shapes[GuideEdge(0, 0, false)] is GuideShape.Span) shouldBe true
        val flat = claimGuideShapes(map, GuideChunk(0, 0), 7.0, 7.0, ClaimGuideView(), ClaimGuideGridMode.NEARBY_GRID, false)
        flat.values.filterIsInstance<GuideShape.Line>().count { it.perimeter } shouldBe 6
        flat.size shouldBe 24
        claimGuideBorderY(70.62) shouldBe 69.62
        claimGuideBorderY(70.62, snapBlocks = 1) shouldBe 69.0
        claimGuideBorderY(70.62, snapBlocks = 2) shouldBe 68.0
        claimGuideBorderY(70.62, snapBlocks = 3) shouldBe 69.0
        claimGuideBorderY(70.62, snapBlocks = 2, offset = -1.0) shouldBe 67.0
    }
    "all visible chunks get thin grid and intersections are unique" {
        val chunks = claimGuideChunks(GuideChunk(-1, -1), 1)
        claimGuideGridEdges(chunks).size shouldBe 24
        claimGuideGridEdges(chunks).distinct().size shouldBe 24
        claimGuideIntersections(chunks).size shouldBe 16
        claimGuideIntersections(chunks).contains(GuideChunk(-1, -1)) shouldBe true
        claimGuideIntersections(chunks).contains(GuideChunk(1, 1)) shouldBe true
    }
    "moving the visible window does not invent a border through a larger land" {
        val claims = claimGuideChunks(GuideChunk(0, 0), 2)
        val sent = claimGuideChunks(GuideChunk(0, 0), 1).mapTo(mutableSetOf()) { Chunk.getChunkKey(it.x, it.z) }
        val map = claimGuideMap(sent) { if (it in claims) GuideLand("home", false) else null }
        map.walls.isEmpty() shouldBe true
        map.corners.isEmpty() shouldBe true
    }

    "a shared edge with a stranger is red in either traversal order and faces the viewer" {
        val edge = GuideEdge(0, 0, false)
        val left = GuideChunk(-1, 0)
        val right = GuideChunk(0, 0)
        val partial = claimGuideMap(setOf(Chunk.getChunkKey(-1, 0))) {
            when (it) {
                left -> GuideLand("member", false)
                right -> GuideLand("other", true)
                else -> null
            }
        }
        partial.walls.getValue(edge) shouldBe GuideWall(red = true, anchor = left)
        for (order in listOf(listOf(left, right), listOf(right, left))) {
            val sent = order.mapTo(linkedSetOf()) { Chunk.getChunkKey(it.x, it.z) }
            val map = claimGuideMap(sent) {
                when (it) {
                    left -> GuideLand("member", false)
                    right -> GuideLand("other", true)
                    else -> null
                }
            }
            map.walls.size shouldBe 7
            map.walls.getValue(edge).red shouldBe true
            for (center in order) {
                val shapes = claimGuideShapes(map, center, center.x * 16.0 + 8, 8.0,
                    ClaimGuideView(), ClaimGuideGridMode.NEARBY_GRID, true)
                (shapes.getValue(edge) as GuideShape.Span).positive shouldBe (center == right)
            }
        }
    }

    "hologram stays in front of the eyes without a target block and leaves the player location unchanged" {
        val eye = Location(null, 10.0, 70.0, 20.0, 0f, 0f)
        claimGuideLabelLocation(eye) shouldBe Location(null, 10.0, 70.9, 24.0, 0f, 0f)
        eye shouldBe Location(null, 10.0, 70.0, 20.0, 0f, 0f)
        val lookingUp = Location(null, 10.0, 70.0, 20.0, 0f, -90f)
        claimGuideLabelLocation(lookingUp).y shouldBe 74.0
        claimGuideLabelLocation(lookingUp).z shouldBe 19.1
    }
    "expansion names remain literal even when the land name contains markup" {
        val result = claimGuideLandText(Component.text("Расширить «{land}»"), "<red>Дом")
        PlainTextComponentSerializer.plainText().serialize(result) shouldBe "Расширить «<red>Дом»"
    }
    "held preview uses the player chunk without a ground hit and the placement chunk across a border" {
        claimGuideTarget(null, null, -1, 32) shouldBe GuideChunk(-1, 2)
        claimGuideTarget(16, 32, 15, 32) shouldBe GuideChunk(1, 2)
    }
    "native radius one covers nine chunks with a 48 by 48 outer border" {
        val chunks = claimGuideChunks(GuideChunk(-1, 0), 1)
        chunks.size shouldBe 9
        chunks shouldBe (-2..0).flatMap { x -> (-1..1).map { z -> GuideChunk(x, z) } }.toSet()
        claimGuideEdges(chunks).size shouldBe 12
        claimGuideChunks(GuideChunk(0, 0), 0) shouldBe setOf(GuideChunk(0, 0))
    }
    "adjacent claims have only the outer region border, including negative coordinates" {
        val edges = claimGuideEdges(setOf(GuideChunk(-1, 0), GuideChunk(0, 0)))
        edges.size shouldBe 6
        edges.count { !it.alongX && it.x == 0 } shouldBe 0
        edges.toSet() shouldBe setOf(
            GuideEdge(-16, 0, true), GuideEdge(-16, 16, true), GuideEdge(-16, 0, false),
            GuideEdge(0, 0, true), GuideEdge(0, 16, true), GuideEdge(16, 0, false),
        )
    }
    "holes stay visible and duplicate segments are not produced" {
        val ring = buildSet {
            for (x in -1..1) for (z in -1..1) if (x != 0 || z != 0) add(GuideChunk(x, z))
        }
        val edges = claimGuideEdges(ring)
        edges.size shouldBe 16
        edges.toSet().size shouldBe 16
        edges.containsAll(claimGuideEdges(setOf(GuideChunk(0, 0)))) shouldBe true
        claimGuideEdges(emptySet()) shouldBe emptyList()
    }
    "outside-neighbor lookup follows every real side across negative chunk boundaries" {
        val interior = setOf(GuideChunk(-1, -1), GuideChunk(0, -1))
        val outside = claimGuideEdges(interior).map { claimGuideEdgeOutside(it, interior) }.toSet()
        outside shouldBe setOf(GuideChunk(-1, -2), GuideChunk(-1, 0), GuideChunk(-2, -1),
            GuideChunk(0, -2), GuideChunk(0, 0), GuideChunk(1, -1))
    }
    "wilderness grid keeps internal separators and deduplicates negative coordinates" {
        val chunks = claimGuideChunks(GuideChunk(-1, -1), 1)
        val edges = claimGuideWildernessEdges(chunks, emptySet())
        edges.size shouldBe 24
        edges.toSet().size shouldBe 24
    }
    "wilderness grid omits edges against occupied chunks" {
        val chunks = claimGuideChunks(GuideChunk(0, 0), 1)
        val edges = claimGuideWildernessEdges(chunks, setOf(GuideChunk(0, 0)))
        edges.size shouldBe 20
        edges.none { it == GuideEdge(0, 0, true) } shouldBe true
        edges.none { it == GuideEdge(0, 0, false) } shouldBe true
    }
})
