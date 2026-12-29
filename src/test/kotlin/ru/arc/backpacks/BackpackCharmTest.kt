package ru.arc.backpacks

import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.shouldBe
import io.mockk.every
import io.mockk.mockk
import io.mockk.spyk
import io.mockk.verify
import net.kyori.adventure.text.Component
import net.kyori.adventure.text.format.TextDecoration
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer
import org.bukkit.Material
import org.bukkit.NamespacedKey
import org.bukkit.attribute.Attribute
import org.bukkit.attribute.AttributeModifier
import org.bukkit.entity.Player
import org.bukkit.inventory.ItemStack
import org.bukkit.inventory.RecipeChoice
import org.bukkit.persistence.PersistentDataType
import org.mockbukkit.mockbukkit.attribute.AttributeInstanceMock
import ru.arc.paper.testing.MockBukkitTestRuntime

class BackpackCharmTest : FunSpec({
    test("the four crafting crosses accept only the exact vanilla ingredients and issue one passive charm") {
        MockBukkitTestRuntime.open().use {
            val models = mapOf(
                BackpackCharm.STEP to Material.RABBIT_FOOT,
                BackpackCharm.FALL to Material.FEATHER,
                BackpackCharm.WATER to Material.NAUTILUS_SHELL,
                BackpackCharm.SNEAK to Material.RABBIT_HIDE,
            )
            val centers = mapOf(
                BackpackCharm.STEP to Material.CARROT,
                BackpackCharm.FALL to Material.FEATHER,
                BackpackCharm.WATER to Material.KELP,
                BackpackCharm.SNEAK to Material.LEATHER,
            )
            BackpackCharm.SLOTS shouldBe 3
            BackpackCharm.entries.toSet() shouldBe centers.keys
            val plain = PlainTextComponentSerializer.plainText()
            for ((charm, center) in centers) {
                val recipe = charm.recipe()
                recipe.key shouldBe NamespacedKey("arc", "backpack_charm_${charm.name.lowercase()}")
                recipe.shape.toList() shouldBe listOf(" N ", "DCD", " N ")
                val ingredients = mapOf('N' to Material.NETHERITE_INGOT, 'D' to Material.DIAMOND_BLOCK, 'C' to center)
                for (cheap in listOf(Material.STRING, Material.AMETHYST_SHARD, Material.NETHERITE_SCRAP)) {
                    recipe.choiceMap.getValue('N').test(ItemStack(cheap)) shouldBe false
                }
                for (cheap in listOf(Material.GOLD_NUGGET, Material.GOLD_INGOT, Material.DIAMOND)) {
                    recipe.choiceMap.getValue('D').test(ItemStack(cheap)) shouldBe false
                }
                for ((symbol, material) in ingredients) {
                    val choice = recipe.choiceMap.getValue(symbol) as RecipeChoice.ExactChoice
                    choice.choices shouldBe listOf(ItemStack(material))
                    choice.test(ItemStack(material, 2)) shouldBe true
                    val custom = ItemStack(material).apply { editMeta { it.displayName(Component.text("Чужой предмет")) } }
                    choice.test(custom) shouldBe false
                }
                checkNotNull(recipe.choiceMap['C']).test(charm.item()) shouldBe false

                val item = recipe.result
                item.type shouldBe Material.ECHO_SHARD
                item.amount shouldBe 1
                item.maxStackSize shouldBe 1
                BackpackCharm.of(item.clone()) shouldBe charm
                val meta = item.itemMeta
                meta.itemModel shouldBe models.getValue(charm).key
                meta.enchantmentGlintOverride shouldBe true
                meta.hasAttributeModifiers() shouldBe false
                val title = checkNotNull(meta.displayName())
                val lore = checkNotNull(meta.lore())
                plain.serialize(title) shouldBe "Чарм «${charm.label}»"
                lore.map(plain::serialize) shouldBe listOf(
                    "", charm.effect, "", "Действует в слоте для чармов,", "пока рюкзак надет.",
                )
                for (line in listOf(title) + lore) {
                    line.decoration(TextDecoration.ITALIC) shouldBe TextDecoration.State.FALSE
                }
            }
        }
    }

    test("a renamed item, foreign marker, mismatched model, type or stack cannot stand in for a charm") {
        MockBukkitTestRuntime.open().use {
            val marker = NamespacedKey("arc", "backpack_charm")
            val real = BackpackCharm.STEP.item()
            BackpackCharm.of(null) shouldBe null
            val renamed = ItemStack(Material.ECHO_SHARD).apply { editMeta { it.displayName(real.itemMeta.displayName()) } }
            BackpackCharm.of(renamed) shouldBe null
            BackpackCharm.of(ItemStack(Material.RABBIT_FOOT).apply { itemMeta = real.itemMeta }) shouldBe null
            BackpackCharm.of(real.clone().apply { amount = 2 }) shouldBe null
            BackpackCharm.of(real.clone().apply { editMeta { it.setMaxStackSize(64) } }) shouldBe null
            BackpackCharm.of(real.clone().apply { editMeta { it.itemModel = Material.FEATHER.key } }) shouldBe null
            val lookalike = real.clone().apply {
                editPersistentDataContainer {
                    it.remove(marker)
                    it.set(NamespacedKey("other", marker.key), PersistentDataType.STRING, BackpackCharm.STEP.key.key)
                }
            }
            BackpackCharm.of(lookalike) shouldBe null
            lookalike.editPersistentDataContainer { it.set(marker, PersistentDataType.STRING, "unknown") }
            BackpackCharm.of(lookalike) shouldBe null
            lookalike.editPersistentDataContainer { it.set(marker, PersistentDataType.INTEGER, 1) }
            BackpackCharm.of(lookalike) shouldBe null
            BackpackCharm.of(real) shouldBe BackpackCharm.STEP
        }
    }

    test("refresh, replacement and removal reconcile transient attributes without touching foreign modifiers") {
        MockBukkitTestRuntime.open().use {
            val expected = mapOf(
                Attribute.STEP_HEIGHT to (BackpackCharm.STEP to 0.45),
                Attribute.SAFE_FALL_DISTANCE to (BackpackCharm.FALL to 3.0),
                Attribute.WATER_MOVEMENT_EFFICIENCY to (BackpackCharm.WATER to 0.25),
                Attribute.SNEAKING_SPEED to (BackpackCharm.SNEAK to 0.15),
            )
            // MockBukkit's default player does not register these four attributes.
            val attributes = expected.keys.associateWith { spyk(AttributeInstanceMock(it, 0.0)) }
            val player = mockk<Player>()
            every { player.getAttribute(any()) } answers { attributes[firstArg<Attribute>()] }
            val step = attributes.getValue(Attribute.STEP_HEIGHT)
            val operation = AttributeModifier.Operation.ADD_NUMBER
            val foreign = AttributeModifier(NamespacedKey("other", BackpackCharm.STEP.key.key), 0.2, operation)
            step.addModifier(foreign)
            step.addModifier(AttributeModifier(BackpackCharm.STEP.key, 0.1, operation))

            fun applyAndCheck(equipped: Set<BackpackCharm>, active: Set<BackpackCharm> = equipped) {
                BackpackCharm.applyTo(player, equipped)
                for ((attribute, spec) in expected) {
                    val (charm, bonus) = spec
                    val modifiers = buildList {
                        if (attribute == Attribute.STEP_HEIGHT) add(foreign)
                        if (charm in active) add(AttributeModifier(charm.key, bonus, operation))
                    }
                    attributes.getValue(attribute).modifiers.toList() shouldBe modifiers
                }
            }

            repeat(2) { applyAndCheck(setOf(BackpackCharm.STEP, BackpackCharm.FALL, BackpackCharm.WATER)) }
            verify(exactly = 1) { step.addTransientModifier(any()) }
            applyAndCheck(setOf(BackpackCharm.WATER, BackpackCharm.SNEAK))
            verify(exactly = 1) { attributes.getValue(Attribute.WATER_MOVEMENT_EFFICIENCY).addTransientModifier(any()) }
            repeat(2) { applyAndCheck(emptySet()) }
            applyAndCheck(setOf(BackpackCharm.STEP))
            applyAndCheck(BackpackCharm.entries.toSet(), emptySet())
            every { player.getAttribute(Attribute.STEP_HEIGHT) } returns null
            applyAndCheck(setOf(BackpackCharm.STEP, BackpackCharm.FALL), setOf(BackpackCharm.FALL))
            applyAndCheck(emptySet())
        }
    }
})
