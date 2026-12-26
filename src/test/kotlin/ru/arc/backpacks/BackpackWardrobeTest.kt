package ru.arc.backpacks

import io.kotest.matchers.shouldBe
import org.bukkit.Material
import org.bukkit.NamespacedKey
import org.bukkit.inventory.ItemStack
import org.junit.jupiter.api.Test
import ru.arc.paper.testing.MockBukkitTestRuntime
import java.util.UUID

class BackpackWardrobeTest {
    @Test
    fun `the worn design uses the current contents and leaves the placed bag alone`() {
        MockBukkitTestRuntime.open().use {
            val items = BackpackItems { id ->
                // MockBukkit carries this component through a clone via ItemMeta.
                ItemStack(Material.PAPER).apply { editMeta { it.itemModel = checkNotNull(NamespacedKey.fromString(id)) } }
            }
            val kind = BackpackKind(BackpackDesign.BEAR, BackpackTier.TWO)
            val identity = UUID.randomUUID()
            val design = BackpackDesign.MIMIC
            val expected = WardrobeBackpack(available = true, design = kind.design,
                designs = listOf(kind.design, design), size = kind.tier.size, identity = identity)
            val contents = arrayOfNulls<ItemStack>(kind.tier.size).apply {
                this[3] = ItemStack(Material.APPLE, 7)
                this[lastIndex] = ItemStack(Material.DIAMOND, 2)
            }
            val before = BackpackSlots(
                worn = checkNotNull(items.create(kind, contents)),
                ground = checkNotNull(items.starter(listOf(ItemStack(Material.EMERALD)), design = BackpackDesign.CAT)),
            )

            val after = checkNotNull(items.redesignWorn(before, design, expected, identity))
            val replacement = checkNotNull(after.worn)
            val nextKind = kind.copy(design = design)
            items.kind(replacement) shouldBe nextKind
            replacement.itemMeta.itemModel shouldBe NamespacedKey.fromString(design.item)
            items.contents(replacement, nextKind).toList() shouldBe contents.toList()
            after.ground shouldBe before.ground
            items.kind(before.worn) shouldBe kind
            checkNotNull(before.worn).itemMeta.itemModel shouldBe NamespacedKey.fromString(kind.design.item)
        }
    }

    @Test
    fun `an old choice cannot change a different bag of the same kind or an unavailable model`() {
        MockBukkitTestRuntime.open().use {
            val kind = BackpackKind(BackpackDesign.BEAR, BackpackTier.ONE)
            val design = BackpackDesign.CAT
            val loaded = mutableSetOf(kind.design.item, design.item)
            val items = BackpackItems { id -> if (id in loaded) ItemStack(Material.PAPER) else null }
            val identity = UUID.randomUUID()
            val expected = WardrobeBackpack(available = true, design = kind.design,
                designs = listOf(kind.design, design), size = kind.tier.size, identity = identity)
            val stack = checkNotNull(items.create(kind))
            val state = BackpackSlots(worn = stack, ground = stack.clone())

            items.redesignWorn(state, design, expected, UUID.randomUUID()) shouldBe null
            items.redesignWorn(state, design, expected.copy(size = 18), identity) shouldBe null
            items.redesignWorn(state, design, expected.copy(design = BackpackDesign.GOTHIC), identity) shouldBe null
            items.redesignWorn(state.copy(worn = null), design, expected, identity) shouldBe null
            items.redesignWorn(state, design, expected.copy(designs = listOf(kind.design)), identity) shouldBe null
            loaded.remove(design.item)
            items.redesignWorn(state, design, expected, identity) shouldBe null
        }
    }
}
