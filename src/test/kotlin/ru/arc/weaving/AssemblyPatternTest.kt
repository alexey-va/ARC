package ru.arc.weaving

import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.shouldBe
import net.kyori.adventure.text.Component
import org.bukkit.Material
import org.bukkit.inventory.ItemStack
import ru.arc.itemcatalog.FurnitureRecipe
import ru.arc.paper.testing.MockBukkitTestRuntime
import ru.arc.weaving.LoomPattern.Exchange

class AssemblyPatternTest : FunSpec({
    val panel = "furnituresplus:furniture_panel"
    val table = "royal:royal_table_1"
    val plan = FurnitureRecipe(
        listOf(panel, panel, panel, "GOLD_INGOT", null, "GOLD_INGOT", "STICK", null, "STICK"),
        1, "ia.user.recipe.itemsadder.furnituresplus", ASSEMBLY_ID,
    )
    fun paper(name: String) = ItemStack(Material.PAPER).apply { editMeta { it.displayName(Component.text(name)) } }

    test("only explicit nonempty assembly recipes with all components resolved may run") {
        // A vanilla ingredient can resolve Bukkit's item registry even for a rejected recipe.
        MockBukkitTestRuntime.open().use {
            for (invalid in listOf(
                plan, plan.copy(machine = null), plan.copy(machine = LOOM_ID), plan.copy(slots = List(9) { null }),
                plan.copy(slots = List(9) { table }), plan.copy(amount = 0), plan.copy(slots = listOf("STICK")),
                plan.copy(slots = List(9) { "AIR" }), plan.copy(costs = listOf(1, 1)),
            )) AssemblyPattern.create(table, invalid) { null } shouldBe null
        }
    }

    test("the preview and final withdrawal agree across stacks, leaving the original storage unchanged") {
        MockBukkitTestRuntime.open().use {
            val part = paper("Щит")
            val result = paper("Стол")
            val order = checkNotNull(AssemblyPattern.create(table, plan) { part })
            val source = arrayOf<ItemStack?>(part.asQuantity(4), ItemStack(Material.STICK, 4), part,
                ItemStack(Material.GOLD_INGOT, 3))
            val original = source.map { it?.clone() }
            order.materials.map { it.key to it.need } shouldBe listOf(panel to 3, "GOLD_INGOT" to 2, "STICK" to 2)
            order.materials.map { it.count(source) } shouldBe listOf(5, 3, 4)
            val ready = order.exchange(source, result) as Exchange.Ready
            ready.storage.toList() shouldBe listOf(part.asQuantity(2), ItemStack(Material.STICK, 2), result,
                ItemStack(Material.GOLD_INGOT))
            source.toList() shouldBe original
            order.exchange(source, result, creative = true) shouldBe Exchange.Full
            for (wrong in listOf(ItemStack(Material.PAPER, 3), paper("Петля").asQuantity(3))) {
                val changed = source.copyOf().apply { set(0, wrong) }
                order.exchange(changed, result) shouldBe Exchange.Missing
                wrong.amount shouldBe 3
            }
            val short = source.copyOf().apply { set(3, ItemStack(Material.GOLD_INGOT)) }
            order.exchange(short, result) shouldBe Exchange.Missing
            short[2] shouldBe part
            val creative = order.exchange(arrayOfNulls(1), result, creative = true) as Exchange.Ready
            creative.storage.single() shouldBe result
            source.toList() shouldBe original
        }
    }
})
