@file:Suppress("INVISIBLE_MEMBER", "INVISIBLE_REFERENCE") // Core's headless presenter, real registrations and history.

package ru.arc.enchanting

import com.google.gson.GsonBuilder
import com.google.gson.JsonParser
import io.kotest.core.spec.style.StringSpec
import io.kotest.matchers.shouldBe
import io.mockk.every
import io.mockk.mockk
import io.mockk.mockkStatic
import io.mockk.unmockkStatic
import io.mockk.verify
import io.papermc.paper.connection.PlayerGameConnection
import net.advancedplugins.ae.api.AEAPI
import net.kyori.adventure.key.Key
import net.kyori.adventure.text.Component
import net.kyori.adventure.text.ComponentIteratorType
import net.kyori.adventure.text.serializer.gson.GsonComponentSerializer
import net.kyori.adventure.text.serializer.legacy.LegacyComponentSerializer
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer
import org.bukkit.Material
import org.bukkit.NamespacedKey
import org.bukkit.configuration.file.YamlConfiguration
import org.bukkit.inventory.ItemStack
import org.bukkit.persistence.PersistentDataType
import ru.arc.config.ConfigManager
import ru.arc.core.LifecycleTaskScope
import ru.arc.core.TestTaskScheduler
import ru.arc.gui.ArcMenus
import ru.arc.helpcenter.HelpCenterEnchantment
import ru.arc.helpcenter.HelpCenterEnchantmentsCatalog
import ru.arc.paper.menu.PaperDialogActionId
import ru.arc.paper.menu.PaperDialogButton
import ru.arc.paper.menu.PaperDialogClickContext
import ru.arc.paper.menu.PaperDialogRuntime
import ru.arc.paper.menu.PaperDialogScreen
import ru.arc.paper.menu.PaperDialogSessionRegistration
import ru.arc.paper.testing.MockBukkitTestRuntime
import ru.arc.payments.ItemPaymentOutcome
import ru.arc.payments.ItemPaymentRequest
import ru.arc.payments.ItemPayments
import ru.arc.ui.MenuControls
import java.nio.file.Files
import java.nio.file.Path

