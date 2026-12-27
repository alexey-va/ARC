package ru.arc.backpacks

import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.shouldBe
import net.kyori.adventure.text.Component
import org.bukkit.Material
import org.bukkit.NamespacedKey
import org.bukkit.inventory.ItemStack
import org.bukkit.persistence.PersistentDataType
import ru.arc.paper.testing.MockBukkitTestRuntime

class BackpackTransferTest : FunSpec({
    test("collect tops up matching stacks before taking an empty slot") {
        MockBukkitTestRuntime.open().use {
            val existing = ItemStack(Material.STONE, 62)
            val dirt = ItemStack(Material.DIRT, 64)
            val cargo = arrayOf<ItemStack?>(null, existing, dirt)
            val incoming = ItemStack(Material.STONE, 5)

            BackpackTransfer.collect(cargo, incoming, compact = false) shouldBe 5

            cargo.toList() shouldBe listOf(ItemStack(Material.STONE, 3), ItemStack(Material.STONE, 64), dirt)
            existing.amount shouldBe 62
            incoming.amount shouldBe 5
        }
    }

    test("collect respects a custom stack limit and reports partial intake") {
        MockBukkitTestRuntime.open().use {
            val vanilla = ItemStack(Material.IRON_INGOT, 58)
            val marked = ItemStack(Material.IRON_INGOT, 14).apply {
                editMeta {
                    it.displayName(Component.text("Quest iron"))
                    it.setMaxStackSize(16)
                }
            }
            val cargo = arrayOf<ItemStack?>(vanilla, marked)
            val incoming = marked.asQuantity(5)

            BackpackTransfer.collect(cargo, incoming, compact = true) shouldBe 2
            cargo.toList() shouldBe listOf(vanilla, marked.asQuantity(16))
            BackpackTransfer.collect(cargo, incoming, compact = true) shouldBe 0
            BackpackTransfer.collect(cargo, ItemStack(Material.AIR), compact = true) shouldBe 0
            marked.amount shouldBe 14
            incoming.amount shouldBe 5
        }
    }

    test("compact uses the five reversible recipes and leaves the loose remainder") {
        MockBukkitTestRuntime.open().use {
            val recipes = listOf(
                Material.IRON_INGOT to Material.IRON_BLOCK,
                Material.GOLD_INGOT to Material.GOLD_BLOCK,
                Material.COPPER_INGOT to Material.COPPER_BLOCK,
                Material.DIAMOND to Material.DIAMOND_BLOCK,
                Material.EMERALD to Material.EMERALD_BLOCK,
            )
            for ((ingredient, block) in recipes) {
                val dirt = ItemStack(Material.DIRT, 64)
                val cargo = arrayOf(ItemStack(ingredient, 4), dirt, ItemStack(ingredient, 6), null)

                BackpackTransfer.compact(cargo) shouldBe true
                cargo.toList() shouldBe listOf(ItemStack(ingredient), dirt, ItemStack(block), null)
                BackpackTransfer.compact(cargo) shouldBe false
            }
            val unsupported = arrayOf<ItemStack?>(
                ItemStack(Material.LAPIS_LAZULI, 9), ItemStack(Material.GOLD_NUGGET, 9),
                ItemStack(Material.RAW_IRON, 9), ItemStack(Material.REDSTONE, 9), null,
            )
            val before = unsupported.toList()
            BackpackTransfer.compact(unsupported) shouldBe false
            unsupported.toList() shouldBe before
        }
    }

    test("compact combines scattered vanilla ingredients and fills only ordinary output stacks") {
        MockBukkitTestRuntime.open().use {
            val marked = tagged(Material.DIAMOND, 18)
            val customBlock = named(Material.DIAMOND_BLOCK, 6)
            val existingBlock = ItemStack(Material.DIAMOND_BLOCK, 63)
            val cargo = arrayOf<ItemStack?>(
                marked, ItemStack(Material.DIAMOND, 5), customBlock,
                ItemStack(Material.DIAMOND, 15), existingBlock,
            )

            BackpackTransfer.compact(cargo) shouldBe true
            cargo.toList() shouldBe listOf(
                marked, ItemStack(Material.DIAMOND, 2), customBlock,
                ItemStack(Material.DIAMOND_BLOCK), ItemStack(Material.DIAMOND_BLOCK, 64),
            )
            BackpackTransfer.compact(cargo) shouldBe false
            existingBlock.amount shouldBe 63
            marked.amount shouldBe 18
            customBlock.amount shouldBe 6
        }
    }

    test("compact leaves a blocked recipe intact and revisits it when another recipe frees a slot") {
        MockBukkitTestRuntime.open().use {
            val iron = ItemStack(Material.IRON_INGOT, 10)
            val dirt = ItemStack(Material.DIRT, 64)
            val full = arrayOf<ItemStack?>(iron, dirt)
            BackpackTransfer.compact(full) shouldBe false
            full.toList() shouldBe listOf(iron, dirt)

            val limited = arrayOf<ItemStack?>(ItemStack(Material.IRON_INGOT, 64), ItemStack(Material.IRON_BLOCK, 63), dirt)
            BackpackTransfer.compact(limited) shouldBe true
            limited.toList() shouldBe listOf(ItemStack(Material.IRON_INGOT, 55), ItemStack(Material.IRON_BLOCK, 64), dirt)
            BackpackTransfer.compact(limited) shouldBe false

            val cargo = arrayOf<ItemStack?>(iron, ItemStack(Material.GOLD_INGOT, 9), ItemStack(Material.GOLD_INGOT, 9), dirt)
            BackpackTransfer.compact(cargo) shouldBe true
            cargo.toList() shouldBe listOf(
                ItemStack(Material.IRON_INGOT), ItemStack(Material.GOLD_BLOCK, 2), ItemStack(Material.IRON_BLOCK), dirt,
            )
            BackpackTransfer.compact(cargo) shouldBe false
            iron.amount shouldBe 10
        }
    }

    test("collect can use one slot for both the last ingredient and its packed result") {
        MockBukkitTestRuntime.open().use {
            val full = ItemStack(Material.STONE, 64)
            val cargo = arrayOf<ItemStack?>(ItemStack(Material.IRON_INGOT, 8), full)

            BackpackTransfer.collect(cargo, ItemStack(Material.IRON_INGOT), compact = true) shouldBe 1
            cargo.toList() shouldBe listOf(ItemStack(Material.IRON_BLOCK), full)
        }
    }

    test("collect accepts complete groups that cannot fit as loose items and leaves the rest outside") {
        MockBukkitTestRuntime.open().use {
            val full = ItemStack(Material.STONE, 64)
            val cargo = arrayOf<ItemStack?>(ItemStack(Material.IRON_INGOT, 62), full)
            val incoming = ItemStack(Material.IRON_INGOT, 30)

            BackpackTransfer.collect(cargo, incoming, compact = true) shouldBe 28
            cargo.toList() shouldBe listOf(ItemStack(Material.IRON_BLOCK, 10), full)
            incoming.amount shouldBe 30

            val packed = arrayOf<ItemStack?>(ItemStack(Material.DIAMOND_BLOCK, 63), full)
            BackpackTransfer.collect(packed, ItemStack(Material.DIAMOND, 12), compact = true) shouldBe 9
            packed.toList() shouldBe listOf(ItemStack(Material.DIAMOND_BLOCK, 64), full)
        }
    }

    test("collect retries after compacting frees a slot and keeps cargo intact if nothing fits") {
        MockBukkitTestRuntime.open().use {
            val full = ItemStack(Material.STONE, 64)
            val cargo = arrayOf<ItemStack?>(ItemStack(Material.COPPER_INGOT, 9), ItemStack(Material.COPPER_INGOT, 9), full)
            val incoming = ItemStack(Material.OAK_PLANKS, 4)

            BackpackTransfer.collect(cargo, incoming, compact = true) shouldBe 4
            cargo.toList() shouldBe listOf(ItemStack(Material.COPPER_BLOCK, 2), incoming, full)

            val blocked = arrayOf<ItemStack?>(ItemStack(Material.COPPER_INGOT, 9), full)
            val before = blocked.toList()
            BackpackTransfer.collect(blocked, incoming, compact = true) shouldBe 0
            blocked.toList() shouldBe before
        }
    }

    test("refill draws only matching ordinary blocks and does not change the hand template") {
        MockBukkitTestRuntime.open().use {
            val planks = ItemStack(Material.OAK_PLANKS, 2)
            val named = named(Material.OAK_PLANKS)
            val tagged = tagged(Material.OAK_PLANKS, 6)
            val cargo = arrayOf<ItemStack?>(planks, named, tagged, ItemStack(Material.OAK_PLANKS, 8))
            val hand = ItemStack(Material.OAK_PLANKS, 60)

            BackpackTransfer.refill(cargo, hand) shouldBe 4
            cargo.toList() shouldBe listOf(null, named, tagged, ItemStack(Material.OAK_PLANKS, 6))
            BackpackTransfer.refill(cargo, hand, handAmount = 0) shouldBe 6
            cargo.toList() shouldBe listOf(null, named, tagged, null)
            BackpackTransfer.refill(cargo, hand, handAmount = 64) shouldBe 0
            hand.amount shouldBe 60
            planks.amount shouldBe 2
        }
    }

    test("refill excludes containers, service blocks, custom items and non-blocks") {
        MockBukkitTestRuntime.open().use {
            val disallowed = listOf(
                ItemStack(Material.AIR), ItemStack(Material.DIAMOND), ItemStack(Material.CHEST),
                ItemStack(Material.WAXED_EXPOSED_COPPER_CHEST), ItemStack(Material.BLUE_SHULKER_BOX),
                ItemStack(Material.OAK_SHELF), ItemStack(Material.DECORATED_POT),
                ItemStack(Material.CRAFTER), ItemStack(Material.BARRIER), ItemStack(Material.COMMAND_BLOCK),
                named(Material.STONE), tagged(Material.STONE, 1),
            )
            BackpackTransfer.isBuildingBlock(ItemStack(Material.OAK_STAIRS)) shouldBe true
            for (item in disallowed) {
                BackpackTransfer.isBuildingBlock(item) shouldBe false
                val cargo = arrayOf<ItemStack?>(item)
                BackpackTransfer.refill(cargo, item, handAmount = 0) shouldBe 0
                cargo.single() shouldBe item
            }
        }
    }

    test("unload accepts only items similar to the initial contents even when a matching stack is full") {
        MockBukkitTestRuntime.open().use {
            val marked = named(Material.DIAMOND)
            val other = tagged(Material.DIAMOND, 1)
            val full = marked.asQuantity(4)
            val chest = arrayOf<ItemStack?>(null, full, ItemStack(Material.STONE, 3))
            val cargo = arrayOf<ItemStack?>(
                ItemStack(Material.DIAMOND, 5), other, marked.asQuantity(7), ItemStack(Material.STONE, 4),
                ItemStack(Material.DIRT), ItemStack(Material.AIR),
            )

            BackpackTransfer.unload(cargo, chest, maxStackSize = 4) shouldBe 5
            chest.toList() shouldBe listOf(marked.asQuantity(4), full, ItemStack(Material.STONE, 4))
            cargo.toList() shouldBe listOf(
                ItemStack(Material.DIAMOND, 5), other, marked.asQuantity(3), ItemStack(Material.STONE, 3),
                ItemStack(Material.DIRT), ItemStack(Material.AIR),
            )
            BackpackTransfer.unload(cargo, chest, maxStackSize = 4) shouldBe 0
            full.amount shouldBe 4
        }
    }

    test("unload fills partial stacks first and respects the item stack limit independently of the chest") {
        MockBukkitTestRuntime.open().use {
            val egg = ItemStack(Material.EGG, 15)
            val chest = arrayOf<ItemStack?>(null, egg)
            val cargo = arrayOf<ItemStack?>(ItemStack(Material.EGG, 16))

            BackpackTransfer.unload(cargo, chest, maxStackSize = 64) shouldBe 16
            chest.toList() shouldBe listOf(ItemStack(Material.EGG, 15), ItemStack(Material.EGG, 16))
            cargo.single() shouldBe null
            egg.amount shouldBe 15
        }
    }
})

private fun named(material: Material, amount: Int = 1): ItemStack = ItemStack(material, amount).apply {
    editMeta { it.displayName(Component.text("Custom")) }
}

private fun tagged(material: Material, amount: Int): ItemStack = ItemStack(material, amount).apply {
    editPersistentDataContainer { it.set(NamespacedKey("arc", "transfer_test"), PersistentDataType.BYTE, 1) }
}
