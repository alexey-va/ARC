package ru.arc.cosmetics

import me.clip.placeholderapi.PlaceholderAPI
import org.bukkit.Bukkit
import org.bukkit.entity.Player
import ru.arc.backwings.BackWing
import ru.arc.hooks.HookRegistry
import java.util.WeakHashMap

internal data class WardrobePreferences(
    val hideOwnBackpack: Boolean = false,
    val hideOtherBackpacks: Boolean = false,
) {
    fun encode(): String? = when {
        hideOwnBackpack && hideOtherBackpacks -> "both"
        hideOwnBackpack -> "own"
        hideOtherBackpacks -> "others"
        else -> null
    }

    companion object {
        const val KEY = "arc-wardrobe-visibility"
        fun from(value: String?) = WardrobePreferences(value == "own" || value == "both", value == "others" || value == "both")
    }
}

/** Main-thread cache for the display pass. F, the vendor menu and lost ownership can all change the back slot. */
internal object WardrobeVisibility {
    private val bulky = BackWing.entries.map { it.cosmeticId } + listOf("wings_enderdragon", "leather_backpack", "backpack", "bee_nest")
    private val query = bulky.joinToString("|") { "%cosmetics_has_equipped_${it}%" }
    private class State {
        var nextPreferences: Int? = null
        var nextEquipment: Int? = null
        var preferences = WardrobePreferences()
        var obscured = false
    }
    private val states = WeakHashMap<Player, State>()

    fun hideOwn(viewer: Player) = preferences(viewer).hideOwnBackpack
    fun hideOthers(viewer: Player) = preferences(viewer).hideOtherBackpacks

    fun preferences(player: Player): WardrobePreferences {
        val state = states.getOrPut(player) { State() }
        val tick = Bukkit.getCurrentTick()
        if (state.nextPreferences?.let { tick - it < 0 } != true) {
            state.preferences = WardrobePreferences.from(HookRegistry.luckPermsHook?.getCachedMeta(player.uniqueId, WardrobePreferences.KEY))
            state.nextPreferences = tick + 20
        }
        return state.preferences
    }

    fun blockedBy(ids: Set<String>) = bulky.any { it in ids }
    fun invalidate(player: Player) { states.remove(player) }

    fun obscured(wearer: Player): Boolean {
        val state = states.getOrPut(wearer) { State() }
        val tick = Bukkit.getCurrentTick()
        if (state.nextEquipment?.let { tick - it < 0 } == true) return state.obscured
        state.nextEquipment = tick + 5
        val plugins = wearer.server.pluginManager
        state.obscured = plugins.isPluginEnabled("CosmeticsCore") && plugins.isPluginEnabled("PlaceholderAPI") &&
            runCatching {
                val category = PlaceholderAPI.setPlaceholders(wearer, "%cosmetics_has_equipped_category_body%")
                category == "true" && PlaceholderAPI.setPlaceholders(wearer, query).split('|').any { it == "true" }
            }.getOrDefault(false)
        return state.obscured
    }
}
