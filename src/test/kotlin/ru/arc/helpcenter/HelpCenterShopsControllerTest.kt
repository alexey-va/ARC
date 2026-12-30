package ru.arc.helpcenter

import com.olziedev.playerwarps.api.PlayerWarpsAPI
import com.olziedev.playerwarps.api.events.warp.PlayerWarpTeleportEvent
import com.olziedev.playerwarps.api.expansion.WCurrency
import com.olziedev.playerwarps.api.player.WPlayer
import com.olziedev.playerwarps.api.warp.WCategory
import com.olziedev.playerwarps.api.warp.WLocation
import com.olziedev.playerwarps.api.warp.Warp
import io.kotest.assertions.throwables.shouldThrow
import io.kotest.core.spec.style.StringSpec
import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldContain
import io.mockk.every
import io.mockk.mockk
import io.mockk.mockkStatic
import io.mockk.unmockkStatic
import io.mockk.verify
import net.kyori.adventure.key.Key
import net.kyori.adventure.text.Component
import net.kyori.adventure.text.ComponentIteratorType
import net.kyori.adventure.text.minimessage.MiniMessage
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer
import ru.arc.config.EmptyConfig
import ru.arc.gui.ArcDialogPresentation
import ru.arc.gui.DialogVillageFiller
import ru.arc.paper.menu.PaperDialogClickContext
import ru.arc.paper.menu.PaperDialogScreen
import ru.arc.paper.testing.MockBukkitTestRuntime
import java.util.UUID
import java.util.function.Consumer

