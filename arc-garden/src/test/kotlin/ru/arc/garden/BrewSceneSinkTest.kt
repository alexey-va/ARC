package ru.arc.garden

import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.shouldBe
import org.bukkit.Location
import org.bukkit.block.BlockFace
import org.joml.Vector3f
import ru.arc.paper.scene.ScenePart
import ru.arc.paper.testing.MockBukkitTestRuntime
import ru.arc.paper.testing.failOnUnsupportedMockBukkitOperation
import kotlin.math.abs

class BrewSceneSinkTest : FunSpec({
    test("rinsing adds only one stream, restores the dry frame and leaves the original tea counter alone") {
        withSinkBase { base ->
            val sink = counter(base, sink = true)
            val dry = sink.frame(0.0, 0, false, null).parts
            val wet = sink.frame(0.0, 4, false, null, flowing = true).parts
            wet.map { it.key }.distinct().size shouldBe wet.size
            dry.none { it.key == "sink-stream" || it.key == "runner" } shouldBe true
            wet.filterNot { it.key == "sink-stream" } shouldBe dry
            wet.size shouldBe dry.size + 1
            sink.frame(0.0, 8, false, null).parts shouldBe dry

            val tea = counter(base, sink = false).frame(0.0, 4, false, null, flowing = true).parts
            tea.none { it.key.startsWith("sink-") } shouldBe true
            tea.any { it.key == "runner" } shouldBe true
        }
    }

    test("the spout meets the water and splash point at all headings without crossing a neighbour or wall unit") {
        withSinkBase { base ->
            for (heading in listOf(0f, 90f, 180f, 270f)) {
                base.yaw = heading
                val layout = counter(base, sink = true)
                val parts = layout.frame(0.0, 0, false, null, flowing = true).parts
                    .filter { it.key.startsWith("sink-") }.associateBy { it.key }
                val water = parts.getValue("sink-water")
                val nozzle = parts.getValue("sink-aerator")
                val stream = parts.getValue("sink-stream")
                val splash = layout.basin()
                val centre = stream.pose.location()
                fun face(part: ScenePart<String>, side: Int) =
                    part.pose.location().y + side * part.pose.transformation().scale.y / 2.0
                (abs(face(nozzle, -1) - face(stream, 1)) < .0001) shouldBe true
                (abs(face(water, 1) - face(stream, -1)) < .0001) shouldBe true
                (splash.y - face(water, 1) in 0.0..0.03) shouldBe true
                for (point in listOf(nozzle.pose.location(), splash)) {
                    (abs(point.x - centre.x) < .0001 && abs(point.z - centre.z) < .0001) shouldBe true
                }
                for (part in parts.values) {
                    val shape = part.pose.transformation()
                    val at = part.pose.location().subtract(base).toVector().toVector3f()
                    for (bits in 0..7) {
                        val p = Vector3f((bits and 1).toFloat(), (bits shr 1 and 1).toFloat(), (bits shr 2).toFloat())
                            .mul(shape.scale).rotate(shape.leftRotation).add(shape.translation).add(at)
                        check(abs(p.x) <= .5f && abs(p.z) <= .5f && p.y in 1.079f..1.9f) { "${part.key} @ $heading: $p" }
                    }
                }
            }
        }
    }
})

private fun withSinkBase(body: (Location) -> Unit) = failOnUnsupportedMockBukkitOperation {
    MockBukkitTestRuntime.open().use { paper -> body(Location(paper.addPlayer("Rinse").world, 8.5, 65.0, -2.5)) }
}

private fun counter(at: Location, sink: Boolean) = BrewSceneLayout(
    at, BrewStation.COUNTER, setOf(BlockFace.NORTH, BlockFace.EAST), null, false,
    model = { null }, fittings = KitchenFittings(sink = sink, wall = KitchenWall.CUPBOARD),
)