class AdvancedRandomBookShopTest : StringSpec({
    "six group prices lead to a separate confirmation and a sealed receipt, exact orders keep their levels" {
        withShop {
            val screens = linkedMapOf<String, PaperDialogScreen>()
            ArcMenus.configureDialogDecoration("arc:dialog_ui")
            open() shouldBe true
            screens["random-shop"] = prepared()
            val groups = screens.getValue("random-shop").buttons
            groups.map { it.width }.distinct() shouldBe listOf(143)
            groups.filter { it.id.value.startsWith("group_") }.map {
                visible(it.label).substringBefore("💰").dropWhile { char -> !char.isDigit() }
            } shouldBe listOf("1K", "2K", "6.25K", "12.5K", "20K", "50K")
            repeat(3) {
                click("group_legendary")
                screen.buttons.single().id.value shouldBe "buy_random_book"
                screens["random-confirm"] = prepared()
                visible(screen.buttons.single().label).contains("20K💰") shouldBe true
                visible(screen.body.single().text).contains("20K💰") shouldBe true
                click("back_to_levels")
                screen.id shouldBe "enchanting.book.shop.random"
            }
            click("catalog")
            returned shouldBe 1
            verify(exactly = 0) { payments.submit(any(), any(), any(), any()) }
            verify(exactly = 0) { AEAPI.getRightClickBook(any()) }

            open() shouldBe true
            click("group_legendary")
            click("buy_random_book")
            validate() shouldBe true
            applyBook()
            finish(ItemPaymentOutcome.SUCCESS)
            scheduler.tick()
            screens["random-success"] = prepared()
            visible(screen.body.single().text).contains("Легендарная") shouldBe true
            click("return_from_result")
            screen.id shouldBe "enchanting.book.shop.random"

            shop.openPurchase(player, "aquatic") {} shouldBe true
            screens["exact-shop"] = prepared()
            screen.buttons.map { it.id.value } shouldBe listOf("level_0", "level_1", "level_2", "fill_offers")
            click("level_2")
            screens["exact-confirm"] = prepared()
            screen.buttons.single().id.value shouldBe "buy_book"
            visible(screen.buttons.single().label).contains("180K💰") shouldBe true
            export(screens)
            screens.values.forEach { view ->
                view.buttons.filterNot { it.id.value.startsWith("fill_") }.forEach { button ->
                    button.label.iterable(ComponentIteratorType.DEPTH_FIRST).count {
                        it.font()?.asString() == "arc:dialog_button_icons"
                    } shouldBe 1
                }
            }
            val gson = GsonComponentSerializer.gson()
            for (id in listOf("random-shop", "random-success")) {
                gson.serialize(screens.getValue(id).body.single().text).contains("arc.ui.control.rmb") shouldBe true
            }
        }
    }

    "Core Back from processing, receipts and the direct shop catalogue restores a usable shelf without replaying a debit" {
        withShop {
            val shopper = player
            val connection = mockk<PlayerGameConnection> { every { player } returns shopper }
            lateinit var shown: PaperDialogScreen
            lateinit var registration: PaperDialogSessionRegistration
            PaperDialogRuntime(runtime.createSimplePlugin("BookHistory")) { _, page, keys ->
                shown = page
                registration = keys
            }.use { dialog ->
                dialogs = dialog
                fun dispatch(key: Key) = dialog.onCustomClick(mockk {
                    every { commonConnection } returns connection
                    every { identifier } returns key
                    every { dialogResponseView } returns null
                })
                fun clickRegistered(name: String? = null): Key {
                    val button = if (name == null) checkNotNull(shown.exitButton) else shown.buttons.single { it.id.value == name }
                    return Key.key(registration.key(button.id)).also(::dispatch)
                }
                val overview = PaperDialogScreen(id = "help.enchantments", title = Component.text("Чары"),
                    buttons = listOf(PaperDialogButton(PaperDialogActionId.of("shop"), Component.text("Книги")) { open() }))
                dialog.openRoot(player, overview)
                clickRegistered("shop")
                repeat(3) { attempt ->
                    clickRegistered("group_simple")
                    val spent = clickRegistered("buy_random_book")
                    shown.buttons.isEmpty() shouldBe true
                    if (attempt == 0) {
                        clickRegistered()
                        validate() shouldBe false
                        finish(ItemPaymentOutcome.CANCELLED)
                    } else {
                        validate() shouldBe true
                        applyBook()
                        finish(ItemPaymentOutcome.SUCCESS)
                        if (attempt == 1) {
                            scheduler.tick()
                            shown.id shouldBe "enchanting.book.shop.result"
                        }
                        clickRegistered()
                        scheduler.tick()
                    }
                    dispatch(spent)
                    shown.id shouldBe "enchanting.book.shop.random"
                }
                clickRegistered()
                shown.id shouldBe "help.enchantments"
                dialog.beginFlow(player)
                shop.openRandomShop(player) { dialog.openInFlow(player, overview) } shouldBe true
                repeat(3) { attempt ->
                    val oldCatalogue = clickRegistered("catalog")
                    shown.id shouldBe "help.enchantments"
                    menu.set("inventory.items.0.price", if (attempt == 0) "exp:1000" else "money:1000")
                    clickRegistered()
                    shown.id shouldBe "enchanting.book.shop.random"
                    shown.buttons.any { it.id.value == "group_simple" } shouldBe (attempt != 0)
                    dispatch(oldCatalogue)
                    clickRegistered("group_legendary")
                    shown.buttons.single().id.value shouldBe "buy_random_book"
                    clickRegistered()
                    shown.id shouldBe "enchanting.book.shop.random"
                }
                player.inventory.getItem(0)?.amount shouldBe 2
                verify(exactly = 3) { payments.submit(any(), any(), any(), any()) }
            }
        }
    }

    "compact prices retain every paid digit for larger levels and fractional thousands" {
        bookPrice(99_999) shouldBe "999.99"
        bookPrice(100_000) shouldBe "1K"
        bookPrice(625_000) shouldBe "6.25K"
        bookPrice(13_125_000) shouldBe "131.25K"
        bookPrice(100_000_000) shouldBe "1M"
        bookPrice(112_500_000) shouldBe "1.125M"
    }

    "a single native wrapper goes to a matching stack with one journaled debit and exact preimage" {
        withShop {
            val before = closed("SIMPLE").apply { amount = 8 }
            player.inventory.setItem(7, before.clone())
            open() shouldBe true
            click("group_simple")
            val confirm = screen.buttons.single()
            click(confirm)
            click(confirm)
            verify(exactly = 1) { payments.submit(any(), any(), any(), any()) }
            verify(exactly = 1) { AEAPI.getRightClickBook("SIMPLE") }
            request.priceMinor shouldBe 100_000L
            request.slot shouldBe 7
            request.originalItemBytes.contentEquals(before.serializeAsBytes()) shouldBe true
            validate() shouldBe true
            player.inventory.setItem(7, before.clone().apply { amount = 7 })
            validate() shouldBe false
            player.inventory.setItem(7, closed("UNIQUE").apply { amount = 8 })
            validate() shouldBe false
            player.inventory.setItem(7, before.clone())
            validate() shouldBe true
            applyBook()
            validate() shouldBe false
            player.inventory.getItem(7) shouldBe before.clone().apply { amount = 9 }
            player.inventory.getItem(0) shouldBe null
        }
    }

    "configured access, provider pool, currency, inventory and player world are checked again before debit" {
        withShop {
            enabled = false
            open() shouldBe false
            enabled = true
            settings.set("permissions.enchanter.enabled", true)
            open() shouldBe false
            settings.set("permissions.enchanter.enabled", false)
            menu.set("disabled-in-worlds", listOf(player.world.name))
            open() shouldBe false
            menu.set("disabled-in-worlds", emptyList<String>())
            menu.set("inventory.items.0.price", "exp:1000")
            open() shouldBe true
            screen.buttons.none { it.id.value == "group_simple" } shouldBe true
            click("group_elite")
            click("buy_random_book")
            request.priceMinor shouldBe 625_000L
            request.slot shouldBe 0
            validate() shouldBe true
            menu.set("inventory.items.2.price", "money:1000")
            validate() shouldBe false
            menu.set("inventory.items.2.price", "money:6250")
            available = false
            validate() shouldBe false
            available = true
            settings.set("commands.enchanter.enabled", false)
            validate() shouldBe false
            settings.set("commands.enchanter.enabled", true)
            player.inventory.setItem(0, ItemStack(Material.STONE))
            validate() shouldBe false
            player.inventory.clear(0)
            validate() shouldBe true
            player.teleport(runtime.addSimpleWorld("survival").spawnLocation)
            validate() shouldBe false
            open() shouldBe false
        }
    }

    "full inventory, wrong native group and retired confirmation cannot charge or drop the purchase" {
        withShop {
            open() shouldBe true
            click("group_simple")
            val stale = screen.buttons.single()
            repeat(36) { player.inventory.setItem(it, ItemStack(Material.STONE)) }
            click("buy_random_book")
            visible(screen.body.last().text).contains("Освободите") shouldBe true
            player.inventory.clear(0)
            every { AEAPI.getRightClickBook("SIMPLE") } returns closed("FABLED")
            click("buy_random_book")
            visible(screen.body.last().text).contains("недоступен") shouldBe true
            open() shouldBe true
            click(stale)
            verify(exactly = 0) { payments.submit(any(), any(), any(), any()) }
            player.inventory.getItem(0) shouldBe null
        }
    }

    "Back while the payment intent settles cancels its slot and renews the next confirmation" {
        withShop {
            open() shouldBe true
            val selection = checkNotNull(reopen)
            click("group_fabled")
            click("buy_random_book")
            request.priceMinor shouldBe 5_000_000L
            dismiss()
            validate() shouldBe false
            selection()
            finish(ItemPaymentOutcome.CANCELLED)
            click("group_fabled")
            click("buy_random_book")
            validate() shouldBe true
            shop.close()
            validate() shouldBe false
        }
    }
})

