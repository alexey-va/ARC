package ru.arc.helpcenter

import com.google.gson.GsonBuilder
import com.google.gson.JsonParser
import io.kotest.assertions.withClue
import io.kotest.matchers.shouldBe
import net.kyori.adventure.text.serializer.legacy.LegacyComponentSerializer
import net.kyori.adventure.text.serializer.gson.GsonComponentSerializer
import java.nio.file.Path
import org.bukkit.plugin.Plugin
import io.mockk.every
import io.mockk.mockk
import io.mockk.mockkObject
import io.mockk.mockkStatic
import io.mockk.spyk
import io.mockk.verify
import ru.arc.cosmetics.CosmeticsCoreGateway
import ru.arc.cosmetics.ParticlePresetChange
import ru.arc.cosmetics.ParticlePresetsSnapshot
import ru.arc.cosmetics.WardrobeParticlesGateway
import io.papermc.paper.connection.PlayerGameConnection
import io.papermc.paper.dialog.DialogResponseView
import net.kyori.adventure.key.Key
import ru.arc.gui.ArcMenus
import ru.arc.ui.MenuControls
import ru.arc.gui.MenuShortcutAction
import ru.arc.gui.MenuShortcutGesture
import net.kyori.adventure.text.minimessage.MiniMessage
import io.kotest.matchers.string.shouldContain
import net.kyori.adventure.text.Component
import net.kyori.adventure.text.KeybindComponent
import net.kyori.adventure.text.TranslatableComponent
import net.kyori.adventure.text.flattener.ComponentFlattener
import net.kyori.adventure.text.format.NamedTextColor
import net.kyori.adventure.text.format.ShadowColor
import net.kyori.adventure.text.format.TextDecoration
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer
import org.bukkit.Bukkit
import org.bukkit.Material
import org.bukkit.command.PluginCommand
import org.bukkit.entity.Player
import org.bukkit.inventory.ItemStack
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.Assertions.*
import org.mockbukkit.mockbukkit.entity.PlayerMock
import ru.arc.ARC
import ru.arc.board.BoardManager
import ru.arc.board.BoardQuote
import ru.arc.board.boardPublicationPermissions
import ru.arc.commands.arc.FurnitureRoot
import ru.arc.commands.arc.ItemsRoot
import ru.arc.commands.arc.NpcRoot
import ru.arc.commands.arc.WeaponsRoot
import ru.arc.commands.arc.subcommands.BladeTestSubCommand
import ru.arc.commands.arc.subcommands.StaffTestSubCommand
import ru.arc.travelanchors.TravelAnchorSubCommand
import ru.arc.commands.arc.subcommands.BoardSubCommand
import ru.arc.config.BoardConfig
import ru.arc.adapt.AdaptDialog
import ru.arc.adapt.AdaptSkillView
import ru.arc.adapt.AdaptView
import ru.arc.config.ConfigManager
import ru.arc.backpacks.BackpackCharm
import ru.arc.backpacks.BackpackDesign
import ru.arc.backpacks.BackpackDisplays
import ru.arc.backpacks.BackpackItems
import ru.arc.backpacks.BackpackKind
import ru.arc.backpacks.BackpackModuleType
import ru.arc.backpacks.BackpackPlacement
import ru.arc.backpacks.BackpackScreens
import ru.arc.backpacks.BackpackSlots
import ru.arc.backpacks.BackpackTier
import ru.arc.backpacks.BackpacksModule
import ru.arc.backpacks.BackpacksRuntime
import ru.arc.graves.GRAVES_ADMIN_PERMISSION
import ru.arc.graves.GravesModule
import ru.arc.hooks.luckperms.LuckPermsHook
import ru.arc.hooks.cmi.IGNORE_ALL
import ru.arc.hooks.cmi.IgnoreOptions
import ru.arc.hooks.cmi.IgnoreSettings
import ru.arc.meteor.MeteorModule
import ru.arc.pillory.PilloryCommand
import ru.arc.itemcatalog.ItemsCatalogModule
import ru.arc.sidebar.SidebarSection
import ru.arc.tablist.TablistCapacity
import ru.arc.tablist.TablistSection
import ru.arc.core.BukkitTaskScheduler
import ru.arc.core.Tasks
import ru.arc.paper.menu.DialogTextLayout
import ru.arc.paper.menu.PaperDialogActionId
import ru.arc.paper.menu.PaperDialogButton
import ru.arc.paper.menu.PaperDialogClickContext
import ru.arc.paper.menu.PaperDialogRuntime
import ru.arc.paper.menu.PaperDialogScreen
import ru.arc.rtp.RtpWorldBinding
import ru.arc.paper.testing.MockBukkitTestRuntime
import ru.arc.staffspells.api.StaffHudMode
import ru.arc.staffspells.api.StaffHudPlacement
import ru.arc.travelanchors.TravelAnchorsModule
import java.nio.file.Files
import java.util.UUID
import java.util.concurrent.CompletableFuture

class HelpCenterScreensTest {
    private lateinit var paper: MockBukkitTestRuntime
    private lateinit var player: Player
    private lateinit var controller: HelpCenterController
    private lateinit var gateway: HelpCenterGateway
    private lateinit var screen: PaperDialogScreen
    private var screenCount = 0
    private var rtpWorlds = RtpWorldBinding()
    private var dialogCloses = 0
    private lateinit var legacy: HelpCenterLegacySettings
    private val directory = Files.createTempDirectory("help-screens")
    private var chatMode = HelpCenterChatMode.LOCAL
    private var particleView = true
    private val particleGateway = mockk<WardrobeParticlesGateway>()
    private var permissions: LuckPermsHook? = null
    private var ignores: TestIgnores? = null

    private class TestIgnores(private val owner: Player) : IgnoreSettings {
        val offline = UUID(1, 42)
        val rules = linkedMapOf(offline to IgnoreOptions(chat = true, world = true))
        var allowed = true
        var reject = false
        override fun available(viewer: Player) = allowed && owner === viewer
        override fun configured(viewer: Player) = rules.mapValues { (id, _) -> if (id == offline) "QuietFox" else "Saved" }
        override fun options(viewer: Player, target: UUID) = rules[target] ?: IgnoreOptions.NONE
        override fun update(viewer: Player, target: UUID, options: IgnoreOptions): Boolean {
            check(available(viewer) && target != owner.uniqueId)
            if (reject) return false
            if (options == IgnoreOptions.NONE) rules.remove(target) else rules[target] = options
            return true
        }
    }
    private var gravesCount = 0
    private var groundPlacement: BackpackPlacement? = null
    private var gravesUnavailable = false
    private var gravesOpenCalls = 0
    private var landsOpenCalls = 0
    private var dungeonOpenCalls = 0
    private var publication = BoardQuote(500_000L, 259_200, false, "Барон")
    private var gravesOpenResult = true
    private var shopReturn: (() -> Unit)? = null
    private var shopAvailable = true
    private val executed = mutableListOf<String>()
    private var searchCompletion: (String, Int, String, String) -> CompletableFuture<String?> = { _, _, _, _ -> CompletableFuture.completedFuture(null) }

    private fun ownHome(name: String = "База", public: Boolean = false) = HelpCenterHome(
        UUID.randomUUID(), player.uniqueId, player.name, name, "survival", "vanilla", 32.0, 64.0, 48.0, public,
    ).also { every { gateway.loadHome(it.id, any()) } returns CompletableFuture.completedFuture(it) }

    @BeforeEach
    fun setup() {
        paper = MockBukkitTestRuntime.open()
        val plugin = paper.createSimplePlugin("HelpScreens")
        Tasks.install(BukkitTaskScheduler(plugin))
        player = paper.addPlayer("Viewer")
        player.addAttachment(plugin).also {
            it.setPermission("arcranks.use", true)
            it.setPermission("arcranks.rankup", true)
            it.setPermission("arcecojobs.use", true)
            it.setPermission("arcevents.play", true)
            it.setPermission("arcduels.use", true)
            it.setPermission("arcgiveaways.use", true)
            it.setPermission("arcvotes.use", true)
            it.setPermission("pw.warp", true)
            it.setPermission("pw.open", true)
            listOf("home", "homelist", "phome", "phomelist", "delhome", "edithome.rename", "edithome.description",
                "edithome.relocate").forEach { command -> it.setPermission("huskhomes.command.$command", true) }
            it.setPermission("huskhomes.command.sethome", true)
            it.setPermission("huskhomes.command.edithome", true)
            it.setPermission("huskhomes.command.edithome.privacy", true)
        }
        gateway = mockk()
        every { gateway.hasSetHomeCommand() } returns true
        every { gateway.acceptsHomeName(any()) } returns true
        every { gateway.serverName } returns "survival"
        every { gateway.canOpenGardenBook(player) } returns false
        every { gateway.canOpenFishingAtlas(player) } returns false
        every { gateway.canOpenFarmingShop(player) } returns true
        every { gateway.canOpenFurnitureRecipes() } returns true
        every { gateway.openDungeons(player) } answers { dungeonOpenCalls++; true }
        every { gateway.features() } returns HelpCenterFeature.entries.toSet()
        every { gateway.pendingRequests(player) } returns HelpCenterPendingRequests()
        every { gateway.onlinePlayers() } returns (1..27).map {
            HelpCenterPlayer(UUID(0, it.toLong()), "Player%02d".format(it), if (it % 2 == 0) "spawn" else "survival")
        }
        every { gateway.context(player) } returns HelpCenterContext(
            "survival", "vanilla", HelpCenterWorldKind.VANILLA, 1, 65, 2, null, null, false,
            HelpCenterFeature.entries.toSet(),
        )
        every { gateway.selectChatMode(player, any()) } answers {
            chatMode = secondArg()
            CompletableFuture.completedFuture(Unit)
        }
        every { gateway.settings(player) } answers { HelpCenterSettingSnapshot(chatMode, false, particleView) }
        every { particleGateway.snapshot(player) } answers { ParticlePresetsSnapshot(true, visible = particleView) }
        every { particleGateway.setVisible(player, any(), any()) } answers {
            val captured = thirdArg<ParticlePresetsSnapshot>()
            val accepted = captured.visible == particleView && secondArg<Boolean>() != particleView
            if (accepted) particleView = secondArg()
            CompletableFuture.completedFuture(ParticlePresetChange(accepted, captured.copy(visible = particleView)))
        }
        every { gateway.loadHomes(player, any()) } returns CompletableFuture.completedFuture(HelpCenterHomes(emptyList(), 0, 3))
        every { gateway.loadPublicHomes(player, any()) } returns CompletableFuture.completedFuture(emptyList())
        every { gateway.canReturnToRtp(player, any(), any()) } returns CompletableFuture.completedFuture(true)
        every { gateway.loadWarps(player) } returns emptyList()
        every { gateway.loadShopWarps(player) } returns emptyList()
        every { gateway.serverWarps(player) } returns ServerWarp.entries
        every { gateway.travelTo(player, any()) } returns true
        every { gateway.teleportWarp(player, any()) } returns true
        every { gateway.loadProfile(player, any()) } returns CompletableFuture.completedFuture(
            HelpCenterProfile("Viewer", "survival", "vanilla", 1, 65, 2, "100", "Игрок", HelpCenterHomes(emptyList(), 0, 3), 0),
        )
        every { gateway.execute(player, any()) } answers {
            val command = secondArg<String>()
            executed += command
            if (command == "g") chatMode = HelpCenterChatMode.GLOBAL
            if (command == "l") chatMode = HelpCenterChatMode.LOCAL
            if (command in setOf("cmi flightcharge recharge", "elitemobs:em", "skills", "mount", "shop Farming")) player.openInventory(Bukkit.createInventory(null, 9))
            true
        }
        ConfigManager.clear()
        Files.createDirectories(directory)
        Files.writeString(
            directory.resolve("help-center.yml"),
            """
            actions:
              rtp-vanilla: 'arc rtp vanilla'
              rtp-mining: 'arc rtp mining'
              rtp-biomes: 'arc rtp survival'
            """.trimIndent(),
        )
        legacy = spyk(HelpCenterLegacySettings())
        every { legacy.flightSnapshot(any()) } returns HelpCenterFlightSnapshot(50_000.0, 100_000, false)
        controller = newController(plugin)
    }

    private fun newController(plugin: Plugin, font: String = "", closeEscape: Boolean = false, ai: Boolean = true,
        runtime: PaperDialogRuntime? = null, cosmetics: CosmeticsCoreGateway? = null): HelpCenterController {
        val inventoryReturn = HelpCenterInventoryReturnRuntime(plugin, returnOnClose = { true })
        val navigation = HelpCenterNavigation(plugin, inventoryReturn::cancel)
        val settings = HelpCenterConfig.load(directory).snapshot().copy(decorationFont = font)
        ArcMenus.configureDialogDecoration(settings.decorationFont)
        return HelpCenterController(
            settings, gateway, { landsOpenCalls++ }, inventoryReturn,
            { _, _ -> }, navigation, { viewer, value ->
                presentDialog(value, closeEscape, MiniMessage.miniMessage().deserialize(settings.text("menu-close-label")),
                    preferBackFooter = value.id == "help.now" || value.id == "help.now.failure",
                )
                runtime?.openInFlow(viewer, screen, navigation.returnTarget(viewer), { navigation.visit(viewer) })
            }, legacy,
            closeDialog = { dialogCloses++ },
            cosmeticsGateway = cosmetics,
            particlesGateway = particleGateway,
            enchantmentsGuide = HelpCenterEnchantmentsGuideConfig.load(directory).snapshot(),
            enchantmentsCatalog = { HelpCenterEnchantmentsCatalog.unavailable() },
            openRandomShop = { _, back -> shopReturn = back; shopAvailable },
            permissions = { permissions },
            rtpWorlds = { rtpWorlds },
            boardQuote = { publication.copy(allowed = boardPublicationPermissions.any(it::hasPermission)) },
            ignoreSettings = { ignores },
            worldNames = mapOf("vanilla" to "&7Ванильный мир", "world" to "&7Обычный мир", "custom_*" to "&eЦветущий лес"),
            activeGraveCount = { if (gravesUnavailable) error("Graves unavailable") else gravesCount },
            openGraves = { gravesOpenCalls++; gravesOpenResult },
            placedBackpack = { groundPlacement },
            searchService = HelpCenterSearchService(options = HelpCenterSearchOptions(enabled = ai),
                complete = { model, tokens, system, request -> searchCompletion(model, tokens, system, request) }),
        )
    }

    private fun presentDialog(value: PaperDialogScreen, closeEscape: Boolean, closeLabel: Component, preferBackFooter: Boolean = false) {
        val close = PaperDialogButton(PaperDialogActionId.of("close_menu"), closeLabel,
            tooltip = closeLabel, width = 200, closeDialogBeforeAction = true, onClick = { })
        screen = ArcMenus.prepareDialog(value, !closeEscape, close, preferBackFooter)
        screenCount++
    }

    @AfterEach
    fun cleanup() {
        controller.close()
        ArcMenus.configureDialogDecoration("")
        Tasks.reset()
        ConfigManager.clear()
        paper.close()
        directory.toFile().deleteRecursively()
    }

    private fun open(page: HelpCenterPage) { controller.open(player, page); paper.performTicks(2) }
    private fun click(id: String, input: String = "", rating: Float? = null): PaperDialogClickContext {
        val context = mockk<PaperDialogClickContext>(relaxUnitFun = true)
        every { context.text(any()) } returns input
        if (id == "submit_review") every { context.number(any()) } returns rating
        (screen.buttons + listOfNotNull(screen.exitButton)).single { it.id.value == id }.onClick.handle(context)
        paper.performTicks(2)
        return context
    }
    private fun plain(component: Component) = PlainTextComponentSerializer.plainText().serialize(component)
    private fun body() = screen.body.joinToString("\n") { plain(it.text) }
    private fun PaperDialogScreen.actionButtons() = buttons.filterNot { it.id.value == "fill_end" }

    private fun checkCompactGrid(view: PaperDialogScreen, art: Boolean) {
        withClue(view.id) {
            view.columns shouldBe 2
            view.buttons.map { it.width }.distinct() shouldBe listOf(143)
            val actions = view.actionButtons()
            val needsFiller = actions.size % 2 == 1
            view.buttons.drop(actions.size).map { it.id.value } shouldBe if (needsFiller) listOf("fill_end") else emptyList()
            if (needsFiller) {
                val landscape = plain(view.buttons.last().label)
                if (art) landscape.codePoints().anyMatch { it == 0xF9091 } shouldBe true else landscape shouldBe ""
            }
            actions.forEach { button ->
                withClue(button.id.value) {
                    button.label.iterable(net.kyori.adventure.text.ComponentIteratorType.DEPTH_FIRST)
                        .count { it.font() == Key.key("arc:dialog_button_icons") } shouldBe (if (art) 1 else 0)
                }
            }
        }
    }

    private fun withPilloryCommand(block: (PluginCommand) -> Unit) {
        val arc = paper.createSimplePlugin("ARC")
        val command = PluginCommand::class.java.getDeclaredConstructor(String::class.java, Plugin::class.java)
            .apply { isAccessible = true }.newInstance("pillory", arc)
        command.permission = PilloryCommand.PERMISSION
        command.setExecutor(PilloryCommand)
        paper.server.commandMap.register("arc", command)
        val previous = ARC.serverName
        try {
            ARC.serverName = "spawn"
            block(command)
        } finally {
            ARC.serverName = previous
        }
    }

    @Test
    fun `every guide opens at minimum GUI width and returns to the same catalog page`() {
        player.addAttachment(paper.createSimplePlugin("BoardArticles"), "arc.board", true)
        every { gateway.canOpenFishingAtlas(player) } returns false
        every { gateway.canOpenGardenBook(player) } returns true
        val gson = GsonComponentSerializer.gson()
        fun component(value: Component) = JsonParser.parseString(gson.serialize(value))
        fun hasHeading(value: Component) =
            value.iterable(net.kyori.adventure.text.ComponentIteratorType.DEPTH_FIRST).any { it.font()?.asString() in setOf("arc:h2", "arc:h3") }
        val models = linkedMapOf<String, Any>()
        val routes = linkedMapOf<String, List<String>>()
        val lists = linkedMapOf<String, Any>()
        fun capture(key: String, art: Boolean, into: MutableMap<String, Any> = models) {
            hasHeading(screen.externalTitle) shouldBe false
            hasHeading(screen.title) shouldBe art
            if (key == "catalog" || key.startsWith("dungeon-")) checkCompactGrid(screen, art)
            screen.body.forEach { block ->
                if (!art) hasHeading(block.text) shouldBe false
                block.width shouldBe 300
            }
            screen.buttons.chunked(screen.columns).forEach { row ->
                (row.sumOf { it.width } + 2 * (row.size - 1) <= 300) shouldBe true
            }
            if (art && (key in HelpCenterGuideCatalog.byId || key.removePrefix("dungeon-") in HelpCenterDungeonsController.TOPICS)) {
                // At 640 × 360 the native header and footer reserve 33 px each. The panel
                // has two inset lines, then a 10 px gap and 20 px buttons with a 2 px gutter.
                val panelHeight = (plain(screen.body.single().text).lines().size + 2) * 9 - 1
                val rows = screen.buttons.chunked(screen.columns).size
                val actionsHeight = if (rows == 0) 0 else 8 + rows * 22
                assertTrue(panelHeight + actionsHeight <= 294,
                    "$key exceeds the guide viewport ($panelHeight + $actionsHeight)")
            }
            val actionIds = screen.buttons.map { it.id.value }
            if (art) routes[key] = actionIds else actionIds shouldBe routes[key]
            val view = if (art) MenuControls.decorate(screen) else screen
            if (art) {
                // Rendered controls keep a readable fallback in the translation. A literal
                // key name here means that a line was too full for its button glyph.
                val literalText = view.body.flatMap { block ->
                    block.text.iterable(net.kyori.adventure.text.ComponentIteratorType.DEPTH_FIRST)
                        .filterIsInstance<net.kyori.adventure.text.TextComponent>()
                }.joinToString("") { it.content() }
                assertTrue(!Regex("""(?iu)(?<!\p{L})(?:Shift|ЛКМ|ПКМ)(?!\p{L})""").containsMatchIn(literalText),
                    "$key contains a key name without a button glyph")
            }
            into[if (art) key else "$key-plain"] = mapOf(
                "title" to component(view.title), "columns" to view.columns,
                "body" to view.body.map { mapOf("text" to component(it.text), "width" to it.width) },
                "buttons" to view.buttons.map { mapOf("id" to it.id.value, "text" to component(it.label), "width" to it.width) },
                "exit" to view.exitButton?.let { mapOf("text" to component(it.label), "width" to it.width) },
            )
        }
        for (art in listOf(true, false)) {
            controller.close()
            controller = newController(paper.createSimplePlugin("Articles$art"), if (art) "arc:dialog_ui" else "", ai = false)
            val visited = mutableSetOf<String>()
            for (category in HelpCenterCategory.entries) {
                open(HelpCenterPage.FEATURES)
                capture("catalog", art, lists)
                click("category_${category.configId}")
                var page = 0
                do {
                    capture("index-${category.configId}-${++page}", art, lists)
                    val buttons = screen.buttons.map { it.id.value }
                    for (id in buttons.filter { it.startsWith("guide_") && it !in setOf("guide_previous", "guide_next") }) {
                        click(id)
                        val key = screen.id.removePrefix("help.guide.")
                        withClue("$key / $id / art=$art") {
                            screen.id shouldBe "help.guide.$key"
                            visited.add(key) shouldBe true
                            capture(key, art)
                            click("back")
                            screen.id shouldBe "help.guides.${category.configId}"
                            screen.buttons.map { it.id.value } shouldBe buttons
                        }
                    }
                    val more = "guide_next" in buttons
                    if (more) click("guide_next")
                } while (more)
            }
            visited shouldBe HelpCenterGuideCatalog.byId.keys

            open(HelpCenterPage.GUIDE)
            capture("getting-started", art)
            open(HelpCenterPage.RULES)
            capture("server-rules", art)
            open(HelpCenterPage.DUNGEONS_GUIDE)
            capture("dungeon-index", art, lists)
            for (topic in HelpCenterDungeonsController.TOPICS) {
                click("dungeons_guide_$topic")
                screen.body.size shouldBe 1
                hasHeading(screen.body.single().text) shouldBe art
                capture("dungeon-$topic", art)
                click("back")
                screen.id shouldBe "help.dungeons.guide"
            }
            open(HelpCenterPage.ENCHANTMENTS)
            capture("enchantments-unavailable", art, lists)
            click("special")
            capture("special-items-1", art, lists)
            click("next")
            capture("special-items-2", art, lists)
            click("back")
            screen.id shouldBe "help.enchantments"
            click("acquisition")
            capture("acquisition", art, lists)
            click("boxes")
            capture("boxes", art, lists)
            click("back")
            screen.id shouldBe "help.enchantments.acquisition"
            val handbook = HelpCenterEnchantmentsGuideConfig.load(directory).snapshot()
            for (topic in HelpCenterEnchantmentGuideTopic.entries) {
                val label = MiniMessage.miniMessage().deserialize(handbook.text(topic.labelKey))
                controller.search(player, plain(label))
                paper.performTicks(2)
                click("result_ae_${topic.id}")
                screen.id shouldBe "help.enchantments.topic.${topic.id}"
                hasHeading(screen.body.single().text) shouldBe art
                capture("ae-${topic.id.replace('_', '-')}", art)
                click("back")
                screen.id shouldBe "help.search"
            }
        }
        val output = Path.of("build/reports/help-center-decoration/articles.json")
        Files.createDirectories(output.parent)
        val json = GsonBuilder().disableHtmlEscaping().create()
        Files.writeString(output, json.toJson(models))
        Files.writeString(output.resolveSibling("guide-lists.json"), json.toJson(lists))
    }

    private fun captureShopScreens(screens: MutableMap<String, PaperDialogScreen>) {
        val shops = listOf("Цветочная лавка", "Кузница", "Всё для стройки", "Маяк",
            "Книжная лавка", "Дары моря", "Склад красного камня").mapIndexed { index, name ->
            HelpCenterWarp(index + 1L, name, "Trader${index + 1}", "spawn", "world", 1.0, 2.0, 3.0,
                null, fromShops = true, ownerId = UUID(0L, index + 1L))
        }
        every { gateway.loadShopWarps(player) } returns shops
        click("command_shops")
        screen.id shouldBe "help.trade.shops"
        screen.buttons.count { it.id.value.startsWith("shop_") } shouldBe 4
        screens["shops"] = screen
        click("shops_next")
        screen.buttons.count { it.id.value.startsWith("shop_") } shouldBe 3
        screens["shops-next"] = screen
        click("search_submit", "лавка")
        screen.inputs.single().initial shouldBe "лавка"
        screen.buttons.count { it.id.value.startsWith("shop_") } shouldBe 2
        screens["shops-search"] = screen
        click("search_submit", "Янтарь")
        screen.buttons.none { it.id.value.startsWith("shop_") } shouldBe true
        screens["shops-no-results"] = screen
        every { gateway.loadShopWarps(player) } returns emptyList()
        click("clear")
        screen.inputs shouldBe emptyList()
        screen.buttons.single().id.value shouldBe "retry"
        screens["shops-empty"] = screen
        click("back")
        screen.id shouldBe "help.category.trade"
    }

    private fun captureWarpScreens(screens: MutableMap<String, PaperDialogScreen>) {
        fun capture(key: String) {
            screen.id shouldBe "help.travel.warps"
            screen.columns shouldBe 3
            screen.buttons.chunked(3).forEach { row ->
                (20 + row.sumOf { it.width } + 2 * (row.size - 1) <= 320) shouldBe true
            }
            screen.buttons.forEach { button ->
                val id = button.id.value
                withClue("$key/$id") {
                    button.width shouldBe 98
                    when {
                        id.startsWith("place_") -> button.label.iterable(net.kyori.adventure.text.ComponentIteratorType.DEPTH_FIRST)
                            .count { it.font() == Key.key("arc:dialog_button_icons") } shouldBe 1
                        id.startsWith("fill_") -> plain(button.label).codePoints().anyMatch { it == 0xF9092 } shouldBe true
                        id.startsWith("warp_") || id in setOf("warps_previous", "warps_next", "warps_page", "warps_status", "retry") ->
                            (requireNotNull(DialogTextLayout.naturalWidth(button.label)) <= button.width - 8) shouldBe true
                        else -> Unit
                    }
                }
            }
            screens[key] = screen
        }

        open(HelpCenterPage.WARPS)
        capture("warps")
        click("server_warps_right")
        capture("warps-folded")
        click("player_warps")
        capture("warps-players")
        every { gateway.loadWarps(player) } throws IllegalStateException("test provider offline")
        click("retry")
        capture("warps-failure")
        val names = listOf(
            "Сосновый бор", "Каменоломня", "Книжная лавка", "У причала", "Ледник", "Пасека",
            "Оазис", "Вишнёвый сад", "Базар", "Арена", "Ярмарка", "Трактир", "Северный маяк",
            "Рыбацкая бухта", "Цветочный луг", "Дальняя станция горной железной дороги",
        )
        every { gateway.loadWarps(player) } returns names.mapIndexed { index, name ->
            HelpCenterWarp(index + 1L, name, "Foll", "survival", "vanilla", 1.0, 70.0, 3.0, null)
        }
        click("retry")
        capture("warps-players-first")
        screen.buttons.count { it.id.value.startsWith("warp_") } shouldBe 15
        screen.body.isEmpty() shouldBe true
        screen.buttons.size shouldBe 24
        screen.buttons.takeLast(3).map { it.id.value } shouldBe listOf("fill_warps_previous", "warps_page", "warps_next")
        click("server_warps_center")
        capture("warps-both")
        click("server_warps")
        click("warps_next")
        capture("warps-players-last")
        screen.buttons.takeLast(3).map { it.id.value } shouldBe listOf("warps_previous", "warps_page", "fill_warps_next")
        val last = screen.buttons.single { it.id.value == "warp_0" }
        plain(last.label) shouldContain "…"
        plain(last.tooltip) shouldContain names.last()
        click("warp_0")
        plain(screen.title) shouldBe names.last()
        screens["warp-card"] = screen
        every { gateway.loadWarpReviews(player, any()) } returns HelpCenterWarpReviews(listOf(
            HelpCenterWarpReview("Viewer", 4, "Удобная пересадка на ветку к маяку.", mine = true),
            HelpCenterWarpReview("StarTraveller_42", 5, "Рядом есть склад и указатели к главной площади.", mine = false),
            HelpCenterWarpReview("Foll", 3, null, mine = false),
        ), canReview = true)
        click("reviews")
        screens["warp-reviews"] = screen
        click("reviews_next")
        screens["warp-reviews-last"] = screen
        click("write_review")
        screens["warp-review-edit"] = screen
        click("back")
        click("back")
        every { gateway.loadWarpReviews(player, any()) } returns HelpCenterWarpReviews(emptyList(), canReview = true)
        click("reviews")
        screens["warp-reviews-empty"] = screen
        for ((key, view) in screens.filterKeys { it.startsWith("warp-") }) {
            for (button in view.buttons) withClue("$key/${button.id.value}") {
                button.label.iterable(net.kyori.adventure.text.ComponentIteratorType.DEPTH_FIRST)
                    .count { it.font() == Key.key("arc:dialog_button_icons") } shouldBe 1
            }
        }
        every { gateway.loadWarps(player) } returns emptyList()
        every { gateway.serverWarps(player) } returns emptyList()
        open(HelpCenterPage.WARPS)
        capture("warps-unavailable")
        every { gateway.serverWarps(player) } returns ServerWarp.entries
    }

