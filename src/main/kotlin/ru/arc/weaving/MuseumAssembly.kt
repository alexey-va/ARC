package ru.arc.weaving

import org.bukkit.Chunk
import org.bukkit.Material
import org.bukkit.block.Block
import org.bukkit.entity.Player
import org.bukkit.inventory.ItemStack
import ru.arc.ARC
import ru.arc.core.LifecycleTaskScope
import ru.arc.onetime.OneTimeUseClaim
import ru.arc.onetime.OneTimeUseClaimRequest
import ru.arc.onetime.OneTimeUseClaimResult
import ru.arc.onetime.OneTimeUseCommitResult
import ru.arc.onetime.OneTimeUseFingerprint
import ru.arc.onetime.OneTimeUseIdentity
import ru.arc.onetime.OneTimeUseLedger
import ru.arc.onetime.OneTimeUseReleaseResult
import ru.arc.onetime.OneTimeUseScope
import java.util.UUID
import java.util.concurrent.CompletableFuture
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicBoolean
import java.util.logging.Logger

/** The museum owns one ordinary, protected block. Never adopt a player's placed machine as a demo. */
internal object MuseumBench {
    const val CHAIR = "furnituresplus:red_wooden_chair"
    private const val X = -18
    private const val Y = 72
    private const val Z = -47
    private const val WORLD = "rc_origin_spawn"

    fun anchor(chunk: Chunk): Block? {
        if (chunk.x != (X shr 4) || chunk.z != (Z shr 4) || chunk.world.name != WORLD || ARC.serverName != "spawn") return null
        return chunk.getBlock(X and 15, Y, Z and 15).takeIf { matches(it) }
    }

    fun matches(block: Block): Boolean = block.x == X && block.y == Y && block.z == Z &&
        block.world.name == WORLD && ARC.serverName == "spawn" && block.type == Material.CRAFTING_TABLE
}

/**
 * A free chair assembly never runs the paid exchange or awards skill. The catalog's SQL ledger
 * fences one fabric sample per UUID. Only a fresh claim can publish inventory on the Paper thread.
 * A reservation found after a crash may already have delivered its sample. Keep it for inspection.
 */
internal class MuseumFabric(
    private val ledger: OneTimeUseLedger,
    private val tasks: LifecycleTaskScope,
    private val logger: Logger,
) {
    enum class Result { RECEIVED, PRACTICE, FULL, CANCELLED, UNAVAILABLE }

    private val pending = ConcurrentHashMap.newKeySet<CompletableFuture<Result>>()

    /** Called on Paper after closing the workshop's scope and before closing the shared ledger. */
    fun drained(): CompletableFuture<Void> = CompletableFuture.allOf(*pending.toTypedArray())

    fun collect(player: Player, currentFabric: () -> ItemStack?): CompletableFuture<Result> {
        if (!ledger.available) return done(Result.UNAVAILABLE)
        val owner = player.uniqueId
        val id = UUID.nameUUIDFromBytes("arc:museum-assembly:$owner".toByteArray(Charsets.UTF_8))
        val fingerprint = OneTimeUseFingerprint.sha256Fields("museum-assembly", owner.toString(), WorkshopProduct.RED.id, "1")
        val request = OneTimeUseClaimRequest(OneTimeUseIdentity(id, fingerprint), id, owner, OneTimeUseScope.parse("museum"))
        val result = submit { ledger.claim(request) }.thenCompose { response ->
            when (response) {
                is OneTimeUseClaimResult.Acquired -> {
                    val claim = response.claim
                    when {
                        claim.asRequest() != request -> {
                            logger.warning("Museum fabric ledger returned a mismatched claim for $id")
                            done(Result.UNAVAILABLE)
                        }
                        !claim.newlyCreated -> retain(claim, Result.UNAVAILABLE)
                        else -> deliver(player, claim, currentFabric)
                    }
                }
                OneTimeUseClaimResult.AlreadyConsumed -> done(Result.PRACTICE)
                else -> done(Result.UNAVAILABLE)
            }
        }.exceptionally { failure ->
            logger.warning("Museum fabric processing failed for claim $id (${failure.javaClass.simpleName})")
            Result.UNAVAILABLE
        }
        pending.add(result)
        result.whenComplete { _, _ -> pending.remove(result) }
        return result
    }

    private fun deliver(
        player: Player, claim: OneTimeUseClaim, currentFabric: () -> ItemStack?,
    ): CompletableFuture<Result> {
        val attempted = AtomicBoolean()
        return tasks.callSync {
            val fabric = currentFabric() ?: return@callSync Result.CANCELLED
            val inventory = player.inventory
            val plan = exchangeWorkshop(inventory.storageContents, fabric, emptyList(), 1, creative = false)
            if (plan !is LoomPattern.Exchange.Ready) return@callSync Result.FULL
            attempted.set(true)
            inventory.storageContents = plan.storage
            Result.RECEIVED
        }.handle { result, error ->
            when {
                error != null && attempted.get() -> retain(claim, Result.UNAVAILABLE)
                result == Result.RECEIVED -> submit { ledger.commit(claim) }.handle { status, failure ->
                    if (failure == null && (status == OneTimeUseCommitResult.COMMITTED ||
                            status == OneTimeUseCommitResult.ALREADY_COMMITTED)) done(Result.RECEIVED)
                    else retain(claim, Result.RECEIVED)
                }.thenCompose { it }
                else -> submit { ledger.release(claim) }.handle { status, failure ->
                    if (failure == null && (status == OneTimeUseReleaseResult.RELEASED ||
                            status == OneTimeUseReleaseResult.ALREADY_RELEASED)) done(result ?: Result.CANCELLED)
                    else retain(claim, Result.UNAVAILABLE)
                }.thenCompose { it }
            }
        }.thenCompose { it }
    }

    private fun retain(claim: OneTimeUseClaim, result: Result): CompletableFuture<Result> {
        logger.warning("Museum fabric claim ${claim.claimId} requires reconciliation")
        return submit { ledger.abandon(claim) }.handle { _, _ -> result }
    }

    private fun done(result: Result): CompletableFuture<Result> = CompletableFuture.completedFuture(result)
    private fun <T> submit(action: () -> CompletableFuture<T>): CompletableFuture<T> =
        try { action() } catch (failure: Exception) { CompletableFuture.failedFuture(failure) }
}
