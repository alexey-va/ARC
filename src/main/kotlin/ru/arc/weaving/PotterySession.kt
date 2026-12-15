package ru.arc.weaving

import kotlin.math.PI

/** An unfired piece belongs only to the viewer. Its cost is checked again on the final strike. */
internal class PotterySession(val initial: PotteryDesign, now: Long) {
    var design = initial
        private set
    var field = PotteryField.SHAPE
        private set
    var lastTouch = now
        private set
    private var spinStart: Long? = null
    private var armedAt: Long? = null
    private var armedFree = false
    val armed get() = armedAt != null

    enum class Action { BUSY, SELECT, SHAPE, CONFIRM, FIRE, TOUCH_CLAY }

    fun touch(column: Int, left: Boolean, sneaking: Boolean, creative: Boolean, now: Long): Action {
        if (now - lastTouch in 0..2) return Action.BUSY
        lastTouch = now
        val confirmed = armedAt?.let { now - it in 3..140 && armedFree == creative } == true
        armedAt = null
        if (column == 1 && !sneaking) {
            if (design == initial) return Action.TOUCH_CLAY
            if (left && confirmed) return Action.FIRE
            if (!left) {
                armedAt = now
                armedFree = creative
            }
            return Action.CONFIRM
        }
        val step = if (left) -1 else 1
        if (sneaking) {
            val fields = PotteryField.entries
            field = fields[Math.floorMod(field.ordinal + step, fields.size)]
            return Action.SELECT
        }
        if (column == -1) field = PotteryField.GLAZE
        design = design.adjust(field, step)
        spinStart = now
        return Action.SHAPE
    }

    /** One turn returns the handle and pattern to the orientation seen after placement. */
    fun angle(now: Long): Double {
        val start = spinStart ?: return 0.0
        val progress = ((now - start) / 32.0).coerceIn(0.0, 1.0)
        return 2 * PI * progress * (2 - progress)
    }

    fun advance(now: Long): Boolean {
        var changed = false
        if (armedAt?.let { now - it !in 0..140 } == true) {
            armedAt = null
            changed = true
        }
        if (spinStart?.let { now - it !in 0..31 } == true) {
            spinStart = null
            changed = true
        }
        return changed || spinStart != null
    }
}