    @Test
    fun `decorated actual screens retain actions and export native preview content`() {
        controller.close()
        val plugin = paper.createSimplePlugin("DecoratedHelpScreens")
        controller = newController(plugin, "arc:dialog_ui", closeEscape = true)
        val closeSettings = legacy.entries(player).map { if (it.id == "escape") it.copy(state = "close") else it }
        every { legacy.entries(player) } returns closeSettings
        player.addAttachment(plugin, "arcjustteams.use", true)
        player.addAttachment(plugin, "arc.mounts.use", true)
        val board = player.addAttachment(plugin, "arc.board", true)
        gravesCount = 2
        val ordinaryProfile = gateway.loadProfile(player, 12).join().copy(
            balance = "67.7M", tokens = "3", homes = HelpCenterHomes(emptyList(), 1, 3), lands = 4, claimedChunks = 124,
        )
        every { gateway.loadProfile(player, any()) } returns CompletableFuture.completedFuture(ordinaryProfile)
        val screens = linkedMapOf<String, PaperDialogScreen>()
        open(HelpCenterPage.ROOT)
        screens["root"] = screen
        body().codePoints().anyMatch { it == 0x10A020 } shouldBe false
        screen.buttons.size shouldBe 18
        screen.buttons.last().let { filler ->
            filler.id.value shouldBe "fill_end_0"
            filler.tooltip shouldBe Component.empty()
            plain(filler.label).codePoints().anyMatch { it == 0xF9091 } shouldBe true
        }
        body().contains("Ниже — ваша короткая сводка") shouldBe false
        body().contains("Сейчас") shouldBe false
        body().contains("survival") shouldBe false
        body().contains("Жетоны") shouldBe true
        body().contains("RusCrafting") shouldBe false
        (screen.body.first().width in 1..508) shouldBe true
        body().contains("Персонаж") shouldBe true
        body().contains("Мир и владения") shouldBe true
        plain(screen.body.first().text).codePoints().anyMatch { it in 0x108000..0x109834 } shouldBe true
        val rootPoints = plain(screen.body.first().text).codePoints().toArray().toSet()
        for (icon in listOf(0x10A000, 0x10A001, 0x10A002, 0x10A003, 0x10A004, 0x10A007, 0x10A008, 0x10A009)) {
            withClue("Main summary field icon U+${icon.toString(16)}") { (icon in rootPoints) shouldBe true }
        }
        rootPoints.intersect(setOf(0x1F4B0, 0xE516)) shouldBe emptySet()
        click("highlights")
        screens["highlights"] = screen
        screen.id shouldBe "help.highlights"
        fun checkFeatureGrid(view: PaperDialogScreen) {
            view.columns shouldBe 2
            view.buttons.map { it.width } shouldBe List(10) { 149 }
            view.buttons.chunked(2).forEach { row ->
                (20 + row.sumOf { it.width } + 2 <= 320) shouldBe true
            }
        }
        checkFeatureGrid(screen)
        screen.buttons.map { it.id.value }.chunked(2) shouldBe listOf(
            listOf("guide_anchors", "guide_backpack"),
            listOf("guide_drawers", "command_enchants"),
            listOf("command_mounts", "command_farms"),
            listOf("guide_furniture", "guide_crops"),
            listOf("guide_fishing", "guide_pylon"),
        )
        screen.buttons.filter { it.id.value.startsWith("guide_") }.map { plain(it.tooltip) } shouldBe
            listOf("/якоря", "/рюкзаки", "/шкафы", "/мебель",
                "/огород", "/рыбалка", "Как собрать лупу, получить очки и найти рецепт.\n/завод")
        val art = screen.body.single()
        (art.width - 8 >= 129) shouldBe true
        plain(art.text) shouldBe "\n\n" + String(Character.toChars(0x10A020))
        art.text.font()?.asString() shouldBe "arc:dialog_field_icons"
        art.text.color() shouldBe NamedTextColor.WHITE
        art.text.shadowColor() shouldBe ShadowColor.none()
        TextDecoration.values().forEach { art.text.decoration(it) shouldBe TextDecoration.State.FALSE }
        val home = gateway.context(player)
        every { gateway.context(player) } returns home.copy(server = "spawn", world = "rc_origin_spawn")
        for (topic in listOf("anchors", "backpack", "drawers", "furniture", "crops", "fishing")) {
            click("guide_$topic")
            screens["highlights-$topic"] = screen
            screen.id shouldBe "help.guide.$topic"
            if (topic == "drawers") {
                click("guide_drawer_controller")
                screens["drawer-controller"] = screen
                screen.id shouldBe "help.guide.drawer-controller"
                click("guide_drawer_disks")
                screens["drawer-disks"] = screen
                screen.id shouldBe "help.guide.drawer-disks"
                click("back")
                screen.id shouldBe "help.guide.drawer-controller"
                click("back")
                screen.id shouldBe "help.guide.drawers"
                click("guide_drawer_disks")
                screen.id shouldBe "help.guide.drawer-disks"
                click("back")
            }
            if (topic in setOf("anchors", "backpack", "drawers", "furniture", "crops")) {
                val article = body()
                article.codePoints().anyMatch { it in 0x100000..0x101fff } shouldBe true
                val rows = screen.buttons.chunked(screen.columns).size
                assertTrue(9 * article.lines().size + 17 + 8 + rows * 22 <= 294,
                    "$topic requires scrolling at 640×360")
            }
            click("back")
            screen.id shouldBe "help.highlights"
        }
        click("back")
        screen.id shouldBe "help.root"
        every { gateway.features() } returns HelpCenterFeature.entries.toSet() - HelpCenterFeature.FARMS
        click("highlights")
        screens["highlights-survival"] = screen
        checkFeatureGrid(screen)
        screen.buttons[5].id.value shouldBe "guide_farms"
        screen.body shouldBe listOf(art)
        every { gateway.context(player) } returns home
        every { gateway.canOpenGardenBook(player) } returns true
        for (topic in listOf("crops", "fishing")) {
            click("guide_$topic")
            screens["highlights-$topic-survival"] = screen
            click("back")
        }
        every { gateway.features() } returns HelpCenterFeature.entries.toSet()
        gravesCount = 0
        open(HelpCenterPage.ROOT)
        screens["root-empty"] = screen
        screen.buttons.any { it.id.value == "graves" } shouldBe false
        screen.buttons.dropLast(2).map { it.id } shouldBe screens.getValue("root").buttons.drop(1).dropLast(1).map { it.id }
        screen.buttons.takeLast(2).map { it.id.value } shouldBe listOf("fill_end_0", "fill_end_1")
        gravesCount = 2
        groundPlacement = BackpackPlacement("survival", UUID(0, 3), "vanilla", -274, 68, 634, 69, -90f)
        open(HelpCenterPage.ROOT)
        screens["root-placed-backpack"] = screen
        screen.buttons.take(2).map { it.id.value } shouldBe listOf("graves", "placed_backpack")
        groundPlacement = null
        val staff = mockk<LuckPermsHook>()
        permissions = staff
        every { staff.hasPermissionAt(player, any(), any(), any()) } returns true
        val grants = player.addAttachment(plugin)
        grants.setPermission("arcgiveaways.use", true)
        mockkStatic(BoardManager::class) {
            every { BoardManager.isAvailable() } returns true
            withPilloryCommand {
                for (role in HelpCenterStaffGuide.all) {
                    every { staff.activeGroups(player) } returns setOf(role.group)
                    role.sections.flatMap { it.lines }.forEach { grants.setPermission(it.permission, true) }
                    open(HelpCenterPage.ROOT)
                    if (role.group == "builder") screens["root-staff"] = screen
                    click(role.id)
                    screens[role.id] = screen
                    screen.id shouldBe "help.role.${role.group}"
                    screen.title.iterable(net.kyori.adventure.text.ComponentIteratorType.DEPTH_FIRST)
                        .any { it.font()?.asString() == "arc:h2" } shouldBe true
                    screen.externalTitle.font() shouldBe null
                    screen.body.all { it.width == 300 } shouldBe true
                    screen.body.drop(1).forEach { section ->
                        section.text.iterable(net.kyori.adventure.text.ComponentIteratorType.DEPTH_FIRST)
                            .any { it.font()?.asString() == "arc:h3" } shouldBe true
                    }
                }
            }
        }
        player.removeAttachment(grants)
        permissions = null
        every { gateway.loadProfile(player, any()) } returns CompletableFuture.completedFuture(ordinaryProfile.copy(
            playerName = "Long_Player_1234", balance = "123 456 789.99", rank = "Исследователь",
        ))
        open(HelpCenterPage.ROOT)
        screens["root-long"] = screen
        body().contains("Long_Player_1234") shouldBe true
        body().contains("123 456 789.99") shouldBe true
        every { gateway.loadProfile(player, any()) } returns CompletableFuture.completedFuture(ordinaryProfile)
        open(HelpCenterPage.NOW)
        screens["profile"] = screen
        checkCompactGrid(screen, art = true)
        (screen.body.single().width <= 298) shouldBe true
        for (value in listOf("Viewer", "Игрок", "67.7M", "3", "1 / 3", "124", "Другой мир", "1, 65, 2", "локальный")) {
            withClue("All nine profile fields remain visible: $value") { body().contains(value) shouldBe true }
        }
        screen.buttons.map { it.id.value } shouldBe listOf("now_homes", "now_lands", "now_backpack", "fill_end")
        val profileFooter = requireNotNull(screen.exitButton)
        profileFooter.id.value shouldBe "root"
        profileFooter.width shouldBe 200
        profileFooter.closeDialogBeforeAction shouldBe false
        plain(profileFooter.label).contains("Назад") shouldBe true
        val profilePoints = body().codePoints().toArray().toSet()
        profilePoints.intersect(setOf(0x1F4B0, 0xE516)) shouldBe emptySet()
        profilePoints.containsAll(setOf(0x10A008, 0x10A009)) shouldBe true
        val profileActions = screen.buttons.map { it.id to it.width }
        click("now_homes")
        screen.id shouldBe "help.homes"
        open(HelpCenterPage.NOW)
        click("now_lands")
        landsOpenCalls shouldBe 1
        open(HelpCenterPage.NOW)
        click("root")
        screen.id shouldBe "help.root"
        every { gateway.loadProfile(player, any()) } returns CompletableFuture.completedFuture(ordinaryProfile.copy(
            playerName = "Long_Player_1234", balance = "123 456 789.99", rank = "Исследователь дальних земель",
            x = -1234567, y = 255, z = 1234567,
        ))
        open(HelpCenterPage.NOW)
        screens["profile-long"] = screen
        screen.buttons.map { it.id to it.width } shouldBe profileActions
        body().contains("Long_Player_1234") shouldBe true
        body().contains("123 456 789.99") shouldBe true
        val pendingProfile = CompletableFuture<HelpCenterProfile>()
        every { gateway.loadProfile(player, any()) } returns pendingProfile
        open(HelpCenterPage.NOW)
        screens["profile-loading"] = screen
        pendingProfile.completeExceptionally(IllegalStateException("profile unavailable"))
        paper.performTicks(2)
        screens["profile-failure"] = screen
        screen.id shouldBe "help.now.failure"
        body().contains("Часть профиля сейчас недоступна") shouldBe true
        for (name in listOf("profile-loading", "profile-failure")) {
            val view = screens.getValue(name)
            view.buttons.map { it.id to it.width } shouldBe profileActions
            view.exitButton!!.id.value shouldBe "root"
            view.exitButton!!.closeDialogBeforeAction shouldBe false
        }
        every { gateway.loadProfile(player, any()) } returns CompletableFuture.completedFuture(ordinaryProfile)
        open(HelpCenterPage.TRAVEL)
        screens["travel"] = screen
        open(HelpCenterPage.SETTINGS)
        screens["settings"] = screen
        body().contains("Escape") shouldBe true
        body().contains("закрыть всё") shouldBe true
        click("settings_interface")
        screens["interface"] = screen
        for ((key, action) in mapOf(
            "scoreboard" to "legacy_scoreboard", "tablist" to "legacy_tablist",
            "item-info" to "legacy_item_info", "staff-hud" to "legacy_staff_hud",
            "container-preview" to "legacy_container_preview",
        )) {
            click(action)
            screens[key] = screen
            click("back")
            screen.id shouldBe "help.settings.section.interface"
        }
        open(HelpCenterPage.SETTINGS)
        click("settings_world")
        screens["world"] = screen
        click("legacy_flight")
        screens["flight"] = screen
        click("flight_auto")
        screens["flight-recharge"] = screen
        click("back")
        // The ordinary action still dispatches the same player command.
        click("legacy_flight_recharge")
        executed.last() shouldBe "cmi flightcharge recharge"
        player.addAttachment(plugin, "arcbuild.use", true)
        open(HelpCenterPage.TECHNOLOGY)
        screens["technology"] = screen
        screen.buttons.any { it.id.value == "command_builder" } shouldBe true
        screen.buttons.map { it.width }.distinct() shouldBe listOf(230)
        open(HelpCenterPage.REQUESTS)
        screens["long-caption"] = screen
        plain(screen.buttons.single { it.id.value == "request_vote" }.label)
            .codePoints().anyMatch { it in 0xF9000..0xF9FFF } shouldBe false
        for (page in listOf(HelpCenterPage.HELP, HelpCenterPage.COMMANDS,
            HelpCenterPage.ACTIVITIES, HelpCenterPage.GUIDE, HelpCenterPage.RULES)) {
            open(page)
            screens[page.name.lowercase()] = screen
        }
        with(screens.getValue("commands")) {
            inputs.single().width shouldBe body.single().width - 10
            columns shouldBe 3
            buttons.map { it.id.value } shouldBe listOf("search", "search_catalog", "search_main")
            buttons.sumOf { it.width } + 2 * (columns - 1) shouldBe inputs.single().width
            (inputs.single().width + 20 <= 320) shouldBe true
            plain(buttons.first().label) shouldContain "Найти"
            for (button in buttons) {
                button.label.iterable(net.kyori.adventure.text.ComponentIteratorType.DEPTH_FIRST)
                    .count { it.font() == Key.key("arc:dialog_button_icons") } shouldBe 1
            }
            exitButton?.id?.value shouldBe "root"
        }
        captureWarpScreens(screens)
        rtpWorlds = RtpWorldBinding(allowedWorlds = setOf("vanilla", "mining"))
        open(HelpCenterPage.RTP)
        screens["rtp"] = screen
        val lookup = CompletableFuture<Boolean>()
        every { gateway.canReturnToRtp(player, "vanilla", "vanilla") } returns lookup
        click("rtp_vanilla")
        screens["rtp-loading"] = screen
        lookup.complete(false)
        paper.performTicks(2)
        screens["rtp-first"] = screen
        open(HelpCenterPage.RTP)
        click("rtp_mining")
        screens["rtp-mining-mode"] = screen
        every { gateway.canReturnToRtp(player, any(), any()) } returns CompletableFuture.completedFuture(false)
        open(HelpCenterPage.RTP)
        click("rtp_mining")
        screens["rtp-mining-first"] = screen
        every { gateway.canReturnToRtp(player, any(), any()) } returns CompletableFuture.completedFuture(true)
        open(HelpCenterPage.RTP)
        click("rtp_vanilla")
        screens["rtp-mode"] = screen
        val origin = player.location
        player.teleport(paper.server.addSimpleWorld("vanilla").spawnLocation)
        open(HelpCenterPage.RTP)
        click("rtp_vanilla")
        screens["rtp-current"] = screen
        player.teleport(origin)
        rtpWorlds = RtpWorldBinding()
        open(HelpCenterPage.HOMES)
        click("create_home")
        screens["home-create"] = screen
        click("create_home", "База !")
        screens["home-invalid"] = screen
        controller.openHome(player, ownHome())
        click("relocate")
        screens["home-relocate"] = screen
        open(HelpCenterPage.SETTINGS)
        click("settings_controls")
        screens["controls"] = screen
        open(HelpCenterPage.HOTKEYS)
        screens["hotkeys"] = screen
        fun keysOf(part: Component) = part.iterable(net.kyori.adventure.text.ComponentIteratorType.DEPTH_FIRST)
            .filterIsInstance<TranslatableComponent>().map { it.key() }.filter { it.startsWith("arc.ui.control.") }
        val bindings = MenuControls.decorate(screen)
        bindings.buttons.take(3).zip(listOf("shift", "space", "ctrl")).forEach { (binding, key) ->
            val caps = listOf("arc.ui.control.$key", "arc.ui.control.f")
            keysOf(binding.label) shouldBe caps
            keysOf(binding.tooltip) shouldBe caps
        }
        keysOf(bindings.buttons.single { it.id.value == "hotkey_slot_9" }.label) shouldBe listOf("arc.ui.control.shift")
        click("hotkey_slot_9")
        screens["hotkey-slot"] = screen
        val backpacks = mockk<BackpacksRuntime>(relaxed = true)
        val items = BackpackItems { ItemStack(Material.PAPER) }
        val wornBag = requireNotNull(items.create(BackpackKind(BackpackDesign.BEAR, BackpackTier.ONE)))
        items.saveCharms(wornBag, arrayOf(BackpackCharm.STEP.item(), null, BackpackCharm.WATER.item()))
        items.saveModules(wornBag, arrayOf(BackpackModuleType.COLLECTOR.item(), BackpackModuleType.BUILDER.item(),
            null, BackpackModuleType.UNLOADER.item()))
        val handBag = requireNotNull(items.create(BackpackKind(BackpackDesign.CAT, BackpackTier.TWO)))
        items.saveCharms(handBag, arrayOf(null, BackpackCharm.FALL.item(), null))
        items.saveModules(handBag, arrayOf(null, null, BackpackModuleType.COMPACTOR.item(), null))
        val equipped = BackpackSlots(worn = wornBag)
        every { backpacks.items } returns items
        every { backpacks.wornKind(any()) } answers { items.kind(firstArg<BackpackSlots>().worn) }
        every { backpacks.heldKind(player) } answers { items.kind(player.inventory.itemInMainHand) }
        every { backpacks.availableDesigns() } returns BackpackDesign.entries.toList()
        val backpackScreens = BackpackScreens(backpacks) { _, value, _, _ ->
            presentDialog(value, closeEscape = true, closeLabel = Component.text("Закрыть", NamedTextColor.WHITE))
        }
        every { gateway.openBackpack(player) } answers { backpackScreens.open(player, equipped); true }
        open(HelpCenterPage.MY)
        click("now_backpack")
        screens["backpack-equipped"] = screen
        val backpackBody = body().codePoints().toArray().toSet()
        backpackBody.any { it in 0x108000..0x109834 } shouldBe true
        backpackBody.any { it in 0x100000..0x101834 } shouldBe true
        (0x10A000 in backpackBody && 0x10A001 in backpackBody) shouldBe true
        click("settings")
        screen.id shouldBe "backpacks.settings"
        screens["backpack-settings"] = screen
        click("position")
        screen.id shouldBe "backpacks.position"
        screens["backpack-position"] = screen
        fun captureTwoBackpacks(suffix: String) {
            val original = player.inventory.itemInMainHand
            try {
                player.inventory.setItemInMainHand(handBag)
                backpackScreens.open(player, equipped)
                click("settings")
                screens["backpack-settings-both$suffix"] = screen
                backpackScreens.open(player, BackpackSlots())
                click("settings")
                screens["backpack-settings-held$suffix"] = screen
            } finally {
                player.inventory.setItemInMainHand(original)
            }
        }
        captureTwoBackpacks("")
        fun captureDesigns(suffix: String) {
            open(HelpCenterPage.MY)
            click("now_backpack")
            click("settings")
            click("appearance")
            screens["backpack-appearance$suffix"] = screen
            screen.buttons.map { it.id.value } shouldBe BackpackDesign.entries.map { "design_${it.id}" }
        }
        captureDesigns("")
        open(HelpCenterPage.MY)
        click("now_backpack")
        click("settings")
        click("controls")
        screen.id shouldBe "backpacks.controls"
        screens["backpack-controls"] = screen
        val placedKind = BackpackKind(BackpackDesign.PUMPKIN, BackpackTier.TWO)
        val placedAnchor = mockk<BackpackDisplays.Placed>()
        val groundOnly = BackpackSlots(ground = ItemStack(Material.PAPER))
        every { backpacks.wornKind(groundOnly) } returns null
        every { backpacks.groundPlaced(player) } returns true
        every { backpacks.openCurrentPlacedSettings(player) } answers {
            backpackScreens.placed(player, placedKind, placedAnchor, canWear = true)
            true
        }
        backpackScreens.open(player, groundOnly)
        screen.buttons.map { it.id.value } shouldBe listOf("placed_settings", "recipes", "settings")
        screens["backpack-ground-entry"] = screen
        click("placed_settings")
        screen.id shouldBe "backpacks.placed"
        screen.buttons.first().id.value shouldBe "equip"
        screens["backpack-placed"] = screen
        click("appearance")
        screens["backpack-placed-appearance"] = screen
        plain(screen.buttons.single { it.id.value == "design_pumpkin" }.label) shouldBe "✔ Тыква со сладостями"
        backpackScreens.placed(player, placedKind, placedAnchor, canWear = false)
        screen.buttons.first().id.value shouldBe "open"
        screens["backpack-placed-occupied"] = screen
        open(HelpCenterPage.SETTINGS)
        click("settings_social")
        screens["social"] = screen
        click("setting_chat")
        screens["chat"] = screen
        open(HelpCenterPage.COMMANDS)
        click("search_catalog")
        screens["catalog"] = screen
        click("category_progress")
        click("guide_skills")
        screens["guide-skills"] = screen
        open(HelpCenterPage.FEATURES)
        click("category_trade")
        screens["guides-trade"] = screen
        click("guide_board")
        screens["guide-board"] = screen
        click("back")
        board.setPermission("arc.board.publish", true)
        click("guide_board")
        screens["guide-board-author"] = screen
        click("back")
        click("guide_board_deals")
        screens["guide-board-deals"] = screen
        click("back")
        click("guide_resource_contracts")
        screens["guide-resource-contracts"] = MenuControls.decorate(screen).also { delivered ->
            val components = GsonComponentSerializer.gson().serialize(delivered.body.single().text)
            listOf("rmb", "shift", "lmb").forEach { components shouldContain "arc.ui.control.$it" }
            delivered.buttons.dropLast(1).forEach { button ->
                plain(button.label).codePoints().anyMatch { it in 0xE500..0xE5FF || it in 0xF9060..0xF907F || it in 0x10A000..0x10A022 } shouldBe true
            }
        }
        click("back")
        click("guide_earning")
        screens["guide-earning"] = screen
        click("guide_odd_jobs")
        screens["guide-odd-jobs"] = screen
        open(HelpCenterPage.GOALS)
        click("goal_earn")
        screens["goal-earn"] = screen
        every { gateway.features() } returns emptySet()
        open(HelpCenterPage.GOALS)
        click("goal_earn")
        screens["goal-earn-limited"] = screen
        every { gateway.features() } returns HelpCenterFeature.entries.toSet()
        open(HelpCenterPage.FEATURES)
        click("category_trade")
        click("guide_money")
        screens["guide-money"] = screen
        open(HelpCenterPage.FEATURES)
        click("category_activities")
        click("guide_farms")
        screens["guide-farms"] = screen
        val ignore = TestIgnores(player)
        ignores = ignore
        open(HelpCenterPage.FEATURES)
        click("category_social")
        click("guide_messages")
        screens["guide-messages"] = screen
        open(HelpCenterPage.SETTINGS)
        click("settings_social")
        screens["ignore-social"] = screen
        click("settings_ignore")
        screens["ignore-list"] = screen
        click("ignore_player_0")
        screens["ignore-player"] = screen
        click("ignore_hide_all")
        screens["ignore-full"] = screen
        click("ignore_reset")
        screen.id shouldBe "help.settings.ignore"
        click("ignore_player_0")
        screens["ignore-none"] = screen
        click("back")
        click("ignore_find", "NoSuchPlayer")
        screens["ignore-empty"] = screen
        ignore.rules[IGNORE_ALL] = IgnoreOptions.FULL
        click("clear_filter")
        screens["ignore-all"] = screen
        ignores = null
        controller.close()
        controller = newController(plugin, "arc:dialog_ui", closeEscape = true, ai = false)
        open(HelpCenterPage.COMMANDS)
        click("search", "подработки")
        screens["search-odd-jobs"] = screen
        controller.close()
        controller = newController(plugin, "arc:dialog_ui", closeEscape = true)
        searchCompletion = { _, _, _, _ -> CompletableFuture.completedFuture("[\"privat\",\"home-create\",\"rules\"]") }
        open(HelpCenterPage.COMMANDS)
        click("search", "хочу защитить свой дом и пригласить туда друга")
        screens["search"] = screen
        searchCompletion = { _, _, _, _ -> CompletableFuture.completedFuture("[]") }
        click("search", "построить космодром на луне")
        screens["search-empty"] = screen
        searchCompletion = { _, _, _, _ -> CompletableFuture.completedFuture(null) }
        click("search", "приват")
        screens["search-lexical"] = screen
        open(HelpCenterPage.ROOT)
        click("root_trade")
        screens["trade"] = screen
        captureShopScreens(screens)
        open(HelpCenterPage.DUNGEONS_GUIDE)
        screens["dungeons-guide"] = screen
        click("dungeons_guide_start")
        screens["dungeons-guide-start"] = screen
        open(HelpCenterPage.RECOVERY)
        screens["recovery"] = screen
        click("problem_cannot_teleport")
        screens["diagnostic"] = screen
        body().codePoints().filter { it == 0xF910C }.count() shouldBe 2L
        body().codePoints().filter { it == 0xF910D }.count() shouldBe 1L
        click("back")
        screen.id shouldBe "help.recovery"

        // The empty-font runtime retains native readable text and all of the same controls.
        controller.close()
        controller = newController(plugin, "", closeEscape = true)
        for (page in listOf(HelpCenterPage.HELP, HelpCenterPage.ACTIVITIES, HelpCenterPage.SETTINGS)) {
            open(page)
            screens["${page.name.lowercase()}-plain"] = screen
        }
        open(HelpCenterPage.ROOT)
        click("root_trade")
        screens["trade-plain"] = screen
        open(HelpCenterPage.FEATURES)
        screens["catalog-plain"] = screen
        click("category_progress")
        click("guide_skills")
        screens["guide-skills-plain"] = screen
        open(HelpCenterPage.ROOT)
        screens["root-plain"] = screen
        click("highlights")
        screens["highlights-plain"] = screen
        checkFeatureGrid(screen)
        screen.body shouldBe emptyList()
        rtpWorlds = RtpWorldBinding(allowedWorlds = setOf("vanilla", "mining"))
        open(HelpCenterPage.RTP)
        screens["rtp-plain"] = screen
        click("rtp_vanilla")
        screens["rtp-mode-plain"] = screen
        rtpWorlds = RtpWorldBinding()
        open(HelpCenterPage.ANCHORS)
        screen.exitButton?.id?.value shouldBe "close_menu"
        click("highlights")
        screen.exitButton?.id?.value shouldBe "back"
        open(HelpCenterPage.NOW)
        screens["profile-plain"] = screen
        click("now_backpack")
        screens["backpack-equipped-plain"] = screen
        click("settings")
        screens["backpack-settings-plain"] = screen
        click("position")
        screens["backpack-position-plain"] = screen
        captureTwoBackpacks("-plain")
        captureDesigns("-plain")
        open(HelpCenterPage.NOW)
        click("now_backpack")
        click("settings")
        click("controls")
        screens["backpack-controls-plain"] = screen
        backpackScreens.placed(player, placedKind, placedAnchor, canWear = true)
        screens["backpack-placed-plain"] = screen
        click("appearance")
        screens["backpack-placed-appearance-plain"] = screen
        plain(screen.buttons.single { it.id.value == "design_pumpkin" }.label) shouldBe "✔ Тыква со сладостями"
        val pendingPlainProfile = CompletableFuture<HelpCenterProfile>()
        every { gateway.loadProfile(player, any()) } returns pendingPlainProfile
        open(HelpCenterPage.NOW)
        screens["profile-loading-plain"] = screen
        pendingPlainProfile.completeExceptionally(IllegalStateException("profile unavailable"))
        paper.performTicks(2)
        screens["profile-failure-plain"] = screen
        for (name in listOf("profile-loading-plain", "profile-failure-plain")) {
            val view = screens.getValue(name)
            view.buttons.map { it.id to it.width } shouldBe profileActions
            view.exitButton!!.id.value shouldBe "root"
            view.exitButton!!.closeDialogBeforeAction shouldBe false
        }
        every { gateway.loadProfile(player, any()) } returns CompletableFuture.completedFuture(ordinaryProfile)
        open(HelpCenterPage.COMMANDS)
        screens["commands-plain"] = screen
        // The themed frame contains negative advances. Measure raw captions in the identical native grid.
        for (button in screen.buttons) {
            (requireNotNull(DialogTextLayout.naturalWidth(button.label)) <= button.width - 34) shouldBe true
        }
        open(HelpCenterPage.WARPS)
        screens["warps-plain"] = screen
        open(HelpCenterPage.RECOVERY)
        click("problem_cannot_teleport")
        screens["diagnostic-plain"] = screen
        fun sectionIcons(name: String) = screens.getValue(name).buttons.mapNotNull { button ->
            val points = plain(button.label).codePoints().filter { it in 0x10A000..0x10A022 || it == 0xE509 || it == 0xE504 }.toArray()
            if (points.isEmpty()) null else button.id.value to points.single()
        }
        val expectedRootIcons = listOf(
            "now" to 0x10A000, "highlights" to 0x10A010, "travel" to 0x10A011, "privat" to 0x10A003,
            "teams" to 0x10A012, "root_trade" to 0x10A013, "root_activities" to 0x10A014,
            "dungeons" to 0x10A015, "jobs" to 0x10A017, "rank" to 0x10A001,
            "quests" to 0x10A018, "skills" to 0x10A019, "help" to 0x10A01C, "contracts" to 0x10A01E,
        )
        sectionIcons("root") shouldBe expectedRootIcons
        sectionIcons("root-empty") shouldBe expectedRootIcons
        sectionIcons("highlights") shouldBe listOf(
            "guide_anchors" to 0x10A01D, "guide_backpack" to 0x10A01E, "guide_drawers" to 0x10A01F,
            "command_enchants" to 0x10A01A, "command_mounts" to 0x10A016, "command_farms" to 0x10A017,
            "guide_furniture" to 0x10A021, "guide_crops" to 0xE509, "guide_fishing" to 0xE504, "guide_pylon" to 0x10A022,
        )
        sectionIcons("highlights-survival") shouldBe sectionIcons("highlights").map {
            if (it.first == "command_farms") "guide_farms" to 0x10A017 else it
        }
        sectionIcons("root-plain") shouldBe emptyList()
        sectionIcons("highlights-plain") shouldBe emptyList()
        val tradeIcons = sectionIcons("trade").toMap()
        tradeIcons["command_blokbank"] shouldBe 0x10A01F
        tradeIcons["command_shops"] shouldBe 0x10A013
        val close = requireNotNull(screens.getValue("help").exitButton)
        close.id.value shouldBe "close_menu"
        close.closeDialogBeforeAction shouldBe true
        plain(close.label).codePoints().anyMatch { it == 0xF9064 } shouldBe true
        for (name in listOf("settings", "help", "activities", "trade", "catalog", "profile")) {
            val view = screens.getValue(name)
            val fallback = screens.getValue("$name-plain")
            checkCompactGrid(view, art = true)
            checkCompactGrid(fallback, art = false)
            fallback.buttons.map { it.id } shouldBe view.buttons.map { it.id }
        }
        for (name in listOf("profile-long", "profile-loading", "profile-failure", "controls", "interface", "social",
            "ignore-social", "world", "chat", "flight", "flight-recharge", "scoreboard", "tablist",
            "item-info", "staff-hud", "container-preview", "hotkeys", "hotkey-slot", "dungeons-guide", "dungeons-guide-start")) {
            checkCompactGrid(screens.getValue(name), art = true)
        }
        for ((name, view) in screens.filterKeys { it == "rtp" || it.startsWith("rtp-") }) {
            val art = !name.endsWith("-plain")
            withClue(name) {
                val block = view.body.single()
                block.width shouldBe 298
                plain(block.text).codePoints().anyMatch { it in 0x10C010..0x10C014 } shouldBe art
                if (art) (plain(block.text).lines().size <= 15) shouldBe true
                view.buttons.chunked(view.columns).forEach { row ->
                    (row.sumOf { it.width } + (row.size - 1) * 2 <= 300) shouldBe true
                }
                (view.buttons + requireNotNull(view.exitButton)).forEach { button ->
                    button.label.iterable(net.kyori.adventure.text.ComponentIteratorType.DEPTH_FIRST)
                        .count { it.font() == Key.key("arc:dialog_button_icons") } shouldBe (if (art) 1 else 0)
                }
            }
        }
        for ((decorated, fallback) in listOf("root" to "root-plain", "highlights" to "highlights-plain",
            "rtp" to "rtp-plain", "rtp-mode" to "rtp-mode-plain",
            "profile" to "profile-plain", "commands" to "commands-plain", "warps" to "warps-plain", "guide-skills" to "guide-skills-plain",
            "diagnostic" to "diagnostic-plain", "backpack-equipped" to "backpack-equipped-plain", "backpack-position" to "backpack-position-plain",
            "backpack-settings" to "backpack-settings-plain", "backpack-controls" to "backpack-controls-plain",
            "backpack-settings-both" to "backpack-settings-both-plain",
            "backpack-settings-held" to "backpack-settings-held-plain",
            "backpack-appearance" to "backpack-appearance-plain",
            "backpack-placed-appearance" to "backpack-placed-appearance-plain",
            "backpack-placed" to "backpack-placed-plain")) {
            screens.getValue(fallback).buttons.map { it.id to it.width } shouldBe
                screens.getValue(decorated).buttons.map { it.id to it.width }
            screens.getValue(fallback).body.forEach {
                plain(it.text).codePoints().anyMatch { point -> point in 0xF9000..0xF9FFF || point in 0xFA300..0xFAF1B || point in 0x100000..0x10A020 } shouldBe false
            }
        }
        for (name in listOf("root-plain", "profile-plain")) {
            val value = screens.getValue(name).body.joinToString("\n") { plain(it.text) }
            value.contains("Жетоны") shouldBe true
            value.contains("💰") shouldBe true
            value.contains("") shouldBe true
        }
        // The text preview models a Russian client with default controls. The component export retains live keybinds.
        val defaultKeys = (1..9).associate { "key.hotbar.$it" to it.toString() } + mapOf(
            "key.sneak" to "Shift слева", "key.sprint" to "Ctrl слева", "key.jump" to "Пробел", "key.swapOffhand" to "F",
        )
        val previewFlattener = ComponentFlattener.basic().toBuilder()
            .complexMapper(TranslatableComponent::class.java) { key, out ->
                // The server pack renders each control translation as its single white bitmap argument.
                val glyph = key.arguments().singleOrNull()?.value() as? Component
                if (key.key().startsWith("arc.ui.control.") && glyph != null) out.accept(glyph)
                else out.accept(Component.text(key.fallback() ?: key.key()))
            }
            .mapper(KeybindComponent::class.java) { key -> defaultKeys.getValue(key.keybind()) }.build()
        val serializer = LegacyComponentSerializer.builder().character('&').hexColors().flattener(previewFlattener).build()
        fun serialize(component: Component) = serializer.serialize(component)
        // Both preview encodings must use the same controls and compensated spacing as the native dialog.
        val previews = screens.mapValues { (name, source) ->
            if (name.endsWith("-plain")) source else MenuControls.decorate(source)
        }
        val summary = serialize(previews.getValue("settings").body.single().text)
        for (glyph in listOf('\uE53D', '\uE5B5', '\uE5B6')) summary.contains(glyph) shouldBe true
        val export = previews.mapValues { (_, view) -> mapOf(
            "title" to serialize(view.title), "columns" to view.columns,
            "body" to view.body.map { mapOf("text" to serialize(it.text), "width" to it.width) },
            "inputs" to view.inputs.map { mapOf("id" to it.id.value, "label" to serialize(it.label),
                "initial" to it.initial, "width" to it.width) },
            "buttons" to view.buttons.map { mapOf("id" to it.id.value, "text" to serialize(it.label),
                "tooltip" to serialize(it.tooltip), "width" to it.width) },
            "exit" to view.exitButton?.let { mapOf("text" to serialize(it.label), "width" to it.width) },
        ) }
        val output = Path.of("build/reports/help-center-decoration/content.json")
        Files.createDirectories(output.parent)
        // Synthetic fixture only: export exactly the catalog and prompt sent by the production search service.
        player.isOp = true
        searchCompletion = { _, _, system, request ->
            Files.writeString(output.parent.resolve("search-system.txt"), system)
            Files.writeString(output.parent.resolve("search-request.json"), request)
            CompletableFuture.completedFuture(null)
        }
        controller.search(player, "хочу защитить участок от чужих")
        paper.performTicks(2)
        Files.writeString(output, GsonBuilder().disableHtmlEscaping().setPrettyPrinting().create().toJson(export))
        val gson = GsonComponentSerializer.gson()
        fun component(value: Component) = JsonParser.parseString(gson.serialize(value))
        val components = previews.mapValues { (_, view) ->
            mapOf(
                "title" to component(view.title), "columns" to view.columns,
                "body" to view.body.map { mapOf("text" to component(it.text), "width" to it.width) },
                "inputs" to view.inputs.map { mapOf("id" to it.id.value, "label" to component(it.label),
                    "initial" to it.initial, "width" to it.width) },
                "buttons" to view.buttons.map { mapOf("id" to it.id.value, "text" to component(it.label),
                    "tooltip" to component(it.tooltip), "width" to it.width) },
                "exit" to view.exitButton?.let { mapOf("text" to component(it.label), "width" to it.width) },
            )
        }
        Files.writeString(output.parent.resolve("components.json"), GsonBuilder().disableHtmlEscaping().setPrettyPrinting().create().toJson(components))
        val checkedScreens = screens.filterKeys { !it.endsWith("-plain") }
        val highlightedActions = setOf("graves", "placed_backpack", "search", "settings", "relocate_confirm") + HelpCenterStaffGuide.all.map { it.id }
        val highlightedBackpackSettings = setOf("charms", "modules", "held_charms", "held_modules")
        // Check the final labels after decoration, including conditional and two-backpack layouts.
        // A frame or a keyboard glyph alone is not a button icon.
        for ((name, view) in screens) {
            if (!view.id.startsWith("backpacks.") || view.id == "backpacks.appearance") continue
            for (button in view.buttons) {
                withClue("$name/${button.id.value}") {
                    button.label.iterable(net.kyori.adventure.text.ComponentIteratorType.DEPTH_FIRST)
                        .count { it.font() == Key.key("arc:dialog_button_icons") } shouldBe
                        (if (name.endsWith("-plain")) 0 else 1)
                }
            }
        }
        for ((name, view) in checkedScreens) {
            val framedActions = when (view.id) {
                "backpacks.placed" -> highlightedBackpackSettings + view.buttons.first().id.value
                "backpacks.settings" -> highlightedBackpackSettings
                "help.home.create" -> setOf("create_home")
                "help.travel.warps" -> setOf("server_warps", "server_warps_center", "server_warps_right", "player_warps", "player_warps_center", "player_warps_right")
                "help.travel.rtp", "help.travel.rtp.mode" -> view.buttons.map { it.id.value }.toSet()
                else -> highlightedActions
            }
            for (button in view.buttons + listOfNotNull(view.exitButton)) {
                withClue("$name/${button.id.value}: ${plain(button.label)}") {
                    plain(button.label).codePoints().anyMatch { it in 0xF9000..0xF905F || it in 0xF9080..0xF908F } shouldBe
                        (button.id.value in framedActions || button === view.exitButton && !button.closeDialogBeforeAction)
                }
            }
        }
    }

    @Test
    fun `request response buttons exist only for current incoming requests`() {
        for (pending in listOf(
            HelpCenterPendingRequests(), HelpCenterPendingRequests(teleport = true),
            HelpCenterPendingRequests(duel = true), HelpCenterPendingRequests(teleport = true, duel = true),
        )) {
            every { gateway.pendingRequests(player) } returns pending
            open(HelpCenterPage.REQUESTS)
            val ids = screen.buttons.map { it.id.value }
            assertEquals(pending.teleport, "tpa_accept" in ids)
            assertEquals(pending.teleport, "tpa_deny" in ids)
            assertEquals(pending.duel, "duel_accept" in ids)
            assertEquals(pending.duel, "duel_deny" in ids)
        }
    }

