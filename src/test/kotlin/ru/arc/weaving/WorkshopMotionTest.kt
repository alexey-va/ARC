package ru.arc.weaving

import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.shouldBe
import kotlin.random.Random

class WorkshopMotionTest : FunSpec({
    test("all physical sequences require distinct operations, ignore replays and finish once across tick wrap") {
        val actions = mapOf(
            LoomType.TABLE to 7, LoomType.HOME to 10, LoomType.BROAD to 8, LoomType.JACQUARD to 10,
            LoomType.CARPENTER to 5, LoomType.PRESS to 8, LoomType.ASSEMBLY to 6,
        )
        for (type in LoomType.entries) {
            var now = Int.MAX_VALUE - 30
            val game = WorkshopMotion(type, now, Random(41))
            val parts = mutableSetOf<Triple<Double, Double, Double>>()
            repeat(actions.getValue(type)) {
                if (game.pose.gauge != null) now = game.waitForMark(now)
                val point = checkNotNull(game.target) { "$type has no contact after $it operations" }
                game.count shouldBe "${it + 1}/${actions.getValue(type)}"
                parts.add(Triple(point.x, point.y, point.z))
                game.hint.isNotBlank() shouldBe true
                game.touch(point.copy(step = -1), now) shouldBe null
                (game.touch(point, now) != null) shouldBe true
                game.touch(point, now) shouldBe null
                game.target shouldBe null
                repeat(13) {
                    now += 2
                    game.tick(now, if (game.followPlane) .78 else null)
                    (game.pose.progress in 0..type.goal) shouldBe true
                    (game.pose.drop in 0f..1f && game.pose.shuttle in 0.0..1.0) shouldBe true
                }
                game.touch(point, now) shouldBe null
            }
            game.finished shouldBe true
            game.pose.progress shouldBe type.goal
            game.target shouldBe null
            (parts.size >= 2) shouldBe true
        }
    }

    test("a missed pick closes the shed and retires the hanging cord until the treadle is pressed again") {
        val game = WorkshopMotion(LoomType.BROAD, 0)
        val pedal = game.target!!
        game.touch(pedal, 0) shouldBe WorkshopMotion.Sound.PEDAL
        game.tick(6)
        val cord = game.target!!
        game.pose.pedal shouldBe -1f
        game.count shouldBe "2/8"
        game.tick(100)
        game.count shouldBe "1/8"
        game.pose.pedal shouldBe 0f
        game.touch(cord, 101) shouldBe null
        game.touch(pedal, 102) shouldBe null
        game.touch(game.target!!, 103) shouldBe WorkshopMotion.Sound.PEDAL
        game.tick(110)
        game.touch(game.target!!, 111) shouldBe WorkshopMotion.Sound.SHUTTLE
        game.tick(128)
        game.pose.progress shouldBe 1
        game.target!!.x shouldBe .99
    }

    test("the exact punched pattern appears on the cloth only after each wheel turn") {
        repeat(24) { seed ->
            val game = WorkshopMotion(LoomType.JACQUARD, 0, Random(seed))
            var tick = 0
            var woven = 0
            repeat(3) { row ->
                var punched = 0
                repeat(if (row == 1) 3 else 2) {
                    val point = game.target!!
                    val bit = (0..3).single { WorkshopParts.card(it).frontContact(game.type, game.pose) == point.copy(step = 0) }
                    punched = punched or (1 shl bit)
                    game.touch(point, tick) shouldBe WorkshopMotion.Sound.PUNCH
                    tick += 6
                    game.tick(tick)
                    game.pose.holes shouldBe punched
                    game.pose.motif shouldBe woven
                }
                game.touch(game.target!!, tick) shouldBe WorkshopMotion.Sound.TURN
                game.tick(tick + 12)
                game.pose.motif shouldBe woven
                tick += 20
                game.tick(tick)
                woven = woven or (punched shl (4 * row))
                game.pose.motif shouldBe woven
                game.pose.holes shouldBe 0
            }
            woven.countOneBits() shouldBe 7
        }
    }

    test("the joiner must sight along the workpiece, cannot finish by clicking the vise repeatedly") {
        val game = WorkshopMotion(LoomType.CARPENTER, 0)
        game.touch(game.target!!, 0) shouldBe WorkshopMotion.Sound.CLAMP
        game.tick(12)
        game.touch(game.target!!, 12) shouldBe WorkshopMotion.Sound.PLANE
        for (tick in 13..36) game.tick(tick, if (tick % 2 == 0) Double.NaN else 20.0)
        game.pose.feed shouldBe -1f
        game.tick(38, .52)
        val feed = game.pose.feed
        (feed > -1f && feed < 0f) shouldBe true
        game.tick(42, -.9)
        game.pose.feed shouldBe feed
        game.tick(1900, .7)
        game.expired(1900) shouldBe true
        game.finished shouldBe false
    }

    test("the press advances by half turns, rests on the hinge, and opens before rewarding") {
        val game = WorkshopMotion(LoomType.PRESS, 0)
        repeat(8) { i ->
            game.touch(game.target!!, i * 30) shouldBe WorkshopMotion.Sound.PRESS
            game.tick(i * 30 + 24)
            game.pose.drop shouldBe (if (i < 4) i + 1 else 7 - i) / 4f
            game.finished shouldBe (i == 7)
        }
    }
})
