package ru.arc.drawers

import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.shouldBe
import org.bukkit.block.BlockFace
import ru.arc.paper.scene.SceneAudience
import ru.arc.paper.scene.ScenePart
import ru.arc.paper.testing.MockBukkitTestRuntime
import java.util.UUID

class DrawerGuideVisualsTest : FunSpec({
    test("the drawer shows one private text guide above its face in each orientation") {
        MockBukkitTestRuntime.open().use { paper ->
            val block = paper.addSimpleWorld("drawer-guide").getBlockAt(15, 64, 15)
            val viewer = UUID.randomUUID()
            val fronts = listOf(BlockFace.NORTH, BlockFace.EAST, BlockFace.SOUTH, BlockFace.WEST)
            for (front in fronts) {
                val frame = DrawerGuideVisuals.frame(viewer, block, front)
                frame.audience shouldBe SceneAudience.Private(viewer)
                val guide = frame.parts.single() as ScenePart.Text<String>
                guide.text shouldBe DrawerText.message("focus_guide")
                val anchor = guide.pose.location()
                (anchor.direction.dot(front.direction) > 0.999) shouldBe true
                (anchor.y > block.y + 1.0) shouldBe true
                anchor.chunk shouldBe block.chunk
                (guide.pose.transformation().translation.z > 0.584f) shouldBe true
                guide.textStyle.seeThrough shouldBe false
            }
        }
    }
})
