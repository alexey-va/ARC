package ru.arc.gui

import ru.arc.config.Config
import ru.arc.menu.MenuContract
import ru.arc.menu.MenuElementId
import ru.arc.menu.MenuId
import ru.arc.menu.MenuLayoutParser
import ru.arc.menu.MenuRegionId
import ru.arc.paper.menu.PaperMenuConfiguration
import ru.arc.paper.menu.PaperMenuConfigurationParser
import ru.arc.paper.menu.PaperMenuTextContract
import org.snakeyaml.engine.v2.api.Load
import org.snakeyaml.engine.v2.api.LoadSettings
import java.nio.file.Files
import java.nio.file.Path

/** Stable semantic contract between ARC gameplay code and operator-owned menu YAML. */
object ArcMenuSchema {
    val INVESTIGATION_HUB = MenuId.of("investigation-hub")
    val INVESTIGATION_CASE = MenuId.of("investigation-case")
    val INVESTIGATION_VERDICT = MenuId.of("investigation-verdict")
    val INVESTIGATION_TESTIMONY = MenuId.of("investigation-testimony")
    val SCHEDULED_LIST = MenuId.of("scheduled-list")
    val PERSONAL_LOOT = (1..6).associateWith { MenuId.of("personal-loot-$it") }
    val PARKOUR_ROOT = MenuId.of("parkour-root")
    val PARKOUR_CATEGORY = MenuId.of("parkour-category")
    val ITEM_CATALOG = MenuId.of("item-catalog")
    val FURNITURE_BOOK = MenuId.of("furniture-book")
    val FURNITURE_RECIPE = MenuId.of("furniture-recipe")
    val RECIPE_GRID = MenuRegionId.of("recipe-grid")
    val RECIPE_LOOMS = MenuRegionId.of("recipe-looms")
    val PYLON_CATALOG = MenuId.of("pylon-catalog")
    val PYLON_RESEARCH = MenuId.of("pylon-research")
    val PYLON_ITEMS = MenuRegionId.of("pylon-items")
    val GRAVE_CONTENTS = MenuId.of("grave-contents")
    val INVENTORY_SNAPSHOT = MenuId.of("inventory-snapshot")
    val SCHEDULED_EDIT = MenuId.of("scheduled-edit")
    val BALTOP = MenuId.of("baltop")
    val JOIN_MESSAGES = MenuId.of("join-messages")
    val JOBS_LIST = MenuId.of("jobs-list")
    val JOB_BOOSTS = MenuId.of("job-boosts")
    val BOOST_SHOP = MenuId.of("boost-shop")
    val TREASURE_POOLS = MenuId.of("treasure-pools")
    val TREASURE_POOL = MenuId.of("treasure-pool")
    val TREASURE_EDIT = MenuId.of("treasure-edit")
    val BOARD = MenuId.of("board")
    val BOARD_RATE = MenuId.of("board-rate")
    val BOARD_EDIT = MenuId.of("board-edit")
    val STORE = (2..6).associateWith { MenuId.of("store-$it") }

    val WITNESSES = MenuRegionId.of("witnesses")
    val VERDICTS = MenuRegionId.of("verdicts")
    val SCHEDULED_ENTRIES = MenuRegionId.of("entries")
    val PERSONAL_LOOT_ITEMS = MenuRegionId.of("loot")
    val PARKOUR_CATEGORIES = MenuRegionId.of("categories")
    val PARKOUR_COURSES = MenuRegionId.of("courses")
    val CATALOG_ITEMS = MenuRegionId.of("catalog-items")
    val GRAVE_ITEMS = MenuRegionId.of("grave-items")
    val SNAPSHOT_SLOTS = MenuRegionId.of("snapshot-slots")
    val SNAPSHOT_EXTRA = MenuRegionId.of("snapshot-extra")
    val BALTOP_ENTRIES = MenuRegionId.of("baltop-entries")
    val JOIN_MESSAGE_ENTRIES = MenuRegionId.of("message-entries")
    val JOB_ENTRIES = MenuRegionId.of("jobs")
    val JOB_BOOST_ENTRIES = MenuRegionId.of("boosts")
    val BOOST_SHOP_ENTRIES = MenuRegionId.of("offers")
    val TREASURE_POOL_ENTRIES = MenuRegionId.of("pools")
    val TREASURE_ENTRIES = MenuRegionId.of("treasures")
    val BOARD_ENTRIES = MenuRegionId.of("board-entries")
    val STORE_ITEMS = MenuRegionId.of("store-items")

