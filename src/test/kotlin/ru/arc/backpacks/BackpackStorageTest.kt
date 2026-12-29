package ru.arc.backpacks

import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.shouldBe
import io.mockk.mockk
import net.kyori.adventure.text.Component
import org.bukkit.GameMode
import org.bukkit.Material
import org.bukkit.NamespacedKey
import org.bukkit.damage.DamageSource
import org.bukkit.entity.Item
import org.bukkit.event.entity.PlayerDeathEvent
import org.bukkit.event.inventory.ClickType
import org.bukkit.event.inventory.InventoryAction
import org.bukkit.event.inventory.InventoryClickEvent
import org.bukkit.event.inventory.InventoryCreativeEvent
import org.bukkit.event.inventory.InventoryDragEvent
import org.bukkit.event.inventory.InventoryType
import org.bukkit.event.player.PlayerDropItemEvent
import org.bukkit.event.player.PlayerQuitEvent
import org.bukkit.event.player.PlayerSwapHandItemsEvent
import org.bukkit.inventory.InventoryView
import org.bukkit.inventory.ItemStack
import org.bukkit.inventory.meta.BundleMeta
import org.bukkit.persistence.PersistentDataType
import ru.arc.core.Tasks
import ru.arc.core.TestTaskScheduler
import ru.arc.paper.testing.MockBukkitTestRuntime

