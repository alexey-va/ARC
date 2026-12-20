package ru.arc.drawers

import io.papermc.paper.event.player.PlayerPickBlockEvent
import io.kotest.assertions.throwables.shouldThrowAny
import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.shouldBe
import net.kyori.adventure.text.Component
import net.kyori.adventure.text.format.TextDecoration
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer
import org.bukkit.GameMode
import org.bukkit.Material
import org.bukkit.NamespacedKey
import org.bukkit.block.BlockFace
import org.bukkit.inventory.ItemStack
import org.bukkit.util.Vector
import ru.arc.paper.testing.MockBukkitTestRuntime

class DrawerTest : FunSpec({
    test("upgrades multiply compartment capacity and protect against downgrade overflow") {
        MockBukkitTestRuntime.open().use {
            val dirt = ItemStack.of(Material.DIRT)
            val drawer = Drawer(DrawerLayout.TWO, Capacity.QUADRUPLE)
            val result = drawer.insert(1, dirt, 6000)!!
            result.drawer.slots[0].count shouldBe 0
            result.drawer.slots[1].count shouldBe 4096
            result.consumed shouldBe 4096
            result.discarded shouldBe 0
            result.drawer.canUse(Capacity.DOUBLE) shouldBe false
            result.drawer.take(1, 3072).canUse(Capacity.BASE) shouldBe true
        }
    }

    test("the lock preserves the full sample even when the last item is removed") {
        MockBukkitTestRuntime.open().use {
            val named = ItemStack.of(Material.DIRT).apply {
                itemMeta = itemMeta.apply { displayName(Component.text("Образец")) }
            }
            val unassigned = Drawer(DrawerLayout.FOUR)
            val locked = unassigned.insert(3, named, 1)!!.drawer.toggleLock().take(3, 1)
            locked.slots[3].sample!!.item.isSimilar(named) shouldBe true
            locked.insert(3, ItemStack.of(Material.DIRT), 1) shouldBe null
            locked.insert(3, named, 2)!!.drawer.slots[3].count shouldBe 2
            locked.toggleLock().slots[3].sample shouldBe null
        }
    }

    test("void upgrade consumes excess only for a matching assigned sample") {
        MockBukkitTestRuntime.open().use {
            val sample = ItemStack.of(Material.COBBLESTONE)
            val empty = Drawer(DrawerLayout.FOUR, voidOverflow = true)
            val first = empty.insert(0, sample, 1024)!!
            first.consumed shouldBe 512
            first.discarded shouldBe 0
            first.drawer.insert(0, ItemStack.of(Material.DIRT), 10) shouldBe null
            val overflow = first.drawer.insert(0, sample, 64)!!
            (overflow.drawer === first.drawer) shouldBe true
            overflow.consumed shouldBe 64
            overflow.discarded shouldBe 64
        }
    }

    test("compact header round-trips quantities and flags while retaining native samples separately") {
        MockBukkitTestRuntime.open().use {
            val sample = ItemStack.of(Material.DIRT)
            val drawer = Drawer(DrawerLayout.FOUR, Capacity.OCTUPLE, locked = true, showCounts = false, voidOverflow = true)
                .insert(3, sample, 4095)!!.drawer
            val header = DrawerHeader.encode(drawer)
            header.size shouldBe 10
            DrawerHeader.decode(header) { drawer.slots[it].sample } shouldBe drawer
            shouldThrowAny { DrawerHeader.decode(header) { null } }
            shouldThrowAny { DrawerHeader.decode(header.copyOf(6)) { drawer.slots[it].sample } }
        }
    }

    test("contents with a small stack size use their own storage limit") {
        MockBukkitTestRuntime.open().use {
            val drawer = Drawer(DrawerLayout.FOUR)
            drawer.limit(ItemStack.of(Material.DIAMOND_SWORD)) shouldBe 8
            drawer.limit(ItemStack.of(Material.ENDER_PEARL)) shouldBe 128
        }
    }

    test("dismantling returns stored contents in legal stacks including custom samples") {
        MockBukkitTestRuntime.open().use {
            val pearls = ItemStack.of(Material.ENDER_PEARL)
            val tool = ItemStack.of(Material.WOODEN_AXE).apply {
                editMeta { it.displayName(Component.text("Образец")) }
            }
            val drawer = Drawer(DrawerLayout.FOUR).insert(1, pearls, 37)!!.drawer.insert(3, tool, 2)!!.drawer
            val stacks = drawer.contentStacks()
            stacks.filter { it.isSimilar(pearls) }.map(ItemStack::getAmount) shouldBe listOf(16, 16, 5)
            stacks.filter { it.isSimilar(tool) }.map(ItemStack::getAmount) shouldBe listOf(1, 1)
            stacks.size shouldBe 5
            drawer.toggleLock().take(1, 37).take(3, 2).contentStacks() shouldBe emptyList()
        }
    }

    test("joining discovers every registered drawer recipe with its tagged result") {
        MockBukkitTestRuntime.open().use { paper ->
            paper.addSimpleWorld("drawer-recipes")
            val plugin = paper.createSimplePlugin("ArcDrawers")
            DrawerItems(plugin).use { items ->
                items.register()
                paper.server.pluginManager.registerEvents(items, plugin)
                val player = paper.addPlayer("DrawerCrafter")
                for (type in DrawerItem.entries) {
                    val key = NamespacedKey(plugin, type.id)
                    player.hasDiscoveredRecipe(key) shouldBe true
                    items.identify(paper.server.getRecipe(key)?.result) shouldBe type
                }
            }
        }
    }

    test("the controller item and help distinguish opening storage from depositing a stack") {
        MockBukkitTestRuntime.open().use { paper ->
            val items = DrawerItems(paper.createSimplePlugin("ArcDrawers"))
            val meta = items.create(DrawerItem.CONTROLLER).itemMeta
            val plain = PlainTextComponentSerializer.plainText()
            val tooltip = listOf(checkNotNull(meta.itemName())) + checkNotNull(meta.lore())
            tooltip.all { it.decoration(TextDecoration.ITALIC) == TextDecoration.State.FALSE } shouldBe true
            tooltip.map(plain::serialize) shouldBe listOf(
                "Контроллер ящиков", "", "Поставьте вплотную к бочке или дисковой стойке.", "",
                "ПКМ по фасаду — открыть общий склад.", "Shift + ПКМ — положить стопку из руки.",
            )
            val help = plain.serialize(DrawerText.message("help"))
            help.contains("ПКМ по фасаду печи — открыть общий склад") shouldBe true
            help.contains("Shift + ПКМ — положить стопку из руки") shouldBe true
        }
    }

    test("middle pick redirects Paper to the exact sample in survival storage") {
        MockBukkitTestRuntime.open().use { paper ->
            val world = paper.addSimpleWorld("drawer-pick")
            val player = paper.addPlayer("DrawerPick")
            val sample = ItemStack.of(Material.STONE).apply {
                itemMeta = itemMeta.apply { displayName(Component.text("Образец")) }
            }
            player.inventory.setItem(0, ItemStack.of(Material.BARREL))
            player.inventory.setItem(1, ItemStack.of(Material.STONE, 32))
            val pick = PlayerPickBlockEvent(player, world.getBlockAt(0, 64, 0), ItemStack.of(Material.BARREL), false, 0, 0)
            pickDrawerItem(pick, sample)
            pick.isCancelled shouldBe true
            player.inventory.getItem(0)?.type shouldBe Material.BARREL

            player.inventory.setItem(10, sample.asQuantity(4))
            val matchingPick = PlayerPickBlockEvent(player, pick.block, ItemStack.of(Material.BARREL), false, 0, 0)
            pickDrawerItem(matchingPick, sample)
            matchingPick.isCancelled shouldBe false
            matchingPick.sourceSlot shouldBe 10
            matchingPick.targetSlot shouldBe 2
            player.inventory.getItem(10)?.amount shouldBe 4
        }
    }

    test("creative middle pick copies one sample and saves the displaced stack") {
        MockBukkitTestRuntime.open().use { paper ->
            val world = paper.addSimpleWorld("drawer-creative")
            val player = paper.addPlayer("DrawerCreative")
            player.gameMode = GameMode.CREATIVE
            val displaced = ItemStack.of(Material.ENDER_PEARL, 7)
            player.inventory.setItem(0, displaced)
            val sample = ItemStack.of(Material.STONE)
            val pick = PlayerPickBlockEvent(player, world.getBlockAt(0, 64, 0), ItemStack.of(Material.BARREL), false, 0, -1)
            pickDrawerItem(pick, sample)
            pick.isCancelled shouldBe true
            player.inventory.heldItemSlot shouldBe 0
            player.inventory.getItem(0) shouldBe sample
            player.inventory.getItem(1) shouldBe displaced
        }
    }

    test("middle pick distinguishes the displayed icon from the panel at an angle on every facing") {
        MockBukkitTestRuntime.open().use { paper ->
            val block = paper.addSimpleWorld("drawer-icon").getBlockAt(8, 64, -3)
            val sample = ItemStack.of(Material.DIAMOND)
            val drawer = Drawer(DrawerLayout.FOUR).insert(1, sample, 1)!!.drawer
            val iconX = drawer.layout.slotCenterX(1).toDouble()
            val iconY = drawer.iconCenterY(1).toDouble()
            for (front in listOf(BlockFace.NORTH, BlockFace.EAST, BlockFace.SOUTH, BlockFace.WEST)) {
                fun hit(x: Double, y: Double) = Vector(
                    block.x + 0.5 + front.modX * 0.5 + front.modZ * x,
                    block.y + y,
                    block.z + 0.5 + front.modZ * 0.5 - front.modX * x,
                )
                val straight = front.direction.multiply(-1)
                val diagonal = straight.clone().add(Vector(front.modZ, 0, -front.modX))
                drawer.itemAtFront(block, front, hit(iconX, iconY), straight) shouldBe sample
                drawer.itemAtFront(block, front, hit(iconX + 0.19, iconY), diagonal) shouldBe sample
                drawer.itemAtFront(block, front, hit(iconX + 0.19, iconY), straight) shouldBe null
                drawer.itemAtFront(block, front, hit(iconX, iconY - 0.19), straight) shouldBe null
                drawer.itemAtFront(block, front, hit(-iconX, iconY), straight) shouldBe null
            }
        }
    }

    test("middle pick of the body selects or creates a drawer of the same layout") {
        MockBukkitTestRuntime.open().use { paper ->
            val world = paper.addSimpleWorld("drawer-body")
            val player = paper.addPlayer("DrawerBody")
            val items = DrawerItems(paper.createSimplePlugin("ArcDrawers"))
            val block = world.getBlockAt(0, 64, 0)
            val type = DrawerItem.FOUR
            val wanted = items.create(type)
            player.inventory.setItem(0, ItemStack.of(Material.BARREL))
            player.inventory.setItem(1, items.create(DrawerItem.ONE))

            val missing = PlayerPickBlockEvent(player, block, ItemStack.of(Material.BARREL), false, 0, 0)
            pickDrawerItem(missing, wanted) { items.identify(it) == type }
            missing.isCancelled shouldBe true
            player.inventory.getItem(2) shouldBe null

            player.inventory.setItem(10, wanted.asQuantity(2).apply {
                editMeta { it.displayName(Component.text("Мой шкаф")) }
            })
            val survival = PlayerPickBlockEvent(player, block, ItemStack.of(Material.BARREL), false, 0, 0)
            pickDrawerItem(survival, wanted) { items.identify(it) == type }
            survival.isCancelled shouldBe false
            survival.sourceSlot shouldBe 10
            survival.targetSlot shouldBe 2

            player.gameMode = GameMode.CREATIVE
            player.inventory.setItem(10, null)
            val creative = PlayerPickBlockEvent(player, block, ItemStack.of(Material.BARREL), false, 0, 0)
            pickDrawerItem(creative, wanted) { items.identify(it) == type }
            creative.isCancelled shouldBe true
            player.inventory.heldItemSlot shouldBe 2
            items.identify(player.inventory.getItem(2)) shouldBe type
            player.inventory.getItem(2)?.amount shouldBe 1
        }
    }
})