    @Test
    fun `expired request is removed on click without dispatching an accept command`() {
        for (id in listOf("tpa_accept", "duel_accept")) {
            every { gateway.pendingRequests(player) } returns HelpCenterPendingRequests(true, true)
            open(HelpCenterPage.REQUESTS)
            assertFalse(screen.buttons.single { it.id.value == id }.closeDialogBeforeAction)
            every { gateway.pendingRequests(player) } returns HelpCenterPendingRequests()
            click(id)
            assertTrue(executed.isEmpty())
            assertFalse(screen.buttons.any { it.id.value == id })
        }
    }

    @Test
    fun `active request dispatches its response after revalidation`() {
        every { gateway.pendingRequests(player) } returns HelpCenterPendingRequests(true, true)
        open(HelpCenterPage.REQUESTS)
        click("tpa_accept")
        assertEquals(listOf("huskhomes:tpaccept"), executed)
        open(HelpCenterPage.REQUESTS)
        click("duel_deny")
        assertEquals(listOf("huskhomes:tpaccept", "duel deny"), executed)
    }

    @Test
    fun `request load failure hides responses and explains the unavailable state`() {
        every { gateway.pendingRequests(player) } throws IllegalStateException("offline")
        open(HelpCenterPage.REQUESTS)
        assertFalse(screen.buttons.any { it.id.value in setOf("tpa_accept", "duel_accept") })
        assertTrue(body().contains("Не удалось проверить"))
    }

    @Test
    fun `jobs opens ArcEcoJobs dialog without arming inventory return`() {
        open(HelpCenterPage.GUIDE)
        click("jobs")
        assertEquals(listOf("arcjobs dialog"), executed)
        val previous = screen
        player.openInventory(Bukkit.createInventory(null, 9))
        player.closeInventory()
        paper.performTicks(3)
        assertSame(previous, screen)
    }

    @Test
    fun `activities join native duels and the same dungeon menu as root without an intermediate screen`() {
        open(HelpCenterPage.ACTIVITIES)
        assertFalse(screen.buttons.single { it.id.value == "command_dungeons" }.closeDialogBeforeAction)
        click("command_dungeons")
        assertEquals(1, dungeonOpenCalls)
        assertTrue(executed.isEmpty())
        open(HelpCenterPage.ACTIVITIES)
        assertFalse(screen.buttons.single { it.id.value == "command_duels" }.closeDialogBeforeAction)
        click("command_duels")
        assertEquals(listOf("duel"), executed)
    }

    @Test
    fun `trade entry offers the auction even with no player shops and returns to the main menu`() {
        every { gateway.loadShopWarps(player) } returns emptyList()
        open(HelpCenterPage.TRADE)
        screen.id shouldBe "help.category.trade"
        assertTrue(screen.buttons.any { it.id.value == "command_auction" })
        assertTrue(screen.buttons.any { it.id.value == "command_shops" })
        click("back")
        screen.id shouldBe "help.root"
        player.addAttachment(paper.createSimplePlugin("NoShops")).setPermission("pw.open", false)
        open(HelpCenterPage.TRADE)
        assertFalse(screen.buttons.any { it.id.value == "command_shops" })
        assertTrue(screen.buttons.any { it.id.value == "command_auction" })
        executed shouldBe emptyList()
    }

    @Test
    fun `shops alias opens the same catalog without a synthetic parent and checks both permissions`() {
        HelpCenterPage.from("shops") shouldBe HelpCenterPage.SHOPS
        HelpCenterPage.from("магазины") shouldBe HelpCenterPage.SHOPS
        every { gateway.loadShopWarps(player) } returns emptyList()
        open(HelpCenterPage.SHOPS)
        screen.id shouldBe "help.trade.shops"
        screen.exitButton shouldBe null
        open(HelpCenterPage.ROOT)
        val permissions = player.addAttachment(paper.createSimplePlugin("NoDirectShops"))
        for (missing in listOf("pw.open", "pw.warp")) {
            permissions.setPermission(missing, false)
            open(HelpCenterPage.SHOPS)
            screen.id shouldBe "help.root"
            permissions.unsetPermission(missing)
        }
        executed shouldBe emptyList()
    }

    @Test
    fun `shops open in trade and retain the shop list after a rejected teleport`() {
        val shop = HelpCenterWarp(123, "Лавка", "Купец", "spawn", "world", 1.0, 2.0, 3.0,
            "Цветы", fromShops = true, ownerId = player.uniqueId)
        every { gateway.loadShopWarps(player) } returns listOf(shop)
        every { gateway.teleportWarp(player, shop) } returns false
        open(HelpCenterPage.ROOT)
        click("root_trade")
        click("command_shops")
        assertEquals("help.trade.shops", screen.id)
        click("shop_0")
        assertEquals("help.travel.warp", screen.id)
        click("teleport")
        click("refresh")
        assertEquals("help.trade.shops", screen.id)
        click("back")
        assertEquals("help.category.trade", screen.id)
        assertTrue(executed.isEmpty())
        player.addAttachment(paper.createSimplePlugin("NoShops")).setPermission("pw.open", false)
        open(HelpCenterPage.ROOT)
        click("root_trade")
        assertFalse(screen.buttons.any { it.id.value == "command_shops" })
    }

    @Test
    @Suppress("INVISIBLE_MEMBER", "INVISIBLE_REFERENCE") // Exercise Core's consumed registrations, including stale keys.
    fun `native refusals renew the actual root category and search without replaying the action`() {
        controller.close()
        val plugin = paper.createSimplePlugin("NativeRefusals")
        val profile = gateway.loadProfile(player, 3)
        player = spyk<Player>(player)
        every { player.isOnline } returns true
        every { player invokeNoArgs "closeDialog" } answers { dialogCloses++; Unit }
        val access = player.addAttachment(plugin)
        access.setPermission("pw.open", true)
        access.setPermission("pw.warp", true)
        access.setPermission("arcduels.use", true)
        every { gateway.loadProfile(player, any()) } returns profile
        every { gateway.openDungeons(player) } returns false
        every { gateway.execute(player, "duel") } returns false
        val connection = mockk<PlayerGameConnection>()
        every { connection.player } returns player
        lateinit var actionKey: (PaperDialogActionId) -> String
        PaperDialogRuntime(plugin) { _, shown, session ->
            screen = shown
            actionKey = { session.key(it) }
        }.use { dialogs ->
            controller = newController(plugin, ai = false, runtime = dialogs)
            fun submit(key: Key, input: String? = null) {
                val response = input?.let { value -> mockk<DialogResponseView> { every { getText(any()) } returns value } }
                dialogs.onCustomClick(mockk {
                    every { commonConnection } returns connection
                    every { identifier } returns key
                    every { dialogResponseView } returns response
                })
                paper.performTicks(2)
            }
            fun press(id: String? = null, input: String? = null): Key {
                val button = if (id == null) requireNotNull(screen.exitButton) else screen.buttons.single { it.id.value == id }
                button.closeDialogBeforeAction shouldBe false
                return Key.key(actionKey(button.id)).also { submit(it, input) }
            }
            dialogs.beginFlow(player)
            open(HelpCenterPage.ROOT)
            val before = screenCount
            val dungeonKey = press("dungeons")
            screen.id shouldBe "help.root"
            submit(dungeonKey)
            screenCount shouldBe before + 1
            verify(exactly = 1) { gateway.openDungeons(player) }

            press("root_activities")
            val duelKey = press("command_duels")
            screen.id shouldBe "help.category.activities"
            submit(duelKey)
            every { gateway.features() } returns HelpCenterFeature.entries.toSet() - HelpCenterFeature.DUELS
            press("command_duels")
            screen.buttons.none { it.id.value == "command_duels" } shouldBe true
            verify(exactly = 1) { gateway.execute(player, "duel") }
            press()
            screen.id shouldBe "help.root"

            press("search")
            press("search", "/shops")
            press("result_shops")
            screen.id shouldBe "help.action"
            access.setPermission("pw.open", false)
            val beforeRejection = screenCount
            val stale = press("run_action")
            screen.id shouldBe "help.search"
            screen.inputs.single().initial shouldBe "/shops"
            screen.buttons.none { it.id.value == "result_shops" } shouldBe true
            submit(stale)
            screenCount shouldBe beforeRejection + 1
            verify(exactly = 0) { gateway.loadShopWarps(any()) }
            verify(exactly = 0) { gateway.execute(any(), "shops") }
            press()
            screen.id shouldBe "help.commands"
            press()
            screen.id shouldBe "help.root"
            dialogCloses shouldBe 0
        }
    }

    @Test
    fun `a failed legacy skills dispatch restores the root once and leaves no inventory return armed`() {
        every { gateway.openSkillsDialog(player) } returns false
        every { gateway.execute(player, "skills") } returns false
        open(HelpCenterPage.ROOT)
        val before = screenCount
        click("skills")
        screen.id shouldBe "help.root"
        screenCount shouldBe before + 1
        player.openInventory(Bukkit.createInventory(null, 9))
        player.closeInventory()
        paper.performTicks(3)
        screenCount shouldBe before + 1
        verify(exactly = 1) { gateway.execute(player, "skills") }
    }

    @Test
    fun `dungeon chapters remain directly available and return to the calling section`() {
        val settings = HelpCenterConfig.load(directory).snapshot()
        open(HelpCenterPage.ACTIVITIES)
        open(HelpCenterPage.DUNGEONS_GUIDE)
        assertEquals("help.dungeons.guide", screen.id)
        for (topic in HelpCenterDungeonsController.TOPICS) {
            click("dungeons_guide_$topic")
            assertEquals("help.dungeons.guide.$topic", screen.id)
            assertEquals(1, screen.body.size)
            for (section in listOf("intro", "mechanics", "commands")) {
                val heading = settings.text("dungeons-guide-$topic-$section").substringBefore("<newline>").substringAfter('>')
                assertTrue(body().contains(heading), "$topic / $section / $heading")
            }
            click("back")
            assertEquals("help.dungeons.guide", screen.id)
        }
        click("back")
        assertEquals("help.category.activities", screen.id)
        assertTrue(executed.isEmpty())
    }

    @Test
    fun `direct dungeon guide preserves the actual caller`() {
        open(HelpCenterPage.ROOT)
        open(HelpCenterPage.DUNGEONS_GUIDE)
        assertEquals("help.dungeons.guide", screen.id)
        assertTrue(screen.buttons.any { it.id.value == "dungeons_guide_start" })
        click("back")
        assertEquals("help.root", screen.id)
    }

    @Test
    fun `dungeon guide back uses the caller supplied return action`() {
        var returned = false
        controller.openDungeonsGuide(player) { returned = true }
        click("back")
        assertTrue(returned)
    }

    @Test
    fun `dungeon guide opens the custom provider without arming an inventory return`() {
        open(HelpCenterPage.ACTIVITIES)
        open(HelpCenterPage.DUNGEONS_GUIDE)
        click("dungeons_guide_start")
        assertFalse(screen.buttons.single { it.id.value == "dungeons_menu" }.closeDialogBeforeAction)
        click("dungeons_menu")
        assertEquals(1, dungeonOpenCalls)
        assertTrue(executed.isEmpty())
        player.closeInventory()
        paper.performTicks(3)
        assertEquals("help.dungeons.guide.start", screen.id)
    }

    @Test
    fun `dungeon portals close the menu and use the existing guild warp`() {
        open(HelpCenterPage.ACTIVITIES)
        open(HelpCenterPage.DUNGEONS_GUIDE)
        click("dungeons_guide_start")
        assertTrue(screen.buttons.single { it.id.value == "dungeons_portals" }.closeDialogBeforeAction)
        click("dungeons_portals")
        assertEquals(listOf("pw aguild"), executed)
        val previous = screen
        player.openInventory(Bukkit.createInventory(null, 9))
        player.closeInventory()
        paper.performTicks(3)
        assertSame(previous, screen)
    }

    @Test
    fun `root opens once after profile is ready and ignores obsolete loads`() {
        val first = CompletableFuture<HelpCenterProfile>()
        val second = CompletableFuture<HelpCenterProfile>()
        every { gateway.loadProfile(player, any()) } returnsMany listOf(first, second)
        controller.open(player, HelpCenterPage.ROOT)
        assertEquals(0, screenCount)
        controller.open(player, HelpCenterPage.ROOT)
        first.complete(HelpCenterProfile("Old", "survival", "vanilla", 1, 65, 2, null, null, null, null))
        paper.performTicks(2)
        assertEquals(0, screenCount)
        second.complete(HelpCenterProfile("Viewer", "survival", "vanilla", 1, 65, 2, "100", "Игрок", null, 0))
        paper.performTicks(2)
        assertEquals(1, screenCount)
        assertEquals("help.root", screen.id)
        assertTrue(body().contains("Viewer"))
    }

    @Test
    fun `staff tabs follow active groups including secondary roles and never execute commands`() {
        val hook = mockk<LuckPermsHook>()
        permissions = hook
        val groups = mutableSetOf("rank_caesar", "member")
        every { hook.activeGroups(player) } returns groups
        every { hook.hasPermissionAt(player, any(), any(), any()) } returns false
        every { hook.hasPermissionAt(player, "cmi.command.gm", "spawn", null) } returns true
        every { hook.hasPermissionAt(player, "cmi.command.gm.creative", "spawn", null) } returns true
        every { hook.hasPermissionAt(player, "worldedit.wand", "spawn", "rc_atelier_cedar_sawmill") } returns true
        player.addAttachment(paper.createSimplePlugin("NoStaffBypass"), "arcbuild.use", true)
        open(HelpCenterPage.ROOT)
        screen.buttons.none { it.id.value.startsWith("role_") } shouldBe true
        every { hook.activeGroups(player) } throws IllegalStateException("permissions unavailable")
        open(HelpCenterPage.ROOT)
        screen.buttons.first().id.value shouldBe "now"
        every { hook.activeGroups(player) } returns groups
        groups += listOf("foreman", "builder")
        gravesCount = 1
        open(HelpCenterPage.ROOT)
        screen.buttons.take(4).map { it.id.value } shouldBe listOf("graves", "role_foreman", "role_builder", "now")
        repeat(3) {
            click("role_foreman")
            body().contains("Ты босс всех билдеров") shouldBe true
            body().contains("/cmi gm survival") shouldBe false
            click("back")
            screen.id shouldBe "help.root"
            click("role_builder")
            screen.id shouldBe "help.role.builder"
            body().contains("//wand") shouldBe true
            body().contains("/builder crown wand") shouldBe true
            body().contains("/builder display") shouldBe false
            click("back")
        }
        groups.remove("builder")
        click("role_builder")
        screen.id shouldBe "help.root"
        screen.buttons.first().id.value shouldBe "graves"
        screen.buttons.none { it.id.value == "role_builder" } shouldBe true
        executed shouldBe emptyList()
        dialogCloses shouldBe 0
    }

    private fun adminGuide(plugin: Plugin): LuckPermsHook {
        controller.close()
        controller = newController(plugin, ai = false)
        val hook = mockk<LuckPermsHook>()
        permissions = hook
        every { hook.activeGroups(player) } returns setOf("admin")
        every { hook.hasPermissionAt(player, any(), any(), any()) } returns false
        return hook
    }

    @Test
    fun `meteor help follows Survival admin permission in role and search`() {
        val hook = adminGuide(paper.createSimplePlugin("MeteorGuide"))
        mockkObject(MeteorModule) {
            every { MeteorModule.available() } returns true
            every { hook.hasPermissionAt(player, "arc.admin", "survival", null) } returns true
            open(HelpCenterPage.ROOT)
            click("role_admin")
            body() shouldContain "/arcmeteors types"
            body() shouldContain "виды метеоров и состав добычи"
            body() shouldContain "/arcmeteors start [ember|frost|void]"
            body() shouldContain "Без типа метеор случайный"
            body() shouldContain "/arcmeteors stop"
            body() shouldContain "Убрать метеор и охрану без награды"
            click("back")
            click("search")
            click("search", "/arcmeteor")
            click("result_role_admin")
            body() shouldContain "/arcmeteors status"
            click("back")
            every { hook.hasPermissionAt(player, "arc.admin", "survival", null) } returns false
            click("search", "/arcmeteor")
            screen.buttons.none { it.id.value == "result_role_admin" } shouldBe true
            every { hook.hasPermissionAt(player, "arc.admin", "survival", null) } returns true
            every { MeteorModule.available() } returns false
            click("search", "/arcmeteor")
            screen.buttons.none { it.id.value == "result_role_admin" } shouldBe true
            executed shouldBe emptyList()
        }
    }

    @Test
    fun `pillory help follows the network command and staff access in role and search`() {
        controller.close()
        val plugin = paper.createSimplePlugin("PilloryGuide")
        controller = newController(plugin, ai = false)
        val hook = mockk<LuckPermsHook>()
        permissions = hook
        val groups = mutableSetOf("admin", "moderator")
        every { hook.activeGroups(player) } returns groups
        every { hook.hasPermissionAt(player, any(), any(), any()) } returns true
        val node = "arc.origin.pillory.admin"
        val grant = player.addAttachment(plugin, node, true)
        fun checkHidden() {
            click("search", "pillory")
            screen.buttons.none { it.id.value.startsWith("result_role_") } shouldBe true
        }
        withPilloryCommand { command ->
            for (server in listOf("spawn", "survival", "parkour")) {
                ARC.serverName = server
                open(HelpCenterPage.ROOT)
                click("role_admin")
                body() shouldContain "/pillory Ник"
                body() shouldContain "Выбрать в меню причину, срок и тип наказания."
                body() shouldContain "/pillory stocks Ник 5 Флуд"
                body() shouldContain "/pillory cage Ник 5 Обман на торгах"
                body() shouldContain "/pillory hanging Ник 5 Флуд"
                body() shouldContain "/pillory dunk Ник 5 Флуд"
                body() shouldContain "/pillory spin Ник 5 Флуд"
                body() shouldContain "По умолчанию выключен. Для анонса добавь --announce."
                body() shouldContain "Игрок должен быть в сети."
                body() shouldContain "Команда перенесёт его на спавн."
                body() shouldContain "Выбор ника по Tab"
                body() shouldContain "Сменить сервер нельзя."
                body() shouldContain "1–60 минут, без числа — 5"
                body() shouldContain "Причина обязательна, до 64 знаков"
                body() shouldContain "видна всем над головой игрока"
                click("back")
                click("search")
                click("search", "/pillory Ник")
                click("result_role_moderator")
                body() shouldContain "Посадить в подвесную клетку."
                body() shouldContain "Посадить на стул над чаном."
                body() shouldContain "Помидор в мишень у чана"
                body() shouldContain "Стул опрокинется, игрок плюхнется в воду."
                body() shouldContain "Игрок всплывёт и вернётся на стул."
                body() shouldContain "Попадание в игрока раскручивает вертушку."
                body() shouldContain "Подиум на три места"
                body() shouldContain "/pillory release Ник"
                body() shouldContain "даже если игрок вышел"
                body() shouldContain "/pillory list"
                body() shouldContain "У стены перед аукционом."
                body() shouldContain "ЛКМ или ПКМ по кучке"
                body() shouldContain "один тухлый помидор или порцию навоза"
                body() shouldContain "ЛКМ по наказанному"
                body() shouldContain "Попадание снимает секунду и полсердца. Убить нельзя."
                body() shouldContain "Место освобождается. Остаток срока ждёт возвращения."
                body() shouldContain "Показать занятые места и остаток срока."
                body() shouldContain "ПКМ по наказанному"
                body() shouldContain "Админ может сменить тип наказания."
                body() shouldContain "Срок и пятна сохраняются."
                screen.buttons shouldBe emptyList()
                click("back")
            }
            grant.setPermission(node, false)
            click("result_role_admin")
            body().contains("/pillory") shouldBe false
            click("back")
            checkHidden()
            grant.setPermission(node, true)
            ARC.serverName = "test-node"
            checkHidden()
            ARC.serverName = "spawn"
            groups.clear()
            checkHidden()
            groups += "moderator"
            command.setExecutor(null)
            checkHidden()
            command.setExecutor(PilloryCommand)
            paper.server.pluginManager.disablePlugin(command.plugin)
            checkHidden()
            executed shouldBe emptyList()
        }
    }

    @Test
    fun `ARC and ProxyARC admin help requires arc admin in role and search`() {
        controller.close()
        val plugin = paper.createSimplePlugin("DebugGuide")
        controller = newController(plugin, ai = false)
        val hook = mockk<LuckPermsHook>()
        permissions = hook
        every { hook.activeGroups(player) } returns setOf("admin")
        every { hook.hasPermissionAt(player, any(), any(), any()) } returns false
        val grant = player.addAttachment(plugin, "arc.admin", true)

        open(HelpCenterPage.ROOT)
        click("role_admin")
        body() shouldContain "/arc admin"
        body() shouldContain "/proxyarc admin"
        click("back")
        click("search")
        click("search", "/proxyarc admin")
        click("result_role_admin")
        body() shouldContain "готовность сервера"
        body() shouldContain "время до перезапуска прокси"
        body().contains("debug") shouldBe false
        click("back")

        grant.setPermission("arc.admin", false)
        click("result_role_admin")
        body().contains("/arc admin") shouldBe false
        body().contains("/proxyarc admin") shouldBe false
        click("back")
        click("search", "debug")
        screen.buttons.none { it.id.value == "result_role_admin" } shouldBe true
        executed shouldBe emptyList()
    }

    @Test
    fun `board arbitration help is read only and requires a current admin role and access in search too`() {
        controller.close()
        val plugin = paper.createSimplePlugin("BoardStaffGuide")
        controller = newController(plugin, ai = false)
        val hook = mockk<LuckPermsHook>()
        permissions = hook
        val groups = mutableSetOf("admin")
        every { hook.activeGroups(player) } returns groups
        every { hook.hasPermissionAt(player, any(), any(), any()) } returns false
        val access = player.addAttachment(plugin, "arc.admin", true)
        access.setPermission("arc.board", true)
        mockkStatic(BoardManager::class) {
            every { BoardManager.isAvailable() } returns true
            val realGateway = BukkitHelpCenterGateway()
            (HelpCenterFeature.BOARD in realGateway.features()) shouldBe true
            open(HelpCenterPage.ROOT)
            click("role_admin")
            body() shouldContain "/arc board disputes"
            body() shouldContain "Свой спор решать нельзя"
            screen.buttons shouldBe emptyList()
            click("back")
            click("search")
            click("search", "/arc board disputes")
            click("result_role_admin")
            body() shouldContain "Разделить сумму"
            body() shouldContain "Укажи причину"
            body() shouldContain "Деньги заморожены"
            click("back")
            access.setPermission("arc.admin", false)
            click("result_role_admin")
            body().contains("disputes") shouldBe false
            click("back")
            fun hidden() {
                click("search", "disputes")
                screen.buttons.none { it.id.value == "result_role_admin" } shouldBe true
            }
            hidden()
            access.setPermission("arc.admin", true)
            access.setPermission("arc.board", false)
            hidden()
            access.setPermission("arc.board", true)
            groups.clear()
            hidden()
            groups += "admin"
            every { BoardManager.isAvailable() } returns false
            (HelpCenterFeature.BOARD in realGateway.features()) shouldBe false
            hidden()
            executed shouldBe emptyList()
        }
    }

    @Test
    fun `drawer admin help requires the active command, admin role and permission in role and search`() {
        controller.close()
        val plugin = paper.createSimplePlugin("DrawerDebugGuide")
        controller = newController(plugin, ai = false)
        val hook = mockk<LuckPermsHook>()
        permissions = hook
        val groups = mutableSetOf("admin")
        every { hook.activeGroups(player) } returns groups
        every { hook.hasPermissionAt(player, any(), any(), any()) } returns false
        val grant = player.addAttachment(plugin, "arcdrawers.admin", true)
        val drawers = paper.createSimplePlugin("ArcDrawers")
        val command = PluginCommand::class.java.getDeclaredConstructor(String::class.java, Plugin::class.java)
            .apply { isAccessible = true }.newInstance("arcdrawers", drawers)
        command.setExecutor { _, _, _, _ -> error("Staff help is read-only") }
        paper.server.commandMap.register("arcdrawers", command)

        open(HelpCenterPage.ROOT)
        click("role_admin")
        body() shouldContain "/arcdrawers admin"
        click("back")
        click("search")
        click("search", "arcdrawers admin")
        click("result_role_admin")
        body() shouldContain "открытых окон склада"
        click("back")
        grant.setPermission("arcdrawers.admin", false)
        click("result_role_admin")
        body().contains("/arcdrawers admin") shouldBe false
        click("back")
        fun checkHidden() {
            click("search", "arcdrawers admin")
            screen.buttons.none { it.id.value == "result_role_admin" } shouldBe true
        }
        checkHidden()
        grant.setPermission("arcdrawers.admin", true)
        groups.clear()
        checkHidden()
        groups += "admin"
        paper.server.pluginManager.disablePlugin(drawers)
        checkHidden()
        executed shouldBe emptyList()
    }

    @Test
    fun `grave help requires the active command, admin role and permission in role and search`() {
        controller.close()
        val plugin = paper.createSimplePlugin("GravesGuide")
        controller = newController(plugin, ai = false)
        val hook = mockk<LuckPermsHook>()
        permissions = hook
        val groups = mutableSetOf("admin")
        every { hook.activeGroups(player) } returns groups
        every { hook.hasPermissionAt(player, any(), any(), any()) } returns false
        val grant = player.addAttachment(plugin, GRAVES_ADMIN_PERMISSION, true)
        mockkObject(GravesModule) {
            every { GravesModule.isAvailable() } returns true
            open(HelpCenterPage.ROOT)
            click("role_admin")
            body() shouldContain "/graves admin [сервер]"
            body() shouldContain "Забрать вещи нельзя."
            click("back")
            click("search")
            click("search", "/graves admin")
            click("result_role_admin")
            body() shouldContain "посмотреть содержимое или телепортироваться"
            click("back")

            grant.setPermission(GRAVES_ADMIN_PERMISSION, false)
            click("result_role_admin")
            body().contains("/graves admin") shouldBe false
            click("back")
            fun checkHidden() {
                click("search", "graves")
                screen.buttons.none { it.id.value == "result_role_admin" } shouldBe true
            }
            checkHidden()
            grant.setPermission(GRAVES_ADMIN_PERMISSION, true)
            groups.clear()
            checkHidden()
            groups += "admin"
            every { GravesModule.isAvailable() } returns false
            checkHidden()
            executed shouldBe emptyList()
        }
    }

    @Test
    fun `admin backpack help follows module and permission in role and search`() {
        controller.close()
        val plugin = paper.createSimplePlugin("BackpackGuide")
        controller = newController(plugin, ai = false)
        val hook = mockk<LuckPermsHook>()
        permissions = hook
        every { hook.activeGroups(player) } returns setOf("admin")
        every { hook.hasPermissionAt(player, any(), any(), any()) } returns false
        val grant = player.addAttachment(plugin, "arc.backpack.give", true)
        mockkObject(BackpacksModule) {
            every { BackpacksModule.isAvailable() } returns true
            open(HelpCenterPage.ROOT)
            click("role_admin")
            body() shouldContain "/arcbackpack admin"
            body() shouldContain "/arcbackpack give"
            body().contains("mimic") shouldBe false
            body().contains("/arcbackpack charm") shouldBe false
            body().contains("/arcbackpack module") shouldBe false
            click("back")
            click("search")
            click("search", "mimic")
            screen.buttons.none { it.id.value == "result_role_admin" } shouldBe true
            grant.setPermission("arc.admin", true)
            click("search", "mimic")
            click("result_role_admin")
            body() shouldContain "пустой рюкзак на 9 ячеек"
            body() shouldContain "/arcbackpack give mimic 6"
            body() shouldContain "/arcbackpack charm step"
            body() shouldContain "/arcbackpack module collector"
            body().contains("debug") shouldBe false
            click("back")
            grant.setPermission("arc.backpack.give", false)
            click("result_role_admin")
            body().contains("/arcbackpack give") shouldBe false
            body().contains("/arcbackpack charm") shouldBe false
            body().contains("/arcbackpack module") shouldBe false
            click("back")
            click("search", "mimic")
            screen.buttons.none { it.id.value == "result_role_admin" } shouldBe true
            grant.setPermission("arc.backpack.give", true)
            every { BackpacksModule.isAvailable() } returns false
            open(HelpCenterPage.ROOT)
            click("role_admin")
            body().contains("/arcbackpack") shouldBe false
            executed shouldBe emptyList()
        }
    }

    @Test
    fun `admin furniture instructions are searchable and require the catalog grant permission`() {
        controller.close()
        val plugin = paper.createSimplePlugin("WorkshopGuide")
        controller = newController(plugin, ai = false)
        val hook = mockk<LuckPermsHook>()
        permissions = hook
        every { hook.activeGroups(player) } returns setOf("admin")
        every { hook.hasPermissionAt(player, any(), any(), any()) } returns false
        val grant = player.addAttachment(plugin, "arc.items.catalog.give", true)
        grant.setPermission("arc.items.catalog.use", true)
        mockkObject(FurnitureRoot) {
            every { FurnitureRoot.canGive(player) } answers {
                player.hasPermission("arc.items.catalog.give") && player.hasPermission("arc.items.catalog.use")
            }
            open(HelpCenterPage.ROOT)
            click("role_admin")
            body() shouldContain "/arcfurniture admin"
            body() shouldContain "/arcfurnite"
            body() shouldContain "/arcfurniture catalog"
            body() shouldContain "Авторская мебель"
            body() shouldContain "/arcfurniture give guards"
            body() shouldContain "/arcfurniture give night_watch"
            body().contains("/arcfurniture bench") shouldBe false
            body().contains("debug") shouldBe false
            click("back")
            click("search")
            click("search", "guards")
            click("result_role_admin")
            body() shouldContain "ПКМ по чертежу"
            click("back")
            grant.setPermission("arc.items.catalog.use", false)
            click("result_role_admin")
            body().contains("/arcfurniture give") shouldBe false
            click("back")
            grant.setPermission("arc.items.catalog.use", true)
            grant.setPermission("arc.items.catalog.give", false)
            click("search", "guards")
            screen.buttons.none { it.id.value == "result_role_admin" } shouldBe true
            executed shouldBe emptyList()
        }
    }

    @Test
    fun `workbench instructions in admin help and search follow permission and book availability`() {
        controller.close()
        val plugin = paper.createSimplePlugin("WorkbenchGuide")
        controller = newController(plugin, ai = false)
        val hook = mockk<LuckPermsHook>()
        permissions = hook
        every { hook.activeGroups(player) } returns setOf("admin")
        every { hook.hasPermissionAt(player, any(), any(), any()) } returns false
        val grant = player.addAttachment(plugin, "arc.furniture.admin", true)
        mockkObject(ItemsCatalogModule) {
            every { ItemsCatalogModule.furnitureRecipesEnabled() } returns true
            open(HelpCenterPage.ROOT)
            click("role_admin")
            body() shouldContain "/arcfurniture bench"
            body().contains("/arcfurniture give") shouldBe false
            body().contains("Авторская мебель") shouldBe false
            click("back")
            click("search")
            click("search", "bench")
            click("result_role_admin")
            body() shouldContain "книгу верстака"
            screen.buttons shouldBe emptyList()
            click("back")
            grant.setPermission("arc.furniture.admin", false)
            click("result_role_admin")
            body().contains("/arcfurniture bench") shouldBe false
            click("back")
            click("search", "bench")
            screen.buttons.none { it.id.value == "result_role_admin" } shouldBe true
            grant.setPermission("arc.furniture.admin", true)
            every { ItemsCatalogModule.furnitureRecipesEnabled() } returns false
            open(HelpCenterPage.ROOT)
            click("role_admin")
            body().contains("/arcfurniture bench") shouldBe false
            executed shouldBe emptyList()
        }
    }

    @Test
    fun `item commands follow catalog issuance independently of furniture in admin help and search`() {
        val plugin = paper.createSimplePlugin("ItemsGuide")
        val hook = adminGuide(plugin)
        val grant = player.addAttachment(plugin, "arc.items.catalog.give", true)
        grant.setPermission("arc.items.catalog.use", true)
        mockkObject(ItemsRoot, FurnitureRoot) {
            every { ItemsRoot.canGive(player) } answers {
                player.hasPermission("arc.items.catalog.give") && player.hasPermission("arc.items.catalog.use")
            }
            every { FurnitureRoot.canGive(player) } returns false
            open(HelpCenterPage.ROOT)
            click("role_admin")
            body() shouldContain "/arcitems admin"
            body() shouldContain "/arcitems catalog"
            body() shouldContain "/arcitems rewards"
            body().contains("/arcfurniture give") shouldBe false
            click("back")
            click("search")
            click("search", "/arcitems")
            click("result_role_admin")
            body() shouldContain "/arcitems give <ID>"
            body() shouldContain "Получить предмет себе"
            body() shouldContain "полный ID"
            body().contains("debug") shouldBe false
            click("back")
            grant.setPermission("arc.items.catalog.use", false)
            click("result_role_admin")
            body().contains("/arcitems") shouldBe false
            click("back")
            grant.setPermission("arc.items.catalog.use", true)
            grant.setPermission("arc.items.catalog.give", false)
            click("search", "arcitems")
            screen.buttons.none { it.id.value == "result_role_admin" } shouldBe true
            grant.setPermission("arc.items.catalog.give", true)
            every { hook.activeGroups(player) } returns setOf("tester")
            click("search", "arcitems")
            screen.buttons.none { it.id.value.startsWith("result_role_") } shouldBe true
            executed shouldBe emptyList()
        }
    }

    @Test
    fun `travel anchor commands need the module and grant permission in admin help and search`() {
        val plugin = paper.createSimplePlugin("AnchorCommandsGuide")
        adminGuide(plugin)
        val grant = player.addAttachment(plugin, "arc.travelanchors.admin", true)
        mockkObject(TravelAnchorsModule, TravelAnchorSubCommand) {
            every { TravelAnchorSubCommand.permission } returns "arc.travelanchors.admin"
            every { TravelAnchorsModule.isEnabled } returns true
            open(HelpCenterPage.ROOT)
            click("role_admin")
            body() shouldContain "/arcanchors give"
            body() shouldContain "/arcanchors public Ник 2"
            body() shouldContain "/arcanchors staff"
            body() shouldContain "Без ника получишь один предмет себе"
            click("back")
            click("search")
            click("search", "/arcanchors")
            click("result_role_admin")
            body() shouldContain "Жезл перехода"
            click("back")
            grant.setPermission("arc.travelanchors.admin", false)
            click("result_role_admin")
            body().contains("/arcanchors") shouldBe false
            click("back")
            click("search", "arcanchors")
            screen.buttons.none { it.id.value == "result_role_admin" } shouldBe true
            grant.setPermission("arc.travelanchors.admin", true)
            every { TravelAnchorSubCommand.permission } returns "arc.anchor.special"
            click("search", "arcanchors")
            screen.buttons.none { it.id.value == "result_role_admin" } shouldBe true
            grant.setPermission("arc.anchor.special", true)
            every { TravelAnchorsModule.isEnabled } returns false
            click("search", "arcanchors")
            screen.buttons.none { it.id.value == "result_role_admin" } shouldBe true
            executed shouldBe emptyList()
        }
    }

