package ru.arc.helpcenter

import org.bukkit.entity.Player
import org.bukkit.event.EventHandler
import org.bukkit.event.HandlerList
import org.bukkit.event.Listener
import org.bukkit.event.player.PlayerQuitEvent
import org.bukkit.plugin.Plugin
import java.util.UUID

/** One navigation generation shared by all main-menu screens and async completions. */
internal class HelpCenterNavigation(private val plugin: Plugin, private val onNavigate: (Player) -> Unit = {}) : Listener, AutoCloseable {
    private data class Visit(val token: Long, val reopen: (() -> Unit)?)
    private var serial = 0L
    var closed = false
        private set
    private val visits = mutableMapOf<UUID, Visit>()

    init { plugin.server.pluginManager.registerEvents(this, plugin) }

    fun visit(player: Player, reopen: (() -> Unit)? = null): Long = (++serial).also {
        if (closed) return@also
        onNavigate(player)
        visits[player.uniqueId] = Visit(it, reopen)
    }

    fun isCurrent(player: Player, token: Long): Boolean = visits[player.uniqueId]?.token == token

    /** Opening or closing a view inside InventoryClickEvent is unsafe. Ignore an intervening visit. */
    fun afterClick(player: Player, token: Long, action: () -> Unit) {
        plugin.server.scheduler.runTask(plugin, Runnable {
            if (player.isOnline && isCurrent(player, token)) action()
        })
    }

    fun returnTarget(player: Player): (() -> Unit)? = visits[player.uniqueId]?.reopen

    @EventHandler
    fun onQuit(event: PlayerQuitEvent) { visits.remove(event.player.uniqueId) }

    override fun close() {
        closed = true
        visits.clear()
        HandlerList.unregisterAll(this)
    }
}
