package ru.arc.meteor

import io.kotest.assertions.throwables.shouldThrow
import io.kotest.core.spec.style.StringSpec
import io.kotest.matchers.shouldBe
import io.mockk.every
import io.mockk.mockk
import org.bukkit.Material
import org.bukkit.inventory.ItemStack
import org.bukkit.inventory.PlayerInventory
import ru.arc.paper.testing.MockBukkitTestRuntime
import kotlin.random.Random

class MeteorLootTest : StringSpec({
    "the three exclusive bands have their advertised weights" {
        (0..99).map(MeteorType::fromRoll).groupingBy { it }.eachCount() shouldBe
            mapOf(MeteorType.EMBER to 50, MeteorType.FROST to 35, MeteorType.VOID to 15)
        shouldThrow<IllegalArgumentException> { MeteorType.fromRoll(100) }
        shouldThrow<IllegalArgumentException> { MeteorType.fromRoll(-1) }
    }

    "each case has two weapons, three supplies, its own box and one independent bonus" {
        MockBukkitTestRuntime.open().use {
            for (type in MeteorType.entries) {
                val expected = when (type) {
                    MeteorType.EMBER -> listOf(Material.DIAMOND_PICKAXE, Material.BOW, Material.NETHERITE_SCRAP,
                        Material.BLAZE_ROD, Material.GOLDEN_APPLE, Material.NETHERITE_UPGRADE_SMITHING_TEMPLATE)
                    MeteorType.FROST -> listOf(Material.DIAMOND_BOOTS, Material.TRIDENT, Material.DIAMOND,
                        Material.BLUE_ICE, Material.WIND_CHARGE, Material.ENCHANTED_GOLDEN_APPLE)
                    MeteorType.VOID -> listOf(Material.DIAMOND_SWORD, Material.CROSSBOW, Material.SHULKER_SHELL,
                        Material.ENDER_PEARL, Material.TOTEM_OF_UNDYING, Material.ELYTRA)
                }
                val amounts = when (type) {
                    MeteorType.EMBER -> listOf(1..2, 6..10, 3..5)
                    MeteorType.FROST -> listOf(6..10, 16..24, 12..20)
                    MeteorType.VOID -> listOf(2..4, 8..16, 1..1)
                }
                val box = ItemStack(Material.AMETHYST_SHARD)
                val gear = mutableSetOf<Material>()
                var rare = 0
                repeat(100) { roll ->
                    val random = object : Random() {
                        override fun nextBits(bitCount: Int) = error("Unexpected draw")
                        override fun nextBoolean() = roll % 2 == 0
                        override fun nextInt(from: Int, until: Int) = if (roll % 2 == 0) from else until - 1
                        override fun nextInt(until: Int): Int {
                            until shouldBe 100
                            return roll
                        }
                    }
                    val tier = if (type == MeteorType.EMBER) "enchanted" else "master"
                    val items = MeteorLoot.roll(type, random, { id ->
                        id shouldBe "ae_lootbox_$tier"
                        box
                    }, { "ae_$tier" }).items
                    items[2] shouldBe box
                    gear += items.first().type
                    (items.first().enchantments.size >= 2) shouldBe true
                    items.first().itemMeta.hasDisplayName() shouldBe true
                    val supplies = listOf(items[1], items[3], items[4])
                    supplies.map { it.type } shouldBe expected.slice(2..4)
                    supplies.map { it.amount } shouldBe amounts.map { if (roll % 2 == 0) it.first else it.last }
                    items.size shouldBe if (roll < type.bonusChance) 6 else 5
                    if (items.size == 6) {
                        items.last().type shouldBe expected.last()
                        rare++
                    }
                }
                gear shouldBe expected.take(2).toSet()
                rare shouldBe when (type) {
                    MeteorType.EMBER -> 12
                    MeteorType.FROST -> 15
                    MeteorType.VOID -> 10
                }
            }
        }
    }

    "reject invalid reward keys, quantities, air and missing presets before starting" {
        MockBukkitTestRuntime.open().use {
            for (box in listOf(null, ItemStack(Material.AIR), ItemStack(Material.BOOK, 2))) {
                shouldThrow<IllegalStateException> {
                    MeteorLoot.roll(MeteorType.FROST, box = { box }, readKey = { "ae_master" })
                }
            }
            shouldThrow<IllegalStateException> {
                MeteorLoot.roll(MeteorType.VOID, box = { ItemStack(Material.BOOK) }, readKey = { "ae_enchanted" })
            }
        }
    }

    "storage merges stacks without partial payout, changing the draw or touching equipment" {
        MockBukkitTestRuntime.open().use { paper ->
            val inventory = paper.addPlayer("Looter").inventory
            val loot = MeteorLoot.roll(MeteorType.EMBER, Random(215), { ItemStack(Material.AMETHYST_SHARD) }, { "ae_enchanted" })
            val copy = loot.items.map { it.clone() }
            val slots = Array<ItemStack?>(36) { ItemStack(Material.COBBLESTONE, 64) }
            val rods = loot.items[3]
            slots[0] = ItemStack(rods.type, 64 - rods.amount)
            for (i in 1 until loot.items.size - 1) slots[i] = null
            inventory.storageContents = slots
            inventory.setItemInOffHand(ItemStack(Material.SHIELD))
            val before = inventory.storageContents.toList()
            loot.giveTo(inventory) shouldBe false
            inventory.storageContents.toList() shouldBe before
            inventory.clear(loot.items.size - 1)
            loot.giveTo(inventory) shouldBe true
            inventory.getItem(0)?.amount shouldBe 64
            inventory.itemInOffHand.type shouldBe Material.SHIELD
            inventory.storageContents.filterNotNull().count { it.type == copy.first().type } shouldBe 1
            loot.items shouldBe copy
        }
    }

    "a refused inventory write restores the original contents and fails closed" {
        MockBukkitTestRuntime.open().use {
            val inventory = mockk<PlayerInventory>()
            val loot = MeteorLoot.roll(MeteorType.VOID, Random(9), { ItemStack(Material.BOOK) }, { "ae_master" })
            var actual = arrayOfNulls<ItemStack>(36)
            actual[8] = ItemStack(Material.STICK)
            var writes = 0
            every { inventory.storageContents } answers { actual }
            every { inventory.storageContents = any() } answers {
                actual = firstArg<Array<ItemStack?>>()
                if (++writes == 1) error("interrupted write")
            }
            shouldThrow<IllegalStateException> { loot.giveTo(inventory) }
            writes shouldBe 2
            actual.filterNotNull() shouldBe listOf(ItemStack(Material.STICK))
        }
    }
})
