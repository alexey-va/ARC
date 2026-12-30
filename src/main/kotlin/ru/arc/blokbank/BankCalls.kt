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
internal const val BANK_CALL_ANSWERS = 4
// Script order is stable. Only the displayed buttons are shuffled.
internal const val BANK_CALL_WRONG_ANSWER = BANK_CALL_ANSWERS - 1
private const val MINUTE_MS = 60_000L
private const val REMINDER_MS = 5 * MINUTE_MS
private const val GRACE_MS = 2 * BANK_DAY
// Keep the most recent chat button usable through the next reminder, including scheduler jitter.
private val PICK_UP = ClickCallback.Options.builder().lifetime(Duration.ofMillis(REMINDER_MS + MINUTE_MS)).build()

internal data class BankCall(val startedAt: Long, val scene: Int, val step: Int) {
    fun validate() {
        require(startedAt in 1..Long.MAX_VALUE - GRACE_MS)
        require(scene in 0 until BANK_CALL_SCENES && step in 0 until BANK_CALL_STEPS)
    }

    fun blocked(now: Long) = now >= startedAt + GRACE_MS

    fun message(now: Long): String {
        if (blocked(now)) return "Операции по счёту приостановлены."
        val minutes = (startedAt + GRACE_MS - now.coerceAtLeast(startedAt) + MINUTE_MS - 1) / MINUTE_MS
        val left = when {
            minutes < 60 -> "$minutes мин."
            minutes % 60 == 0L -> "${minutes / 60} ч."
            else -> "${minutes / 60} ч ${minutes % 60} мин."
        }
        val reason = if (step == 0) "Проверка счёта." else "Вопрос ${step + 1} из $BANK_CALL_STEPS."
        return "$reason Осталось $left"
    }
}

/** Called by the board's existing worker. One bounded HMGET per online batch, never a scan of all accounts. */
internal class BankCalls(
    private val redis: RedisOperations, private val book: BankBook,
    private val clock: () -> Long = System::currentTimeMillis,
) {
    // Owned by the maintenance coroutine. No persistent account for a brief visit.
    private val nextCheck = mutableMapOf<UUID, Long>()

    suspend fun due(ids: Collection<UUID>, online: suspend (UUID) -> Boolean): List<Pair<UUID, BankCall>> {
        val listeners = ids.toSet()
        nextCheck.keys.retainAll(listeners)
        val tick = clock()
        val ready = listeners.filter { (nextCheck[it] ?: 0L) <= tick }
        val result = mutableListOf<Pair<UUID, BankCall>>()
        for (batch in ready.chunked(32)) {
            val rows = redis.loadMapEntries(BANK_KEY, *batch.map(UUID::toString).toTypedArray())
                .orTimeout(5, TimeUnit.SECONDS).await()
            check(rows.size == batch.size)
            for ((i, raw) in rows.withIndex()) {
                val id = batch[i]
                try {
                    val previous = raw?.let(bankCodec::decode)
                    val account = previous ?: BankAccount(id)
                    require(account.id == id)
                    if (account.pending != null) continue
                    val now = clock()
                    val dueAt = when {
                        account.call != null -> maxOf(account.nextCallAt, account.call.startedAt + REMINDER_MS)
                        account.nextCallAt > 0 -> account.nextCallAt
                        else -> nextCheck[id] ?: (now + REMINDER_MS)
                    }
                    if (now < dueAt) {
                        nextCheck[id] = dueAt
                        continue
                    }
                    if (!online(id)) continue
                    val sentAt = clock()
                    val call = account.call ?: BankCall(sentAt, Random.nextInt(BANK_CALL_SCENES), 0)
                    // Claim the reminder across servers without invalidating an open question or quote.
                    val after = account.copy(
                        call = call, nextCallAt = sentAt + REMINDER_MS,
                        revision = if (account.call == null) account.revision + 1 else account.revision,
                    )
                    if (book.records.change(previous, after)) {
                        nextCheck[id] = after.nextCallAt
                        result.add(id to call)
                    }
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (failure: Exception) {
                    Logging.warn("BlokBank skipped call account={} reason={}", id, failure.javaClass.simpleName)
                }
            }
        }
        return result
    }

    suspend fun ring(runtime: BoardRuntime) {
        val listeners = runtime.main { Bukkit.getOnlinePlayers().filter(runtime::current).associateBy { it.uniqueId } }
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
        val reason = call.message(now)
        val pickUp = Component.text(if (call.step == 0) "[Ответить]" else "[Продолжить]", NamedTextColor.AQUA)
            .clickEvent(ClickEvent.callback({ audience ->
                if (audience === player && runtime.current(player)) BankCallDialogs.open(player)
            }, PICK_UP))
        player.sendMessage(Component.text("БлокБанк  ", NamedTextColor.GOLD)
            .append(Component.text("$reason ", if (blocked) NamedTextColor.RED else NamedTextColor.WHITE)).append(pickUp))
        if (now - call.startedAt < REMINDER_MS) {
            player.playSound(player.location, "block.note_block.bell", 0.45f, 1.35f)
        }
    }
}