    @Test
    fun `NPC cycles and chat follow their own providers and admin access in role and search`() {
        val plugin = paper.createSimplePlugin("NpcGuide")
        adminGuide(plugin)
        val grant = player.addAttachment(plugin, "arc.admin", true)
        var cycles = true
        var chat = false
        mockkObject(NpcRoot) {
            every { NpcRoot.canCycle(player) } answers { cycles && player.hasPermission("arc.admin") }
            every { NpcRoot.canChat(player) } answers { chat && player.hasPermission("arc.admin") }
            open(HelpCenterPage.ROOT)
            click("role_admin")
            body() shouldContain "/arcnpc cycle list"
            body() shouldContain "/arcnpc cycle status"
            body().contains("/arcnpc chat") shouldBe false
            click("back")
            click("search")
            click("search", "cycle")
            click("result_role_admin")
            body() shouldContain "/arcnpc cycle list"
            click("back")
            cycles = false
            chat = true
            click("result_role_admin")
            body().contains("/arcnpc cycle") shouldBe false
            body() shouldContain "/arcnpc chat start <роль>"
            body().contains("debug") shouldBe false
            click("back")
            click("search", "cycle")
            screen.buttons.none { it.id.value == "result_role_admin" } shouldBe true
            click("search", "arcnpc chat")
            click("result_role_admin")
            body() shouldContain "Подойди к жителю"
            click("back")
            cycles = true
            grant.setPermission("arc.admin", false)
            click("search", "arcnpc")
            screen.buttons.none { it.id.value == "result_role_admin" } shouldBe true
            executed shouldBe emptyList()
        }
    }

    @Test
    fun `blade test examples are read only and searchable only by admins with arc test`() {
        mockkObject(WeaponsRoot) {
            every { WeaponsRoot.canUse(player, BladeTestSubCommand) } answers { player.hasPermission("arc.test") }
            every { WeaponsRoot.canUse(player, StaffTestSubCommand) } answers { player.hasPermission("arc.staff.special") }
            val plugin = paper.createSimplePlugin("BladeTestGuide")
            val hook = adminGuide(plugin)
            val grant = player.addAttachment(plugin, "arc.test", true)
            val before = player.inventory.storageContents.toList()
            open(HelpCenterPage.ROOT)
            click("role_admin")
            body() shouldContain "пять мечей с приёмами"
            body() shouldContain "5 ячеек"
            body() shouldContain "/arcweapons blade all"
            body() shouldContain "/arcweapons blade dragon 60 [ник]"
            body() shouldContain "rift, phoenix, lotus, wolf, dragon"
            click("back")
            click("search")
            click("search", "arcweapons staff")
            screen.buttons.none { it.id.value == "result_role_admin" } shouldBe true
            grant.setPermission("arc.staff.special", true)
            click("search", "arcweapons staff")
            click("result_role_admin")
            screen.id shouldBe "help.role.admin"
            body() shouldContain "/arcweapons staff all [ник]"
            body() shouldContain "Без ника — себе, с ником — игроку онлайн."
            body().contains("debug") shouldBe false
            screen.buttons shouldBe emptyList()
            screen.body.forEach { row ->
                row.text.iterable(net.kyori.adventure.text.ComponentIteratorType.DEPTH_FIRST)
                    .none { it.clickEvent() != null } shouldBe true
            }
            click("back")
            grant.setPermission("arc.test", false)
            grant.setPermission("arc.staff.special", false)
            click("result_role_admin")
            body().contains("/arcweapons") shouldBe false
            click("back")
            click("search", "arcweapons")
            screen.buttons.none { it.id.value == "result_role_admin" } shouldBe true
            grant.setPermission("arc.test", true)
            every { hook.activeGroups(player) } returns setOf("tester")
            click("search", "arcweapons")
            screen.buttons.none { it.id.value.startsWith("result_role_") } shouldBe true
            executed shouldBe emptyList()
            player.inventory.storageContents.toList() shouldBe before
        }
    }

    @Test
    fun `search never lists someone else's role and rechecks access before opening a result`() {
        controller.close()
        val plugin = paper.createSimplePlugin("RoleSearch")
        controller = newController(plugin, ai = false)
        val hook = mockk<LuckPermsHook>()
        permissions = hook
        val groups = mutableSetOf("moderator")
        every { hook.activeGroups(player) } returns groups
        val grants = player.addAttachment(plugin, "litebans.history", true)
        open(HelpCenterPage.ROOT)
        plain(screen.buttons.first().label) shouldBe "Я Модер ›"
        click("search")
        click("search", "history")
        click("result_role_moderator")
        body().contains("/history Ник") shouldBe true
        body().contains("/ban Ник") shouldBe false
        screen.buttons shouldBe emptyList()
        click("back")
        screen.id shouldBe "help.search"
        grants.setPermission("litebans.history", false)
        click("result_role_moderator")
        body().contains("/history") shouldBe false
        click("back")
        groups.clear()
        click("search", "Я Модер")
        screen.buttons.none { it.id.value.startsWith("result_role_") } shouldBe true
        executed shouldBe emptyList()
        dialogCloses shouldBe 0
    }

    @Test
    fun `active graves are highlighted first and open own graves in both font modes`() {
        val plugin = paper.createSimplePlugin("GravesRoot")
        for ((index, font) in listOf("", "arc:dialog_ui").withIndex()) {
            controller.close()
            controller = newController(plugin, font)
            gravesCount = 2
            open(HelpCenterPage.ROOT)

            val graves = screen.buttons.first()
            assertEquals("graves", graves.id.value)
            val points = plain(graves.label).codePoints().toArray()
            val caption = points.filter { it < 0xF0000 }.map { it.toChar() }.joinToString("").trimEnd()
            assertEquals(if (font.isEmpty()) "Мои могилы: 2 ›" else "Мои могилы: 2", caption)
            assertEquals(font.isNotEmpty(), 0xF9030 in points)
            assertEquals(font.isNotEmpty(), 0xF906C in points)
            assertTrue(GsonComponentSerializer.gson().serialize(graves.label).contains("\"bold\":true"))
            assertEquals(166, graves.width)
            assertFalse(graves.closeDialogBeforeAction)
            val root = screen

            click("graves")

            assertEquals(index + 1, gravesOpenCalls)
            assertEquals(0, dialogCloses)
            assertTrue(executed.isEmpty())
            assertSame(root, screen)

            gravesCount = 0
            open(HelpCenterPage.ROOT)
            assertFalse(screen.buttons.any { it.id.value == "graves" })
            val remaining = root.buttons.drop(1).filterNot { it.id.value.startsWith("fill_end_") }
            assertEquals(remaining.map { it.id to it.width }, screen.buttons.map { it.id to it.width })

            gravesCount = 1
            open(HelpCenterPage.ROOT)
            assertEquals("graves", screen.buttons.first().id.value)
            assertTrue(plain(screen.buttons.first().label).contains("Мои могилы: 1"))
        }
    }

    @Test
    @Suppress("INVISIBLE_MEMBER", "INVISIBLE_REFERENCE") // Native history and one-use action keys.
    fun `placed backpack follows graves, refreshes stale coordinates and returns to the current root in both themes`() {
        val plugin = paper.createSimplePlugin("BackpackRoot")
        val profile = gateway.loadProfile(player, 3)
        player = spyk<Player>(player)
        every { player.isOnline } returns true
        every { player invokeNoArgs "closeDialog" } answers { dialogCloses++; Unit }
        every { gateway.loadProfile(player, any()) } returns profile
        val connection = mockk<PlayerGameConnection>()
        every { connection.player } returns player
        val mark = BackpackPlacement("survival", UUID(0, 3), "mine<red>_east", -274, 68, 634, 69, -90f)
        for (font in listOf("", "arc:dialog_ui")) {
            controller.close()
            val closesBeforeFlow = dialogCloses
            lateinit var actionKey: (PaperDialogActionId) -> String
            PaperDialogRuntime(plugin) { _, shown, session ->
                screen = shown
                actionKey = { session.key(it) }
            }.use { dialogs ->
                controller = newController(plugin, font, runtime = dialogs)
                val backpacks = BackpackScreens(mockk<BackpacksRuntime>(relaxed = true)) { viewer, child, reopen, dismiss ->
                    dialogs.openInFlow(viewer, child, reopen, dismiss)
                }
                var opens = 0
                every { gateway.openBackpack(player) } answers {
                    opens++
                    val ground = ItemStack(Material.PAPER).also(requireNotNull(groundPlacement)::mark)
                    backpacks.open(player, BackpackSlots(ground = ground))
                    true
                }
                fun press(id: String? = null) {
                    val button = if (id == null) requireNotNull(screen.exitButton) else screen.buttons.single { it.id.value == id }
                    button.closeDialogBeforeAction shouldBe false
                    val key = Key.key(actionKey(button.id))
                    dialogs.onCustomClick(mockk {
                        every { commonConnection } returns connection
                        every { identifier } returns key
                        every { dialogResponseView } returns null
                    })
                    paper.performTicks(2)
                }
                gravesCount = 1
                groundPlacement = mark
                dialogs.beginFlow(player)
                open(HelpCenterPage.ROOT)
                screen.buttons.take(3).map { it.id.value } shouldBe listOf("graves", "placed_backpack", "now")
                val button = screen.buttons[1]
                button.width shouldBe 166
                val points = plain(button.label).codePoints().toArray()
                (0xF9030 in points) shouldBe font.isNotEmpty()
                (0x10A01E in points) shouldBe font.isNotEmpty()
                plain(button.label) shouldContain "Рюкзак на земле"
                plain(button.tooltip) shouldBe "Сервер survival\nМир mine<red>_east\nКоординаты -274, 69, 634"
                groundPlacement = mark.copy(x = 75)
                press("placed_backpack")
                opens shouldBe 0
                plain(screen.buttons[1].tooltip) shouldContain "75, 69, 634"
                press("placed_backpack")
                screen.id shouldBe "backpacks.equipment"
                body() shouldContain "75, 69, 634"
                opens shouldBe 1
                gravesCount = 0
                press()
                screen.id shouldBe "help.root"
                screen.buttons.first().id.value shouldBe "placed_backpack"
                groundPlacement = null
                press("placed_backpack")
                screen.id shouldBe "help.root"
                screen.buttons.first().id.value shouldBe "now"
                screen.buttons.any { it.id.value == "placed_backpack" } shouldBe false
                opens shouldBe 1
                dialogCloses shouldBe closesBeforeFlow
            }
        }
    }

    @Test
    fun `root hides graves when there are none or their count is unavailable`() {
        open(HelpCenterPage.ROOT)
        assertFalse(screen.buttons.any { it.id.value == "graves" })

        gravesUnavailable = true
        open(HelpCenterPage.ROOT)

        assertFalse(screen.buttons.any { it.id.value == "graves" })
    }

    @Test
    fun `a grave module that becomes unavailable gives feedback without closing the main menu`() {
        gravesCount = 1
        open(HelpCenterPage.ROOT)
        val before = screenCount
        gravesCount = 0
        gravesOpenResult = false

        click("graves")

        gravesOpenCalls shouldBe 1
        screen.id shouldBe "help.root"
        screenCount shouldBe before + 1
        screen.buttons.none { it.id.value == "graves" } shouldBe true
        dialogCloses shouldBe 0
        plain(requireNotNull((player as PlayerMock).nextComponentMessage())) shouldContain "Могилы сейчас недоступны"
    }

    @Test
    fun `root failure opens one usable menu`() {
        val pending = CompletableFuture<HelpCenterProfile>()
        every { gateway.loadProfile(player, any()) } returns pending
        controller.open(player, HelpCenterPage.ROOT)
        assertEquals(0, screenCount)
        pending.completeExceptionally(IllegalStateException("profile unavailable"))
        paper.performTicks(2)
        assertEquals(1, screenCount)
        assertEquals("help.root", screen.id)
        assertTrue(body().contains("Часть профиля сейчас недоступна"))
        assertTrue(screen.buttons.any { it.id.value == "travel" })
    }

    @Test
    fun `root is a compact server router and help is a separate support hub`() {
        open(HelpCenterPage.ROOT)
        player.addAttachment(paper.createSimplePlugin("TeamsPermission"), "arcjustteams.use", true)
        player.addAttachment(paper.createSimplePlugin("MountsPermission"), "arc.mounts.use", true)
        open(HelpCenterPage.ROOT)
        assertEquals(3, screen.columns)
        assertTrue(screen.buttons.all { it.width == 166 })
        assertEquals(listOf("now", "highlights", "travel", "privat", "teams", "root_trade",
            "root_activities", "dungeons", "jobs", "rank", "quests", "skills",
            "help", "search", "settings", "contracts", "fill_end_0", "fill_end_1"), screen.buttons.map { it.id.value })
        assertTrue(body().contains("Viewer"))
        val dungeonTooltip = plain(screen.buttons.single { it.id.value == "dungeons" }.tooltip)
        assertTrue(dungeonTooltip.contains("Личное снаряжение, навыки и задания доступны на любом сервере"))
        assertFalse(dungeonTooltip.contains("журнал EliteMobs"))
        click("dungeons")
        assertEquals(1, dungeonOpenCalls)
        assertTrue(executed.isEmpty())
        assertFalse(screen.buttons.single { it.id.value == "quests" }.closeDialogBeforeAction)
        click("quests")
        assertEquals(listOf("quests"), executed)
        click("root_activities")
        assertEquals(1, screen.buttons.count { it.id.value == "command_dungeons" })
        assertFalse(screen.buttons.any { it.id.value.contains("dungeon_portals") })
        open(HelpCenterPage.HELP)
        assertEquals("help.help", screen.id)
        assertEquals(listOf("help_features", "help_commands", "help_recovery", "help_guide", "help_rules", "help_goals",
            "help_players", "help_requests", "help_context", "fill_end"), screen.buttons.map { it.id.value })
        click("help_guide")
        assertFalse(screen.buttons.any { it.id.value in setOf("vanilla", "mining", "biomes") })
        click("back")
        assertEquals("help.help", screen.id)
    }

    @Test
    fun `teams are discoverable and keep native navigation without inventory return`() {
        player.addAttachment(paper.createSimplePlugin("TeamsAllowed"), "arcjustteams.use", true)
        open(HelpCenterPage.ROOT)
        assertFalse(screen.buttons.single { it.id.value == "teams" }.closeDialogBeforeAction)
        click("teams")
        assertEquals(listOf("clans"), executed)
        open(HelpCenterPage.PLAYERS)
        assertFalse(screen.buttons.single { it.id.value == "command_teams" }.closeDialogBeforeAction)
        click("command_teams")
        assertEquals(listOf("clans", "clans"), executed)
        every { gateway.features() } returns HelpCenterFeature.entries.toSet() - HelpCenterFeature.TEAMS
        open(HelpCenterPage.ROOT)
        assertFalse(screen.buttons.any { it.id.value == "teams" })
        assertFalse(screen.buttons.any { it.id.value == "mounts" })
        assertEquals(15, screen.buttons.size)
        open(HelpCenterPage.PLAYERS)
        assertFalse(screen.buttons.any { it.id.value == "command_teams" })
    }

    @Test
    fun `rules stay in the native flow and search never executes a natural language request`() {
        searchCompletion = { _, _, _, _ -> CompletableFuture.completedFuture("[\"home-delete\",\"rules\"]") }
        controller.search(player, "удали мой дом и покажи правила")
        paper.performTicks(2)
        assertEquals("help.search", screen.id)
        assertEquals("удали мой дом и покажи правила", screen.inputs.single().initial)
        assertEquals(listOf("result_home_delete", "result_rules", "search", "search_catalog"), screen.buttons.map { it.id.value })
        assertTrue(executed.isEmpty())
        click("result_rules")
        assertEquals("help.rules", screen.id)
        assertTrue(body().contains("Честная игра"))
        assertTrue(body().contains("режим PvP"))
        assertFalse(body().contains("вне состояния войны"))
        assertTrue(screen.buttons.isEmpty())
        assertTrue(executed.isEmpty())
        open(HelpCenterPage.COMMANDS)
        click("search_catalog")
        click("category_start")
        assertFalse(screen.buttons.any { it.id.value.contains("tutorial") })
        click("guide_rules")
        assertFalse(screen.buttons.single { it.id.value == "guide_page_rules" }.closeDialogBeforeAction)
        click("guide_page_rules")
        assertEquals("help.rules", screen.id)
    }

    @Test
    fun `wardrobe entry and search follow the available sections without CosmeticsCore`() {
        controller.close()
        val plugin = paper.createSimplePlugin("WardrobeGuide")
        every { particleGateway.close() } returns Unit
        controller = newController(plugin, ai = false, cosmetics = CosmeticsCoreGateway(plugin))
        open(HelpCenterPage.ROOT)
        plain(screen.buttons.single { it.id.value == "cosmetics" }.tooltip) shouldContain "Сменить скин"
        click("cosmetics")
        screen.id shouldBe "help.cosmetics"
        screen.buttons.any { it.id.value == "effects" } shouldBe true
        screen.buttons.any { it.id.value == "retry" } shouldBe false

        controller.search(player, "гардероб")
        paper.performTicks(2)
        click("result_guide_particles")
        screen.id shouldBe "help.guide.particles"
        body() shouldContain "Готовые образы"
        body().contains("яче") shouldBe false
        click("guide_page_wardrobe")
        screen.id shouldBe "help.cosmetics"
        controller.search(player, "спутники")
        paper.performTicks(2)
        screen.buttons.any { it.id.value == "result_guide_particles" } shouldBe false
    }

    @Test
    fun `chat help explains one way visibility and mutual PvP protection for world ignore`() {
        controller.close()
        controller = newController(paper.createSimplePlugin("IgnoreGuide"), ai = false)
        ignores = TestIgnores(player)
        open(HelpCenterPage.COMMANDS)
        click("search_catalog")
        click("category_social")
        click("guide_messages")
        assertEquals("help.guide.messages", screen.id)
        listOf("Настройки → Общение → Игнор", "его сообщения", "ник в TAB", "самого игрока в мире",
            "Игрок по-прежнему видит вас", "Если один из вас скрыл другого в мире, PvP выключено в обе стороны",
            "Скрытие чата и ника в TAB на PvP не влияет", "/ignore Ник", "Повторите команду",
            "/ignore all скроет всех игроков и отключит PvP со всеми",
            "/ignorelist покажет, чьи сообщения вы скрыли")
            .forEach { body() shouldContain it }
        click("settings_ignore")
        assertEquals("help.settings.ignore", screen.id)
        click("back")
        assertEquals("help.guide.messages", screen.id)
        click("back")
        assertEquals("help.guides.social", screen.id)

        for (query in listOf("/ignore", "/ignorelist", "скрыть игрока")) {
            controller.search(player, query)
            paper.performTicks(2)
            click("result_guide_messages")
            assertEquals("help.guide.messages", screen.id)
            click("back")
            assertEquals(query, screen.inputs.single().initial)
        }
        ignores = null
        controller.search(player, "/ignorelist")
        paper.performTicks(2)
        assertFalse(screen.buttons.any { it.id.value == "result_guide_messages" })
        open(HelpCenterPage.FEATURES)
        click("category_social")
        click("guide_messages")
        assertFalse(body().contains("/ignore"))
        assertFalse(screen.buttons.any { it.id.value == "settings_ignore" })
        executed shouldBe emptyList()
    }

    @Test
    fun `ignore settings keep offline players, filter known names and restore the page after editing`() {
        val ignore = TestIgnores(player)
        ignores = ignore
        val roster = gateway.onlinePlayers() + HelpCenterPlayer(player.uniqueId, player.name)
        every { gateway.onlinePlayers() } returns roster
        open(HelpCenterPage.SETTINGS)
        click("settings_social")
        click("settings_ignore")
        screen.id shouldBe "help.settings.ignore"
        val first = screen.buttons.single { it.id.value == "ignore_player_0" }
        plain(first.label) shouldBe "QuietFox ›"
        plain(first.tooltip) shouldContain "не в сети"
        click("ignore_find", player.name)
        screen.buttons.none { it.id.value.startsWith("ignore_player_") } shouldBe true
        click("ignore_find", "quiet")
        click("ignore_player_0")
        screen.id shouldBe "help.settings.ignore.player"
        body() shouldContain "о входе и выходе"
        body() shouldContain "Игрок по-прежнему видит вас"
        body() shouldContain "Скрытие игрока в мире отключает PvP в обе стороны"
        body() shouldContain "Чат и TAB на PvP не влияют"
        fun label(id: String) = plain(screen.buttons.single { it.id.value == id }.label)
        label("ignore_chat") shouldBe "✔ Чат и личные сообщения"
        label("ignore_tab") shouldBe "○ Список игроков (TAB)"
        label("ignore_world") shouldBe "✔ Игрок в мире"
        click("ignore_world")
        ignore.rules[ignore.offline] shouldBe IgnoreOptions(chat = true)
        click("ignore_tab")
        ignore.rules[ignore.offline] shouldBe IgnoreOptions(chat = true, tab = true)
        click("ignore_chat")
        ignore.rules[ignore.offline] shouldBe IgnoreOptions(tab = true)
        click("back")
        screen.inputs.single().initial shouldBe "quiet"
        click("clear_filter")
        click("next")
        click("ignore_player_0")
        plain(screen.title) shouldContain "Player08"
        click("ignore_hide_all")
        ignore.rules[UUID(0, 8)] shouldBe IgnoreOptions.FULL
        click("ignore_reset")
        ignore.rules.keys shouldBe setOf(ignore.offline)
        click("back")
        body() shouldContain "Страница 2 из 4"
        click("ignore_find", "quiet")
        click("ignore_player_0")
        click("ignore_tab")
        screen.id shouldBe "help.settings.ignore"
        screen.inputs.single().initial shouldBe "quiet"
        screen.buttons.none { it.id.value.startsWith("ignore_player_") } shouldBe true
        ignore.rules shouldBe emptyMap()
        click("back")
        screen.id shouldBe "help.settings.section.social"
        executed shouldBe emptyList()
    }

    @Test
    @Suppress("INVISIBLE_MEMBER", "INVISIBLE_REFERENCE") // Core's headless presenter, with native history and real one-use keys.
    fun `native ignore toggles refresh in place and Back restores the filtered list exactly once`() {
        controller.close()
        val plugin = paper.createSimplePlugin("IgnoreHistory")
        player = spyk<Player>(player)
        every { player.isOnline } returns true
        every { player invokeNoArgs "closeDialog" } answers { dialogCloses++; Unit }
        every { gateway.settings(player) } returns HelpCenterSettingSnapshot(HelpCenterChatMode.LOCAL, false, true)
        val ignore = TestIgnores(player)
        ignores = ignore
        val connection = mockk<PlayerGameConnection>()
        every { connection.player } returns player
        lateinit var actionKey: (PaperDialogActionId) -> String
        PaperDialogRuntime(plugin) { _, shown, session ->
            screen = shown
            actionKey = { session.key(it) }
        }.use { dialogs ->
            controller = newController(plugin, runtime = dialogs)
            fun dispatch(id: String, input: String? = null) {
                val button = (screen.buttons + listOfNotNull(screen.exitButton)).single { it.id.value == id }
                button.closeDialogBeforeAction shouldBe false
                val key = Key.key(actionKey(button.id))
                val response = input?.let { value -> mockk<DialogResponseView> { every { getText(any()) } returns value } }
                dialogs.onCustomClick(mockk {
                    every { commonConnection } returns connection
                    every { identifier } returns key
                    every { dialogResponseView } returns response
                })
                paper.performTicks(2)
            }
            dialogs.beginFlow(player)
            open(HelpCenterPage.SETTINGS)
            dispatch("settings_social")
            dispatch("settings_ignore")
            dispatch("ignore_find", "quiet")
            dispatch("ignore_player_0")
            repeat(3) { dispatch("ignore_tab") }
            ignore.rules[ignore.offline] shouldBe IgnoreOptions.FULL
            dispatch("back")
            screen.id shouldBe "help.settings.ignore"
            screen.inputs.single().initial shouldBe "quiet"
            dispatch("back")
            screen.id shouldBe "help.settings.section.social"
            dispatch("back")
            screen.id shouldBe "help.category.settings"
            dialogCloses shouldBe 0
        }
    }

    @Test
    fun `ignore from a player card rechecks access, preserves other choices and removes only the all rule`() {
        val ignore = TestIgnores(player)
        ignores = ignore
        open(HelpCenterPage.PLAYERS)
        click("player_0")
        click("player_ignore")
        val target = UUID(0, 1)
        ignore.reject = true
        click("ignore_chat")
        body() shouldContain "Не удалось сохранить"
        ignore.rules.containsKey(target) shouldBe false
        ignore.reject = false
        ignore.rules[target] = IgnoreOptions(world = true)
        click("ignore_tab")
        val personal = IgnoreOptions(tab = true, world = true)
        ignore.rules[target] shouldBe personal
        ignore.rules[IGNORE_ALL] = IgnoreOptions.FULL
        click("ignore_chat")
        plain(screen.title) shouldContain "Все игроки"
        body() shouldContain "Они по-прежнему видят вас"
        body() shouldContain "PvP со всеми выключено в обе стороны"
        screen.buttons.map { it.id.value } shouldBe listOf("ignore_unblock_all")
        click("ignore_unblock_all")
        ignore.rules.containsKey(IGNORE_ALL) shouldBe false
        ignore.rules[target] shouldBe personal
        ignore.allowed = false
        click("ignore_reset")
        ignore.rules[target] shouldBe personal
        screen.id shouldBe "help.player"
        screen.buttons.none { it.id.value == "player_ignore" } shouldBe true
        open(HelpCenterPage.SETTINGS)
        click("settings_social")
        screen.buttons.none { it.id.value == "settings_ignore" } shouldBe true
        executed shouldBe emptyList()
    }

    @Test
    fun `join message instructions are first in menu search and readable without the rank`() {
        assertFalse(player.hasPermission("arc.join.message.gui"))
        var semanticCalls = 0
        searchCompletion = { _, _, _, _ ->
            semanticCalls++
            CompletableFuture.completedFuture("[]")
        }
        open(HelpCenterPage.ROOT)
        click("search")
        val query = "Сообщения  при входе"
        click("search", query)
        assertEquals("help.search", screen.id)
        assertEquals("result_guide_join_messages", screen.buttons.first().id.value)
        assertEquals(0, semanticCalls)
        click("result_guide_join_messages")
        assertEquals("help.guide.join-messages", screen.id)
        listOf("«Граф»", "«Князь»", "«Общение» → «Фразы входа»", "/arc joinmessage", "/arc quitmessage", "%player_name%", "Сохранить и включить")
            .forEach { assertTrue(body().contains(it), it) }
        assertTrue(executed.isEmpty())
        click("back")
        assertEquals(query, screen.inputs.single().initial)
    }

    @Test
    fun `direct farm and mount guides still work when their actions are unavailable`() {
        every { gateway.features() } returns emptySet()
        for ((label, topic) in mapOf("фермы" to "farms", "маунты" to "mounts")) {
            open(requireNotNull(HelpCenterPage.from(label)))
            assertEquals("help.guide.$topic", screen.id)
            assertFalse(screen.buttons.any { it.id.value == "command_$topic" })
        }
        assertTrue(executed.isEmpty())
    }

    @Test
    fun `enchantment hints use the public shortcut while the catalog keeps its checked route`() {
        val route = HelpCenterCommands.execute("arc help enchants")
        val entry = HelpCenterCommand("enchants", HelpCenterCategory.TECHNOLOGY, route, "", "", "")
        assertEquals(HelpCenterPage.ENCHANTMENTS, HelpCenterPage.from(entry.displayCommand))
        assertEquals("зачарования", entry.displayCommand)
        assertEquals(route, entry.command)
        assertEquals("skills", entry.copy(id = "skills", command = "skills").displayCommand)
    }

    @Test
    fun `highlight links and search preserve their origins and never dispatch a restricted command`() {
        controller.close()
        controller = newController(paper.createSimplePlugin("HighlightsSearch"), ai = false)
        every { gateway.features() } returns emptySet()
        assertEquals(HelpCenterPage.FEATURES, HelpCenterPage.from("features"))
        open(requireNotNull(HelpCenterPage.from("особенности")))
        assertTrue(screen.exitButton == null)
        assertEquals(2, screen.columns)
        assertEquals(List(8) { 149 }, screen.buttons.map { it.width })
        assertEquals(listOf("guide_anchors", "guide_backpack", "guide_drawers", "guide_farms", "guide_furniture", "guide_crops", "guide_fishing", "guide_pylon"),
            screen.buttons.map { it.id.value })
        every { gateway.canOpenFurnitureRecipes() } returns false
        for ((alias, topic) in mapOf("якоря" to "anchors", "рюкзаки" to "backpack", "шкафы" to "drawers",
            "диски" to "drawer-disks", "книги" to "build-books",
            "мебель" to "furniture", "огород" to "crops", "рыбалка" to "fishing")) {
            open(requireNotNull(HelpCenterPage.from(alias)))
            assertEquals("help.guide.$topic", screen.id)
            when (topic) {
                "anchors" -> {
                    listOf("Ежедневный тайник", "Недельная реликвия", "Кейс Мастера", "талисман", "в разных мирах", "Shift", "Лифт", "Направления", "По списку", "Только этот якорь")
                        .forEach { assertTrue(body().contains(it), it) }
                    assertFalse(body().contains("/arc anchor"))
                }
                "backpack" -> assertFalse(screen.buttons.any { it.id.value == "command_backpack" })
                "furniture" -> assertFalse(screen.buttons.any { it.id.value == "guide_furniture_recipes" })
                "drawers" -> {
                    assertTrue(body().contains("1, 2 и 4 отделения"))
                    click("guide_drawer_recipes")
                    assertTrue(body().contains("32 стопки"))
                    assertFalse(body().contains("10 рецептов"))
                    click("guide_drawer_disks")
                    assertEquals("help.guide.drawer-disks", screen.id)
                    click("back")
                    assertEquals("help.guide.drawer-recipes", screen.id)
                    click("back")
                    assertEquals("help.guide.drawers", screen.id)
                }
            }
            assertTrue(screen.exitButton == null)
            click("highlights")
            assertEquals("help.highlights", screen.id)
            click("back")
            assertEquals("help.guide.$topic", screen.id)
        }
        open(HelpCenterPage.FEATURES)
        click("highlights")
        click("back")
        assertEquals("help.catalog", screen.id)
        for ((query, id) in mapOf("особенности сервера" to "highlights", "путевые камни" to "guide_anchors")) {
            controller.search(player, query)
            paper.performTicks(2)
            click("result_$id")
            assertEquals(if (id == "highlights") "help.highlights" else "help.guide.anchors", screen.id)
            click("back")
            assertEquals(query, screen.inputs.single().initial)
        }
        assertTrue(executed.isEmpty())
    }

    @Test
    fun `Pylon is a native highlight and a searchable guide even without the optional plugins`() {
        controller.close()
        controller = newController(paper.createSimplePlugin("PylonRoutes"), ai = false)
        for (alias in listOf("завод", "пилон", "PYLON", "исследования", "rebar", "Исследования Pylon")) {
            open(requireNotNull(HelpCenterPage.from(alias)))
            screen.id shouldBe "help.pylon"
            screen.exitButton shouldBe null
            assertTrue(body().contains("Survival"))
        }
        open(HelpCenterPage.ROOT)
        click("highlights")
        click("guide_pylon")
        screen.id shouldBe "help.pylon"
        screen.buttons shouldBe emptyList()
        click("back")
        screen.id shouldBe "help.highlights"
        click("back")
        screen.id shouldBe "help.root"
        for (term in listOf("Завод", "Исследования Pylon", "пилон", "лупа", "Pylon", "loupe")) {
            controller.search(player, term)
            paper.performTicks(2)
            click("result_pylon")
            screen.id shouldBe "help.pylon"
            click("back")
            screen.inputs.single().initial shouldBe term
        }
        executed.isEmpty() shouldBe true
    }

    @Test
    fun `garden routes follow the world and preserve the guide on inventory close and back`() {
        val home = gateway.context(player)
        every { gateway.context(player) } returns home.copy(server = "spawn", world = "rc_origin_spawn")
        open(HelpCenterPage.ROOT)
        click("highlights")
        click("guide_crops")
        screen.buttons.map { it.id.value } shouldBe listOf(
            "guide_farming_shop", "guide_page_rtp", "guide_mateo_orders", "guide_crop_breeding",
        )
        assertFalse(body().contains("/огород") || body().contains("/garden"))
        listOf("семена томата", "лейк", "ПКМ — пустой рукой сорвать плод", "ЛКМ — удалить",
            "Урожай с грядок", "Свежие яблоки", "Матео", "Закройте окно", "Забрать всё")
            .forEach { body() shouldContain it }
        click("guide_crop_breeding")
        screen.id shouldBe "help.guide.crop-breeding"
        listOf("Клубника, голубика и вишня", "Садовой книге", "ПКМ кисточкой", "ПКМ секатором", "на аукционе")
            .forEach { body() shouldContain it }
        screen.buttons shouldBe emptyList()
        click("back")
        screen.id shouldBe "help.guide.crops"
        click("guide_page_rtp")
        click("rtp_biomes")
        click("back")
        screen.id shouldBe "help.travel.rtp"
        click("back")
        screen.id shouldBe "help.guide.crops"
        click("guide_farming_shop")
        executed shouldBe listOf("shop Farming")
        val beforeClose = screenCount
        player.closeInventory()
        paper.performTicks(2)
        screenCount shouldBe beforeClose + 1
        screen.id shouldBe "help.guide.crops"
        screen.buttons.last().closeDialogBeforeAction shouldBe false
        click("guide_mateo_orders")
        executed.last() shouldBe "arc contracts open food_orders"

        every { gateway.canOpenGardenBook(player) } returns true
        for (world in listOf("vanilla", "survival")) {
            every { gateway.context(player) } returns home.copy(world = world)
            open(HelpCenterPage.FEATURES)
            click("category_activities")
            click("guide_crops")
            screen.buttons.map { it.id.value } shouldBe listOf(
                "guide_garden_book", "guide_farming_shop", "command_spawn", "guide_mateo_orders", "guide_crop_breeding",
            )
            click("guide_crop_breeding")
            screen.buttons.map { it.id.value } shouldBe listOf("guide_garden_book")
            click("back")
            screen.id shouldBe "help.guide.crops"
            click("back")
            click("guide_fishing")
            screen.buttons.map { it.id.value } shouldBe listOf("command_spawn")
            click("command_spawn")
            executed.last() shouldBe "spawn"
        }
    }

