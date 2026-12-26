package ru.arc.cosmetics

import org.bukkit.entity.Player
import org.bukkit.plugin.Plugin
import ru.arc.ARC
import ru.arc.core.LifecycleTaskScope
import ru.arc.hooks.HookRegistry
import java.util.UUID
import java.util.concurrent.CompletableFuture
import java.util.concurrent.ConcurrentHashMap
import java.util.logging.Level

/** Equipped effects and an independent viewer switch, shared by both servers via LuckPerms. */
internal class WardrobeParticlesGateway(
    initial: LegacyWardrobeParticles? = LegacyWardrobeParticles(),
) : AutoCloseable {
    private val tasks = LifecycleTaskScope()
    private val pending = ConcurrentHashMap.newKeySet<UUID>()
    @Volatile private var legacy = initial
    private var renderer: WardrobeParticleRenderer? = null

    constructor(plugin: Plugin) : this(null) {
        if (ARC.serverName == "spawn" || ARC.serverName == "survival") {
            if (plugin.server.pluginManager.getPlugin("PlayerParticles") != null) {
                plugin.logger.severe("Wardrobe effects disabled: PlayerParticles is still installed. Disable it before starting ARC wardrobe effects.")
                return
            }
            val path = plugin.dataFolder.toPath().resolveSibling("PlayerParticles").resolve("playerparticles.db")
            renderer = WardrobeParticleRenderer(plugin, ::equipped,
                visible = { shownTo(it.uniqueId) == true }, scenes = { legacy?.scenes.orEmpty() })
            instance = this
            tasks.runAsync {
                try {
                    val previous = LegacyWardrobeParticles.read(path)
                    tasks.runSync {
                        legacy = previous
                        if (previous.skippedInvalidUuids > 0) {
                            plugin.logger.warning("Skipped ${previous.skippedInvalidUuids} legacy wardrobe rows with invalid UUIDs")
                        }
                        plugin.logger.info("Wardrobe effects ready (previous selections=${previous.selected.size}, hidden=${previous.hidden.size}, scenes=${previous.scenes.size})")
                    }
                } catch (failure: Exception) {
                    plugin.logger.log(Level.SEVERE, "Could not read previous wardrobe effects; keeping effects disabled", failure)
                }
            }
        }
    }

    private fun equipped(player: Player): List<String> {
        val previous = legacy ?: return emptyList()
        val id = player.uniqueId
        val meta = HookRegistry.luckPermsHook?.cachedMetaLookup(id) ?: return emptyList()
        val selected = meta(EFFECT) ?: previous.selected[id] ?: return emptyList()
        return activeEffects(player, previous, selected, particleLimit(player))
    }

    /** Keep selection order across rank changes. Filtering for this session never rewrites the saved list. */
    private fun activeEffects(player: Player, previous: LegacyWardrobeParticles, selected: String?, limit: Int): List<String> {
        if (selected == null || selected == "off") return emptyList()
        if (',' !in selected) return if (permitted(player, selected, previous)) listOf(selected) else emptyList()
        val ids = selected.split(',', limit = MAX_WARDROBE_EFFECTS + 1)
        if (ids.size > MAX_WARDROBE_EFFECTS || ids.any { it !in WardrobeCollection.effects } ||
            ids.distinct().size != ids.size) return emptyList()
        return ids.filter { permitted(player, it, previous) }.take(limit)
    }

    fun snapshot(player: Player): ParticlePresetsSnapshot {
        val previous = legacy ?: return ParticlePresetsSnapshot(false)
        val uuid = player.uniqueId
        val meta = HookRegistry.luckPermsHook?.cachedMetaLookup(uuid) ?: return ParticlePresetsSnapshot(false)
        if (!player.isOnline) return ParticlePresetsSnapshot(false)
        val limit = particleLimit(player)
        val stored = meta(EFFECT)
        val active = activeEffects(player, previous, stored ?: previous.selected[uuid], limit)
        return ParticlePresetsSnapshot(
            available = true,
            presets = WardrobeCollection.effects.mapNotNull { (id, name) ->
                if (permitted(player, id, previous)) ParticlePresetOption(id, name, id in active) else null
            }.sortedBy { if (it.active) active.indexOf(it.id) else Int.MAX_VALUE },
            activeCount = active.size,
            visible = visible(meta(VISIBILITY), uuid, previous),
            playerId = uuid,
            legacyId = active.singleOrNull()?.takeIf { it !in WardrobeCollection.effects },
            limit = limit,
            storedSelection = stored,
        )
    }

    fun applyPreset(player: Player, id: String, expected: ParticlePresetsSnapshot) =
        change(player, expected, EFFECT, id, expected.resolvePreset(id) != null) { it.outfitPreset() == id }

    fun addPreset(player: Player, id: String, expected: ParticlePresetsSnapshot): CompletableFuture<ParticlePresetChange> {
        val valid = expected.canAdd() && expected.resolvePreset(id)?.active == false
        val next = expected.savedIds() + id
        return change(player, expected, EFFECT, next.joinToString(","), valid) { it.activeIds() == expected.activeIds() + id }
    }

    fun removePreset(player: Player, id: String, expected: ParticlePresetsSnapshot): CompletableFuture<ParticlePresetChange> {
        val valid = expected.legacyId == null && expected.resolvePreset(id)?.active == true
        val next = expected.savedIds() - id
        return change(player, expected, EFFECT, next.joinToString(",").ifEmpty { "off" }, valid) {
            it.legacyId == null && id !in it.activeIds()
        }
    }

    fun reset(player: Player, expected: ParticlePresetsSnapshot) =
        change(player, expected, EFFECT, "off", expected.activeCount > 0) { it.activeCount == 0 }

    /** A look must survive travel even when this node's read-only fallback already matches it. */
    fun applyLook(player: Player, id: String?, expected: ParticlePresetsSnapshot): CompletableFuture<ParticlePresetChange> {
        val stored = HookRegistry.luckPermsHook?.getCachedMeta(player.uniqueId, EFFECT)
        if (id != null && (stored == null || expected.outfitPreset() != id)) return applyPreset(player, id, expected)
        // An unavailable or unrecognised selection is not evidence that the player chose to discard it.
        val emptyFallback = stored == null && legacy?.selected?.containsKey(player.uniqueId) == false
        if (id == null && (expected.activeCount > 0 || emptyFallback)) {
            return change(player, expected, EFFECT, "off", true) { it.activeCount == 0 }
        }
        return CompletableFuture.completedFuture(ParticlePresetChange(true, expected))
    }

    fun setVisible(player: Player, visible: Boolean, expected: ParticlePresetsSnapshot) =
        change(player, expected, VISIBILITY, if (visible) "show" else "hide", visible != expected.visible) { it.visible == visible }

    private fun change(
        player: Player, expected: ParticlePresetsSnapshot, key: String, value: String, valid: Boolean,
        confirmed: (ParticlePresetsSnapshot) -> Boolean,
    ): CompletableFuture<ParticlePresetChange> {
        val before = snapshot(player)
        val hook = HookRegistry.luckPermsHook
        val uuid = player.uniqueId
        if (!valid || !before.available || hook == null || before != expected || player.isDead || !pending.add(uuid))
            return CompletableFuture.completedFuture(ParticlePresetChange(false, before))
        return runCatching { hook.setMeta(uuid, key, value) }.getOrElse { CompletableFuture.failedFuture(it) }
            .thenCompose {
                tasks.callSync {
                    val after = snapshot(player)
                    ParticlePresetChange(after.available && hook.getCachedMeta(uuid, key) == value && confirmed(after), after)
                }
            }.whenComplete { _, _ -> pending.remove(uuid) }
    }

    override fun close() {
        if (instance === this) instance = null
        legacy = null
        renderer?.close()
        tasks.close()
    }

    companion object {
        internal const val EFFECT = "arc-wardrobe-effect"
        internal const val VISIBILITY = "arc-wardrobe-particles"
        @Volatile private var instance: WardrobeParticlesGateway? = null

        fun ready(id: String): Boolean = instance?.legacy != null && id in WardrobeCollection.effects

        fun shownTo(uuid: UUID): Boolean? {
            val previous = instance?.legacy ?: return null
            val meta = HookRegistry.luckPermsHook?.cachedMetaLookup(uuid) ?: return null
            return visible(meta(VISIBILITY), uuid, previous)
        }

        private fun visible(value: String?, id: UUID, previous: LegacyWardrobeParticles) =
            value == "show" || value == null && id !in previous.hidden
    }
}
