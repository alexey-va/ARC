package ru.arc.enchanting

import io.kotest.assertions.throwables.shouldThrow
import io.kotest.core.spec.style.StringSpec
import io.kotest.matchers.shouldBe
import org.bukkit.GameMode
import org.bukkit.Material
import org.bukkit.block.data.Ageable
import org.bukkit.persistence.PersistentDataType
import ru.arc.paper.testing.MockBukkitTestRuntime

class EnchantmentFarmingLootTest : StringSpec({
    "farming settings accept disabled and legacy cooldowns while validating exclusive odds" {
        val worlds = mutableSetOf(" Survival ")
        val settings = EnchantmentFarmingLootSettings(true, worlds, setOf(Material.WHEAT), .01, 86_400, .0005)
        worlds.clear()
        settings.allowsWorld("SURVIVAL") shouldBe true
        settings.keyChancePercent shouldBe .0005
        settings.cooldownSeconds shouldBe 86_400L
        EnchantmentFarmingLootSettings(true, setOf("survival"), setOf(Material.WHEAT), .01, 0).cooldownSeconds shouldBe 0L
        shouldThrow<IllegalArgumentException> { EnchantmentFarmingLootSettings(true, setOf("survival"), setOf(Material.WHEAT), .01, -1) }
        shouldThrow<IllegalArgumentException> { EnchantmentFarmingLootSettings(true, setOf("survival"), setOf(Material.WHEAT), 100.0, 86_400, 1.0) }
    }

    "manual mature harvest reveals the exact box and a new harvest can immediately find another" {
        MockBukkitTestRuntime.open().use { paper ->
            EnchantmentFindFixture(paper).use { f ->
                f.mature(f.origin); f.mature(f.host)
                f.farming().use { farm ->
                    f.breakBlock(f.origin, farm::onBlockBreak)
                    f.items().size shouldBe 0
                    f.visualItems.single().isSimilar(f.box) shouldBe true
                    f.farmingClaim() shouldBe null
                    f.finds.isFind(f.host, EnchantmentFindSource.FARMING) shouldBe true
                    f.breakBlock(f.host, farm::onBlockBreak)
                    f.items().single().itemStack.type shouldBe Material.PAPER
                    f.mature(f.origin); f.mature(f.host)
                    f.breakBlock(f.origin, farm::onBlockBreak)
                    f.resolved.size shouldBe 2
                    f.breakBlock(f.host, farm::onBlockBreak)
                    f.items().size shouldBe 2
                    f.rolls shouldBe 2
                    f.farmingClaim() shouldBe null
                }
            }
        }
    }

    "growth itself immature harvest and a missing grown neighbour give no reward or reservation" {
        MockBukkitTestRuntime.open().use { paper ->
            EnchantmentFindFixture(paper).use { f ->
                f.mature(f.origin); f.mature(f.host)
                f.farming().use { farm ->
                    f.advance()
                    f.resolved.size shouldBe 0
                    f.origin.blockData = (f.origin.blockData as Ageable).apply { age = 1 }
                    f.breakBlock(f.origin, farm::onBlockBreak)
                    f.mature(f.origin)
                    f.host.blockData = (f.host.blockData as Ageable).apply { age = 1 }
                    f.breakBlock(f.origin, farm::onBlockBreak)
                    f.resolved.size shouldBe 0
                    f.farmingClaim() shouldBe null
                    f.items().size shouldBe 0
                }
            }
        }
    }

    "legacy future corrupt and unexpired cooldown markers are ignored and left untouched" {
        MockBukkitTestRuntime.open().use { paper ->
            EnchantmentFindFixture(paper).use { f ->
                f.farming().use { farm ->
                    for (timestamp in listOf(System.currentTimeMillis(), Long.MAX_VALUE, -1L)) {
                        f.host.chunk.persistentDataContainer.set(enchantmentFarmingChunkClaimKey, PersistentDataType.LONG, timestamp)
                        f.mature(f.origin); f.mature(f.host)
                        f.breakBlock(f.origin, farm::onBlockBreak)
                        f.finds.isFind(f.host, EnchantmentFindSource.FARMING) shouldBe true
                        f.breakBlock(f.host, farm::onBlockBreak)
                        f.farmingClaim() shouldBe timestamp
                    }
                    f.host.chunk.persistentDataContainer.set(enchantmentFarmingChunkClaimKey, PersistentDataType.STRING, "unknown")
                    f.mature(f.origin); f.mature(f.host)
                    f.breakBlock(f.origin, farm::onBlockBreak)
                    f.breakBlock(f.host, farm::onBlockBreak)
                    f.host.chunk.persistentDataContainer.get(enchantmentFarmingChunkClaimKey, PersistentDataType.STRING) shouldBe "unknown"
                    f.items().size shouldBe 4
                    f.rolls shouldBe 4
                }
            }
        }
    }

    "a key remains the exact native item with a second unclaimed key on another plant" {
        MockBukkitTestRuntime.open().use { paper ->
            EnchantmentFindFixture(paper).use { f ->
                f.mature(f.origin); f.mature(f.host)
                val settings = EnchantmentFarmingLootSettings(true, setOf("survival"), setOf(Material.WHEAT), 0.0, 86_400, 100.0)
                f.farming(settings).use { farm ->
                    f.breakBlock(f.origin, farm::onBlockBreak)
                    f.mature(f.origin)
                    val second = f.world.getBlockAt(f.origin.x - 1, f.origin.y, f.origin.z)
                    f.mature(second)
                    f.breakBlock(f.origin, farm::onBlockBreak)
                    f.resolved shouldBe listOf(EnchantmentFindReward.KEY, EnchantmentFindReward.KEY)
                    f.visualItems.size shouldBe 2
                    f.visualItems.all { it.isSimilar(f.key) } shouldBe true
                    f.farmingClaim() shouldBe null
                    f.breakBlock(f.host, farm::onBlockBreak)
                    f.items().single().itemStack.isSimilar(f.key) shouldBe true
                    f.finds.isFind(second, EnchantmentFindSource.FARMING) shouldBe true
                    f.breakBlock(second, farm::onBlockBreak)
                    f.items().size shouldBe 2
                    f.rolls shouldBe 2
                }
            }
        }
    }

    "crop props turn toward the harvested neighbour from cardinal and diagonal approaches" {
        for ((dx, dz) in listOf(1 to 0, -1 to 0, 0 to 1, 0 to -1, 1 to 1)) MockBukkitTestRuntime.open().use { paper ->
            EnchantmentFindFixture(paper).use { f ->
                f.host.type = Material.AIR
                f.mature(f.origin)
                val host = f.world.getBlockAt(f.origin.x + dx, f.origin.y, f.origin.z + dz)
                f.mature(host)
                f.farming().use { farm ->
                    f.breakBlock(f.origin, farm::onBlockBreak)
                    val location = f.visualLocations.single()
                    val towardHarvest = (location.x - host.x - .5) * -dx + (location.z - host.z - .5) * -dz
                    (towardHarvest > .09) shouldBe true
                    f.finds.isFind(host, EnchantmentFindSource.FARMING) shouldBe true
                }
            }
        }
    }

    "named farming odds work with a zero base and still require maturity for repeated finds" {
        for (chances in listOf(EnchantmentFindChances(100.0, 0.0), EnchantmentFindChances(0.0, 100.0))) {
            MockBukkitTestRuntime.open().use { paper ->
                EnchantmentFindFixture(paper).use { f ->
                    f.mature(f.origin); f.mature(f.host)
                    f.farming(EnchantmentFarmingLootSettings(true, setOf("survival"), setOf(Material.WHEAT), 0.0, 86_400, 0.0,
                        mapOf("AnotherPlayer" to chances))).use { farm ->
                        f.breakBlock(f.origin, farm::onBlockBreak)
                    }
                    f.rolls shouldBe 0
                    f.resolved.size shouldBe 0
                    f.mature(f.origin)
                    f.farming(EnchantmentFarmingLootSettings(true, setOf("survival"), setOf(Material.WHEAT), 0.0, 86_400, 0.0,
                        mapOf("fInDeR" to chances))).use { farm ->
                        f.origin.blockData = (f.origin.blockData as Ageable).apply { age = 1 }
                        f.breakBlock(f.origin, farm::onBlockBreak)
                        f.rolls shouldBe 0
                        f.mature(f.origin)
                        f.breakBlock(f.origin, farm::onBlockBreak)
                        val reward = if (chances.chancePercent == 100.0) EnchantmentFindReward.LOOTBOX else EnchantmentFindReward.KEY
                        f.resolved shouldBe listOf(reward)
                        f.farmingClaim() shouldBe null
                        f.items().size shouldBe 0
                        f.breakBlock(f.host, farm::onBlockBreak)
                        f.items().single().itemStack.isSimilar(if (reward == EnchantmentFindReward.KEY) f.key else f.box) shouldBe true
                        f.rolls shouldBe 1
                        f.mature(f.origin); f.mature(f.host)
                        f.breakBlock(f.origin, farm::onBlockBreak)
                        f.resolved shouldBe listOf(reward, reward)
                        f.rolls shouldBe 2
                    }
                }
            }
        }
    }

    "named Creative farming still requires maturity and can find either reward again immediately" {
        for (chances in listOf(EnchantmentFindChances(100.0, 0.0), EnchantmentFindChances(0.0, 100.0))) {
            MockBukkitTestRuntime.open().use { paper ->
                EnchantmentFindFixture(paper).use { f ->
                    f.player.gameMode = GameMode.CREATIVE
                    f.mature(f.origin); f.mature(f.host)
                    f.farming(EnchantmentFarmingLootSettings(true, setOf("survival"), setOf(Material.WHEAT), 0.0, 86_400, 0.0,
                        mapOf("fInDeR" to chances), setOf("FINDER"))).use { farm ->
                        f.origin.blockData = (f.origin.blockData as Ageable).apply { age = 1 }
                        f.breakBlock(f.origin, farm::onBlockBreak)
                        f.rolls shouldBe 0
                        f.mature(f.origin)
                        f.breakBlock(f.origin, farm::onBlockBreak)
                        val reward = if (chances.keyChancePercent == 100.0) EnchantmentFindReward.KEY else EnchantmentFindReward.LOOTBOX
                        f.resolved shouldBe listOf(reward)
                        f.farmingClaim() shouldBe null
                        f.items().size shouldBe 0
                        f.breakBlock(f.host, farm::onBlockBreak)
                        f.items().single().itemStack.isSimilar(if (reward == EnchantmentFindReward.KEY) f.key else f.box) shouldBe true
                        f.mature(f.origin); f.mature(f.host)
                        f.breakBlock(f.origin, farm::onBlockBreak)
                        f.resolved shouldBe listOf(reward, reward)
                        f.rolls shouldBe 2
                    }
                }
            }
        }
    }
})
