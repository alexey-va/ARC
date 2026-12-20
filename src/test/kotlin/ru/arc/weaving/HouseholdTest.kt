package ru.arc.weaving

import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.shouldBe
import io.mockk.every
import io.mockk.mockk
import io.papermc.paper.datacomponent.DataComponentTypes
import io.papermc.paper.datacomponent.item.Equippable
import net.kyori.adventure.text.Component
import org.bukkit.Material
import org.bukkit.block.Barrel
import org.bukkit.enchantments.Enchantment
import org.bukkit.entity.Player
import org.bukkit.inventory.EquipmentSlot
import org.bukkit.inventory.Inventory
import org.bukkit.inventory.ItemStack
import org.bukkit.inventory.meta.BookMeta
import org.joml.Quaternionf
import org.joml.Vector3f
import ru.arc.paper.testing.MockBukkitTestRuntime
import kotlin.math.PI
import kotlin.math.abs

class HouseholdTest : FunSpec({
    test("all poses fit, have stable pivots and leave a full one by two passage on the left") {
        for (i in 9..13) {
            val model = householdExhibit(i)
            val frame = ExhibitFrame().also(model::draw)
            model.publicUse shouldBe (i >= 11)
            frame.checkHouseholdBounds(i)
        }
        val suits = List(3) { arrayOf<Material?>(Material.IRON_BOOTS, Material.IRON_LEGGINGS, Material.ELYTRA, Material.IRON_HELMET) }
        val keys = mutableMapOf<Int, List<String>>()
        for (step in 0..4) {
            val t = step * .25
            for (id in listOf(9, 11, 13)) {
                val frame = ExhibitFrame()
                when (id) {
                    9 -> frame.turnWardrobe(suits, 1, t * 2 * PI / 3)
                    11 -> frame.secretShelves(t, 3)
                    13 -> frame.postOwl(t)
                }
                val sequence = frame.boxes.map { it.key }
                keys.getOrPut(id) { sequence } shouldBe sequence
                frame.checkHouseholdBounds(id, open = id == 11 && step == 4)
            }
        }
        ExhibitFrame().apply { shulkerRack(List(9) { RackBox(Material.YELLOW_CONCRETE, 27) }, 2, 8) }
            .checkHouseholdBounds(10)
    }

    test("every rack control and book cover maps back to its physical target") {
        for (slot in 0..8) rackPosition((slot % 3 - 1) * 1.45, 3.315 - slot / 3 * .9) shouldBe slot
        rackPosition(.0, .87) shouldBe null
        rackPosition(2.4, 2.4) shouldBe null
        for (i in 0..6) secretBook((i - 3) * .61, 2.67) shouldBe i
        secretBook(-1.0, 1.5) shouldBe null
        for (bad in listOf(null, "1234", "219", "222", "10 ", "١٢٣")) validBookCode(bad) shouldBe false
    }

    test("invalid destinations and failed deliveries leave the full source stack in place") {
        inHouse {
            val receiver = mockk<Inventory>()
            every { receiver.size } returns 9
            every { receiver.maxStackSize } returns 64
            every { receiver.getItem(0) } returns null
            val failure = IllegalArgumentException("write failed")
            every { receiver.setItem(0, any()) } throws failure
            drawer.setItem(9, ItemStack(Material.APPLE, 8))
            moveHouseholdStack(drawer, 9, receiver, 9, 1, false) shouldBe false
            moveHouseholdStack(drawer, 9, receiver, 0, 9, false) shouldBe false
            runCatching { moveHouseholdStack(drawer, 9, receiver, 0, 1, false) }.exceptionOrNull() shouldBe failure
            drawer.getItem(9)?.amount shouldBe 8
        }
    }

    test("an actual worn helmet trades places with stored wings, with atomic refusal for binding and full rows") {
        inHouse {
            val worn = owner.inventory
            worn.setHelmet(ItemStack(Material.IRON_HELMET))
            val fit = mockk<Equippable>()
            every { fit.slot() } returns EquipmentSlot.CHEST
            every { fit.allowedEntities() } returns null
            every { fit.swappable() } returns true
            drawer.setItem(14, ItemStack(Material.ELYTRA))
            // MockBukkit does not populate vanilla default components.
            checkNotNull(drawer.getItem(14)).setData(DataComponentTypes.EQUIPPABLE, fit)
            for (slot in 9..17) if (slot != 14) drawer.setItem(slot, ItemStack(Material.STONE, 64))
            check(swapHouseholdOutfit(drawer, 1, worn, false) != null)
            worn.helmet?.type shouldBe Material.IRON_HELMET
            drawer.getItem(14)?.type shouldBe Material.ELYTRA
            drawer.clear(10)
            swapHouseholdOutfit(drawer, 1, worn, false) shouldBe null
            worn.chestplate?.type shouldBe Material.ELYTRA
            drawer.householdStack(14) shouldBe null
            drawer.getItem(10)?.type shouldBe Material.IRON_HELMET
            worn.setHelmet(ItemStack(Material.GOLDEN_HELMET).apply { addUnsafeEnchantment(Enchantment.BINDING_CURSE, 1) })
            check(swapHouseholdOutfit(drawer, 0, worn, false) != null)
            worn.helmet?.type shouldBe Material.GOLDEN_HELMET
            worn.chestplate?.type shouldBe Material.ELYTRA
            drawer.householdStack(0) shouldBe null
        }
    }

    test("a full hand cannot overwrite another shulker and a guest cannot extract the selected box") {
        inHouse {
            val rack = householdExhibit(10)
            val tagged = ItemStack(Material.LIME_SHULKER_BOX).apply { editMeta { it.displayName(Component.text("Лес")) } }
            drawer.setItem(5, tagged)
            drawer.setItem(4, ItemStack(Material.BLUE_SHULKER_BOX))
            rack.load(context)
            rack.click(context, hit(guest, 1.45, 2.415))
            guest.inventory.itemInMainHand.isEmpty shouldBe true
            owner.inventory.setItem(0, ItemStack(Material.PURPLE_SHULKER_BOX))
            rack.click(context, hit(owner, 1.45, 2.415))
            drawer.getItem(5) shouldBe tagged
            owner.inventory.clear(0)
            rack.click(context, hit(owner, 1.45, 2.415))
            owner.inventory.itemInMainHand shouldBe tagged
            drawer.householdStack(5) shouldBe null
            drawer.getItem(4)?.type shouldBe Material.BLUE_SHULKER_BOX
        }
    }

    test("only explicit servings are public, one per empty hand, with no transfer from private stocks") {
        inHouse {
            val shelf = householdExhibit(12)
            drawer.setItem(25, ItemStack(Material.APPLE, 7))
            drawer.setItem(0, ItemStack(Material.BREAD, 64))
            shelf.load(context)
            shelf.click(context, hit(guest, .0))
            guest.inventory.itemInMainHand.isEmpty shouldBe true
            owner.inventory.setItem(0, ItemStack(Material.BREAD, 5))
            shelf.click(context, hit(owner, -.82))
            owner.inventory.itemInMainHand.isEmpty shouldBe true
            drawer.getItem(24)?.amount shouldBe 5
            shelf.click(context, hit(guest, -.82))
            shelf.click(context, hit(guest, -.82))
            drawer.getItem(24)?.amount shouldBe 4
            guest.inventory.itemInMainHand.amount shouldBe 1
            guest.inventory.clear(0)
            drawer.setItem(24, ItemStack(Material.BREAD, 4).apply { editMeta { it.displayName(Component.text("Запас")) } })
            shelf.click(context, hit(guest, -.82))
            guest.inventory.itemInMainHand.isEmpty shouldBe true
            drawer.getItem(0)?.amount shouldBe 64
            drawer.getItem(25)?.amount shouldBe 7
            shelf.inventory(context)
            tags["tray0"] shouldBe null
        }
    }

    test("an owner sets the sequence, guests enter separate attempts and occupied doors defer closing") {
        inHouse {
            val bookcase = householdExhibit(11)
            bookcase.load(context)
            fun key(player: Player, i: Int) = bookcase.click(context, hit(player, (i - 3) * .61, 2.65))
            bookcase.click(context, hit(guest, left = true))
            key(guest, 3)
            tags["spines"] shouldBe null
            bookcase.click(context, hit(owner, left = true))
            for (i in listOf(3, 5, 1)) key(owner, i)
            tags["spines"] shouldBe "351"
            key(guest, 3)
            key(owner, 5)
            key(guest, 1)
            opened shouldBe false
            bookcase.leave(guest.uniqueId)
            for (i in listOf(3, 5, 1)) key(guest, i)
            opened shouldBe true
            canClose = false
            clock = 140
            bookcase.tick(context)
            opened shouldBe true
            canClose = true
            clock = 150
            bookcase.tick(context)
            opened shouldBe false
        }
    }

    test("mail is authored, never overwrites a full box and keeps the wings up until collected by the owner") {
        inHouse {
            val owl = householdExhibit(13)
            fun signed(author: String) = ItemStack(Material.WRITTEN_BOOK).apply {
                editMeta(BookMeta::class.java) {
                    it.setTitle("Письмо")
                    it.setAuthor(author)
                    it.addPage("До встречи")
                }
            }
            owl.load(context)
            guest.inventory.setItem(0, signed(owner.name))
            owl.click(context, hit(guest))
            drawer.isEmpty shouldBe true
            for (i in 0..26) drawer.setItem(i, ItemStack(Material.STONE, 64))
            guest.inventory.setItem(0, signed(guest.name))
            owl.click(context, hit(guest))
            guest.inventory.itemInMainHand.type shouldBe Material.WRITTEN_BOOK
            drawer.clear(19)
            owl.click(context, hit(guest))
            guest.inventory.itemInMainHand.isEmpty shouldBe true
            repeat(4) { owl.tick(context) shouldBe true }
            owl.tick(context) shouldBe false
            owl.click(context, hit(guest))
            drawer.getItem(19)?.type shouldBe Material.WRITTEN_BOOK
            owl.click(context, hit(owner))
            drawer.householdStack(19) shouldBe null
            (owner.inventory.itemInMainHand.itemMeta as BookMeta).author shouldBe guest.name
            repeat(4) { owl.tick(context) shouldBe true }
            owl.tick(context) shouldBe false
        }
    }
})

