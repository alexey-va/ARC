package ru.arc.weaving

import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.shouldBe
import io.mockk.every
import io.mockk.mockk
import org.bukkit.Material
import org.bukkit.block.Barrel
import org.bukkit.block.BlockFace
import org.bukkit.inventory.ItemStack
import ru.arc.paper.testing.MockBukkitTestRuntime
import ru.arc.weaving.LoomPattern.Exchange
import ru.arc.weaving.PotterySession.Action
import java.util.UUID

class PotterySessionTest : FunSpec({
    test("two potters can adjust every field from both ends without touching the other wheel") {
        val first = PotterySession(PotteryDesign(), 0)
        val second = PotterySession(PotteryDesign(), 0)
        var tick = 0L
        for (field in PotteryField.entries) {
            first.field shouldBe field
            val design = first.design
            first.touch(0, false, false, false, tick+4) shouldBe Action.SHAPE
            first.design shouldBe design.adjust(field, 1)
            first.touch(0, true, false, false, tick+8) shouldBe Action.SHAPE
            first.design shouldBe design
            first.touch(0, false, true, false, tick+12) shouldBe Action.SELECT
            tick += 12
        }
        first.field shouldBe PotteryField.SHAPE
        first.touch(0, true, true, false, tick+4)
        first.field shouldBe PotteryField.FOOT
        first.touch(-1, false, false, false, tick+8)
        first.field shouldBe PotteryField.GLAZE
        first.design shouldBe PotteryDesign().adjust(PotteryField.GLAZE, 1)
        first.advance(tick+40) shouldBe true
        first.advance(tick+44) shouldBe false
        first.angle(tick+44) shouldBe 0.0
        second.design shouldBe PotteryDesign()
        second.armed shouldBe false
    }

    test("a held click, a changed design, a stale confirmation or a mode change cannot fire a second pot") {
        for (free in listOf(false, true)) {
            val wheel = PotterySession(PotteryDesign(), 0)
            fun fire(at: Long, left: Boolean, creative: Boolean = free) = wheel.touch(1, left, false, creative, at)
            fire(5, false) shouldBe Action.TOUCH_CLAY
            wheel.touch(0, false, false, free, 11)
            fire(16, false) shouldBe Action.CONFIRM
            fire(17, true) shouldBe Action.BUSY
            fire(22, false) shouldBe Action.CONFIRM
            wheel.touch(0, false, false, free, 27)
            fire(31, true) shouldBe Action.CONFIRM
            wheel.armed shouldBe false
            fire(40, false)
            fire(45, true, !free) shouldBe Action.CONFIRM
            wheel.armed shouldBe false
            fire(51, false)
            fire(192, true) shouldBe Action.CONFIRM
            fire(200, false)
            fire(205, true) shouldBe Action.FIRE
            fire(210, true) shouldBe Action.CONFIRM
            wheel.armed shouldBe false
        }
    }

    test("two distinctly fired kits keep their exact vessel, handle and glaze through place, pickup and transfer") {
        MockBukkitTestRuntime.open().use {
            val buyer = UUID.randomUUID()
            val pots = PotteryDesign.presets.take(2).mapIndexed { i, base ->
                val design = base.adjust(PotteryField.HANDLES, i+1).adjust(PotteryField.GLAZE, 3)
                val piece = checkNotNull(ExhibitProduct.create(design.encode(), design.title))
                val output = Cabinet.POTTERY.item(piece)
                val cost = WorkshopMaterial("CLAY_BALL", ItemStack(Material.CLAY_BALL), 8)
                fun craft(vararg stacks: ItemStack?, creative: Boolean = false) =
                    exchangeWorkshop(arrayOf(*stacks), output, listOf(cost), 1, creative)
                val seven = ItemStack(Material.CLAY_BALL, 7)
                craft(seven, null) shouldBe Exchange.Missing
                seven.amount shouldBe 7
                val nine = ItemStack(Material.CLAY_BALL, 9)
                craft(nine) shouldBe Exchange.Full
                nine.amount shouldBe 9
                (craft(null, creative = true) as Exchange.Ready).storage.single() shouldBe output
                val clay = ItemStack(Material.CLAY_BALL, 8)
                val kit = checkNotNull((craft(clay) as Exchange.Ready).storage.single())
                clay.amount shouldBe 8
                Cabinet.from(kit) shouldBe Cabinet.POTTERY
                val product = checkNotNull(ExhibitProduct.read(kit.persistentDataContainer))
                product shouldBe piece
                var item = kit
                for (owner in listOf(UUID.randomUUID(), buyer)) {
                    val tile = ItemStack(Material.BARREL).itemMeta.persistentDataContainer
                    val barrel = mockk<Barrel>()
                    every { barrel.persistentDataContainer } returns tile
                    CabinetSite(Cabinet.POTTERY, owner, BlockFace.EAST, ExhibitProduct.read(item.persistentDataContainer)).mark(barrel)
                    val read = checkNotNull(CabinetSite.read(barrel))
                    read.owner shouldBe owner
                    read.product shouldBe product
                    item = read.design.item(read.product)
                    item.isSimilar(kit) shouldBe true
                    val placed = MakerPottery().apply { restore(read.product?.blueprint, true) }
                    placed.blueprint() shouldBe design.encode()
                    val expected = ExhibitFrame().apply { design.draw(this, true, 0.0) }
                    ExhibitFrame().also(placed::draw).boxes shouldBe expected.boxes
                }
                item
            }
            pots.first().isSimilar(pots.last()) shouldBe false
        }
    }

    test("the stamp is above the table, a hit on the leg or the tool cup cannot buy a piece") {
        MockBukkitTestRuntime.open().use { runtime ->
            val at = org.bukkit.Location(runtime.addSimpleWorld("studio"), -30.5, 67.0, 9.0)
            val targets = potteryTargets(at)
            fun inside(x: Double, y: Double, z: Double): List<Int> = targets.filter {
                val box = checkNotNull(it.nativeTarget)
                val point = box.location().subtract(at)
                kotlin.math.abs(x + point.z) <= box.width * .5 &&
                    kotlin.math.abs(z - point.x) <= box.width * .5 && y in point.y..(point.y + box.height)
            }.map { it.action }
            inside(1.246, 1.227, .34) shouldBe listOf(1)
            inside(1.24, .80, 0.0) shouldBe emptyList()
            inside(.944, 1.36, -.20) shouldBe emptyList()
            inside(0.0, 1.5, 0.0) shouldBe listOf(0)
            inside(-1.032, 1.36, .1) shouldBe listOf(-1)
        }
    }

    test("the public stall fits the clear street footprint without intersecting the main aisle") {
        val frame = ExhibitFrame().apply { potteryStall() }
        val boxes = frame.boxes
        boxes.map { it.key }.distinct().size shouldBe boxes.size
        check(boxes.size in 35..96)
        for (box in boxes) {
            val t = box.transform(BlockFace.EAST)
            for (i in 0..7) {
                val point = org.joml.Vector3f((i and 1).toFloat(), (i shr 1 and 1).toFloat(), (i shr 2).toFloat())
                t.leftRotation.transform(point.mul(t.scale)).add(t.translation)
                check(point.x in -1.32f..1.32f && point.z in -2.6f..2.6f && point.y in -.001f..3.54f) { box.key }
            }
        }
    }
})
