package ru.arc.itemcatalog

import org.bukkit.Material
import ru.arc.config.Config
import ru.arc.config.ConfigManager
import java.nio.file.Path
import java.util.Locale

/** Strict parser for the portable, disabled-by-default reward catalogue. */
class RewardCatalogModuleConfig(private val config: Config) {
    fun snapshot(): RewardCatalogSettings {
        val enabled =
            config.booleanOrNull("enabled")
                ?: if (!config.exists("enabled")) false else throw invalid("enabled", "expected boolean")
        val title = config.stringOrNull("title")?.let { requiredString(it, "title", TITLE_LIMIT) } ?: DEFAULT_TITLE
        val categoriesMap = mapAt("categories")
        require(categoriesMap.size <= MAX_CATEGORIES) {
            "Reward catalog supports at most $MAX_CATEGORIES categories"
        }
        val categories = migrateParticleRequirements(
            categoriesMap.entries.map { (rawId, rawValue) -> parseCategory(rawId, rawValue) },
        )
        val messages = parseMessages()
        val rootIcon = optionalIcon("root-icon", CatalogIconStyle("CHEST"))
        require(categories.sumOf { it.entries.size } <= MAX_ENTRIES) {
            "Reward catalog supports at most $MAX_ENTRIES entries"
        }
        validateHierarchy(categories)
        validateChoiceReferences(categories)
        validateMapReferences(categories)
        val packages = parsePackages()
        categories.flatMap { it.entries }.forEach { entry ->
            val source = entry.source as? RewardCatalogSource.FurniturePackage
            require(source == null || source.id in packages) { "Unknown furniture package in reward ${entry.id}" }
        }
        val coverage = config.booleanOrNull("require-case-coverage")
            ?: if (!config.exists("require-case-coverage")) false else throw invalid("require-case-coverage", "expected boolean")
        return RewardCatalogSettings(enabled, title, categories, messages, rootIcon, packages, coverage).also {
            require(!coverage || it.uncoveredRewards().isEmpty()) {
                "Grantable rewards missing from cases: ${it.uncoveredRewards().joinToString()}"
            }
        }
    }

    private fun parsePackages(): Map<String, RewardFurniturePackage> {
        if (!config.exists("packages")) return emptyMap()
        val values = mapAt("packages")
        require(values.size <= 96) { "Reward catalog supports at most 96 furniture packages" }
        return values.map { (rawId, raw) ->
            val id = normalizedId(rawId, "package")
            val path = "packages.$id"
            val map = strictMap(raw, path)
            val name = if ("name" in map) requiredString(map["name"], "$path.name", NAME_LIMIT) else id
            val rawItems = map["items"] as? List<*> ?: throw invalid("$path.items", "expected list")
            require(rawItems.size in 1..216) { "$path must contain 1..216 furniture items" }
            val items = rawItems.map { requiredId(it, "$path.items", ITEMSADDER_ID) }
            require(items.distinct().size == items.size) { "$path contains duplicate furniture items" }
            val weights = if ("weights" in map) {
                strictMap(map["weights"], "$path.weights").map { (rawItemId, rawWeight) ->
                    val itemId = requiredId(rawItemId, "$path.weights", ITEMSADDER_ID)
                    require(itemId in items) { "$path.weights references an item outside $path.items" }
                    val weight = integer(rawWeight, "$path.weights.$itemId")
                    require(weight in 1..RewardFurniturePackage.MAX_ITEM_WEIGHT) {
                        "$path.weights.$itemId must be in 1..${RewardFurniturePackage.MAX_ITEM_WEIGHT}"
                    }
                    itemId to weight
                }.toMap()
            } else emptyMap()
            val minRolls = if ("min-rolls" in map) integer(map["min-rolls"], "$path.min-rolls")
                else RewardFurniturePackage.DEFAULT_MIN_ROLLS
            val maxRolls = if ("max-rolls" in map) integer(map["max-rolls"], "$path.max-rolls")
                else RewardFurniturePackage.DEFAULT_MAX_ROLLS
            id to RewardFurniturePackage(name, items, weights, minRolls, maxRolls)
        }.toMap()
    }

