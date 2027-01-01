package ru.arc.misc

import com.google.gson.GsonBuilder
import io.kotest.core.spec.style.FreeSpec
import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldContain
import io.mockk.*
import net.kyori.adventure.text.Component
import net.kyori.adventure.text.TranslatableComponent
import net.kyori.adventure.text.serializer.legacy.LegacyComponentSerializer
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer
import org.bukkit.Bukkit
import org.bukkit.entity.Player
import ru.arc.commands.arc.subcommands.JoinMessageSubCommand
import ru.arc.commands.arc.subcommands.QuitMessageSubCommand
import ru.arc.config.Config
import ru.arc.core.ScheduledTask
import ru.arc.core.TaskScheduler
import ru.arc.core.Tasks
import ru.arc.gui.ArcMenus
import ru.arc.paper.menu.PaperDialogActionId
import ru.arc.paper.menu.PaperDialogButton
import ru.arc.paper.menu.PaperDialogClickContext
import ru.arc.paper.menu.PaperDialogScreen
import java.nio.file.Files
import java.nio.file.Path
import java.util.UUID
import java.util.concurrent.CompletableFuture

class JoinMessageDialogTest : FreeSpec({
    val directory = Files.createTempDirectory("join-message-dialog")
    val config = Config(directory, "modules/join-message-dialog.yml").also(JoinMessageDialogs::prepare)
    val runOnMain: (() -> Unit) -> Unit = { it() }
    val dialogs = JoinMessageDialogs(config, runOnMain)
    val player = mockk<Player>(relaxed = true)
    var screen: PaperDialogScreen? = null
    var actionsAvailable = false
    var dismiss: (() -> Unit)? = null
    var data = JoinMessagesData("Viewer")
    val permissions = mutableSetOf<String>()
    fun plain(component: Component) = PlainTextComponentSerializer.plainText().serialize(component)
    fun click(id: String, input: String = "") {
        check(actionsAvailable) { "The consumed dialog action was not replaced" }
        actionsAvailable = false
        val context = mockk<PaperDialogClickContext>()
        every { context.player } returns player
        every { context.text(any()) } returns input
        val current = checkNotNull(screen)
        val button = (current.buttons + listOfNotNull(current.exitButton)).single { it.id.value == id }
        // Closing between screens returns mouse control to the game and recenters the cursor.
        button.closeDialogBeforeAction shouldBe false
        button.onClick.handle(context)
    }

    beforeEach {
        screen = null
        actionsAvailable = false
        dismiss = null
        data = JoinMessagesData("Viewer")
        permissions.clear()
        permissions += "arc.join.message.gui"
        mockkObject(ArcMenus, JoinMessagesManager, JoinMessageCatalogManager, JoinMessageSubCommand, QuitMessageSubCommand)
        mockkStatic(JoinMessagesManager::class, JoinMessageCatalogManager::class)
        every { JoinMessageSubCommand.permission } returns "arc.join.message.gui"
        every { QuitMessageSubCommand.permission } returns "arc.join.message.gui"
        every { player.name } returns "Viewer"
        every { player.uniqueId } returns UUID.fromString("00000000-0000-0000-0000-000000000001")
        every { player.isOnline } returns true
        every { player.hasPermission(any<String>()) } answers { firstArg<String>() in permissions }
        every { ArcMenus.openDialog(player, any(), any(), any(), any()) } answers {
            actionsAvailable = true
            screen = secondArg()
            dismiss = arg(4)
        }
        every { JoinMessagesManager.getOrCreateAsync("Viewer") } answers { CompletableFuture.completedFuture(data) }
        every { JoinMessagesManager.updateMessageAsync("Viewer", any(), any(), any()) } answers {
            data.updateMessage(secondArg(), thirdArg(), arg(3))
            CompletableFuture.completedFuture(Unit)
        }
        every { JoinMessagesManager.removeMessagesAsync("Viewer", any(), any()) } answers {
            data.removeMessages(secondArg(), thirdArg())
            CompletableFuture.completedFuture(Unit)
        }
        every { JoinMessagesManager.addCustomMessageAsync("Viewer", any(), any()) } answers {
            data.addCustomMessage(secondArg(), thirdArg())
            CompletableFuture.completedFuture(Unit)
        }
        every { JoinMessagesManager.editCustomMessageAsync("Viewer", any(), any(), any()) } answers {
            runCatching { data.editCustomMessage(secondArg(), thirdArg(), arg(3)); Unit }
                .fold({ CompletableFuture.completedFuture(it) }, { CompletableFuture.failedFuture(it) })
        }
        every { JoinMessagesManager.selectCustomMessageAsync("Viewer", any(), any(), any()) } answers {
            data.updateMessage(CustomJoinMessage.selectionKey(secondArg()), thirdArg(), arg(3))
            CompletableFuture.completedFuture(Unit)
        }
        every { JoinMessagesManager.deleteCustomMessageAsync("Viewer", any(), any()) } answers {
            data.deleteCustomMessage(secondArg(), thirdArg())
            CompletableFuture.completedFuture(Unit)
        }
        val entries = (1..21).map {
            JoinMessageCatalogEntry(id = "join-$it", message = "<gold>%player_name% <gray>принёс уют $it",
                permission = if (it == 2) "rank.vip" else null)
        }
        every { JoinMessageCatalogManager.currentAsync() } returns CompletableFuture.completedFuture(
            JoinMessageCatalog(revision = "test", joinPrefix = "<green>● ", leavePrefix = "<red>◆ ", join = entries, leave = listOf(JoinMessageCatalogEntry(id = "leave-1", message = "%player_name% ушёл"))),
        )
        val scheduler = mockk<TaskScheduler>()
        every { scheduler.runSync(any()) } answers { firstArg<Runnable>().run(); mockk<ScheduledTask>(relaxed = true) }
        every { scheduler.cancelAll() } just Runs
        every { scheduler.close() } just Runs
        Tasks.install(scheduler)
    }
    afterEach {
        Tasks.reset()
        unmockkAll()
    }
    afterSpec { directory.toFile().deleteRecursively() }

    "pending catalog keeps loading screen and ignores completion after dismiss" {
        val catalog = CompletableFuture<JoinMessageCatalog>()
        val preferences = CompletableFuture<JoinMessagesData>()
        every { JoinMessageCatalogManager.currentAsync() } returns catalog
        every { JoinMessagesManager.getOrCreateAsync("Viewer") } returns preferences

        dialogs.show(player)

        screen!!.id shouldBe "messages.catalog.join"
        dismiss!!.invoke()
        catalog.complete(JoinMessageCatalog(revision = "late"))
        preferences.complete(data)
        screen!!.body.single().text shouldBe Component.text("…")
    }

    "programmatic command entry starts a fresh flow while catalog paging stays in the current flow" {
        mockkStatic(Bukkit::class)
        every { Bukkit.isPrimaryThread() } returns true
        every { ArcMenus.beginDialogFlow(player) } answers { dismiss?.invoke(); Unit }
        JoinMessageGuiFactory.attach(config)
        try {
            repeat(2) {
                JoinMessageSubCommand.execute(player, emptyArray()) shouldBe true
                screen!!.id shouldBe "messages.catalog.join"
                click("next")
                plain(screen!!.body[1].text) shouldContain "2/2"
            }
            QuitMessageSubCommand.execute(player, emptyArray()) shouldBe true
            screen!!.id shouldBe "messages.catalog.leave"
            verify(exactly = 3) { ArcMenus.beginDialogFlow(player) }
        } finally {
            JoinMessageGuiFactory.close()
        }
    }

    "upgrading bundled dialog text preserves operator overrides and adds editor defaults" {
        val legacyDirectory = Files.createTempDirectory(directory, "legacy")
        val legacyFile = legacyDirectory.resolve("modules/join-message-dialog.yml")
        Files.createDirectories(legacyFile.parent)
        javaClass.getResourceAsStream("/modules/join-message-dialog-legacy.yml")!!.use {
            Files.copy(it, legacyFile)
        }
        val old = Config(legacyDirectory, "modules/join-message-dialog.yml")
        old.setString("text.join-title", "Наш заголовок")
        JoinMessageDialogs.prepare(old)
        val upgraded = JoinMessageDialogs(old, runOnMain)
        old.string("text.join-title") shouldBe "Наш заголовок"
        old.string("text.custom-list") shouldBe "<#c4a7e7>Мои фразы ›"
        old.string("text.editor-help") shouldContain "%player_name%"
        upgraded.show(player)
        permissions += JoinMessageDialogs.CUSTOM_PERMISSION
        upgraded.show(player)
        click("custom")
        click("create")
        screen!!.inputs.single().initial shouldContain "%player_name%"
    }

    "full-template defaults migrate utilities without replacing operator labels" {
        val dir = Files.createTempDirectory(directory, "v2")
        val file = dir.resolve("modules/join-message-dialog.yml")
        Files.createDirectories(file.parent)
        javaClass.getResourceAsStream("/modules/join-message-dialog-v2.yml")!!.use { Files.copy(it, file) }
        val old = Config(dir, "modules/join-message-dialog.yml")
        old.setString("text.create", "Моя кнопка")
        JoinMessageDialogs.prepare(old)
        JoinMessageDialogs(old, runOnMain)
        old.string("text.create") shouldBe "Моя кнопка"
        old.string("text.custom-list") shouldBe "<#c4a7e7>Мои фразы ›"
        old.string("text.editor-help") shouldContain "точку"
    }

    "content state colors stay separate from utilities even for colored custom templates" {
        permissions += JoinMessageDialogs.CUSTOM_PERMISSION
        data.addCustomMessage("<#aaa49a>● %player_name% дома", true)
        dialogs.show(player)
        val buttons = screen!!.buttons.associateBy { it.id.value }
        fun colors(c: Component): List<String> = listOfNotNull(c.color()?.asHexString()?.lowercase()) + c.children().flatMap(::colors)
        colors(buttons.getValue("own_0").label).toSet() shouldBe setOf("#9bd48d")
        colors(buttons.getValue("phrase_0").label).toSet() shouldBe setOf("#ffffff")
        mapOf("custom" to "#c4a7e7", "switch" to "#e5ba73", "next" to "#92bed8").forEach { (id, color) ->
            colors(buttons.getValue(id).label).toSet() shouldBe setOf(color)
        }
        plain(buttons.getValue("own_0").tooltip) shouldContain "● Viewer дома"
    }

    "only adjacent pages are actionable, and a single page has no arrows" {
        permissions += JoinMessageDialogs.CUSTOM_PERMISSION
        dialogs.show(player)
        screen!!.buttons.takeLast(4).map { it.id.value } shouldBe listOf("custom", "switch", "fill_previous", "next")
        screen!!.buttons.none { it.id.value == "previous" } shouldBe true
        click("next")
        plain(screen!!.body[1].text) shouldContain "2/2"
        screen!!.buttons.takeLast(2).map { it.id.value } shouldBe listOf("previous", "fill_next")
        screen!!.buttons.none { it.id.value == "next" } shouldBe true
        click("previous")
        plain(screen!!.body[1].text) shouldContain "1/2"
        click("switch")
        plain(screen!!.body[1].text) shouldContain "1/1"
        screen!!.buttons.none { it.id.value in setOf("previous", "next", "fill_previous", "fill_next") } shouldBe true
    }

    "native join and leave pagers preserve callbacks and export fixture screens without a fabricated footer" {
        every { ArcMenus.configureDialogDecoration(any()) } answers { callOriginal() }
        every { ArcMenus.prepareDialog(any(), any(), any()) } answers { callOriginal() }
        ArcMenus.configureDialogDecoration("arc:dialog_ui")
        val close = PaperDialogButton(PaperDialogActionId.of("close_menu"), Component.translatable("gui.cancel"),
            width = 200, closeDialogBeforeAction = true, onClick = {})
        var rawScreen: PaperDialogScreen? = null
        every { ArcMenus.openDialog(player, any(), any(), any(), any()) } answers {
            actionsAvailable = true
            rawScreen = secondArg()
            screen = ArcMenus.prepareDialog(checkNotNull(rawScreen), true, close)
            dismiss = arg(4)
        }
        fun entries(isJoin: Boolean) = (1..41).map { index ->
            val templates = if (isJoin) listOf(
                "<gold>%player_name% <gray>принёс уют $index",
                "<aqua>%player_name% <gray>вернулся с долгой прогулки $index",
                "<green>● %player_name% <gray>снова с нами $index",
            ) else listOf(
                "%player_name% ушёл $index",
                "<red>◆ %player_name% <gray>отправился отдыхать $index",
                "<dark_aqua>%player_name% <gray>оставил за собой тихий вечер $index",
            )
            JoinMessageCatalogEntry(id = "${if (isJoin) "join" else "leave"}-$index",
                message = templates[(index - 1) % templates.size])
        }
        every { JoinMessageCatalogManager.currentAsync() } returns CompletableFuture.completedFuture(
            JoinMessageCatalog(revision = "pagination-fixture", join = entries(true), leave = entries(false)),
        )
        val screens = linkedMapOf<String, PaperDialogScreen>()
        fun icons(button: PaperDialogButton) = plain(button.label).codePoints().toArray().filter { it in 0xF9060..0xF907F }
        fun capture(name: String) {
            val raw = checkNotNull(rawScreen)
            val presented = checkNotNull(screen)
            presented.title shouldBe raw.title
            presented.body shouldBe raw.body
            presented.columns shouldBe raw.columns
            presented.buttons.map { it.id } shouldBe raw.buttons.map { it.id }
            presented.buttons.zip(raw.buttons).forEach { (actual, original) ->
                actual.width shouldBe original.width
                actual.tooltip shouldBe original.tooltip
                (actual.onClick === original.onClick) shouldBe true
                if (original.id.value.startsWith("phrase_")) actual shouldBe original
            }
            val buttons = presented.buttons.associateBy { it.id.value }
            val left = if (name.endsWith("first")) "fill_previous" else "previous"
            val right = if (name.endsWith("last")) "fill_next" else "next"
            presented.buttons.takeLast(2).map { it.id.value } shouldBe listOf(left, right)
            icons(buttons.getValue(left)).isEmpty() shouldBe true
            icons(buttons.getValue(right)).isEmpty() shouldBe true
            for (filler in presented.buttons.filter { it.id.value.startsWith("fill_") }) {
                val face = filler.label as TranslatableComponent
                face.fallback() shouldBe "%s"
                face.arguments().first().value() shouldBe Component.empty()
                plain(face.arguments().last().value() as Component) shouldContain Character.toString(0xF9090)
                filler.tooltip shouldBe Component.empty()
            }
            presented.exitButton shouldBe null
            screens[name] = presented
        }
        try {
            dialogs.show(player)
            for (kind in listOf("join", "leave")) {
                screen!!.id shouldBe "messages.catalog.$kind"
                plain(screen!!.body[1].text) shouldContain "1/3"
                capture("$kind-first")
                val firstChoice = screen!!.buttons.first().label
                click("next")
                plain(screen!!.body[1].text) shouldContain "2/3"
                capture("$kind-middle")
                val middleChoice = screen!!.buttons.first().label
                (middleChoice != firstChoice) shouldBe true
                click("next")
                plain(screen!!.body[1].text) shouldContain "3/3"
                capture("$kind-last")
                click("previous")
                plain(screen!!.body[1].text) shouldContain "2/3"
                screen!!.buttons.first().label shouldBe middleChoice
                click("previous")
                plain(screen!!.body[1].text) shouldContain "1/3"
                screen!!.buttons.first().label shouldBe firstChoice
                if (kind == "join") click("switch")
            }
            val serializer = LegacyComponentSerializer.builder().character('&').hexColors().build()
            fun serialize(component: Component) = serializer.serialize(component)
            val export = screens.mapValues { (_, view) -> mapOf(
                "title" to serialize(view.title), "columns" to view.columns,
                "body" to view.body.map { mapOf("text" to serialize(it.text), "width" to it.width) },
                "buttons" to view.buttons.map { mapOf("id" to it.id.value, "text" to serialize(it.label),
                    "tooltip" to serialize(it.tooltip), "width" to it.width) },
                "exit" to view.exitButton?.let { mapOf("id" to it.id.value, "text" to serialize(it.label),
                    "tooltip" to serialize(it.tooltip), "width" to it.width) },
            ) }
            val output = Path.of("build/reports/join-message-decoration/content.json")
            Files.createDirectories(output.parent)
            Files.writeString(output, GsonBuilder().disableHtmlEscaping().setPrettyPrinting().create().toJson(export))
        } finally {
            ArcMenus.configureDialogDecoration("")
        }
    }

    "short pages retain only real utility controls and finish with pagination" {
        for (hasCustom in listOf(false, true)) {
            if (hasCustom) permissions += JoinMessageDialogs.CUSTOM_PERMISSION
            dialogs.show(player, startPage = 1)
            val ids = screen!!.buttons.map { it.id.value }
            ids.none { it.startsWith("empty_") } shouldBe true
            screen!!.buttons.filterNot { it.id.value.startsWith("fill_") }.none { plain(it.label).isBlank() } shouldBe true
            ids.takeLast(2) shouldBe listOf("previous", "fill_next")
            click("previous")
            plain(screen!!.body[1].text) shouldContain "1/2"
        }
    }

    "two-column pages toggle selections and keep page while switching join and leave" {
        dialogs.show(player)
        screen!!.columns shouldBe 2
        screen!!.buttons.filter { it.id.value.startsWith("phrase_") }.size shouldBe 20
        screen!!.buttons.all { it.width == 299 } shouldBe true
        screen!!.buttons.none { it.id.value == "custom" } shouldBe true
        plain(screen!!.buttons.first().label) shouldBe "○ Viewer принёс уют 1"
        click("phrase_0")
        plain(screen!!.buttons.first().label) shouldContain "✔ Viewer"
        click("phrase_0")
        data.selectedMessages(true) shouldBe emptySet()
        click("next")
        plain(screen!!.body[1].text) shouldContain "2/2"
        click("previous")
        plain(screen!!.body[1].text) shouldContain "1/2"
        click("next")
        click("phrase_0")
        plain(screen!!.body[1].text) shouldContain "2/2"
        screen!!.buttons.count { it.id.value.startsWith("phrase_") } shouldBe 1
        screen!!.buttons.none { it.id.value == "next" } shouldBe true
        click("switch")
        plain(screen!!.title) shouldBe "Сообщения при выходе"
        click("phrase_0")
        data.selectedMessages(false) shouldBe setOf("%player_name% ушёл")
    }

    "personal and preset phrases share pagination and personal toggles keep their page" {
        permissions += JoinMessageDialogs.CUSTOM_PERMISSION
        (1..10).forEach { data.addCustomMessage("своя фраза $it", true) }
        dialogs.show(player)
        plain(screen!!.body[1].text) shouldContain "1/2"
        plain(screen!!.buttons.first().label) shouldBe "★ ✔ ● Viewer своя фраза 1"
        plain(screen!!.buttons.first().tooltip) shouldContain "Своя фраза"
        val phrases = mutableListOf<String>()
        repeat(2) { page ->
            phrases += screen!!.buttons.filter { it.id.value.startsWith("own_") || it.id.value.startsWith("phrase_") }
                .map { plain(it.label) }
            if (page < 1) click("next")
        }
        phrases.size shouldBe 31
        phrases.distinct().size shouldBe 31
        phrases.take(10).all { it.startsWith("★") } shouldBe true
        dialogs.show(player, startPage = 0)
        screen!!.buttons.count { it.id.value.startsWith("own_") } shouldBe 10
        screen!!.buttons.count { it.id.value.startsWith("phrase_") } shouldBe 10
        click("own_0")
        plain(screen!!.body[1].text) shouldContain "1/2"
        plain(screen!!.buttons.first().label) shouldBe "★ ○ ● Viewer своя фраза 1"
        (CustomJoinMessage.selectionKey("своя фраза 1") in data.selectedMessages(true)) shouldBe false
        click("own_0")
        (CustomJoinMessage.selectionKey("своя фраза 1") in data.selectedMessages(true)) shouldBe true
        data.customMessages(true).size shouldBe 10
        click("switch")
        screen!!.buttons.none { it.id.value.startsWith("own_") } shouldBe true
    }

    "personal-only catalog stays visible and revoked custom permission blocks toggles" {
        permissions += JoinMessageDialogs.CUSTOM_PERMISSION
        data.addCustomMessage("принёс чай", true)
        every { JoinMessageCatalogManager.currentAsync() } returns CompletableFuture.completedFuture(JoinMessageCatalog())
        dialogs.show(player)
        screen!!.body.size shouldBe 2
        screen!!.buttons.first().id.value shouldBe "own_0"
        permissions -= JoinMessageDialogs.CUSTOM_PERMISSION
        click("own_0")
        verify(exactly = 0) { JoinMessagesManager.selectCustomMessageAsync(any(), any(), any(), any()) }
        data.selectedMessages(true) shouldBe emptySet()
        data.customMessages(true) shouldBe setOf("принёс чай")
        plain(screen!!.buttons.first().label) shouldBe "★ [Недоступно] ● Viewer принёс чай"
        screen!!.buttons.none { it.id.value == "custom" } shouldBe true
        screen!!.buttons.none { it.id.value == "next" } shouldBe true
        click("switch")
        screen!!.id shouldBe "messages.catalog.leave"
    }

    "permissions are rechecked on every callback including grants revoked after opening" {
        dialogs.show(player)
        click("phrase_1")
        data.selectedMessages(true) shouldBe emptySet()
        permissions.clear()
        click("phrase_0")
        data.selectedMessages(true) shouldBe emptySet()
        verify(exactly = 0) { JoinMessagesManager.updateMessageAsync(any(), any(), any(), any()) }
    }

    "opening prunes retired catalog selections without deleting saved custom phrases" {
        permissions += JoinMessageDialogs.CUSTOM_PERMISSION
        data.updateMessage("retired", true, true)
        data.addCustomMessage("принёс чай", true)
        dialogs.show(player)
        data.selectedMessages(true) shouldBe setOf("%player_name% принёс чай")
        data.customMessages(true) shouldBe setOf("принёс чай")
    }

    "opening removes selections whose privilege was lost for either message kind" {
        for (isJoin in listOf(true, false)) {
            val restricted = "%player_name% privileged"
            val available = "%player_name% welcome"
            val entries = listOf(
                JoinMessageCatalogEntry(id = "locked", message = restricted, permission = "rank.vip"),
                JoinMessageCatalogEntry(id = "free", message = available),
            )
            every { JoinMessageCatalogManager.currentAsync() } returns CompletableFuture.completedFuture(
                JoinMessageCatalog(join = entries, leave = entries),
            )
            data.updateMessage(restricted, isJoin, true)
            data.updateMessage(available, isJoin, true)
            data.addCustomMessage("моя фраза", isJoin)
            dialogs.show(player, isJoin)
            data.selectedMessages(isJoin) shouldBe setOf(available)
            data.customMessages(isJoin) shouldBe setOf("моя фраза")
            permissions += "rank.vip"
            permissions += JoinMessageDialogs.CUSTOM_PERMISSION
            dialogs.show(player, isJoin)
            data.selectedMessages(isJoin) shouldBe setOf(available)
            permissions -= "rank.vip"
            permissions -= JoinMessageDialogs.CUSTOM_PERMISSION
        }
    }

    "a retired or newly restricted catalog entry cannot be selected from an older screen" {
        dialogs.show(player)
        every { JoinMessageCatalogManager.currentAsync() } returns CompletableFuture.completedFuture(
            JoinMessageCatalog(revision = "changed", join = listOf(JoinMessageCatalogEntry(
                id = "join-1", message = "<gold>%player_name% <gray>принёс уют 1", permission = "rank.vip",
            ))),
        )
        click("phrase_0")
        data.selectedMessages(true) shouldBe emptySet()
        every { JoinMessageCatalogManager.currentAsync() } returns CompletableFuture.completedFuture(JoinMessageCatalog(revision = "removed"))
        click("phrase_0")
        data.selectedMessages(true) shouldBe emptySet()
    }

    "custom editor validates previews saves toggles and deletes with separate permission" {
        permissions += JoinMessageDialogs.CUSTOM_PERMISSION
        dialogs.show(player)
        click("custom")
        click("create")
        screen!!.inputs.single().maxLength shouldBe 512
        click("preview", "<red>инъекция")
        screen!!.body.size shouldBe 2
        click("preview", "%player_name% принёс чай")
        plain(screen!!.body.first().text) shouldBe "Viewer принёс чай"
        data.customMessages(true) shouldBe emptySet()
        click("save")
        data.customMessages(true) shouldBe setOf("%player_name% принёс чай")
        click("custom_0")
        click("toggle")
        data.selectedMessages(true) shouldBe emptySet()
        data.customMessages(true) shouldBe setOf("%player_name% принёс чай")
        click("custom_0")
        click("delete")
        data.customMessages(true) shouldBe emptySet()
        data.selectedMessages(true) shouldBe emptySet()
    }

    "edit replaces enabled and disabled templates and formatting help retains the draft for both kinds" {
        permissions += JoinMessageDialogs.CUSTOM_PERMISSION
        for (isJoin in listOf(true, false)) {
            data.addCustomMessage("старая фраза", isJoin)
            dialogs.show(player, isJoin)
            click("custom")
            click("custom_0")
            click("edit")
            screen!!.inputs.single().initial shouldBe (if (isJoin) "<green>● " else "<red>◆ ") + "%player_name% старая фраза"
            val template = "<gold>✦ <aqua>%player_name% <gray>снова с нами"
            click("formatting", template)
            plain(screen!!.body[1].text) shouldContain "<gradient:#92bed8:#ffacd5>"
            click("back")
            screen!!.inputs.single().initial shouldBe template
            click("preview", template)
            plain(screen!!.body.first().text) shouldBe "✦ Viewer снова с нами"
            click("edit")
            screen!!.inputs.single().initial shouldBe template
            click("preview", template)
            click("save")
            data.customMessages(isJoin) shouldBe setOf(template)
            data.selectedMessages(isJoin) shouldBe setOf(CustomJoinMessage.selectionKey(template))
            click("custom_0")
            click("toggle")
            click("custom_0")
            click("edit")
            click("preview", "<red>%player_name% отдыхает")
            click("save")
            data.selectedMessages(isJoin) shouldBe emptySet()
            data.customMessages(isJoin) shouldBe setOf("<red>%player_name% отдыхает")
        }
    }

    "edit rejects a deleted source inline and revoked permission prevents replacement" {
        permissions += JoinMessageDialogs.CUSTOM_PERMISSION
        data.addCustomMessage("принёс чай", true)
        dialogs.show(player)
        click("custom")
        click("custom_0")
        click("edit")
        click("preview", "<aqua>%player_name% вернулся")
        permissions -= JoinMessageDialogs.CUSTOM_PERMISSION
        click("save")
        verify(exactly = 0) { JoinMessagesManager.editCustomMessageAsync(any(), any(), any(), any()) }
        screen!!.id shouldBe "messages.catalog.join"
        permissions += JoinMessageDialogs.CUSTOM_PERMISSION
        dialogs.show(player)
        click("custom")
        click("custom_0")
        click("edit")
        click("preview", "<aqua>%player_name% вернулся")
        data.deleteCustomMessage("принёс чай", true)
        click("save")
        screen!!.id shouldBe "messages.editor.join"
        plain(screen!!.body.last().text) shouldContain "исходная фраза удалена"
        data.customMessages(true) shouldBe emptySet()
    }

    "revoking custom permission at preview prevents saving" {
        permissions += JoinMessageDialogs.CUSTOM_PERMISSION
        dialogs.show(player)
        click("custom")
        click("create")
        click("preview", "%player_name% принёс чай")
        permissions -= JoinMessageDialogs.CUSTOM_PERMISSION
        click("save")
        verify(exactly = 0) { JoinMessagesManager.addCustomMessageAsync(any(), any(), any()) }
    }
})
