package ru.arc.backpacks

import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldContain
import io.mockk.every
import io.mockk.mockk
import io.mockk.mockkObject
import io.mockk.verify
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer
import org.bukkit.Material
import org.bukkit.inventory.ItemStack
import org.junit.jupiter.api.Test
import ru.arc.gui.ArcDialogPresentation
import ru.arc.gui.ArcMenus
import ru.arc.paper.menu.PaperDialogClickContext
import ru.arc.paper.menu.PaperDialogScreen
import ru.arc.paper.testing.MockBukkitTestRuntime

class BackpackCollectionTest {
    private val plain = PlainTextComponentSerializer.plainText()

    @Test
    fun `one scrollable list exposes every available model and retains the placed anchor on refresh`() {
        MockBukkitTestRuntime.open().use { paper ->
            val player = paper.addPlayer("PackCollection")
            val runtime = mockk<BackpacksRuntime>(relaxed = true)
            val anchor = mockk<BackpackDisplays.Placed>()
            var available = BackpackDesign.entries.toList()
            every { runtime.availableDesigns() } answers { available }
            lateinit var screen: PaperDialogScreen
            lateinit var reopen: () -> Unit
            val screens = BackpackScreens(runtime) { _, view, restore, _ -> screen = view; reopen = restore }
            fun click(id: String) = screen.buttons.single { it.id.value == id }.onClick.handle(mockk<PaperDialogClickContext>())
            fun ids() = screen.buttons.map { it.id.value }
            fun body() = plain.serialize(screen.body.single().text)

            mockkObject(ArcMenus) {
                every { ArcMenus.dialogDecoration } returns ArcDialogPresentation("arc:dialog_ui").decoration
                screens.placed(player, BackpackKind(BackpackDesign.BEAR, BackpackTier.ONE), anchor, canWear = true)
                click("appearance")
                screen.columns shouldBe 2
                screen.exitButton!!.id.value shouldBe "back"
                plain.serialize(screen.title) shouldBe "Внешний вид рюкзака"
                body() shouldContain "Медвежонок"
                body().contains("Страница") shouldBe false
                ids() shouldBe available.map { "design_${it.id}" }
                for ((index, design) in available.withIndex()) {
                    val label = screen.buttons[index].label
                    val selected = design == BackpackDesign.BEAR
                    plain.serialize(label) shouldBe (if (selected) "✔ ${design.label}" else design.label)
                    label.color()?.value() shouldBe (if (selected) 0x9bd48d else 0xffffff)
                }
                reopen()
                ids() shouldBe available.map { "design_${it.id}" }
                click("design_end_post")
                verify(exactly = 1) { runtime.changePlacedDesign(player, anchor, BackpackDesign.END_POST) }
                available = listOf(BackpackDesign.BEAR, BackpackDesign.HIVE)
                reopen()
                ids() shouldBe listOf("design_bear", "design_hive")
                body().contains("Страница") shouldBe false
                plain.serialize(screen.buttons.last().label) shouldBe "Улей"
                click("design_bear")
                verify(exactly = 0) { runtime.changePlacedDesign(any(), any(), BackpackDesign.BEAR) }
                click("design_hive")
                verify(exactly = 1) { runtime.changePlacedDesign(player, anchor, BackpackDesign.HIVE) }
                verify(exactly = 0) { runtime.changeDesign(any(), any()) }
                available = emptyList()
                reopen()
                ids() shouldBe emptyList()
                body() shouldContain "Другие модели сейчас недоступны"
                screen.exitButton!!.id.value shouldBe "back"
            }
        }
    }

    @Test
    fun `all models share one screen with the selected held design and the original slot`() {
        MockBukkitTestRuntime.open().use { paper ->
            val player = paper.addPlayer("PackInHand")
            val runtime = mockk<BackpacksRuntime>(relaxed = true)
            val item = ItemStack(Material.PAPER)
            player.inventory.setItem(3, item)
            player.inventory.heldItemSlot = 3
            every { runtime.wornKind(any()) } returns null
            every { runtime.heldKind(player) } returns BackpackKind(BackpackDesign.HIVE, BackpackTier.TWO)
            every { runtime.availableDesigns() } returns BackpackDesign.entries.toList()
            lateinit var screen: PaperDialogScreen
            val screens = BackpackScreens(runtime) { _, view, _, _ -> screen = view }
            fun click(id: String) = screen.buttons.single { it.id.value == id }.onClick.handle(mockk<PaperDialogClickContext>())
            mockkObject(ArcMenus) {
                every { ArcMenus.dialogDecoration } returns null
                screens.open(player, BackpackSlots())
                click("settings")
                click("appearance")
                screen.buttons.map { it.id.value } shouldBe BackpackDesign.entries.map { "design_${it.id}" }
                val selected = screen.buttons.single { it.id.value == "design_hive" }
                plain.serialize(selected.label) shouldBe "✔ Улей"
                selected.label.color()?.value() shouldBe 0x9bd48d
                click("design_hive")
                verify(exactly = 0) { runtime.changeHeldDesign(any(), any(), any(), any()) }
                player.inventory.heldItemSlot = 4
                click("design_parcel")
                verify(exactly = 1) { runtime.changeHeldDesign(player, 3, item, BackpackDesign.PARCEL) }
                verify(exactly = 0) { runtime.changeDesign(any(), any()) }
            }
        }
    }
}
