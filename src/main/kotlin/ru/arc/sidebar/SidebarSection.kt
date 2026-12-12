package ru.arc.sidebar

import ru.arc.paper.api.ArcSidebarFrame

/** One layout; each section's visibility is stored in network-wide player metadata. */
internal enum class SidebarSection(val id: String, val group: Int, val priority: Int, val defaultEnabled: Boolean = true) {
    RANK("rank", 0, 80),
    RANK_PROGRESS("rank-progress", 0, 40, false),
    BALANCE("balance", 1, 70),
    LOCATION("location", 2, 60),
    COORDINATES("coordinates", 2, 90, false),
    QUESTS("quests", 3, 100),
    REWARDS("rewards", 3, 10),
    ACTIVITY("activity", 4, 110, false),
    PROFESSION("profession", 5, 30, false),
    SKILLS("skills", 6, 20, false),
    FOOTER("footer", 7, 0);

    val metaKey: String
        get() = if (this == REWARDS) SidebarQuestRewards.META_KEY else "arc-scoreboard-$id"

    fun enabled(value: String?): Boolean = when {
        value.equals("true", ignoreCase = true) -> true
        value.equals("false", ignoreCase = true) -> false
        else -> defaultEnabled
    }
}

internal fun sidebarEnabled(hasPermission: (String) -> Boolean): Boolean =
    (1..20).any { hasPermission(if (it == 1) "tab.scoreboard" else "tab.scoreboard$it") }

/** Keep complete sections within the protocol budget; trim auxiliary sections first. */
internal fun <T> composeSidebarSections(
    enabled: (SidebarSection) -> Boolean,
    lines: (SidebarSection) -> List<T>,
    separator: T,
    isBlank: (T) -> Boolean,
): List<T> {
    val sections = SidebarSection.entries.filter(enabled).associateWith { section ->
        lines(section).dropWhile(isBlank).dropLastWhile(isBlank)
    }.filterValues(List<T>::isNotEmpty).toMutableMap()
    fun join(): List<T> {
        if (SidebarSection.QUESTS !in sections) sections.remove(SidebarSection.REWARDS)
        return sections.entries.groupBy { it.key.group }.values.fold(emptyList()) { rows, group ->
            rows + (if (rows.isEmpty()) emptyList() else listOf(separator)) + group.flatMap { it.value }
        }
    }
    var rows = join()
    while (rows.size > ArcSidebarFrame.MAX_ROWS) {
        // A separate wallet must not displace a section that fit before, even with no footer.
        if (rows.size == ArcSidebarFrame.MAX_ROWS + 1 && SidebarSection.BALANCE in sections &&
            sections.keys.first().group == SidebarSection.RANK.group
        ) {
            val lastGap = rows.lastIndexOf(separator)
            if (lastGap > rows.indexOf(separator)) return rows.toMutableList().apply { removeAt(lastGap) }
        }
        sections.remove(sections.keys.minBy(SidebarSection::priority))
        rows = join()
    }
    return rows
}