class HelpCenterShopsControllerTest : StringSpec({
    "shop cards filter by name or owner, keep the page and restore input on Back" {
        MockBukkitTestRuntime.open().use { paper ->
            val player = paper.addPlayer("Buyer")
            val plugin = paper.createSimplePlugin("ShopScreens")
            val gateway = mockk<HelpCenterGateway>()
            val shops = (1..5).map { id ->
                HelpCenterWarp(id.toLong(), "Лавка $id", "Fox$id", "survival", "world",
                    1.0, 70.0, 2.0, null, 12.5, mapOf("Vault" to "12.5"), "12.5")
            }
            every { gateway.loadShopWarps(player) } returns shops
            HelpCenterNavigation(plugin).use { navigation ->
                for (font in listOf("arc:dialog_ui", "")) {
                    val settings = HelpCenterConfig(EmptyConfig).snapshot().copy(decorationFont = font)
                    val presentation = ArcDialogPresentation(font)
                    lateinit var screen: PaperDialogScreen
                    lateinit var returnFromCard: (PaperDialogClickContext?) -> Unit
                    var opened: HelpCenterWarp? = null
                    var returned = false
                    val controller = HelpCenterShopsController(
                        settings, gateway, navigation, { _, view -> screen = presentation.screen(view, true) },
                        { "Обычный мир" }, { name, _ -> name },
                    ) { _, warp, back -> opened = warp; returnFromCard = back }
                    fun plain(value: Component) = PlainTextComponentSerializer.plainText().serialize(value)
                    fun firstShop() = screen.buttons.single { it.id.value == "shop_0" }
                    fun click(id: String, input: String? = null) {
                        val context = mockk<PaperDialogClickContext>(relaxUnitFun = true)
                        every { context.text(any()) } returns (input ?: screen.inputs.singleOrNull()?.initial)
                        (screen.buttons + listOfNotNull(screen.exitButton)).single { it.id.value == id }.onClick.handle(context)
                    }
                    fun checkGrid() {
                        screen.id shouldBe "help.trade.shops"
                        screen.columns shouldBe 2
                        screen.buttons.size % screen.columns shouldBe 0
                        plain(screen.externalTitle) shouldBe plain(MiniMessage.miniMessage().deserialize(settings.text("shops-title")))
                        screen.title.iterable(ComponentIteratorType.DEPTH_FIRST)
                            .any { it.font()?.asString() in setOf("arc:h2", "arc:h3") } shouldBe font.isNotEmpty()
                        screen.inputs.single().width shouldBe 288
                        for (button in screen.buttons) {
                            button.width shouldBe DialogVillageFiller.COMPACT
                            button.closeDialogBeforeAction shouldBe false
                            val filler = button.id.value.startsWith("fill_")
                            button.label.iterable(ComponentIteratorType.DEPTH_FIRST)
                                .count { it.font() == Key.key("arc:dialog_button_icons") } shouldBe
                                (if (font.isNotEmpty() && !filler) 1 else 0)
                            if (filler) {
                                button.tooltip shouldBe Component.empty()
                                plain(button.label).contains(Character.toString(0xF9091)) shouldBe font.isNotEmpty()
                            }
                        }
                    }
                    controller.open(player, null) { returned = true }
                    checkGrid()
                    screen.buttons.count { it.id.value.startsWith("shop_") } shouldBe 4
                    click("shops_next")
                    checkGrid()
                    screen.buttons.map { it.id.value } shouldBe
                        listOf("search_submit", "retry", "shop_0", "fill_shops", "shops_previous", "fill_next")
                    plain(firstShop().tooltip) shouldContain "Fox5"
                    repeat(3) {
                        click("shop_0")
                        opened shouldBe shops.last()
                        returnFromCard(null)
                        plain(screen.inputs.single().label) shouldContain "2/2"
                    }
                    every { gateway.loadShopWarps(player) } throws IllegalStateException("cache not ready")
                    click("retry")
                    screen.buttons.single().id.value shouldBe "retry"
                    every { gateway.loadShopWarps(player) } returns shops
                    click("retry")
                    plain(screen.inputs.single().label) shouldContain "2/2"
                    click("shops_previous")
                    click("search_submit", " fOx2 ")
                    checkGrid()
                    screen.inputs.single().initial shouldBe "fOx2"
                    plain(firstShop().label) shouldContain "Лавка 2"
                    click("shop_0", "лавка 3")
                    opened shouldBe shops[1]
                    checkNotNull(navigation.returnTarget(player)).invoke()
                    screen.inputs.single().initial shouldBe "лавка 3"
                    plain(firstShop().label) shouldContain "Лавка 3"
                    click("search_submit", "нет совпадений")
                    checkGrid()
                    screen.buttons.map { it.id.value } shouldBe listOf("search_submit", "clear")
                    click("clear")
                    screen.inputs.single().initial shouldBe ""
                    click("back")
                    returned shouldBe true
                }
                verify(exactly = 0) { gateway.teleportWarp(any(), any()) }
            }
        }
    }

    "an unavailable provider and an empty catalog offer a fresh read without a fallback to other warps" {
        MockBukkitTestRuntime.open().use { paper ->
            val player = paper.addPlayer("Buyer")
            val plugin = paper.createSimplePlugin("ShopRetry")
            val gateway = mockk<HelpCenterGateway>()
            val settings = HelpCenterConfig(EmptyConfig).snapshot().copy(decorationFont = "arc:dialog_ui")
            val presentation = ArcDialogPresentation(settings.decorationFont)
            every { gateway.loadShopWarps(player) } throws IllegalStateException("cache not ready")
            HelpCenterNavigation(plugin).use { navigation ->
                lateinit var screen: PaperDialogScreen
                val controller = HelpCenterShopsController(
                    settings, gateway, navigation, { _, view -> screen = presentation.screen(view, true) }, { it }, { name, _ -> name },
                ) { _, _, _ -> error("no card available") }
                fun checkStatus() {
                    screen.columns shouldBe 1
                    screen.inputs.isEmpty() shouldBe true
                    val retry = screen.buttons.single()
                    retry.id.value shouldBe "retry"
                    retry.closeDialogBeforeAction shouldBe false
                    retry.label.iterable(ComponentIteratorType.DEPTH_FIRST)
                        .count { it.font() == Key.key("arc:dialog_button_icons") } shouldBe 1
                    screen.exitButton?.id?.value shouldBe "back"
                }
                val click = mockk<PaperDialogClickContext>(relaxUnitFun = true)
                controller.open(player, click) {}
                verify { click.reportOutcome("failed", "catalog_load_failed", "help.trade.shops") }
                checkStatus()
                val errorBody = screen.body.single().text
                every { gateway.loadShopWarps(player) } returns emptyList()
                screen.buttons.single().onClick.handle(click)
                verify { click.reportOutcome("succeeded", null, "help.trade.shops") }
                checkStatus()
                (screen.body.single().text != errorBody) shouldBe true
                verify(exactly = 0) { gateway.loadWarps(any()) }
            }
        }
    }

    "only the viewer's PlayerWarps category supplies shops and confirmation rechecks membership access owner and price" {
        MockBukkitTestRuntime.open().use { paper ->
            val plugin = paper.createSimplePlugin("PlayerWarps")
            val player = paper.addPlayer("Buyer")
            val access = player.addAttachment(plugin)
            access.setPermission("pw.warp", true)
            access.setPermission("pw.open", true)
            val api = mockk<PlayerWarpsAPI>()
            val category = mockk<WCategory>()
            val ownerId = UUID.randomUUID()
            val otherId = UUID.randomUUID()
            val console = UUID.randomUUID()
            fun cached(id: UUID, name: String) = mockk<WPlayer> {
                every { getUUID() } returns id
                every { getName() } returns name
            }
            val viewer = cached(player.uniqueId, "Buyer")
            val location = mockk<WLocation>(relaxUnitFun = true) {
                every { getWorld() } returns "vanilla"
                every { getWarpServer() } returns "survival"
                every { getX() } returns 1.0
                every { getY() } returns 70.0
                every { getZ() } returns 2.0
            }
            val quote = mockk<WCurrency.CurrencySection>()
            every { quote.price } returns 12.5
            every { quote.currencyNames } returns mapOf("Vault" to "12.50")
            every { quote.getPrefix(any()) } returns "12.50"
            fun warp(number: Long, name: String, owner: UUID?) = mockk<Warp> {
                every { getID() } returns number
                every { getWarpName() } returns name
                every { getUUID() } returns owner
                every { getWarpLocation() } returns location
                every { getWarpDescription(false) } returns null
                every { getTeleportPrice(viewer, any()) } returns quote
            }
            val shop = warp(4L, "Берёзка", ownerId)
            val uncached = warp(8L, "Other", UUID.randomUUID())
            val all = listOf(shop, warp(5L, "Wood", ownerId), warp(6L, "Bank", console), warp(7L, "Server", null), uncached)
            val players = listOf(viewer, cached(ownerId, "Fox"), cached(otherId, "Fox"))
            mockkStatic(PlayerWarpsAPI::class)
            try {
                every { PlayerWarpsAPI.getInstance() } returns api
                every { PlayerWarpsAPI.getInstance(any<Consumer<PlayerWarpsAPI>>()) } answers {
                    firstArg<Consumer<PlayerWarpsAPI>>().accept(api)
                }
                every { api.consoleUUID } returns console
                every { api.getWarpPlayers() } returns players
                every { api.getWarpCategory("shops") } returns category
                every { api.getPlayerWarp("Берёзка", player) } returns shop
                every { category.isAll } returns false
                every { category.hasPermission(player) } returns true
                every { category.getWarps(false, player) } returns all
                BukkitHelpCenterGateway().use { gateway ->
                    val card = gateway.loadShopWarps(player).single()
                    card.shopOwnerId shouldBe ownerId
                    card.price shouldBe 12.5
                    card.currencies shouldBe mapOf("Vault" to "12.50")
                    gateway.teleportWarp(player, card) shouldBe true
                    every { category.getWarps(false, player) } returns emptyList()
                    gateway.teleportWarp(player, card) shouldBe false
                    every { category.getWarps(false, player) } returns all
                    every { category.hasPermission(player) } returns false
                    gateway.teleportWarp(player, card) shouldBe false
                    every { category.hasPermission(player) } returns true
                    for (permission in listOf("pw.open", "pw.warp")) {
                        access.setPermission(permission, false)
                        gateway.teleportWarp(player, card) shouldBe false
                        access.setPermission(permission, true)
                    }
                    every { shop.getUUID() } returns otherId
                    gateway.teleportWarp(player, card) shouldBe false
                    every { shop.getUUID() } returns ownerId
                    every { quote.price } returns 13.0
                    gateway.teleportWarp(player, card) shouldBe false
                    every { category.isAll } returns true
                    shouldThrow<IllegalStateException> { gateway.loadShopWarps(player) }
                    every { api.getWarpCategory("shops") } returns null
                    shouldThrow<IllegalStateException> { gateway.loadShopWarps(player) }
                    verify(exactly = 1) { location.teleportWarp(player, PlayerWarpTeleportEvent.Cause.TELEPORT_COMMAND) }
                    verify(exactly = 0) { api.getPlayerWarps(any(), any()) }
                    verify(exactly = 0) { api.getWarpPlayer(any()) }
                    verify(exactly = 0) { shop.getWarpPlayer() }
                    verify(exactly = 0) { uncached.getTeleportPrice(any(), any()) }
                }
            } finally {
                unmockkStatic(PlayerWarpsAPI::class)
            }
        }
    }
})
