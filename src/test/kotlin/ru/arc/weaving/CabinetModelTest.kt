package ru.arc.weaving

import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.shouldBe
import org.bukkit.Material
import org.bukkit.block.BlockFace
import org.joml.Vector3f
import kotlin.math.abs

class CabinetModelTest : FunSpec({
    for (kind in Cabinet.entries) {
        val closed = CabinetModel.parts(kind, false)
        val open = CabinetModel.parts(kind, true)

        test("$kind moves only a fitted drawer, retaining all display identities and materials") {
            closed.map { it.key }.distinct().size shouldBe closed.size
            open.map { it.key } shouldBe closed.map { it.key }
            closed.count { it.key.startsWith("drawer-") } shouldBe if (kind.openFrame) 0 else 6
            for ((before, after) in closed.zip(open)) {
                if (before.key.startsWith("drawer-")) {
                    before.ticks shouldBe 6
                    after shouldBe before.copy(z = before.z + .235f)
                } else {
                    if (!before.key.startsWith("clock-7-hand-") && !before.key.startsWith("exhibit-")) before.ticks shouldBe 0
                    check(before.ticks in 0..59)
                    after shouldBe before
                }
            }
        }

        if (kind.openFrame) test("$kind stands independently without the shared drawer box") {
            val support = CabinetModel.parts(kind, false, includeExhibit = false)
            closed shouldBe open
            check(closed.none { it.key.startsWith("drawer-") || it.key in setOf("case", "back", "frame", "skirt", "inlay") })
            check(support.none { it.width >= 1 && it.height >= .8 && it.depth >= .95 })
            check(closed.any { it.y - it.height / 2 <= .005 }) { "$kind stands above the floor" }
            check(AssemblyPlan(kind.id).steps.take(4).none { "ящик" in it.hint })
        } else test("$kind has a continuous stationary skin over both sides, front, rear and lid of the barrel") {
            val fixed = open.filter { it.ticks == 0 && it.tilt == 0f && it.roll == 0f }
            val sides = fixed.single { it.key == "case" }
            check(sides.width / 2 - abs(sides.x) > .501f && sides.depth / 2 - abs(sides.z) >= .5f)
            check(sides.y - sides.height / 2 <= 0f && sides.y + sides.height / 2 >= 1f)
            val fullWidth = fixed.filter { it.width / 2 - abs(it.x) >= .5f }
            for (sign in listOf(-1, 1)) {
                val strips = fullWidth.filter { sign * it.z + it.depth / 2 > .501f }
                var covered = 0f
                for (p in strips.sortedBy { it.y - it.height / 2 }) {
                    if (covered >= 1f) break // Only the one-block barrel must be hidden.
                    check(p.y - p.height / 2 <= covered + .00001f)
                    covered = maxOf(covered, p.y + p.height / 2)
                }
                check(covered >= 1f)
            }
            val lid = fullWidth.single { it.key == "top" }
            check(lid.depth / 2 - abs(lid.z) >= .5f && lid.y + lid.height / 2 > 1f)
        }

        test("$kind keeps both poses within the placement height and side clearance in every facing") {
            val budget = when (kind) {
                Cabinet.TEA, Cabinet.HERBALIST, Cabinet.GRAMOPHONE -> 32
                Cabinet.THRONE -> 144
                Cabinet.LIBRARY, Cabinet.ORGAN -> 164
                Cabinet.CLOCK -> 136
                Cabinet.ARCHIVE, Cabinet.RELIQUARY -> 50
                else -> 182
            }
            check(closed.size <= budget)
            for (facing in listOf(BlockFace.NORTH, BlockFace.EAST, BlockFace.SOUTH, BlockFace.WEST)) {
                for (p in closed + open) {
                    check(p.width > 0 && p.height > 0 && p.depth > 0)
                    val maxZ = when {
                        p.key.contains("-light-") && kind == Cabinet.SUN_WINDOW -> 2.4f
                        p.key.contains("-seat-") && kind == Cabinet.DUET -> 1.48f
                        p.key.startsWith("exhibit-") -> .75f
                        p.key.startsWith("emperor-boot") -> 1.01f
                        p.key.startsWith("emperor-") -> .69f
                        p.ticks != 0 -> .877f
                        kind.radius == 2 -> .651f
                        else -> .642f
                    }
                    val height = kind.height - if (kind.exhibit == null) .01f else -.0001f
                    val back = if (kind.exhibit != null) -.75f else if (kind.radius == 2) -.541f else -.529f
                    for (v in p.corners(facing)) {
                        val x = v.x * facing.modZ - v.z * facing.modX
                        val z = v.x * facing.modX + v.z * facing.modZ
                        check(abs(x) <= kind.radius + .5061f && v.y in -.0001f..height && z in back..maxZ) {
                            "$kind/${p.key} outside $facing footprint at $v"
                        }
                    }
                }
            }
        }
    }

    test("the four built-in storage fronts keep their drawers, tables show clear space") {
        Cabinet.entries.filter { it.exhibit != null && !it.openFrame }.toSet() shouldBe setOf(
            Cabinet.WARDROBE, Cabinet.SHULKER_RACK, Cabinet.SECRET_PASSAGE, Cabinet.SIDEBOARD,
        )
        for (kind in listOf(Cabinet.BILLIARDS, Cabinet.STAR_COUNCIL, Cabinet.FISHING_PRIZE, Cabinet.BANQUET,
            Cabinet.DIORAMA, Cabinet.PUPPET_STAGE, Cabinet.PHOTO_BOOTH, Cabinet.POTTERY, Cabinet.DRAFTING)
        ) {
            CabinetModel.parts(kind, false, includeExhibit = false) shouldBe emptyList()
            check(CabinetModel.parts(kind, false).none {
                abs(it.x) <= .34 && it.y < .8 && it.y + it.height / 2 > .08
            }) { "$kind lost its open span" }
        }
    }

    test("the dial tracks the local day across noon, midnight, sleep and a full wrap") {
        val samples = mapOf(0L to "06:00", 6000L to "12:00", 12000L to "18:00",
            17999L to "23:59", 18000L to "00:00", 18500L to "00:30", 24000L to "06:00")
        for ((ticks, display) in samples) dialTime(ticks) shouldBe display
        val origin = ClockModel.hands(0)
        origin.map { it.key }.distinct().size shouldBe 4
        origin.all { it.key.startsWith("clock-7-hand-") } shouldBe true
        for (minute in 0 until 1440) {
            val hands = ClockModel.hands(minute)
            check(hands.map { it.key } == origin.map { it.key })
            check(hands.all { it.z + it.depth / 2 < .643f })
        }
        fun tip(minute: Int, name: String) = ClockModel.hands(minute).single { it.key == "clock-7-hand-$name-tip" }
        check(tip(15, "minute").x > .6f && tip(45, "minute").x < -.6f)
        check(tip(180, "hour").x > .4f && tip(540, "hour").x < -.4f)
        check(tip(360, "hour").y < tip(0, "hour").y)
        ClockModel.hands(720) shouldBe origin
    }

    test("taking the seat hides just the regalia, leaving the eagle and sliding drawer intact") {
        for (open in listOf(false, true)) {
            for (kind in Cabinet.entries) {
                val idle = CabinetModel.parts(kind, open)
                val occupied = CabinetModel.parts(kind, open, occupied = true)
                val figure = idle.filter { it.key.startsWith("emperor-") }
                figure.isNotEmpty() shouldBe (kind == Cabinet.THRONE)
                occupied shouldBe idle.filterNot { it.key.startsWith("emperor-") }
                if (kind == Cabinet.THRONE) {
                    occupied.count { it.key.startsWith("eagle-head") } shouldBe 2
                    occupied.count { it.key.startsWith("drawer-") } shouldBe 6
                }
            }
        }
    }

    test("the eagle heads are exact mirrors except for the single eye on the viewer's right") {
        val parts = CabinetModel.parts(Cabinet.THRONE, false)
        val eagle = parts.filter { it.key.startsWith("eagle-") }
        check(eagle.none { it.key.startsWith("eagle-hood") })
        for (detail in listOf("neck", "head", "crest", "beak", "hook")) {
            val left = eagle.single { it.key == "eagle-$detail-1" }
            val right = eagle.single { it.key == "eagle-${detail}1" }
            check(left.x < 0 && right.x > 0)
            left shouldBe right.copy(key = left.key, x = -right.x, roll = 0f - right.roll)
        }
        val eye = eagle.single { it.key.startsWith("eagle-eye") }
        check(eye.x > 0)
        eye.material shouldBe Material.BLACK_CONCRETE
        eye.height shouldBe eye.width
        val lights = parts.filter { it.key.startsWith("emperor-eye") }
        lights.size shouldBe 2
        check(lights.all { it.lit && it.height > .03f })
    }

    test("the regent's boots clear the drawer through its whole travel") {
        val open = CabinetModel.parts(Cabinet.THRONE, true)
        val drawerTop = open.filter { it.key.startsWith("drawer-") }
            .flatMap { it.corners(BlockFace.SOUTH) }.maxOf { it.y }
        val boots = open.filter { it.key.startsWith("emperor-boot") }
        check(boots.isNotEmpty())
        check(boots.flatMap { it.corners(BlockFace.SOUTH) }.minOf { it.y } > drawerTop + .02f)
    }

    test("throne clears the seated player's shoulders and back above the velvet cushion") {
        val parts = CabinetModel.parts(Cabinet.THRONE, false, occupied = true)
        val seat = parts.single { it.key == "top" }
        seat.material shouldBe Material.RED_WOOL
        check(abs(seat.y + seat.height / 2 - 1.07f) < .0001f)
        for (part in parts) {
            val points = part.corners(BlockFace.SOUTH)
            if (points.maxOf { it.y } <= 1.0701f) continue
            check(points.maxOf { it.z } <= -.29f || points.maxOf { it.x } <= -.315f || points.minOf { it.x } >= .315f) {
                "${part.key} crosses the seat"
            }
        }
    }
})

internal fun LoomDisplayPart.corners(face: BlockFace): List<Vector3f> {
    val t = transform(face)
    // Bounds of the baked 1.21.11 models. Partial blocks occupy only part of the unit cube.
    val inset = when {
        material == Material.CANDLE -> .4375f
        material.name.startsWith("POTTED_") -> .1625f
        else -> 0f
    }
    val top = if (material == Material.CANDLE) .4375f else 1f
    return List(8) { i ->
        val v = Vector3f(
            if (i and 1 == 0) inset else 1f - inset,
            if (i and 2 == 0) 0f else top,
            if (i and 4 == 0) inset else 1f - inset,
        ).mul(t.scale)
        t.leftRotation.transform(v).add(t.translation)
    }
}
