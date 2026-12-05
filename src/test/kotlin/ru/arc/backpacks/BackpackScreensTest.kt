package ru.arc.backpacks

import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldContain
import io.mockk.every
import io.mockk.mockk
import io.mockk.verify
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer
import org.bukkit.Material
import org.bukkit.inventory.ItemStack
import org.junit.jupiter.api.Test
import ru.arc.paper.menu.PaperDialogClickContext
import ru.arc.paper.menu.PaperDialogScreen
import ru.arc.paper.testing.MockBukkitTestRuntime

class BackpackScreensTest {
    @Test
    fun `equipment actions reflect the actual slot, price, selected design and ground bag`() {
        MockBukkitTestRuntime.open().use { paper ->
            val player = paper.addPlayer("BackpackViewer")
            val runtime = mockk<BackpacksRuntime>(relaxed = true)
            val plain = PlainTextComponentSerializer.plainText()
            val bag = ItemStack(Material.PAPER)
            val occupied = BackpackSlots(worn = bag, ground = bag)
            var worn: BackpackKind? = null
            var held: BackpackKind? = null
            var placed = false
            every { runtime.wornKind(any()) } answers { worn }
            every { runtime.heldKind(player) } answers { held }
            every { runtime.groundPlaced(player) } answers { placed }
            every { runtime.availableDesigns() } returns BackpackDesign.entries.toList()
            every { runtime.take(player, any()) } returns true
            lateinit var screen: PaperDialogScreen
            val screens = BackpackScreens(runtime) { _, value, _ -> screen = value }
            fun ids() = screen.buttons.map { it.id.value }
            fun click(id: String) = screen.buttons.single { it.id.value == id }.onClick.handle(mockk<PaperDialogClickContext>())
            fun body() = screen.body.joinToString("\n") { plain.serialize(it.text) }

            every { runtime.openManagement(player) } returns true
            screens.syncing(player)
            screen.id shouldBe "backpacks.equipment"
            body() shouldContain "синхронизируется"
            ids() shouldBe listOf("retry")
            click("retry")
            verify(exactly = 1) { runtime.openManagement(player) }

            screens.open(player, BackpackSlots())
            ids() shouldBe emptyList()
            body() shouldContain "Слот рюкзака свободен"
            body() shouldContain "семь ячеек"
            held = BackpackKind(BackpackDesign.CAT, BackpackTier.ONE)
            screens.open(player, BackpackSlots())
            ids() shouldBe listOf("equip")
            click("equip")
            verify { runtime.equip(player) }

            held = null
            worn = BackpackKind(BackpackDesign.CAT, BackpackTier.ONE)
            screens.open(player, BackpackSlots(worn = bag))
            body() shouldContain "Надет"
            body() shouldContain "освободите основную руку"
            body() shouldContain "Shift + ПКМ по верхней грани блока"
            screens.open(player, occupied)
            body().contains("Shift + ПКМ") shouldBe false
            body() shouldContain "Котёнок"
            body() shouldContain "9 ячеек"
            body() shouldContain "до 18 ячеек"
            body() shouldContain "Кожа ×8"
            body() shouldContain "Железные слитки ×4"
            body() shouldContain "можно вернуть"
            screen.buttons.filter { it.closeDialogBeforeAction }.map { it.id.value } shouldBe listOf("open")
            click("upgrade")
            verify { runtime.upgrade(player, BackpackTier.ONE) }
            click("open")
            verify { runtime.openEquipped(player) }
            click("appearance")
            ids() shouldBe BackpackDesign.entries.map { "design_${it.id}" }
            plain.serialize(screen.buttons[1].label) shouldBe "✔ Котёнок"
            click("design_cat")
            screen.id shouldBe "backpacks.appearance"
            verify(exactly = 0) { runtime.changeDesign(any(), any()) }
            click("design_pumpkin")
            verify { runtime.changeDesign(player, BackpackDesign.PUMPKIN) }

            worn = BackpackKind(BackpackDesign.GOTHIC, BackpackTier.THREE)
            placed = true
            screens.open(player, occupied)
            body() shouldContain "27 ячеек"
            ids().contains("upgrade") shouldBe false
            plain.serialize(screen.buttons.single { it.id.value == "recover" }.label) shouldBe "Забрать с земли"
            click("recover")
            click("unequip")
            verify { runtime.take(player, ground = true); runtime.take(player, ground = false) }
            verify(exactly = 3) { runtime.openManagement(player) }
        }
    }
}
