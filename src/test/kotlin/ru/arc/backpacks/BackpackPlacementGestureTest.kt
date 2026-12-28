package ru.arc.backpacks

import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.shouldBe
import org.bukkit.GameMode
import org.bukkit.Material
import org.bukkit.block.BlockFace
import org.bukkit.event.Event
import org.bukkit.event.block.Action
import org.bukkit.event.player.PlayerInteractEvent
import org.bukkit.inventory.EquipmentSlot
import org.bukkit.inventory.ItemStack
import ru.arc.paper.testing.MockBukkitTestRuntime

class BackpackPlacementGestureTest : FunSpec({
    test("only a deliberate sneaking empty main-hand air swing opens the worn bag in survival and creative") {
        MockBukkitTestRuntime.open().use { paper ->
            val player = paper.addPlayer("Wearer")
            fun swing(action: Action = Action.LEFT_CLICK_AIR, hand: EquipmentSlot = EquipmentSlot.HAND) =
                PlayerInteractEvent(player, action, null, null, BlockFace.SELF, hand).apply {
                    setUseInteractedBlock(Event.Result.DENY)
                }
            for (mode in listOf(GameMode.SURVIVAL, GameMode.CREATIVE)) {
                player.gameMode = mode
                player.isSneaking = true
                swing().acceptsWornBackpackOpen(null) shouldBe true
                swing().acceptsWornBackpackOpen(player.ticksLived) shouldBe false
                swing().acceptsWornBackpackOpen(player.ticksLived - 1) shouldBe false
                swing().acceptsWornBackpackOpen(player.ticksLived - 2) shouldBe true
                swing(hand = EquipmentSlot.OFF_HAND).acceptsWornBackpackOpen(null) shouldBe false
                swing(Action.RIGHT_CLICK_AIR).acceptsWornBackpackOpen(null) shouldBe false
                player.inventory.setItemInMainHand(ItemStack(Material.PAPER))
                swing().acceptsWornBackpackOpen(null) shouldBe false
                player.inventory.setItemInMainHand(ItemStack.empty())
                player.isSneaking = false
                swing().acceptsWornBackpackOpen(null) shouldBe false
            }
            player.gameMode = GameMode.SPECTATOR
            player.isSneaking = true
            swing().acceptsWornBackpackOpen(null) shouldBe false
        }
    }

    test("both held and worn placement require a sneaking main-hand click on an allowed top face") {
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

            for (mode in listOf(GameMode.SURVIVAL, GameMode.CREATIVE)) {
                player.gameMode = mode
                for (fromWorn in listOf(true, false)) {
                    val item = if (fromWorn) null else ItemStack(Material.PAPER)
                    player.isSneaking = true
                    interact(item).acceptsBackpackPlacement(fromWorn) shouldBe true
                    interact(item, hand = EquipmentSlot.OFF_HAND).acceptsBackpackPlacement(fromWorn) shouldBe false
                    interact(item, face = BlockFace.NORTH).acceptsBackpackPlacement(fromWorn) shouldBe false
                    interact(item).apply { setUseInteractedBlock(Event.Result.DENY) }
                        .acceptsBackpackPlacement(fromWorn) shouldBe false
                    player.isSneaking = false
                    interact(item).acceptsBackpackPlacement(fromWorn) shouldBe false
                }
            }
        }
    }

    test("only sneak use equips a placed pack and staff cannot open or configure another player's pack") {
        MockBukkitTestRuntime.open().use { paper ->
            val owner = paper.addPlayer("Owner")
            val guest = paper.addPlayer("Guest")
            val id = owner.uniqueId
            for (mode in listOf(GameMode.SURVIVAL, GameMode.CREATIVE)) {
                owner.gameMode = mode
                owner.isSneaking = false
                owner.placedBackpackAction(id, rightClick = true) shouldBe PlacedBackpackAction.OPEN
                owner.placedBackpackAction(id, rightClick = false) shouldBe PlacedBackpackAction.SETTINGS
                owner.isSneaking = true
                owner.placedBackpackAction(id, rightClick = true) shouldBe PlacedBackpackAction.WEAR
                owner.placedBackpackAction(id, rightClick = false) shouldBe PlacedBackpackAction.SETTINGS
            }

            guest.isSneaking = true
            guest.placedBackpackAction(id, rightClick = true) shouldBe null
            guest.addAttachment(paper.createSimplePlugin("BackpackGestureTest"), "arc.admin", true)
            guest.placedBackpackAction(id, rightClick = true) shouldBe PlacedBackpackAction.ADMIN_PICK_UP
            guest.placedBackpackAction(id, rightClick = false) shouldBe null
            guest.isSneaking = false
            guest.placedBackpackAction(id, rightClick = true) shouldBe null
            guest.placedBackpackAction(id, rightClick = false) shouldBe null
            guest.gameMode = GameMode.SPECTATOR
            guest.isSneaking = true
            guest.placedBackpackAction(id, rightClick = true) shouldBe null
        }
    }
})
