package ru.arc.backpacks

import io.kotest.assertions.throwables.shouldThrow
import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.shouldBe
import io.mockk.every
import io.mockk.spyk
import net.kyori.adventure.text.Component
import org.bukkit.Material
import org.bukkit.inventory.ItemStack
import ru.arc.paper.testing.MockBukkitTestRuntime

class BackpackUpgradeTest : FunSpec({
    test("legacy cargo, socket items and the last slot of each page survive upgrades and wardrobe changes") {
        MockBukkitTestRuntime.open().use {
            val items = BackpackItems { ItemStack(Material.PAPER) }
            BackpackTier.entries.map { it.size } shouldBe listOf(9, 18, 27, 54, 81, 108)
            var kind = BackpackKind(BackpackDesign.BEAR, BackpackTier.THREE)
            val cargo = arrayOfNulls<ItemStack>(108)
            cargo[26] = ItemStack(Material.DIAMOND, 12)
            var bag = checkNotNull(items.create(kind, cargo.copyOf(27)))
            items.charms(bag).toList() shouldBe listOf(null, null, null)
            val charm = BackpackCharm.FALL.item()
            items.saveCharms(bag, arrayOf(charm, null, null))
            for ((leather, iron) in listOf(32 to 16, 48 to 24, 64 to 32)) {
                val next = checkNotNull(kind.tier.next())
                BackpackUpgrade.consume(arrayOf(ItemStack(Material.LEATHER, leather), ItemStack(Material.IRON_INGOT, iron - 1)), next) shouldBe null
                val paid = BackpackUpgrade.consume(arrayOf(ItemStack(Material.LEATHER, leather - 1), ItemStack(Material.LEATHER),
                    ItemStack(Material.IRON_INGOT, iron)), next)
                paid?.toList() shouldBe listOf(null, null, null)
                kind = kind.copy(tier = next)
                bag = checkNotNull(items.remodel(bag, kind))
                items.contents(bag, kind).toList() shouldBe cargo.take(next.size)
                cargo[next.size - 1] = ItemStack(Material.EMERALD, next.ordinal)
                items.saveContents(bag, cargo.copyOf(next.size))
                BackpackCharm.of(items.charms(bag)[0]) shouldBe BackpackCharm.FALL
            }
            kind.tier.next() shouldBe null
            val swapped = checkNotNull(items.redesignWorn(BackpackSlots(worn = bag), BackpackDesign.CAT, null, null)?.worn)
            items.contents(swapped, kind.copy(design = BackpackDesign.CAT)).toList() shouldBe cargo.toList()
            BackpackCharm.of(items.charms(swapped)[0]) shouldBe BackpackCharm.FALL
            shouldThrow<IllegalArgumentException> { items.remodel(bag, kind.copy(tier = BackpackTier.ONE)) }
            shouldThrow<IllegalArgumentException> { items.saveCharms(bag, arrayOf(charm, null, charm)) }
            shouldThrow<IllegalArgumentException> { items.saveCharms(bag, arrayOf(null, ItemStack(Material.FEATHER), null)) }
            BackpackCharm.of(items.charms(bag)[0]) shouldBe BackpackCharm.FALL
        }
    }

    test("upgrading consumes only the exact vanilla ingredients and keeps the original array intact") {
        MockBukkitTestRuntime.open().use {
            val marked = ItemStack(Material.LEATHER, 64).apply {
                editMeta { meta -> meta.displayName(Component.text("Чужой квестовый предмет")) }
            }
            val leather = ItemStack(Material.LEATHER, 10)
            val iron = ItemStack(Material.IRON_INGOT, 4)
            val contents = arrayOf(marked, leather, iron, null)
            val after = checkNotNull(BackpackUpgrade.consume(contents, BackpackTier.TWO))
            after.toList() shouldBe listOf(marked, ItemStack(Material.LEATHER, 2), null, null)
            contents.toList() shouldBe listOf(marked, ItemStack(Material.LEATHER, 10), iron, null)
            BackpackUpgrade.consume(contents, BackpackTier.THREE) shouldBe null
            BackpackUpgrade.consume(arrayOf(leather, null), BackpackTier.TWO) shouldBe null
            leather.amount shouldBe 10
        }
    }

    test("ItemsAdder designs stay distinct from functional backpacks and capacity is independent of model") {
        MockBukkitTestRuntime.open().use {
            val items = BackpackItems { ItemStack(Material.PAPER) }
            BackpackDesign.entries.forEach { design ->
                items.kind(items.model(design)) shouldBe null
                for (tier in BackpackTier.entries) {
                    val kind = BackpackKind(design, tier)
                    val stack = checkNotNull(items.create(kind))
                    items.kind(stack) shouldBe kind
                    stack.maxStackSize shouldBe 1
                    items.contents(stack, kind).size shouldBe tier.size
                }
            }
        }
    }

    test("only shulker boxes are excluded by item type") {
        MockBukkitTestRuntime.open().use {
            val items = BackpackItems { ItemStack(Material.PAPER) }
            val nested = checkNotNull(items.create(BackpackKind(BackpackDesign.BEAR, BackpackTier.ONE)))
            val ordinary = listOf(ItemStack(Material.CHEST), ItemStack(Material.BARREL), ItemStack(Material.BUNDLE), nested)
            for (stack in ordinary) {
                val serializable = spyk(stack)
                every { serializable.serializeAsBytes() } returns byteArrayOf(1)
                items.canDeposit(serializable) shouldBe true
            }
            items.canDeposit(ItemStack(Material.SHULKER_BOX)) shouldBe false
            items.canDeposit(ItemStack(Material.BLUE_SHULKER_BOX)) shouldBe false
        }
    }
})
