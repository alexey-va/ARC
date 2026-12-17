package ru.arc.weaving

import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.shouldBe
import io.mockk.every
import io.mockk.mockk
import io.mockk.slot
import io.mockk.verify
import org.bukkit.Location
import org.bukkit.Material
import org.bukkit.block.BlockFace
import org.bukkit.block.data.BlockData
import org.bukkit.entity.Display
import org.bukkit.entity.ItemDisplay
import org.bukkit.inventory.ItemStack
import org.bukkit.util.Transformation
import org.joml.Vector3f
import ru.arc.paper.display.PacketBlockDisplay
import ru.arc.paper.display.PacketDisplay
import ru.arc.paper.display.PacketItemDisplay
import ru.arc.paper.display.PaperPacketDisplays
import ru.arc.paper.testing.MockBukkitTestRuntime
import java.util.UUID
import java.util.concurrent.CompletableFuture
import java.util.logging.Logger

class WorkshopPickupTest : FunSpec({
    test("the finished model replaces the diamond, stays private on every bearing and retires on a retry") {
        MockBukkitTestRuntime.open().use { paper ->
            val base = paper.addSimpleWorld("studio").getBlockAt(23, 64, -12)
            val worker = UUID.randomUUID()
            val target = AssemblyBench.pickup
            val displays = mockk<PaperPacketDisplays>(relaxed = true)
            val blocks = mutableListOf<Triple<Location, Material, PacketBlockDisplay>>()
            val items = mutableListOf<PacketItemDisplay>()
            val sample = ItemStack(Material.PAPER).apply { editMeta { it.itemModel = Material.OAK_STAIRS.key } }
            every { displays.spawnBlock(any(), any()) } answers {
                mockk<PacketBlockDisplay>(relaxed = true).also { handle ->
                    every { handle.isValid } returns true
                    blocks += Triple(firstArg(), secondArg<BlockData>().material, handle)
                }
            }
            every { displays.spawnItem(any(), any()) } answers {
                mockk<PacketItemDisplay>(relaxed = true).also { handle ->
                    every { handle.isValid } returns true
                    items += handle
                }
            }
            every { displays.closeAsync() } returns CompletableFuture.completedFuture(null)
            fun pose(handle: PacketDisplay): Transformation {
                val transform = slot<Transformation>()
                verify(exactly = 1) {
                    handle.isVisibleByDefault = false
                    handle.showTo(worker)
                    handle.isGlowing = true
                    handle.glowColorOverride = workshopGold
                    handle.billboard = Display.Billboard.FIXED
                    handle.transformation = capture(transform)
                }
                return transform.captured
            }
            LoomDisplay(displays, Logger.getAnonymousLogger()).use { scene ->
                for ((face, id) in mapOf(BlockFace.SOUTH to "furnituresplus:red_wooden_chair",
                    BlockFace.EAST to "furnituresplus:radio", BlockFace.NORTH to "royal:royal_carpet_2",
                    BlockFace.WEST to "furnituresplus:amethyst_hanginglamp")) {
                    scene.show(base, face, LoomType.ASSEMBLY)
                    val at = target.center(base, face)
                    scene.focus(base, worker, WorkshopMotion(LoomType.ASSEMBLY, 0))
                    val marker = blocks.last().third
                    val count = blocks.size
                    repeat(2) { scene.pickup(base, worker, target, sample, id) }
                    blocks.size shouldBe count
                    verify(exactly = 1) { marker.remove() }
                    verify(exactly = 1) { displays.spawnItem(at, sample) }
                    val item = items.last()
                    verify { item.itemDisplayTransform = ItemDisplay.ItemDisplayTransform.GUI }
                    val icon = pose(item)
                    // Extremal GUI corners of the red chair, radio, large rug and hanging lamp in model space.
                    val side = target.size.toFloat()
                    when (id) {
                        "furnituresplus:red_wooden_chair" -> check(icon.scale.x in .80f * side..side * .97f)
                        "furnituresplus:radio" -> check(kotlin.math.abs(icon.translation.y - .254f * icon.scale.y) < .01f)
                        "royal:royal_carpet_2" -> check(.737f * icon.scale.z < side / 2)
                        "furnituresplus:amethyst_hanginglamp" -> check(.629f * icon.scale.y - icon.translation.y < side / 2)
                    }
                    val front = icon.leftRotation.transform(icon.rightRotation.transform(Vector3f(0f, 0f, -1f)))
                    check(front.x * face.modX + front.z * face.modZ > .99999f)
                    scene.clearFocus(base)
                    verify(exactly = 1) { item.remove() }

                    if (face == BlockFace.SOUTH) {
                        scene.pickup(base, worker, target, sample, id)
                        pose(items.last()) shouldBe icon
                        scene.clearFocus(base)
                        verify(exactly = 1) { items.last().remove() }
                    }

                    val design = if (face == BlockFace.NORTH) Cabinet.THRONE else Cabinet.TEA
                    val model = furniturePreviewModel(design)
                    scene.pickup(base, worker, target, design.item())
                    val pickup = blocks.drop(count)
                    pickup.map { it.second } shouldBe model.map { it.first.material }
                    pickup.zip(model).forEach { (display, part) ->
                        display.first shouldBe at
                        val t = pose(display.third)
                        val offset = Vector3f(part.second.translation).mul(target.size.toFloat())
                        val rotated = Vector3f(offset.x * face.modZ + offset.z * face.modX, offset.y,
                            offset.z * face.modZ - offset.x * face.modX)
                        check(t.translation.distance(rotated) < .00001)
                    }
                    scene.clearFocus(base)
                    pickup.forEach { (_, _, handle) -> verify(exactly = 1) { handle.remove() } }
                }
                items.size shouldBe 5
                verify(exactly = 0) { displays.spawnText(any(), any()) }
            }
        }
    }
})
