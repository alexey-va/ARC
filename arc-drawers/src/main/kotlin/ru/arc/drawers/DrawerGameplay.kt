package ru.arc.drawers

import io.papermc.paper.event.player.PlayerPickBlockEvent
import net.kyori.adventure.text.Component
import org.bukkit.Bukkit
import org.bukkit.FluidCollisionMode
import org.bukkit.GameMode
import org.bukkit.GameRules
import org.bukkit.Material
import org.bukkit.Sound
import org.bukkit.SoundCategory
import org.bukkit.block.Block
import org.bukkit.block.data.type.Barrel
import org.bukkit.entity.Item
import org.bukkit.entity.Player
import org.bukkit.event.Event
import org.bukkit.event.EventHandler
import org.bukkit.event.EventPriority
import org.bukkit.event.Listener
import org.bukkit.event.block.Action
import org.bukkit.event.block.BlockBreakEvent
import org.bukkit.event.block.BlockBurnEvent
import org.bukkit.event.block.BlockExplodeEvent
import org.bukkit.event.block.BlockPlaceEvent
import org.bukkit.event.entity.EntityExplodeEvent
import org.bukkit.event.inventory.InventoryOpenEvent
import org.bukkit.event.player.PlayerInteractEvent
import org.bukkit.event.player.PlayerQuitEvent
import org.bukkit.inventory.EquipmentSlot
import org.bukkit.inventory.ItemStack
import java.util.UUID

