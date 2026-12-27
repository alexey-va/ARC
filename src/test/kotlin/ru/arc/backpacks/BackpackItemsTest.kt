package ru.arc.backpacks

import io.kotest.matchers.shouldBe
import io.papermc.paper.datacomponent.DataComponentTypes
import net.kyori.adventure.key.Key
import net.kyori.adventure.text.Component
import net.kyori.adventure.text.format.TextDecoration
import net.kyori.adventure.text.ComponentIteratorType
import net.kyori.adventure.text.TranslatableComponent
import org.bukkit.Material
import org.bukkit.inventory.ItemStack
import org.junit.jupiter.api.Test
import ru.arc.paper.testing.MockBukkitTestRuntime
import ru.arc.ui.ControlIcons

class BackpackItemsTest {
    @Test
    fun `existing packs keep their custom lore and cargo when the old placement hint is updated`() {
        MockBukkitTestRuntime.open().use {
            val items = BackpackItems { ItemStack(Material.PAPER) }
            val pack = checkNotNull(items.starter(listOf(ItemStack(Material.APPLE))))
            val kind = checkNotNull(items.kind(pack))
            val current = checkNotNull(pack.itemMeta.lore()).last()
            val old = ControlIcons.render(backpackGesture("ПКМ", "по верху блока — поставить"))
            val added = Component.text("Мой рюкзак")
            pack.editMeta { it.lore(listOf(added, old, added)) }
            repeat(2) { items.refreshPlacementHint(pack) }
            pack.itemMeta.lore() shouldBe listOf(added, current, added)
            items.contents(pack, kind).first()?.type shouldBe Material.APPLE
        }
    }

    @Test
    fun `opening a mimic only swaps its display copy`() {
        MockBukkitTestRuntime.open().use {
            val paper = ItemStack(Material.PAPER)
            val items = BackpackItems { paper }
            for (position in BackpackPosition.entries) {
                val folder = when (position) {
                    BackpackPosition.HEAD -> "head/"
                    BackpackPosition.TRAIL -> "trail/"
                    else -> ""
                }
                val open = checkNotNull(items.displayModel(BackpackDesign.MIMIC, position, true))
                open.getData(DataComponentTypes.ITEM_MODEL) shouldBe Key.key("arc", "backpacks/${folder}mimic_open")
                items.displayModel(BackpackDesign.MIMIC, position, false) shouldBe items.wornModel(BackpackDesign.MIMIC, position)
                items.displayModel(BackpackDesign.CAT, position, true) shouldBe items.wornModel(BackpackDesign.CAT, position)
                paper.getData(DataComponentTypes.ITEM_MODEL) shouldBe null
            }
        }
    }

    @Test
    fun `head and trail use the strapless model while torso and source items stay intact`() {
        MockBukkitTestRuntime.open().use {
            val source = ItemStack(Material.PAPER)
            source.editMeta { it.displayName(Component.text("Original")) }
            val original = source.clone()
            val items = BackpackItems { source }
            for (design in BackpackDesign.entries) {
                for (position in BackpackPosition.entries) {
                    val display = checkNotNull(items.wornModel(design, position))
                    if (position in listOf(BackpackPosition.HEAD, BackpackPosition.TRAIL)) {
                        val folder = if (position == BackpackPosition.TRAIL && design.rollsUpright) "trail" else "head"
                        display.getData(DataComponentTypes.ITEM_MODEL) shouldBe Key.key("arc", "backpacks/$folder/${design.id}")
                    } else {
                        display shouldBe original
                        display.getData(DataComponentTypes.ITEM_MODEL) shouldBe null
                    }
                    items.isBackpack(display) shouldBe false
                }
                source.getData(DataComponentTypes.ITEM_MODEL) shouldBe null
                items.model(design) shouldBe source
            }
        }
    }

    @Test
    fun `a redesign follows only the unchanged hand and keeps the original capacity`() {
        MockBukkitTestRuntime.open().use { paper ->
            val inventory = paper.addPlayer("HeldAppearance").inventory
            val items = BackpackItems { ItemStack(Material.PAPER) }
            val kind = BackpackKind(BackpackDesign.GOTHIC, BackpackTier.TWO)
            val bag = checkNotNull(items.create(kind))
            val target = BackpackDesign.PUMPKIN
            inventory.setItem(0, bag.clone())
            inventory.setItem(1, bag.clone())
            inventory.heldItemSlot = 1
            items.redesignHeld(inventory, 0, bag, target) shouldBe false
            inventory.heldItemSlot = 0
            inventory.setItem(0, ItemStack(Material.STONE))
            items.redesignHeld(inventory, 0, bag, target) shouldBe false
            inventory.getItem(0)?.type shouldBe Material.STONE
            inventory.setItem(0, bag.clone())
            items.redesignHeld(inventory, 0, bag, target) shouldBe true
            items.kind(inventory.getItem(0)) shouldBe kind.copy(design = target)
            items.kind(inventory.getItem(1)) shouldBe kind
            items.redesignHeld(inventory, 0, bag, BackpackDesign.CAT) shouldBe false
        }
    }

