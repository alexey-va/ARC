package ru.arc.drawers

import net.kyori.adventure.text.TextComponent
import net.kyori.adventure.text.TranslatableComponent
import net.kyori.adventure.text.flattener.ComponentFlattener
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer
import org.bukkit.configuration.file.YamlConfiguration
import org.bukkit.entity.Player
import org.bukkit.inventory.ItemStack
import org.bukkit.plugin.Plugin
import java.nio.file.Files
import java.nio.file.Path
import java.util.logging.Logger

/** Read the server’s Russian item names once at startup. Never read files while handling an inventory click. */
internal class StockSearch(
    private val names: Map<String, String>,
    private val input: (Player, String, (String) -> Unit) -> Unit = ::showStockSearch,
) {
    constructor(plugin: Plugin, input: (Player, String, (String) -> Unit) -> Unit = ::showStockSearch) :
        this(readNames(plugin.dataFolder.toPath().resolveSibling("CMILib")
            .resolve("Translations/Items/items_RU.yml"), plugin.logger), input)

    private val plain = PlainTextComponentSerializer.builder().flattener(
        ComponentFlattener.builder().mapper(TextComponent::class.java, TextComponent::content)
            .mapper(TranslatableComponent::class.java) {
                names[it.key().substringAfterLast('.').uppercase()] ?: it.fallback() ?: it.key()
            }.build(),
    ).build()

    fun prompt(player: Player, initial: String, onSubmit: (String) -> Unit) {
        input(player, initial) { raw ->
            if (raw.length <= 48 && raw.none(Char::isISOControl)) onSubmit(raw.trim())
        }
    }

    fun matches(item: ItemStack, query: String): Boolean {
        if (query.isBlank()) return true
        val text = buildString {
            append(item.type.key.key)
            names[item.type.name]?.let { append(' ').append(it) }
            val meta = item.itemMeta
            meta.customName()?.let { append(' ').append(plain.serialize(it)) }
            meta.itemName()?.let { append(' ').append(plain.serialize(it)) }
        }.normalized()
        return query.normalized().removePrefix("minecraft:").split(' ').all { it in text }
    }

    private fun String.normalized() = lowercase().replace('ё', 'е').replace('_', ' ').replace('-', ' ')

    companion object {
        internal fun readNames(path: Path, logger: Logger): Map<String, String> {
            if (!Files.isRegularFile(path)) return emptyMap()
            return try {
                val catalog = YamlConfiguration().apply { load(path.toFile()) }
                catalog.getValues(false).mapNotNull { (key, value) ->
                    (value as? String)?.let { key to it }
                }.toMap()
            } catch (failure: Exception) {
                logger.warning("Cannot load Russian material names from $path: ${failure.message}")
                emptyMap()
            }
        }
    }
}
