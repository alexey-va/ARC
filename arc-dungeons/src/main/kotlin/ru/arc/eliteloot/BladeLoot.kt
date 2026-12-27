package ru.arc.eliteloot

import com.magmaguy.elitemobs.api.EliteMobDeathEvent
import com.magmaguy.elitemobs.api.utils.EliteItemManager
import com.magmaguy.elitemobs.config.ItemSettingsConfig
import com.magmaguy.elitemobs.items.customloottable.SharedLootTable
import com.magmaguy.elitemobs.parties.PartyManager
import com.magmaguy.elitemobs.skills.SkillType
import com.magmaguy.elitemobs.skills.WeaponIdentityResolver
import io.papermc.paper.datacomponent.DataComponentType
import io.papermc.paper.datacomponent.DataComponentTypes
import org.bukkit.entity.Item
import org.bukkit.inventory.ItemStack
import org.bukkit.persistence.PersistentDataType
import ru.arc.logging.ArcLogging
import ru.arc.staffspells.StaffEliteItems
import java.util.UUID
import java.util.concurrent.ThreadLocalRandom

/** Both native loot and test swords use the same persistent identity and combat path. */
internal fun markBladeStyle(stack: ItemStack, style: BladeStyle?) {
    stack.editMeta { meta ->
        val pdc = meta.persistentDataContainer
        pdc.set(bladeStyleKey, PersistentDataType.STRING, style?.id ?: "none")
        if (style != null) pdc.set(bladeSerialKey, PersistentDataType.STRING, UUID.randomUUID().toString())
    }
}

/** One ticket in [0, 100). Each tier awards an equal number of tickets to all five styles. */
internal fun rolledBladeStyle(level: Int, ticket: Int): BladeStyle? {
    val chance = when {
        level >= 100 -> 30
        level >= 80 -> 25
        level >= 60 -> 20
        level >= 40 -> 15
        level >= 20 -> 10
        else -> 0
    }
    return if (ticket in 0 until chance) BladeStyle.entries[ticket % BladeStyle.entries.size] else null
}

/**
 * EliteMobs emits personal loot synchronously inside its NORMAL and HIGHEST death handlers.
 * Each nested death owns only its physical spawns and new entries in its participants' votes.
 */
internal class BladeLoot(
    private val partyTables: Map<UUID, SharedLootTable>? = BladePartyLoot.tables,
    private val ticket: () -> Int = { ThreadLocalRandom.current().nextInt(100) },
) {
    // Native addLoot appends entries. Replacing a closed table starts a fresh sequence.
    private class Vote(val table: SharedLootTable?) {
        val existing = table?.getLoot()?.size ?: 0
    }

    private class Death(val event: EliteMobDeathEvent, val dungeon: Vote, val parties: Map<UUID, Vote>)

    private val deaths = ArrayDeque<Death>()

    fun begin(event: EliteMobDeathEvent) {
        val elite = event.eliteEntity
        val parties: Map<UUID, Vote> = if (partyTables == null) emptyMap() else buildMap {
            for ((player, damage) in elite.damagers) {
                if (damage <= 0.0) continue
                val id = PartyManager.getParty(player.uniqueId)?.id ?: continue
                if (id !in this) put(id, Vote(partyTables[id]))
            }
        }
        deaths.addLast(Death(event, Vote(SharedLootTable.getSharedLootTables()[elite]), parties))
    }

    fun spawned(item: Item): ItemStack? {
        val event = deaths.lastOrNull()?.event ?: return null
        if (item.thrower != null || item.persistentDataContainer.has(lostLootManualKey) ||
            item.world != event.entity?.world) return null
        val stack = item.itemStack
        if (stack.persistentDataContainer.has(lostLootCaseKey)) return null
        assign(stack, event)
        return stack
    }

    fun finish(event: EliteMobDeathEvent) {
        val death = deaths.removeLastOrNull()
        if (death == null || death.event !== event) {
            deaths.clear()
            return
        }
        processNewEntries(death.dungeon, SharedLootTable.getSharedLootTables()[event.eliteEntity], event)
        for ((id, previous) in death.parties) processNewEntries(previous, partyTables?.get(id), event)
    }

    // getLoot() returns the actual stacks before the vote. The winner is bound later.
    private fun processNewEntries(previous: Vote, table: SharedLootTable?, event: EliteMobDeathEvent) {
        if (table == null) return
        val stacks = table.getLoot()
        val first = if (table === previous.table) previous.existing else 0
        for (index in first until stacks.size) {
            val stack = stacks[index]
            // The provider retains these stacks. One malformed drop must not skip the other votes.
            try {
                assign(stack, event)
                val prepared = prepareEliteDrop(stack, processor = null)
                if (prepared !== stack) applyVotePresentation(stack, prepared)
            } catch (failure: Exception) {
                ArcLogging.warn("EliteLoot vote presentation failed for entry {} of {}", index, stacks.size, failure)
            }
        }
    }

    // The vote owns the original object. Preserve components written directly through Paper
    // even on stacks whose ItemMeta round-trip does not include them.
    private fun applyVotePresentation(stack: ItemStack, prepared: ItemStack) {
        stack.itemMeta = prepared.itemMeta
        fun <T : Any> copy(type: DataComponentType.Valued<T>) {
            val value = prepared.getData(type) ?: return
            if (stack.getData(type) != value) stack.setData(type, value)
        }
        copy(DataComponentTypes.TOOLTIP_STYLE)
        if (!prepared.persistentDataContainer.has(StaffEliteItems.itemKey, PersistentDataType.STRING)) return
        copy(DataComponentTypes.CONSUMABLE)
        copy(DataComponentTypes.ITEM_MODEL)
        copy(DataComponentTypes.CUSTOM_MODEL_DATA)
        copy(DataComponentTypes.DYED_COLOR)
        copy(DataComponentTypes.EQUIPPABLE)
    }

    private fun assign(stack: ItemStack, event: EliteMobDeathEvent): Boolean {
        if (stack.amount != 1 || stack.type.isAir) return false
        val data = stack.persistentDataContainer
        if (data.has(bladeStyleKey) || data.has(bladeSerialKey) || data.has(lostLootCaseKey)) return false
        val source = data.get(lostLootSourceKey, PersistentDataType.STRING) ?: return false
        val elite = event.eliteEntity
        if (elite.isTriggeredAntiExploit || elite.level < 1) return false
        val template = ItemSettingsConfig.getMobItemSource()
        val name = elite.name?.takeIf { it.isNotBlank() } ?: return false
        if (!template.contains("\$mob") || source != template.replace("\$mob", name)) return false
        val bound = data.get(lostLootSoulbindKey, PersistentDataType.STRING)
        if (bound != null && elite.damagers.keys.none { it.uniqueId.toString() == bound }) return false
        if (!EliteItemManager.isEliteMobsItem(stack) || WeaponIdentityResolver.progressionSkill(stack) != SkillType.SWORDS)
            return false
        val level = EliteItemManager.getRoundedItemLevel(stack)
        if (level < 20) return false

        val style = rolledBladeStyle(level, ticket())
        markBladeStyle(stack, style)
        return style != null
    }
}
