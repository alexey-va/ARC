package ru.arc.board.signing

/** One fresh press after a deliberate look. Holding on entry, walking or losing the target disarms it. */
internal class SigningGesture(alreadyHeld: Boolean) {
    var phase = if (alreadyHeld) SigningPhase.RELEASE else SigningPhase.READ
        private set
    var ticks = 0
        private set
    private var held = alreadyHeld
    private var aimedTicks = 0
    private var aligning = 0

    /** Returns true exactly once. Time spent lowering the eyes or re-aiming never counts as a signature. */
    fun sample(aimed: Boolean, pressed: Boolean, still: Boolean = true): Boolean {
        if (phase == SigningPhase.PENDING) return false
        val fresh = pressed && !held
        held = pressed
        if (!pressed) {
            aimedTicks = if (aimed && still) aimedTicks + 1 else 0
            phase = if (aimedTicks >= AIM_TICKS) SigningPhase.AIM else SigningPhase.READ
            ticks = 0
            return false
        }
        if (still && fresh && phase == SigningPhase.AIM) {
            phase = SigningPhase.ALIGN
            aligning = 0
        }
        if (still && phase == SigningPhase.ALIGN && ++aligning <= REAIM_TICKS) {
            if (aligning <= CROUCH_TICKS || !aimed) return false
            phase = SigningPhase.HOLD
        }
        if (still && aimed && phase == SigningPhase.HOLD) {
            if (++ticks == ContractParchment.HOLD_TICKS) {
                phase = SigningPhase.PENDING
                return true
            }
        } else {
            phase = SigningPhase.RELEASE
            aimedTicks = 0
            ticks = 0
        }
        return false
    }

    private companion object {
        const val AIM_TICKS = 3
        const val CROUCH_TICKS = 4
        const val REAIM_TICKS = 44
    }
}
