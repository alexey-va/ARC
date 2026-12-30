package ru.arc.onboarding

import com.Zrips.CMI.CMI
import net.kyori.adventure.text.Component
import net.kyori.adventure.text.format.NamedTextColor
import net.william278.husksync.api.BukkitHuskSyncAPI
import org.bukkit.Bukkit
import org.bukkit.GameMode
import org.bukkit.NamespacedKey
import org.bukkit.entity.Player
import org.bukkit.inventory.ItemStack
import org.bukkit.persistence.PersistentDataType.BYTE
import ru.arc.core.LifecycleTaskScope
import ru.arc.core.whenCompleteSync
import ru.arc.landsui.LandsUiModule
import ru.arc.onetime.OneTimeUseClaim
import ru.arc.onetime.OneTimeUseClaimRequest
import ru.arc.onetime.OneTimeUseClaimResult
import ru.arc.onetime.OneTimeUseCommitResult
import ru.arc.onetime.OneTimeUseFingerprint
import ru.arc.onetime.OneTimeUseIdentity
import ru.arc.onetime.OneTimeUseLedger
import ru.arc.onetime.OneTimeUseReleaseResult
import ru.arc.onetime.OneTimeUseScope
import ru.arc.paper.playerstate.NativePaperPlayerDataPersistence
import ru.arc.util.Logging
import java.util.UUID
import java.util.concurrent.CompletableFuture
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Spawn alone records eligibility in its local playerdata. On Classic, HuskSync transfers inventory
 * but leaves player PDC local. The network ledger is the lifetime authority, independent of CMI's
 * repeatable kit, quest restarts and the current backend session.
 */
