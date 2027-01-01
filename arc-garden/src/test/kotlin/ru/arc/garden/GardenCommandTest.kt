package ru.arc.garden

import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldContain
import io.mockk.mockk
import io.mockk.verify
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer
import org.bukkit.command.CommandSender
import org.bukkit.command.ConsoleCommandSender
import org.bukkit.command.RemoteConsoleCommandSender
import ru.arc.paper.testing.MockBukkitTestRuntime
import ru.arc.paper.testing.failOnUnsupportedMockBukkitOperation
import java.net.InetSocketAddress

class GardenCommandTest : FunSpec({
    test("garden and its aliases separate the journal, admin overview and local diagnostic snapshot") {
        failOnUnsupportedMockBukkitOperation {
            MockBukkitTestRuntime.open().use { paper ->
                val plugin = paper.loadGarden()
                paper.server.pluginManager.getPlugin("CustomCrops") shouldBe null
                val items = checkNotNull(paper.server.pluginManager.getPlugin("ItemsAdder"))
                val guest = paper.addPlayer("Gardener").apply { addAttachment(plugin, "arcgarden.debug", true) }
                val admin = paper.addPlayer("GardenAdmin").apply { isOp = true }
                val console = paper.server.consoleSender
                val rcon = object : ConsoleCommandSender by console, RemoteConsoleCommandSender {
                    override fun getAddress() = InetSocketAddress(0)
                }
                val other = object : CommandSender by console {}
                val plain = PlainTextComponentSerializer.plainText()
                fun consoleText() = generateSequence { console.nextComponentMessage() }.joinToString("\n", transform = plain::serialize)
                val journal = ArcGardenPlugin::class.java.getDeclaredField("journal").apply { isAccessible = true }
                val original = journal.get(plugin)
                val book = mockk<GardenJournal>(relaxed = true)
                journal.set(plugin, book)
                try {
                    for (label in listOf("garden", "сад", "огород", "customcrops", "ccrops")) {
                        val command = checkNotNull(paper.server.commandMap.getCommand(label))
                        fun run(sender: CommandSender, vararg args: String) {
                            command.execute(sender, label, args) shouldBe true
                        }
                        fun complete(sender: CommandSender, vararg args: String) = command.tabComplete(sender, label, args)
                        for (sender in listOf(guest, admin, rcon, other)) {
                            complete(sender, "deB") shouldBe emptyList()
                            complete(sender, "debug", "") shouldBe emptyList()
                            run(sender, "DeBuG")
                            run(sender, "debug", "help")
                            if (sender !== admin) {
                                complete(sender, "ad") shouldBe emptyList()
                                run(sender, "admin")
                            }
                        }
                        generateSequence { guest.nextComponentMessage() }.map(plain::serialize).toList() shouldBe
                            List(3) { "Нет доступа к этой команде." }
                        consoleText().contains("version=") shouldBe false
                        complete(guest, "re") shouldBe emptyList()
                        complete(rcon, "re") shouldBe emptyList()
                        complete(admin, "") shouldBe listOf("kitchen", "brew", "gardener", "admin", "reload")
                        complete(console, "") shouldBe listOf("admin", "debug", "reload")
                        complete(console, "debug", "") shouldBe listOf("data", "worlds")
                        run(admin, "AdMiN")
                        val rows = generateSequence { admin.nextComponentMessage() }.map(plain::serialize).toList()
                        rows shouldBe listOf("Нет доступа к этой команде.", "Нет доступа к этой команде.",
                            "Садовая книга доступна.\n  Видов для селекции 3 · Кистей с пыльцой 0",
                            "/garden — открыть Садовую книгу")
                        run(console, "admin")
                        consoleText() shouldBe rows[2]
                        run(console, "dEBUg")
                        val snapshot = consoleText()
                        snapshot shouldContain "ARCGARDEN_DEBUG version=${plugin.pluginMeta.version} ready=true journal=true"
                        snapshot shouldContain "items_adder=true crops=15"
                        snapshot shouldContain "perennials=3 pollen_samples=0 tracked_tasks="
                        snapshot shouldContain "furniture_limit_per_chunk=37 blocked_plantings=0 last_planting_block=none"
                        run(console, "debug", "data")
                        consoleText() shouldBe snapshot
                        run(console, "debug", "worlds")
                        consoleText() shouldContain "ARCGARDEN_WORLDS"
                        run(console, "reload")
                        consoleText() shouldContain "Идёт обновление культур"
                        complete(guest, "") shouldBe listOf("kitchen", "brew", "gardener")
                        run(guest, "kitchen")
                        run(guest, "садовник")
                        run(guest)
                    }
                    verify(exactly = 5) { book.open(guest) }
                    verify(exactly = 5) { book.kitchen(guest, null, emptyList()) }
                    verify(exactly = 5) { book.gardener(guest) }
                    verify(exactly = 0) { book.open(admin) }
                    paper.server.pluginManager.disablePlugin(items)
                    paper.server.dispatchCommand(console, "garden debug") shouldBe true
                    consoleText() shouldContain "ready=false journal=true items_adder=false"
                    paper.server.dispatchCommand(console, "garden admin") shouldBe true
                    consoleText() shouldBe "Садовая книга или селекция недоступны."
                } finally {
                    journal.set(plugin, original)
                }
            }
        }
    }
})
