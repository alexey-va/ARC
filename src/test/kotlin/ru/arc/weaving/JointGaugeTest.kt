package ru.arc.weaving

import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.shouldBe
import org.bukkit.DyeColor

internal fun WorkshopMotion.waitForMark(start: Int): Int {
    for (delta in 0..80 step 2) {
        tick(start + delta)
        if (pose.gauge?.aligned == true) return start + delta
    }
    error("No readable mark within a complete sweep")
}

internal fun WorkshopMotion.tighten(start: Int): Int {
    val now = waitForMark(start)
    val lock = checkNotNull(target)
    lock.copy(step = 0) shouldBe AssemblyBench.lock.frontContact(type, pose)
    touch(lock, now) shouldBe WorkshopMotion.Sound.CLAMP
    touch(lock, now) shouldBe null
    tick(now + 12)
    return now + 12
}

class JointGaugeTest : FunSpec({
    fun atJoint(): WorkshopMotion = WorkshopMotion(LoomType.ASSEMBLY, 0).apply {
        repeat(2) { i ->
            touch(checkNotNull(target), i * 8) shouldBe WorkshopMotion.Sound.PUNCH
            tick(i * 8 + 8)
        }
    }

    test("the rendered opening and both acceptance edges agree even on the way back") {
        for (total in listOf(4, 6, 8)) for (fitted in listOf(total / 2, total)) {
            for (elapsed in 0..80 step 2) {
                val g = JointGauge.sample(elapsed, fitted, total)
                val parts = AssemblyBench.moving(WorkshopPose(gauge = g), DyeColor.CYAN).associateBy { it.key }
                val x = parts.getValue("fit-pin").x
                g.aligned shouldBe (x > parts.getValue("fit-stop-1").x && x < parts.getValue("fit-stop1").x)
                if (elapsed < 20) g.aligned shouldBe JointGauge.sample(80 - elapsed, fitted, total).aligned
            }
        }
    }

    test("a missed joint keeps the last two pieces and rejects old clicks and repeated blind taps") {
        val game = atJoint()
        val before = game.count
        val old = checkNotNull(game.target)
        for (now in 16..174 step 2) {
            game.tick(now)
            game.target?.let { game.touch(it, now) shouldBe WorkshopMotion.Sound.SLIP }
            game.pose.fitted shouldBe 2
            game.pose.gauge?.slipped shouldBe true
            game.target shouldBe null
            game.count shouldBe before
            game.pose.progress shouldBe 0
        }
        game.tick(176)
        game.touch(old, 176) shouldBe null
        game.tighten(176)
        game.pose.gauge shouldBe null
        game.pose.fitted shouldBe 2
        game.finished shouldBe false
        game.touch(old, 212) shouldBe null
    }

    test("a displayed green frame tolerates a delayed click once, without an indefinite grace period") {
        for (delay in 0..6) {
            val game = atJoint()
            val now = 16 + 32
            game.tick(now)
            game.pose.gauge?.aligned shouldBe true
            if (delay >= 2) game.tick(now + 2)
            val point = checkNotNull(game.target)
            game.touch(point, now + delay) shouldBe
                (if (delay <= 4) WorkshopMotion.Sound.CLAMP else WorkshopMotion.Sound.SLIP)
            game.touch(point, now + delay) shouldBe null
        }
    }

    test("the pointer moving by itself does not keep an abandoned project alive") {
        val game = atJoint()
        for (now in 16..1810 step 2) game.tick(now)
        game.expired(1808) shouldBe true
        game.touch(checkNotNull(game.target), 1810) shouldBe null
    }
})