private fun ExhibitFrame.checkHouseholdBounds(id: Int, open: Boolean = false) {
    val keys = boxes.map { it.key } + labels.map { it.key } + items.map { it.key }
    keys.distinct().size shouldBe keys.size
    check(keys.size in 1..125)
    val width = when (id) {
        10, 11 -> 5
        13 -> 1
        else -> 3
    }
    for (p in boxes) {
        val rot = Quaternionf().rotateY(p.yaw).rotateX(p.tilt).rotateZ(p.roll)
        val xs = mutableListOf<Float>()
        var bottom = Float.MAX_VALUE
        for (x in listOf(-.5f, .5f)) for (y in listOf(-.5f, .5f)) for (z in listOf(-.5f, .5f)) {
            val v = rot.transform(Vector3f(x * p.width, y * p.height, z * p.depth)).add(p.x, p.y, p.z)
            check(abs(v.x) <= width * .5f && abs(v.z) <= .65f && v.y in 0f..(if (width == 5) 4f else 3f)) {
                "$id / ${p.key} outside footprint at $v"
            }
            xs.add(v.x)
            bottom = minOf(bottom, v.y)
        }
        if (open && bottom < 2f) check(xs.max() <= -1.5f || xs.min() >= -.5f) { "blocked by ${p.key}" }
    }
}

