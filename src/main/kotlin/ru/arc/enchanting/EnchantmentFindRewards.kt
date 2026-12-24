package ru.arc.enchanting

import org.bukkit.Bukkit
import org.bukkit.inventory.ItemStack
import ru.arc.hooks.ManagedCrates
import ru.arc.ops.ItemPresets
import java.util.concurrent.CompletableFuture

/** Prepares one physical reward without giving it to a player; only the find's later claim issues it. */
internal object EnchantmentFindRewards {
    fun resolveLootbox(): ItemStack? =
        ItemPresets.resolveStacks("ae_lootbox", 1).getOrThrow().singleOrNull()
            ?.takeIf { isEnchantmentLootbox(it) }?.clone()

    fun resolve(kind: EnchantmentFindReward): CompletableFuture<ItemStack?> {
        check(Bukkit.isPrimaryThread())
        return try {
            when (kind) {
                EnchantmentFindReward.LOOTBOX -> CompletableFuture.completedFuture(resolveLootbox())
                EnchantmentFindReward.KEY -> NativeKeys.resolve()
            }
        } catch (failure: Exception) {
            CompletableFuture.failedFuture(failure)
        } catch (failure: LinkageError) {
            CompletableFuture.failedFuture(failure)
        }
    }

    /** Kept separate so an absent optional crate API cannot disable AE lootboxes. */
    private object NativeKeys {
        fun resolve(): CompletableFuture<ItemStack?> {
            val service = ManagedCrates.service() ?: return CompletableFuture.completedFuture(null)
            return service.keyTemplateAsync("case_daily").thenApply { stack ->
                stack?.takeIf { !it.type.isAir && it.amount == 1 }?.clone()
            }
        }
    }
}
