package ru.arc.helpcenter

import net.kyori.adventure.text.Component
import net.kyori.adventure.text.JoinConfiguration
import net.kyori.adventure.text.format.TextColor
import net.kyori.adventure.text.format.TextDecoration
import net.kyori.adventure.text.minimessage.MiniMessage
import net.kyori.adventure.text.minimessage.tag.resolver.Placeholder
import net.kyori.adventure.text.minimessage.tag.resolver.TagResolver
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer
import org.bukkit.entity.Player
import ru.arc.backpacks.BackpackPlacement
import ru.arc.backpacks.BackpacksModule
import ru.arc.board.BoardActions
import ru.arc.board.BoardQuote
import ru.arc.board.boardPublicationPermissions
import ru.arc.core.LifecycleTaskScope
import ru.arc.core.whenCompleteSync
import ru.arc.enchanting.EnchantingModule
import ru.arc.graves.GravesModule
import ru.arc.gui.ArcMenus
import ru.arc.gui.DialogSectionHeader
import ru.arc.gui.DialogVillageFiller
import ru.arc.hooks.HookRegistry
import ru.arc.hooks.cmi.IgnoreSettings
import ru.arc.hooks.luckperms.LuckPermsHook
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
import ru.arc.rtp.RtpWorldBinding
import ru.arc.rtp.SURVIVAL_SELECTOR
import ru.arc.rtp.currentRtpWorlds
import ru.arc.util.WorldNames

