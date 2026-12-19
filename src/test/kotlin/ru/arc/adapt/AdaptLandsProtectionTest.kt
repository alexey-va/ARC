package ru.arc.adapt

import art.arcane.adapt.Adapt
import art.arcane.adapt.api.protection.Protector
import art.arcane.adapt.api.protection.ProtectorRegistry
import io.kotest.core.spec.style.StringSpec
import io.kotest.matchers.shouldBe
import io.mockk.every
import io.mockk.just
import io.mockk.mockk
import io.mockk.mockkObject
import io.mockk.runs
import io.mockk.verify
import io.mockk.verifyOrder
import me.angeschossen.lands.api.LandsIntegration
import me.angeschossen.lands.api.flags.type.Flags
import me.angeschossen.lands.api.flags.type.RoleFlag
import me.angeschossen.lands.api.land.Area
import me.angeschossen.lands.api.land.LandWorld
import me.angeschossen.lands.api.player.LandPlayer
import org.bukkit.Location
import org.bukkit.Material
import org.bukkit.World
import org.bukkit.block.Block
import org.bukkit.entity.Animals
import org.bukkit.entity.Monster
import org.bukkit.entity.Player
import org.bukkit.inventory.ItemStack
import org.bukkit.plugin.Plugin
import org.bukkit.plugin.java.JavaPlugin
import ru.arc.paper.testing.MockBukkitTestRuntime
import ru.arc.pvp.LandsPvpFlag
import java.util.UUID

class AdaptLandsProtectionTest : StringSpec({
    // Lands initializes these on startup. Give each flag a distinct identity in the API-only fixture.
    val flags = listOf("LAND_ENTER", "BLOCK_BREAK", "BLOCK_PLACE", "INTERACT_CONTAINER", "INTERACT_GENERAL",
        "ATTACK_PLAYER", "ATTACK_ANIMAL", "ATTACK_MONSTER").map { Flags::class.java.getField(it) }
    val originals = flags.associateWith { it.get(null) }
    beforeSpec { flags.forEach { it.set(null, mockk<RoleFlag>()) } }
    afterSpec { originals.forEach { (field, original) -> field.set(null, original) } }

    "binding keeps the native protectors and refreshes the Adapt cache after unregistering only our guard" {
        val owner = mockk<JavaPlugin>()
        val adapt = mockk<Adapt>()
        val registry = mockk<ProtectorRegistry>()
        val native = mockk<Protector>()
        val added = mutableListOf<Protector>()
        every { adapt.isEnabled } returns true
        every { adapt.protectorRegistry } returns registry
        every { adapt.adaptServer.skillRegistry.allSkills } returns emptyList()
        every { registry.registerProtector(capture(added)) } just runs
        every { registry.defaultProtectors } answers { listOf(native) + added }
        every { registry.unregisterProtector(any()) } just runs
        bindAdaptLandsProtection(owner, adapt, null) shouldBe null
        val binding = checkNotNull(bindAdaptLandsProtection(owner, adapt, mockk()))
        val guard = added.single()
        guard.name shouldBe "Lands"
        guard.isEnabledByDefault shouldBe true
        binding.close()
        verifyOrder {
            registry.unregisterProtector(guard)
            adapt.adaptServer.skillRegistry.allSkills
        }
        verify(exactly = 0) { registry.unregisterProtector(native) }
    }

    "block and inventory effects respect the target area, material and native interaction flag" {
        MockBukkitTestRuntime.open().use {
            with(AdaptClaims()) {
                every { claims.hasRoleFlag(actor, at, Flags.BLOCK_BREAK, Material.CHEST, false) } returns true
                every { claims.hasRoleFlag(actor, at, Flags.BLOCK_PLACE, Material.OAK_LOG, false) } returns false
                every { claims.hasRoleFlag(actor, at, Flags.INTERACT_CONTAINER, Material.CHEST, false) } returns false
                every { integration.flagRegistry.getInteract(block, hand) } returns Flags.INTERACT_CONTAINER
                guard.checkRegion(player, at, null) shouldBe true
                guard.canBlockBreak(player, at, null) shouldBe true
                guard.canBlockPlace(player, at, null) shouldBe false
                guard.canInteract(player, at, null) shouldBe false
                guard.canAccessChest(player, at, null) shouldBe false
                verify(exactly = 2) { claims.hasRoleFlag(actor, at, Flags.INTERACT_CONTAINER, Material.CHEST, false) }
                every { claims.hasRoleFlag(actor, at, Flags.BLOCK_PLACE, Material.OAK_LOG, false) } returns true
                every { claims.hasRoleFlag(actor, at, Flags.INTERACT_CONTAINER, Material.CHEST, false) } returns true
                guard.canBlockPlace(player, at, null) shouldBe true
                guard.canAccessChest(player, at, null) shouldBe true
                every { area.canEnter(actor, false) } returns false
                guard.checkRegion(player, at, null) shouldBe false
                guard.canBlockBreak(player, at, null) shouldBe false
            }
        }
    }

    "world mismatch, unloaded negative chunk and invalid height never access the block or Lands" {
        MockBukkitTestRuntime.open().use {
            with(AdaptClaims()) {
                guard.canBlockBreak(player, Location(mockk(), 1.0, 64.0, 2.0), null) shouldBe false
                guard.canBlockBreak(player, at.clone().apply { y = 320.0 }, null) shouldBe false
                every { world.isChunkLoaded(-1, -2) } returns false
                guard.canInteract(player, at, null) shouldBe false
                guard.canAccessChest(player, at, null) shouldBe false
                verify(exactly = 0) {
                    world.getBlockAt(any<Location>())
                    world.getChunkAt(any<Int>(), any<Int>())
                    integration.getWorld(any<World>())
                }
            }
        }
    }

    "only unmanaged worlds bypass Lands, while missing actors, provider failures and retired guards deny" {
        MockBukkitTestRuntime.open().use {
            with(AdaptClaims()) {
                every { integration.getWorld(world) } returns null
                guard.canBlockBreak(player, at, null) shouldBe true
                every { integration.getWorld(world) } returns claims
                every { claims.getArea(-1, 65, -17) } returns null
                every { claims.hasWildernessRoleFlag(actor, at, Flags.LAND_ENTER, false) } returns true
                every { claims.hasRoleFlag(actor, at, Flags.BLOCK_BREAK, Material.CHEST, false) } returns false
                guard.canBlockBreak(player, at, null) shouldBe false
                every { integration.getLandPlayer(id) } returns null
                guard.checkRegion(player, at, null) shouldBe false
                every { integration.getLandPlayer(id) } throws IllegalStateException("not ready")
                guard.checkRegion(player, at, null) shouldBe false
                every { integration.getLandPlayer(id) } throws NoSuchMethodError("incompatible API")
                guard.checkRegion(player, at, null) shouldBe false
                every { integration.getLandPlayer(id) } returns actor
                guard.checkRegion(player, at, null) shouldBe true
                every { lands.isEnabled } returns false
                guard.checkRegion(player, at, null) shouldBe false
                every { lands.isEnabled } returns true
                guard.unregister()
                guard.checkRegion(player, at, null) shouldBe false
            }
        }
    }

    "ranged PVP needs both ends and unknown PVE victims cannot bypass animal protection" {
        MockBukkitTestRuntime.open().use {
            with(AdaptClaims()) {
                val origin = Location(world, 4.0, 70.0, 4.0)
                every { player.location } returns origin
                every { world.getPVP() } returns true
                every { claims.hasRoleFlag(actor, at, Flags.ATTACK_PLAYER, null, false) } returns true
                every { claims.hasRoleFlag(actor, origin, Flags.ATTACK_PLAYER, null, false) } returnsMany listOf(false, true)
                mockkObject(LandsPvpFlag) {
                    every { LandsPvpFlag.prohibits(origin) } returns false
                    every { LandsPvpFlag.prohibits(at) } returns false
                    guard.canPVP(player, at, null) shouldBe false
                    guard.canPVP(player, at, null) shouldBe true
                    every { LandsPvpFlag.prohibits(at) } returns true
                    guard.canPVP(player, at, null) shouldBe false
                }
                val animal = mockk<Animals>()
                val monster = mockk<Monster>()
                listOf(animal, monster).forEach { victim ->
                    every { victim.isValid } returns true
                    every { victim.location } returns at
                }
                every { claims.hasRoleFlag(actor, at, Flags.ATTACK_MONSTER, null, false) } returns true
                every { claims.hasRoleFlag(actor, at, Flags.ATTACK_ANIMAL, null, false) } returns false
                guard.canPVE(player, monster, null) shouldBe true
                guard.canPVE(player, animal, null) shouldBe false
                guard.canPVE(player, at, null) shouldBe false
                every { claims.hasRoleFlag(actor, at, Flags.ATTACK_ANIMAL, null, false) } returns true
                guard.canPVE(player, at, null) shouldBe true
            }
        }
    }
})

