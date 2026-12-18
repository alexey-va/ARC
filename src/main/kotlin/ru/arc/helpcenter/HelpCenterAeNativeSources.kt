package ru.arc.helpcenter

import org.bukkit.configuration.ConfigurationSection
import org.bukkit.command.PluginCommand
import org.bukkit.plugin.Plugin
import ru.arc.enchanting.isVerifiedAdvancedEnchantments
import java.lang.invoke.MethodHandles
import java.lang.invoke.MethodType
import java.util.Locale
import java.util.logging.Level

/**
 * Read-only adapter to the verified AE builds. The public API artifact
 * (8.7.4) omits these loaded registries. Bind once at module startup; never load
 * files, construct AE items, or call random-producing getters while rendering.
 */
internal object HelpCenterAeNativeSources {
    private var binding: Binding? = null
    private var failed = false

    fun start(plugin: Plugin?) {
        clear()
        if (plugin == null || !plugin.isEnabled) return
        try {
            require(isVerifiedAdvancedEnchantments(plugin.description.version)) { "Unsupported AE version ${plugin.description.version}" }
            binding = Binding(plugin)
        } catch (failure: ReflectiveOperationException) {
            report(plugin, failure)
        } catch (failure: RuntimeException) {
            report(plugin, failure)
        } catch (failure: LinkageError) {
            report(plugin, failure)
        }
    }

    fun clear() {
        binding = null
        failed = false
    }

    fun describe(topicId: String): List<HelpCenterEnchantmentSourceFact> {
        val current = binding ?: return listOf(fact("unavailable", "source" to "ae-native"))
        if (!current.plugin.isEnabled) return listOf(fact("unavailable", "source" to "ae-native"))
        return try {
            current.describe(topicId)
        } catch (failure: ReflectiveOperationException) {
            report(current.plugin, failure)
            listOf(fact("unavailable", "source" to "ae-native"))
        } catch (failure: RuntimeException) {
            report(current.plugin, failure)
            listOf(fact("unavailable", "source" to "ae-native"))
        } catch (failure: LinkageError) {
            report(current.plugin, failure)
            listOf(fact("unavailable", "source" to "ae-native"))
        }
    }

    private fun report(plugin: Plugin, failure: Throwable) {
        if (failed) return
        failed = true
        plugin.logger.log(Level.WARNING, "ARC help cannot read the loaded AE acquisition registry; native source facts are unavailable", failure)
    }

    private class Binding(val plugin: Plugin) {
        private fun type(name: String) = Class.forName(name, false, plugin.javaClass.classLoader)
        private val yaml = type("net.advancedplugins.ae.utils.YamlFile")
        private val mobs = requireNotNull(yaml.getField("MOBS").get(null))
        private val main = requireNotNull(yaml.getField("CONFIG").get(null))
        private val tinkerer = requireNotNull(yaml.getField("TINKERER").get(null))
        private val gkits = requireNotNull(yaml.getField("GKITS").get(null))
        private val gkitsEnabled = type("net.advancedplugins.ae.features.gkits.GKits").getMethod("isEnabled")
        private val yamlConfig = yaml.getMethod("getConfig")
        private val groupsType = type("net.advancedplugins.ae.enchanthandler.enchantments.AdvancedGroup")
        private val groups = groupsType.getMethod("getGroups")
        private val groupName = groupsType.getMethod("getName")
        private val increment = groupsType.getMethod("getSlotIncreaserSize")
        private val magicRange = groupsType.getDeclaredField("magicDustSuccess").also {
            require(it.trySetAccessible()) { "AE magic dust range is inaccessible" }
        }
        private val groupsFileType = type("net.advancedplugins.ae.features.groups.GroupsFile")
        private val groupsFile = groupsFileType.getMethod("getInstance")
        // Avoid resolving Core's unrelated method signatures for optional dependencies such as Vault.
        private fun coreGetter(name: String, result: Class<*>) =
            MethodHandles.publicLookup().findStatic(plugin.javaClass, name, MethodType.methodType(result))

        private val populationType = type("net.advancedplugins.ae.handlers.lootPopulation.PopulationHandler")
        private val population = coreGetter("getPopulationHandler", populationType)
        private val populationFile = populationType.getMethod("getPopFile")
        private val populationConfig = populationFile.returnType.getMethod("get")
        // In 9.25.1 giveitem and MobDrops both resolve names through AEItemType.match.
        // Look up the loaded definition on every read so a reload cannot leave a stale alias.
        private val itemId: ((String) -> String?)? = if (plugin.description.version == "9.25.1") {
            val loaderType = type("net.advancedplugins.ae.items.ItemLoader")
            val loader = coreGetter("getItemLoader", loaderType)
            val item = loaderType.getMethod("getItem", String::class.java)
            val id = item.returnType.getMethod("getId")
            fun resolve(name: String): String? {
                val definition = item.invoke(requireNotNull(loader.invoke()), name) ?: return null
                return id.invoke(definition) as String
            }
            ::resolve
        } else null