internal class HelpCenterController(
    private val settings: HelpCenterSettings,
    private val gateway: HelpCenterGateway,
    private val openLands: (Player) -> Unit,
    private val inventoryReturn: HelpCenterInventoryReturnRuntime,
    private val inviteToLand: (Player, HelpCenterPlayer) -> Unit,
    private val navigation: HelpCenterNavigation = HelpCenterNavigation(ru.arc.ARC.instance, inventoryReturn::cancel),
    private val showDialog: (Player, PaperDialogScreen) -> Unit = { player, screen ->
        val close = PaperDialogButton(
            PaperDialogActionId.of("close_menu"),
            MiniMessage.miniMessage().deserialize(settings.text("menu-close-label")),
            width = 200, closeDialogBeforeAction = true, onClick = { navigation.visit(player) },
        )
        ArcMenus.openDialog(player, screen, close, reopen = navigation.returnTarget(player),
            onDismiss = { navigation.visit(player) },
            preferBackFooter = screen.id == "help.now" || screen.id == "help.now.failure")
    },
    private val legacySettings: HelpCenterLegacySettings = HelpCenterLegacySettings(),
    private val closeDialog: (Player) -> Unit = ArcMenus::closeDialog,
    private val enchantmentsGuide: HelpCenterEnchantmentsGuideSettings,
    private val enchantmentsCatalog: () -> HelpCenterEnchantmentsCatalog = HelpCenterEnchantmentsCatalog::fromAeApi,
    private val enchantmentAcquisition: (String) -> java.util.concurrent.CompletableFuture<HelpCenterEnchantmentAcquisition> = HelpCenterEnchantmentSources::describeAsync,
    private val openRandomShop: (Player, () -> Unit) -> Boolean = EnchantingModule::openRandomShop,
    private val activeGraveCount: (Player) -> Int = { player -> GravesModule.activeCount(player) },
    private val openGraves: (Player) -> Boolean = { player -> GravesModule.open(player) },
    private val placedBackpack: (Player) -> BackpackPlacement? = BackpacksModule::placedLocation,
    private val searchService: HelpCenterSearchService = HelpCenterSearchService(options = settings.searchAi),
    private val cosmeticsGateway: ru.arc.cosmetics.CosmeticsCoreGateway? = null,
    private val particlesGateway: ru.arc.cosmetics.WardrobeParticlesGateway? = null,
    private val permissions: () -> LuckPermsHook? = { HookRegistry.luckPermsHook },
    private val rtpWorlds: () -> RtpWorldBinding = ::currentRtpWorlds,
    private val boardQuote: (Player) -> BoardQuote = { BoardActions.quote(it) },
    ignoreSettings: () -> IgnoreSettings? = { HookRegistry.ignoreVisibility },
    private val worldNames: Map<String, String> = emptyMap(),
    private val skins: ru.arc.cosmetics.WardrobeSkins = ru.arc.cosmetics.WardrobeSkins.Unavailable,
) {
    private val presentation = HelpCenterPresentation(settings)
    private val present: (Player, PaperDialogScreen) -> Unit = showDialog
    private val ignores = HelpCenterIgnoreSettings(settings, gateway, navigation, present, ignoreSettings)
    private val miniMessage = MiniMessage.miniMessage()
    private val plainText = PlainTextComponentSerializer.plainText()
    private val tasks = LifecycleTaskScope()
    private val homes = HelpCenterHomesController(settings, gateway, navigation, tasks, present, closeDialog, ::openTravel, ::destinationWorld)
    @Volatile private var active = true

    private val catalog: List<HelpCenterCommand> = DEFINITIONS.map { definition ->
        val configured = settings.command(definition.id)
        HelpCenterCommand(
            definition.id,
            definition.category,
            HelpCenterCommands.execute(definition.command),
            configured.label,
            configured.description,
            configured.keywords,
            definition.requiredFeature,
            definition.permission,
            definition.opensInventory,
            definition.anyPermissions,
            opensDialog = definition.id in NATIVE_DIALOG_COMMANDS,
        )
    }
    private val catalogById = catalog.associateBy { it.id }
    private val searchCatalog: List<HelpCenterSearchEntry> = buildList {
        // A searchable article already leads to these actions.
        catalog.filterNot { it.requiredFeature == HelpCenterFeature.BOARD || it.id in setOf("enchants", "backpack", "skills") }.forEach { command ->
            add(
                HelpCenterSearchEntry(
                    id = command.id,
                    label = command.label,
                    description = command.description,
                    keywords = command.keywords,
                    action = when (command.id) {
                        "privat" -> HelpCenterSearchAction.OpenPage(HelpCenterPage.PRIVAT)
                        "places" -> HelpCenterSearchAction.OpenPage(HelpCenterPage.WARPS)
                        "rules" -> HelpCenterSearchAction.OpenPage(HelpCenterPage.RULES)
                        else -> HelpCenterSearchAction.Execute(command.command)
                    },
                    command = command.command,
                ),
            )
        }
        INTENT_DEFINITIONS.forEach { definition ->
            val configured = settings.intent(definition.id)
            add(
                HelpCenterSearchEntry(
                    id = definition.id,
                    label = configured.label,
                    description = configured.description,
                    keywords = configured.keywords,
                    action = definition.action,
                ),
            )
        }
        addAll(HelpCenterGuideCatalog.searchEntries(settings).map { entry ->
            if (entry.id == "guide-enchants") entry.copy(
                id = "enchants",
                action = HelpCenterSearchAction.OpenPage(HelpCenterPage.ENCHANTMENTS),
            ) else entry
        })
        HelpCenterEnchantmentGuideTopic.entries.forEach { topic ->
            add(HelpCenterSearchEntry(
                id = "ae-${topic.id}",
                label = plainText.serialize(miniMessage.deserialize(enchantmentsGuide.text(topic.labelKey))),
                description = plainText.serialize(miniMessage.deserialize(enchantmentsGuide.text(topic.summaryKey))),
                keywords = topic.keywords,
                action = HelpCenterSearchAction.OpenEnchantmentGuide(topic.id),
            ))
        }
    }
    private val hub by lazy {
        HelpCenterHubController(
            settings = settings,
            gateway = gateway,
            availableCatalog = ::availableCatalog,
            guideButton = ::guideButton,
            executeCatalog = ::executeCatalog,
            executeRaw = ::execute,
            openPage = ::open,
            navigation = navigation,
            showDialog = present,
            executeInventory = ::executeInventory,
        )
    }

    private val shops by lazy {
        HelpCenterShopsController(settings, gateway, navigation, present, ::destinationWorld, ::warpButtonName) {
            player, warp, back -> openWarp(player, warp, back)
        }
    }

    private val dungeons by lazy {
        HelpCenterDungeonsController(settings, navigation, present, ::openDungeonMenu, ::execute)
    }

    private val enchantments by lazy {
        HelpCenterEnchantmentsController(settings, enchantmentsGuide, navigation, present, ::executeInventory, enchantmentsCatalog,
            acquisition = enchantmentAcquisition, openRandomShop = openRandomShop)
    }

    private val pylon = HelpCenterPylonController(settings, navigation, present, PylonAccess())

    private val personalSettings by lazy {
        HelpCenterSettingsController(settings, gateway, legacySettings, navigation, present,
            ::executeCatalog, ::executeInventory, ::openRoot, ignores, particlesGateway)
    }

    private val cosmetics by lazy {
        if (cosmeticsGateway != null && particlesGateway != null)
            HelpCenterCosmeticsController(settings, navigation, present, cosmeticsGateway, particlesGateway, skins = skins) else null
    }

    fun close() {
        active = false
        navigation.close()
        (gateway as? AutoCloseable)?.close()
        tasks.close()
        searchService.close()
        enchantments.close()
        personalSettings.close()
        cosmetics?.close()
        skins.close()
        hub.close()
        inventoryReturn.close()
    }

    fun openEnchantment(player: Player, id: String) {
        ArcMenus.beginDialogFlow(player)
        enchantments.openEntry(player, id) { openRoot(player) }
    }

    fun openEnchanter(player: Player) {
        ArcMenus.beginDialogFlow(player)
        showBookShop(player) { openRoot(player) }
    }

    private fun showBookShop(player: Player, returnTo: () -> Unit) {
        // The shop's explicit catalogue button always opens the guide. The shared Back action
        // belongs to the actual caller, including a category or search result.
        val overview = { enchantments.open(player, returnTo) }
        if (!openRandomShop(player, overview)) overview()
    }

    fun open(player: Player, page: HelpCenterPage = HelpCenterPage.ROOT) {
        ArcMenus.beginDialogFlow(player)
        when (page) {
            HelpCenterPage.ROOT -> openRoot(player)
            HelpCenterPage.HELP -> openHelp(player)
            HelpCenterPage.RULES -> openRules(player)
            HelpCenterPage.NOW, HelpCenterPage.MY -> openNow(player)
            HelpCenterPage.GUIDE -> openGuide(player)
            HelpCenterPage.FEATURES -> openSearchCatalog(player)
            HelpCenterPage.HIGHLIGHTS -> openHighlights(player)
            HelpCenterPage.PYLON -> pylon.open(player)
            HelpCenterPage.ANCHORS -> openFeatureGuide(player, "anchors", returnTo = null)
            HelpCenterPage.BACKPACKS -> openFeatureGuide(player, "backpack", returnTo = null)
            HelpCenterPage.WARDROBE -> openWardrobe(player) { openRoot(player) }
            HelpCenterPage.SKINS -> cosmetics?.openSkins(player) {
                openWardrobe(player) { openRoot(player) }
            } ?: openRoot(player)
            HelpCenterPage.DRAWERS -> openFeatureGuide(player, "drawers", returnTo = null)
            HelpCenterPage.DISKS -> openFeatureGuide(player, "drawer-disks", returnTo = null)
            HelpCenterPage.BUILD_BOOKS -> openFeatureGuide(player, "build-books", returnTo = null)
            HelpCenterPage.FURNITURE -> openFeatureGuide(player, "furniture", returnTo = null)
            HelpCenterPage.CROPS -> openFeatureGuide(player, "crops", returnTo = null)
            HelpCenterPage.FISHING -> openFeatureGuide(player, "fishing", returnTo = null)
            HelpCenterPage.SKILLS -> openFeatureGuide(player, "skills", returnTo = null)
            HelpCenterPage.FARMS -> openFeatureGuide(player, "farms", returnTo = null)
            HelpCenterPage.MOUNTS -> openFeatureGuide(player, "mounts", returnTo = null)
            HelpCenterPage.DUNGEONS_GUIDE -> openDungeonsGuide(player)
            HelpCenterPage.COMMANDS -> openCommands(player)
            HelpCenterPage.RTP -> openRtp(player)
            HelpCenterPage.TRAVEL -> openTravel(player)
            HelpCenterPage.HOMES -> homes.openMine(player)
            HelpCenterPage.PUBLIC_HOMES -> homes.openPublic(player)
            HelpCenterPage.WARPS -> openWarps(player)
            HelpCenterPage.SHOPS -> if (availableCatalog(player).any { it.id == "shops" }) {
                shops.open(player, context = null, returnTo = null)
            } else player.sendMessage(text("action-unavailable"))
            HelpCenterPage.PRIVAT -> {
                markNavigation(player)
                openLands(player)
            }
            HelpCenterPage.ACTIVITIES -> openCategory(player, HelpCenterCategory.ACTIVITIES, returnToRoot = true)
            HelpCenterPage.PLAYERS -> openPlayers(player)
            HelpCenterPage.TECHNOLOGY -> openCategory(player, HelpCenterCategory.TECHNOLOGY, returnToRoot = true)
            HelpCenterPage.ENCHANTMENTS -> enchantments.open(player) { openRoot(player) }
            HelpCenterPage.SETTINGS -> openSettings(player)
            HelpCenterPage.HOTKEYS -> personalSettings.openHotkeys(player)
            HelpCenterPage.RECOVERY -> openRecovery(player)
            HelpCenterPage.GOALS -> hub.openGoals(player)
            HelpCenterPage.ITEM -> hub.openItem(player)
            HelpCenterPage.CONTEXT -> hub.openContext(player)
            HelpCenterPage.REQUESTS -> hub.openRequests(player)
        }
    }

    private fun openWardrobe(player: Player, returnTo: () -> Unit) {
        val wardrobe = cosmetics
        if (wardrobe != null && wardrobe.canOpen(player)) wardrobe.open(player, returnTo) else returnTo()
    }

    fun search(player: Player, query: String) {
        ArcMenus.beginDialogFlow(player)
        openSearch(player, query)
    }

    private fun openRoot(player: Player) {
        val token = markNavigation(player) { openRoot(player) }
        gateway.loadProfile(player, settings.loadTimeoutSeconds).whenCompleteSync(tasks) { profile, failure ->
            if (!active || !player.isOnline || !navigation.isCurrent(player, token)) return@whenCompleteSync
            showRoot(player, profile.takeIf { failure == null })
        }
    }

    private fun showRoot(player: Player, profile: HelpCenterProfile? = null) {
        val activeGraves = runCatching { activeGraveCount(player) }.getOrDefault(0).coerceAtLeast(0)
        val body = mutableListOf<PaperDialogBody>()
        if (profile == null) {
            body += PaperDialogBody(text("my-error"), width = 506)
        } else {
            val unavailable = settings.text("not-available")
            fun label(key: String, icon: DialogDecoration.FieldIcon) = presentation.fieldLabel(icon, text(key))
            val character = DialogTables.FactsGroup(text("root-player-heading"), listOf(
                label("table-player-label", DialogDecoration.FieldIcon.PLAYER) to Component.text(profile.playerName),
                label("table-rank-label", DialogDecoration.FieldIcon.RANK) to text("table-rank-value", "value" to (profile.rank ?: unavailable)),
                label("table-balance-label", DialogDecoration.FieldIcon.BALANCE) to currencyValue("table-coins-value", profile.balance),
                label("table-tokens-label", DialogDecoration.FieldIcon.TOKENS) to currencyValue("table-tokens-value", profile.tokens),
            ))
            val territory = DialogTables.FactsGroup(text("root-world-heading"), listOf(
                label("table-world-label", DialogDecoration.FieldIcon.WORLD) to Component.text(worldLabel(profile.worldKind, profile.world), TextColor.color(0xe6fff3)),
                label("table-online-label", DialogDecoration.FieldIcon.ONLINE) to Component.text(profile.onlinePlayers),
                label("table-homes-label", DialogDecoration.FieldIcon.HOMES) to text(
                    "table-slots-value",
                    "used" to (profile.homes?.usedSlots?.toString() ?: unavailable),
                    "maximum" to (profile.homes?.maxSlots?.toString() ?: unavailable),
                ),
                label("table-lands-label", DialogDecoration.FieldIcon.LANDS) to text(
                    "table-lands-value",
                    "count" to (profile.lands?.toString() ?: unavailable),
                    "chunks" to (profile.claimedChunks?.toString() ?: unavailable),
                ),
            ))
            body += presentation.groupedFacts(listOf(character, territory), 508, DialogTables.PanelSkin.ORNATE)
        }
        body += presentation.section(text("root-sections-heading"), 506)
        present(
            player,
            PaperDialogScreen(
                id = "help.root",
                title = text("root-title"),
                body = body,
                buttons = buildList {
                    val available = availableCatalog(player).associateBy { it.id }
                    if (activeGraves > 0) {
                        add(button("graves", text("main-graves-label", "count" to activeGraves.toString()), text("graves-tooltip")) {
                            if (!openGraves(player)) {
                                player.sendMessage(text("graves-unavailable"))
                                openRoot(player)
                            }
                        })
                    }
                    if ("backpack" in available) placedBackpack(player)?.let { point ->
                        val tooltip = text("placed-backpack-tooltip", "server" to point.server,
                            "world" to point.worldName, "x" to point.x.toString(),
                            "y" to point.y.toString(), "z" to point.z.toString())
                        add(contextButton("placed_backpack", text("main-placed-backpack-label"), tooltip) { context ->
                            if (placedBackpack(player) != point) {
                                context.reportOutcome("rejected", "backpack_moved", "command:backpack")
                                openRoot(player)
                            } else executeCatalog(player, "backpack", context)
                        })
                    }
                    staffGuides(player).forEach { role ->
                        add(button(role.id, Component.text(role.label + " ›", TextColor.color(0xc4a7e7), TextDecoration.BOLD),
                            Component.text(role.intro, TextColor.color(0xe8dfd2))) {
                            openRole(player, role.group) { openRoot(player) }
                        })
                    }
                    add(button("now", text("now-label"), text("now-tooltip")) { openNow(player) })
                    add(highlightsButton(player) { openRoot(player) })
                    add(button("travel", text("travel-label"), text("travel-tooltip")) { openTravel(player) })
                    add(button("privat", text("privat-label"), text("privat-tooltip")) { open(player, HelpCenterPage.PRIVAT) })
                    available["teams"]?.let { teams ->
                        add(contextButton("teams", text("teams-label"), commandTooltip(teams.id)) { executeCatalog(player, teams.id, it) })
                    }
                    add(rootCategoryButton(player, HelpCenterCategory.TRADE,
                        if ("board" in available) "category-trade-board-tooltip" else "category-trade-tooltip"))
                    add(rootCategoryButton(player, HelpCenterCategory.ACTIVITIES))
                    if ("dungeons" in available) {
                        add(contextButton("dungeons", text("main-dungeons-label"), text("dungeons-menu-tooltip")) {
                            executeCatalog(player, "dungeons", it)
                        })
                    }
                    for (id in listOf("jobs", "rank", "quests", "skills")) {
                        if (id in available) {
                            add(contextButton(id, text("main-$id-label"), commandTooltip(id)) { executeCatalog(player, id, it) })
                        }
                    }
                    if (cosmetics?.canOpen(player) == true) {
                        val tip = if (cosmeticsGateway?.canOpen(player) == true) text("cosmetics-tooltip")
                            else WardrobeView.text(HelpCenterGuideCatalog.wardrobeWithoutAccessories.description)
                        add(button("cosmetics", text("main-cosmetics-label"), tip) { openWardrobe(player) { openRoot(player) } })
                    }
                    add(button("help", text("main-help-label"), text("main-help-tooltip")) { openHelp(player) })
                    add(button("search", text("commands-label"), text("commands-tooltip")) { openCommands(player) })
                    add(button("settings", text("category-settings-label"), text("category-settings-tooltip")) { openSettings(player) })
                    available["contracts-inventory"]?.let { lookup ->
                        add(contextButton("contracts", text("main-contracts-label"), commandTooltip(lookup.id)) {
                            executeCatalog(player, lookup.id, it)
                        })
                    }
                }.map {
                    it.copy(
                        width = 166,
                        label = if (it.id.value == "graves" || it.id.value == "placed_backpack" || it.id.value.startsWith("role_")) it.label
                        else text("main-${it.id.value.removePrefix("root_")}-label"),
                    )
                },
                columns = 3,
            ),
        )
    }

    private fun staffGuides(player: Player, withDetails: Boolean = false): List<HelpCenterStaffGuide> {
        return try {
            val hook = permissions() ?: return emptyList()
            val groups = hook.activeGroups(player)
            HelpCenterStaffGuide.all.filter { it.group in groups }.map { role ->
                if (withDetails) role.copy(sections = role.visibleSections(player, hook)) else role
            }
        } catch (_: Exception) {
            // A missing permission provider must not break the public menu or expose staff help.
            emptyList()
        }
    }

    private fun openRole(player: Player, group: String, returnTo: () -> Unit) {
        // A temporary parent or a personal grant can expire while the root or search is open.
        val role = staffGuides(player, withDetails = true).find { it.group == group } ?: return returnTo()
        markNavigation(player) { openRole(player, group, returnTo) }
        fun line(value: String, rgb: Int) = Component.text(value, TextColor.color(rgb)).decoration(TextDecoration.ITALIC, false)
        val body = buildList {
            add(presentation.guidePanel(line(role.intro, 0xfff0d8), DialogTables.PanelSkin.PLUM))
            for (section in role.sections) {
                val content = Component.text().append(line(section.title, 0x86dcf1).decorate(TextDecoration.BOLD))
                    .appendNewline()
                section.note?.let { content.appendNewline().append(line(it, 0xe8dfd2)) }
                for (row in section.lines) {
                    content.appendNewline().append(line(row.example, 0xf4d87a)).append(line("  " + row.hint, 0xe8dfd2))
                }
                add(presentation.guidePanel(content.build().decoration(TextDecoration.ITALIC, false)))
            }
        }
        val title = line(role.label, 0xc4a7e7)
        present(player, PaperDialogScreen(
            id = "help.role.$group",
            title = presentation.guideTitle(title),
            externalTitle = title,
            body = body,
            buttons = emptyList(),
            exitButton = backButton("back", player, { returnTo() }),
        ))
    }

    private fun highlightsButton(player: Player, returnTo: () -> Unit) =
        button("highlights", text("main-highlights-label"), text("highlights-tooltip")) { openHighlights(player, returnTo) }

    private fun openHighlights(player: Player, returnTo: (() -> Unit)? = null) {
        val reopen = { openHighlights(player, returnTo) }
        markNavigation(player, reopen)
        val available = availableCatalog(player).associateBy { it.id }
        val buttons = buildList {
            fun guide(id: String, page: HelpCenterPage) {
                val shortcut = if (page == HelpCenterPage.FISHING && gateway.canOpenFishingAtlas(player)) {
                    text("guide-fishing-atlas-tooltip")
                } else Component.text("/${page.aliases.first()}", TextColor.color(0xe6fff3))
                add(button("guide_$id", text("highlights-$id-label"), shortcut) {
                    openFeatureGuide(player, id, reopen)
                })
            }
            guide("anchors", HelpCenterPage.ANCHORS)
            guide("backpack", HelpCenterPage.BACKPACKS)
            guide("drawers", HelpCenterPage.DRAWERS)
            for (id in listOf("enchants", "mounts")) {
                available[id]?.let { add(commandButton(player, it)) }
            }
            val farms = available["farms"]?.let { commandButton(player, it) } ?: guideButton(player, "farms", reopen)
            add(farms.copy(label = text("highlights-farms-label")))
            guide("furniture", HelpCenterPage.FURNITURE)
            guide("crops", HelpCenterPage.CROPS)
            guide("fishing", HelpCenterPage.FISHING)
            add(button("guide_pylon", text("highlights-pylon-label"),
                Component.text(settings.intent("pylon").description, TextColor.color(0xfff0d8))
                    .appendNewline().append(Component.text("/${HelpCenterPage.PYLON.aliases.first()}", TextColor.color(0x96e9f2)))) {
                pylon.open(player, reopen)
            })
        }
        present(player, PaperDialogScreen(
            id = "help.highlights",
            title = text("highlights-title"),
            // The native dialog reserves 20 px around the row and 2 px between buttons.
            buttons = buttons.map { it.copy(width = 149) },
            exitButton = returnTo?.let { previous -> backButton("back", player, action = { previous() }) },
            columns = 2,
        ))
    }

    private fun openHelp(player: Player) {
        markNavigation(player) { openHelp(player) }
        present(
            player,
            presentation.compactScreen(
                id = "help.help",
                title = text("help-title"),
                body = listOf(presentation.panel(text("help-body"), HelpCenterPresentation.PANEL_WIDTH)),
                buttons = listOf(
                    button("help_features", text("guide-catalog-label"), text("guide-catalog-tooltip")) { openSearchCatalog(player) },
                    button("help_commands", text("help-commands-label"), text("commands-tooltip")) { openCommands(player) },
                    button("help_recovery", text("help-recovery-label"), text("recovery-tooltip")) {
                        openRecovery(player, HelpCenterPage.HELP)
                    },
                    button("help_guide", text("help-guide-label"), text("guide-tooltip")) {
                        openGuide(player) { openHelp(player) }
                    },
                    button("help_rules", text("rules-label"), text("rules-tooltip")) { openRules(player) },
                    button("help_goals", text("help-goals-label"), text("goals-tooltip")) {
                        hub.openGoals(player, HelpCenterPage.HELP)
                    },
                    button("help_players", text("help-players-label"), text("players-tooltip")) { openPlayers(player) },
                    button("help_requests", text("help-requests-label"), text("requests-tooltip")) {
                        hub.openRequests(player, HelpCenterPage.HELP)
                    },
                    button("help_context", text("help-context-label"), text("context-tooltip")) {
                        hub.openContext(player, HelpCenterPage.HELP)
                    },
                ),
            ),
        )
    }

    private fun openRules(player: Player) {
        markNavigation(player) { openRules(player) }
        present(player, presentation.guideScreen(
            id = "help.rules",
            title = text("rules-title"),
            body = listOf(text("rules-body")),
            buttons = emptyList(),
        ))
    }

    private fun openDungeonsGuide(player: Player) {
        val returnTo = navigation.returnTarget(player) ?: { open(player, HelpCenterPage.ACTIVITIES) }
        dungeons.openGuide(player, returnTo)
    }

    internal fun openDungeonsGuide(player: Player, returnTo: () -> Unit) {
        ArcMenus.beginDialogFlow(player)
        dungeons.openGuide(player, returnTo)
    }

    internal fun openBackpackHotkeys(player: Player, returnTo: () -> Unit) = personalSettings.openBackpackHotkeys(player, returnTo)

    private fun openNow(player: Player) {
        val token = markNavigation(player) { openNow(player) }
        present(
            player,
            presentation.compactScreen(
                id = "help.now",
                title = text("now-title"),
                body = listOf(presentation.panel(text("my-loading"), HelpCenterPresentation.PANEL_WIDTH)),
                buttons = nowButtons(player),
                exitButton = rootButton(player),
            ),
        )
        gateway.loadProfile(player, settings.loadTimeoutSeconds).whenCompleteSync(tasks) { profile, failure ->
            if (!active || !player.isOnline || !navigation.isCurrent(player, token)) return@whenCompleteSync
            if (failure == null && profile != null) showNow(player, profile) else showMyFailure(player)
        }
    }

    private fun showNow(player: Player, profile: HelpCenterProfile) {
        val unavailable = settings.text("not-available")
        fun label(key: String, icon: DialogDecoration.FieldIcon) = presentation.fieldLabel(icon, text(key))
        val rows = listOf(
            label("table-player-label", DialogDecoration.FieldIcon.PLAYER) to Component.text(profile.playerName),
            label("table-rank-label", DialogDecoration.FieldIcon.RANK) to text("table-rank-value", "value" to (profile.rank ?: unavailable)),
            label("table-balance-label", DialogDecoration.FieldIcon.BALANCE) to currencyValue("table-coins-value", profile.balance),
            label("table-tokens-label", DialogDecoration.FieldIcon.TOKENS) to currencyValue("table-tokens-value", profile.tokens),
            label("table-homes-label", DialogDecoration.FieldIcon.HOMES) to text("table-slots-value",
                "used" to (profile.homes?.usedSlots?.toString() ?: unavailable),
                "maximum" to (profile.homes?.maxSlots?.toString() ?: unavailable)),
            label("table-lands-label", DialogDecoration.FieldIcon.LANDS) to text("table-lands-value",
                "count" to (profile.lands?.toString() ?: unavailable),
                "chunks" to (profile.claimedChunks?.toString() ?: unavailable)),
            label("table-world-label", DialogDecoration.FieldIcon.WORLD) to Component.text(worldLabel(profile.worldKind, profile.world)),
            label("table-coordinates-label", DialogDecoration.FieldIcon.COORDINATES) to Component.text("${profile.x}, ${profile.y}, ${profile.z}"),
            label("table-chat-label", DialogDecoration.FieldIcon.CHAT) to text(if (profile.chatMode == HelpCenterChatMode.GLOBAL) "table-chat-global" else "table-chat-local"),
        )
        present(
            player,
            presentation.compactScreen(
                id = "help.now",
                title = text("now-title"),
                body = listOf(presentation.compactFacts(rows, HelpCenterPresentation.PANEL_WIDTH, DialogTables.PanelSkin.NAVY)),
                buttons = nowButtons(player),
                exitButton = rootButton(player),
            ),
        )
    }

    private fun currencyValue(key: String, value: String?): Component = text(
        if (settings.decorationFont.isEmpty()) key else "table-currency-amount-value",
        "value" to (value ?: settings.text("not-available")),
    )

    private fun worldLabel(kind: HelpCenterWorldKind, raw: String): String =
        resolveHelpCenterWorldLabel(kind, raw, settings::text)

    private fun destinationWorld(raw: String): String =
        if (WorldNames.configured(raw, worldNames) == null) worldLabel(helpCenterWorldKind(raw), raw)
        else plainText.serialize(WorldNames.display(raw, worldNames))

    private fun showMyFailure(player: Player) {
        present(
            player,
            presentation.compactScreen(
                id = "help.now.failure",
                title = text("now-title"),
                body = listOf(presentation.panel(text("my-error"), HelpCenterPresentation.PANEL_WIDTH)),
                buttons = nowButtons(player),
                exitButton = rootButton(player),
            ),
        )
    }

    private fun nowButtons(player: Player): List<PaperDialogButton> = listOfNotNull(
        button("now_homes", text("my-homes-label"), text("my-homes-tooltip")) { homes.openMine(player) },
        button("now_lands", text("my-lands-label"), text("my-lands-tooltip")) { open(player, HelpCenterPage.PRIVAT) },
        if (HelpCenterFeature.BACKPACKS in gateway.features()) contextButton("now_backpack", text("my-backpack-label"), commandTooltip("backpack")) {
            executeCatalog(player, "backpack", it)
        } else null,
    )

    private fun openGuide(player: Player, returnTo: () -> Unit = { openRoot(player) }) {
        markNavigation(player) { openGuide(player, returnTo) }
        present(
            player,
            presentation.guideScreen(
                id = "help.guide",
                title = text("guide-title"),
                body = listOf(text("guide-body")),
                buttons = listOf(
                    contextButton("kit", text("kit-label"), commandTooltip("kit")) { executeCatalog(player, "kit", it) }.closing(),
                    contextButton("jobs", text("jobs-label"), commandTooltip("jobs")) { executeCatalog(player, "jobs", it) },
                    button("home", text("my-homes-label"), text("my-homes-tooltip")) { homes.openMine(player) },
                    button("privat", text("privat-label"), text("privat-tooltip")) { open(player, HelpCenterPage.PRIVAT) },
                    button("rules", text("rules-label"), text("rules-tooltip")) { openRules(player) },
                ),
                exitButton = backButton("back", player, action = { returnTo() }),
            ),
        )
    }

    private fun openCommands(player: Player) {
        markNavigation(player) { openCommands(player) }
        val table = presentation.commandTable(text("commands-body"), HelpCenterPresentation.PANEL_WIDTH, fitContent = false)
        val hint = text("search-input")
        val controls = searchControls(player) + button("search_main", text("search-main-label"), text("search-main-tooltip")) {
            openRoot(player)
        }
        val width = HelpCenterPresentation.GRID_WIDTH
        val minimumWidths = controls.map {
            ((DialogTextLayout.naturalWidth(it.label) ?: width) + HelpCenterPresentation.ICON_INSET).coerceAtLeast(64)
        }
        val free = width - minimumWidths.sum() - 2 * (controls.size - 1)
        present(
            player,
            PaperDialogScreen(
                id = "help.commands",
                title = text("commands-title"),
                body = listOf(table),
                inputs = listOf(PaperDialogTextInput(SEARCH_INPUT, hint, maxLength = 120, width = width)),
                buttons = controls.mapIndexed { index, button ->
                    button.copy(width = if (free < 0) width else minimumWidths[index] + (free + index) / controls.size)
                },
                exitButton = rootButton(player),
                columns = if (free < 0) 1 else controls.size,
            ),
        )
    }

    private fun availableGuides(player: Player): List<HelpCenterGuideTopic> {
        val commands = availableCatalog(player).mapTo(hashSetOf()) { it.id }
        return HelpCenterGuideCatalog.topics.filter { it.requiredCommand == null || it.requiredCommand in commands }
    }

    private fun openSearchCatalog(player: Player) {
        val guides = availableGuides(player)
        markNavigation(player) { openSearchCatalog(player) }
        present(player, presentation.guideScreen(
            id = "help.catalog",
            title = text("search-catalog-title"),
            body = listOf(text("guide-catalog-body", "count" to guides.size.toString())),
            buttons = listOf(button("highlights", text("catalog-highlights-label"), text("highlights-tooltip")) {
                openHighlights(player) { openSearchCatalog(player) }
            }) +
                HelpCenterCategory.entries.map { category ->
                    val topics = guides.filter { it.category == category }
                    button("category_${category.configId}", text("category-${category.configId}-label"),
                        text("guide-category-tooltip", "topics" to topics.joinToString("\n") { settings.guide(it.id).title })) {
                        openGuideCategory(player, category)
                    }
                },
            exitButton = backButton("back", player, ::openCommands),
        ))
    }

    private fun openGuideCategory(player: Player, category: HelpCenterCategory, requestedPage: Int = 0) {
        val topics = availableGuides(player).filter { it.category == category }
        val pages = maxOf(1, (topics.size + GUIDE_PAGE_SIZE - 1) / GUIDE_PAGE_SIZE)
        val page = requestedPage.coerceIn(0, pages - 1)
        markNavigation(player) { openGuideCategory(player, category, page) }
        present(player, presentation.guideScreen(
            id = "help.guides.${category.configId}",
            title = text("category-${category.configId}-title"),
            body = listOf(text("guide-category-body", "count" to topics.size.toString(),
                "page" to (page + 1).toString(), "pages" to pages.toString())),
            buttons = buildList {
                topics.drop(page * GUIDE_PAGE_SIZE).take(GUIDE_PAGE_SIZE).forEach { topic ->
                    add(guideButton(player, topic.id) { openGuideCategory(player, category, page) })
                }
                if (page > 0) add(button("guide_previous", text("guide-previous-label")) { openGuideCategory(player, category, page - 1) })
                if (page + 1 < pages) add(button("guide_next", text("guide-next-label")) { openGuideCategory(player, category, page + 1) })
            },
            exitButton = backButton("back", player, ::openSearchCatalog),
        ))
    }

    private fun guideText(player: Player, id: String): HelpCenterGuideText {
        val guide = settings.guide(id)
        if (id == "worlds" || id == "crops") {
            val selectors = rtpWorlds().destinations.keys
            if (id == "crops" && SURVIVAL_SELECTOR !in selectors && "vanilla" in selectors) {
                return guide.copy(description = "На Выживании сажайте в обычном мире.")
            }
            if (id == "worlds" && selectors.size < 3) {
                val labels = selectors.joinToString(", ") { plainText("rtp-${rtpKey(it)}-label") }
                return guide.copy(
                    description = labels.ifEmpty { plainText("action-unavailable") },
                    body = plainText.serialize(rtpDescription(selectors)) +
                        if (selectors.isEmpty()) "" else "\n\n" + plainText("rtp-guide-body"),
                    keywords = "миры ртп rtp random случайное место $labels",
                )
            }
        }
        if (id == "homes" && !gateway.canPlaceHome) {
            return HelpCenterGuideCatalog.homesFromSpawn.copy(title = guide.title)
        }
        if (id == "particles" && cosmeticsGateway?.canOpen(player) != true) {
            return HelpCenterGuideCatalog.wardrobeWithoutAccessories.copy(title = guide.title)
        }
        if (id != "messages" || ignores.available(player)) return guide
        val full = HelpCenterGuideCatalog.byId.getValue(id).defaults
        val basic = HelpCenterGuideCatalog.basicChat
        return guide.copy(
            description = if (guide.description == full.description) basic.description else guide.description,
            body = if (guide.body == full.body) basic.body else guide.body,
            keywords = if (guide.keywords == full.keywords) basic.keywords else guide.keywords,
        )
    }

    private fun guideButton(player: Player, id: String, returnTo: () -> Unit): PaperDialogButton {
        val guide = guideText(player, id)
        return button("guide_${id.replace('-', '_')}", text("guide-topic-label", "label" to guide.title),
            text("search-result-tooltip", "description" to guide.description)) { openFeatureGuide(player, id, returnTo) }
    }

    private fun openFeatureGuide(player: Player, id: String, returnTo: (() -> Unit)?) {
        // Dispatch in the native callback so ArcFishing inherits the actual parent, including search results.
        if (id == "fishing" && tryOpenFishingAtlas(player)) return
        showFeatureGuide(player, id, returnTo)
    }

    private fun tryOpenFishingAtlas(player: Player): Boolean =
        gateway.canOpenFishingAtlas(player) && execute(player, HelpCenterCommands.FISHING_ATLAS)

    private fun showFeatureGuide(player: Player, id: String, returnTo: (() -> Unit)?) {
        val topic = HelpCenterGuideCatalog.byId[id] ?: return
        val available = availableCatalog(player).associateBy { it.id }
        if (topic.requiredCommand != null && topic.requiredCommand !in available) {
            player.sendMessage(text("action-unavailable"))
            returnTo?.invoke()
            return
        }
        val guide = guideText(player, id)
        val reopen = { showFeatureGuide(player, id, returnTo) }
        markNavigation(player, reopen)
        val quote = if (id == "board") boardQuote(player) else null
        val features = gateway.features()
        val here = if (id == "crops" || id == "fishing") gateway.context(player) else null
        val recipes = CraftGuide.links(id).map { link ->
            button(link.section.replace('-', '_') + "_recipes", PylonArt.text(link.label, PylonArt.CREAM),
                PylonArt.text(link.hint)) {
                CraftGuide(player, player.pylonArtwork(settings.decorationFont == "arc:dialog_ui")) { screen, refresh ->
                    markNavigation(player, refresh)
                    showDialog(player, screen)
                }.open(link.section, reopen)
            }
        }
        val buttons = recipes + topic.actions.mapNotNull { action ->
            when (action) {
                is HelpCenterGuideAction.Command -> available[action.id]?.takeUnless {
                    action.id == "spawn" && here?.server == "spawn" && here.world == "rc_origin_spawn" ||
                        action.id == "board-new" && quote?.allowed != true
                }?.let { commandButton(player, it) }
                is HelpCenterGuideAction.Topic -> guideButton(player, action.id, reopen)
                HelpCenterGuideAction.IgnoreSettings -> ignores.listButton(player, reopen)
                is HelpCenterGuideAction.Page -> {
                    val allowed = when (action.page) {
                        HelpCenterPage.RTP -> rtpWorlds().destinations.let { worlds ->
                            worlds.isNotEmpty() && (here?.server != "survival" ||
                                worlds.none { (selector, world) -> selector != "mining" && world.equals(here.world, true) })
                        }
                        HelpCenterPage.PRIVAT -> HelpCenterFeature.LANDS in features
                        HelpCenterPage.PUBLIC_HOMES -> homes.canBrowsePublic(player)
                        HelpCenterPage.DUNGEONS_GUIDE -> "dungeons" in available
                        HelpCenterPage.WARDROBE -> cosmetics?.canOpen(player) == true
                        else -> true
                    }
                    if (!allowed) null else button("guide_page_${action.page.name.lowercase()}", text(action.labelKey)) {
                        when (action.page) {
                            HelpCenterPage.RTP -> openRtp(player, reopen)
                            HelpCenterPage.WARDROBE -> openWardrobe(player, reopen)
                            HelpCenterPage.PRIVAT -> if (HelpCenterFeature.LANDS in gateway.features()) open(player, action.page)
                            HelpCenterPage.DUNGEONS_GUIDE -> if (availableCatalog(player).any { it.id == "dungeons" }) open(player, action.page)
                            else -> open(player, action.page)
                        }
                    }
                }
                HelpCenterGuideAction.GardenBook -> if (!gateway.canOpenGardenBook(player)) null else {
                    button("guide_garden_book", text("guide-garden-book-label"), text("guide-garden-book-tooltip")) {
                        if (!gateway.canOpenGardenBook(player) || !execute(player, "garden")) reopen()
                    }
                }
                HelpCenterGuideAction.FishingAtlas -> if (!gateway.canOpenFishingAtlas(player)) null else {
                    button("guide_fishing_atlas", text("guide-fishing-atlas-label"), text("guide-fishing-atlas-tooltip")) {
                        if (!tryOpenFishingAtlas(player)) reopen()
                    }
                }
                HelpCenterGuideAction.FarmingShop -> if (!gateway.canOpenFarmingShop(player)) null else {
                    button("guide_farming_shop", text("guide-farming-shop-label"), text("guide-farming-shop-tooltip")) {
                        if (gateway.canOpenFarmingShop(player)) executeInventory(player, "shop Farming") else reopen()
                    }
                }
                HelpCenterGuideAction.MateoOrders -> if ("resource-contracts" !in available) null else {
                    button("guide_mateo_orders", text("guide-mateo-orders-label"), text("guide-mateo-orders-tooltip")) {
                        if (HelpCenterFeature.CONTRACTS !in gateway.features() || !execute(player, "arc contracts open food_orders")) reopen()
                    }
                }
                HelpCenterGuideAction.FurnitureRecipes -> if (!gateway.canOpenFurnitureRecipes()) null else {
                    button("guide_furniture_recipes", text("guide-furniture-recipes-label")) {
                        if (gateway.canOpenFurnitureRecipes()) {
                            markNavigation(player)
                            gateway.openFurnitureRecipes(player) {
                                // A trip through the forum or a private model leaves the native help flow.
                                if (!ArcMenus.hasCurrentDialog(player)) ArcMenus.beginDialogFlow(player)
                                reopen()
                            }
                        } else reopen()
                    }
                }
            }
        }
        // Announcement links start a fresh flow. Core owns the Close footer in this case.
        val actions = if (returnTo == null) buttons + highlightsButton(player, reopen) else buttons
        present(player, presentation.guideScreen(
            id = "help.guide.$id",
            title = text("guide-topic-title", "title" to guide.title),
            body = listOf(presentation.articleText(guide, settings.text("guide-topic-body"), quote)),
            buttons = actions,
            exitButton = returnTo?.let { previous -> backButton("back", player, action = { previous() }) },
        ))
    }

    private fun openPlayers(player: Player, rawQuery: String = "", page: Int = 0, localOnly: Boolean = false) {
        markNavigation(player) { openPlayers(player, rawQuery, page, localOnly) }
        val query = rawQuery.trim().take(16)
        val currentServer = gateway.context(player).server
        val result = HelpCenterPlanner.playerPage(
            player.uniqueId, gateway.onlinePlayers(), query, page,
            server = currentServer.takeIf { localOnly },
        )
        val body = mutableListOf(PaperDialogBody(text(
            "players-body", "count" to result.items.size.toString(), "total" to result.total.toString(),
            "page" to (result.page + 1).toString(), "pages" to result.pages.toString(),
            "scope" to if (localOnly) currentServer else plainText("players-all-servers"),
        ), width = 420))
        if (result.items.isEmpty()) body += PaperDialogBody(text("players-empty"))
        val returnToList = { openPlayers(player, query, result.page, localOnly) }
        present(player, PaperDialogScreen(
            id = "help.players",
            title = text("players-title"), body = body,
            inputs = listOf(PaperDialogTextInput(PLAYER_SEARCH_INPUT, text("players-input"), initial = query, maxLength = 16)),
            buttons = result.items.mapIndexed { index, target ->
                button("player_$index", text("player-label", "player" to target.name),
                    text("player-tooltip", "server" to (target.server ?: plainText("player-server-unknown")))) {
                    openPlayer(player, target, returnToList)
                }
            } + buildList {
                availableCatalog(player).firstOrNull { it.id == "teams" }?.let { add(commandButton(player, it)) }
                add(contextButton("find_player", text("players-search-label"), text("players-search-tooltip")) {
                    openPlayers(player, it.text(PLAYER_SEARCH_INPUT).orEmpty(), localOnly = localOnly)
                })
                add(button("player_scope", text(if (localOnly) "players-network-label" else "players-local-label")) {
                    openPlayers(player, query, localOnly = !localOnly)
                })
                if (query.isNotBlank()) add(button("clear_filter", text("players-clear-label")) {
                    openPlayers(player, localOnly = localOnly)
                })
                add(button("refresh_players", text("refresh-label"), text("refresh-tooltip"), returnToList))
                if (result.page > 0) add(button("previous", text("page-previous-label")) {
                    openPlayers(player, query, result.page - 1, localOnly)
                })
                if (result.page + 1 < result.pages) add(button("next", text("page-next-label")) {
                    openPlayers(player, query, result.page + 1, localOnly)
                })
            },
            exitButton = rootButton(player), columns = 2,
        ))
    }

    private fun openPlayer(player: Player, target: HelpCenterPlayer, returnToList: () -> Unit = { openPlayers(player) }) {
        markNavigation(player) { openPlayer(player, target, returnToList) }
        val buttons = mutableListOf(
            button("tpa", text("player-tpa-label")) { execute(player, HelpCenterCommands.teleportRequest(target.name)) }.closing(),
            button("tpahere", text("player-tpahere-label")) { execute(player, HelpCenterCommands.teleportHere(target.name)) }.closing(),
            button("message", text("player-message-label")) { openPlayerMessage(player, target, returnToList) },
            button("pay", text("player-pay-label")) { openPlayerPayment(player, target, returnToList) },
        )
        if (HelpCenterFeature.DUELS in gateway.features()) {
            buttons += button("duel", text("player-duel-label")) { execute(player, HelpCenterCommands.duel(target.name)) }.closing()
        }
        if (HelpCenterFeature.LANDS in gateway.features()) {
            buttons += button("invite", text("player-invite-label")) { inviteToLand(player, target) }
        }
        ignores.playerButton(player, target) { openPlayer(player, target, returnToList) }?.let(buttons::add)
        present(
            player,
            PaperDialogScreen(
                id = "help.player",
                title = text("player-title", "player" to target.name),
                body = listOf(
                    DialogTables.body(
                        rows = listOf(
                            text("table-player-label") to Component.text(target.name),
                            text("table-server-label") to Component.text(target.server ?: plainText("player-server-unknown")),
                        ),
                        headers = text("table-label-heading") to text("table-value-heading"),
                        frame = DialogTables.Frame.EPIC,
                        width = 320,
                    ),
                    PaperDialogBody(text("table-player-help"), width = 500),
                ),
                buttons = buttons,
                exitButton = button("back", text("back-label"), action = returnToList),
                columns = 2,
            ),
        )
    }

    private fun openPlayerMessage(player: Player, target: HelpCenterPlayer, returnToList: () -> Unit = { openPlayers(player) }) {
        markNavigation(player)
        present(
            player,
            PaperDialogScreen(
                id = "help.message",
                title = text("message-title", "player" to target.name),
                body = listOf(PaperDialogBody(text("message-body", "player" to target.name))),
                inputs = listOf(PaperDialogTextInput(MESSAGE_INPUT, text("message-input"), maxLength = 128)),
                buttons = listOf(contextButton("send", text("message-send-label")) { context ->
                    val command = runCatching { HelpCenterCommands.message(target.name, context.text(MESSAGE_INPUT).orEmpty()) }.getOrNull()
                    if (command == null) {
                        player.sendMessage(text("invalid-message"))
                        openPlayerMessage(player, target, returnToList)
                    } else execute(player, command)
                }.closing()),
                exitButton = backButton("back", player, action = { openPlayer(it, target, returnToList) }),
            ),
        )
    }

    private fun openPlayerPayment(player: Player, target: HelpCenterPlayer, returnToList: () -> Unit = { openPlayers(player) }) {
        markNavigation(player)
        present(
            player,
            PaperDialogScreen(
                id = "help.pay",
                title = text("pay-title", "player" to target.name),
                body = listOf(PaperDialogBody(text("pay-body", "player" to target.name))),
                inputs = listOf(PaperDialogTextInput(AMOUNT_INPUT, text("pay-input"), maxLength = 16)),
                buttons = listOf(contextButton("continue", text("pay-continue-label")) { context ->
                    val rawAmount = context.text(AMOUNT_INPUT).orEmpty()
                    val command = runCatching { HelpCenterCommands.pay(target.name, rawAmount) }.getOrNull()
                    if (command == null) {
                        player.sendMessage(text("invalid-amount"))
                        openPlayerPayment(player, target, returnToList)
                    } else openPaymentConfirmation(player, target, rawAmount.replace(',', '.').trim(), command, returnToList)
                }),
                exitButton = backButton("back", player, action = { openPlayer(it, target, returnToList) }),
            ),
        )
    }

    private fun openPaymentConfirmation(player: Player, target: HelpCenterPlayer, amount: String, command: String, returnToList: () -> Unit = { openPlayers(player) }) {
        markNavigation(player)
        present(
            player,
            PaperDialogScreen(
                id = "help.pay.confirm",
                title = text("pay-confirm-title"),
                body = listOf(PaperDialogBody(text("pay-confirm-body", "player" to target.name, "amount" to amount))),
                buttons = listOf(button("confirm", text("pay-confirm-label")) { execute(player, command) }.closing()),
                exitButton = backButton("back", player, action = { openPlayerPayment(it, target, returnToList) }),
            ),
        )
    }

    private fun openSettings(player: Player) = personalSettings.open(player)

    private fun openRecovery(player: Player, returnTo: HelpCenterPage = HelpCenterPage.COMMANDS) {
        markNavigation(player) { openRecovery(player, returnTo) }
        present(
            player,
            PaperDialogScreen(
                id = "help.recovery",
                title = text("recovery-title"),
                body = listOf(presentation.callout(text("recovery-body"), 500)),
                buttons = HelpCenterProblem.entries.map { problem ->
                    button(
                        "problem_${problem.name.lowercase()}",
                        text("problem-${problem.name.lowercase().replace('_', '-')}-label"),
                    ) { hub.openDiagnostics(player, problem) { openRecovery(player, returnTo) } }
                }.plus(button("stuck", text("stuck-label"), commandTooltip("stuck")) { execute(player, "stuck") }.closing())
                    .map { it.copy(width = 230) },
                exitButton = backButton("back", player, action = { open(player, returnTo) }),
                columns = 2,
            ),
        )
    }

    private fun openSearch(player: Player, rawQuery: String) {
        val query = rawQuery.trim().take(120)
        val token = markNavigation(player) { openSearch(player, query) }
        present(player, PaperDialogScreen(
            id = "help.search",
            title = text("search-title"),
            body = listOf(presentation.panel(text("search-loading"), 468)),
            inputs = listOf(searchInput(query)),
            buttons = searchControls(player),
            exitButton = backButton("back", player, ::openCommands),
            columns = 2,
        ))
        searchService.search(availableSearchCatalog(player), query, settings.maxSearchResults, playerId = player.uniqueId)
            .whenCompleteSync(tasks) { result, failure ->
                if (!active || !player.isOnline || !navigation.isCurrent(player, token)) return@whenCompleteSync
                val available = availableSearchCatalog(player)
                val allowedIds = available.mapTo(hashSetOf()) { it.id }
                val resolved = if (failure == null && result != null) {
                    result.copy(entries = result.entries.filter { it.id in allowedIds })
                } else HelpCenterSearchResult(HelpCenterPlanner.search(available, query, settings.maxSearchResults), HelpCenterSearchMode.LEXICAL)
                showSearchResults(player, query, resolved)
            }
    }

    private fun searchInput(query: String) =
        PaperDialogTextInput(SEARCH_INPUT, text("search-input"), initial = query, maxLength = 120, width = 460)

    private fun searchControls(player: Player): List<PaperDialogButton> = listOf(
        contextButton("search", text("search-label"), text("search-tooltip")) { context ->
            openSearch(player, context.text(SEARCH_INPUT).orEmpty())
        },
        button("search_catalog", text("search-catalog-label"), text("search-catalog-tooltip")) { openSearchCatalog(player) },
    ).map { it.copy(width = 230) }

    private fun showSearchResults(player: Player, query: String, result: HelpCenterSearchResult) {
        // Returning from a revoked action should refresh these results without submitting the search again.
        markNavigation(player) { showSearchResults(player, query, result) }
        val available = availableSearchCatalog(player).associateBy { it.id }
        val entries = result.entries.mapNotNull { available[it.id] }
        val summary = text("search-body", "query" to query.ifEmpty { plainText("search-all-query") }, "count" to entries.size.toString())
        val body = buildList {
            add(presentation.panel(summary, 468))
            if (result.mode == HelpCenterSearchMode.LEXICAL) add(presentation.paragraph(text("search-lexical-notice"), 468))
            if (entries.isEmpty()) add(presentation.panel(text("search-empty"), 468))
        }
        present(player, PaperDialogScreen(
            id = "help.search",
            title = text("search-title"),
            body = body,
            inputs = listOf(searchInput(query)),
            buttons = entries.map { searchResultButton(player, it) { showSearchResults(player, query, result) } }
                .map { presentation.sizeAction(it, 230) } + searchControls(player),
            exitButton = backButton("back", player, ::openCommands),
            columns = 2,
        ))
    }

    private fun openCategory(player: Player, category: HelpCenterCategory, returnToRoot: Boolean = false) {
        markNavigation(player) { openCategory(player, category, returnToRoot) }
        val hidden = when (category) {
            HelpCenterCategory.TRADE -> setOf("board-new", "board-mine")
            HelpCenterCategory.PROGRESS -> setOf("rankup")
            HelpCenterCategory.TECHNOLOGY -> setOf("items")
            else -> emptySet()
        }
        val entries = availableCatalog(player).filter { it.category == category && it.id !in hidden }
        val showFarmGuide = category == HelpCenterCategory.ACTIVITIES && entries.none { it.id == "farms" }
        val bodyKey = when (category) {
            HelpCenterCategory.TRADE -> when {
                entries.any { it.id == "board" } -> "category-trade-board-body"
                entries.any { it.id == "resource-contracts" } -> "category-trade-body"
                else -> "category-body"
            }
            HelpCenterCategory.ACTIVITIES, HelpCenterCategory.PROGRESS, HelpCenterCategory.TECHNOLOGY ->
                "category-${category.configId}-body"
            else -> "category-body"
        }
        val compact = category == HelpCenterCategory.ACTIVITIES || category == HelpCenterCategory.TRADE
        val id = "help.category.${category.configId}"
        val title = text("category-${category.configId}-title")
        val body = listOf(presentation.panel(
            text(if (entries.isEmpty() && !showFarmGuide) "category-empty" else bodyKey),
            if (compact) HelpCenterPresentation.PANEL_WIDTH else 468,
            when (category) {
                HelpCenterCategory.TRADE -> DialogTables.PanelSkin.ORNATE
                HelpCenterCategory.ACTIVITIES -> DialogTables.PanelSkin.COCOA
                HelpCenterCategory.TECHNOLOGY -> DialogTables.PanelSkin.EVERGREEN
                else -> DialogTables.PanelSkin.NAVY
            },
        ))
        val buttons = buildList {
            if (category == HelpCenterCategory.TECHNOLOGY) {
                add(button("held_item", text("context-item-label"), text("item-tooltip")) { hub.openItem(player) })
            }
            addAll(entries.map { commandButton(player, it) })
            if (showFarmGuide) add(guideButton(player, "farms") {
                openCategory(player, category, returnToRoot)
            }.copy(label = text("command-farms-label")))
        }.ifEmpty { listOf(button("empty_search", text("commands-label")) { openCommands(player) }) }
        val exit = backButton("back", player, if (returnToRoot) ::openRoot else ::openSearchCatalog)
        present(player, if (compact) presentation.compactScreen(id, title, body, buttons, exit)
        else PaperDialogScreen(id = id, title = title, body = body, buttons = buttons.map { presentation.sizeAction(it, 230) },
            exitButton = exit, columns = 2))
    }

    internal fun openCreateHome(player: Player) = homes.openMine(player, create = true)

    fun openHome(player: Player, home: HelpCenterHome) = homes.openOwnCard(player, home)

    private fun openTravel(player: Player) {
        val token = markNavigation(player) { openTravel(player) }
        fun display(body: PaperDialogBody) {
            val available = availableCatalog(player).map { it.id }.toSet()
            val buttons = buildList {
                add(button("my_homes", text("my-homes-label"), text("my-homes-tooltip")) { homes.openMine(player) })
                if (homes.canBrowsePublic(player)) {
                    add(button("public_homes", text("public-homes-label"), text("public-homes-tooltip")) { homes.openPublic(player) })
                }
                if ("rtp" in available) add(button("rtp", text("rtp-label"), text("rtp-tooltip")) { openRtp(player) })
                if ("places" in available) add(contextButton("warps", text("places-label"), commandTooltip("places")) {
                    executeCatalog(player, "places", it)
                })
                add(contextButton("spawn", text("spawn-label"), commandTooltip("spawn")) { executeCatalog(player, "spawn", it) }.closing())
                add(contextButton("back_command", text("back-command-label"), commandTooltip("back")) {
                    executeCatalog(player, "back", it)
                }.closing())
                homes.adminButton(player)?.let(::add)
            }
            present(player, PaperDialogScreen(
                id = "help.travel", title = text("travel-title"), body = listOf(body),
                buttons = buttons.map { it.copy(width = 148) }, columns = 2, exitButton = rootButton(player),
            ))
        }

        display(PaperDialogBody(text("travel-loading")))
        gateway.loadHomes(player, settings.loadTimeoutSeconds).whenCompleteSync(tasks) { snapshot, failure ->
            if (!active || !player.isOnline || !navigation.isCurrent(player, token)) return@whenCompleteSync
            if (failure != null || snapshot == null) return@whenCompleteSync display(PaperDialogBody(text("travel-error")))
            val facts = buildList {
                add(presentation.fieldLabel(DialogDecoration.FieldIcon.HOMES, text("table-homes-label")) to
                    text("homes-count", "used" to snapshot.usedSlots.toString(), "maximum" to snapshot.maxSlots.toString()))
                if (snapshot.usedWarps != null && snapshot.maxWarps != null) {
                    add(presentation.fieldLabel(DialogDecoration.FieldIcon.WORLD, text("table-warps-label")) to
                        text("homes-count", "used" to snapshot.usedWarps.toString(), "maximum" to snapshot.maxWarps.toString()))
                }
            }
            display(presentation.highlights(facts, 296, facts.size))
        }
    }

    /** Kept in this dialog's callbacks, so reopening a card returns to the same sections and page. */
    private data class WarpSections(val server: Boolean = true, val players: Boolean = false, val page: Int = 0)

    private fun openWarps(player: Player, requested: WarpSections = WarpSections(), context: PaperDialogClickContext? = null) {
        val allowed = availableCatalog(player).any { it.id == "warps" }
        val state = if (allowed || !requested.players) requested else WarpSections()
        val places = if (state.server) gateway.serverWarps(player) else emptyList()
        val warps = if (!state.players) emptyList() else try {
            gateway.loadWarps(player).filter(HelpCenterWarp::visibleInPlayerSection)
        } catch (failure: Exception) {
            ru.arc.util.Logging.error("Could not load native player warps for {}", player.name, failure)
            null
        }
        val pages = maxOf(1, (warps.orEmpty().size + WARPS_PAGE_SIZE - 1) / WARPS_PAGE_SIZE)
        val current = if (state.players && warps != null) state.copy(page = state.page.coerceIn(0, pages - 1)) else state
        markNavigation(player) { openWarps(player, current) }
        val theme = if (settings.decorationFont.isEmpty()) null else DialogDecoration.library()
        val width = DialogVillageFiller.NARROW
        val grid = mutableListOf<PaperDialogButton>()
        fun section(id: String, title: String, expanded: Boolean, icon: Int, toggled: WarpSections) {
            grid += DialogSectionHeader.threeButtons(theme, width, id, text(title),
                text(if (expanded) "warps-collapse" else "warps-expand"), expanded, id == "server_warps", icon) {
                openWarps(player, toggled)
            }
        }
        fun finish(id: String) {
            while (grid.size % WARP_COLUMNS != 0) {
                grid += DialogVillageFiller.narrow(theme, "fill_${id}_${grid.size}")
            }
        }

        section("server_warps", "places-title", current.server, 0x10A003, current.copy(server = !current.server))
        if (current.server) {
            places.forEach { place ->
                grid += contextButton("place_${place.id}", text("place-${place.id}-label"), text("place-${place.id}-tooltip")) {
                    if (travelToPlace(player, place, it)) {
                        markNavigation(player)
                        closeDialog(player)
                    } else {
                        openWarps(player, current)
                    }
                }
            }
            finish("places")
        }

        if (allowed) section("player_warps", "warps-title", current.players, 0x10A012, current.copy(players = !current.players))
        if (current.players) {
            if (warps.isNullOrEmpty()) {
                grid += PaperDialogButton.decoration(PaperDialogActionId.of("warps_status"),
                    text(if (warps == null) "warps-load-failed" else "warps-none"), width)
                grid += contextButton("retry", text("warps-retry-label"), text(if (warps == null) "warps-error" else "warps-empty")) {
                    openWarps(player, current, it)
                }
                finish("status")
            } else {
                warps.drop(current.page * WARPS_PAGE_SIZE).take(WARPS_PAGE_SIZE).forEachIndexed { index, warp ->
                    val name = warpButtonName(warp.name, width)
                    val details = text("warp-tooltip", "owner" to warp.owner, "world" to destinationWorld(warp.world))
                    val hint = if (name == warp.name) details
                        else text("warp-title", "warp" to warp.name).appendNewline().append(details)
                    grid += contextButton("warp_$index", text("warp-label", "warp" to name), hint) {
                        openWarp(player, warp, { ctx -> openWarps(player, current, ctx) })
                        it.reportOutcome("succeeded", null, "warp:${warp.id}")
                    }
                }
                finish("warps")
                // Two headings, five rows and this pager fit in the 174px minimum viewport.
                if (pages > 1) {
                    fun pageLink(direction: String, page: Int) =
                        if (page in 0 until pages) contextButton("warps_$direction", text("warps-page-$direction-label")) {
                            openWarps(player, current.copy(page = page), it)
                        } else DialogVillageFiller.narrow(theme, "fill_$direction")
                    grid += pageLink("previous", current.page - 1)
                    grid += PaperDialogButton.decoration(PaperDialogActionId.of("warps_page"),
                        text("warps-page", "page" to (current.page + 1).toString(), "pages" to pages.toString()), width)
                    grid += pageLink("next", current.page + 1)
                }
            }
        }

        val body = buildList {
            if (current.server && places.isEmpty()) add(PaperDialogBody(text("places-unavailable"), 288))
        }
        present(player, PaperDialogScreen(
            id = "help.travel.warps", title = text("warps-menu-title"), body = body,
            buttons = grid.map { it.copy(width = width) }, columns = WARP_COLUMNS,
            exitButton = backButton("back", player, ::openTravel),
        ))
        when {
            requested.players && !allowed -> context?.reportOutcome("rejected", "catalog_unavailable", "help.travel.warps")
            warps == null -> context?.reportOutcome("failed", "catalog_load_failed", "help.travel.warps")
            else -> context?.reportOutcome("succeeded", null, "help.travel.warps")
        }
    }

    /** Only the grid caption is shortened. The tooltip and destination card keep the full player-supplied name. */
    private fun warpButtonName(name: String, width: Int): String {
        fun fits(value: String): Boolean {
            val label = text("warp-label", "warp" to value)
            val pixels = DialogTextLayout.naturalWidth(label) ?: (value.codePointCount(0, value.length) * 9 + 8)
            return pixels <= width - 8
        }
        if (fits(name)) return name
        fun shortened(count: Int) = name.substring(0, name.offsetByCodePoints(0, count)).trimEnd() + "…"
        var low = 0
        var high = name.codePointCount(0, name.length)
        while (low + 1 < high) {
            val middle = (low + high) ushr 1
            if (fits(shortened(middle))) low = middle else high = middle
        }
        return shortened(low)
    }

    fun travelToPlace(player: Player, place: ServerWarp, context: PaperDialogClickContext? = null): Boolean {
        val target = "place:${place.id}"
        if (place !in gateway.serverWarps(player)) {
            context?.reportOutcome("rejected", "destination_unavailable", target)
            player.sendMessage(text("places-unavailable"))
            return false
        }
        if (!gateway.travelTo(player, place)) {
            context?.reportOutcome("failed", "travel_failed", target)
            player.sendMessage(text("place-failed"))
            return false
        }
        context?.reportOutcome("requested", null, target)
        return true
    }

    private fun openWarp(
        player: Player, warp: HelpCenterWarp, back: (PaperDialogClickContext?) -> Unit, changed: Boolean = false,
    ) {
        markNavigation(player) { back(null) }
        val body = mutableListOf(
            DialogTables.body(rows = listOf(
                text("warp-owner-label") to text("warp-value", "value" to warp.owner),
                text("warp-world-label") to text("warp-value", "value" to destinationWorld(warp.world)),
                text("warp-price-label") to text("warp-value", "value" to warp.priceLabel),
            ), frame = DialogTables.Frame.RARE, width = 320),
            PaperDialogBody(text("warp-description", "description" to (warp.description ?: settings.text("warp-no-description"))), width = 500),
            PaperDialogBody(text("warp-conditions"), width = 500),
        )
        if (changed) body += PaperDialogBody(text("warp-changed"), width = 500)
        present(player, PaperDialogScreen(
            id = "help.travel.warp",
            title = text("warp-title", "warp" to warp.name),
            body = body,
            buttons = if (changed) listOf(contextButton("refresh", text("warps-refresh-label")) { back(it) }) else listOf(
                contextButton("teleport", text("warp-teleport-label"), text("warp-teleport-tooltip")) { context ->
                    val sent = runCatching { gateway.teleportWarp(player, warp) }.onFailure { failure ->
                        ru.arc.util.Logging.error("Could not request warp {} for {}", warp.id, player.name, failure)
                    }.getOrNull()
                    val target = "warp:${warp.id}"
                    when (sent) {
                        true -> context.reportOutcome("requested", null, target)
                        false -> context.reportOutcome("rejected", "revalidation_failed", target)
                        null -> context.reportOutcome("failed", "warp_request_failed", target)
                    }
                    if (sent == true) closeDialog(player) else openWarp(player, warp, back, changed = true)
                },
            ),
            exitButton = contextButton("back", text("back-label")) { back(it) },
        ))
    }

    private fun rtpKey(selector: String) = if (selector == SURVIVAL_SELECTOR) "biomes" else selector

    private fun rtpDescription(selectors: Set<String>): Component = when (selectors.size) {
        0 -> text("action-unavailable")
        3 -> text("rtp-body")
        else -> Component.join(JoinConfiguration.newlines(), selectors.map {
            val key = rtpKey(it)
            text("rtp-$key-label").append(Component.text(" · ")).append(text("rtp-$key-tooltip"))
        })
    }

    private fun openRtp(player: Player, returnTo: () -> Unit = { openTravel(player) }) {
        val selectors = rtpWorlds().destinations.keys
        selectors.singleOrNull()?.let { return openRtpMode(player, it, returnTo) }
        val paired = selectors == setOf("vanilla", "mining")
        val reopen = { openRtp(player, returnTo) }
        markNavigation(player, reopen)
        present(
            player,
            PaperDialogScreen(
                id = "help.travel.rtp",
                title = text("rtp-title"),
                body = listOf(if (paired) {
                    presentation.worldChoice(text("rtp-vanilla-summary"), text("rtp-mining-summary"), rtpDescription(selectors))
                } else presentation.callout(rtpDescription(selectors), 300)),
                buttons = selectors.map { selector ->
                    val destination = rtpKey(selector)
                    button("rtp_$destination", text("rtp-$destination-label").append(Component.text(" ›")),
                        if (paired) Component.empty() else text("rtp-$destination-tooltip")) {
                        openRtpMode(player, selector, reopen)
                    }.copy(width = 144)
                },
                exitButton = backButton("back", player, action = { returnTo() }),
                columns = 2,
            ),
        )
    }

    private fun openRtpMode(player: Player, selector: String, returnTo: () -> Unit) {
        val world = rtpWorlds().destinations[selector] ?: return returnTo()
        val token = markNavigation(player) { openRtpMode(player, selector, returnTo) }
        val destination = rtpKey(selector)
        val command = settings.action("rtp-$destination")
        fun inWorld() = player.world.name.equals(world, ignoreCase = true)
        fun travel(returning: Boolean) {
            if (!active || !player.isOnline || !navigation.isCurrent(player, token)) return
            closeDialog(player)
            if (rtpWorlds().destinations[selector] != world || (returning && inWorld())) {
                player.sendMessage(text("action-unavailable"))
                return
            }
            execute(player, if (returning) "$command --only-if-first" else command)
        }

        fun display(available: Boolean?) {
            val here = inWorld()
            val returning = !here && available == true
            val body = when {
                here -> "rtp-current-body"
                available == null -> "rtp-loading-body"
                returning -> "rtp-mode-body"
                else -> "rtp-$destination-start-body"
            }
            val buttons = buildList {
                if (returning) add(button("return_world", text("rtp-return-label")) { travel(true) }.copy(width = 144))
                if (available != null || here) {
                    val label = if (here || returning) "rtp-new-label" else "rtp-$destination-start-label"
                    add(button("new_place", text(label)) { travel(false) }.copy(width = if (returning) 144 else 164))
                }
            }
            present(player, PaperDialogScreen(
                id = "help.travel.rtp.mode",
                title = text("rtp-$destination-label"),
                body = listOf(presentation.travelScene(text(body), stage = if (selector == "mining") 0 else 1)),
                buttons = buttons, columns = if (returning) 2 else 1,
                exitButton = backButton("back", player, action = { returnTo() }),
            ))
        }

        if (inWorld()) return display(false)
        val permission = gateway.canReturnToRtp(player, selector, world)
        if (permission.isDone && !permission.isCompletedExceptionally) return display(permission.getNow(false))
        // Register the child before leaving the native click callback so Back also cancels this lookup.
        display(null)
        permission.whenCompleteSync(tasks) { allowed, failure ->
            if (!active || !player.isOnline || !navigation.isCurrent(player, token)) return@whenCompleteSync
            if (rtpWorlds().destinations[selector] != world) return@whenCompleteSync returnTo()
            display(failure == null && allowed == true)
        }
    }

    private fun openBuilder(player: Player) {
        markNavigation(player) { openBuilder(player) }
        present(
            player,
            presentation.guideScreen(
                id = "help.builder",
                title = text("builder-title"),
                body = listOf(text("builder-body")),
                buttons = listOf(
                    button("builder_projects", text("builder-projects-label"), text("builder-projects-tooltip")) {
                        execute(player, "builder projects")
                    }.closing(),
                    button("builder_wand", text("builder-wand-label"), text("builder-wand-tooltip")) {
                        execute(player, "builder wand")
                    }.closing(),
                    button("builder_help", text("builder-help-label"), text("builder-help-tooltip")) {
                        execute(player, "builder")
                    }.closing(),
                ),
                exitButton = backButton("back", player, action = { openCategory(it, HelpCenterCategory.TECHNOLOGY, true) }),
            ),
        )
    }

    private fun categoryButton(player: Player, category: HelpCenterCategory): PaperDialogButton =
        button("category_${category.configId}", text("category-${category.configId}-label"), text("category-body")) {
            openCategory(player, category)
        }

    private fun rootCategoryButton(
        player: Player, category: HelpCenterCategory, tooltip: String = "category-${category.configId}-tooltip",
    ): PaperDialogButton =
        button(
            "root_${category.configId}",
            text("category-${category.configId}-label"),
            text(tooltip),
        ) {
            openCategory(player, category, returnToRoot = true)
        }

    private fun commandButton(player: Player, command: HelpCenterCommand): PaperDialogButton {
        val label = when (command.id) {
            "events", "duels", "giveaways", "dungeons", "farms", "vote", "parkour", "civs",
            "blokbank", "board", "board-deals", "resource-contracts", "contracts-hand", "shops", "loot", "auction",
            "enchants", "enchanter", "builder", "mounts",
            "chat-global", "chat-local", "lands-borders", "trails-on", "trails-off", "particles", "tpa-ignore" ->
                text("command-${command.id}-label")
            else -> text("command-label", "label" to command.label)
        }
        val result = contextButton(
            "command_${command.id}",
            label,
            text("command-tooltip", "description" to command.description, "command" to command.displayCommand),
        ) {
            if (command.id == "privat") open(player, HelpCenterPage.PRIVAT) else executeCatalog(player, command.id, it)
        }
        return if (command.id == "privat" || command.opensDialog || command.opensInventory) {
            result
        } else result.closing()
    }

    private fun searchResultButton(player: Player, entry: HelpCenterSearchEntry, returnTo: () -> Unit): PaperDialogButton {
        val result = button(
            "result_${entry.id.replace('-', '_')}",
            text("command-label", "label" to entry.label),
            entry.command?.takeIf { entry.action is HelpCenterSearchAction.Execute }?.let { command ->
                text("command-tooltip", "description" to entry.description, "command" to command)
            } ?: text("search-result-tooltip", "description" to entry.description),
        ) {
            when (val action = entry.action) {
                is HelpCenterSearchAction.Execute -> catalogById[entry.id]?.let { hub.openCatalogAction(player, it, returnTo) }
                is HelpCenterSearchAction.OpenPage -> when (action.page) {
                    HelpCenterPage.HIGHLIGHTS -> openHighlights(player, returnTo)
                    HelpCenterPage.PYLON -> pylon.open(player, returnTo)
                    else -> open(player, action.page)
                }
                is HelpCenterSearchAction.OpenGuide -> openFeatureGuide(player, action.guideId, returnTo)
                is HelpCenterSearchAction.OpenRole -> openRole(player, action.group, returnTo)
                is HelpCenterSearchAction.OpenEnchantmentGuide -> HelpCenterEnchantmentGuideTopic.byId[action.topicId]?.let {
                    enchantments.openTopic(player, it, returnTo)
                }
                HelpCenterSearchAction.CreateHome -> openCreateHome(player)
            }
        }
        return result
    }

    private fun execute(player: Player, command: String, native: Boolean = false): Boolean =
        dispatch(player, "action-failed", native) { gateway.execute(player, command) }

    private fun openDungeonMenu(player: Player): Boolean =
        dispatch(player, "action-unavailable", native = true) { gateway.openDungeons(player) }

    private inline fun dispatch(player: Player, failureKey: String, native: Boolean, action: () -> Boolean): Boolean {
        // Core consumed this visit's actions before invoking us. A refused native handoff needs fresh buttons.
        val origin = if (native) navigation.returnTarget(player) else null
        val token = markNavigation(player)
        if (action()) return true
        player.sendMessage(text(failureKey))
        if (navigation.isCurrent(player, token)) origin?.invoke()
        return false
    }

    private fun executeCommand(player: Player, command: HelpCenterCommand): Boolean = when {
        command.id == "skills" -> if (gateway.openSkillsDialog(player)) {
            markNavigation(player)
            true
        } else {
            // Only the legacy provider needs an inventory-close return.
            executeInventory(player, command.command)
        }
        command.opensInventory -> executeInventory(player, command.command)
        else -> execute(player, command.command, native = command.opensDialog)
    }

    private fun executeCatalog(player: Player, id: String, context: PaperDialogClickContext) {
        val target = when (id) {
            "warps", "places" -> "help.travel.warps"
            "shops" -> "help.trade.shops"
            else -> "command:$id"
        }
        val command = availableCatalog(player).firstOrNull { it.id == id }
        if (command == null) {
            context.reportOutcome("rejected", "catalog_unavailable", target)
            player.sendMessage(text("action-unavailable"))
            if (catalogById[id]?.let { it.opensDialog || it.opensInventory } == true) {
                navigation.returnTarget(player)?.invoke()
            }
            return
        }
        if (id == "rules") {
            openRules(player)
        } else if (id == "shops") {
            shops.open(player, context, navigation.returnTarget(player) ?: { openCategory(player, HelpCenterCategory.TRADE, true) })
        } else if (id == "places" || id == "warps") {
            openWarps(player, WarpSections(server = id == "places", players = id == "warps"), context)
        } else if (id == "rtp") {
            openRtp(player, navigation.returnTarget(player) ?: { openTravel(player) })
        } else if (id == "particles") {
            val returnTo = navigation.returnTarget(player) ?: { openRoot(player) }
            openWardrobe(player, returnTo)
        } else if (id == "backpack") {
            if (gateway.openBackpack(player)) {
                markNavigation(player)
                context.reportOutcome("requested", null, target)
            } else {
                context.reportOutcome("rejected", "backpack_unavailable", target)
                player.sendMessage(text("action-unavailable"))
                navigation.returnTarget(player)?.invoke()
            }
        } else if (id == "builder") {
            openBuilder(player)
        } else if (id == "dungeons") {
            if (openDungeonMenu(player)) context.reportOutcome("requested", null, target)
            else context.reportOutcome("rejected", "dungeons_unavailable", target)
        } else if (id == "enchants") {
            val returnTo = navigation.returnTarget(player) ?: { openRoot(player) }
            enchantments.open(player, returnTo)
        } else if (id == "enchanter") {
            val returnTo = navigation.returnTarget(player) ?: { openRoot(player) }
            showBookShop(player, returnTo)
        } else if (executeCommand(player, command)) {
            context.reportOutcome("requested", null, target)
        } else {
            context.reportOutcome("failed", "command_not_dispatched", target)
        }
    }

    private fun executeInventory(player: Player, command: String): Boolean {
        val returnTo = navigation.returnTarget(player) ?: { openRoot(player) }
        markNavigation(player)
        inventoryReturn.arm(player, returnTo)
        val executed = try {
            gateway.execute(player, command)
        } catch (failure: Throwable) {
            inventoryReturn.cancel(player)
            throw failure
        }
        if (!executed) {
            inventoryReturn.cancel(player)
            player.sendMessage(text("action-failed"))
            returnTo()
        }
        return executed
    }

    private fun commandTooltip(id: String): Component {
        if (id in setOf("chat-global", "chat-local", "trails-on", "trails-off", "particles")) return text("setting-$id-tooltip")
        val command = catalogById.getValue(id)
        return text("command-tooltip", "description" to command.description, "command" to command.displayCommand)
    }

    private fun availableCatalog(player: Player): List<HelpCenterCommand> {
        val features = gateway.features()
        return catalog.filter { command ->
            (command.id != "rtp" || rtpWorlds().destinations.isNotEmpty()) &&
                (command.requiredFeature == null || command.requiredFeature in features) &&
                (command.permission == null || player.hasPermission(command.permission)) &&
                (command.anyPermissions.isEmpty() || command.anyPermissions.any(player::hasPermission))
        }
    }

    private fun availableSearchCatalog(player: Player): List<HelpCenterSearchEntry> {
        val availableIds = availableCatalog(player).mapTo(hashSetOf()) { it.id }
        val canPlace = gateway.canPlaceHome
        return searchCatalog.mapNotNull { entry ->
            val topic = (entry.action as? HelpCenterSearchAction.OpenGuide)?.guideId?.let(HelpCenterGuideCatalog.byId::get)
            when {
                topic?.requiredCommand != null && topic.requiredCommand !in availableIds -> null
                entry.command != null && entry.id !in availableIds -> null
                entry.action == HelpCenterSearchAction.CreateHome && !homes.canSetHome(player) -> null
                !canPlace && entry.id == "home-move" -> null
                entry.id in setOf("guide-messages", "guide-homes", "guide-worlds", "guide-crops", "guide-particles") -> guideText(player, entry.id.removePrefix("guide-")).let {
                    entry.copy(description = it.description, keywords = it.keywords)
                }
                else -> entry
            }
        } + staffGuides(player, withDetails = true).map { it.searchEntry() }
    }

    private fun rootButton(player: Player): PaperDialogButton = backButton("root", player, ::openRoot, "root-label")

    private fun backButton(
        id: String,
        player: Player,
        action: (Player) -> Unit,
        label: String = "back-label",
    ): PaperDialogButton = button(id, text(label)) { action(player) }

    private fun button(
        id: String,
        label: Component,
        tooltip: Component = Component.empty(),
        action: () -> Unit,
    ): PaperDialogButton = PaperDialogButton(PaperDialogActionId.of(id.replace('-', '_')), label, tooltip) { action() }

    private fun contextButton(
        id: String,
        label: Component,
        tooltip: Component = Component.empty(),
        action: (PaperDialogClickContext) -> Unit,
    ): PaperDialogButton = PaperDialogButton(PaperDialogActionId.of(id.replace('-', '_')), label, tooltip, onClick = action)

    private fun PaperDialogButton.closing(): PaperDialogButton = copy(closeDialogBeforeAction = true)

    private fun text(key: String, vararg placeholders: Pair<String, String>): Component = miniMessage.deserialize(
        settings.text(key),
        TagResolver.resolver(placeholders.map { (name, value) -> Placeholder.unparsed(name, value) }),
    ).decoration(TextDecoration.ITALIC, false)

    private fun plainText(key: String): String = plainText.serialize(text(key))

    private fun markNavigation(player: Player, reopen: (() -> Unit)? = null): Long = navigation.visit(player, reopen)

    private data class CommandDefinition(
        val id: String,
        val category: HelpCenterCategory,
        val command: String,
        val requiredFeature: HelpCenterFeature? = null,
        val permission: String? = null,
        val opensInventory: Boolean = false,
        val anyPermissions: Set<String> = emptySet(),
    )

    private data class IntentDefinition(val id: String, val action: HelpCenterSearchAction)

    companion object {
        // These commands join Core's shared history while this callback is active.
        private val NATIVE_DIALOG_COMMANDS = setOf("rules", "events", "farms", "civs", "giveaways", "jobs", "rank", "teams", "quests", "skills", "builder", "warps", "rtp", "enchants", "enchanter", "contracts-inventory", "resource-contracts", "contracts-hand", "backpack", "particles",
            "places", "blokbank", "board", "board-deals", "board-mine", "board-new", "duels", "dungeons", "shops")
        private const val GUIDE_PAGE_SIZE = 10
        internal val catalogCommandIds: Set<String> get() = DEFINITIONS.mapTo(linkedSetOf()) { it.id }
        private const val WARP_COLUMNS = 3
        private const val WARPS_PAGE_SIZE = 5 * WARP_COLUMNS
        private val SEARCH_INPUT = PaperDialogInputId.of("search")
        private val PLAYER_SEARCH_INPUT = PaperDialogInputId.of("player_search")
        private val MESSAGE_INPUT = PaperDialogInputId.of("message")
        private val AMOUNT_INPUT = PaperDialogInputId.of("amount")

        private val DEFINITIONS = listOf(
            CommandDefinition("menu", HelpCenterCategory.START, "menu"),
            CommandDefinition("kit", HelpCenterCategory.START, "kit start"),
            CommandDefinition("backpack", HelpCenterCategory.START, "backpack", HelpCenterFeature.BACKPACKS),
            CommandDefinition("rules", HelpCenterCategory.START, "rules"),
            CommandDefinition("places", HelpCenterCategory.TRAVEL, "warps"),
            CommandDefinition("warps", HelpCenterCategory.TRAVEL, "pw", HelpCenterFeature.PLAYER_WARPS, "pw.warp"),
            CommandDefinition("spawn", HelpCenterCategory.TRAVEL, "spawn"),
            CommandDefinition("rtp", HelpCenterCategory.TRAVEL, "rtp"),
            CommandDefinition("back", HelpCenterCategory.TRAVEL, "back"),
            CommandDefinition("stuck", HelpCenterCategory.TRAVEL, "stuck"),
            CommandDefinition("privat", HelpCenterCategory.PROTECTION, "privat", HelpCenterFeature.LANDS),
            CommandDefinition(
                "events",
                HelpCenterCategory.ACTIVITIES,
                "arcevents",
                HelpCenterFeature.EVENTS,
                "arcevents.play",
            ),
            CommandDefinition(
                "duels",
                HelpCenterCategory.ACTIVITIES,
                "duel",
                HelpCenterFeature.DUELS,
                "arcduels.use",
            ),
            CommandDefinition("giveaways", HelpCenterCategory.ACTIVITIES, "giveaway", HelpCenterFeature.GIVEAWAYS, "arcgiveaways.use"),
            CommandDefinition(
                "dungeons",
                HelpCenterCategory.ACTIVITIES,
                "em",
                HelpCenterFeature.DUNGEONS,
            ),
            CommandDefinition(
                "farms",
                HelpCenterCategory.ACTIVITIES,
                "arcfarms",
                HelpCenterFeature.FARMS,
            ),
            CommandDefinition("civs", HelpCenterCategory.ACTIVITIES, "civs", HelpCenterFeature.CIVS, "arccivs.use"),
            CommandDefinition("vote", HelpCenterCategory.ACTIVITIES, "vote", HelpCenterFeature.VOTES, "arcvotes.use"),
            CommandDefinition("parkour", HelpCenterCategory.ACTIVITIES, "pa joinall", HelpCenterFeature.PARKOUR,
                "parkour.basic.joinall", opensInventory = true),
            CommandDefinition("teams", HelpCenterCategory.SOCIAL, "clans", HelpCenterFeature.TEAMS, "arcjustteams.use"),
            CommandDefinition("blokbank", HelpCenterCategory.TRADE, "bank", HelpCenterFeature.BLOKBANK, "arc.board"),
            CommandDefinition("board", HelpCenterCategory.TRADE, "board", HelpCenterFeature.BOARD, "arc.board"),
            CommandDefinition("board-deals", HelpCenterCategory.TRADE, "board deals", HelpCenterFeature.BOARD, "arc.board"),
            CommandDefinition("board-mine", HelpCenterCategory.TRADE, "board mine", HelpCenterFeature.BOARD, "arc.board"),
            CommandDefinition("board-new", HelpCenterCategory.TRADE, "board new", HelpCenterFeature.BOARD, "arc.board",
                anyPermissions = boardPublicationPermissions),
            CommandDefinition("contracts-inventory", HelpCenterCategory.TRADE, "arc contracts inventory", HelpCenterFeature.CONTRACTS),
            CommandDefinition("resource-contracts", HelpCenterCategory.TRADE, "arc contracts", HelpCenterFeature.CONTRACTS),
            CommandDefinition("contracts-hand", HelpCenterCategory.TRADE, "arc contracts hand", HelpCenterFeature.CONTRACTS),
            CommandDefinition("shops", HelpCenterCategory.TRADE, "shops", HelpCenterFeature.PLAYER_WARPS,
                "pw.open", anyPermissions = setOf("pw.warp")),
            CommandDefinition("auction", HelpCenterCategory.TRADE, "ah", opensInventory = true),
            CommandDefinition("loot", HelpCenterCategory.TRADE, "loot", opensInventory = true),
            CommandDefinition("rank", HelpCenterCategory.PROGRESS, "rank dialog", HelpCenterFeature.RANKS, "arcranks.use"),
            CommandDefinition("rankup", HelpCenterCategory.PROGRESS, "rankup", HelpCenterFeature.RANKS, "arcranks.rankup"),
            CommandDefinition("jobs", HelpCenterCategory.PROGRESS, "arcjobs dialog", HelpCenterFeature.JOBS, "arcecojobs.use"),
            CommandDefinition("quests", HelpCenterCategory.PROGRESS, "quests", HelpCenterFeature.RANKS, "arcranks.use"),
            CommandDefinition("skills", HelpCenterCategory.PROGRESS, "skills", HelpCenterFeature.SKILLS),
            CommandDefinition(
                "items",
                HelpCenterCategory.TECHNOLOGY,
                "ia",
                HelpCenterFeature.ITEMS,
                "ia.user.ia",
                opensInventory = true,
            ),
            CommandDefinition(
                "enchants",
                HelpCenterCategory.TECHNOLOGY,
                "arc help enchants",
                HelpCenterFeature.ENCHANTMENTS,
            ),
            CommandDefinition(
                "enchanter",
                HelpCenterCategory.TECHNOLOGY,
                "enchanter",
                HelpCenterFeature.ENCHANTMENTS,
            ),
            CommandDefinition(
                "builder", HelpCenterCategory.TECHNOLOGY, "builder", HelpCenterFeature.BUILDER,
                anyPermissions = setOf(
                    "arcbuild.use", "arcbuild.fill", "arcbuild.replace", "arcbuild.disconnect",
                    "arcbuild.copy", "arcbuild.paste", "arcbuild.deconstruct", "arcbuild.crown",
                    "arcbuild.book.create", "arcbuild.book.sell", "arcbuild.book.use",
                ),
            ),
            CommandDefinition(
                "mounts",
                HelpCenterCategory.TECHNOLOGY,
                "mount",
                HelpCenterFeature.MOUNTS,
                "arc.mounts.use",
                opensInventory = true,
            ),
            CommandDefinition("chat-global", HelpCenterCategory.SETTINGS, "g"),
            CommandDefinition("chat-local", HelpCenterCategory.SETTINGS, "l"),
            CommandDefinition("lands-borders", HelpCenterCategory.SETTINGS, "lands view here", HelpCenterFeature.LANDS),
            CommandDefinition("trails-on", HelpCenterCategory.SETTINGS, "trails on", HelpCenterFeature.TRAILS),
            CommandDefinition("trails-off", HelpCenterCategory.SETTINGS, "trails off", HelpCenterFeature.TRAILS),
            CommandDefinition("particles", HelpCenterCategory.SETTINGS, "menu wardrobe", HelpCenterFeature.WARDROBE_EFFECTS),
            CommandDefinition("tpa-ignore", HelpCenterCategory.SETTINGS, "huskhomes:tpignore", HelpCenterFeature.HUSK_HOMES),
        )

        private val INTENT_DEFINITIONS = listOf(
            IntentDefinition("highlights", HelpCenterSearchAction.OpenPage(HelpCenterPage.HIGHLIGHTS)),
            IntentDefinition("pylon", HelpCenterSearchAction.OpenPage(HelpCenterPage.PYLON)),
            IntentDefinition("goals", HelpCenterSearchAction.OpenPage(HelpCenterPage.GOALS)),
            IntentDefinition("held-item", HelpCenterSearchAction.OpenPage(HelpCenterPage.ITEM)),
            IntentDefinition("requests", HelpCenterSearchAction.OpenPage(HelpCenterPage.REQUESTS)),
            IntentDefinition("context", HelpCenterSearchAction.OpenPage(HelpCenterPage.CONTEXT)),
            IntentDefinition("my", HelpCenterSearchAction.OpenPage(HelpCenterPage.MY)),
            IntentDefinition("hotkeys", HelpCenterSearchAction.OpenPage(HelpCenterPage.HOTKEYS)),
            IntentDefinition("player-find", HelpCenterSearchAction.OpenPage(HelpCenterPage.PLAYERS)),
            IntentDefinition("recovery", HelpCenterSearchAction.OpenPage(HelpCenterPage.RECOVERY)),
            IntentDefinition("home-create", HelpCenterSearchAction.CreateHome),
            IntentDefinition("home-move", HelpCenterSearchAction.OpenPage(HelpCenterPage.HOMES)),
            IntentDefinition("home-delete", HelpCenterSearchAction.OpenPage(HelpCenterPage.HOMES)),
            IntentDefinition("land-create", HelpCenterSearchAction.OpenPage(HelpCenterPage.PRIVAT)),
            IntentDefinition("land-delete", HelpCenterSearchAction.OpenPage(HelpCenterPage.PRIVAT)),
            IntentDefinition("land-invite", HelpCenterSearchAction.OpenPage(HelpCenterPage.PRIVAT)),
            IntentDefinition("land-remove", HelpCenterSearchAction.OpenPage(HelpCenterPage.PRIVAT)),
            IntentDefinition("land-main-block", HelpCenterSearchAction.OpenPage(HelpCenterPage.PRIVAT)),
            IntentDefinition("land-claim", HelpCenterSearchAction.OpenPage(HelpCenterPage.PRIVAT)),
        )
    }
}

internal fun resolveHelpCenterWorldLabel(
    kind: HelpCenterWorldKind,
    raw: String,
    alias: (String) -> String,
): String {
    val world = raw.lowercase(java.util.Locale.ROOT)
    return when {
        world in setOf("spawn", "rc_origin_spawn") -> alias("world-alias-spawn")
        world == "lobby" -> alias("world-alias-lobby")
        world == "em_adventurers_guild" || world == "ag" -> alias("world-alias-adventure-guild")
        world == "nether" || world.endsWith("_nether") -> alias("world-alias-nether")
        world == "end" || world.endsWith("_the_end") -> alias("world-alias-end")
        world.startsWith("em_") -> alias("world-alias-dungeon")
        world.startsWith("parkour") -> alias("world-alias-parkour")
        world == "survival" -> alias("world-alias-biomes")
        else -> alias(when (kind) {
            HelpCenterWorldKind.VANILLA -> "world-alias-vanilla"
            HelpCenterWorldKind.NEW_BIOMES -> "world-alias-biomes"
            HelpCenterWorldKind.MINING -> "world-alias-mining"
            HelpCenterWorldKind.OTHER -> "world-alias-other"
        })
    }
}
