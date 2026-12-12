package ru.arc.itemcatalog

import net.citizensnpcs.api.event.NPCRightClickEvent
import net.kyori.adventure.text.Component
import org.bukkit.event.EventHandler
import org.bukkit.event.EventPriority
import org.bukkit.event.HandlerList
import org.bukkit.event.Listener
import ru.arc.worldcontent.FurnitureDialogs

/** Only open the native shop. EconomyShopGUI owns the quote, checks, payment and delivery. */
internal class FurnitureVendor(private val npcId: Int) : Listener, AutoCloseable {
    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    fun onClick(event: NPCRightClickEvent) {
        if (event.npc.id != npcId || event.clicker.world.name != FurnitureDialogs.ORIGIN_WORLD) return
        event.isCancelled = true
        if (!event.clicker.performCommand("shop Furniture")) {
            event.clicker.sendMessage(Component.text("Магазин мебели сейчас недоступен."))
        }
    }

    override fun close() = HandlerList.unregisterAll(this)
}