    private fun parseCategory(rawId: String, rawValue: Any?): RewardCatalogCategory {
        val id = normalizedId(rawId, "category")
        val map = strictMap(rawValue, "categories.$id")
        val name = if ("name" in map) requiredString(map["name"], "categories.$id.name", NAME_LIMIT) else id
        val description = if ("description" in map) stringList(map["description"], "categories.$id.description") else emptyList()
        val icon = if ("icon" in map) material(map["icon"], "categories.$id.icon") else CatalogIconStyle("CHEST")
        val entriesMap = if ("entries" in map) strictMap(map["entries"], "categories.$id.entries") else emptyMap()
        require(entriesMap.size <= MAX_ENTRIES_PER_CATEGORY) {
            "Reward catalog category '$id' supports at most $MAX_ENTRIES_PER_CATEGORY entries"
        }
        val entries =
            entriesMap
                .entries
                .map { (entryId, value) -> parseEntry(id, entryId, value) }
        val parent = if ("parent" in map) requiredId(map["parent"], "categories.$id.parent", ID) else null
        val rolls = if ("rolls" in map) integer(map["rolls"], "categories.$id.rolls") else null
        if (rolls != null) {
            require(rolls == 1) { "categories.$id.rolls must be 1 for a single-outcome case" }
            require(entries.isNotEmpty() && entries.all { it.weight != null } && entries.any { it.weight!! > 0 }) {
                "categories.$id case entries must all have a weight and at least one must be positive"
            }
        } else {
            require(entries.none { it.weight != null }) { "categories.$id weights require rolls: 1" }
            require(entries.none { it.source is RewardCatalogSource.NativeCrateKey }) {
                "categories.$id native crate keys require rolls: 1"
            }
        }
        return RewardCatalogCategory(id, name, description, icon, entries, parent, rolls)
    }

    private fun parseEntry(categoryId: String, rawId: String, rawValue: Any?): RewardCatalogEntry {
        val id = normalizedId(rawId, "entry in category '$categoryId'")
        val path = "categories.$categoryId.entries.$id"
        val map = strictMap(rawValue, path)
        val name = if ("name" in map) requiredString(map["name"], "$path.name", NAME_LIMIT) else null
        val description = if ("description" in map) stringList(map["description"], "$path.description") else emptyList()
        val rarity = if ("rarity" in map) requiredString(map["rarity"], "$path.rarity", RARITY_LIMIT) else null
        val sourceKeys = SOURCE_KEYS.filter(map::containsKey)
        require(sourceKeys.size == 1) {
            "$path must contain exactly one reward source"
        }
        val source =
            when (val key = sourceKeys.single()) {
                "treasure" -> parseTreasure(map.getValue(key), "$path.treasure")
                "drawer-backpack" -> RewardCatalogSource.DrawerBackpack(parseTreasure(map.getValue(key), "$path.$key"))
                "kit" -> {
                    val kitId = requiredId(map.getValue(key), "$path.kit", ID)
                    RewardCatalogSource.Kit.entries.firstOrNull { it.id == kitId }
                        ?: throw invalid("$path.kit", "unknown kit '$kitId'")
                }
                "preset" -> RewardCatalogSource.Preset(requiredId(map.getValue(key), "$path.preset", PRESET_ID))
                "particle-preset" -> RewardCatalogSource.ParticlePreset(particlePresetId(map.getValue(key), "$path.particle-preset"))
                "veinminer-access" -> RewardCatalogSource.VeinMinerAccess(integer(map.getValue(key), "$path.veinminer-access"))
                "pouch" -> RewardCatalogSource.Pouch(requiredId(map.getValue(key), "$path.pouch", POUCH_ID))
                "seal" -> RewardCatalogSource.Seal(requiredId(map.getValue(key), "$path.seal", ID))
                "itemsadder" -> RewardCatalogSource.ItemsAdder(requiredId(map.getValue(key), "$path.itemsadder", ITEMSADDER_ID))
                "planned" -> RewardCatalogSource.Planned(requiredId(map.getValue(key), "$path.planned", ID))
                "native-crate-key" -> RewardCatalogSource.NativeCrateKey(requiredId(map.getValue(key), "$path.native-crate-key", ID))
                "mount" -> RewardCatalogSource.Mount(requiredId(map.getValue(key), "$path.mount", ID))
                "package" -> RewardCatalogSource.FurniturePackage(requiredId(map.getValue(key), "$path.package", ID))
                "dungeon-case" -> RewardCatalogSource.DungeonCase(requiredId(map.getValue(key), "$path.dungeon-case", ID))
                "travel-anchors" -> RewardCatalogSource.TravelAnchors(
                    integer(map.getValue(key), "$path.travel-anchors").also {
                        require(it in 1..64) { "$path.travel-anchors must be in 1..64" }
                    },
                )
                "choice" -> RewardCatalogSource.Choice(parseChoiceOptions(map.getValue(key), "$path.choice"))
                "personal-map" -> parsePersonalMap(map.getValue(key), "$path.personal-map")
                else -> error("unreachable source key")
            }
        // Old catalogues named the native key plugin explicitly. Only these previews moved owners.
        val requires = if ("requires" in map) pluginList(map["requires"], "$path.requires").map {
            if (source is RewardCatalogSource.NativeCrateKey && it.equals("ExcellentCrates", ignoreCase = true)) "ArcExcellentCrates" else it
        } else emptyList()
        val icon = if ("icon" in map) material(map["icon"], "$path.icon") else null
        require(source !is RewardCatalogSource.PersonalMap || icon == null || icon.material == "FILLED_MAP") {
            "$path.icon must use FILLED_MAP for a personal map"
        }
        val weight = if ("weight" in map) integer(map["weight"], "$path.weight") else null
        require(weight == null || weight in 0..1_000_000) { "$path.weight must be in 0..1000000" }
        val enchantments = if ("enchantments" in map) {
            require(source is RewardCatalogSource.Treasure || source is RewardCatalogSource.ItemsAdder) {
                "$path.enchantments requires an equipment source"
            }
            val values = strictMap(map["enchantments"], "$path.enchantments")
            require(values.size <= 8) { "$path.enchantments supports at most 8 enchantments" }
            values.mapValues { (key, value) ->
                require(ENCHANTMENT_ID.matches(key)) { "$path.enchantments has invalid id '$key'" }
                integer(value, "$path.enchantments.$key").also {
                    require(it in 1..5) { "$path.enchantments.$key must be in 1..5" }
                }
            }
        } else emptyMap()
        val previewItemsAdder =
            (map["preview-itemsadder"] as? String)
                ?.trim()
                ?.takeIf { ITEMSADDER_ID.matches(it) }
        val tooltipStyle = if ("tooltip-style" in map) {
            requiredString(map["tooltip-style"], "$path.tooltip-style", 160).also {
                require(Regex("[a-z0-9._-]+:[a-z0-9/._-]+").matches(it)) {
                    "$path.tooltip-style must be a namespaced resource key"
                }
            }
        } else null
        return RewardCatalogEntry(id, name, description, rarity, requires, source, icon, weight, enchantments, previewItemsAdder, tooltipStyle)
    }

