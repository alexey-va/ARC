package ru.arc.backpacks

import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.shouldBe
import net.kyori.adventure.text.Component
import org.bukkit.Material
import org.bukkit.inventory.ItemStack
import ru.arc.paper.testing.MockBukkitTestRuntime

class BackpackUpgradeTest : FunSpec({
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
                    items.canDeposit(stack) shouldBe false
                }
            }
        }
    }
})
