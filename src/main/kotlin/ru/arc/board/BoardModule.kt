package ru.arc.board

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.future.await
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import net.kyori.adventure.text.Component
import net.kyori.adventure.text.event.ClickEvent
import net.kyori.adventure.text.format.NamedTextColor
import org.bukkit.Bukkit
import org.bukkit.entity.Player
import ru.arc.ARC
import ru.arc.board.agreements.AgreementBook
import ru.arc.board.money.RedisBoardWallet
import ru.arc.board.signing.ContractSigningScene
import ru.arc.config.BoardConfig
import ru.arc.core.LifecycleTaskScope
import ru.arc.core.TaskScheduler
import ru.arc.redis.RedisOperations
import ru.arc.repository.sealRepositoryOperations
import ru.arc.util.Logging
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap

/** One runtime per ARC generation. The network book owns durable state, dialogs only own snapshots. */
object BoardManager {
    private var prepared: BoardRuntime? = null
    @Volatile internal var runtime: BoardRuntime? = null
        private set

    @JvmStatic fun isAvailable() = runtime != null
    internal fun isSigning(playerId: UUID) =
        runtime?.signing?.takeIf { it.isInitialized() }?.value?.isActive(playerId) == true
    @JvmStatic fun entries(): List<BoardEntryData> = runtime?.notices?.entries().orEmpty()
    @JvmStatic fun getEntry(uuid: UUID): BoardEntryData? = runtime?.notices?.get(uuid)

    internal fun prepareOnWorker(redis: RedisOperations, scheduler: TaskScheduler) {
        if (runtime != null || prepared != null) return
        val candidate = BoardRuntime(redis, scheduler)
        prepared = candidate
        runBlocking { candidate.loadNotices() }
    }

    internal fun discardPreparedOnWorker() {
        val candidate = prepared ?: return
        prepared = null
        candidate.tasks.close()
    }

    @JvmStatic fun init() {
        if (runtime != null || ARC.redisManager == null) return
        val candidate = checkNotNull(prepared) { "Board repository preparation is not ready" }
        prepared = null
        runtime = candidate
        candidate.start()
    }

    @JvmStatic fun shutdown() {
        val current = runtime ?: return
        runtime = null
        current.close()
    }
}

internal class BoardRuntime(private val redis: RedisOperations, scheduler: TaskScheduler) : AutoCloseable {
    val tasks = LifecycleTaskScope(scheduler)
    private val token = tasks.token()
    private val scope = CoroutineScope(Dispatchers.IO + SupervisorJob())
    private val wallet = RedisBoardWallet(tasks)
    lateinit var moderation: ru.arc.redis.network.RedisRequestReplyChannel<BoardCheck>
        private set
    val notices = BoardNotices(redis, wallet)
    val agreements = AgreementBook(redis, wallet)
    val bank = ru.arc.blokbank.BankBook(redis, wallet)
    private val bankCalls = ru.arc.blokbank.BankCalls(redis, bank)
    private val announcements = BoardAnnouncements(tasks)
    val signing = lazy { ContractSigningScene(ARC.instance) }
    private val busyAccounts = mutableSetOf<UUID>()
    private val arrivals = ConcurrentHashMap<UUID, Long>()
    private val remindedAt = mutableMapOf<UUID, Long>()
    private var outstanding = 0
    private var timer: Job? = null
    private var maintenance: Job? = null

    suspend fun loadNotices() = guarded("refresh") { notices.refresh() }

    fun start() {
        moderation = BoardCheck.channel(redis, false) {}
        timer = scope.launch {
            delay(6_000)
            while (isActive) {
                if (BoardConfig.mainServer) {
                    guarded("rotation") {
                        notices.refresh()
                        announcements.announce(notices)
                    }
                }
                delay(BoardConfig.secondsAnnounce.coerceAtLeast(10) * 1000L)
            }
        }
        maintenance = scope.launch {
            var iteration = 0
            while (isActive) {
                delay(15_000)
                loadNotices()
                if (arrivals.isNotEmpty()) guarded("inbox") { remindOnJoin() }
                iteration++
                if (iteration % 2 == 0) guarded("bank calls") { bankCalls.ring(this@BoardRuntime) }
                if (iteration % 20 == 0 && BoardConfig.mainServer) {
                    val now = System.currentTimeMillis()
                    guarded("retention") { notices.clean(now) }
                    guarded("agreements") { agreements.maintain(now) }
                }
            }
        }
    }

