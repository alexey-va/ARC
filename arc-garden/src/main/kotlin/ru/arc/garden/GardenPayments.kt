package ru.arc.garden

import dev.lone.itemsadder.api.CustomStack
import net.milkbowl.vault.economy.Economy
import org.bukkit.Bukkit
import org.bukkit.GameMode
import org.bukkit.NamespacedKey
import org.bukkit.entity.Player
import org.bukkit.inventory.ItemStack
import org.bukkit.persistence.PersistentDataType
import java.util.UUID
import java.util.concurrent.CancellationException

internal const val GARDENER_PRICE = 2500
private val HIRED = NamespacedKey("arcgarden", "gardener_hired")
private val PENDING = NamespacedKey("arcgarden", "payment_pending")
private const val UNAVAILABLE = "Оплата пока недоступна."
private const val REVIEW = "Платёж требует проверки. Обратитесь к администратору."

internal fun canBuyGardenService(player: Player) =
    player.isOnline && player.gameMode == GameMode.SURVIVAL && gardenWorld(player.world)

internal sealed interface GardenFixture {
    val title: String
    val price: Int
    val furnitureId: String
}

/** Called from a single-use dialog confirmation. A Vault callback can re-enter on the same tick. */
internal object GardenPayments {
    private val active = mutableSetOf<UUID>()
    private val completed = mutableSetOf<Pair<UUID, GardenFixture?>>()
    private var tick = 0

    fun hired(player: Player): Boolean {
        val data = player.persistentDataContainer
        return data.has(HIRED, PersistentDataType.BYTE) && data.get(HIRED, PersistentDataType.BYTE) == 1.toByte()
    }

    fun hire(player: Player): String? = purchase(player, null)
    fun buy(player: Player, station: GardenFixture): String? = purchase(player, station)

    private fun purchase(player: Player, station: GardenFixture?): String? {
        if (!Bukkit.isPrimaryThread()) return UNAVAILABLE
        if (!canBuyGardenService(player)) return "Покупки доступны в режиме выживания в мирах огорода."
        if (station is BrewStation && Bukkit.getPluginManager().getPlugin("BreweryX") != null) return UNAVAILABLE
        val id = player.uniqueId
        val now = Bukkit.getCurrentTick()
        if (now != tick) {
            tick = now
            completed.clear()
        }
        val request = id to station
        if (request in completed || !active.add(id)) return "Эта покупка уже подтверждена."
        try {
            if (player.persistentDataContainer.has(PENDING)) return REVIEW
            if (station == null && player.persistentDataContainer.has(HIRED)) {
                return if (hired(player)) "Садовник уже нанят." else REVIEW
            }
            if (!Bukkit.getPluginManager().isPluginEnabled("Vault")) return UNAVAILABLE
            Class.forName("net.milkbowl.vault.economy.Economy", false, javaClass.classLoader)
            val slot = if (station == null) null else {
                val item = when (station) {
                    is BrewStation -> BrewBlocks.item(station)
                    is KitchenStation -> CustomStack.getInstance(station.furnitureId)?.itemStack
                }?.takeUnless { it.type.isAir } ?: return "Эта мебель пока недоступна."
                FurnitureSlot.find(player, item) ?: return "Освободите место в инвентаре."
            }
            val result = GardenVault.purchase(player, station, slot)
            if (result == null) completed += request
            return result
        } catch (failure: Exception) {
            if (failure is CancellationException || failure is InterruptedException) throw failure
            return failed(player, failure)
        } catch (failure: LinkageError) {
            return failed(player, failure)
        } finally {
            active.remove(id)
        }
    }

    private fun failed(player: Player, failure: Throwable): String {
        val intent = player.persistentDataContainer.get(PENDING, PersistentDataType.STRING) ?: return UNAVAILABLE
        Bukkit.getLogger().warning("ArcGarden unresolved payment $intent cause=${failure.javaClass.simpleName}")
        return REVIEW
    }
}

/** Snapshot exactly one storage slot. Never drop paid furniture or overwrite a changed slot. */
internal class FurnitureSlot(val index: Int, val before: ItemStack?, val after: ItemStack) {
    fun current(player: Player) = player.inventory.getItem(index)?.takeUnless { it.type.isAir }

    companion object {
        fun find(player: Player, item: ItemStack): FurnitureSlot? {
            val inventory = player.inventory
            val contents = inventory.storageContents
            val maximum = minOf(inventory.maxStackSize, item.maxStackSize)
            var index = contents.indexOfFirst { it != null && it.amount < maximum && it.isSimilar(item) }
            if (index < 0) index = contents.indexOfFirst { it == null || it.type.isAir }
            if (index < 0) return null
            val before = contents[index]?.takeUnless { it.type.isAir }?.clone()
            val after = item.clone().apply { amount = (before?.amount ?: 0) + 1 }
            return FurnitureSlot(index, before, after)
        }
    }
}

/** Keep optional Vault types out of the always-loaded class. All amounts are whole coins. */
private object GardenVault {
    fun purchase(player: Player, station: GardenFixture?, slot: FurnitureSlot?): String? {
        val service = Bukkit.getServicesManager().getRegistration(Economy::class.java) ?: return UNAVAILABLE
        val economy = service.provider
        if (!service.plugin.isEnabled || !economy.isEnabled) return UNAVAILABLE
        val price = station?.price ?: GARDENER_PRICE
        val amount = price.toDouble()
        val balance = economy.getBalance(player)
        if (price <= 0 || !balance.isFinite()) return UNAVAILABLE
        if (balance < amount || !economy.has(player, amount)) return "Недостаточно монет."
        val data = player.persistentDataContainer
        fun unchanged() = if (slot == null) !data.has(HIRED) else slot.current(player) == slot.before
        fun delivered() = if (slot == null) GardenPayments.hired(player) else slot.current(player) == slot.after
        if (!canBuyGardenService(player) || !unchanged()) return "Условия покупки изменились."

        // Keep ambiguous operations for reconciliation. Never repeat an attempted debit or refund.
        val intent = "op=${UUID.randomUUID()} product=${station?.furnitureId ?: "gardener"} price=$price balance=$balance slot=${slot?.index}"
        fun mark(phase: String) = data.set(PENDING, PersistentDataType.STRING, "$intent phase=$phase")
        mark("withdraw")
        val debit = economy.withdrawPlayer(player, amount)
        if (!debit.transactionSuccess()) {
            data.remove(PENDING)
            return "Платёж отклонён."
        }
        check(debit.amount == amount && debit.balance.isFinite())
        if (canBuyGardenService(player) && unchanged()) {
            mark("delivery")
            try {
                if (slot == null) data.set(HIRED, PersistentDataType.BYTE, 1)
                else player.inventory.setItem(slot.index, slot.after.clone())
            } catch (failure: RuntimeException) {
                if (failure is CancellationException || !delivered() && !unchanged()) throw failure
            }
            if (delivered()) {
                data.remove(PENDING)
                return null
            }
            check(unchanged())
        }

        mark("refund")
        check(service.plugin.isEnabled && economy.isEnabled)
        val refund = economy.depositPlayer(player, amount)
        check(refund.transactionSuccess() && refund.amount == amount && refund.balance.isFinite())
        data.remove(PENDING)
        return "Покупка не состоялась. Монеты возвращены."
    }
}
