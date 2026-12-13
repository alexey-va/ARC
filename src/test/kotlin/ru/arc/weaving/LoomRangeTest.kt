package ru.arc.weaving

import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.shouldBe
import org.bukkit.Material
import org.bukkit.inventory.ItemStack
import ru.arc.itemcatalog.FurnitureRecipe
import ru.arc.paper.testing.MockBukkitTestRuntime
import ru.arc.weaving.LoomPattern.Exchange

class LoomRangeTest : FunSpec({
    val id = "furnituresplus:amethystfabric"
    val unit = FurnitureRecipe(listOf("STRING", "AMETHYST_SHARD"), 1, null, LOOM_ID, listOf(24, 2))

    test("four textiles keep their batch sizes and all seven machines have distinct games") {
        LoomType.byId(null) shouldBe null
        LoomType.byId("other:table_loom") shouldBe null
        LoomType.textiles.map { it.batch } shouldBe listOf(1, 1, 2, 3)
        LoomType.entries.map { it.gameTitle }.distinct().size shouldBe 7
        for (type in LoomType.entries) {
            LoomType.byId(type.id) shouldBe type
        }
    }

    test("all four machines spend one unit per cut, allowing the thread to span stacks") {
        MockBukkitTestRuntime.open().use {
            val output = ItemStack(Material.STICK)
            for (type in LoomType.textiles) {
                val pattern = LoomPattern.available(mapOf(id to unit), type).single()
                pattern.unit shouldBe unit
                pattern.recipe.costs shouldBe listOf(24 * type.batch, 2 * type.batch)
                val inventory = arrayOf<ItemStack?>(ItemStack(Material.STRING, 64), ItemStack(Material.STRING, 8),
                    ItemStack(Material.AMETHYST_SHARD, 6), ItemStack(Material.STICK, 62))
                val ready = pattern.exchange(inventory, output) as Exchange.Ready
                fun total(material: Material) = ready.storage.filterNotNull().filter { it.type == material }.sumOf { it.amount }
                total(Material.STRING) shouldBe 72 - type.batch * 24
                total(Material.AMETHYST_SHARD) shouldBe 6 - type.batch * 2
                total(Material.STICK) shouldBe 62 + type.batch
                ready.storage.filterNotNull().all { it.amount in 1..it.maxStackSize } shouldBe true
                inventory.map { it?.amount } shouldBe listOf(64, 8, 6, 62)
                output.amount shouldBe 1
            }
        }
    }

    test("Jacquard never commits a partial batch on shortage or insufficient space") {
        MockBukkitTestRuntime.open().use {
            val loom = LoomType.JACQUARD
            val pattern = LoomPattern.available(mapOf(id to unit), loom).single()
            val output = ItemStack(Material.STICK)
            for ((extra, pigment) in listOf(7 to 6, 8 to 5)) {
                val inventory = arrayOf<ItemStack?>(ItemStack(Material.STRING, 64), ItemStack(Material.STRING, extra),
                    ItemStack(Material.AMETHYST_SHARD, pigment), null)
                pattern.exchange(inventory, output) shouldBe Exchange.Missing
                inventory.map { it?.amount } shouldBe listOf(64, extra, pigment, null)
            }
            val full = arrayOf<ItemStack?>(ItemStack(Material.STRING, 64), ItemStack(Material.STRING, 9),
                ItemStack(Material.AMETHYST_SHARD, 7), ItemStack(Material.STICK, 63))
            val single = ItemStack(Material.WOODEN_PICKAXE)
            pattern.exchange(full, single) shouldBe Exchange.Full
            full.map { it?.amount } shouldBe listOf(64, 9, 7, 63)
            LoomPattern.available(mapOf(id to unit.copy(amount = 22)), loom) shouldBe emptyList()
            LoomPattern.available(mapOf(loom.id to unit), loom) shouldBe emptyList()
        }
    }
})
