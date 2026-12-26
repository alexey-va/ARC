package ru.arc.itemcatalog

import net.luckperms.api.LuckPermsProvider
import net.luckperms.api.model.data.DataMutateResult
import net.luckperms.api.node.types.PermissionNode
import org.bukkit.Bukkit
import org.bukkit.entity.Player
import ru.arc.cosmetics.WardrobeParticlesGateway
import java.util.UUID
import java.util.concurrent.CompletableFuture
import java.util.concurrent.atomic.AtomicReference

/** Grants the fixed wardrobe effect entitlements. */
internal class ParticlePresetRewards(
    private val runtime: Runtime = BukkitRuntime(),
) {
    internal interface Runtime {
        fun luckPermsReady(): Boolean
        fun hasPreset(id: String): Boolean
        fun hasPermission(player: Player, permission: String): Boolean
        fun addPermission(playerId: UUID, permission: String): CompletableFuture<DataMutateResult>
    }

    fun ready(id: String): Boolean =
        id in ParticlePresetEntitlements.IDS &&
            runCatching { runtime.luckPermsReady() && runtime.hasPreset(id) }.getOrDefault(false)

    /** Returns a player-facing rejection, or null when the certificate is usable. */
    fun canRedeem(player: Player, id: String): String? {
        if (!ready(id)) return UNAVAILABLE
        // Rank access can expire. Only the certificate's own permission blocks redemption.
        return if (runtime.hasPermission(player, ParticlePresetEntitlements.permission(id))) DUPLICATE else null
    }

    /** LP's modifyUser future completes after its durable save; no Bukkit access occurs in completion callbacks. */
    fun redeem(player: Player, id: String): CompletableFuture<PhysicalRewardOutcome> {
        val rejection = canRedeem(player, id)
        if (rejection != null) return CompletableFuture.completedFuture(PhysicalRewardOutcome.Rejected(rejection))

        val playerId = player.uniqueId
        val permission = ParticlePresetEntitlements.permission(id)
        return try {
            runtime.addPermission(playerId, permission).handle { result, failure ->
                when {
                    failure != null -> PhysicalRewardOutcome.Uncertain(UNCERTAIN)
                    result == DataMutateResult.SUCCESS -> PhysicalRewardOutcome.Applied
                    result == DataMutateResult.FAIL_ALREADY_HAS -> PhysicalRewardOutcome.Rejected(DUPLICATE)
                    else -> PhysicalRewardOutcome.Uncertain(UNCERTAIN)
                }
            }
        } catch (_: Throwable) {
            // modifyUser may have begun a save before throwing; keep the voucher claim recoverable.
            CompletableFuture.completedFuture(PhysicalRewardOutcome.Uncertain(UNCERTAIN))
        }
    }

    private class BukkitRuntime : Runtime {
        override fun luckPermsReady(): Boolean = Bukkit.getPluginManager().isPluginEnabled("LuckPerms")

        override fun hasPreset(id: String): Boolean = WardrobeParticlesGateway.ready(id)

        override fun hasPermission(player: Player, permission: String): Boolean = player.hasPermission(permission)

        override fun addPermission(playerId: UUID, permission: String): CompletableFuture<DataMutateResult> {
            val result = AtomicReference<DataMutateResult?>()
            return LuckPermsProvider.get().userManager.modifyUser(playerId) { user ->
                result.set(user.data().add(PermissionNode.builder(permission).build()))
            }.thenApply { result.get() ?: DataMutateResult.FAIL }
        }
    }

    private companion object {
        val UNAVAILABLE = RewardCatalogMessages.DEFAULT.unavailable
        const val DUPLICATE = "<gold>Эта косметика уже открыта. Сертификат можно передать другому игроку."
        const val UNCERTAIN = "<#ffcb70>Выдача сохранена для проверки администрацией."
    }
}
