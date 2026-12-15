package ru.arc.weaving

import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.shouldBe
import io.mockk.every
import io.mockk.mockk
import io.mockk.verify
import org.bukkit.Location
import org.bukkit.Material
import org.bukkit.World
import org.bukkit.block.Block
import org.bukkit.entity.ItemDisplay
import org.bukkit.entity.Player
import org.bukkit.event.inventory.InventoryType
import org.bukkit.event.player.PlayerChangedWorldEvent
import org.bukkit.event.player.PlayerToggleSneakEvent
import org.bukkit.inventory.ItemStack
import org.joml.Vector3f
import ru.arc.core.Tasks
import ru.arc.core.TestTaskScheduler
import ru.arc.paper.display.PacketItemDisplay
import ru.arc.paper.display.PaperPacketDisplays
import ru.arc.paper.testing.MockBukkitTestRuntime
import java.util.UUID
import java.util.concurrent.CompletableFuture
import kotlin.math.abs

class FurniturePreviewTest : FunSpec({
    test("every finished design fits the same camera envelope, including the regent's miniature face") {
        for (design in Cabinet.entries) {
            val model = furniturePreviewModel(design)
            val original = CabinetModel.parts(design, open = false)
            model.size shouldBe original.size + if (design == Cabinet.THRONE) 4 else 0
            model.map { it.first.key }.distinct().size shouldBe model.size
            check(model.size in 1..256)
            var extent = 0f
            for ((part, pose) in model) for (i in 0..7) {
                val point = Vector3f(if (i and 1 == 0) 0f else pose.scale.x,
                    if (i and 2 == 0) 0f else pose.scale.y, if (i and 4 == 0) 0f else pose.scale.z)
                pose.leftRotation.transform(point).add(pose.translation)
                check(point.length() < .66f && abs(point.y / (1 - point.z)) < .46f) { "$design/${part.key} clipped at $point" }
                extent = maxOf(extent, abs(point.x), abs(point.y), abs(point.z))
            }
            check(extent >= .2799f) { "$design became too small to inspect" }
        }
    }

    test("the front faces the viewer even above the bench and across the yaw wrap") {
        for (yaw in listOf(-180f, -90f, 0f, 37f, 180f, 360f)) for (pitch in listOf(-90f, 0f, 51f, 90f)) {
            val eye = Location(null, 0.0, 0.0, 0.0, yaw, pitch)
            val toward = furniturePreviewRotation(eye).transform(Vector3f(0f, 0f, 1f))
            check(toward.add(eye.direction.toVector3f()).length() < 1e-5f)
        }
    }

    test("private item, Shift return and stale-preview cleanup in ordinary and Creative inventory views") {
        MockBukkitTestRuntime.open().use { paper ->
            val clock = TestTaskScheduler()
            Tasks.withScheduler(clock) {
                val displays = mockk<PaperPacketDisplays>(relaxed = true)
                val world = mockk<World>()
                val air = mockk<Block>()
                val viewer = mockk<Player>(relaxed = true)
                val other = mockk<Player>(relaxed = true)
                val id = UUID.randomUUID()
                val guest = UUID.randomUUID()
                val eye = Location(world, 3.5, 65.62, 8.5, 90f, 42f)
                val sample = ItemStack(Material.PAPER)
                val handles = mutableListOf<PacketItemDisplay>()
                every { displays.spawnItem(any(), any()) } answers {
                    mockk<PacketItemDisplay>(relaxed = true).also { handles += it }
                }
                every { displays.closeAsync() } returns CompletableFuture.completedFuture(null)
                every { world.uid } returns UUID.randomUUID()
                every { world.minHeight } returns -64
                every { world.maxHeight } returns 320
                every { world.isChunkLoaded(any<Int>(), any()) } returns true
                every { world.getBlockAt(any<Int>(), any(), any()) } returns air
                every { air.collisionShape.boundingBoxes } returns emptyList()
                every { world.rayTraceBlocks(any(), any(), any(), any(), any<Boolean>(), any()) } returns null
                every { viewer.world } returns world
                every { viewer.uniqueId } returns id
                every { other.uniqueId } returns guest
                every { viewer.isChunkSent(any<Long>()) } returns true
                every { viewer.location } answers { eye.clone().subtract(0.0, 1.62, 0.0) }
                every { viewer.eyeLocation } answers { eye.clone() }
                every { viewer.isOnline } returns true
                every { viewer.itemOnCursor } returns ItemStack(Material.AIR)
                every { viewer.openInventory.type } returns InventoryType.CRAFTING
                FurniturePreview(paper.createSimplePlugin("FurniturePreview"), lazyOf(displays)).use { preview ->
                    var returned = 0
                    fun show() = preview.show(viewer, "furnituresplus:white_wooden_chair", sample) { returned++ }
                    fun shift(player: Player = viewer) {
                        paper.callEvent(PlayerToggleSneakEvent(player, true)).isCancelled shouldBe false
                    }
                    show()
                    val first = handles.single()
                    verify {
                        first.isVisibleByDefault = false
                        first.showTo(id)
                        first.itemDisplayTransform = ItemDisplay.ItemDisplayTransform.GUI
                    }
                    verify(exactly = 0) { first.showTo(guest) }
                    shift(other)
                    clock.tick()
                    returned shouldBe 0
                    shift()
                    shift()
                    returned shouldBe 0
                    clock.tick()
                    returned shouldBe 1
                    verify(exactly = 1) { first.remove() }

                    every { viewer.openInventory.type } returns InventoryType.CREATIVE
                    show()
                    shift()
                    show()
                    clock.tick()
                    returned shouldBe 1
                    shift()
                    clock.tick()
                    returned shouldBe 2

                    show()
                    shift()
                    every { viewer.itemOnCursor } returns sample
                    clock.tick()
                    clock.timerCount() shouldBe 0
                    every { viewer.itemOnCursor } returns ItemStack(Material.AIR)
                    show()
                    shift()
                    every { viewer.openInventory.type } returns InventoryType.CHEST
                    clock.tick()
                    returned shouldBe 2
                    clock.timerCount() shouldBe 0
                    every { viewer.openInventory.type } returns InventoryType.CREATIVE
                    show()
                    paper.callEvent(PlayerChangedWorldEvent(viewer, world))
                    clock.timerCount() shouldBe 0
                    shift()
                    clock.tick()
                    show()
                    eye.x += 4.0
                    clock.tick(5)
                    clock.timerCount() shouldBe 0
                    show()
                    val last = handles.last()
                    clock.tick(399)
                    verify(exactly = 0) { last.remove() }
                    clock.tick()
                    verify(exactly = 1) { last.remove() }

                    show()
                    shift()
                    preview.close()
                    clock.tick()
                    returned shouldBe 2
                    clock.timerCount() shouldBe 0
                    handles.size shouldBe 9
                    handles.forEach { handle -> verify(exactly = 1) { handle.remove() } }
                    verify(exactly = 1) { displays.closeAsync() }
                }
            }
        }
    }
})