    @Test
    fun `existing packs can switch to each new skin and back at every tier`() {
        MockBukkitTestRuntime.open().use { paper ->
            val inventory = paper.addPlayer("TravelGear").inventory
            val ids = mapOf(
                BackpackDesign.BEAR to "bear_set:backpack",
                BackpackDesign.CAT to "littlecatset:littlecat_backpack",
                BackpackDesign.PUMPKIN to "halloween23:pumpkin_warlock_backpack",
                BackpackDesign.GOTHIC to "halloween23:undertaker_backpack",
                BackpackDesign.LEATHER to "arc:leather_rucksack",
                BackpackDesign.HIKER to "arc:hiker_backpack", BackpackDesign.EXPRESS to "arc:express_backpack",
                BackpackDesign.PIZZA to "arc:pizza_backpack",
                BackpackDesign.MIMIC to "arc:mimic_backpack",
                BackpackDesign.AQUARIUM to "arc:aquarium_backpack",
                BackpackDesign.SNAIL to "arc:snail_backpack",
                BackpackDesign.MINECART to "arc:minecart_backpack",
                BackpackDesign.PORTAL to "arc:portal_backpack",
                BackpackDesign.COTTAGE to "arc:cottage_backpack",
                BackpackDesign.SCHOOL to "arc:school_backpack",
                BackpackDesign.TACTICAL to "arc:tactical_backpack",
                BackpackDesign.SUITCASE to "arc:suitcase_backpack",
                BackpackDesign.COSMOS to "arc:cosmos_backpack",
                BackpackDesign.GROCERIES to "arc:groceries_backpack",
                BackpackDesign.CARRIER to "arc:carrier_backpack",
                BackpackDesign.LUMBER to "arc:lumber_backpack",
                BackpackDesign.HARVEST to "arc:harvest_backpack",
                BackpackDesign.ENCHANTER to "arc:enchanter_backpack",
                BackpackDesign.OUTBREAK to "arc:outbreak_backpack",
                BackpackDesign.WAYSTONE to "arc:waystone_backpack",
                BackpackDesign.HIVE to "arc:hive_backpack",
                BackpackDesign.SAMOKAT to "arc:samokat_backpack",
                BackpackDesign.WILDBERRIES to "arc:wildberries_backpack",
                BackpackDesign.OZON to "arc:ozon_backpack",
                BackpackDesign.CDEK to "arc:cdek_backpack",
                BackpackDesign.TAXI to "arc:taxi_backpack",
                BackpackDesign.MEDIC to "arc:medic_backpack",
                BackpackDesign.IKEA to "arc:ikea_backpack",
                BackpackDesign.SHUTTLE to "arc:shuttle_backpack",
                BackpackDesign.PARCEL to "arc:parcel_backpack",
                BackpackDesign.ADIDAS to "arc:adidas_backpack",
                BackpackDesign.DODO to "arc:dodo_backpack",
                BackpackDesign.POSTMAN to "arc:postman_backpack",
                BackpackDesign.ENDER_DELIVERY to "arc:ender_delivery_backpack",
                BackpackDesign.CREEPER_MARKET to "arc:creeper_market_backpack",
                BackpackDesign.END_POST to "arc:end_post_backpack",
            )
            ids.keys shouldBe BackpackDesign.entries.toSet()
            BackpackDesign.entries.map { it.item }.distinct().size shouldBe BackpackDesign.entries.size
            BackpackDesign.entries.map { it.id }.distinct().size shouldBe BackpackDesign.entries.size
            val items = BackpackItems { id -> if (id in ids.values) ItemStack(Material.PAPER) else null }
            inventory.heldItemSlot = 0
            for (tier in BackpackTier.entries) {
                val start = BackpackKind(BackpackDesign.BEAR, tier)
                val contents = arrayOfNulls<ItemStack>(tier.size)
                contents[0] = ItemStack(Material.APPLE, 7)
                contents[contents.lastIndex] = ItemStack(Material.EMERALD, 3)
                inventory.setItem(0, checkNotNull(items.create(start, contents)))
                for (skin in ids.keys.drop(1) + BackpackDesign.BEAR) {
                    skin.item shouldBe ids.getValue(skin)
                    items.redesignHeld(inventory, 0, inventory.itemInMainHand.clone(), skin) shouldBe true
                    items.kind(inventory.itemInMainHand) shouldBe start.copy(design = skin)
                    items.contents(inventory.itemInMainHand, start.copy(design = skin)).toList() shouldBe contents.toList()
                    items.isBackpack(items.model(skin)) shouldBe false
                }
            }
        }
    }

    @Test
    fun `fresh backpacks carry the current rendered controls at creation`() {
        MockBukkitTestRuntime.open().use {
            val items = BackpackItems { ItemStack(Material.PAPER) }
            val kind = BackpackKind(BackpackDesign.CAT, BackpackTier.TWO)
            val stack = checkNotNull(items.create(kind))
            val (menu, controls, place) = checkNotNull(stack.itemMeta.lore()).takeLast(3)
            fun keys(line: Component) = line.iterable(ComponentIteratorType.DEPTH_FIRST)
                .filterIsInstance<TranslatableComponent>().map { it.fallback() }
            keys(menu) shouldBe listOf("ПКМ")
            keys(controls) shouldBe listOf("Shift", "ПКМ")
            keys(place) shouldBe listOf("Shift", "ПКМ")
            controls.color()?.value() shouldBe 0x85dfc4
            controls.decoration(TextDecoration.ITALIC) shouldBe TextDecoration.State.FALSE
            items.kind(stack) shouldBe kind
        }
    }
}
