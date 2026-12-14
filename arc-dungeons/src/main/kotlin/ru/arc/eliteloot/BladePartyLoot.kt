package ru.arc.eliteloot

import com.magmaguy.elitemobs.items.customloottable.SharedLootTable
import ru.arc.logging.ArcLogging
import java.lang.reflect.Modifier
import java.lang.reflect.ParameterizedType
import java.util.UUID

/** EliteMobs 10.9.x exposes dungeon votes publicly but keeps ordinary party votes separately. */
internal object BladePartyLoot {
    // Resolve once per plugin class loader. Never enumerate or modify the native registry.
    @Suppress("UNCHECKED_CAST")
    val tables: Map<UUID, SharedLootTable>? = runCatching {
        val field = SharedLootTable::class.java.getDeclaredField("partyLootTables")
        val flags = field.modifiers
        val type = field.genericType as? ParameterizedType
        check(Modifier.isPrivate(flags) && Modifier.isStatic(flags) && Modifier.isFinal(flags) &&
            field.type == Map::class.java &&
            type?.actualTypeArguments?.toList() == listOf(UUID::class.java, SharedLootTable::class.java) &&
            field.trySetAccessible()) { "Unsupported EliteMobs party loot registry" }
        field.get(null) as Map<UUID, SharedLootTable>
    }.onFailure {
        ArcLogging.warn("Blade styles unavailable for ordinary party votes. Personal and dungeon loot remain enabled", it)
    }.getOrNull()
}
