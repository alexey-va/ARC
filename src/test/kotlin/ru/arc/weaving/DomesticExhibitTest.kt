package ru.arc.weaving

import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.shouldBe
import io.mockk.every
import io.mockk.mockk
import net.kyori.adventure.text.Component
import org.bukkit.Material.*
import org.bukkit.inventory.Inventory
import org.bukkit.inventory.ItemStack
import org.joml.Quaternionf
import org.joml.Vector3f
import ru.arc.paper.testing.MockBukkitTestRuntime
import java.time.LocalDate
import java.util.UUID
import kotlin.math.PI
import kotlin.math.abs

class DomesticExhibitTest : FunSpec({
    test("tray moves a single real stack in either direction and never touches private storage") {
        MockBukkitTestRuntime.open().use { paper ->
            val lower = paper.server.createInventory(null, 27)
            val upper = paper.server.createInventory(null, 27)
            val cargo = ItemStack(BREAD, 13).apply { editMeta { it.customName(Component.text("Завтрак")) } }
            lower.setItem(0, cargo.clone())
            lower.setItem(7, ItemStack(DIAMOND, 3))
            upper.setItem(26, ItemStack(EMERALD, 4))
            upper.setItem(0, ItemStack(CARROT))
            moveDomesticTray(lower, upper) shouldBe false
            lower.getItem(0) shouldBe cargo
            upper.getItem(0)?.type shouldBe CARROT
            upper.clear(0)
            moveDomesticTray(lower, upper) shouldBe true
            lower.isEmpty(0) shouldBe true
            upper.getItem(0) shouldBe cargo
            moveDomesticTray(lower, upper) shouldBe false
            moveDomesticTray(upper, lower) shouldBe true
            upper.isEmpty(0) shouldBe true
            lower.getItem(0) shouldBe cargo
            lower.getItem(7) shouldBe ItemStack(DIAMOND, 3)
            upper.getItem(26) shouldBe ItemStack(EMERALD, 4)
        }
    }

    test("an occupied receiver or a rejected second write leaves exactly one tray") {
        MockBukkitTestRuntime.open().use { paper ->
            val lower = paper.server.createInventory(null, 27)
            lower.setItem(0, ItemStack(APPLE, 4))
            val upper = mockk<Inventory>()
            var received: ItemStack? = null
            every { upper.maxStackSize } returns 64
            every { upper.getItem(0) } answers { received }
            every { upper.viewers } returns listOf(paper.addPlayer("Diner"))
            moveDomesticTray(lower, upper) shouldBe false
            lower.getItem(0) shouldBe ItemStack(APPLE, 4)
            every { upper.viewers } returns emptyList()
            every { upper.setItem(0, any()) } answers {
                received = secondArg<ItemStack?>()
                if (received != null) error("receiver raised after writing")
            }
            every { upper.setItem(0, null) } answers { received = null }
            moveDomesticTray(lower, upper) shouldBe false
            lower.getItem(0) shouldBe ItemStack(APPLE, 4)
            received shouldBe null
        }
    }

    test("the actual CustomFishing species, model and length must all agree") {
        val carp = checkNotNull(domesticCatch("carp_fish", 50019f, 64.3f))
        carp.title shouldBe "Карп"
        carp.length shouldBe "64,3 см"
        carp.weight.startsWith("≈ ") shouldBe true
        domesticCatch("gold_fish", 50019f, 12f) shouldBe null
        domesticCatch("carp_fish", 50019f, 9.9f) shouldBe null
        domesticCatch("carp_fish", 50019f, Float.NaN) shouldBe null
        domesticCatch("carp_fish", 50019.5f, 50f) shouldBe null
        domesticCatch("cat_fish", 50022f, 250f)?.millimetres shouldBe 2500
    }

    test("a repeat, a smaller catch and emptying the case do not replace the previous record") {
        val first = DomesticRecords().withLength(282)
        val second = first.withLength(351)
        second.withLength(282).withLength(351) shouldBe second
        second.mark(351) shouldBe 282
        second.mark(280) shouldBe 351
        second.mark(null) shouldBe 351
        DomesticRecords.read("351/282") shouldBe second
        for (invalid in listOf(null, "4/0", "99999/321", "351/351", "300/304", "351/0/1")) {
            DomesticRecords.read(invalid) shouldBe DomesticRecords()
        }
    }

    test("mirror reflects the sight line and reads only wearable materials, including mixed suits") {
        val straight = domesticReflection(0.0, -1.0, 0f, false, 0.0)
        straight shouldBe DomesticReflection()
        val left = domesticReflection(-1.0, 0.0, 90f, true, -.8)
        val right = domesticReflection(1.0, 0.0, -90f, true, .8)
        left.yaw shouldBe -right.yaw
        left.pitch shouldBe -right.pitch
        left.x shouldBe -right.x
        left.crouched shouldBe true
        DomesticSuit.from(listOf(DIAMOND_BOOTS, IRON_HELMET, APPLE, LEATHER_CHESTPLATE,
            NETHERITE_LEGGINGS, GOLDEN_BOOTS)).code shouldBe "ilnd"
        DomesticSuit.read("iiit") shouldBe null
    }

    test("three poses survive the dated souvenir, invalid skin sources and duplicated participants do not") {
        val actors = (0..2).map {
            val skin = DomesticSkin(UUID.randomUUID(), if (it == 0) "" else "cd".repeat(32))
            DomesticSitter(skin, DomesticSuit("ignd"), DomesticPose.entries[it])
        }
        val photo = DomesticPhoto(LocalDate.of(2026, 12, 15), actors)
        val data = photo.encode()
        check(data.length < 1024)
        DomesticPhoto.read(data) shouldBe photo
        photo.label shouldBe "15.12.2026"
        DomesticPhoto.read(photo.copy(people = actors + actors[0]).encode()) shouldBe null
        DomesticPhoto.read(photo.copy(people = listOf(actors[0], actors[0])).encode()) shouldBe null
        DomesticPhoto.read(data.replace("cd".repeat(32), "https://example.invalid/photo")) shouldBe null
        DomesticPhoto.read(data.replace("2026-12-15", "2026-02-29")) shouldBe null
        DomesticPhoto.read(data.replace("ignd", "item")) shouldBe null
        DomesticPhoto.read(data.dropLast(1) + "9") shouldBe null
        DomesticPhoto.read("photo1|2026-12-15|") shouldBe null
        DomesticPose.BOW.next() shouldBe DomesticPose.RELAXED
    }

    test("empty scenes and the whole turn of a crouched or standing double stay inside the furniture") {
        for (id in listOf(14, 15, 16, 21)) {
            val exhibit = domesticExhibit(id)
            val frame = ExhibitFrame().also(exhibit::draw)
            frame.items.isEmpty() shouldBe true
            frame.checkDomesticShape(if (id == 14 || id == 15) 3f else 4f)
        }
        for (i in 0..72) for (crouch in listOf(false, true)) {
            val frame = ExhibitFrame()
            frame.domesticFigure("double", -.32, 1.283, .077, 1.984, null, DomesticSuit("dngi"),
                CYAN_WOOL, yaw = i * PI / 36, pitch = if (crouch) .53 else -.53, sneaking = crouch)
            frame.checkDomesticShape(4f)
        }
    }
})

private fun Inventory.isEmpty(index: Int) = getItem(index)?.isEmpty != false

private fun ExhibitFrame.checkDomesticShape(height: Float) {
    val keys = boxes.map { it.key } + items.map { it.key } + labels.map { it.key }
    keys.distinct().size shouldBe keys.size
    check(boxes.size in 10..125)
    for (p in boxes) {
        val rotation = Quaternionf().rotateY(p.yaw).rotateX(p.tilt).rotateZ(p.roll)
        for (x in listOf(-.5f, .5f)) for (y in listOf(-.5f, .5f)) for (z in listOf(-.5f, .5f)) {
            val point = rotation.transform(Vector3f(x * p.width, y * p.height, z * p.depth)).add(p.x, p.y, p.z)
            check(abs(point.x) <= 1.5001 && abs(point.z) <= .6501 && point.y in -.0001f..height) {
                "${p.key} outside scene at $point"
            }
        }
    }
}