    @Test
    fun `fishing rechecks access and offers only relevant actions when an atlas cannot open`() {
        val access = BukkitHelpCenterGateway()
        every { gateway.canOpenFishingAtlas(player) } answers { access.canOpenFishingAtlas(player) }
        open(HelpCenterPage.ROOT)
        click("highlights")
        plain(screen.buttons.single { it.id.value == "guide_fishing" }.tooltip) shouldBe "/рыбалка"
        click("guide_fishing")
        screen.id shouldBe "help.guide.fishing"
        body() shouldContain "Сейчас атлас недоступен."
        body().contains("/fish text") shouldBe false
        screen.buttons.map { it.id.value } shouldBe listOf("command_spawn")
        val provider = paper.createSimplePlugin("ArcFishing")
        registerFishingCommand(provider)
        val permission = player.addAttachment(provider)
        permission.setPermission("arcfishing.use", true)
        click("back")
        screen.id shouldBe "help.highlights"
        plain(screen.buttons.single { it.id.value == "guide_fishing" }.tooltip) shouldContain "/fish"
        permission.setPermission("arcfishing.use", false)
        val home = gateway.context(player)
        every { gateway.context(player) } returns home.copy(server = "spawn", world = "rc_origin_spawn")
        click("guide_fishing")
        screen.id shouldBe "help.guide.fishing"
        screen.buttons shouldBe emptyList()
        executed shouldBe emptyList()
        permission.setPermission("arcfishing.use", true)
        click("back")
        every { gateway.execute(player, "arcfishing:arcfishing") } returns false andThen true
        click("guide_fishing")
        screen.buttons.map { it.id.value } shouldBe listOf("guide_fishing_atlas")
        click("guide_fishing_atlas")
        verify(exactly = 2) { gateway.execute(player, "arcfishing:arcfishing") }
        dialogCloses shouldBe 0
    }

    private fun registerFishingCommand(provider: Plugin): PluginCommand {
        val command = PluginCommand::class.java.getDeclaredConstructor(String::class.java, Plugin::class.java)
            .apply { isAccessible = true }.newInstance("arcfishing", provider)
        command.setAliases(listOf("fish"))
        paper.server.commandMap.register("arcfishing", command)
        return command
    }

    @Test
    @Suppress("INVISIBLE_MEMBER", "INVISIBLE_REFERENCE") // Two native runtimes share the actual visit history.
    fun `fishing opens the atlas in one native click and Back restores highlights or the exact search`() {
        controller.close()
        val plugin = paper.createSimplePlugin("FishingMenu")
        val provider = paper.createSimplePlugin("ArcFishing")
        val access = BukkitHelpCenterGateway()
        val profile = gateway.loadProfile(player, 3)
        player = spyk<Player>(player)
        every { player.isOnline } returns true
        every { player invokeNoArgs "closeDialog" } answers { dialogCloses++; Unit }
        every { gateway.loadProfile(player, any()) } returns profile
        every { gateway.canOpenFishingAtlas(player) } answers { access.canOpenFishingAtlas(player) }
        every { gateway.execute(player, any()) } answers { access.execute(player, secondArg()) }
        player.addAttachment(provider, "arcfishing.use", true)
        val connection = mockk<PlayerGameConnection>()
        every { connection.player } returns player
        lateinit var actionKey: (PaperDialogActionId) -> String
        fun runtime(owner: Plugin) = PaperDialogRuntime(owner) { _, shown, session ->
            screen = shown
            actionKey = { session.key(it) }
        }
        runtime(plugin).use { dialogs ->
            runtime(provider).use { atlas ->
                controller = newController(plugin, ai = false, runtime = dialogs)
                registerFishingCommand(provider).setExecutor { sender, _, _, _ ->
                    sender shouldBe player
                    atlas.openRoot(player, PaperDialogScreen(id = "fishing.atlas", title = Component.text("Атлас рыбака"),
                        buttons = emptyList()))
                    true
                }
                fun press(id: String? = null, input: String? = null) {
                    val button = if (id == null) requireNotNull(screen.exitButton) else screen.buttons.single { it.id.value == id }
                    button.closeDialogBeforeAction shouldBe false
                    val key = Key.key(actionKey(button.id))
                    val response = input?.let { value -> mockk<DialogResponseView> { every { getText(any()) } returns value } }
                    val owner = if (screen.id == "fishing.atlas") atlas else dialogs
                    owner.onCustomClick(mockk {
                        every { commonConnection } returns connection
                        every { identifier } returns key
                        every { dialogResponseView } returns response
                    })
                    if (id == "guide_fishing" || id == "result_guide_fishing") screen.id shouldBe "fishing.atlas"
                    paper.performTicks(2)
                }
                dialogs.beginFlow(player)
                open(HelpCenterPage.ROOT)
                press("highlights")
                repeat(3) {
                    press("guide_fishing")
                    press()
                    screen.id shouldBe "help.highlights"
                }
                press()
                screen.id shouldBe "help.root"
                press("search")
                press("search", "рыба-свинья")
                press("result_guide_fishing")
                press()
                screen.id shouldBe "help.search"
                screen.inputs.single().initial shouldBe "рыба-свинья"
                dialogs.beginFlow(player)
                open(HelpCenterPage.FEATURES)
                press("category_activities")
                press("guide_fishing")
                press()
                screen.id shouldBe "help.guides.activities"
                dialogs.beginFlow(player)
                open(requireNotNull(HelpCenterPage.from("рыбалка")))
                screen.id shouldBe "fishing.atlas"
                verify(exactly = 6) { gateway.execute(player, "arcfishing:arcfishing") }
                dialogCloses shouldBe 0
                press()
                dialogCloses shouldBe 1
            }
        }
    }

    @Test
    fun `garden book opens directly from highlights and a stale shortcut refreshes the article`() {
        every { gateway.canOpenGardenBook(player) } returns true
        open(HelpCenterPage.ROOT)
        click("highlights")
        click("guide_crops")
        val book = screen.buttons.first()
        book.id.value shouldBe "guide_garden_book"
        plain(book.label) shouldBe "Садовая книга ›"
        plain(book.tooltip) shouldContain "/огород"
        plain(book.tooltip) shouldContain "/garden"
        book.closeDialogBeforeAction shouldBe false
        click("guide_garden_book")
        executed shouldBe listOf("garden")
        dialogCloses shouldBe 0

        open(HelpCenterPage.HIGHLIGHTS)
        click("guide_crops")
        every { gateway.canOpenGardenBook(player) } returns false
        click("guide_garden_book")
        executed shouldBe listOf("garden")
        screen.id shouldBe "help.guide.crops"
        screen.buttons.none { it.id.value == "guide_garden_book" } shouldBe true
        click("back")
        screen.id shouldBe "help.highlights"
    }

    @Test
    fun `harvest search and trade links stay readable if providers disappear`() {
        controller.close()
        controller = newController(paper.createSimplePlugin("HarvestSearch"), ai = false)
        for ((query, topic) in listOf("рыбалка" to "fishing", "куда продать рыбу" to "fishing", "поклёвка" to "fishing",
            "атлас рыбака" to "fishing", "рыба-свинья" to "fishing",
            "огород" to "crops", "семена томата" to "crops", "лейка" to "crops", "урожай с грядок" to "crops",
            "садоводство" to "crops", "садовая книга" to "crops", "клубника" to "crops", "голубика" to "crops",
            "вишня" to "crops", "кисточка для опыления" to "crop-breeding", "секатор" to "crop-breeding",
            "как вывести сорт" to "crop-breeding", "сеть и воронки" to "drawer-network")) {
            controller.search(player, query)
            paper.performTicks(2)
            val result = "result_guide_${topic.replace('-', '_')}"
            screen.buttons.first().id.value shouldBe result
            click(result)
            screen.id shouldBe "help.guide.$topic"
            click("back")
            screen.inputs.single().initial shouldBe query
        }
        open(HelpCenterPage.FEATURES)
        click("category_trade")
        click("guide_resource_contracts")
        screen.buttons.first().id.value shouldBe "command_contracts_inventory"
        listOf("Что я могу продать?", "На спавн", "Показать путь", "У аукциона", "Сдать ресурсы", "Положить всё подходящее",
            "Сдать продукты", "у Григория", "Продать ресурсы", "у Макара", "Сдать материалы", "Мила в кузнице", "незерит положите сами",
            "выручку", "продадутся только вещи справа", "Забрать всё").forEach { body() shouldContain it }
        assertFalse(body().contains("«Продать»"))
        body() shouldContain "Урожай с грядок"
        body() shouldContain "Свежие яблоки"
        body() shouldContain "Улов со спавна"
        click("guide_fishing")
        screen.buttons.map { it.id.value } shouldBe listOf("command_spawn")
        click("back")
        screen.id shouldBe "help.guide.resource-contracts"
        click("guide_crops")
        every { gateway.features() } returns emptySet()
        click("guide_mateo_orders")
        screen.buttons.any { it.id.value == "guide_mateo_orders" } shouldBe false
        every { gateway.canOpenFarmingShop(player) } returns false
        click("guide_farming_shop")
        screen.buttons.map { it.id.value } shouldBe listOf("command_spawn", "guide_crop_breeding")
        click("back")
        screen.id shouldBe "help.guide.resource-contracts"
        executed.isEmpty() shouldBe true
    }

    @Test
    fun `furniture recipes return to the loom guide and retain the original search or highlights`() {
        controller.close()
        controller = newController(paper.createSimplePlugin("FurnitureGuide"), ai = false)
        val back = io.mockk.slot<() -> Unit>()
        every { gateway.openFurnitureRecipes(player, capture(back)) } returns Unit
        open(HelpCenterPage.ROOT)
        click("highlights")
        screen.body shouldBe emptyList()
        click("guide_furniture")
        assertEquals("help.guide.furniture", screen.id)
        fun includes(vararg parts: String) {
            val article = body()
            assertFalse(article.contains('<'))
            parts.forEach { assertTrue(article.contains(it), it) }
        }
        includes("220 чертежей", "ПКМ по Макару", "где можно строить",
            "сплошной пол 3×2", "три блока воздуха", "ПКМ сверху по центру ближнего ряда",
            "ПКМ — открыть книгу на основании", "«Сад» → «Бамбук в дубовом кашпо» → ЛКМ",
            "ЛКМ или ПКМ по золотой метке", "бегунок между скобками", "затяните зажим",
            "Shift + ПКМ — отменить сборку", "чтобы забрать", "Бамбук в дубовом кашпо", "5 дубовых досок",
            "Купите сборочный верстак", "В творческом режиме без сырья")
        assertFalse(body().contains("с красителем или осколком в руке"))
        fun chapter(id: String, vararg parts: String) {
            val parent = screen.id
            click("guide_furniture_$id")
            assertEquals("help.guide.furniture-$id", screen.id)
            includes(*parts)
            click("back")
            assertEquals(parent, screen.id)
        }
        chapter("levels", "10 уровней", "1 очко опыта", "за мебель — 2", "Отмена и бонусные изделия",
            "+10%", "+15%", "+50%", "Доли копятся отдельно", "Прогресс виден на активной вкладке",
            "Чайный комод", "Шкаф травника", "Архивариум", "Книжный шкаф с витражом",
            "Патефон и астрономические часы", "Шкаф-реликварий и концертный орган", "Трон регента")
        chapter("home", "3×1×4", "5×1×4", "личный ящик на 27 мест", "У трона ящик спереди",
            "Пустой рукой", "ПКМ — по императору, чтобы сесть", "Shift — встать", "Shift + ПКМ — нажать на основание",
            "первую подписанную книгу", "время мира", "мелодию", "первую пластинку", "остановит музыку", "сломайте основание")
        chapter("parts", "ПКМ — станок", "Начать ткачество", "ЛКМ — сменить станок в рецепте",
            "24 нити", "2 красителя", "2 осколка аметиста", "16 дубовых досок", "2 палки",
            "4 железных", "2 медных слитка", "Настольный", "нить со штырьков на вал", "челнок", "планка",
            "педали по очереди", "шнур", "перфокарта и колесо", "ведите рубанок", "маховик")
        click("guide_furniture_workshop")
        assertEquals("help.guide.furniture-workshop", screen.id)
        includes("Shift + ПКМ — личный ящик", "Осмотр и отзывы", "Shift вернёт к отзывам", "доска идей")
        chapter("studio", "ПКМ по шести золотым меткам", "Гильдии работ", "8 комков глины")
        chapter("play", "бильярд", "Слева тайный проход", "5×2", "океанариум")
        click("back")
        assertEquals("help.guide.furniture", screen.id)
        assertEquals("Рецепты мебели ›", plain(screen.buttons.first().label))
        assertFalse(screen.buttons.first().closeDialogBeforeAction)
        click("guide_furniture_recipes")
        back.captured()
        assertEquals("help.guide.furniture", screen.id)
        click("back")
        assertEquals("help.highlights", screen.id)

        val queries = listOf("мебель", "мебель и ткани", "рецепты мебели", "ткацкий станок", "настольный станок",
            "широкий станок", "жаккардовый станок", "столярный станок", "винтовой пресс", "мебельный щит",
            "мебельная петля", "ткань", "как поставить станок", "сборочный верстак", "сборка мебели",
            "собрать мебель", "как сделать мебель", "мебельное дело", "чертежи мебели",
            "чайный комод", "шкаф травника", "архивариум", "тумба с патефоном", "шкаф-реликварий",
            "трон регента", "патефон", "как сесть на трон",
            "уровень мебельного дела", "опыт мебельного дела", "торговец станками", "Макар")
        for (query in queries) {
            controller.search(player, query)
            paper.performTicks(2)
            val expected = if (query == "мебельное дело") "result_guide_furniture_levels" else "result_guide_furniture"
            assertEquals(expected, screen.buttons.first().id.value, query)
        }
        click("result_guide_furniture")
        click("guide_furniture_recipes")
        back.captured()
        every { gateway.canOpenFurnitureRecipes() } returns false
        click("guide_furniture_recipes")
        verify(exactly = 2) { gateway.openFurnitureRecipes(player, any()) }
        assertFalse(screen.buttons.any { it.id.value == "guide_furniture_recipes" })
        click("back")
        assertEquals("Макар", screen.inputs.single().initial)
        assertTrue(executed.isEmpty())
    }

    @Test
    fun `backpack search opens the guide with its recipe and controls`() {
        controller.close()
        controller = newController(paper.createSimplePlugin("BackpackGuideSearch"), ai = false)
        every { gateway.features() } returns setOf(HelpCenterFeature.BACKPACKS)
        fun checkModules() {
            assertEquals("help.guide.backpack-modules", screen.id)
            listOf("«Настройки»", "Чармы", "Улучшения", "3 разных чарма", "4 разных модуля", "/backpack",
                "пока рюкзак надет", "Автосбор", "Уплотнитель", "Строитель", "Разгрузчик", "останется на земле")
                .forEach { assertTrue(body().contains(it), it) }
        }
        for (query in listOf("рюкзак", "как скрафтить рюкзак", "как открыть рюкзак")) {
            controller.search(player, query)
            paper.performTicks(2)
            assertEquals("help.search", screen.id)
            assertEquals("result_guide_backpack", screen.buttons.first().id.value, query)
            assertFalse(screen.buttons.any { it.id.value == "result_backpack" })
            click("result_guide_backpack")
            assertEquals("help.guide.backpack", screen.id)
            listOf("Сделайте рюкзак I уровня", "Shift + ПКМ — поставить на блок сверху",
                "Shift + ПКМ — надеть рюкзак с земли", "ЛКМ — открыть настройки", "мир и координаты",
                "бесплатно сменить облик", "«Настройках» → «Управление»", "108 ячеек", "После 54", "/backpack",
                "Shift ×2 → ЛКМ — открыть надетый рюкзак.",
                "Пустой рукой поставите надетый рюкзак")
                .forEach { assertTrue(body().contains(it), it) }
            assertFalse(body().contains("меню снаряжения"))
            assertFalse(body().contains("/arc backpack"))
            val parts = screen.body.single().text.iterable(net.kyori.adventure.text.ComponentIteratorType.DEPTH_FIRST)
            assertTrue(parts.any { it.color()?.value() == 0x85dfc4 && plain(it).startsWith("Shift + ПКМ") })
            assertTrue(parts.any { it.color()?.value() == 0xf4bd6a && plain(it) == "I уровня" })
            assertEquals(listOf("backpack_recipes", "command_backpack", "guide_backpack_modules"), screen.buttons.map { it.id.value })
            click("guide_backpack_modules")
            checkModules()
            click("back")
            assertEquals("help.guide.backpack", screen.id)
            click("back")
            assertEquals(query, screen.inputs.single().initial)
        }
        for (query in listOf("чармы", "автосбор рюкзака", "уплотнитель", "разгрузчик")) {
            controller.search(player, query)
            paper.performTicks(2)
            assertEquals("result_guide_backpack_modules", screen.buttons.first().id.value, query)
            click("result_guide_backpack_modules")
            checkModules()
            click("back")
            assertEquals(query, screen.inputs.single().initial)
        }
        assertTrue(executed.isEmpty())
    }

    @Test
    fun `drawer guides open from common storage and crafting searches`() {
        controller.close()
        controller = newController(paper.createSimplePlugin("DrawerGuideSearch"), ai = false)
        open(HelpCenterPage.ROOT)
        click("search")
        val accents = mapOf(
            "drawers" to ("ПКМ" to 0x85dfc4),
            "drawer-recipes" to ("32 стопки" to 0xf4bd6a),
            "drawer-controller" to ("45 видов" to 0xf4bd6a),
            "drawer-disks" to ("64 стопки" to 0xf4bd6a),
            "drawer-upgrades" to ("Уничтожает излишки" to 0xff6b61),
        )
        for ((query, topic) in listOf(
            "Шкафы" to "drawers", "шкафы для хранения" to "drawers", "шкаф" to "drawers", "бочка" to "drawers", "ящик" to "drawers",
            "крафт" to "drawer-recipes", "как скрафтить бочку" to "drawer-recipes",
            "контроллер" to "drawer-controller", "общий склад" to "drawer-controller",
            "дисковая стойка" to "drawer-disks", "диск хранения" to "drawer-disks",
            "как скрафтить диск" to "drawer-disks", "взять половину" to "drawer-controller",
            "сложить похожее" to "drawer-controller", "утилизация" to "drawer-upgrades",
        )) {
            click("search", query)
            val result = "result_guide_${topic.replace('-', '_')}"
            assertTrue(screen.buttons.any { it.id.value == result }, query)
            click(result)
            assertEquals("help.guide.$topic", screen.id)
            assertFalse(body().contains("<color:"), topic)
            if (topic == "drawers") {
                assertTrue(body().contains("В креативе достаточно одного нажатия."))
                assertTrue(body().contains("ПКМ ×2 — положить все такие вещи"))
                assertTrue(screen.buttons.any { it.id.value == "drawers_recipes" })
                assertTrue(body().contains("ЛКМ — взять предмет.\nShift + ЛКМ — взять стопку."))
            }
            if (topic == "drawer-controller") {
                assertTrue(body().contains("ПКМ — открыть склад с фасада печи"))
                assertTrue(body().contains("Shift + ПКМ — положить стопку из руки"))
                assertTrue(body().contains("ЛКМ — взять или положить стопку."))
                assertTrue(body().contains("ПКМ — взять половину или положить 1 предмет."))
                assertTrue(body().contains("Shift + ЛКМ / ПКМ — перенести стопку."))
                assertTrue(body().contains("перетащить в пустые ячейки сверху"))
                assertTrue(body().contains("Поиск по складу"))
                assertTrue(screen.buttons.any { it.id.value == "controller_recipes" })
                assertTrue(body().contains("из 27 ячеек только по образцам"))
                assertTrue(body().contains("Сложить похожее"))
                assertFalse(body().contains("Двойной ПКМ"))
                click("guide_drawer_network")
                assertEquals("help.guide.drawer-network", screen.id)
                listOf("Только вы увидите контур", "На лицевой панели видно, сколько ячеек занято", "12 шагов", "Для выгрузки")
                    .forEach { body() shouldContain it }
                val spans = screen.body.single().text.iterable(net.kyori.adventure.text.ComponentIteratorType.DEPTH_FIRST)
                assertTrue(spans.any { it.color()?.value() == 0xf4bd6a && plain(it).contains("12 шагов") })
                click("guide_drawer_recipes")
                assertEquals("help.guide.drawer-recipes", screen.id)
                click("back")
                assertEquals("help.guide.drawer-network", screen.id)
                click("back")
                assertEquals("help.guide.drawer-controller", screen.id)
            }
            if (topic == "drawer-disks") {
                for (detail in listOf(
                    "9 гнёзд", "16 ячеек по 64 стопки",
                    "несколько ячеек", "мешки с вещами", "выньте все диски", "Вещи останутся на дисках",
                )) assertTrue(body().contains(detail), detail)
                assertTrue(screen.buttons.any { it.id.value == "guide_drawer_controller" })
            }
            val (label, color) = accents.getValue(topic)
            val components = screen.body.single().text.iterable(net.kyori.adventure.text.ComponentIteratorType.DEPTH_FIRST)
            assertTrue(components.any { it.color()?.value() == color && plain(it).contains(label) }, topic)
            click("back")
            assertEquals(query, screen.inputs.single().initial)
        }
    }

    @Test
    fun `local guides remain readable without local providers and never execute a search phrase`() {
        controller.close()
        controller = newController(paper.createSimplePlugin("LocalFeatureGuides"), ai = false)
        searchCompletion = { _, _, _, _ -> error("Local guide search must not contact AI") }
        every { gateway.features() } returns emptySet()
        for ((query, id) in listOf("заработок" to "earning", "деньги" to "money",
            "быстрая продажа" to "resource-contracts", "подработки" to "odd-jobs",
            "/sell" to "resource-contracts", "автопродажа" to "resource-contracts",
            "сообщение при выходе" to "join-messages", "приветствие в чате" to "join-messages",
            "сообшения при входе" to "join-messages")) {
            controller.search(player, query)
            paper.performTicks(2)
            assertTrue(screen.buttons.any { it.id.value == "result_guide_${id.replace('-', '_')}" }, query)
            assertEquals(query, screen.inputs.single().initial)
            click("result_guide_${id.replace('-', '_')}")
            assertEquals("help.guide.$id", screen.id)
            assertTrue(body().length > 100)
            assertTrue(executed.isEmpty())
            assertFalse(screen.buttons.any { it.id.value == "command_jobs" })
            click("back")
            assertEquals("help.search", screen.id)
            assertEquals(query, screen.inputs.single().initial)
        }
    }

    @Test
    fun `casino guide rechecks the same destination as the public warp`() {
        controller.search(player, "казино")
        paper.performTicks(2)
        click("result_guide_casino")
        screen.id shouldBe "help.guide.casino"
        body() shouldContain "На первом этаже слева от входа — слоты, справа — бильярд"
        body() shouldContain "Покерные столы — на втором этаже слева"
        every { gateway.serverWarps(player) } returns emptyList()
        click("place_casino")
        verify(exactly = 0) { gateway.travelTo(any(), any()) }
        screen.buttons.none { it.id.value == "place_casino" } shouldBe true
        every { gateway.serverWarps(player) } returns ServerWarp.entries
        controller.search(player, "казино")
        paper.performTicks(2)
        click("result_guide_casino")
        click("place_casino")
        verify(exactly = 1) { gateway.travelTo(player, ServerWarp.CASINO) }
        executed shouldBe emptyList()
    }

    @Test
    fun `guide actions recheck permissions`() {
        val access = player.addAttachment(paper.createSimplePlugin("GuideActionAccess"), "arcecojobs.use", true)
        open(HelpCenterPage.FEATURES)
        click("category_trade")
        click("guide_jobs")
        assertTrue(screen.buttons.any { it.id.value == "command_jobs" })
        access.setPermission("arcecojobs.use", false)
        click("command_jobs")
        assertTrue(executed.isEmpty())
    }

    @Test
    fun `guide category pagination retains every topic and its return page`() {
        open(HelpCenterPage.FEATURES)
        click("category_technology")
        val firstPage = screen.buttons.map { it.id.value }.filter { it.startsWith("guide_") && it != "guide_next" }
        click("guide_next")
        val secondPage = screen.buttons.map { it.id.value }.filter { it.startsWith("guide_") && it != "guide_previous" }
        (firstPage + secondPage).toSet() shouldBe HelpCenterGuideCatalog.topics
            .filter { it.category == HelpCenterCategory.TECHNOLOGY }.map { "guide_${it.id.replace('-', '_')}" }.toSet()
        click("guide_mounts")
        click("back")
        screen.id shouldBe "help.guides.technology"
        assertTrue(body().contains("2/2"))
    }

    @Test
    fun `semantic search rechecks access and ignores responses after navigation`() {
        val access = player.addAttachment(paper.createSimplePlugin("SearchPermissions"), "arcjustteams.use", true)
        val pending = CompletableFuture<String?>()
        searchCompletion = { _, _, _, _ -> pending }
        controller.search(player, "хочу вступить в клан")
        access.setPermission("arcjustteams.use", false)
        pending.complete("[\"teams\"]")
        paper.performTicks(2)
        assertEquals("help.search", screen.id)
        assertFalse(screen.buttons.any { it.id.value == "result_teams" })
        assertTrue(executed.isEmpty())

        access.setPermission("arcjustteams.use", true)
        searchCompletion = { _, _, _, _ -> CompletableFuture.completedFuture("[\"teams\"]") }
        controller.search(player, "где найти клан")
        paper.performTicks(2)
        click("result_teams")
        access.setPermission("arcjustteams.use", false)
        click("back")
        assertEquals("help.search", screen.id)
        assertFalse(screen.buttons.any { it.id.value == "result_teams" })
        assertTrue(body().contains("Подходящих действий: 0"))

        val late = CompletableFuture<String?>()
        searchCompletion = { _, _, _, _ -> late }
        controller.search(player, "хочу прочитать правила")
        open(HelpCenterPage.ROOT)
        late.complete("[\"rules\"]")
        paper.performTicks(2)
        assertEquals("help.root", screen.id)
    }

    @Test
    fun `native catalog actions preserve dialog flow through search and goals`() {
        player.addAttachment(paper.createSimplePlugin("NativeTeamsAllowed"), "arcjustteams.use", true)
        open(HelpCenterPage.COMMANDS)
        click("search", "clans")
        click("result_teams")
        assertFalse(screen.buttons.single { it.id.value == "run_action" }.closeDialogBeforeAction)
        click("run_action")
        assertEquals("clans", executed.last())
        open(HelpCenterPage.GOALS)
        click("goal_explore")
        assertFalse(screen.buttons.single { it.id.value == "goal_action_warps" }.closeDialogBeforeAction)
        click("goal_action_warps")
        assertEquals("help.travel.warps", screen.id)
    }

    @Test
    fun `goals and search use the available RTP worlds and return to their source`() {
        rtpWorlds = RtpWorldBinding("world_iris_survival", setOf("vanilla", "mining"))
        open(HelpCenterPage.GOALS)
        click("goal_explore")
        assertFalse(screen.buttons.single { it.id.value == "goal_action_rtp" }.closeDialogBeforeAction)
        click("goal_action_rtp")
        screen.buttons.map { it.id.value } shouldBe listOf("rtp_vanilla", "rtp_mining")
        click("back")
        screen.id shouldBe "help.goal"

        open(HelpCenterPage.COMMANDS)
        click("search", "rtp")
        click("result_rtp")
        assertFalse(screen.buttons.single { it.id.value == "run_action" }.closeDialogBeforeAction)
        click("run_action")
        screen.id shouldBe "help.travel.rtp"
        click("back")
        screen.id shouldBe "help.action"
        assertTrue(executed.isEmpty())
        click("run_action")
        click("rtp_mining")
        click("new_place")
        executed shouldBe listOf("arc rtp mining")
    }

    @Test
    fun `settlements are discoverable only with their provider and permission and retain native navigation`() {
        val permission = player.addAttachment(paper.createSimplePlugin("CivsAccess"), "arccivs.use", true)
        open(HelpCenterPage.ACTIVITIES)
        val destination = screen.buttons.single { it.id.value == "command_civs" }
        assertEquals("Поселения ›", plain(destination.label))
        assertFalse(destination.closeDialogBeforeAction)
        click("command_civs")
        assertEquals("civs", executed.last())

        open(HelpCenterPage.COMMANDS)
        click("search", "city")
        click("result_civs")
        assertFalse(screen.buttons.single { it.id.value == "run_action" }.closeDialogBeforeAction)
        click("run_action")
        assertEquals(listOf("civs", "civs"), executed)
        assertEquals(0, dialogCloses)
        click("back")
        assertEquals("help.search", screen.id)
        assertEquals("city", screen.inputs.single().initial)

        every { gateway.features() } returns HelpCenterFeature.entries.toSet() - HelpCenterFeature.CIVS
        open(HelpCenterPage.ACTIVITIES)
        assertFalse(screen.buttons.any { it.id.value == "command_civs" })
        open(HelpCenterPage.COMMANDS)
        click("search", "civs")
        assertFalse(screen.buttons.any { it.id.value == "result_civs" })

        every { gateway.features() } returns HelpCenterFeature.entries.toSet()
        permission.setPermission("arccivs.use", false)
        open(HelpCenterPage.ACTIVITIES)
        assertFalse(screen.buttons.any { it.id.value == "command_civs" })
    }

    @Test
    fun `progression hides absent plugins and daily quests open the current native provider`() {
        open(HelpCenterPage.ROOT)
        assertFalse(screen.buttons.any { it.id.value in setOf("root_progress", "rankup") })
        assertFalse(screen.buttons.single { it.id.value == "quests" }.closeDialogBeforeAction)
        click("quests")
        assertEquals(listOf("quests"), executed)
        every { gateway.features() } returns HelpCenterFeature.entries.toSet() -
            setOf(HelpCenterFeature.RANKS, HelpCenterFeature.JOBS, HelpCenterFeature.SKILLS)
        open(HelpCenterPage.ROOT)
        assertFalse(screen.buttons.any { it.id.value in setOf("rank", "rankup", "jobs", "quests", "skills") })
        open(HelpCenterPage.ACTIVITIES)
        assertFalse(screen.buttons.any { it.id.value == "command_battle_pass" })
        assertFalse(screen.buttons.any { it.id.value == "activity_goals" })
        open(HelpCenterPage.TECHNOLOGY)
        assertFalse(screen.buttons.any { it.id.value == "command_items" })
    }

    @Test
    fun `inventory lookup runs directly from main and rechecks the provider without closing the dialog`() {
        for (server in listOf("spawn", "survival")) {
            every { gateway.serverName } returns server
            open(HelpCenterPage.ROOT)
            val lookup = screen.buttons.single { it.id.value == "contracts" }
            plain(lookup.label) shouldBe "Что я могу продать?"
            plain(lookup.tooltip) shouldContain "вещи из вашего инвентаря"
            lookup.closeDialogBeforeAction shouldBe false
            val accepted = click("contracts")
            verify { accepted.reportOutcome("requested", null, "command:contracts-inventory") }
        }
        open(HelpCenterPage.ROOT)
        every { gateway.features() } returns HelpCenterFeature.entries.toSet() - HelpCenterFeature.CONTRACTS
        val rejected = click("contracts")
        verify { rejected.reportOutcome("rejected", "catalog_unavailable", "command:contracts-inventory") }
        open(HelpCenterPage.ROOT)
        screen.buttons.none { it.id.value == "contracts" } shouldBe true
        executed shouldBe listOf("arc contracts inventory", "arc contracts inventory")
        dialogCloses shouldBe 0
    }

    @Test
    fun `inventory search requires a click and the order book and held item remain separate`() {
        controller.close()
        controller = newController(paper.createSimplePlugin("OrderSearch"), ai = false)
        controller.search(player, "что я могу продать?")
        paper.performTicks(2)
        screen.buttons.first().id.value shouldBe "result_contracts_inventory"
        click("result_contracts_inventory")
        executed shouldBe emptyList()
        screen.buttons.single { it.id.value == "run_action" }.closeDialogBeforeAction shouldBe false
        click("run_action")
        open(HelpCenterPage.FEATURES)
        click("category_trade")
        click("guide_resource_contracts")
        click("command_contracts_inventory")
        click("command_resource_contracts")
        click("command_contracts_hand")
        executed shouldBe listOf("arc contracts inventory", "arc contracts inventory", "arc contracts", "arc contracts hand")
    }

    @Test
    fun `earning offers native order lookups and jobs with a return path from the shift guide`() {
        open(HelpCenterPage.HELP)
        click("help_goals")
        click("goal_earn")
        assertEquals(
            listOf("goal_action_contracts_inventory", "goal_action_resource_contracts", "goal_action_jobs", "guide_odd_jobs"),
            screen.buttons.map { it.id.value },
        )
        assertTrue(screen.buttons.none { it.closeDialogBeforeAction })
        assertTrue(body().contains("на спавне"))
        click("guide_odd_jobs")
        assertEquals("help.guide.odd-jobs", screen.id)
        assertTrue(body().contains("Эдгару"))
        assertTrue(body().contains("Крис"))
        assertTrue(body().contains("Стелла"))
        assertTrue(body().contains("три товара"))
        assertTrue(body().contains("Ирис"))
        assertFalse(body().contains("Shift + ПКМ"))
        click("back")
        assertEquals("help.goal", screen.id)
        click("goal_action_contracts_inventory")
        click("goal_action_resource_contracts")
        click("goal_action_jobs")
        assertEquals(listOf("arc contracts inventory", "arc contracts", "arcjobs dialog"), executed)
        click("back")
        click("back")
        assertEquals("help.help", screen.id)
    }

    @Test
    fun `held item rechecks contracts and unavailable providers leave only the shift guide in earn`() {
        val ordinary = gateway.context(player).copy(heldItem = HelpCenterHeldItem("Уголь", "COAL", 16, null))
        every { gateway.context(player) } returns ordinary
        open(HelpCenterPage.ITEM)
        assertFalse(screen.buttons.single { it.id.value == "item_contracts_hand" }.closeDialogBeforeAction)
        click("item_contracts_hand")
        every { gateway.features() } returns emptySet()
        val rejected = click("item_contracts_hand")
        verify { rejected.reportOutcome("rejected", "catalog_unavailable", "command:contracts-hand") }
        assertEquals(listOf("arc contracts hand"), executed)
        open(HelpCenterPage.GOALS)
        click("goal_earn")
        assertTrue(body().contains("книга заказов недоступна"))
        assertEquals(listOf("guide_odd_jobs"), screen.buttons.map { it.id.value })
        click("guide_odd_jobs")
        click("command_spawn")
        assertEquals("spawn", executed.last())
        open(HelpCenterPage.ROOT)
        click("root_trade")
        assertFalse(body().contains("Заказы"))
        assertFalse(screen.buttons.any { it.id.value.contains("contracts") })
    }

