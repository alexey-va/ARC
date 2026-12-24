package ru.arc.rtp

import ru.arc.config.Config

// The proxy and LeafRTP keep their public "survival" selector across world changes.
// Permissions, the allowlist, and first-visit state always use the Bukkit name.
internal const val SURVIVAL_SELECTOR = "survival"

internal fun Config.survivalRtpWorld(): String =
    string("rtp-respawn.survival-world", SURVIVAL_SELECTOR).trim().lowercase()

internal fun vanillaOnlyRtp(): Boolean {
    val plugin = ru.arc.ARC.plugin ?: return false
    return ru.arc.config.ConfigManager.of(plugin.dataPath, "modules/misc.yml")
        .stringList("rtp-respawn.allowed-worlds", emptyList())
        .map { it.trim().lowercase() }.toSet() == setOf("vanilla")
}
