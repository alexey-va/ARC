package ru.arc.drawers

import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.shouldBe
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer
import org.bukkit.Material
import org.bukkit.block.BlockFace
import org.bukkit.entity.Display
import org.bukkit.inventory.ItemStack
import ru.arc.paper.scene.SceneAudience
import ru.arc.paper.scene.ScenePart
import ru.arc.paper.testing.MockBukkitTestRuntime
import java.util.UUID

class ControllerOverviewTest : FunSpec({
    test("the overview follows loaded face connections, range and occupied compartments") {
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
                val filled = empty.insert(0, item, 1)!!.drawer.toggleLock()
                store.save(chain[1], filled, empty)
                val wanted = chain.take(12).toSet()
                networks.overview(controller) shouldBe ControllerOverview(wanted, 24, 1)
                val reserved = filled.take(0, 1)
                reserved.slots[0].sample?.item shouldBe item
                store.save(chain[1], reserved, filled)
                networks.overview(controller) shouldBe ControllerOverview(wanted, 24, 0)
                networks.remove(controller)
                networks.overview(controller) shouldBe ControllerOverview(wanted, 24, 0)
                networks.insert(controller, item, 2) shouldBe ControllerDeposit(2, 0)
                networks.overview(controller) shouldBe ControllerOverview(wanted, 24, 1)
                store.remove(chain[2])
                networks.overview(controller) shouldBe ControllerOverview(chain.take(2).toSet(), 4, 1)
                store.clear()
                store.positions(controller.chunk)
                store.hasGuidanceNear(eye, 4.5, includeDrawers = false) shouldBe true
                store.setController(controller, false)
                store.hasGuidanceNear(eye, 4.5, includeDrawers = false) shouldBe false
                networks.overview(controller) shouldBe null
            }
        }
    }

    test("the status fits on each furnace front and its private shell encloses the cabinet frame") {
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
                PlainTextComponentSerializer.plainText().serialize(label.text) shouldBe "Бочек 1\nЗанято 2/4"
                label.textStyle.seeThrough shouldBe false
                label.textStyle.background?.alpha shouldBe 255
                label.style.billboard shouldBe Display.Billboard.FIXED
                val anchor = label.pose.location()
                (anchor.direction.dot(side.direction) > 0.999) shouldBe true
                anchor.x shouldBe controller.x + 0.5
                anchor.z shouldBe controller.z + 0.5
                (anchor.y - controller.y in 0.6..0.8) shouldBe true
                val labelTransform = label.pose.transformation()
                (labelTransform.translation.z in 0.501f..0.51f) shouldBe true
                (labelTransform.scale.x * 65 * 0.025f < 0.9f) shouldBe true
                val pose = ControllerVisuals.outlinePose(drawer, side)
                (pose.location().direction.dot(side.direction) > 0.999) shouldBe true
                val transform = pose.transformation()
                val shellFront = transform.translation.z + transform.scale.z
                (shellFront > 0.586f && shellFront < 0.5f + DRAWER_CAPTION_DEPTH) shouldBe true
                (transform.scale.x in 1.001f..1.01f) shouldBe true
                pose.location().chunk shouldBe drawer.chunk
            }
            val largest = ControllerVisuals.labelFrame(viewer, controller, BlockFace.EAST, overview.copy(slots = 10496, occupied = 10496))
            val largeLabel = largest.parts.single() as ScenePart.Text<String>
            PlainTextComponentSerializer.plainText().serialize(largeLabel.text) shouldBe "Бочек 1\nЗанято 10496/10496"
            (largeLabel.pose.transformation().scale.x * 113 * 0.025f < 0.9f) shouldBe true
            val mixed = overview.copy(drawers = setOf(drawer, world.getBlockAt(13, 64, 15)), slots = 20, racks = 1, disks = 1)
            val mixedLabel = ControllerVisuals.labelFrame(viewer, controller, BlockFace.EAST, mixed).parts.single() as ScenePart.Text<String>
            PlainTextComponentSerializer.plainText().serialize(mixedLabel.text) shouldBe "Бочек 1 · Дисков 1\nЗанято 2/20"
            val unfilled = ControllerVisuals.labelFrame(viewer, controller, BlockFace.EAST, ControllerOverview(setOf(drawer), 0, 0, 1))
            PlainTextComponentSerializer.plainText().serialize((unfilled.parts.single() as ScenePart.Text<String>).text) shouldBe "Вставьте диск"
            val empty = ControllerVisuals.labelFrame(viewer, controller, BlockFace.EAST, ControllerOverview(emptySet(), 0, 0))
            val emptyLabel = empty.parts.single() as ScenePart.Text<String>
            PlainTextComponentSerializer.plainText().serialize(emptyLabel.text) shouldBe "Нет хранилищ"
            (emptyLabel.pose.transformation().scale.x * 96 * 0.025f < 0.9f) shouldBe true
        }
    }
})
