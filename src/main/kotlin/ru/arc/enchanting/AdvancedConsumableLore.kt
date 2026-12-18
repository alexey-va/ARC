package ru.arc.enchanting

import io.papermc.paper.datacomponent.DataComponentTypes
import net.kyori.adventure.text.Component
import net.kyori.adventure.text.format.TextDecoration
import net.kyori.adventure.text.serializer.legacy.LegacyComponentSerializer
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer
import org.bukkit.Material
import org.bukkit.NamespacedKey
import org.bukkit.configuration.ConfigurationSection
import org.bukkit.configuration.file.YamlConfiguration
import org.bukkit.inventory.ItemStack
import org.bukkit.persistence.PersistentDataType
import org.bukkit.plugin.Plugin
import ru.arc.ui.ControlIcons
import java.util.logging.Level
import kotlin.math.abs

/** AE 9.24.15 does not refresh stored consumables. Never recreate the item or roll its values again. */
internal class AdvancedConsumableLore(
    private val config: ConfigurationSection,
    private val groups: ConfigurationSection,
) {
    private val previous = requireNotNull(javaClass.getResourceAsStream("/enchanting/ae-legacy-lore.yml")).bufferedReader().use {
        YamlConfiguration().apply { load(it) }
    }

    // Current items are revisited on slot changes. Skip substitution unless an old ending is possible.
    private val previousBulletEndings = previous.getKeys(true)
        .flatMap { previous.getStringList(it) }
        .filter { "\n• " in it }
        .map { it.substringAfterLast('\n') }
        .toSet()
        .takeUnless { endings -> endings.any(placeholder::containsMatchIn) }

    // All keys are native item markers, distinct from counters and protection applied to equipment.
    private val paths = mapOf(
        "soultracker" to "souls.item",
        "rcbook" to "enchanter-books",
        "rcbook_new" to "enchanter-books",
        "transmog" to "items.transmogscroll",
        "soulgemcount" to "items.soulgem",
        "rename-tag" to "items.itemnametag",
        "randomizationscroll" to "items.randomization-scroll",
        "blackscroll" to "items.black-scroll",
        "secretdust" to "items.secret-dust",
        "magic" to "items.magic-dust",
        "slotincreaser" to "items.slot-increaser",
        "blocktrak-item" to "items.blocktrak",
        "stattrak-item" to "items.stattrak",
        "mobtrak-item" to "items.mobtrak",
        "holywhitescroll" to "items.holywhitescroll",
        "orb" to "items.orb",
        "fishtrak-item" to "items.fishtrak",
        "whitescroll-item" to "white-scroll.item",
        // Mystery dust has only this shared flag. Require gunpowder, the exact name and the original lore.
        "shift-click" to "items.mystery-dust",
    )

    fun replacement(source: ItemStack): ItemStack? {
        val material = source.type
        if (material != Material.IRON_INGOT && material != Material.PAPER &&
            material != Material.GUNPOWDER && material != Material.FIREWORK_STAR && material != Material.ENCHANTED_BOOK
        ) return null
        val pdc = source.persistentDataContainer
        val marker = pdc.keys.singleOrNull {
            it.namespace == "advancedenchantments" && it.key in paths &&
                (it.key != "shift-click" || material == Material.GUNPOWDER)
        } ?: return null
        fun value(key: NamespacedKey): String? =
            if (pdc.has(key, PersistentDataType.STRING)) pdc.get(key, PersistentDataType.STRING) else null
        val tag = value(marker) ?: return null
        val meta = source.itemMeta ?: return null
        val name = meta.displayName() ?: return null
        val original = meta.lore()?.takeIf { it.size in 1..32 } ?: return null
        val group = when (marker.key) {
            "rcbook" -> tag.split(';', limit = 3).getOrNull(1) ?: return null
            "rcbook_new" -> tag
            "magic", "randomizationscroll", "secretdust", "slotincreaser" -> value(groupKey) ?: return null
            else -> null
        }
        val currentStyle = source.getData(DataComponentTypes.TOOLTIP_STYLE)
        val style = advancedTooltip(if (marker.key == "holywhitescroll") "LEGENDARY" else group, currentStyle)
        val formatted = currentStyle == style && name.upright() &&
            original.all { it.upright() && !ControlIcons.hasRawMouseHint(it) }
        if (previousBulletEndings != null && original.size > 1 && formatted &&
            plain.serialize(original[1]).startsWith("• ") && plain.serialize(original.last()).trim() !in previousBulletEndings
        ) return null
        var path = paths.getValue(marker.key)
        val fields = mutableMapOf<String, String>()
        if (group != null) {
            if (group !in groups.getKeys(false)) return null
            fields["group-color"] = groups.getString("$group.global-color") ?: return null
            fields["group-name"] = groups.getString("$group.group-name") ?: return null
            previous.getString("old-groups.$group")?.let { fields["old-group-name"] = it }
        }
        when (marker.key) {
            "orb" -> {
                val parts = tag.split(';', limit = 4)
                if (parts.size != 3 || parts[0] !in orbTypes) return null
                val max = parts[1].toIntOrNull()?.takeIf { it > 0 } ?: return null
                path += ".${parts[0]}"
                fields["max"] = max.toString()
                fields["new"] = abs(max - config.getInt("slots.max", 5)).toString()
                fields["success"] = percent(parts[2]) ?: return null
            }
            "magic" -> fields["percent"] = percent(tag) ?: return null
            "blackscroll" -> {
                if (tag != "true") return null
                fields["success"] = percent(value(successKey)) ?: return null
            }
            "soulgemcount", "slotincreaser" ->
                fields["count"] = tag.toIntOrNull()?.takeIf { it > 0 }?.toString() ?: return null
            "soultracker" -> if (tag != "yeah") return null
            "secretdust" -> if (tag != group) return null
            "shift-click" -> if (tag != "true" && tag != "false") return null
            "rcbook", "rcbook_new" -> Unit
            else -> if (tag != "true") return null
        }
        val section = config.getConfigurationSection(path) ?: return null
        val type = when (marker.key) {
            "rcbook", "rcbook_new" -> groups.getString("$group.item.type") ?: section.getString("type")
            "orb" -> section.getString("material")
            else -> section.getString("type")
        }
        val expected = when (type) {
            "SULPHUR" -> "GUNPOWDER"
            "FIREWORK_CHARGE" -> "FIREWORK_STAR"
            else -> type
        }
        if (material.name != expected) return null

        fun resolve(line: String) = placeholder.replace(line) { fields[it.groupValues[1]] ?: it.value }

        fun render(line: String): Component? {
            val text = resolve(line)
            if (placeholder.containsMatchIn(text)) return null
            return legacy.deserialize(hex.replace(text, "&$1")).decoration(TextDecoration.ITALIC, false)
        }
        // A bullet is shared by several releases. Only an exact archived signature allows a rewrite.
        val visibleName = plain.serialize(name)
        val visible = original.map { plain.serialize(ControlIcons.bindMouseHint(it)).trim() }
        val signature = (listOf(visibleName) + visible.filter(String::isNotEmpty)).joinToString("\n")
        val archived = previous.getStringList(path).any { resolve(it) == signature }
        if (!archived && formatted) return null

        val templateName = render(section.getString("name") ?: return null) ?: return null
        val sameName = visibleName == plain.serialize(templateName)
        val lore = section.getStringList("lore").map { ControlIcons.bindMouseHint(render(it) ?: return null) }
        if (lore.size < 2 || !plain.serialize(lore[1]).startsWith("• ")) return null
        if (!archived && (!sameName || visible != lore.map(plain::serialize))) return null

        meta.displayName(if (sameName) name.decoration(TextDecoration.ITALIC, false) else templateName)
        meta.lore(lore)
        return source.clone().also { result ->
            result.itemMeta = meta
            style?.let { result.setData(DataComponentTypes.TOOLTIP_STYLE, it) }
        }.takeUnless { currentStyle == style && it.isSimilar(source) }
    }

    private fun Component.upright() = decoration(TextDecoration.ITALIC) == TextDecoration.State.FALSE

    private fun percent(raw: String?) = raw?.toIntOrNull()?.takeIf { it in 0..100 }?.toString()

    companion object {
        private val groupKey = NamespacedKey("advancedenchantments", "grouptype")
        private val successKey = NamespacedKey("advancedenchantments", "success")
        private val orbTypes = setOf("weapon", "tool", "armor")
        private val plain = PlainTextComponentSerializer.plainText()
        private val legacy = LegacyComponentSerializer.builder().character('&').hexColors().build()
        private val hex = Regex("\\{(#[A-Fa-f0-9]{6})}")
        private val placeholder = Regex("%([a-z-]+)%")

        /** Bind the same in-memory configuration as AE's factories, never read files on inventory events. */
        fun bind(provider: Plugin): AdvancedConsumableLore? {
            try {
                val loader = provider.javaClass.classLoader
                val yaml = loader.loadClass("net.advancedplugins.ae.utils.YamlFile")
                val groups = loader.loadClass("net.advancedplugins.ae.features.groups.GroupsFile")
                val config = yaml.getMethod("getConfig")
                val main = config.invoke(yaml.getField("CONFIG").get(null)) as ConfigurationSection
                val groupFile = config.invoke(groups.getMethod("getInstance").invoke(null)) as ConfigurationSection
                return AdvancedConsumableLore(main, requireNotNull(groupFile.getConfigurationSection("groups")))
            } catch (failure: LinkageError) {
                provider.logger.log(Level.WARNING, "ARC cannot link AE consumable templates; stored items will be kept", failure)
                return null
            } catch (failure: Exception) {
                provider.logger.log(Level.WARNING, "ARC cannot read AE consumable templates; stored items will be kept", failure)
                return null
            }
        }
    }
}
