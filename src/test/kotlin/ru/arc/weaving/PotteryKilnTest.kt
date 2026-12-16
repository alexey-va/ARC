package ru.arc.weaving

import io.kotest.assertions.throwables.shouldThrow
import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.shouldBe
import net.kyori.adventure.text.Component
import org.bukkit.Location
import org.bukkit.Material
import org.bukkit.block.BlockFace
import org.bukkit.inventory.ItemStack
import org.joml.Vector3f
import ru.arc.paper.testing.MockBukkitTestRuntime
import ru.arc.weaving.LoomPattern.Exchange
import ru.arc.weaving.PotteryButton.*
import ru.arc.weaving.PotterySession.Action
import ru.arc.weaving.PotterySession.Page
import kotlin.math.abs

private fun confirmedWheel(creative: Boolean) = PotterySession(PotteryStudio.STARTER, 0).apply {
    click(START, creative, 6)
    repeat(6) { press(true, 12L + 6 * it) }
    click(PATTERN, creative, 48)
    click(KILN, creative, 54)
    page shouldBe Page.CONFIRM
}

class PotteryKilnTest : FunSpec({
    test("ten whole seconds with no active guide or pickup before the kiln finishes") {
        val at = Location(null, 0.0, 0.0, 0.0)
        for (free in listOf(false, true)) {
            val wheel = confirmedWheel(free)
            val cost = if (free) "Без глины" else "8 комков глины"
            val fire = wheel.panelLayout(cost).buttons.single { it.action == FIRE }.rect
            val design = wheel.design
            val calls = mutableListOf<Boolean>()
            fun tap(button: PotteryButton, tick: Long) = wheel.click(button, free, tick) { calls.add(it) }
            tap(FIRE, 61) shouldBe Action.BUSY
            tap(FIRE, 62) shouldBe Action.FIRE
            for (age in 0L..199L) {
                wheel.advance(62 + age) shouldBe (age > 0 && age % 20 == 0L)
                wheel.page shouldBe Page.FIRING
                wheel.secondsLeft shouldBe 10 - (age / 20).toInt()
                tap(TAKE, 62 + age) shouldBe Action.BUSY
                tap(FIRE, 62 + age) shouldBe Action.BUSY
                tap(PATTERN, 62 + age) shouldBe Action.BUSY
            }
            val waiting = wheel.panelLayout(cost)
            waiting.labels.first().text shouldBe Component.text("Обжиг · 1 с", waiting.labels.first().text.color())
            waiting.guidePoint(at, BlockFace.SOUTH) shouldBe null
            ExhibitFrame().apply { potteryTablet(waiting) }.focus shouldBe null
            wheel.advance(262) shouldBe true
            wheel.advance(266) shouldBe false
            wheel.page shouldBe Page.FIRED
            wheel.design shouldBe design
            calls shouldBe listOf(false)
            val ready = wheel.panelLayout(cost)
            check(ready.guidePoint(at, BlockFace.SOUTH) != null)
            ExhibitFrame().apply { potteryTablet(ready) }.focus shouldBe "tablet-TAKE"
            for (button in waiting.buttons + ready.buttons) check(abs(button.rect.center.y - fire.center.y) > fire.height)
            tap(TAKE, 266) shouldBe Action.TAKE
            tap(TAKE, 266) shouldBe Action.BUSY
            tap(TAKE, 280) shouldBe Action.BUSY
            calls shouldBe listOf(false, true)
        }
    }

    test("cancellation, departure, changed mode and uncertain writes cannot deliver later") {
        for (free in listOf(false, true)) {
            for (ready in listOf(false, true)) for (cancel in listOf(false, true)) {
                val wheel = confirmedWheel(free)
                wheel.click(FIRE, free, 62) { true } shouldBe Action.FIRE
                if (ready) wheel.advance(262)
                if (cancel) wheel.click(CANCEL, free, if (ready) 270 else 90) shouldBe Action.LEAVE
                else wheel.close()
                wheel.advance(500) shouldBe false
                wheel.click(TAKE, free, 510) { error("stale pickup") } shouldBe Action.BUSY
            }
            val wheel = confirmedWheel(free)
            wheel.click(FIRE, free, 62) { true }
            wheel.advance(262)
            wheel.click(TAKE, !free, 262) { error("changed terms") } shouldBe Action.LEAVE
            wheel.click(TAKE, free, 270) { true } shouldBe Action.BUSY
        }
        val wheel = confirmedWheel(false)
        wheel.click(FIRE, false, 62) { true }
        wheel.advance(262)
        shouldThrow<IllegalStateException> { wheel.click(TAKE, false, 262) { error("unknown outcome") } }
        wheel.click(TAKE, false, 270) { true } shouldBe Action.BUSY
    }

    test("both checks use fresh inventory and a retry exchanges once without another wait") {
        MockBukkitTestRuntime.open().use { paper ->
            val inventory = paper.addPlayer("Potter").inventory
            val clay = WorkshopMaterial("CLAY_BALL", ItemStack(Material.CLAY_BALL), 8)
            val wheel = confirmedWheel(false)
            fun tap(button: PotteryButton, tick: Long) = wheel.click(button, false, tick) { collect ->
                wheel.design.kilnExchange(inventory, clay, false, collect) is Exchange.Ready
            }
            fun fill(amount: Int) {
                inventory.storageContents = Array(inventory.storageContents.size) {
                    if (it == 0) ItemStack(Material.CLAY_BALL, amount) else ItemStack(Material.STONE, 64)
                }
            }
            fill(7)
            tap(FIRE, 62) shouldBe Action.BLOCKED
            clay.count(inventory.storageContents) shouldBe 7
            fill(9)
            tap(KILN, 70)
            tap(FIRE, 78) shouldBe Action.BLOCKED
            clay.count(inventory.storageContents) shouldBe 9
            fill(8) // The exact payment frees the only slot. Ignition must leave it untouched.
            tap(KILN, 86)
            tap(FIRE, 94) shouldBe Action.FIRE
            clay.count(inventory.storageContents) shouldBe 8
            wheel.advance(294)
            fill(7)
            tap(TAKE, 294) shouldBe Action.BLOCKED
            clay.count(inventory.storageContents) shouldBe 7
            fill(9)
            tap(TAKE, 298) shouldBe Action.BLOCKED
            clay.count(inventory.storageContents) shouldBe 9
            wheel.page shouldBe Page.FIRED
            inventory.clear(1)
            tap(TAKE, 302) shouldBe Action.TAKE
            tap(TAKE, 308) shouldBe Action.BUSY
            clay.count(inventory.storageContents) shouldBe 1
            val kit = checkNotNull(inventory.getItem(1))
            kit.amount shouldBe 1
            ExhibitProduct.read(kit.persistentDataContainer)?.blueprint shouldBe wheel.design.encode()
            val free = confirmedWheel(true)
            fun creative(button: PotteryButton, tick: Long) = free.click(button, true, tick) { collect ->
                free.design.kilnExchange(inventory, clay, true, collect) is Exchange.Ready
            }
            fill(7)
            creative(FIRE, 62) shouldBe Action.BLOCKED
            inventory.clear(0)
            creative(KILN, 70)
            creative(FIRE, 78) shouldBe Action.FIRE
            free.advance(278)
            clay.count(inventory.storageContents) shouldBe 0
            creative(TAKE, 278) shouldBe Action.TAKE
            Cabinet.from(checkNotNull(inventory.getItem(0))) shouldBe Cabinet.POTTERY
        }
    }

    test("the shelf supports each fired form and only the four flames move during the wait") {
        for (design in PotteryDesign.presets + PotteryStudio.STARTER) {
            val view = ExhibitFrame().apply { studioKiln(design, 10) }
            val cool = ExhibitFrame().apply { studioKiln(design, 1) }
            val item = ExhibitFrame().apply { design.draw(this, true, 0.0) }
            val parts = view.boxes.associateBy { it.key }
            parts.size shouldBe view.boxes.size
            val shelf = parts.getValue("kiln-shelf")
            val top = shelf.y + shelf.height / 2
            val vessel = item.boxes.map { parts.getValue(it.key) }
            check(abs(vessel.minOf { it.y - it.height / 2 } - top) < .001)
            val roof = parts.getValue("kiln-roof")
            val ceiling = roof.y - roof.height / 2
            val wall = parts.getValue("kiln-wall1")
            val inside = wall.x - wall.width / 2
            val back = parts.getValue("kiln-back")
            val lintel = parts.getValue("kiln-lintel")
            for (part in vessel) {
                val t = part.transform(BlockFace.SOUTH)
                for (i in 0..7) {
                    val p = Vector3f((i and 1).toFloat(), (i shr 1 and 1).toFloat(), (i shr 2).toFloat())
                    t.leftRotation.transform(p.mul(t.scale)).add(t.translation)
                    check(p.y >= top - .001f && p.y < ceiling - .02f && abs(p.x) < inside &&
                        p.z > back.z + back.depth / 2 && p.z < lintel.z - lintel.depth / 2) {
                        "${design.title} ${part.key} outside kiln at $p"
                    }
                }
            }
            check(item.boxes.none { it.key.startsWith("kiln-") || it.key.startsWith("wheel") })
            check(view.boxes.all { it.y + it.height / 2 <= 3f && it.width > 0 && it.height > 0 && it.depth > 0 })
            view.boxes.zip(cool.boxes).filter { (hot, cold) -> hot != cold }.map { it.first.key } shouldBe
                listOf("kiln-flame-1", "kiln-core-1", "kiln-flame1", "kiln-core1")
        }
    }
})