    private fun elements(vararg ids: String) = ids.mapTo(linkedSetOf(), MenuElementId::of)

    val contracts: Map<MenuId, MenuContract> = linkedMapOf(
        INVESTIGATION_HUB to MenuContract(requiredElements = elements("start", "contracts")),
        INVESTIGATION_CASE to MenuContract(
            requiredElements = elements("next-step", "dossier", "evidence", "return"),
            requiredRegions = setOf(WITNESSES),
        ),
        INVESTIGATION_VERDICT to MenuContract(
            requiredElements = elements("question", "back"),
            requiredRegions = setOf(VERDICTS),
        ),
        INVESTIGATION_TESTIMONY to MenuContract(requiredElements = elements("statement")),
        SCHEDULED_LIST to MenuContract(
            requiredElements = elements("refresh"),
            requiredRegions = setOf(SCHEDULED_ENTRIES),
        ),
        *PERSONAL_LOOT.values.map { menu ->
            menu to MenuContract(requiredRegions = setOf(PERSONAL_LOOT_ITEMS))
        }.toTypedArray(),
        PARKOUR_ROOT to MenuContract(requiredRegions = setOf(PARKOUR_CATEGORIES)),
        PARKOUR_CATEGORY to MenuContract(
            requiredElements = elements("back"),
            requiredRegions = setOf(PARKOUR_COURSES),
        ),
        ITEM_CATALOG to MenuContract(
            requiredElements = elements("back", "previous", "page", "next"),
            requiredRegions = setOf(CATALOG_ITEMS),
        ),
        FURNITURE_BOOK to MenuContract(
            requiredElements = elements("home", "garden", "fabric", "back", "next", "ideas"),
            optionalElements = elements("previous", "page"),
            requiredRegions = setOf(CATALOG_ITEMS),
        ),
        FURNITURE_RECIPE to MenuContract(
            requiredElements = elements("station", "result", "back"),
            optionalElements = elements("arrow"),
            requiredRegions = setOf(RECIPE_GRID, RECIPE_LOOMS),
        ),
        PYLON_CATALOG to MenuContract(
            requiredElements = elements("help", "search", "filter", "back", "previous", "page", "next"),
            requiredRegions = setOf(PYLON_ITEMS),
        ),
        PYLON_RESEARCH to MenuContract(
            requiredElements = elements("help", "focus", "learn", "back", "previous", "page", "next"),
            requiredRegions = setOf(PYLON_ITEMS),
        ),
        GRAVE_CONTENTS to MenuContract(
            requiredElements = elements("summary", "claim", "previous", "next"),
            requiredRegions = setOf(GRAVE_ITEMS),
        ),
        INVENTORY_SNAPSHOT to MenuContract(
            requiredElements = elements("summary", "back", "load"),
            requiredRegions = setOf(SNAPSHOT_SLOTS, SNAPSHOT_EXTRA),
        ),
        SCHEDULED_EDIT to MenuContract(
            requiredElements = elements("command", "id", "schedule-value", "schedule-type", "servers", "enabled", "back", "save"),
            optionalElements = elements("run-now"),
        ),
        BALTOP to MenuContract(
            requiredElements = elements("back", "previous", "next"),
            requiredRegions = setOf(BALTOP_ENTRIES),
        ),
        JOIN_MESSAGES to MenuContract(
            requiredElements = elements("back", "previous", "switch", "next"),
            requiredRegions = setOf(JOIN_MESSAGE_ENTRIES),
        ),
        JOBS_LIST to MenuContract(
            requiredElements = elements("back", "buy"),
            requiredRegions = setOf(JOB_ENTRIES),
        ),
        JOB_BOOSTS to MenuContract(
            requiredElements = elements("back", "buy"),
            requiredRegions = setOf(JOB_BOOST_ENTRIES),
        ),
        BOOST_SHOP to MenuContract(
            requiredElements = elements("type", "back"),
            requiredRegions = setOf(BOOST_SHOP_ENTRIES),
        ),
        TREASURE_POOLS to MenuContract(
            requiredElements = elements("back", "previous", "next", "create"),
            requiredRegions = setOf(TREASURE_POOL_ENTRIES),
        ),
        TREASURE_POOL to MenuContract(
            requiredElements = elements("back", "previous", "next", "messages", "add-item", "add-money", "add-command", "delete"),
            requiredRegions = setOf(TREASURE_ENTRIES),
        ),
        TREASURE_EDIT to MenuContract(
            requiredElements = elements("weight", "messages", "delete", "back"),
            optionalElements = elements("amount"),
        ),
        BOARD to MenuContract(
            requiredElements = elements("back", "previous", "next", "publish"),
            requiredRegions = setOf(BOARD_ENTRIES),
        ),
        BOARD_RATE to MenuContract(requiredElements = elements("up", "down", "report", "back")),
        BOARD_EDIT to MenuContract(
            requiredElements = elements("title", "description", "color", "icon", "type", "back", "publish"),
            optionalElements = elements("delete"),
        ),
        *STORE.values.map { menu ->
            menu to MenuContract(
                requiredElements = elements("back"),
                requiredRegions = setOf(STORE_ITEMS),
            )
        }.toTypedArray(),
    )

