package ru.arc.enchanting

import net.advancedplugins.ae.api.AEAPI
import net.kyori.adventure.text.Component
import net.kyori.adventure.text.ComponentIteratorType
import net.kyori.adventure.text.TranslatableComponent
import net.kyori.adventure.text.format.NamedTextColor
import net.kyori.adventure.text.format.TextDecoration
import net.kyori.adventure.text.serializer.legacy.LegacyComponentSerializer
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer
import org.bukkit.Bukkit
import org.bukkit.NamespacedKey
import org.bukkit.inventory.ItemFlag
import org.bukkit.inventory.ItemStack
import org.bukkit.persistence.PersistentDataContainer
import org.bukkit.persistence.PersistentDataType
import ru.arc.dungeons.dungeonService
import ru.arc.util.Logging
import ru.arc.util.translationKeyFlattener
import java.util.regex.Pattern

/** Keeps AE's native rows intact: its upgrade/removal paths recognize their exact prefix. */
internal object EquipmentEnchantmentPresentation {
    private val recordKey = NamespacedKey("arc", "equipment_enchantment_presentation")
    private val rowsKey = NamespacedKey("arc", "rows")
    private val hideKey = NamespacedKey("arc", "hide_enchants")
    private val styleKey = NamespacedKey("arc", "tooltip_style")
    private val beforeGapKey = NamespacedKey("arc", "before_gap")
    private val afterGapKey = NamespacedKey("arc", "after_gap")
    private val middleGapKey = NamespacedKey("arc", "middle_gap")
    private val statisticsHeadingKey = NamespacedKey("arc", "statistics_heading")
    private val commonStyle = NamespacedKey("lzblocks", "tooltip/common")
    // Stored PDC namespaces still own the lore of equipment already issued to players.
    private val externalOwners = setOf("elitemobs", "magmacore", "itemsadder", "slimefun")
    private const val ICON_TRANSLATION = "ruscrafting.item_lore.icon"
    private const val ENCHANTMENT_ICON_TRANSLATION = "ruscrafting.item_lore.enchantment_icon"
    private const val MAX_LORE_LINES = 256
    private val playerKillsKey = NamespacedKey("advancedenchantments", "stattrak")
    private val mobKillsKey = NamespacedKey("advancedenchantments", "mobtrak")
    private val soulsKey = NamespacedKey("advancedenchantments", "souls")
    private val slotsKey = NamespacedKey("advancedenchantments", "slots")
    private val orbKey = NamespacedKey("advancedenchantments", "increasedorb")
    private val legacy = LegacyComponentSerializer.legacySection()
    // Compare the native translation keys and their colors, independent of Paper's locale,
    // optional level fallback, and how Denizen divided the text between component children.
    private val vanillaIdentity = LegacyComponentSerializer.builder().character('§')
        .flattener(translationKeyFlattener)
        .build()
    private val plain = PlainTextComponentSerializer.plainText()
    // Existing minecraft:default providers in the distributed RusCrafting pack.
    private val advancedIcons = setOf('', '', '', '')
    private val iconSegments = advancedIcons.associateWith { Pattern.compile("^" + Pattern.quote("$it ") + ".*", Pattern.DOTALL) }
    private val romanLevel = Regex("M{0,3}(CM|CD|D?C{0,3})(XC|XL|L?X{0,3})(IX|IV|V?I{0,3})")
    private val nonVanillaFormatting = Regex("§[^f7cr]")
    private data class AdvancedRows(
        val lines: List<Component>,
        val legacyDisplays: Map<String, String> = emptyMap(),
        val iconOverrides: Map<Int, String> = emptyMap(),
    )

    // A row can be compared with several enchantments and historical levels in one render.
    // Keep distinct occurrences and their original styling, and never cache across item updates.
    private class LoreCandidate(val row: Component) {
        val text by lazy(LazyThreadSafetyMode.NONE) { plain.serialize(row) }
        val encoded by lazy(LazyThreadSafetyMode.NONE) { legacy.serialize(row) }
    }

    private enum class Statistic(val glyph: String) {
        PLAYER_KILLS(""), MOB_KILLS(""), SOULS(""), ORB(""), SLOTS(""), PROTECTION(""),
    }