        fun describe(topicId: String): List<HelpCenterEnchantmentSourceFact> {
            val config = yamlConfig.invoke(main) as ConfigurationSection
            val loadedGroups = (groups.invoke(null) as Map<*, *>).values.filterNotNull()
            return buildList {
                if (topicId == "slotincreaser" || topicId.startsWith("orb_")) {
                    val amounts = loadedGroups.map { (increment.invoke(it) as Number).toInt() }
                    add(fact("slot-settings", "base" to config.getInt("slots.max").toString(),
                        "max" to config.getInt("slots.max-increase-of-slots").toString(),
                        "increment" to intRange(amounts.minOrNull() ?: 0, amounts.maxOrNull() ?: 0)))
                }
                if (topicId in setOf("secret", "magic", "mystery")) {
                    addAll(tinkererFacts(yamlConfig.invoke(tinkerer) as ConfigurationSection))
                    val loadedGroupConfig = yamlConfig.invoke(groupsFile.invoke(null)) as ConfigurationSection
                    for (group in loadedGroups) {
                        val id = groupName.invoke(group) as String
                        val chance = loadedGroupConfig.getInt("groups.$id.magic-dust.chance").coerceIn(0, 100)
                        val range = nativeDustRange(magicRange.get(group) as ByteArray)
                        add(fact("secret-result", "group" to id, "magic" to chance.toString(),
                            "mystery" to (100 - chance).toString(), "min" to range.first.toString(),
                            "max" to range.last.toString()))
                    }
                }
                val loadedMobs = yamlConfig.invoke(mobs) as ConfigurationSection
                addAll(nativeMobFacts(topicId, loadedMobs, itemId))
                if (gkitsEnabled.invoke(null) == true) {
                    // GKit commands use bare "ae"; another plugin can own that alias.
                    if (gkitCommandResolvesTo(plugin, plugin.server.getPluginCommand("ae"))) {
                        val groupIds = loadedGroups.map { groupName.invoke(it) as String }.toSet()
                        addAll(nativeGkitFacts(topicId, yamlConfig.invoke(gkits) as ConfigurationSection, groupIds, itemId))
                    } else add(fact("unavailable", "source" to "ae-gkits"))
                }
                val handler = population.invoke()
                if (handler != null) {
                    val loot = populationConfig.invoke(populationFile.invoke(handler)) as ConfigurationSection
                    for ((source, key) in listOf("ae-world" to "randomLoot.randomLootEnabled", "ae-villagers" to "villagerTrades.villagerTradesEnabled")) {
                        if (!loot.getBoolean(key)) add(fact("native-disabled", "source" to source))
                        else add(fact("unavailable", "source" to source))
                    }
                }
            }
        }
    }

    internal fun gkitCommandResolvesTo(plugin: Plugin, command: PluginCommand?): Boolean = command?.plugin === plugin

    /** Read only native giveitem selectors understood by the installed AE command. */
    internal fun nativeGkitFacts(
        topicId: String,
        config: ConfigurationSection,
        groups: Set<String>,
        itemId: ((String) -> String?)? = null,
    ): List<HelpCenterEnchantmentSourceFact> {
        if (!config.getBoolean("gkits-enabled")) return emptyList()
        val kits = config.getConfigurationSection("kits") ?: return emptyList()
        val ids = kits.getKeys(false)
        if (ids.size > 256) return listOf(fact("unavailable", "source" to "ae-gkits"))
        return ids.sorted().flatMap { id ->
            val kit = kits.getConfigurationSection(id) ?: return@flatMap emptyList()
            val permission = kit.getString("permission").orEmpty()
            val content = kit.getConfigurationSection("content") ?: return@flatMap emptyList()
            if (content.getKeys(false).size > 128 || permission.isBlank()) return@flatMap emptyList()
            val delay = kit.getLong("delay").coerceAtLeast(0)
            content.getKeys(false).sorted().mapNotNull { slot ->
                val words = content.getString("$slot.command").orEmpty().trim().split(Regex("\\s+"))
                if (words.size < 5 || !words[0].equals("ae", true) || !words[1].equals("giveitem", true) || words[2] != "%player%") return@mapNotNull null
                val raw = if (itemId == null) words[3].lowercase(Locale.ROOT) else itemId(words[3]) ?: return@mapNotNull null
                if (raw !in GKIT_ITEM_SELECTORS) return@mapNotNull null
                val name = when (raw) {
                    "renametag" -> "itemnametag"
                    "orb" -> "orb_${words.getOrNull(5).orEmpty().lowercase(Locale.ROOT)}"
                    else -> raw
                }
                if (name != topicId || !validGkitArguments(raw, words, groups)) return@mapNotNull null
                val amount = words[4].toIntOrNull()?.takeIf { it in 1..64 } ?: return@mapNotNull null
                // Both builds roll each content slot independently, only when chance exists.
                val chance = if (content.contains("$slot.chance")) content.getInt("$slot.chance").coerceIn(0, 100) else 100
                if (chance == 0) return@mapNotNull null
                fact("gkit-source", "kit" to id, "slot" to slot, "amount" to amount.toString(),
                    "chance" to chance.toString(), "cooldown" to helpCooldown(delay))
            }
        }
    }

