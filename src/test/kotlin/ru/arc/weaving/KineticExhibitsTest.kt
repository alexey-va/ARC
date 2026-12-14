package ru.arc.weaving

import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.shouldBe
import org.bukkit.Material
import org.joml.Quaternionf
import org.joml.Vector3f
import java.util.UUID
import kotlin.math.abs

class KineticExhibitsTest : FunSpec({
    fun frame(exhibit: Exhibit) = ExhibitFrame().also(exhibit::draw).boxes.associateBy { it.key }

    test("the squall reefs sails, flashes in short bursts and resets without starting another storm") {
        val bottle = KineticBottle()
        val calm = frame(bottle)
        bottle.pull(23) shouldBe true
        bottle.pull(24) shouldBe false
        bottle.advance(59)
        val storm = frame(bottle)
        check(storm.getValue("cork").x > calm.getValue("cork").x)
        check(storm.getValue("cloth0").height < calm.getValue("cloth0").height / 3)
        check(storm.getValue("bolt-c").lit)
        val waves = storm.values.filter { it.key.startsWith("wave") }
        check(waves.maxOf { it.height } - waves.minOf { it.height } > .3f)
        bottle.advance(75)
        ("bolt-c" in frame(bottle)) shouldBe false
        bottle.advance(203)
        val reset = frame(bottle)
        reset.keys shouldBe calm.keys
        reset.getValue("cork") shouldBe calm.getValue("cork")
        reset.getValue("cloth0").height shouldBe calm.getValue("cloth0").height
        bottle.pull(204) shouldBe true
    }

    test("each pot has its own persistent species and never displays an arbitrary stored material") {
        val garden = KineticGarden()
        garden.target(-1.62, 1.35) shouldBe 0
        garden.target(.80, 2.05) shouldBe 7
        garden.target(.01, 2.67) shouldBe 8
        garden.target(-1.62, 2.78) shouldBe -1
        garden.target(.0, .84) shouldBe -1
        garden.restore("POPPY,DIRT,BLUE_ORCHID,-,-,-,-,ALLIUM,-")
        val saved = garden.layout()
        saved shouldBe "POPPY,-,BLUE_ORCHID,-,-,-,-,ALLIUM,-"
        val copy = KineticGarden().apply { restore(saved) }
        frame(copy).getValue("flower2").material shouldBe Material.BLUE_ORCHID
        ("flower1" in frame(copy)) shouldBe false
        frame(copy) shouldBe frame(garden)
    }

    test("dawn is continuous across midnight and both halves of the roof retract for rain") {
        val garden = KineticGarden()
        garden.advance(0, 18000, false)
        val night = frame(garden)
        garden.advance(4, 23999, false)
        val dawn = frame(garden)
        garden.advance(8, 0, false)
        frame(garden).getValue("flower5").width shouldBe dawn.getValue("flower5").width
        garden.advance(12, 1000, false)
        val day = frame(garden)
        check(day.getValue("flower5").width > dawn.getValue("flower5").width)
        check(dawn.getValue("flower5").width > night.getValue("flower5").width)
        garden.advance(16, 2000, false) shouldBe false
        garden.advance(56, 2000, true)
        val rain = frame(garden)
        check(rain.getValue("catch-1").x < -1.7 && rain.getValue("catch1").x > 1.7)
        check("rain0" in rain)
        garden.advance(96, 2000, false)
        frame(garden) shouldBe day
    }

    test("a visitor wakes only a fully assembled skeleton and lights travel from skull to tail") {
        val dragon = KineticDragon()
        val guest = UUID.randomUUID()
        dragon.restore("invalid")
        dragon.assemble(true) shouldBe 0
        dragon.follow(0, guest) shouldBe false
        for ((i, part) in listOf("sternum", "barb", "wing1", "skull").withIndex()) {
            (part in frame(dragon)) shouldBe false
            dragon.assemble(false) shouldBe i + 1
            (part in frame(dragon)) shouldBe true
        }
        dragon.assemble(false) shouldBe 4
        val resting = frame(dragon)
        dragon.follow(0, guest, -3.1, 1.0)
        val first = frame(dragon)
        first.getValue("ember0").lit shouldBe true
        first.getValue("ember1").lit shouldBe false
        dragon.follow(36, guest, .0, .5)
        frame(dragon).values.count { it.key.startsWith("ember") && it.lit } shouldBe 10
        dragon.follow(66, guest, 3.1, .6)
        val last = frame(dragon)
        last.getValue("ember16").lit shouldBe true
        check(first.getValue("skull").yaw != last.getValue("skull").yaw)
        dragon.follow(70, guest, 3.1, .6) shouldBe false
        dragon.follow(76, null)
        frame(dragon) shouldBe resting
        dragon.assemble(true) shouldBe 3
        ("skull" in frame(dragon)) shouldBe false
    }

    test("the fins clear the path ahead of the lights and a second pull smoothly reverses travel") {
        val whale = KineticWhale()
        whale.restore("off", 0)
        val closed = frame(whale)
        whale.pull(0) shouldBe true
        whale.advance(8)
        val opening = frame(whale)
        check(opening.getValue("flipper1").roll > closed.getValue("flipper1").roll)
        opening.getValue("light0").lit shouldBe false
        whale.advance(28)
        val before = frame(whale)
        whale.pull(28) shouldBe false
        frame(whale) shouldBe before
        whale.advance(32)
        check(frame(whale).getValue("light0").y > before.getValue("light0").y)
        whale.advance(76)
        frame(whale).getValue("light0") shouldBe closed.getValue("light0")
        whale.pull(76)
        whale.advance(116)
        val open = frame(whale)
        for (i in -1..1) {
            check(open.getValue("light$i").lit)
            check(open.getValue("light$i").y < closed.getValue("light$i").y - 1f)
        }
        val restored = KineticWhale().apply { restore("on", 116) }
        frame(restored) shouldBe open
    }

    test("rest and moving poses keep unique keys, positive extents and all corners inside the site") {
        val guest = UUID.randomUUID()
        for (kind in 5..8) {
            val exhibit = kineticExhibit(kind)
            val limit = if (kind == 7) 3.5f else 2.5f
            val height = if (kind <= 6) 4f else 5f
            if (exhibit is KineticBottle) exhibit.pull(0)
            if (exhibit is KineticWhale) exhibit.restore("off", 0)
            for (tick in 0L..192L step 2) {
                when (exhibit) {
                    is KineticBottle -> exhibit.advance(tick)
                    is KineticGarden -> exhibit.advance(tick, 23000+tick*10, tick in 4..70)
                    is KineticDragon -> exhibit.follow(tick, guest, -3.4+tick*.035, if (tick < 96) -1.3 else 1.3)
                    is KineticWhale -> if (tick == 0L || tick == 70L) exhibit.pull(tick) else exhibit.advance(tick)
                }
                val pieces = ExhibitFrame().also(exhibit::draw).boxes
                check(pieces.size in 1..(if (kind == 7) 165 else 125))
                check(pieces.distinctBy { it.key }.size == pieces.size)
                for (p in pieces) {
                    check(p.width > 0 && p.height > 0 && p.depth > 0)
                    val q = Quaternionf().rotationY(p.yaw).rotateX(p.tilt).rotateZ(p.roll)
                    for (i in 0..7) {
                        val v = Vector3f(
                            if (i and 1 == 0) p.width else -p.width,
                            if (i and 2 == 0) p.height else -p.height,
                            if (i and 4 == 0) p.depth else -p.depth,
                        ).mul(.5f).rotate(q).add(p.x, p.y, p.z)
                        if (kind == 5 && (p.key == "mainmast" || p.key == "pennant" || p.key == "fork")) {
                            check(v.y < 3.76f) { "Mast or flag touched the glass at tick $tick" }
                        }
                        check(abs(v.x) <= limit && abs(v.z) <= .65f && v.y in 0f..height) {
                            "$kind/${p.key} corner $v at tick $tick"
                        }
                    }
                }
            }
        }
    }
})