    val textContracts: Map<String, PaperMenuTextContract> = mapOf(
        "snapshot-summary" to PaperMenuTextContract(values = setOf("player", "date", "server", "cause", "id"), flags = setOf("copy")),
        "snapshot-back" to PaperMenuTextContract(),
        "snapshot-load" to PaperMenuTextContract(flags = setOf("copy", "legacy", "view-only")),
        "snapshot-empty" to PaperMenuTextContract(values = setOf("slot")),
        "background" to PaperMenuTextContract(),
        "store-back" to PaperMenuTextContract(),
        "investigation-start" to PaperMenuTextContract(
            values = setOf("fee", "reward", "duration", "cooldown", "action"),
        ),
        "investigation-contracts" to PaperMenuTextContract(values = setOf("action")),
        "investigation-next-step" to PaperMenuTextContract(
            values = setOf("time", "clues"),
            repeats = mapOf("directions" to setOf("line"), "warnings" to setOf("line")),
        ),
        "investigation-dossier" to PaperMenuTextContract(
            values = setOf("title"),
            repeats = mapOf("dossier" to setOf("line")),
        ),
        "investigation-evidence" to PaperMenuTextContract(
            flags = setOf("has-links"),
            repeats = mapOf("timeline" to setOf("line"), "links" to setOf("line")),
        ),
        "investigation-return" to PaperMenuTextContract(
            values = setOf("clues", "missing", "action"),
            flags = setOf("ready"),
        ),
        "investigation-witness" to PaperMenuTextContract(
            values = setOf("name", "location"),
            flags = setOf("collected"),
            repeats = mapOf("body" to setOf("line")),
        ),
        "investigation-question" to PaperMenuTextContract(values = setOf("question")),
        "investigation-verdict" to PaperMenuTextContract(
            values = setOf("title"),
            flags = setOf("ready"),
            repeats = mapOf("explanation" to setOf("line")),
        ),
        "investigation-back" to PaperMenuTextContract(values = setOf("action")),
        "investigation-testimony" to PaperMenuTextContract(
            values = setOf("name"),
            repeats = mapOf("testimony" to setOf("line")),
        ),
        "investigation-verdict-one" to verdictContract(),
        "investigation-verdict-two" to verdictContract(),
        "investigation-verdict-three" to verdictContract(),
        "investigation-verdict-four" to verdictContract(),
        "investigation-verdict-five" to verdictContract(),
        "scheduled-refresh" to PaperMenuTextContract(),
        "scheduled-entry-enabled" to scheduledEntryContract(),
        "scheduled-entry-disabled" to scheduledEntryContract(),
        "parkour-category" to PaperMenuTextContract(
            values = setOf("category", "ready"),
            repeats = mapOf("description" to setOf("line")),
        ),
        "parkour-course" to PaperMenuTextContract(
            values = setOf("course", "checkpoints", "players"),
            flags = setOf("completed"),
        ),
        "parkour-back" to PaperMenuTextContract(),
        "catalog-root-entry" to PaperMenuTextContract(
            values = setOf("name", "categories", "items", "action"),
            repeats = mapOf("description" to setOf("line")),
        ),
        "catalog-category" to PaperMenuTextContract(values = setOf("name", "items", "action")),
        "catalog-preview" to PaperMenuTextContract(
            values = setOf("name", "id", "action"),
            repeats = mapOf("original" to setOf("line")),
        ),
        "catalog-back" to PaperMenuTextContract(),
        "pylon-help" to PaperMenuTextContract(values = setOf("balance", "progress")),
        "pylon-search" to PaperMenuTextContract(values = setOf("query")),
        "pylon-filter" to PaperMenuTextContract(values = setOf("following", "selection")),
        "pylon-dialog" to PaperMenuTextContract(),
        "pylon-previous" to PaperMenuTextContract(),
        "pylon-next" to PaperMenuTextContract(),
        "pylon-previous-off" to PaperMenuTextContract(),
        "pylon-next-off" to PaperMenuTextContract(),
        "pylon-page" to PaperMenuTextContract(values = setOf("page", "pages", "summary")),
        "pylon-learn" to PaperMenuTextContract(values = setOf("balance", "price", "technology")),
        "pylon-locked" to PaperMenuTextContract(values = setOf("balance", "condition", "reason")),
        "pylon-done" to PaperMenuTextContract(values = setOf("technology")),
        "pylon-back" to PaperMenuTextContract(),
        "pylon-focus" to PaperMenuTextContract(values = setOf("original", "summary", "technology")),
        "pylon-empty" to PaperMenuTextContract(values = setOf("reason", "suggestion")),
        "recipe-home" to PaperMenuTextContract(values = setOf("count")),
        "recipe-garden" to PaperMenuTextContract(values = setOf("count")),
        "recipe-fabric" to PaperMenuTextContract(values = setOf("count")),
        "recipe-next" to PaperMenuTextContract(values = setOf("page", "pages")),
        "recipe-ideas" to PaperMenuTextContract(),
        "recipe-return" to PaperMenuTextContract(),
        "recipe-previous" to PaperMenuTextContract(),
        "recipe-arrow" to PaperMenuTextContract(),
        "recipe-empty" to PaperMenuTextContract(),
        "recipe-missing" to PaperMenuTextContract(),
        "recipe-table" to PaperMenuTextContract(),
        "recipe-workshop" to PaperMenuTextContract(values = setOf("machine", "game")),
        "recipe-loom" to PaperMenuTextContract(),
        "recipe-loom-choice" to PaperMenuTextContract(
            values = setOf("machine", "size", "hits", "amount", "action", "game"),
        ),
        "catalog-previous" to PaperMenuTextContract(),
        "catalog-page" to PaperMenuTextContract(values = setOf("page", "pages", "shown", "total")),
        "catalog-next" to PaperMenuTextContract(),
        "graves-contents-summary" to PaperMenuTextContract(
            values = setOf("owner", "world", "experience", "expiry", "page", "pages"),
            flags = setOf("read-only"),
        ),
        "graves-contents-claim" to PaperMenuTextContract(flags = setOf("claimable")),
        "graves-contents-previous" to PaperMenuTextContract(),
        "graves-contents-next" to PaperMenuTextContract(),
        "scheduled-edit-command" to PaperMenuTextContract(values = setOf("command")),
        "scheduled-edit-id" to PaperMenuTextContract(values = setOf("id")),
        "scheduled-edit-value-cron" to PaperMenuTextContract(values = setOf("value", "hint"), flags = setOf("weekly")),
        "scheduled-edit-value-interval" to PaperMenuTextContract(values = setOf("value", "hint"), flags = setOf("weekly")),
        "scheduled-edit-value-time" to PaperMenuTextContract(values = setOf("value", "hint"), flags = setOf("weekly")),
        "scheduled-edit-type" to PaperMenuTextContract(values = setOf("type")),
        "scheduled-edit-servers" to PaperMenuTextContract(values = setOf("servers")),
        "scheduled-edit-enabled" to PaperMenuTextContract(flags = setOf("enabled")),
        "scheduled-edit-enabled-on" to PaperMenuTextContract(),
        "scheduled-edit-enabled-off" to PaperMenuTextContract(),
        "scheduled-edit-back" to PaperMenuTextContract(),
        "scheduled-edit-run-now" to PaperMenuTextContract(),
        "scheduled-edit-save" to PaperMenuTextContract(),
        "baltop-entry" to PaperMenuTextContract(values = setOf("player", "balance")),
        "baltop-back" to PaperMenuTextContract(),
        "menu-previous" to PaperMenuTextContract(),
        "menu-next" to PaperMenuTextContract(),
        "join-message-entry" to PaperMenuTextContract(
            values = setOf("name"),
            repeats = mapOf("lore" to setOf("line")),
        ),
        "join-message-switch" to PaperMenuTextContract(values = setOf("mode")),
        "join-message-back" to PaperMenuTextContract(),
        "jobs-entry" to PaperMenuTextContract(values = setOf("job", "exp", "money", "points")),
        "jobs-back" to PaperMenuTextContract(),
        "jobs-buy" to PaperMenuTextContract(),
        "job-base-boost" to PaperMenuTextContract(values = setOf("type", "boost")),
        "job-player-boost" to PaperMenuTextContract(values = setOf("type", "amount", "expire", "id")),
        "boost-shop-type" to PaperMenuTextContract(values = setOf("type")),
        "boost-shop-offer" to PaperMenuTextContract(
            values = setOf("name", "price", "boost", "currency", "permission", "time", "type", "job", "player-currency", "currency-lack"),
            flags = setOf("owned", "no-permission", "no-funds", "available"),
            repeats = mapOf("details" to setOf("line")),
        ),
        "treasure-pool-entry" to PaperMenuTextContract(values = setOf("pool", "size", "weight")),
        "treasure-create-pool" to PaperMenuTextContract(),
        "treasure-pool-messages" to PaperMenuTextContract(
            values = setOf("count"), flags = setOf("empty"), repeats = mapOf("messages" to setOf("line")),
        ),
        "treasure-action" to PaperMenuTextContract(values = setOf("name", "action")),
        "treasure-delete-pool" to PaperMenuTextContract(),
        "treasure-entry" to PaperMenuTextContract(
            values = setOf("name", "type", "weight"), repeats = mapOf("original" to setOf("line")),
        ),
        "treasure-edit-weight" to PaperMenuTextContract(values = setOf("weight")),
        "treasure-edit-amount" to PaperMenuTextContract(values = setOf("name", "value")),
        "treasure-edit-messages" to PaperMenuTextContract(
            values = setOf("count"), flags = setOf("empty"), repeats = mapOf("messages" to setOf("line")),
        ),
        "treasure-edit-delete" to PaperMenuTextContract(),
        "treasure-back" to PaperMenuTextContract(),
        "board-contract" to PaperMenuTextContract(values = setOf("name", "author", "status", "item", "accepted", "reserved", "target", "progress", "remaining", "payout", "base", "growth", "budget", "ends", "action")),
        "board-contract-empty" to PaperMenuTextContract(values = setOf("state", "budget")),
        "board-previous" to PaperMenuTextContract(),
        "board-next" to PaperMenuTextContract(),
        "board-publish" to PaperMenuTextContract(values = setOf("cost")),
        "board-back" to PaperMenuTextContract(),
        "board-rate-action" to PaperMenuTextContract(values = setOf("name"), flags = setOf("applied")),
        "board-rate-back" to PaperMenuTextContract(),
        "board-edit-field" to PaperMenuTextContract(values = setOf("name", "value", "action"), repeats = mapOf("details" to setOf("line"))),
        "board-edit-color" to PaperMenuTextContract(values = setOf("color")),
        "board-edit-type" to PaperMenuTextContract(values = setOf("type")),
        "board-edit-icon" to PaperMenuTextContract(),
        "board-edit-submit" to PaperMenuTextContract(values = setOf("action", "cost")),
        "board-edit-delete" to PaperMenuTextContract(flags = setOf("confirm")),
    )

