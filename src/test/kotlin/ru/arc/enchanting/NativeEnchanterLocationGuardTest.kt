package ru.arc.enchanting

import io.kotest.core.spec.style.StringSpec
import io.kotest.assertions.throwables.shouldThrow
import io.kotest.matchers.shouldBe
import io.mockk.every
import io.mockk.mockk
import io.mockk.verify
import net.kyori.adventure.text.Component
import org.bukkit.entity.Player
import org.bukkit.event.inventory.InventoryClickEvent
import org.bukkit.event.inventory.InventoryOpenEvent
import org.bukkit.inventory.Inventory
import org.bukkit.inventory.InventoryHolder
import java.util.UUID

class NativeEnchanterLocationGuardTest : StringSpec({
    "native seller cannot open outside spawn, including the same world name on another backend" {
        for ((server, world) in listOf("survival" to "rc_origin_spawn", "spawn" to "world")) {
            val (config, player, inventory) = sellerFixture(world)
            val guard = NativeEnchanterLocationGuard(config, sellerHolders(setOf(SellerHolder::class.java))) { server }
            val event = mockk<InventoryOpenEvent>(relaxed = true)
            every { event.player } returns player
            every { event.inventory } returns inventory
            guard.onOpen(event)
            verify { event.isCancelled = true }
        }
    }

    "native confirmation rechecks the world at the purchase click" {
        val (config, player, inventory) = sellerFixture("world")
        val guard = NativeEnchanterLocationGuard(config, sellerHolders(setOf(SellerHolder::class.java))) { "spawn" }
        val event = mockk<InventoryClickEvent>(relaxed = true)
        every { event.whoClicked } returns player
        every { event.view.topInventory } returns inventory
        guard.onClick(event)
        verify { event.isCancelled = true }
    }

    "9.25.1 guards only the actual seller and confirmation registered for this player" {
        val (config, player, unrelated) = sellerFixture("world")
        val id = UUID.randomUUID()
        every { player.uniqueId } returns id
        val seller = mockk<Inventory>()
        val confirmation = mockk<Inventory>()
        val shops = mutableMapOf(id to seller, UUID.randomUUID() to unrelated)
        val confirmations = mutableMapOf<UUID, Inventory>()
        val matches = sellerMaps(shops, confirmations)
        val guard = NativeEnchanterLocationGuard(config, matches) { "survival" }
        val open = mockk<InventoryOpenEvent>(relaxed = true)
        every { open.player } returns player
        every { open.inventory } returns seller
        guard.onOpen(open)
        verify(exactly = 1) { open.isCancelled = true }
        matches(player, unrelated) shouldBe false
        shops.remove(id)
        confirmations[id] = confirmation
        matches(player, seller) shouldBe false
        val click = mockk<InventoryClickEvent>(relaxed = true)
        every { click.whoClicked } returns player
        every { click.view.topInventory } returns confirmation
        guard.onClick(click)
        verify(exactly = 1) { click.isCancelled = true }
        confirmations.remove(id)
        matches(player, confirmation) shouldBe false
    }

    "unrecognised AE versions cannot borrow the seller or book contract" {
        for (version in listOf("9.24.14", "9.25.0", "9.25.1-snapshot", "9.25.2")) {
            isVerifiedAdvancedEnchantments(version) shouldBe false
            shouldThrow<IllegalArgumentException> { nativeSellerInventory(javaClass.classLoader, version) }
        }
        isVerifiedAdvancedEnchantments("9.24.15") shouldBe true
        isVerifiedAdvancedEnchantments("9.25.1") shouldBe true
    }

    "spawn purchases and unrelated inventories retain their handlers" {
        for ((world, guarded) in listOf("rc_origin_spawn" to true, "world" to false)) {
            val (config, player, inventory) = sellerFixture(world)
            val guard = NativeEnchanterLocationGuard(config, sellerHolders(if (guarded) setOf(SellerHolder::class.java) else emptySet())) { "spawn" }
            val event = mockk<InventoryOpenEvent>(relaxed = true)
            every { event.player } returns player
            every { event.inventory } returns inventory
            guard.onOpen(event)
            verify(exactly = 0) { event.isCancelled = any() }
        }
    }
})

private class SellerHolder : InventoryHolder {
    override fun getInventory(): Inventory = error("No holder inventory access expected")
}

private fun sellerFixture(world: String): Triple<EnchantingConfig, Player, Inventory> {
    val config = mockk<EnchantingConfig>()
    every { config.shopServerName } returns "spawn"
    every { config.shopWorldName } returns "rc_origin_spawn"
    every { config.text("shop.messages.spawn-only") } returns Component.text("Only at spawn")
    val player = mockk<Player>(relaxed = true)
    every { player.world.name } returns world
    val inventory = mockk<Inventory>()
    every { inventory.getHolder(false) } returns SellerHolder()
    return Triple(config, player, inventory)
}
