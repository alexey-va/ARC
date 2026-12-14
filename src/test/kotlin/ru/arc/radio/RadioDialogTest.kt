@file:Suppress("INVISIBLE_MEMBER", "INVISIBLE_REFERENCE") // Core's headless presenter runs actual history and dispatch.

package ru.arc.radio

import com.google.gson.GsonBuilder
import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldContain
import io.mockk.every
import io.mockk.mockk
import io.mockk.mockkObject
import io.mockk.spyk
import io.mockk.unmockkObject
import io.mockk.verify
import io.papermc.paper.connection.PlayerGameConnection
import io.papermc.paper.dialog.DialogResponseView
import net.kyori.adventure.key.Key
import net.kyori.adventure.text.Component
import net.kyori.adventure.text.serializer.legacy.LegacyComponentSerializer
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer
import org.bukkit.entity.Player
import ru.arc.ARC
import ru.arc.commands.arc.CommandConfig
import ru.arc.commands.arc.subcommands.RadioSubCommand
import ru.arc.gui.ArcMenus
import ru.arc.gui.MenuEscapeBehavior
import ru.arc.paper.menu.PaperDialogRuntime
import ru.arc.paper.menu.PaperDialogScreen
import ru.arc.paper.menu.PaperDialogSessionRegistration
import ru.arc.paper.testing.MockBukkitTestRuntime
import java.nio.file.Files
import java.nio.file.Path
import java.util.UUID

private const val LINK = "https://radio.example.org/live.mp3"