    /** Old catalogues also named the particle provider on choices and maps that contain a certificate. */
    private fun migrateParticleRequirements(categories: List<RewardCatalogCategory>): List<RewardCatalogCategory> {
        val particleEntries = categories.flatMap { category ->
            category.entries.filter { it.source is RewardCatalogSource.ParticlePreset }.map { category.id to it.id }
        }.toSet()
        if (particleEntries.isEmpty()) return categories

        return categories.map { category ->
            val entries = category.entries.map entryLoop@{ entry ->
                val requires = entry.requires.filterNot { it.equals("PlayerParticles", ignoreCase = true) }
                if (requires.size == entry.requires.size) return@entryLoop entry

                val usesParticlePreset = when (val source = entry.source) {
                    is RewardCatalogSource.ParticlePreset -> true
                    is RewardCatalogSource.Choice -> source.options.any { (it.categoryId to it.entryId) in particleEntries }
                    is RewardCatalogSource.PersonalMap -> (source.rewardCategoryId to source.rewardEntryId) in particleEntries
                    else -> false
                }
                if (usesParticlePreset) entry.copy(requires = requires) else entry
            }
            category.copy(entries = entries)
        }
    }

    private fun validateHierarchy(categories: List<RewardCatalogCategory>) {
        val byId = categories.associateBy { it.id }
        categories.forEach { category ->
            val visited = mutableSetOf(category.id)
            var parent = category.parentId
            while (parent != null) {
                require(visited.add(parent)) { "Reward catalog category cycle at ${category.id}" }
                require(visited.size <= 4) { "Reward catalog hierarchy supports at most 4 levels" }
                parent = (byId[parent] ?: throw invalid("categories.${category.id}.parent", "unknown parent '$parent'")).parentId
            }
            if (categories.any { it.parentId == category.id }) {
                require(category.entries.isEmpty() && category.rolls == null) {
                    "categories.${category.id} is a folder and cannot also contain rewards or rolls"
                }
            }
            category.entries.forEach entryLoop@{ entry ->
                val seal = entry.source as? RewardCatalogSource.Seal ?: return@entryLoop
                val target = byId[seal.categoryId]
                require(target != null && target.id.startsWith("set_") && target.entries.isNotEmpty() &&
                    target.entries.all { it.source is RewardCatalogSource.Treasure || it.source is RewardCatalogSource.ItemsAdder }) {
                    "categories.${category.id}.entries.${entry.id}.seal must reference an equipment collection"
                }
            }
        }
    }