    private fun verdictContract() = PaperMenuTextContract(
        values = setOf("title"),
        flags = setOf("ready"),
        repeats = mapOf("explanation" to setOf("line")),
    )

    private fun scheduledEntryContract() = PaperMenuTextContract(
        values = setOf("id", "schedule", "command", "servers", "action"),
    )
}

object ArcMenuConfiguration {
    const val RESOURCE = "guis/menus.yml"

    private const val LAYOUT_ROOT = "menus.layouts"
    private const val TEMPLATE_ROOT = "menus.templates"

    /** Templates that host feature code renders directly rather than through a layout reference. */
    private val requiredTemplates = setOf(
        "pylon-done", "pylon-locked", "pylon-previous-off", "pylon-next-off", "pylon-empty",
        "snapshot-empty",
        "investigation-witness",
        "investigation-verdict-one",
        "investigation-verdict-two",
        "investigation-verdict-three",
        "investigation-verdict-four",
        "investigation-verdict-five",
        "scheduled-entry-enabled",
        "scheduled-entry-disabled",
        "parkour-category",
        "parkour-course",
        "catalog-root-entry",
        "catalog-category",
        "catalog-preview",
        "recipe-empty", "recipe-missing", "recipe-table", "recipe-loom", "recipe-loom-choice", "recipe-workshop",
        "scheduled-edit-value-cron",
        "scheduled-edit-value-interval",
        "scheduled-edit-value-time",
        "scheduled-edit-enabled-on",
        "scheduled-edit-enabled-off",
        "baltop-entry",
        "join-message-entry",
        "jobs-entry",
        "job-base-boost",
        "job-player-boost",
        "boost-shop-offer",
        "treasure-pool-entry",
        "treasure-entry",
        "board-contract",
        "board-contract-empty",
        "board-edit-field",
    )

