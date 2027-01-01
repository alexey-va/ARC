package ru.arc.garden

import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.shouldBe
import org.bukkit.Location
import org.bukkit.Material
import org.bukkit.entity.Display
import org.joml.Vector3f
import ru.arc.paper.scene.ScenePart
import ru.arc.paper.testing.MockBukkitTestRuntime
import ru.arc.paper.testing.failOnUnsupportedMockBukkitOperation
import kotlin.math.PI
import kotlin.math.abs

class BrewSceneWallTest : FunSpec({
    test("an empty mounting adds nothing and all four wall units have distinct contents and warm task lights") {
        withWallOrigin { at ->
            wallParts(at, KitchenWall.NONE).isEmpty() shouldBe true
            val signatures = wallTypes.map { wall ->
                val parts = wallParts(at, wall)
                (parts.size in 1..18) shouldBe true
                parts.map { it.key }.distinct().size shouldBe parts.size
                parts.all { it.key.startsWith("wall-") } shouldBe true
                val light = parts.filterIsInstance<ScenePart.Block<String>>().single { it.key == "wall-light" }
                light.block().material shouldBe Material.OCHRE_FROGLIGHT
                light.style.brightness shouldBe Display.Brightness(15, 15)
                parts.map { it.key }
            }
            signatures.distinct().size shouldBe 4
        }
    }

    test("the shelf contents, tilted plates and hanging herbs stay in the rear half-cell at every heading") {
        withWallOrigin { at ->
            for (yaw in listOf(0f, 90f, -90f, 180f)) {
                at.yaw = yaw
                for (wall in wallTypes) {
                    for (part in wallParts(at, wall)) {
                        for (p in part.wallBounds(at)) {
                            check(abs(p.x) <= .5001f && p.y in 2.0099f..2.9901f && p.z in -0.4901f..0.0301f) {
                                "$wall at $yaw: ${part.key} reaches $p"
                            }
                        }
                    }
                }
            }
        }
    }

    test("the upper and lower rails cover exactly one grid span and join any other style without a step") {
        withWallOrigin { at ->
            for (key in listOf("wall-cornice", "wall-sill")) {
                val rails = wallTypes.map { wall ->
                    val rail = wallParts(at, wall).single { it.key == key }
                    val corners = rail.wallBounds(at)
                    (abs(corners.maxOf { it.x } - .5f) < .0001f) shouldBe true
                    (abs(corners.minOf { it.x } + .5f) < .0001f) shouldBe true
                    rail.pose
                }
                rails.drop(1).forEach { it shouldBe rails.first() }
            }
        }
    }
})

private val wallTypes = KitchenWall.entries.filterNot { it == KitchenWall.NONE }

private fun withWallOrigin(body: (Location) -> Unit) = failOnUnsupportedMockBukkitOperation {
    MockBukkitTestRuntime.open().use { paper ->
        body(Location(paper.addPlayer("Carpenter").world, .5, 80.0, .5))
    }
}

private fun wallParts(at: Location, wall: KitchenWall) = buildList<ScenePart<String>> {
    BrewSceneBuilder(at, BrewStation.COUNTER, emptySet(), null, false).draw(this) { wallUnit(wall) }
}

private fun ScenePart<String>.wallBounds(at: Location): List<Vector3f> {
    val offset = pose.location().subtract(at)
    val t = pose.transformation()
    val sprite = this is ScenePart.Item
    // Vanilla bamboo reaches pixel 18 in its pot. Bottles and herb bundles are flat generated items.
    val height = if (key == "wall-bamboo") 18f / 16f else 1f
    return (0..7).map { i ->
        val v = Vector3f((i and 1).toFloat(), (i shr 1 and 1) * height, (i shr 2 and 1).toFloat())
        if (sprite) v.sub(.5f, .5f, .5f).mul(1f, 1f, .0625f)
        v.mul(t.scale).rotate(t.leftRotation).add(t.translation)
            .add(offset.x.toFloat(), offset.y.toFloat(), offset.z.toFloat())
            .rotateY((at.yaw * PI / 180).toFloat())
    }
}