private fun inHouse(body: HouseholdFixture.() -> Unit) {
    MockBukkitTestRuntime.open().use { paper -> HouseholdFixture(paper).body() }
}

private class HouseholdFixture(paper: MockBukkitTestRuntime) {
    val context = mockk<ExhibitContext>(relaxUnitFun = true)
    val owner = paper.addPlayer("CabinetOwner")
    val guest = paper.addPlayer("CabinetGuest")
    val drawer = paper.server.createInventory(null, 27)
    val tags = mutableMapOf<String, String?>()
    var clock = 0L
    var opened = false
    var canClose = true

    init {
        val barrel = mockk<Barrel>()
        val base = paper.addSimpleWorld("studio").getBlockAt(4, 64, 4)
        every { context.base } returns base
        every { context.owner } returns owner.uniqueId
        every { context.barrel } returns barrel
        every { barrel.inventory } returns drawer
        every { context.allows(any(), any()) } returns true
        every { context.read(any()) } answers { tags[firstArg<String>()] }
        every { context.write(any(), any()) } answers { tags[firstArg<String>()] = secondArg<String?>() }
        every { context.now } answers { clock }
        every { context.passage(any()) } answers {
            val opening = firstArg<Boolean>()
            if (opening || canClose) opened = opening
            opening || canClose
        }
    }

    fun hit(p: Player, x: Double = .0, y: Double = 1.48, left: Boolean = false) = ExhibitClick(p, left, x, y, .43)
}
