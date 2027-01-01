package ru.arc.garden

import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.shouldBe
import io.mockk.every
import io.mockk.mockk
import io.mockk.verify
import io.papermc.paper.event.player.PlayerPickBlockEvent
import io.papermc.paper.event.player.PlayerPickEntityEvent
import org.bukkit.GameMode
import org.bukkit.Material
import org.bukkit.NamespacedKey
import org.bukkit.block.Block
import org.bukkit.block.Container
import org.bukkit.entity.ItemFrame
import org.bukkit.entity.Player
import org.bukkit.event.inventory.ClickType
import org.bukkit.event.inventory.InventoryAction
import org.bukkit.event.inventory.InventoryClickEvent
import org.bukkit.event.inventory.InventoryCreativeEvent
import org.bukkit.event.inventory.InventoryType
import org.bukkit.event.player.PlayerInteractEntityEvent
import org.bukkit.inventory.EquipmentSlot
import org.bukkit.inventory.Inventory
import org.bukkit.inventory.InventoryView
import org.bukkit.inventory.ItemStack
import org.bukkit.inventory.meta.BlockStateMeta
import org.bukkit.inventory.meta.BundleMeta
import org.bukkit.persistence.PersistentDataType
import ru.arc.paper.testing.MockBukkitTestRuntime
import ru.arc.paper.testing.failOnUnsupportedMockBukkitOperation

