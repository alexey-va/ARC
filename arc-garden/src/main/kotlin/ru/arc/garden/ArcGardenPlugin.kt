package ru.arc.garden

import net.kyori.adventure.text.Component
import net.momirealms.customcrops.api.BukkitCustomCropsPlugin
import org.bukkit.command.Command
import org.bukkit.command.CommandSender
import org.bukkit.command.ConsoleCommandSender
import org.bukkit.command.RemoteConsoleCommandSender
import org.bukkit.entity.Player
import org.bukkit.event.HandlerList
import org.bukkit.plugin.java.JavaPlugin
import ru.arc.config.Config
import ru.arc.config.EmptyConfig
import ru.arc.core.PaperArcRuntime
import ru.arc.logging.ArcLogging
import ru.arc.logging.LoggingConfigSource
import ru.arc.logging.paper.PaperLoggingPlatform
import ru.arc.observability.RuntimeHealthContribution
import ru.arc.observability.RuntimeHealthState
import ru.arc.observability.StructuredDebugLine
import ru.arc.paper.runtime.PaperPluginRuntime
import ru.arc.text.ConfigLocaleCatalog
import ru.arc.text.LocalizedMiniMessage

open class ArcGardenPlugin : JavaPlugin() {
    private var runtime: PaperPluginRuntime? = null
    private var journal: GardenJournal? = null
    private var garden: GardenListener? = null
    private lateinit var messages: LocalizedMiniMessage

    override fun onEnable() {
        ArcLogging.install(PaperLoggingPlatform("ArcGarden"), LoggingConfigSource { EmptyConfig })
        PaperArcRuntime.installScheduling(this)
        val owner = PaperPluginRuntime(this).also { runtime = it; it.start() }
        val file = "locales/ru.yml"
        if (!dataFolder.resolve(file).isFile) saveResource(file, false)
        val config = Config(dataFolder.toPath(), file).also { it.mergeMissingFromBundled(file) }
        messages = LocalizedMiniMessage(mapOf("ru" to ConfigLocaleCatalog(config)), { "ru" })
        val placement = GardenPlacement(checkNotNull(server.pluginManager.getPlugin("ItemsAdder")))
        server.pluginManager.registerEvents(placement, this)
        val garden = GardenListener(owner.tasks, messages, placement).also { this.garden = it }
        journal = GardenJournal(this, garden::discoveries, GardenSeeds::heldName, GardenSeeds::rename)
        checkNotNull(getCommand("garden")).apply {
            setExecutor(this@ArcGardenPlugin)
            tabCompleter = this@ArcGardenPlugin
        }
        server.pluginManager.registerEvents(garden, this)
        owner.registerHealth("garden") {
            val dependencies = mapOf(
                "itemsadder" to server.pluginManager.isPluginEnabled("ItemsAdder"),
                "customcrops" to server.pluginManager.isPluginEnabled("CustomCrops"),
            )
            RuntimeHealthContribution(
                state = if (journal != null && dependencies.values.all { it }) RuntimeHealthState.UP else RuntimeHealthState.DOWN,
                dependencies = dependencies,
            )
        }
        owner.ready("perennials" to GardenSpecies.entries.size)
        owner.reportHealthEvery(12000L)
    }

    private fun CommandSender.localConsole() = this is ConsoleCommandSender && this !is RemoteConsoleCommandSender
    private fun CommandSender.admin() = localConsole() || (this is Player && isOnline && hasPermission("arcgarden.admin"))

    override fun onCommand(sender: CommandSender, command: Command, label: String, args: Array<out String>): Boolean {
        val action = args.firstOrNull()?.lowercase()
        if (action != "admin" && action != "debug") {
            if (sender is Player) journal?.open(sender) else sender.sendMessage("Садовую книгу можно открыть в игре.")
            return true
        }
        val allowed = if (action == "debug") sender.localConsole() else sender.admin()
        if (!allowed) {
            sender.sendMessage(messages.render("denied"))
            return true
        }
        if (args.size != 1) {
            sender.sendMessage("/garden $action")
            return true
        }
        val listener = garden
        val plugins = server.pluginManager
        val crops = plugins.isPluginEnabled("CustomCrops")
        val items = plugins.isPluginEnabled("ItemsAdder")
        val reloading = crops && BukkitCustomCropsPlugin.isReloading()
        val ready = listener != null && journal != null && crops && items && !reloading
        if (action == "debug") {
            val counters = listener?.debugDetails() ?: listOf("listener" to "unavailable")
            sender.sendMessage(StructuredDebugLine("ARCGARDEN_DEBUG").line(listOf(
                "version" to pluginMeta.version, "ready" to ready, "journal" to (journal != null),
                "custom_crops" to crops, "items_adder" to items, "crops_reloading" to reloading,
                "perennials" to GardenSpecies.entries.size,
            ) + counters))
        } else if (ready) {
            sender.sendMessage(messages.render("admin-ready", values = mapOf(
                "species" to Component.text(GardenSpecies.entries.size), "pollen" to Component.text(listener.pollenSamples))))
            if (sender is Player) sender.sendMessage(messages.render("admin-book"))
        } else {
            sender.sendMessage(messages.render(if (reloading) "admin-reloading" else "admin-unavailable"))
        }
        return true
    }

    override fun onTabComplete(sender: CommandSender, command: Command, alias: String, args: Array<out String>): List<String> {
        if (args.size != 1) return emptyList()
        return buildList {
            if (sender.admin()) add("admin")
            if (sender.localConsole()) add("debug")
        }.filter { it.startsWith(args[0], ignoreCase = true) }
    }

    override fun onDisable() {
        HandlerList.unregisterAll(this)
        journal?.close()
        journal = null
        garden = null
        runtime?.close()
        runtime = null
        ArcLogging.close()
    }
}