private val prices = linkedMapOf("SIMPLE" to 1000, "UNIQUE" to 2000, "ELITE" to 6250,
    "ULTIMATE" to 12500, "LEGENDARY" to 20000, "FABLED" to 50000)
private val groupTag = NamespacedKey("advancedenchantments", "rcbook_new")

private fun closed(group: String) = ItemStack(Material.FIREWORK_STAR).apply {
    editMeta { it.persistentDataContainer.set(groupTag, PersistentDataType.STRING, group) }
}

private fun visible(component: Component) =
    PlainTextComponentSerializer.plainText().serialize(component).replace(Regex("\\p{Co}"), "")

private fun withShop(test: ShopFixture.() -> Unit) {
    MockBukkitTestRuntime.open().use { runtime ->
        val directory = Files.createTempDirectory("advanced-random-shop")
        try {
            Class.forName(AEAPI::class.java.name, true, AEAPI::class.java.classLoader)
            mockkStatic(AEAPI::class)
            ConfigManager.clear()
            val fixture = ShopFixture(runtime, directory)
            fixture.shop.use { fixture.test() }
        } finally {
            ArcMenus.configureDialogDecoration("")
            unmockkStatic(AEAPI::class)
            ConfigManager.clear()
            directory.toFile().deleteRecursively()
        }
    }
}

