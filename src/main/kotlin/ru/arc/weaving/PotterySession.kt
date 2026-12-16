package ru.arc.weaving

import ru.arc.weaving.PotteryButton.*
import kotlin.math.PI

internal enum class PotteryButton(val label: String, val field: PotteryField? = null) {
    START("Лепить"), SHAPE("Форма", PotteryField.SHAPE), GLAZE("Глазурь", PotteryField.GLAZE),
    PATTERN("Узор", PotteryField.PATTERN), RESET("Заново"), CANCEL("Выйти"),
    KILN("Обжиг"), BACK("Назад"), FIRE("Обжечь"),
}

/** The preview costs nothing. Only a fresh, separate confirmation may reach the inventory exchange. */
internal class PotterySession(initial: PotteryDesign, now: Long) {
    enum class Page(vararg buttons: PotteryButton) {
        DESIGN(START, SHAPE, GLAZE, CANCEL),
        CLAY(CANCEL),
        READY(KILN, PATTERN, RESET, CANCEL),
        CONFIRM(BACK, FIRE);

        val controls = buttons.toList()
    }

    enum class Action { BUSY, OPEN, ADJUST, MOULD, MISS, FINISHED, LEAVE, FIRE }

    var page = Page.DESIGN
        private set
    var design = initial
        private set
    var lastTouch = now
        private set
    var strokes = 0
        private set
    private var spinStart: Long? = null
    private var armedAt: Long? = null
    private var armedFree = false

    val instruction get() = when (strokes) {
        0, 1 -> "Выровняй дно"
        2, 3 -> "Вытяни стенки"
        else -> "Сгладь край"
    }

    fun click(button: PotteryButton, creative: Boolean, now: Long): Action {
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
            CANCEL -> return Action.LEAVE
            KILN -> {
                armedAt = now
                armedFree = creative
                Page.CONFIRM
            }
            FIRE -> {
                page = Page.READY
                if (strokes == STROKES && armed != null && now - armed in 8..140 && armedFree == creative) {
                    return Action.FIRE
                }
                Page.READY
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
        if (armedAt?.let { now - it !in 0..140 } == true) {
            armedAt = null
            page = Page.READY
            return true
        }
        val start = spinStart ?: return false
        if (now - start >= TURN) spinStart = null
        return true
    }

    companion object {
        const val STROKES = 6
        private const val TURN = 56L
    }
}
