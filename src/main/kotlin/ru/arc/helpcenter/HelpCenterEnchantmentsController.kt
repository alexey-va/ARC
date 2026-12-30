package ru.arc.helpcenter

import net.kyori.adventure.text.Component
import net.kyori.adventure.text.format.TextDecoration
import net.kyori.adventure.text.minimessage.MiniMessage
import net.kyori.adventure.text.minimessage.tag.resolver.Placeholder
import net.kyori.adventure.text.minimessage.tag.resolver.TagResolver
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer
import org.bukkit.entity.Player
import ru.arc.board.guis.withBoardHeading
import ru.arc.core.LifecycleTaskScope
import ru.arc.core.whenCompleteSync
import ru.arc.enchanting.EnchantingModule
import ru.arc.gui.DialogVillageFiller
import ru.arc.paper.menu.DialogDecoration
import ru.arc.paper.menu.DialogTables
import ru.arc.paper.menu.DialogTextLayout
import ru.arc.paper.menu.PaperDialogActionId
import ru.arc.paper.menu.PaperDialogBody
import ru.arc.paper.menu.PaperDialogButton
import ru.arc.paper.menu.PaperDialogClickContext
import ru.arc.paper.menu.PaperDialogInputId
import ru.arc.paper.menu.PaperDialogScreen
import ru.arc.paper.menu.PaperDialogTextInput
import java.util.Locale
import java.util.concurrent.CompletableFuture

