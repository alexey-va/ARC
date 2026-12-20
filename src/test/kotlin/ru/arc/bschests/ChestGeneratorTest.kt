package ru.arc.bschests

import io.kotest.matchers.collections.shouldHaveSize
import io.kotest.matchers.shouldBe
import io.mockk.every
import io.mockk.mockk
import org.bukkit.Material
import org.bukkit.entity.Player
import org.bukkit.inventory.ItemStack
import org.bukkit.configuration.file.YamlConfiguration
import ru.arc.KotestTestBase
import ru.arc.config.Config
import ru.arc.treasure.core.Treasure
import ru.arc.treasure.core.TreasurePool
import ru.arc.treasure.core.TreasureStackFactory
import ru.arc.treasure.core.AeKind
import ru.arc.treasure.core.AeNativeItems
import java.io.File
import java.util.UUID

class ChestGeneratorTest :
    KotestTestBase({
        describe("personal chest physical rewards") {
            it("loads every shipped acquisition pool through the native parser without losing rewards") {
                for (id in listOf("structures_common", "structures_special", "structures_supplies", "structures_scout", "structures_hunter", "structures_relic", "enchant_supply", "enchant_boss_supply")) {
                    val yaml = YamlConfiguration.loadConfiguration(File("src/main/resources/treasures/$id.yml"))
                    // MockBukkit aborts unsupported legacy deserialization; a shipped pool must fail visibly instead of skipping.
                    val pool = runCatching { requireNotNull(TreasurePool.fromMap(yaml.getValues(false))) }
                        .getOrElse { throw AssertionError("Invalid shipped pool $id", it) }
                    pool.id shouldBe id
                    pool.treasures.size shouldBe yaml.getMapList("treasures").size
                    pool.treasures.sumOf { it.weight } shouldBe 100
                    pool.treasures.forEach { treasure ->
                        when (treasure) {
                            is Treasure.Item -> {
                                treasure.stack.type.isAir shouldBe false
                                (treasure.max <= treasure.stack.maxStackSize) shouldBe true
                            }
                            is Treasure.Ae -> if (treasure.kind == AeKind.RANDOM_BOOK) {
                                treasure.maxLevel shouldBe 1
                            } else AeNativeItems.supports(treasure) shouldBe true
                            is Treasure.Preset -> (treasure.preset in setOf("potion_token", "enchant_token")) shouldBe true
                            else -> error("Unexpected non-physical reward in $id")
                        }
                    }
                }
            }

            it("uses the canonical chest rank for all four worlds and keeps custom pools separate") {
                val settings = tierSettings()
                val observed = (0L..99L).map { slot -> settings.tierFor("mining", "generic_bs", UUID(0, slot))?.id }
                observed shouldBe List(70) { "scout" } + List(25) { "hunter" } + List(5) { "relic" }
                val id = UUID(0, 95)
                for (world in settings.tierWorlds) for (alias in listOf("generic_bs", "default", null, "structures_common")) {
                    settings.tierFor(world, alias, id)?.id shouldBe "relic"
                }
                settings.tierFor("vanilla", "generic_bs", id) shouldBe null
                settings.tierFor("mining", "custom_pool", id) shouldBe null
                settings.tierFor("mining", "generic_bs", UUID(0, Int.MIN_VALUE.toLong() and 0xffffffffL))?.id shouldBe "scout"
                runCatching { tierSettings(badWeight = true) }.isFailure shouldBe true
            }

            it("always gives exactly one rank reward and the inclusive supply range without another bonus") {
                val settings = tierSettings()
                for (tier in settings.tiers) for (upper in listOf(false, true)) {
                    val generator = ChestGenerator(
                        settings = settings,
                        poolProvider = { id ->
                            val item = when (id) {
                                "structures_supplies" -> Material.COOKED_BEEF
                                "structures_${tier.id}" -> Material.DIAMOND
                                else -> error("Unexpected pool $id")
                            }
                            TreasurePool(id, listOf(Treasure.Item(ItemStack(item))))
                        },
                        nextInt = { if (upper) it - 1 else 0 },
                        nextDouble = { error("Tier rewards do not use the legacy bonus chance") },
                    )
                    val loot = generator.generate(mockk<Player>(relaxed = true), "generic_bs", tier)
                    loot.count { it?.type == Material.DIAMOND } shouldBe 1
                    loot.count { it?.type == Material.COOKED_BEEF } shouldBe if (upper) tier.maxRolls else tier.minRolls
                }
            }

            it("maps a missing legacy pool name to configured common loot and rolls the configured count") {
                val settings = chestTestConfig(minRolls = 3, maxRolls = 3, bonusChance = 0.0)
                val requestedPools = mutableListOf<String>()
                val pool = itemPool("structures_common")
                val generator = ChestGenerator(
                    settings = settings,
                    poolProvider = { id -> requestedPools += id; pool.takeIf { id == "structures_common" } },
                    nextInt = { 0 },
                )

                val result = generator.generate(mockk<Player>(relaxed = true), null)

                requestedPools shouldBe listOf("structures_common")
                result shouldHaveSize 3
                result.all { it?.type == Material.STONE } shouldBe true
            }

            it("preserves the generic_bs alias and adds at most one independently rolled bonus") {
                val settings = chestTestConfig(minRolls = 3, maxRolls = 5, bonusChance = 1.0)
                val requestedPools = mutableListOf<String>()
                val generator = ChestGenerator(
                    settings = settings,
                    stackFactory = TreasureStackFactory(nextInt = { 0 }),
                    poolProvider = { id -> requestedPools += id; itemPool(id) },
                    nextInt = { bound -> bound - 1 },
                    nextDouble = { 0.0 },
                )

                val result = generator.generate(mockk<Player>(relaxed = true), "generic_bs")

                requestedPools shouldBe listOf("structures_common", "structures_special")
                result shouldHaveSize 6
            }

            it("fails the whole materialization when a selected entry has a non-physical effect") {
                val generator = ChestGenerator(
                    settings = chestTestConfig(minRolls = 1, maxRolls = 1, bonusChance = 0.0),
                    poolProvider = { TreasurePool(it, listOf(Treasure.Command(listOf("say no")))) },
                    nextInt = { 0 },
                )

                runCatching { generator.generate(mockk<Player>(relaxed = true), "custom_pool") }
                    .exceptionOrNull()?.message shouldBe "Command treasure cannot be placed in a physical chest pool"
            }
        }
    }) {
}

private fun chestTestConfig(minRolls: Int, maxRolls: Int, bonusChance: Double) =
    PersonalLootPoolSettings("structures_common", minRolls, maxRolls, "structures_special", bonusChance)

private fun tierSettings(badWeight: Boolean = false): PersonalLootPoolSettings {
    val config = mockk<Config>()
    every { config.stringList("loot.tier-worlds") } returns listOf("mining", "vanilla_nether", "survival_nether", "world_the_end")
    every { config.string(any(), any()) } answers { secondArg<String>() }
    every { config.integer(any(), any()) } answers { secondArg<Int>() }
    every { config.double(any(), any()) } answers { secondArg<Double>() }
    if (badWeight) every { config.integer("loot.tiers.relic.weight", 5) } returns 6
    return PersonalLootPoolSettings.read(config)
}

private fun itemPool(id: String): TreasurePool =
    TreasurePool(id, listOf(Treasure.Item(ItemStack(Material.STONE))))
