package ru.arc.rtp

import ru.arc.config.Config

// The proxy and LeafRTP keep their public "survival" selector across world changes.
// Permissions, the allowlist, and first-visit state always use the Bukkit name.
internal const val SURVIVAL_SELECTOR = "survival"

internal fun Config.survivalRtpWorld(): String =
    string("rtp-respawn.survival-world", SURVIVAL_SELECTOR).trim().lowercase()
