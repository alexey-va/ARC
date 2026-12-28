package ru.arc.helpcenter

import io.kotest.matchers.shouldBe
import org.junit.jupiter.api.Test

class PylonSharedCatalogTest {
    private val catalog = PylonSharedCatalog(pylonDescriptions())
    private val baking = catalog.entries.getValue("pylon:baking")
    private val second = catalog.entries.getValue("pylon:showing_off")
    private val original = PylonProgress(5, emptySet())

    @Test
    fun `first visit is a bilingual preview with no fabricated progress`() {
        val preview = catalog.snapshot(null)
        preview.remote shouldBe true
        preview.initialized shouldBe false
        preview.researches.size shouldBe 72
        preview.researches.flatMap { it.items }.distinctBy { it.id }.size shouldBe 317
        searchPylon(preview, PylonFilter.ALL, "Dough").first().item?.name shouldBe "Тесто"
        searchPylon(preview, PylonFilter.ALL, "Тесто").first().research shouldBe baking
        val powder = searchPylon(preview, PylonFilter.ALL, "Sulfur Powder").single()
        powder.item?.id shouldBe "pylon:sulfur_powder"
        powder.research.id shouldBe "pylon:smelting_2"
        powder.research.cost shouldBe 20L
        searchPylon(preview, PylonFilter.ALL, "Серный порошок").single() shouldBe powder
        val zero = catalog.snapshot(PylonProgress(0, setOf(baking.id)))
        zero.initialized shouldBe true
        searchPylon(zero, PylonFilter.LEARNED, "").single().research.name shouldBe "Выпечка"
    }

    @Test
    fun `compact labels fit each half row and lead back to the original article`() {
        val snapshot = catalog.snapshot(null)
        val book = PylonRecipeBook.bundled
        val techs = snapshot.researches
        val items = techs.flatMap { it.items } + book.basicItems("")
        val fluids = book.fluidItems("")
        val technologies = techs.map { "tech/${it.id}" to it.name }
        listOf(technologies, items.map { it.id to it.name }, fluids.map { it.id to it.name }).forEach { group ->
            val captions = group.map { (id, name) ->
                val label = PylonArt.listName(id, name)
                check(!label.contains('…') && PylonArt.width(label) <= PylonArt.NAME_WIDTH) { "$id → $label" }
                label
            }
            captions.distinct().size shouldBe group.size
        }
        val tape = techs.single { it.id == "pylon:tape_measure" }
        val label = PylonArt.listName("tech/${tape.id}", tape.name)
        label shouldBe "Измерение длины"
        searchPylon(snapshot, PylonFilter.ALL, label).any { it.research.id == tape.id } shouldBe true
        PylonNames.short("tech/${tape.id}", "Совсем другая технология") shouldBe null
        for (item in items + fluids) {
            val text = PylonArt.listName(item.id, item.name)
            item.matchesPylon(normalizePylon(text)) shouldBe true
        }
    }

    @Test
    fun `transfer restores each recipe once and an old delivery cannot refill the balance`() {
        var profile = original
        profile.purchase(baking, 2) { profile = it } shouldBe PylonLearnResult.LEARNED
        profile.purchase(baking, 2) { error("charged twice") } shouldBe PylonLearnResult.ALREADY_LEARNED
        val transferred = requireNotNull(catalog.decode(catalog.encode(profile)))
        transferred.points shouldBe 3L
        transferred.learned shouldBe setOf(baking.id)
        transferred.pending shouldBe setOf(baking.id)
        val debits = mutableListOf<Pair<String, Long>>()
        settlePylonPurchases(transferred, catalog.snapshot(original)) { id, cost ->
            debits += id to cost
            PylonLearnResult.LEARNED
        } shouldBe true
        debits shouldBe listOf(baking.id to 2L)
        val after = catalog.snapshot(profile.copy(points = 8))
        settlePylonPurchases(transferred, after) { _, _ -> error("charged after replay") } shouldBe true
        PylonProgress.from(after) shouldBe PylonProgress(8, setOf(baking.id))
    }

