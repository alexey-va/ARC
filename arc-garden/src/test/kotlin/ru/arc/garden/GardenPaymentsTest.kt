package ru.arc.garden

import dev.lone.itemsadder.api.CustomStack
import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldContain
import io.mockk.every
import io.mockk.mockk
import io.mockk.mockkStatic
import net.milkbowl.vault.economy.Economy
import net.milkbowl.vault.economy.EconomyResponse
import net.milkbowl.vault.economy.EconomyResponse.ResponseType
import org.bukkit.GameMode
import org.bukkit.Material
import org.bukkit.NamespacedKey
import org.bukkit.OfflinePlayer
import org.bukkit.inventory.ItemStack
import org.bukkit.persistence.PersistentDataType
import org.bukkit.plugin.ServicePriority
import ru.arc.paper.testing.MockBukkitTestRuntime
import ru.arc.paper.testing.failOnUnsupportedMockBukkitOperation

class GardenPaymentsTest : FunSpec({
    test("hiring debits whole coins once and leaves a permanent personal flag") {
        withShop {
            GardenPayments.hired(player) shouldBe false
            GardenPayments.hire(player) shouldBe null
            player.persistentDataContainer.get(NamespacedKey("arcgarden", "gardener_hired"), PersistentDataType.BYTE) shouldBe 1.toByte()
            paper.performTicks(1)
            paper.server.pluginManager.disablePlugin(vault)
            GardenPayments.hired(player) shouldBe true
            GardenPayments.hire(player) shouldContain "уже нанят"
            withdrawals shouldBe listOf(2500.0)
            balance shouldBe 2500.0
        }
    }

    test("only online survival players in one of the two garden worlds can pay") {
        withShop {
            for (mode in listOf(GameMode.CREATIVE, GameMode.ADVENTURE, GameMode.SPECTATOR)) {
                player.gameMode = mode
                GardenPayments.hire(player) shouldContain "выживания"
                GardenPayments.buy(player, KitchenStation.TABLE) shouldContain "выживания"
            }
            player.gameMode = GameMode.SURVIVAL
            player.teleport(paper.addSimpleWorld("outside").spawnLocation)
            GardenPayments.hire(player) shouldContain "выживания"
            player.teleport(paper.addSimpleWorld("world_iris_survival").spawnLocation)
            canBuyGardenService(player) shouldBe true
            player.disconnect()
            GardenPayments.hire(player) shouldContain "выживания"
            withdrawals shouldBe emptyList()
        }
    }

    test("missing broker or provider, insufficient funds and a declined debit give no entitlement") {
        withShop {
            paper.server.servicesManager.unregister(economy)
            GardenPayments.hire(player) shouldContain "недоступна"
            register()
            balance = 2499.99
            GardenPayments.hire(player) shouldContain "Недостаточно"
            withdrawals shouldBe emptyList()
            balance = 2500.0
            decline = true
            GardenPayments.hire(player) shouldContain "отклонён"
            GardenPayments.hired(player) shouldBe false
            paper.server.pluginManager.disablePlugin(vault)
            GardenPayments.hire(player) shouldContain "недоступна"
            withdrawals shouldBe listOf(2500.0)
            balance shouldBe 2500.0
        }
    }

    test("each quote buys one exact ItemsAdder stack unit, including a new confirmation on a later tick") {
        withShop {
            for (station in KitchenStation.entries) {
                val template = furniture(station)
                afterDebit = { GardenPayments.buy(player, station) shouldContain "уже подтверждена" }
                GardenPayments.buy(player, station) shouldBe null
                GardenPayments.buy(player, station) shouldContain "уже подтверждена"
                val result = checkNotNull(player.inventory.getItem(station.ordinal))
                result.amount shouldBe 1
                result.isSimilar(template) shouldBe true
                template.amount shouldBe 3
            }
            paper.performTicks(1)
            afterDebit = {}
            GardenPayments.buy(player, KitchenStation.TABLE) shouldBe null
            player.inventory.getItem(KitchenStation.TABLE.ordinal)?.amount shouldBe 2
            withdrawals shouldBe listOf(600.0, 600.0, 350.0, 350.0)
            balance shouldBe 3100.0
        }
    }

    test("a missing model or exhausted storage never charges, a compatible partial stack still works") {
        withShop {
            val pot = KitchenStation.POT
            every { CustomStack.getInstance(pot.furnitureId) } returns null
            GardenPayments.buy(player, pot) shouldContain "недоступна"
            val template = furniture(pot)
            repeat(player.inventory.storageContents.size) { player.inventory.setItem(it, ItemStack(Material.STONE, 64)) }
            GardenPayments.buy(player, pot) shouldContain "место"
            withdrawals shouldBe emptyList()
            player.inventory.setItem(7, template)
            GardenPayments.buy(player, pot) shouldBe null
            player.inventory.getItem(7)?.amount shouldBe 4
            withdrawals shouldBe listOf(600.0)
        }
    }

    test("a changed slot after a successful debit is preserved and refunded exactly once") {
        withShop {
            furniture(KitchenStation.POT)
            afterDebit = { player.inventory.setItem(0, ItemStack(Material.DIAMOND)) }
            GardenPayments.buy(player, KitchenStation.POT) shouldContain "возвращены"
            player.inventory.getItem(0)?.type shouldBe Material.DIAMOND
            withdrawals shouldBe listOf(600.0)
            refunds shouldBe listOf(600.0)
            balance shouldBe 5000.0
        }
    }

    test("a lost debit response leaves a review marker and cannot be replayed") {
        withShop {
            afterDebit = { error("response lost") }
            GardenPayments.hire(player) shouldContain "проверки"
            paper.performTicks(1)
            GardenPayments.hire(player) shouldContain "проверки"
            GardenPayments.hired(player) shouldBe false
            withdrawals shouldBe listOf(2500.0)
            refunds shouldBe emptyList()
            balance shouldBe 2500.0
        }
    }

    test("a mode change during debit prevents delivery and an uncertain refund is never repeated") {
        withShop {
            afterDebit = { player.gameMode = GameMode.CREATIVE }
            afterRefund = { error("response lost") }
            GardenPayments.hire(player) shouldContain "проверки"
            player.gameMode = GameMode.SURVIVAL
            paper.performTicks(1)
            GardenPayments.hire(player) shouldContain "проверки"
            GardenPayments.hired(player) shouldBe false
            withdrawals shouldBe listOf(2500.0)
            refunds shouldBe listOf(2500.0)
            balance shouldBe 5000.0
        }
    }
})

