package ru.arc.weaving

import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.shouldBe
import org.bukkit.Material.*
import org.bukkit.block.BlockFace
import org.joml.Vector3f
import kotlin.math.abs
import kotlin.math.hypot

class ShowExhibitsTest : FunSpec({
    fun parts(model: Exhibit) = ExhibitFrame().also(model::draw).boxes

    fun bounds(model: Exhibit, half: Double, height: Double) {
        val frame = parts(model)
        check(frame.size in 1..125)
        check(frame.map { it.key }.distinct().size == frame.size)
        for (box in frame) {
            val t = box.transform(BlockFace.SOUTH)
            check(minOf(t.scale.x, t.scale.y, t.scale.z) > 0f)
            for (i in 0..7) {
                val corner = Vector3f(if (i and 1 == 0) 0f else t.scale.x, if (i and 2 == 0) 0f else t.scale.y,
                    if (i and 4 == 0) 0f else t.scale.z)
                t.leftRotation.transform(corner).add(t.translation)
                check(abs(corner.x) <= half && abs(corner.z) <= .65f && corner.y.toDouble() in 0.0..height) {
                    "${box.key} outside exhibit at $corner"
                }
            }
        }
    }

    test("only the outside of an allowed sample is saved, with block state and hidden materials excluded") {
        val sample = MutableList(5 * 5 * 5) { STONE }
        sample[62] = GOLD_BLOCK
        sample[0] = CHEST
        sample[1] = DIAMOND_ORE
        sample[124] = BRICKS
        val scene = checkNotNull(ShowShell.capture(5, 5, 5, sample))
        scene.tiles.map { it.material }.toSet() shouldBe setOf(STONE, BRICKS)
        val restored = checkNotNull(ShowShell.decode(scene.encoded))
        restored.tiles shouldBe scene.tiles
        restored.encoded shouldBe scene.encoded
        check(scene.encoded.length < 4096)
        ShowShell.capture(1, 1, 1, listOf(CAVE_AIR)) shouldBe null
        ShowShell.fits(12, 10, 6) shouldBe true
        ShowShell.fits(12, 10, 7) shouldBe false
        ShowShell.fits(13, 1, 1) shouldBe false
        ShowShell.decode("12,10,6,!") shouldBe null
        ShowShell.decode("1,1,1,Ж") shouldBe null
        ShowShell.decode("9999999,2,2,garbage") shouldBe null
    }

    test("the roof lifts without disturbing the ground and the table resets after four turns and all layers") {
        val table = ShowModel()
        val initial = parts(table)
        table.adjust(1.2, false)
        val open = parts(table)
        open.single { it.key == "tile0" } shouldBe initial.single { it.key == "tile0" }
        check(open.maxOf { it.y } - initial.maxOf { it.y } > .41f)
        repeat(4) {
            repeat(7) {
                bounds(table, 1.5, 3.0)
                table.adjust(1.2, false)
            }
            table.adjust(-1.2, false)
        }
        parts(table) shouldBe open
        table.adjust(1.2, true)
        parts(table) shouldBe initial
    }

    test("the locomotive rounds the bends without jumping and stops only at assembled stations") {
        val track = ShowRailway()
        val arrivals = mutableListOf<Int>()
        repeat(410) { tick ->
            val before = showCar(track.distance)
            if (track.advance(1)) {
                arrivals += (showCar(track.distance).x * 100).toInt()
                val at = track.distance
                track.advance(4) shouldBe false
                track.distance shouldBe at
            }
            val after = showCar(track.distance)
            check(hypot(before.x - after.x, before.z - after.z) < .049)
            if (tick % 4 == 0) bounds(track, 2.5, 4.0)
        }
        check(arrivals.size >= 3 && arrivals.first() > 140 && arrivals[1] < -140)
        track.assemble(2, true)
        track.sections shouldBe "sr-rs"
        track.running shouldBe false
        track.advance(4) shouldBe false
        check(parts(track).none { it.key == "span2-bar0" })
        val parked = parts(track).associateBy { it.key }
        val deskTop = parked.getValue("lip").let { it.y + it.height / 2 }
        check(abs(parked.getValue("wheel0-1").y - .082f - deskTop) < .02f)
        bounds(track, 2.5, 4.0)
        for (kind in "rbsr") {
            track.assemble(2, false)
            track.sections[2] shouldBe kind
        }
    }

    test("one real fish bucket corresponds to one swimmer and a replacement removes its old fish") {
        val tank = ShowAquarium()
        check(parts(tank).none { it.key.startsWith("fish") })
        val contents = mutableMapOf(0 to WATER_BUCKET, 3 to COD_BUCKET, 4 to COOKED_COD, 26 to SALMON_BUCKET)
        tank.stock(contents::get)
        tank.school.keys shouldBe setOf(3, 26)
        val survivor = tank.school.getValue(26)
        contents.remove(3)
        tank.stock(contents::get)
        tank.school.keys shouldBe setOf(26)
        (survivor === tank.school[26]) shouldBe true
        contents[26] = PUFFERFISH_BUCKET
        tank.stock(contents::get)
        tank.school.getValue(26).bucket shouldBe PUFFERFISH_BUCKET
        tank.stock { TROPICAL_FISH_BUCKET }
        tank.school.size shouldBe 6
        repeat(48) { step ->
            val target = (if (step < 21) -1.6 else 1.6) to 2.8
            tank.swim(.2 * step, target)
            bounds(tank, 2.5, 4.0)
            if (step == 20) check(tank.school.values.all { it.x < -.74 })
        }
        check(tank.school.values.all { it.x > .74 })
        tank.stock { null }
        check(parts(tank).none { it.key.startsWith("fish") })
    }

    test("stars retain their identities through a full wheel turn, closure and a saved reload") {
        val initial = ShowSky().add(3).add(9).add(4)
        initial.add(9) shouldBe initial
        val complete = initial.add(3)
        complete.closed shouldBe true
        complete.add(1) shouldBe complete
        for (turn in 0..15) {
            val rotated = complete.copy(turn = turn)
            ShowSky.decode(rotated.encode()) shouldBe rotated
            for (i in ShowSky.stars.indices) {
                val (x, y) = rotated.star(i)
                rotated.nearest(x, y) shouldBe i
                check(hypot(x, y - 3.04) < 1.6)
            }
        }
        initial.copy(dark = false).nearest(0.0, 3.0) shouldBe null
        ShowSky.decode("1|16|0") shouldBe null
        ShowSky.decode("1|0|0,0") shouldBe null
        ShowSky.decode("1|0|19") shouldBe null
        ShowSky.decode("1|0|0,1,2,0,3") shouldBe null
        bounds(showExhibit(4), 2.5, 5.0)
    }
})
