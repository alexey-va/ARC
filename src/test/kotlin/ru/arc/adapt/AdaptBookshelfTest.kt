package ru.arc.adapt

import art.arcane.adapt.Adapt
import art.arcane.adapt.AdaptConfig
import art.arcane.adapt.api.protection.Protector
import art.arcane.adapt.api.world.AdaptPlayer
import io.kotest.core.spec.style.StringSpec
import io.kotest.matchers.shouldBe
import io.mockk.every
import io.mockk.mockk
import org.bukkit.Material
import org.bukkit.block.BlockFace
import org.bukkit.entity.Player
import org.bukkit.event.EventHandler
import org.bukkit.event.EventPriority
import org.bukkit.event.Listener
import org.bukkit.event.block.Action
import org.bukkit.event.player.PlayerInteractEvent
import org.bukkit.inventory.EquipmentSlot
import org.bukkit.inventory.ItemStack
import ru.arc.paper.testing.MockBukkitTestRuntime

@Suppress("DEPRECATION")
class AdaptBookshelfTest : StringSpec({
    "both hands are intercepted before Adapt's monitor, and closing restores the provider" {
        MockBukkitTestRuntime.open().use { paper ->
            val shelf = BookshelfFixture(paper)
            var nativeClicks = 0
            paper.server.pluginManager.registerEvents(object : Listener {
                @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
                fun observe(event: PlayerInteractEvent) {
                    if (event.clickedBlock == shelf.block) nativeClicks++
                }
            }, shelf.owner)

            shelf.binding.use {
                shelf.click().isCancelled shouldBe true
                shelf.click(hand = EquipmentSlot.OFF_HAND).isCancelled shouldBe true
                shelf.opened shouldBe listOf(shelf.player)
                nativeClicks shouldBe 0
            }
            shelf.click().isCancelled shouldBe false
            nativeClicks shouldBe 1
            shelf.opened.size shouldBe 1
        }
    }

    "placement, sneaking, denied interactions and stale profiles do not open skills" {
        MockBukkitTestRuntime.open().use { paper ->
            with(BookshelfFixture(paper)) {
                binding.use {
                    click(cancelled = true).isCancelled shouldBe true
                    val probe = object : PlayerInteractEvent(
                        player, Action.RIGHT_CLICK_BLOCK, null, block, BlockFace.NORTH, EquipmentSlot.HAND,
                    ) {
                        override fun getEventName() = "VolmLibProtectionProbe"
                    }
                    paper.callEvent(probe).isCancelled shouldBe false
                    click(face = BlockFace.UP).isCancelled shouldBe false
                    click(face = BlockFace.DOWN).isCancelled shouldBe false
                    player.isSneaking = true
                    click().isCancelled shouldBe false
                    player.isSneaking = false
                    player.inventory.setItemInMainHand(ItemStack(Material.STONE))
                    click().isCancelled shouldBe false
                    player.inventory.setItemInMainHand(ItemStack(Material.PAPER))
                    player.inventory.setItemInOffHand(ItemStack(Material.DIRT))
                    click().isCancelled shouldBe false
                    player.inventory.setItemInOffHand(null)
                    every { guard.canInteract(player, block.location, null) } returns false
                    click().isCancelled shouldBe false
                    every { guard.canInteract(player, block.location, null) } returns true
                    every { online.isRuntimeReady } returns false
                    click().isCancelled shouldBe false
                    every { online.isRuntimeReady } returns true
                    every { online.player } returns mockk<Player>()
                    click().isCancelled shouldBe false
                    every { online.player } returns player
                    every { config.adaptActivatorMaterial } returns Material.STONE
                    click().isCancelled shouldBe false
                    opened.size shouldBe 0

                    every { config.adaptActivatorMaterial } returns Material.BOOKSHELF
                    every { config.isAdaptActivatorAllowVerticalFaces } returns true
                    click(face = BlockFace.UP).isCancelled shouldBe true
                    opened shouldBe listOf(player)
                }
            }
        }
    }
})

private class BookshelfFixture(private val paper: MockBukkitTestRuntime) {
    val owner = paper.createSimplePlugin("ShelfTest")
    val block = paper.addSimpleWorld("skills").getChunkAt(0, 0).getBlock(4, 80, 4)
    val player = paper.addPlayer("Reader")
    val online = mockk<AdaptPlayer>()
    val guard = mockk<Protector>()
    val config = mockk<AdaptConfig>()
    val opened = mutableListOf<Player>()
    val binding: AutoCloseable

    init {
        block.type = Material.BOOKSHELF
        val adapt = mockk<Adapt>()
        every { adapt.isEnabled } returns true
        every { adapt.adaptServer.getOnlineAdaptPlayer(player.uniqueId) } returns online
        every { online.isRuntimeReady } returns true
        every { online.player } returns player
        every { adapt.protectorRegistry.defaultProtectors } returns listOf(guard)
        every { guard.canInteract(player, block.location, null) } returns true
        every { config.adaptActivatorMaterial } returns Material.BOOKSHELF
        every { config.isAdaptActivatorAllowVerticalFaces } returns false
        binding = bindAdaptBookshelf(owner, adapt, { opened.add(it) }) { config }
    }

    fun click(
        hand: EquipmentSlot = EquipmentSlot.HAND,
        face: BlockFace = BlockFace.NORTH,
        cancelled: Boolean = false,
    ) = paper.callEvent(
        PlayerInteractEvent(player, Action.RIGHT_CLICK_BLOCK, null, block, face, hand)
            .also { if (cancelled) it.isCancelled = true },
    )
}