    private val childTemplatePrefixes = setOf(
        "elite-loot-",
        "lost-loot-",
        "em-shop-",
        "contract-desk-",
        "contracts-",
    )

    fun load(dataRoot: Path): PaperMenuConfiguration {
        return bind(project(Config(dataRoot, RESOURCE)))
    }

    /** Worker-only. Save additions to the full shared file before filtering this private copy. */
    internal fun prepare(dataRoot: Path): Config =
        project(Config.loadWithBundledDefaults(dataRoot, RESOURCE))

    private fun project(config: Config): Config = config
        .let(::withScreenDefaults)
        .let(::filterToArcMenus)
        .let(::withoutLegacyBaltopOptions)
        .let(::withSnapshotDefaults)

    internal fun bind(config: Config): PaperMenuConfiguration = parse(config)

    /** Retire the old bank presentation from the in-memory view of existing catalogs. */
    private fun withoutLegacyBaltopOptions(config: Config): Config {
        config.removeKey("$LAYOUT_ROOT.baltop.elements.sort")
        config.removeKey("$TEMPLATE_ROOT.baltop-sort")

        val entry = "$TEMPLATE_ROOT.baltop-entry"
        val retiredTags = Regex("</?(bank|total)(?=[>:])", RegexOption.IGNORE_CASE)
        val name = config.stringOrNull("$entry.name")
        if (name != null && retiredTags.containsMatchIn(name)) {
            config.setString("$entry.name", "<gold><player>")
        }

        fun loreText(line: Any?): String? = when (line) {
            is String -> line
            is Map<*, *> -> line["text"] as? String
            else -> null
        }

        val lore = config.map<Any>(entry, emptyMap())["lore"] as? List<*> ?: return config
        val currentLore = lore.filterNot { loreText(it)?.let(retiredTags::containsMatchIn) == true }
        if (currentLore.size != lore.size) {
            val trimmedLore = currentLore
                .dropWhile { loreText(it)?.isBlank() == true }
                .dropLastWhile { loreText(it)?.isBlank() == true }
            config.setStructured(
                "$entry.lore",
                trimmedLore.ifEmpty { listOf("<gray>Баланс: <green><balance><white>💰") },
            )
        }
        return config
    }

