package ru.arc.enchanting

import org.bukkit.command.Command
import org.bukkit.command.CommandSender
import org.bukkit.command.PluginCommand
import org.bukkit.command.TabExecutor
import org.bukkit.plugin.Plugin
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertSame
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import ru.arc.enchanting.EnchantmentMenuCommands.Route
import ru.arc.paper.testing.MockBukkitTestRuntime

class EnchantmentMenuCommandsTest {
    @Test
    fun `direct dispatch and aliases show dialogs while other plugin commands keep their owners`() {
        MockBukkitTestRuntime.open().use { paper ->
            val player = paper.addPlayer("Reader")
            val plugin = paper.createSimplePlugin("BookProvider")
            val previous = mutableListOf<String>()
            fun command(name: String) = object : Command(name) {
                override fun execute(sender: CommandSender, label: String, args: Array<out String>): Boolean {
                    previous += label
                    return true
                }
            }
            val list = command("enchants")
            val info = command("enchant")
            val shop = command("enchanter")
            val cmi = command("enchant")
            val vanilla = command("enchant")
            val known = mutableMapOf<String, Command>(
                "enchants" to list, "enchants:enchants" to list, "enchant:enchant" to info,
                "enchanter" to shop, "enchanter:enchanter" to shop, "enchant" to cmi, "minecraft:enchant" to vanilla,
            )
            val main = PluginCommand::class.java.getDeclaredConstructor(String::class.java, Plugin::class.java)
                .also { it.isAccessible = true }.newInstance("advancedenchantments", plugin)
            val original = object : TabExecutor {
                override fun onCommand(sender: CommandSender, cmd: Command, label: String, args: Array<out String>): Boolean {
                    previous += "$label ${args.first()}"
                    return true
                }
                override fun onTabComplete(sender: CommandSender, cmd: Command, label: String, args: Array<out String>) =
                    listOf("view", "info")
            }
            main.setExecutor(original)
            val opened = mutableListOf<String>()
            var required = ""
            val menus = EnchantmentMenuCommands({ _, id -> opened.add(id ?: "guide") }, { opened.add("shop") }, { required })
            val routes = mapOf(list to Route.CATALOG, info to Route.INFO, shop to Route.SHOP)
            fun run(label: String, vararg args: String) = assertTrue(known.getValue(label).execute(player, label, args))
            val replacement = command("new-owner")
            repeat(2) { iteration ->
                menus.install(known, main, routes::get).use {
                    run("enchants")
                    run("enchants:enchants")
                    run("enchant:enchant", "immortal")
                    run("enchanter")
                    run("enchanter:enchanter")
                    for (label in listOf("ae", "customenchants", "advancedenchantments:ae")) {
                        main.execute(player, label, arrayOf("VIEW", "angelic"))
                    }
                    assertEquals(listOf("guide", "guide", "immortal", "shop", "shop", "angelic", "angelic", "angelic"), opened)
                    assertTrue(previous.isEmpty())
                    assertEquals(listOf("view", "info"), main.tabComplete(player, "ae", arrayOf("")))
                    run("minecraft:enchant", "Reader", "sharpness")
                    run("enchant", "Reader", "sharpness")
                    main.execute(player, "ae", arrayOf("info", "angelic"))
                    main.execute(player, "ae", arrayOf("reload"))
                    required = "provider.restricted"
                    run("enchants")
                    main.execute(player, "ae", arrayOf("view", "angelic"))
                    assertEquals(listOf("minecraft:enchant", "enchant", "ae info", "ae reload", "enchants", "ae view"), previous)
                    assertEquals(8, opened.size)
                    if (iteration == 1) known["enchanter"] = replacement
                }
                assertSame(original, main.executor)
                assertSame(list, known["enchants"])
                assertSame(info, known["enchant:enchant"])
                assertSame(if (iteration == 1) replacement else shop, known["enchanter"])
                assertSame(shop, known["enchanter:enchanter"])
                required = ""
                opened.clear()
                previous.clear()
            }
        }
    }
}