class RadioDialogTest : FunSpec({
    test("a station can be saved, picked and broadcast separately, with Stop available through reconnect") {
        studio {
            val item = RadioStation("Ночной джаз", LINK)
            val screens = linkedMapOf<String, PaperDialogScreen>()
            screens["control"] = screen
            click("network", link = LINK)
            click("stations")
            screens["empty"] = screen
            click("add_station")
            screen.inputs.last().initial shouldBe LINK
            screens["add"] = screen
            click("save_station", name = " ")
            screen.inputs.last().initial shouldBe LINK
            body() shouldContain "Введите название"
            screens["invalid"] = screen
            var saved: ((Result<Unit>) -> Unit)? = null
            every { ArcRadioModule.saveStation(item, any()) } answers { saved = secondArg() }
            val save = click("save_station", name = item.name)
            dispatch(save)
            verify(exactly = 1) { ArcRadioModule.saveStation(item, any()) }
            stations += item
            requireNotNull(saved)(Result.success(Unit))
            screen.id shouldBe "radio.control"
            body() shouldContain "вся сеть"
            screens["saved"] = screen
            click("stations", link = "")
            every { player.ticksLived } returns 100
            click("station_0")
            screen.inputs.single().initial shouldBe LINK
            body() shouldContain item.name
            starts.isEmpty() shouldBe true
            screens["selected"] = screen
            click("stream") // A double-click on the station row can land on the newly opened form.
            starts.isEmpty() shouldBe true
            every { player.ticksLived } returns 105
            val stream = click("stream")
            dispatch(stream)
            starts shouldBe listOf(Triple(LINK, item.name, RadioScope.Network))
            buttons() shouldBe listOf("stop", "refresh")
            body().contains(LINK) shouldBe false
            screens["connecting"] = screen
            status = "В эфире · Ночной джаз · вся сеть"
            requireNotNull(started)("Эфир запущен · $status")
            body() shouldBe status
            screens["live"] = screen
            status = "Переподключение · Ночной джаз · вся сеть"
            click("refresh")
            buttons() shouldBe listOf("stop", "refresh")
            body() shouldContain "Переподключение"
            screens["reconnecting"] = screen
            click("stop")
            screen.inputs.single().initial shouldBe LINK
            click("stream", link = "$LINK?channel=2")
            starts.last().second shouldBe null
            val late = requireNotNull(started)
            click("stop")
            val stopped = screen
            late("Поздний ответ")
            (screen === stopped) shouldBe true
            stations += listOf("Вечерний эфир", "Музыка для путешествий", "Городские истории", "Ритмы лета", "Утренний плейлист")
                .mapIndexed { i, name -> RadioStation(name, "$LINK?station=$i") }
            click("stations")
            screens["stations"] = screen
            click("next")
            screens["last"] = screen
            click("remove_0")
            screens["remove"] = screen
            click("exit")
            buttons().last() shouldBe "previous"
            verify(exactly = 0) { ArcRadioModule.removeStation(any(), any()) }
            if (System.getenv("ARC_RADIO_DIALOG_PREVIEW") == "1") exportRadioDialogs(screens)
        }
    }

    test("a second click after selecting a station cannot switch to the entire network") {
        studio {
            stations += RadioStation("Ночь", LINK)
            every { player.ticksLived } returns 100
            click("stations")
            click("station_0")
            click("network")
            body() shouldContain "сервер spawn"
            every { player.ticksLived } returns 106
            click("network")
            body() shouldContain "вся сеть"
            starts.isEmpty() shouldBe true
        }
    }

    test("removal binds the exact record and repeated confirmations return to one list visit") {
        studio {
            stations += List(4) { RadioStation("Эфир $it", "$LINK?n=$it") }
            click("stations", link = LINK)
            click("remove_0")
            stations[0] = stations.first().copy(url = "$LINK?replacement")
            click("remove_station")
            body() shouldContain "Список изменился"
            verify(exactly = 0) { ArcRadioModule.removeStation(any(), any()) }
            every { ArcRadioModule.removeStation(any(), any()) } answers {
                stations.remove(firstArg<RadioStation>()) shouldBe true
                secondArg<(Result<Unit>) -> Unit>()(Result.success(Unit))
            }
            repeat(3) {
                click("remove_0")
                val confirm = click("remove_station")
                dispatch(confirm)
                screen.id shouldBe "radio.stations"
            }
            stations.size shouldBe 1
            click("exit")
            screen.id shouldBe "radio.control"
            screen.inputs.single().initial shouldBe LINK
            closes shouldBe 0
            starts.isEmpty() shouldBe true
        }
    }

    test("all four scopes survive navigation, and a previous broadcast cannot stop its successor") {
        studio {
            click("server", link = LINK)
            click("choice_0")
            click("stream")
            starts.last().third shouldBe RadioScope.Server("spawn")
            broadcast = UUID.randomUUID()
            click("stop")
            verify(exactly = 0) { ArcRadioModule.stop() }
            click("stop")
            click("world")
            click("choice_0")
            click("stream")
            starts.last().third shouldBe RadioScope.World(player.world.uid, player.world.name)
            click("stop")
            click("radius")
            click("tracks", radius = 73f)
            click("choice_0")
            screen.numberInputs.single().initial shouldBe 73f
            screen.inputs.single().initial shouldBe LINK
            buttons().containsAll(listOf("stream", "upload", "tracks", "play")) shouldBe true
            click("stream")
            starts.last().third shouldBe RadioScope.Radius(player.uniqueId, 73)
            starts.all { it.first == LINK && it.second == null } shouldBe true
        }
    }

    test("rejected streams keep the draft, while file import and the existing catalog stay separate") {
        studio {
            every { ArcRadioModule.stream(any(), any(), any(), any()) } answers {
                arg<(String) -> Unit>(3)("Проверьте ссылку на поток.")
            }
            click("stream", link = LINK)
            body() shouldContain "Проверьте ссылку на поток."
            screen.inputs.single().initial shouldBe LINK
            var loaded: ((Result<String>) -> Unit)? = null
            every { ArcRadioModule.download(LINK, any()) } answers { loaded = secondArg() }
            click("upload")
            click("cancel")
            requireNotNull(loaded)(Result.success("intro"))
            verify(exactly = 0) { ArcRadioModule.play(any(), any(), any()) }
            every { ArcRadioModule.play("intro", RadioScope.Server("spawn"), any()) } answers {
                broadcast = UUID.randomUUID()
                status = "intro · сервер spawn"
                thirdArg<(String) -> Unit>()("Эфир запущен · $status")
            }
            click("upload")
            requireNotNull(loaded)(Result.success("intro"))
            body() shouldBe status
            click("stop")
            click("tracks")
            click("choice_0")
            click("play")
            verify(exactly = 2) { ArcRadioModule.play("intro", RadioScope.Server("spawn"), any()) }
            verify(exactly = 1) { ArcRadioModule.stream(any(), any(), any(), any()) }
        }
    }

    test("fatal errors update the refreshed broadcast or reach only its still-authorized presenter after Close") {
        studio {
            val messages = mutableListOf<Component>()
            every { player.sendMessage(any<Component>()) } answers { messages += firstArg<Component>() }
            fun connect(): (String) -> Unit {
                click("stream", link = LINK)
                val result = requireNotNull(started)
                result("Эфир запущен.")
                click("refresh")
                return result
            }
            val failure = "Поток остановлен."
            val open = connect()
            broadcast = null
            open(failure)
            body() shouldContain failure
            screen.inputs.single().initial shouldBe LINK
            messages.isEmpty() shouldBe true
            val closed = connect()
            click("exit")
            val previous = screen
            broadcast = null
            closed(failure)
            (previous === screen) shouldBe true
            PlainTextComponentSerializer.plainText().serialize(messages.single()) shouldContain failure
            RadioDialog.open(player)
            val restricted = connect()
            click("exit")
            every { player.hasPermission(RadioSubCommand.CONTROL) } returns false
            broadcast = null
            restricted(failure)
            messages.size shouldBe 1
        }
    }

    test("failed saves restore both fields and closing the flow invalidates pending results and old controls") {
        studio {
            var finished: ((Result<Unit>) -> Unit)? = null
            every { ArcRadioModule.saveStation(any(), any()) } answers { finished = secondArg() }
            click("add_station", link = LINK)
            click("save_station", name = "Утро")
            requireNotNull(finished)(Result.failure(RadioImportException("Название занято.")))
            body() shouldContain "Название занято."
            screen.inputs.map { it.initial } shouldBe listOf("Утро", LINK)
            every { MenuEscapeBehavior.goesBack(player) } returns false
            click("save_station")
            val pending = screen
            click("exit")
            closes shouldBe 1
            requireNotNull(finished)(Result.success(Unit))
            (screen === pending) shouldBe true
            RadioDialog.open(player)
            val previous = click("stations", link = LINK)
            dispatch(previous)
            click("exit")
            closes shouldBe 2
            RadioDialog.open(player)
            every { player.hasPermission(RadioSubCommand.CONTROL) } returns false
            click("stream", link = LINK)
            starts.isEmpty() shouldBe true
            closes shouldBe 3
        }
    }
})

