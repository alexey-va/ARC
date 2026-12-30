package ru.arc.landsui

import io.kotest.core.spec.style.StringSpec
import io.kotest.matchers.shouldBe
import io.mockk.every
import io.mockk.mockk
import net.luckperms.api.node.types.InheritanceNode
import ru.arc.hooks.luckperms.hasMasterRank
import ru.arc.hooks.luckperms.progressionRank
import java.util.UUID
import java.util.concurrent.TimeUnit

class LandsDirectoryRankingTest : StringSpec({
    "only permanent global progression ranks count, with no staff or donation bonus" {
        fun group(name: String, allowed: Boolean = true, temporary: Boolean = false, global: Boolean = true) =
            mockk<InheritanceNode> {
                every { groupName } returns name
                every { value } returns allowed
                every { hasExpiry() } returns temporary
                every { contexts.isEmpty } returns global
            }
        hasMasterRank(listOf(group("rank_citizen"), group("admin"), group("rank_caesar", temporary = true),
            group("rank_artisan", global = false), group("rank_baron", allowed = false))) shouldBe false
        hasMasterRank(listOf(group("rank_artisan"))) shouldBe true
        hasMasterRank(listOf(group("rank_caesar"))) shouldBe true
        progressionRank(emptyList()) shouldBe 0
        progressionRank(listOf(group("admin"), group("donor"), group("rank_caesar", allowed = false),
            group("rank_prince", temporary = true), group("rank_count", global = false), group("rank_artisan"))) shouldBe 3
        progressionRank(listOf(group("rank_caesar"), group("rank_peasant"))) shouldBe 8
    }

    "recent participation is bucketed by age, ignoring missing and implausible future values" {
        val now = TimeUnit.DAYS.toMillis(200)
        fun daysAgo(days: Long) = now - TimeUnit.DAYS.toMillis(days)
        directoryRecency(null, now) shouldBe 0.25
        directoryRecency(now + TimeUnit.MINUTES.toMillis(6), now) shouldBe 0.25
        directoryRecency(daysAgo(7), now) shouldBe 1.0
        directoryRecency(daysAgo(7) - 1, now) shouldBe 0.75
        directoryRecency(daysAgo(30), now) shouldBe 0.75
        directoryRecency(daysAgo(30) - 1, now) shouldBe 0.5
        directoryRecency(daysAgo(90), now) shouldBe 0.5
        directoryRecency(daysAgo(90) - 1, now) shouldBe 0.25
    }

    "active members help even with an absent owner, with a cap and no duplicate owner" {
        val owner = UUID.randomUUID()
        val members = (1..12).map { UUID.randomUUID() }.toSet()
        val active = members.associateWith { 1.0 }
        directoryActivity(owner, members, emptyMap()) shouldBe 1.0
        directoryActivity(owner, setOf(owner), mapOf(owner to 1.0)) shouldBe 1.0
        directoryActivity(owner, setOf(members.first()), active) shouldBe 1.0
        directoryActivity(owner, setOf(owner, members.first()), active + (owner to 1.0)) shouldBe 1.05
        directoryActivity(owner, members, active) shouldBe 1.25
    }

    "size, activity and progression all matter without any owner-specific override" {
        (directoryScore(9_663, 8) > directoryScore(9_663, 7)) shouldBe true
        (directoryScore(9_663, 8) > directoryScore(9_662, 8)) shouldBe true
        (directoryScore(150) > directoryScore(30_000, 8, 0.25)) shouldBe true
        directoryScore(-1) shouldBe 0.0
    }
})
