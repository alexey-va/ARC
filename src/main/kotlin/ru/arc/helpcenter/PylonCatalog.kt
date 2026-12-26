package ru.arc.helpcenter

internal enum class PylonFilter { ALL, AVAILABLE, LEARNED }
internal data class PylonHit(val research: PylonResearch, val item: PylonItem? = null)

internal fun searchPylon(snapshot: PylonSnapshot, filter: PylonFilter, query: String): List<PylonHit> = buildList {
    val needle = normalizePylon(query)
    for (research in snapshot.researches) {
        if (filter == PylonFilter.AVAILABLE && !research.canLearn(snapshot.points)) continue
        if (filter == PylonFilter.LEARNED && !research.learned) continue
        if (needle.isEmpty()) {
            add(PylonHit(research))
            continue
        }
        val items = research.items.filter { it.matchesPylon(needle) }
        // A same-named item already shows the price and links to the whole research.
        if ((needle in normalizePylon(research.name) || needle in normalizePylon(research.originalName)) && items.none { it.name == research.name }) {
            add(PylonHit(research))
        }
        items.forEach { add(PylonHit(research, it)) }
    }
}

internal fun normalizePylon(value: String) = value.lowercase().replace('ё', 'е')
internal fun PylonItem.matchesPylon(needle: String) = needle in normalizePylon(name) || needle in normalizePylon(originalName)
internal fun PylonResearch.canLearn(points: Long) = !learned && cost != null && cost in 0..points && items.isNotEmpty()

internal fun pylonItemUnit(count: Int) = when {
    count % 100 in 11..14 -> "предметов"
    count % 10 == 1 -> "предмет"
    count % 10 in 2..4 -> "предмета"
    else -> "предметов"
}

internal fun pylonPoints(count: Long): String {
    val unit = when {
        count % 100 in 11L..14L -> "очков"
        count % 10 == 1L -> "очко"
        count % 10 in 2L..4L -> "очка"
        else -> "очков"
    }
    return "$count $unit"
}