    @Test
    fun `trade uses a dedicated guide and varied action accents`() {
        open(HelpCenterPage.ROOT)
        click("root_trade")
        assertTrue(body().contains("Книга заказов"))
        assertTrue(body().contains("По предмету"))
        checkCompactGrid(screen, art = false)
        val inventory = screen.buttons.single { it.id.value == "command_contracts_inventory" }
        plain(inventory.label) shouldBe "Что я могу продать?"
        (requireNotNull(DialogTextLayout.naturalWidth(inventory.label)) <= inventory.width - 34) shouldBe true
        assertEquals(
            listOf("command_contracts_inventory", "command_resource_contracts", "command_contracts_hand", "command_shops", "command_auction", "command_loot"),
            screen.buttons.map { it.id.value },
        )
        assertTrue(screen.actionButtons().map { it.label.color() }.distinct().size >= 4)
    }

    @Test
    @Suppress("INVISIBLE_MEMBER", "INVISIBLE_REFERENCE") // Native history and one-use action keys.
    fun `board command keeps real trade and help ancestors through repeated visits`() {
        controller.close()
        val plugin = paper.createSimplePlugin("BoardHistory")
        val profile = gateway.loadProfile(player, 3)
        player = spyk<Player>(player)
        player.addAttachment(plugin, "arc.board", true)
        every { player.isOnline } returns true
        every { player invokeNoArgs "closeDialog" } answers { dialogCloses++; Unit }
        every { gateway.loadProfile(player, any()) } returns profile
        every { gateway.execute(player, "board") } answers { BoardSubCommand.execute(player, emptyArray()) }
        val connection = mockk<PlayerGameConnection>()
        every { connection.player } returns player
        val field = ArcMenus.javaClass.getDeclaredField("dialogRuntime").apply { isAccessible = true }
        val previous = field.get(ArcMenus)
        lateinit var actionKey: (PaperDialogActionId) -> String
        try {
            PaperDialogRuntime(plugin) { _, shown, session ->
                screen = shown
                actionKey = { session.key(it) }
            }.use { dialogs ->
                field.set(ArcMenus, dialogs)
                controller = newController(plugin, ai = false, runtime = dialogs)
                fun press(id: String? = null) {
                    val button = if (id == null) requireNotNull(screen.exitButton) else screen.buttons.single { it.id.value == id }
                    button.closeDialogBeforeAction shouldBe false
                    val key = Key.key(actionKey(button.id))
                    dialogs.onCustomClick(mockk {
                        every { commonConnection } returns connection
                        every { identifier } returns key
                        every { dialogResponseView } returns null
                    })
                    paper.performTicks(2)
                }
                mockkStatic(BoardManager::class) {
                    every { BoardManager.isAvailable() } returns true
                    every { BoardManager.entries() } returns emptyList()
                    mockkObject(BoardConfig) {
                        every { BoardConfig.publishCost } returns 5000.0
                        every { BoardConfig.secondsLifetime } returns 259_200
                        every { BoardConfig.unlockRank } returns "Барон"
                        open(HelpCenterPage.ROOT)
                        press("root_trade")
                        repeat(3) {
                            press("command_board")
                            screen.id shouldBe "board.list"
                            press()
                            screen.id shouldBe "help.category.trade"
                        }
                        press()
                        screen.id shouldBe "help.root"
                        controller.search(player, "объявления")
                        paper.performTicks(2)
                        press("result_guide_board")
                        press("command_board")
                        screen.id shouldBe "board.list"
                        press()
                        screen.id shouldBe "help.guide.board"
                        press()
                        screen.id shouldBe "help.search"
                        screen.inputs.single().initial shouldBe "объявления"
                        dialogCloses shouldBe 0
                    }
                }
            }
        } finally {
            field.set(ArcMenus, previous)
        }
    }

    @Test
    fun `bank opens from trade only on servers with a working cashier`() {
        player.addAttachment(paper.createSimplePlugin("BankAccess"), "arc.board", true)
        every { gateway.features() } returns setOf(HelpCenterFeature.BOARD, HelpCenterFeature.BLOKBANK)
        open(HelpCenterPage.ROOT)
        click("root_trade")
        screen.buttons.single { it.id.value == "command_blokbank" }.closeDialogBeforeAction shouldBe false
        click("command_blokbank")
        executed shouldBe listOf("bank")

        every { gateway.features() } returns setOf(HelpCenterFeature.BOARD)
        open(HelpCenterPage.ROOT)
        click("root_trade")
        screen.buttons.none { it.id.value == "command_blokbank" } shouldBe true
        screen.buttons.any { it.id.value == "command_board" } shouldBe true
    }

    @Test
    fun `board lookup and private agreements work without publish rank or NPC orders and recheck stale clicks`() {
        val access = player.addAttachment(paper.createSimplePlugin("BoardAccess"), "arc.board", true)
        every { gateway.features() } returns setOf(HelpCenterFeature.BOARD)
        open(HelpCenterPage.ROOT)
        plain(screen.buttons.single { it.id.value == "root_trade" }.tooltip) shouldContain "Объявления игроков"
        click("root_trade")
        val board = screen.buttons.filter { it.id.value.startsWith("command_board") }
        board.map { it.id.value } shouldBe listOf("command_board", "command_board_deals")
        board.none { it.closeDialogBeforeAction } shouldBe true
        screen.buttons.none { "contracts" in it.id.value } shouldBe true
        click("command_board_deals")
        executed shouldBe listOf("board deals")

        fun search(query: String) {
            controller.search(player, query)
            paper.performTicks(2)
        }
        search("объявления")
        screen.buttons.first().id.value shouldBe "result_guide_board"
        click("result_guide_board")
        body() shouldContain "«Барон»"
        body() shouldContain "5000💰 на 3 д."
        screen.buttons.none { it.id.value == "command_board_new" } shouldBe true
        click("command_board_mine")
        executed.last() shouldBe "board mine"
        access.setPermission("group.admin", true)
        search("доска объявлений")
        click("result_guide_board")
        screen.buttons.any { it.id.value == "command_board_new" } shouldBe true
        access.unsetPermission("group.admin")
        access.setPermission("arc.board.publish", true)
        publication = BoardQuote(12_345, 5_400, true, "Князь")
        search("доска объявлений")
        click("result_guide_board")
        body() shouldContain "«Князь»"
        body() shouldContain "123,45💰 на 1 ч. 30 мин."
        click("command_board_new")
        executed.last() shouldBe "board new"
        search("board")
        click("result_guide_board")
        access.setPermission("arc.board.publish", false)
        click("command_board_new")
        screen.buttons.none { it.id.value == "command_board_new" } shouldBe true
        screen.buttons.any { it.id.value == "command_board_deals" } shouldBe true

        search("пергамент")
        screen.buttons.first().id.value shouldBe "result_guide_board_deals"
        search("договоры")
        screen.buttons.first().id.value shouldBe "result_guide_board_deals"
        click("result_guide_board_deals")
        body() shouldContain "на стол или полку"
        body() shouldContain "подписать в меню"
        body() shouldContain "неустойка уменьшает оплату"
        body() shouldContain "В кошелёк"
        access.setPermission("arc.board", false)
        click("command_board_deals")
        screen.id shouldBe "help.search"
        screen.buttons.none { it.id.value.startsWith("result_guide_board") } shouldBe true
        open(HelpCenterPage.FEATURES)
        click("category_trade")
        screen.buttons.none { it.id.value.startsWith("guide_board") } shouldBe true
        access.setPermission("arc.board", true)
        open(HelpCenterPage.ROOT)
        click("root_trade")
        every { gateway.features() } returns emptySet()
        click("command_board")
        screen.buttons.none { it.id.value.startsWith("command_board") } shouldBe true
        search("договор")
        screen.buttons.none { it.id.value.startsWith("result_guide_board") } shouldBe true
        executed shouldBe listOf("board deals", "board mine", "board new")
        open(HelpCenterPage.SETTINGS)
        click("settings_social")
        val tip = plain(screen.buttons.single { it.id.value == "legacy_notifications" }.tooltip)
        tip shouldContain "в чате"
        tip shouldContain "вверху экрана"
        tip shouldContain "боссбар"
    }

    @Test
    fun `teams button rechecks permission before executing`() {
        val attachment = player.addAttachment(paper.createSimplePlugin("TeamsAccess"), "arcjustteams.use", true)
        open(HelpCenterPage.ROOT)
        attachment.setPermission("arcjustteams.use", false)
        click("teams")
        assertTrue(executed.isEmpty())
        open(HelpCenterPage.ROOT)
        assertFalse(screen.buttons.any { it.id.value == "teams" })
    }

    @Test
    fun `activity entries recheck revoked permissions before executing`() {
        val access = player.addAttachment(paper.createSimplePlugin("ActivityAccess"))
        for ((id, permission) in mapOf(
            "events" to "arcevents.play", "duels" to "arcduels.use",
            "giveaways" to "arcgiveaways.use", "vote" to "arcvotes.use",
        )) {
            access.setPermission(permission, true)
            open(HelpCenterPage.ACTIVITIES)
            assertTrue(screen.buttons.any { it.id.value == "command_$id" }, id)
            access.setPermission(permission, false)
            click("command_$id")
            assertTrue(executed.isEmpty(), id)
            open(HelpCenterPage.ACTIVITIES)
            assertFalse(screen.buttons.any { it.id.value == "command_$id" }, id)
        }
    }

    @Test
    fun `builder entry accepts individual tool and book rights then rechecks revocation`() {
        val access = player.addAttachment(paper.createSimplePlugin("BuilderAccess"))
        for (permission in listOf("arcbuild.use", "arcbuild.copy", "arcbuild.book.create",
            "arcbuild.rotate", "arcbuild.buildwand", "arcbuild.display")) {
            access.setPermission(permission, true)
            open(HelpCenterPage.TECHNOLOGY)
            click("command_builder")
            assertEquals("help.builder", screen.id)
            click("builder_projects")
            assertEquals("builder projects", executed.last())
            open(HelpCenterPage.TECHNOLOGY)
            click("command_builder")
            click("builder_wand")
            assertEquals("builder wand", executed.last())
            open(HelpCenterPage.BUILDER)
            assertEquals("help.builder", screen.id)
            click("builder_help")
            assertEquals("builder help", executed.last())
            executed.clear()
            open(HelpCenterPage.TECHNOLOGY)
            access.setPermission(permission, false)
            click("command_builder")
            assertTrue(executed.isEmpty())
            open(HelpCenterPage.TECHNOLOGY)
            assertFalse(screen.buttons.any { it.id.value == "command_builder" })
            open(HelpCenterPage.BUILDER)
            assertFalse(screen.id == "help.builder")
        }
    }

    @Test
    fun `travel keeps only routed destinations and uses configured random teleport routes`() {
        every { gateway.loadHomes(player, any()) } returns CompletableFuture.completedFuture(HelpCenterHomes(emptyList(), 0, 3, 1, 5))
        open(HelpCenterPage.TRAVEL)
        assertEquals(listOf("my_homes", "public_homes", "rtp", "warps", "spawn", "back_command"),
            screen.buttons.map { it.id.value })
        assertTrue(body().contains("Личные варпы"))
        click("rtp")
        assertEquals(listOf("rtp_vanilla", "rtp_mining", "rtp_biomes"), screen.buttons.map { it.id.value })
        for ((button, command) in listOf(
            "rtp_vanilla" to "arc rtp vanilla",
            "rtp_mining" to "arc rtp mining",
            "rtp_biomes" to "arc rtp survival",
        )) {
            click(button)
            assertEquals("help.travel.rtp.mode", screen.id)
            assertEquals(listOf("return_world", "new_place"), screen.buttons.map { it.id.value })
            click("return_world")
            assertEquals("$command --only-if-first", executed.last())
            open(HelpCenterPage.RTP)
            click(button)
            click("new_place")
            assertEquals(command, executed.last())
            open(HelpCenterPage.TRAVEL)
            click("rtp")
        }
    }

    @Test
    fun `direct rtp page alias opens the same native selector and routes regular rtp`() {
        val page = HelpCenterPage.from("rtp")
        assertEquals(HelpCenterPage.RTP, page)
        open(requireNotNull(page))
        assertEquals("help.travel.rtp", screen.id)
        assertEquals(listOf("rtp_vanilla", "rtp_mining", "rtp_biomes"), screen.buttons.map { it.id.value })
        click("rtp_mining")
        assertTrue(executed.isEmpty())
        click("new_place")
        assertEquals(listOf("arc rtp mining"), executed)
    }

    @Test
    fun `first rtp entry is one action and a previous position is checked per world`() {
        rtpWorlds = RtpWorldBinding(allowedWorlds = setOf("vanilla", "mining"))
        every { gateway.canReturnToRtp(player, "vanilla", "vanilla") } returns CompletableFuture.completedFuture(false)
        open(HelpCenterPage.RTP)
        plain(screen.title) shouldBe "Куда пойдём?"
        screen.buttons.map { it.id.value } shouldBe listOf("rtp_vanilla", "rtp_mining")
        screen.buttons.map { plain(it.tooltip) } shouldBe listOf("", "")
        click("rtp_vanilla")
        screen.columns shouldBe 1
        screen.buttons.map { plain(it.label) } shouldBe listOf("Начать выживание")
        body().contains("вернуться", ignoreCase = true) shouldBe false
        val start = screen.buttons.single()
        click("new_place")
        start.onClick.handle(mockk(relaxed = true))
        executed shouldBe listOf("arc rtp vanilla")
        dialogCloses shouldBe 1
        open(HelpCenterPage.RTP)
        click("rtp_mining")
        screen.columns shouldBe 2
        screen.buttons.map { plain(it.label) } shouldBe listOf("На прежнее место", "В случайное место")
        click("return_world")
        executed.last() shouldBe "arc rtp mining --only-if-first"
        every { gateway.canReturnToRtp(player, "mining", "mining") } returns CompletableFuture.completedFuture(false)
        open(HelpCenterPage.RTP)
        click("rtp_mining")
        screen.buttons.map { plain(it.label) } shouldBe listOf("В мир добычи")
        click("new_place")
        executed.last() shouldBe "arc rtp mining"
    }

    @Test
    fun `rtp lookup cannot revive a previous visit or advertise an unconfirmed return`() {
        rtpWorlds = RtpWorldBinding(allowedWorlds = setOf("vanilla", "mining"))
        val delayed = CompletableFuture<Boolean>()
        every { gateway.canReturnToRtp(player, "vanilla", "vanilla") } returns delayed
        open(HelpCenterPage.RTP)
        click("rtp_vanilla")
        screen.id shouldBe "help.travel.rtp.mode"
        screen.buttons shouldBe emptyList()
        click("back")
        click("rtp_mining")
        val current = screenCount
        delayed.complete(false)
        paper.performTicks(2)
        screenCount shouldBe current
        plain(screen.title) shouldBe "Мир добычи"
        screen.buttons.map { it.id.value } shouldBe listOf("return_world", "new_place")
        val pending = CompletableFuture<Boolean>()
        every { gateway.canReturnToRtp(player, "vanilla", "vanilla") } returns pending
        click("back")
        click("rtp_vanilla")
        pending.completeExceptionally(IllegalStateException("unavailable"))
        paper.performTicks(2)
        screen.buttons.map { it.id.value } shouldBe listOf("new_place")
        click("new_place")
        executed shouldBe listOf("arc rtp vanilla")
    }

    @Test
    @Suppress("INVISIBLE_MEMBER", "INVISIBLE_REFERENCE") // Real dismissal invalidates the visit while the lookup is pending.
    fun `closing the native rtp dialog prevents a delayed reply from reopening it`() {
        controller.close()
        val plugin = paper.createSimplePlugin("RtpHistory")
        player = spyk<Player>(player)
        every { player.isOnline } returns true
        every { player invokeNoArgs "closeDialog" } answers { dialogCloses++; Unit }
        rtpWorlds = RtpWorldBinding(allowedWorlds = setOf("vanilla"))
        val lookup = CompletableFuture<Boolean>()
        every { gateway.canReturnToRtp(player, "vanilla", "vanilla") } returns lookup
        PaperDialogRuntime(plugin) { _, shown, _ -> screen = shown }.use { dialogs ->
            controller = newController(plugin, runtime = dialogs)
            dialogs.beginFlow(player)
            open(HelpCenterPage.RTP)
            screen.id shouldBe "help.travel.rtp.mode"
            screen.buttons shouldBe emptyList()
            val beforeClose = screenCount
            dialogs.close(player)
            dialogCloses shouldBe 1
            lookup.complete(true)
            paper.performTicks(2)
            screenCount shouldBe beforeClose
            executed shouldBe emptyList()
        }
    }

    @Test
    fun `rtp revalidates the world before publishing an asynchronous return and before travel`() {
        rtpWorlds = RtpWorldBinding(allowedWorlds = setOf("vanilla", "mining"))
        val request = CompletableFuture<Boolean>()
        every { gateway.canReturnToRtp(player, "mining", "mining") } returns request
        open(HelpCenterPage.RTP)
        click("rtp_mining")
        rtpWorlds = RtpWorldBinding(allowedWorlds = setOf("vanilla"))
        request.complete(true)
        paper.performTicks(2)
        plain(screen.title) shouldBe "Выживание"
        player.teleport(paper.server.addSimpleWorld("vanilla").spawnLocation)
        click("return_world")
        executed shouldBe emptyList()
    }

    @Test
    fun `paused Iris leaves vanilla and mining routes without advertising biomes`() {
        rtpWorlds = RtpWorldBinding("world_iris_survival", setOf("vanilla", "mining"))
        open(HelpCenterPage.TRAVEL)
        click("rtp")
        screen.buttons.map { it.id.value } shouldBe listOf("rtp_vanilla", "rtp_mining")
        body() shouldContain "Мир добычи"
        assertFalse(body().contains("биом"))
        click("rtp_mining")
        click("return_world")
        open(HelpCenterPage.RTP)
        click("rtp_mining")
        click("new_place")
        executed shouldBe listOf("arc rtp mining --only-if-first", "arc rtp mining")
        open(HelpCenterPage.FEATURES)
        click("category_travel")
        click("guide_worlds")
        body() shouldContain "Мир добычи"
        assertFalse(body().contains("биом"))
        click("guide_page_rtp")
        click("rtp_mining")
        rtpWorlds = RtpWorldBinding(allowedWorlds = setOf("vanilla"))
        click("new_place")
        executed.size shouldBe 2
        open(HelpCenterPage.RTP)
        screen.id shouldBe "help.travel.rtp.mode"
        click("new_place")
        executed.last() shouldBe "arc rtp vanilla"
    }

    @Test
    fun `an open Iris world uses its Bukkit name for the current player and survival for travel`() {
        val iris = "world_iris_survival"
        rtpWorlds = RtpWorldBinding(iris, setOf("vanilla", "mining", iris))
        player.teleport(paper.server.addSimpleWorld(iris).spawnLocation)
        open(HelpCenterPage.RTP)
        click("rtp_biomes")
        screen.buttons.map { it.id.value } shouldBe listOf("new_place")
        click("new_place")
        executed shouldBe listOf("arc rtp survival")
        val home = gateway.context(player)
        every { gateway.context(player) } returns home.copy(world = iris)
        open(HelpCenterPage.ROOT)
        click("highlights")
        click("guide_crops")
        assertFalse(screen.buttons.any { it.id.value == "guide_page_rtp" })
    }

    @Test
    fun `a player already in the selected world can only look for a new place`() {
        val here = paper.server.addSimpleWorld("vanilla")
        player.teleport(here.spawnLocation)
        open(HelpCenterPage.RTP)
        click("rtp_vanilla")
        assertEquals(listOf("new_place"), screen.buttons.map { it.id.value })
        plain(screen.buttons.single().label) shouldBe "В случайное место"
        verify(exactly = 0) { gateway.canReturnToRtp(player, any(), any()) }
        click("back")
        assertEquals("help.travel.rtp", screen.id)
        assertTrue(executed.isEmpty())
    }

    @Test
    fun `spawn keeps survival home travel and management without placement or local placement hints`() {
        every { gateway.serverName } returns "spawn"
        open(HelpCenterPage.TRAVEL)
        assertEquals(listOf("my_homes", "public_homes", "rtp", "warps", "spawn", "back_command"), screen.buttons.map { it.id.value })
        assertFalse(body().contains("Создайте первый"))

        val home = ownHome()
        every { gateway.loadHomes(player, any()) } returns CompletableFuture.completedFuture(HelpCenterHomes(listOf(home), 1, 1))
        open(HelpCenterPage.TRAVEL)
        click("my_homes")
        assertFalse(body().contains("перенесите"))
        click("home_0")
        assertEquals(listOf("teleport", "visibility", "rename", "description", "delete"), screen.buttons.map { it.id.value })
        click("teleport")
        controller.openHome(player, home)
        click("visibility")
        click("privacy_confirm")
        controller.openHome(player, home)
        click("delete")
        click("delete_confirm")
        assertEquals(listOf("huskhomes:home ${home.id}", "huskhomes:edithome ${home.id} privacy public", "huskhomes:delhome ${home.id}"), executed)
    }

    @Test
    fun `spawn filters home placement before search ranking and keeps the homes guide and delete route`() {
        every { gateway.serverName } returns "spawn"
        var catalog = emptySet<String>()
        searchCompletion = { _, _, _, request ->
            catalog = JsonParser.parseString(request).asJsonObject.getAsJsonArray("catalog")
                .map { it.asJsonArray[0].asString }.toSet()
            CompletableFuture.completedFuture("""["guide-homes","home-delete"]""")
        }
        controller.search(player, "где мои сохранённые дома")
        paper.performTicks(2)
        assertFalse("home-create" in catalog || "home-move" in catalog)
        assertTrue("home-delete" in catalog && "guide-homes" in catalog && "guide-public-homes" in catalog)
        assertTrue(plain(screen.buttons.single { it.id.value == "result_guide_homes" }.tooltip).contains("со спавна"))
        click("result_guide_homes")
        assertTrue(body().contains("«Выживание»"))
        assertFalse(body().contains("Перенести сюда"))
        click("guide_page_homes")
        assertEquals("help.homes", screen.id)
        open(HelpCenterPage.GOALS)
        click("goal_explore")
        assertFalse(body().contains("сохраните дом"))
        assertTrue(executed.isEmpty())
    }

    @Test
    fun `home forms recheck placement on submit and survival still allows both actions`() {
        val home = ownHome()
        controller.search(player, "Создать дом")
        paper.performTicks(2)
        click("result_home_create")
        every { gateway.serverName } returns "spawn"
        click("create_home", "Вторая")
        assertEquals("help.homes.notice", screen.id)
        assertFalse(screen.buttons.any { it.id.value == "create_home" })

        every { gateway.serverName } returns "survival"
        controller.openHome(player, home)
        click("relocate")
        every { gateway.serverName } returns "spawn"
        click("relocate_confirm")
        assertTrue(executed.isEmpty())

        every { gateway.serverName } returns "survival"
        every { gateway.loadHomes(player, any()) } returns CompletableFuture.completedFuture(HelpCenterHomes(listOf(home), 1, 3))
        controller.search(player, "Перенести дом")
        paper.performTicks(2)
        click("result_home_move")
        click("home_0")
        click("relocate")
        click("relocate_confirm")
        assertEquals(listOf("huskhomes:edithome ${home.id} relocate"), executed)
    }

    @Test
    fun `direct home creation opens the form with a free slot and offers relocation when full`() {
        controller.openCreateHome(player)
        paper.performTicks(2)
        assertEquals("help.home.create", screen.id)
        assertTrue(executed.isEmpty())

        val ownHome = ownHome()
        every { gateway.loadHomes(player, any()) } returns CompletableFuture.completedFuture(HelpCenterHomes(listOf(ownHome), 1, 1))
        click("create_home", "Вторая")
        assertEquals("help.homes", screen.id)
        assertFalse(screen.buttons.any { it.id.value == "create_home" })
        assertTrue(executed.isEmpty())

        controller.openCreateHome(player)
        paper.performTicks(2)
        assertEquals("help.homes", screen.id)
        click("home_0")
        click("relocate")
        click("relocate_confirm")
        assertEquals(listOf("huskhomes:edithome ${ownHome.id} relocate"), executed)

        every { gateway.loadHomes(player, any()) } returns CompletableFuture.completedFuture(HelpCenterHomes(emptyList(), 0, 0))
        controller.openCreateHome(player)
        paper.performTicks(2)
        assertEquals("help.homes", screen.id)
        assertFalse(screen.buttons.any { it.id.value == "create_home" })
    }

    @Test
    fun `home creation leaves existing names alone and rechecks sethome permission before dispatch`() {
        val ownHome = ownHome()
        every { gateway.loadHomes(player, any()) } returns CompletableFuture.completedFuture(HelpCenterHomes(listOf(ownHome), 1, 3))
        controller.openCreateHome(player)
        paper.performTicks(2)
        click("create_home", "База")
        assertEquals("help.home.create", screen.id)
        assertTrue(body().contains("уже есть"))
        assertEquals("База", screen.inputs.single().initial)
        assertTrue(executed.isEmpty())

        val permissions = player.addAttachment(paper.createSimplePlugin("SetHomePermission"))
        permissions.setPermission("huskhomes.command.sethome", false)
        click("create_home", "Новая")
        assertEquals("help.homes.notice", screen.id)
        assertFalse(screen.buttons.any { it.id.value == "create_home" })
        assertTrue(executed.isEmpty())
    }

    @Test
    fun `a pending home submit cannot execute after another dialog opens`() {
        controller.openCreateHome(player)
        paper.performTicks(2)
        val pending = CompletableFuture<HelpCenterHomes>()
        every { gateway.loadHomes(player, any()) } returns pending
        click("create_home", "База")
        open(HelpCenterPage.HELP)
        pending.complete(HelpCenterHomes(emptyList(), 0, 3))
        paper.performTicks(2)
        assertEquals("help.help", screen.id)
        assertTrue(executed.isEmpty())
    }

    @Test
    fun `an invalid or rejected home stays editable until the actor dispatch succeeds`() {
        open(HelpCenterPage.HOMES)
        click("create_home")
        assertEquals(16, screen.inputs.single().maxLength)
        assertFalse(screen.buttons.single().closeDialogBeforeAction)
        repeat(3) {
            click("create_home", "База !")
            assertEquals("help.home.create", screen.id)
            assertEquals("База !", screen.inputs.single().initial)
            assertTrue(body().contains("от 1 до 16"))
        }
        click("create_home", "a".repeat(17))
        assertEquals("a".repeat(16), screen.inputs.single().initial)
        assertTrue(executed.isEmpty())
        every { gateway.execute(player, "huskhomes:sethome Ёж") } returns false
        click("create_home", "Ёж")
        assertEquals("Ёж", screen.inputs.single().initial)
        assertEquals(0, dialogCloses)
        click("create_home", "База")
        assertEquals(listOf("huskhomes:sethome База"), executed)
        assertEquals(1, dialogCloses)
    }

    @Test
    fun `network directory pages all players and preserves filter on back`() {
        open(HelpCenterPage.PLAYERS)
        assertTrue(body().contains("27"))
        click("next")
        assertTrue(body().contains("2/3"))
        click("player_0")
        assertEquals("Player13", plain(screen.title))
        click("back")
        assertTrue(body().contains("2/3"))
        click("next")
        assertEquals(3, screen.buttons.count { it.id.value.startsWith("player_") && it.id.value != "player_scope" })
        assertFalse(screen.buttons.any { it.id.value == "next" })
        click("player_scope")
        assertTrue(body().contains("survival"))
        assertTrue(body().contains("14"))
        click("find_player", "Player27")
        assertTrue(body().contains("1/1"))
        click("clear_filter")
        assertTrue(body().contains("14"))
    }

    @Test
    fun `settings expose native join messages and distinct category accents`() {
        io.mockk.mockkObject(ru.arc.misc.JoinMessageGuiFactory)
        try {
            every { ru.arc.misc.JoinMessageGuiFactory.show(player, true, 0) } returns Unit
            open(HelpCenterPage.SETTINGS)
            assertEquals(2, screen.columns)
            assertEquals(setOf("settings_controls", "settings_interface", "settings_social", "settings_world", "settings_hotkeys", "settings_grave"),
                screen.buttons.map { it.id.value }.toSet())
            assertEquals(screen.buttons.size, screen.buttons.map { it.label.color() }.distinct().size)
            click("settings_social")
            val join = screen.buttons.single { it.id.value == "settings_join_messages" }
            assertEquals("Фразы входа ›", plain(join.label))
            assertFalse(join.closeDialogBeforeAction)
            click("settings_join_messages")
            io.mockk.verify(exactly = 1) { ru.arc.misc.JoinMessageGuiFactory.show(player, true, 0) }
            assertTrue(executed.isEmpty())
        } finally {
            io.mockk.unmockkObject(ru.arc.misc.JoinMessageGuiFactory)
        }
    }

    @Test
    fun `quest display opens from settings without closing the native flow and hides without ranks`() {
        open(HelpCenterPage.SETTINGS)
        click("settings_interface")
        val display = screen.buttons.single { it.id.value == "settings_quest_display" }
        assertEquals("Трекер квестов ›", plain(display.label))
        assertEquals(0xc4abff, display.label.color()?.value())
        val otherSettings = screen.actionButtons().map { it.id }.filterNot { it == display.id }
        assertFalse(display.closeDialogBeforeAction)
        val settingsScreenCount = screenCount

        click("settings_quest_display")

        assertEquals(listOf("rank quest-display"), executed)
        assertEquals(0, dialogCloses)
        assertEquals(settingsScreenCount, screenCount)

        every { gateway.features() } returns HelpCenterFeature.entries.toSet() - HelpCenterFeature.RANKS
        open(HelpCenterPage.SETTINGS)
        click("settings_interface")
        assertEquals(otherSettings, screen.actionButtons().map { it.id })
    }

    @Test
    fun `quest display dispatch failure keeps settings open and reports the existing failure message`() {
        every { gateway.execute(player, "rank quest-display") } returns false
        open(HelpCenterPage.SETTINGS)
        click("settings_interface")
        val settingsScreenCount = screenCount

        click("settings_quest_display")

        verify(exactly = 1) { gateway.execute(player, "rank quest-display") }
        assertEquals("help.settings.section.interface", screen.id)
        assertEquals(0, dialogCloses)
        assertEquals(settingsScreenCount, screenCount)
        assertTrue((player as PlayerMock).nextMessage()?.contains("Команда не выполнилась") == true)
    }

    @Test
    fun `settings update the explicit chat choice without an extra menu command`() {
        open(HelpCenterPage.SETTINGS)
        click("settings_social")
        assertEquals("Чат: локальный ›", plain(screen.buttons.first().label))
        click("setting_chat")
        assertEquals("✔ Локальный чат", plain(screen.buttons.first().label))
        click("setting_chat_global")
        assertEquals("help.settings.chat", screen.id)
        assertEquals("✔ Глобальный чат", plain(screen.buttons[1].label))
        click("setting_chat_local")
        assertEquals("✔ Локальный чат", plain(screen.buttons.first().label))
        click("back")
        assertEquals("help.settings.section.social", screen.id)
        assertEquals(emptyList<String>(), executed)
    }

    @Test
    fun `settings show every gesture and persist assignment removal and pause without losing bindings`() {
        val saved = mutableMapOf<MenuShortcutGesture, MenuShortcutAction>()
        var enabled = true
        every { legacy.shortcut(player, any()) } answers {
            val gesture = secondArg<MenuShortcutGesture>()
            saved[gesture] ?: gesture.action(null)
        }
        every { legacy.setShortcut(player, any(), any()) } answers {
            saved[secondArg()] = thirdArg()
            CompletableFuture.completedFuture(true)
        }
        every { legacy.personalHotkeysEnabled(player) } answers { enabled }
        every { legacy.setPersonalHotkeysEnabled(player, any()) } answers {
            enabled = secondArg()
            CompletableFuture.completedFuture(true)
        }
        open(HelpCenterPage.SETTINGS)
        click("settings_hotkeys")
        val gestures = MenuShortcutGesture.entries.map { "hotkey_${it.id.replace('-', '_')}" }
        assertEquals(gestures + "hotkeys_toggle", screen.actionButtons().map { it.id.value })
        checkCompactGrid(screen, art = false)
        assertEquals("Shift+F Меню", plain(screen.buttons.first().label))
        assertTrue(plain(screen.buttons.first().tooltip).contains("Открыть главное меню"))
        assertTrue(body().contains("колесо"))
        click("hotkey_slot_9")
        assertTrue(body().contains("уже выбрана"))
        val instructions = GsonComponentSerializer.gson().serialize(screen.body.single().text)
        assertTrue(instructions.contains("\"keybind\":\"key.sneak\""))
        assertTrue(instructions.contains("\"keybind\":\"key.hotbar.9\""))
        assertEquals(MenuShortcutAction.entries.filter { it != MenuShortcutAction.BACKPACK }.map { "assign_${it.id}" },
            screen.actionButtons().map { it.id.value })
        checkCompactGrid(screen, art = false)
        val mount = screen.buttons.single { it.id.value == "assign_mount" }
        plain(mount.tooltip) shouldContain "Призвать любимого маунта"
        click("assign_mount")
        assertTrue(plain(screen.buttons.single { it.id.value == "assign_mount" }.label).startsWith("✔ "))
        click("back")
        assertEquals(MenuShortcutAction.MOUNT, saved[MenuShortcutGesture.SNEAK_SLOT_9])
        click("hotkeys_toggle")
        assertFalse(enabled)
        assertTrue(body().contains("приостановлены"))
        click("hotkeys_toggle")
        assertTrue(enabled)
        assertEquals(MenuShortcutAction.MOUNT, saved[MenuShortcutGesture.SNEAK_SLOT_9])
        click("hotkey_slot_9")
        click("assign_disabled")
        click("back")
        assertEquals("Shift+9 Свободно", plain(screen.buttons.single { it.id.value == "hotkey_slot_9" }.label))
        click("back")
        assertEquals("help.category.settings", screen.id)
        click("settings_controls")
        click("legacy_shortcut")
        assertEquals("help.settings.hotkeys.sneak-swap", screen.id)
        click("back")
        assertEquals("help.settings.section.controls", screen.id)
        assertEquals(HelpCenterPage.HOTKEYS, HelpCenterPage.from("hotkeys"))
    }

    @Test
    fun `backpack settings edit existing bindings and return to owner`() {
        val saved = mutableMapOf(
            MenuShortcutGesture.SNEAK_SLOT_4 to MenuShortcutAction.BACKPACK,
            MenuShortcutGesture.SNEAK_SLOT_5 to MenuShortcutAction.TRAVEL,
        )
        every { legacy.shortcut(player, any()) } answers {
            val gesture = secondArg<MenuShortcutGesture>()
            saved[gesture] ?: gesture.action(null)
        }
        every { legacy.setShortcut(player, any(), any()) } answers {
            saved[secondArg()] = thirdArg()
            CompletableFuture.completedFuture(true)
        }
        var returned = false
        controller.openBackpackHotkeys(player) { returned = true }
        assertEquals("backpacks.controls.hotkeys", screen.id)
        assertTrue(plain(screen.buttons.single { it.id.value == "backpack_hotkey_slot_4" }.label).startsWith("✔ "))
        assertTrue(plain(screen.buttons.single { it.id.value == "backpack_hotkey_slot_5" }.tooltip).contains("Заменить"))
        click("backpack_hotkey_slot_9")
        assertEquals(MenuShortcutAction.BACKPACK, saved[MenuShortcutGesture.SNEAK_SLOT_9])
        click("backpack_hotkey_slot_4")
        assertEquals(MenuShortcutAction.DISABLED, saved[MenuShortcutGesture.SNEAK_SLOT_4])
        assertEquals(MenuShortcutAction.TRAVEL, saved[MenuShortcutGesture.SNEAK_SLOT_5])
        click("back")
        assertTrue(returned)
        open(HelpCenterPage.HOTKEYS)
        click("hotkey_slot_9")
        assertTrue(body().contains("в настройках рюкзака"))
        assertTrue(screen.buttons.isEmpty())
    }