    /** Overlay the newly added inspector without replacing or saving operator-defined layouts. */
    private fun withSnapshotDefaults(config: Config): Config {
        val path = "$LAYOUT_ROOT.inventory-snapshot"
        val templateIds = listOf("snapshot-summary", "snapshot-back", "snapshot-empty", "snapshot-load")
        if (config.exists("$path.elements.load") && config.exists("$path.regions.snapshot-extra") && templateIds.all { config.exists("$TEMPLATE_ROOT.$it") }) return config
        val bundled = requireNotNull(javaClass.classLoader.getResourceAsStream(RESOURCE)).use { stream ->
            Load(LoadSettings.builder().build()).loadFromInputStream(stream) as Map<*, *>
        }
        val menus = bundled["menus"] as Map<*, *>
        val layout = (menus["layouts"] as Map<*, *>)["inventory-snapshot"] as Map<*, *>
        if (!config.exists(path)) config.setStructured(path, layout)
        else if (!config.exists("$path.elements.load") || !config.exists("$path.regions.snapshot-extra")) {
            // Locate free slots using the same parser as the runtime, including operator-defined positions and patterns.
            val menu = ArcMenuSchema.INVENTORY_SNAPSHOT
            val oldContracts = ArcMenuSchema.contracts + (menu to MenuContract(allowUnknownElements = true, allowUnknownRegions = true))
            val existing = MenuLayoutParser.require(config, LAYOUT_ROOT, oldContracts).require(menu)
            val free = (0 until existing.rows * 9).toMutableSet()
            existing.elements.values.forEach { element -> element.slots.forEach { free.remove(it.index) } }
            existing.regions.values.forEach { region -> region.slots.forEach { free.remove(it.index) } }
            fun reserve(preferred: Int): Int {
                val slot = preferred.takeIf(free::contains) ?: free.lastOrNull()
                    ?: error("inventory-snapshot needs a free slot for its new load or equipment controls")
                free.remove(slot)
                return slot
            }
            if (!config.exists("$path.elements.load")) {
                config.setStructured("$path.elements.load", mapOf("slot" to reserve(53), "template" to "snapshot-load"))
            }
            if (!config.exists("$path.regions.snapshot-extra")) {
                config.setStructured("$path.regions.snapshot-extra", mapOf("slots" to listOf(reserve(5), reserve(6))))
            }
        }
        val templates = menus["templates"] as Map<*, *>
        templateIds.filterNot { config.exists("$TEMPLATE_ROOT.$it") }.forEach {
            config.setStructured("$TEMPLATE_ROOT.$it", requireNotNull(templates[it]))
        }
        return config
    }