internal class StarterBonus(
    private val ledger: OneTimeUseLedger,
    private val tasks: LifecycleTaskScope,
    private val available: (Player) -> Boolean,
    private val prepare: (String, LifecycleTaskScope) -> CompletableFuture<StarterParcel?> = StarterBonusItems::prepare,
    private val claimBlock: (Player) -> ItemStack? = LandsUiModule::createClaimBlockItem,
    private val issueBook: (Player) -> Unit = { player ->
        Bukkit.dispatchCommand(Bukkit.getConsoleSender(), "arcbuilder:builder systembook ${player.name} random @starter")
    },
    private val synchronizedInventory: (Player) -> Boolean = { player ->
        Bukkit.getPluginManager().isPluginEnabled("HuskSync") && !BukkitHuskSyncAPI.getInstance().getUser(player).isLocked
    },
    private val persist: (Player) -> Unit = NativePaperPlayerDataPersistence::persist,
) {
    private class Visit(val player: Player, val state: Byte) {
        val receipt = state == APPLIED
        var items: StarterParcel? = null
        var block: ItemStack? = null
        var fullNotified = false
        var readinessChecks = 0
        var preparationFailures = 0
    }

    private enum class Result { GIVEN, DONE, RETRY, HELD }
    private val visits = mutableMapOf<UUID, Visit>()
    private val pending = ConcurrentHashMap.newKeySet<CompletableFuture<*>>()

    /** Exercise the live factories once after startup, without a player, inventory or ledger claim. */
    fun checkTemplates() {
        tasks.runLater(200L) {
            runCatching { prepare("Preview", tasks) }.getOrElse { CompletableFuture.failedFuture(it) }
                .whenCompleteSync(tasks) { items, failure ->
                    if (failure != null || items == null) {
                        Logging.warn("Starter bonus templates unavailable: {}", failure?.javaClass?.simpleName ?: "missing_template")
                    } else {
                        Logging.info("Starter bonus templates ready: {}", StarterBonusItems.summary)
                    }
                }
        }
    }

    /** Called on a real login, or for already-online players after module initialization. */
    fun attach(player: Player, reloaded: Boolean = false) {
        val data = player.persistentDataContainer
        if (!data.has(MARKER, BYTE)) return
        val state = data.get(MARKER, BYTE) ?: return
        if (state != LEGACY_PENDING && state != PENDING && (state != APPLIED || reloaded)) return
        val visit = Visit(player, state)
        visits[player.uniqueId] = visit
        // Legacy CMI applies its kit on tick 20 and schedules its two commands for tick 21.
        tasks.runLater(if (state == LEGACY_PENDING) 25L else 10L) { attempt(visit) }
    }

    fun leave(id: UUID) { visits.remove(id) }

    fun closeAsync(): CompletableFuture<Void> {
        visits.clear()
        return CompletableFuture.allOf(*pending.toTypedArray())
    }

    private fun current(visit: Visit): Boolean = visits[visit.player.uniqueId] === visit &&
        visit.player.isOnline && Bukkit.getPlayer(visit.player.uniqueId) === visit.player

    private fun ready(player: Player): Boolean = !player.isDead && player.world.name == "rc_origin_spawn" &&
        (player.gameMode == GameMode.SURVIVAL || player.gameMode == GameMode.ADVENTURE) &&
        available(player) && synchronizedInventory(player)

    private fun retry(visit: Visit, ticks: Long = 100L) {
        if (current(visit)) tasks.runLater(ticks) { attempt(visit) }
    }

    private fun attempt(visit: Visit) {
        if (!current(visit)) return
        try {
            val player = visit.player
            if (!ready(player) || !ledger.available) {
                // Initial HuskSync unlock usually follows the join shortly. Slow down for a long absence.
                return retry(visit, if (++visit.readinessChecks <= 10) 10L else 100L)
            }
            if (visit.receipt) return claim(visit)
            if (visit.state == PENDING && visit.block == null) {
                visit.block = claimBlock(player)?.takeUnless(ItemStack::isEmpty)
                    ?: return unavailable(visit, IllegalStateException("Claim block unavailable"))
            }
            val items = visit.items
            if (items == null) {
                prepare(player.name, tasks).whenCompleteSync(tasks) { built, failure ->
                    if (!current(visit)) return@whenCompleteSync
                    if (failure != null || built == null) unavailable(visit, failure)
                    else {
                        visit.items = built
                        attempt(visit)
                    }
                }
                return
            }
            if (StarterLoadout.plan(player.inventory, items, visit.block) == null) {
                if (!visit.fullNotified) {
                    visit.fullNotified = true
                    player.sendMessage("Освободите место в инвентаре. На Спавне вы получите подарок новичка автоматически.")
                }
                return retry(visit)
            }
            claim(visit)
        } catch (failure: Exception) {
            unavailable(visit, failure)
        } catch (failure: LinkageError) {
            unavailable(visit, failure)
        }
    }

    private fun unavailable(visit: Visit, failure: Throwable?) {
        if (++visit.preparationFailures == 1) {
            Logging.warn("Starter bonus is waiting for its providers: player={}, cause={}",
                visit.player.uniqueId, failure?.javaClass?.simpleName ?: "missing_template")
        }
        if (visit.preparationFailures < 6) retry(visit, 20L * visit.preparationFailures)
    }

    private fun claim(visit: Visit) {
        val id = visit.player.uniqueId
        val request = request(id)
        val operation = async { ledger.claim(request) }.thenCompose { result ->
            when (result) {
                OneTimeUseClaimResult.AlreadyConsumed -> completed(Result.DONE)
                OneTimeUseClaimResult.Busy -> completed(Result.RETRY)
                is OneTimeUseClaimResult.Acquired -> when {
                    result.claim.asRequest() != request -> completed(Result.HELD)
                    // Only a freshly loaded, native APPLIED receipt can confirm a lost commit reply.
                    visit.receipt -> commit(result.claim)
                    !result.claim.newlyCreated -> hold(result.claim)
                    else -> deliver(visit, result.claim)
                }
                else -> completed(Result.HELD)
            }
        }
        pending.add(operation)
        operation.whenComplete { outcome, failure ->
            pending.remove(operation)
            if (failure != null || outcome == Result.HELD) {
                Logging.warn("Starter bonus retained for review: player={}, use={}, cause={}",
                    id, request.identity.useId, failure?.javaClass?.simpleName ?: "unconfirmed_receipt")
            }
        }
        operation.whenCompleteSync(tasks) { outcome, failure ->
            if (!current(visit)) return@whenCompleteSync
            if (outcome == Result.RETRY) return@whenCompleteSync retry(visit)
            visits.remove(id)
            if (failure != null || outcome == Result.HELD) return@whenCompleteSync
            visit.player.persistentDataContainer.remove(MARKER)
            if (outcome == Result.GIVEN) {
                visit.player.sendMessage(Component.text("3 ежедневных и 2 недельных ключа ", NamedTextColor.GOLD)
                    .append(Component.text("в инвентаре. Чтобы зарядить пистолет, возьмите его в руку и нажмите ", NamedTextColor.GRAY))
                    .append(Component.keybind("key.swapOffhand").color(NamedTextColor.YELLOW))
                    .append(Component.text(".", NamedTextColor.GRAY)))
            }
        }
    }

    private fun deliver(visit: Visit, claim: OneTimeUseClaim): CompletableFuture<Result> {
        val attempted = AtomicBoolean()
        return tasks.callSync {
            val player = visit.player
            if (!current(visit) || !ready(player) || player.persistentDataContainer.get(MARKER, BYTE) != visit.state) return@callSync false
            // Replan after SQL against the latest slots. Never overwrite an item moved during the claim.
            val plan = StarterLoadout.plan(player.inventory, checkNotNull(visit.items), visit.block) ?: return@callSync false
            attempted.set(true)
            if (!plan.apply(player, issueBook)) {
                attempted.set(false)
                unavailableBook(visit)
                return@callSync false
            }
            player.persistentDataContainer.set(MARKER, BYTE, APPLIED)
            persist(player)
            Logging.info("Starter parcel saved: full={}, {}", visit.block != null, StarterBonusItems.summary)
            true
        }.handle { delivered, _ ->
            when {
                delivered == true -> commit(claim).thenApply { if (it == Result.DONE) Result.GIVEN else it }
                attempted.get() -> hold(claim)
                else -> async { ledger.release(claim) }.handle { result, _ ->
                    if (result == OneTimeUseReleaseResult.RELEASED || result == OneTimeUseReleaseResult.ALREADY_RELEASED)
                        completed(Result.RETRY) else hold(claim)
                }.thenCompose { it }
            }
        }.thenCompose { it }
    }

    private fun unavailableBook(visit: Visit) {
        if (++visit.preparationFailures == 1) {
            Logging.warn("Starter parcel rolled back: player={}, cause=missing_starter_book", visit.player.uniqueId)
        }
    }

    private fun commit(claim: OneTimeUseClaim) = async { ledger.commit(claim) }.handle { result, _ ->
        if (result == OneTimeUseCommitResult.COMMITTED || result == OneTimeUseCommitResult.ALREADY_COMMITTED)
            completed(Result.DONE) else hold(claim)
    }.thenCompose { it }

    private fun hold(claim: OneTimeUseClaim) = async { ledger.abandon(claim) }.thenApply { Result.HELD }

    companion object {
        private val MARKER = NamespacedKey("arc", "starter_bonus")
        private const val LEGACY_PENDING: Byte = 1
        private const val APPLIED: Byte = 2
        private const val PENDING: Byte = 3

        // The existing one-per-UUID entitlement is immutable, even when its contents change.
        // A saved APPLIED receipt must still match a pre-upgrade reservation.
        private const val ENTITLEMENT_V1 = "case_daily=5,case_weekly=3,case_rank_artisan=1,case_rank_knight=1," +
            "case_furniture=1,case_mounts=1,case_collections=1|personal-anchors=3|gold_guns:gold_five_seven=1|arc:firearm_ammo=24"

        /** Only the first Spawn join creates this right. Reconnects and reloads can only resume it. */
        fun markFirstJoin(player: Player, server: String, firstJoin: Boolean, cmiAutoKit: Boolean = false) {
            if (firstJoin && server == "spawn" && !player.persistentDataContainer.has(MARKER)) {
                // A rolling rollback may temporarily restore the CMI auto-kit. Never duplicate its supplies.
                player.persistentDataContainer.set(MARKER, BYTE, if (cmiAutoKit) LEGACY_PENDING else PENDING)
            }
        }

        fun cmiAutoKitEnabled(): Boolean = Bukkit.getPluginManager().isPluginEnabled("CMI") &&
            CMI.getInstance()?.kitsManager?.newbieKit != null

        private fun request(playerId: UUID): OneTimeUseClaimRequest {
            val id = UUID.nameUUIDFromBytes("arc:starter-bonus:$playerId".toByteArray())
            val fingerprint = OneTimeUseFingerprint.sha256Fields("starter-bonus:v1", playerId.toString(), ENTITLEMENT_V1)
            return OneTimeUseClaimRequest(OneTimeUseIdentity(id, fingerprint), id, playerId, OneTimeUseScope.parse("onboarding"))
        }

        private fun completed(result: Result) = CompletableFuture.completedFuture(result)
        private fun <T> async(action: () -> CompletableFuture<T>): CompletableFuture<T> =
            try { action() } catch (failure: Exception) { CompletableFuture.failedFuture(failure) }
    }
}