    @Test
    fun `profile backpack opens management only while the module is available`() {
        every { gateway.openBackpack(player) } returns true
        open(HelpCenterPage.MY)
        click("now_backpack")
        verify(exactly = 1) { gateway.openBackpack(player) }
        open(HelpCenterPage.MY)
        every { gateway.openBackpack(player) } returns false
        val beforeRejection = screenCount
        click("now_backpack")
        verify(exactly = 2) { gateway.openBackpack(player) }
        assertTrue(screenCount > beforeRejection)
        assertEquals("help.now", screen.id)
        every { gateway.features() } returns HelpCenterFeature.entries.toSet() - HelpCenterFeature.BACKPACKS
        click("now_backpack")
        verify(exactly = 2) { gateway.openBackpack(player) }
        assertTrue(screen.buttons.none { it.id.value == "now_backpack" })
    }

    @Test
    fun `personal grave settings are a direct child of main menu settings`() {
        open(HelpCenterPage.ROOT)
        click("settings")
        assertEquals("help.category.settings", screen.id)
        assertEquals(listOf("settings_controls", "settings_interface", "settings_social", "settings_world", "settings_hotkeys", "settings_grave"),
            screen.buttons.map { it.id.value })
        click("settings_grave")
        assertEquals("help.settings.grave", screen.id)
        assertTrue(body().contains("будущие могилы"))
        assertEquals(listOf("grave_models", "grave_text"), screen.buttons.map { it.id.value })
        click("back")
        assertEquals("help.category.settings", screen.id)
        assertTrue(executed.isEmpty())
    }

    @Test
    fun `chat refresh waits for asynchronous selection and does not steal later navigation`() {
        val pending = CompletableFuture<Unit>()
        every { gateway.selectChatMode(player, HelpCenterChatMode.GLOBAL) } returns pending
        open(HelpCenterPage.SETTINGS)
        click("settings_social")
        click("setting_chat")
        click("setting_chat_global")
        assertEquals("✔ Локальный чат", plain(screen.buttons.first().label))
        chatMode = HelpCenterChatMode.GLOBAL
        pending.complete(Unit)
        paper.performTicks(2)
        assertEquals("✔ Глобальный чат", plain(screen.buttons[1].label))
        val later = CompletableFuture<Unit>()
        every { gateway.selectChatMode(player, HelpCenterChatMode.LOCAL) } returns later
        click("setting_chat_local")
        open(HelpCenterPage.ROOT)
        later.complete(Unit)
        paper.performTicks(2)
        assertEquals("help.root", screen.id)
    }

    @Test
    fun `scoreboard settings expose one layout and refresh sections only after save completes`() {
        var visible = true
        var quests = true
        val save = CompletableFuture<Boolean>()
        every { legacy.scoreboardEnabled(player) } answers { visible }
        every { legacy.scoreboardSectionEnabled(player, any()) } answers {
            if (secondArg<SidebarSection>() == SidebarSection.QUESTS) quests else secondArg<SidebarSection>().defaultEnabled
        }
        every { legacy.execute(player, "scoreboard-section-quests") } returns save
        every { legacy.execute(player, "scoreboard-toggle") } answers {
            visible = !visible
            CompletableFuture.completedFuture(true)
        }
        open(HelpCenterPage.SETTINGS)
        click("settings_interface")
        click("legacy_scoreboard")
        assertEquals("help.settings.scoreboard", screen.id)
        assertEquals(listOf("scoreboard_toggle") + SidebarSection.entries.map { "scoreboard_section_${it.id.replace('-', '_')}" } + "scoreboard_skills_choose", screen.actionButtons().map { it.id.value })
        SidebarSection.entries.forEach { part ->
            assertTrue(plain(screen.buttons.single { it.id.value == "scoreboard_section_${part.id.replace('-', '_')}" }.label).startsWith(if (part.defaultEnabled) "✔ " else "○ "))
        }
        click("scoreboard_section_quests")
        assertTrue(plain(screen.buttons.single { it.id.value == "scoreboard_section_quests" }.label).startsWith("✔ "))
        quests = false
        save.complete(true)
        paper.performTicks(2)
        assertEquals("○ Квесты", plain(screen.buttons.single { it.id.value == "scoreboard_section_quests" }.label))
        click("scoreboard_toggle")
        assertEquals("○ Боковая панель", plain(screen.buttons.first().label))
        click("back")
        assertEquals("help.settings.section.interface", screen.id)
    }

    @Test
    fun `tablist settings show capacity and refuse sections that would overflow`() {
        val current = TablistCapacity(selectedCount = 4, usedRows = 20, maximumRows = 22)
        val withLocation = TablistCapacity(selectedCount = 5, usedRows = 25, maximumRows = 22)
        every { legacy.tablistSectionEnabled(player, any()) } answers { secondArg<TablistSection>().defaultEnabled }
        every { legacy.tablistCapacity(player) } returns current
        every { legacy.tablistCapacity(player, any<TablistSection>()) } answers {
            if (secondArg<TablistSection?>() == TablistSection.LOCATION) withLocation else current
        }

        open(HelpCenterPage.SETTINGS)
        click("settings_interface")
        click("legacy_tablist")

        assertTrue(body().contains("Выбрано секций: 4"))
        assertTrue(body().contains("20/22"))
        assertTrue(body().contains("свободно: 2"))
        val location = screen.buttons.single { it.id.value == "tablist_section_location" }
        assertTrue(plain(location.tooltip).contains("25/22"))
        assertTrue(plain(location.tooltip).contains("Отключите другой раздел", ignoreCase = true))

        click("tablist_section_location")
        val refusal = (player as PlayerMock).nextComponentMessage()
        assertNotNull(refusal)
        assertTrue(plain(refusal!!).contains("Не хватает места"))
        assertTrue(plain(refusal).contains("Отключите другой раздел"))
        verify(exactly = 0) { legacy.execute(player, "tablist-section-location") }
        assertEquals("help.settings.tablist", screen.id)
    }

    @Test
    fun `settings group available controls and options return to their group`() {
        val expected = mapOf(
            "controls" to listOf("legacy_shortcut", "legacy_escape", "legacy_shift_sign_edit", "legacy_stairs_sit"),
            "interface" to listOf("legacy_scoreboard", "legacy_tablist", "settings_quest_display", "legacy_item_info", "legacy_staff_hud", "legacy_container_preview", "setting_particles", "legacy_totem"),
            "social" to listOf("setting_chat", "legacy_notifications", "legacy_tpa", "settings_join_messages"),
            "world" to listOf("setting_trails_on", "legacy_flight", "legacy_lands", "legacy_portal_style", "legacy_portal_by_other", "legacy_portal_for_other"),
        )
        expected.forEach { (group, ids) ->
            open(HelpCenterPage.SETTINGS)
            assertEquals(6, screen.buttons.size)
            click("settings_$group")
            assertEquals(ids, screen.actionButtons().map { it.id.value })
            checkCompactGrid(screen, art = false)
            assertTrue(screen.actionButtons().none { it.closeDialogBeforeAction })
            for (button in screen.actionButtons().filter { it.id.value in setOf("legacy_shift_sign_edit", "legacy_totem", "legacy_tpa") }) {
                assertTrue(plain(button.label).endsWith("н/д"))
                assertTrue(plain(button.tooltip).contains("нет данных"))
            }
        }
        open(HelpCenterPage.SETTINGS)
        click("settings_interface")
        click("legacy_tablist")
        assertEquals("help.settings.tablist", screen.id)
        assertEquals(listOf("tablist_toggle", "tablist_section_profile", "tablist_section_balance",
            "tablist_section_location", "tablist_section_coordinates", "tablist_section_rank_progress",
            "tablist_section_quests", "tablist_section_activity", "tablist_section_profession",
            "tablist_section_skills", "tablist_section_online", "tablist_section_technical", "tablist_skills_choose"),
            screen.actionButtons().map { it.id.value })
        assertEquals("○ Строки TAB", plain(screen.buttons.first().label))
        click("tablist_skills_choose")
        assertEquals("help.settings.tablist.skills", screen.id)
        click("back")
        assertEquals("help.settings.tablist", screen.id)
        click("back")
        assertEquals("help.settings.section.interface", screen.id)
        click("legacy_item_info")
        assertEquals("help.settings.item-info", screen.id)
        assertEquals(
            listOf("legacy_item_info_hologram", "legacy_item_info_bossbar", "legacy_item_info_off", "item_info_id_toggle", "item_info_hologram_layout"),
            screen.actionButtons().map { it.id.value },
        )
        assertTrue(plain(screen.buttons.first().label).startsWith("✔ "))
        assertTrue(plain(screen.buttons[1].label).contains("Сверху экрана"))
        assertTrue(plain(screen.buttons[3].label).startsWith("ID: "))
        click("item_info_hologram_layout")
        assertEquals("help.settings.item-info.hologram", screen.id)
        assertEquals(3, screen.numberInputs.size)
        assertEquals(listOf("item_info_scale", "item_info_vertical", "item_info_horizontal"), screen.numberInputs.map { it.id.value })
        click("back")
        assertEquals("help.settings.item-info", screen.id)
        click("back")
        assertEquals("help.settings.section.interface", screen.id)
        click("back")
        assertEquals("help.category.settings", screen.id)
    }

    @Test
    fun `container preview has separate personal control pages and explains its permission gate`() {
        open(HelpCenterPage.SETTINGS)
        click("settings_interface")
        click("legacy_container_preview")

        assertEquals("help.settings.container-preview", screen.id)
        assertTrue(body().contains("arc.chest-preview"))
        assertEquals(
            listOf("container_preview_enabled", "container_preview_layout", "container_preview_appearance", "container_preview_reset_all"),
            screen.buttons.map { it.id.value },
        )

        click("container_preview_layout")
        assertEquals("help.settings.container-preview.layout", screen.id)
        assertEquals(
            listOf("cp_scale", "cp_max_items", "cp_columns", "cp_cell_spacing", "cp_max_distance", "cp_vertical_gap"),
            screen.numberInputs.map { it.id.value },
        )
        assertEquals(54f, screen.numberInputs.single { it.id.value == "cp_max_items" }.end)
        assertEquals(9f, screen.numberInputs.single { it.id.value == "cp_columns" }.end)
        assertTrue(body().contains("54"))
        click("back")
        click("container_preview_appearance")
        assertEquals("help.settings.container-preview.appearance", screen.id)
        assertEquals(8, screen.numberInputs.size)
        assertTrue(body().contains("почти плоско"))
        click("back")
        assertTrue(screen.buttons.none { it.id.value == "container_preview_motion" })
    }

    @Test
    fun `staff HUD settings show personal mode and placement and refresh after each metadata save`() {
        var mode = StaffHudMode.HOLOGRAM
        var placement = StaffHudPlacement.BOTTOM
        every { legacy.staffHudMode(player) } answers { mode }
        every { legacy.staffHudPlacement(player) } answers { placement }
        every { legacy.execute(player, any()) } answers {
            when (val action = secondArg<String>()) {
                "staff-hud-mode-hologram" -> mode = StaffHudMode.HOLOGRAM
                "staff-hud-mode-bossbar" -> mode = StaffHudMode.BOSSBAR
                "staff-hud-mode-off" -> mode = StaffHudMode.OFF
                "staff-hud-placement-top" -> placement = StaffHudPlacement.TOP
                "staff-hud-placement-bottom" -> placement = StaffHudPlacement.BOTTOM
                else -> fail("Unexpected setting action: $action")
            }
            CompletableFuture.completedFuture(true)
        }

        open(HelpCenterPage.SETTINGS)
        click("settings_interface")
        click("legacy_staff_hud")
        assertEquals("help.settings.staff-hud", screen.id)
        assertEquals(listOf(
            "staff_hud_mode_hologram", "staff_hud_mode_bossbar", "staff_hud_mode_off",
            "staff_hud_placement_top", "staff_hud_placement_bottom",
        ), screen.actionButtons().map { it.id.value })
        assertTrue(plain(screen.buttons[0].label).startsWith("✔ "))
        assertTrue(plain(screen.buttons[1].label).startsWith("✔ ").not())
        assertTrue(plain(screen.buttons[4].label).startsWith("✔ "))

        click("staff_hud_mode_bossbar")
        assertTrue(plain(screen.buttons[1].label).startsWith("✔ "))
        assertTrue(plain(screen.buttons[0].label).startsWith("✔ ").not())
        click("staff_hud_placement_top")
        assertTrue(plain(screen.buttons[3].label).startsWith("✔ "))
        assertTrue(plain(screen.buttons[4].label).startsWith("✔ ").not())
        click("back")
        assertEquals("help.settings.section.interface", screen.id)
    }

    @Test
    fun `staff HUD settings do not reclaim navigation after a delayed metadata save`() {
        val pending = CompletableFuture<Boolean>()
        every { legacy.staffHudMode(player) } returns StaffHudMode.HOLOGRAM
        every { legacy.staffHudPlacement(player) } returns StaffHudPlacement.BOTTOM
        every { legacy.execute(player, "staff-hud-mode-bossbar") } returns pending

        open(HelpCenterPage.SETTINGS)
        click("settings_interface")
        click("legacy_staff_hud")
        click("staff_hud_mode_bossbar")
        assertEquals("help.settings.staff-hud", screen.id)

        open(HelpCenterPage.ROOT)
        pending.complete(true)
        paper.performTicks(2)
        assertEquals("help.root", screen.id)
    }

    @Test
    fun `interface settings use wardrobe visibility directly without dispatching a plugin command`() {
        open(HelpCenterPage.SETTINGS)
        click("settings_interface")
        val enabled = plain(screen.buttons.single { it.id.value == "setting_particles" }.label)
        click("setting_particles")
        paper.performTicks(2)
        assertFalse(particleView)
        assertFalse(plain(screen.buttons.single { it.id.value == "setting_particles" }.label) == enabled)
        click("setting_particles")
        paper.performTicks(2)
        assertTrue(particleView)
        assertEquals(enabled, plain(screen.buttons.single { it.id.value == "setting_particles" }.label))
        assertTrue(executed.isEmpty())
    }

    @Test
    fun `unavailable trails and particles do not offer nonfunctional controls`() {
        every { gateway.features() } returns HelpCenterFeature.entries.toSet() - setOf(HelpCenterFeature.TRAILS, HelpCenterFeature.WARDROBE_EFFECTS)
        open(HelpCenterPage.SETTINGS)
        click("settings_world")
        assertFalse(screen.buttons.any { it.id.value.startsWith("setting_trails") })
        assertEquals(5, screen.actionButtons().size)
        click("back")
        click("settings_interface")
        assertFalse(screen.buttons.any { it.id.value == "setting_particles" })
        assertTrue(executed.isEmpty())
    }

    @Test
    fun `flight shows real charge and isolates recharge selection from flight actions`() {
        open(HelpCenterPage.SETTINGS)
        click("settings_world")
        val trails = screen.buttons.single { it.id.value == "setting_trails_on" }
        assertTrue(plain(requireNotNull(trails.tooltip)).contains("протаптывают землю"))
        click("legacy_flight")
        assertEquals(3, screen.body.size)
        assertTrue(body().contains("50%"))
        assertTrue(body().contains("■■■■■■■■□□□□□□□□"))
        assertEquals("Включить полёт", plain(screen.buttons.first().label))
        assertEquals(listOf("legacy_flight_toggle", "legacy_flight_recharge", "flight_auto"), screen.actionButtons().map { it.id.value })
        click("flight_auto")
        assertEquals("help.settings.flight.recharge", screen.id)
        assertEquals(3, screen.actionButtons().size)
        assertTrue(body().contains("автоматически"))
        assertEquals(3, screen.actionButtons().map { plain(requireNotNull(it.tooltip)) }.distinct().size)
        click("back")
        assertEquals("help.settings.flight", screen.id)
        click("back")
        assertEquals("help.settings.section.world", screen.id)
    }

    @Test
    fun `missing flight data never fabricates a charge or enables an unknown mode`() {
        every { legacy.flightSnapshot(any()) } returns null
        open(HelpCenterPage.SETTINGS)
        click("settings_world")
        click("legacy_flight")
        assertTrue(body().contains("недоступны"))
        assertFalse(body().contains("%"))
        assertEquals("Полёт: неизвестно", plain(screen.buttons.first().label))
        click("legacy_flight_toggle")
        assertTrue(executed.isEmpty())
    }

    @Test
    fun `invalid charge disables toggle and explicit flight actions cannot invert another flight source`() {
        every { legacy.flightSnapshot(any()) } returns HelpCenterFlightSnapshot(Double.NaN, 0, false)
        open(HelpCenterPage.SETTINGS)
        click("settings_world")
        click("legacy_flight")
        assertTrue(body().contains("недоступны"))
        val unchanged = screenCount
        click("legacy_flight_toggle")
        assertEquals(unchanged, screenCount)
        io.mockk.verify(exactly = 0) { legacy.execute(player, any()) }
        every { legacy.flightSnapshot(any()) } returns HelpCenterFlightSnapshot(1_000.0, 1_000, false)
        every { legacy.execute(player, "flight-enable") } returns CompletableFuture.completedFuture(true)
        open(HelpCenterPage.SETTINGS)
        click("settings_world")
        click("legacy_flight")
        assertTrue(body().contains("100%"))
        click("legacy_flight_toggle")
        io.mockk.verify(exactly = 1) { legacy.execute(player, "flight-enable") }
        io.mockk.verify(exactly = 0) { legacy.execute(player, "flight-toggle") }
    }

    @Test
    fun `manual flight recharge opens inventory without immediately covering it with a dialog`() {
        open(HelpCenterPage.SETTINGS)
        click("settings_world")
        click("legacy_flight")
        val before = screenCount
        click("legacy_flight_recharge")
        assertEquals(listOf("cmi flightcharge recharge"), executed)
        assertEquals(9, player.openInventory.topInventory.size)
        assertEquals(before, screenCount)
        player.closeInventory()
        paper.performTicks(2)
        assertEquals("help.settings.flight", screen.id)
        assertEquals(before + 1, screenCount)
    }

    @Test
    fun `native plugin commands preserve the shared dialog flow`() {
        val destinations = listOf(
            Triple("root_activities", "events", "arcevents"),
            Triple("root_activities", "farms", "arcfarms"),
            Triple("highlights", "farms", "arcfarms"),
            Triple("root_activities", "giveaways", "giveaway"),
            Triple("", "jobs", "arcjobs dialog"),
            Triple("", "rank", "rank dialog"),
            Triple("", "quests", "quests"),
        )
        for ((entry, id, command) in destinations) {
            open(HelpCenterPage.ROOT)
            if (entry.isNotEmpty()) click(entry)
            val buttonId = if (entry.isEmpty()) id else "command_$id"
            assertFalse(
                screen.buttons.single { it.id.value == buttonId }.closeDialogBeforeAction,
                "$id must keep the parent dialog and cursor during native navigation",
            )
            val context = click(buttonId)
            assertEquals(command, executed.last())
            verify(exactly = 1) { context.reportOutcome("requested", null, "command:$id") }
        }
        open(HelpCenterPage.ACTIVITIES)
        assertTrue(screen.buttons.single { it.id.value == "command_vote" }.closeDialogBeforeAction)
    }

    @Test
    fun `remote worksites explain the sawmill portal and only dispatch spawn`() {
        every { gateway.features() } returns HelpCenterFeature.entries.toSet() - HelpCenterFeature.FARMS
        open(HelpCenterPage.ROOT)
        click("highlights")
        assertFalse(screen.buttons.any { it.id.value == "command_farms" })
        click("guide_farms")
        assertEquals("help.guide.farms", screen.id)
        assertEquals(listOf("command_spawn"), screen.buttons.map { it.id.value })
        click("back")
        assertEquals("help.highlights", screen.id)
        click("back")
        assertEquals("help.root", screen.id)
        click("root_activities")
        assertFalse(screen.buttons.any { it.id.value == "command_farms" })
        click("guide_farms")
        assertTrue(body().contains("Кедровый двор"))
        assertTrue(body().contains("печать для общего наряда"))
        assertEquals(listOf("command_spawn"), screen.buttons.map { it.id.value })
        click("back")
        assertEquals("help.category.activities", screen.id)
        click("guide_farms")
        click("command_spawn")
        assertEquals(listOf("spawn"), executed)
    }

    @Test
    fun `farm catalog reports dispatch failure and rechecks provider availability`() {
        every { gateway.execute(player, "arcfarms") } returns false
        open(HelpCenterPage.ROOT)
        click("root_activities")

        val failed = click("command_farms")
        verify(exactly = 1) { failed.reportOutcome("failed", "command_not_dispatched", "command:farms") }

        every { gateway.features() } returns HelpCenterFeature.entries.toSet() - HelpCenterFeature.FARMS
        val rejected = click("command_farms")
        verify(exactly = 1) { rejected.reportOutcome("rejected", "catalog_unavailable", "command:farms") }
        verify(exactly = 1) { gateway.execute(player, "arcfarms") }
    }

    @Test
    fun `book shop opens a dialog or the guide without dispatching a vendor command`() {
        open(HelpCenterPage.TECHNOLOGY)
        assertFalse(screen.buttons.single { it.id.value == "command_enchanter" }.closeDialogBeforeAction)
        click("command_enchanter")
        checkNotNull(shopReturn).invoke()
        assertEquals("help.enchantments", screen.id)
        click("back")
        assertEquals("help.category.technology", screen.id)
        shopAvailable = false
        click("command_enchanter")
        assertEquals("help.enchantments", screen.id)
        click("back")
        assertEquals("help.category.technology", screen.id)
        controller.openEnchanter(player)
        assertEquals("help.enchantments", screen.id)
        assertTrue(executed.isEmpty())
    }

    @Test
    fun `external inventory returns to the originating technology section once`() {
        player.addAttachment(paper.createSimplePlugin("MountsPermission"), "arc.mounts.use", true)
        open(HelpCenterPage.TECHNOLOGY)
        assertFalse(screen.buttons.single { it.id.value == "command_mounts" }.closeDialogBeforeAction)
        click("command_mounts")
        player.closeInventory()
        paper.performTicks(2)
        assertEquals("Технологии", plain(screen.title))
        open(HelpCenterPage.ROOT)
        player.openInventory(Bukkit.createInventory(null, 9))
        player.closeInventory()
        paper.performTicks(2)
        assertEquals("Главное меню", plain(screen.title))
    }

    @Test
    fun `legacy skills still return once on inventory close`() {
        every { gateway.openSkillsDialog(player) } returns false
        repeat(3) {
            open(HelpCenterPage.ROOT)
            click("skills")
            assertEquals("skills", executed.last())
            player.closeInventory()
            paper.performTicks(3)
            assertEquals("help.root", screen.id)
            assertFalse(screen.buttons.any { button -> button.id.value == "root_progress" })
        }
    }

    @Test
    @Suppress("INVISIBLE_MEMBER", "INVISIBLE_REFERENCE") // Native history and one-use action keys.
    fun `skills return to the actual menu or guide and preserve the search query`() {
        controller.close()
        val plugin = paper.createSimplePlugin("SkillsHistory")
        val profile = gateway.loadProfile(player, 3)
        player = spyk<Player>(player)
        every { player.isOnline } returns true
        every { player invokeNoArgs "closeDialog" } answers { dialogCloses++; Unit }
        every { gateway.loadProfile(player, any()) } returns profile
        val skill = AdaptSkillView("pickaxe", "Горное дело", "Добывайте руду киркой.", 1, 0.0, 10.0, emptyList())
        val dialog = AdaptDialog(read = { _, _ -> AdaptView(1, 1, listOf(skill)) }, learn = { _, _ -> error("Unexpected purchase") })
        every { gateway.openSkillsDialog(player) } answers { dialog.open(player); true }
        val connection = mockk<PlayerGameConnection>()
        every { connection.player } returns player
        val field = ArcMenus.javaClass.getDeclaredField("dialogRuntime").apply { isAccessible = true }
        val previous = field.get(ArcMenus)
        lateinit var actionKey: (PaperDialogActionId) -> String
        try {
            PaperDialogRuntime(plugin) { _, shown, session ->
                screen = shown
                actionKey = { session.key(it) }
            }.use { dialogs ->
                field.set(ArcMenus, dialogs)
                controller = newController(plugin, ai = false, runtime = dialogs)
                fun press(id: String? = null, input: String? = null) {
                    val button = if (id == null) requireNotNull(screen.exitButton) else screen.buttons.single { it.id.value == id }
                    button.closeDialogBeforeAction shouldBe false
                    val key = Key.key(actionKey(button.id))
                    val response = input?.let { value -> mockk<DialogResponseView> { every { getText(any()) } returns value } }
                    dialogs.onCustomClick(mockk {
                        every { commonConnection } returns connection
                        every { identifier } returns key
                        every { dialogResponseView } returns response
                    })
                    paper.performTicks(2)
                }
                open(HelpCenterPage.ROOT)
                plain(screen.buttons.single { it.id.value == "skills" }.tooltip) shouldContain "изучение способностей"
                press("skills")
                screen.id shouldBe "adapt.skills"
                press()
                screen.id shouldBe "help.root"
                press("search")
                press("search", "свободная сила")
                screen.buttons.first().id.value shouldBe "result_guide_skills"
                press("result_guide_skills")
                screen.id shouldBe "help.guide.skills"
                val article = body()
                article shouldContain "Бег и прыжки развивают Ловкость"
                article shouldContain "с небольшой задержкой. В креативе"
                article shouldContain "зелёный + у навыка"
                article shouldContain "Для «Автосбора» нужны 5-й уровень «Топоров» и 1 очко"
                article shouldContain "Каждый уровень способности стоит 1 очко"
                article shouldContain "Повышение любого навыка даёт опыт персонажа"
                article shouldContain "получаете общие очки"
                article.contains("знани", ignoreCase = true) shouldBe false
                press("command_skills")
                screen.id shouldBe "adapt.skills"
                press()
                screen.id shouldBe "help.guide.skills"
                every { gateway.features() } returns emptySet()
                press("command_skills")
                screen.id shouldBe "help.guide.skills"
                screen.buttons.none { it.id.value == "command_skills" } shouldBe true
                press()
                screen.id shouldBe "help.search"
                screen.inputs.single().initial shouldBe "свободная сила"
                verify(exactly = 2) { gateway.openSkillsDialog(player) }
                executed shouldBe emptyList()
                dialogCloses shouldBe 0
            }
        } finally {
            field.set(ArcMenus, previous)
        }
    }

    @Test
    fun `skills help aliases and local search share one guide even when the provider is absent`() {
        controller.close()
        controller = newController(paper.createSimplePlugin("SkillsGuide"), ai = false)
        for (alias in listOf("навыки", "skills")) {
            open(requireNotNull(HelpCenterPage.from(alias)))
            screen.id shouldBe "help.guide.skills"
            screen.buttons.any { it.id.value == "command_skills" } shouldBe true
        }
        every { gateway.features() } returns emptySet()
        for (query in listOf(
            "знания", "навыки", "/skills", "stats", "adapt", "общий уровень",
            "уровень персонажа", "опыт персонажа", "очки навыков", "знания навыка", "ловкость", "автосбор",
        )) {
            controller.search(player, query)
            paper.performTicks(2)
            screen.buttons.any { it.id.value == "result_guide_skills" } shouldBe true
            click("result_guide_skills")
            screen.buttons.none { it.id.value == "command_skills" } shouldBe true
            body() shouldContain "Как открывать способности и зарабатывать очки"
        }
        executed shouldBe emptyList()
    }

    @Test
    fun `enchantments open natively and return to the actual entry screen`() {
        repeat(3) {
            open(HelpCenterPage.ROOT)
            assertFalse(screen.buttons.any { it.id.value in setOf("enchants", "command_enchants") })
            click("highlights")
            assertFalse(screen.buttons.single { it.id.value == "command_enchants" }.closeDialogBeforeAction)
            click("command_enchants")
            assertEquals("help.enchantments", screen.id)
            click("back")
            assertEquals("help.highlights", screen.id)
            click("back")
            assertEquals("help.root", screen.id)
        }
        open(HelpCenterPage.TECHNOLOGY)
        click("command_enchants")
        assertEquals("help.enchantments", screen.id)
        click("back")
        assertEquals("help.category.technology", screen.id)
        assertTrue(executed.isEmpty())
        assertEquals(0, dialogCloses)
    }

    @Test
    fun `explicit navigation cancels a pending external inventory return`() {
        player.addAttachment(paper.createSimplePlugin("MountsPermission"), "arc.mounts.use", true)
        open(HelpCenterPage.TECHNOLOGY)
        click("command_mounts")
        controller.open(player, HelpCenterPage.PLAYERS)
        player.closeInventory()
        paper.performTicks(2)
        assertEquals("Игроки", plain(screen.title))
    }

    @Test
    fun `own home visibility shows the current state and dispatches the explicit opposite`() {
        for (isPublic in listOf(false, true)) {
            val home = ownHome("Дом-2", isPublic)
            controller.openHome(player, home)

            assertEquals("help.home", screen.id)
            assertEquals(2, screen.columns)
            assertTrue(body().contains("Доступ"))
            assertTrue(body().contains(if (isPublic) "Публичный" else "Личный"))
            assertEquals(listOf("teleport", "visibility", "rename", "description", "relocate", "delete"), screen.buttons.map { it.id.value })
            val visibility = screen.buttons.single { it.id.value == "visibility" }
            assertEquals(if (isPublic) "Сделать личным" else "Сделать публичным", plain(visibility.label))
            assertEquals(if (isPublic) "#c4abff" else "#a5e3b4", visibility.label.color()?.asHexString()?.lowercase())
            assertEquals("#e8dfd2", visibility.tooltip.color()?.asHexString()?.lowercase())
            assertFalse(visibility.closeDialogBeforeAction)
            val sent = executed.size
            click("visibility")
            assertEquals("help.home.privacy", screen.id)
            assertTrue(body().contains("телепортироваться"))
            assertEquals(sent, executed.size)
            click("privacy_confirm")
            val target = if (isPublic) "private" else "public"
            assertEquals("huskhomes:edithome ${home.id} privacy $target", executed.last())
        }
        assertEquals(2, executed.size)
        verify(exactly = 0) { gateway.loadHomes(any(), any()) }
    }

    @Test
    fun `home visibility action is hidden unless both provider permissions are granted`() {
        val permissions = player.addAttachment(paper.createSimplePlugin("HomePermissions"))
        for ((canEdit, canChangePrivacy) in listOf(false to false, true to false, false to true)) {
            permissions.setPermission("huskhomes.command.edithome", canEdit)
            permissions.setPermission("huskhomes.command.edithome.privacy", canChangePrivacy)
            for (isPublic in listOf(false, true)) {
                controller.openHome(player, ownHome("home", isPublic))
                assertFalse(screen.buttons.any { it.id.value == "visibility" })
                assertTrue(body().contains(if (isPublic) "Публичный" else "Личный"))
            }
        }
        assertTrue(executed.isEmpty())
    }

    @Test
    fun `public homes are browsed and confirmed inside native dialogs`() {
        val home = HelpCenterHome(UUID.randomUUID(), UUID.randomUUID(), "Foll", "База", "survival", "world",
            10.0, 70.0, -20.0, true, "Магазин и сад")
        every { gateway.loadPublicHomes(player, any()) } returns CompletableFuture.completedFuture(listOf(home))
        every { gateway.loadHome(home.id, any()) } returns CompletableFuture.completedFuture(home)
        for (server in listOf("survival", "spawn")) {
            every { gateway.serverName } returns server
            open(HelpCenterPage.TRAVEL)
            click("public_homes")
            assertEquals("help.travel.public-homes", screen.id)
            click("public_home_0")
            assertEquals("help.travel.public-home", screen.id)
            assertTrue(body().contains("Foll"))
            assertTrue(body().contains("Магазин и сад"))
            click("teleport")
        }
        assertEquals(List(2) { "huskhomes:phome Foll.${home.id}" }, executed)
    }

    @Test
    fun `home point uses the configured local or remote world alias and keeps each coordinate triple together`() {
        val home = ownHome().copy(x = -234.5, y = 65.0, z = 1072.0)
        every { gateway.loadHomes(player, any()) } returns CompletableFuture.completedFuture(HelpCenterHomes(listOf(home), 1, 2))
        open(HelpCenterPage.HOMES)
        assertEquals("Ванильный мир  ·  -235, 65, 1072", plain(screen.buttons.first().tooltip))
        click("home_0")
        assertTrue(body().contains("Ванильный мир  ·  -235, 65, 1072"))
        assertFalse(body().contains("survival") || body().contains("vanilla"))
        click("relocate")
        assertTrue(body().contains("Ванильный мир  ·  -235, 65, 1072"))
        assertTrue(body().contains("Обычный мир  ·  "))
        assertFalse(body().contains("survival") || body().contains("vanilla"))
        controller.openHome(player, home.copy(world = "custom_348", x = -29999980.0, y = -64.0, z = 29999980.0))
        assertTrue(body().contains("Цветущий лес"))
        assertTrue(body().contains("-29999980, -64, 29999980"))
        assertFalse(body().contains("custom_348"))
    }

    @Test
    fun `server name restrictions keep the edit form available for a different name`() {
        every { gateway.hasSetHomeCommand() } returns false
        every { gateway.acceptsHomeName("Маяк") } returns false
        open(HelpCenterPage.HOMES)
        assertFalse(screen.buttons.any { it.id.value == "create_home" })
        val home = ownHome()
        controller.openHome(player, home)
        click("rename")
        click("save", "Маяк")
        assertEquals("Маяк", screen.inputs.single().initial)
        assertTrue(executed.isEmpty())
        click("save", "Beacon")
        assertEquals(listOf("huskhomes:edithome ${home.id} rename Beacon"), executed)
    }

    @Test
    fun `a public Bedrock owner is resolved by UUID with both public and regular travel permission`() {
        val home = otherHome(HelpCenterHomeOwner(UUID.randomUUID(), ".Guest", 1), public = true)
        every { gateway.loadPublicHomes(player, any()) } returns CompletableFuture.completedFuture(listOf(home))
        open(HelpCenterPage.PUBLIC_HOMES)
        click("public_home_0")
        click("teleport")
        assertEquals(listOf("huskhomes:home ${home.id}"), executed)
        player.addAttachment(paper.createSimplePlugin("NoHomeTravel"), "huskhomes.command.home", false)
        open(HelpCenterPage.PUBLIC_HOMES)
        click("public_home_0")
        assertFalse(screen.buttons.any { it.id.value == "teleport" })
        assertEquals(1, executed.size)
    }

