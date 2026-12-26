package ru.arc.cosmetics

import me.clip.placeholderapi.PlaceholderAPI
import org.bukkit.Bukkit
import org.bukkit.entity.Player
import ru.arc.backwings.BackWing
import ru.arc.core.LifecycleTaskScope
import ru.arc.hooks.HookRegistry
import java.util.UUID
import java.util.concurrent.CompletableFuture
import java.util.concurrent.ConcurrentHashMap
import java.util.WeakHashMap
import java.util.logging.Level
import java.util.logging.Logger

internal data class WardrobePreferences(
    val hideOwnBackpack: Boolean = true,
    val hideOtherBackpacks: Boolean = false,
) {
    fun encode(): String = when {
        hideOwnBackpack && hideOtherBackpacks -> "both"
        hideOwnBackpack -> "own"
        hideOtherBackpacks -> "others"
        else -> "shown"
    }

    companion object {
        const val KEY = "arc-wardrobe-visibility"
        fun from(value: String?) = WardrobePreferences(
            hideOwnBackpack = value != "shown" && value != "others",
            hideOtherBackpacks = value == "others" || value == "both",
        )
    }
}

/** Main-thread cache for the display pass. F, the vendor menu and lost ownership can all change the back slot. */
internal object WardrobeVisibility {
    private val bulky = BackWing.entries.map { it.cosmeticId } + listOf("wings_enderdragon", "bee_nest") + retiredBackpackIds
    private val query = bulky.joinToString("|") { "%cosmetics_has_equipped_${it}%" }
    private class State {
        var nextPreferences: Int? = null
        var nextEquipment: Int? = null
        var preferences = WardrobePreferences()
        var obscured = false
    }
    private val states = WeakHashMap<Player, State>()

    private val pending = ConcurrentHashMap.newKeySet<UUID>()

    /** Both menus use the complete preference pair. A delayed click cannot undo a more recent change. */
    fun change(player: Player, expected: WardrobePreferences, value: WardrobePreferences): CompletableFuture<Boolean> {
        val hook = HookRegistry.luckPermsHook
        val id = player.uniqueId
        val current = hook?.cachedMetaLookup(id)
        val key = WardrobePreferences.KEY
        if (!player.isOnline || player.isDead || hook == null || current == null ||
            WardrobePreferences.from(current(key)) != expected || !pending.add(id)) {
            invalidate(player)
            return CompletableFuture.completedFuture(false)
        }
        val tasks = LifecycleTaskScope()
        val encoded = value.encode()
        return runCatching { hook.setMeta(id, key, encoded) }.getOrElse { CompletableFuture.failedFuture(it) }
            .handle { _, failure -> failure }
            .thenCompose { failure ->
                tasks.callSync {
                    if (failure != null) Logger.getLogger("ARC").log(Level.WARNING, "Could not store backpack visibility", failure)
                    invalidate(player)
                    failure == null && player.isOnline && hook.getCachedMeta(id, key) == encoded
                }
            }.whenComplete { _, _ ->
                pending.remove(id)
                tasks.close()
            }
    }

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
