package ru.arc.helpcenter

import org.bukkit.plugin.Plugin
import java.util.logging.Level

/** Attach once per ARC runtime, before players join, even when the help UI is disabled. */
internal object PylonSharing {
    var source: PylonResearchSource? = null
        private set
    private var detach: (() -> Unit)? = null

    fun install(plugin: Plugin, server: String?) {
        if (server != "spawn" && server != "survival" || source != null) return
        val plugins = plugin.server.pluginManager
        val sync = plugins.getPlugin("HuskSync")?.takeIf { it.isEnabled } ?: return
        try {
            val descriptions = pylonDescriptions()
            val native = if (server == "survival" && plugins.isPluginEnabled("Pylon") && plugins.isPluginEnabled("Rebar")) {
                RebarResearchSource(descriptions)
            } else null
            val bridge = HuskPylonResearch(plugin, sync, server == "spawn", native, PylonSharedCatalog(descriptions))
            source = bridge
            detach = bridge::close
        } catch (failure: LinkageError) {
            plugin.logger.log(Level.SEVERE, "Pylon sync unavailable, incompatible plugin API", failure)
        } catch (failure: Exception) {
            plugin.logger.log(Level.SEVERE, "Pylon sync unavailable, preserving native research", failure)
        }
    }

    fun close() {
        val stop = detach
        detach = null
        source = null
        stop?.invoke()
    }
}
