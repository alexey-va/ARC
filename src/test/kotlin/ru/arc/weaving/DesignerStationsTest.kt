package ru.arc.weaving

import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.shouldBe
import org.bukkit.Material
import org.bukkit.block.BlockFace
import org.joml.Vector3f
import kotlin.math.abs

private fun designerFrame(number: Int, code: String, product: Boolean = true): ExhibitFrame {
    val piece = designerExhibit(number) as DesignerStation
    piece.restore(code, product)
    piece.publicUse shouldBe product
    return ExhibitFrame().also(piece::draw)
}

private fun ExhibitFrame.checkDesignerBounds(width: Int, height: Int) {
    val ids = boxes.map { it.key } + labels.map { it.key }
    check(ids.toSet().size == ids.size && boxes.size in 20..125)
    for (p in boxes) {
        check(p.material != Material.AIR && p.width > 0 && p.height > 0 && p.depth > 0)
        val t = p.transform(BlockFace.SOUTH)
        for (x in 0..1) for (y in 0..1) for (z in 0..1) {
            val v = t.leftRotation.transform(Vector3f(t.scale).mul(x.toFloat(), y.toFloat(), z.toFloat())).add(t.translation)
            check(abs(v.x) <= width * .5 + .0001 && v.y in -.0001f..height.toFloat() && abs(v.z) <= .6501) {
                "${p.key} outside ${width}×${height} at $v"
            }
        }
    }
}