    fun joined(id: UUID) {
        val now = System.currentTimeMillis()
        if (now - (remindedAt[id] ?: 0L) >= 600_000L) arrivals[id] = now
    }

    fun left(id: UUID) { arrivals.remove(id) }

    private suspend fun remindOnJoin() {
        val batch = arrivals.toMap()
        val due = agreements.reminders(batch)
        main {
            val now = System.currentTimeMillis()
            remindedAt.entries.removeIf { now - it.value >= 600_000L }
            for ((id, joinedAt) in batch) {
                if (!arrivals.remove(id, joinedAt)) continue
                val reminder = due[id] ?: continue
                val player = Bukkit.getPlayer(id)?.takeIf(::current) ?: continue
                remindedAt[id] = now
                player.sendMessage(Component.text("Договоры  ", NamedTextColor.GOLD)
                    .append(Component.text(reminder.message + " ", NamedTextColor.WHITE))
                    .append(Component.text("[Открыть]", NamedTextColor.AQUA))
                    .clickEvent(ClickEvent.runCommand("/board deals")))
            }
        }
    }

    private suspend fun guarded(stage: String, work: suspend () -> Unit) {
        try {
            work()
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (failure: Exception) {
            Logging.warn("Board {} failed ({}), keeping the last verified snapshot", stage, failure.javaClass.simpleName)
        }
    }

    /** Validate Bukkit state only on its owning thread, including after moderation and Redis preparation. */
    fun current(player: Player) = tasks.isCurrent(token) && BoardManager.runtime === this &&
        player.isOnline && Bukkit.getPlayer(player.uniqueId) === player && player.hasPermission("arc.board")

    suspend fun <T> main(block: () -> T): T = tasks.callSync(token, block).await()

    /** Reads may supersede each other. Only one money-changing action is admitted per local account. */
    fun <T> request(
        player: Player,
        busy: T,
        unavailable: T,
        done: (T) -> Unit,
        readOnly: Boolean = false,
        afterCommit: (T) -> Unit = {},
        work: suspend BoardRuntime.() -> T,
    ) {
        val id = player.uniqueId
        if (!current(player)) return done(unavailable)
        if (outstanding >= 64 || !readOnly && !busyAccounts.add(id)) return done(busy)
        outstanding++
        scope.launch {
            val result = try {
                work()
            } catch (failure: Exception) {
                Logging.warn("Board request failed ({})", failure.javaClass.simpleName)
                unavailable
            }
            tasks.runSync(token) {
                outstanding--
                if (!readOnly) busyAccounts.remove(id)
                afterCommit(result)
                if (player.isOnline && Bukkit.getPlayer(id) === player) done(if (current(player)) result else unavailable)
            }
        }
    }

    fun showBar(player: Player, text: Component, data: ru.arc.xserver.XMessage.BossBarData) =
        announcements.show(player, text, data)

    fun console(done: (List<String>) -> Unit, work: suspend BoardReconciliation.() -> List<String>) {
        if (outstanding >= 64) return done(listOf("board=busy"))
        outstanding++
        scope.launch {
            val lines = try {
                BoardReconciliation(notices, agreements, bank).work()
            } catch (failure: Exception) {
                Logging.warn("Board reconciliation failed ({})", failure.javaClass.simpleName)
                listOf("board=unavailable")
            }
            tasks.runSync(token) {
                outstanding--
                done(lines)
            }
        }
    }

    override fun close() {
        if (::moderation.isInitialized) moderation.close()
        timer?.cancel()
        maintenance?.cancel()
        if (signing.isInitialized()) signing.value.close()
        announcements.close()
        tasks.close()
        sealRepositoryOperations(scope)
        ARC.instance.retireInBackground { runBlocking { scope.coroutineContext[Job]?.join() } }
            .whenComplete { _, failure -> if (failure != null) Logging.error("Could not drain board operations", failure) }
    }
}
