package ru.arc.board.guis


internal enum class BoardModerationDecision { ALLOW, REJECT, UNAVAILABLE }

internal fun boardModerationDecision(response: String?): BoardModerationDecision = when (response) {
    "OK" -> BoardModerationDecision.ALLOW
    "BAD" -> BoardModerationDecision.REJECT
    else -> BoardModerationDecision.UNAVAILABLE
}