/** Player-facing catalogue and verified usage guide for the active AE registry. */
internal class HelpCenterEnchantmentsController(
    private val settings: HelpCenterSettings,
    private val guide: HelpCenterEnchantmentsGuideSettings,
    private val navigation: HelpCenterNavigation,
    private val show: (Player, PaperDialogScreen) -> Unit,
    private val executeInventory: (Player, String) -> Boolean,
    private val catalog: () -> HelpCenterEnchantmentsCatalog = HelpCenterEnchantmentsCatalog::fromAeApi,
    private val canPurchase: (Player, String) -> Boolean = EnchantingModule::canPurchase,
    private val openPurchase: (Player, String, () -> Unit) -> Boolean = EnchantingModule::openPurchase,
    private val openRandomShop: (Player, () -> Unit) -> Boolean = EnchantingModule::openRandomShop,
    private val acquisition: (String) -> CompletableFuture<HelpCenterEnchantmentAcquisition> = HelpCenterEnchantmentSources::describeAsync,
) : AutoCloseable {
    private val miniMessage = MiniMessage.miniMessage()
    private val plainText = PlainTextComponentSerializer.plainText()
    private val presentation = HelpCenterPresentation(settings)
    private val theme = if (settings.decorationFont == "arc:dialog_ui") DialogDecoration.library() else null
    private val tasks = LifecycleTaskScope()

    fun open(player: Player, returnTo: () -> Unit) {
        openOverview(player, returnTo, catalog())
    }

    fun openEntry(player: Player, id: String, returnTo: () -> Unit) {
        val snapshot = catalog()
        val entry = snapshot.entries.firstOrNull { it.id.equals(id, ignoreCase = true) }
        if (!snapshot.available || entry == null) return openOverview(player, returnTo, snapshot)
        openDetails(player, snapshot, returnTo, entry, direct = true) { openOverview(player, returnTo, snapshot) }
    }

    private fun openOverview(player: Player, returnTo: () -> Unit, snapshot: HelpCenterEnchantmentsCatalog) {
        navigation.visit(player) { openOverview(player, returnTo, snapshot) }
        val overview = when {
            !snapshot.available -> "ui.unavailable-body"
            snapshot.entries.isEmpty() -> "ui.empty-catalog"
            else -> "ui.overview"
        }
        val buttons = buildList {
            if (snapshot.available && snapshot.entries.isNotEmpty()) {
                add(button("search", "ui.search-label", "ui.search-tooltip") {
                    openResults(player, snapshot, returnTo, HelpCenterEnchantmentsEquipment.ALL, "", 0)
                })
            }
            if (canOpenEnchanter(player, snapshot)) add(button("enchanter", "ui.enchanter-label", "ui.enchanter-tooltip") {
                val overview = { openOverview(player, returnTo, snapshot) }
                if (!canOpenEnchanter(player, snapshot) || !openRandomShop(player, overview)) overview()
            })
            add(button("special", "ui.special-label", "ui.special-tooltip") {
                openSpecialItems(player, snapshot, returnTo)
            })
            add(button("acquisition", "ui.acquisition-label", "ui.acquisition-tooltip") {
                openAcquisition(player, snapshot, returnTo)
            })
            add(button("recycle", "ui.recycle-label", "ui.recycle-tooltip") {
                executeInventory(player, "tinkerer")
            })
            add(button("alchemy", "ui.alchemy-label", "ui.alchemy-tooltip") {
                executeInventory(player, "alchemist")
            })
        }
        show(
            player,
            PaperDialogScreen(
                id = "help.enchantments",
                title = text(if (snapshot.available) "ui.title" else "ui.unavailable-title"),
                body = listOf(presentation.panel(text(overview), WIDTH, DialogTables.PanelSkin.ORNATE)),
                buttons = buttons,
                columns = 2,
                exitButton = back(returnTo),
            ).withBoardHeading(theme),
        )
    }

    private fun openEquipment(
        player: Player,
        snapshot: HelpCenterEnchantmentsCatalog,
        returnTo: () -> Unit,
        query: String,
        selected: HelpCenterEnchantmentsEquipment,
        returnPage: Int,
        requestedPage: Int = 0,
    ) {
        val categories = HelpCenterEnchantmentsEquipment.entries
        val pages = (categories.size + EQUIPMENT_PAGE_SIZE - 1) / EQUIPMENT_PAGE_SIZE
        val page = requestedPage.coerceIn(0, pages - 1)
        fun visit(target: Int) = openEquipment(player, snapshot, returnTo, query, selected, returnPage, target)
        navigation.visit(player) { visit(page) }
        val buttons = buildList {
            categories.drop(page * EQUIPMENT_PAGE_SIZE).take(EQUIPMENT_PAGE_SIZE).forEach { category ->
                val label = text("ui.${category.configKey}")
                val name = if (category == selected) text("ui.equipment-selected", "name" to plainText.serialize(label))
                    else label.append(Component.text(" ›"))
                add(PaperDialogButton(PaperDialogActionId.of("equip_${category.ordinal}"), name, width = COLUMN) {
                    openResults(player, snapshot, returnTo, category, query, 0)
                })
            }
            if (page > 0) add(button("previous", "ui.page-previous") { visit(page - 1) })
            if (page + 1 < pages) add(button("next", "ui.page-next") { visit(page + 1) })
        }
        show(player, PaperDialogScreen(
            id = "help.enchantments.equipment",
            title = text("ui.equipment-title"),
            body = listOf(PaperDialogBody(text("ui.equipment-summary",
                "equipment" to plainText.serialize(text("ui.${selected.configKey}")),
                "page" to (page + 1).toString(), "pages" to pages.toString()), WIDTH)),
            buttons = buttons,
            exitButton = back { openResults(player, snapshot, returnTo, selected, query, returnPage) },
            columns = 2,
        ).withBoardHeading(theme))
    }

    private fun openResults(
        player: Player,
        snapshot: HelpCenterEnchantmentsCatalog,
        returnTo: () -> Unit,
        equipment: HelpCenterEnchantmentsEquipment,
        query: String,
        requestedPage: Int,
    ) {
        val normalizedQuery = query.trim().take(MAX_QUERY_LENGTH)
        val results = snapshot.search(normalizedQuery, equipment)
        // A field and six rows of two buttons fit at 320×240, including both navigation buttons.
        val pages = ((results.size + PAGE_SIZE - 1) / PAGE_SIZE).coerceAtLeast(1)
        val page = requestedPage.coerceIn(0, pages - 1)
        val entries = results.drop(page * PAGE_SIZE).take(PAGE_SIZE)
        fun refresh(value: String, target: Int) = openResults(player, snapshot, returnTo, equipment, value, target)
        fun current(context: PaperDialogClickContext) =
            context.text(SEARCH_INPUT)?.trim()?.take(MAX_QUERY_LENGTH) ?: normalizedQuery
        // Core reopens this visit on Back from the filter, including text typed before pressing Find.
        var returnQuery = normalizedQuery
        fun returnPage() = if (returnQuery == normalizedQuery) page else 0
        navigation.visit(player) { refresh(returnQuery, returnPage()) }
        val buttons = buildList {
            add(contextButton("search_submit", "ui.search-submit") { refresh(current(it), 0) })
            add(contextButton("equipment", "ui.catalog-label", "ui.catalog-tooltip") {
                returnQuery = current(it)
                openEquipment(player, snapshot, returnTo, returnQuery, equipment, returnPage())
            })
            entries.forEachIndexed { index, enchantment ->
                add(PaperDialogButton(
                    PaperDialogActionId.of("enchant_$index"),
                    resultLabel(snapshot, enchantment),
                    text("ui.entry-tooltip",
                        "name" to enchantment.catalogName,
                        "group" to groupLabel(enchantment.group),
                        "level" to enchantment.maxLevel.toString(),
                        "materials" to materialSummary(enchantment),
                        "effect" to enchantment.description,
                    ),
                    width = COLUMN,
                ) {
                    openDetails(player, snapshot, returnTo, enchantment) { refresh(normalizedQuery, page) }
                })
            }
            if (page > 0) add(button("previous", "ui.page-previous") { refresh(normalizedQuery, page - 1) })
            if (page + 1 < pages) add(button("next", "ui.page-next") { refresh(normalizedQuery, page + 1) })
        }
        val summary = text("ui.search-summary", "count" to results.size.toString(),
            "page" to (page + 1).toString(), "pages" to pages.toString())
        show(player, PaperDialogScreen(
            id = "help.enchantments.results",
            title = text(if (equipment == HelpCenterEnchantmentsEquipment.ALL) "ui.search-title" else "ui.${equipment.configKey}"),
            body = if (results.isEmpty()) listOf(presentation.panel(text("ui.search-empty"), WIDTH)) else emptyList(),
            inputs = listOf(PaperDialogTextInput(
                SEARCH_INPUT,
                text("ui.search-input").append(Component.space()).append(summary),
                initial = normalizedQuery,
                maxLength = MAX_QUERY_LENGTH,
                width = GRID,
            )),
            buttons = buttons,
            exitButton = back { openOverview(player, returnTo, snapshot) },
            columns = 2,
        ).withBoardHeading(theme))
    }

    /** Keep the distinguishing equipment visible. Hover and details always show the complete AE name. */
    private fun resultLabel(snapshot: HelpCenterEnchantmentsCatalog, item: HelpCenterEnchantment): Component {
        val max = COLUMN - 4 - DialogDecoration.BUTTON_TEXT_X
        fun fits(label: Component) = (DialogTextLayout.naturalWidth(label) ?: Int.MAX_VALUE) <= max
        val peers = snapshot.homonyms[item.catalogName.lowercase(Locale.ROOT)]
        val hint = if (peers == null) {
            val standard = text("ui.entry-label", "name" to item.catalogName)
            if (fits(standard)) return standard
            null // Drop the arrow before shortening the name itself.
        } else {
            val category = variant(item)
            val same = peers.filter { variant(it) == category }
            if (same.size == 1) category else "$category ${same.indexOf(item) + 1}"
        }
        fun label(name: String) = if (hint == null) text("ui.entry-plain", "name" to name)
            else text("ui.entry-variant", "name" to name, "variant" to hint)
        val full = label(item.catalogName)
        if (fits(full)) return full
        var end = item.catalogName.length
        while (end > 0) {
            end = item.catalogName.offsetByCodePoints(end, -1)
            val shorter = label(item.catalogName.take(end).trimEnd() + "…")
            if (fits(shorter)) return shorter
        }
        return full
    }

    private fun variant(item: HelpCenterEnchantment): String {
        val types = item.equipment
        val key = when {
            // Both apply to axes. The trigger target distinguishes them even with that filter selected.
            item.id == "ambit" -> "variant-mobs"
            item.id == "cleave" -> "variant-player"
            types.size == 1 -> types.single().configKey
            HelpCenterEnchantmentsEquipment.HELMET in types -> "variant-armor"
            HelpCenterEnchantmentsEquipment.PICKAXE in types -> "variant-tools"
            HelpCenterEnchantmentsEquipment.SWORD in types && HelpCenterEnchantmentsEquipment.BOW in types -> "variant-sword-bow"
            HelpCenterEnchantmentsEquipment.TRIDENT in types -> "variant-projectiles"
            else -> return groupLabel(item.group).lowercase(Locale.ROOT)
        }
        return plainText.serialize(text("ui.$key")).lowercase(Locale.ROOT)
    }

    private fun openDetails(
        player: Player,
        snapshot: HelpCenterEnchantmentsCatalog,
        returnTo: () -> Unit,
        enchantment: HelpCenterEnchantment,
        direct: Boolean = false,
        backTo: () -> Unit,
    ) {
        navigation.visit(player) { openDetails(player, snapshot, returnTo, enchantment, direct, backTo) }
        val soldByEnchanter = isSoldByEnchanter(enchantment)
        val purchaseAvailable = soldByEnchanter && canPurchase(player, enchantment.id)
        val facts = presentation.compactFacts(listOf(
            text("ui.details-group-label") to Component.text(groupLabel(enchantment.group)),
            text("ui.details-level-label") to Component.text(enchantment.maxLevel.toString()),
            text("ui.details-compatible-label") to Component.text(materialSummary(enchantment)),
        ), WIDTH, DialogTables.PanelSkin.ORNATE)
        val description = buildList {
            add(text("ui.description", "description" to enchantment.description))
            if (enchantment.maxLevelDescription != enchantment.description) {
                add(text("ui.level-description",
                    "level" to enchantment.maxLevel.toString(),
                    "description" to enchantment.maxLevelDescription))
            }
            add(text("ui.details-application"))
            if (soldByEnchanter && !purchaseAvailable) add(text("ui.details-purchase-spawn-only"))
        }.reduce { left, right -> left.appendNewline().append(right) }
        show(
            player,
            PaperDialogScreen(
                // A command card can itself lead into the catalogue. It is not the selected result.
                id = if (direct) "help.enchantments.details.direct" else "help.enchantments.details",
                title = text("ui.details-title", "name" to enchantment.catalogName),
                body = listOf(facts, presentation.panel(description, WIDTH, DialogTables.PanelSkin.PLUM)),
                buttons = buildList {
                    if (purchaseAvailable) add(button("purchase_book", "ui.purchase-label", "ui.purchase-tooltip") {
                        val opened = openPurchase(player, enchantment.id) {
                            openDetails(player, snapshot, returnTo, enchantment, direct, backTo)
                        }
                        if (!opened) openDetails(player, snapshot, returnTo, enchantment, direct, backTo)
                    })
                    if (direct) add(button("catalog", "ui.direct-catalog") { backTo() })
                    add(button("acquisition", "ui.acquisition-label", "ui.acquisition-tooltip") {
                        openAcquisition(player, snapshot, returnTo) { openDetails(player, snapshot, returnTo, enchantment, direct, backTo) }
                    })
                },
                exitButton = back(backTo),
                columns = 2,
            ).withBoardHeading(theme),
        )
    }

    private fun openAcquisition(
        player: Player,
        snapshot: HelpCenterEnchantmentsCatalog,
        returnTo: () -> Unit,
        backTo: () -> Unit = { openOverview(player, returnTo, snapshot) },
    ) {
        openSources(player, null, backTo)
    }

    private fun openSpecialItems(
        player: Player,
        snapshot: HelpCenterEnchantmentsCatalog,
        returnTo: () -> Unit,
        requestedPage: Int = 0,
    ) {
        val topics = HelpCenterEnchantmentGuideTopic.entries.filterNot { it.container }
        val pages = ((topics.size + SPECIAL_PAGE_SIZE - 1) / SPECIAL_PAGE_SIZE).coerceAtLeast(1)
        val page = requestedPage.coerceIn(0, pages - 1)
        navigation.visit(player) { openSpecialItems(player, snapshot, returnTo, page) }
        show(player, PaperDialogScreen(
            id = "help.enchantments.special",
            title = text("ui.special-title"),
            columns = 2,
            body = listOf(PaperDialogBody(text("ui.special-body",
                "page" to (page + 1).toString(), "pages" to pages.toString()), WIDTH)),
            buttons = buildList {
                topics.drop(page * SPECIAL_PAGE_SIZE).take(SPECIAL_PAGE_SIZE).forEach { topic ->
                    add(topicButton(player, topic) { openSpecialItems(player, snapshot, returnTo, page) })
                }
                if (page > 0) add(button("previous", "ui.page-previous") {
                    openSpecialItems(player, snapshot, returnTo, page - 1)
                })
                if (page + 1 < pages) add(button("next", "ui.page-next") {
                    openSpecialItems(player, snapshot, returnTo, page + 1)
                })
            },
            exitButton = back { openOverview(player, returnTo, snapshot) },
        ).withBoardHeading(theme))
    }

    private fun openBoxes(player: Player, returnTo: () -> Unit) {
        navigation.visit(player) { openBoxes(player, returnTo) }
        show(player, PaperDialogScreen(
            id = "help.enchantments.boxes",
            title = text("ui.boxes-title"),
            body = listOf(presentation.panel(text("ui.boxes-body"), WIDTH, DialogTables.PanelSkin.ORNATE)),
            buttons = HelpCenterEnchantmentGuideTopic.entries.filter { it.container }.map { topic ->
                topicButton(player, topic, fullName = true) { openBoxes(player, returnTo) }.copy(width = GRID)
            },
            exitButton = back(returnTo),
        ).withBoardHeading(theme))
    }

    fun openTopic(player: Player, topic: HelpCenterEnchantmentGuideTopic, returnTo: () -> Unit) {
        navigation.visit(player) { openTopic(player, topic, returnTo) }
        val related = when (topic) {
            HelpCenterEnchantmentGuideTopic.SOUL_GEM -> listOf(HelpCenterEnchantmentGuideTopic.SOUL_TRACKER)
            HelpCenterEnchantmentGuideTopic.SOUL_TRACKER -> listOf(HelpCenterEnchantmentGuideTopic.SOUL_GEM)
            HelpCenterEnchantmentGuideTopic.SECRET_DUST -> listOf(HelpCenterEnchantmentGuideTopic.MAGIC_DUST, HelpCenterEnchantmentGuideTopic.MYSTERY_DUST)
            HelpCenterEnchantmentGuideTopic.MYSTERY_DUST -> listOf(HelpCenterEnchantmentGuideTopic.SECRET_DUST)
            else -> emptyList()
        }
        show(player, PaperDialogScreen(
            id = "help.enchantments.topic.${topic.id}",
            title = text(topic.labelKey),
            columns = if (related.isEmpty()) 1 else 2,
            body = listOf(presentation.guidePanel(text(topic.bodyKey), DialogTables.PanelSkin.PLUM)),
            buttons = listOf(button("sources",
                if (topic == HelpCenterEnchantmentGuideTopic.BASE_BOX) "ui.acquisition-label" else "ui.sources-label",
                if (topic == HelpCenterEnchantmentGuideTopic.BASE_BOX) "ui.box-sources-tooltip" else "ui.sources-tooltip",
            ) {
                openSources(player, topic, { openTopic(player, topic, returnTo) })
            }.copy(width = if (related.isEmpty()) GRID else COLUMN)) +
                related.map { target -> topicButton(player, target) { openTopic(player, topic, returnTo) } },
            exitButton = back(returnTo),
        ).withBoardHeading(theme))
    }

    private fun openSources(
        player: Player,
        topic: HelpCenterEnchantmentGuideTopic?,
        returnTo: () -> Unit,
        requestedPage: Int = 0,
    ) {
        val token = navigation.visit(player) { openSources(player, topic, returnTo, requestedPage) }
        val screenId = if (topic == null) "help.enchantments.acquisition" else "help.enchantments.sources.${topic.id}"
        val title = text(topic?.labelKey ?: "ui.acquisition-title")
        if (topic == null || topic == HelpCenterEnchantmentGuideTopic.BASE_BOX) {
            val first = text(if (topic == null) "ui.acquisition-summary" else "ui.source-world-cache")
            val summary = first.append(Component.newline()).append(Component.newline())
                .append(text("ui.acquisition-activities"))
            show(player, PaperDialogScreen(
                id = screenId,
                title = title,
                body = listOf(presentation.panel(summary, WIDTH, DialogTables.PanelSkin.PLUM)),
                buttons = if (topic != null) emptyList() else listOf(
                    button("boxes", "ui.boxes-label", "ui.boxes-tooltip") {
                        openBoxes(player) { openSources(player, null, returnTo) }
                    }.copy(width = GRID),
                ),
                exitButton = back(returnTo),
            ).withBoardHeading(theme))
            return
        }
        show(player, PaperDialogScreen(
            id = screenId,
            title = title,
            body = listOf(presentation.panel(text("ui.sources-loading"), WIDTH)),
            buttons = emptyList(),
            exitButton = back(returnTo),
        ).withBoardHeading(theme))
        acquisition(topic.id).whenCompleteSync(tasks) { result, failure ->
            if (!player.isOnline || !navigation.isCurrent(player, token)) return@whenCompleteSync
            val sources = if (failure == null && result != null) result else HelpCenterEnchantmentAcquisition(
                listOf(HelpCenterEnchantmentSourceFact("unavailable", mapOf("source" to "rewards"))),
            )
            val detailFacts = sources.facts.filterNot { fact ->
                fact.key in HIDDEN_SOURCE_FACTS || (fact.key == "pool-item-value" &&
                    fact.values["valueKind"] in setOf(null, "", "none") &&
                    fact.values["group"].isNullOrBlank() && fact.values["level"].isNullOrBlank())
            }.sortedBy { fact ->
                when (fact.key) {
                    "pool-item", "personal-loot-source", "personal-loot-tiers", "personal-loot-other",
                    "crate-source", "quest-source", "denizen-monsters",
                    "denizen-bosses", "tinkerer-source", "native-mob", "natural-books", "natural-dust", "boss-source" -> 5
                    "cmi-kit-source", "gkit-source" -> 6
                    "box-rolls" -> 7
                    "box-content", "pool-item-value", "slot-settings", "secret-result" -> 8
                    else -> 9
                }
            }
            val hasKnownSource = detailFacts.any { it.key in ACQUISITION_FACTS } ||
                (topic.id in setOf("magic", "mystery") && detailFacts.any { it.key == "secret-result" })
            val facts = if (hasKnownSource) detailFacts else listOf(
                HelpCenterEnchantmentSourceFact(if (sources.facts.any { it.key == "unavailable" }) "unavailable" else "no-drop"),
            ) + detailFacts
            val pages = ((facts.size + SOURCE_PAGE_SIZE - 1) / SOURCE_PAGE_SIZE).coerceAtLeast(1)
            val page = requestedPage.coerceIn(0, pages - 1)
            val pageFacts = facts.drop(page * SOURCE_PAGE_SIZE).take(SOURCE_PAGE_SIZE)
            val onPage = pageFacts.flatMap { it.values.values }.toSet()
            val related = sources.relatedTopics.distinct().mapNotNull(HelpCenterEnchantmentGuideTopic.byId::get)
                .filter { it != topic && (!topic.container || it.id in onPage || ("orb" in onPage && it.id.startsWith("orb_"))) }
            show(player, PaperDialogScreen(
                id = screenId,
                title = title,
                body = listOf(sourcePanel(pageFacts, page, pages)),
                buttons = buildList {
                    if (topic.id in setOf("secret", "magic", "mystery") && facts.any { it.key == "tinkerer-source" }) {
                        add(button("tinkerer", "ui.tinkerer-label", "ui.tinkerer-tooltip") { executeInventory(player, "tinkerer") })
                    }
                    related.forEach { target -> add(topicButton(player, target) {
                        openSources(player, topic, returnTo, page)
                    }) }
                    if (page > 0) add(button("previous", "ui.page-previous") {
                        openSources(player, topic, returnTo, page - 1)
                    })
                    if (page + 1 < pages) add(button("next", "ui.page-next") {
                        openSources(player, topic, returnTo, page + 1)
                    })
                },
                exitButton = back(returnTo),
                columns = 2,
            ).withBoardHeading(theme))
        }
    }

    private fun topicButton(
        player: Player,
        topic: HelpCenterEnchantmentGuideTopic,
        fullName: Boolean = false,
        returnTo: () -> Unit,
    ): PaperDialogButton {
        val short = topic.labelKey.removeSuffix("-label") + "-short"
        val compact = !fullName && guide.optionalText(short) != null
        val label = text(if (compact) short else topic.labelKey).append(Component.text(" ›"))
        val summary = text(topic.summaryKey)
        val tip = if (compact) Component.newline().append(text(topic.labelKey)).appendNewline()
            .append(summary).appendNewline() else summary
        return PaperDialogButton(PaperDialogActionId.of("item_${topic.id}"), label, tip, COLUMN) {
            openTopic(player, topic, returnTo)
        }
    }

    private fun sourcePanel(facts: List<HelpCenterEnchantmentSourceFact>, page: Int, pages: Int): PaperDialogBody {
        val rows = buildList {
            var previousHeading: String? = null
            facts.forEach { fact ->
                val heading = if (fact.key in CONTENT_FACTS) "ui.sources-content-heading" else "ui.sources-heading"
                if (heading != previousHeading) {
                    if (isNotEmpty()) add(Component.newline().append(Component.newline()))
                    add(text(heading))
                    if (previousHeading == null && pages > 1) add(Component.space().append(text("ui.sources-page",
                        "page" to (page + 1).toString(), "pages" to pages.toString())))
                    previousHeading = heading
                }
                add(Component.newline().append(Component.newline()))
                add(sourceFact(fact))
            }
        }
        return presentation.panel(Component.empty().children(rows), WIDTH, DialogTables.PanelSkin.PLUM)
    }

    private fun sourceFact(fact: HelpCenterEnchantmentSourceFact): Component {
        val minimum = fact.values["min"].orEmpty()
        val maximum = fact.values["max"].orEmpty()
        val range = if (minimum == maximum) minimum else "$minimum–$maximum"
        // valueKind selects a sentence; it is metadata, not a MiniMessage placeholder.
        val placeholders = (fact.values.filterKeys { it != "valueKind" } + ("range" to range))
            .map { (key, value) -> key to sourceValue(key, value) }.toTypedArray()
        var result = text("ui.source-${fact.key}", *placeholders)
        if (fact.key == "pool-item" && !fact.values["per_box"].isNullOrBlank()) {
            result = result.append(Component.newline()).append(text("ui.source-per-box", *placeholders))
        }
        if (fact.key in setOf("box-content", "pool-item-value")) {
            if (!fact.values["group"].isNullOrBlank()) result = result.append(Component.newline()).append(text("ui.source-content-group", *placeholders))
            if (!fact.values["level"].isNullOrBlank()) result = result.append(Component.newline()).append(text("ui.source-content-level", *placeholders))
            val valueKind = fact.values["valueKind"].orEmpty()
            if (valueKind.isNotBlank() && valueKind != "none") {
                result = result.append(Component.newline()).append(text("ui.source-content-$valueKind", *placeholders))
            }
        }
        return result
    }

    private fun sourceValue(key: String, value: String): String = when (key) {
        "cooldown" -> DURATION.matchEntire(value)?.let { match ->
            val unit = when (match.groupValues[2].lowercase(Locale.ROOT)) {
                "t" -> "тиков"
                "s" -> "с"
                "m" -> "мин"
                "h" -> "ч"
                "d" -> "дн."
                else -> return@let value
            }
            "${match.groupValues[1].replace('.', ',')} $unit"
        } ?: value
        "group" -> if (value.isBlank()) value else if (value == "random") plainText.serialize(text("ui.source-name-random")) else groupLabel(value)
        "box", "item", "source" -> {
            val topic = HelpCenterEnchantmentGuideTopic.byId[value]
            if (topic != null) plainText.serialize(text(topic.labelKey))
            else guide.optionalText("ui.source-name-${value.removePrefix("crate:").lowercase(Locale.ROOT).replace('_', '-')}")
                ?.let { plainText.serialize(miniMessage.deserialize(it)) } ?: value
        }
        else -> value
    }

    private fun materialSummary(enchantment: HelpCenterEnchantment): String {
        return enchantment.equipment.joinToString(", ") { plainText.serialize(text("ui.${it.configKey}")) }
            .ifBlank { guide.text("ui.unknown-materials") }
    }

    private fun groupLabel(group: String): String {
        val key = when (group.uppercase(Locale.ROOT)) {
            "SIMPLE" -> "ui.group-simple"
            "UNIQUE" -> "ui.group-unique"
            "ELITE" -> "ui.group-elite"
            "ULTIMATE" -> "ui.group-ultimate"
            "LEGENDARY" -> "ui.group-legendary"
            "FABLED" -> "ui.group-fabled"
            "CHEATER" -> "ui.group-cheater"
            else -> "ui.group-other"
        }
        return plainText.serialize(text(key))
    }

    private fun isSoldByEnchanter(enchantment: HelpCenterEnchantment): Boolean =
        enchantment.availableFromEnchanter && enchantment.group.uppercase(Locale.ROOT) in ENCHANTER_GROUPS

    private fun canOpenEnchanter(player: Player, snapshot: HelpCenterEnchantmentsCatalog): Boolean =
        snapshot.available && snapshot.entries.any { isSoldByEnchanter(it) && canPurchase(player, it.id) }

    private fun back(action: () -> Unit) = PaperDialogButton(
        PaperDialogActionId.of("back"), miniMessage.deserialize(settings.text("back-label")).decoration(TextDecoration.ITALIC, false), width = 200, onClick = { action() },
    )

    private fun button(
        id: String,
        labelKey: String,
        tooltipKey: String? = null,
        vararg placeholders: Pair<String, String>,
        action: () -> Unit,
    ) = PaperDialogButton(
        PaperDialogActionId.of(id.replace('-', '_')),
        text(labelKey, *placeholders),
        tooltipKey?.let { text(it, *placeholders) } ?: Component.empty(),
        width = COLUMN,
        onClick = { action() },
    )

    private fun contextButton(
        id: String,
        labelKey: String,
        tooltipKey: String? = null,
        action: (PaperDialogClickContext) -> Unit,
    ) = PaperDialogButton(
        PaperDialogActionId.of(id), text(labelKey), tooltipKey?.let { text(it) } ?: Component.empty(),
        width = COLUMN, onClick = action,
    )

    private fun text(key: String, vararg placeholders: Pair<String, String>): Component = miniMessage.deserialize(
        guide.text(key),
        TagResolver.resolver(placeholders.map { (name, value) -> Placeholder.unparsed(name, value) }),
    ).decoration(TextDecoration.ITALIC, false)

    override fun close() {
        tasks.close()
    }

    companion object {
        private val SEARCH_INPUT = PaperDialogInputId.of("enchant_search")
        private const val MAX_QUERY_LENGTH = 48
        private const val WIDTH = 300
        private const val COLUMN = DialogVillageFiller.COMPACT
        private const val GRID = COLUMN * 2 + 2
        private const val PAGE_SIZE = 8
        private const val SPECIAL_PAGE_SIZE = 10
        private const val SOURCE_PAGE_SIZE = 3
        private const val EQUIPMENT_PAGE_SIZE = 10
        private val HIDDEN_SOURCE_FACTS = setOf("scope", "pool-source", "unavailable", "no-drop", "native-disabled", "natural-inactive")
        private val CONTENT_FACTS = setOf("box-rolls", "box-content", "pool-item-value", "slot-settings", "secret-result")
        private val ACQUISITION_FACTS = setOf(
            "pool-item", "personal-loot-source", "personal-loot-tiers", "personal-loot-other", "crate-source", "quest-source",
            "denizen-monsters", "denizen-bosses", "tinkerer-source", "native-mob", "natural-books", "natural-dust", "boss-source",
            "cmi-kit-source", "gkit-source",
        )
        private val DURATION = Regex("([0-9]+(?:\\.[0-9]+)?)([tsmhd])", RegexOption.IGNORE_CASE)
        private val ENCHANTER_GROUPS = setOf("SIMPLE", "UNIQUE", "ELITE", "ULTIMATE", "LEGENDARY", "FABLED")
    }
}