    /** Overlay missing screens in older operator catalogs without rewriting their files. */
    private fun withScreenDefaults(config: Config): Config {
        val missing = listOf("grave-contents", "furniture-book", "furniture-recipe", "pylon-catalog", "pylon-research")
            .filterNot { config.exists("$LAYOUT_ROOT.$it") }
        val looms = "$LAYOUT_ROOT.furniture-recipe.regions.recipe-looms"
        val ideas = "$LAYOUT_ROOT.furniture-book.elements.ideas"
        if (missing.isEmpty() && config.exists(ideas) && config.exists("$TEMPLATE_ROOT.recipe-ideas") &&
            config.exists(looms) && config.exists("$TEMPLATE_ROOT.recipe-loom-choice") &&
            config.exists("$TEMPLATE_ROOT.recipe-workshop") &&
            ArcMenuSchema.textContracts.keys.filter { it.startsWith("pylon-") }.all { config.exists("$TEMPLATE_ROOT.$it") }
        ) return config
        val bundled = requireNotNull(javaClass.classLoader.getResourceAsStream(RESOURCE)).use { stream ->
            Load(LoadSettings.builder().build()).loadFromInputStream(stream) as Map<*, *>
        }
        val menus = bundled["menus"] as Map<*, *>
        val layouts = menus["layouts"] as Map<*, *>
        missing.forEach { config.setStructured("$LAYOUT_ROOT.$it", requireNotNull(layouts[it])) }
        if (!config.exists(ideas)) {
            val book = layouts["furniture-book"] as Map<*, *>
            config.setStructured(ideas, requireNotNull((book["elements"] as Map<*, *>)["ideas"]))
        }
        if (!config.exists(looms)) {
            val recipe = layouts["furniture-recipe"] as Map<*, *>
            config.setStructured(looms, requireNotNull((recipe["regions"] as Map<*, *>)["recipe-looms"]))
        }
        val templates = menus["templates"] as Map<*, *>
        for ((key, template) in templates) {
            val id = key as String
            val bundledTemplate = id.startsWith("graves-contents-") || id.startsWith("recipe-") || id.startsWith("pylon-")
            if (bundledTemplate && !config.exists("$TEMPLATE_ROOT.$id")) {
                config.setStructured("$TEMPLATE_ROOT.$id", requireNotNull(template))
            }
        }
        return config
    }

