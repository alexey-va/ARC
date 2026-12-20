package ru.arc.economy

import io.kotest.core.spec.style.StringSpec
import io.kotest.matchers.shouldBe
import io.mockk.every
import io.mockk.mockk
import io.mockk.mockkStatic
import io.mockk.unmockkStatic
import io.mockk.verify
import java.util.UUID
import net.milkbowl.vault.economy.EconomyResponse
import ru.arc.integrations.origin.OriginEconomyProvider
import ru.arc.paper.testing.MockBukkitTestRuntime
import dev.unnm3d.rediseconomy.currency.Currency
import dev.unnm3d.rediseconomy.api.RedisEconomyAPI

class RedisEconomyWalletTest : StringSpec({
    "provider balance tolerates only sub-cent floating point drift" {
        1_970_147.040334559.toProviderMinorOrNull() shouldBe 197_014_704L
        10.0.toProviderMinorOrNull() shouldBe 1_000L
        10.001.toProviderMinorOrNull() shouldBe null
        Double.NaN.toProviderMinorOrNull() shouldBe null
    }

    "routes only to the explicitly named currency without default fallback" {
        val vault = mockk<Currency>()
        val tokens = mockk<Currency>()
        val api = mockk<RedisEconomyAPI>()
        every { api.getCurrencyByName("vault") } returns vault
        every { api.getCurrencyByName("tokens") } returns tokens
        every { api.getCurrencyByName("unknown") } returns null
        val wallet = RedisEconomyWallet({ api })

        wallet.walletForCurrency("vault") shouldBe wallet
        wallet.walletForCurrency("tokens")?.available shouldBe true
        wallet.walletForCurrency("unknown")?.available shouldBe false
    }

    "a token purchase and matching refund after logout preserve the player name and currency" {
        MockBukkitTestRuntime.open().use { paper ->
            val player = paper.addPlayer("NamedRider")
            val id = player.uniqueId
            val tx = UUID.randomUUID()
            val api = mockk<RedisEconomyAPI>()
            val tokens = mockk<Currency>()
            every { api.getCurrencyByName("tokens") } returns tokens
            every { api.getUUIDFromUsernameCache(player.name) } returns id
            every { tokens.currencyName } returns "tokens"
            every { tokens.transactionTax } returns 0.0
            every { tokens.getBalance(id) } returnsMany listOf(100.0, 98.85, 98.85, 100.0)
            every { tokens.withdrawPlayer(id, any(), 1.15, "arc-mount:$tx") } returns
                EconomyResponse(1.15, 98.85, EconomyResponse.ResponseType.SUCCESS, null)
            every { tokens.depositPlayer(id, any(), 1.15, "arc-mount-refund:$tx") } returns
                EconomyResponse(1.15, 100.0, EconomyResponse.ResponseType.SUCCESS, null)
            val wallet = RedisEconomyWallet({ api })

            requireNotNull(wallet.walletForCurrency("tokens")).withdraw(id, 115L, "arc-mount:$tx", 10_000L) shouldBe
                CurrencyMoneyEvidence(true, true, 9_885L)
            player.disconnect() shouldBe true
            requireNotNull(wallet.walletForCurrency("tokens")).deposit(id, 115L, "arc-mount-refund:$tx", 9_885L) shouldBe
                CurrencyMoneyEvidence(true, true, 10_000L)

            requireNotNull(wallet.walletForCurrency("tokens")).deposit(id, 115L, "arc-mount-refund:$tx", 10_000L) shouldBe
                CurrencyMoneyEvidence(false, false, 10_000L, "player_name_unavailable")
            verify(exactly = 1) { tokens.withdrawPlayer(id, "NamedRider", 1.15, "arc-mount:$tx") }
            verify(exactly = 1) { tokens.depositPlayer(id, "NamedRider", 1.15, "arc-mount-refund:$tx") }
            verify(exactly = 0) { api.getCurrencyByName("vault") }
        }
    }

    "a missing or reassigned payer cannot authorize an offline refund or an unrelated reward" {
        MockBukkitTestRuntime.open().use { paper ->
            val player = paper.addPlayer("FormerRider")
            val id = player.uniqueId
            val api = mockk<RedisEconomyAPI>()
            val vault = mockk<Currency>()
            val tx = UUID.randomUUID()
            every { api.getCurrencyByName("vault") } returns vault
            every { vault.currencyName } returns "vault"
            every { vault.transactionTax } returns 0.0
            every { vault.getBalance(id) } returnsMany listOf(100.0, 90.0)
            every { vault.withdrawPlayer(id, any(), 10.0, "arc-mount:$tx") } returns
                EconomyResponse(10.0, 90.0, EconomyResponse.ResponseType.SUCCESS, null)
            val wallet = RedisEconomyWallet({ api })
            wallet.withdraw(id, 1_000L, "arc-mount:$tx", 10_000L) shouldBe CurrencyMoneyEvidence(true, true, 9_000L)
            player.disconnect() shouldBe true

            every { api.getUUIDFromUsernameCache("FormerRider") } returns id
            for (reason in listOf("arc-mount-refund:${UUID.randomUUID()}", "arc-reward:$tx")) {
                wallet.deposit(id, 1_000L, reason, 9_000L) shouldBe
                    CurrencyMoneyEvidence(false, false, 9_000L, "player_name_unavailable")
            }
            wallet.deposit(id, 1_001L, "arc-mount-refund:$tx", 9_000L) shouldBe
                CurrencyMoneyEvidence(false, false, 9_000L, "player_name_unavailable")
            every { api.getUUIDFromUsernameCache("FormerRider") } returns UUID.randomUUID()
            wallet.deposit(id, 1_000L, "arc-mount-refund:$tx", 9_000L) shouldBe
                CurrencyMoneyEvidence(false, false, 9_000L, "player_name_unavailable")
            verify(exactly = 0) { vault.depositPlayer(any<UUID>(), any(), any(), any()) }
        }
    }

    "a refused debit cannot supply an offline refund identity" {
        MockBukkitTestRuntime.open().use { paper ->
            val player = paper.addPlayer("UnchargedRider")
            val id = player.uniqueId
            val tx = UUID.randomUUID()
            val api = mockk<RedisEconomyAPI>()
            val vault = mockk<Currency>()
            every { api.getCurrencyByName("vault") } returns vault
            every { api.getUUIDFromUsernameCache(player.name) } returns id
            every { vault.getBalance(id) } returns 100.0
            every { vault.transactionTax } returns 0.0
            every { vault.withdrawPlayer(id, player.name, 1.15, "arc-mount:$tx") } returns
                EconomyResponse(0.0, 100.0, EconomyResponse.ResponseType.FAILURE, "denied")
            val wallet = RedisEconomyWallet({ api })
            wallet.withdraw(id, 115L, "arc-mount:$tx", 10_000L) shouldBe
                CurrencyMoneyEvidence(false, true, 10_000L, "provider_rejected")
            player.disconnect() shouldBe true
            wallet.deposit(id, 115L, "arc-mount-refund:$tx", 10_000L) shouldBe
                CurrencyMoneyEvidence(false, false, 10_000L, "player_name_unavailable")
            verify(exactly = 0) { vault.depositPlayer(any<UUID>(), any(), any(), any()) }
        }
    }

    "physical rewards use the actual online name, even when it resembles a currency" {
        MockBukkitTestRuntime.open().use { paper ->
            val player = paper.addPlayer("Vault")
            val id = player.uniqueId
            val reason = "arc-reward:${UUID.randomUUID()}"
            val api = mockk<RedisEconomyAPI>()
            val vault = mockk<Currency>()
            every { api.getCurrencyByName("vault") } returns vault
            every { vault.currencyName } returns "vault"
            every { vault.transactionTax } returns 0.0
            every { vault.getBalance(id) } returnsMany listOf(0.0, 0.35)
            every { vault.depositPlayer(id, any(), 0.35, reason) } returns
                EconomyResponse(0.35, 0.35, EconomyResponse.ResponseType.SUCCESS, null)

            RedisEconomyWallet({ api }).deposit(id, 35L, reason, 0L) shouldBe CurrencyMoneyEvidence(true, true, 35L)
            verify(exactly = 1) { vault.depositPlayer(id, "Vault", 0.35, reason) }
        }
    }

    "Origin declines payouts without touching a missing or disabled RedisEconomy API" {
        MockBukkitTestRuntime.open().use { paper ->
            val id = paper.addPlayer("DisabledHook").uniqueId
            val reason = "arc-forge-training:$id:${UUID.randomUUID()}"
            mockkStatic(RedisEconomyAPI::class)
            try {
                every { RedisEconomyAPI.getAPI() } throws NoClassDefFoundError("RedisEconomyAPI")
                OriginEconomyProvider.depositDefaultCurrency(id, 20.0, reason) shouldBe false
                val plugin = paper.createSimplePlugin("RedisEconomy")
                paper.server.pluginManager.disablePlugin(plugin)
                OriginEconomyProvider.prepareDefaultCurrencyDeposit(id, "DisabledHook", 20.0, reason) shouldBe null
                verify(exactly = 0) { RedisEconomyAPI.getAPI() }
            } finally {
                unmockkStatic(RedisEconomyAPI::class)
            }
        }
    }

    "the Origin training provider credits a player name, never the default currency label" {
        MockBukkitTestRuntime.open().use { paper ->
            paper.createSimplePlugin("RedisEconomy")
            val player = paper.addPlayer("ForgeTrainee")
            val id = player.uniqueId
            val reason = "arc-forge-training:$id:${UUID.randomUUID()}"
            val api = mockk<RedisEconomyAPI>()
            val vault = mockk<Currency>()
            every { api.defaultCurrency } returns vault
            every { vault.currencyName } returns "vault"
            every { vault.depositPlayer(id, any(), 20.0, reason) } returns
                EconomyResponse(20.0, 80.0, EconomyResponse.ResponseType.SUCCESS, null)
            mockkStatic(RedisEconomyAPI::class)
            try {
                every { RedisEconomyAPI.getAPI() } returns api
                OriginEconomyProvider.depositDefaultCurrency(id, 20.0, reason) shouldBe true
                verify(exactly = 1) { vault.depositPlayer(id, "ForgeTrainee", 20.0, reason) }
            } finally {
                unmockkStatic(RedisEconomyAPI::class)
            }
        }
    }

    "offline Origin recovery needs matching ownership and preparing a payout never credits the balance" {
        MockBukkitTestRuntime.open().use { paper ->
            paper.createSimplePlugin("RedisEconomy")
            val id = UUID.randomUUID()
            val reason = "arc-origin-delivery:${UUID.randomUUID()}"
            val api = mockk<RedisEconomyAPI>()
            val vault = mockk<Currency>()
            every { api.defaultCurrency } returns vault
            every { api.getUUIDFromUsernameCache("OfflineSmith") } returnsMany listOf(null, UUID.randomUUID(), id)
            every { vault.depositPlayer(id, "OfflineSmith", 20.0, reason) } returns
                EconomyResponse(20.0, 80.0, EconomyResponse.ResponseType.SUCCESS, null)
            mockkStatic(RedisEconomyAPI::class)
            try {
                every { RedisEconomyAPI.getAPI() } returns api
                fun prepare(name: String?) = OriginEconomyProvider.prepareDefaultCurrencyDeposit(id, name, 20.0, reason)
                prepare(null) shouldBe null
                prepare("OfflineSmith") shouldBe null
                prepare("OfflineSmith") shouldBe null
                val deposit = requireNotNull(prepare("OfflineSmith"))
                verify(exactly = 0) { vault.depositPlayer(any<UUID>(), any(), any(), any()) }
                deposit.asBoolean shouldBe true
                verify(exactly = 1) { vault.depositPlayer(id, "OfflineSmith", 20.0, reason) }
            } finally {
                unmockkStatic(RedisEconomyAPI::class)
            }
        }
    }
})
