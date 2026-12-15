package ru.arc.weaving

import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.shouldBe
import org.bukkit.Material.*
import org.bukkit.block.BlockFace
import org.bukkit.util.Vector
import org.joml.Vector3f
import java.util.UUID
import kotlin.math.abs

private fun MakerBench.pieces() = ExhibitFrame().also(::draw).boxes

class MakerBenchTest : FunSpec({
    test("the player can independently shape the belly, height, neck and rim, then place that vase") {
        val wheel = MakerPottery()
        val before = wheel.pieces().associateBy { it.key }
        wheel.edit(true, 0.0, 1.75, 0.0, 0)
        wheel.edit(false, 0.0, 2.039, 0.0, 4)
        wheel.edit(true, 0.0, 2.402, 0.0, 8)
        wheel.edit(false, 0.0, 2.65, 0.0, 12)
        wheel.profile shouldBe "2303"
        val after = wheel.pieces().associateBy { it.key }
        check(after.getValue("clay4-0").width < before.getValue("clay4-0").width)
        check(after.getValue("clay9-0").width < before.getValue("clay9-0").width)
        check(after.getValue("rim0").width > before.getValue("rim0").width)
        check(after.getValue("rim0").y > before.getValue("rim0").y)
        val vase = MakerPottery().apply { restore(wheel.blueprint(), true) }
        vase.pieces().single { it.key == "clay4-0" }.width shouldBe after.getValue("clay4-0").width * .68f
        vase.pieces().any { it.key.startsWith("wheel") } shouldBe false
        wheel.supplies() shouldBe mapOf(CLAY_BALL to 8)
    }

    test("breath intervals shape the glass and ignored double taps never lengthen it") {
        val glass = MakerGlass()
        val owner = UUID.randomUUID()
        for (t in listOf(0L, 1L, 8L, 17L, 33L, 58L)) glass.edit(false, .7, 1.78, 0.0, t)
        glass.profile shouldBe "13210"
        glass.confirm(owner, false, 60) shouldBe false
        glass.confirm(owner, true, 62) shouldBe false
        glass.edit(false, .7, 1.78, 0.0, 65)
        glass.profile shouldBe "132103"
        val lamp = MakerGlass().apply { restore(glass.blueprint(), true) }
        val rings = lamp.pieces().associateBy { it.key }
        check(rings.getValue("glass-1-0").z > rings.getValue("glass-4-0").z)
        check(rings.getValue("glass-1-0").y > rings.getValue("glass-4-0").y)
        glass.edit(true, 0.0, 1.78, 0.0, 70)
        glass.profile shouldBe "13210"
        glass.supplies() shouldBe mapOf(GLASS to 4, TORCH to 1)
    }

    test("every cut follows the cursor, can be undone and is repeated on four independent legs") {
        val lathe = MakerLathe()
        val recipe = "32102113"
        for ((i, d) in recipe.withIndex()) {
            repeat(d.digitToInt()) { lathe.edit(true, -.7 + i * .2, 1.66, 0.0, 2L * i) }
        }
        lathe.profile shouldBe recipe
        lathe.edit(true, .7, 1.66, 0.0, 25)
        lathe.profile shouldBe recipe
        lathe.edit(false, .7, 1.66, 0.0, 26)
        lathe.profile shouldBe "32102112"
        val table = MakerLathe().apply { restore(lathe.blueprint(), true) }.pieces().associateBy { it.key }
        for (x in listOf(-1, 1)) for (z in listOf(-1, 1)) {
            for ((i, d) in lathe.profile.withIndex()) {
                table.getValue("leg-$x-$z-$i-0").width shouldBe (.304 - d.digitToInt() * .049).toFloat()
            }
        }
        lathe.supplies() shouldBe mapOf(OAK_PLANKS to 2, SPRUCE_PLANKS to 4)
    }

    test("all 45 cells map to their visible centres and only distinct inlay materials are charged") {
        val desk = MakerInlay()
        desk.cell(-.9, -.5) shouldBe 0
        desk.cell(.9, .5) shouldBe 44
        desk.cell(.91, .5) shouldBe null
        val tiles = desk.pieces().associateBy { it.key }
        for (i in 0..44) {
            val x = (i % 9 - 4) * .2
            val z = (i / 9 - 2) * .2
            desk.cell(x, z) shouldBe i
            val tile = tiles.getValue("tile$i")
            val target = Vector(tile.x, tile.y + tile.height / 2, tile.z)
            for (eye in listOf(Vector(.52, 1.62, 1.57), Vector(-.87, 1.62, 3.78))) {
                val hit = projectExhibit(eye, target.clone().subtract(eye).normalize(), desk.faceZ, desk.tableY, 1.5, 3.0, null)
                desk.cell(hit.x, hit.z) shouldBe i
            }
            desk.edit(true, x, 1.1, z, 0)
        }
        desk.profile shouldBe "0".repeat(45)
        desk.edit(true, -1.237, 1.1, -.375, 0)
        desk.edit(false, -.8, 1.1, -.4, 1)
        desk.edit(false, .8, 1.1, .4, 2)
        desk.edit(false, -1.237, 1.1, .375, 3)
        desk.edit(false, 0.0, 1.1, 0.0, 4)
        desk.supplies() shouldBe mapOf(OAK_PLANKS to 4, BIRCH_PLANKS to 1, CHERRY_PLANKS to 1)
        val board = MakerInlay().apply { restore(desk.blueprint(), true) }.pieces().associateBy { it.key }
        board.getValue("tile0").material shouldBe STRIPPED_BIRCH_WOOD
        board.getValue("tile44").yaw shouldBe board.getValue("tile0").yaw
        check(board.getValue("tile0").yaw > 0f)
        board.getValue("tile22").material shouldBe CHERRY_PLANKS
    }

    test("holding use cannot mint an item and confirmations expire on leaving, timeout and reload") {
        val owner = UUID.randomUUID()
        val wheel = MakerPottery()
        wheel.edit(true, 0.0, 1.7, 0.0, 1)
        repeat(5) { wheel.confirm(owner, false, it * 5L) shouldBe false }
        wheel.confirm(owner, true, 25) shouldBe true
        wheel.confirm(owner, true, 26) shouldBe false
        wheel.confirm(owner, false, 30)
        wheel.leave(owner)
        wheel.confirm(owner, true, 31) shouldBe false
        wheel.confirm(owner, false, 35)
        wheel.confirm(owner, true, 176) shouldBe false
        wheel.confirm(owner, false, 180)
        wheel.restore(wheel.blueprint(), false)
        wheel.confirm(owner, true, 181) shouldBe false
        wheel.profile shouldBe "2212"
        wheel.restore(wheel.blueprint(), true)
        wheel.confirm(owner, false, 184)
        wheel.confirm(owner, true, 185) shouldBe false
    }

    test("invalid or cross-station data cannot change a finished piece back into a producer") {
        for (id in 33..36) {
            val maker = makerExhibit(id) as MakerBench
            val initial = maker.blueprint()
            maker.restore(initial + "x", false)
            maker.blueprint() shouldBe initial
            maker.restore("wrong-1234", true)
            maker.product shouldBe true
            maker.pieces().none { it.key == "stamp-button" } shouldBe true
        }
    }

    test("station sweeps and the largest outputs fit one bay with stable keys and no idle redraw") {
        for ((id, data) in listOf(33 to "v1-4444", 34 to "g1-333333", 35 to "t1-32100123", 36 to "i1-" + "8".repeat(45))) {
            for (finished in listOf(false, true)) {
                val maker = makerExhibit(id) as MakerBench
                maker.restore(data, finished)
                maker.blueprint() shouldBe data
                maker.advance(0) shouldBe false
                if (!finished) when (id) {
                    33 -> maker.edit(true, 0.0, 2.7, .0, 1)
                    34 -> {
                        maker.edit(true, .0, 1.78, .0, 1)
                        maker.edit(false, .0, 1.78, .0, 2)
                    }
                    35 -> maker.edit(true, .1, 1.66, .0, 1)
                }
                val start = maker.pieces()
                check(start.size in 1..125)
                val keys = start.map { it.key }
                keys.distinct().size shouldBe start.size
                for (tick in 2L..46L step 4) {
                    val changed = maker.advance(tick)
                    if (tick != 2L && !changed) continue
                    val frame = maker.pieces()
                    frame.map { it.key } shouldBe keys
                    for (piece in frame) {
                        val t = piece.transform(BlockFace.SOUTH)
                        for (corner in 0..7) {
                            val v = Vector3f(if (corner and 1 != 0) t.scale.x else 0f,
                                if (corner and 2 != 0) t.scale.y else 0f, if (corner and 4 != 0) t.scale.z else 0f)
                            t.leftRotation.transform(v).add(t.translation)
                            check(abs(v.x) <= 1.5001 && abs(v.z) <= .6501 && v.y in -.0001f..3f) {
                                "$id ${piece.key} at tick $tick outside 3×1×3: $v"
                            }
                        }
                    }
                }
                maker.advance(100) shouldBe false
            }
        }
    }
})
