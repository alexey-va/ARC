package ru.arc.enchanting

import org.bukkit.command.Command
import org.bukkit.command.CommandExecutor
import org.bukkit.command.CommandSender
import org.bukkit.command.PluginCommand
import org.bukkit.command.TabCompleter
import org.bukkit.entity.Player
import org.bukkit.plugin.Plugin

/** NPCs and menus can dispatch directly, without a PlayerCommandPreprocessEvent. */
internal class EnchantmentMenuCommands(
    private val catalog: (Player, String?) -> Boolean,
    private val shop: (Player) -> Boolean,
    private val permission: (String) -> String,
) {
    internal enum class Route { CATALOG, INFO, SHOP }

    companion object {
        private val providerCommands = mapOf(
            "net.advancedplugins.ae.features.usercommands.UserEnchantmentsCommand" to Route.CATALOG,
            "net.advancedplugins.ae.features.usercommands.EnchantmentInfoCommand" to Route.INFO,
            "net.advancedplugins.ae.handlers.commands.EnchanterCommand" to Route.SHOP,
        )

        fun bind(provider: Plugin, catalog: (Player, String?) -> Boolean, shop: (Player) -> Boolean): AutoCloseable {
            val loader = provider.javaClass.classLoader
            val yaml = Class.forName("net.advancedplugins.ae.utils.YamlFile", false, loader)
            val commands = yaml.getField("COMMANDS").get(null)
            val read = yaml.getMethod("getString", String::class.java, String::class.java)
            val menus = EnchantmentMenuCommands(catalog, shop) { read.invoke(commands, it, "") as String }
            val known = provider.server.commandMap.knownCommands
            val main = provider.server.getPluginCommand("advancedenchantments:advancedenchantments")
                ?.takeIf { it.plugin === provider }
                ?: provider.server.getPluginCommand("advancedenchantments")?.takeIf { it.plugin === provider }
            // Only replace labels actually owned by AE. In particular /enchant may belong to CMI or vanilla.
            return menus.install(known, main) { command ->
                providerCommands[command.javaClass.name]?.takeIf { command.javaClass.classLoader === loader }
            }
        }
    }

    internal fun install(
        known: MutableMap<String, Command>,
        main: PluginCommand?,
        route: (Command) -> Route?,
    ): AutoCloseable {
        val replacements = known.toMap().mapNotNull { (label, original) ->
            val destination = route(original) ?: return@mapNotNull null
            label to MenuCommand(original, destination)
        }
        val executor = main?.executor
        val tabs = main?.tabCompleter
        val bridge = CommandExecutor { sender, command, label, args ->
            if (sender is Player && args.firstOrNull().equals("view", true) && allowed(sender, "enchantment-info")) {
                catalog(sender, args.getOrNull(1))
                true
            } else checkNotNull(executor).onCommand(sender, command, label, args)
        }
        val completion = tabs ?: executor as? TabCompleter
        val restore = AutoCloseable {
            if (main != null && main.executor === bridge) {
                main.setExecutor(executor)
                if (main.tabCompleter === completion) main.tabCompleter = tabs
            }
            for ((label, replacement) in replacements) {
                if (known[label] === replacement) known[label] = replacement.original
            }
        }
        try {
            for ((label, replacement) in replacements) known[label] = replacement
            if (main != null) {
                main.setExecutor(bridge)
                main.tabCompleter = completion
            }
        } catch (failure: Throwable) {
            restore.close()
            throw failure
        }
        return restore
    }

    private fun allowed(player: Player, key: String): Boolean =
        permission("$key.permission").let { it.isEmpty() || player.hasPermission(it) }

    private inner class MenuCommand(val original: Command, val route: Route) :
        Command(original.name, original.description, original.usage, original.aliases) {
        override fun execute(sender: CommandSender, label: String, args: Array<out String>): Boolean {
            if (sender !is Player) return original.execute(sender, label, args)
            when (route) {
                Route.CATALOG -> if (allowed(sender, "enchantments")) catalog(sender, null)
                    else return original.execute(sender, label, args)
                Route.INFO -> if (allowed(sender, "enchantment-info")) catalog(sender, args.firstOrNull())
                    else return original.execute(sender, label, args)
                Route.SHOP -> shop(sender) // The shop also rechecks AE access before payment.
            }
            return true
        }

        override fun tabComplete(sender: CommandSender, alias: String, args: Array<out String>): List<String> =
            original.tabComplete(sender, alias, args)
    }
}
