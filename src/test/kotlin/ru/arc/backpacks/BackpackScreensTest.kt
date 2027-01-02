package ru.arc.backpacks

import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldContain
import io.mockk.every
import io.mockk.mockk
import io.mockk.mockkObject
import io.mockk.verify
import net.kyori.adventure.text.Component
import net.kyori.adventure.text.ComponentIteratorType
import net.kyori.adventure.text.TranslatableComponent
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer
import org.bukkit.Material
import org.bukkit.entity.Player
import org.bukkit.inventory.ItemStack
import org.junit.jupiter.api.Test
import ru.arc.cosmetics.WardrobePreferences
import ru.arc.cosmetics.WardrobeVisibility
import ru.arc.gui.ArcDialogPresentation
import ru.arc.gui.ArcMenus
import ru.arc.gui.MenuShortcutGesture
import ru.arc.hooks.HookRegistry
import ru.arc.hooks.luckperms.LuckPermsHook
import ru.arc.paper.menu.DialogTextLayout
import ru.arc.paper.menu.PaperDialogClickContext
import ru.arc.paper.menu.PaperDialogScreen
import ru.arc.paper.testing.MockBukkitTestRuntime
import ru.arc.ui.ControlIcons
import java.util.UUID
import java.util.concurrent.CompletableFuture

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
            every { runtime.openCurrentPlacedSettings(player) } returns true
            lateinit var screen: PaperDialogScreen
            val screens = BackpackScreens(runtime) { _, value, _, _ -> screen = value }
            fun ids() = screen.buttons.map { it.id.value }
            fun click(id: String) = screen.buttons.single { it.id.value == id }.onClick.handle(mockk<PaperDialogClickContext>())
            fun body() = screen.body.joinToString("\n") { plain.serialize(it.text) }

            every { runtime.openManagement(player) } returns true
            screens.syncing(player)
            screen.id shouldBe "backpacks.equipment"
            body() shouldContain "синхронизируется"
            ids() shouldBe listOf("retry", "recipes", "settings")
            click("retry")
            verify(exactly = 1) { runtime.openManagement(player) }
            click("settings")
            ids() shouldBe listOf("position", "show_own", "controls")

            screens.open(player, BackpackSlots())
            ids() shouldBe listOf("recipes", "settings")
            body() shouldContain "Слот рюкзака свободен"
            body() shouldContain "по схеме в «Рецептах»"
            body().contains("семь ячеек") shouldBe false
            click("settings")
            ids() shouldBe listOf("position", "show_own", "controls")
            held = BackpackKind(BackpackDesign.CAT, BackpackTier.ONE)
            player.inventory.setItemInMainHand(bag)
            screens.open(player, BackpackSlots())
            ids() shouldBe listOf("equip", "recipes", "settings")
            plain.serialize(screen.buttons.first().label) shouldBe "Надеть"
            click("settings")
            ids() shouldBe listOf("held_charms", "held_modules", "appearance", "position", "show_own", "controls", "equip")
            plain.serialize(screen.buttons[0].label) shouldBe "Чармы ›"
            plain.serialize(screen.buttons[1].label) shouldBe "Улучшения ›"
            plain.serialize(screen.buttons.last().label) shouldBe "Надеть"
            screen.buttons.last().closeDialogBeforeAction shouldBe false
            click("equip")
            verify(exactly = 1) { runtime.changeEquipment(player, null, 0, bag) }
            click("appearance")
            plain.serialize(screen.buttons[1].label) shouldBe "✔ Котёнок"
            click("design_gothic")
            verify { runtime.changeHeldDesign(player, 0, any(), BackpackDesign.GOTHIC) }
            verify(exactly = 0) { runtime.changeDesign(any(), any()) }
            screens.open(player, BackpackSlots())
            player.inventory.setItemInMainHand(ItemStack(Material.DIAMOND))
            click("equip")
            verify(exactly = 2) { runtime.changeEquipment(player, null, 0, bag) }

            held = null
            worn = BackpackKind(BackpackDesign.CAT, BackpackTier.ONE)
            screens.open(player, BackpackSlots(worn = bag))
            body() shouldContain "Положение"
            body() shouldContain "На спине"
            body() shouldContain "Shift ×2 → ЛКМ в воздухе —  открыть надетый рюкзак"
            body() shouldContain "Shift + ПКМ по верху блока"
            screens.open(player, occupied)
            body() shouldContain "Shift + ПКМ по рюкзаку"
            body() shouldContain "Котёнок"
            body() shouldContain "9 ячеек"
            body() shouldContain "до 18 ячеек"
            body() shouldContain "Кожа ×8"
            body() shouldContain "Железные слитки ×4"
            body() shouldContain "можно вернуть"
            plain.serialize(screen.buttons.single { it.id.value == "recover" }.label) shouldBe "Вернуть в инвентарь"
            click("recover")
            verify(exactly = 1) { runtime.take(player, ground = true) }
            screen.buttons.filter { it.closeDialogBeforeAction }.map { it.id.value } shouldBe listOf("open")
            click("upgrade")
            verify { runtime.upgrade(player, BackpackTier.ONE) }
            click("open")
            verify { runtime.openEquipped(player) }
            click("settings")
            screen.id shouldBe "backpacks.settings"
            ids() shouldBe listOf("charms", "modules", "appearance", "position", "show_own", "controls", "unequip")
            plain.serialize(screen.buttons[0].label) shouldBe "Чармы ›"
            plain.serialize(screen.buttons[1].label) shouldBe "Улучшения ›"
            plain.serialize(screen.buttons.last().label) shouldBe "Снять"
            plain.serialize(screen.buttons.last().tooltip) shouldContain "свободная ячейка"
            screen.buttons.last().closeDialogBeforeAction shouldBe false
            click("unequip")
            verify(exactly = 1) { runtime.changeEquipment(player, bag, null, null) }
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
            body() shouldContain "до 54 ячеек"
            ids().contains("upgrade") shouldBe true
            worn = BackpackKind(BackpackDesign.GOTHIC, BackpackTier.SIX)
            screens.open(player, occupied)
            body() shouldContain "108 ячеек"
            body() shouldContain "Рюкзак стоит на земле."
            ids().contains("upgrade") shouldBe false
            ids().contains("recover") shouldBe false
            val groundSettings = screen.buttons.single { it.id.value == "placed_settings" }
            plain.serialize(groundSettings.label) shouldBe "Рюкзак на земле ›"
            plain.serialize(groundSettings.tooltip) shouldContain "настройки рюкзака на земле"
            click("placed_settings")
            verify(exactly = 1) { runtime.openCurrentPlacedSettings(player) }
            click("unequip")
            verify(exactly = 2) { runtime.changeEquipment(player, bag, null, null) }
            verify(exactly = 2) { runtime.openManagement(player) }
            every { runtime.openCurrentPlacedSettings(player) } returns false
            click("placed_settings")
            verify(exactly = 3) { runtime.openManagement(player) }
        }
    }

    @Test
    fun `an unrecognised occupied slot can be removed from equipment but cannot be overwritten from settings`() {
        MockBukkitTestRuntime.open().use { paper ->
            val player = paper.addPlayer("PackOccupied")
            val runtime = mockk<BackpacksRuntime>(relaxed = true)
            every { runtime.wornKind(any()) } returns null
            every { runtime.heldKind(player) } returns BackpackKind(BackpackDesign.CAT, BackpackTier.TWO)
            player.inventory.setItemInMainHand(ItemStack(Material.PAPER))
            val occupied = ItemStack(Material.STICK)
            val snapshot = occupied.clone()
            lateinit var screen: PaperDialogScreen
            val screens = BackpackScreens(runtime) { _, value, _, _ -> screen = value }
            fun click(id: String) = screen.buttons.single { it.id.value == id }.onClick.handle(mockk<PaperDialogClickContext>())
            screens.open(player, BackpackSlots(worn = occupied))
            screen.buttons.map { it.id.value } shouldBe listOf("unequip", "recipes", "settings")
            occupied.amount = 2
            click("unequip")
            verify(exactly = 1) { runtime.changeEquipment(player, snapshot, null, null) }
            click("settings")
            screen.buttons.map { it.id.value } shouldBe listOf("held_charms", "held_modules", "position", "show_own", "controls")
        }
    }

    @Test
    fun `recipes keep native history and return to current equipment without applying any action`() {
        MockBukkitTestRuntime.open().use { paper ->
            val player = paper.addPlayer("PackReader")
            val runtime = mockk<BackpacksRuntime>(relaxed = true)
            every { runtime.heldKind(player) } returns null
            every { runtime.wornKind(any()) } answers {
                firstArg<BackpackSlots>().worn?.let { BackpackKind(BackpackDesign.CAT, BackpackTier.ONE) }
            }
            lateinit var screen: PaperDialogScreen
            lateinit var back: () -> Unit
            val plain = PlainTextComponentSerializer.plainText()
            val screens = BackpackScreens(runtime, openGuide = { viewer, section, callback ->
                viewer shouldBe player
                section shouldBe "backpack"
                back = callback
            }) { _, value, _, _ -> screen = value }
            var current = BackpackSlots()
            every { runtime.openManagement(player) } answers { screens.open(player, current); true }
            screens.syncing(player)
            repeat(3) { index ->
                val button = screen.buttons.single { it.id.value == "recipes" }
                button.closeDialogBeforeAction shouldBe false
                plain.serialize(button.label) shouldBe "Рецепты ›"
                plain.serialize(button.tooltip) shouldContain "Чармы"
                plain.serialize(button.tooltip) shouldContain "Улучшения"
                val decorated = ArcDialogPresentation("arc:dialog_ui").screen(screen, footerIsBack = false)
                val recipe = decorated.buttons.single { it.id.value == "recipes" }
                plain.serialize(recipe.label).codePoints().anyMatch { it >= 0xF0000 } shouldBe true
                recipe.onClick.handle(mockk<PaperDialogClickContext>())
                current = if (index == 1) BackpackSlots(worn = ItemStack(Material.PAPER)) else BackpackSlots()
                back()
                screen.id shouldBe "backpacks.equipment"
                screen.buttons.any { it.id.value == "open" } shouldBe (current.worn != null)
            }
            verify(exactly = 3) { runtime.openManagement(player) }
            verify(exactly = 0) { runtime.changeEquipment(any(), any(), any(), any()) }
            verify(exactly = 0) { runtime.upgrade(any(), any()) }
        }
    }

    @Test
    fun `settings distinguish both backpacks and keep the original snapshots on a stale click`() {
        MockBukkitTestRuntime.open().use { paper ->
            val player = paper.addPlayer("PackTargets")
            val runtime = mockk<BackpacksRuntime>(relaxed = true)
            val items = BackpackItems { ItemStack(Material.PAPER) }
            every { runtime.items } returns items
            val worn = requireNotNull(items.create(BackpackKind(BackpackDesign.BEAR, BackpackTier.ONE)))
            items.saveCharms(worn, arrayOf(BackpackCharm.STEP.item(), null, BackpackCharm.WATER.item()))
            val held = requireNotNull(items.create(BackpackKind(BackpackDesign.CAT, BackpackTier.SIX)))
            items.saveModules(held, arrayOf(null, BackpackModuleType.COLLECTOR.item(), null, null))
            val expectedWorn = worn.clone()
            val state = BackpackSlots(worn = worn)
            player.inventory.heldItemSlot = 4
            player.inventory.setItemInMainHand(held)
            every { runtime.wornKind(state) } returns BackpackKind(BackpackDesign.BEAR, BackpackTier.ONE)
            every { runtime.heldKind(player) } returns BackpackKind(BackpackDesign.CAT, BackpackTier.SIX)
            every { runtime.availableDesigns() } returns BackpackDesign.entries.toList()
            every { runtime.openCompartment(player, any(), expected = expectedWorn) } returns true
            every { runtime.openCompartment(player, any(), heldSlot = 4, expected = held) } returns true
            lateinit var screen: PaperDialogScreen
            val screens = BackpackScreens(runtime) { _, value, _, _ -> screen = value }
            fun click(id: String) = screen.buttons.single { it.id.value == id }.onClick.handle(mockk<PaperDialogClickContext>())
            fun plain(value: Component) = PlainTextComponentSerializer.plainText().serialize(value)
            val ids = listOf("charms", "held_charms", "modules", "held_modules")
            mockkObject(ArcMenus) {
                for (font in listOf("", "arc:dialog_ui")) {
                    val presentation = ArcDialogPresentation(font)
                    every { ArcMenus.dialogDecoration } returns presentation.decoration
                    screens.open(player, state)
                    screen.buttons.none { it.id.value in ids } shouldBe true
                    click("settings")
                    screen.columns shouldBe 2
                    val summary = plain(screen.body.single().text)
                    for (value in listOf("На мне", "Медвежонок", "В руке", "Котёнок", "2 / 3", "0 / 4", "0 / 3", "1 / 4")) {
                        summary shouldContain value
                    }
                    summary.contains("Shift") shouldBe false
                    summary.codePoints().anyMatch { it >= 0xF0000 } shouldBe font.isNotEmpty()
                    val rendered = presentation.screen(screen, footerIsBack = true)
                    rendered.buttons.map { it.id.value } shouldBe
                        ids + listOf("unequip", "swap", "appearance", "position", "show_own", "controls")
                    val (remove, swap) = rendered.buttons.drop(4)
                    plain(remove.label) shouldContain "Снять"
                    plain(swap.label) shouldContain "Поменять местами"
                    plain(swap.tooltip) shouldContain "наденете рюкзак из руки"
                    plain(swap.tooltip) shouldContain "Прежний рюкзак вернётся в руку"
                    for (button in listOf(remove, swap)) {
                        button.closeDialogBeforeAction shouldBe false
                        plain(button.label).contains('›') shouldBe false
                        if (font.isEmpty()) plain(button.label).codePoints().noneMatch { it >= 0xF0000 } shouldBe true
                        button.onClick.handle(mockk<PaperDialogClickContext>())
                    }
                    val actions = screen.buttons.filter { it.closeDialogBeforeAction }
                    actions.map { it.id.value } shouldBe ids
                    actions.map { plain(it.label) } shouldBe listOf(
                        "Чармы · на мне ›", "Чармы · в руке ›", "Улучшения · на мне ›", "Улучшения · в руке ›",
                    )
                    for ((index, action) in actions.withIndex()) {
                        (requireNotNull(DialogTextLayout.naturalWidth(action.label)) in 1..156) shouldBe true
                        plain(action.tooltip) shouldContain if (index % 2 == 0) "На мне · Медвежонок" else "В руке · Котёнок"
                        plain(action.tooltip) shouldContain if (index < 2) "пока рюкзак надет" else "фильтр автосбора"
                        click(action.id.value)
                    }
                }
                verify(exactly = 0) { runtime.openManagement(any()) }
                verify(exactly = 2) { runtime.changeEquipment(player, expectedWorn, null, null) }
                verify(exactly = 2) { runtime.changeEquipment(player, expectedWorn, 4, held) }
                for (view in listOf(BackpackView.CHARMS, BackpackView.MODULES)) {
                    verify(exactly = 2) { runtime.openCompartment(player, view, expected = expectedWorn) }
                    verify(exactly = 2) { runtime.openCompartment(player, view, heldSlot = 4, expected = held) }
                }

                every { runtime.openManagement(player) } returns true
                every { runtime.openCompartment(player, any(), expected = expectedWorn) } returns false
                every { runtime.openCompartment(player, any(), heldSlot = 4, expected = held) } returns false
                worn.amount = 2
                player.inventory.heldItemSlot = 5
                player.inventory.setItemInMainHand(ItemStack(Material.DIAMOND))
                click("swap")
                verify(exactly = 3) { runtime.changeEquipment(player, expectedWorn, 4, held) }
                click("held_charms")
                click("modules")
                verify(exactly = 3) { runtime.openCompartment(player, BackpackView.CHARMS, heldSlot = 4, expected = held) }
                verify(exactly = 3) { runtime.openCompartment(player, BackpackView.MODULES, expected = expectedWorn) }
                verify(exactly = 2) { runtime.openManagement(player) }
            }
        }
    }

    @Test
    fun `a damaged charms compartment leaves the module count and other settings usable without loading cargo`() {
        MockBukkitTestRuntime.open().use { paper ->
            val player = paper.addPlayer("PackSummary")
            val runtime = mockk<BackpacksRuntime>(relaxed = true)
            val items = mockk<BackpackItems>()
            every { runtime.items } returns items
            every { runtime.wornKind(any()) } returns BackpackKind(BackpackDesign.PUMPKIN, BackpackTier.SIX)
            every { items.charms(any()) } throws IllegalArgumentException("Invalid backpack charm")
            every { items.modules(any()) } returns arrayOf(null, BackpackModuleType.BUILDER.item(), null, null)
            lateinit var screen: PaperDialogScreen
            val screens = BackpackScreens(runtime) { _, value, _, _ -> screen = value }
            screens.open(player, BackpackSlots(worn = ItemStack(Material.PAPER)))
            screen.buttons.single { it.id.value == "settings" }.onClick.handle(mockk<PaperDialogClickContext>())
            val summary = PlainTextComponentSerializer.plainText().serialize(screen.body.single().text)
            summary shouldContain "Тыква со сладостями"
            summary shouldContain "Нет данных"
            summary shouldContain "1 / 4"
            screen.buttons.any { it.id.value == "modules" } shouldBe true
            verify(exactly = 0) { items.contents(any(), any()) }
        }
    }

    @Test
    fun `backpack settings read the wardrobe preference and only toggle the owner's view`() {
        MockBukkitTestRuntime.open().use { paper ->
            val player = paper.addPlayer("PackVisibility")
            val runtime = mockk<BackpacksRuntime>(relaxed = true)
            val plain = PlainTextComponentSerializer.plainText()
            lateinit var screen: PaperDialogScreen
            lateinit var reopen: () -> Unit
            val screens = BackpackScreens(runtime) { _, value, restore, _ -> screen = value; reopen = restore }
            fun click(id: String) = screen.buttons.single { it.id.value == id }.onClick.handle(mockk<PaperDialogClickContext>())
            fun checkToggle(hidden: Boolean) {
                screen.id shouldBe "backpacks.settings"
                val toggle = screen.buttons.single { it.id.value == "show_own" }
                plain.serialize(toggle.label) shouldBe (if (hidden) "○ Видеть свой рюкзак" else "✔ Видеть свой рюкзак")
                toggle.label.color()?.value() shouldBe (if (hidden) 0xffffff else 0x9bd48d)
                (requireNotNull(DialogTextLayout.naturalWidth(toggle.label)) in 1..(toggle.width - 8)) shouldBe true
                plain.serialize(toggle.tooltip) shouldContain (if (hidden) "Показать" else "Скрыть")
                plain.serialize(toggle.tooltip) shouldContain "Для других игроков ничего не изменится"
                toggle.closeDialogBeforeAction shouldBe false
            }
            mockkObject(WardrobeVisibility) {
                var preferences = WardrobePreferences()
                every { WardrobeVisibility.preferences(player) } answers { preferences }
                every { WardrobeVisibility.change(player, any(), any()) } answers {
                    secondArg<WardrobePreferences>() shouldBe preferences
                    preferences = thirdArg()
                    CompletableFuture.completedFuture(true)
                }
                screens.open(player, BackpackSlots())
                click("settings")
                checkToggle(hidden = true)
                // A wardrobe edit since opening invalidates the whole snapshot, including other flags.
                preferences = preferences.copy(hideOtherBackpacks = true)
                click("show_own")
                checkToggle(hidden = true)
                preferences = preferences.copy(hideOwnBackpack = false)
                click("show_own")
                verify(exactly = 0) { WardrobeVisibility.change(any(), any(), any()) }
                checkToggle(hidden = false)
                click("show_own")
                preferences shouldBe WardrobePreferences(hideOwnBackpack = true, hideOtherBackpacks = true)
                checkToggle(hidden = true)
                click("show_own")
                preferences shouldBe WardrobePreferences(hideOwnBackpack = false, hideOtherBackpacks = true)
                checkToggle(hidden = false)
                preferences = WardrobePreferences()
                reopen()
                checkToggle(hidden = true)
                verify(exactly = 2) { WardrobeVisibility.change(player, any(), any()) }
            }
        }
    }

    @Test
    fun `visibility failure allows retry and a late save never replaces a dismissed menu or its parent`() {
        MockBukkitTestRuntime.open().use { paper ->
            val player = paper.addPlayer("PackSave")
            val runtime = mockk<BackpacksRuntime>(relaxed = true)
            val state = BackpackSlots(worn = ItemStack(Material.PAPER))
            every { runtime.wornKind(state) } returns BackpackKind(BackpackDesign.BEAR, BackpackTier.ONE)
            every { runtime.heldKind(player) } returns BackpackKind(BackpackDesign.CAT, BackpackTier.TWO)
            player.inventory.setItemInMainHand(ItemStack(Material.PAPER))
            lateinit var screen: PaperDialogScreen
            lateinit var dismiss: () -> Unit
            var shown = 0
            val screens = BackpackScreens(runtime) { _, view, _, leave -> screen = view; dismiss = leave; shown++ }
            fun click(id: String) = screen.buttons.single { it.id.value == id }.onClick.handle(mockk<PaperDialogClickContext>())
            fun body() = screen.body.joinToString("\n") { PlainTextComponentSerializer.plainText().serialize(it.text) }
            mockkObject(WardrobeVisibility) {
                var write = CompletableFuture<Boolean>()
                every { WardrobeVisibility.preferences(player) } returns WardrobePreferences()
                every { WardrobeVisibility.change(player, any(), any()) } answers { write }
                screens.open(player, state)
                click("settings")
                screen.buttons.map { it.id.value }.containsAll(listOf("unequip", "swap")) shouldBe true
                click("show_own")
                screen.buttons shouldBe emptyList()
                body() shouldContain "Сохраняем видимость"
                write.completeExceptionally(IllegalStateException("save failed"))
                body() shouldContain "Не удалось изменить видимость"
                screen.buttons.map { it.id.value }.containsAll(listOf("unequip", "swap")) shouldBe true
                for (back in listOf(false, true)) {
                    write = CompletableFuture()
                    click("show_own")
                    screen.buttons shouldBe emptyList()
                    if (back) screens.open(player, state) else dismiss()
                    val before = shown
                    write.complete(false)
                    shown shouldBe before
                    if (!back) {
                        screens.open(player, state)
                        click("settings")
                    }
                }
                screen.id shouldBe "backpacks.equipment"
                verify(exactly = 3) { WardrobeVisibility.change(player, any(), any()) }
            }
        }
    }

    @Test
    fun `placed actions and return use the same anchor and recheck the wearable slot`() {
        MockBukkitTestRuntime.open().use { paper ->
            val player = paper.addPlayer("PlacedViewer")
            val runtime = mockk<BackpacksRuntime>(relaxed = true)
            val ground = mockk<BackpackDisplays.Placed>()
            val kind = BackpackKind(BackpackDesign.PUMPKIN, BackpackTier.TWO)
            var canWear = true
            var present = true
            lateinit var screen: PaperDialogScreen
            lateinit var reopen: () -> Unit
            lateinit var finishSave: (Boolean) -> Unit
            val screens = BackpackScreens(runtime) { _, value, restore, _ -> screen = value; reopen = restore }
            every { runtime.openPlacedSettings(player, ground) } answers {
                if (present) screens.placed(player, kind, ground, canWear)
                present
            }
            every { runtime.openManagement(player) } answers { screens.open(player, BackpackSlots()); true }
            every { runtime.setPosition(player, BackpackPosition.HEAD, any()) } answers { finishSave = thirdArg() }
            fun ids() = screen.buttons.map { it.id.value }
            fun click(id: String) = screen.buttons.single { it.id.value == id }.onClick.handle(mockk<PaperDialogClickContext>())
            fun plain(value: Component) = PlainTextComponentSerializer.plainText().serialize(value)

            screens.placed(player, kind, ground, canWear)
            screen.id shouldBe "backpacks.placed"
            plain(screen.title) shouldBe "Рюкзак на земле"
            val details = plain(screen.body.single().text)
            for (value in listOf("Тыква со сладостями", "Уровень II", "18 ячеек")) details shouldContain value
            ids() shouldBe listOf("equip", "open", "recover", "charms", "modules", "position", "controls")
            screen.columns shouldBe 3
            plain(screen.buttons.single { it.id.value == "recover" }.label) shouldBe "Забрать в инвентарь"
            screen.buttons.filter { it.closeDialogBeforeAction }.map { it.id.value } shouldBe
                listOf("equip", "open", "recover", "charms", "modules")
            every { runtime.openCompartment(player, any(), anchor = ground) } returns true
            click("charms")
            click("modules")
            verify(exactly = 1) { runtime.openCompartment(player, BackpackView.CHARMS, anchor = ground) }
            verify(exactly = 1) { runtime.openCompartment(player, BackpackView.MODULES, anchor = ground) }
            val restoreGround = reopen
            click("open")
            click("recover")
            click("equip")
            verify(exactly = 1) { runtime.openPlacedContents(player, ground) }
            verify(exactly = 1) { runtime.reclaimPlaced(player, ground, wear = false) }
            verify(exactly = 1) { runtime.reclaimPlaced(player, ground, wear = true) }
            verify(exactly = 0) { runtime.openManagement(player) }

            click("position")
            screen.id shouldBe "backpacks.position"
            screen.exitButton!!.closeDialogBeforeAction shouldBe false
            click("backpack_position_head")
            canWear = false
            restoreGround()
            finishSave(true)
            screen.id shouldBe "backpacks.placed"
            ids() shouldBe listOf("open", "recover", "charms", "modules", "position", "controls")
            screen.columns shouldBe 2

            every { runtime.openCompartment(player, BackpackView.MODULES, anchor = ground) } returns false
            click("modules")
            screen.id shouldBe "backpacks.placed"
            present = false
            click("modules")
            screen.id shouldBe "backpacks.equipment"
            verify(exactly = 3) { runtime.openPlacedSettings(player, ground) }
            verify(exactly = 1) { runtime.openManagement(player) }
        }
    }

    @Test
    fun `placed button frames keep native captions actions and a plain fallback`() {
        MockBukkitTestRuntime.open().use { paper ->
            val player = paper.addPlayer("PlacedStyle")
            val runtime = mockk<BackpacksRuntime>(relaxed = true)
            every { runtime.availableDesigns() } returns BackpackDesign.entries.toList()
            val ground = mockk<BackpackDisplays.Placed>()
            val kind = BackpackKind(BackpackDesign.CAT, BackpackTier.TWO)
            lateinit var screen: PaperDialogScreen
            val screens = BackpackScreens(runtime) { _, value, _, _ -> screen = value }
            val plain = PlainTextComponentSerializer.plainText()
            mockkObject(ArcMenus) {
                val settingsFrames = mapOf("charms" to 0xF9020, "modules" to 0xF9030)
                for (canWear in listOf(true, false)) {
                    val primary = if (canWear) "equip" to 0xF9000 else "open" to 0xF9080
                    every { ArcMenus.dialogDecoration } returns null
                    screens.placed(player, kind, ground, canWear)
                    screen.buttons.first().id.value shouldBe primary.first
                    val fallback = screen.buttons.associateBy { it.id.value }
                    fallback.containsKey("equip") shouldBe canWear
                    for (id in listOf("charms", "modules")) {
                        val action = fallback.getValue(id)
                        action.width shouldBe if (canWear) 150 else 196
                        plain.serialize(action.tooltip) shouldContain "На земле · Котёнок"
                        action.closeDialogBeforeAction shouldBe true
                    }
                    fallback.values.all { plain.serialize(it.label).codePoints().allMatch { cp -> cp < 0xf0000 } } shouldBe true
                    val presentation = ArcDialogPresentation("arc:dialog_ui")
                    every { ArcMenus.dialogDecoration } returns presentation.decoration
                    screens.placed(player, kind, ground, canWear)
                    screen = presentation.screen(screen, footerIsBack = false)
                    screen.exitButton shouldBe null
                    screen.buttons.first().id.value shouldBe primary.first
                    val framed = settingsFrames + primary
                    for (button in screen.buttons) {
                        val original = fallback.getValue(button.id.value)
                        val rich = plain.serialize(button.label)
                        val expected = framed[button.id.value]
                        rich.codePoints().anyMatch { it in 0xF9000..0xF905F || it in 0xF9080..0xF908F } shouldBe (expected != null)
                        if (expected != null) rich.codePoints().anyMatch { it == expected } shouldBe true
                        rich shouldContain plain.serialize(original.label).removeSuffix(" ›")
                        button.width shouldBe original.width
                        button.closeDialogBeforeAction shouldBe original.closeDialogBeforeAction
                    }
                    screen.buttons.first().onClick.handle(mockk<PaperDialogClickContext>())
                }
                verify(exactly = 1) { runtime.reclaimPlaced(player, ground, wear = true) }
                verify(exactly = 1) { runtime.openPlacedContents(player, ground) }
                screen.buttons.single { it.id.value == "controls" }.onClick.handle(mockk<PaperDialogClickContext>())
                screen.id shouldBe "backpacks.controls"
                screen.exitButton!!.id.value shouldBe "back"
            }
        }
    }

    @Test
    fun `placed appearance keeps its anchor when reopening and never changes the worn bag`() {
        MockBukkitTestRuntime.open().use { paper ->
            val player = paper.addPlayer("PlacedStyle")
            val runtime = mockk<BackpacksRuntime>(relaxed = true)
            val anchor = mockk<BackpackDisplays.Placed>()
            val replacement = mockk<BackpackDisplays.Placed>()
            val current = BackpackKind(BackpackDesign.BEAR, BackpackTier.ONE)
            every { runtime.availableDesigns() } returns listOf(BackpackDesign.BEAR, BackpackDesign.CAT)
            lateinit var screen: PaperDialogScreen
            lateinit var reopen: () -> Unit
            val screens = BackpackScreens(runtime) { _, value, restore, _ -> screen = value; reopen = restore }
            every { runtime.openPlacedSettings(player, anchor) } answers {
                screens.placed(player, current, anchor, canWear = false)
                true
            }
            every { runtime.changePlacedDesign(player, anchor, BackpackDesign.CAT) } answers {
                screens.placed(player, current.copy(design = BackpackDesign.CAT), replacement, canWear = false)
            }
            fun click(id: String) = screen.buttons.single { it.id.value == id }.onClick.handle(mockk<PaperDialogClickContext>())

            screens.placed(player, current, anchor, canWear = false)
            screen.buttons.single { it.id.value == "appearance" }.label.color()?.value() shouldBe 0xc4a7e7
            val returnToGround = reopen
            click("appearance")
            screen.id shouldBe "backpacks.appearance"
            screen.exitButton!!.id.value shouldBe "back"
            screen.exitButton!!.closeDialogBeforeAction shouldBe false
            click("design_bear")
            verify(exactly = 0) { runtime.changePlacedDesign(any(), any(), any()) }
            returnToGround()
            screen.id shouldBe "backpacks.placed"
            click("appearance")
            reopen()
            click("design_cat")
            screen.id shouldBe "backpacks.placed"
            click("open")
            verify { runtime.openPlacedSettings(player, anchor); runtime.openPlacedContents(player, replacement) }
            verify(exactly = 1) { runtime.changePlacedDesign(player, anchor, BackpackDesign.CAT) }
            verify(exactly = 0) { runtime.changeDesign(any(), any()); runtime.openManagement(any()) }
        }
    }

    @Test
    fun `controls and hotkey editor return to the same equipment or placed settings`() {
        MockBukkitTestRuntime.open().use { paper ->
            val player = paper.addPlayer("PackKeys")
            val runtime = mockk<BackpacksRuntime>(relaxed = true)
            val kind = BackpackKind(BackpackDesign.BEAR, BackpackTier.ONE)
            val anchor = mockk<BackpackDisplays.Placed>()
            lateinit var screen: PaperDialogScreen
            lateinit var leaveEditor: () -> Unit
            var editorAvailable = true
            val screens = BackpackScreens(runtime, openHotkeys = { viewer, returnTo ->
                viewer shouldBe player
                leaveEditor = returnTo
                editorAvailable
            }) { _, value, _, _ -> screen = value }
            every { runtime.openPlacedSettings(player, anchor) } answers {
                screens.placed(player, kind, anchor, canWear = true)
                true
            }
            fun click(id: String) = screen.buttons.single { it.id.value == id }.onClick.handle(mockk<PaperDialogClickContext>())
            fun body() = screen.body.joinToString("\n") { PlainTextComponentSerializer.plainText().serialize(it.text) }
            for (parent in listOf("backpacks.settings", "backpacks.placed")) {
                if (parent == "backpacks.placed") screens.placed(player, kind, anchor, canWear = true)
                else {
                    screens.open(player, BackpackSlots())
                    click("settings")
                }
                click("controls")
                screen.id shouldBe "backpacks.controls"
                for (line in listOf("Рюкзак в руке", "ПКМ в воздухе —  меню рюкзака", "Shift + ПКМ в воздухе",
                    "Shift + ПКМ по верху блока —  поставить на землю", "Рюкзак на земле", "ПКМ по рюкзаку —  открыть содержимое",
                    "ЛКМ по рюкзаку —  настройки", "Shift + ПКМ по рюкзаку —  надеть",
                    "Надетый рюкзак", "Shift ×2 → ЛКМ в воздухе —  открыть даже с вещью в руке")) {
                    body() shouldContain line
                }
                body().contains("снаряжение") shouldBe false
                body().contains("в присяде") shouldBe false
                body().substringBefore("Рюкзак на земле") shouldContain "Shift + ПКМ по верху блока"
                body().substringAfter("Надетый рюкзак") shouldContain "Shift + ПКМ по верху блока —  поставить пустой рукой"
                body().contains("Надетый рюкзак · пустая рука") shouldBe false
                body().contains("Shift + ЛКМ по рюкзаку") shouldBe false
                click("hotkey")
                leaveEditor()
                screen.id shouldBe "backpacks.controls"
                screen.exitButton!!.onClick.handle(mockk<PaperDialogClickContext>())
                screen.id shouldBe parent
            }
            click("controls")
            editorAvailable = false
            click("hotkey")
            body() shouldContain "Выбор сочетания сейчас недоступен."
        }
    }

    @Test
    fun `decorated controls use the pack icons without losing a binding in the aligned panel`() {
        val panel = BackpackControls.panel(listOf(MenuShortcutGesture.SNEAK_SLOT_4), detailed = true, decorated = true)
        val decorated = ControlIcons.body(panel.text)
        val icons = decorated.iterable(ComponentIteratorType.DEPTH_FIRST).filterIsInstance<TranslatableComponent>()
        icons.map { it.key().substringAfterLast('.') } shouldBe listOf(
            "rmb", "shift", "rmb", "shift", "rmb", "rmb", "lmb", "shift", "rmb",
            "shift", "lmb", "shift", "rmb", "shift",
        )
        val text = PlainTextComponentSerializer.plainText().serialize(decorated)
        text shouldContain " ×2 → "
        text shouldContain " + 4"
    }

    @Test
    fun `main and controls reflect live bindings without duplicating gestures in settings`() {
        MockBukkitTestRuntime.open().use { paper ->
            val player = paper.addPlayer("PackShortcut")
            val runtime = mockk<BackpacksRuntime>(relaxed = true)
            every { runtime.wornKind(any()) } returns null
            every { runtime.heldKind(player) } returns null
            val data = mutableMapOf(MenuShortcutGesture.SNEAK_SLOT_4.metaKey to "backpack")
            val hook = mockk<LuckPermsHook> {
                every { getCachedMeta(player.uniqueId, any()) } answers { data[secondArg<String>()] }
            }
            lateinit var screen: PaperDialogScreen
            val screens = BackpackScreens(runtime) { _, value, _, _ -> screen = value }
            fun body() = screen.body.joinToString("\n") { PlainTextComponentSerializer.plainText().serialize(it.text) }
            fun click(id: String) = screen.buttons.single { it.id.value == id }.onClick.handle(mockk<PaperDialogClickContext>())
            val previous = HookRegistry.luckPermsHook
            try {
                HookRegistry.luckPermsHook = hook
                screens.open(player, BackpackSlots())
                body() shouldContain "Shift + 4"
                click("settings")
                body().contains("Shift") shouldBe false
                body() shouldContain "Наденьте рюкзак или возьмите его в руку"
                data[MenuShortcutGesture.JUMP_SWAP.metaKey] = "backpack"
                click("controls")
                body() shouldContain "Прыжок + F"
                body() shouldContain "Shift + 4"
                data[MenuShortcutGesture.ENABLED_META_KEY] = "false"
                screens.open(player, BackpackSlots())
                body().contains("Shift + 4") shouldBe false
                body().contains("Прыжок + F") shouldBe false
                body() shouldContain "Shift ×2 → ЛКМ в воздухе"
            } finally {
                HookRegistry.luckPermsHook = previous
            }
        }
    }

    @Test
    fun `equipment position survives leave and reopen with one write and no stale dialog`() {
        MockBukkitTestRuntime.open().use { paper ->
            val player = paper.addPlayer("Wearer")
            val other = paper.addPlayer("Other")
            val data = mutableMapOf<Pair<UUID, String>, String>()
            var write = CompletableFuture<Void>()
            val hook = mockk<LuckPermsHook> {
                every { getCachedMeta(any(), any()) } answers { data[firstArg<UUID>() to secondArg<String>()] }
                every { setMeta(any(), any(), any()) } answers {
                    val key = firstArg<UUID>() to secondArg<String>()
                    val value = thirdArg<String>()
                    write.thenRun { data[key] = value }
                }
            }
            val runtime = mockk<BackpacksRuntime>(relaxed = true)
            every { runtime.setPosition(any(), any(), any()) } answers {
                val result = thirdArg<(Boolean) -> Unit>()
                secondArg<BackpackPosition>().saveFor(firstArg<Player>()).whenComplete { ok, failure ->
                    result(failure == null && ok == true)
                }
                Unit
            }
            lateinit var screen: PaperDialogScreen
            lateinit var dismissed: () -> Unit
            var shown = 0
            val screens = BackpackScreens(runtime) { _, view, _, onDismiss -> screen = view; dismissed = onDismiss; shown++ }
            fun openEquipment() = screens.open(player, BackpackSlots())
            fun click(id: String) = screen.buttons.single { it.id.value == id }.onClick.handle(mockk<PaperDialogClickContext>())
            fun labels() = screen.buttons.map { PlainTextComponentSerializer.plainText().serialize(it.label) }
            val previous = HookRegistry.luckPermsHook
            try {
                HookRegistry.luckPermsHook = hook
                openEquipment()
                click("settings")
                click("position")
                screen.id shouldBe "backpacks.position"
                labels() shouldBe listOf("✔ На спине", "Спереди", "На голове", "На верёвке")
                click("backpack_position_back")
                verify(exactly = 0) { hook.setMeta(any(), any(), any()) }
                click("backpack_position_trail")
                screen.buttons shouldBe emptyList()
                dismissed()
                openEquipment()
                click("settings")
                click("position")
                screen.buttons shouldBe emptyList()
                // A direct return to a same-owner ancestor uses Core's refresh path without onDismiss.
                openEquipment()
                val before = shown
                write.complete(null)
                shown shouldBe before
                verify(exactly = 1) { hook.setMeta(player.uniqueId, "arc-backpack-position", "trail") }
                BackpackPosition.forPlayer(other) shouldBe BackpackPosition.BACK
                click("settings")
                click("position")
                labels().last() shouldBe "✔ На верёвке"
                write = CompletableFuture()
                click("backpack_position_front")
                write.completeExceptionally(IllegalStateException("save failed"))
                labels().last() shouldBe "✔ На верёвке"
                screen.body.any { PlainTextComponentSerializer.plainText().serialize(it.text).contains("Выберите его ещё раз") } shouldBe true
                write = CompletableFuture.completedFuture(null)
                for (choice in listOf(BackpackPosition.FRONT, BackpackPosition.HEAD, BackpackPosition.BACK)) {
                    click("backpack_position_${choice.id}")
                    data[player.uniqueId to "arc-backpack-position"] shouldBe choice.id
                    BackpackPosition.forPlayer(player) shouldBe choice
                }
                data[player.uniqueId to "arc-backpack-position"] = "unknown"
                BackpackPosition.forPlayer(player) shouldBe BackpackPosition.BACK
            } finally { HookRegistry.luckPermsHook = previous }
        }
    }
}