class DesignerStationsTest : FunSpec({
    test("the shuttle changes banks, unpicks mistakes and leaves the chosen crest and cloth on a hanging") {
        val blank = DesignerWeave().touch(.0, left = true)
        val threaded = blank.touch(.89, left = false)
        threaded.tone shouldBe 2
        threaded.motif shouldBe 1
        threaded.touch(-.9, false) shouldBe threaded
        val row = threaded.touch(.9, false)
        row.touch(.9, false) shouldBe row
        row.touch(.0, true) shouldBe threaded
        val cloth = (1..9).fold(threaded) { previous, _ -> previous.touch(previous.nextBank.toDouble(), false) }
        cloth.complete shouldBe true
        DesignerWeave.read(cloth.code()) shouldBe cloth
        DesignerWeave.read("w1107") shouldBe null
        val partial = designerFrame(37, row.code(), false)
        val complete = designerFrame(37, cloth.code())
        check(partial.boxes.single { it.key == "cloth" }.height < complete.boxes.single { it.key == "cloth" }.height)
        complete.boxes.single { it.key == "cloth" }.material shouldBe Material.CYAN_WOOL
        complete.boxes.any { it.key == "shuttle" } shouldBe false
        complete.boxes.count { it.key.startsWith("fringe") } shouldBe 11
        partial.checkDesignerBounds(3, 5)
        complete.checkDesignerBounds(3, 5)
    }

    test("the upholstery guide follows the remaining real tacks, then a button and the press, never the product") {
        val chair = DesignerChair()
        fun guide(cover: DesignerUpholstery, finished: Boolean = false): DesignerChair.Guide? {
            chair.restore(cover.code(), finished)
            return chair.guide(ExhibitFrame().also(chair::draw))
        }
        for (mask in 0..14) {
            val cover = DesignerUpholstery(corners = mask)
            val next = checkNotNull(guide(cover))
            val part = next.part
            next.stage shouldBe "Угол ${mask.countOneBits() + 1}/4"
            val touched = cover.touch(part.x.toDouble(), part.y.toDouble(), false)
            touched.corners.countOneBits() shouldBe mask.countOneBits() + 1
        }
        val taut = DesignerUpholstery(corners = 15)
        val button = checkNotNull(guide(taut)).part
        button.key shouldBe "button4"
        val ready = taut.touch(button.x.toDouble(), button.y.toDouble(), false)
        val press = checkNotNull(guide(ready)).part
        press.key shouldBe "press-knob"
        (press.x > .82f) shouldBe true
        guide(ready, finished = true) shouldBe null
    }

    test("upholstery requires four different corners and preserves only the buttons actually pressed") {
        var chair = DesignerUpholstery().touch(-1.1, 1.53, false).touch(.0, 2.0, true)
        chair.touch(.0, 2.203, false) shouldBe chair
        for (x in listOf(-.39, .39)) for (y in listOf(1.86, 2.54)) {
            chair = chair.touch(x, y, false)
        }
        chair.taut shouldBe true
        chair.ready shouldBe false
        chair = chair.touch(.0, 2.203, false).touch(-.344, 2.48, false).touch(.343, 1.92, false)
        chair.ready shouldBe true
        chair.buttons shouldBe 84
        chair.touch(.0, 2.203, false).buttons shouldBe 68
        DesignerUpholstery.read(chair.code()) shouldBe chair
        DesignerUpholstery.read("u100f200") shouldBe null
        DesignerUpholstery.read("u100e001") shouldBe null
        val piece = designerFrame(38, chair.code())
        piece.boxes.single { it.key == "seat" }.material shouldBe Material.CYAN_WOOL
        piece.boxes.single { it.key == "button4" }.material shouldBe Material.IRON_BLOCK
        piece.boxes.count { it.key.startsWith("button") } shouldBe 3
        check(piece.boxes.single { it.key == "pad4" }.z < piece.boxes.single { it.key == "pad3" }.z)
        piece.checkDesignerBounds(3, 3)
        designerFrame(38, chair.code(), false).checkDesignerBounds(3, 3)
    }

    test("the eight pins rotate in order and animate the hinged puppet only on their own beat") {
        val drum = listOf(-.8, .0, .8, .8, .0, -.8, .8, .0)
            .fold(DesignerDrum()) { d, x -> d.touch(x, false) }
        drum.full shouldBe true
        drum.pins shouldBe "01221021"
        drum.touch(-.8, false) shouldBe drum
        drum.touch(.0, true).pins shouldBe "0122102"
        DesignerDrum.read(drum.code()) shouldBe drum
        DesignerDrum.read("a1012210212") shouldBe null
        DesignerDrum.read("a12A") shouldBe null
        fun frame(beat: Double) = ExhibitFrame().apply { drawAutomaton(drum, beat, true) }
        fun part(beat: Double, key: String) = frame(beat).boxes.single { it.key == key }
        val upright = part(.0, "head")
        check(part(.5, "head").z > upright.z + .08)
        check(part(1.25, "boot1").y > part(1.25, "boot-1").y)
        check(part(2.5, "glove1").y > upright.y)
        part(8.0, "head") shouldBe upright
        for (beat in 0..7) {
            val pins = frame(beat.toDouble()).boxes.filter { it.key.startsWith("pin") && !it.key.startsWith("pin-joint") }
            pins.maxBy { it.z }.key shouldBe "pin$beat"
        }
        for (tick in 0..192 step 4) frame(tick / 24.0).checkDesignerBounds(3, 4)
        designerFrame(39, drum.code(), false).checkDesignerBounds(3, 4)
    }

    test("the four sample panels control distinct parts and all 108 signed combinations fit the table") {
        for (k in 0..3) {
            DesignerModel.panel(if (k < 2) -1.91 else 1.91, if (k % 2 == 0) 1.7 else 2.69) shouldBe k
            DesignerModel().select(k, false).select(k, true) shouldBe DesignerModel()
        }
        DesignerModel.panel(.0, 1.8) shouldBe null
        val codes = mutableSetOf<String>()
        for (a in 0..2) for (b in 0..2) for (c in 0..2) for (d in 0..3) {
            val model = DesignerModel(a, b, c, d)
            val print = DesignerPrint.sign(model, "Maker_77", null)
            codes.add(print.code())
            DesignerPrint.read(print.code()) shouldBe print
            designerFrame(40, print.code()).checkDesignerBounds(5, 4)
            designerFrame(40, DesignerDesk(model, print).code(), false).checkDesignerBounds(5, 4)
        }
        codes.size shouldBe 108
    }

    test("the signed series survives edits and a reload, without retaining paper or arbitrary formatting") {
        val first = DesignerDesk(DesignerModel(2, 1, 2, 3)).seal("Maker_77", " Северный | свет ")
        val proof = checkNotNull(first.saved)
        proof.name shouldBe "Северный  свет"
        val draft = first.copy(draft = first.draft.select(1, false))
        val recovered = checkNotNull(DesignerDesk.read(draft.code()))
        recovered shouldBe draft
        recovered.recall() shouldBe first
        recovered.recall().seal("Maker_77", null).saved shouldBe proof
        val copy = designerFrame(40, proof.code())
        copy.labels.single().text shouldBe "Maker_77"
        copy.boxes shouldBe designerFrame(40, checkNotNull(recovered.saved).code()).boxes
        DesignerDesk.read("s10000|bad") shouldBe null
        DesignerPrint.read("d1|9999|A|B") shouldBe null
        DesignerPrint.read("d1|0123|A|§cB") shouldBe null
        DesignerPrint.read("d1|0123|A|B|C") shouldBe null
    }
})
