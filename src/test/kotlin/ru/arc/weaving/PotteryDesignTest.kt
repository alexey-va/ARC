package ru.arc.weaving

import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.shouldBe
import org.bukkit.block.BlockFace
import org.joml.Vector3f
import ru.arc.weaving.PotteryField.*
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.hypot

private fun PotteryDesign.parts(product: Boolean = true, phase: Double = 0.0) =
    ExhibitFrame().also { draw(it, product, phase) }.boxes

private fun PotteryDesign.at(field: PotteryField, value: Int) = adjust(field, value - this[field])

private fun List<LoomDisplayPart>.checkFitsAnchor() {
    var bottom = Float.POSITIVE_INFINITY
    for (face in listOf(BlockFace.NORTH, BlockFace.EAST, BlockFace.SOUTH, BlockFace.WEST)) for (part in this) {
        check(part.ticks == 0)
        val t = part.transform(face)
        for (x in 0..1) for (y in 0..1) for (z in 0..1) {
            val point = Vector3f(t.scale).mul(x.toFloat(), y.toFloat(), z.toFloat())
            t.leftRotation.transform(point).add(t.translation)
            check(abs(point.x) <= .5 && abs(point.z) <= .5 && point.y in -.000001f..1f) { "$face / $part / $point" }
            bottom = minOf(bottom, point.y)
        }
    }
    check(abs(bottom) < .000001f)
}

class PotteryDesignTest : FunSpec({
    test("the versioned recipe is canonical, bounded and rejects unknown choices or Unicode digits") {
        val raw = PotteryDesign().encode()
        raw shouldBe "v2-043333320101"
        PotteryDesign.presets.first() shouldBe PotteryDesign()
        PotteryDesign.presets.map { it[SHAPE] } shouldBe (0 until SHAPE.count).toList()
        for (bad in listOf("", "v1-4444", raw.dropLast(1), raw + "0", " $raw", raw.drop(3), "v3-" + raw.drop(3))) {
            PotteryDesign.decode(bad) shouldBe null
        }
        for (field in PotteryField.entries) {
            val position = 3 + field.ordinal
            for (bad in listOf(field.count.toString(), "/", "٠", "０", " ", "\n")) {
                PotteryDesign.decode(raw.replaceRange(position, position + 1, bad)) shouldBe null
            }
        }
    }

    test("every click changes precisely one control and all of its choices look different") {
        val design = PotteryDesign()
        for (field in PotteryField.entries) {
            val variants = (0 until field.count).map { design.adjust(field, it) }
            variants.map { it.value(field) }.distinct().size shouldBe field.count
            variants.map { it.parts() }.distinct().size shouldBe field.count
            variants.last() shouldBe design.adjust(field, -1)
            variants.last().adjust(field, 1) shouldBe design
            design.adjust(field, Int.MIN_VALUE) shouldBe design.adjust(field, Int.MIN_VALUE % field.count)
            for (v in variants) {
                for (other in PotteryField.entries) if (field != other) v[other] shouldBe design[other]
                PotteryDesign.decode(v.encode()) shouldBe v
                check(v.title.length in 1..42)
            }
        }
    }

    test("the carried product restores the exact vessel, independently of the wheel and its rotation") {
        val home = makerExhibit(33) as MakerPottery
        for (d in PotteryDesign.presets + PotteryDesign("566666647573")) {
            val item = checkNotNull(ExhibitProduct.create(d.encode(), d.title))
            home.restore(item.blueprint, true)
            home.product shouldBe true
            home.blueprint() shouldBe d.encode()
            val placed = ExhibitFrame().also(home::draw).boxes
            placed shouldBe d.parts()
            val onWheel = d.parts(product = false).associateBy { it.key }
            placed.checkFitsAnchor()
            check(placed.size >= 56)
            val scale = listOf(.625f, .76f, .70f, .625f, .66f, .76f)[d[SHAPE]]
            for (p in placed) {
                val shown = onWheel.getValue(p.key)
                check(abs((shown.y - POTTERY_WHEEL_BASE + .006) * scale - p.y) < .00001)
                shown.copy(x = shown.x * scale, y = p.y, z = shown.z * scale, width = shown.width * scale,
                    height = shown.height * scale, depth = shown.depth * scale, ticks = 0) shouldBe p
            }
            home.restore(item.blueprint, false)
            home.product shouldBe false
            home.blueprint() shouldBe "v1-3212"
        }
        home.restore("v2-999999999999", true)
        home.product shouldBe true
        ExhibitFrame().also(home::draw).boxes.none { it.key == "stamp-button" } shouldBe true
    }

    test("all 625 old vases keep their v1 profile, fit a single block and leave the home wheel editable") {
        val home = MakerPottery()
        for (n in 0 until 625) {
            val profile = n.toString(5).padStart(4, '0')
            home.restore("v1-$profile", true)
            home.blueprint() shouldBe "v1-$profile"
            val old = ExhibitFrame().also(home::draw).boxes
            old.checkFitsAnchor()
            old.single { it.key == "clay4-0" }.width shouldBe (.61 + .107 * profile[0].digitToInt()).toFloat() * .68f
            home.restore("v1-$profile", false)
            home.profile shouldBe profile
        }
    }

    test("corner cases fit a rotating bay, keep stable display keys and stay inside the part budget") {
        val dimensions = listOf(HEIGHT, BASE, BELLY, SHOULDERS, NECK, RIM)
        for (preset in PotteryDesign.presets) for (mask in 0 until (1 shl dimensions.size)) {
            var d = preset.at(FOOT, mask % FOOT.count).at(HANDLES, mask % HANDLES.count)
                .at(PATTERN, mask % PATTERN.count)
            for ((bit, field) in dimensions.withIndex()) {
                d = d.at(field, if (mask and (1 shl bit) == 0) 0 else field.count - 1)
            }
            val scene = d.parts(false)
            val keys = scene.map { it.key }
            check(scene.size <= 125 && keys.distinct().size == keys.size)
            d.parts(false, PI * .63).map { it.key } shouldBe keys
            val product = d.parts()
            product.checkFitsAnchor()
            val visible = product.mapTo(hashSetOf()) { it.key }
            for (part in scene) {
                check(part.width > 0 && part.depth > 0 && part.height > 0)
                val t = part.transform(BlockFace.SOUTH)
                for (x in 0..1) for (y in 0..1) for (z in 0..1) {
                    val point = Vector3f(t.scale).mul(x.toFloat(), y.toFloat(), z.toFloat())
                    t.leftRotation.transform(point).add(t.translation)
                    // Radius bounds the whole sweep, including angles between sampled frames.
                    if (part.key in visible) check(hypot(point.x, point.z) <= .64f) { "$d / $part / $point" }
                    check(abs(point.x) <= 1.5 && abs(point.z) <= .65 && point.y in 0f..2.98f) { "$d / $part / $point" }
                }
            }
        }
    }

    test("the small shelf samples have a common contact plane and never include a workbench") {
        val f = ExhibitFrame()
        for ((i, d) in PotteryDesign.presets.withIndex()) {
            val start = f.boxes.size
            d.drawSample(f, "s$i", .0, 1.25, .0, .68)
            val sample = f.boxes.drop(start)
            check(sample.size in 1..18 && sample.all { it.key.startsWith("s$i-") && it.ticks == 0 })
            check(abs(sample.minOf { it.y - it.height / 2 } - 1.25) < .00001)
        }
        f.boxes.map { it.key }.distinct().size shouldBe f.boxes.size
    }
})