internal class DrawerGameplay(
    private val store: DrawerStore,
    private val items: DrawerItems,
    private val visuals: DrawerVisuals,
    private val guidance: DrawerGuidance,
    private val placement: DrawerPlacement,
    private val museum: MuseumDrawer,
) : Listener {
    private data class Click(val block: Block, val slot: Int, val tick: Int)
    private val clicks = HashMap<UUID, Click>()

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    fun checkPlace(event: BlockPlaceEvent) {
        if (items.identify(event.itemInHand)?.layout != null && store.find(event.blockPlaced) != null) {
            event.isCancelled = true
            event.player.tell("damaged")
        }
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    fun place(event: BlockPlaceEvent) {
        if (!event.canBuild()) return
        val layout = items.identify(event.itemInHand)?.layout ?: return
        val block = event.blockPlaced
        val data = block.blockData as? Barrel ?: return
        data.facing = event.player.facing.oppositeFace
        block.setBlockData(data, false)
        val drawer = Drawer(layout)
        store.save(block, drawer)
        visuals.refresh(block, drawer)
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    fun pick(event: PlayerPickBlockEvent) {
        if (event.block.type != Material.BARREL || event.player.gameMode == GameMode.SPECTATOR) return
        if (MuseumDrawer.owns(event.block)) {
            event.isCancelled = true
            return
        }
        val drawer = store.find(event.block)?.drawer ?: return
        guidance.recordClick(event.player)
        clicks.remove(event.player.uniqueId)
        val sample = drawer.itemUnderCrosshair(event.player, event.block)
        if (sample != null) {
            pickDrawerItem(event, sample)
        } else {
            val type = DrawerItem.forLayout(drawer.layout)
            pickDrawerItem(event, items.create(type)) { items.identify(it) == type }
        }
    }

    @EventHandler(priority = EventPriority.HIGHEST)
    fun interact(event: PlayerInteractEvent) {
        val block = event.clickedBlock ?: return
        if (block.type != Material.BARREL) return
        if (MuseumDrawer.owns(block)) {
            val index = museum.selectedSlot(event, block) ?: return
            val player = event.player
            val drawer = museum.read(player) ?: return player.tell("museum_busy")
            val held = player.inventory.itemInMainHand
            if (drawer.slots[index].count == 0 && (held.isEmpty || event.action == Action.LEFT_CLICK_BLOCK)) {
                clicks.remove(player.uniqueId)
                return player.tell("museum_try")
            }
            if (event.action == Action.LEFT_CLICK_BLOCK) return take(player, block, drawer, index, personal = true)
            return depositOrInspect(player, block, drawer, index, held, personal = true)
        }
        if (event.useInteractedBlock() == Event.Result.DENY) return
        val record = store.find(block) ?: return
        val front = (block.blockData as Barrel).facing
        val player = event.player
        val isFront = event.blockFace == front
        if (event.action == Action.LEFT_CLICK_BLOCK) {
            if (!isFront || event.hand != EquipmentSlot.HAND || event.useItemInHand() == Event.Result.DENY) return
            if (player.gameMode == GameMode.SPECTATOR) return
            if (player.gameMode == GameMode.CREATIVE && player.isSneaking &&
                player.inventory.itemInMainHand.type.name.endsWith("_AXE")) return
            val drawer = record.drawer ?: return player.tell("damaged")
            val hit = block.rayTrace(player.eyeLocation, player.eyeLocation.direction, 8.0, FluidCollisionMode.NEVER) ?: return
            if (hit.hitBlockFace == front) {
                guidance.recordClick(player)
                take(player, block, drawer, slotAt(block, front, hit.hitPosition, drawer.layout))
            }
            return
        }
        if (event.action != Action.RIGHT_CLICK_BLOCK) return
        if (placement.handle(event, block, isFront)) {
            clicks.remove(player.uniqueId)
            return
        }
        event.setUseInteractedBlock(Event.Result.DENY)
        val service = player.isSneaking && player.inventory.itemInMainHand.isEmpty
        if (!isFront && !service) return
        event.setUseItemInHand(Event.Result.DENY)
        if (event.hand != EquipmentSlot.HAND) return
        val drawer = record.drawer ?: return player.tell("damaged")
        if (!isFront) {
            guidance.recordClick(player)
            return removeUpgrades(player, block, drawer)
        }
        val hit = event.interactionPoint?.toVector() ?: return
        guidance.recordClick(player)
        val index = slotAt(block, front, hit, drawer.layout)
        val held = player.inventory.itemInMainHand
        when (val tool = items.identify(held)) {
            DrawerItem.LOCK -> {
                val next = drawer.toggleLock()
                change(block, drawer, next)
                player.tell(if (next.locked) "locked" else "unlocked")
            }
            DrawerItem.COUNTS -> {
                val next = drawer.copy(showCounts = !drawer.showCounts)
                change(block, drawer, next)
                player.tell(if (next.showCounts) "counts_on" else "counts_off")
            }
            DrawerItem.DOUBLE, DrawerItem.QUADRUPLE, DrawerItem.OCTUPLE, DrawerItem.VOID ->
                upgrade(player, block, drawer, held, tool)
            else -> depositOrInspect(player, block, drawer, index, held)
        }
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    fun open(event: InventoryOpenEvent) {
        val block = event.inventory.location?.block ?: return
        if (isDrawer(block)) event.isCancelled = true
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    fun checkBreak(event: BlockBreakEvent) {
        if (event.block.type != Material.BARREL) return
        if (MuseumDrawer.owns(event.block)) {
            event.isCancelled = true
            return
        }
        val record = store.find(event.block) ?: return
        if (record.drawer == null) {
            event.isCancelled = true
            event.player.tell("damaged")
        }
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    fun broken(event: BlockBreakEvent) {
        val block = event.block
        if (block.type != Material.BARREL) return
        val drawer = store.find(block)?.drawer ?: return
        val contents = drawer.contentStacks()
        val canDrop = event.isDropItems && block.world.getGameRuleValue(GameRules.BLOCK_DROPS) == true
        if (contents.isNotEmpty() && !canDrop) {
            event.isCancelled = true
            return event.player.tell("empty_first")
        }
        if (canDrop) {
            val returned = if (event.player.gameMode == GameMode.CREATIVE) emptyList() else
                listOf(items.create(DrawerItem.forLayout(drawer.layout))) + installedUpgrades(drawer)
            if (!dropBreakItems(block, contents + returned)) {
                event.isCancelled = true
                return event.player.tell("break_drop_blocked")
            }
        }
        event.isDropItems = false
        store.remove(block)
        visuals.forget(block)
    }

    private fun dropBreakItems(block: Block, stacks: List<ItemStack>): Boolean {
        val location = block.location.toCenterLocation()
        val spawned = ArrayList<Item>(stacks.size)
        for (stack in stacks) {
            val drop = block.world.dropItemNaturally(location, stack)
            if (!drop.isValid) {
                // Roll back before vanilla removes the block or players can pick up these drops.
                spawned.forEach(Item::remove)
                return false
            }
            spawned += drop
        }
        return true
    }

    // Keep full drawers intact under vanilla damage without spilling thousands of item entities.
    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    fun explosion(event: EntityExplodeEvent) { event.blockList().removeIf(::isDrawer) }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    fun explosion(event: BlockExplodeEvent) { event.blockList().removeIf(::isDrawer) }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    fun burn(event: BlockBurnEvent) {
        if (isDrawer(event.block)) event.isCancelled = true
    }

    @EventHandler
    fun quit(event: PlayerQuitEvent) {
        clicks.remove(event.player.uniqueId)
        museum.leave(event.player.uniqueId)
    }

    private fun isDrawer(block: Block): Boolean =
        block.type == Material.BARREL && (MuseumDrawer.owns(block) || store.find(block) != null)

    private fun take(player: Player, block: Block, drawer: Drawer, index: Int, personal: Boolean = false) {
        clicks.remove(player.uniqueId)
        val slot = drawer.slots[index]
        val sample = slot.sample ?: return
        if (slot.count == 0) return
        val wanted = if (player.isSneaking) minOf(slot.count, sample.item.maxStackSize) else 1
        if (personal) {
            val transfer = DrawerWithdrawal(player.inventory, sample.item)
            val amount = minOf(transfer.room, wanted)
            if (amount <= 0) return player.tell("museum_full")
            val next = drawer.take(index, amount)
            if (!museum.transfer(player, next) { transfer.credit(amount) }) return
            museum.refresh(player, block, next, index)
            return playTransferSound(player, block, Sound.BLOCK_BARREL_OPEN)
        }
        val remaining = player.inventory.addItem(sample.item.asQuantity(wanted)).values
        val refused = remaining.sumOf { stack ->
            if (player.world.dropItem(player.location, stack).isValid) 0 else stack.amount
        }
        if (refused > 0) player.tell("take_drop_blocked")
        val moved = wanted - refused
        if (moved == 0) return
        change(block, drawer, drawer.take(index, moved), index)
        playTransferSound(player, block, Sound.BLOCK_BARREL_OPEN)
    }

    private fun depositOrInspect(
        player: Player, block: Block, drawer: Drawer, index: Int, held: ItemStack, personal: Boolean = false,
    ) {
        val slot = drawer.slots[index]
        val tick = Bukkit.getCurrentTick()
        val previous = clicks.remove(player.uniqueId)
        val sample = slot.sample
        val double = !player.isSneaking && previous?.block == block && previous.slot == index && tick - previous.tick in 0..7
        if (double && sample != null && (held.isEmpty || held.isSimilar(sample.item))) {
            depositInventory(player, block, drawer, index, sample, personal)
            return
        }
        if (held.isEmpty) {
            if (sample != null && !player.isSneaking) clicks[player.uniqueId] = Click(block, index, tick)
            return inspect(player, drawer, index)
        }
        val result = drawer.insert(index, held, held.amount)
        if (result == null) {
            player.tell(if (sample != null && !sample.item.isSimilar(held)) "different" else "full")
            return
        }
        if (personal) {
            if (!museum.transfer(player, result.drawer) { debitHand(player, held, result.consumed) }) return
            museum.refresh(player, block, result.drawer, index)
            player.tell("museum_personal")
        } else {
            change(block, drawer, result.drawer, index)
            debitHand(player, held, result.consumed)
        }
        clicks[player.uniqueId] = Click(block, index, tick)
        reportDeposit(player, block, result)
    }

    private fun depositInventory(
        player: Player, block: Block, drawer: Drawer, index: Int, sample: DrawerSample, personal: Boolean,
    ) {
        val contents = player.inventory.storageContents
        val matched = contents.indices.filter { contents[it]?.isSimilar(sample.item) == true }
        val available = matched.sumOf { contents[it]!!.amount }
        if (available == 0) return
        val result = drawer.insert(index, sample.item, available) ?: return player.tell("full")
        fun debit() {
            var remaining = result.consumed
            for (inventorySlot in matched) {
                if (remaining == 0) break
                val item = contents[inventorySlot]!!
                val consumed = minOf(remaining, item.amount)
                player.inventory.setItem(inventorySlot, item.remainder(consumed))
                remaining -= consumed
            }
        }
        if (personal) {
            if (!museum.transfer(player, result.drawer, ::debit)) return
            museum.refresh(player, block, result.drawer, index)
        } else {
            change(block, drawer, result.drawer, index)
            debit()
        }
        reportDeposit(player, block, result)
    }

    private fun upgrade(player: Player, block: Block, drawer: Drawer, held: ItemStack, tool: DrawerItem) {
        val target = tool.capacity
        if (target == null) {
            if (drawer.voidOverflow) return player.tell("void_present")
            change(block, drawer, drawer.copy(voidOverflow = true))
            debitHand(player, held, 1)
            player.tell("void_on")
            return
        }
        if (target <= drawer.capacity) return player.tell("higher")
        change(block, drawer, drawer.copy(capacity = target))
        debitHand(player, held, 1)
        if (drawer.capacity != Capacity.BASE) giveBack(player, items.create(DrawerItem.forCapacity(drawer.capacity)))
        player.tell("expanded", "stacks" to Component.text(drawer.layout.stacksPerSlot * target.multiplier))
    }

    private fun removeUpgrades(player: Player, block: Block, drawer: Drawer) {
        val upgrades = installedUpgrades(drawer)
        if (upgrades.isEmpty()) return
        if (!drawer.canUse(Capacity.BASE)) {
            // Always permit switching off voiding even while the capacity upgrade is needed.
            if (drawer.voidOverflow) {
                change(block, drawer, drawer.copy(voidOverflow = false))
                giveBack(player, items.create(DrawerItem.VOID))
            }
            return player.tell("too_many")
        }
        change(block, drawer, drawer.copy(capacity = Capacity.BASE, voidOverflow = false))
        upgrades.forEach { giveBack(player, it) }
        player.tell("removed")
    }

    private fun installedUpgrades(drawer: Drawer): List<ItemStack> = buildList {
        if (drawer.capacity != Capacity.BASE) add(items.create(DrawerItem.forCapacity(drawer.capacity)))
        if (drawer.voidOverflow) add(items.create(DrawerItem.VOID))
    }

    private fun inspect(player: Player, drawer: Drawer, index: Int) {
        val slot = drawer.slots[index]
        val item = slot.sample?.item
        val flags = Component.empty()
            .append(if (drawer.locked) DrawerText.message("flag_locked") else Component.empty())
            .append(if (drawer.voidOverflow) DrawerText.message("flag_void") else Component.empty())
        player.tell("status",
            "name" to (item?.effectiveName() ?: DrawerText.message("empty")),
            "count" to Component.text(slot.count),
            "limit" to Component.text(drawer.limit(item ?: ItemStack.of(Material.COBBLESTONE))),
            "flags" to flags,
        )
    }

    private fun change(block: Block, previous: Drawer, next: Drawer, index: Int? = null) {
        if (previous === next) return
        store.save(block, next, previous)
        if (index == null) visuals.refresh(block, next) else visuals.refresh(block, next, index)
    }

    private fun reportDeposit(player: Player, block: Block, result: Drawer.Deposit) {
        if (result.consumed > result.discarded) playTransferSound(player, block, Sound.BLOCK_BARREL_CLOSE)
        if (result.discarded > 0) player.tell("discarded", "count" to Component.text(result.discarded))
    }

    private fun playTransferSound(player: Player, block: Block, sound: Sound) {
        player.playSound(block.location.toCenterLocation(), sound, SoundCategory.BLOCKS, 0.55f, 1.15f)
    }

    private fun debitHand(player: Player, held: ItemStack, amount: Int) {
        player.inventory.setItemInMainHand(held.remainder(amount))
    }
}

internal fun ItemStack.remainder(consumed: Int): ItemStack? =
    if (amount == consumed) null else asQuantity(amount - consumed)

internal fun giveBack(player: Player, item: ItemStack) {
    player.inventory.addItem(item).values.forEach { player.world.dropItemNaturally(player.location, it) }
}

internal fun Player.tell(key: String, vararg values: Pair<String, Component>) {
    sendActionBar(DrawerText.message(key, *values))
}
