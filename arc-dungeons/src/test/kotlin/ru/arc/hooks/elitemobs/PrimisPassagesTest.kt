package ru.arc.hooks.elitemobs

import com.magmaguy.elitemobs.api.EliteMobDamagedEvent
import com.magmaguy.elitemobs.api.EliteMobRemoveEvent
import com.magmaguy.elitemobs.api.EliteMobSpawnEvent
import com.magmaguy.elitemobs.api.internal.RemovalReason
import com.magmaguy.elitemobs.mobconstructor.custombosses.RegionalBossEntity
import com.magmaguy.elitemobs.mobconstructor.custombosses.transitiveblocks.TransitiveBlock
import com.magmaguy.elitemobs.mobconstructor.custombosses.transitiveblocks.TransitiveBossBlock
import io.kotest.core.spec.style.StringSpec
import io.kotest.matchers.shouldBe
import io.mockk.every
import io.mockk.mockk
import org.bukkit.Bukkit
import org.bukkit.GameMode
import org.bukkit.Location
import org.bukkit.Material
import org.bukkit.damage.DamageSource
import org.bukkit.entity.LivingEntity
import org.bukkit.event.entity.EntityDamageEvent
import org.bukkit.util.Vector
import ru.arc.paper.testing.MockBukkitTestRuntime

class PrimisPassagesTest : StringSpec({
    "ice mage can be hit at a stuck gate and only victory opens the distant ice wall" {
        MockBukkitTestRuntime.open().use { paper ->
            val world = paper.server.addSimpleWorld("em_primis")
            val plugin = paper.createSimplePlugin("PrimisTest")
            paper.server.pluginManager.registerEvents(TransitiveBossBlock(), plugin)
            paper.server.pluginManager.registerEvents(PrimisPassages, plugin)
            val player = paper.server.addPlayer()
            val gate = world.getBlockAt(1104, 37, 573)
            val wall = world.getBlockAt(1074, 22, 527)
            val boss = mockk<RegionalBossEntity>(relaxed = true)
            val body = mockk<LivingEntity>()
            every { boss.livingEntity } returns body
            every { boss.customBossesConfigFields.filename } returns "primis_ice_mage_p2.yml"
            every { boss.spawnLocation } returns Location(world, 1095.5, 38.5, 573.5)
            val door = Vector(8.5, -1.5, -0.5)
            val air = Bukkit.createBlockData(Material.AIR)
            val closed = TransitiveBlock(Bukkit.createBlockData(Material.DARK_OAK_FENCE_GATE), door)
            var spawn = listOf(closed)
            every { boss.onSpawnTransitiveBlocks } answers { spawn }
            every { boss.onSpawnTransitiveBlocks = any() } answers { spawn = firstArg() }
            every { boss.onRemoveTransitiveBlocks } returns listOf(
                TransitiveBlock(air, Vector(-21.5, -16.5, -46.5)), TransitiveBlock(air, door),
            )
            val source = mockk<DamageSource> {
                every { causingEntity } returns player
                every { directEntity } returns player
            }
            for (mode in listOf(GameMode.SURVIVAL, GameMode.CREATIVE)) {
                player.gameMode = mode
                player.teleport(Location(world, 1104.1, 37.0, 573.5))
                gate.type = Material.DARK_OAK_FENCE_GATE
                wall.type = Material.ICE
                spawn = listOf(closed)
                val hit = EntityDamageEvent(body, EntityDamageEvent.DamageCause.MAGIC, source, 5.0)
                paper.callEvent(hit).isCancelled shouldBe false
                paper.callEvent(EliteMobDamagedEvent(boss, hit, 5.0)).isCancelled shouldBe false
                paper.callEvent(EliteMobSpawnEvent(boss)).isCancelled shouldBe false
                gate.type shouldBe Material.AIR
                wall.type shouldBe Material.ICE
                paper.callEvent(EliteMobRemoveEvent(boss, RemovalReason.PHASE_BOSS_RESET))
                wall.type shouldBe Material.ICE
                paper.callEvent(EliteMobRemoveEvent(boss, RemovalReason.DEATH))
                wall.type shouldBe Material.AIR
            }
        }
    }

    "only the three Primis combat phases reuse matching air, preserving scenery and other worlds" {
        MockBukkitTestRuntime.open().use {
            val boss = mockk<RegionalBossEntity>(relaxed = true)
            val closed = TransitiveBlock(Bukkit.createBlockData(Material.BARRIER), Vector(0, 1, 0))
            val floor = TransitiveBlock(Bukkit.createBlockData(Material.STONE), Vector(0, 0, 0))
            val air = TransitiveBlock(Bukkit.createBlockData(Material.AIR), closed.relativeLocation)
            val trim = TransitiveBlock(Bukkit.createBlockData(Material.DEEPSLATE), floor.relativeLocation)
            every { boss.onRemoveTransitiveBlocks } returns listOf(air, trim)
            var spawn = listOf(closed, floor)
            every { boss.onSpawnTransitiveBlocks } answers { spawn }
            every { boss.onSpawnTransitiveBlocks = any() } answers { spawn = firstArg() }
            fun check(world: String, phase: String, open: Boolean) {
                every { boss.spawnLocation.world.name } returns world
                every { boss.customBossesConfigFields.filename } returns phase
                spawn = listOf(closed, floor)
                PrimisPassages.onSpawn(EliteMobSpawnEvent(boss))
                spawn shouldBe listOf(if (open) air else closed, floor)
            }
            check("em_primis", "primis_crystaline_summoner_p2.yml", true)
            check("em_primis", "primis_mountain_pass_guardian_p2.yml", true)
            check("em_primis", "primis_ice_mage.yml", false)
            check("em_primis", "unrelated_p2.yml", false)
            check("other", "primis_ice_mage_p2.yml", false)
        }
    }
})
