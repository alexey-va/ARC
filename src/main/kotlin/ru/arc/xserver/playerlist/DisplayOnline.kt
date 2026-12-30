package ru.arc.xserver.playerlist

import me.clip.placeholderapi.PlaceholderAPI
import org.bukkit.Bukkit
import org.bukkit.entity.Player

internal const val DISPLAY_ONLINE_PLACEHOLDER = "%tab_placeholder_rc_display_online%"

/** Presentation only. Player lookup and server populations still use PlayerManager. */
internal fun displayOnline(player: Player): Int? {
    if (!Bukkit.getPluginManager().isPluginEnabled("PlaceholderAPI")) return null
    return parseDisplayOnline(PlaceholderAPI.setPlaceholders(player, DISPLAY_ONLINE_PLACEHOLDER))
}

internal fun parseDisplayOnline(value: String?): Int? =
    value?.trim()?.toIntOrNull()?.takeIf { it >= 0 }

internal fun replaceDisplayOnline(template: String, read: () -> Int?): String {
    if (DISPLAY_ONLINE_PLACEHOLDER !in template && "%online%" !in template) return template
    val count = read()?.toString() ?: "…"
    return template.replace(DISPLAY_ONLINE_PLACEHOLDER, count).replace("%online%", count)
}
