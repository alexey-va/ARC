package ru.arc.board.guis

import io.kotest.core.spec.style.FreeSpec
import io.kotest.matchers.shouldBe

class BoardModerationDecisionTest : FreeSpec({
    "board moderation decision" - {
        "should allow only explicit OK" {
            boardModerationDecision("OK") shouldBe
                BoardModerationDecision.ALLOW
        }

        "should reject explicit BAD" {
            boardModerationDecision("BAD") shouldBe
                BoardModerationDecision.REJECT
        }

        "should fail closed when moderation is unavailable or ambiguous" {
            boardModerationDecision(null) shouldBe BoardModerationDecision.UNAVAILABLE
            boardModerationDecision("UNAVAILABLE") shouldBe BoardModerationDecision.UNAVAILABLE
            boardModerationDecision("NOT OK") shouldBe BoardModerationDecision.UNAVAILABLE
        }
    }
})
