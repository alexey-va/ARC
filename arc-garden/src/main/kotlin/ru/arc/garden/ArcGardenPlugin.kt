package ru.arc.garden

import org.bukkit.command.Command
import org.bukkit.command.CommandSender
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
import ru.arc.paper.runtime.PaperPluginRuntime
import ru.arc.text.ConfigLocaleCatalog
import ru.arc.text.LocalizedMiniMessage

open class ArcGardenPlugin : JavaPlugin() {
    private var runtime: PaperPluginRuntime? = null
    private var journal: GardenJournal? = null

    override fun onEnable() {
        ArcLogging.install(PaperLoggingPlatform("ArcGarden"), LoggingConfigSource { EmptyConfig })
        PaperArcRuntime.installScheduling(this)
        val owner = PaperPluginRuntime(this).also { runtime = it; it.start() }
        val file = "locales/ru.yml"
        if (!dataFolder.resolve(file).isFile) saveResource(file, false)
        val config = Config(dataFolder.toPath(), file).also { it.mergeMissingFromBundled(file) }
        val messages = LocalizedMiniMessage(mapOf("ru" to ConfigLocaleCatalog(config)), { "ru" })
        val placement = GardenPlacement(checkNotNull(server.pluginManager.getPlugin("ItemsAdder")))
        server.pluginManager.registerEvents(placement, this)
        val garden = GardenListener(owner.tasks, messages, placement)
        journal = GardenJournal(this, garden::discoveries, GardenSeeds::heldName, GardenSeeds::rename)
        checkNotNull(getCommand("garden")).setExecutor(this)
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

    override fun onCommand(sender: CommandSender, command: Command, label: String, args: Array<out String>): Boolean {
        if (sender is Player) journal?.open(sender) else sender.sendMessage("Садовую книгу можно открыть в игре.")
        return true
    }

    override fun onDisable() {
        HandlerList.unregisterAll(this)
        journal?.close()
        journal = null
        runtime?.close()
        runtime = null
        ArcLogging.close()
    }
}
