package ru.arc.drawers

import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.shouldBe
import org.bukkit.Material
import org.bukkit.block.BlockFace
import org.bukkit.inventory.ItemStack
import ru.arc.paper.scene.SceneAudience
import ru.arc.paper.scene.ScenePart
import ru.arc.paper.testing.MockBukkitTestRuntime
import java.util.UUID

class ControllerOverviewTest : FunSpec({
    test("the overview follows loaded face connections, range, assigned samples and removal") {
        MockBukkitTestRuntime.open().use { paper ->
            val world = paper.addSimpleWorld("controller-overview")
            val store = DrawerStore(paper.createSimplePlugin("ArcDrawers"))
            val controller = world.getBlockAt(1, 64, 8).apply { type = Material.BLAST_FURNACE }
            val eye = controller.location.toCenterLocation()
            store.setController(controller, true)
            DrawerControllers(store) { _, _, _ -> }.use { networks ->
                store.onDrawerChanged = networks::drawerChanged
                store.hasGuidanceNear(eye, 4.5, includeDrawers = false) shouldBe true
                networks.overview(controller) shouldBe ControllerOverview(emptySet(), 0, 0)
                val chain = (1..13).map { controller.getRelative(BlockFace.EAST, it).apply { type = Material.BARREL } }
                val empty = Drawer(DrawerLayout.TWO)
                for (member in chain) store.save(member, empty)
                val item = ItemStack.of(Material.DIAMOND)
                val locked = empty.insert(0, item, 1)!!.drawer.toggleLock().take(0, 1)
                store.save(chain[1], locked, empty)
                val wanted = chain.take(12).toSet()
                networks.overview(controller) shouldBe ControllerOverview(wanted, 24, 1)
                store.save(chain[1], locked.toggleLock(), locked)
                networks.overview(controller) shouldBe ControllerOverview(wanted, 24, 0)
                store.remove(chain[2])
                networks.overview(controller) shouldBe ControllerOverview(chain.take(2).toSet(), 4, 0)
                store.clear()
                store.positions(controller.chunk)
                store.hasGuidanceNear(eye, 4.5, includeDrawers = false) shouldBe true
                store.setController(controller, false)
                store.hasGuidanceNear(eye, 4.5, includeDrawers = false) shouldBe false
                networks.overview(controller) shouldBe null
            }
        }
    }

    test("the controller label is private and its shell encloses the cabinet frame on each facing") {
        MockBukkitTestRuntime.open().use { paper ->
            val world = paper.addSimpleWorld("controller-outline")
            val controller = world.getBlockAt(14, 64, 15)
            val drawer = world.getBlockAt(15, 64, 15)
            val viewer = UUID.randomUUID()
            val overview = ControllerOverview(setOf(drawer), 4, 2)
            for (side in listOf(BlockFace.NORTH, BlockFace.EAST, BlockFace.SOUTH, BlockFace.WEST)) {
                val frame = ControllerVisuals.labelFrame(viewer, controller, side, overview)
                frame.audience shouldBe SceneAudience.Private(viewer)
                val label = frame.parts.single() as ScenePart.Text<String>
                label.textStyle.seeThrough shouldBe false
                (label.pose.location().direction.dot(side.direction) > 0.999) shouldBe true
                val pose = ControllerVisuals.outlinePose(drawer, side)
                (pose.location().direction.dot(side.direction) > 0.999) shouldBe true
                val transform = pose.transformation()
                val shellFront = transform.translation.z + transform.scale.z
                (shellFront > 0.586f && shellFront < 0.5f + DRAWER_CAPTION_DEPTH) shouldBe true
                (transform.scale.x in 1.001f..1.01f) shouldBe true
                pose.location().chunk shouldBe drawer.chunk
            }
        }
    }
})
