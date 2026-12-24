package ru.arc.chestpreview

import io.papermc.paper.datacomponent.DataComponentTypes
import io.papermc.paper.datacomponent.item.CustomModelData
import net.kyori.adventure.key.Key
import net.kyori.adventure.text.Component
import org.bukkit.Material
import org.bukkit.block.Block
import org.bukkit.block.BlockState
import org.bukkit.block.Chest
import org.bukkit.block.Container
import org.bukkit.block.EnderChest
import org.bukkit.entity.Player
import org.bukkit.inventory.ItemStack
import org.bukkit.util.BoundingBox
import ru.arc.bschests.PersonalLootModule
import ru.arc.bschests.PersonalLootPreview
import ru.arc.bschests.personalLootWithDebris
import ru.arc.paper.api.ArcInspectionFrame
import ru.arc.paper.api.ArcInspectionProvider
import ru.arc.paper.api.InspectionHologramAnchor
import java.util.UUID

/** Both halves have already passed access checks, in physical slot order. */
internal data class ChestPreviewTarget(
    val states: List<BlockState>,
    val anchor: InspectionHologramAnchor,
    val containerBounds: BoundingBox? = null,
    val blocks: List<Block> = emptyList(),
    val personalLootChestUuid: UUID? = null,
)

internal data class ChestPreviewFrame(
    val anchor: InspectionHologramAnchor,
    val items: List<ItemStack>,
    val containerBounds: BoundingBox? = null,
    val counts: List<Int> = items.map { it.amount },
)

private const val MAX_SLOTS = 54

