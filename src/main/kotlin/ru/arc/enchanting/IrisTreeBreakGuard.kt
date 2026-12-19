package ru.arc.enchanting

import org.bukkit.event.EventPriority
import org.bukkit.event.HandlerList
import org.bukkit.event.block.BlockBreakEvent
import org.bukkit.plugin.Plugin
import org.bukkit.plugin.RegisteredListener
import java.util.logging.Level

/**
 * AE 9.25.1 rolls mining souls inside BlockTrack itself (no cancellable soul event).
 * Route only that registration through a predicate. Keep the native listener, plugin,
 * priority and cancellation policy so Bukkit can still retire it with AE.
 */
internal class IrisTreeBreakGuard(
    private val handlers: HandlerList,
    private val native: RegisteredListener,
    private val internalBreak: (BlockBreakEvent) -> Boolean,
) : AutoCloseable {
    private var skipped = 0L
    private var failed = false
    private val filtered = RegisteredListener(native.listener, { _, event ->
        if (event is BlockBreakEvent && skip(event)) skipped++ else native.callEvent(event)
    }, native.priority, native.plugin, native.isIgnoringCancelled)

    init {
        check(handlers.registeredListeners.any { it === native })
        handlers.register(filtered)
        handlers.unregister(native)
    }

    private fun skip(event: BlockBreakEvent): Boolean {
        if (failed || event.javaClass == BlockBreakEvent::class.java) return false
        return try {
            internalBreak(event)
        } catch (failure: ReflectiveOperationException) {
            failed = true
            native.plugin.logger.log(Level.WARNING, "ARC disabled Iris filtering for AE BlockTrack", failure)
            false
        }
    }

    fun diagnostics(): String {
        val active = !failed && handlers.registeredListeners.any { it === filtered }
        return "irisTreeBlockTrack=${if (active) "on" else "inactive"} skipped=$skipped"
    }

    override fun close() {
        // AE may already have disabled or replaced its listener. Never resurrect a stale registration.
        if (handlers.registeredListeners.none { it === filtered }) return
        handlers.unregister(filtered)
        if (native.plugin.isEnabled) handlers.register(native)
    }

    companion object {
        private const val TRACKER = "net.advancedplugins.ae.items.item.BlockTrack"

        fun bind(owner: Plugin, ae: Plugin, iris: Plugin?): IrisTreeBreakGuard? {
            if (iris?.isEnabled != true || !ae.isEnabled) return null
            if (ae.pluginMeta.version != "9.25.1" || iris.pluginMeta.version != "4.3.8") {
                owner.logger.warning("Unverified AE/Iris tree-feller versions. Keeping native BlockTrack.")
                return null
            }
            val handlers = BlockBreakEvent.getHandlerList()
            val native = handlers.registeredListeners.singleOrNull {
                it.plugin === ae && it.listener.javaClass.name == TRACKER
            }
            if (native == null || native.priority != EventPriority.NORMAL || native.isIgnoringCancelled) {
                owner.logger.warning("Unexpected AE BlockTrack registration. Keeping native behavior.")
                return null
            }
            // Optional Iris API is provided by its own loader. An integration may request a fell
            // early, so require a routed drop AND a managed event, never just Shift or an axe.
            return try {
                val loader = iris.javaClass.classLoader
                val router = Class.forName("art.arcane.iris.world.tree.BlockDropRouter", false, loader)
                val service = Class.forName("art.arcane.iris.api.tree.IrisTreeFellerService", false, loader)
                val managed = service.getMethod("isManagedBreak", BlockBreakEvent::class.java)
                val services = owner.server.servicesManager
                IrisTreeBreakGuard(handlers, native) { event ->
                    if (!router.isInstance(event)) return@IrisTreeBreakGuard false
                    val registration = services.getRegistration(service)
                    registration?.plugin === iris && managed.invoke(registration.provider, event) == true
                }.also { owner.logger.info("AE BlockTrack counts only the initial hit for Iris trees") }
            } catch (failure: ReflectiveOperationException) {
                owner.logger.log(Level.WARNING, "Iris tree-feller API unavailable. Keeping native BlockTrack.", failure)
                null
            }
        }
    }
}