private class AdaptClaims {
    val world = mockk<World>()
    val at = Location(world, -0.5, 65.0, -16.5)
    val block = mockk<Block>()
    val player = mockk<Player>()
    val id = UUID.randomUUID()
    val hand = mockk<ItemStack>()
    val integration = mockk<LandsIntegration>()
    val claims = mockk<LandWorld>()
    val area = mockk<Area>()
    val actor = mockk<LandPlayer>()
    val lands = mockk<Plugin>()
    private val owner = mockk<Plugin>()
    private val adapt = mockk<Plugin>()
    val guard = AdaptLandsProtection(owner, adapt, lands) { integration }

    init {
        every { owner.logger } returns mockk(relaxed = true)
        every { owner.isEnabled } returns true
        every { adapt.isEnabled } returns true
        every { lands.isEnabled } returns true
        every { player.isOnline } returns true
        every { player.world } returns world
        every { player.uniqueId } returns id
        every { player.inventory.itemInMainHand } returns hand
        every { hand.type } returns Material.OAK_LOG
        every { world.uid } returns UUID.randomUUID()
        every { world.isChunkLoaded(-1, -2) } returns true
        every { world.worldBorder.isInside(any()) } returns true
        every { world.minHeight } returns -64
        every { world.maxHeight } returns 320
        every { world.getBlockAt(at) } returns block
        every { block.type } returns Material.CHEST
        every { integration.getWorld(world) } returns claims
        every { integration.getLandPlayer(id) } returns actor
        every { claims.getArea(-1, 65, -17) } returns area
        every { area.canEnter(actor, false) } returns true
    }
}
