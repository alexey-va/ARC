package ru.arc.drawers

import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.shouldBe
import org.bukkit.block.BlockFace
import org.bukkit.util.Vector
import ru.arc.paper.scene.SceneAudience
import ru.arc.paper.scene.ScenePart
import ru.arc.paper.testing.MockBukkitTestRuntime
import java.util.UUID

class DrawerFocusVisualsTest : FunSpec({
    test("the four private edges stay inside the aimed compartment on every facing") {
        MockBukkitTestRuntime.open().use { paper ->
            val block = paper.addSimpleWorld("drawer-focus").getBlockAt(15, 64, 15)
            val viewer = UUID.randomUUID()
            val fronts = listOf(BlockFace.NORTH, BlockFace.EAST, BlockFace.SOUTH, BlockFace.WEST)
            for (front in fronts) for (layout in DrawerLayout.entries) for (slot in 0 until layout.slotCount) {
                val focus = DrawerFocus(block, front, layout, slot, showGuide = true)
                val frame = focus.frame(viewer)
                frame.audience shouldBe SceneAudience.Private(viewer)
                val guide = frame.parts.filterIsInstance<ScenePart.Text<String>>().single()
                (guide.pose.location().y > block.y + 1.0) shouldBe true
                guide.pose.location().chunk shouldBe block.chunk
                (guide.pose.transformation().translation.z > 0.584f) shouldBe true
                guide.textStyle.seeThrough shouldBe false

                val remaining = focus.copy(showGuide = false).frame(viewer)
                remaining.audience shouldBe SceneAudience.Private(viewer)
                val edges = frame.parts.filterIsInstance<ScenePart.Block<String>>()
                edges.map { it.key }.toSet() shouldBe setOf("bottom", "top", "left", "right")
                remaining.parts.map { it.key to it.pose } shouldBe edges.map { it.key to it.pose }
                for (edge in edges) {
                    val transform = edge.pose.transformation()
                    val origin = transform.translation
                    for (x in listOf(origin.x, origin.x + transform.scale.x)) {
                        for (y in listOf(origin.y, origin.y + transform.scale.y)) {
                            val point = Vector(block.x + 0.5 + front.modZ * x, block.y.toDouble() + y,
                                block.z + 0.5 - front.modX * x)
                            slotAt(block, front, point, layout) shouldBe slot
                        }
                    }
                }
            }
        }
    }
})