private fun withShop(test: GardenShop.() -> Unit) = failOnUnsupportedMockBukkitOperation {
    MockBukkitTestRuntime.open().use { paper ->
        mockkStatic(CustomStack::class) { GardenShop(paper).test() }
    }
}

private class GardenShop(val paper: MockBukkitTestRuntime) {
    val player = paper.addPlayer("Gardener")
    val vault = paper.createSimplePlugin("Vault")
    private val provider = paper.createSimplePlugin("Economy")
    val economy = mockk<Economy>()
    val withdrawals = mutableListOf<Double>()
    val refunds = mutableListOf<Double>()
    var balance = 5000.0
    var decline = false
    var afterDebit: () -> Unit = {}
    var afterRefund: () -> Unit = {}

    init {
        player.teleport(paper.addSimpleWorld("vanilla").spawnLocation)
        every { economy.isEnabled } returns true
        every { economy.has(any<OfflinePlayer>(), any()) } answers { balance >= secondArg<Double>() }
        every { economy.getBalance(any<OfflinePlayer>()) } answers { balance }
        every { economy.withdrawPlayer(any<OfflinePlayer>(), any()) } answers {
            firstArg<OfflinePlayer>().uniqueId shouldBe player.uniqueId
            val amount = secondArg<Double>()
            withdrawals += amount
            if (decline) EconomyResponse(0.0, balance, ResponseType.FAILURE, "denied") else {
                balance -= amount
                afterDebit()
                EconomyResponse(amount, balance, ResponseType.SUCCESS, null)
            }
        }
        every { economy.depositPlayer(any<OfflinePlayer>(), any()) } answers {
            val amount = secondArg<Double>()
            refunds += amount
            balance += amount
            afterRefund()
            EconomyResponse(amount, balance, ResponseType.SUCCESS, null)
        }
        register()
    }

    fun register() = paper.server.servicesManager.register(Economy::class.java, economy, provider, ServicePriority.Normal)

    fun furniture(station: KitchenStation): ItemStack {
        val template = ItemStack(Material.BRICK, 3)
        val meta = template.itemMeta
        meta.persistentDataContainer.set(NamespacedKey("itemsadder", "id"), PersistentDataType.STRING, station.furnitureId)
        template.itemMeta = meta
        val stack = mockk<CustomStack>()
        every { stack.itemStack } returns template
        every { CustomStack.getInstance(station.furnitureId) } returns stack
        return template
    }
}
