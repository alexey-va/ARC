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
    test("all four pages share the held item, the cursor and the same view across immediate tab switches") {
        MockBukkitTestRuntime.open().use { paper ->
            val clock = TestTaskScheduler()
            Tasks.withScheduler(clock) {
                val player = paper.addPlayer("FourPages")
                val items = BackpackItems { ItemStack(Material.PAPER) }
                val kind = BackpackKind(BackpackDesign.CAT, BackpackTier.SIX)
                val cargo = Array<ItemStack?>(108) { ItemStack(Material.COBBLESTONE, it % 64 + 1) }
                val bag = checkNotNull(items.create(kind, cargo))
                val saves = mutableListOf<Boolean>()
                val jaw = mutableListOf<Boolean>()
                BackpackStorage(paper.createSimplePlugin("PageStorageTest")).use { storage ->
                    fun open() = storage.open(player, TITLE, items.loadout(bag, kind), { true }, { true },
                        onView = { jaw += it }, worn = true) { edit ->
                        edit.write(items, bag)
                        saves += edit.charms
                    }
                    open() shouldBe true
                    val view = player.openInventory
                    val chest = view.topInventory
                    chest.size shouldBe 36
                    fun control(column: Int) {
                        paper.click(view, InventoryAction.PICKUP_ALL, 27 + column).isCancelled shouldBe true
                        (player.openInventory === view) shouldBe true
                    }
                    control(BackpackPanel.PREVIOUS)
                    repeat(4) { page ->
                        chest.contents.take(27) shouldBe cargo.drop(page * 27).take(27)
                        val replacement = ItemStack(Material.DIAMOND, page + 1)
                        player.setItemOnCursor(replacement)
                        paper.click(view, InventoryAction.SWAP_WITH_CURSOR, 26).isCancelled shouldBe false
                        chest.setItem(26, replacement)
                        player.setItemOnCursor(cargo[page * 27 + 26])
                        val cursor = player.itemOnCursor.clone()
                        cargo[page * 27 + 26] = replacement
                        control(BackpackPanel.NEXT)
                        player.itemOnCursor shouldBe cursor
                    }
                    control(BackpackPanel.CHARMS)
                    saves shouldBe listOf(false, false, false, false)
                    val socket = BackpackPanel.charmSlots(chest)[1]
                    val charm = BackpackCharm.STEP.item()
                    player.setItemOnCursor(charm)
                    paper.click(view, InventoryAction.PLACE_ALL, socket).isCancelled shouldBe false
                    chest.setItem(socket, charm)
                    player.setItemOnCursor(null)
                    control(BackpackPanel.CARGO)
                    chest.getItem(26) shouldBe cargo.last()
                    repeat(3) { control(BackpackPanel.PREVIOUS) }
                    chest.contents.take(27) shouldBe cargo.take(27)
                    clock.tick()
                    player.closeInventory()
                    jaw shouldBe listOf(true, false)
                    saves shouldBe listOf(false, false, false, false, true)
                    items.contents(bag, kind).toList() shouldBe cargo.toList()
                    items.charms(bag).map(BackpackCharm::of) shouldBe listOf(null, BackpackCharm.STEP, null)
                    open() shouldBe true
                    val reopened = player.openInventory
                    paper.click(reopened, InventoryAction.PICKUP_ALL, 27 + BackpackPanel.CHARMS)
                    BackpackCharm.of(reopened.topInventory.getItem(socket)) shouldBe BackpackCharm.STEP
                    paper.click(reopened, InventoryAction.PICKUP_ALL, socket).isCancelled shouldBe false
                    reopened.topInventory.clear(socket)
                    player.closeInventory()
                    items.charms(bag).toList() shouldBe listOf(null, null, null)
                    items.contents(bag, kind).toList() shouldBe cargo.toList()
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
                val cargo = arrayOfNulls<ItemStack>(108).apply { repeat(count) { this[it + 27] = heavy } }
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
                    paper.click(view, InventoryAction.PICKUP_ALL, 27 + BackpackPanel.NEXT)
                    paper.click(view, InventoryAction.PICKUP_ALL, 0).isCancelled shouldBe false
                    view.topInventory.clear(0)
                    player.closeInventory()
                    items.contents(pack, kind).count { it != null } shouldBe count - 1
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
                    storage.open(player, TITLE, bag, { true }, { true }, heldSlot = 2) {} shouldBe true
                    val view = player.openInventory
                    val chest = view.topInventory
                    val slots = BackpackPanel.charmSlots(chest)
                    val bottom = chest.size
                    val tab = 9 + BackpackPanel.CHARMS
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
                    paper.click(view, InventoryAction.PICKUP_ALL, 9 + BackpackPanel.CARGO).isCancelled shouldBe true
                    chest.contents.take(9).all { it == null || it.isEmpty } shouldBe true
                    view.setItem(bottom, stone)
                    paper.click(view, InventoryAction.MOVE_TO_OTHER_INVENTORY, bottom, ClickType.SHIFT_LEFT).isCancelled shouldBe false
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
                    view.topInventory.size shouldBe 18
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
