package ru.arc.garden

import net.kyori.adventure.text.Component
import ru.arc.core.BudgetedTaskQueue
import ru.arc.paper.display.PaperPacketDisplays
import org.bukkit.command.Command
import org.bukkit.command.CommandSender
import org.bukkit.command.ConsoleCommandSender
import org.bukkit.command.RemoteConsoleCommandSender
import org.bukkit.entity.Player
import org.bukkit.inventory.ItemStack
import java.util.function.BiFunction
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

open class ArcGardenPlugin : JavaPlugin(), BiFunction<String, Int, ItemStack?> {
    private var brewery: Brewery? = null

    /** Optional drink factory for the arcade. A shop sample can never count as a handmade bottle. */
    override fun apply(recipe: String, quality: Int): ItemStack? = createDrink(recipe, quality)

    fun createDrink(recipe: String, quality: Int): ItemStack? = brewery?.sample(recipe, quality)

    private var runtime: PaperPluginRuntime? = null
    private var journal: GardenJournal? = null
    private var garden: GardenListener? = null
    private var kitchen: KitchenService? = null
    private var gardener: GardenerService? = null
    private var displays: PaperPacketDisplays? = null
    private var store: GardenStore? = null
    private lateinit var messages: LocalizedMiniMessage

    override fun onEnable() {
        // Registering both engines could consume one seed twice and fork the world state.
        if (server.pluginManager.getPlugin("CustomCrops") != null) {
            logger.severe("CustomCrops is installed. Restore the previous ArcGarden or finish the migration first.")
            server.pluginManager.disablePlugin(this)
            return
        }
        ArcLogging.install(PaperLoggingPlatform("ArcGarden"), LoggingConfigSource { EmptyConfig })
        PaperArcRuntime.installScheduling(this)
        val owner = PaperPluginRuntime(this).also { runtime = it; it.start() }
        val file = "locales/ru.yml"
        if (!dataFolder.resolve(file).isFile) saveResource(file, false)
        val config = Config(dataFolder.toPath(), file).also { it.mergeMissingFromBundled(file) }
        messages = LocalizedMiniMessage(mapOf("ru" to ConfigLocaleCatalog(config)), { "ru" })
        val placement = GardenPlacement(checkNotNull(server.pluginManager.getPlugin("ItemsAdder")))
        server.pluginManager.registerEvents(placement, this)
        GardenAccess.install(this)
        val work = owner.own(BudgetedTaskQueue(owner.tasks))
        if (server.pluginManager.isPluginEnabled("packetevents")) {
            try {
                displays = PaperPacketDisplays(this, "arc-garden", work)
            } catch (e: IllegalArgumentException) {
                logger.warning("Water display service unavailable. Using the action bar instead.")
            } catch (e: IllegalStateException) {
                logger.warning("Water display service not ready. Using the action bar instead.")
            }
        }
        val storage = GardenStore(this, owner.tasks, work).also { store = it }
        val garden = GardenListener(this, owner.tasks, messages, placement, storage, displays).also { this.garden = it }
        storage.tick = garden::tick
        server.pluginManager.registerEvents(storage, this)
        server.worlds.forEach(storage::open)
        val workers = GardenerService(storage, garden::waterBed, GardenPayments::hired).also { gardener = it }
        server.pluginManager.registerEvents(workers, this)
        server.pluginManager.registerEvents(GardenerGuard, this)
        server.onlinePlayers.forEach(workers::join)
        owner.tasks.runTimer(2L, 2L, workers::tick)
        val brewing = server.pluginManager.getPlugin("BreweryX") == null
        val book = GardenJournal(this, garden::discoveries, GardenSeeds::heldName, GardenSeeds::rename, workers, brewing = brewing)
        journal = book
        val counters = KitchenService(book, displays).also { kitchen = it }
        server.pluginManager.registerEvents(counters, this)
        server.pluginManager.registerEvents(KitchenEffects, this)
        server.pluginManager.registerEvents(KitchenAim(counters::aim), this)
        server.worlds.filter(::gardenWorld).forEach { counters.open(it, work) }
        owner.tasks.runTimer(5L, 5L, counters::tick)
        if (brewing) {
            brewery = Brewery(this, owner, work, book, counters, displays)
        } else {
            // A rollback must not turn paid equipment into unprotected vanilla containers.
            server.pluginManager.registerEvents(BrewBlocks({ _, _ -> }, {}, { false }) { player, _ ->
                player.sendMessage("Пивоварня пока недоступна.")
            }, this)
            logger.warning("BreweryX detected. ArcGarden brewing and drink effects are disabled.")
        }
        for (name in listOf("garden", "brew")) checkNotNull(getCommand(name)).apply {
            setExecutor(this@ArcGardenPlugin)
            tabCompleter = this@ArcGardenPlugin
        }
        server.pluginManager.registerEvents(garden, this)
        owner.registerHealth("garden") {
            val dependencies = mapOf(
                "itemsadder" to server.pluginManager.isPluginEnabled("ItemsAdder"),
                "garden_storage" to (storage.failed == 0),
            )
            RuntimeHealthContribution(
                state = if (journal != null && dependencies.values.all { it }) RuntimeHealthState.UP else RuntimeHealthState.DOWN,
                dependencies = dependencies,
            )
        }
        owner.ready("perennials" to GardenSpecies.entries.size, "dishes" to KitchenRecipe.entries.size,
            "drinks" to if (brewery == null) 0 else BrewRecipe.entries.size)
        owner.reportHealthEvery(12000L)
    }

