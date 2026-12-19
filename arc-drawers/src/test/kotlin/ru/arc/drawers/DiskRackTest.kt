package ru.arc.drawers

import io.kotest.assertions.throwables.shouldThrowAny
import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldContain
import io.papermc.paper.event.block.BlockPreDispenseEvent
import net.kyori.adventure.text.Component
import net.kyori.adventure.text.format.TextDecoration
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer
import org.bukkit.Material
import org.bukkit.NamespacedKey
import org.bukkit.block.Block
import org.bukkit.block.BlockFace
import org.bukkit.block.Dropper
import org.bukkit.event.block.BlockBreakEvent
import org.bukkit.event.block.BlockPlaceEvent
import org.bukkit.event.inventory.ClickType
import org.bukkit.event.inventory.InventoryAction
import org.bukkit.event.inventory.InventoryClickEvent
import org.bukkit.event.inventory.InventoryMoveItemEvent
import org.bukkit.event.inventory.InventoryType
import org.bukkit.inventory.EquipmentSlot
import org.bukkit.inventory.ItemStack
import org.bukkit.persistence.PersistentDataType
import ru.arc.paper.testing.failOnUnsupportedMockBukkitOperation

class DiskRackTest : FunSpec({
    test("a disk holds sixteen cells of sixty-four stacks and never decodes as a barrel") {
        withWarehouse {
            val disks = store.disks
            val blank = DrawerItems(plugin).create(DrawerItem.DISK)
            val disk = disks.read(blank)
            disk.drawer.slots.size shouldBe 16
            disk.drawer.limit(stone) shouldBe 4096
            disk.drawer.limit(ItemStack.of(Material.ENDER_PEARL)) shouldBe 1024
            disk.drawer.limit(ItemStack.of(Material.DIAMOND_SWORD)) shouldBe 64
            val next = disk.drawer.insert(15, stone, 4097)!!
            next.consumed shouldBe 4096
            next.discarded shouldBe 0
            shouldThrowAny { DrawerHeader.decode(DrawerHeader.encode(next.drawer)) { next.drawer.slots[it].sample } }
            val saved = disks.updated(disk, next.drawer, 15)!!.item
            val restored = disks.read(saved)
            restored.drawer.slots[15].count shouldBe 4096
            restored.drawer.slots[15].sample!!.item shouldBe stone
            val tooltip = saved.itemMeta.lore()!!
            tooltip.all { it.decoration(TextDecoration.ITALIC) == TextDecoration.State.FALSE } shouldBe true
            val text = tooltip.joinToString("\n") { PlainTextComponentSerializer.plainText().serialize(it) }
            text shouldContain "1/16"
            text shouldContain "4096"
            val emptied = disks.updated(restored, restored.drawer.take(15, 4096), 15)!!.item
            disks.read(emptied).drawer shouldBe disk.drawer
            emptied.itemMeta.lore() shouldBe blank.itemMeta.lore()
            emptied.persistentDataContainer.keys shouldBe blank.persistentDataContainer.keys
            val corrupt = saved.clone().apply { editMeta { it.persistentDataContainer.remove(NamespacedKey(plugin, "disk_sample_15")) } }
            shouldThrowAny { disks.read(corrupt) }
            shouldThrowAny { disks.read(ItemStack.of(DrawerItem.DISK.material)) }
            shouldThrowAny { disks.read(blank.clone().apply { editMeta {
                it.persistentDataContainer.set(NamespacedKey(plugin, "disk_header"), PersistentDataType.BYTE_ARRAY,
                    DrawerHeader.encode(Drawer(DrawerLayout.ONE)))
            } }) }
        }
    }

    test("two disks share a network with barrels and travel between racks with their custom items") {
        withWarehouse {
            failOnUnsupportedMockBukkitOperation {
                val rack = installRack()
                val inventory = store.disks.rack(rack)!!.inventory
                inventory.size shouldBe 9
                controllers.overview(controller) shouldBe ControllerOverview(setOf(rack), 0, 0, 1, 0)
                val disk = DrawerItems(plugin).create(DrawerItem.DISK)
                inventory.setItem(0, disk.clone())
                inventory.setItem(8, disk.clone())
                controllers.rackChanged(rack)
                controllers.overview(controller) shouldBe ControllerOverview(setOf(rack), 32, 0, 1, 2)
                val named = stone.clone().apply { editMeta { it.customName(Component.text("Сланец")) } }
                val barrel = put(2, Drawer(DrawerLayout.ONE).insert(0, stone, 22)!!.drawer)
                val other = barrel.getRelative(BlockFace.EAST).apply { type = Material.BLAST_FURNACE }
                store.setController(other, true)
                controllers.stock(other) { true }!!.single().count shouldBe 22
                val count = 16 * 4096 + 17
                controllers.insert(controller, named, count, { true }, assign = true).stored shouldBe count
                controllers.overview(controller) shouldBe ControllerOverview(setOf(rack, barrel), 33, 18, 1, 2)
                controllers.stock(other) { true }!!.associate { it.item to it.count } shouldBe mapOf(stone to 22, named to count)
                val removed = inventory.getItem(0)!!.clone()
                inventory.clear(0)
                controllers.rackChanged(rack)
                stock() shouldBe mapOf(stone to 22, named to 17)
                val destination = installRack(BlockFace.NORTH)
                store.disks.rack(destination)!!.inventory.setItem(3, removed)
                controllers.rackChanged(destination)
                controllers.close()
                stock() shouldBe mapOf(stone to 22, named to count)
                denied += destination
                storage.take(player, controller, named, single = false)
                stock() shouldBe mapOf(stone to 22)
                player.inventory.getItem(0) shouldBe named.asQuantity(17)
                denied.clear()
                stock()[named] shouldBe 65536
                storage.take(player, controller, named, single = false)
                stock()[named] shouldBe 65472
                player.inventory.getItem(0) shouldBe named.asQuantity(64)
                player.inventory.getItem(1) shouldBe named.asQuantity(17)
                controllers.insert(controller, stone, 1).stored shouldBe 1
                store.find(barrel)!!.drawer!!.slots.single().count shouldBe 23
            }
        }
    }

    test("unmounted, swapped or inaccessible disks never pay a stale click or accept recursive deposits") {
        withWarehouse {
            failOnUnsupportedMockBukkitOperation {
                val rack = installRack()
                val inventory = store.disks.rack(rack)!!.inventory
                val blank = DrawerItems(plugin).create(DrawerItem.DISK)
                inventory.setItem(0, blank)
                val deposit = { item: ItemStack -> controllers.insert(controller, item, 1, { true }, assign = true).stored }
                deposit(blank) shouldBe 0
                deposit(stone) shouldBe 1
                val saved = inventory.getItem(0)!!.clone()
                inventory.setItem(0, blank)
                storage.take(player, controller, stone, single = false)
                player.inventory.contains(Material.STONE) shouldBe false
                stock() shouldBe emptyMap()
                denied += rack
                player.inventory.setItem(9, stone)
                storage.deposit(player, controller, 9, single = false)
                player.inventory.getItem(9) shouldBe stone
                inventory.getItem(0) shouldBe blank
                denied.clear()
                inventory.setItem(0, saved)
                controllers.rackChanged(rack)
                stock() shouldBe mapOf(stone to 1)
                inventory.clear(0)
                controllers.rackChanged(rack)
                stock() shouldBe emptyMap()
                deposit(stone) shouldBe 0
            }
        }
    }

    test("native rack accepts only disks and protects them from hoppers, redstone and breaking") {
        withWarehouse {
            failOnUnsupportedMockBukkitOperation {
                val items = DrawerItems(plugin)
                val disk = items.create(DrawerItem.DISK)
                val gameplay = DiskRackGameplay(store.disks, items, controllers, DrawerPlacement(plugin, items)) { _, block ->
                    block !in denied
                }
                plugin.server.pluginManager.registerEvents(gameplay, plugin)
                controllers.overview(controller)!!.drawers shouldBe emptySet()
                val rack = controller.getRelative(BlockFace.EAST)
                val replaced = rack.state
                rack.type = Material.DROPPER
                fun place(canBuild: Boolean) = paper.callEvent(BlockPlaceEvent(
                    rack, replaced, controller, items.create(DrawerItem.RACK), player, canBuild, EquipmentSlot.HAND,
                ))
                place(false)
                store.disks.rack(rack) shouldBe null
                place(true).isCancelled shouldBe false
                controllers.overview(controller)!!.racks shouldBe 1
                val inventory = store.disks.rack(rack)!!.inventory
                // MockBukkit returns the world spawn for every non-entity inventory location.
                val top = object : org.mockbukkit.mockbukkit.inventory.DropperInventoryMock(rack.state as Dropper) {
                    override fun getLocation() = rack.location
                }
                val view = player.openInventory(top)!!
                fun click(item: ItemStack) = run {
                    view.setCursor(item)
                    paper.callEvent(InventoryClickEvent(view, InventoryType.SlotType.CONTAINER, 0,
                        ClickType.LEFT, InventoryAction.PLACE_ALL)).isCancelled
                }
                click(stone) shouldBe true
                click(ItemStack.of(disk.type)) shouldBe true
                val badMarker = disk.clone().apply { editMeta {
                    it.persistentDataContainer.set(NamespacedKey(plugin, "item"), PersistentDataType.BYTE, 1)
                } }
                click(badMarker) shouldBe true
                items.identify(badMarker) shouldBe null
                inventory.setItem(1, badMarker)
                click(disk) shouldBe false
                denied += rack
                click(disk) shouldBe true
                denied.clear()
                view.setCursor(ItemStack.empty())
                inventory.setItem(0, disk)
                controllers.overview(controller) shouldBe ControllerOverview(setOf(rack), 16, 0, 1, 1)
                paper.callEvent(BlockPreDispenseEvent(rack, disk, 0)).isCancelled shouldBe true
                paper.callEvent(InventoryMoveItemEvent(top, disk, player.inventory, true)).isCancelled shouldBe true
                paper.callEvent(InventoryMoveItemEvent(player.inventory, stone, top, true)).isCancelled shouldBe true
                paper.callEvent(BlockBreakEvent(rack, player)).isCancelled shouldBe true
                val ordinary = controller.getRelative(BlockFace.WEST).apply { type = Material.DROPPER }
                paper.callEvent(BlockPreDispenseEvent(ordinary, stone, 0)).isCancelled shouldBe false
                store.disks.rack(ordinary) shouldBe null
            }
        }
    }
})

private fun Warehouse.installRack(face: BlockFace = BlockFace.EAST): Block {
    val block = controller.getRelative(face).apply { type = Material.DROPPER }
    store.disks.mark(block.state as Dropper) shouldBe true
    controllers.rackChanged(block)
    return block
}