class BackpackStorageTest : FunSpec({
    test("all six tiers preserve every native cell across page boundaries, immediate navigation and reopen") {
        MockBukkitTestRuntime.open().use { paper ->
            val clock = TestTaskScheduler()
            Tasks.withScheduler(clock) {
                val player = paper.addPlayer("Pages")
                val items = BackpackItems { ItemStack(Material.PAPER) }
                BackpackStorage(paper.createSimplePlugin("PageStorageTest")).use { storage ->
                    for (tier in BackpackTier.entries) {
                        val counts = when (tier) {
                            BackpackTier.FIVE -> listOf(45, 36)
                            BackpackTier.SIX -> listOf(45, 45, 18)
                            else -> listOf(tier.size)
                        }
                        val kind = BackpackKind(BackpackDesign.CAT, tier)
                        val cargo = Array<ItemStack?>(tier.size) { ItemStack(Material.COBBLESTONE, it % 64 + 1) }
                        val bag = checkNotNull(items.create(kind, cargo))
                        val jaw = mutableListOf<Boolean>()
                        var saves = 0
                        fun open() = storage.open(player, TITLE, items.loadout(bag, kind), { true }, items::canDeposit,
                            onView = { jaw += it }, worn = true) { edit ->
                            edit.charms shouldBe false
                            edit.write(items, bag)
                            saves++
                        }
                        storage.isOpen(player) shouldBe false
                        open() shouldBe true
                        storage.isOpen(player) shouldBe true
                        val view = player.openInventory
                        val chest = view.topInventory
                        chest.size shouldBe minOf(54, tier.size)
                        fun control(slot: Int) {
                            val cursor = player.itemOnCursor.clone()
                            paper.click(view, InventoryAction.PICKUP_ALL, slot).isCancelled shouldBe true
                            (player.openInventory === view) shouldBe true
                            player.itemOnCursor shouldBe cursor
                        }
                        if (counts.size > 1) control(45)
                        var start = 0
                        counts.forEachIndexed { index, count ->
                            chest.contents.take(count) shouldBe cargo.drop(start).take(count)
                            chest.contents.drop(count).all(BackpackPanel::isControl) shouldBe true
                            val replacement = ItemStack(Material.DIAMOND, index + 1)
                            player.setItemOnCursor(replacement)
                            paper.click(view, InventoryAction.SWAP_WITH_CURSOR, count - 1).isCancelled shouldBe false
                            chest.setItem(count - 1, replacement)
                            player.setItemOnCursor(cargo[start + count - 1])
                            cargo[start + count - 1] = replacement
                            start += count
                            if (counts.size > 1) {
                                control(49)
                                control(53)
                            }
                        }
                        start shouldBe tier.size
                        if (counts.size > 1) {
                            repeat(counts.lastIndex) { control(45) }
                            chest.contents.take(45) shouldBe cargo.take(45)
                        }
                        player.setItemOnCursor(null)
                        player.closeInventory()
                        clock.tick()
                        storage.isOpen(player) shouldBe false
                        jaw shouldBe listOf(true, false)
                        saves shouldBe counts.size
                        items.contents(bag, kind).toList() shouldBe cargo.toList()
                        open() shouldBe true
                        val reopened = player.openInventory
                        for ((index, count) in counts.withIndex()) {
                            reopened.topInventory.contents.take(count) shouldBe cargo.drop(index * 45).take(count)
                            if (index < counts.lastIndex) paper.click(reopened, InventoryAction.PICKUP_ALL, 53)
                        }
                        player.closeInventory()
                        saves shouldBe counts.size
                    }
                }
            }
        }
    }

    test("a short last page blocks every padded cell and preserves the last real slot on shift and drag") {
        MockBukkitTestRuntime.open().use { paper ->
            Tasks.withScheduler(TestTaskScheduler()) {
                val player = paper.addPlayer("Padding")
                val stone = ItemStack(Material.STONE)
                BackpackStorage(paper.createSimplePlugin("PartialPageTest")).use { storage ->
                    for ((size, available) in listOf(81 to 36, 108 to 18)) {
                        var saved: Array<ItemStack?>? = null
                        storage.open(player, TITLE, BackpackLoadout(arrayOfNulls(size)), { true }, { true }) {
                            saved = it.slots
                        } shouldBe true
                        val view = player.openInventory
                        val chest = view.topInventory
                        repeat(if (size == 81) 1 else 2) { paper.click(view, InventoryAction.PICKUP_ALL, 53) }
                        val last = available - 1
                        chest.contents.take(available).all { it == null || it.isEmpty } shouldBe true
                        player.setItemOnCursor(stone)
                        for (slot in available until 54) {
                            BackpackPanel.isControl(chest.getItem(slot)) shouldBe true
                            paper.click(view, InventoryAction.MOVE_TO_OTHER_INVENTORY, slot, ClickType.SHIFT_LEFT).isCancelled shouldBe true
                            paper.click(view, InventoryAction.HOTBAR_SWAP, slot, ClickType.NUMBER_KEY, 0).isCancelled shouldBe true
                            paper.click(view, InventoryAction.DROP_ALL_SLOT, slot, ClickType.CONTROL_DROP).isCancelled shouldBe true
                            paper.callEvent(InventoryDragEvent(view, null, stone, false,
                                mapOf(last to stone, slot to stone))).isCancelled shouldBe true
                        }
                        paper.click(view, InventoryAction.PLACE_ONE, available).isCancelled shouldBe true
                        paper.callEvent(InventoryDragEvent(view, null, stone, false, mapOf(last to stone))).isCancelled shouldBe false
                        player.setItemOnCursor(null)
                        view.setItem(54, stone)
                        paper.click(view, InventoryAction.MOVE_TO_OTHER_INVENTORY, 54, ClickType.SHIFT_LEFT).isCancelled shouldBe false
                        chest.setItem(last, stone)
                        player.closeInventory()
                        val result = checkNotNull(saved)
                        result.size shouldBe size
                        result.last() shouldBe stone
                        result.dropLast(1).all { it == null } shouldBe true
                    }
                }
            }
        }
    }

    test("hidden pages share the byte limit and a refused deposit leaves the bag editable") {
        MockBukkitTestRuntime.open().use { paper ->
            Tasks.withScheduler(TestTaskScheduler()) {
                val player = paper.addPlayer("HeavyCargo")
                val items = BackpackItems { ItemStack(Material.PAPER) }
                val heavy = ItemStack(Material.PAPER).apply {
                    editPersistentDataContainer {
                        it.set(NamespacedKey("arc", "payload"), PersistentDataType.BYTE_ARRAY, kotlin.random.Random(1).nextBytes(7900))
                    }
                }
                items.canDeposit(heavy) shouldBe true
                val count = (BackpackItems.MAX_CONTENT_BYTES - 5 - 108 * 4) / heavy.serializeAsBytes().size
                check(count in 28..81) { "Expected enough native data to fill the hidden pages, got $count stacks" }
                val cargo = arrayOfNulls<ItemStack>(108).apply { repeat(count) { this[107 - it] = heavy } }
                val kind = BackpackKind(BackpackDesign.BEAR, BackpackTier.SIX)
                val pack = checkNotNull(items.create(kind, cargo))
                BackpackStorage(paper.createSimplePlugin("ByteBudgetTest")).use { storage ->
                    storage.open(player, TITLE, BackpackLoadout(cargo), { true }, items::canDeposit) {
                        it.write(items, pack)
                    } shouldBe true
                    val view = player.openInventory
                    player.setItemOnCursor(heavy)
                    paper.click(view, InventoryAction.PLACE_ALL, 0).isCancelled shouldBe true
                    player.itemOnCursor shouldBe heavy
                    view.topInventory.getItem(0) shouldBe null
                    player.setItemOnCursor(null)
                    view.setItem(54, heavy)
                    paper.click(view, InventoryAction.MOVE_TO_OTHER_INVENTORY, 54, ClickType.SHIFT_LEFT).isCancelled shouldBe true
                    paper.callEvent(InventoryDragEvent(view, null, heavy, false, mapOf(0 to heavy))).isCancelled shouldBe true
                    repeat(2) { paper.click(view, InventoryAction.PICKUP_ALL, BackpackPanel.NEXT) }
                    paper.click(view, InventoryAction.PICKUP_ALL, 17).isCancelled shouldBe false
                    view.topInventory.clear(17)
                    player.closeInventory()
                    items.contents(pack, kind).count { it != null } shouldBe count - 1
                }
            }
        }
    }

    test("cargo, charms, modules and filter samples share the grave item budget before a deposit") {
        MockBukkitTestRuntime.open().use { paper ->
            Tasks.withScheduler(TestTaskScheduler()) {
                val player = paper.addPlayer("SharedBudget")
                val items = BackpackItems { ItemStack(Material.PAPER) }
                val kind = BackpackKind(BackpackDesign.BEAR, BackpackTier.SIX)
                fun bulky(item: ItemStack, bytes: Int, seed: Int) = item.apply {
                    editPersistentDataContainer {
                        it.set(NamespacedKey("arc", "payload"), PersistentDataType.BYTE_ARRAY, kotlin.random.Random(seed).nextBytes(bytes))
                    }
                }
                val heavy = bulky(ItemStack(Material.PAPER), 6000, 1)
                val count = (BackpackItems.MAX_CONTENT_BYTES - 5 - kind.tier.size * 4) / heavy.serializeAsBytes().size - 1
                val cargo = arrayOfNulls<ItemStack>(kind.tier.size).apply { repeat(count) { this[lastIndex - it] = heavy } }
                val bag = checkNotNull(items.create(kind, cargo))
                BackpackItems.fitsPayload(bag) shouldBe true
                val charm = bulky(BackpackCharm.FALL.item(), 3500, 2)
                val module = bulky(BackpackModuleType.COLLECTOR.item(), 3500, 3)
                val sample = bulky(ItemStack(Material.PAPER), 7900, 4)
                items.saveCharms(bag, arrayOf(charm, null, null))
                items.saveModules(bag, arrayOf(module, null, null, null))
                items.saveFilter(bag, BackpackFilterMode.ALLOW, arrayOfNulls<ItemStack>(9).apply { this[0] = sample })
                BackpackItems.fitsPayload(bag) shouldBe false

                BackpackStorage(paper.createSimplePlugin("SharedBackpackBudgetTest")).use { storage ->
                    fun open(mode: BackpackView): InventoryView {
                        storage.open(player, TITLE, items.loadout(bag, kind), { true }, items::canDeposit, viewKind = mode) {
                            it.write(items, bag)
                        } shouldBe true
                        return player.openInventory
                    }
                    for ((mode, index, input) in listOf(
                        Triple(BackpackView.CARGO, 0, ItemStack(Material.STONE)),
                        Triple(BackpackView.CHARMS, BackpackPanel.charmSlots[1], BackpackCharm.WATER.item()),
                        Triple(BackpackView.MODULES, BackpackPanel.moduleSlots[1], BackpackModuleType.BUILDER.item()),
                    )) {
                        val view = open(mode)
                        player.setItemOnCursor(input)
                        paper.click(view, InventoryAction.PLACE_ALL, index).isCancelled shouldBe true
                        view.topInventory.getItem(index) shouldBe null
                        player.setItemOnCursor(null)
                        if (mode == BackpackView.CHARMS) {
                            paper.click(view, InventoryAction.PICKUP_ALL, BackpackPanel.charmSlots[0]).isCancelled shouldBe false
                        }
                        player.closeInventory()
                    }

                    val filter = open(BackpackView.MODULES)
                    paper.click(filter, InventoryAction.PICKUP_ALL, BackpackPanel.FILTER)
                    val bottom = filter.topInventory.size
                    filter.setItem(bottom, ItemStack(Material.STONE))
                    paper.click(filter, InventoryAction.PICKUP_ALL, bottom).isCancelled shouldBe true
                    items.samples(bag).count { it != null } shouldBe 1
                    paper.click(filter, InventoryAction.PICKUP_ALL, 0).isCancelled shouldBe true
                    items.samples(bag).all { it == null } shouldBe true
                }
            }
        }
    }

    test("socket filters guard hotbar, offhand, shift click, drag, duplicates and the last empty cell") {
        MockBukkitTestRuntime.open().use { paper ->
            Tasks.withScheduler(TestTaskScheduler()) {
                val player = paper.addPlayer("Sockets")
                val stone = ItemStack(Material.STONE)
                val first = BackpackCharm.STEP.item()
                val second = BackpackCharm.WATER.item()
                val bag = BackpackLoadout(arrayOfNulls(9), arrayOf(first, null, null))
                BackpackStorage(paper.createSimplePlugin("SocketStorageTest")).use { storage ->
                    var saved: BackpackEdit? = null
                    storage.open(player, TITLE, bag, { true }, { true }, heldSlot = 2, viewKind = BackpackView.CHARMS) {
                        saved = it
                    } shouldBe true
                    val view = player.openInventory
                    val chest = view.topInventory
                    val slots = BackpackPanel.charmSlots
                    val bottom = chest.size
                    val tab = BackpackPanel.RECIPES
                    paper.click(view, InventoryAction.MOVE_TO_OTHER_INVENTORY, tab, ClickType.SHIFT_LEFT).isCancelled shouldBe true
                    paper.click(view, InventoryAction.HOTBAR_SWAP, tab, ClickType.NUMBER_KEY, 1).isCancelled shouldBe true
                    paper.click(view, InventoryAction.DROP_ALL_SLOT, tab, ClickType.CONTROL_DROP).isCancelled shouldBe true
                    paper.callEvent(InventoryDragEvent(view, null, stone, false, mapOf(tab to stone))).isCancelled shouldBe true
                    paper.click(view, InventoryAction.PICKUP_ALL, tab).isCancelled shouldBe true
                    chest.getItem(slots[0]) shouldBe first
                    player.setItemOnCursor(stone)
                    paper.click(view, InventoryAction.PLACE_ONE, slots[1], ClickType.RIGHT).isCancelled shouldBe true
                    player.setItemOnCursor(first)
                    paper.click(view, InventoryAction.PLACE_ALL, slots[1]).isCancelled shouldBe true
                    player.setItemOnCursor(second)
                    paper.click(view, InventoryAction.SWAP_WITH_CURSOR, slots[0]).isCancelled shouldBe false
                    player.inventory.setItem(1, stone)
                    player.inventory.setItem(2, second)
                    player.inventory.setItem(3, second)
                    for (n in listOf(1, 2, 3)) {
                        paper.click(view, InventoryAction.HOTBAR_SWAP, slots[1], ClickType.NUMBER_KEY, n).isCancelled shouldBe (n != 3)
                    }
                    player.inventory.setItemInOffHand(first)
                    paper.click(view, InventoryAction.HOTBAR_SWAP, slots[2], ClickType.SWAP_OFFHAND).isCancelled shouldBe true
                    for (stack in listOf(stone, first, second)) {
                        view.setItem(bottom, stack)
                        paper.click(view, InventoryAction.MOVE_TO_OTHER_INVENTORY, bottom, ClickType.SHIFT_LEFT).isCancelled shouldBe (stack != second)
                    }
                    paper.callEvent(InventoryDragEvent(view, null, first, false, mapOf(slots[2] to first))).isCancelled shouldBe true
                    paper.callEvent(InventoryDragEvent(view, null, second, false, mapOf(slots[2] to second))).isCancelled shouldBe false
                    paper.callEvent(InventoryDragEvent(view, null, second, false,
                        mapOf(slots[1] to second, slots[2] to second))).isCancelled shouldBe true
                    chest.setItem(slots[1], BackpackCharm.FALL.item())
                    chest.setItem(slots[2], BackpackCharm.SNEAK.item())
                    paper.click(view, InventoryAction.MOVE_TO_OTHER_INVENTORY, bottom, ClickType.SHIFT_RIGHT).isCancelled shouldBe true
                    paper.click(view, InventoryAction.MOVE_TO_OTHER_INVENTORY, slots[0], ClickType.SHIFT_RIGHT).isCancelled shouldBe false
                    player.closeInventory()
                    checkNotNull(saved).charms shouldBe true
                    checkNotNull(saved).slots.map(BackpackCharm::of) shouldBe
                        listOf(BackpackCharm.STEP, BackpackCharm.FALL, BackpackCharm.SNEAK)
                }
            }
        }
    }

    test("every module fits every free socket once and switching to the filter flushes the pending edit") {
        MockBukkitTestRuntime.open().use { paper ->
            val clock = TestTaskScheduler()
            Tasks.withScheduler(clock) {
                val player = paper.addPlayer("Modules")
                val items = BackpackItems { ItemStack(Material.PAPER) }
                val kind = BackpackKind(BackpackDesign.BEAR, BackpackTier.SIX)
                val cargo = arrayOfNulls<ItemStack>(108).apply { this[107] = ItemStack(Material.IRON_INGOT, 34) }
                val bag = checkNotNull(items.create(kind, cargo))
                items.saveCharms(bag, arrayOf(null, BackpackCharm.WATER.item(), null))
                val modules = BackpackModuleType.entries.reversed().map { it.item() }
                val slots = BackpackPanel.moduleSlots
                BackpackStorage(paper.createSimplePlugin("ModulesStorageTest")).use { storage ->
                    var writes = 0
                    fun open() = storage.open(player, TITLE, items.loadout(bag, kind), { true }, items::canDeposit,
                        viewKind = BackpackView.MODULES) {
                        it.charms shouldBe false
                        it.write(items, bag)
                        writes++
                    }
                    open() shouldBe true
                    val view = player.openInventory
                    val chest = view.topInventory
                    chest.size shouldBe 27
                    for (invalid in listOf(BackpackCharm.FALL.item(), ItemStack(Material.STONE), chest.getItem(20)!!)) {
                        player.setItemOnCursor(invalid)
                        paper.click(view, InventoryAction.PLACE_ALL, slots[0]).isCancelled shouldBe true
                    }
                    for ((i, module) in modules.withIndex()) {
                        for (slot in slots.drop(i)) {
                            player.setItemOnCursor(module)
                            paper.click(view, InventoryAction.PLACE_ALL, slot).isCancelled shouldBe false
                        }
                        player.setItemOnCursor(null)
                        view.setItem(27, module)
                        paper.click(view, InventoryAction.MOVE_TO_OTHER_INVENTORY, 27, ClickType.SHIFT_LEFT).isCancelled shouldBe false
                        chest.setItem(slots[i], module)
                        paper.click(view, InventoryAction.MOVE_TO_OTHER_INVENTORY, 27, ClickType.SHIFT_LEFT).isCancelled shouldBe true
                        val other = slots[(i + 1) % slots.size]
                        paper.callEvent(InventoryDragEvent(view, null, module, false, mapOf(other to module))).isCancelled shouldBe true
                        player.inventory.setItem(1, module)
                        paper.click(view, InventoryAction.HOTBAR_SWAP, other, ClickType.NUMBER_KEY, 1).isCancelled shouldBe true
                        player.inventory.setItemInOffHand(module)
                        paper.click(view, InventoryAction.HOTBAR_SWAP, other, ClickType.SWAP_OFFHAND).isCancelled shouldBe true
                    }
                    writes shouldBe 0
                    paper.click(view, InventoryAction.PICKUP_ALL, BackpackPanel.FILTER).isCancelled shouldBe true
                    (player.openInventory === view) shouldBe true
                    writes shouldBe 1
                    clock.tick()
                    chest.contents.all(BackpackPanel::isControl) shouldBe true
                    items.modules(bag).toList() shouldBe modules
                    paper.click(view, InventoryAction.PICKUP_ALL, BackpackPanel.BACK).isCancelled shouldBe true
                    slots.map(chest::getItem) shouldBe modules
                    player.closeInventory()
                    writes shouldBe 1
                    open() shouldBe true
                    val reopened = player.openInventory
                    slots.map(reopened.topInventory::getItem) shouldBe modules
                    paper.click(reopened, InventoryAction.MOVE_TO_OTHER_INVENTORY, slots[3], ClickType.SHIFT_RIGHT).isCancelled shouldBe false
                    reopened.topInventory.clear(slots[3])
                    player.closeInventory()
                    items.modules(bag).toList() shouldBe modules.take(3) + listOf(null)
                    items.contents(bag, kind).toList() shouldBe cargo.toList()
                    items.charms(bag).map(BackpackCharm::of) shouldBe listOf(null, BackpackCharm.WATER, null)
                }
            }
        }
    }

    test("a recipe click saves the previous socket edit once and Back reads current contents in a new chest") {
        MockBukkitTestRuntime.open().use { paper ->
            val clock = TestTaskScheduler()
            Tasks.withScheduler(clock) {
                val player = paper.addPlayer("PackReader")
                val items = BackpackItems { ItemStack(Material.PAPER) }
                val kind = BackpackKind(BackpackDesign.BEAR, BackpackTier.ONE)
                val bag = checkNotNull(items.create(kind, arrayOfNulls<ItemStack>(9).apply { this[0] = ItemStack(Material.APPLE, 8) }))
                val visits = mutableListOf<String>()
                lateinit var back: () -> Unit
                val storage = BackpackStorage(paper.createSimplePlugin("PackGuideTest")) { viewer, section, callback ->
                    viewer shouldBe player
                    viewer.itemOnCursor.isEmpty shouldBe true
                    visits += section
                    back = callback
                }
                storage.use {
                    var writes = 0
                    fun open(viewKind: BackpackView) {
                        storage.open(player, TITLE, items.loadout(bag, kind), { true }, items::canDeposit,
                            viewKind = viewKind, returnFromGuide = { open(viewKind) }) { edit ->
                            edit.write(items, bag)
                            writes++
                        } shouldBe true
                    }
                    val before = player.inventory.contents.map { it?.clone() }
                    open(BackpackView.CHARMS)
                    val first = player.openInventory
                    val socket = BackpackPanel.charmSlots.first()
                    val charm = BackpackCharm.STEP.item()
                    player.setItemOnCursor(charm)
                    paper.click(first, InventoryAction.PLACE_ALL, socket).isCancelled shouldBe false
                    first.topInventory.setItem(socket, charm)
                    player.setItemOnCursor(null)
                    repeat(2) {
                        paper.click(first, InventoryAction.PICKUP_ALL, BackpackPanel.guideSlots.first()).isCancelled shouldBe true
                    }
                    visits shouldBe emptyList()
                    writes shouldBe 0
                    clock.tick()
                    storage.isOpen(player) shouldBe false
                    visits shouldBe listOf(BackpackCharm.STEP.key.key)
                    writes shouldBe 1
                    items.charms(bag).toList() shouldBe listOf(charm, null, null)
                    val extra = BackpackCharm.WATER.item()
                    items.saveCharms(bag, arrayOf(charm, null, extra))
                    back()
                    val current = player.openInventory
                    (current === first) shouldBe false
                    BackpackPanel.charmSlots.map(current.topInventory::getItem) shouldBe listOf(charm, null, extra)
                    paper.click(first, InventoryAction.PICKUP_ALL, BackpackPanel.RECIPES).isCancelled shouldBe true
                    clock.tick()
                    visits.size shouldBe 1
                    for (viewKind in listOf(BackpackView.CHARMS, BackpackView.MODULES)) {
                        open(viewKind)
                        repeat(3) {
                            val old = player.openInventory
                            paper.click(old, InventoryAction.PICKUP_ALL, BackpackPanel.RECIPES).isCancelled shouldBe true
                            clock.tick()
                            visits.last() shouldBe if (viewKind == BackpackView.CHARMS) "backpack-charms" else "backpack-modules"
                            storage.isOpen(player) shouldBe false
                            back()
                            storage.isOpen(player) shouldBe true
                            (player.openInventory === old) shouldBe false
                        }
                    }
                    visits.size shouldBe 7
                    writes shouldBe 1
                    items.contents(bag, kind)[0] shouldBe ItemStack(Material.APPLE, 8)
                    items.charms(bag).toList() shouldBe listOf(charm, null, extra)
                    items.modules(bag).all { it == null } shouldBe true
                    player.inventory.contents.toList() shouldBe before
                    player.itemOnCursor.isEmpty shouldBe true
                }
            }
        }
    }

    test("guide clicks cannot move icons, close a busy cursor, reopen a replaced view or overtake the filter") {
        MockBukkitTestRuntime.open().use { paper ->
            val clock = TestTaskScheduler()
            Tasks.withScheduler(clock) {
                val player = paper.addPlayer("PackGuard")
                val held = ItemStack(Material.DIAMOND, 3)
                var allowed = true
                val visits = mutableListOf<String>()
                var returns = 0
                lateinit var back: () -> Unit
                val storage = BackpackStorage(paper.createSimplePlugin("PackGuideGuardTest")) { _, section, callback ->
                    visits += section
                    back = callback
                }
                storage.use {
                    fun open(): InventoryView {
                        storage.open(player, TITLE, BackpackLoadout(arrayOfNulls(9)), { allowed }, { true },
                            viewKind = BackpackView.MODULES, returnFromGuide = { returns++ }) {
                            error("A guide must not write the backpack")
                        } shouldBe true
                        return player.openInventory
                    }
                    val view = open()
                    val slot = BackpackPanel.guideSlots.last()
                    fun read(viewer: InventoryView) {
                        paper.click(viewer, InventoryAction.PICKUP_ALL, slot).isCancelled shouldBe true
                    }
                    paper.click(view, InventoryAction.PICKUP_HALF, slot, ClickType.RIGHT).isCancelled shouldBe true
                    paper.click(view, InventoryAction.MOVE_TO_OTHER_INVENTORY, slot, ClickType.SHIFT_LEFT).isCancelled shouldBe true
                    paper.click(view, InventoryAction.HOTBAR_SWAP, slot, ClickType.NUMBER_KEY, 1).isCancelled shouldBe true
                    paper.click(view, InventoryAction.DROP_ALL_SLOT, slot, ClickType.CONTROL_DROP).isCancelled shouldBe true
                    paper.callEvent(InventoryDragEvent(view, null, held, false, mapOf(slot to held))).isCancelled shouldBe true
                    player.setItemOnCursor(held)
                    paper.click(view, InventoryAction.SWAP_WITH_CURSOR, slot).isCancelled shouldBe true
                    clock.tick()
                    player.itemOnCursor shouldBe held
                    player.setItemOnCursor(null)
                    read(view)
                    player.setItemOnCursor(held)
                    clock.tick()
                    player.itemOnCursor shouldBe held
                    player.setItemOnCursor(null)
                    read(view)
                    allowed = false
                    clock.tick()
                    allowed = true
                    read(view)
                    paper.click(view, InventoryAction.PICKUP_ALL, BackpackPanel.FILTER).isCancelled shouldBe true
                    paper.click(view, InventoryAction.PICKUP_ALL, BackpackPanel.BACK).isCancelled shouldBe true
                    clock.tick()
                    (player.openInventory === view) shouldBe true
                    read(view)
                    val replacement = open()
                    clock.tick()
                    (player.openInventory === replacement) shouldBe true
                    visits shouldBe emptyList()
                    read(replacement)
                    clock.tick()
                    visits shouldBe listOf(BackpackModuleType.UNLOADER.key.key)
                    val other = open()
                    back()
                    returns shouldBe 0
                    (player.openInventory === other) shouldBe true
                    read(other)
                }
                clock.tick()
                back()
                returns shouldBe 0
                visits.size shouldBe 1
            }
        }
    }

    test("a filter edits nine virtual samples and three modes without taking, granting or depositing any item") {
        MockBukkitTestRuntime.open().use { paper ->
            val clock = TestTaskScheduler()
            Tasks.withScheduler(clock) {
                val player = paper.addPlayer("Samples")
                val items = BackpackItems { ItemStack(Material.PAPER) }
                val kind = BackpackKind(BackpackDesign.BEAR, BackpackTier.ONE)
                val bag = checkNotNull(items.create(kind))
                val stacks = listOf(Material.STONE, Material.DIRT, Material.COBBLESTONE, Material.APPLE, Material.IRON_INGOT,
                    Material.GOLD_INGOT, Material.DIAMOND, Material.EMERALD, Material.REDSTONE, Material.COAL)
                    .mapIndexed { index, type -> ItemStack(type, index + 2) }
                BackpackStorage(paper.createSimplePlugin("SamplesStorageTest")).use { storage ->
                    var writes = 0
                    fun open() = storage.open(player, TITLE, items.loadout(bag, kind), { true }, items::canDeposit,
                        viewKind = BackpackView.MODULES) {
                        it.write(items, bag)
                        writes++
                    }
                    open() shouldBe true
                    val view = player.openInventory
                    val chest = view.topInventory
                    fun select(slot: Int) {
                        paper.click(view, InventoryAction.PICKUP_ALL, slot).isCancelled shouldBe true
                        (player.openInventory === view) shouldBe true
                    }
                    select(BackpackPanel.FILTER)
                    storage.isOpen(player) shouldBe true
                    val bottom = chest.size
                    for (invalid in listOf(bag, ItemStack(Material.SHULKER_BOX), chest.getItem(0)!!)) {
                        view.setItem(bottom, invalid)
                        select(bottom)
                    }
                    writes shouldBe 0
                    stacks.forEachIndexed { index, item -> view.setItem(bottom + index, item) }
                    val before = player.inventory.contents.map { it?.clone() }
                    for (index in stacks.indices) select(bottom + index)
                    writes shouldBe 9
                    select(bottom)
                    writes shouldBe 9
                    items.samples(bag).map { it?.type } shouldBe stacks.take(9).map { it.type }
                    items.samples(bag).all { it?.amount == 1 && !BackpackPanel.isControl(it) } shouldBe true
                    val ghost = checkNotNull(chest.getItem(0))
                    ghost.type shouldBe Material.PAPER
                    ghost.itemMeta.itemModel shouldBe Material.STONE.key
                    chest.contents.all(BackpackPanel::isControl) shouldBe true
                    for (slot in listOf(0, bottom)) {
                        paper.click(view, InventoryAction.MOVE_TO_OTHER_INVENTORY, slot, ClickType.SHIFT_LEFT).isCancelled shouldBe true
                        paper.click(view, InventoryAction.HOTBAR_SWAP, slot, ClickType.NUMBER_KEY, 1).isCancelled shouldBe true
                        paper.click(view, InventoryAction.HOTBAR_SWAP, slot, ClickType.SWAP_OFFHAND).isCancelled shouldBe true
                        paper.click(view, InventoryAction.COLLECT_TO_CURSOR, slot, ClickType.DOUBLE_CLICK).isCancelled shouldBe true
                        paper.click(view, InventoryAction.DROP_ALL_SLOT, slot, ClickType.CONTROL_DROP).isCancelled shouldBe true
                        paper.click(view, InventoryAction.CLONE_STACK, slot, ClickType.MIDDLE).isCancelled shouldBe true
                        paper.click(view, InventoryAction.PICKUP_ALL_INTO_BUNDLE, slot, ClickType.RIGHT).isCancelled shouldBe true
                        paper.callEvent(InventoryDragEvent(view, null, stacks[0], false, mapOf(slot to stacks[0]))).isCancelled shouldBe true
                    }
                    paper.callEvent(InventoryCreativeEvent(view, InventoryType.SlotType.CONTAINER, 0, ghost)).isCancelled shouldBe true
                    writes shouldBe 9
                    select(4)
                    items.samples(bag)[4] shouldBe null
                    select(bottom + 9)
                    items.samples(bag)[4]?.type shouldBe Material.COAL
                    for ((slot, mode) in BackpackPanel.modes) {
                        select(slot)
                        items.filterMode(bag) shouldBe mode
                        val current = writes
                        select(slot)
                        writes shouldBe current
                    }
                    val finalWrites = writes
                    player.inventory.contents.toList() shouldBe before
                    player.itemOnCursor.isEmpty shouldBe true
                    player.closeInventory()
                    clock.tick()
                    writes shouldBe finalWrites
                    player.inventory.contents.toList() shouldBe before
                    player.itemOnCursor.isEmpty shouldBe true
                    storage.isOpen(player) shouldBe false
                    items.contents(bag, kind).all { it == null } shouldBe true
                    items.modules(bag).all { it == null } shouldBe true
                    open() shouldBe true
                    val reopened = player.openInventory
                    paper.click(reopened, InventoryAction.PICKUP_ALL, BackpackPanel.FILTER)
                    reopened.topInventory.getItem(4)?.itemMeta?.itemModel shouldBe Material.COAL.key
                    items.filterMode(bag) shouldBe BackpackFilterMode.MATCH_CONTENTS
                    paper.click(view, InventoryAction.PICKUP_ALL, 4).isCancelled shouldBe true
                    writes shouldBe finalWrites
                }
            }
        }
    }

    test("jaw follows accepted views once and closes even without inventory edits") {
        MockBukkitTestRuntime.open().use { paper ->
            Tasks.withScheduler(TestTaskScheduler()) {
                val player = paper.addPlayer("Mimic")
                val changes = mutableListOf<Boolean>()
                BackpackStorage(paper.createSimplePlugin("MimicTest")).use { storage ->
                    fun open(allowed: Boolean) = storage.open(
                        player, TITLE, BackpackLoadout(arrayOfNulls(9)), { allowed }, { true }, onView = { changes += it },
                    ) { error("Unchanged inventory must not be rewritten") }
                    open(false) shouldBe false
                    changes shouldBe emptyList()
                    open(true) shouldBe true
                    changes shouldBe listOf(true)
                    player.closeInventory()
                    storage.close(player)
                    changes shouldBe listOf(true, false)
                    open(true) shouldBe true
                }
                changes shouldBe listOf(true, false, true, false)
            }
        }
    }

    test("checks only incoming stacks and leaves allowed clicks and drag to Paper") {
        MockBukkitTestRuntime.open().use { paper ->
            Tasks.withScheduler(TestTaskScheduler()) {
                val player = paper.addPlayer("Backpacker")
                val ordinary = ItemStack(Material.STONE, 4)
                val restricted = ItemStack(Material.SHULKER_BOX)
                BackpackStorage(paper.createSimplePlugin("BackpackStorageTest")).use { storage ->
                    storage.open(player, TITLE, BackpackLoadout(arrayOfNulls(9)), { true }, {
                        it.type == Material.STONE ||
                            (it.itemMeta as? BundleMeta)?.items?.all { content -> content.type == Material.STONE } == true
                    }) {} shouldBe true
                    val view = player.openInventory
                    val bottom = view.topInventory.size
                    view.topInventory.type shouldBe InventoryType.CHEST
                    view.topInventory.size shouldBe 9
                    view.topInventory.contents.take(9).all { it == null || it.isEmpty } shouldBe true

                    player.setItemOnCursor(ordinary)
                    paper.click(view, InventoryAction.PLACE_ONE, kind = ClickType.RIGHT).isCancelled shouldBe false
                    player.itemOnCursor shouldBe ordinary
                    view.topInventory.contents.take(9).all { it == null || it.isEmpty } shouldBe true

                    player.setItemOnCursor(restricted)
                    paper.click(view, InventoryAction.SWAP_WITH_CURSOR).isCancelled shouldBe true
                    (player.nextActionBar() != null) shouldBe true
                    paper.click(view, InventoryAction.PLACE_ALL, rawSlot = bottom).isCancelled shouldBe false
                    paper.click(view, InventoryAction.COLLECT_TO_CURSOR, bottom, ClickType.DOUBLE_CLICK).isCancelled shouldBe false

                    view.setItem(bottom, restricted)
                    paper.click(view, InventoryAction.MOVE_TO_OTHER_INVENTORY, bottom, ClickType.SHIFT_LEFT).isCancelled shouldBe true
                    view.setItem(bottom, ordinary)
                    paper.click(view, InventoryAction.MOVE_TO_OTHER_INVENTORY, bottom, ClickType.SHIFT_RIGHT).isCancelled shouldBe false
                    paper.click(view, InventoryAction.MOVE_TO_OTHER_INVENTORY, kind = ClickType.SHIFT_LEFT).isCancelled shouldBe false

                    player.inventory.setItem(2, restricted)
                    paper.click(view, InventoryAction.HOTBAR_SWAP, kind = ClickType.NUMBER_KEY, button = 2).isCancelled shouldBe true
                    paper.click(view, InventoryAction.HOTBAR_SWAP, kind = ClickType.NUMBER_KEY, button = 3).isCancelled shouldBe false
                    player.inventory.setItemInOffHand(restricted)
                    paper.click(view, InventoryAction.HOTBAR_SWAP, kind = ClickType.SWAP_OFFHAND).isCancelled shouldBe true
                    paper.click(view, InventoryAction.HOTBAR_SWAP, bottom, ClickType.SWAP_OFFHAND).isCancelled shouldBe false

                    paper.callEvent(InventoryDragEvent(view, null, restricted, false, mapOf(0 to restricted))).isCancelled shouldBe true
                    paper.callEvent(InventoryDragEvent(view, null, ordinary, false, mapOf(0 to ordinary, bottom to ordinary))).isCancelled shouldBe false
                    paper.callEvent(InventoryDragEvent(view, null, restricted, false, mapOf(bottom to restricted))).isCancelled shouldBe false

                    val bundle = ItemStack(Material.BUNDLE).apply {
                        editMeta(BundleMeta::class.java) { it.setItems(listOf(ordinary)) }
                    }
                    player.setItemOnCursor(bundle)
                    paper.click(view, InventoryAction.PLACE_FROM_BUNDLE, kind = ClickType.RIGHT).isCancelled shouldBe false
                    player.setItemOnCursor(bundle.clone().apply {
                        editMeta(BundleMeta::class.java) { it.setItems(listOf(ordinary, ItemStack(Material.DIRT))) }
                    })
                    paper.click(view, InventoryAction.PLACE_FROM_BUNDLE, kind = ClickType.RIGHT).isCancelled shouldBe true
                    player.setItemOnCursor(bundle)
                    paper.click(view, InventoryAction.PLACE_ALL).isCancelled shouldBe false
                    paper.click(view, InventoryAction.PLACE_ALL_INTO_BUNDLE).isCancelled shouldBe true
                    paper.click(view, InventoryAction.PICKUP_ALL_INTO_BUNDLE).isCancelled shouldBe false
                    view.topInventory.setItem(0, bundle)
                    player.setItemOnCursor(ordinary)
                    paper.click(view, InventoryAction.PLACE_ALL_INTO_BUNDLE).isCancelled shouldBe false
                    player.setItemOnCursor(restricted)
                    paper.click(view, InventoryAction.PLACE_ALL_INTO_BUNDLE).isCancelled shouldBe true
                    view.topInventory.clear(0)

                    paper.click(view, InventoryAction.UNKNOWN, kind = ClickType.UNKNOWN).isCancelled shouldBe true
                    paper.callEvent(InventoryCreativeEvent(view, InventoryType.SlotType.CONTAINER, 0, ordinary)).isCancelled shouldBe true
                    view.topInventory.contents.take(9).all { it == null || it.isEmpty } shouldBe true
                    (player.openInventory === view) shouldBe true
                }
            }
        }
    }

    test("saves the committed chest once per tick and flushes before close, death or quit") {
        MockBukkitTestRuntime.open().use { paper ->
            val scheduler = TestTaskScheduler()
            Tasks.withScheduler(scheduler) {
                val player = paper.addPlayer("Backpacker")
                val saved = mutableListOf<ItemStack?>()
                val stone = ItemStack(Material.STONE)
                val iron = ItemStack(Material.IRON_INGOT)
                val diamond = ItemStack(Material.DIAMOND)
                BackpackStorage(paper.createSimplePlugin("BackpackStorageTest")).use { storage ->
                    fun open() = storage.open(player, TITLE, BackpackLoadout(arrayOfNulls(9)), { true }, { true }) { saved += it.slots[0] }
                    open() shouldBe true
                    val firstView = player.openInventory
                    player.setItemOnCursor(stone)
                    paper.click(firstView, InventoryAction.PLACE_ALL).isCancelled shouldBe false
                    // This is the committed chest state that Paper supplies after the click event.
                    firstView.topInventory.setItem(0, stone)
                    paper.click(firstView, InventoryAction.PICKUP_ALL).isCancelled shouldBe false
                    firstView.topInventory.setItem(0, iron)
                    saved shouldBe emptyList()
                    scheduler.pendingCount() shouldBe 1
                    scheduler.tick()
                    saved shouldBe listOf(iron)

                    paper.click(firstView, InventoryAction.COLLECT_TO_CURSOR, firstView.topInventory.size, ClickType.DOUBLE_CLICK)
                    firstView.topInventory.clear(0)
                    player.closeInventory()
                    saved shouldBe listOf(iron, null)
                    open() shouldBe true
                    val secondView = player.openInventory
                    paper.click(firstView, InventoryAction.PICKUP_ALL).isCancelled shouldBe true
                    scheduler.tick()
                    saved shouldBe listOf(iron, null)

                    paper.click(secondView, InventoryAction.PLACE_ALL)
                    secondView.topInventory.setItem(0, stone)
                    paper.callEvent(PlayerDeathEvent(player, mockk<DamageSource>(), mutableListOf(), 0, Component.empty(), false))
                    saved shouldBe listOf(iron, null, stone)

                    paper.click(secondView, InventoryAction.SWAP_WITH_CURSOR)
                    secondView.topInventory.setItem(0, diamond)
                    paper.callEvent(PlayerQuitEvent(player, Component.empty()))
                    saved shouldBe listOf(iron, null, stone, diamond)
                    scheduler.tick()
                    saved shouldBe listOf(iron, null, stone, diamond)
                }
            }
        }
    }

    test("only the bound player can use a view and locking it still preserves committed contents") {
        MockBukkitTestRuntime.open().use { paper ->
            Tasks.withScheduler(TestTaskScheduler()) {
                val player = paper.addPlayer("Backpacker")
                val outsider = paper.addPlayer("Outsider")
                val stone = ItemStack(Material.STONE)
                var unlocked = true
                var saved: ItemStack? = null
                BackpackStorage(paper.createSimplePlugin("BackpackStorageTest")).use { storage ->
                    fun open() = storage.open(player, TITLE, BackpackLoadout(arrayOfNulls(9)), { unlocked }, { true }) { saved = it.slots[0] }
                    open() shouldBe true
                    val view = player.openInventory
                    outsider.openInventory(view.topInventory)
                    (outsider.openInventory.topInventory === view.topInventory) shouldBe false
                    view.topInventory.setItem(0, stone)

                    unlocked = false
                    paper.click(view, InventoryAction.PICKUP_ALL).isCancelled shouldBe true
                    paper.callEvent(InventoryDragEvent(view, null, stone, false, mapOf(0 to stone))).isCancelled shouldBe true
                    storage.close(player)
                    saved shouldBe stone
                    player.openInventory(view.topInventory)
                    (player.openInventory.topInventory === view.topInventory) shouldBe false
                    open() shouldBe false

                    unlocked = true
                    for (mode in GameMode.entries) {
                        player.gameMode = mode
                        open() shouldBe true
                        storage.close(player)
                    }
                    player.gameMode = GameMode.SURVIVAL
                    player.health = 0.0
                    player.isDead shouldBe true
                    open() shouldBe false
                }
            }
        }
    }

    test("a held backpack cannot move while its chest is open and other storage slots work normally") {
        MockBukkitTestRuntime.open().use { paper ->
            Tasks.withScheduler(TestTaskScheduler()) {
                val player = paper.addPlayer("Backpacker")
                val heldSlot = 2
                val items = BackpackItems { ItemStack(Material.PAPER) }
                val kind = BackpackKind(BackpackDesign.BEAR, BackpackTier.ONE)
                val bag = checkNotNull(items.create(kind))
                val stone = ItemStack(Material.STONE, 3)
                player.inventory.heldItemSlot = heldSlot
                player.inventory.setItem(heldSlot, bag)

                BackpackStorage(paper.createSimplePlugin("HeldBackpackStorageTest")).use { storage ->
                    storage.open(player, TITLE, BackpackLoadout(arrayOfNulls(9)), { true }, { true }, heldSlot = heldSlot) {
                        it.write(items, checkNotNull(player.inventory.getItem(heldSlot)))
                    } shouldBe true
                    val view = player.openInventory
                    val rawHeldSlot = (view.topInventory.size until view.countSlots()).single { view.convertSlot(it) == heldSlot }
                    paper.click(view, InventoryAction.PICKUP_ALL, rawHeldSlot).isCancelled shouldBe true
                    paper.click(view, InventoryAction.MOVE_TO_OTHER_INVENTORY, rawHeldSlot, ClickType.SHIFT_LEFT).isCancelled shouldBe true
                    paper.click(view, InventoryAction.DROP_ALL_SLOT, rawHeldSlot, ClickType.CONTROL_DROP).isCancelled shouldBe true
                    paper.click(view, InventoryAction.HOTBAR_SWAP, kind = ClickType.NUMBER_KEY, button = heldSlot).isCancelled shouldBe true
                    paper.click(view, InventoryAction.HOTBAR_SWAP, kind = ClickType.NUMBER_KEY, button = heldSlot + 1).isCancelled shouldBe false
                    paper.callEvent(InventoryDragEvent(view, null, stone, false, mapOf(rawHeldSlot to stone))).isCancelled shouldBe true
                    paper.callEvent(PlayerSwapHandItemsEvent(player, ItemStack.empty(), bag)).isCancelled shouldBe true
                    paper.callEvent(PlayerDropItemEvent(player, mockk<Item>())).isCancelled shouldBe false
                    player.inventory.setItem(heldSlot, null)
                    paper.callEvent(PlayerDropItemEvent(player, mockk<Item>())).isCancelled shouldBe true
                    player.inventory.setItem(heldSlot, bag)

                    player.setItemOnCursor(stone)
                    paper.click(view, InventoryAction.PLACE_ALL).isCancelled shouldBe false
                    view.topInventory.setItem(0, stone)
                    player.closeInventory()
                    items.contents(checkNotNull(player.inventory.getItem(heldSlot)), kind)[0] shouldBe stone
                }
            }
        }
    }
})

private val TITLE = Component.text("Рюкзак")

private fun MockBukkitTestRuntime.click(
    view: InventoryView,
    action: InventoryAction,
    rawSlot: Int = 0,
    kind: ClickType = ClickType.LEFT,
    button: Int = -1,
): InventoryClickEvent = callEvent(InventoryClickEvent(view, InventoryType.SlotType.CONTAINER, rawSlot, kind, action, button))
