package ru.arc.commands

import io.mockk.every
import io.mockk.mockkObject
import io.mockk.verify
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer
import org.bukkit.Material
import org.bukkit.command.CommandExecutor
import org.bukkit.entity.Player
import org.bukkit.event.EventHandler
import org.bukkit.event.EventPriority
import org.bukkit.event.Listener
import org.bukkit.event.player.PlayerCommandPreprocessEvent
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertDoesNotThrow
import org.junit.jupiter.api.Assertions.assertSame
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import ru.arc.commands.arc.ArcCommand
import ru.arc.commands.arc.CommandConfig
import ru.arc.commands.arc.LegacySubCommandExecutor
import ru.arc.helpcenter.HelpCenterModule
import ru.arc.helpcenter.HelpCenterPage
import ru.arc.hooks.HookRegistry
import ru.arc.hooks.economyshop.ShopPurchaseOutcome
import ru.arc.hooks.economyshop.ShopPurchaseService
import ru.arc.hooks.economyshop.ShopPurchaseStatus
import ru.arc.hooks.economyshop.ShopMaterialQuote

class BuyCommandTest : CommandDispatchTestBase() {
    private val purchases = mutableListOf<Pair<String, Int>>()
    private val purchasePlayers = mutableListOf<Player>()

    @AfterEach
    fun clearShopService() {
        HookRegistry.shopPurchaseService = null
        purchases.clear()
        purchasePlayers.clear()
    }

    @Test
    fun `empty purchase commands open trade without buying or dispatching a vendor command`() {
        HookRegistry.shopPurchaseService = fakeService()
        val player = server.addPlayer()
        mockkObject(HelpCenterModule) {
            every { HelpCenterModule.open(player, HelpCenterPage.TRADE) } returns true
            for (route in listOf("buy", "arc buy")) assertTrue(server.dispatchCommand(player, route))
            verify(exactly = 2) { HelpCenterModule.open(player, HelpCenterPage.TRADE) }
        }
        assertTrue(purchases.isEmpty())
    }

    @Test
    fun `configured purchase permission never blocks browsing and still blocks every item purchase`() {
        HookRegistry.shopPurchaseService = fakeService()
        val player = server.addPlayer()
        val permission = "economyshopgui.shop"
        player.addAttachment(plugin, permission, false)
        mockkObject(HelpCenterModule, CommandConfig) {
            every { CommandConfig.getCommandPermission("buy", null) } returns permission
            every { HelpCenterModule.open(player, HelpCenterPage.TRADE) } returns true
            for (route in listOf("buy", "arc buy")) {
                assertTrue(server.dispatchCommand(player, route))
                assertTrue(server.dispatchCommand(player, "$route Blocks.12 64"))
            }
            verify(exactly = 2) { HelpCenterModule.open(player, HelpCenterPage.TRADE) }
            assertTrue(purchases.isEmpty())
            player.addAttachment(plugin, permission, true)
            assertTrue(server.dispatchCommand(player, "buy Blocks.12 64"))
            assertEquals(listOf("Blocks.12" to 64), purchases)
        }
    }

    @Test
    fun `top-level and arc entry points share exact purchase logic`() {
        HookRegistry.shopPurchaseService = fakeService()
        val player = server.addPlayer()
        assertRegisteredCommand("buy", LegacySubCommandExecutor::class.java)
        assertRegisteredCommand("arc", ArcCommand::class.java)
        val preprocess = observeCommandPreprocess()

        assertTrue(server.dispatchCommand(player, "buy Blocks.12 64"))
        assertTrue(server.dispatchCommand(player, "arc buy Redstone pages.page1.items.1 128"))

        assertEquals(2, preprocess.events.size, "Both commands should pass through Bukkit's preprocess event")
        assertTrue(preprocess.events.all { it.player === player }, "Both preprocess events must belong to the invoking player")
        assertTrue(preprocess.events.none { it.isCancelled }, "A preprocess listener cancelled a command")

        assertEquals(
            listOf("Blocks.12" to 64, "Redstone.pages.page1.items.1" to 128),
            purchases,
        )
        assertEquals(2, purchasePlayers.size)
        purchasePlayers.forEach { assertSame(player, it, "The registered executors must forward the invoking player") }
    }

    @Test
    fun `invalid amount never reaches the shop service`() {
        HookRegistry.shopPurchaseService = fakeService()
        val player = server.addPlayer()
        assertRegisteredCommand("buy", LegacySubCommandExecutor::class.java)

        assertTrue(server.dispatchCommand(player, "buy Blocks.12 0"))

        assertTrue(purchases.isEmpty())
    }

    @Test
    fun `localized item name and legacy economy price render in success response`() {
        HookRegistry.shopPurchaseService =
            object : ShopPurchaseService {
                override fun itemQueries(player: Player) = listOf("Blocks.CALCITE")

                override fun quotePlainMaterial(player: Player, material: Material, amount: Int): ShopMaterialQuote? = null

                override fun vaultBalance(player: Player): Double? = null

                override fun formatVaultPrice(amount: Double): String? = null

                override fun purchase(player: Player, itemPath: String, amount: Int) =
                    ShopPurchaseOutcome(
                        ShopPurchaseStatus.SUCCESS,
                        "Blocks.page1.items.1",
                        amount,
                        formattedPrice = "4,00§f💰",
                        itemName = "Голубой краситель",
                    )
            }
        val player = server.addPlayer()
        assertRegisteredCommand("buy", LegacySubCommandExecutor::class.java)

        assertDoesNotThrow { server.dispatchCommand(player, "buy Blocks CALCITE 1") }

        val message = requireNotNull(player.nextComponentMessage())
        assertEquals(
            "Куплено 1 шт. товара Голубой краситель за 4,00💰.",
            PlainTextComponentSerializer.plainText().serialize(message),
        )
    }

    private fun fakeService() =
        object : ShopPurchaseService {
            override fun itemQueries(player: Player) = listOf("Blocks.TNT", "Redstone.RAIL")

            override fun quotePlainMaterial(player: Player, material: Material, amount: Int): ShopMaterialQuote? = null

            override fun vaultBalance(player: Player): Double? = null

            override fun formatVaultPrice(amount: Double): String? = null

            override fun purchase(player: Player, itemPath: String, amount: Int): ShopPurchaseOutcome {
                purchases += itemPath to amount
                purchasePlayers += player
                return ShopPurchaseOutcome(ShopPurchaseStatus.SUCCESS, itemPath, amount, "$amount монет")
            }
        }

    private fun assertRegisteredCommand(
        name: String,
        expectedExecutor: Class<out CommandExecutor>,
    ) {
        val declared = requireNotNull(plugin.getCommand(name)) { "plugin.yml must declare /$name" }
        assertSame(declared, server.commandMap.getCommand(name), "/$name must resolve to ARC's declared PluginCommand")
        assertTrue(
            expectedExecutor.isInstance(declared.executor),
            "/$name must use ${expectedExecutor.simpleName}, got ${declared.executor?.javaClass?.name}",
        )
    }

    private fun observeCommandPreprocess() = CommandPreprocessProbe().also {
        server.pluginManager.registerEvents(it, plugin)
    }

    private class CommandPreprocessProbe : Listener {
        val events = mutableListOf<PlayerCommandPreprocessEvent>()

        @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = false)
        fun observe(event: PlayerCommandPreprocessEvent) {
            events += event
        }
    }
}