/** Keeps icon selection in the shared inspector's priority arbitration. Runs on the Paper thread. */
internal class ChestPreviewProvider(
    private val settings: ChestPreviewSettings,
    private val resolveTarget: (Player, Double) -> ChestPreviewTarget?,
    private val settingsFor: (Player) -> ChestPreviewSettings = { settings },
    private val personalLootPreview: (UUID, UUID?, List<Block>) -> PersonalLootPreview = PersonalLootModule::preview,
) : ArcInspectionProvider, AutoCloseable {
    private class Capture(val viewerId: UUID) {
        var frame: ChestPreviewFrame? = null
    }

    // Never inspect ItemMeta or copy a container payload into the cache or an ItemDisplay.
    private data class Icon(val type: Material, val model: Key?, val modelData: CustomModelData?) {
        fun stack() = ItemStack(type).apply {
            if (model != null && model != getData(DataComponentTypes.ITEM_MODEL)) {
                setData(DataComponentTypes.ITEM_MODEL, model)
            }
            if (modelData != null) setData(DataComponentTypes.CUSTOM_MODEL_DATA, modelData)
        }
    }

    private data class Slot(val icon: Icon, val amount: Int)

    private fun slot(stack: ItemStack?): Slot? {
        if (stack == null || stack.type.isAir || stack.amount <= 0) return null
        val icon = Icon(
            stack.type,
            stack.getData(DataComponentTypes.ITEM_MODEL),
            stack.getData(DataComponentTypes.CUSTOM_MODEL_DATA),
        )
        return Slot(icon, stack.amount)
    }

    private class PreparedItems(
        val anchor: InspectionHologramAnchor,
        val maxItems: Int,
        val templateUuid: UUID?,
        val slots: List<Slot?>,
        val preview: Pair<List<ItemStack>, List<Int>>,
    )

    private var capture: Capture? = null
    private val prepared = mutableMapOf<UUID, PreparedItems>()

    /** A higher-priority winner, OFF mode or suppression leaves no captured icon scene. */
    fun selectedFrame(player: Player, arbitrate: () -> Unit): ChestPreviewFrame? {
        val selected = Capture(player.uniqueId)
        val previous = capture
        capture = selected
        return try {
            arbitrate()
            selected.frame
        } finally {
            capture = previous
            if (selected.frame == null) prepared.remove(selected.viewerId)
        }
    }

    fun clear(player: Player) {
        prepared.remove(player.uniqueId)
    }

    override fun close() {
        prepared.clear()
    }

    override fun resolve(player: Player): ArcInspectionFrame? {
        if (!hasPermission(player)) return null
        return try {
            val effectiveSettings = settingsFor(player)
            if (!effectiveSettings.enabled) return null
            val target = resolveTarget(player, effectiveSettings.maxDistance) ?: return null
            if (target.states.size !in 1..2 || target.anchor.worldId != player.world.uid) return null
            val (items, counts) = previewItems(player, target, effectiveSettings.maxItems) ?: return null
            val frame = ChestPreviewFrame(
                anchor = target.anchor.copy(y = target.anchor.y + effectiveSettings.verticalGap),
                items = items,
                containerBounds = target.containerBounds?.clone(),
                counts = counts,
            )
            capture?.takeIf { it.viewerId == player.uniqueId }?.frame = frame
            // Occupy this source without emitting a text card or a bossbar. The host
            // renders the captured icons only when this provider wins arbitration.
            ArcInspectionFrame(Component.empty(), Component.empty(), null)
        } catch (_: Exception) {
            null
        } catch (_: LinkageError) {
            null
        }
    }

    private fun hasPermission(player: Player): Boolean =
        try { player.hasPermission("arc.chest-preview") } catch (_: Exception) { false }

    private fun previewItems(
        player: Player,
        target: ChestPreviewTarget,
        maxItems: Int,
    ): Pair<List<ItemStack>, List<Int>>? {
        val viewerId = player.uniqueId
        val loot = personalLootPreview(viewerId, target.personalLootChestUuid, target.blocks)
        val templateUuid = if (loot is PersonalLootPreview.Contents && loot.usePhysicalTemplate) {
            target.personalLootChestUuid ?: return null
        } else null
        val contents = when (loot) {
            PersonalLootPreview.NotPersonal -> readItems(player, target.states)
            PersonalLootPreview.Unavailable -> return null
            is PersonalLootPreview.Contents -> if (templateUuid != null) readItems(player, target.states) else loot.items
        } ?: return null
        val slots = contents.subList(0, minOf(contents.size, MAX_SLOTS)).map(::slot)

        val isSelectedViewer = capture?.viewerId == viewerId
        val previous = if (isSelectedViewer) prepared[viewerId] else null
        // Access and the current viewer's inventory are resolved before reusing any grouping.
        if (previous != null && previous.anchor == target.anchor && previous.maxItems == maxItems &&
            previous.templateUuid == templateUuid && previous.slots == slots) return previous.preview

        val items = if (templateUuid == null) slots else {
            // The grant removes empty slots from the template and adds no debris to an empty chest.
            val template = slots.filterNotNull().map { it.icon.stack().apply { amount = it.amount } }
            if (template.isEmpty()) emptyList() else personalLootWithDebris(template, viewerId, templateUuid).map(::slot)
        }
        val preview = aggregateItems(items, maxItems)
        if (isSelectedViewer) {
            prepared[viewerId] = PreparedItems(target.anchor, maxItems, templateUuid, slots, preview)
        }
        return preview
    }

    /** Shared bounded inventory reader for ordinary containers and personal templates. */
    private fun readItems(player: Player, states: List<BlockState>): List<ItemStack?>? {
        val contents = mutableListOf<ItemStack?>()
        for (state in states) {
            if (contents.size == MAX_SLOTS) break
            // Ender-chest block states are access points; only the viewer's own
            // private inventory may be inspected.
            val inventory = when (state) {
                is EnderChest -> player.enderChest
                is Chest -> state.blockInventory
                is Container -> state.inventory
                else -> return null
            }
            val inventoryContents = inventory.contents
            val slots = minOf(inventoryContents.size, MAX_SLOTS - contents.size)
            for (slot in 0 until slots) contents += inventoryContents[slot]
        }
        return contents
    }

    private fun aggregateItems(contents: List<Slot?>, maxItems: Int): Pair<List<ItemStack>, List<Int>> {
        val totals = linkedMapOf<Icon, Int>()
        for (slot in contents) {
            if (slot == null) continue
            val count = totals[slot.icon]
            if (count != null || totals.size < maxItems) {
                totals[slot.icon] = (count ?: 0) + slot.amount
            }
        }
        return totals.keys.map { it.stack() } to totals.values.toList()
    }
}
