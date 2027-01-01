package ru.arc.enchanting

import io.kotest.core.spec.style.StringSpec
import io.kotest.matchers.shouldBe
import org.bukkit.GameMode
import ru.arc.config.Config
import ru.arc.config.ConfigManager
import java.nio.file.Files

class EnchantingConfigTest : StringSpec({
    "upgrade adds the shop and loot without replacing operator book copy and is idempotent" {
        val root = Files.createTempDirectory("enchanting-upgrade")
        try {
            val file = root.resolve("modules/enchanting.yml")
            Files.createDirectories(file.parent)
            Files.writeString(file, """
                book:
                  name-prefix: 'Своя книга'
                operator-note: 'keep'
                loot:
                  farming-cache:
                    cooldown-seconds: 86400
            """.trimIndent())
            ConfigManager.clear()
            val loaded = EnchantingConfig.load(root)
            ConfigManager.ofModule(root, "enchanting.yml").string("book.name-prefix") shouldBe "Своя книга"
            loaded.shopPriceMinor("SIMPLE", 2) shouldBe 600_000L
            loaded.lootSettings.naturalKillBoxPercent shouldBe 0.3
            loaded.farmingCacheSettings.cooldownSeconds shouldBe 0L
            val first = Files.readString(file)
            ConfigManager.ofModule(root, "enchanting.yml").string("operator-note") shouldBe "keep"
            ConfigManager.clear()
            EnchantingConfig.load(root).farmingCacheSettings.cooldownSeconds shouldBe 0L
            Files.readString(file) shouldBe first
        } finally {
            ConfigManager.clear()
            root.toFile().deleteRecursively()
        }
    }

    "all public shop groups use minor units and reject nonpublic or invalid quotes" {
        val root = Files.createTempDirectory("enchanting-prices")
        try {
            ConfigManager.clear()
            val loaded = EnchantingConfig.load(root)
            val prices = mapOf("SIMPLE" to 3000L, "UNIQUE" to 6000L, "ELITE" to 18750L,
                "ULTIMATE" to 37500L, "LEGENDARY" to 60000L, "FABLED" to 150000L)
            prices.forEach { (group, price) ->
                loaded.shopPriceMinor(group, 1) shouldBe price * 100
                loaded.shopPriceMinor(group, 4) shouldBe price * 400
            }
            loaded.shopPriceMinor("CHEATER", 1) shouldBe null
            loaded.shopPriceMinor("SIMPLE", 0) shouldBe null
            val config = ConfigManager.ofModule(root, "enchanting.yml")
            config.setLong("shop.base-prices.SIMPLE", Long.MAX_VALUE)
            loaded.shopPriceMinor("SIMPLE", 2) shouldBe null
            config.setLong("shop.base-prices.SIMPLE", -1)
            loaded.shopPriceMinor("SIMPLE", 1) shouldBe null
        } finally {
            ConfigManager.clear()
            root.toFile().deleteRecursively()
        }
    }

    "ConfigManager reload refreshes personal odds while previous settings and normal chances stay unchanged" {
        val root = Files.createTempDirectory("enchanting-test-odds")
        try {
            ConfigManager.clear()
            val loaded = EnchantingConfig.load(root)
            loaded.miningCacheSettings.testOverrides shouldBe emptyMap()
            loaded.farmingCacheSettings.testOverrides shouldBe emptyMap()
            val fileConfig = ConfigManager.ofModule(root, "enchanting.yml")
            fileConfig.map<Any?>("loot.farming-cache").containsKey("cooldown-seconds") shouldBe false
            loaded.farmingCacheSettings.cooldownSeconds shouldBe 0L
            fileConfig.setStructured("loot.test-overrides", mapOf(
                "enabled" to true,
                "players" to mapOf("CodexQA_728" to mapOf(
                    "mining-cache" to mapOf("chance-percent" to 100.0, "key-chance-percent" to 0.0),
                    "farming-cache" to mapOf("chance-percent" to 100.0, "key-chance-percent" to 0.0),
                )),
            ))
            fileConfig.saveStrict()
            val oldMining = loaded.miningCacheSettings
            val oldFarming = loaded.farmingCacheSettings

            // A separate Config represents an operator's on-disk edit, outside the cached object.
            Config(root, "modules/enchanting.yml").apply {
                setStructured("loot.test-overrides", mapOf(
                    "enabled" to true,
                    "players" to mapOf("CodexQA_728" to mapOf(
                        "mining-cache" to mapOf("chance-percent" to 0.0, "key-chance-percent" to 100.0),
                    )),
                ))
                saveStrict()
            }
            loaded.miningCacheSettings.chancesFor("CodexQA_728") shouldBe EnchantmentFindChances(100.0, 0.0)
            ConfigManager.reloadAll()
            val freshMining = loaded.miningCacheSettings
            val freshFarming = loaded.farmingCacheSettings
            freshMining.chancesFor("codexqa_728") shouldBe EnchantmentFindChances(0.0, 100.0)
            freshFarming.chancesFor("CodexQA_728") shouldBe EnchantmentFindChances(.01, .0005)
            oldMining.chancesFor("CodexQA_728") shouldBe EnchantmentFindChances(100.0, 0.0)
            oldFarming.chancesFor("CodexQA_728") shouldBe EnchantmentFindChances(100.0, 0.0)
            freshMining.chancesFor("OrdinaryPlayer") shouldBe EnchantmentFindChances(.02, .001)
            freshMining.chancePercent shouldBe oldMining.chancePercent
            freshMining.keyChancePercent shouldBe oldMining.keyChancePercent
            freshFarming.chancePercent shouldBe oldFarming.chancePercent
            freshFarming.keyChancePercent shouldBe oldFarming.keyChancePercent
            freshMining.worldNames shouldBe oldMining.worldNames
            freshFarming.worldNames shouldBe oldFarming.worldNames
        } finally {
            ConfigManager.clear()
            root.toFile().deleteRecursively()
        }
    }

    "Creative and world test profiles reload independently while defaults and old snapshots stay unchanged" {
        val root = Files.createTempDirectory("enchanting-creative-profiles")
        try {
            ConfigManager.clear()
            val loaded = EnchantingConfig.load(root)
            loaded.worldCacheSettings.testOverrides shouldBe emptyMap()
            loaded.miningCacheSettings.allowsGameMode("GrocerMC", GameMode.CREATIVE) shouldBe false
            val config = ConfigManager.ofModule(root, "enchanting.yml")
            config.setStructured("loot.test-overrides", mapOf("enabled" to true, "players" to mapOf("GrocerMC" to mapOf(
                "allow-creative" to true,
                "mining-cache" to mapOf("chance-percent" to 50, "key-chance-percent" to 50),
                "farming-cache" to mapOf("chance-percent" to 50, "key-chance-percent" to 50),
                "world-cache" to mapOf("one-in" to 1),
            ))))
            val oldMining = loaded.miningCacheSettings
            val oldFarming = loaded.farmingCacheSettings
            val oldWorld = loaded.worldCacheSettings
            oldMining.allowsGameMode("grocermc", GameMode.CREATIVE) shouldBe true
            oldFarming.allowsGameMode("grocermc", GameMode.CREATIVE) shouldBe true
            oldWorld.allowsGameMode("grocermc", GameMode.CREATIVE) shouldBe true
            oldWorld.denominatorFor("grocermc") shouldBe 1
            config.setStructured("loot.test-overrides", mapOf("enabled" to false, "players" to emptyMap<String, Any>()))
            config.saveStrict()
            ConfigManager.reloadAll()
            loaded.miningCacheSettings.allowsGameMode("GrocerMC", GameMode.CREATIVE) shouldBe false
            loaded.worldCacheSettings.denominatorFor("GrocerMC") shouldBe 128
            oldMining.chancesFor("GrocerMC") shouldBe EnchantmentFindChances(50.0, 50.0)
            oldWorld.denominatorFor("GrocerMC") shouldBe 1
            loaded.miningCacheSettings.chancesFor("OrdinaryPlayer") shouldBe EnchantmentFindChances(.02, .001)
            loaded.farmingCacheSettings.chancesFor("OrdinaryPlayer") shouldBe EnchantmentFindChances(.01, .0005)
            oldWorld.chanceDenominator shouldBe 128
        } finally {
            ConfigManager.clear()
            root.toFile().deleteRecursively()
        }
    }
})
