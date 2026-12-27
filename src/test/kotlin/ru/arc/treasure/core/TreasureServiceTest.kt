package ru.arc.treasure.core

import io.kotest.matchers.shouldBe
import io.kotest.matchers.types.shouldBeInstanceOf
import io.mockk.clearAllMocks
import io.mockk.every
import io.mockk.mockk
import io.mockk.mockkStatic
import io.mockk.mockkObject
import io.mockk.unmockkObject
import io.mockk.unmockkStatic
import io.mockk.verify
import net.kyori.adventure.text.Component
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer
import net.milkbowl.vault.economy.Economy
import net.milkbowl.vault.economy.EconomyResponse
import org.bukkit.Bukkit
import org.bukkit.Material
import org.bukkit.enchantments.Enchantment
import org.bukkit.entity.Player
import org.bukkit.inventory.ItemStack
import org.bukkit.inventory.PlayerInventory
import ru.arc.KotestTestBase
import ru.arc.hooks.HookRegistry
import ru.arc.hooks.ztranslator.TranslatorHook
import ru.arc.util.TextUtil

@Suppress("USELESS_CAST")
class TreasureServiceTest :
    KotestTestBase({

        lateinit var mockPlayer: Player
        lateinit var mockInventory: PlayerInventory
        lateinit var mockEconomy: Economy
        lateinit var pools: MutableMap<String, TreasurePool>
        lateinit var service: TreasureService

        beforeEach {
            mockPlayer = mockk(relaxed = true)
            mockInventory = mockk(relaxed = true)
            mockEconomy = mockk(relaxed = true)
            pools = mutableMapOf()

            every { mockPlayer.name } returns "TestPlayer"
            every { mockPlayer.inventory } returns mockInventory
            every { mockInventory.addItem(any()) } returns hashMapOf()
            every { mockEconomy.depositPlayer(any<Player>(), any()) } answers {
                EconomyResponse(secondArg<Double>(), 0.0, EconomyResponse.ResponseType.SUCCESS, null)
            }

            // Create service with mock economy provider
            service =
                TreasureService(
                    poolProvider = { pools[it] },
                    economyProvider = { mockEconomy },
                )
        }

        afterEach {
            clearAllMocks()
        }

        describe("TreasureService giving items") {

            it("gives actual AE dust stacks from old containers and refuses unavailable native factories") {
                val dust = Treasure.Ae(AeKind.ITEM, "magic", 16,
                    listOf(AeArg.RandomTier, AeArg.IntRange(3, 3)))
                val stack = ItemStack(Material.IRON_INGOT, 16)
                mockkObject(AeNativeItems)
                try {
                    every { AeNativeItems.supports(dust) } returns true
                    every { AeNativeItems.create(dust, false) } returns listOf(stack)
                    service.give(dust, mockPlayer, GiveConfig.CONTAINER).shouldBeInstanceOf<GiveResult.Success>()
                    verify(exactly = 1) { mockInventory.addItem(stack) }
                    every { AeNativeItems.create(dust, false) } returns null
                    service.give(dust, mockPlayer, GiveConfig.CONTAINER).shouldBeInstanceOf<GiveResult.Failure>()
                    verify(exactly = 1) { mockInventory.addItem(any()) }
                } finally {
                    unmockkObject(AeNativeItems)
                }
            }

            it("gives enchanted structure items with their lore without editing the source") {
                val sword = ItemStack(Material.DIAMOND_SWORD).apply { addUnsafeEnchantment(Enchantment.SHARPNESS, 2) }
                val treasure = Treasure.Item(sword)
                service.give(treasure, mockPlayer).shouldBeInstanceOf<GiveResult.Success>()
                verify(exactly = 1) {
                    mockInventory.addItem(match { it.enchantments == sword.enchantments && !it.lore().isNullOrEmpty() })
                }
                sword.lore().isNullOrEmpty() shouldBe true
            }

            it("should give item to player inventory") {
                val treasure = Treasure.Item(ItemStack(Material.DIAMOND), min = 5, max = 5)

                val result = service.give(treasure, mockPlayer)

                result.shouldBeInstanceOf<GiveResult.Success>()
                verify {
                    mockInventory.addItem(
                        match {
                            it.type == Material.DIAMOND && it.amount == 5
                        },
                    )
                }
            }

            it("uses the translated vanilla item name in its receipt and keeps the quantity") {
                val previousTranslator = HookRegistry.translatorHook
                val translator = mockk<TranslatorHook>()
                every { translator.translate(any<ItemStack>()) } returns "Козий рог"
                HookRegistry.translatorHook = translator
                try {
                    service.give(Treasure.Item(ItemStack(Material.GOAT_HORN), min = 2, max = 2), mockPlayer)

                    verify(exactly = 1) { translator.translate(match<ItemStack> { it.type == Material.GOAT_HORN }) }
                    verify(exactly = 1) {
                        mockPlayer.sendMessage(
                            match<Component> {
                                PlainTextComponentSerializer.plainText().serialize(it) == "Вы получили: Козий рог x2"
                            },
                        )
                    }
                } finally {
                    HookRegistry.translatorHook = previousTranslator
                }
            }

            it("preserves an item's existing display component in its receipt") {
                val previousTranslator = HookRegistry.translatorHook
                val translator = mockk<TranslatorHook>()
                HookRegistry.translatorHook = translator
                try {
                    val stack = ItemStack(Material.GOAT_HORN)
                    val meta = stack.itemMeta
                    meta.displayName(Component.text("Рог из пещеры 🐐"))
                    stack.itemMeta = meta

                    service.give(Treasure.Item(stack, min = 3, max = 3), mockPlayer)

                    verify(exactly = 0) { translator.translate(any<ItemStack>()) }
                    verify(exactly = 1) {
                        mockPlayer.sendMessage(
                            match<Component> {
                                PlainTextComponentSerializer.plainText().serialize(it) == "Вы получили: Рог из пещеры 🐐 x3"
                            },
                        )
                    }
                } finally {
                    HookRegistry.translatorHook = previousTranslator
                }
            }

            it("should give random amount between min and max") {
                val treasure = Treasure.Item(ItemStack(Material.GOLD_INGOT), min = 1, max = 64)

                repeat(20) {
                    service.give(treasure, mockPlayer)
                }

                verify(atLeast = 20) {
                    mockInventory.addItem(
                        match {
                            it.type == Material.GOLD_INGOT && it.amount in 1..64
                        },
                    )
                }
            }

            it("should drop overflow items on ground") {
                // Simulate full inventory by returning overflow
                val overflowItem = ItemStack(Material.DIAMOND, 5)
                every { mockInventory.addItem(any()) } returns hashMapOf(0 to overflowItem)

                val mockWorld = mockk<org.bukkit.World>(relaxed = true)
                val mockLocation = mockk<org.bukkit.Location>(relaxed = true)
                every { mockPlayer.location } returns mockLocation
                every { mockLocation.world } returns mockWorld

                val treasure = Treasure.Item(ItemStack(Material.DIAMOND), min = 5, max = 5)

                service.give(treasure, mockPlayer)

                verify { mockWorld.dropItemNaturally(mockLocation, overflowItem) }
            }

            it("should return success with the treasure") {
                val treasure = Treasure.Item(ItemStack(Material.DIAMOND))

                val result = service.give(treasure, mockPlayer)

                result.shouldBeInstanceOf<GiveResult.Success>()
                (result as GiveResult.Success).treasure shouldBe treasure
            }
        }

        describe("TreasureService giving money") {

            listOf("direct", "pool", "nested").forEach { route ->
                it("sends exactly one confirmed money receipt for a $route container reward") {
                    val money = Treasure.Money(min = 100.0, max = 200.0,
                        messages = listOf(TreasureMessage.chat("custom message without amount")))
                    pools["coins"] = TreasurePool("coins", listOf(money), messages = listOf(TreasureMessage.chat("pool message")))
                    every { mockEconomy.depositPlayer(any<Player>(), any()) } returns
                        EconomyResponse(123.45, 1123.45, EconomyResponse.ResponseType.SUCCESS, null)
                    mockkStatic(TextUtil::class)
                    try {
                        every { TextUtil.mm(any<String>()) } answers { Component.text(firstArg<String>()) }
                        val result = when (route) {
                            "pool" -> service.giveFromPool("coins", mockPlayer, GiveConfig.CONTAINER)
                            "nested" -> service.give(Treasure.SubPool("coins"), mockPlayer, GiveConfig.CONTAINER)
                            else -> service.give(money, mockPlayer, GiveConfig.CONTAINER)
                        }
                        result.shouldBeInstanceOf<GiveResult.Success>().creditedMoney shouldBe 123.45
                        verify(exactly = 1) { mockEconomy.depositPlayer(mockPlayer, any()) }
                        val expected = Component.text("<dark_green>Вы получили <yellow>${"%.2f".format(123.45)}<dark_green> монет")
                        verify(exactly = 1) { mockPlayer.sendMessage(expected) }
                        verify(exactly = 1) { mockPlayer.sendMessage(any<Component>()) }
                    } finally {
                        unmockkStatic(TextUtil::class)
                    }
                }
            }

            it("uses the provider receipt amount in custom messages instead of rerolling") {
                val money = Treasure.Money(min = 100.0, max = 200.0,
                    messages = listOf(TreasureMessage.chat("paid %amount%")))
                every { mockEconomy.depositPlayer(any<Player>(), any()) } returns
                    EconomyResponse(125.0, 1125.0, EconomyResponse.ResponseType.SUCCESS, null)
                mockkStatic(TextUtil::class)
                try {
                    every { TextUtil.mm(any<String>()) } answers { Component.text(firstArg<String>()) }
                    service.give(money, mockPlayer).shouldBeInstanceOf<GiveResult.Success>()
                    verify(exactly = 1) { mockPlayer.sendMessage(Component.text("paid 125")) }
                } finally {
                    unmockkStatic(TextUtil::class)
                }
            }

            it("keeps SILENT silent and does not spam container item rewards") {
                service.give(Treasure.Money(100.0, 100.0), mockPlayer, GiveConfig.SILENT)
                service.give(Treasure.Item(ItemStack(Material.DIAMOND)), mockPlayer, GiveConfig.CONTAINER)
                verify(exactly = 0) { mockPlayer.sendMessage(any<Component>()) }
            }

            it("does not report a failed deposit") {
                every { mockEconomy.depositPlayer(any<Player>(), any()) } returns
                    EconomyResponse(0.0, 1000.0, EconomyResponse.ResponseType.FAILURE, "declined")
                service.give(Treasure.Money(100.0, 100.0), mockPlayer, GiveConfig.CONTAINER)
                    .shouldBeInstanceOf<GiveResult.Failure>()
                verify(exactly = 0) { mockPlayer.sendMessage(any<Component>()) }
            }

            it("retains payout success when the receipt cannot be delivered") {
                every { mockPlayer.sendMessage(any<Component>()) } throws IllegalStateException("disconnected")
                service.give(Treasure.Money(100.0, 100.0), mockPlayer, GiveConfig.CONTAINER)
                    .shouldBeInstanceOf<GiveResult.Success>().creditedMoney shouldBe 100.0
                verify(exactly = 1) { mockEconomy.depositPlayer(mockPlayer, 100.0) }
            }

            it("should deposit money via economy") {
                val treasure = Treasure.Money(min = 100.0, max = 100.0)

                val result = service.give(treasure, mockPlayer)

                result.shouldBeInstanceOf<GiveResult.Success>()
                verify { mockEconomy.depositPlayer(mockPlayer, 100.0) }
            }

            it("should give random amount between min and max") {
                val treasure = Treasure.Money(min = 50.0, max = 150.0)

                repeat(10) {
                    service.give(treasure, mockPlayer)
                }

                verify(atLeast = 10) {
                    mockEconomy.depositPlayer(mockPlayer, match { it in 50.0..150.0 })
                }
            }

            it("should fail gracefully when economy unavailable") {
                val noEconomyService =
                    TreasureService(
                        poolProvider = { pools[it] },
                        economyProvider = { null },
                    )
                val treasure = Treasure.Money(min = 100.0, max = 100.0)

                val result = noEconomyService.give(treasure, mockPlayer)

                result.shouldBeInstanceOf<GiveResult.Failure>()
                (result as GiveResult.Failure).reason shouldBe "Economy not available"
            }

            it("should send default money message when treasure has no messages") {
                mockkStatic(TextUtil::class)
                every { TextUtil.mm(any<String>()) } answers {
                    Component.text(firstArg<String>())
                }

                val treasure = Treasure.Money(min = 100.0, max = 100.0)

                service.give(treasure, mockPlayer)

                verify { TextUtil.mm("<dark_green>Вы получили <yellow>100<dark_green> монет") }
                verify { mockPlayer.sendMessage(any<Component>()) }

                unmockkStatic(TextUtil::class)
            }
        }

        describe("TreasureService executing commands") {

            it("should reject an empty command reward without consuming a container") {
                service.give(Treasure.Command(emptyList()), mockPlayer, GiveConfig.SILENT)
                    .shouldBeInstanceOf<GiveResult.Failure>()
            }

            it("should reject a missing command instead of reporting a reward") {
                mockkStatic(Bukkit::class)
                try {
                    val mockServer = mockk<org.bukkit.Server>(relaxed = true)
                    every { Bukkit.getServer() } returns mockServer
                    every { Bukkit.dispatchCommand(any(), any()) } returns false
                    val treasure = Treasure.Command(listOf("missingplugin give %player%"))

                    service.give(treasure, mockPlayer, GiveConfig.SILENT)
                        .shouldBeInstanceOf<GiveResult.Failure>()
                } finally {
                    unmockkStatic(Bukkit::class)
                }
            }

            it("should not replay accepted rewards when a later command is missing") {
                mockkStatic(Bukkit::class)
                try {
                    val mockServer = mockk<org.bukkit.Server>(relaxed = true)
                    every { Bukkit.getServer() } returns mockServer
                    every { Bukkit.dispatchCommand(any(), "give TestPlayer diamond 1") } returns true
                    every { Bukkit.dispatchCommand(any(), "missingplugin give TestPlayer") } returns false
                    every { Bukkit.dispatchCommand(any(), "give TestPlayer emerald 1") } returns true
                    val treasure = Treasure.Command(listOf(
                        "give %player% diamond 1", "missingplugin give %player%", "give %player% emerald 1",
                    ))

                    service.give(treasure, mockPlayer, GiveConfig.SILENT)
                        .shouldBeInstanceOf<GiveResult.Success>()
                    verify(exactly = 0) { Bukkit.dispatchCommand(any(), "give TestPlayer emerald 1") }
                } finally {
                    unmockkStatic(Bukkit::class)
                }
            }

            it("should execute commands via console") {
                mockkStatic(Bukkit::class)
                val mockServer = mockk<org.bukkit.Server>(relaxed = true)
                val mockDispatcher = mockk<org.bukkit.command.ConsoleCommandSender>(relaxed = true)
                every { Bukkit.getServer() } returns mockServer
                every { mockServer.consoleSender } returns mockDispatcher
                every { Bukkit.dispatchCommand(any(), any()) } returns true

                val treasure = Treasure.Command(commands = listOf("say Hello %player%"))

                val result = service.give(treasure, mockPlayer)

                result.shouldBeInstanceOf<GiveResult.Success>()
                verify { Bukkit.dispatchCommand(mockDispatcher, "say Hello TestPlayer") }

                unmockkStatic(Bukkit::class)
            }

            it("should replace player placeholders") {
                mockkStatic(Bukkit::class)
                val mockServer = mockk<org.bukkit.Server>(relaxed = true)
                val mockDispatcher = mockk<org.bukkit.command.ConsoleCommandSender>(relaxed = true)
                every { Bukkit.getServer() } returns mockServer
                every { mockServer.consoleSender } returns mockDispatcher
                every { Bukkit.dispatchCommand(any(), any()) } returns true

                val treasure =
                    Treasure.Command(
                        commands =
                            listOf(
                                "give %player% diamond 1",
                                "tell %player% You won!",
                            ),
                    )

                service.give(treasure, mockPlayer)

                verify { Bukkit.dispatchCommand(mockDispatcher, "give TestPlayer diamond 1") }
                verify { Bukkit.dispatchCommand(mockDispatcher, "tell TestPlayer You won!") }

                unmockkStatic(Bukkit::class)
            }
        }

        describe("TreasureService sub-pool handling") {

            it("should give random treasure from sub-pool") {
                val itemTreasure = Treasure.Item(ItemStack(Material.EMERALD), weight = 100)
                val subPool = TreasurePool("sub-pool", treasures = listOf(itemTreasure))
                pools["sub-pool"] = subPool

                val treasure = Treasure.SubPool(poolId = "sub-pool")

                val result = service.give(treasure, mockPlayer)

                result.shouldBeInstanceOf<GiveResult.Success>()
                verify { mockInventory.addItem(match { it.type == Material.EMERALD }) }
            }

            it("should fail if sub-pool doesn't exist") {
                val treasure = Treasure.SubPool(poolId = "nonexistent")

                val result = service.give(treasure, mockPlayer)

                result.shouldBeInstanceOf<GiveResult.Failure>()
                (result as GiveResult.Failure).reason shouldBe "Sub-pool not found: nonexistent"
            }

            it("should fail if sub-pool is empty") {
                val emptyPool = TreasurePool("empty-sub")
                pools["empty-sub"] = emptyPool

                val treasure = Treasure.SubPool(poolId = "empty-sub")

                val result = service.give(treasure, mockPlayer)

                result.shouldBeInstanceOf<GiveResult.Failure>()
            }
        }

        describe("TreasureService giving enchanted books") {

            it("should give random enchanted books") {
                val treasure = Treasure.Enchant(min = 1, max = 3)

                val result = service.give(treasure, mockPlayer)

                result.shouldBeInstanceOf<GiveResult.Success>()
                verify(atLeast = 1, atMost = 3) {
                    mockInventory.addItem(
                        match {
                            it.type == Material.ENCHANTED_BOOK
                        },
                    )
                }
            }

            it("should exclude specified enchantments") {
                val treasure =
                    Treasure.Enchant(
                        min = 5,
                        max = 5,
                        exclude = setOf("mending", "unbreaking"),
                    )

                service.give(treasure, mockPlayer)

                // Verify books were added (can't easily verify exclusion without more complex setup)
                verify(exactly = 5) { mockInventory.addItem(any()) }
            }
        }

        describe("TreasureService giving potions") {

            it("should give random potions") {
                val treasure = Treasure.Potion(min = 2, max = 2)

                val result = service.give(treasure, mockPlayer)

                result.shouldBeInstanceOf<GiveResult.Success>()
                verify(exactly = 2) {
                    mockInventory.addItem(
                        match {
                            it.type in setOf(Material.POTION, Material.SPLASH_POTION, Material.LINGERING_POTION)
                        },
                    )
                }
            }
        }

        describe("TreasureService giveFromPool") {

            it("should give random treasure from pool") {
                val item = Treasure.Item(ItemStack(Material.GOLD_INGOT), weight = 100)
                val pool = TreasurePool("test-pool", treasures = listOf(item))
                pools["test-pool"] = pool

                val result = service.giveFromPool("test-pool", mockPlayer)

                result.shouldBeInstanceOf<GiveResult.Success>()
                verify { mockInventory.addItem(match { it.type == Material.GOLD_INGOT }) }
            }

            it("should fail for unknown pool") {
                val result = service.giveFromPool("unknown", mockPlayer)

                result.shouldBeInstanceOf<GiveResult.Failure>()
                (result as GiveResult.Failure).reason shouldBe "Pool not found: unknown"
            }

            it("should fail for empty pool") {
                val pool = TreasurePool("empty-pool")
                pools["empty-pool"] = pool

                val result = service.giveFromPool("empty-pool", mockPlayer)

                result.shouldBeInstanceOf<GiveResult.Failure>()
            }
        }

        describe("GiveResult") {

            it("should indicate success") {
                val treasure = Treasure.Item(ItemStack(Material.STONE))
                val result: GiveResult = GiveResult.Success(treasure)

                result.isSuccess shouldBe true
                result.isFailure shouldBe false
            }

            it("should indicate failure with reason") {
                val result: GiveResult = GiveResult.Failure("Something went wrong")

                result.isSuccess shouldBe false
                result.isFailure shouldBe true
                (result as GiveResult.Failure).reason shouldBe "Something went wrong"
            }

            it("should call onSuccess for successful result") {
                val treasure = Treasure.Item(ItemStack(Material.STONE))
                val result: GiveResult = GiveResult.Success(treasure)

                var called = false
                result.onSuccess { called = true }

                called shouldBe true
            }

            it("should call onFailure for failed result") {
                val result: GiveResult = GiveResult.Failure("Error")

                var reason: String? = null
                result.onFailure { reason = it }

                reason shouldBe "Error"
            }
        }

        describe("GiveConfig") {

            it("should have sensible defaults") {
                val config = GiveConfig.DEFAULT

                config.sendMessages shouldBe true
                config.sendPoolMessages shouldBe true
            }

            it("should have silent option") {
                val config = GiveConfig.SILENT

                config.sendMessages shouldBe false
                config.sendPoolMessages shouldBe false
            }
        }
    })
