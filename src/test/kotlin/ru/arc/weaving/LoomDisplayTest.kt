package ru.arc.weaving

import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.shouldBe
import io.mockk.every
import io.mockk.mockk
import io.mockk.verify
import org.bukkit.DyeColor
import org.bukkit.Material
import org.bukkit.block.BlockFace
import org.bukkit.block.data.BlockData
import org.joml.Vector3f
import ru.arc.paper.display.PacketBlockDisplay
import ru.arc.paper.display.PaperPacketDisplays
import ru.arc.paper.testing.MockBukkitTestRuntime
import java.util.UUID
import java.util.concurrent.CompletableFuture
import java.util.logging.Logger
import kotlin.math.abs

class LoomDisplayTest : FunSpec({
    for (type in LoomType.entries) {
        val model = LoomDisplayModel(type)
        val budget = when (type) {
            LoomType.TABLE -> 39
            LoomType.HOME -> 47
            LoomType.BROAD -> 62
            LoomType.JACQUARD -> 90
        }
        fun pose(step: Int, x: Double) = model.moving(DyeColor.CYAN, step, x, .71, type.radius)

        test("$type stays inside its footprint and display budget on every pass") {
            for (face in listOf(BlockFace.NORTH, BlockFace.EAST, BlockFace.SOUTH, BlockFace.WEST)) {
                for (step in 0..type.goal) for (x in listOf(0.0, 1.0)) {
                    val parts = model.frame + pose(step, x)
                    parts.map { it.key }.distinct().size shouldBe parts.size
                    (parts.size <= budget) shouldBe true
                    for (p in parts) {
                        val t = p.transform(face)
                        for (bits in 0..7) {
                            val corner = Vector3f(
                                if (bits and 1 != 0) t.scale.x else 0f,
                                if (bits and 2 != 0) t.scale.y else 0f,
                                if (bits and 4 != 0) t.scale.z else 0f,
                            )
                            t.leftRotation.transform(corner).add(t.translation)
                            val right = corner.x * face.modZ - corner.z * face.modX
                            val front = corner.x * face.modX + corner.z * face.modZ
                            check(abs(right) <= type.width / 2f + .0001f &&
                                front in (.4999f - type.depth)..0.5001f && corner.y in -.0001f..(type.height + .0001f)
                            ) {
                                "${p.key} outside ${face.name} footprint at step $step: $corner"
                            }
                            if (p.key == "pedal") check(front > .3f && abs(right) < .5f && corner.y < 1f)
                        }
                    }
                }
            }
        }

        test("$type covers the missing floor face below the feet without reaching the first metal trim") {
            val foot = model.frame.single { it.key == "plinth-base" }
            foot.material shouldBe Material.DARK_OAK_PLANKS
            foot.x shouldBe 0f
            foot.z shouldBe 0f
            foot.width shouldBe 1f
            foot.depth shouldBe 1f
            foot.y - foot.height / 2 shouldBe 0f
            (foot.height > 0f && foot.height < 1f / 32) shouldBe true
        }

        test("$type feeds cloth to the moving rail and the visible stripe matches both timing limits") {
            var length = 0f
            for (step in 0..type.goal) {
                val parts = pose(step, .71).associateBy { it.key }
                val cloth = parts["cloth"]
                if (step == 0) {
                    val beam = model.frame.single { it.key == "cloth-beam" }
                    (checkNotNull(cloth).y + cloth.height / 2 < beam.y + beam.height / 2) shouldBe true
                } else {
                    checkNotNull(cloth)
                    cloth.material shouldBe Material.CYAN_WOOL
                    (cloth.height > length) shouldBe true
                    length = cloth.height
                    val ends = cloth.transform(BlockFace.SOUTH)
                    val top = ends.leftRotation.transform(Vector3f(0f, ends.scale.y, ends.scale.z / 2)).add(ends.translation)
                    (abs(top.y - parts.getValue("rail").y) < .0001f) shouldBe true
                }
                if (step == type.goal) parts["target"] shouldBe null else {
                    val target = parts.getValue("target")
                    target.ticks shouldBe parts.getValue("rail").ticks
                    for (side in listOf(-1, 1)) {
                        val needle = pose(step, .71 + side * type.radius).single { it.key == "needle" }
                        (abs(needle.x - target.x - side * target.width / 2) < .0001f) shouldBe true
                    }
                }
            }
            val left = pose(3, .1)
            val right = pose(3, .9)
            left.filterNot { it in right }.map { it.key }.toSet() shouldBe setOf("shuttle", "bobbin", "needle")
        }
    }

    test("on alternate passes broad treadles lift the heddle and the jacquard ratchet advances") {
        fun moving(type: LoomType, step: Int) = LoomDisplayModel(type)
            .moving(DyeColor.CYAN, step, .71, .71, type.radius).associateBy { it.key }
        val down = moving(LoomType.BROAD, 0)
        val up = moving(LoomType.BROAD, 1)
        down.getValue("treadle1").tilt shouldBe up.getValue("treadle-1").tilt
        (up.getValue("heddle").y > down.getValue("heddle").y) shouldBe true
        val first = moving(LoomType.JACQUARD, 0)
        val last = moving(LoomType.JACQUARD, LoomType.JACQUARD.goal)
        (last.getValue("reader-bar").y > first.getValue("reader-bar").y) shouldBe true
        (last.getValue("spoke0").roll > first.getValue("spoke0").roll) shouldBe true
    }

    test("the body is shared, only the worker sees the target and unchanged parts survive a miss") {
        MockBukkitTestRuntime.open().use { paper ->
            val base = paper.addSimpleWorld("looms").getBlockAt(15, 64, 15)
            val owner = mockk<PaperPacketDisplays>(relaxed = true)
            val spawned = mutableListOf<Pair<Material, PacketBlockDisplay>>()
            every { owner.spawnBlock(any(), any()) } answers {
                val handle = mockk<PacketBlockDisplay>(relaxed = true)
                every { handle.isValid } returns true
                spawned += secondArg<BlockData>().material to handle
                handle
            }
            every { owner.closeAsync() } returns CompletableFuture.completedFuture(null)
            val scene = LoomDisplay(owner, Logger.getAnonymousLogger())
            val worker = UUID.randomUUID()
            scene.show(base, BlockFace.SOUTH, LoomType.HOME)
            val idle = spawned.size
            scene.show(base, BlockFace.SOUTH, LoomType.HOME)
            spawned.size shouldBe idle
            fun weave(step: Int, x: Double) = scene.update(
                base, DyeColor.CYAN, step, x, if (step % 2 == 0) .71 else .29, LoomType.HOME.radius, worker,
            )
            weave(0, .1)
            val marker = spawned.single { it.first == Material.LIME_CONCRETE }.second
            verify(exactly = 1) { marker.isVisibleByDefault = false; marker.showTo(worker) }
            val post = spawned.first { it.first == Material.STRIPPED_SPRUCE_LOG }.second
            verify(exactly = 1) { post.isVisibleByDefault = true }
            weave(1, .71)
            verify { marker.teleport(match { it.x < 15.5 }) }
            val peak = spawned.size
            weave(2, .4)
            weave(1, .6)
            spawned.size shouldBe peak
            verify(exactly = 0) { marker.remove(); post.remove() }
            scene.update(base, null, 0, 0.0, 0.0, LoomType.HOME.radius)
            verify(exactly = 1) { marker.remove() }
            scene.show(base, BlockFace.SOUTH, LoomType.TABLE)
            verify(exactly = 1) { post.remove() }
            repeat(2) { scene.remove(base) }
            spawned.forEach { (_, handle) -> verify(exactly = 1) { handle.remove() } }
            repeat(2) { scene.close() }
            verify(exactly = 1) { owner.closeAsync() }
        }
    }
})
