package ru.arc.backpacks

import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.shouldBe
import org.bukkit.Material
import org.bukkit.block.BlockFace
import org.bukkit.event.Event
import org.bukkit.event.block.Action
import org.bukkit.event.player.PlayerInteractEvent
import org.bukkit.inventory.EquipmentSlot
import org.bukkit.inventory.ItemStack
import ru.arc.paper.testing.MockBukkitTestRuntime

class BackpackPlacementGestureTest : FunSpec({
    test("sneaking empty-hand placement honors the block result and uses only the main-hand top-face click") {
        MockBukkitTestRuntime.open().use { paper ->
            val player = paper.addPlayer("Backpacker")
            val block = player.world.getBlockAt(0, 64, 0).apply { type = Material.STONE }
            player.isSneaking = true

            fun interact(
                item: ItemStack? = null,
                hand: EquipmentSlot = EquipmentSlot.HAND,
                face: BlockFace = BlockFace.UP,
            ) = PlayerInteractEvent(player, Action.RIGHT_CLICK_BLOCK, item, block, face, hand)

            val empty = interact().apply { setUseItemInHand(Event.Result.DENY) }
            empty.acceptsBackpackPlacement(fromWorn = true) shouldBe true
            empty.setUseInteractedBlock(Event.Result.DENY)
            empty.acceptsBackpackPlacement(fromWorn = true) shouldBe false

            val held = interact(ItemStack(Material.PAPER))
            held.acceptsBackpackPlacement(fromWorn = false) shouldBe true
            held.acceptsBackpackPlacement(fromWorn = true) shouldBe false
            held.setUseItemInHand(Event.Result.DENY)
            held.acceptsBackpackPlacement(fromWorn = false) shouldBe false

            interact(hand = EquipmentSlot.OFF_HAND).acceptsBackpackPlacement(fromWorn = true) shouldBe false
            interact(face = BlockFace.NORTH).acceptsBackpackPlacement(fromWorn = true) shouldBe false
            player.isSneaking = false
            interact().acceptsBackpackPlacement(fromWorn = true) shouldBe false
        }
    }
})
