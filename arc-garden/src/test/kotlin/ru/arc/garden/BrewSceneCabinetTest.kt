package ru.arc.garden

import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.shouldBe
import org.bukkit.Location
import org.bukkit.Material
import org.bukkit.block.BlockFace
import org.joml.Vector3f
import ru.arc.paper.scene.ScenePart
import ru.arc.paper.testing.MockBukkitTestRuntime
import ru.arc.paper.testing.failOnUnsupportedMockBukkitOperation
import kotlin.math.abs

class BrewSceneCabinetTest : FunSpec({
    test("each standalone cabinet has a distinct front and the same continuous opaque courses") {
        withCaseOrigin { origin ->
            val fronts = BrewStation.entries.map { station ->
                val parts = cabinetParts(origin, station, emptySet())
                (parts.size in 8..14) shouldBe true
                parts.map { it.key }.distinct().size shouldBe parts.size
                val blocks = parts.filterIsInstance<ScenePart.Block<String>>()
                blocks.none { it.block().material == Material.BARREL } shouldBe true
                val courses = blocks.take(4)
                courses.map { it.key } shouldBe listOf("cab-toe", "cab-case", "cab-rail", "cab-stone")
                courses.last().block().material shouldBe Material.SMOOTH_SANDSTONE
                var top = 0f
                for (piece in courses) {
                    val y = piece.pose.location().y.toFloat()
                    val size = piece.pose.transformation().scale
                    (size.x > 1f && size.z > 1f) shouldBe true
                    (y - size.y / 2 <= top + .00001f) shouldBe true
                    top = y + size.y / 2
                }
                (abs(top - 1.08f) < .00001f) shouldBe true
                parts.drop(4).map { it.key }
            }
            fronts.distinct().size shouldBe BrewStation.entries.size
        }
    }

    test("an inside corner clips the apron and hardware on each joined world face at every yaw") {
        withCaseOrigin { origin ->
            val faces = listOf(BlockFace.SOUTH, BlockFace.WEST, BlockFace.NORTH, BlockFace.EAST)
            for ((turn, front) in faces.withIndex()) {
                origin.yaw = turn * 90f
                for (i in faces.indices) {
                    val joined = setOf(faces[i], faces[(i + 1) % 4])
                    for (station in BrewStation.entries) {
                        val parts = cabinetParts(origin, station, joined)
                        (parts.size == 4) shouldBe (front in joined)
                        for (part in parts.filterIsInstance<ScenePart.Block<String>>()) {
                            val at = part.pose.location()
                            val t = part.pose.transformation()
                            for (face in joined) {
                                val normal = Vector3f(face.modX.toFloat(), 0f, face.modZ.toFloat())
                                val center = at.x.toFloat() * face.modX + at.z.toFloat() * face.modZ
                                val axis = normal.rotate(t.leftRotation.conjugate(org.joml.Quaternionf()))
                                val outer = center + (abs(axis.x) * t.scale.x + abs(axis.z) * t.scale.z) / 2
                                (outer <= .50001f) shouldBe true
                                if (part.key == "cab-stone") (abs(outer - .5f) < .00001f) shouldBe true
                            }
                        }
                    }
                }
            }
        }
    }
})

private fun cabinetParts(base: Location, station: BrewStation, ends: Set<BlockFace>) = buildList {
    BrewSceneBuilder(base, station, ends, null, false).draw(this) { cabinet() }
}

private fun withCaseOrigin(test: (Location) -> Unit) = failOnUnsupportedMockBukkitOperation {
    MockBukkitTestRuntime.open().use { paper ->
        test(Location(paper.addPlayer("Carpenter").world, 0.0, 0.0, 0.0))
    }
}
