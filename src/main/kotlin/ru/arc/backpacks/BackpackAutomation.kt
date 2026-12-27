package ru.arc.backpacks

import net.kyori.adventure.text.Component
import net.kyori.adventure.text.format.NamedTextColor
import org.bukkit.GameMode
import org.bukkit.Material
import org.bukkit.block.Chest
import org.bukkit.block.DoubleChest
import org.bukkit.entity.Player
import org.bukkit.event.EventHandler
import org.bukkit.event.EventPriority
import org.bukkit.event.Listener
import org.bukkit.event.block.BlockPlaceEvent
import org.bukkit.event.entity.EntityPickupItemEvent
import org.bukkit.event.inventory.ClickType
import org.bukkit.event.inventory.InventoryClickEvent
import org.bukkit.event.inventory.InventoryOpenEvent
import org.bukkit.event.inventory.InventoryType
import org.bukkit.inventory.DoubleChestInventory
import org.bukkit.inventory.EquipmentSlot
import org.bukkit.inventory.Inventory
import org.bukkit.inventory.ItemStack
import org.bukkit.plugin.Plugin
import ru.arc.backpacks.BackpackModuleType.*
import ru.arc.core.LifecycleTaskScope
import ru.arc.graves.GravesModule
import ru.arc.protection.ContainerProtection
import ru.arc.ui.ControlIcons
import java.util.UUID
import java.util.logging.Level