private fun studio(block: RadioStudio.() -> Unit) {
    MockBukkitTestRuntime.open().use { paper ->
        val plugin = paper.createSimplePlugin("RadioStudio")
        val player: Player = spyk(paper.addPlayer("Presenter"))
        val fixture = RadioStudio(player)
        val field = ArcMenus.javaClass.getDeclaredField("dialogRuntime").apply { isAccessible = true }
        val previous = field.get(ArcMenus)
        val server = ARC.serverName
        mockkObject(ArcRadioModule, MenuEscapeBehavior, CommandConfig)
        try {
            ARC.serverName = "spawn"
            every { player.isOnline } returns true
            every { player.hasPermission(RadioSubCommand.CONTROL) } returns true
            every { player invokeNoArgs "closeDialog" } answers { fixture.closes++; Unit }
            every { CommandConfig.noPermission() } returns Component.text("Нет прав.")
            every { MenuEscapeBehavior.goesBack(player) } returns true
            every { ArcRadioModule.isAvailable() } returns true
            every { ArcRadioModule.serverIds() } returns setOf("spawn", "survival")
            every { ArcRadioModule.trackIds() } returns listOf("intro")
            every { ArcRadioModule.maxRadius() } returns 128
            every { ArcRadioModule.stations() } answers { fixture.stations.toList() }
            every { ArcRadioModule.broadcastId() } answers { fixture.broadcast }
            every { ArcRadioModule.isBroadcasting() } answers { fixture.broadcast != null }
            every { ArcRadioModule.status() } answers { if (fixture.broadcast == null) emptyList() else listOf(fixture.status) }
            every { ArcRadioModule.stream(any(), any(), any(), any()) } answers {
                fixture.starts += Triple(firstArg<String>(), secondArg<String?>(), thirdArg<RadioScope>())
                fixture.broadcast = UUID.randomUUID()
                fixture.status = "Подключение · Ночной джаз · вся сеть"
                fixture.started = arg(3)
            }
            every { ArcRadioModule.stop() } answers { fixture.broadcast = null; true }
            PaperDialogRuntime(plugin) { _, screen, registration ->
                fixture.screen = screen
                fixture.registration = registration
            }.use { dialogs ->
                fixture.dialogs = dialogs
                field.set(ArcMenus, dialogs)
                RadioDialog.open(player)
                fixture.block()
            }
        } finally {
            field.set(ArcMenus, previous)
            ARC.serverName = server
            unmockkObject(ArcRadioModule, MenuEscapeBehavior, CommandConfig)
        }
    }
}

