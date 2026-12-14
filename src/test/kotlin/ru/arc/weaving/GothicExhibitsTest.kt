package ru.arc.weaving

import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.shouldBe
import org.bukkit.Material
import org.bukkit.block.BlockFace
import org.joml.Vector3f
import java.time.LocalDate
import java.util.UUID
import kotlin.math.abs

class GothicExhibitsTest : FunSpec({
    fun pose(render: (ExhibitFrame) -> Unit) = ExhibitFrame().also(render).boxes.associateBy { it.key }

    test("noon joins the two mirror-gold heads with just the viewer's right eye") {
        val window = GothicWindow()
        fun at(time: Long) = pose { window.projection(it, window.sunlight(time)) }
        val noon = at(6000)
        noon shouldBe at(30000)
        for (detail in listOf("head", "neck", "crest", "beak", "hook")) {
            val l = noon.getValue("light-$detail-1")
            val r = noon.getValue("light-${detail}1")
            l.material shouldBe Material.GOLD_BLOCK
            check(l.x < 0 && r.x > 0)
            l shouldBe r.copy(key = l.key, x = -r.x, yaw = -r.yaw)
        }
        val eye = noon.values.single { it.material == Material.BLACK_CONCRETE }
        check(eye.x > 0 && eye.key == "light-eye1")
        val seam = noon.getValue("light-breast1")
        seam.x shouldBe seam.width / 2
        check(at(0).getValue("light-breast-1").x < -.5f)
        check(at(12000).getValue("light-breast1").x > .5f)
        check(noon.values.all { it.lit && it.y < .07f && it.z > .57f })
    }

    test("a single turned seal keeps both doors closed and both seals admit a rising light") {
        val tomb = GothicStasis()
        val shut = pose(tomb::draw)
        val half = pose { tomb.drawStage(it, 1, 0) }
        val open = pose { tomb.drawStage(it, 3, 42) }
        for (s in listOf(-1, 1)) {
            half.getValue("leaf$s") shouldBe shut.getValue("leaf$s")
            check(s * (open.getValue("leaf$s").x - shut.getValue("leaf$s").x) > .67)
        }
        half.getValue("wax-1").lit shouldBe true
        half.getValue("wax1").lit shouldBe false
        check("beam" !in half && open.getValue("beam").height > 1.65f)
        check(ExhibitFrame().also(tomb::draw).items.isEmpty())
        check(!tomb.publicUse)
    }

    test("moving a port preserves the fleet and its routes across reload and drops dangling links") {
        val chart = GothicChart()
        chart.joins(0, 4) shouldBe true
        chart.move(0, 6)
        chart.joins(6, 4) shouldBe true
        chart.ports[0] shouldBe 6
        chart.toggle(4, 6) shouldBe false
        chart.toggle(6, 2) shouldBe true
        val copy = GothicChart().apply { restore(chart.encode()) }
        copy.encode() shouldBe chart.encode()
        copy.remove(2)
        copy.joins(2, 6) shouldBe false
        check(copy.lanes.none { it / 10 == 2 || it % 10 == 2 })
        copy.restore("Нова||Небо||||||\n2,0,9,99,29,-1,88,bad\n2,2")
        copy.lanes shouldBe setOf(2)
        copy.ports.toList() shouldBe listOf(2, 0)
        copy.remove(0)
        copy.remove(2)
        copy.ports.toList() shouldBe listOf(-1, -1)
    }

    test("the ship is between the clicked planets along the route, other ships stay put") {
        val table = GothicCouncil()
        val chart = GothicChart()
        table.cell(-1.55, 1.667) shouldBe 0
        table.cell(.0, 2.527) shouldBe 4
        val origin = pose(table::draw)
        val moving = pose { table.drawMap(it, chart, null, GothicCouncil.Voyage(0, 0, 4, 0, .5)) }
        check(moving.getValue("hull0").x in -1f..0f)
        check(moving.getValue("hull0").y in 1.8f..2.52f)
        moving.getValue("hull1") shouldBe origin.getValue("hull1")
        moving.getValue("drive0").lit shouldBe true
    }

    test("the chronicle unfolds only after takeoff and retracts fully") {
        val skull = GothicScribe()
        val note = gothicLine("§4Слава\n дому | северных звёзд!\u0000", 54)
        check(!note.contains('§') && !note.contains('|') && note.all { !it.isISOControl() })
        fun at(t: Int) = ExhibitFrame().also { skull.drawStage(it, t, .33, note) }
        val home = at(0)
        val reading = at(62)
        at(10).labels.isEmpty() shouldBe true
        check(reading.labels.size in 1..4)
        val greeting = "Привет, путешественник! Добро пожаловать в мой дом."
        val lines = skull.wrap(greeting)
        check(lines.size <= 4 && lines.all { it.length <= 18 })
        lines.joinToString(" ") shouldBe greeting
        skull.wrap("я".repeat(54)).joinToString("") shouldBe "я".repeat(54)
        check(reading.labels.all { it.text.length <= 18 })
        check(reading.boxes.single { it.key == "lens" }.z > .60f)
        check(reading.boxes.single { it.key == "scroll" }.height > .72f)
        at(172).boxes shouldBe home.boxes
    }

    test("the dock lets go before ignition and the ship returns before the clamps lock") {
        val dock = GothicDock()
        fun at(t: Int) = pose { dock.drawStage(it, t) }
        val still = at(0)
        val launch = at(34)
        val free = at(106)
        launch.getValue("ship-hull") shouldBe still.getValue("ship-hull")
        check(launch.getValue("clamp1").x > still.getValue("clamp1").x + .58)
        check("ship-flame1" in launch)
        check(free.getValue("ship-hull").x > .9f && free.getValue("ship-hull").y > 3.12f)
        check(free.getValue("ship-hull").z > .42f)
        at(175).getValue("ship-hull") shouldBe still.getValue("ship-hull")
        at(204) shouldBe still
    }

    test("signed ribbons retain an actual date, one entry per guest and eight pages") {
        val wall = GothicOaths()
        val date = LocalDate.of(2026, 12, 15)
        val id = UUID(1, 44)
        val vow = GothicOath(id, "Guest_44", date, 3)
        GothicOath.restore(vow.serialize()) shouldBe vow
        GothicOath.restore("$id|Guest_44|2026-02-31|0") shouldBe null
        GothicOath.restore("$id|Guest_44|$date|9") shouldBe null
        for (i in 0L..44L) wall.sign(GothicOath(UUID(1, i), "Guest_$i", date, 0))
        wall.sign(vow)
        val latest = ExhibitFrame().also(wall::draw)
        latest.labels.single { it.key == "name0" }.text shouldBe "Guest_44"
        latest.labels.single { it.key == "name1" }.text shouldBe "Guest_43"
        latest.labels.single { it.key == "date0" }.text shouldBe "15.12.26"
        latest.labels.single { it.key == "vow0" }.text shouldBe GothicOath.choices[3]
        val last = ExhibitFrame().also { wall.drawPage(it, 7, 32) }
        last.labels.single { it.key == "name4" }.text shouldBe "Guest_5"
        wall.sign(vow.copy(name = "GrocerMC_729_001"))
        val signed = ExhibitFrame().also(wall::draw).labels
        signed.filter { it.key == "name0" || it.key == "name-rest0" }.joinToString("") { it.text } shouldBe "GrocerMC_729_001"
    }

    test("the two giants kneel on one side, bend their heads and leave the standards grounded") {
        val pair = GothicGuards()
        pair.inPassage(1.0, .0, -.62) shouldBe true
        pair.inPassage(-1.0, .0, .62) shouldBe true
        pair.inPassage(.0, 3.0, .0) shouldBe false
        pair.inPassage(2.0, .0, .1) shouldBe false
        val rest = pose(pair::draw)
        val kneel = pose { pair.drawStage(it, 1.0) }
        for (s in listOf(-1, 1)) {
            kneel.getValue("standard$s") shouldBe rest.getValue("standard$s")
            check(kneel.getValue("helm$s").tilt > .30f)
            check(kneel.getValue("guard1-$s").y < .38f && kneel.getValue("guard-1-$s").y > 1.1f)
        }
    }

    test("moving parts stay in their sites, including the floor-only projection") {
        fun verify(width: Int, height: Int, render: (ExhibitFrame) -> Unit) {
            val parts = ExhibitFrame().also(render).boxes
            check(parts.size <= 125 && parts.size == parts.map { it.key }.distinct().size)
            for (p in parts) {
                val transform = p.transform(BlockFace.SOUTH)
                for (i in 0..7) {
                    val corner = Vector3f(if (i and 1 == 0) 0f else 1f, if (i and 2 == 0) 0f else 1f, if (i and 4 == 0) 0f else 1f)
                    val point = transform.leftRotation.transform(corner.mul(transform.scale)).add(transform.translation)
                    val z = if (p.key.startsWith("light-")) .52f..2.40f else -.651f.. .651f
                    check(abs(point.x) <= width * .5f + .001f && point.y in -.001f..height + .001f && point.z in z) {
                        "${p.key} outside $width × $height at $point"
                    }
                }
            }
        }
        for (n in 0..20) {
            verify(7, 5) { GothicGuards().drawStage(it, n / 20.0) }
            verify(5, 5) { GothicWindow().projection(it, n / 10.0 - 1) }
        }
        for (t in 0..204 step 4) {
            verify(5, 5) { GothicDock().drawStage(it, t) }
            verify(3, 4) { GothicStasis().drawStage(it, 3, t) }
            if (t <= 172) verify(3, 3) { GothicScribe().drawStage(it, t, -.33, "Летопись") }
        }
    }
})
