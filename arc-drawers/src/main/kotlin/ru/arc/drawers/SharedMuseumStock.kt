package ru.arc.drawers

import net.william278.husksync.HuskSync
import net.william278.husksync.api.BukkitHuskSyncAPI
import net.william278.husksync.data.Data
import net.william278.husksync.data.Identifier
import net.william278.husksync.data.Serializer
import net.william278.husksync.data.UserDataHolder
import org.bukkit.entity.Player
import org.bukkit.plugin.Plugin
import java.util.function.Supplier

/** Register on BOTH inventory servers. Survival carries the opaque payload without installing a barrel. */
internal class SharedMuseumStock(private val plugin: Plugin) : MuseumAccounts {
    private val api: BukkitHuskSyncAPI = BukkitHuskSyncAPI.getInstance()
    override val serverName: String = api.plugin.serverName

    init {
        api.registerDataSerializer(key, Codec)
    }

    override fun unlocked(player: Player): Boolean = plugin.isEnabled && !api.getUser(player).isLocked

    override fun read(player: Player): Drawer? {
        val user = api.getUser(player)
        if (!plugin.isEnabled || user.isLocked) return null
        return MuseumStorage.read(user.customDataStore[key]?.let(Codec::serialize))
    }

    /** Paper thread only. Inventory and stock are part of the same HuskSync snapshot. */
    override fun withdraw(player: Player, raw: String, exchange: () -> Unit): Boolean {
        val user = api.getUser(player)
        if (!plugin.isEnabled || user.isLocked) return false
        val data = user.customDataStore
        val previous = data[key]
        if (previous != null) Codec.serialize(previous)
        exchangeMuseumItems(player.inventory, {
            data[key] = Payload(raw)
            exchange()
        }) {
            if (previous == null) data.remove(key) else data[key] = previous
        }
        return true
    }

    // HuskSync can still hold an online player's previous plugin generation. Use a JVM interface
    // across class loaders instead of downcasting that instance or exposing item data in toString.
    private class Payload(private val raw: String) : Data, Supplier<String> {
        override fun get(): String = raw

        override fun apply(holder: UserDataHolder, plugin: HuskSync) {
            holder.customDataStore[key] = this
        }
    }

    private object Codec : Serializer<Data> {
        override fun deserialize(value: String): Data = Payload(value)
        override fun serialize(value: Data): String = (value as? Supplier<*>)?.get() as? String
            ?: error("Unknown museum stock payload")
    }

    private companion object {
        val key: Identifier = Identifier.from("arcdrawers", "museum")
    }
}
