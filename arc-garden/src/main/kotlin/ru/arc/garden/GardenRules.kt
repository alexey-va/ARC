package ru.arc.garden

import kotlin.random.Random

/** Points are growth progress. Several points can share a single furniture model. */
internal class GardenRule(
    val id: String,
    stages: IntArray,
    val fruits: IntRange,
    regrows: Boolean = false,
) {
    val seed = if (id == "apple") "APPLE" else "customcrops:${id}_seeds"
    val max = stages.last()
    val repeat = if (regrows) stages[1] else null
    private val models = List(max + 1) { point ->
        "customcrops:${id}_stage_${stages.indexOfLast { it <= point } + 1}"
    }

    fun valid(point: Int) = point in 0..max || golden(point)
    fun mature(point: Int) = point == max || golden(point)
    fun model(point: Int) = if (golden(point)) "customcrops:tomato_stage_golden" else models[point]
    private fun golden(point: Int) = point == GOLDEN_TOMATO && id == "tomato"
}

internal data class GardenDrop(val itemId: String, val amount: Int = 1)

private const val GOLDEN_TOMATO = 99
private val baseQuality = GardenQuality(17, 2, 1)

internal class GardenQuality(plain: Int, silver: Int, gold: Int) {
    private val total = (plain + silver + gold).toDouble()
    private val plainLimit = plain / total
    private val silverLimit = (plain + silver) / total

    fun suffix(roll: Double) = when {
        roll < plainLimit -> ""
        roll < silverLimit -> "_silver_star"
        else -> "_golden_star"
    }
}

internal enum class GardenFertilizer(
    val icon: String,
    val times: Int,
    val beforePlant: Boolean,
    val quality: GardenQuality = baseQuality,
    val retainsWater: Boolean = false,
    val growth: List<Pair<Int, Double>> = emptyList(),
    val yieldBonus: List<Pair<Int, Double>> = emptyList(),
    val variation: Double = 0.0,
) {
    QUALITY_1("\uB006", 28, true, quality = GardenQuality(7, 2, 1)),
    QUALITY_2("\uB007", 28, true, quality = GardenQuality(11, 6, 3)),
    QUALITY_3("\uB008", 28, true, quality = GardenQuality(2, 2, 1)),
    // All three grades prevented the entire loss in 3.6.59, despite the unused 10/20/30% settings.
    SOIL_RETAIN_1("\uB009", 28, false, retainsWater = true),
    SOIL_RETAIN_2("\uB00A", 28, false, retainsWater = true),
    SOIL_RETAIN_3("\uB00B", 28, false, retainsWater = true),
    SPEED_GROW_1("\uB00C", 14, true, growth = listOf(1 to .5)),
    SPEED_GROW_2("\uB00D", 14, true, growth = listOf(2 to .1, 1 to .7)),
    SPEED_GROW_3("\uB00E", 14, true, growth = listOf(3 to .1, 2 to .4, 1 to .8)),
    YIELD_INCREASE_1("\uB00F", 14, true, yieldBonus = listOf(3 to .1, 2 to .4, 1 to .8)),
    YIELD_INCREASE_2("\uB010", 14, true, yieldBonus = listOf(3 to .2, 2 to .6, 1 to 1.0)),
    YIELD_INCREASE_3("\uB011", 14, true, yieldBonus = listOf(3 to .4, 2 to 1.0)),
    VARIATION_1("\uB012", 14, false, variation = .02),
    VARIATION_2("\uB013", 14, false, variation = .04),
    VARIATION_3("\uB014", 14, false, variation = .08);

    val id = name.lowercase()
    val itemId = "customcrops:$id"
}

internal object GardenRules {
    const val MAX_WATER = 5

    private val quick = intArrayOf(0, 1, 2, 3)
    private val middle = intArrayOf(0, 1, 3, 5)
    private val tall = intArrayOf(0, 1, 3, 4, 6, 8)
    private val perennial = intArrayOf(0, 2, 5, 8)
    val crops = listOf(
        GardenRule("cabbage", quick, 1..1),
        GardenRule("chinese_cabbage", quick, 1..1),
        GardenRule("corn", quick, 1..1),
        GardenRule("pineapple", quick, 1..1),
        GardenRule("eggplant", quick, 1..2),
        GardenRule("garlic", quick, 1..2),
        GardenRule("hop", quick, 1..2),
        GardenRule("pepper", intArrayOf(0, 1, 2, 3, 5), 1..2),
        GardenRule("tomato", middle, 1..2),
        GardenRule("apple", tall, 2..3),
        GardenRule("grape", tall, 2..3),
        GardenRule("pitaya", tall, 2..3),
        GardenRule("strawberry", middle, 1..1, regrows = true),
        GardenRule("blueberry", perennial, 1..1, regrows = true),
        GardenRule("cherry", perennial, 1..1, regrows = true),
    ).associateBy { it.id }
    val bySeed = crops.values.associateBy { it.seed }
    val fertilizers = GardenFertilizer.entries.associateBy { it.id }
    val byFertilizerItem = GardenFertilizer.entries.associateBy { it.itemId }

    private fun GardenBed.active() = if (uses > 0) fertilizers[fertilizer] else null

    // Each tier gets a fresh roll, stopping at the first successful bonus.
    private fun List<Pair<Int, Double>>.roll(random: Random) =
        firstOrNull { (_, chance) -> random.nextDouble() < chance }?.first ?: 0

    /** Preview one growth step. The caller commits the point after replacing the model. */
    fun grow(bed: GardenBed, random: Random = Random.Default): Int {
        val plant = bed.plant ?: return 0
        val rule = crops[plant.id] ?: return plant.point
        if (bed.water <= 0 || plant.point !in 0 until rule.max) return plant.point
        val fertilizer = bed.active()
        val next = (plant.point + 1 + (fertilizer?.growth?.roll(random) ?: 0)).coerceAtMost(rule.max)
        if (plant.id == "tomato" && next == rule.max && random.nextDouble() < .01 + (fertilizer?.variation ?: 0.0)) {
            return GOLDEN_TOMATO
        }
        return next
    }

    /** Every third growth interval. Rain replaces evaporation. Even an empty bed ages its fertilizer. */
    fun tickPot(bed: GardenBed, raining: Boolean) {
        if (raining) bed.water = (bed.water + 1).coerceAtMost(MAX_WATER)
        else if (bed.active()?.retainsWater != true) bed.water = (bed.water - 1).coerceAtLeast(0)
        if (bed.fertilizer != null && --bed.uses <= 0) {
            bed.uses = 0
            bed.fertilizer = null
        }
    }

    /** A regrowing harvest takes only the fruit. Shears have a separate, seed-only path. */
    fun drops(bed: GardenBed, regrow: Boolean, random: Random = Random.Default): List<GardenDrop> {
        val plant = bed.plant ?: return emptyList()
        val rule = crops[plant.id] ?: return emptyList()
        if (!rule.mature(plant.point) || (regrow && rule.repeat == null)) return emptyList()
        if (plant.point == GOLDEN_TOMATO) return listOf(GardenDrop(rule.seed), GardenDrop("customcrops:golden_tomato"))

        val fertilizer = bed.active()
        val amount = rule.fruits.random(random) + (fertilizer?.yieldBonus?.roll(random) ?: 0)
        if (plant.id == "apple") return listOf(GardenDrop("APPLE", amount))
        val quality = fertilizer?.quality ?: baseQuality
        return buildList {
            if (!regrow) add(GardenDrop(rule.seed))
            repeat(amount) {
                add(GardenDrop("customcrops:${plant.id}${quality.suffix(random.nextDouble())}"))
            }
        }
    }
}