    private var vanillaTitle: Component = Component.text("Зачарования", NamedTextColor.AQUA).decorate(TextDecoration.BOLD)
    private var advancedTitle: Component = Component.text("Дополнительные чары", NamedTextColor.LIGHT_PURPLE).decorate(TextDecoration.BOLD)
    private var statisticsTitle: Component = Component.text("Состояние предмета", NamedTextColor.GOLD)
        .decorate(TextDecoration.BOLD).decoration(TextDecoration.ITALIC, false)
    private var categoryIcons = emptyMap<String, String>()
    private var failureLogged = false

    fun configure(config: EnchantingConfig) {
        vanillaTitle = config.text("equipment.vanilla-heading")
        advancedTitle = config.text("equipment.advanced-heading")
        statisticsTitle = config.text("equipment.statistics-heading")
        categoryIcons = config.equipmentIcons()
    }

    fun ordinary(item: ItemStack): ItemStack {
        if (item.type.maxDurability <= 0 || item.maxStackSize != 1 || item.amount != 1 || item.type.isAir) return item
        val meta = item.itemMeta ?: return item
        val owned = meta.persistentDataContainer.has(recordKey)
        val keys = meta.persistentDataContainer.keys
        if (!owned && !meta.hasEnchants() && keys.none { it.namespace == "advancedenchantments" }) return item
        // Existing custom presentation and hidden native stats retain their own owner.
        if (!owned && (meta.hasItemFlag(ItemFlag.HIDE_ENCHANTS) || meta.hasCustomModelData() || meta.hasItemModel())) return item
        if (keys.any { it.namespace in externalOwners }) return item
        // The service can register before EliteMobs finishes starting.
        val keepOriginalLore = dungeonService()?.let { dungeons ->
            if (dungeons.nativeReady()) dungeons.isEliteItem(item)
            else Bukkit.getPluginManager().getPlugin("EliteMobs") != null
        } == true
        if (keepOriginalLore) return item
        val advanced = advancedRows(item) ?: return item
        val vanilla = meta.enchants.entries.sortedBy { it.key.key.toString() }.map { (enchantment, level) ->
            Component.text(" ", NamedTextColor.WHITE)
                .append(enchantment.displayName(level))
                .decoration(TextDecoration.ITALIC, false)
        }
        return render(item, vanilla, advanced.lines, ordinary = true, beforeLore = null,
            legacyDisplays = advanced.legacyDisplays, iconOverrides = advanced.iconOverrides)
    }

    /** Called after EliteMobs has rebuilt its lore; item enchantment PDC remains authoritative. */
    fun advanced(item: ItemStack, beforeLore: String?): ItemStack {
        val rows = advancedRows(item) ?: return item
        return render(item, emptyList(), rows.lines, ordinary = false, beforeLore = beforeLore,
            legacyDisplays = rows.legacyDisplays, iconOverrides = rows.iconOverrides)
    }

    private fun advancedRows(item: ItemStack): AdvancedRows? {
        if (!Bukkit.getPluginManager().isPluginEnabled("AdvancedEnchantments")) {
            return if (item.itemMeta?.persistentDataContainer?.keys?.any { it.namespace == "advancedenchantments" } == true) null else AdvancedRows(emptyList())
        }
        return try {
            val legacyDisplays = mutableMapOf<String, String>()
            val iconOverrides = mutableMapOf<Int, String>()
            val enchants = AEAPI.getEnchantmentsOnItem(item).entries.sortedWith { first, second ->
                AEAPI.compareRarity(first.key, second.key).takeIf { it != 0 }
                    ?: first.key.compareTo(second.key)
            }
            val rows = buildList {
                for ((id, level) in enchants) {
                    AEAPI.getEnchantLore(id, level).orEmpty().forEachIndexed { index, line ->
                        val row = legacy.deserialize(line).decoration(TextDecoration.ITALIC, false)
                        if (index == 0) {
                            categoryIcons[id]?.let { iconOverrides[size] = it }
                            // Only the display row for a current PDC enchant is a migration candidate.
                            val prefix = nativeIconPrefix(row)
                            if (prefix.isNotEmpty()) {
                                val encoded = legacy.serialize(row)
                                if (encoded.startsWith("§f$prefix")) legacyDisplays[encoded] = encoded.removePrefix("§f$prefix")
                            }
                        }
                        add(row)
                    }
                }
            }
            failureLogged = false
            AdvancedRows(rows, legacyDisplays, iconOverrides)
        } catch (failure: Exception) {
            reportFailure(failure)
            null
        } catch (failure: LinkageError) {
            reportFailure(failure)
            null
        }
    }