    private fun parseChoiceOptions(raw: Any?, path: String): List<RewardCatalogChoiceRef> {
        val values = raw as? List<*> ?: throw invalid(path, "expected list of option references")
        require(values.size in 3..32) { "$path must contain 3..32 options" }
        val options = values.mapIndexed { index, value ->
            val itemPath = "$path[$index]"
            val map = strictMap(value, itemPath)
            rejectUnknown(map, setOf("id", "category", "entry"), itemPath)
            RewardCatalogChoiceRef(
                id = requiredId(map.required("id", itemPath), "$itemPath.id", ID),
                categoryId = requiredId(map.required("category", itemPath), "$itemPath.category", ID),
                entryId = requiredId(map.required("entry", itemPath), "$itemPath.entry", ID),
            )
        }
        require(options.map { it.id }.distinct().size == options.size) { "$path contains duplicate option ids" }
        require(options.map { it.categoryId to it.entryId }.distinct().size == options.size) {
            "$path contains duplicate reward references"
        }
        return options
    }

    private fun validateChoiceReferences(categories: List<RewardCatalogCategory>) {
        val byCategory = categories.associateBy { it.id }
        categories.flatMap { it.entries }.forEach { entry ->
            val source = entry.source as? RewardCatalogSource.Choice ?: return@forEach
            source.options.forEach { option ->
                val target = byCategory[option.categoryId]?.entries?.firstOrNull { it.id == option.entryId }
                    ?: throw invalid("choice.${option.id}", "unknown reward '${option.categoryId}/${option.entryId}'")
                require(target.source !is RewardCatalogSource.Choice) {
                    "Choice option '${option.id}' cannot reference another choice reward"
                }
                require(target.source is RewardCatalogSource.Treasure ||
                    target.source is RewardCatalogSource.Mount ||
                    target.source is RewardCatalogSource.FurniturePackage ||
                    target.source is RewardCatalogSource.DungeonCase ||
                    target.source is RewardCatalogSource.TravelAnchors ||
                    target.source is RewardCatalogSource.ParticlePreset || target.source is RewardCatalogSource.VeinMinerAccess) {
                    "Choice option '${option.id}' must reference a physical-reward source"
                }
            }
        }
    }

