package ru.arc.garden

import org.bukkit.Bukkit
import org.bukkit.Material
import org.bukkit.command.CommandSender
import org.bukkit.entity.Player
import org.bukkit.event.EventHandler
import org.bukkit.event.EventPriority
import org.bukkit.event.Listener
import org.bukkit.event.player.PlayerItemConsumeEvent
import org.bukkit.inventory.ItemStack
import ru.arc.core.BudgetedTaskQueue
import ru.arc.paper.display.PaperPacketDisplays
import ru.arc.paper.runtime.PaperPluginRuntime

/** Drinks travel with the player. Physical production stays in the two garden worlds. */
internal class Brewery(
    plugin: ArcGardenPlugin, owner: PaperPluginRuntime, work: BudgetedTaskQueue,
    private val book: GardenJournal, kitchen: KitchenService, displays: PaperPacketDisplays?,
) : Listener, AutoCloseable {
    private val buzz = BrewBuzz(displays)
    private val production = BrewService(book, kitchen, displays)

    init {
        buzz.connect(plugin)
        kitchen.inventoryReady = buzz::inventoryReady
        val server = plugin.server
        for (listener in listOf(this, buzz, BrewItems, BrewCreativeGuard, production, production.blocks)) {
            server.pluginManager.registerEvents(listener, plugin)
        }
        server.worlds.filter(::gardenWorld).forEach { production.blocks.open(it, work) }
        owner.tasks.runTimer(4L, 4L, production::tick)
        owner.tasks.runTimer(5L, 5L, buzz::tick)
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    fun drank(event: PlayerItemConsumeEvent) {
        val item = event.item
        if (item.type != Material.POTION) return
        val drink = BrewItems.read(item) ?: return
        buzz.sip(event.player, drink)
    }

    fun sample(id: String, quality: Int): ItemStack? {
        if (!Bukkit.isPrimaryThread() || quality !in 1..10) return null
        val recipe = BrewRecipe.find(id) ?: return null
        return BrewItems.create(BrewDrink(recipe, quality), crafted = false)
    }

    fun command(sender: CommandSender, args: Array<out String>, console: Boolean) {
        when (args.firstOrNull()?.lowercase()) {
            "give", "create" -> {
                if (!console) return sender.sendMessage("Нет доступа к этой команде.")
                val quality = args.getOrNull(2)?.toIntOrNull()
                val player = if (args.size == 4) Bukkit.getPlayerExact(args[3]) else null
                if (quality == null || player == null || !player.isOnline) return sender.sendMessage("/brew give <id> <1–10> <игрок>")
                val slot = player.inventory.storageContents.indexOfFirst { it == null || it.type.isAir }
                if (slot < 0) return sender.sendMessage("Нет свободной ячейки.")
                val bottle = sample(args[1], quality) ?: return sender.sendMessage("Проверьте рецепт и качество.")
                // ARC and the tavern inspect exactly this slot synchronously, then mark the origin.
                player.inventory.setItem(slot, bottle)
            }
            else -> {
                if (sender !is Player) return sender.sendMessage("Рецептов · ${BrewRecipe.entries.size}")
                when (args.firstOrNull()?.lowercase()) {
                    "info" -> {
                        sender.sendMessage(buzz.status(sender))
                        BrewReceipt.read(sender)?.let {
                            sender.sendMessage("${it.note(System.currentTimeMillis())} · ${it.cell.coords}")
                        }
                    }
                    "quiet" -> sender.sendMessage(buzz.toggle(sender))
                    else -> book.brew(sender)
                }
            }
        }
    }

    override fun close() {
        production.close()
        buzz.close()
    }
}