    private fun reportFailure(failure: Throwable) {
        if (failureLogged) return
        failureLogged = true
        Logging.error("Equipment enchantment presentation failed; original item retained", failure)
    }

    internal fun render(
        item: ItemStack,
        vanilla: List<Component>,
        advanced: List<Component>,
        ordinary: Boolean,
        beforeLore: String?,
        legacyDisplays: Map<String, String> = emptyMap(),
        iconOverrides: Map<Int, String> = emptyMap(),
    ): ItemStack {
        val meta = item.itemMeta ?: return item
        val previous = meta.persistentDataContainer.get(recordKey, PersistentDataType.TAG_CONTAINER)
        val tags = meta.persistentDataContainer
        val lore = meta.lore().orEmpty()
        val serialized = if (previous != null) meta.getLore().orEmpty() else emptyList()
        val oldRows = previous?.get(rowsKey, PersistentDataType.LIST.strings()).orEmpty()
        // Preserve authored color, hover metadata and suffixes on existing native AE rows.
        val available = if (advanced.isEmpty()) mutableListOf() else lore.mapTo(ArrayList(lore.size), ::LoreCandidate)
        val matchedAdvanced = mutableListOf<Component>()
        fun takeMatching(predicate: (LoreCandidate) -> Boolean): Component? {
            val index = available.indexOfFirst(predicate)
            return if (index < 0) null else available.removeAt(index).row.also(matchedAdvanced::add)
        }
        val retainedAdvanced = advanced.map { row ->
            val expected = plain.serialize(row)
            val prefix = "$expected "
            val native = takeMatching {
                it.text == expected || it.text.startsWith(prefix)
            }
            val oldDisplay = if (legacyDisplays.isEmpty()) null else legacyDisplays[legacy.serialize(row)]
            if (oldDisplay == null) native ?: row else {
                val old = takeMatching {
                    val encoded = it.encoded
                    encoded == oldDisplay || (native == null && encoded.startsWith(oldDisplay) &&
                        plain.serialize(legacy.deserialize(encoded.removePrefix(oldDisplay))).startsWith(" "))
                }
                // A native upgrade before the first refresh can leave its previous unprefixed level.
                // Remove only an exact native-styled name + valid Roman level, with no authored suffix.
                val level = oldDisplay.substringAfterLast(' ')
                if (level.isNotEmpty() && romanLevel.matches(level)) {
                    val stem = oldDisplay.substringBeforeLast(' ') + " "
                    takeMatching {
                        val encoded = it.encoded
                        encoded.startsWith(stem) && encoded.length > stem.length && romanLevel.matches(encoded.substring(stem.length))
                    }
                }
                native ?: old?.let { Component.text(expected.take(2), NamedTextColor.WHITE).append(it) } ?: row
            }
        }
        var body = if (previous == null) lore else removeRows(lore, serialized, oldRows,
            previous.get(beforeGapKey, PersistentDataType.BOOLEAN) == true,
            previous.get(afterGapKey, PersistentDataType.BOOLEAN) == true,
            previous.get(middleGapKey, PersistentDataType.BOOLEAN) == true,
            recoverVanilla = ordinary && previous.get(hideKey, PersistentDataType.BOOLEAN) == true,
            currentVanilla = vanilla)
        // Fresh native AE rows may have been prepended by its apply/organize operation.
        if (matchedAdvanced.isNotEmpty()) {
            body = removeRows(body, body.map(legacy::serialize), matchedAdvanced.map(legacy::serialize))
        }
        previous?.get(statisticsHeadingKey, PersistentDataType.STRING)?.let { heading ->
            body = removeRows(body, body.map(legacy::serialize), listOf(legacy.serialize(legacy.deserialize(heading))))
        }
        val generated = buildList {
            if (vanilla.isNotEmpty()) {
                add(vanillaTitle)
                addAll(vanilla.map { row ->
                    mapTranslations(row) { part ->
                        // Vanilla provides Roman numerals for I–X. Let a pack translate higher levels too.
                        val level = part.key().removePrefix("enchantment.level.")
                        if (part.key() != level && (level.toIntOrNull() ?: 0) > 10 && part.fallback() == null) part.fallback(level) else part
                    }
                })
            }
            if (advanced.isNotEmpty()) {
                if (isNotEmpty()) add(Component.empty())
                add(advancedTitle)
                addAll(retainedAdvanced)
            }
        }.map { it.decoration(TextDecoration.ITALIC, false) }
        val ownsHide = ordinary && (previous?.get(hideKey, PersistentDataType.BOOLEAN) == true ||
            (vanilla.isNotEmpty() && !meta.hasItemFlag(ItemFlag.HIDE_ENCHANTS)))
        val ownsStyle = ordinary && (meta.tooltipStyle == null ||
            (previous?.get(styleKey, PersistentDataType.BOOLEAN) == true && meta.tooltipStyle == commonStyle))
        // Leave room for the heading and both optional gaps at the native lore limit.
        if (body.size + generated.size <= MAX_LORE_LINES - 3) body = groupStatistics(body, tags)
        val insertion = if (ordinary) 0 else body.indexOfFirst { plain.serialize(it).trim() == beforeLore }.takeIf { it >= 0 } ?: body.size
        val combined = body.take(insertion).toMutableList()
        val beforeGap = generated.isNotEmpty() && (if (ordinary) combined.isEmpty() else combined.lastOrNull()?.let { !blank(it) } == true)
        if (beforeGap) combined += Component.empty()
        val generatedStart = combined.size
        combined += generated
        val generatedEnd = combined.size
        val after = body.drop(insertion)
        val afterGap = generated.isNotEmpty() && after.firstOrNull()?.let { !blank(it) } == true
        if (afterGap) combined += Component.empty()
        combined += after
        val withIcons = combined.map { row ->
            statistic(row, tags)?.let { withIcon(row, "", it.glyph) } ?: row
        }.toMutableList()
        val advancedStart = generatedEnd - retainedAdvanced.size
        for ((index, glyph) in iconOverrides) {
            val position = advancedStart + index
            withIcons[position] = withIcon(withIcons[position], nativeIconPrefix(advanced[index]), glyph)
        }
        if (generated.isEmpty() && previous == null && withIcons == lore) return item
        val statisticsHeading = combined.indexOfFirst { it === statisticsTitle }
        // Paper converts every component on getLore(). Only reuse this item's native
        // strings when the full Adventure rows match, including styles and hover data.
        val unchanged = previous != null && combined.isNotEmpty() && combined == lore
        if (!unchanged) meta.lore(combined.takeIf { it.isNotEmpty() })
        val keepRecord = generated.isNotEmpty() || statisticsHeading >= 0
        val checkIcons = withIcons != combined
        val nativeLore = when {
            unchanged -> serialized
            keepRecord || checkIcons -> meta.getLore().orEmpty()
            else -> emptyList()
        }
        if (checkIcons) {
            meta.lore(withIcons)
            if (meta.getLore() != nativeLore) meta.lore(combined)
        }
        if (ownsHide) {
            if (vanilla.isNotEmpty()) meta.addItemFlags(ItemFlag.HIDE_ENCHANTS) else meta.removeItemFlags(ItemFlag.HIDE_ENCHANTS)
        }
        if (ownsStyle) meta.tooltipStyle = if (generated.isNotEmpty()) commonStyle else null
        if (!keepRecord) {
            tags.remove(recordKey)
        } else {
            val record = tags.adapterContext.newPersistentDataContainer()
            // Legacy snapshots also match after AE has flattened Adventure components through getLore/setLore.
            val ownedRows = nativeLore.subList(generatedStart, generatedEnd)
                .filter { plain.serialize(legacy.deserialize(it)).isNotBlank() }
            record.set(rowsKey, PersistentDataType.LIST.strings(), ownedRows)
            record.set(hideKey, PersistentDataType.BOOLEAN, ownsHide)
            record.set(styleKey, PersistentDataType.BOOLEAN, ownsStyle)
            record.set(beforeGapKey, PersistentDataType.BOOLEAN, beforeGap)
            record.set(afterGapKey, PersistentDataType.BOOLEAN, afterGap)
            record.set(middleGapKey, PersistentDataType.BOOLEAN, vanilla.isNotEmpty() && advanced.isNotEmpty())
            if (statisticsHeading >= 0) {
                record.set(statisticsHeadingKey, PersistentDataType.STRING, nativeLore[statisticsHeading])
            }
            tags.set(recordKey, PersistentDataType.TAG_CONTAINER, record)
        }
        return if (meta == item.itemMeta) item else item.clone().also { it.itemMeta = meta }
    }