    private fun grantHomeAdmin(): org.bukkit.permissions.PermissionAttachment =
        player.addAttachment(paper.createSimplePlugin("HomeAdmin")).also { permissions ->
            permissions.setPermission("arc.admin", true)
            for (command in listOf("homelist", "home", "edithome", "delhome")) {
                permissions.setPermission("huskhomes.command.$command.other", true)
            }
        }

    private fun otherHome(owner: HelpCenterHomeOwner, name: String = "База", public: Boolean = false) =
        HelpCenterHome(UUID.randomUUID(), owner.id, owner.name, name, "survival", "vanilla",
            -0.5, 65.0, 900.5, public, "Дом <red>у реки").also { home ->
            every { gateway.loadHome(home.id, any()) } returns CompletableFuture.completedFuture(home)
        }

    @Test
    fun `ordinary players cannot browse private homes even from a stale or misrouted entry`() {
        val owner = HelpCenterHomeOwner(UUID.randomUUID(), "Other", 1)
        val home = otherHome(owner)
        every { gateway.loadHomes(player, any()) } returns CompletableFuture.completedFuture(HelpCenterHomes(listOf(home), 1, 2))
        every { gateway.loadPublicHomes(player, any()) } returns CompletableFuture.completedFuture(listOf(home))
        open(HelpCenterPage.TRAVEL)
        assertFalse(screen.buttons.any { it.id.value == "manage_homes" })
        click("my_homes")
        assertFalse(screen.buttons.any { it.id.value == "home_0" })
        click("public_homes")
        assertFalse(screen.buttons.any { it.id.value.startsWith("public_home_") })
        controller.openHome(player, home)
        assertEquals("help.homes.notice", screen.id)
        assertFalse(body().contains("Other"))
        verify(exactly = 0) { gateway.loadHomeOwners(any(), any()) }
        verify(exactly = 0) { gateway.loadOwnerHomes(any(), any()) }
        assertTrue(executed.isEmpty())
    }

    @Test
    fun `public search shows owner and keeps literal description but a newly private home is never visited`() {
        val homes = (0..10).map {
            otherHome(HelpCenterHomeOwner(UUID.randomUUID(), "Player$it", 1), public = true)
        }
        every { gateway.loadPublicHomes(player, any()) } returns CompletableFuture.completedFuture(homes)
        open(HelpCenterPage.PUBLIC_HOMES)
        assertEquals(4, screen.buttons.count { it.id.value.startsWith("public_home_") })
        click("next")
        assertTrue(plain(screen.buttons.first().label).contains("Player4"))
        click("previous")
        click("search")
        click("search", "yEr10")
        assertTrue(plain(screen.buttons.first().label).contains("Player10"))
        click("public_home_0")
        assertEquals(listOf("teleport"), screen.buttons.map { it.id.value })
        assertTrue(body().contains("Дом <red>у реки"))
        val home = homes.last()
        every { gateway.loadHome(home.id, any()) } returns CompletableFuture.completedFuture(home.copy(isPublic = false))
        click("teleport")
        assertEquals("help.homes.notice", screen.id)
        assertTrue(executed.isEmpty())
        open(HelpCenterPage.PUBLIC_HOMES)
        click("next")
        click("next")
        click("public_home_2")
        assertEquals("help.homes.notice", screen.id)
        assertFalse(body().contains("у реки"))
    }

    @Test
    fun `owner pages keep all saved homes and reject a replaced or relocated point even inside a block`() {
        val homes = (0..12).map { ownHome("Точка%02d".format(it), it == 12) }
        every { gateway.loadHomes(player, any()) } returns CompletableFuture.completedFuture(HelpCenterHomes(homes, 13, 13))
        open(HelpCenterPage.HOMES)
        repeat(3) { click("next") }
        val home = homes.last()
        assertTrue(plain(screen.buttons.first().label).contains("Точка12"))
        assertTrue(plain(screen.buttons.first().label).contains("Публичный"))
        click("home_0")
        click("delete")
        every { gateway.loadHome(home.id, any()) } returns CompletableFuture.completedFuture(home.copy(id = UUID.randomUUID()))
        click("delete_confirm")
        assertEquals("help.homes.notice", screen.id)
        controller.openHome(player, home)
        every { gateway.loadHome(home.id, any()) } returns CompletableFuture.completedFuture(home.copy(x = home.x + 0.1))
        click("teleport")
        assertEquals("help.homes.notice", screen.id)
        assertTrue(executed.isEmpty())
    }

    @Test
    fun `admin can find offline owners as well as zero home players without crossing owner boundaries`() {
        grantHomeAdmin()
        val offline = HelpCenterHomeOwner(UUID.randomUUID(), "Sleepy", 1, activeMillis = 3_720_000)
        val zero = HelpCenterHomeOwner(UUID.randomUUID(), "Empty", 0)
        val others = (0..6).map { HelpCenterHomeOwner(UUID.randomUUID(), "Local$it", 1, true) }
        val home = otherHome(offline)
        every { gateway.loadHomeOwners(player, any()) } returns CompletableFuture.completedFuture(others + listOf(offline, zero))
        every { gateway.loadOwnerHomes(offline, any()) } returns CompletableFuture.completedFuture(listOf(home, otherHome(zero, "Чужой")))
        every { gateway.loadOwnerHomes(zero, any()) } returns CompletableFuture.completedFuture(emptyList())
        open(HelpCenterPage.TRAVEL)
        click("manage_homes")
        assertEquals("help.homes.players", screen.id)
        click("next")
        assertFalse(screen.buttons.any { plain(it.label).contains("Empty") })
        click("filter")
        click("search", "mpTy")
        click("player_0")
        assertTrue(body().contains("Нет сохранённых домов"))
        click("back")
        assertEquals("mpTy", screen.inputs.single().initial)
        click("clear")
        click("search", "SLee")
        assertTrue(plain(screen.buttons.first().tooltip).contains("1 ч 2 мин"))
        click("player_0")
        assertEquals(1, screen.buttons.count { it.id.value.startsWith("home_") })
        click("home_0")
        assertEquals("help.home.admin", screen.id)
        assertTrue(body().contains(offline.name))
        click("teleport")
        assertEquals(listOf("huskhomes:home ${home.id}"), executed)
    }

    @Test
    fun `admin manages a reserved name through the exact UUID in creative with explicit confirmations`() {
        grantHomeAdmin()
        player.gameMode = org.bukkit.GameMode.CREATIVE
        val owner = HelpCenterHomeOwner(UUID.randomUUID(), "Owner", 1)
        val home = otherHome(owner, "all")
        every { gateway.loadHomeOwners(player, any()) } returns CompletableFuture.completedFuture(listOf(owner))
        every { gateway.loadOwnerHomes(owner, any()) } returns CompletableFuture.completedFuture(listOf(home))
        fun card() {
            open(HelpCenterPage.TRAVEL)
            click("manage_homes")
            click("player_0")
            click("home_0")
        }
        card()
        click("rename")
        click("save", "bad name")
        assertEquals("help.home.rename", screen.id)
        assertTrue(executed.isEmpty())
        click("save", "Маяк")
        card()
        click("description")
        click("save", "Новый текст")
        card()
        click("visibility")
        assertTrue(body().contains("Owner"))
        assertEquals(2, executed.size)
        click("privacy_confirm")
        card()
        click("relocate")
        assertTrue(body().contains("-1, 65, 900"))
        assertTrue(body().contains("Куда"))
        assertEquals(3, executed.size)
        click("relocate_confirm")
        card()
        click("delete")
        assertTrue(body().contains("Owner"))
        assertEquals(4, executed.size)
        click("delete_confirm")
        assertEquals(listOf(
            "huskhomes:edithome ${home.id} rename Маяк", "huskhomes:edithome ${home.id} description Новый текст",
            "huskhomes:edithome ${home.id} privacy public", "huskhomes:edithome ${home.id} relocate",
            "huskhomes:delhome ${home.id}",
        ), executed)
    }

    @Test
    fun `admin access and provider permissions are checked again after asynchronous reads`() {
        val permissions = grantHomeAdmin()
        val owner = HelpCenterHomeOwner(UUID.randomUUID(), "Owner", 1)
        val home = otherHome(owner)
        val pending = CompletableFuture<List<HelpCenterHomeOwner>>()
        every { gateway.loadHomeOwners(player, any()) } returns pending
        every { gateway.loadOwnerHomes(owner, any()) } returns CompletableFuture.completedFuture(listOf(home))
        open(HelpCenterPage.TRAVEL)
        click("manage_homes")
        permissions.setPermission("arc.admin", false)
        pending.complete(listOf(owner))
        paper.performTicks(2)
        assertEquals("help.homes.notice", screen.id)
        permissions.setPermission("arc.admin", true)
        permissions.setPermission("huskhomes.command.edithome.other", false)
        open(HelpCenterPage.TRAVEL)
        click("manage_homes")
        click("player_0")
        click("home_0")
        assertEquals(listOf("teleport", "delete"), screen.buttons.map { it.id.value })
        click("delete")
        val deferred = CompletableFuture<HelpCenterHome?>()
        every { gateway.loadHome(home.id, any()) } returns deferred
        click("delete_confirm")
        permissions.setPermission("huskhomes.command.delhome.other", false)
        deferred.complete(home)
        paper.performTicks(2)
        assertEquals("help.homes.notice", screen.id)
        assertTrue(executed.isEmpty())
    }

    @Test
    fun `leaving or moving during pending confirmation cannot change a different location`() {
        val home = ownHome()
        controller.openHome(player, home)
        click("relocate")
        player.teleport(player.location.add(10.0, 0.0, 0.0))
        click("relocate_confirm")
        assertEquals("help.home.relocate", screen.id)
        assertTrue(body().contains("сменили место"))
        val deferred = CompletableFuture<HelpCenterHome?>()
        every { gateway.loadHome(home.id, any()) } returns deferred
        click("relocate_confirm")
        open(HelpCenterPage.ROOT)
        deferred.complete(home)
        paper.performTicks(2)
        assertEquals("help.root", screen.id)
        assertTrue(executed.isEmpty())
    }

    @Test
    fun `failed directory is retryable without blocking travel or leaking any targets`() {
        grantHomeAdmin()
        every { gateway.loadHomeOwners(player, any()) } returns CompletableFuture.failedFuture(IllegalStateException("private data"))
        open(HelpCenterPage.TRAVEL)
        click("manage_homes")
        assertTrue(body().contains("Не удалось"))
        assertFalse(body().contains("private data"))
        every { gateway.loadHomeOwners(player, any()) } returns CompletableFuture.completedFuture(emptyList())
        click("retry")
        assertEquals("help.homes.players", screen.id)
        assertTrue(body().contains("Совпадений нет"))
        click("back")
        assertEquals("help.travel", screen.id)
        assertTrue(executed.isEmpty())
    }

    @Test
    fun `all three cells independently toggle the two warp sections and preserve the player catalog`() {
        open(HelpCenterPage.WARPS)
        assertEquals("Варпы", plain(screen.title))
        assertEquals(3, screen.columns)
        fun ids() = screen.buttons.map { it.id.value }
        val places = listOf("farm", "dungeons", "forge", "workshop", "restaurant", "stables", "auction", "bank",
            "museum", "guild", "casino", "end").map { "place_$it" }
        assertEquals(places, ids().filter { it.startsWith("place_") })
        assertTrue(screen.buttons.all { it.width == 98 })
        assertTrue(screen.buttons.chunked(3).all { row -> row.sumOf { it.width } + 2 * (row.size - 1) <= 320 - 20 })
        for ((key, full) in mapOf("workshop" to "Мастерская мебели", "museum" to "Музей механик", "guild" to "Гильдия работ")) {
            val button = screen.buttons.single { it.id.value == "place_$key" }
            plain(button.label) shouldBe full.substringBefore(' ')
            plain(button.tooltip).substringBefore('\n') shouldBe full
            plain(button.tooltip).substringAfter('\n', "").isNotBlank() shouldBe true
        }
        assertEquals(0, ids().indexOf("player_warps") % 3)
        verify(exactly = 0) { gateway.loadWarps(player) }
        click("server_warps_right")
        val headings = listOf("server_warps", "server_warps_center", "server_warps_right", "player_warps", "player_warps_center", "player_warps_right")
        assertEquals(headings, ids())
        click("player_warps_center")
        assertTrue("retry" in ids() && "place_farm" !in ids())
        click("server_warps")
        assertTrue("retry" in ids() && "place_farm" in ids())
        click("player_warps_right")
        assertTrue("retry" !in ids() && "place_farm" in ids())
        verify(exactly = 2) { gateway.loadWarps(player) }
        verify(exactly = 0) { gateway.travelTo(any(), any()) }
        assertEquals(0, dialogCloses)
    }

    @Test
    fun `End warp is reachable from travel and rechecks the same route as the command`() {
        open(HelpCenterPage.TRAVEL)
        click("warps")
        val button = screen.buttons.single { it.id.value == "place_end" }
        plain(button.label) shouldBe "Энд"
        plain(button.tooltip) shouldContain "/warp end"
        every { gateway.serverWarps(player) } returns listOf(ServerWarp.MUSEUM)
        val stale = click("place_end")
        verify { stale.reportOutcome("rejected", "destination_unavailable", "place:end") }
        screen.buttons.none { it.id.value == "place_end" } shouldBe true
        controller.travelToPlace(player, ServerWarp.END) shouldBe false
        verify(exactly = 0) { gateway.travelTo(any(), any()) }
        dialogCloses shouldBe 0

        every { gateway.serverWarps(player) } returns ServerWarp.entries
        open(HelpCenterPage.WARPS)
        val requested = click("place_end")
        verify { requested.reportOutcome("requested", null, "place:end") }
        verify(exactly = 1) { gateway.travelTo(player, ServerWarp.END) }
        dialogCloses shouldBe 1
        executed.isEmpty() shouldBe true
    }

    @Test
    fun `server warp uses only the selected destination after revalidation and keeps failures navigable`() {
        open(HelpCenterPage.COMMANDS)
        click("search", "/warps")
        click("result_places")
        assertEquals("help.travel.warps", screen.id)
        every { gateway.serverWarps(player) } returns listOf(ServerWarp.FARM)
        val stale = click("place_museum")
        verify { stale.reportOutcome("rejected", "destination_unavailable", "place:museum") }
        verify(exactly = 0) { gateway.travelTo(any(), any()) }
        assertFalse(screen.buttons.any { it.id.value == "place_museum" })
        every { gateway.travelTo(player, ServerWarp.FARM) } returns false
        val failed = click("place_farm")
        verify { failed.reportOutcome("failed", "travel_failed", "place:farm") }
        assertEquals(0, dialogCloses)
        every { gateway.serverWarps(player) } returns ServerWarp.entries
        open(HelpCenterPage.WARPS)
        val requested = click("place_museum")
        verify(exactly = 1) { gateway.travelTo(player, ServerWarp.MUSEUM) }
        verify { requested.reportOutcome("requested", null, "place:museum") }
        assertEquals(1, dialogCloses)
        assertTrue(executed.isEmpty())
    }

    @Test
    fun `unavailable player data does not hide server places and retry stays on the expanded section`() {
        every { gateway.loadWarps(player) } throws IllegalStateException("test provider offline")
        open(HelpCenterPage.WARPS)
        click("player_warps")
        assertTrue(screen.buttons.any { it.id.value == "place_farm" })
        assertTrue(screen.buttons.any { plain(it.label) == "Сбой загрузки" })
        every { gateway.loadWarps(player) } returns emptyList()
        click("retry")
        assertTrue(screen.buttons.any { plain(it.label) == "Нет варпов" })
        assertEquals(0, dialogCloses)
    }

    @Test
    fun `player section excludes legacy unfinished locations and server entries before counting pages`() {
        val places = (1..15).map { index ->
            HelpCenterWarp(index.toLong(), "Лавка $index", "Foll", "survival", "vanilla",
                1.0, 70.0, 3.0, null)
        }
        val first = places.first()
        every { gateway.loadWarps(player) } returns listOf(
            first.copy(id = 100, name = "Mineshaft"),
            first.copy(id = 101, name = "WOOD"),
            first.copy(id = 102, name = "spawn", serverOwned = true),
            first.copy(id = 103, name = "mine1", server = "spawn", world = "rc_atelier_compact_mine"),
            first.copy(id = 104, name = "Двор", server = "spawn", world = "minecraft:rc_atelier_cedar_sawmill"),
            first.copy(id = 105, name = "Лифт", server = "spawn", world = "RC_ATELIER_DEEPWORKS"),
            first.copy(id = 106, name = "Доски", server = "spawn", world = "rc_atelier_lumberyard"),
        ) + places
        assertTrue(first.copy(name = "mine1", world = "mining").visibleInPlayerSection)
        assertTrue(first.copy(name = "Лес", server = "spawn", world = "sp11").visibleInPlayerSection)
        open(HelpCenterPage.WARPS)
        click("player_warps")
        assertEquals(15, screen.buttons.count { it.id.value.startsWith("warp_") })
        assertFalse(screen.buttons.any { it.id.value == "warps_next" })
        click("warp_0")
        assertEquals(first.name, plain(screen.title))
    }

    @Test
    fun `warps use paginated native cards without opening inventory`() {
        every { gateway.loadWarps(player) } returns (1..16).map { index ->
            HelpCenterWarp(index.toLong(), "Место $index", "Foll", "survival", "vanilla",
                1.0, 70.0, 3.0, "<red>Буквальное описание")
        }
        open(HelpCenterPage.TRAVEL)
        click("warps")
        assertEquals("help.travel.warps", screen.id)
        click("server_warps")
        click("player_warps")
        assertFalse(screen.buttons.first().closeDialogBeforeAction)
        assertEquals(15, screen.buttons.count { it.id.value.startsWith("warp_") })
        fun page() = plain(screen.buttons.single { it.id.value == "warps_page" }.label)
        assertEquals("1/2", page())
        click("warps_next")
        assertEquals("2/2", page())
        assertEquals(1, screen.buttons.count { it.id.value.startsWith("warp_") })
        click("warp_0")
        assertEquals("help.travel.warp", screen.id)
        assertTrue(body().contains("Foll"))
        body().contains("Стоимость") shouldBe false
        body().contains("монет") shouldBe false
        screen.buttons.map { it.id.value } shouldBe listOf("teleport", "reviews")
        verify(exactly = 0) { gateway.loadWarpReviews(any(), any()) }
        assertTrue(body().contains("<red>Буквальное описание"))
        every { gateway.loadWarpReviews(player, any()) } returns HelpCenterWarpReviews(emptyList(), canReview = false)
        click("reviews")
        body() shouldContain "Отзывов пока нет"
        screen.buttons.isEmpty() shouldBe true
        click("back")
        screen.id shouldBe "help.travel.warp"
        click("back")
        assertEquals("2/2", page())
        assertFalse(screen.buttons.any { it.id.value == "place_farm" })
        assertTrue(screen.buttons.any { it.id.value == "warp_0" })
        click("warps_previous")
        assertEquals("1/2", page())
        assertTrue(executed.isEmpty())
    }

    @Test
    fun `warp reviews keep literal comments and ratings on their own pages and recover from a failed read`() {
        val warp = HelpCenterWarp(1, "Маяк", "Foll", "survival", "vanilla", 1.0, 70.0, 3.0, null)
        every { gateway.loadWarps(player) } returns listOf(warp)
        every { gateway.loadWarpReviews(player, warp) } returns null
        open(HelpCenterPage.WARPS)
        click("player_warps")
        click("warp_0")
        click("reviews")
        screen.id shouldBe "help.travel.warp.reviews"
        body() shouldContain "Не удалось загрузить"
        screen.buttons.map { it.id.value } shouldBe listOf("retry")
        every { gateway.loadWarpReviews(player, warp) } returns HelpCenterWarpReviews(listOf(
            HelpCenterWarpReview("Frost", 5, "<red>Вид на море", mine = false),
            HelpCenterWarpReview("Rain", 3, null, mine = false),
            HelpCenterWarpReview("Last", 4, "Есть маяк", mine = false),
        ), canReview = false)
        click("retry")
        body() shouldContain "<red>Вид на море"
        body() shouldContain "4,0 из 5"
        body() shouldContain "Rain"
        body().contains("Last") shouldBe false
        screen.buttons.map { it.id.value } shouldBe listOf("reviews_next")
        click("reviews_next")
        body() shouldContain "Last"
        screen.buttons.map { it.id.value } shouldBe listOf("reviews_previous")
        every { gateway.loadWarpReviews(player, warp) } throws IllegalStateException("cache not ready")
        click("reviews_previous")
        body() shouldContain "Не удалось загрузить"
        click("back")
        screen.id shouldBe "help.travel.warp"
        click("teleport")
        verify(exactly = 1) { gateway.teleportWarp(player, warp) }
        dialogCloses shouldBe 1
    }

    @Test
    fun `rejected warp reviews retain the draft and never submit an invalid score or comment`() {
        val warp = HelpCenterWarp(27, "Порт", "Foll", "survival", "vanilla", 1.0, 70.0, 3.0, null)
        every { gateway.loadWarps(player) } returns listOf(warp)
        every { gateway.loadWarpReviews(player, warp) } returns HelpCenterWarpReviews(emptyList(), canReview = true)
        open(HelpCenterPage.WARPS)
        click("player_warps")
        click("warp_0")
        click("reviews")
        plain(screen.buttons.single().label) shouldContain "Оставить отзыв"
        click("write_review")
        screen.inputs.single().maxLength shouldBe 50
        screen.numberInputs.single().let { listOf(it.start, it.end, it.step) shouldBe listOf(1f, 5f, 1f) }
        for (rating in listOf(null, 0f, 2.5f, 6f, Float.NaN, Float.POSITIVE_INFINITY)) {
            click("submit_review", "Отзыв", rating)
            screen.id shouldBe "help.travel.warp.review"
            screen.inputs.single().initial shouldBe "Отзыв"
            body() shouldContain "от 1 до 5"
        }
        for (comment in listOf("  ", "д".repeat(51), "две\nстроки")) {
            click("submit_review", comment, 5f)
            screen.numberInputs.single().initial shouldBe 5f
            body() shouldContain "до 50"
        }
        verify(exactly = 0) { gateway.submitWarpReview(any(), any(), any(), any()) }
        val text = "д".repeat(50)
        every { gateway.submitWarpReview(player, warp, 1, text) } returns false
        val rejected = click("submit_review", text, 1f)
        verify(exactly = 1) { rejected.reportOutcome("rejected", "review_rejected", "warp:27") }
        body() shouldContain "отклонён"
        screen.inputs.single().initial shouldBe text
        screen.numberInputs.single().initial shouldBe 1f
        every { gateway.submitWarpReview(player, warp, 1, text) } throws IllegalStateException("offline")
        val failed = click("submit_review", text, 1f)
        verify(exactly = 1) { failed.reportOutcome("failed", "review_request_failed", "warp:27") }
        body() shouldContain "Не удалось отправить"
        screen.inputs.single().initial shouldBe text
        click("back")
        screen.id shouldBe "help.travel.warp.reviews"
        dialogCloses shouldBe 0
    }

    @Test
    fun `dispatch alone does not confirm a warp review when the cached comment or rating differs`() {
        val warp = HelpCenterWarp(13, "Маяк", "Foll", "survival", "vanilla", 1.0, 70.0, 3.0, null)
        every { gateway.loadWarps(player) } returns listOf(warp)
        var old = HelpCenterWarpReview("Viewer", 4, "Море", mine = true)
        every { gateway.loadWarpReviews(player, warp) } answers { HelpCenterWarpReviews(listOf(old), canReview = true) }
        every { gateway.submitWarpReview(player, warp, any(), any()) } returns true
        open(HelpCenterPage.WARPS)
        click("player_warps")
        click("warp_0")
        click("reviews")
        for (next in listOf(old.copy(rating = 5), old.copy(rating = 5, comment = "Порт"))) {
            click("write_review")
            val sent = click("submit_review", requireNotNull(next.comment), next.rating.toFloat())
            verify(exactly = 1) { sent.reportOutcome("requested", null, "warp:13") }
            body() shouldContain "не подтверждена"
            screen.buttons.map { it.id.value } shouldBe listOf("retry")
            old = next
            click("retry")
            screen.buttons.map { it.id.value } shouldBe listOf("write_review")
            body().contains("не подтверждена") shouldBe false
        }
        verify(exactly = 2) { gateway.submitWarpReview(player, warp, any(), any()) }
    }

    @Test
    @Suppress("INVISIBLE_MEMBER", "INVISIBLE_REFERENCE") // Real one-use actions and history footer, with Core's headless presenter.
    fun `native warp reviews return to the same shop card and search after repeated edits`() {
        controller.close()
        val plugin = paper.createSimplePlugin("ShopReviews")
        player = spyk<Player>(player)
        every { player.isOnline } returns true
        every { player invokeNoArgs "closeDialog" } answers { dialogCloses++; Unit }
        val shop = HelpCenterWarp(9, "Маяк", "Sailor", "spawn", "world", 1.0, 2.0, 3.0,
            "Корабли", fromShops = true, ownerId = UUID(1, 2))
        every { gateway.loadShopWarps(player) } returns listOf(shop)
        var entries = emptyList<HelpCenterWarpReview>()
        every { gateway.loadWarpReviews(player, shop) } answers { HelpCenterWarpReviews(entries, canReview = true) }
        every { gateway.submitWarpReview(player, shop, any(), any()) } answers {
            entries = listOf(HelpCenterWarpReview("Viewer", thirdArg(), arg(3), mine = true))
            true
        }
        val connection = mockk<PlayerGameConnection>()
        every { connection.player } returns player
        lateinit var actionKey: (PaperDialogActionId) -> String
        PaperDialogRuntime(plugin) { _, shown, session ->
            screen = shown
            actionKey = { session.key(it) }
        }.use { dialogs ->
            controller = newController(plugin, runtime = dialogs)
            fun press(id: String, input: String? = null, rating: Float? = null) {
                val button = (screen.buttons + listOfNotNull(screen.exitButton)).single { it.id.value == id }
                button.closeDialogBeforeAction shouldBe false
                val key = Key.key(actionKey(button.id))
                val response = input?.let { value -> mockk<DialogResponseView> {
                    every { getText(any()) } returns value
                    every { getFloat(any()) } returns rating
                } }
                dialogs.onCustomClick(mockk {
                    every { commonConnection } returns connection
                    every { identifier } returns key
                    every { dialogResponseView } returns response
                })
                paper.performTicks(2)
            }
            dialogs.beginFlow(player)
            open(HelpCenterPage.SHOPS)
            press("search_submit", "Маяк")
            press("shop_0", "Маяк")
            press("reviews")
            repeat(3) { index ->
                press("write_review")
                if (index > 0) {
                    screen.inputs.single().initial shouldBe "Отзыв $index"
                    screen.numberInputs.single().initial shouldBe index.toFloat()
                }
                press("submit_review", "  ", 2f)
                press("submit_review", "Отзыв", 2.5f)
                press("submit_review", "  Отзыв ${index + 1}  ", (index + 1).toFloat())
                screen.id shouldBe "help.travel.warp.reviews"
                body().contains("подтверждена") shouldBe false
                body() shouldContain "Отзыв ${index + 1}"
                plain(screen.buttons.single().label) shouldContain "Изменить отзыв"
            }
            verify(exactly = 3) { gateway.submitWarpReview(player, shop, any(), any()) }
            press("back")
            screen.id shouldBe "help.travel.warp"
            press("back")
            screen.id shouldBe "help.trade.shops"
            screen.inputs.single().initial shouldBe "Маяк"
            dialogCloses shouldBe 0
            executed.isEmpty() shouldBe true
        }
    }

    @Test
    fun `changed warp does not dispatch a stale teleport and remains a native error`() {
        every { gateway.loadWarps(player) } returns listOf(
            HelpCenterWarp(1, "Farm", "Foll", "survival", "vanilla", 1.0, 70.0, 3.0,
                null),
        )
        every { gateway.teleportWarp(player, any()) } returns false
        open(HelpCenterPage.WARPS)
        click("player_warps")
        click("warp_0")
        assertFalse(screen.buttons.single { it.id.value == "teleport" }.closeDialogBeforeAction)
        val teleport = click("teleport")
        verify(exactly = 1) { teleport.reportOutcome("rejected", "revalidation_failed", "warp:1") }
        assertEquals("help.travel.warp", screen.id)
        assertTrue(body().contains("изменились"))
        assertEquals(0, dialogCloses)
        assertEquals(listOf("refresh"), screen.buttons.map { it.id.value })
        assertTrue(executed.isEmpty())
    }

    @Test
    fun `server places stay public when permission to browse player warps is absent or revoked`() {
        open(HelpCenterPage.WARPS)
        player.addAttachment(paper.createSimplePlugin("WarpDenied")).setPermission("pw.warp", false)
        click("player_warps")
        assertTrue(screen.buttons.none { it.id.value == "player_warps" })
        open(HelpCenterPage.TRAVEL)
        assertTrue(screen.buttons.any { it.id.value == "warps" })
        open(HelpCenterPage.WARPS)
        assertTrue(screen.buttons.any { it.id.value == "place_museum" })
        assertFalse(screen.buttons.any { it.id.value == "player_warps" })
        verify(exactly = 0) { gateway.loadWarps(player) }
    }

    @Test
    fun `main menu and search catalog retain readable captions without decorative Unicode prefixes`() {
        player.addAttachment(paper.createSimplePlugin("MainLabels"), "arcjustteams.use", true)
        player.addAttachment(paper.createSimplePlugin("MountLabels"), "arc.mounts.use", true)
        open(HelpCenterPage.ROOT)
        assertEquals(listOf("Мой профиль", "Особенности сервера ›", "Дома и телепорты", "Приваты", "Кланы",
            "Торговля", "Активности", "Данжи", "Работы", "Ранги", "Квесты", "Навыки",
            "Помощь", "Поиск", "Настройки", "Что я могу продать?", "", ""), screen.buttons.map { plain(it.label) })
        click("highlights")
        assertEquals(listOf("Путевые якоря ›", "Рюкзаки ›", "Шкафы ›",
            "Зачарования ›", "Маунты ›", "Рабочие смены ›", "Мебель ›", "Огород ›", "Рыбалка ›", "Завод ›"),
            screen.buttons.map { plain(it.label) })
        click("back")
        click("search")
        assertEquals(listOf("Найти", "Справочник ›", "Главное меню ›"), screen.buttons.map { plain(it.label) })
        screen.columns shouldBe 3
        screen.buttons.sumOf { it.width } + 4 shouldBe screen.inputs.single().width
        screen.buttons.all { !it.closeDialogBeforeAction } shouldBe true
        screen.exitButton?.id?.value shouldBe "root"
        click("search_catalog")
        screen.id shouldBe "help.catalog"
        assertTrue(screen.buttons.any { plain(it.label) == "Активности ›" })
        assertTrue(screen.buttons.all { plain(it.label).first().isLetter() })
        click("back")
        screen.id shouldBe "help.commands"
        click("search_main")
        screen.id shouldBe "help.root"
        assertTrue(screen.buttons.any { it.id.value == "travel" })
        assertEquals(0, dialogCloses)
        assertTrue(executed.isEmpty())
    }

    @Test
    fun `highlight mounts open the collection, return on close and recheck access`() {
        val access = player.addAttachment(paper.createSimplePlugin("HighlightMounts"))
        access.setPermission("arc.mounts.use", true)
        open(HelpCenterPage.ROOT)
        assertFalse(screen.buttons.any { it.id.value in setOf("mounts", "command_mounts") })
        click("highlights")
        assertEquals("Маунты ›", plain(screen.buttons.single { it.id.value == "command_mounts" }.label))
        click("command_mounts")
        assertEquals(listOf("mount"), executed)
        player.closeInventory()
        paper.performTicks(3)
        assertEquals("help.highlights", screen.id)
        executed.clear()

        access.setPermission("arc.mounts.use", false)
        click("command_mounts")
        assertTrue(executed.isEmpty())
        open(HelpCenterPage.HIGHLIGHTS)
        assertFalse(screen.buttons.any { it.id.value == "command_mounts" })
        screen.body shouldBe emptyList()

        access.setPermission("arc.mounts.use", true)
        every { gateway.features() } returns HelpCenterFeature.entries.toSet() - HelpCenterFeature.MOUNTS
        open(HelpCenterPage.HIGHLIGHTS)
        assertFalse(screen.buttons.any { it.id.value == "command_mounts" })
        screen.body shouldBe emptyList()
    }

    @Test
    fun `warp dispatch closes the dialog only after accepting the current destination`() {
        every { gateway.loadWarps(player) } returns listOf(
            HelpCenterWarp(1, "Farm", "Foll", "survival", "vanilla", 1.0, 70.0, 3.0,
                null),
        )
        every { gateway.teleportWarp(player, any()) } answers { assertEquals(0, dialogCloses); true }
        open(HelpCenterPage.WARPS)
        click("player_warps")
        click("warp_0")
        val teleport = click("teleport")
        verify(exactly = 1) { teleport.reportOutcome("requested", null, "warp:1") }
        assertEquals(1, dialogCloses)
    }

    @Test
    fun `nested player forms retain the directory page when cancelled`() {
        open(HelpCenterPage.PLAYERS)
        click("next")
        click("player_0")
        click("message")
        click("back")
        click("pay")
        click("continue", "500")
        click("back")
        click("back")
        click("back")
        assertTrue(body().contains("2/3"))
        assertTrue(executed.isEmpty())
    }

    @Test
    fun `empty goal offers a usable search instead of an invalid dialog`() {
        every { gateway.features() } returns emptySet()
        open(HelpCenterPage.GOALS)
        click("goal_fight")
        assertTrue(body().contains("пока нет доступных"))
        click("empty_search")
        assertEquals("Команды и поиск", plain(screen.title))
        assertTrue(body().contains("/варпы"))
        for (command in listOf("/меню", "/спавн", "/ртп")) assertTrue(body().contains(command))
        assertFalse(Regex("/[a-z]").containsMatchIn(body()))
    }

    @Test
    fun `together goal offers the real proxy directory`() {
        open(HelpCenterPage.GOALS)
        click("goal_together")
        assertTrue(body().contains("Найдите друга"))
        click("goal_players")
        assertEquals("Игроки", plain(screen.title))
    }

    @Test
    fun `all major screens construct actual published core dialog models`() {
        listOf(HelpCenterPage.ROOT, HelpCenterPage.NOW, HelpCenterPage.COMMANDS, HelpCenterPage.RTP, HelpCenterPage.TRAVEL,
            HelpCenterPage.ACTIVITIES, HelpCenterPage.TECHNOLOGY, HelpCenterPage.SETTINGS, HelpCenterPage.RECOVERY,
            HelpCenterPage.HELP, HelpCenterPage.GOALS, HelpCenterPage.ITEM, HelpCenterPage.CONTEXT).forEach {
            open(it)
            assertTrue(screen.buttons.isNotEmpty(), it.name)
            assertFalse(body().contains("<newline>"), it.name)
        }
    }
}
