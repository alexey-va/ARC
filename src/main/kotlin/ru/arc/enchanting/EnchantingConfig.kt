package ru.arc.enchanting

import net.kyori.adventure.text.Component
import net.kyori.adventure.text.format.TextDecoration
import net.kyori.adventure.text.minimessage.tag.resolver.TagResolver
import org.bukkit.Material
import ru.arc.config.Config
import java.nio.file.Path
import java.util.Locale

internal class EnchantingConfig(private val config: Config) {
    val shopServerName get() = config.string("shop.server", "spawn")
    val shopWorldName get() = config.string("shop.world", "rc_origin_spawn")

    fun randomBookPriceMinor(group: String): Long? {
        val key = group.uppercase(Locale.ROOT)
        if (key !in AdvancedBookShop.PUBLIC_GROUPS) return null
        val base = config.long("shop.base-prices.$key", 0L)
        if (base !in 1..Long.MAX_VALUE / 100L) return null
        return base * 100L
    }

    fun shopPriceMinor(group: String, level: Int): Long? {
        val base = randomBookPriceMinor(group) ?: return null
        val multiplier = config.long("shop.level-multiplier", 0L)
        if (level <= 0 || multiplier <= 0) return null
        return runCatching { Math.multiplyExact(Math.multiplyExact(base, multiplier), level.toLong()) }.getOrNull()
    }

    val lootSettings get() = AdvancedEnchantmentLootSettings(
        survivalBackend = ru.arc.ARC.serverName == config.string("loot.server", "survival"),
        worldNames = config.stringList("loot.worlds").toSet(),
        naturalKillBookPercent = config.double("loot.natural-kill.book-percent"),
        naturalKillDustPercent = config.double("loot.natural-kill.dust-percent"),
        naturalKillBoxPercent = config.double("loot.natural-kill.box-percent", 0.0),
        openWaterBookPercent = config.double("loot.open-water-fishing.book-percent"),
        openWaterDustPercent = config.double("loot.open-water-fishing.dust-percent"),
        groupWeights = config.keys("loot.group-weights").associateWith { config.int("loot.group-weights.$it") },
    )

    val miningCacheEnabled get() = config.bool("loot.mining-cache.enabled", false)

    val isLootBackend get() = ru.arc.ARC.serverName == config.string("loot.server", "survival")

    private val findTestOverrides get() = EnchantmentFindTestOverrides.parse(config.map<Any?>("loot")["test-overrides"])

    val miningCacheSettings get() = EnchantmentMiningLootSettings(
        survivalBackend = isLootBackend,
        worldNames = config.stringList("loot.mining-cache.worlds").toSet(),
        materials = config.stringList("loot.mining-cache.materials").map { name ->
            requireNotNull(Material.matchMaterial(name.trim())) { "Unknown mining cache material: $name" }
        }.toSet(),
        chancePercent = config.double("loot.mining-cache.chance-percent"),
        keyChancePercent = config.double("loot.mining-cache.key-chance-percent", 0.0),
        testOverrides = findTestOverrides.mining,
        creativeTestPlayers = findTestOverrides.miningCreativePlayers,
    )

    val farmingCacheEnabled get() = config.bool("loot.farming-cache.enabled", false)

    val farmingCacheSettings get() = EnchantmentFarmingLootSettings(
        survivalBackend = isLootBackend,
        worldNames = config.stringList("loot.farming-cache.worlds").toSet(),
        materials = config.stringList("loot.farming-cache.materials").map { name ->
            requireNotNull(Material.matchMaterial(name.trim())) { "Unknown farming cache material: $name" }
        }.toSet(),
        chancePercent = config.double("loot.farming-cache.chance-percent"),
        cooldownSeconds = config.long("loot.farming-cache.cooldown-seconds"),
        keyChancePercent = config.double("loot.farming-cache.key-chance-percent", 0.0),
        testOverrides = findTestOverrides.farming,
        creativeTestPlayers = findTestOverrides.farmingCreativePlayers,
    )

    val worldCacheSettings get() = EnchantmentWorldCacheSettings(
        survivalBackend = isLootBackend,
        enabled = config.bool("loot.world-cache.enabled", false),
        worldNames = config.stringList("loot.world-cache.worlds").toSet(),
        chanceDenominator = config.int("loot.world-cache.one-in"),
        testOverrides = findTestOverrides.worldCaches,
        creativeTestPlayers = findTestOverrides.worldCacheCreativePlayers,
    )

    fun equipmentIcons(): Map<String, String> = buildMap {
        val path = "equipment.category-icons"
        for (category in config.keys(path)) {
            val glyph = config.string("$path.$category.glyph", "")
            if (glyph.length != 1 || glyph.first() !in '\uE000'..'\uF8FF') continue
            config.stringList("$path.$category.enchantments").forEach { put(it, glyph) }
        }
    }

    fun text(key: String, vararg resolvers: TagResolver): Component =
        config.component(key, TagResolver.resolver(*resolvers)).decoration(TextDecoration.ITALIC, false)
    companion object {
        fun load(dataPath: Path): EnchantingConfig {
            val source = ru.arc.config.ConfigManager.ofModule(dataPath, "enchanting.yml")
            source.mergeMissingFromBundled("modules/enchanting.yml")
            return EnchantingConfig(source)
        }
    }
}
