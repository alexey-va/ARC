package ru.arc.pillory

import io.kotest.core.spec.style.FreeSpec
import io.kotest.matchers.shouldBe
import io.mockk.every
import io.mockk.mockk
import io.mockk.mockkObject
import net.kyori.adventure.text.Component
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer
import org.bukkit.command.Command
import org.bukkit.entity.Player
import org.bukkit.plugin.ServicePriority
import ru.arc.ARC
import ru.arc.gui.ArcMenus
import ru.arc.origin.api.ArcOriginPillory
import ru.arc.paper.menu.DialogTextLayout
import ru.arc.paper.menu.PaperDialogClickContext
import ru.arc.paper.menu.PaperDialogInputId
import ru.arc.paper.menu.PaperDialogScreen
import ru.arc.paper.testing.MockBukkitTestRuntime
import ru.arc.paper.testing.failOnUnsupportedMockBukkitOperation
import java.util.UUID

class PilloryAssignDialogTest : FreeSpec({
    "only an authorized player opens the shortcut and reserved words keep their original meaning" {
        withAssignment {
            val command = mockk<Command>()
            fun enter(arg: String) = PilloryCommand.onCommand(admin, command, "pillory", arrayOf(arg))
            fun complete(prefix: String) = PilloryCommand.onTabComplete(admin, command, "pillory", arrayOf(prefix))
            enter("RealName")
            screen shouldBe null
            complete("Rea") shouldBe emptyList()
            grant()
            paper.addPlayer("CagE")
            complete("ca") shouldBe listOf("cage")
            complete("Rea") shouldBe listOf("RealName")
            for (word in listOf("STOCKS", "CagE", "hanging", "DUNK", "spin", "LIST", "release", "invalid!")) {
                enter(word)
                screen shouldBe null
                calls.last().first shouldBe listOf(word)
            }
            PilloryCommand.onCommand(paper.server.consoleSender, command, "pillory", arrayOf("RealName"))
            screen shouldBe null
            enter("realname")
            plain(form().title).endsWith("realname") shouldBe true
            press("cage", "Обман на торгах", 60f)
            screen shouldBe null
            calls.last() shouldBe (listOf("cage", target.name, "60", "Обман на торгах") to target.uniqueId)
        }
    }

    "both languages expose five compact actions, a public reason and an integer slider" {
        withAssignment {
            grant()
            for ((language, labels) in mapOf(
                "ru" to listOf("Колодки", "Позорная клетка", "Подвесная клетка", "Стул над чаном", "Вертушка"),
                "en" to listOf("Stocks", "Cage of shame", "Hanging cage", "Dunk tank", "Spinning chair"),
            )) {
                for (kind in PilloryCommand.assignments) {
                    open(language)
                    val dialog = form()
                    dialog.id shouldBe "pillory.assign"
                    dialog.columns shouldBe 2
                    dialog.buttons.map { it.id.value } shouldBe listOf("announce") + PilloryCommand.assignments
                    val off = if (language == "en") "Chat announcement · Off" else "Анонс в чат · Выкл"
                    dialog.buttons.map { plain(it.label) } shouldBe listOf(off) + labels
                    dialog.buttons.forEach { (requireNotNull(DialogTextLayout.naturalWidth(it.label)) < it.width - 8) shouldBe true }
                    plain(requireNotNull(dialog.exitButton).label) shouldBe if (language == "en") "Close" else "Закрыть"
                    dialog.inputs.single().maxLength shouldBe 64
                    with(dialog.numberInputs.single()) {
                        listOf(start, end, initial, step) shouldBe listOf(1f, 60f, 5f, 1f)
                    }
                    val literal = "/release RealName <red> " + "я".repeat(40)
                    literal.length shouldBe 64
                    press(kind, literal, 1f)
                    calls.last() shouldBe (listOf(kind, "RealName", "1", literal) to target.uniqueId)
                }
            }
        }
    }

    "switching the announcement preserves both fields and corrections retain the chosen state" {
        withAssignment {
            grant()
            open()
            press("announce", "  Флуд ", 27f)
            form().inputs.single().initial shouldBe "  Флуд "
            form().numberInputs.single().initial shouldBe 27f
            for (bad in listOf("", " --announce ")) {
                press("stocks", bad, 27f)
                form().body.size shouldBe 1
                plain(form().buttons.first().label) shouldBe "Анонс в чат · Вкл"
            }
            press("stocks", "Флуд", 90f)
            plain(form().buttons.first().label) shouldBe "Анонс в чат · Вкл"
            calls.isEmpty() shouldBe true
            press("stocks", "Флуд", 27f)
            calls.single() shouldBe (listOf("stocks", "RealName", "27", "--announce", "Флуд") to target.uniqueId)
            open()
            press("cage", "--announce", 5f)
            form().body.size shouldBe 1
            press("cage", "пример --announce", 5f)
            calls.last() shouldBe (listOf("cage", "RealName", "5", "пример --announce") to target.uniqueId)
        }
    }

    "the shortcut preselects the announcement, allows opting out and completes the flag only where valid" {
        withAssignment {
            val command = mockk<Command>()
            fun complete(vararg args: String) = PilloryCommand.onTabComplete(admin, command, "pillory", arrayOf(*args))
            fun enter(vararg args: String) = PilloryCommand.onCommand(admin, command, "pillory", arrayOf(*args))
            complete("stocks", "RealName", "5", "--a") shouldBe emptyList()
            enter("RealName", "--announce")
            screen shouldBe null
            grant()
            complete("stocks", "RealName", "5", "--a") shouldBe listOf("--announce")
            for (kind in listOf("dunk", "spin")) {
                complete(kind, "Rea") shouldBe listOf("RealName")
                complete(kind, "RealName", "5", "--a") shouldBe listOf("--announce")
            }
            complete("RealName", "--a") shouldBe listOf("--announce")
            complete("cage", "RealName", "Флуд", "--a") shouldBe listOf("--announce")
            complete("release", "RealName", "--a") shouldBe emptyList()
            complete("stocks", "RealName", "5", "--announce", "--a") shouldBe emptyList()
            enter("realname", "--announce")
            plain(form().buttons.first().label) shouldBe
                if (admin.locale().language == "en") "Chat announcement · On" else "Анонс в чат · Вкл"
            press("announce", "Флуд", 5f)
            press("hanging", "Флуд", 5f)
            calls.single() shouldBe (listOf("hanging", "RealName", "5", "Флуд") to target.uniqueId)
            for (kind in listOf("dunk", "spin")) {
                enter(kind, "realname", "5", "Флуд")
                calls.last() shouldBe (listOf(kind, "RealName", "5", "Флуд") to target.uniqueId)
                enter("RealName", "--announce")
                press(kind, "Флуд", 5f)
                calls.last() shouldBe (listOf(kind, "RealName", "5", "--announce", "Флуд") to target.uniqueId)
            }
            enter("stocks", "RealName", "5", "--announce", "Флуд")
            calls.last().first shouldBe listOf("stocks", "RealName", "5", "--announce", "Флуд")
            enter("cage", "RealName", "5", "Флуд", "--announce")
            calls.last().first shouldBe listOf("cage", "RealName", "5", "Флуд", "--announce")
        }
    }

    "invalid input keeps the form and valid field, while a changed viewer or revoked right cannot submit" {
        withAssignment {
            grant()
            open()
            for (bad in listOf("", "   ", "я".repeat(65), "1\n2", "§cФлуд")) {
                press("stocks", bad, 20f)
                form().body.size shouldBe 1
                form().numberInputs.single().initial shouldBe 20f
            }
            for (bad in listOf(null, 0f, 1.5f, Float.NaN, 61f)) {
                press("stocks", "Флуд", bad)
                form().inputs.single().initial shouldBe "Флуд"
            }
            press("hanging", "Флуд", 5f, target)
            admin.addAttachment(plugin, PilloryCommand.PERMISSION, false)
            press("hanging", "Флуд", 5f)
            screen shouldBe null
            calls.isEmpty() shouldBe true
        }
    }

    "a name that appeared after opening cannot receive an old assignment" {
        withAssignment {
            grant()
            PilloryModule.execute(admin, listOf("Later"), "ru")
            paper.addPlayer("Later")
            press("cage", "Флуд", 5f)
            calls.single() shouldBe (listOf("cage", "Later", "5", "Флуд") to null)
        }
    }
})

