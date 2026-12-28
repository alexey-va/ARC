package ru.arc.board.guis

import ru.arc.ai.ModerResponse
import ru.arc.ai.ModerationResponse

internal enum class BoardModerationDecision { ALLOW, REJECT, UNAVAILABLE }

internal fun boardModerationDecision(response: ModerResponse?): BoardModerationDecision = when (response?.message) {
    ModerationResponse.OK -> BoardModerationDecision.ALLOW
    ModerationResponse.BAD -> BoardModerationDecision.REJECT
    null -> BoardModerationDecision.UNAVAILABLE
}