    /**
     * Keep host validation away from extracted plugin layouts and their reserved
     * template namespaces. Preserve other operator-defined templates, including
     * those not referenced by a bundled layout. Never save this filtered view.
     */
    private fun filterToArcMenus(config: Config): Config {
        val hostLayouts = ArcMenuSchema.contracts.keys.mapTo(hashSetOf()) { it.value }
        config.keys(LAYOUT_ROOT)
            .filterNot(hostLayouts::contains)
            .forEach { config.removeKey("$LAYOUT_ROOT.$it") }

        config.keys(TEMPLATE_ROOT)
            .filter { template -> childTemplatePrefixes.any { prefix -> template.startsWith(prefix) } }
            .forEach { config.removeKey("$TEMPLATE_ROOT.$it") }
        return config
    }

    internal fun loadResource(classLoader: ClassLoader): PaperMenuConfiguration {
        val root = Files.createTempDirectory("arc-menu-resource")
        val target = root.resolve(RESOURCE)
        Files.createDirectories(target.parent)
        classLoader.getResourceAsStream(RESOURCE).use { source ->
            requireNotNull(source) { "Bundled $RESOURCE is missing" }
            Files.copy(source, target)
        }
        return load(root)
    }

    private fun parse(config: Config): PaperMenuConfiguration =
        PaperMenuConfigurationParser.require(
            config,
            LAYOUT_ROOT,
            TEMPLATE_ROOT,
            ArcMenuSchema.contracts,
            requiredTemplates = requiredTemplates,
            textContracts = ArcMenuSchema.textContracts,
        )
}
