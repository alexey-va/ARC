package ru.arc.weaving

import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.shouldBe
import io.mockk.every
import io.mockk.mockk
import io.mockk.verify
import net.kyori.adventure.text.Component
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer
import org.bukkit.DyeColor
import org.bukkit.Location
import org.bukkit.Material
import org.bukkit.block.BlockFace
import org.bukkit.block.data.BlockData
import org.bukkit.entity.Display
import org.joml.Vector3f
import ru.arc.paper.display.PacketBlockDisplay
import ru.arc.paper.display.PacketTextDisplay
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
            LoomType.TABLE -> 51
            LoomType.HOME -> 50
            LoomType.BROAD -> 66
            LoomType.JACQUARD -> 99
            LoomType.CARPENTER -> 49
            LoomType.PRESS -> 65
            LoomType.ASSEMBLY -> 72
        }

        test("$type stays inside its footprint and display budget throughout a full game") {
            val motion = WorkshopMotion(type, 0)
            val poses = mutableSetOf(motion.pose)
            for (now in 0..800 step 2) {
                motion.target?.let { motion.touch(it, now) }
                motion.tick(now, .9)
                poses += motion.pose
                if (motion.finished) break
            }
            motion.finished shouldBe true
            val idle = model.moving(null, WorkshopPose())
            model.moving(null, motion.pose) shouldBe idle
            val states = poses.map { model.moving(DyeColor.CYAN, it) } + listOf(idle)
            for (moving in states) {
                val parts = model.frame + moving
                parts.map { it.key }.distinct().size shouldBe parts.size
                (parts.size <= budget) shouldBe true
                for (face in listOf(BlockFace.NORTH, BlockFace.EAST, BlockFace.SOUTH, BlockFace.WEST)) {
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
                            ) { "${p.key} outside ${face.name} footprint: $corner" }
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
    }

    fun parts(type: LoomType, pose: WorkshopPose = WorkshopPose()) =
        LoomDisplayModel(type).moving(DyeColor.CYAN, pose).associateBy { it.key }

    test("each threaded peg adds one continuous span before winding the cloth") {
        for (i in 0..6) {
            val p = parts(LoomType.TABLE, WorkshopPose(pins = i))
            p.keys.count { it.startsWith("strand") } shouldBe maxOf(0, i - 1)
            for (n in 0 until 6) {
                val pin = p.getValue("wrap$n")
                (pin.material == Material.CYAN_WOOL) shouldBe (n < i)
                pin.x shouldBe WorkshopParts.pins(n).x.toFloat()
            }
        }
        val wound = parts(LoomType.TABLE, WorkshopPose(pins = 6, progress = 6, wheel = 6.28f))
        wound.getValue("roll").material shouldBe Material.CYAN_WOOL
    }

    test("the shuttle carries the weft across the reed and the beater travels towards the worker") {
        val left = parts(LoomType.HOME)
        val right = parts(LoomType.HOME, WorkshopPose(shuttle = 1.0))
        left.getValue("shuttle").x shouldBe WorkshopParts.shuttle(-1).x.toFloat()
        right.getValue("shuttle").x shouldBe WorkshopParts.shuttle(1).x.toFloat()
        left.filter { (k, v) -> v != right[k] }.keys shouldBe setOf("shuttle", "bobbin", "needle", "weft")
        val beat = parts(LoomType.HOME, WorkshopPose(progress = 1, shuttle = 1.0, beat = 1f))
        for (key in listOf("reed", "rail")) {
            (beat.getValue(key).y < right.getValue(key).y) shouldBe true
            (beat.getValue(key).z > right.getValue(key).z) shouldBe true
        }
        (beat.getValue("cloth").height > right.getValue("cloth").height) shouldBe true
    }

    test("the two treadles lift opposite ends of the broad-loom pedal pair and pull the cord") {
        val left = parts(LoomType.BROAD, WorkshopPose(pedal = -1f))
        val right = parts(LoomType.BROAD, WorkshopPose(pedal = 1f, beat = 1f))
        (left.getValue("toe-1").y < left.getValue("toe1").y) shouldBe true
        left.getValue("toe-1").y shouldBe right.getValue("toe1").y
        (left.getValue("heddle").y < right.getValue("heddle").y) shouldBe true
        (left.getValue("pull").y > right.getValue("pull").y) shouldBe true
    }

    test("the jacquard card reflects the selected hole mask and each turn adds a patterned row") {
        for (mask in 0..15) {
            val card = parts(LoomType.JACQUARD, WorkshopPose(holes = mask))
            for (bit in 0..3) {
                val hole = card.getValue("hole$bit")
                (hole.material == Material.POLISHED_BLACKSTONE) shouldBe (mask and (1 shl bit) != 0)
                hole.x shouldBe WorkshopParts.card(bit).x.toFloat()
                hole.y shouldBe WorkshopParts.card(bit).y.toFloat()
            }
        }
        val turned = parts(LoomType.JACQUARD, WorkshopPose(progress = 3, wheel = 3.14f, motif = 0b1100_1101_0011))
        turned.keys.filter { it.startsWith("diamond") }.toSet() shouldBe setOf(
            "diamond0/0", "diamond0/1", "diamond1/0", "diamond1/2", "diamond1/3", "diamond2/2", "diamond2/3",
        )
        turned.getValue("spoke0").roll shouldBe 3.14f
    }

    test("the clamped board advances with the plane and the tight vise sits closer to the worktop") {
        val loose = parts(LoomType.CARPENTER)
        val left = parts(LoomType.CARPENTER, WorkshopPose(clamp = 1f, feed = -1f))
        val right = parts(LoomType.CARPENTER, WorkshopPose(clamp = 1f, feed = 1f))
        (left.getValue("vise").z < loose.getValue("vise").z) shouldBe true
        left.getValue("plane").x shouldBe WorkshopParts.plane.x.toFloat()
        for (key in listOf("plane", "board0", "clamp1")) {
            (left.getValue(key).x < right.getValue(key).x) shouldBe true
        }
    }

    test("the press handle crosses to the other side and the downstroke ends exactly at the hinge pin") {
        val up = parts(LoomType.PRESS)
        val halfTurn = parts(LoomType.PRESS, WorkshopPose(wheel = Math.PI.toFloat(), drop = .25f))
        val down = parts(LoomType.PRESS, WorkshopPose(progress = 1, drop = 1f))
        halfTurn.getValue("finial1").x shouldBe up.getValue("finial-1").x
        val pin = LoomDisplayModel(LoomType.PRESS).frame.single { it.key == "pin" }
        val shoe = down.getValue("shoe")
        (abs(shoe.y - shoe.height / 2 - pin.y - pin.height / 2) < .0001f) shouldBe true
        (up.getValue("shoe").y - shoe.y > .3f) shouldBe true
        down.keys.count { it.startsWith("hole") } shouldBe 6
    }

    test("the bench and press sit on the plinth with the front button exposed") {
        for ((type, key) in listOf(LoomType.CARPENTER to "apron", LoomType.PRESS to "bed")) {
            val parts = LoomDisplayModel(type).frame.associateBy { it.key }
            val base = parts.getValue(key)
            (abs(base.y - base.height / 2 - .5f) < .0001f) shouldBe true
            val pedal = parts.getValue("pedal")
            (base.z + base.depth / 2 < pedal.z - pedal.depth / 2) shouldBe true
        }
    }

    test("the body is shared, only the worker sees the sight and moving parts keep their handles") {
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
            val cues = mutableListOf<Triple<Location, String, PacketTextDisplay>>()
            every { owner.spawnText(any(), any()) } answers {
                val handle = mockk<PacketTextDisplay>(relaxed = true)
                every { handle.isValid } returns true
                val label = PlainTextComponentSerializer.plainText().serialize(secondArg<Component>())
                cues += Triple(firstArg<Location>(), label, handle)
                handle
            }
            every { owner.closeAsync() } returns CompletableFuture.completedFuture(null)
            val scene = LoomDisplay(owner, Logger.getAnonymousLogger())
            val worker = UUID.randomUUID()
            scene.show(base, BlockFace.SOUTH, LoomType.HOME)
            val idle = spawned.size
            scene.show(base, BlockFace.SOUTH, LoomType.HOME)
            spawned.size shouldBe idle
            val post = spawned.first { it.first == Material.STRIPPED_SPRUCE_LOG }.second
            verify(exactly = 1) { post.isVisibleByDefault = true }
            scene.update(base, DyeColor.CYAN, WorkshopPose())
            val game = WorkshopMotion(LoomType.HOME, 0)
            val peak = spawned.size
            repeat(3) { scene.focus(base, worker, game, tooFar = false) }
            val at = checkNotNull(game.target).center(base, BlockFace.SOUTH)
            cues.map { it.first } shouldBe listOf(at, at)
            cues.map { it.second.trim() } shouldBe listOf("◎", "1/10  ·  ПКМ\n Пусти челнок вправо")
            scene.focus(base, worker, game, tooFar = true)
            cues.size shouldBe 2
            verify { cues.last().third.text(match {
                "Подойди ближе" in PlainTextComponentSerializer.plainText().serialize(it)
            }) }
            scene.update(base, DyeColor.CYAN, WorkshopPose(shuttle = .5))
            scene.update(base, DyeColor.CYAN, WorkshopPose(shuttle = 1.0))
            spawned.size shouldBe peak
            verify(exactly = 0) { post.remove() }
            game.touch(checkNotNull(game.target), 0)
            scene.focus(base, worker, game, tooFar = false)
            cues.forEach { (_, _, handle) -> verify(exactly = 1) { handle.remove() } }
            game.tick(12)
            scene.focus(base, worker, game, tooFar = false)
            cues.last().second.trim() shouldBe "2/10  ·  ПКМ\n Прибей нить планкой по центру"
            scene.clearFocus(base)
            scene.update(base, null, WorkshopPose())
            for (face in listOf(BlockFace.EAST, BlockFace.NORTH, BlockFace.SOUTH, BlockFace.WEST)) {
                scene.show(base, face, LoomType.ASSEMBLY)
                val chair = WorkshopMotion(LoomType.ASSEMBLY, 0, assemblyId = "furnituresplus:red_wooden_chair")
                scene.focus(base, worker, chair, tooFar = false)
                val center = checkNotNull(chair.target).center(base, face)
                cues.takeLast(2).map { it.first } shouldBe listOf(center, center)
                cues.last().second.trim() shouldBe "1/5  ·  ПКМ\n Установи левые ножки"
            }
            verify(exactly = 1) { post.remove() }
            repeat(2) { scene.remove(base) }
            cues.forEach { (_, _, handle) ->
                verify(exactly = 1) {
                    handle.isVisibleByDefault = false
                    handle.showTo(worker)
                    handle.isSeeThrough = true
                    handle.billboard = Display.Billboard.CENTER
                    handle.remove()
                }
                verify(exactly = 0) { handle.isVisibleByDefault = true }
            }
            spawned.forEach { (_, handle) -> verify(exactly = 1) { handle.remove() } }
            repeat(2) { scene.close() }
            verify(exactly = 1) { owner.closeAsync() }
        }
    }
})
