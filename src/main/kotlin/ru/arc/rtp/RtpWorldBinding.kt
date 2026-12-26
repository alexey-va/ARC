package ru.arc.rtp

import ru.arc.ARC
import ru.arc.config.Config
import ru.arc.config.ConfigManager

// The proxy and LeafRTP keep their public "survival" selector across world changes.
// Permissions, the allowlist, and first-visit state always use the Bukkit name.
internal const val SURVIVAL_SELECTOR = "survival"

internal fun Config.survivalRtpWorld(): String =
    string("rtp-respawn.survival-world", SURVIVAL_SELECTOR).trim().lowercase()

/** Public selector to Bukkit world, in the order used by the travel menus. */
internal class RtpWorldBinding(
    private val survivalWorld: String = SURVIVAL_SELECTOR,
    private val allowedWorlds: Set<String> = setOf(SURVIVAL_SELECTOR, "mining", "vanilla"),
) {
    val destinations = buildMap {
        if ("vanilla" in allowedWorlds) put("vanilla", "vanilla")
        if ("mining" in allowedWorlds) put("mining", "mining")
        // A temporary survival-world: vanilla must not advertise a second, fictitious biome world.
        if (survivalWorld in allowedWorlds && !containsValue(survivalWorld)) put(SURVIVAL_SELECTOR, survivalWorld)
    }

    val defaultSelector: String? = SURVIVAL_SELECTOR.takeIf { it in destinations } ?: destinations.keys.firstOrNull()

    fun networkWorld(requested: String, currentWorld: String): String? = when (requested) {
        NetworkRtpRequest.CURRENT_WORLD ->
            currentWorld.trim().lowercase().takeIf { it in allowedWorlds }
                ?: allowedWorlds.singleOrNull()
                ?: destinations["vanilla"]?.takeIf { SURVIVAL_SELECTOR !in destinations }
        SURVIVAL_SELECTOR -> destinations[SURVIVAL_SELECTOR]
            ?: survivalWorld.takeIf { allowedWorlds.singleOrNull() == it }
        else -> requested.takeIf { it in allowedWorlds }
    }
}

internal fun Config.rtpWorldBinding() = RtpWorldBinding(
    survivalWorld = survivalRtpWorld(),
    allowedWorlds = stringList("rtp-respawn.allowed-worlds", listOf(SURVIVAL_SELECTOR, "mining", "vanilla"))
        .map { it.trim().lowercase() }.filter(String::isNotEmpty).toSet(),
)

internal fun currentRtpWorlds(): RtpWorldBinding {
    val plugin = ARC.plugin ?: return RtpWorldBinding()
    return ConfigManager.of(plugin.dataPath, "modules/misc.yml").rtpWorldBinding()
}