    private fun parsePersonalMap(raw: Any?, path: String): RewardCatalogSource.PersonalMap {
        val map = strictMap(raw, path)
        rejectUnknown(map, setOf("reward", "search", "destinations"), path)
        val reward = strictMap(map.required("reward", path), "$path.reward")
        rejectUnknown(reward, setOf("category", "entry", "rolls"), "$path.reward")
        val prizeRolls = if ("rolls" in reward) {
            integer(reward["rolls"], "$path.reward.rolls").also {
                require(it in 1..PersonalTreasureMapDefinition.MAX_PRIZE_ROLLS) {
                    "$path.reward.rolls must be in 1..${PersonalTreasureMapDefinition.MAX_PRIZE_ROLLS}"
                }
            }
        } else 1
        val searchPolicy = if ("search" in map) {
            require("destinations" !in map) { "$path cannot contain both search and destinations" }
            val search = strictMap(map.getValue("search"), "$path.search")
            rejectUnknown(
                search,
                setOf("server", "world", "radius", "bounds", "min-distance", "additional-worlds"),
                "$path.search",
            )
            val server = requiredString(search.required("server", "$path.search"), "$path.search.server", 48)
            val world = requiredString(search.required("world", "$path.search"), "$path.search.world", 128)
            val additionalWorlds = if ("additional-worlds" in search) {
                val rawWorlds = search.getValue("additional-worlds") as? List<*>
                    ?: throw invalid("$path.search.additional-worlds", "expected list of world names")
                require(rawWorlds.size <= PersonalTreasureMapSearchPolicy.MAX_ADDITIONAL_WORLDS) {
                    "$path.search.additional-worlds supports at most ${PersonalTreasureMapSearchPolicy.MAX_ADDITIONAL_WORLDS} additional worlds"
                }
                val parsedWorlds = rawWorlds.mapIndexed { index, rawWorld ->
                    requiredString(rawWorld, "$path.search.additional-worlds[$index]", 128)
                }
                require(parsedWorlds.distinct().size == parsedWorlds.size) {
                    "$path.search.additional-worlds contains duplicate worlds"
                }
                parsedWorlds.toSet()
            } else emptySet()
            if ("bounds" in search) {
                require("radius" !in search) { "$path.search cannot contain both bounds and radius" }
                val boundsPath = "$path.search.bounds"
                val bounds = strictMap(search.getValue("bounds"), boundsPath)
                rejectUnknown(bounds, setOf("min-x", "max-x", "min-z", "max-z"), boundsPath)
                PersonalTreasureMapSearchPolicy(
                    server = server,
                    world = world,
                    bounds = PersonalTreasureMapBounds(
                        signedInteger(bounds.required("min-x", boundsPath), "$boundsPath.min-x"),
                        signedInteger(bounds.required("max-x", boundsPath), "$boundsPath.max-x"),
                        signedInteger(bounds.required("min-z", boundsPath), "$boundsPath.min-z"),
                        signedInteger(bounds.required("max-z", boundsPath), "$boundsPath.max-z"),
                    ),
                    minDistance = integer(search.required("min-distance", "$path.search"), "$path.search.min-distance"),
                    additionalWorlds = additionalWorlds,
                )
            } else {
                require("min-distance" !in search) { "$path.search.min-distance requires bounds" }
                PersonalTreasureMapSearchPolicy(
                    server,
                    world,
                    integer(search.required("radius", "$path.search"), "$path.search.radius"),
                    additionalWorlds = additionalWorlds,
                )
            }
        } else {
            // Older authored configs carried Spawn coordinates. Validate the shape, then migrate to Survival search.
            val locations = map.required("destinations", path) as? List<*>
                ?: throw invalid("$path.destinations", "expected list")
            require(locations.size in 1..PersonalTreasureMapDefinition.MAX_DESTINATIONS) {
                "$path.destinations must contain 1..${PersonalTreasureMapDefinition.MAX_DESTINATIONS} locations"
            }
            val destinations = locations.mapIndexed { index, rawDestination ->
                val locationPath = "$path.destinations[$index]"
                val destination = strictMap(rawDestination, locationPath)
                rejectUnknown(destination, setOf("server", "world", "x", "y", "z", "hint"), locationPath)
                fun coordinate(key: String): Double = (destination.required(key, locationPath) as? Number)?.toDouble()
                    ?.takeIf(Double::isFinite) ?: throw invalid("$locationPath.$key", "expected finite number")
                PersonalTreasureMapDestination(
                    requiredString(destination["server"], "$locationPath.server", 48),
                    requiredString(destination["world"], "$locationPath.world", 128),
                    coordinate("x"), coordinate("y"), coordinate("z"),
                    requiredString(destination["hint"], "$locationPath.hint", 128),
                )
            }
            require(destinations.distinct().size == destinations.size) { "$path contains duplicate destinations" }
            PersonalTreasureMapSearchPolicy("survival", "world", 96)
        }
        return RewardCatalogSource.PersonalMap(
            requiredId(reward["category"], "$path.reward.category", ID),
            requiredId(reward["entry"], "$path.reward.entry", ID),
            searchPolicy,
            prizeRolls = prizeRolls,
        )
    }

    private fun validateMapReferences(categories: List<RewardCatalogCategory>) {
        val entries = categories.flatMap { category -> category.entries.map { (category.id to it.id) to it } }.toMap()
        entries.values.forEach { entry ->
            val map = entry.source as? RewardCatalogSource.PersonalMap ?: return@forEach
            val target = entries[map.rewardCategoryId to map.rewardEntryId]
                ?: throw invalid("personal-map.${entry.id}", "unknown prize '${map.rewardCategoryId}/${map.rewardEntryId}'")
            require(map.prizeRolls == 1 || target.source is RewardCatalogSource.Treasure) {
                "Personal map '${entry.id}' may roll more than once only from a treasure source"
            }
            require(target.source is RewardCatalogSource.Treasure || target.source is RewardCatalogSource.Mount ||
                target.source is RewardCatalogSource.FurniturePackage || target.source is RewardCatalogSource.DungeonCase ||
                target.source is RewardCatalogSource.TravelAnchors || target.source is RewardCatalogSource.ParticlePreset ||
                target.source is RewardCatalogSource.VeinMinerAccess) {
                "Personal map '${entry.id}' must reference a concrete physical reward; nested maps and choices are unsupported"
            }
        }
    }

