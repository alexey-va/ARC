package ru.arc.bschests

import org.bukkit.entity.Player
import ru.arc.config.Config
import ru.arc.network.repos.ItemList
import ru.arc.treasure.core.TreasurePool
import ru.arc.treasure.core.TreasureStackFactory
import ru.arc.treasure.core.Treasures
import java.util.Locale
import java.util.UUID
import java.util.concurrent.ThreadLocalRandom

internal data class PersonalLootTier(
    val id: String,
    val weight: Int,
    val minRolls: Int,
    val maxRolls: Int,
    val commonPool: String,
    val rewardPool: String,
)

internal data class PersonalLootPoolSettings(
    val commonPool: String,
    val minRolls: Int,
    val maxRolls: Int,
    val bonusPool: String,
    val bonusChance: Double,
    val tiers: List<PersonalLootTier> = emptyList(),
    val tierWorlds: Set<String> = emptySet(),
) {
    fun poolFor(marker: String?): String =
        when (val pool = marker.orEmpty().trim().lowercase(Locale.ROOT)) {
            "", "default", "generic_bs" -> commonPool
            else -> pool
        }

    /** Only the canonical chest determines rank. Player, opening order and RNG never enter this choice. */
    fun tierFor(world: String, marker: String?, canonical: UUID): PersonalLootTier? {
        if (world !in tierWorlds || poolFor(marker) != commonPool) return null
        var position = Math.floorMod(canonical.hashCode(), 100)
        return tiers.first { tier ->
            position -= tier.weight
            position < 0
        }
    }

    companion object {
        fun read(config: Config): PersonalLootPoolSettings {
            fun pool(path: String, default: String) = config.string("loot.$path", default).trim().lowercase(Locale.ROOT)
            val worlds = config.stringList("loot.tier-worlds").map(String::trim).filter(String::isNotEmpty).toSet()
            fun tier(id: String, weight: Int, rolls: Int) = PersonalLootTier(
                id,
                config.integer("loot.tiers.$id.weight", weight),
                config.integer("loot.tiers.$id.min-rolls", rolls),
                config.integer("loot.tiers.$id.max-rolls", rolls + 1),
                pool("supplies-pool", "structures_supplies"),
                pool("tiers.$id.reward-pool", "structures_$id"),
            )
            val tiers = if (worlds.isEmpty()) emptyList() else listOf(
                tier("scout", 70, 3), tier("hunter", 25, 4), tier("relic", 5, 5),
            ).also { values ->
                require(values.all { it.weight in 1..98 } && values.sumOf { it.weight } == 100) {
                    "personalloot.yml loot.tiers needs three positive weights totaling 100"
                }
                for (value in values) {
                    require(value.minRolls in 1..49 && value.maxRolls in value.minRolls..49 &&
                        value.commonPool.isNotBlank() && value.rewardPool.isNotBlank()) {
                        "Invalid personal loot tier ${value.id}: expected 1–49 supply rolls and two named pools"
                    }
                }
            }
            return PersonalLootPoolSettings(
                pool("common-pool", "structures_common"), config.integer("loot.min-rolls", 3),
                config.integer("loot.max-rolls", 5), pool("bonus-pool", "structures_special"),
                config.double("loot.bonus-chance", 0.10), tiers, worlds,
            )
        }
    }
}

/** Rolls a bounded physical reward list from native weighted treasure pools. */
internal class ChestGenerator(
    val settings: PersonalLootPoolSettings,
    private val stackFactory: TreasureStackFactory = TreasureStackFactory(),
    private val poolProvider: (String) -> TreasurePool? = Treasures::getPool,
    private val nextInt: (Int) -> Int = { bound -> ThreadLocalRandom.current().nextInt(bound) },
    private val nextDouble: () -> Double = { ThreadLocalRandom.current().nextDouble() },
) {
    fun generate(player: Player, poolName: String?, tier: PersonalLootTier? = null): ItemList {
        val selectedPoolId = tier?.commonPool ?: settings.poolFor(poolName)
        require(selectedPoolId.isNotBlank()) { "Personal-loot common pool is empty" }
        val pool = poolProvider(selectedPoolId)
            ?: throw IllegalArgumentException("Personal-loot treasure pool not found: $selectedPoolId")

        val minRolls = tier?.minRolls ?: settings.minRolls
        val maxRolls = tier?.maxRolls ?: settings.maxRolls
        require(minRolls in 1..MAX_ROLLS && maxRolls in minRolls..MAX_ROLLS) {
            "Personal-loot roll range must be between 1 and $MAX_ROLLS"
        }
        val bonusChance = if (tier == null) settings.bonusChance else 1.0
        require(bonusChance.isFinite() && bonusChance in 0.0..1.0) {
            "Personal-loot bonus chance must be between 0 and 1"
        }
        val bonusPoolId = tier?.rewardPool ?: settings.bonusPool
        require(bonusChance == 0.0 || bonusPoolId.isNotEmpty()) { "Personal-loot bonus pool is empty" }

        val contents = ArrayList<org.bukkit.inventory.ItemStack>(MAX_STACKS)
        repeat(rollInclusive(minRolls, maxRolls)) {
            val treasure = pool.random()
                ?: throw IllegalStateException("Personal-loot treasure pool is empty: $selectedPoolId")
            contents += stackFactory.createFromPool(treasure, player, selectedPoolId)
            require(contents.size <= MAX_STACKS) { "Personal-loot exceeded the $MAX_STACKS-stack chest limit" }
        }

        if (tier != null || bonusChance > 0.0 && nextDouble().also { require(it.isFinite() && it in 0.0..<1.0) } < bonusChance) {
            val bonusPool = poolProvider(bonusPoolId)
                ?: throw IllegalArgumentException("Personal-loot bonus pool not found: $bonusPoolId")
            val bonusTreasure = bonusPool.random()
                ?: throw IllegalStateException("Personal-loot bonus pool is empty: $bonusPoolId")
            contents += stackFactory.createFromPool(bonusTreasure, player, bonusPoolId)
            require(contents.size <= MAX_STACKS) { "Personal-loot exceeded the $MAX_STACKS-stack chest limit" }
        }

        require(contents.isNotEmpty()) { "Personal-loot generation produced no items" }
        contents.shuffle()
        return ItemList().apply { addAll(contents) }
    }

    private fun rollInclusive(min: Int, max: Int): Int {
        if (min == max) return min
        val span = max - min + 1
        val offset = nextInt(span)
        require(offset in 0 until span) { "Random selector returned an out-of-range roll count" }
        return min + offset
    }

    private companion object {
        const val MAX_ROLLS = 50
        const val MAX_STACKS = 50
    }
}
