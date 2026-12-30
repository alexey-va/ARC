package ru.arc.blokbank

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.future.await
import net.kyori.adventure.text.Component
import net.kyori.adventure.text.event.ClickCallback
import net.kyori.adventure.text.event.ClickEvent
import net.kyori.adventure.text.format.NamedTextColor
import org.bukkit.Bukkit
import org.bukkit.entity.Player
import ru.arc.blokbank.ui.BankCallDialogs
import ru.arc.board.BoardRuntime
import ru.arc.redis.RedisOperations
import ru.arc.util.Logging
import java.time.Duration
import java.util.UUID
import java.util.concurrent.TimeUnit
import kotlin.random.Random

internal const val BANK_CALL_STEPS = 5
internal const val BANK_CALL_SCENES = 4
internal const val BANK_CALL_ANSWERS = 3
private const val GRACE_MS = 120_000L
private val PICK_UP = ClickCallback.Options.builder().lifetime(Duration.ofSeconds(75)).build()

internal data class BankCall(val startedAt: Long, val scene: Int, val step: Int) {
    fun validate() {
        require(startedAt in 1..Long.MAX_VALUE - GRACE_MS)
        require(scene in 0 until BANK_CALL_SCENES && step in 0 until BANK_CALL_STEPS)
    }

    fun blocked(now: Long) = now >= startedAt + GRACE_MS
}

/** Use the first receipt for a stable delay. Starting the grace period requires an online visit. */
internal fun BankAccount.shouldRing(now: Long): Boolean {
    if (pending != null || positions.isEmpty()) return false
    if (call != null) return true
    val first = positions.minBy { it.term.openedAt }
    val delayMinutes = 3 + Math.floorMod(first.id.leastSignificantBits, 6L)
    return now >= nextCallAt && now >= first.term.openedAt + delayMinutes * 60_000L
}

internal fun BankAccount.answer(command: BankCommand.Answer, now: Long): BankAccount? {
    val current = call ?: return null
    if (command.step != current.step || command.answer !in 0 until BANK_CALL_ANSWERS) return null
    val done = current.step + 1 == BANK_CALL_STEPS
    return copy(revision = revision + 1, call = if (done) null else current.copy(step = current.step + 1),
        nextCallAt = if (done) now + BANK_DAY else nextCallAt)
}

/** Called by the board's existing worker. One bounded HMGET per online batch, never a scan of all accounts. */
internal class BankCalls(
    private val redis: RedisOperations, private val book: BankBook,
    private val clock: () -> Long = System::currentTimeMillis,
) {
    suspend fun due(ids: Collection<UUID>, online: suspend (UUID) -> Boolean): List<Pair<UUID, BankCall>> {
        val result = mutableListOf<Pair<UUID, BankCall>>()
        for (batch in ids.chunked(32)) {
            val rows = redis.loadMapEntries(BANK_KEY, *batch.map(UUID::toString).toTypedArray())
                .orTimeout(5, TimeUnit.SECONDS).await()
            check(rows.size == batch.size)
            for ((i, raw) in rows.withIndex()) {
                if (raw == null) continue
                try {
                    val account = bankCodec.decode(raw)
                    require(account.id == batch[i])
                    val now = clock()
                    if (!account.shouldRing(now)) continue
                    if (account.call != null) {
                        result.add(account.id to account.call)
                    } else if (online(account.id)) {
                        val call = BankCall(now, Random.nextInt(BANK_CALL_SCENES), 0)
                        val after = account.copy(revision = account.revision + 1, call = call)
                        if (book.records.decide(account, after)) result.add(account.id to call)
                    }
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (failure: Exception) {
                    Logging.warn("BlokBank skipped call account={} reason={}", batch[i], failure.javaClass.simpleName)
                }
            }
        }
        return result
    }

    suspend fun ring(runtime: BoardRuntime) {
        val listeners = runtime.main { Bukkit.getOnlinePlayers().filter(runtime::current).associateBy { it.uniqueId } }
        if (listeners.isEmpty()) return
        val reminders = due(listeners.keys) { id -> runtime.main { runtime.current(listeners.getValue(id)) } }
        if (reminders.isEmpty()) return
        runtime.main {
            for ((id, call) in reminders) {
                val player = listeners.getValue(id)
                if (runtime.current(player)) deliver(player, call, runtime)
            }
        }
    }

    private fun deliver(player: Player, call: BankCall, runtime: BoardRuntime) {
        val now = clock()
        val blocked = call.blocked(now)
        val left = (call.startedAt + GRACE_MS - now + 999) / 1000
        val reason = when {
            blocked -> "Счёт на проверке по 115-ФЗ."
            call.step > 0 -> "Вопрос ${call.step + 1} из $BANK_CALL_STEPS. До блокировки $left с."
            else -> "Звонит служба безопасности. До блокировки $left с."
        }
        val pickUp = Component.text(if (call.step == 0) "[Ответить]" else "[Продолжить]", NamedTextColor.AQUA)
            .clickEvent(ClickEvent.callback({ audience ->
                if (audience === player && runtime.current(player)) BankCallDialogs.open(player)
            }, PICK_UP))
        player.sendMessage(Component.text("БлокБанк  ", NamedTextColor.GOLD)
            .append(Component.text("$reason ", if (blocked) NamedTextColor.RED else NamedTextColor.WHITE)).append(pickUp))
        player.playSound(player.location, "block.note_block.bell", 0.45f, 1.35f)
    }
}
