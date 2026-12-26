package ru.arc.cosmetics

import dev.lone.itemsadder.api.CustomStack
import me.clip.placeholderapi.PlaceholderAPI
import net.kyori.adventure.text.serializer.legacy.LegacyComponentSerializer
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer
import org.bukkit.configuration.file.YamlConfiguration
import org.bukkit.entity.Player
import org.bukkit.plugin.Plugin
import ru.arc.backwings.BackWing
import java.nio.file.Files
import java.nio.file.Path
import java.util.Locale

internal enum class CosmeticCategory(val key: String) { HAT("hat"), BODY("body"), BALLOON("balloon") }

internal data class CosmeticEntry(val id: String, val name: String, val category: CosmeticCategory, val icon: String? = null)

private val itemWings = BackWing.entries.associateBy(BackWing::cosmeticId)

/** Public configuration supplies presentation; PAPI is the authority for every equipped value. */
internal data class CosmeticCatalog(
    val entries: List<CosmeticEntry>,
    val limits: Map<CosmeticCategory, Int>,
    val worlds: List<String>,
    val publicCollectionIds: Set<String> = emptySet(),
) {
    fun permitsWorld(name: String): Boolean = worlds.any { pattern ->
        pattern.split('*').joinToString(".*") { Regex.escape(it) }.toRegex().matches(name)
    }

    companion object {
        private val defaultPackFiles = setOf("body.yml", "hats.yml", "itemsadder_balloons.yml", "vanilla_blocks.yml")
            .mapTo(mutableSetOf()) { Path.of("default_pack", it) }
        private val wingsFile = Path.of("ruscrafting", "wings.yml")

        fun load(directory: Path): CosmeticCatalog {
            val config = YamlConfiguration().also { it.load(directory.resolve("config.yml").toFile()) }
            val limits = mapOf(
                CosmeticCategory.HAT to 1,
                CosmeticCategory.BODY to config.getInt("cosmetics.max_equippable.body", -1),
                CosmeticCategory.BALLOON to config.getInt("cosmetics.max_equippable.balloon", -1),
            )
            require(limits.values.all { it in 0..128 }) { "Invalid CosmeticsCore category limits" }
            val worlds = config.getStringList("cosmetics.worlds")
            require(worlds.isNotEmpty()) { "Missing CosmeticsCore worlds" }
            val entries = mutableListOf<CosmeticEntry>()
            val publicIds = mutableSetOf<String>()
            val cosmeticsDirectory = directory.resolve("cosmetics")
            Files.walk(cosmeticsDirectory).use { paths ->
                paths.filter { Files.isRegularFile(it) && it.fileName.toString().endsWith(".yml") }
                    .sorted().forEach { file ->
                        val document = YamlConfiguration().also { it.load(file.toFile()) }
                        val cosmetics = document.getConfigurationSection("cosmetics") ?: return@forEach
                        val localPath = cosmeticsDirectory.relativize(file)
                        val defaultPack = localPath in defaultPackFiles && !Files.isSymbolicLink(file)
                        val wingPack = localPath == wingsFile && !Files.isSymbolicLink(file)
                        for (id in cosmetics.getKeys(false)) {
                            val value = requireNotNull(cosmetics.getConfigurationSection(id))
                            if (!value.getBoolean("enabled", true)) continue
                            require(id.matches(Regex("[A-Za-z0-9_-]{1,100}"))) { "Unsafe CosmeticsCore ID" }
                            val category = when (value.getString("type")) {
                                "HAT" -> CosmeticCategory.HAT
                                "BODY_ITEM", "BODY_ENTITY" -> CosmeticCategory.BODY
                                "BALLOON", "BALLOON_ENTITY", "BALLOON_MODEL_ENGINE" -> CosmeticCategory.BALLOON
                                else -> error("Unsupported CosmeticsCore category for $id")
                            }
                            val name = value.getString("display_name").orEmpty().replace('§', '&')
                                .let(LegacyComponentSerializer.legacyAmpersand()::deserialize)
                                .let(PlainTextComponentSerializer.plainText()::serialize).trim()
                            require(name.isNotEmpty() && name.length <= 160) { "Missing or oversized cosmetic name" }
                            val icon = value.getString("model.gui")?.trim()?.takeIf(String::isNotEmpty)
                            entries += CosmeticEntry(id, name, category, icon)
                            if (defaultPack || (wingPack && id in itemWings)) publicIds += id
                        }
                    }
            }
            require(entries.map { it.id }.distinct().size == entries.size) { "Duplicate CosmeticsCore IDs" }
            return CosmeticCatalog(entries.sortedWith(compareBy({ it.name.lowercase(Locale.ROOT) }, { it.id })), limits, worlds, publicIds)
        }
    }
}