    private fun parseTreasure(raw: Any?, path: String): RewardCatalogSource.Treasure {
        val map = strictMap(raw, path)
        rejectUnknown(map, setOf("pool", "id"), path)
        val pool = requiredId(map.required("pool", path), "$path.pool", POOL_ID)
        val id = requiredId(map.required("id", path), "$path.id", TREASURE_ID)
        return RewardCatalogSource.Treasure(pool, id)
    }

    private fun particlePresetId(raw: Any?, path: String): String {
        val id = requiredString(raw, path, ID_LIMIT)
        require(id in ParticlePresetEntitlements.IDS) { "$path is not an approved particle preset" }
        return id
    }

    private fun parseMessages(): RewardCatalogMessages {
        val path = "messages"
        if (!config.exists(path)) return RewardCatalogMessages.DEFAULT
        val map = mapAt(path)
        fun message(key: String, fallback: String) =
            if (key in map) requiredString(map[key], "$path.$key", MESSAGE_LIMIT)
            else bounded(fallback, "$path.$key", MESSAGE_LIMIT)
        return RewardCatalogMessages(
            unavailable = message("unavailable", RewardCatalogMessages.DEFAULT.unavailable),
            inventoryFull = message("inventory-full", RewardCatalogMessages.DEFAULT.inventoryFull),
            given = message("given", RewardCatalogMessages.DEFAULT.given),
            accepted = message("accepted", RewardCatalogMessages.DEFAULT.accepted),
            actionFailed = message("action-failed", RewardCatalogMessages.DEFAULT.actionFailed),
        )
    }

    private fun mapAt(path: String): Map<String, Any?> =
        try {
            strictMap(config.map<Any?>(path), path)
        } catch (failure: ClassCastException) {
            throw invalid(path, "expected map", failure)
        }

    private fun stringList(raw: Any?, path: String): List<String> {
        val list = raw as? List<*> ?: throw invalid(path, "expected list of strings")
        require(list.size <= MAX_DESCRIPTION_LINES) { "$path supports at most $MAX_DESCRIPTION_LINES lines" }
        return list.mapIndexed { index, value ->
            requiredString(value, "$path[$index]", DESCRIPTION_LIMIT)
        }
    }

    private fun pluginList(raw: Any?, path: String): List<String> {
        val values = stringList(raw, path)
        require(values.size <= MAX_REQUIRED_PLUGINS) { "$path supports at most $MAX_REQUIRED_PLUGINS plugins" }
        return values.mapIndexed { index, value ->
            require(PLUGIN_ID.matches(value)) { "$path[$index] has an invalid plugin name" }
            value
        }.distinct()
    }

    private fun material(raw: Any?, path: String): CatalogIconStyle =
        when (raw) {
            is String -> materialStyle(raw, path)
            is Map<*, *> -> {
                val map = strictMap(raw, path)
                val material = materialStyle(requiredString(map.required("material", path), "$path.material", 64), "$path.material")
                val customModelData =
                    if ("custom-model-data" in map) {
                        integer(map["custom-model-data"], "$path.custom-model-data")
                    } else {
                        0
                    }
                CatalogIconStyle(material.material, customModelData)
            }
            else -> throw invalid(path, "expected material string or icon map")
        }

    private fun materialStyle(raw: String, path: String): CatalogIconStyle {
        val rawMaterial = requiredString(raw, path, 64).uppercase(Locale.ROOT).removePrefix("MINECRAFT:")
        val material = Material.matchMaterial(rawMaterial)
            ?: throw invalid(path, "unknown material '$rawMaterial'")
        require(!material.isAir) { "$path cannot use AIR" }
        return CatalogIconStyle(material.name)
    }

    private fun integer(raw: Any?, path: String): Int {
        val value = raw as? Number ?: throw invalid(path, "expected integer")
        val long = value.toLong()
        require(value.toDouble() == long.toDouble() && long in 0..Int.MAX_VALUE) {
            "$path must be a non-negative integer"
        }
        return long.toInt()
    }