private class ShopFixture(val runtime: MockBukkitTestRuntime, directory: Path) {
    val player = runtime.addPlayer("Shopper")
    val settings = YamlConfiguration().apply { set("commands.enchanter.enabled", true) }
    val menu = YamlConfiguration().apply {
        set("inventory.size", 18)
        prices.entries.forEachIndexed { index, (group, price) ->
            set("inventory.items.$index.enchant-group", group)
            set("inventory.items.$index.price", "money:$price")
        }
    }
    val scheduler = TestTaskScheduler()
    val payments = mockk<ItemPayments>(relaxed = true)
    var enabled = true
    var available = true
    var returned = 0
    lateinit var screen: PaperDialogScreen
    var dialogs: PaperDialogRuntime? = null
    lateinit var dismiss: () -> Unit
    var reopen: (() -> Unit)? = null
    lateinit var request: ItemPaymentRequest
    lateinit var validate: () -> Boolean
    lateinit var applyBook: () -> Unit
    lateinit var finish: (ItemPaymentOutcome) -> Unit
    val shop: AdvancedBookShop

    init {
        runtime.createSimplePlugin("AdvancedEnchantments")
        player.teleport(runtime.addSimpleWorld("rc_origin_spawn").spawnLocation)
        every { AEAPI.getGroups() } returns prices.keys.toList()
        every { AEAPI.getEnchantmentsByGroup(any()) } answers { listOf(firstArg<String>().lowercase()) }
        every { AEAPI.getGroup(any()) } answers { firstArg<String>().uppercase() }
        every { AEAPI.getGroup("aquatic") } returns "LEGENDARY"
        every { AEAPI.getRightClickBook(any()) } answers { closed(firstArg()) }
        every { AEAPI.getEnchantGroupFromRightClickableBook(any()) } answers {
            firstArg<ItemStack>().itemMeta.persistentDataContainer.get(groupTag, PersistentDataType.STRING)
        }
        every { payments.isReady } returns true
        every { payments.submit(any(), any(), any(), any()) } answers {
            request = firstArg()
            validate = secondArg()
            applyBook = thirdArg()
            finish = arg(3)
        }
        val entry = HelpCenterEnchantment("aquatic", "Подводное дыхание", "", "", setOf("DIAMOND_HELMET"),
            "LEGENDARY", 3, true)
        shop = AdvancedBookShop(EnchantingConfig.load(directory), payments,
            catalog = { HelpCenterEnchantmentsCatalog(true, listOf(entry)) },
            configuredLevels = { listOf(1, 2, 3) }, isAvailableFromEnchanter = { available },
            serverName = { "spawn" }, taskScope = LifecycleTaskScope(scheduler),
            openDialog = { viewer, page, refresh, close ->
                screen = page
                reopen = refresh
                dismiss = close
                dialogs?.openInFlow(viewer, page, refresh, close)
            },
            nativeOffers = NativeEnchanterOffers({ enabled }, { settings }, { menu }))
        shop.start()
    }

    fun open() = shop.openRandomShop(player) { returned++ }
    fun click(id: String) = click((screen.buttons + listOfNotNull(screen.exitButton)).single { it.id.value == id })
    fun click(button: PaperDialogButton) {
        val context = mockk<PaperDialogClickContext>()
        every { context.player } returns player
        button.onClick.handle(context)
    }

    fun prepared(): PaperDialogScreen {
        val close = PaperDialogButton(PaperDialogActionId.of("close_menu"), Component.text("Закрыть"),
            width = 200, closeDialogBeforeAction = true) {}
        return MenuControls.decorate(ArcMenus.prepareDialog(screen, screen.exitButton != null, close))
    }
}

private fun export(screens: Map<String, PaperDialogScreen>) {
    fun encode(serialize: (Component) -> Any) = screens.mapValues { (_, view) -> mapOf(
        "title" to serialize(view.title), "columns" to view.columns,
        "body" to view.body.map { mapOf("text" to serialize(it.text), "width" to it.width) },
        "inputs" to emptyList<Any>(),
        "buttons" to view.buttons.map { mapOf("id" to it.id.value, "text" to serialize(it.label),
            "tooltip" to serialize(it.tooltip), "width" to it.width) },
        "exit" to view.exitButton?.let { mapOf("text" to serialize(it.label), "width" to it.width) },
    ) }
    val legacy = LegacyComponentSerializer.builder().character('&').hexColors().build()
    val gson = GsonComponentSerializer.gson()
    val output = Files.createDirectories(Path.of("build/reports/ae-shop-preview"))
    val json = GsonBuilder().disableHtmlEscaping().setPrettyPrinting().create()
    Files.writeString(output.resolve("content.json"), json.toJson(encode(legacy::serialize)))
    Files.writeString(output.resolve("components.json"), json.toJson(encode { JsonParser.parseString(gson.serialize(it)) }))
}