    private fun groupStatistics(body: List<Component>, tags: PersistentDataContainer): List<Component> {
        val rows = body.map { it to statistic(it, tags) }
        val start = rows.indexOfFirst { it.second != null }
        if (start < 0) return body
        return buildList {
            addAll(body.take(start))
            add(statisticsTitle)
            addAll(rows.filter { it.second != null }.sortedBy { it.second }.map { it.first })
            addAll(rows.drop(start).filter { it.second == null }.map { it.first })
        }
    }

    private fun statistic(row: Component, tags: PersistentDataContainer): Statistic? {
        val line = plain.serialize(row)
        return when {
            line.startsWith("Убийств: ") &&
                tags.get(playerKillsKey, PersistentDataType.STRING)?.let { line == "Убийств: $it" } == true -> Statistic.PLAYER_KILLS
            line.startsWith("Мобов: ") &&
                tags.get(mobKillsKey, PersistentDataType.STRING)?.let { line == "Мобов: $it" } == true -> Statistic.MOB_KILLS
            line.startsWith("Собрано Душ: ") &&
                tags.get(soulsKey, PersistentDataType.INTEGER)?.let { line == "Собрано Душ: $it" } == true -> Statistic.SOULS
            line.startsWith("Осталось зачарований: ") && tags.has(slotsKey, PersistentDataType.INTEGER) &&
                line.substringAfter(": ").toIntOrNull() != null -> Statistic.SLOTS
            " Слотов Зачарования (Сфера [+" in line &&
                tags.get(orbKey, PersistentDataType.INTEGER)?.let { line.endsWith("[+$it])") } == true -> Statistic.ORB
            line == "ЗАЩИЩЕНО" && legacy.serialize(row) == "§f§lЗАЩИЩЕНО" -> Statistic.PROTECTION
            else -> null
        }
    }

