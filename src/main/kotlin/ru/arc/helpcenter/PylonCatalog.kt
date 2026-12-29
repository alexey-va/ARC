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
        if (PylonNames.matches("tech/${research.id}", research.name, needle, research.originalName) &&
            items.none { it.name == research.name }) {
            add(PylonHit(research))
        }
        items.forEach { add(PylonHit(research, it)) }
    }
}

internal fun normalizePylon(value: String) = value.lowercase().replace('ё', 'е')
internal fun PylonItem.matchesPylon(needle: String) = PylonNames.matches(id, name, needle, originalName)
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

/** Only text and ordering are editorial. Never grant a bundled unlock or trust a bundled price. */
internal data class PylonGroup(val id: String, val name: String, val icon: String)

internal object PylonGuide {
    private data class Chapter(val group: PylonGroup, val purpose: String)
    private val other = PylonGroup("other", "Другие", "book")
    private val icons = mapOf(
        "home" to "pylon:watering_can", "metals" to "pylon:bronze_ingot",
        "workshop" to "pylon:research_pack_2", "machines" to "pylon:diesel_refueling_station",
        "fluids" to "pylon:portable_fluid_tank_copper", "cargo" to "pylon:wooden_silo",
        "gear" to "pylon:steel_sword", "magic" to "pylon:shimmer_dust_1",
    )
    private val chapters = requireNotNull(javaClass.getResourceAsStream("/pylon/research-guide.tsv"))
        .bufferedReader(Charsets.UTF_8).useLines { rows ->
            rows.associate {
                val (id, group, title, purpose) = it.split('\t')
                id to Chapter(PylonGroup(group, title, icons.getValue(group)), purpose)
            }
        }

    fun purpose(research: PylonResearch) = chapters[research.id]?.purpose

    fun groups(researches: List<PylonResearch>): Map<PylonGroup, List<PylonResearch>> {
        val live = researches.associateBy { it.id }
        val ordered = chapters.keys.mapNotNull(live::get) + researches.filterNot { it.id in chapters }
        return ordered.groupBy { chapters[it.id]?.group ?: other }
    }
}