    private fun signedInteger(raw: Any?, path: String): Int {
        val value = raw as? Number ?: throw invalid(path, "expected integer")
        val long = value.toLong()
        require(value.toDouble() == long.toDouble() && long in Int.MIN_VALUE..Int.MAX_VALUE) {
            "$path must be an integer"
        }
        return long.toInt()
    }

    private fun optionalIcon(path: String, fallback: CatalogIconStyle): CatalogIconStyle {
        if (!config.exists(path)) return fallback
        return try {
            material(config.map<Any?>(path), path)
        } catch (_: ClassCastException) {
            material(config.stringOrNull(path), path)
        }
    }

    private fun requiredId(raw: Any?, path: String, pattern: Regex): String {
        val value = requiredString(raw, path, ID_LIMIT)
        require(pattern.matches(value)) { "$path has an invalid identifier" }
        return value
    }

    private fun normalizedId(raw: String, kind: String): String {
        require(raw == raw.trim() && ID.matches(raw)) { "Invalid $kind id '$raw'" }
        return raw
    }

    private fun requiredString(raw: Any?, path: String, limit: Int): String {
        require(raw is String) { "$path must be a string" }
        return bounded(raw, path, limit)
    }

    private fun bounded(raw: Any, path: String, limit: Int): String {
        val value = raw.toString().trim()
        require(value.isNotEmpty()) { "$path cannot be blank" }
        require(value.codePointCount(0, value.length) <= limit) { "$path is too long" }
        return value
    }

    private fun strictMap(raw: Any?, path: String): Map<String, Any?> {
        val map = raw as? Map<*, *> ?: throw invalid(path, "expected map")
        return map.entries.associate { (key, value) ->
            require(key is String) { "$path has a non-string key" }
            key to value
        }
    }

    private fun rejectUnknown(map: Map<String, Any?>, allowed: Set<String>, path: String) {
        val unknown = map.keys - allowed
        require(unknown.isEmpty()) { "$path has unknown key(s): ${unknown.sorted().joinToString(", ")}" }
    }

    private fun invalid(path: String, reason: String, cause: Throwable? = null): IllegalArgumentException =
        IllegalArgumentException("Invalid reward catalog $path: $reason", cause)

    private fun Map<String, Any?>.required(key: String, path: String): Any =
        this[key] ?: throw invalid("$path.$key", "is required")

    companion object {
        const val MAX_CATEGORIES = 64
        const val MAX_ENTRIES_PER_CATEGORY = 512
        const val MAX_ENTRIES = 2_000
        private const val TITLE_LIMIT = 160
        private const val DEFAULT_TITLE = "<gold><bold>Сокровищница наград"
        private const val NAME_LIMIT = 120
        private const val DESCRIPTION_LIMIT = 180
        private const val RARITY_LIMIT = 48
        private const val MESSAGE_LIMIT = 180
        private const val ID_LIMIT = 96
        private const val MAX_DESCRIPTION_LINES = 12
        private const val MAX_REQUIRED_PLUGINS = 16
        private val ID = Regex("[a-z][a-z0-9_-]{0,95}")
        private val POOL_ID = Regex("[a-z][a-z0-9_-]{0,63}")
        private val TREASURE_ID = Regex("[a-z0-9][a-z0-9_-]{0,63}")
        private val PRESET_ID = Regex("[a-z][a-z0-9_]{0,63}")
        private val POUCH_ID = PRESET_ID
        private val ITEMSADDER_ID = Regex("[a-z0-9_]+:[a-z0-9_/.-]+")
        private val ENCHANTMENT_ID = Regex("(?:minecraft:)?[a-z_]+")
        private val PLUGIN_ID = Regex("[A-Za-z0-9._-]{1,64}")
        private val SOURCE_KEYS = setOf(
            "treasure", "preset", "particle-preset", "pouch", "seal", "itemsadder", "planned", "mount", "package", "dungeon-case",
            "travel-anchors", "veinminer-access", "choice", "personal-map", "native-crate-key", "drawer-backpack", "kit",
        )

        fun load(dataPath: Path): RewardCatalogModuleConfig =
            RewardCatalogModuleConfig(ConfigManager.ofModule(dataPath, "reward-catalog.yml"))
    }
}