    private fun nativeIconPrefix(row: Component): String =
        plain.serialize(row).take(2).takeIf { it.length == 2 && it.first() in advancedIcons && it.last() == ' ' }.orEmpty()

    private fun withIcon(row: Component, fallback: String, glyph: String): Component {
        val icon = Component.text(glyph, NamedTextColor.WHITE).decoration(TextDecoration.ITALIC, false)
        if (fallback.isEmpty()) {
            fun counterIcon(part: Component) = part is TranslatableComponent && part.key() == ICON_TRANSLATION && part.fallback() == ""
            var remaining = row.iterable(ComponentIteratorType.DEPTH_FIRST).count(::counterIcon)
            if (remaining == 0) return Component.empty().append(Component.translatable(ICON_TRANSLATION, "", icon)).append(row)
            // Denizen nests the original icon in a styled span. Retain that innermost
            // icon: its legacy formatting is part of the native AE counter string.
            return mapTranslations(row) { part ->
                if (!counterIcon(part)) part
                else if (--remaining == 0) part.arguments(icon)
                else Component.empty().style(part.style()).children(part.children())
            }
        }
        val key = ENCHANTMENT_ICON_TRANSLATION
        fun updatePrefix(component: Component?): TranslatableComponent? {
            val translated = component as? TranslatableComponent ?: return null
            if (translated.key() != key) return null
            val original = translated.fallback() ?: return null
            return translated.takeIf { original.startsWith(fallback) }?.arguments(icon, Component.text(original.removePrefix(fallback)))
        }

        updatePrefix(row)?.let { return it }
        updatePrefix(row.children().firstOrNull())?.let { return row.children(listOf(it) + row.children().drop(1)) }
        // AE compares legacy strings. Replace the entire styled segment so the
        // server sees its original text and formatting even when glyph and label share a color.
        if (fallback.first().toString() == glyph) return row
        return row.replaceText { replacement ->
            replacement.match(iconSegments.getValue(fallback.first())).once().replacement { match, original ->
                val segment = match.group()
                Component.translatable(key, segment, icon, Component.text(segment.removePrefix(fallback)))
                    .style(original.build().style())
            }
        }
    }

