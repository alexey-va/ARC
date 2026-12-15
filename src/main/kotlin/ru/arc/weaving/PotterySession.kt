package ru.arc.weaving

import ru.arc.weaving.PotteryButton.*
import kotlin.math.PI

internal enum class PotteryButton(val label: String, val field: PotteryField? = null) {
    START("Лепить"), DETAILS("Детали"), BODY("Корпус"), EDGES("Край и ручки"), PAINT("Роспись"),
    BACK("Назад"), CANCEL("Выйти"), KILN("Обжиг"), FIRE("Обжечь"), RESET("Заново"),
    SHAPE(PotteryField.SHAPE), HEIGHT(PotteryField.HEIGHT), BASE(PotteryField.BASE),
    BELLY(PotteryField.BELLY), SHOULDERS(PotteryField.SHOULDERS), NECK(PotteryField.NECK),
    RIM(PotteryField.RIM), HANDLES(PotteryField.HANDLES), GLAZE(PotteryField.GLAZE),
    PATTERN(PotteryField.PATTERN), ACCENT(PotteryField.ACCENT), FOOT(PotteryField.FOOT);

    constructor(field: PotteryField) : this(field.label, field)
}

/** The preview costs nothing. Only a fresh, separate confirmation may reach the inventory exchange. */
internal class PotterySession(initial: PotteryDesign, now: Long) {
    enum class Page(vararg buttons: PotteryButton) {
        DESIGN(START, SHAPE, GLAZE, DETAILS, CANCEL),
        DETAIL(BODY, EDGES, PAINT, BACK),
        PROFILE(HEIGHT, BASE, BELLY, SHOULDERS, BACK),
        TRIM(NECK, RIM, HANDLES, FOOT, BACK),
        DECOR(PATTERN, ACCENT, BACK),
        CLAY(CANCEL),
        READY(KILN, GLAZE, PAINT, RESET, CANCEL),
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
            design = design.adjust(it, 1)
            if (spinStart == null) spinStart = now
            return Action.ADJUST
        }
        page = when (button) {
            START -> {
                spinStart = now
                Page.CLAY
            }
            DETAILS -> Page.DETAIL
            BODY -> Page.PROFILE
            EDGES -> Page.TRIM
            PAINT -> Page.DECOR
            BACK -> when (page) {
                Page.DETAIL -> Page.DESIGN
                Page.CONFIRM -> Page.READY
                Page.DECOR -> if (strokes == STROKES) Page.READY else Page.DETAIL
                else -> Page.DETAIL
            }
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
