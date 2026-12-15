package ru.arc.hooks

import org.bukkit.Bukkit
import org.bukkit.Location
import org.bukkit.plugin.Plugin
import ru.ruscrafting.ecia.api.CrateLocationService

/** Optional service owned by ArcExcellentCrates. Resolve again after every provider reload. */
internal object ManagedCrates {
    private fun owner() = Bukkit.getPluginManager().getPlugin("ArcExcellentCrates")

    fun service(): CrateLocationService? = owner()?.let(::registered)

    private fun registered(owner: Plugin): CrateLocationService? {
        if (!owner.isEnabled) return null
        return try {
            Bukkit.getServicesManager().getRegistration(CrateLocationService::class.java)
                ?.takeIf { it.plugin === owner }?.provider
        } catch (_: LinkageError) {
            null
        }
    }

    /** Absent plugin means ordinary blocks. An installed but unavailable classifier is unknown. */
    fun contains(location: Location): Boolean? {
        val owner = owner() ?: return false
        return try {
            registered(owner)?.isCrateLocation(location)
        } catch (_: RuntimeException) {
            null
        } catch (_: LinkageError) {
            null
        }
    }
}