    @Test
    fun `partial delivery only charges outstanding studies and rejects a conflicting native change`() {
        val all = setOf(baking.id, second.id)
        val profile = PylonProgress(1, all, all)
        val partial = catalog.snapshot(PylonProgress(3, setOf(baking.id)))
        settlePylonPurchases(profile, partial) { id, cost ->
            (id to cost) shouldBe (second.id to 2L)
            PylonLearnResult.LEARNED
        } shouldBe true
        for (balance in listOf(0L, 2L, 4L, Long.MAX_VALUE)) {
            settlePylonPurchases(profile, partial.copy(points = balance)) { _, _ -> error("stale purchase") } shouldBe false
        }
        settlePylonPurchases(profile, partial) { _, _ -> PylonLearnResult.UNAVAILABLE } shouldBe false
    }

    @Test
    fun `fresh native state wins over unspent old snapshots even after a reset`() {
        val stale = PylonProgress(800, setOf(baking.id))
        val current = catalog.snapshot(PylonProgress(0, emptySet()))
        settlePylonPurchases(stale, current) { _, _ -> error("restored a revoked study") } shouldBe true
        PylonProgress.from(current) shouldBe PylonProgress(0, emptySet())
        original.purchase(baking, 1) { error("price mismatch") } shouldBe PylonLearnResult.CHANGED
        original.purchase(baking, -1) { error("negative price") } shouldBe PylonLearnResult.CHANGED
        original.copy(points = 1).purchase(baking, 2) { error("insufficient") } shouldBe PylonLearnResult.INSUFFICIENT
    }

    @Test
    fun `Spawn can browse a new catalogue while only Survival can refresh older progress`() {
        val paid = PylonProgress(3, setOf(baking.id), setOf(baking.id))
        val current = catalog.encode(paid)
        val older = current.replaceRange(2, 66, "b".repeat(64)).replace(baking.id, "pylon:retired")
        val preview = checkNotNull(catalog.spawnSnapshot(older))
        preview shouldBe catalog.spawnSnapshot(null)
        preview.needsProfile shouldBe true
        preview.researches.any { it.learned } shouldBe false
        searchPylon(preview, PylonFilter.ALL, "Sulfur Powder").single().item?.id shouldBe "pylon:sulfur_powder"
        catalog.decode(older) shouldBe null
        catalog.spawnSnapshot(current) shouldBe catalog.snapshot(paid)
        catalog.spawnSnapshot(older.replace("pylon:retired", "invalid")) shouldBe null
        catalog.spawnSnapshot(older.replaceFirst("1|", "2|")) shouldBe null
    }

    @Test
    fun `only the authority can rebase a previous edition without replaying old prices`() {
        val pending = PylonProgress(3, setOf(baking.id), setOf(baking.id))
        val live = catalog.encode(pending)
        val old = live.replaceRange(2, 66, "a".repeat(64)).replace(baking.id, "pylon:removed")
        catalog.decode(old) shouldBe null
        catalog.superseded(old)?.pending shouldBe setOf("pylon:removed")
        catalog.superseded(live) shouldBe null
        catalog.superseded(old.replace("pylon:removed", "not-an-id")) shouldBe null
        catalog.superseded(old.replaceFirst("1|", "2|")) shouldBe null
    }

    @Test
    fun `changed registry entries and malformed or future payloads fail closed`() {
        val full = catalog.snapshot(original)
        catalog.matches(full) shouldBe true
        catalog.matches(full.copy(researches = full.researches.reversed())) shouldBe true
        for (replacement in listOf(baking.copy(cost = 0), baking.copy(items = baking.items.take(1)), baking.copy(id = "pylon:removed"))) {
            catalog.matches(full.copy(researches = full.researches.map { if (it.id == baking.id) replacement else it })) shouldBe false
        }
        for (point in listOf(Long.MIN_VALUE, -1L, 0L, Long.MAX_VALUE)) {
            val p = original.copy(points = point)
            catalog.decode(catalog.encode(p)) shouldBe p
        }
        val value = catalog.encode(original)
        for (bad in listOf("", "2" + value.drop(1), value + "pylon:baking", value + "|", value + "x".repeat(16_384),
            value.replace("|5|", "|x|"), value.dropLast(1) + "pylon:not_real|",
            value.dropLast(1) + "pylon:baking,pylon:baking|", value.replaceRange(2, 5, "xyz"))) {
            catalog.decode(bad) shouldBe null
            catalog.spawnSnapshot(bad) shouldBe null
        }
    }
}
