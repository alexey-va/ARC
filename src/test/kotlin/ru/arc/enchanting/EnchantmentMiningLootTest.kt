package ru.arc.enchanting

import io.kotest.assertions.throwables.shouldThrow
import io.kotest.core.spec.style.StringSpec
import io.kotest.matchers.shouldBe
import org.bukkit.GameMode
import org.bukkit.Material
import org.bukkit.inventory.ItemStack
import org.bukkit.persistence.PersistentDataType
import ru.arc.paper.testing.MockBukkitTestRuntime

class EnchantmentMiningLootTest : StringSpec({
    "settings own immutable collections and reject invalid combined odds" {
        val worlds = mutableSetOf(" Survival ")
        val materials = mutableSetOf(Material.STONE)
        val settings = EnchantmentMiningLootSettings(true, worlds, materials, .02, .001)
        worlds.clear(); materials.clear()
        settings.allowsWorld("SURVIVAL") shouldBe true
        settings.materials shouldBe setOf(Material.STONE)
        for (pair in listOf(-1.0 to 0.0, Double.NaN to 0.0, 99.0 to 2.0, .02 to -1.0)) {
            shouldThrow<IllegalArgumentException> { EnchantmentMiningLootSettings(true, setOf("survival"), setOf(Material.STONE), pair.first, pair.second) }
        }
    }

    "accepted manual mining reveals the exact box and only the next host break pays once" {
        MockBukkitTestRuntime.open().use { paper ->
            EnchantmentFindFixture(paper).use { f ->
                f.breakMining()
                f.items().size shouldBe 0
                f.visualItems.single().isSimilar(f.box) shouldBe true
                f.miningClaim() shouldBe null
                f.finds.isFind(f.host, EnchantmentFindSource.MINING) shouldBe true
                f.breakMining(f.host)
                f.items().map { it.itemStack.type } shouldBe listOf(Material.PAPER)
                f.host.type = Material.STONE
                f.breakMining(f.host)
                f.items().size shouldBe 1
                f.resolved.size shouldBe 1
            }
        }
    }

    "cancelled drops placed blocks wrong tools and creative cannot reveal a find" {
        MockBukkitTestRuntime.open().use { paper ->
            EnchantmentFindFixture(paper).use { f ->
                f.breakMining(cancelDrop = true)
                f.origin.type = Material.STONE
                f.natural = false
                f.breakMining()
                f.origin.type = Material.STONE
                f.natural = true
                f.player.inventory.setItemInMainHand(ItemStack(Material.DIAMOND_AXE))
                f.breakMining()
                f.origin.type = Material.STONE
                f.player.inventory.setItemInMainHand(ItemStack(Material.DIAMOND_PICKAXE))
                f.player.gameMode = GameMode.CREATIVE
                f.breakMining()
                f.miningClaim() shouldBe null
                f.visualItems.size shouldBe 0
                f.items().size shouldBe 0
            }
        }
    }

    "same-tick breaks get independent rolls in a previously claimed chunk and a repeated event pays once" {
        MockBukkitTestRuntime.open().use { paper ->
            EnchantmentFindFixture(paper).use { f ->
                f.host.chunk.persistentDataContainer.set(enchantmentMiningChunkClaimKey, PersistentDataType.BYTE, 2.toByte())
                val origin = f.world.getBlockAt(9, 64, 6).apply { type = Material.STONE }
                val host = f.world.getBlockAt(10, 64, 6).apply { type = Material.STONE }
                f.dispatchBreak(f.origin, { f.mining.onBlockBreak(it); f.mining.onBlockBreak(it) })
                f.dispatchBreak(origin, f.mining::onBlockBreak)
                f.advance()
                f.rolls shouldBe 2
                f.visualItems.size shouldBe 2
                f.finds.isFind(f.host, EnchantmentFindSource.MINING) shouldBe true
                f.finds.isFind(host, EnchantmentFindSource.MINING) shouldBe true
                f.dispatchBreak(host, { f.mining.onBlockBreak(it); f.mining.onBlockBreak(it) })
                f.dispatchBreak(f.host, f.mining::onBlockBreak)
                f.advance()
                f.items().size shouldBe 2
                f.items().all { it.itemStack.isSimilar(f.box) && it.itemStack.amount == 1 } shouldBe true
                f.rolls shouldBe 2
                f.miningClaim() shouldBe 2.toByte()
            }
        }
    }

    "mining and farming can both reveal and claim in one tick without rerolling a claim" {
        MockBukkitTestRuntime.open().use { paper ->
            EnchantmentFindFixture(paper).use { f ->
                val crop = f.world.getBlockAt(7, 64, 6)
                val otherCrop = f.world.getBlockAt(8, 64, 6)
                f.mature(crop)
                f.mature(otherCrop)
                val farming = f.farming()
                f.dispatchBreak(f.origin, f.mining::onBlockBreak)
                f.dispatchBreak(crop, farming::onBlockBreak)
                f.advance()
                f.rolls shouldBe 2
                f.finds.isFind(f.host, EnchantmentFindSource.MINING) shouldBe true
                f.finds.isFind(otherCrop, EnchantmentFindSource.FARMING) shouldBe true
                f.dispatchBreak(f.host, f.mining::onBlockBreak)
                f.dispatchBreak(otherCrop, farming::onBlockBreak)
                f.advance()
                f.items().size shouldBe 2
                f.rolls shouldBe 2
                farming.close()
            }
        }
    }

    "a loaded neighbour across a chunk boundary can host a find" {
        MockBukkitTestRuntime.open().use { paper ->
            EnchantmentFindFixture(paper).use { f ->
                f.origin.type = Material.AIR
                f.host.type = Material.AIR
                val origin = f.world.getBlockAt(15, 64, 6).apply { type = Material.STONE }
                f.world.getChunkAt(1, 0).load()
                val across = f.world.getBlockAt(16, 64, 6).apply { type = Material.STONE }
                f.breakMining(origin)
                f.finds.isFind(across, EnchantmentFindSource.MINING) shouldBe true
                origin.chunk.persistentDataContainer.has(enchantmentMiningChunkClaimKey) shouldBe false
                across.chunk.persistentDataContainer.has(enchantmentMiningChunkClaimKey) shouldBe false
                f.breakMining(across)
                f.items().single().itemStack.isSimilar(f.box) shouldBe true
            }
        }
    }

    "named mining test odds work with a zero base and preserve repeated native claims" {
        for (chances in listOf(EnchantmentFindChances(100.0, 0.0), EnchantmentFindChances(0.0, 100.0))) {
            MockBukkitTestRuntime.open().use { paper ->
                EnchantmentFindFixture(paper).use { f ->
                    f.mining.close()
                    f.mining = f.newMining(EnchantmentMiningLootSettings(true, setOf("survival"), setOf(Material.STONE), 0.0, 0.0,
                        mapOf("AnotherPlayer" to chances)))
                    f.player.isOp = true
                    f.breakMining()
                    f.rolls shouldBe 0
                    f.resolved.size shouldBe 0
                    f.origin.type = Material.STONE
                    f.mining.close()
                    f.mining = f.newMining(EnchantmentMiningLootSettings(true, setOf("survival"), setOf(Material.STONE), 0.0, 0.0,
                        mapOf("fInDeR" to chances)))
                    f.natural = false
                    f.breakMining()
                    f.rolls shouldBe 0
                    f.origin.type = Material.STONE
                    f.natural = true
                    f.breakMining()
                    val reward = if (chances.chancePercent == 100.0) EnchantmentFindReward.LOOTBOX else EnchantmentFindReward.KEY
                    f.resolved shouldBe listOf(reward)
                    f.rolls shouldBe 1
                    f.miningClaim() shouldBe null
                    f.items().size shouldBe 0
                    f.breakMining(f.host)
                    f.items().single().itemStack.isSimilar(if (reward == EnchantmentFindReward.KEY) f.key else f.box) shouldBe true
                    f.rolls shouldBe 1
                    f.origin.type = Material.STONE
                    f.host.type = Material.STONE
                    f.breakMining()
                    f.resolved shouldBe listOf(reward, reward)
                    f.rolls shouldBe 2
                }
            }
        }
    }

    "only a named Creative mining profile reveals and claims repeated rewards with tool and naturalness checks" {
        for (chances in listOf(EnchantmentFindChances(100.0, 0.0), EnchantmentFindChances(0.0, 100.0))) {
            MockBukkitTestRuntime.open().use { paper ->
                EnchantmentFindFixture(paper).use { f ->
                    f.player.gameMode = GameMode.CREATIVE
                    f.mining.close()
                    f.mining = f.newMining(EnchantmentMiningLootSettings(true, setOf("survival"), setOf(Material.STONE), 0.0, 0.0,
                        mapOf("fInDeR" to chances), setOf("FINDER")))
                    f.player.inventory.setItemInMainHand(ItemStack(Material.DIAMOND_AXE))
                    f.breakMining()
                    f.origin.type = Material.STONE
                    f.player.inventory.setItemInMainHand(ItemStack(Material.DIAMOND_PICKAXE))
                    f.natural = false
                    f.breakMining()
                    f.rolls shouldBe 0
                    f.miningClaim() shouldBe null
                    f.origin.type = Material.STONE
                    f.natural = true
                    f.breakMining()
                    val reward = if (chances.keyChancePercent == 100.0) EnchantmentFindReward.KEY else EnchantmentFindReward.LOOTBOX
                    f.resolved shouldBe listOf(reward)
                    f.items().size shouldBe 0
                    f.miningClaim() shouldBe null
                    // The exact native event still dispatches an empty drop list in Creative.
                    f.breakMining(f.host)
                    f.items().single().itemStack.isSimilar(if (reward == EnchantmentFindReward.KEY) f.key else f.box) shouldBe true
                    f.origin.type = Material.STONE
                    f.host.type = Material.STONE
                    f.breakMining()
                    f.rolls shouldBe 2
                    f.resolved shouldBe listOf(reward, reward)
                    f.items().size shouldBe 1
                }
            }
        }
    }
})