/** Paper owns pickup and placement. Observe their result before moving anything from a player slot. */
internal class BackpackAutomation(
    private val plugin: Plugin,
    private val slots: BackpackSlotStore,
    private val items: BackpackItems,
    private val storage: BackpackStorage,
    private val protection: ContainerProtection,
    private val tasks: LifecycleTaskScope,
) : Listener {
    private class Gear(
        val modules: Set<BackpackModuleType>,
        val mode: BackpackFilterMode,
        val samples: Array<ItemStack?>,
    ) {
        val pickups = mutableListOf<Pickup>()
    }

    private val equipped = mutableMapOf<UUID, Gear>()

    /** Replacing the ticket also invalidates any queued operation for the previous equipment. */
    fun refresh(player: Player, worn: ItemStack?) {
        equipped.remove(player.uniqueId)
        if (worn == null || !BackpackItems.hasModules(worn)) return
        guarded(player) {
            val modules = items.modules(worn).mapNotNull(BackpackModuleType::of).toSet()
            if (modules.isEmpty()) return@guarded
            val gear = Gear(modules, items.filterMode(worn), items.samples(worn))
            equipped[player.uniqueId] = gear
            if (COMPACTOR in modules && ready(player, gear)) {
                val state = slots.get(player) ?: return@guarded
                if (state.worn != worn) return@guarded
                val cargo = items.contents(worn, items.kind(worn) ?: return@guarded)
                if (BackpackTransfer.compact(cargo)) {
                    val compacted = items.withContents(worn, cargo)
                    if (BackpackItems.fitsPayload(compacted)) slots.replace(player, state.copy(worn = compacted))
                }
            }
        }
    }

    private fun ready(player: Player, gear: Gear): Boolean =
        equipped[player.uniqueId] === gear && player.isOnline && !player.isDead &&
            (player.gameMode == GameMode.SURVIVAL || player.gameMode == GameMode.ADVENTURE) &&
            !storage.isOpen(player) && !GravesModule.inventoryLocked(player)

    private inline fun guarded(player: Player, action: () -> Unit) {
        try {
            action()
        } catch (failure: Exception) {
            plugin.logger.log(Level.WARNING, "Could not apply backpack module for ${player.uniqueId}", failure)
            player.sendActionBar(Component.text("Не удалось применить улучшение рюкзака.", NamedTextColor.RED))
        }
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    fun onPickup(event: EntityPickupItemEvent) {
        val player = event.entity as? Player ?: return
        val gear = equipped[player.uniqueId] ?: return
        if (COLLECTOR !in gear.modules || event.isCancelled || !ready(player, gear)) return
        val drop = event.item
        if (drop.pickupDelay > 0 || !player.canPickupItems || drop.owner?.let { it != player.uniqueId } == true) return
        val stack = drop.itemStack
        if (items.isBackpack(stack) || BackpackPanel.isControl(stack)) return
        if (gear.mode != BackpackFilterMode.MATCH_CONTENTS && !gear.mode.accepts(stack, gear.samples, emptyArray())) return
        if (!items.canDeposit(stack)) return

        // The entity stack is temporarily reduced to what the player can hold. It is a live mirror.
        // Coalesce similar stacks before measuring the positive delta once per tick.
        val first = gear.pickups.isEmpty()
        val pickup = gear.pickups.firstOrNull { it.stack.isSimilar(stack) }
            ?: Pickup(stack.clone(), player.inventory).also(gear.pickups::add)
        pickup.attempts += event to stack.amount
        if (!first) return
        val world = player.world
        tasks.runLater(1L) {
            val batch = gear.pickups.toList()
            gear.pickups.clear()
            if (player.world !== world || !ready(player, gear)) return@runLater
            guarded(player) {
                val state = slots.get(player) ?: return@guarded
                val worn = state.worn ?: return@guarded
                val cargo = items.contents(worn, items.kind(worn) ?: return@guarded)
                val inventory = player.inventory
                val changes = mutableListOf<SlotChange>()
                for (entry in batch) {
                    if (gear.mode == BackpackFilterMode.MATCH_CONTENTS &&
                        !gear.mode.accepts(entry.stack, gear.samples, cargo)) continue
                    entry.route(inventory, cargo, COMPACTOR in gear.modules, changes)
                }
                if (changes.isNotEmpty()) commit(player, state, cargo, inventory, changes, collecting = true)
            }
        }
    }

    private class Pickup(val stack: ItemStack, inventory: Inventory) {
        val attempts = mutableListOf<Pair<EntityPickupItemEvent, Int>>()
        private val before = counts(inventory)

        // Offhand may have been topped up by the native pickup, armour cannot be.
        private fun counts(inventory: Inventory) = IntArray(41) { index ->
            if (index in 36..39) 0 else inventory.getItem(index)?.takeIf(stack::isSimilar)?.amount ?: 0
        }

        fun route(
            inventory: Inventory, cargo: Array<ItemStack?>, compact: Boolean, changes: MutableList<SlotChange>,
        ) {
            val after = counts(inventory)
            var remaining = after.sum() - before.sum()
            val allowed = attempts.sumOf { (event, n) -> if (event.isCancelled) 0 else n }
            // A simultaneous refill or a slot move makes the source ambiguous. Leave it with the player.
            if (remaining !in 1..allowed || after.indices.any { after[it] < before[it] }) return
            for (slot in after.indices) {
                val amount = minOf(after[slot] - before[slot], remaining)
                if (amount <= 0) continue
                val source = checkNotNull(inventory.getItem(slot)).clone()
                val accepted = BackpackTransfer.collect(cargo, source.asQuantity(amount), compact)
                if (accepted <= 0) break
                changes += SlotChange(slot, source, if (source.amount == accepted) null else source.asQuantity(source.amount - accepted))
                remaining -= accepted
                if (remaining == 0) break
            }
        }
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    fun onPlace(event: BlockPlaceEvent) {
        val player = event.player
        val gear = equipped[player.uniqueId] ?: return
        if (BUILDER !in gear.modules || event.isCancelled || !event.canBuild() || !ready(player, gear)) return
        val hand = event.itemInHand
        if (hand.amount !in 1..2 || !BackpackTransfer.isBuildingBlock(hand)) return
        val template = hand.clone()
        val main = event.hand == EquipmentSlot.HAND
        val slot = if (main) player.inventory.heldItemSlot else 40
        val world = player.world
        tasks.runLater(1L) {
            if (event.isCancelled || !event.canBuild() || !ready(player, gear) || player.world !== world) return@runLater
            val inventory = player.inventory
            if (main && inventory.heldItemSlot != slot) return@runLater
            val now = inventory.getItem(slot)?.takeUnless(ItemStack::isEmpty)?.clone()
            val count = now?.amount ?: 0
            if (count != template.amount - 1 || now != null && !now.isSimilar(template)) return@runLater
            guarded(player) {
                val state = slots.get(player) ?: return@guarded
                val worn = state.worn ?: return@guarded
                val cargo = items.contents(worn, items.kind(worn) ?: return@guarded)
                val added = BackpackTransfer.refill(cargo, template, count)
                if (added > 0) commit(player, state, cargo, inventory,
                    listOf(SlotChange(slot, now, template.asQuantity(count + added))))
            }
        }
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    fun onOpen(event: InventoryOpenEvent) {
        val player = event.player as? Player ?: return
        val gear = equipped[player.uniqueId] ?: return
        if (UNLOADER in gear.modules && ready(player, gear) && physicalChest(player, event.inventory)) {
            player.sendActionBar(ControlIcons.render("Shift + ПКМ в сундуке — выгрузить похожие вещи из рюкзака"))
        }
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    fun onUnload(event: InventoryClickEvent) {
        if (event.isCancelled || event.click != ClickType.SHIFT_RIGHT || !event.cursor.isEmpty) return
        val player = event.whoClicked as? Player ?: return
        val gear = equipped[player.uniqueId] ?: return
        if (UNLOADER !in gear.modules || !ready(player, gear) || event.view !== player.openInventory) return
        val chest = event.view.topInventory
        if (event.rawSlot !in 0 until chest.size || !physicalChest(player, chest)) return
        event.isCancelled = true
        guarded(player) {
            val state = slots.get(player) ?: return@guarded
            val worn = state.worn ?: return@guarded
            val cargo = items.contents(worn, items.kind(worn) ?: return@guarded)
            val before = chest.storageContents.map { it?.takeUnless(ItemStack::isEmpty)?.clone() }.toTypedArray()
            val after = before.map { it?.clone() }.toTypedArray()
            val count = BackpackTransfer.unload(cargo, after, chest.maxStackSize)
            if (count == 0) {
                player.sendActionBar(Component.text("Нет похожих вещей или свободного места.", NamedTextColor.YELLOW))
                return@guarded
            }
            val changes = before.indices.filter { before[it] != after[it] }.map { SlotChange(it, before[it], after[it]) }
            commit(player, state, cargo, chest, changes)
            player.sendActionBar(Component.text("Переложено из рюкзака: $count", NamedTextColor.GREEN))
        }
    }

    private fun physicalChest(player: Player, inventory: Inventory): Boolean {
        if (inventory.type != InventoryType.CHEST || inventory.location == null) return false
        // A virtual menu can reuse a placed Chest as its holder. Match the live backing inventory too.
        fun live(side: Chest, opened: Inventory): Boolean {
            if (!side.isPlaced || side.world !== player.world ||
                side.location.add(0.5, 0.5, 0.5).distanceSquared(player.eyeLocation) > 64) return false
            val block = side.block
            if (block.type != Material.CHEST && block.type != Material.TRAPPED_CHEST) return false
            val current = block.state as? Chest ?: return false
            return current.blockInventory == opened && protection.allows(player, block)
        }
        return when (val holder = inventory.getHolder(false)) {
            is Chest -> inventory.size == 27 && live(holder, inventory)
            is DoubleChest -> {
                val both = inventory as? DoubleChestInventory ?: return false
                inventory.size == 54 && live(holder.leftSide as? Chest ?: return false, both.leftSide) &&
                    live(holder.rightSide as? Chest ?: return false, both.rightSide)
            }
            else -> return false
        }
    }

    private class SlotChange(val slot: Int, val before: ItemStack?, val after: ItemStack?)

    /** All data is detached. Validate the bag's byte budget before touching live slots. No callbacks or yields. */
    private fun commit(
        player: Player, state: BackpackSlots, cargo: Array<ItemStack?>, inventory: Inventory, changes: List<SlotChange>,
        collecting: Boolean = false,
    ) {
        val updated = state.copy(worn = items.withContents(checkNotNull(state.worn), cargo))
        if (collecting && !BackpackItems.fitsPayload(checkNotNull(updated.worn))) {
            player.sendActionBar(Component.text("Рюкзак переполнен. Подобранные вещи остались в инвентаре.", NamedTextColor.YELLOW))
            return
        }
        check(changes.isNotEmpty() && changes.all { inventory.getItem(it.slot)?.takeUnless(ItemStack::isEmpty) == it.before })
        var written = 0
        try {
            for (change in changes) {
                inventory.setItem(change.slot, change.after)
                written++
            }
            slots.replace(player, updated)
        } catch (failure: Exception) {
            for (i in written - 1 downTo 0) {
                val change = changes[i]
                inventory.setItem(change.slot, change.before)
            }
            throw failure
        }
    }
}
