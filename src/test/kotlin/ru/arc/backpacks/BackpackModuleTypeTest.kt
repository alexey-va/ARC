package ru.arc.backpacks

import io.kotest.assertions.throwables.shouldThrow
import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.shouldBe
import net.kyori.adventure.text.Component
import org.bukkit.Material
import org.bukkit.NamespacedKey
import org.bukkit.inventory.ItemStack
import org.bukkit.inventory.RecipeChoice
import org.bukkit.persistence.PersistentDataType
import ru.arc.paper.testing.MockBukkitTestRuntime

class BackpackModuleTypeTest : FunSpec({
    test("four distinct exact recipes yield tagged modules, never charms or ordinary inputs") {
        MockBukkitTestRuntime.open().use {
            val centers = listOf(Material.HOPPER, Material.PISTON, Material.BRICK, Material.CHEST)
            BackpackModuleType.entries.map { it.ingredient } shouldBe centers
            for (module in BackpackModuleType.entries) {
                val recipe = module.recipe()
                recipe.key shouldBe module.key
                recipe.shape.toList() shouldBe listOf("IRI", "LCL", "IRI")
                for ((letter, type) in mapOf('I' to Material.IRON_INGOT, 'R' to Material.REDSTONE,
                    'C' to module.ingredient, 'L' to Material.LEATHER)) {
                    val choice = recipe.choiceMap.getValue(letter) as RecipeChoice.ExactChoice
                    choice.test(ItemStack(type, 3)) shouldBe true
                    val renamed = ItemStack(type).apply { editMeta { it.displayName(Component.text("custom")) } }
                    choice.test(renamed) shouldBe false
                }
                val result = recipe.result
                result.amount shouldBe 1
                result.maxStackSize shouldBe 1
                BackpackModuleType.of(result) shouldBe module
                BackpackCharm.of(result) shouldBe null
                BackpackModuleType.of(ItemStack(module.ingredient)) shouldBe null
                BackpackModuleType.of(result.clone().apply { amount = 2 }) shouldBe null
                BackpackModuleType.of(result.clone().apply { editMeta { it.itemModel = Material.APPLE.key } }) shouldBe null
                BackpackModuleType.of(result.clone().apply {
                    editPersistentDataContainer { it.set(NamespacedKey("arc", "backpack_module"), PersistentDataType.INTEGER, 1) }
                }) shouldBe null
            }
        }
    }

    test("legacy bag, four devices, exact samples, charms and cargo survive a larger skin and a network round trip") {
        MockBukkitTestRuntime.open().use {
            val items = BackpackItems { ItemStack(Material.PAPER) }
            val source = BackpackKind(BackpackDesign.BEAR, BackpackTier.ONE)
            val bag = checkNotNull(items.create(source, arrayOfNulls<ItemStack>(9).apply { this[8] = ItemStack(Material.POTATO, 4) }))
            val old = items.loadout(bag, source)
            old.modules.toList() shouldBe List(4) { null }
            old.samples.toList() shouldBe List(9) { null }
            old.mode shouldBe BackpackFilterMode.ALLOW
            val modules = Array<ItemStack?>(4) { BackpackModuleType.entries[it].item() }
            val charm = BackpackCharm.STEP.item()
            val samples = arrayOfNulls<ItemStack>(9).apply {
                this[8] = ItemStack(Material.DIAMOND).apply { editMeta { it.displayName(Component.text("Mine")) } }
            }
            items.saveModules(bag, modules)
            items.saveCharms(bag, arrayOf(charm, null, null))
            items.saveFilter(bag, BackpackFilterMode.DENY, samples)
            val target = BackpackKind(BackpackDesign.CAT, BackpackTier.SIX)
            val updated = checkNotNull(items.remodel(bag, target))
            val restored = checkNotNull(ItemStack.deserializeItemsFromBytes(ItemStack.serializeItemsAsBytes(arrayOf(updated, null)))[0])
            val loadout = items.loadout(restored, target)
            loadout.cargo.size shouldBe 108
            loadout.cargo[8] shouldBe ItemStack(Material.POTATO, 4)
            loadout.modules.toList() shouldBe modules.toList()
            loadout.charms.single { it != null } shouldBe charm
            loadout.samples.toList() shouldBe samples.toList()
            loadout.mode shouldBe BackpackFilterMode.DENY

            shouldThrow<IllegalArgumentException> { items.saveModules(restored, arrayOf(modules[0], null, modules[0], null)) }
            shouldThrow<IllegalArgumentException> { items.saveModules(restored, arrayOf(charm, null, null, null)) }
            shouldThrow<IllegalArgumentException> { items.saveFilter(restored, BackpackFilterMode.ALLOW,
                arrayOfNulls<ItemStack>(9).apply { this[0] = bag }) }
            items.modules(restored).toList() shouldBe modules.toList()
            items.filterMode(restored) shouldBe BackpackFilterMode.DENY
            items.saveModules(restored, arrayOfNulls(4))
            BackpackItems.hasModules(restored) shouldBe false
            items.samples(restored).toList() shouldBe samples.toList()
        }
    }

    test("allow, deny and match contents use exact metadata, ignoring quantity, including last hidden cell") {
        MockBukkitTestRuntime.open().use {
            val diamond = ItemStack(Material.DIAMOND, 16)
            val gem = diamond.clone().apply { editMeta { it.displayName(Component.text("Quest")) } }
            val samples = arrayOfNulls<ItemStack>(9)
            val cargo = arrayOfNulls<ItemStack>(108)
            fun accepts(mode: BackpackFilterMode, item: ItemStack) = mode.accepts(item, samples, cargo)
            accepts(BackpackFilterMode.ALLOW, diamond) shouldBe false
            accepts(BackpackFilterMode.DENY, diamond) shouldBe true
            samples[7] = diamond.asOne()
            cargo[107] = gem.asOne()
            accepts(BackpackFilterMode.ALLOW, diamond) shouldBe true
            accepts(BackpackFilterMode.ALLOW, gem) shouldBe false
            accepts(BackpackFilterMode.DENY, diamond) shouldBe false
            accepts(BackpackFilterMode.DENY, gem) shouldBe true
            accepts(BackpackFilterMode.MATCH_CONTENTS, gem) shouldBe true
            accepts(BackpackFilterMode.MATCH_CONTENTS, diamond) shouldBe false
        }
    }
})
