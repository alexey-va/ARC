package ru.arc.weaving

import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.shouldBe
import io.mockk.every
import io.mockk.mockk
import io.mockk.verify
import net.kyori.adventure.text.Component
import org.bukkit.Material
import org.bukkit.Sound
import org.bukkit.block.Barrel
import org.bukkit.entity.Player
import org.bukkit.inventory.ItemStack
import ru.arc.paper.testing.MockBukkitTestRuntime
import java.util.UUID
import kotlin.math.abs

class SalonExhibitsTest : FunSpec({
    fun pose(show: Exhibit) = ExhibitFrame().also(show::draw).boxes.associateBy { it.key }

    test("a take retains simultaneous parts and rests; corrupt and excessively dense takes are rejected") {
        val take = SalonScore(24)
        take.begin(100)
        take.add(112, 6)
        take.add(112, 18)
        take.add(128, 22)
        val encoded = take.end()
        encoded shouldBe "0,6;0,18;16,22"
        val score = SalonScore(24).apply { load(encoded) }
        score.start(900) shouldBe true
        val heard = mutableListOf<Int>()
        score.advance(900) { heard += it }
        score.advance(912) { heard += it }
        heard shouldBe listOf(6, 18)
        score.advance(917) { heard += it }
        heard shouldBe listOf(6, 18, 22)
        score.advance(924) { heard += it }
        score.playing shouldBe false
        score.begin(950)
        score.end() shouldBe null
        score.start(960) shouldBe true
        score.advance(1200) { error("Do not burst stale notes into a newly visible scene") }
        for (invalid in listOf("0,24", "0,-1", "200,2;50,2", "601,0", "0,1;0,1;0,1;0,1;0,1", "0,1;", "x")) {
            SalonScore(24).apply { load(invalid) }.hasTake shouldBe false
        }
        take.begin(1300)
        repeat(121) { take.add(1300L + it * 4, it % 24) }
        take.full(1790) shouldBe true
        val limit = checkNotNull(take.end())
        limit.split(';').size shouldBe 120
        SalonScore(24).apply { load(limit) }.hasTake shouldBe true
    }

    test("all 24 physical keys can be played from the two benches, with a white target in front of each accidental") {
        val resting = pose(salonExhibit(22))
        for (key in 0..23) {
            val part = resting.getValue("key$key")
            SalonKeys.note(part.x.toDouble(), part.z.toDouble()) shouldBe key
            if (key !in SalonKeys.whites) check(SalonKeys.note(part.x.toDouble(), .52) in SalonKeys.whites)
        }
        for (side in listOf(-1, 1)) {
            val seat = resting.getValue("seat-velvet$side")
            seat.x shouldBe (SalonKeys.SEAT_X * side).toFloat()
            seat.z shouldBe SalonKeys.SEAT_Z.toFloat()
            check(abs(seat.y + seat.height / 2 - SalonKeys.SEAT_Y) < .000001)
        }
    }

    test("the owner records both players and a guest can replay the chord with both keys visibly depressed") {
        withSalon { c, owner, guest ->
            val piano = salonExhibit(22)
            val record = ExhibitClick(owner, true, .0, 1.69, .1)
            piano.click(c, record)
            piano.click(c, ExhibitClick(owner, false, -.43, 1.27, .528))
            piano.click(c, ExhibitClick(guest, false, .43, 1.27, .528))
            piano.click(c, ExhibitClick(guest, true, .0, 1.69, .1))
            verify(exactly = 0) { c.write(any(), any()) }
            piano.click(c, record)
            val restored = salonExhibit(22)
            restored.load(c)
            val idle = pose(restored)
            restored.click(c, ExhibitClick(guest, false, .0, 1.69, .1))
            val playing = pose(restored)
            val depressed = idle.keys.filter { it.startsWith("key") && playing.getValue(it).y < idle.getValue(it).y }
            depressed.size shouldBe 2
            check(depressed.any { idle.getValue(it).x < 0 } && depressed.any { idle.getValue(it).x > 0 })
            every { c.now } returns 26L
            restored.tick(c) shouldBe true
            pose(restored) shouldBe idle
            restored.tick(c) shouldBe false
        }
    }

    test("two puppets move independently, scene changes keep both positions and every cue decodes without prior state") {
        var stage = SalonStage()
        stage = SalonStage.from(stage.aim(-1.32, false))
        stage shouldBe SalonStage(0, 4, 2)
        stage = SalonStage.from(stage.aim(.37, false))
        stage shouldBe SalonStage(0, 4, 0)
        repeat(3) { i ->
            stage = SalonStage.from(stage.aim(0.0, true))
            stage shouldBe SalonStage((i + 1) % 3, 4, 0)
        }
        for (cue in 0 until 300) SalonStage.from(cue).cue(cue % 4) shouldBe cue
    }

    test("theatre restores scenery and puppet poses from the cord without letting a visitor overwrite the play") {
        withSalon { c, owner, guest ->
            val theatre = salonExhibit(19)
            val cord = ExhibitClick(owner, true, 2.2, 1.82, .56)
            theatre.click(c, cord)
            theatre.click(c, ExhibitClick(owner, true, -1.82, 2.0, .4))
            theatre.click(c, ExhibitClick(guest, false, .451, 2.0, .32))
            theatre.click(c, cord)
            theatre.click(c, cord)
            theatre.click(c, cord)
            val restored = salonExhibit(19)
            restored.load(c)
            restored.click(c, ExhibitClick(guest, false, 2.18, 1.9, .56))
            val active = pose(restored)
            check("tree0" in active && "port" !in active)
            active.getValue("head1").x shouldBe .45f
            active.getValue("head0").x shouldBe -.85f
            check(active.getValue("head1").y > active.getValue("head0").y)
            every { c.now } returns 36L
            restored.tick(c)
            val rest = pose(restored)
            rest.getValue("head0").y shouldBe rest.getValue("head1").y
            verify(exactly = 1) { c.write("performance", any()) }
        }
    }

    test("every indexed place can travel to a friend and each portion makes the dish smaller") {
        for (i in 0 until SalonCarousel.SIZE) for (j in 0 until SalonCarousel.SIZE) {
            val x = SalonCarousel.x(i, j.toDouble())
            val z = SalonCarousel.z(i, j.toDouble())
            SalonCarousel.plate(x, z, j.toDouble()) shouldBe i
            SalonCarousel.plate(x, z, .0) shouldBe (i + j) % SalonCarousel.SIZE
        }
        SalonCarousel.plate(2.2, .0, .0) shouldBe null
        for (amount in 2..64) check(SalonCarousel.portionSize(amount - 1) < SalonCarousel.portionSize(amount))
    }

    test("the carousel moves only a real offered portion and leaves private, changed or occupied slots untouched") {
        withSalon { c, owner, guest ->
            val table = salonExhibit(20)
            val drawer = c.barrel.inventory
            drawer.setItem(0, ItemStack(Material.PUMPKIN_PIE, 7))
            drawer.setItem(26, ItemStack(Material.DIAMOND))
            table.load(c)
            fun aim(player: Player, turn: Double = .0, left: Boolean = false) =
                ExhibitClick(player, left, SalonCarousel.x(0, turn), 1.3, SalonCarousel.z(0, turn))
            table.click(c, aim(guest))
            guest.inventory.itemInMainHand.isEmpty shouldBe true
            drawer.getItem(0)?.amount shouldBe 7
            drawer.setItem(0, null)
            val personal = ItemStack(Material.PUMPKIN_PIE, 3).apply { editMeta { it.displayName(Component.text("Подарок")) } }
            owner.inventory.setItemInMainHand(personal)
            table.click(c, aim(owner))
            drawer.getItem(0) shouldBe null
            owner.inventory.itemInMainHand shouldBe personal
            owner.inventory.setItemInMainHand(ItemStack(Material.PUMPKIN_PIE, 3))
            val stale = aim(owner)
            owner.inventory.heldItemSlot = 1
            table.click(c, stale)
            drawer.getItem(0) shouldBe null
            owner.inventory.heldItemSlot = 0
            table.click(c, aim(owner))
            drawer.getItem(0)?.amount shouldBe 3
            owner.inventory.itemInMainHand.isEmpty shouldBe true
            val full = ExhibitFrame().also(table::draw).items.single().pos.width
            table.click(c, aim(guest, left = true))
            table.click(c, aim(guest))
            drawer.getItem(0)?.amount shouldBe 3
            every { c.now } returns 32L
            table.tick(c)
            table.click(c, aim(guest, 1.0))
            guest.inventory.itemInMainHand shouldBe ItemStack(Material.PUMPKIN_PIE)
            drawer.getItem(0)?.amount shouldBe 2
            check(ExhibitFrame().also(table::draw).items.single().pos.width < full)
            table.click(c, aim(guest, 1.0))
            drawer.getItem(0)?.amount shouldBe 2
            guest.inventory.heldItemSlot = 1
            drawer.setItem(0, ItemStack(Material.GOLDEN_APPLE, 2))
            table.click(c, aim(guest, 1.0))
            guest.inventory.itemInMainHand.isEmpty shouldBe true
            table.inventory(c)
            ExhibitFrame().also(table::draw).items.isEmpty() shouldBe true
            drawer.getItem(0) shouldBe ItemStack(Material.GOLDEN_APPLE, 2)
            drawer.getItem(26) shouldBe ItemStack(Material.DIAMOND)
        }
    }

    test("a visit or a sunrise starts just one chime and never catches up a missed morning at noon") {
        val trigger = SalonBellTrigger()
        val listener = UUID.randomUUID()
        trigger.sunrise(23999) shouldBe false
        trigger.sunrise(24002) shouldBe true
        trigger.sunrise(24012) shouldBe false
        trigger.sunrise(54000) shouldBe false
        trigger.visit(0, setOf(listener)) shouldBe true
        for (t in 1..24) trigger.visit(t * 8L, setOf(listener)) shouldBe false
        trigger.leave(listener)
        trigger.visit(200, setOf(listener)) shouldBe true
        trigger.visit(208, emptySet()) shouldBe false
        trigger.visit(216, setOf(listener)) shouldBe false
        trigger.visit(451, setOf(listener)) shouldBe false
        trigger.clearGuests()
        trigger.visit(460, setOf(listener)) shouldBe true
    }

    test("bell settings are private and the saved pitch is independent of later tuning") {
        withSalon { c, owner, guest ->
            val bells = salonExhibit(29)
            bells.load(c)
            fun click(player: Player, left: Boolean, x: Double, y: Double) =
                bells.click(c, ExhibitClick(player, left, x, y, .0))
            click(guest, true, -.35, 1.22)
            click(guest, true, 0.0, 1.78)
            verify(exactly = 0) { c.write(any(), any()) }
            click(owner, false, -.35, 1.22)
            c.read("chime") shouldBe "SUNRISE"
            click(owner, true, .35, 1.22)
            click(guest, false, .0, 1.78)
            click(owner, true, .35, 1.22)
            c.read("performance") shouldBe "0,58"
            click(owner, true, .0, 1.78)
            c.read("tones") shouldBe "3,6,9,10,13"
            val restored = salonExhibit(29)
            restored.load(c)
            val still = pose(restored)
            restored.click(c, ExhibitClick(guest, false, .35, 1.22, .0))
            val ringing = pose(restored)
            check(ringing.getValue("grip2").y < still.getValue("grip2").y)
            check(ringing.getValue("hem2").roll != 0f)
            ringing.getValue("hem3") shouldBe still.getValue("hem3")
            verify(exactly = 3) { c.sound(Sound.BLOCK_NOTE_BLOCK_BELL, .7937005f, .75f) }
        }
    }
})

private fun withSalon(block: (ExhibitContext, Player, Player) -> Unit) {
    MockBukkitTestRuntime.open().use { paper ->
        val owner = paper.addPlayer("Composer")
        val guest = paper.addPlayer("Guest")
        val base = paper.addSimpleWorld("salon").getBlockAt(0, 64, 0)
        base.type = Material.BARREL
        val tile = base.state as Barrel
        val c = mockk<ExhibitContext>(relaxed = true)
        val data = mutableMapOf<String, String?>()
        every { c.owner } returns owner.uniqueId
        every { c.base } returns base
        every { c.barrel } returns tile
        every { c.now } returns 10L
        every { c.allows(owner, base) } returns true
        every { c.read(any()) } answers { data[firstArg<String>()] }
        every { c.write(any(), any()) } answers { data[firstArg<String>()] = secondArg<String?>() }
        block(c, owner, guest)
    }
}