    private val GKIT_ITEM_SELECTORS = setOf(
        "whitescroll", "blackscroll", "holywhitescroll", "magic", "secret", "mystery", "randomizer", "transmog",
        "soulgem", "soultracker", "slotincreaser", "blocktrak", "stattrak", "mobtrak", "fishtrak", "renametag", "orb",
    )

    private fun validGkitArguments(raw: String, words: List<String>, groups: Set<String>): Boolean {
        val extra = words.getOrNull(5)
        return when (raw) {
            "magic", "secret", "randomizer", "slotincreaser" ->
                groups.isNotEmpty() && (extra == null || extra.uppercase(Locale.ROOT) in groups)
            "soulgem" -> extra?.toIntOrNull() != null
            "blocktrak", "fishtrak", "stattrak", "mobtrak" ->
                extra == null || extra.replace(Regex("[^0-9]"), "").toIntOrNull() != null
            "orb" -> words.size >= 8 && extra?.lowercase(Locale.ROOT) in setOf("weapon", "armor", "tool") &&
                words[6].toIntOrNull() != null && words[7].toIntOrNull() != null
            else -> true
        }
    }

    internal fun nativeDustRange(range: ByteArray): IntRange {
        require(range.size == 2)
        val low = range[0].toInt()
        val high = range[1].toInt()
        require(low <= high)
        // AdvancedGroup#getMagicDustChance uses nextInt(low, high) in both builds.
        return low..if (low == high) high else high - 1
    }

    internal fun tinkererFacts(config: ConfigurationSection): List<HelpCenterEnchantmentSourceFact> =
        if (config.getBoolean("general.give-item-instead-of-dust.enabled", false)) emptyList()
        else listOf(fact("tinkerer-source", "input" to "1", "output" to "1"))

    internal fun nativeMobFacts(
        topicId: String,
        config: ConfigurationSection,
        itemId: ((String) -> String?)? = null,
    ): List<HelpCenterEnchantmentSourceFact> {
        val mobs = config.getConfigurationSection("mobs") ?: return emptyList()
        return mobs.getKeys(false).flatMap { mob ->
            val chance = mobs.getDouble("$mob.chance").coerceIn(0.0, 100.0)
            if (chance <= 0.0) return@flatMap emptyList()
            mobs.getStringList("$mob.items").mapNotNull { row ->
                val parts = row.split(':')
                if (parts.size < 2) return@mapNotNull null
                val raw = if (itemId == null) {
                    // 9.24.15 uses a narrower switch and reads the third field for either group-based dust.
                    val id = parts[0].lowercase(Locale.ROOT)
                    if (id !in LEGACY_MOB_SELECTORS || ((id == "magic" || id == "secret") && parts.size < 3)) return@mapNotNull null
                    id
                } else itemId(parts[0]) ?: return@mapNotNull null
                val name = when (raw) {
                    "renametag" -> "itemnametag"
                    "orb" -> "orb_${parts.getOrNull(2)?.lowercase(Locale.ROOT) ?: "weapon"}"
                    else -> raw
                }
                if (name != topicId) return@mapNotNull null
                val amount = parts[1].toIntOrNull()?.takeIf { it > 0 } ?: return@mapNotNull null
                fact("native-mob", "mob" to mob, "chance" to chance.toBigDecimal().stripTrailingZeros().toPlainString().replace('.', ','),
                    "amount" to amount.toString())
            }
        }
    }

    private val LEGACY_MOB_SELECTORS = setOf(
        "secret", "magic", "soultracker", "whitescroll", "blackscroll", "mystery", "renametag",
        "blocktrak", "fishtrak", "stattrak", "mobtrak", "transmog",
    )

    private fun intRange(low: Int, high: Int) = if (low == high) low.toString() else "$low–$high"
    private fun fact(key: String, vararg values: Pair<String, String>) = HelpCenterEnchantmentSourceFact(key, mapOf(*values))
}
