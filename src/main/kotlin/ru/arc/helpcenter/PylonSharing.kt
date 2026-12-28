package ru.arc.helpcenter

import org.bukkit.plugin.Plugin
import java.util.logging.Level

/** Attach once per ARC runtime, before players join, even when the help UI is disabled. */
internal object PylonSharing {
    var source: PylonResearchSource? = null
        private set
    private var detach: (() -> Unit)? = null
    private var loupe: AutoCloseable? = null

    @JvmOverloads
    fun install(plugin: Plugin, server: String?, attachLoupe: (Plugin) -> AutoCloseable = { PylonLoupe(it) }) {
        if (server != "spawn" && server != "survival" || source != null) return
        val plugins = plugin.server.pluginManager
        val nativeServer = server == "survival" && plugins.isPluginEnabled("Pylon") && plugins.isPluginEnabled("Rebar")
        // The loupe is independent of HuskSync. Its adapter checks the hooks it actually uses.
        if (nativeServer && loupe == null) {
            try {
                loupe = attachLoupe(plugin)
                plugin.logger.info("Pylon loupe feedback and crop protection enabled")
            } catch (failure: LinkageError) {
                plugin.logger.log(Level.WARNING, "Pylon loupe feedback and crop handling unavailable, incompatible API", failure)
            } catch (failure: Exception) {
                plugin.logger.log(Level.WARNING, "Cannot attach Pylon loupe feedback and crop handling", failure)
            }
        } else if (server == "survival" && !nativeServer) {
            val missing = listOf("Pylon", "Rebar").filterNot { plugins.isPluginEnabled(it) }
            plugin.logger.warning("Pylon loupe and native research unavailable, missing or disabled: ${missing.joinToString()}")
        }
        val sync = plugins.getPlugin("HuskSync")?.takeIf { it.isEnabled } ?: return
        try {
            val descriptions = pylonDescriptions()
            val native = if (nativeServer) {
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
        val listener = loupe
        loupe = null
        try {
            listener?.close()
        } finally {
            stop?.invoke()
        }
    }
}
