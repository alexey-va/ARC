package ru.arc.enchanting

import io.kotest.core.spec.style.StringSpec
import io.kotest.assertions.throwables.shouldThrow
import io.kotest.matchers.shouldBe
import io.mockk.every
import io.mockk.mockk
import io.mockk.verify
import org.bukkit.entity.Player
import org.bukkit.event.inventory.InventoryClickEvent
import org.bukkit.event.inventory.InventoryOpenEvent
import org.bukkit.inventory.Inventory
import org.bukkit.inventory.InventoryHolder
import java.util.UUID

class NativeEnchanterLocationGuardTest : StringSpec({
    "direct opens redirect even at spawn, but real item workstations stay intact" {
        val player = mockk<Player>()
        val inventory = mockk<Inventory>()
        val holder = SellerHolder()
        val event = mockk<InventoryOpenEvent>(relaxed = true)
        every { event.player } returns player
        every { event.inventory } returns inventory
        val redirects = mutableListOf<Player>()
        val guard = NativeEnchanterLocationGuard(sellerHolders(setOf(SellerHolder::class.java))) { redirects += it }
        every { inventory.getHolder(false) } returns holder
        guard.onOpen(event)
        every { inventory.getHolder(false) } returns null
        guard.onOpen(event)
        redirects shouldBe listOf(player)
        verify(exactly = 1) { event.isCancelled = true }
    }

    "cancelled native opens clean only their own marker, stale confirmation clicks cannot charge" {
        val player = mockk<Player>()
        val id = UUID.randomUUID()
        every { player.uniqueId } returns id
        val seller = mockk<Inventory>()
        val confirmation = mockk<Inventory>()
        val unrelated = mockk<Inventory>()
        val otherId = UUID.randomUUID()
        val shops = mutableMapOf(id to seller, otherId to unrelated)
        val confirmations = mutableMapOf(id to confirmation)
        val markers = sellerMaps(shops, confirmations)
        val guard = NativeEnchanterLocationGuard(markers) {}
        val open = mockk<InventoryOpenEvent>(relaxed = true)
        every { open.player } returns player
        every { open.inventory } returns seller
        guard.onOpen(open)
        verify(exactly = 1) { open.isCancelled = true }
        shops shouldBe mapOf(otherId to unrelated)
        markers.matches(player, unrelated) shouldBe false
        markers.matches(player, confirmation) shouldBe true
        val click = mockk<InventoryClickEvent>(relaxed = true)
        every { click.whoClicked } returns player
        every { click.view.topInventory } returns confirmation
        guard.onClick(click)
        every { click.view.topInventory } returns unrelated
        guard.onClick(click)
        verify(exactly = 1) { click.isCancelled = true }
        every { open.inventory } returns confirmation
        guard.onOpen(open)
        confirmations.isEmpty() shouldBe true
    }

    "unrecognised AE versions cannot borrow the seller or book contract" {
        for (version in listOf("9.24.14", "9.25.0", "9.25.1-snapshot", "9.25.2")) {
            isVerifiedAdvancedEnchantments(version) shouldBe false
            shouldThrow<IllegalArgumentException> { nativeSellerInventory(javaClass.classLoader, version) }
        }
        isVerifiedAdvancedEnchantments("9.24.15") shouldBe true
        isVerifiedAdvancedEnchantments("9.25.1") shouldBe true
    }
})

private class SellerHolder : InventoryHolder {
    override fun getInventory(): Inventory = error("No holder inventory access expected")
}
