package ru.arc.drawers

import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldContain
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer
import org.bukkit.NamespacedKey
import org.bukkit.command.CommandSender
import org.bukkit.command.ConsoleCommandSender
import org.bukkit.command.PluginCommandUtils
import org.bukkit.command.RemoteConsoleCommandSender
import org.bukkit.permissions.PermissionAttachment
import ru.arc.paper.testing.failOnUnsupportedMockBukkitOperation
import java.net.InetSocketAddress

class DrawerCommandTest : FunSpec({
    test("player help discovers recipes, opens the ARC alias when available and keeps standalone help") {
        withWarehouse {
            DrawerItems(plugin).use { items ->
                items.register()
                ControllerMenu(plugin, storage).use { menu ->
                    val executor = DrawerCommand(plugin, items, controllers, menu, { 0 }) { true }
                    val command = PluginCommandUtils.createPluginCommand("arcdrawers", plugin)
                    command.setExecutor(executor)
                    fun help(vararg args: String) {
                        command.execute(player, command.name, args) shouldBe true
                    }
                    fun fallback() {
                        val chat = checkNotNull(player.nextComponentMessage())
                        PlainTextComponentSerializer.plainText().serialize(chat) shouldContain "Бочки для хранения"
                    }
                    help()
                    fallback()
                    val calls = mutableListOf<String>()
                    val grant = registerDrawerGuide { calls += it }
                    val key = NamespacedKey(plugin, DrawerItem.ONE.id)
                    player.undiscoverRecipe(key) shouldBe true
                    help("help")
                    player.hasDiscoveredRecipe(key) shouldBe true
                    help()
                    player.nextComponentMessage() shouldBe null
                    grant.setPermission("arc.help.ui.use", false)
                    help("help")
                    fallback()
                    calls shouldBe listOf("шкафы", "шкафы")
                }
            }
        }
    }

    test("only the local console gets a snapshot and rejected commands never inspect storage") {
        withWarehouse {
            failOnUnsupportedMockBukkitOperation {
                val console = paper.server.consoleSender
                val rcon = object : ConsoleCommandSender by console, RemoteConsoleCommandSender {
                    override fun getAddress() = InetSocketAddress(0)
                }
                val other = object : CommandSender by console {}
                val admin = paper.addPlayer("DrawerAdmin").apply {
                    isOp = true
                    addAttachment(plugin, "arcdrawers.admin", true)
                }
                player.addAttachment(plugin, "arcdrawers.debug", true)
                var reads = 0
                var ready = true
                val items = DrawerItems(plugin)
                ControllerMenu(plugin, storage).use { menu ->
                    val executor = DrawerCommand(plugin, items, controllers, menu, { 3 }) { reads++; ready }
                    val command = PluginCommandUtils.createPluginCommand("arcdrawers", plugin).apply {
                        setExecutor(executor)
                        tabCompleter = executor
                    }
                    val label = command.name
                    fun run(sender: CommandSender, vararg args: String) {
                        command.execute(sender, label, args) shouldBe true
                    }
                    fun complete(sender: CommandSender, vararg args: String) = command.tabComplete(sender, label, args)
                    fun consoleText() = generateSequence { console.nextComponentMessage() }
                        .joinToString("\n") { PlainTextComponentSerializer.plainText().serialize(it) }
                    for (sender in listOf(player, admin, rcon, other)) {
                        complete(sender, "deB") shouldBe emptyList()
                        complete(sender, "debug", "") shouldBe emptyList()
                        run(sender, "DeBuG")
                        run(sender, "debug", "help")
                        if (sender !== admin) {
                            complete(sender, "ad") shouldBe emptyList()
                            run(sender, "admin")
                        }
                    }
                    run(admin, "admin", "debug")
                    run(console, "debug", "extra")
                    reads shouldBe 0
                    consoleText().contains("version=") shouldBe false
                    generateSequence { admin.nextComponentMessage() }.count() shouldBe 3
                    complete(admin, "") shouldBe listOf("help", "admin", "give")
                    complete(console, "DE") shouldBe listOf("debug")
                    complete(admin, "give", player.name, "drawer_1") shouldBe listOf("drawer_1")
                    put(1, Drawer(DrawerLayout.TWO))
                    menu.open(player, controller)
                    run(admin, "AdMiN")
                    val rows = generateSequence { admin.nextComponentMessage() }
                        .map { PlainTextComponentSerializer.plainText().serialize(it) }.toList()
                    rows shouldBe listOf("Хранение доступно · Открыто терминалов 1", "/arcdrawers give Ник drawer_1 — выдать бочку")
                    repeat(2) {
                        run(console, "dEbUg")
                        val snapshot = consoleText()
                        snapshot shouldContain "ArcDrawers version="
                        snapshot shouldContain "ready=true storage=chunk-pdc+disks cachedNetworks=1 indexedRacks=0"
                        snapshot shouldContain "openTerminals=1 pendingChunks=3"
                        snapshot shouldContain "ArcCore=false PacketEvents=false"
                    }
                    menu.viewers shouldBe 1
                    ready = false
                    run(console, "admin")
                    consoleText() shouldBe "Хранение недоступно · Открыто терминалов 1"
                    run(admin, "give", player.name, "drawer_1")
                    items.identify(player.inventory.getItem(0)) shouldBe DrawerItem.ONE
                }
            }
        }
    }

    test("the rack count omits oversized indexes and becomes exact after removing a network") {
        withWarehouse {
            val blocks = (0..64).map { offset ->
                controller.getRelative(offset % 9, 0, offset / 9).apply {
                    type = org.bukkit.Material.BLAST_FURNACE
                    store.setController(this, true)
                    controllers.overview(this)
                }
            }
            controllers.indexedRacks shouldBe null
            controllers.remove(blocks.last())
            controllers.indexedRacks shouldBe 0
        }
    }
})

internal fun Warehouse.registerDrawerGuide(owner: String = "ARC", opened: (String) -> Unit): PermissionAttachment {
    val provider = paper.createSimplePlugin(owner)
    val command = PluginCommandUtils.createPluginCommand("справка", provider)
    command.setAliases(listOf("шкафы"))
    command.permission = "arc.help.ui.use"
    command.setExecutor { sender, _, label, args ->
        if (sender === player && args.isEmpty()) opened(label)
        true
    }
    paper.server.commandMap.register(owner.lowercase(), command) shouldBe true
    return player.addAttachment(provider, "arc.help.ui.use", true)
}