private class RadioStudio(val player: Player) {
    lateinit var dialogs: PaperDialogRuntime
    lateinit var screen: PaperDialogScreen
    lateinit var registration: PaperDialogSessionRegistration
    val stations = mutableListOf<RadioStation>()
    val starts = mutableListOf<Triple<String, String?, RadioScope>>()
    var started: ((String) -> Unit)? = null
    var broadcast: UUID? = null
    var status = ""
    var closes = 0
    private val connection = mockk<PlayerGameConnection> { every { this@mockk.player } returns this@RadioStudio.player }

    fun body() = screen.body.joinToString("\n") { PlainTextComponentSerializer.plainText().serialize(it.text) }
    fun buttons() = screen.buttons.map { it.id.value }

    fun click(id: String, link: String? = null, name: String? = null, radius: Float? = null): String {
        val button = if (id == "exit") requireNotNull(screen.exitButton) else screen.buttons.single { it.id.value == id }
        val key = registration.key(button.id)
        val fields = screen.inputs.associate { it.id.value to it.initial }.toMutableMap()
        if (link != null) fields["audio_url"] = link
        if (name != null) fields["station_name"] = name
        val blocks = radius ?: screen.numberInputs.singleOrNull()?.initial
        dispatch(key, mockk {
            every { getText(any()) } answers { fields[firstArg<String>()] }
            every { getFloat(any()) } returns blocks
        })
        return key
    }

    fun dispatch(key: String, response: DialogResponseView? = null) {
        dialogs.onCustomClick(mockk {
            every { commonConnection } returns connection
            every { identifier } returns Key.key(key)
            every { dialogResponseView } returns response
        })
    }
}

private fun exportRadioDialogs(screens: Map<String, PaperDialogScreen>) {
    val legacy = LegacyComponentSerializer.builder().character('&').hexColors().build()
    val content = screens.mapValues { (_, screen) -> mapOf(
        "title" to legacy.serialize(screen.title), "columns" to screen.columns,
        "body" to screen.body.map { mapOf("text" to legacy.serialize(it.text), "width" to it.width) },
        "inputs" to screen.inputs.map { mapOf("id" to it.id.value, "label" to legacy.serialize(it.label),
            "initial" to it.initial, "width" to it.width) },
        "buttons" to screen.buttons.map { mapOf("id" to it.id.value, "text" to legacy.serialize(it.label),
            "tooltip" to legacy.serialize(it.tooltip), "width" to it.width) },
        "exit" to screen.exitButton?.let { mapOf("text" to legacy.serialize(it.label), "width" to it.width) },
    ) }
    val output = Files.createDirectories(Path.of("build/reports/radio-dialog"))
    Files.writeString(output.resolve("preview.json"), GsonBuilder().disableHtmlEscaping().setPrettyPrinting().create().toJson(content))
}