class BrewCreativeGuardTest : FunSpec({
    test("a proposed clone, outside drop and plain replacement cannot write over the original server stack") {
        withCreative {
            val paid = BrewBlocks.item(BrewStation.CASK)
            val shop = BrewItems.create(BrewDrink(BrewRecipe.WINE, 10), crafted = false)
            val legacy = ItemStack(Material.POTION)
            for (provider in listOf("brewery", "breweryx")) {
                legacy.editMeta {
                    it.persistentDataContainer.set(NamespacedKey(provider, "brewdata"), PersistentDataType.BYTE_ARRAY, byteArrayOf(1))
                }
                propose(36, legacy).isCancelled shouldBe true
            }
            val items = listOf(paid, shop, legacy, BrewItems.create(BrewDrink(BrewRecipe.BEER, 7)),
                KitchenFood.serve(KitchenRecipe.entries.first { it.material == Material.APPLE }))
            for (item in items) {
                inventory.setItem(0, item.clone())
                for (raw in listOf(9, -999)) {
                    val proposed = item.clone().apply { amount = 64 }
                    val event = propose(raw, proposed)
                    event.isCancelled shouldBe true
                    event.cursor shouldBe proposed
                    inventory.getItem(0) shouldBe item
                    inventory.getItem(9) shouldBe null
                }
                propose(36, ItemStack(Material.STONE)).isCancelled shouldBe true
                propose(36, ItemStack(Material.AIR)).isCancelled shouldBe true
                inventory.getItem(0) shouldBe item
                inventory.storageContents.filterNotNull().sumOf { it.amount } shouldBe 1
            }
        }
    }

    test("demo stations, unrelated containers, ordinary slot changes and Survival stay available") {
        withCreative {
            for (station in BrewStation.entries) {
                propose(36, BrewBlocks.demoItem(station)).isCancelled shouldBe false
                propose(36, BrewBlocks.item(station)).isCancelled shouldBe true
            }
            for (material in listOf(Material.STONE, Material.POTION, Material.APPLE, Material.BARREL, Material.BUNDLE)) {
                propose(36, ItemStack(material)).isCancelled shouldBe false
            }
            val book = ItemStack(Material.BOOK).apply {
                editMeta { it.customName(net.kyori.adventure.text.Component.text("arcgarden:brew")) }
            }
            propose(36, book).isCancelled shouldBe false
            gameMode = GameMode.SURVIVAL
            propose(36, BrewBlocks.item(BrewStation.KETTLE)).isCancelled shouldBe false
        }
    }

    test("a drink in a bundle, block inventory or use remainder shares the same protection") {
        withCreative {
            val bottle = BrewItems.create(BrewDrink(BrewRecipe.BEER, 9))
            val bag = ItemStack(Material.BUNDLE).apply {
                editMeta(BundleMeta::class.java) { it.setItems(listOf(bottle)) }
            }
            propose(36, bag).isCancelled shouldBe true
            val outer = mockk<BlockStateMeta>(relaxed = true)
            val box = mockk<Container>(relaxed = true)
            every { outer.hasBlockState() } returns true
            every { outer.blockState } returns box
            every { box.snapshotInventory.contents } returns arrayOf(null, bag)
            val shulker = mockk<ItemStack> {
                every { type } returns Material.SHULKER_BOX
                every { itemMeta } returns outer
            }
            BrewCreativeGuard.containsProtected(sequenceOf(shulker)) shouldBe true
            val carrier = ItemStack(Material.BREAD).apply { editMeta { it.setUseRemainder(bottle) } }
            propose(36, carrier).isCancelled shouldBe true
            (bag.itemMeta as BundleMeta).items.single() shouldBe bottle
            every { outer.blockState } throws IllegalArgumentException("Invalid snapshot")
            BrewCreativeGuard.containsProtected(sequenceOf(shulker)) shouldBe true
            propose(36, ItemStack(Material.STONE)).isCancelled shouldBe false
        }
    }

    test("server clone click, Ctrl pick on a full container, and picking a bottle from a frame are denied") {
        withCreative {
            val bottle = BrewItems.create(BrewDrink(BrewRecipe.WINE, 1))
            inventory.setItem(0, bottle)
            val copy = InventoryClickEvent(creativeView(this), InventoryType.SlotType.QUICKBAR, 36,
                ClickType.MIDDLE, InventoryAction.CLONE_STACK)
            BrewCreativeGuard.click(copy)
            copy.isCancelled shouldBe true
            inventory.getItem(0) shouldBe bottle
            val contents = mockk<Inventory>()
            every { contents.contents } returns arrayOf(bottle)
            val chest = mockk<Container>()
            every { chest.persistentDataContainer } returns ItemStack(Material.STONE).itemMeta.persistentDataContainer
            every { chest.snapshotInventory } returns contents
            val block = mockk<Block>()
            every { block.state } returns chest
            val player = this
            val pick = mockk<PlayerPickBlockEvent>(relaxed = true)
            every { pick.player } returns player
            every { pick.block } returns block
            every { pick.isIncludeData } returns true
            BrewCreativeGuard.pick(pick)
            verify { pick.isCancelled = true }
            val frame = mockk<ItemFrame>()
            every { frame.item } returns bottle
            inventory.setItemInMainHand(ItemStack(Material.STONE))
            inventory.setItemInOffHand(bottle)
            val ordinary = PlayerInteractEntityEvent(player, frame, EquipmentSlot.HAND)
            BrewCreativeGuard.frame(ordinary)
            ordinary.isCancelled shouldBe false
            val put = PlayerInteractEntityEvent(player, frame, EquipmentSlot.OFF_HAND)
            BrewCreativeGuard.frame(put)
            put.isCancelled shouldBe true
            inventory.itemInOffHand shouldBe bottle
            val framed = mockk<PlayerPickEntityEvent>(relaxed = true)
            every { framed.player } returns player
            every { framed.entity } returns frame
            every { framed.isIncludeData } returns false
            BrewCreativeGuard.pick(framed)
            verify { framed.isCancelled = true }
        }
    }

    test("opaque entity equipment is inspected by key, never by a matching word in display text") {
        val nested = """{"minecraft:entity_data":{Passengers:[{Equipment:{components:{"minecraft:custom_data":{PublicBukkitValues:{"breweryx:brewdata":"arcgarden:v1"}}}}}]}}"""
        BrewCreativeGuard.embedded(nested) shouldBe true
        BrewCreativeGuard.embedded("""{"minecraft:custom_name":"arcgarden:brew"}""") shouldBe false
        BrewCreativeGuard.embedded("""{"minecraft:block_entity_data":{PublicBukkitValues:{"arcgarden:brew_station":"KETTLE"}}}""") shouldBe true
        BrewCreativeGuard.embedded("""{"minecraft:block_entity_data":{PublicBukkitValues:{"arcgarden:brew_station":"KETTLE","arcgarden:brew_demo":1b}}}""") shouldBe false
        BrewCreativeGuard.embedded("""{"minecraft:entity_data":{"arcgarden:brew":""") shouldBe true
        BrewCreativeGuard.embedded("""{"minecraft:entity_data":{CustomName:"Обычная стойка"}}""") shouldBe false
    }
})

private fun withCreative(check: Player.() -> Unit) = failOnUnsupportedMockBukkitOperation {
    MockBukkitTestRuntime.open().use { runtime ->
        runtime.addPlayer("Brewer").apply { gameMode = GameMode.CREATIVE }.check()
    }
}

private fun creativeView(actor: Player): InventoryView = mockk {
    every { player } returns actor
    every { type } returns InventoryType.CREATIVE
    every { getInventory(any()) } returns actor.inventory
    every { convertSlot(any()) } answers { creativeSlot(firstArg()) }
    every { getItem(any()) } answers { actor.inventory.getItem(creativeSlot(firstArg())) }
    every { cursor } answers { actor.itemOnCursor }
}

private fun creativeSlot(raw: Int) = when (raw) {
    in 36..44 -> raw - 36
    45 -> 40
    else -> raw
}

private fun Player.propose(raw: Int, proposal: ItemStack) =
    InventoryCreativeEvent(creativeView(this), InventoryType.SlotType.CONTAINER, raw, proposal).also {
        BrewCreativeGuard.creative(it)
    }