private fun plain(text: Component) = PlainTextComponentSerializer.plainText().serialize(text)

private fun withAssignment(test: AssignmentCase.() -> Unit) = failOnUnsupportedMockBukkitOperation {
    MockBukkitTestRuntime.open().use { paper ->
        val previous = ARC.serverName
        try {
            ARC.serverName = "spawn"
            PilloryModule.init()
            val scenario = AssignmentCase(paper)
            mockkObject(ArcMenus) {
                every { ArcMenus.beginDialogFlow(any()) } returns Unit
                every { ArcMenus.openDialog(any(), any(), any(), any(), any()) } answers { scenario.screen = secondArg() }
                every { ArcMenus.closeDialog(any()) } answers { scenario.screen = null }
                scenario.test()
            }
        } finally {
            PilloryModule.shutdown()
            ARC.serverName = previous
        }
    }
}

private class AssignmentCase(val paper: MockBukkitTestRuntime) {
    val plugin = paper.createSimplePlugin("Origin")
    val admin = paper.addPlayer("Moderator")
    val target = paper.addPlayer("RealName")
    var screen: PaperDialogScreen? = null
    val calls = mutableListOf<Pair<List<String>, UUID?>>()

    init {
        val service = object : ArcOriginPillory {
            override fun execute(actor: String, language: String, args: Array<out String>, targetId: UUID?): ArcOriginPillory.Result {
                calls += args.toList() to targetId
                return ArcOriginPillory.Result(false, "OK")
            }
            override fun active(playerId: UUID) = false
        }
        paper.server.servicesManager.register(ArcOriginPillory::class.java, service, plugin, ServicePriority.Normal)
    }

    fun grant() { admin.addAttachment(plugin, PilloryCommand.PERMISSION, true) }
    fun open(language: String = "ru") = PilloryModule.execute(admin, listOf("realname"), language)
    fun form() = requireNotNull(screen)

    fun press(kind: String, reason: String, minutes: Float?, who: Player = admin) {
        val context = mockk<PaperDialogClickContext>()
        every { context.player } returns who
        every { context.text(PaperDialogInputId.of("reason")) } returns reason
        every { context.number(PaperDialogInputId.of("minutes")) } returns minutes
        form().buttons.single { it.id.value == kind }.onClick.handle(context)
    }
}
