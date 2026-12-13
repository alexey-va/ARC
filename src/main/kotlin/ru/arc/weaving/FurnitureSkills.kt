package ru.arc.weaving

import net.william278.husksync.HuskSync
import net.william278.husksync.api.BukkitHuskSyncAPI
import net.william278.husksync.data.Data
import net.william278.husksync.data.Identifier
import net.william278.husksync.data.Serializer
import net.william278.husksync.data.UserDataHolder
import org.bukkit.NamespacedKey
import org.bukkit.entity.Player
import org.bukkit.persistence.PersistentDataType
import org.bukkit.plugin.Plugin

/** Paper thread only. Spawn and Survival move this component with the same snapshot as the items. */
internal object FurnitureSkills {
    private val key = NamespacedKey("arc", "furniture_skill")
    private var shared: SharedFurnitureSkills? = null

    fun install(plugin: Plugin) {
        val sync = plugin.server.pluginManager.getPlugin("HuskSync") ?: return
        shared = SharedFurnitureSkills(sync)
    }

    /** null means the inventory is synchronizing or the saved format is unknown. Never reset either to zero. */
    fun read(player: Player): FurnitureSkill? {
        shared?.let { return it.read(player) }
        val raw = player.persistentDataContainer.get(key, PersistentDataType.STRING) ?: return FurnitureSkill()
        return decode(raw)
    }

    fun save(player: Player, skill: FurnitureSkill) {
        val raw = encode(skill)
        shared?.let { return it.save(player, raw) }
        player.persistentDataContainer.set(key, PersistentDataType.STRING, raw)
    }

    /** Both writes are synchronous in-memory changes. A locked profile must never release the output. */
    fun commit(player: Player, before: FurnitureSkill, after: FurnitureSkill, exchange: () -> Unit): Boolean {
        if (read(player) != before) return false
        if (before != after) save(player, after)
        try {
            exchange()
        } catch (failure: Exception) {
            if (before != after) runCatching { save(player, before) }.exceptionOrNull()?.let(failure::addSuppressed)
            throw failure
        }
        return true
    }

    internal fun encode(skill: FurnitureSkill) = buildString {
        append("1|").append(skill.xp)
        for ((id, left) in skill.remainder) append('|').append(id).append('=').append(left)
    }

    internal fun decode(raw: String): FurnitureSkill? {
        val fields = raw.split('|')
        if (fields.size !in 2..(2 + WorkshopProduct.entries.size) || fields.first() != "1") return null
        val xp = fields[1].toIntOrNull() ?: return null
        val rest = mutableMapOf<String, Int>()
        for (pair in fields.drop(2)) {
            val left = pair.substringAfter('=', "").toIntOrNull() ?: return null
            if (rest.put(pair.substringBefore('='), left) != null) return null
        }
        return try { FurnitureSkill(xp, rest) } catch (_: IllegalArgumentException) { null }
    }
}

/** Isolated from nodes without HuskSync. Keep unknown payloads intact across saves and module reloads. */
internal class SharedFurnitureSkills(
    private val plugin: Plugin,
    private val api: BukkitHuskSyncAPI = BukkitHuskSyncAPI.getInstance(),
) {
    init {
        api.registerDataSerializer(key, Codec)
    }

    fun read(player: Player): FurnitureSkill? {
        if (!plugin.isEnabled) return null
        val user = api.getUser(player)
        if (user.isLocked) return null
        val saved = user.customDataStore[key] ?: return FurnitureSkill()
        return (saved as? Payload)?.raw?.let(FurnitureSkills::decode)
    }

    fun save(player: Player, raw: String) {
        val user = api.getUser(player)
        check(plugin.isEnabled && !user.isLocked)
        user.customDataStore[key] = Payload(raw)
    }

    private class Payload(val raw: String) : Data {
        override fun apply(holder: UserDataHolder, plugin: HuskSync) {
            holder.customDataStore[key] = this
        }
    }

    private object Codec : Serializer<Data> {
        override fun deserialize(value: String): Data = Payload(value)
        override fun serialize(value: Data): String = (value as Payload).raw
    }

    private companion object {
        val key: Identifier = Identifier.from("arc", "furniture_skill")
    }
}