    private fun mapTranslations(row: Component, transform: (TranslatableComponent) -> Component): Component {
        val updated = if (row is TranslatableComponent) transform(row) else row
        val children = updated.children()
        if (children.isEmpty()) return updated
        val mapped = children.map { mapTranslations(it, transform) }
        return if (mapped == children) updated else updated.children(mapped)
    }

    private fun removeRows(
        lines: List<Component>, serialized: List<String>, owned: List<String>,
        beforeGap: Boolean = false, afterGap: Boolean = false, middleGap: Boolean = false,
        recoverVanilla: Boolean = false,
        currentVanilla: List<Component> = emptyList(),
    ): List<Component> {
        if (lines.isEmpty() || (owned.isEmpty() && !recoverVanilla)) return lines
        // Most stored rows are also present verbatim in this very same item.
        val normalized = hashMapOf<String, String>()
        fun canonical(line: String) = normalized.getOrPut(line) { legacy.serialize(legacy.deserialize(line)) }
        val remaining = owned.groupingBy(::canonical).eachCountTo(mutableMapOf())
        val vanillaRows = currentVanilla.mapTo(hashSetOf(), vanillaIdentity::serialize)
        val vanillaNames = if (!recoverVanilla) emptySet() else owned.filter { it.startsWith("§f ") }.mapTo(hashSetOf()) {
            val label = plain.serialize(legacy.deserialize(it)).removePrefix(" ")
            label.substringBeforeLast(' ').takeIf { validLevel(label.substringAfterLast(' ')) } ?: label
        }
        val removed = lines.indices.filter { index ->
            val encoded = serialized.getOrNull(index) ?: return@filter false
            val key = canonical(encoded)
            val count = remaining[key] ?: 0
            if (count > 0) { remaining[key] = count - 1; true }
            else recoverVanilla && !authored(lines[index]) && (
                (vanillaRows.isNotEmpty() && vanillaIdentity.serialize(lines[index]) in vanillaRows) ||
                    (vanillaNames.isNotEmpty() && recoverVanillaRow(key, vanillaNames)))
        }.toMutableSet()
        val first = removed.minOrNull()
        val last = removed.maxOrNull()
        if (first != null && last != null) {
            if (beforeGap && first > 0 && blank(lines[first - 1])) removed += first - 1
            if (afterGap && last < lines.lastIndex && blank(lines[last + 1])) removed += last + 1
            // Repeated old ARC blocks each left one owned separator behind.
            if (recoverVanilla) removed.sorted().zipWithNext().forEach { (left, right) ->
                if (right == left + 2 && blank(lines[left + 1])) removed += left + 1
            }
            if (middleGap) (first..last).firstOrNull { index ->
                blank(lines[index]) && index - 1 in removed && index + 1 in removed
            }?.let { removed += it }
        }
        return lines.filterIndexed { index, _ -> index !in removed }
    }

    private fun validLevel(level: String): Boolean {
        if (level.isNotEmpty() && romanLevel.matches(level)) return true
        val number = level.removePrefix("enchantment.level.")
        return number.toIntOrNull()?.let { it > 10 && it.toString() == number } == true
    }

    private fun authored(component: Component): Boolean = component.hoverEvent() != null || component.clickEvent() != null ||
        component.insertion() != null || component.font() != null || component.shadowColor() != null ||
        (component is TranslatableComponent && component.arguments().isNotEmpty()) || component.children().any(::authored)

    private fun recoverVanillaRow(encoded: String, names: Set<String>): Boolean {
        // Paper's legacy getLore path can lose inherited translation colors after a
        // native rewrite. Recover only ARC's white glyph + recorded vanilla name,
        // native colors and an optional valid historical level, never authored extras.
        if (!encoded.startsWith("§f ") || nonVanillaFormatting.containsMatchIn(encoded)) return false
        val label = plain.serialize(legacy.deserialize(encoded)).removePrefix(" ")
        return label in names || (validLevel(label.substringAfterLast(' ')) && label.substringBeforeLast(' ') in names)
    }

    private fun blank(line: Component): Boolean = plain.serialize(line).isBlank()
}
