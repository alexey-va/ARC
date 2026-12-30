package ru.arc.enchanting

import org.bukkit.Bukkit
import org.bukkit.configuration.ConfigurationSection
import org.bukkit.entity.Player
import java.util.Locale

/** Read AE's loaded menu on each quote, including after /ae reload. No file I/O on the game thread. */
internal class NativeEnchanterOffers(
    private val enabled: () -> Boolean,
    private val settings: () -> ConfigurationSection,
    private val menu: () -> ConfigurationSection,
) {
    fun prices(player: Player): Map<String, Long> {
        val config = settings()
        if (!enabled() || !config.getBoolean("commands.enchanter.enabled")) return emptyMap()
        if (config.getBoolean("permissions.enchanter.enabled") &&
            !player.hasPermission(config.getString("permissions.enchanter.perm", "ae.enchanter")!!)
        ) return emptyMap()
        val shop = menu()
        if (player.world.name in shop.getStringList("disabled-in-worlds")) return emptyMap()
        val items = shop.getConfigurationSection("inventory.items") ?: return emptyMap()
        val slots = 0 until shop.getInt("inventory.size")
        return buildMap {
            for (key in items.getKeys(false)) {
                if ((key.toIntOrNull() ?: continue) !in slots) continue
                val item = items.getConfigurationSection(key) ?: continue
                val group = item.getString("enchant-group")?.uppercase(Locale.ROOT) ?: continue
                val price = item.getString("price") ?: continue
                if (!price.startsWith("money:")) continue
                val amount = price.substringAfter(':').toIntOrNull()?.takeIf { it > 0 } ?: continue
                put(group, amount * 100L)
            }
        }
    }

    companion object {
        // YamlFile and EnchanterCommand are public in the provider, absent from the compile-only API.
        fun bind(): NativeEnchanterOffers? {
            val provider = Bukkit.getPluginManager().getPlugin("AdvancedEnchantments") ?: return null
            if (!provider.isEnabled || !advancedBookProviderReady()) return null
            val loader = provider.javaClass.classLoader
            return try {
                val command = loader.loadClass("net.advancedplugins.ae.handlers.commands.EnchanterCommand")
                val enabled = command.getField("isEnabled")
                val files = loader.loadClass("net.advancedplugins.ae.utils.YamlFile")
                val getConfig = files.getMethod("getConfig")
                fun read(field: String): () -> ConfigurationSection {
                    val file = files.getField(field).get(null)
                    return { getConfig.invoke(file) as ConfigurationSection }
                }
                NativeEnchanterOffers({ provider.isEnabled && enabled.getBoolean(null) }, read("CONFIG"), read("ENCHANTER"))
            } catch (failure: ReflectiveOperationException) {
                provider.logger.warning("ARC random book shop could not bind loaded AE settings: ${failure.message}")
                null
            } catch (failure: LinkageError) {
                provider.logger.warning("ARC random book shop cannot access loaded AE settings: ${failure.message}")
                null
            }
        }
    }
}
