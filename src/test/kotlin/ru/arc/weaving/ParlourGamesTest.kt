package ru.arc.weaving

import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.shouldBe
import org.joml.Quaternionf
import org.joml.Vector3f
import java.util.UUID
import kotlin.math.abs
import kotlin.math.hypot

class ParlourGamesTest : FunSpec({
    test("public games render bounded, stable previews and close back to the same table") {
        for ((n, width, height) in listOf(Triple(17, 5, 2), Triple(18, 5, 3), Triple(23, 3, 3), Triple(24, 3, 4))) {
            val table = parlourExhibit(n)
            table.publicUse shouldBe true
            val frame = ExhibitFrame().also(table::draw)
            val keys = frame.boxes.map { it.key } + frame.labels.map { it.key }
            keys.distinct().size shouldBe keys.size
            check(keys.size in 60..125)
            frame.items.isEmpty() shouldBe true
            for (p in frame.boxes) {
                val rotation = Quaternionf().rotateY(p.yaw).rotateX(p.tilt).rotateZ(p.roll)
                for (i in 0..7) {
                    val corner = Vector3f(
                        p.width * if (i and 1 == 0) .5f else -.5f,
                        p.height * if (i and 2 == 0) .5f else -.5f,
                        p.depth * if (i and 4 == 0) .5f else -.5f,
                    ).rotate(rotation).add(p.x, p.y, p.z)
                    check(abs(corner.x) <= width * .5 && abs(corner.z) <= .65 && corner.y in 0f..height.toFloat()) {
                        "Game $n / ${p.key} outside footprint at $corner"
                    }
                }
            }
            table.close()
            ExhibitFrame().also(table::draw).boxes shouldBe frame.boxes
        }
    }

    test("only repeated native use charges a shot; releasing, cancelling and sleeping add no force") {
        val cue = PoolCharge()
        cue.pulse(0)
        cue.power shouldBe 10
        cue.released(7) shouldBe false
        cue.released(8) shouldBe false
        cue.released(11) shouldBe true
        cue.stale(40) shouldBe true
        cue.power shouldBe 10
        cue.pulse(41)
        cue.power shouldBe 10
        for (tick in 45L..77L step 4) {
            cue.pulse(tick)
            cue.released(tick + 4) shouldBe false
        }
        cue.power shouldBe 100
        cue.released(88) shouldBe true
        cue.stale(85) shouldBe false
        cue.reset()
        cue.power shouldBe 0
        cue.released(100) shouldBe false
        for (tick in 100L..140L step 8) {
            cue.pulse(tick)
            cue.released(tick + 9) shouldBe false
        }
        cue.power shouldBe 100
        cue.released(151) shouldBe true
        cue.pulse(158)
        cue.power shouldBe 10
    }

    test("a break transfers momentum, rebounds off the cushion and settles within the shot budget") {
        val game = ParlourBilliards()
        game.strike(game.cue.x, game.cue.z, 1.0) shouldBe false
        game.strike(Double.NaN, 0.0, 1.0) shouldBe false
        game.strike(.75, 0.0, 1.0) shouldBe true
        game.strike(.7, .4, 1.0) shouldBe false
        repeat(17) { game.step() }
        check(game.contacts > 0 && game.balls.drop(1).any { it.vx != 0.0 })
        repeat(110) { game.step() }
        game.rolling shouldBe false
        check(game.balls.all { it.vx == 0.0 && it.vz == 0.0 })
        val bank = ParlourBilliards()
        bank.strike(bank.cue.x, .44, .9) shouldBe true
        repeat(5) { bank.step() }
        check(bank.cue.vz < 0 && bank.contacts > 0 && !bank.scratch)
    }

    test("only the object ball scores in the middle pocket and the white ball respots clear of other balls") {
        val game = ParlourBilliards()
        game.cue.x = 0.0
        game.balls[1].apply { x = 0.0; z = .185 }
        game.strike(0.0, .45, .55) shouldBe true
        repeat(110) { game.step() }
        game.pocketed shouldBe 1
        game.balls[1].pocketed shouldBe true
        game.scratch shouldBe false
        game.balls[2].apply { x = -1.18; z = 0.0 }
        game.strike(0.0, .45, .8) shouldBe true
        repeat(110) { game.step() }
        game.scratch shouldBe true
        game.pocketed shouldBe 0
        game.cue.pocketed shouldBe false
        check(game.balls.drop(1).filterNot { it.pocketed }.all {
            hypot(it.x - game.cue.x, it.z - game.cue.z) >= ParlourBilliards.DIAMETER
        })
    }

    test("one winding per beat, mis-timing and a real flip that needs a lift") {
        val fast = ParlourBeetle()
        val late = ParlourBeetle()
        fast.wind(0) shouldBe true
        val speed = fast.speed
        fast.wind(2) shouldBe false
        fast.speed shouldBe speed
        late.wind(5) shouldBe false
        check(late.speed < fast.speed)
        for (t in 1L..80L) {
            if (t % 12 == 0L) fast.wind(t)
            fast.step()
        }
        fast.flipped shouldBe true
        fast.inTurn shouldBe true
        val stuck = fast.lap
        fast.wind(84) shouldBe false
        repeat(40) { fast.step() }
        fast.lap shouldBe stuck
        fast.brake()
        fast.flipped shouldBe false
        fast.wind(132) shouldBe true
        fast.step()
        check(fast.lap > stuck)
    }

    test("a careful driver can finish either lane within the 75 second clock") {
        val bug = ParlourBeetle()
        val previous = Array(2, bug::pose)
        for (t in 0L until 1500L) {
            if (t % 36 == 0L) bug.wind(t)
            bug.step()
            check(!bug.flipped)
            for (lane in 0..1) {
                val at = bug.pose(lane)
                check(abs(at.x) < 2.11 && abs(at.z) < .454 && at.angle.isFinite())
                val from = previous[lane]
                check(hypot(at.x - from.x, at.z - from.z) < .04) { "jump on lane $lane at t=$t" }
                previous[lane] = at
            }
            if (bug.finished) break
        }
        bug.finished shouldBe true
    }

    test("a solo operator has both handles, a partner reserves the second axis, a third cannot take over") {
        val board = ParlourBoard()
        val first = UUID.randomUUID()
        val second = UUID.randomUUID()
        board.control(first, false) shouldBe 0
        board.control(first, true) shouldBe 1
        board.control(second, false) shouldBe 1
        board.control(first, true) shouldBe 0
        board.control(second, false) shouldBe 1
        board.control(UUID.randomUUID(), true) shouldBe null
    }

    test("the marble cannot cross a wall, can fall into a hole, and the complete route reaches the exit") {
        val board = ParlourBoard()
        board.move(0, -1) shouldBe '#'
        board.steps shouldBe 0
        board.move(1, -1) shouldBe 'o'
        board.restart()
        board.cell shouldBe 'S'
        val route = "RRUULLUURRRRDDRRUURRRR"
        for (d in route) {
            val tile = board.move(if (d == 'R' || d == 'L') 0 else 1, if (d == 'L' || d == 'U') -1 else 1)
            check(tile != '#' && tile != 'o')
        }
        board.cell shouldBe 'E'
        board.steps shouldBe route.length
    }

    test("the prompt is private and a spectator cannot build, remove, replace the author or reveal the answer") {
        val author = UUID.randomUUID()
        val guest = UUID.randomUUID()
        val sketch = ParlourSketch()
        sketch.start(author, "Маяк", 5)
        sketch.start(guest, "Дом", 6)
        sketch.clue(author) shouldBe "Маяк"
        sketch.clue(guest) shouldBe null
        sketch.answer shouldBe null
        sketch.reveal(author, 10) shouldBe false
        sketch.edit(guest, .0, .0, 4, false) shouldBe false
        sketch.edit(author, -.93, -.516, 4, false) shouldBe true
        sketch.columns.first().single() shouldBe 4
        sketch.edit(guest, -.93, -.516, 4, true) shouldBe false
        sketch.reveal(guest, 500) shouldBe false
        sketch.edit(author, -.93, -.516, 2, true) shouldBe true
        sketch.blocks shouldBe 0
        sketch.reveal(author, 1804) shouldBe false
        sketch.reveal(author, 1805) shouldBe true
        sketch.answer shouldBe "Маяк"
        sketch.clue(author) shouldBe null
        sketch.edit(author, 0.0, 0.0, 4, false) shouldBe false
    }

    test("the sketch only accepts its 9 by 5 grid, seven layers and sixty blocks, and the builder may finish early") {
        val id = UUID.randomUUID()
        val sketch = ParlourSketch()
        sketch.start(id, "Торт", 0)
        sketch.edit(id, -.933, .0, 0, false) shouldBe false
        sketch.edit(id, .0, .518, 0, false) shouldBe false
        sketch.edit(id, .0, Double.NaN, 0, false) shouldBe false
        sketch.edit(id, .0, .0, 9, false) shouldBe false
        repeat(7) { sketch.edit(id, .93, .516, 8, false) shouldBe true }
        sketch.edit(id, .93, .516, 0, false) shouldBe false
        sketch.columns.last().size shouldBe 7
        repeat(53) { n -> sketch.edit(id, (n % 9 - 4) * .207, 0.0, n % 9, false) shouldBe true }
        sketch.edit(id, 0.0, -.2, 0, false) shouldBe false
        sketch.blocks shouldBe 60
        sketch.reveal(id, 806) shouldBe true
        sketch.answer shouldBe "Торт"
    }
})
