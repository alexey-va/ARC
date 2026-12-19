package ru.arc.garden

import dev.lone.itemsadder.api.Events.ItemsAdderLoadDataEvent
import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldContain
import io.mockk.every
import io.mockk.mockk
import io.mockk.mockkStatic
import io.mockk.unmockkStatic
import io.mockk.verify
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer
import org.bukkit.command.CommandSender
import org.bukkit.command.ConsoleCommandSender
import org.bukkit.command.RemoteConsoleCommandSender
import org.bukkit.event.HandlerList
import ru.arc.paper.testing.MockBukkitTestRuntime
import ru.arc.paper.testing.failOnUnsupportedMockBukkitOperation
import java.net.InetSocketAddress

class GardenCommandTest : FunSpec({
    test("garden and its aliases separate the journal, admin overview and local diagnostic snapshot") {
        failOnUnsupportedMockBukkitOperation {
            MockBukkitTestRuntime.open().use { paper ->
                paper.createSimplePlugin("ArcCore")
                val crops = paper.createSimplePlugin("CustomCrops")
                val items = paper.createSimplePlugin("ItemsAdder")
                items.dataFolder.mkdirs()
                items.dataFolder.resolve("config.yml").writeText("entities:\n  max-furniture-vehicles-per-chunk: 37\n")
                // The compile-only ItemsAdder event stub throws from getHandlerList() without the real plugin.
                mockkStatic(ItemsAdderLoadDataEvent::class)
                val plugin = try {
                    every { ItemsAdderLoadDataEvent.getHandlerList() } returns HandlerList()
                    paper.loadPlugin(ArcGardenPlugin::class.java)
                } finally {
                    unmockkStatic(ItemsAdderLoadDataEvent::class)
                }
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
                    for (label in listOf("garden", "сад", "огород")) {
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
                        complete(admin, "") shouldBe listOf("admin")
                        complete(console, "") shouldBe listOf("admin", "debug")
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
                        snapshot shouldContain "custom_crops=true items_adder=true crops_reloading=false"
                        snapshot shouldContain "perennials=3 pollen_samples=0 tracked_tasks="
                        snapshot shouldContain "furniture_limit_per_chunk=37 blocked_plantings=0 last_planting_block=none"
                        run(console, "debug")
                        consoleText() shouldBe snapshot
                        run(guest)
                    }
                    verify(exactly = 3) { book.open(guest) }
                    verify(exactly = 0) { book.open(admin) }
                    paper.server.pluginManager.disablePlugin(crops)
                    paper.server.dispatchCommand(console, "garden debug") shouldBe true
                    consoleText() shouldContain "ready=false journal=true custom_crops=false"
                    paper.server.dispatchCommand(console, "garden admin") shouldBe true
                    consoleText() shouldBe "Садовая книга или селекция недоступны."
                } finally {
                    journal.set(plugin, original)
                }
            }
        }
    }
})
