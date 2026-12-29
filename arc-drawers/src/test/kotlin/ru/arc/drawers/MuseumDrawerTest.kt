package ru.arc.drawers

import io.kotest.assertions.throwables.shouldThrowAny
import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.shouldBe
import net.kyori.adventure.text.Component
import org.bukkit.GameMode
import org.bukkit.Material
import org.bukkit.NamespacedKey
import org.bukkit.block.BlockFace
import org.bukkit.block.data.type.Barrel
import org.bukkit.inventory.ItemStack
import org.bukkit.persistence.PersistentDataType
import ru.arc.paper.testing.MockBukkitTestRuntime
import ru.arc.paper.testing.failOnUnsupportedMockBukkitOperation

class MuseumDrawerTest : FunSpec({
    test("installation claims only air at the museum and recognises the marked south-facing barrel again") {
        MockBukkitTestRuntime.open().use { paper ->
            failOnUnsupportedMockBukkitOperation {
                val museum = paper.addSimpleWorld("rc_origin_spawn")
                val other = paper.addSimpleWorld("vanilla")
                val point = museum.getBlockAt(-9, 72, -60).apply { type = Material.AIR }
                val side = point.getRelative(BlockFace.EAST).apply { type = Material.AIR }
                val remote = other.getBlockAt(-9, 72, -60).apply { type = Material.AIR }
                MuseumDrawer.install(point, "survival") shouldBe false
                point.type shouldBe Material.AIR
                MuseumDrawer.install(side, "spawn") shouldBe false
                MuseumDrawer.install(remote, "spawn") shouldBe false
                side.type shouldBe Material.AIR
                remote.type shouldBe Material.AIR
                point.type = Material.ORANGE_CARPET
                MuseumDrawer.install(point, "spawn") shouldBe false
                point.type shouldBe Material.ORANGE_CARPET
                point.type = Material.BARREL
                MuseumDrawer.install(point, "spawn") shouldBe false
                MuseumDrawer.owns(point) shouldBe false
                point.type = Material.AIR
                MuseumDrawer.install(point, "spawn") shouldBe true
                MuseumDrawer.install(point, "spawn") shouldBe true
                MuseumDrawer.owns(point) shouldBe true
                (point.blockData as Barrel).facing shouldBe BlockFace.SOUTH
                val store = DrawerStore(paper.createSimplePlugin("ArcDrawers"))
                store.find(point) shouldBe null
                store.positions(point.chunk) shouldBe emptyList()
            }
        }
    }

    test("an empty exhibit is illustrated but the examples are neither stock nor locked samples") {
        MockBukkitTestRuntime.open().use { paper ->
            paper.addPlayer("Visitor")
            val blank = MuseumStorage.read(null)
            val shown = MuseumStorage.facade(blank)
            shown.slots.map { it.sample!!.item.type } shouldBe listOf(
                Material.DIAMOND, Material.EMERALD, Material.GOLD_INGOT, Material.IRON_INGOT,
            )
            shown.contentStacks() shouldBe emptyList()
            shouldThrowAny { MuseumStorage.encode(shown) }
            MuseumStorage.read(null) shouldBe blank
            blank.slots.forEachIndexed { index, slot ->
                slot shouldBe DrawerSlot()
                shouldThrowAny { blank.take(index, 1) }
                blank.insert(index, ItemStack.of(Material.DIRT), 1)!!.consumed shouldBe 1
            }
        }
    }

    test("four real slots remain private across subsequent reads, Creative switches and final withdrawals") {
        MockBukkitTestRuntime.open().use { paper ->
            val visitor = paper.addPlayer("Owner")
            val other = paper.addPlayer("Neighbour")
            val snapshots = mutableMapOf<java.util.UUID, String>()
            fun save(owner: org.bukkit.entity.Player, drawer: Drawer) {
                snapshots[owner.uniqueId] = requireNotNull(MuseumStorage.encode(drawer))
            }
            fun read(owner: org.bukkit.entity.Player) = MuseumStorage.read(snapshots[owner.uniqueId])
            val tagged = ItemStack.of(Material.DIRT).apply { editMeta { it.displayName(Component.text("Образец")) } }
            visitor.gameMode = GameMode.CREATIVE
            var stock = read(visitor)
            for (index in 0..3) {
                val addition = stock.insert(index, tagged, index + 1)!!
                save(visitor, addition.drawer)
                stock = read(visitor)
            }
            visitor.gameMode = GameMode.SURVIVAL
            read(visitor).slots.map { it.count } shouldBe listOf(1, 2, 3, 4)
            read(other).contentStacks() shouldBe emptyList()
            stock.insert(2, ItemStack.of(Material.DIRT), 2) shouldBe null
            val independent = read(other).insert(2, ItemStack.of(Material.DIAMOND), 8)!!
            save(other, independent.drawer)
            for (index in 0..3) {
                val before = read(visitor)
                before.slots[index].sample!!.item.isSimilar(tagged) shouldBe true
                save(visitor, before.take(index, index + 1))
            }
            snapshots.containsKey(visitor.uniqueId) shouldBe true
            read(visitor) shouldBe Drawer(DrawerLayout.FOUR)
            read(other).contentStacks() shouldBe listOf(ItemStack.of(Material.DIAMOND, 8))
        }
    }

    test("unknown stored formats and oversized samples cannot replace existing stock") {
        MockBukkitTestRuntime.open().use { paper ->
            paper.addPlayer("Visitor")
            val initial = Drawer(DrawerLayout.FOUR).insert(1, ItemStack.of(Material.COAL), 3)!!.drawer
            val stored = requireNotNull(MuseumStorage.encode(initial))
            val oversized = ItemStack.of(Material.STONE).apply {
                editMeta { it.persistentDataContainer.set(NamespacedKey("test", "noise"),
                    PersistentDataType.BYTE_ARRAY, kotlin.random.Random(42).nextBytes(16384)) }
            }
            MuseumStorage.encode(initial.insert(2, oversized, 1)!!.drawer) shouldBe null
            MuseumStorage.read(stored).contentStacks() shouldBe listOf(ItemStack.of(Material.COAL, 3))
            for (bad in listOf("future", "", stored.dropLast(1), "$stored:", "A".repeat(22001), "AQ==::::")) {
                shouldThrowAny { MuseumStorage.read(bad) }
            }
            shouldThrowAny { MuseumStorage.encode(initial.copy(locked = true)) }
            shouldThrowAny { MuseumStorage.encode(initial.copy(capacity = Capacity.DOUBLE)) }
            shouldThrowAny { MuseumStorage.encode(initial.copy(layout = DrawerLayout.ONE)) }
            shouldThrowAny { MuseumStorage.encode(initial.copy(showCounts = false)) }
            shouldThrowAny { MuseumStorage.encode(initial.copy(voidOverflow = true)) }
        }
    }

    test("full inventory cannot spill personal stock and partial room only credits a matching stack") {
        MockBukkitTestRuntime.open().use { paper ->
            val player = paper.addPlayer("Visitor")
            val inventory = player.inventory
            for (i in 0..35) inventory.setItem(i, ItemStack.of(Material.STONE, 64))
            val item = ItemStack.of(Material.GOLD_INGOT)
            DrawerWithdrawal(inventory, item).room shouldBe 0
            inventory.setItem(20, item.asQuantity(60))
            val transfer = DrawerWithdrawal(inventory, item)
            transfer.room shouldBe 4
            transfer.credit(4)
            inventory.getItem(20) shouldBe item.asQuantity(64)
            inventory.getItem(0) shouldBe ItemStack.of(Material.STONE, 64)
            DrawerWithdrawal(inventory, item).room shouldBe 0
        }
    }
})