internal data class CosmeticOption(val entry: CosmeticEntry, val equipped: Boolean, val owned: Boolean)

internal data class CosmeticsSnapshot(
    val available: Boolean,
    val entries: List<CosmeticOption> = emptyList(),
    val limits: Map<CosmeticCategory, Int> = emptyMap(),
    val worldAllowed: Boolean = false,
) {
    fun equipped(category: CosmeticCategory): List<CosmeticOption> = entries.filter { it.equipped && it.entry.category == category }

    fun equippedIds(): Set<String> = entries.asSequence().filter { it.equipped }.map { it.entry.id }.toSet()

    /** The F shortcut and this menu share one selection among ARC's three item-backed wings. */
    fun replacedWings(entry: CosmeticEntry): List<CosmeticOption> =
        if (entry.id !in itemWings) emptyList()
        else entries.filter { it.equipped && it.entry.id != entry.id && it.entry.id in itemWings }

    fun hasSlot(entry: CosmeticEntry): Boolean =
        equipped(entry.category).size - replacedWings(entry).size < limits.getValue(entry.category)
}

internal enum class CosmeticChange { APPLIED, UNAVAILABLE, NOT_OWNED, LIMIT, WORLD, CHANGED, UNCONFIRMED }

/** Documented commands, permissions and PAPI only; no paid JAR dependency or private Java API. */
internal class CosmeticsCoreGateway(
    private val catalog: CosmeticCatalog?,
    private val available: () -> Boolean,
    private val placeholder: (Player, String) -> String,
    private val dispatch: (String) -> Boolean,
    private val ownsItemWing: (Player, BackWing) -> Boolean,
) {
    constructor(plugin: Plugin) : this(
        loadCatalog(plugin),
        { plugin.server.pluginManager.isPluginEnabled("CosmeticsCore") && plugin.server.pluginManager.isPluginEnabled("PlaceholderAPI") },
        { player, token -> PlaceholderAPI.setPlaceholders(player, token) },
        { command -> plugin.server.dispatchCommand(plugin.server.consoleSender, command) },
        { player, wing ->
            plugin.server.pluginManager.isPluginEnabled("ItemsAdder") && player.inventory.storageContents.any { item ->
                item != null && !item.type.isAir && item.amount > 0 && CustomStack.byItemStack(item)?.namespacedID == wing.itemId
            }
        },
    )

    fun canOpen(player: Player): Boolean = available() && catalog != null && player.hasPermission(MENU_PERMISSION)

    fun snapshot(player: Player): CosmeticsSnapshot = readSnapshot(player, includePublicLocked = false)

    fun collection(player: Player): CosmeticsSnapshot = readSnapshot(player, includePublicLocked = true)

    private fun readSnapshot(player: Player, includePublicLocked: Boolean): CosmeticsSnapshot {
        return runCatching {
            if (!canOpen(player)) return CosmeticsSnapshot(false)
            val source = requireNotNull(catalog)
            val entries = source.entries.mapNotNull { entry ->
                val wearing = read(player, "%cosmetics_has_equipped_${entry.id}%") ?: return CosmeticsSnapshot(false)
                val visible = player.hasPermission("cosmeticscore.user.cosmetics.seeingui.${entry.id}")
                if (wearing || visible || (includePublicLocked && entry.id in source.publicCollectionIds)) {
                    CosmeticOption(entry, wearing, visible && owns(player, entry))
                } else null
            }
            // An inconsistent category flag must never be mistaken for a confirmed free slot.
            for (category in CosmeticCategory.entries) {
                val active = read(player, "%cosmetics_has_equipped_category_${category.key}%") ?: return CosmeticsSnapshot(false)
                if (active != entries.any { it.equipped && it.entry.category == category }) return CosmeticsSnapshot(false)
            }
            CosmeticsSnapshot(true, entries, source.limits, source.permitsWorld(player.world.name))
        }.getOrDefault(CosmeticsSnapshot(false))
    }

    /** Revalidates the captured action; never toggles a changed selection into its opposite. */
    fun change(player: Player, entry: CosmeticEntry, equip: Boolean): CosmeticChange {
        return runCatching {
            val before = snapshot(player)
            if (!before.available || player.isDead || !player.isOnline) return CosmeticChange.UNAVAILABLE
            val current = before.entries.firstOrNull { it.entry == entry } ?: return CosmeticChange.CHANGED
            if (current.equipped == equip) return CosmeticChange.CHANGED
            if (equip) {
                if (!current.owned) return CosmeticChange.NOT_OWNED
                if (!before.worldAllowed) return CosmeticChange.WORLD
                if (!before.hasSlot(entry)) return CosmeticChange.LIMIT
            }
            val expected = before.equippedIds().toMutableSet()
            if (equip) for (old in before.replacedWings(entry)) {
                if (!dispatchSelection(player, old.entry.id, equip = false)) return CosmeticChange.UNCONFIRMED
                expected.remove(old.entry.id)
                val intermediate = snapshot(player)
                if (!intermediate.available || intermediate.equippedIds() != expected) return CosmeticChange.UNCONFIRMED
                if (intermediate.entries.firstOrNull { it.entry == entry }?.owned != true) return CosmeticChange.NOT_OWNED
            }
            if (!dispatchSelection(player, entry.id, equip)) return CosmeticChange.UNCONFIRMED
            val after = snapshot(player)
            if (equip) expected.add(entry.id) else expected.remove(entry.id)
            if (after.available && after.equippedIds() == expected) CosmeticChange.APPLIED else CosmeticChange.UNCONFIRMED
        }.getOrDefault(CosmeticChange.UNCONFIRMED)
    }

    /** Checks whether the complete selection can be applied without losing a cosmetic the player cannot put back on. */
    fun canApply(snapshot: CosmeticsSnapshot, ids: Set<String>): CosmeticChange {
        if (!snapshot.available) return CosmeticChange.UNAVAILABLE
        val options = snapshot.entries.associateBy { it.entry.id }
        val target = ids.map { options[it] ?: return CosmeticChange.NOT_OWNED }
        val removing = snapshot.entries.filter { it.equipped && it.entry.id !in ids }
        if (target.any { !it.owned } || removing.any { !it.owned }) return CosmeticChange.NOT_OWNED
        if (!snapshot.worldAllowed && (removing.isNotEmpty() || target.any { !it.equipped })) return CosmeticChange.WORLD
        if (target.count { it.entry.id in itemWings } > 1) return CosmeticChange.LIMIT
        for ((category, count) in target.groupingBy { it.entry.category }.eachCount()) {
            val limit = snapshot.limits[category] ?: return CosmeticChange.UNAVAILABLE
            if (count > limit) return CosmeticChange.LIMIT
        }
        return CosmeticChange.APPLIED
    }

    fun applySet(player: Player, ids: Set<String>, expected: CosmeticsSnapshot): CosmeticChange {
        return runCatching {
            if (!expected.available || player.isDead || !player.isOnline) return CosmeticChange.UNAVAILABLE
            val target = ids.toSet()
            val before = snapshot(player)
            if (!before.available) return CosmeticChange.UNAVAILABLE
            val equipped = before.equippedIds()
            if (equipped != expected.equippedIds() || before.limits != expected.limits) return CosmeticChange.CHANGED
            val eligibility = canApply(before, target)
            if (eligibility != CosmeticChange.APPLIED) return eligibility
            if (canApply(expected, target) != CosmeticChange.APPLIED) return CosmeticChange.CHANGED

            val changes = (equipped - target) + (target - equipped)
            val expectedEquipped = equipped.toMutableSet()
            for (id in changes) {
                val equip = id in target
                if (!dispatchSelection(player, id, equip)) return CosmeticChange.UNCONFIRMED
                if (equip) expectedEquipped.add(id) else expectedEquipped.remove(id)
                val after = snapshot(player)
                // Vendor commands are separate operations. Stop at the first discrepancy and let the caller reread.
                if (!after.available || after.equippedIds() != expectedEquipped) return CosmeticChange.UNCONFIRMED
                if (player.isDead || !player.isOnline || canApply(after, target) != CosmeticChange.APPLIED) {
                    return CosmeticChange.UNCONFIRMED
                }
            }
            CosmeticChange.APPLIED
        }.getOrDefault(CosmeticChange.UNCONFIRMED)
    }

    private fun dispatchSelection(player: Player, id: String, equip: Boolean): Boolean {
        val action = if (equip) "add" else "remove"
        return dispatch("cosmetics ${player.name} $action $id")
    }

    private fun owns(player: Player, entry: CosmeticEntry): Boolean =
        player.hasPermission("cosmeticscore.user.cosmetics.wear.${entry.id}") &&
            (itemWings[entry.id]?.let { ownsItemWing(player, it) } ?: true)

    private fun read(player: Player, token: String): Boolean? = placeholder(player, token).trim().toBooleanStrictOrNull()

    companion object {
        const val MENU_PERMISSION = "cosmeticscore.user.command.cosmetics"

        private fun loadCatalog(plugin: Plugin): CosmeticCatalog? {
            val vendor = plugin.server.pluginManager.getPlugin("CosmeticsCore") ?: return null
            return runCatching { CosmeticCatalog.load(vendor.dataFolder.toPath()) }
                .onFailure { plugin.logger.warning("Cosmetics menu disabled: cannot validate CosmeticsCore configuration (${it.javaClass.simpleName})") }
                .getOrNull()
        }
    }
}
