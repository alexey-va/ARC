package ru.arc.survival

import io.kotest.core.spec.style.StringSpec
import io.kotest.matchers.shouldBe
import io.mockk.every
import io.mockk.mockk
import io.mockk.verify
import io.papermc.paper.event.player.PrePlayerAttackEntityEvent
import net.kyori.adventure.text.Component
import org.bukkit.Location
import org.bukkit.Material
import org.bukkit.block.Block
import org.bukkit.block.BlockFace
import org.bukkit.entity.Projectile
import org.bukkit.event.block.BlockBreakEvent
import org.bukkit.event.block.BlockFromToEvent
import org.bukkit.event.block.BlockPistonExtendEvent
import org.bukkit.event.block.BlockPlaceEvent
import org.bukkit.event.entity.EntityDamageByEntityEvent
import org.bukkit.inventory.EquipmentSlot
import org.bukkit.inventory.ItemStack
import ru.arc.dungeons.api.ArcPvpService.Result
import ru.arc.helpcenter.ServerWarp
import ru.arc.paper.protection.PaperBlockProtection
import ru.arc.paper.testing.MockBukkitTestRuntime
import ru.arc.pvp.PvpPolicy

class EndWarpPlatformTest : StringSpec({
    "only the Survival pad and its airspace reject player and automated builds" {
        MockBukkitTestRuntime.open().use { paper ->
            val plugin = paper.createSimplePlugin("EndPlatform")
            val world = paper.addSimpleWorld("world_the_end")
            val other = paper.addSimpleWorld("mining")
            val player = paper.addPlayer("traveler")
            player.isOp = false
            fun place(block: Block) = paper.callEvent(
                BlockPlaceEvent(block, block.state, block.getRelative(BlockFace.DOWN), ItemStack(Material.STONE),
                    player, true, EquipmentSlot.HAND),
            ).isCancelled
            val center = world.getBlockAt(0, 51, 0)
            center.type = Material.BEDROCK
            ServerWarp.END.destination.toLocation() shouldBe Location(world, 0.5, 52.0, 0.5)
            EndWarpPlatform.install(plugin, "spawn")
            PaperBlockProtection.isProtected(center) shouldBe false
            place(center.getRelative(BlockFace.UP)) shouldBe false
            EndWarpPlatform.install(plugin, "survival")
            paper.callEvent(BlockBreakEvent(center, player)).isCancelled shouldBe true
            for (x in -4..4) for (z in -4..4) {
                val inside = x in -3..3 && z in -3..3
                val block = world.getBlockAt(x, 52, z)
                PaperBlockProtection.isProtected(block) shouldBe inside
                PaperBlockProtection.isProtected(world.uid, x, 50, z) shouldBe false
                PaperBlockProtection.isProtected(world.uid, x, 200, z) shouldBe inside
                PaperBlockProtection.isProtected(other.uid, x, 52, z) shouldBe false
            }
            place(world.getBlockAt(-3, 52, 3)) shouldBe true
            place(world.getBlockAt(3, 120, -3)) shouldBe true
            place(world.getBlockAt(4, 52, 3)) shouldBe false
            place(world.getBlockAt(-4, 52, -3)) shouldBe false
            place(world.getBlockAt(0, 50, 0)) shouldBe false
            place(other.getBlockAt(0, 52, 0)) shouldBe false
            val edge = world.getBlockAt(-4, 52, 0)
            paper.callEvent(BlockFromToEvent(edge, BlockFace.EAST)).isCancelled shouldBe true
            paper.callEvent(BlockFromToEvent(edge, BlockFace.NORTH)).isCancelled shouldBe false
            paper.callEvent(BlockPistonExtendEvent(edge, emptyList(), BlockFace.EAST)).isCancelled shouldBe true
            paper.callEvent(BlockPistonExtendEvent(edge.getRelative(BlockFace.WEST), listOf(edge), BlockFace.EAST))
                .isCancelled shouldBe true
            paper.callEvent(BlockPistonExtendEvent(edge, emptyList(), BlockFace.NORTH)).isCancelled shouldBe false
        }
    }

    "melee, arrows and spell eligibility respect both sides of the border without protecting the sky" {
        MockBukkitTestRuntime.open().use { paper ->
            val world = paper.addSimpleWorld("world_the_end")
            val other = paper.addSimpleWorld("vanilla")
            val a = paper.addPlayer("archer")
            val b = paper.addPlayer("traveler")
            val arrow = mockk<Projectile>()
            every { arrow.shooter } returns a
            val hit = mockk<EntityDamageByEntityEvent>(relaxed = true)
            every { hit.entity } returns b
            every { hit.damager } returns arrow
            every { hit.damageSource.causingEntity } returns a
            val swing = mockk<PrePlayerAttackEntityEvent>(relaxed = true)
            every { swing.player } returns b
            every { swing.attacked } returns a
            every { swing.willAttack() } returns true
            PvpPolicy({ false }, { _, _, _ -> Result.ALLOWED }, { Component.text(it.name) },
                endWarp = EndWarpPlatform::blocksPvp).use { policy ->
                a.teleport(Location(world, -3.1, 52.0, 0.0))
                b.teleport(Location(world, 3.99, 52.0, -3.0))
                policy.check(a, b, arrow) shouldBe Result.END_WARP
                policy.check(b, a, b) shouldBe Result.END_WARP
                a.nextMessage() shouldBe null
                policy.onPreAttack(swing)
                policy.onDamage(hit)
                verify(exactly = 1) { swing.isCancelled = true }
                verify(exactly = 1) { hit.isCancelled = true }
                a.nextMessage() shouldBe "END_WARP"
                b.nextMessage() shouldBe "END_WARP"
                for (location in listOf(Location(world, 4.0, 52.0, 0.0), Location(world, 0.0, 58.0, 0.0),
                    Location(world, 0.0, 50.0, 0.0), Location(other, 0.5, 52.0, 0.5))) {
                    b.teleport(location)
                    policy.check(a, b, arrow) shouldBe Result.ALLOWED
                }
            }
        }
    }
})
