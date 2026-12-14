package ru.arc.weaving

import org.bukkit.Sound
import java.util.UUID
import kotlin.math.pow

internal fun salonExhibit(n: Int): Exhibit = when (n) {
    19 -> SalonTheatre()
    20 -> SalonBanquet()
    22 -> SalonPiano()
    29 -> SalonBelfry()
    else -> error("Unknown salon exhibit $n")
}

internal data class SalonCue(val tick: Int, val action: Int)

/** One short take per site. Keep simultaneous players on the same beat, including after reload. */
internal class SalonScore(private val actions: Int) {
    private var saved = emptyList<SalonCue>()
    private val take = mutableListOf<SalonCue>()
    private var started = 0L
    private var next = 0
    var recording = false
        private set
    var playing = false
        private set
    val hasTake get() = saved.isNotEmpty()

    fun load(value: String?) {
        if (value.isNullOrEmpty() || value.length > 1024) return
        val rows = value.split(';', limit = LIMIT + 1)
        if (rows.size > LIMIT) return
        val cues = mutableListOf<SalonCue>()
        for (row in rows) {
            val t = row.substringBefore(',').toIntOrNull() ?: return
            val v = row.substringAfter(',', "").toIntOrNull() ?: return
            if (t !in 0..DURATION || v !in 0 until actions || !accepts(cues, t)) return
            cues += SalonCue(t, v)
        }
        saved = cues
    }

    private fun accepts(cues: List<SalonCue>, tick: Int) =
        (cues.isEmpty() || tick >= cues.last().tick) &&
            (cues.size < 4 || tick - cues[cues.size - 4].tick >= 4)

    fun begin(now: Long) {
        playing = false
        take.clear()
        recording = true
        started = now
    }

    fun add(now: Long, action: Int) {
        if (!recording || take.size == LIMIT || action !in 0 until actions) return
        val elapsed = now - started
        if (elapsed in 0L..DURATION.toLong() && accepts(take, elapsed.toInt())) {
            take += SalonCue(elapsed.toInt(), action)
        }
    }

    fun full(now: Long) = recording && (take.size >= LIMIT || now - started >= DURATION)

    fun end(hasOpeningPose: Boolean = false): String? {
        recording = false
        if (take.isEmpty() || hasOpeningPose && take.size == 1) {
            take.clear()
            return null
        }
        val leadIn = take.first().tick
        saved = take.map { SalonCue(it.tick - leadIn, it.action) }
        take.clear()
        return saved.joinToString(";") { "${it.tick},${it.action}" }
    }

    fun start(now: Long): Boolean {
        if (recording || playing || !hasTake) return false
        playing = true
        started = now
        next = 0
        return true
    }

    fun advance(now: Long, play: (Int) -> Unit) {
        if (!playing) return
        val elapsed = now - started
        // The shared ticker sleeps with no viewers. Never burst a backlog of old sounds on re-entry.
        while (next < saved.size && saved[next].tick <= elapsed) {
            val cue = saved[next++]
            if (elapsed - cue.tick < 8) play(cue.action)
        }
        if (elapsed >= saved.last().tick + 8L) playing = false
    }

    fun cancel() {
        take.clear()
        recording = false
        playing = false
    }

    private companion object {
        const val DURATION = 600
        const val LIMIT = 120
    }
}

internal abstract class SalonPerformance(actions: Int) : Exhibit() {
    final override val publicUse = true
    protected val score = SalonScore(actions)
    protected var clock = 0L
        private set
    private var movingUntil = 0L
    private var recorder: UUID? = null
    private var resetLamp = false
    override val redrawAfterLeave get() = resetLamp

    override fun load(c: ExhibitContext) {
        score.load(c.read("performance"))
    }

    protected open fun initialPose(): Int? = null
    protected abstract fun perform(c: ExhibitContext, action: Int)

    protected fun motion(c: ExhibitContext, ticks: Int) {
        clock = c.now
        movingUntil = maxOf(movingUntil, clock + ticks)
    }

    protected fun play(c: ExhibitContext, a: ExhibitClick, action: Int) {
        if (score.playing) return c.tell(a.player, "Идёт повтор · Дождись конца исполнения")
        if (score.full(c.now)) save(c)
        perform(c, action)
        score.add(c.now, action)
        if (score.full(c.now)) save(c)
    }

    protected fun control(c: ExhibitContext, a: ExhibitClick) {
        val owner = c.owner == a.player.uniqueId
        when {
            a.left && !owner -> c.tell(a.player, "Записывает хозяин · ПКМ для повтора")
            a.left && score.recording -> save(c)
            a.left -> {
                recorder = c.owner
                score.begin(c.now)
                initialPose()?.let { score.add(c.now, it) }
                c.sound(Sound.BLOCK_WOODEN_BUTTON_CLICK_ON)
                c.say("Запись до 30 с · Ещё раз ЛКМ для сохранения")
            }
            score.recording -> c.tell(a.player, "Сейчас идёт запись")
            score.playing && owner -> {
                score.cancel()
                c.tell(a.player, "Исполнение остановлено")
            }
            score.playing -> c.tell(a.player, "Уже играет")
            !score.hasTake -> c.tell(a.player, if (owner) "Здесь ЛКМ начинает запись" else "Записи пока нет")
            else -> start(c)
        }
    }

    protected fun start(c: ExhibitContext): Boolean {
        if (!score.start(c.now)) return false
        score.advance(c.now) { perform(c, it) }
        return true
    }

    private fun save(c: ExhibitContext) {
        recorder = null
        val encoded = score.end(initialPose() != null)
        if (encoded == null) return c.say("Ничего не сыграно · Запись не изменена")
        c.write("performance", encoded)
        c.sound(Sound.BLOCK_WOODEN_BUTTON_CLICK_OFF)
        c.say("Записано · ПКМ для повтора")
    }

    override fun tick(c: ExhibitContext): Boolean {
        val redraw = clock < movingUntil || score.full(c.now) || resetLamp
        resetLamp = false
        clock = c.now
        if (score.full(clock)) save(c)
        val playing = score.playing
        score.advance(clock) { perform(c, it) }
        return redraw || clock < movingUntil || playing != score.playing
    }

    override fun leave(id: UUID) {
        if (id == recorder) {
            recorder = null
            score.cancel()
            resetLamp = true
        }
    }

    override fun close() = score.cancel()

    protected fun pitch(semitone: Int) = 2.0.pow((semitone - 12) / 12.0).toFloat()
}
