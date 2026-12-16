package ru.arc.weaving

import ru.arc.weaving.PotteryButton.*
import kotlin.math.PI

internal enum class PotteryButton(val label: String, val field: PotteryField? = null) {
    START("Лепить"), SHAPE("Форма", PotteryField.SHAPE), GLAZE("Глазурь", PotteryField.GLAZE),
    PATTERN("Узор", PotteryField.PATTERN), RESET("Заново"), CANCEL("Выйти"),
    KILN("Обжиг"), BACK("Назад"), FIRE("Обжечь"), TAKE("Забрать"),
}

/** Firing holds no inventory snapshot. Only the owner of the finished piece may collect it once. */
internal class PotterySession(initial: PotteryDesign, now: Long) {
    enum class Page(vararg buttons: PotteryButton) {
        DESIGN(START, SHAPE, GLAZE, CANCEL),
        CLAY(CANCEL),
        READY(KILN, PATTERN, RESET, CANCEL),
        CONFIRM(BACK, FIRE),
        FIRING(CANCEL),
        FIRED(TAKE, CANCEL),
        CLOSED;

        val controls = buttons.toList()
    }

    enum class Action { BUSY, OPEN, ADJUST, MOULD, MISS, FINISHED, LEAVE, FIRE, TAKE, BLOCKED }

    var page = Page.DESIGN
        private set
    var design = initial
        private set
    var lastTouch = now
        private set
    var strokes = 0
        private set
    var secondsLeft = 0
        private set
    private var spinStart: Long? = null
    private var armedAt: Long? = null
    private var armedFree = false

    val instruction get() = when (strokes) {
        0, 1 -> "Выровняй дно"
        2, 3 -> "Вытяни стенки"
        else -> "Сгладь край"
    }

    /** The same exchange checks the current inventory at ignition and collection. Only TAKE commits it. */
    fun click(button: PotteryButton, creative: Boolean, now: Long, exchange: (collect: Boolean) -> Boolean = { false }): Action {
        if (button !in page.controls || now - lastTouch < 4) return Action.BUSY
        val armed = armedAt
        if (button == FIRE && armed != null && now - armed in 0..7) return Action.BUSY
        lastTouch = now
        armedAt = null
        button.field?.let {
            design = when (button) {
                SHAPE -> design.nextForm()
                GLAZE -> design.nextGlaze()
                PATTERN -> design.adjust(it, 1)
                else -> error("Unbound pottery choice $button")
            }
            if (spinStart == null) spinStart = now
            return Action.ADJUST
        }
        page = when (button) {
            START -> {
                spinStart = now
                Page.CLAY
            }
            BACK -> Page.READY
            RESET -> {
                strokes = 0
                Page.DESIGN
            }
            CANCEL -> {
                close()
                return Action.LEAVE
            }
            KILN -> {
                armedAt = now
                armedFree = creative
                Page.CONFIRM
            }
            FIRE -> {
                page = Page.READY
                if (strokes == STROKES && armed != null && now - armed in 8..140 && armedFree == creative) {
                    if (!exchange(false)) return Action.BLOCKED
                    spinStart = null
                    secondsLeft = FIRING_SECONDS
                    page = Page.FIRING
                    return Action.FIRE
                }
                Page.READY
            }
            TAKE -> {
                // Disarm before writing. A failed plan can be retried, an uncertain write cannot.
                close()
                if (armedFree != creative) return Action.LEAVE
                if (exchange(true)) return Action.TAKE
                page = Page.FIRED
                return Action.BLOCKED
            }
            else -> error("Unbound pottery control $button")
        }
        return Action.OPEN
    }

    fun press(hit: Boolean, now: Long): Action {
        if (page != Page.CLAY || now - lastTouch < 5) return Action.BUSY
        lastTouch = now
        if (!hit) return Action.MISS
        if (spinStart == null) spinStart = now
        if (++strokes < STROKES) return Action.MOULD
        page = Page.READY
        return Action.FINISHED
    }

    /** Stop on a whole turn so the final view matches the placed vessel. */
    fun angle(now: Long): Double {
        val start = spinStart ?: return 0.0
        return (now - start).coerceIn(0, TURN) * (2 * PI / TURN)
    }

    fun advance(now: Long): Boolean {
        if (page == Page.FIRING) {
            // No other input can change lastTouch during firing except a terminal cancellation.
            val seconds = FIRING_SECONDS - ((now - lastTouch).coerceIn(0, FIRING_SECONDS * 20L) / 20).toInt()
            if (seconds == secondsLeft) return false
            secondsLeft = seconds
            if (seconds == 0) page = Page.FIRED
            return true
        }
        if (armedAt?.let { now - it !in 0..140 } == true) {
            armedAt = null
            page = Page.READY
            return true
        }
        val start = spinStart ?: return false
        if (now - start >= TURN) spinStart = null
        return true
    }

    fun close() {
        page = Page.CLOSED
        armedAt = null
        spinStart = null
        secondsLeft = 0
    }

    companion object {
        const val STROKES = 6
        const val FIRING_SECONDS = 10
        private const val TURN = 56L
    }
}
