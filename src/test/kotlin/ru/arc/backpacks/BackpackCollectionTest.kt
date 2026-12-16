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
    fun `all models use plain names and paging never retargets a placed backpack`() {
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
                val pages = available.groupBy { it.collection }.toSortedMap().values.toList()
                pages.map { it.size } shouldBe listOf(8, 8, 6, 6, 6, 7)
                pages.flatten().toSet() shouldBe BackpackDesign.entries.toSet()
                pages[1].map { it.id } shouldBe listOf(
                    "samokat", "wildberries", "ozon", "cdek", "dodo", "ender_delivery", "creeper_market", "end_post",
                )
                for ((page, designs) in pages.withIndex()) {
                    if (page > 0) click("next")
                    screen.id shouldBe "backpacks.appearance"
                    screen.columns shouldBe 2
                    screen.exitButton!!.id.value shouldBe "back"
                    screen.exitButton!!.closeDialogBeforeAction shouldBe false
                    screen.buttons.none { it.closeDialogBeforeAction } shouldBe true
                    body() shouldContain "Медвежонок"
                    body() shouldContain "Страница ${page + 1} из 6"
                    plain.serialize(screen.title) shouldContain designs.first().collection.title
                    if (page == 0) plain.serialize(screen.buttons.last().label) shouldBe "Доставка ›"
                    val nav = listOfNotNull("previous".takeIf { page > 0 }, "next".takeIf { page < pages.lastIndex })
                    if (nav.size == 2) designs.size % screen.columns shouldBe 0
                    ids() shouldBe designs.map { "design_${it.id}" } + nav
                    for ((index, design) in designs.withIndex()) {
                        val label = screen.buttons[index].label
                        val selected = design == BackpackDesign.BEAR
                        plain.serialize(label) shouldBe (if (selected) "✔ ${design.label}" else design.label)
                        label.color()?.value() shouldBe (if (selected) 0x9bd48d else 0xffffff)
                    }
                    val before = ids()
                    reopen()
                    ids() shouldBe before
                }
                click("previous")
                body() shouldContain "Страница 5 из 6"
                available = listOf(BackpackDesign.BEAR, BackpackDesign.HIVE)
                reopen()
                ids() shouldBe listOf("design_bear", "design_hive")
                body().contains("Страница") shouldBe false
                plain.serialize(screen.buttons.last().label) shouldBe "Улей"
                click("design_bear")
                verify(exactly = 0) { runtime.changePlacedDesign(any(), any(), any()) }
                click("design_hive")
                verify(exactly = 1) { runtime.changePlacedDesign(player, anchor, BackpackDesign.HIVE) }
                verify(exactly = 0) { runtime.changeDesign(any(), any()) }
            }
        }
    }

    @Test
    fun `collection starts on the selected page and keeps the original held item across navigation`() {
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
                screen.buttons.map { plain.serialize(it.label) } shouldBe
                    listOf("Мимик", "Аквариум", "Улитка", "Пакет с продуктами", "Переноска с котом", "✔ Улей",
                        "‹ Город", "В дороге ›")
                screen.buttons[5].label.color()?.value() shouldBe 0x9bd48d
                click("design_hive")
                verify(exactly = 0) { runtime.changeHeldDesign(any(), any(), any(), any()) }
                player.inventory.heldItemSlot = 4
                click("previous")
                click("design_parcel")
                verify(exactly = 1) { runtime.changeHeldDesign(player, 3, item, BackpackDesign.PARCEL) }
                verify(exactly = 0) { runtime.changeDesign(any(), any()) }
            }
        }
    }
}