    private fun CommandSender.localConsole() = this is ConsoleCommandSender && this !is RemoteConsoleCommandSender
    private fun CommandSender.admin() = localConsole() || (this is Player && isOnline && hasPermission("arcgarden.admin"))

    private fun CommandSender.canReload() = localConsole() ||
        (this is Player && isOnline && hasPermission("customcrops.command.reload"))

    override fun onCommand(sender: CommandSender, command: Command, label: String, args: Array<out String>): Boolean {
        if (command.name == "brew") {
            brewery?.command(sender, args, sender.localConsole()) ?: sender.sendMessage("Пивоварня пока недоступна.")
            return true
        }
        val action = args.firstOrNull()?.lowercase()
        if (action != "admin" && action != "debug" && action != "reload") {
            if (sender !is Player) sender.sendMessage("Садовую книгу можно открыть в игре.")
            else when (action) {
                "brew", "пивоварня" -> if (brewery != null) journal?.brew(sender) else sender.sendMessage("Пивоварня пока недоступна.")
                "kitchen", "кухня" -> journal?.kitchen(sender)
                "gardener", "садовник" -> journal?.gardener(sender)
                else -> journal?.open(sender)
            }
            return true
        }
        val allowed = when (action) {
            "debug" -> sender.localConsole()
            "reload" -> sender.canReload()
            else -> sender.admin()
        }
        if (!allowed) {
            sender.sendMessage(messages.render("denied"))
            return true
        }
        val detail = args.getOrNull(1)?.lowercase()
        if (args.size != 1 && !(action == "debug" && args.size == 2 && detail in listOf("worlds", "data"))) {
            sender.sendMessage("/garden $action")
            return true
        }
        val listener = garden
        val plugins = server.pluginManager
        val storage = store
        val items = plugins.isPluginEnabled("ItemsAdder")
        val ready = listener != null && journal != null && storage != null && storage.failed == 0 && items
        if (action == "reload" && listener != null && storage != null && items) {
            listener.reload()
            sender.sendMessage(messages.render("admin-reloading"))
        } else if (action == "debug") {
            if (detail == "worlds") {
                val worlds = server.worlds.filter(::gardenWorld)
                sender.sendMessage(StructuredDebugLine("ARCGARDEN_WORLDS").line(listOf(
                    "worlds" to worlds.joinToString(",") { it.name }, "garden_chunks" to storage?.loaded,
                    "pending" to storage?.migrating, "errors" to storage?.failed,
                )))
                return true
            }
            val counters = listener?.debugDetails() ?: listOf("listener" to "unavailable")
            sender.sendMessage(StructuredDebugLine("ARCGARDEN_DEBUG").line(listOf(
                "version" to pluginMeta.version, "ready" to ready, "journal" to (journal != null),
                "items_adder" to items, "crops" to GardenRules.crops.size,
                "garden_chunks" to storage?.loaded, "imported" to storage?.imported,
                "pending" to storage?.migrating, "errors" to storage?.failed,
                "perennials" to GardenSpecies.entries.size,
            ) + counters))
        } else if (ready) {
            sender.sendMessage(messages.render("admin-ready", values = mapOf(
                "species" to Component.text(GardenSpecies.entries.size), "pollen" to Component.text(listener.pollenSamples))))
            if (sender is Player) sender.sendMessage(messages.render("admin-book"))
        } else {
            sender.sendMessage(messages.render("admin-unavailable"))
        }
        return true
    }

    override fun onTabComplete(sender: CommandSender, command: Command, alias: String, args: Array<out String>): List<String> {
        if (command.name == "brew") {
            val options = when {
                args.size == 1 && sender is Player -> listOf("info", "quiet", "help")
                args.size == 1 && sender.localConsole() -> listOf("give")
                args.size == 2 && sender.localConsole() -> BrewRecipe.entries.map { it.id }
                else -> emptyList()
            }
            return options.filter { it.startsWith(args.lastOrNull().orEmpty(), ignoreCase = true) }
        }
        if (args.size == 2 && args[0].equals("debug", true) && sender.localConsole()) {
            return listOf("data", "worlds").filter { it.startsWith(args[1], ignoreCase = true) }
        }
        if (args.size != 1) return emptyList()
        return buildList {
            if (sender is Player) {
                add("kitchen")
                if (brewery != null) add("brew")
                add("gardener")
            }
            if (sender.admin()) add("admin")
            if (sender.localConsole()) add("debug")
            if (sender.canReload()) add("reload")
        }.filter { it.startsWith(args[0], ignoreCase = true) }
    }

    override fun onDisable() {
        HandlerList.unregisterAll(this)
        brewery?.close()
        brewery = null
        kitchen?.close()
        kitchen = null
        gardener?.close()
        gardener = null
        journal?.close()
        journal = null
        garden?.finishBreaks()
        garden = null
        store?.close()
        store = null
        displays?.closeAsync()
        displays = null
        runtime?.close()
        runtime = null
        ArcLogging.close()
    }
}
