package ru.arc.staffspells

import io.kotest.core.spec.style.FreeSpec
import io.kotest.matchers.shouldBe
import io.mockk.every
import io.mockk.slot
import io.mockk.verify
import net.kyori.adventure.text.Component
import org.bukkit.Material
import org.bukkit.event.player.PlayerQuitEvent
import java.util.UUID

class StaffSpellArsenalTest : FreeSpec({
    "new cover severs the complete Prism route even while the caster can still see its target" {
        withStaffHarness { h ->
            val scenes = recordArsenalCustomScenes(h)
            val world = h.paper.addSimpleWorld("prism-severed-route")
            for (x in -2..4) for (z in 0..12) world.getBlockAt(x, 63, z).type = Material.STONE
            val player = h.player("prism-severed-route", world, StaffSpell.PRISM)
            val target = h.zombie(world, .5, 8.0)
            h.controller.start()
            h.controller.cast(player, StaffCastInput.SECONDARY, 0.0)
            h.scheduler.tick(10)
            h.hits shouldBe emptyList()
            val original = scenes.single().geometry(8)
            original.count { it.identity!!.contains(":beam:") } shouldBe 2
            original.any { it.identity == "prism:refract:mirror:0" } shouldBe true

            world.getBlockAt(1, 65, 4).type = Material.STONE
            visible(player.eyeLocation, target) shouldBe true
            h.scheduler.tick(2)

            val severed = scenes.single().geometry
            severed(8).map { it.identity } shouldBe listOf("prism:refract:beam:0")
            (severed(28).single().scale.x < severed(8).single().scale.x) shouldBe true
            verify(exactly = 0) { h.effects.updateCustom(any(), any(), any()) }
            h.scheduler.tick(30)
            h.hits shouldBe emptyList()
        }
    }

    "Prism primary tracks a moving selected target until its beam arrives and hits it once" {
        withStaffHarness { h ->
            val world = h.paper.addSimpleWorld("prism-moving-target")
            val player = h.player("prism-moving-target", world, StaffSpell.PRISM)
            val target = h.zombie(world, .5, 8.0)
            h.controller.start()
            h.controller.cast(player)
            h.scheduler.tick(10)
            h.hits shouldBe emptyList()

            target.teleport(target.location.clone().add(3.0, 0.0, 0.0))
            h.scheduler.tick(6)

            h.hits shouldBe listOf(target)
            h.damageScales.single().first shouldBe .68 * 1.2
            (kotlin.math.abs(h.damageScales.single().second - 4.896) < 1.0e-9) shouldBe true
            h.scheduler.tick(30)
            h.hits shouldBe listOf(target)
        }
    }

    "Prism refracted beams catch a late arrival only while their grown segment remains exposed" {
        for (covered in listOf(false, true)) {
            withStaffHarness { h ->
                val world = h.paper.addSimpleWorld("prism-late-arrival-$covered")
                val player = h.player("prism-late-arrival-$covered", world, StaffSpell.PRISM)
                h.zombie(world, .5, 4.0)
                h.zombie(world, .5, 8.0)
                h.controller.start()
                h.controller.cast(player, StaffCastInput.SECONDARY, 0.0)
                h.scheduler.tick(24)
                h.hits.size shouldBe 2
                val late = h.zombie(world, .5, 6.0)
                if (covered) for (x in -2..2) for (y in 63..69) world.getBlockAt(x, y, 5).type = Material.STONE

                h.scheduler.tick(8)

                h.hits.count { it == late } shouldBe if (covered) 0 else 1
                h.damageScales.all { it == (.58 * 1.25 to 6.0 * .58 * 1.25) } shouldBe true
                h.scheduler.tick(30)
                h.hits.count { it == late } shouldBe if (covered) 0 else 1
            }
        }
    }

    "NOVA roots every exposed area target for seventy ticks across staff swaps and two followups" {
        withStaffHarness { h ->
            val world = h.paper.addSimpleWorld("nova-network-hold")
            for (x in -6..6) for (z in 0..15) world.getBlockAt(x, 63, z).type = Material.STONE
            val player = h.player("nova-network", world, StaffSpell.NOVA)
            val targets = listOf(h.zombie(world, .5, 8.0), h.zombie(world, -1.5, 8.0), h.zombie(world, 2.5, 8.0))
            val covered = h.zombie(world, .5, 11.0)
            for (x in -1..1) for (y in 64..67) world.getBlockAt(x, y, 10).type = Material.STONE
            fun tick(count: Int) = repeat(count) { h.paper.performTicks(1); h.scheduler.tick(1) }
            h.controller.start()
            h.controller.cast(player, StaffCastInput.SECONDARY, 0.0)
            tick(12)
            h.hits shouldBe emptyList()
            tick(2)
            h.hits.map { it.uniqueId }.toSet() shouldBe targets.map { it.uniqueId }.toSet()
            (covered in h.hits) shouldBe false
            targets.all { it.getPotionEffect(org.bukkit.potion.PotionEffectType.SLOWNESS)?.amplifier == 7 } shouldBe true
            tick(6)
            player.inventory.setItemInMainHand(h.config.item(StaffSpell.GALE))
            h.controller.cast(player, StaffCastInput.PRIMARY, 0.0)
            tick(10)
            player.inventory.setItemInMainHand(h.config.item(StaffSpell.PRISM))
            h.controller.cast(player, StaffCastInput.PRIMARY, 0.0)
            tick(52)
            targets.all { it.getPotionEffect(org.bukkit.potion.PotionEffectType.SLOWNESS)?.amplifier == 7 } shouldBe true
            tick(10)
            targets.none { it.hasPotionEffect(org.bukkit.potion.PotionEffectType.SLOWNESS) } shouldBe true
        }
    }

    "native blast radius extends the water crown, pressure shell and the full scissor field" {
        val multiplier = 1.4
        val moon = staffLunarVisualRadius(3.2, multiplier)
        val radius = (3.2 + .7) * multiplier
        val shards = staffLunarScissorMotes(20, moon)
        (shards.maxOf { kotlin.math.hypot(it.offset.x, it.offset.z) } in radius * .95..radius) shouldBe true
        for ((spell, base) in listOf(StaffSpell.TIDE to 2.45, StaffSpell.GALE to 2.75)) {
            val secondary = spell == StaffSpell.GALE
            val reach = base * multiplier
            val age = if (secondary) 4 else 6
            val parts = staffTideGaleParts(spell, age, 12, reach, true, secondary, 1.0)
            val motes = staffTideGaleParticleSamples(spell, age, 12, reach, secondary, 1.0, impact = true)
            (parts.maxOf { kotlin.math.hypot(it.center.x, it.center.y) } > reach * .93) shouldBe true
            (motes.maxOf { kotlin.math.hypot(it.offset.x, it.offset.y) } > reach * .93) shouldBe true
        }
    }

    "new arsenal frames keep native-particle shapes distinct and Display parts bounded" {
        StaffSpellArsenal.SPELLS.forEach { spell ->
            listOf(false, true).forEach { secondary ->
                val duration = staffArsenalLifetime(spell, secondary)
                val parts = staffArsenalParts(spell, 12, duration, 20.0, 3.0, false,
                    secondary, StaffCastInput.of(secondary, false), 1.0)
                (parts.size in 1..(if (spell == StaffSpell.NOVA) 96 else 48)) shouldBe true
                val samples = staffArsenalParticles(spell, 12, duration, 3.0, secondary, 1.0)
                val particleBudget = when (spell) {
                    StaffSpell.OSSUARY -> 0..32
                    StaffSpell.PRISM -> 0..1
                    StaffSpell.LUNAR -> 16..32
                    StaffSpell.NOVA -> 7..8
                    // Water/wind silhouettes are displays; native particles only accent their surfaces.
                    StaffSpell.TIDE, StaffSpell.GALE -> 1..64
                    else -> 32..192
                }
                (samples.size in particleBudget) shouldBe true
                samples.all { listOf(it.offset.x, it.offset.y, it.offset.z).all(Double::isFinite) } shouldBe true
                parts.all { it.scale.x > 0 && it.scale.y > 0 && it.scale.z > 0 } shouldBe true
                val identities = parts.mapNotNull { it.identity }
                identities.distinct().size shouldBe identities.size
                staffArsenalParticles(spell, duration, duration, 3.0, secondary, 1.0).isEmpty() shouldBe true
            }
        }
        val signatures = StaffSpellArsenal.SPELLS.map { spell ->
            staffArsenalParticles(spell, 12, 40, 3.0, false, 1.0).map { Triple(it.particle, it.offset.x, it.offset.y) }
        }.toSet()
        signatures.size shouldBe StaffSpellArsenal.SPELLS.size
    }

    "redesigned signatures have separate moving and closing silhouettes" {
        val gale = staffArsenalParticles(StaffSpell.GALE, 12, 52, 3.0, false, 1.0)
        val tide = staffArsenalParticles(StaffSpell.TIDE, 12, 44, 1.0, false, 1.0)
        val soul = staffArsenalParticles(StaffSpell.REQUIEM, 12, 46, .9, false, 1.0)
        val galeSignature = gale.map { it.particle }.toSet()
        val tideSignature = tide.map { it.particle }.toSet()
        val soulSignature = soul.map { it.particle }.toSet()
        (galeSignature != tideSignature && tideSignature != soulSignature && galeSignature != soulSignature) shouldBe true

        val rootParts = staffArsenalParts(StaffSpell.NOVA, 14, STAFF_NOVA_ATTACK_TICKS, 18.0, 4.5, false, false,
            StaffCastInput.PRIMARY, 1.0)
        rootParts.all { it.identity!!.startsWith("root:fan:") } shouldBe true
        rootParts.none { it.identity!!.startsWith("root:wrap:") } shouldBe true
        staffArsenalParts(StaffSpell.NOVA, 30, STAFF_NOVA_ATTACK_TICKS, 18.0, 4.5, false, false,
            StaffCastInput.PRIMARY, 1.0) shouldBe emptyList()

        val bone = staffArsenalParts(StaffSpell.OSSUARY, 8, 22, 1.0, 1.0, false, false,
            StaffCastInput.PRIMARY, 0.0)
        bone.any { it.material == Material.BONE_BLOCK } shouldBe true
        val earlyBone = staffOssuaryRibParts(2, 22, 3.4, false)
        val risenBone = staffOssuaryRibParts(8, 22, 3.4, false)
        (risenBone.maxOf { it.center.y } > earlyBone.maxOf { it.center.y }) shouldBe true
        risenBone.count { it.identity?.contains(":curve:") == true } shouldBe 10
        risenBone.count { it.identity?.endsWith(":fork") == true } shouldBe 2

        staffArsenalParticles(StaffSpell.OSSUARY, 6, 22, 2.75, false, 1.0).size shouldBe 6
        staffArsenalParticles(StaffSpell.OSSUARY, 8, 22, 2.75, false, 1.0).isEmpty() shouldBe true
        staffArsenalParticles(StaffSpell.OSSUARY, 8, 36, 5.5, true, 1.0).isEmpty() shouldBe true
        staffArsenalParticles(StaffSpell.OSSUARY, OSSUARY_SECONDARY_STRIKE_TICK,
            36, 5.5, true, 1.0).size shouldBe 11
        staffArsenalParticles(StaffSpell.OSSUARY, OSSUARY_SECONDARY_STRIKE_TICK + 2,
            36, 5.5, true, 1.0).size shouldBe 11
        staffArsenalParticles(StaffSpell.OSSUARY, OSSUARY_SECONDARY_STRIKE_TICK + 4,
            36, 5.5, true, 1.0).isEmpty() shouldBe true
    }

    "moon blade alternate hits at descent contact and never twice" {
        withStaffHarness { h ->
            val world = h.paper.addSimpleWorld("moonfall")
            val player = h.player("moonfall", world, StaffSpell.LUNAR)
            val target = h.zombie(world, x = .5, z = 8.0)
            h.controller.start()
            h.controller.cast(player, StaffCastInput.SECONDARY, 1.0)
            h.scheduler.tick(14)
            h.hits shouldBe emptyList()
            h.scheduler.tick(2)
            h.hits.map { it.uniqueId } shouldBe listOf(target.uniqueId)
            h.scheduler.tick(40)
            h.hits.size shouldBe 1
        }
    }

    "LUNAR alternate damage follows the terminal crescent window and respects cover" {
        withStaffHarness { h ->
            val world = h.paper.addSimpleWorld("moon-collapse-area")
            val player = h.player("moon-collapse-area", world, StaffSpell.LUNAR)
            val target = h.zombie(world, x = .5, z = 8.0)
            val nearby = h.zombie(world, x = 3.0, z = 8.0)
            h.controller.start()
            h.controller.cast(player, StaffCastInput.SECONDARY, 0.0)
            h.scheduler.tick(14)
            h.hits shouldBe emptyList()
            h.scheduler.tick(2)
            h.hits.map { it.uniqueId }.toSet() shouldBe setOf(target.uniqueId, nearby.uniqueId)
            h.scheduler.tick(24)
            h.hits.count { it.uniqueId == target.uniqueId } shouldBe 1
            h.hits.count { it.uniqueId == nearby.uniqueId } shouldBe 1
        }

        withStaffHarness { h ->
            val world = h.paper.addSimpleWorld("moon-collapse-cover")
            val player = h.player("moon-collapse-cover", world, StaffSpell.LUNAR)
            val target = h.zombie(world, x = .5, z = 8.0)
            val covered = h.zombie(world, x = 3.0, z = 8.0)
            for (y in 64..68) for (z in 7..9) world.getBlockAt(1, y, z).type = Material.STONE
            visible(target.location.clone().add(0.0, 1.3, 0.0), covered) shouldBe false
            h.controller.start()
            h.controller.cast(player, StaffCastInput.SECONDARY, 0.0)
            h.scheduler.tick(40)
            h.hits.count { it.uniqueId == target.uniqueId } shouldBe 1
            h.hits.none { it.uniqueId == covered.uniqueId } shouldBe true
        }
    }

    "TIDE alternate wave crosses both swept entity contacts once" {
        withStaffHarness(settings = staffSettings(range = 48.0)) { h ->
            val world = h.paper.addSimpleWorld("tide-orb-contact")
            for (x in -1..1) for (z in 0..40) world.getBlockAt(x, 63, z).type = Material.STONE
            val player = h.player("tide-orb-contact", world, StaffSpell.TIDE)
            val first = h.zombie(world, x = .5, z = 8.0)
            val nearby = h.zombie(world, x = .5, z = 8.9)
            h.controller.start()
            h.controller.cast(player, StaffCastInput.SECONDARY, 0.0)
            val scene = h.visualPlays.single { it.spell == StaffSpell.TIDE && it.secondary }
            h.scheduler.tick(6)
            h.hits shouldBe emptyList()
            h.scheduler.tick(2)
            h.hits.map { it.uniqueId } shouldBe listOf(first.uniqueId)
            h.scheduler.tick(32)
            h.hits.map { it.uniqueId }.toSet() shouldBe setOf(first.uniqueId, nearby.uniqueId)
            h.hits.count { it.uniqueId == first.uniqueId } shouldBe 1
            h.hits.count { it.uniqueId == nearby.uniqueId } shouldBe 1
            h.scheduler.tick(20)
            h.hits.size shouldBe 2
            (h.movedEffects.filter { it.first == scene.id }.last().second.distance(scene.from) > 1.0) shouldBe true
            verify(exactly = 0) { h.effects.impact(any(), any(), any(), any()) }
        }
    }

    "TIDE alternate wave is clipped by cover and ends at its charged range" {
        withStaffHarness(settings = staffSettings(range = 48.0)) { h ->
            val world = h.paper.addSimpleWorld("tide-wave-wall")
            for (x in -1..1) for (z in 0..40) world.getBlockAt(x, 63, z).type = Material.STONE
            for (x in -1..1) for (y in 64..68) world.getBlockAt(x, y, 8).type = Material.STONE
            val player = h.player("tide-wave-wall", world, StaffSpell.TIDE)
            h.zombie(world, x = .5, z = 12.0)
            h.controller.start()
            h.controller.cast(player, StaffCastInput.SECONDARY, 1.0)
            val scene = h.visualPlays.single { it.spell == StaffSpell.TIDE && it.secondary }
            (scene.to.z < 8.0 && scene.to.z > 5.0) shouldBe true
            h.scheduler.tick(60)
            h.hits shouldBe emptyList()
            verify(exactly = 0) { h.effects.impact(any(), any(), any(), any()) }
        }

        withStaffHarness(settings = staffSettings(range = 48.0)) { h ->
            val world = h.paper.addSimpleWorld("tide-wave-range")
            for (x in -1..1) for (z in 0..40) world.getBlockAt(x, 63, z).type = Material.STONE
            val player = h.player("tide-wave-range", world, StaffSpell.TIDE)
            h.controller.start()
            h.controller.cast(player, StaffCastInput.SECONDARY, 1.0)
            val scene = h.visualPlays.single { it.spell == StaffSpell.TIDE && it.secondary }
            (kotlin.math.abs(scene.to.z - player.location.z - 48.0) < 0.05) shouldBe true
            h.scheduler.tick(60)
            h.hits shouldBe emptyList()
        }
    }

    "TIDE alternate keeps full yaw range when aimed down and floor-slides into damage" {
        withStaffHarness(settings = staffSettings(range = 48.0)) { h ->
            val world = h.paper.addSimpleWorld("tide-wave-downward")
            for (x in -1..1) for (z in 0..40) world.getBlockAt(x, 63, z).type = Material.STONE
            val player = h.player("tide-wave-downward", world, StaffSpell.TIDE)
            player.teleport(player.location.apply { pitch = 80f })
            val target = h.zombie(world, x = .5, z = 31.0)
            h.controller.start()
            h.controller.cast(player, StaffCastInput.SECONDARY, 0.0)
            val scene = h.visualPlays.single { it.spell == StaffSpell.TIDE && it.secondary }
            (kotlin.math.abs(scene.to.z - player.location.z - 48.0) < .05) shouldBe true
            (kotlin.math.abs(scene.to.y - scene.from.y) < .05) shouldBe true
            h.scheduler.tick(80)
            h.hits.count { it.uniqueId == target.uniqueId } shouldBe 1
        }

        withStaffHarness(settings = staffSettings(range = 48.0)) { h ->
            val world = h.paper.addSimpleWorld("tide-wave-downward-wall")
            for (x in -1..1) for (z in 0..40) world.getBlockAt(x, 63, z).type = Material.STONE
            val player = h.player("tide-wave-downward-wall", world, StaffSpell.TIDE)
            player.teleport(player.location.apply { pitch = 80f })
            val target = h.zombie(world, x = .5, z = 12.0)
            h.controller.start()
            h.controller.cast(player, StaffCastInput.SECONDARY, 0.0)
            val scene = h.visualPlays.single { it.spell == StaffSpell.TIDE && it.secondary }
            // Add cover after casting so the per-frame floor ray, not the planned endpoint, must stop it.
            for (x in -1..1) for (y in 64..68) world.getBlockAt(x, y, 8).type = Material.STONE
            (kotlin.math.abs(scene.to.z - player.location.z - 48.0) < .05) shouldBe true
            h.scheduler.tick(80)
            h.hits.none { it.uniqueId == target.uniqueId } shouldBe true
            (h.movedEffects.filter { it.first == scene.id }.last().second.z < 8.0) shouldBe true
        }
    }

    "requiem bell ring hits only after its clang timing" {
        withStaffHarness { h ->
            val world = h.paper.addSimpleWorld("requiem-bell-flight")
            val player = h.player("requiem-bell-flight", world, StaffSpell.REQUIEM)
            val target = h.zombie(world, x = .5, z = 8.0)
            h.controller.start()
            h.controller.cast(player, StaffCastInput.PRIMARY, 0.0)
            h.scheduler.tick(16)
            h.hits shouldBe emptyList()
            h.scheduler.tick(2)
            h.hits.map { it.uniqueId } shouldBe listOf(target.uniqueId)
            h.projectileMoves shouldBe emptyList()
        }
    }

    "requiem secondary rings hit side and rear targets once per clang and stop at cover" {
        withStaffHarness { h ->
            val world = h.paper.addSimpleWorld("requiem-nova")
            val player = h.player("requiem-nova", world, StaffSpell.REQUIEM)
            val side = h.zombie(world, x = 4.5, z = .5)
            val rear = h.zombie(world, x = .5, z = -4.5)
            val covered = h.zombie(world, x = .5, z = 4.5)
            for (x in -1..1) for (y in 64..68) world.getBlockAt(x, y, 2).type = Material.STONE
            h.controller.start()
            h.controller.cast(player, StaffCastInput.SECONDARY, 0.0)
            val scene = h.visualPlays.single { it.spell == StaffSpell.REQUIEM && it.secondary }
            (scene.from.distance(player.location) < .1) shouldBe true
            h.scheduler.tick(20)
            h.hits shouldBe emptyList()
            h.scheduler.tick(110)
            h.hits.count { it.uniqueId == side.uniqueId } shouldBe 5
            h.hits.count { it.uniqueId == rear.uniqueId } shouldBe 5
            h.hits.any { it.uniqueId == covered.uniqueId } shouldBe false
            h.damageScales.size shouldBe 10
            val weights = listOf(.75, .24, .17, .12, .07)
            listOf(side, rear).forEach { victim ->
                val scales = h.hits.zip(h.damageScales).filter { it.first === victim }.map { it.second }
                scales.map { it.first } shouldBe weights.map { it * 1.30 }
                (kotlin.math.abs(scales.sumOf { it.second } - 6.0 * 1.30 * 1.35) < .001) shouldBe true
            }
        }
    }

    "GALE and TIDE alternate fronts own moving scenes through their travel" {
        withStaffHarness(settings = staffSettings(range = 48.0)) { h ->
            val world = h.paper.addSimpleWorld("arsenal-display-scenes")
            val gale = h.player("gale-display-scene", world, StaffSpell.GALE)
            h.zombie(world, x = .5, z = 8.0)
            h.controller.start()
            h.controller.cast(gale, StaffCastInput.SECONDARY, 1.0)
            val galeScene = h.visualPlays.single { it.spell == StaffSpell.GALE && it.secondary }
            (galeScene.to.distance(galeScene.from) > 30.0) shouldBe true
        }

        withStaffHarness { h ->
            val world = h.paper.addSimpleWorld("tide-wave-display-scene")
            for (x in -1..1) for (z in 0..40) world.getBlockAt(x, 63, z).type = Material.STONE
            val tide = h.player("tide-wave-display-scene", world, StaffSpell.TIDE)
            h.zombie(world, x = .5, z = 8.0)
            h.controller.start()
            h.controller.cast(tide, StaffCastInput.SECONDARY, 0.0)
            val waveScene = h.visualPlays.single { it.spell == StaffSpell.TIDE && it.secondary }
            h.scheduler.tick(12)
            val moves = h.movedEffects.filter { it.first == waveScene.id }
            (moves.last().second.distance(moves.first().second) > .3) shouldBe true
        }

        withStaffHarness { h ->
            val world = h.paper.addSimpleWorld("tide-splash-stage")
            val tide = h.player("tide-splash-stage", world, StaffSpell.TIDE)
            h.controller.start()
            h.controller.cast(tide, StaffCastInput.SECONDARY, 0.0)
            val scene = h.visualPlays.single { it.spell == StaffSpell.TIDE && it.secondary }
            h.scheduler.tick(36)
            h.movedEffects.count { it.first == scene.id } shouldBe 19
            (scene.id in h.removedEffects) shouldBe false
            verify(exactly = 19) { h.effects.synchronize(scene.id, any()) }
            h.scheduler.tick(8)
            (scene.id in h.removedEffects) shouldBe true
        }
    }

    "GALE alternate releases at first contact, actual cover, and the unobstructed endpoint" {
        withStaffHarness(settings = staffSettings(range = 48.0)) { h ->
            val world = h.paper.addSimpleWorld("gale-ram-contact")
            for (x in -1..1) for (z in 0..40) world.getBlockAt(x, 63, z).type = Material.STONE
            val player = h.player("gale-ram-contact", world, StaffSpell.GALE)
            val target = h.zombie(world, x = .5, z = 8.0)
            val nearby = h.zombie(world, x = 2.0, z = 8.0)
            h.controller.start()
            h.controller.cast(player, StaffCastInput.SECONDARY, .5)
            val scene = h.visualPlays.single { it.spell == StaffSpell.GALE && it.secondary }
            val impactAt = slot<org.bukkit.Location>()
            val radius = slot<Double>()
            val duration = slot<Int>()
            h.scheduler.tick(80)
            h.hits.count { it.uniqueId == target.uniqueId } shouldBe 1
            h.hits.count { it.uniqueId == nearby.uniqueId } shouldBe 1
            verify(exactly = 1) { h.effects.impact(scene.id, capture(impactAt), capture(radius), capture(duration)) }
            (impactAt.captured.z in 6.0..8.0) shouldBe true
            (kotlin.math.abs(radius.captured - 2.525) < .001) shouldBe true
            duration.captured shouldBe 12
        }

        withStaffHarness(settings = staffSettings(range = 48.0)) { h ->
            val world = h.paper.addSimpleWorld("gale-ram-cover")
            for (x in -1..1) for (z in 0..40) world.getBlockAt(x, 63, z).type = Material.STONE
            val player = h.player("gale-ram-cover", world, StaffSpell.GALE)
            val target = h.zombie(world, x = .5, z = 12.0)
            h.controller.start()
            h.controller.cast(player, StaffCastInput.SECONDARY, 0.0)
            val scene = h.visualPlays.single { it.spell == StaffSpell.GALE && it.secondary }
            for (x in -1..1) for (y in 64..68) world.getBlockAt(x, y, 8).type = Material.STONE
            val impactAt = slot<org.bukkit.Location>()
            h.scheduler.tick(80)
            h.hits.none { it.uniqueId == target.uniqueId } shouldBe true
            verify(exactly = 1) { h.effects.impact(scene.id, capture(impactAt), any(), any()) }
            (impactAt.captured.z < 8.0) shouldBe true
        }

        withStaffHarness(settings = staffSettings(range = 48.0)) { h ->
            val world = h.paper.addSimpleWorld("gale-ram-endpoint")
            for (x in -1..1) for (z in 0..55) world.getBlockAt(x, 63, z).type = Material.STONE
            val player = h.player("gale-ram-endpoint", world, StaffSpell.GALE)
            h.controller.start()
            h.controller.cast(player, StaffCastInput.SECONDARY, 0.0)
            val scene = h.visualPlays.single { it.spell == StaffSpell.GALE && it.secondary }
            val impactAt = slot<org.bukkit.Location>()
            h.scheduler.tick(80)
            verify(exactly = 1) { h.effects.impact(scene.id, capture(impactAt), any(), any()) }
            (kotlin.math.abs(impactAt.captured.z - player.location.z - 48.0) < .1) shouldBe true
        }
    }

    "Ossuary primary delays spike contact while its alternate eruption rises from the floor" {
        fun stoneFloor(world: org.bukkit.World) {
            for (x in -2..2) for (z in 0..14) world.getBlockAt(x, 63, z).type = Material.STONE
        }
        withStaffHarness { h ->
            val world = h.paper.addSimpleWorld("ossuary-spikes")
            stoneFloor(world)
            val player = h.player("ossuary-spikes", world, StaffSpell.OSSUARY)
            val target = h.zombie(world, x = .5, z = 4.0)
            val spikeScenes = recordArsenalCustomScenes(h)
            h.controller.start()
            h.controller.cast(player, StaffCastInput.PRIMARY, 0.0)
            h.scheduler.tick(9)
            h.hits shouldBe emptyList()
            h.scheduler.tick(1)
            h.hits.map { it.uniqueId } shouldBe listOf(target.uniqueId)
            h.scheduler.tick(42)
            h.hits.map { it.uniqueId } shouldBe listOf(target.uniqueId)
            spikeScenes.size shouldBe 6
            spikeScenes.zipWithNext().all { (a, b) -> b.from.z - a.from.z in 1.8..2.0 } shouldBe true
            (spikeScenes.last().from.z - player.location.z in 13.5..14.5) shouldBe true
            spikeScenes.first().geometry(8) shouldBe spikeScenes.first().geometry(8)
            (spikeScenes.first().geometry(8).map { it.center } == spikeScenes[1].geometry(8).map { it.center }) shouldBe false
        }
        withStaffHarness { h ->
            val world = h.paper.addSimpleWorld("ossuary-eruption")
            stoneFloor(world)
            val player = h.player("ossuary-eruption", world, StaffSpell.OSSUARY)
            val target = h.zombie(world, x = .5, z = 8.0)
            h.controller.start()
            h.controller.cast(player, StaffCastInput.SECONDARY, 0.0)
            h.scheduler.tick(10)
            h.hits shouldBe emptyList()
            h.scheduler.tick(2)
            h.hits.map { it.uniqueId } shouldBe listOf(target.uniqueId)
        }
    }

    "OSSUARY broad visual strikes use matching primary and secondary damage radii" {
        withStaffHarness { h ->
            val world = h.paper.addSimpleWorld("ossuary-wide-primary")
            for (x in -2..6) for (z in 0..25) world.getBlockAt(x, 63, z).type = Material.STONE
            val player = h.player("ossuary-wide-primary", world, StaffSpell.OSSUARY)
            // Near the edge of the configured 3.4-block strike, beyond the previous 2.75-block radius.
            val outer = h.zombie(world, x = 3.0, z = 6.0)
            val scenes = recordArsenalCustomScenes(h)
            h.controller.start()
            h.controller.cast(player, StaffCastInput.PRIMARY, 0.0)
            h.scheduler.tick(24)
            h.hits.count { it.uniqueId == outer.uniqueId } shouldBe 1
            scenes.isNotEmpty() shouldBe true
            scenes.all { scene -> scene.geometry(8).maxOf { kotlin.math.hypot(it.center.x.toDouble(), it.center.z.toDouble()) } > 2.3 } shouldBe true
        }

        withStaffHarness(settings = staffSettings(range = 48.0)) { h ->
            val world = h.paper.addSimpleWorld("ossuary-wide-secondary")
            val player = h.player("ossuary-wide-secondary", world, StaffSpell.OSSUARY)
            val target = h.zombie(world, x = .5, z = 8.0)
            val outer = h.zombie(world, x = 5.0, z = 8.0)
            val scenes = recordArsenalCustomScenes(h)
            h.controller.start()
            h.controller.cast(player, StaffCastInput.SECONDARY, 0.0)
            h.scheduler.tick(32)
            h.hits.count { it.uniqueId == target.uniqueId } shouldBe 1
            h.hits.count { it.uniqueId == outer.uniqueId } shouldBe 1
            scenes.size shouldBe 1
            (scenes.single().geometry(12).maxOf { kotlin.math.hypot(it.center.x.toDouble(), it.center.z.toDouble()) } > 3.5) shouldBe true
        }
    }

    "Prism alternate beams grow before focus contact and honor occlusion" {
        withStaffHarness(settings = staffSettings(range = 16.0)) { h ->
            val world = h.paper.addSimpleWorld("prism-growth")
            val player = h.player("prism-growth", world, StaffSpell.PRISM)
            val near = h.zombie(world, x = .5, z = 4.0)
            val far = h.zombie(world, x = .5, z = 8.0)
            h.controller.start()
            h.controller.cast(player, StaffCastInput.SECONDARY, 0.0)
            h.scheduler.tick(10)
            h.hits shouldBe emptyList()
            h.scheduler.tick(14)
            h.hits.map { it.uniqueId }.toSet() shouldBe setOf(near.uniqueId, far.uniqueId)
            h.hits.count { it.uniqueId == near.uniqueId } shouldBe 1
            h.scheduler.tick(30)
            h.hits.size shouldBe 2
        }
        withStaffHarness(settings = staffSettings(range = 12.0)) { h ->
            val world = h.paper.addSimpleWorld("prism-wall")
            val player = h.player("prism-wall", world, StaffSpell.PRISM)
            h.zombie(world, x = .5, z = 7.0)
            for (x in -2..2) for (y in 63..68) world.getBlockAt(x, y, 3).type = Material.STONE
            h.controller.start()
            h.controller.cast(player, StaffCastInput.SECONDARY, 1.0)
            h.scheduler.tick(40)
            h.hits shouldBe emptyList()
        }
    }

    "airborne Gale clears a low ridge while ground-following TIDE stops at it" {
        withStaffHarness { h ->
            fun arena(name: String, spell: StaffSpell, ridge: Boolean, targetZ: Double = 12.0): Pair<org.bukkit.entity.Player, org.bukkit.entity.Zombie> {
                val world = h.paper.addSimpleWorld(name)
                for (x in -1..1) for (z in 0..14) world.getBlockAt(x, 63, z).type = Material.STONE
                if (ridge) world.getBlockAt(0, 64, 5).type = Material.STONE
                val player = h.player("$name-caster", world, spell)
                val target = h.zombie(world, x = .5, z = targetZ)
                return player to target
            }

            val (ridgeGale, ridgeGaleTarget) = arena("gale-ridge", StaffSpell.GALE, ridge = true)
            val (flatGale, flatGaleTarget) = arena("gale-flat", StaffSpell.GALE, ridge = false)
            val (ridgeTide, ridgeTideTarget) = arena("tide-ridge", StaffSpell.TIDE, ridge = true)
            val (flatTide, flatTideTarget) = arena("tide-flat", StaffSpell.TIDE, ridge = false)
            h.controller.start()
            h.controller.cast(ridgeGale, StaffCastInput.SECONDARY, 0.0)
            h.controller.cast(flatGale, StaffCastInput.SECONDARY, 0.0)
            h.controller.cast(ridgeTide, StaffCastInput.SECONDARY, 0.0)
            h.controller.cast(flatTide, StaffCastInput.SECONDARY, 0.0)
            h.scheduler.tick(76)

            h.hits.map { it.uniqueId }.toSet() shouldBe setOf(
                ridgeGaleTarget.uniqueId, flatGaleTarget.uniqueId, flatTideTarget.uniqueId)
            (ridgeTideTarget in h.hits) shouldBe false
        }
    }

    "OSSUARY keeps fixed horizontal reach across aim and charge" {
        withStaffHarness(settings = staffSettings(range = 48.0)) { h ->
            h.controller.start()
            listOf(StaffSpell.OSSUARY).forEach { spell ->
                listOf(0.0, 1.0).forEach { charge ->
                    listOf(-65f, 65f).forEach { pitch ->
                        val world = h.paper.addSimpleWorld("fixed-${spell.id}-$charge-$pitch")
                        for (x in -1..1) for (z in 0..40) world.getBlockAt(x, 63, z).type = Material.STONE
                        val player = h.player("${spell.id}-$charge-$pitch", world, spell)
                        player.teleport(player.location.apply { this.pitch = pitch })
                        val near = h.zombie(world, .5, 4.0)
                        val far = h.zombie(world, .5, 8.0)
                        val scenes = recordArsenalCustomScenes(h)
                        h.controller.cast(player, StaffCastInput.PRIMARY, charge)
                        h.scheduler.tick(54)
                        (near in h.hits) shouldBe true
                        (far in h.hits) shouldBe true
                        when (spell) {
                            StaffSpell.OSSUARY -> {
                                scenes.size shouldBe 11
                                scenes.zipWithNext().all { (a, b) -> b.from.z - a.from.z in 1.8..2.0 } shouldBe true
                                (kotlin.math.abs(scenes.last().from.z - player.location.z - 24.0) < .01) shouldBe true
                            }
                            else -> error("Unexpected spell in fixed reach test: $spell")
                        }
                    }
                }
            }
        }
    }

    "quit reset and stale callbacks stop the remaining sequence" {
        withStaffHarness { h ->
            val world = h.paper.addSimpleWorld("arsenal-cancel")
            val player = h.player("arsenal-cancel", world, StaffSpell.REQUIEM)
            h.zombie(world, x = .5, z = 8.0)
            h.controller.start()
            h.controller.cast(player, StaffCastInput.SECONDARY, 0.0)
            h.scheduler.tick(6)
            h.controller.onQuit(PlayerQuitEvent(player, Component.empty()))
            val removed = h.removedEffects.size
            h.scheduler.tick(50)
            h.hits shouldBe emptyList()
            h.removedEffects.size shouldBe removed
            (removed > 0) shouldBe true
        }
        var current = true
        withStaffHarness(currentCast = { _, _ -> current }, hit = { _, _ -> current = false; true }) { h ->
            val world = h.paper.addSimpleWorld("moon-stale")
            val player = h.player("moon-stale", world, StaffSpell.LUNAR)
            h.zombie(world, x = .5, z = 5.0)
            h.zombie(world, x = 1.0, z = 5.2)
            h.controller.start()
            h.controller.cast(player, StaffCastInput.SECONDARY, 0.0)
            h.scheduler.tick(40)
            h.hits.size shouldBe 1
        }
    }
})

private data class ArsenalCustomScene(val from: org.bukkit.Location, val geometry: (Int) -> List<StaffDisplayPart>)

private fun recordArsenalCustomScenes(h: StaffHarness): MutableList<ArsenalCustomScene> {
    val scenes = mutableListOf<ArsenalCustomScene>()
    every { h.effects.custom(any(), any(), any(), any(), any()) } answers {
        scenes += ArsenalCustomScene(arg<org.bukkit.Location>(2).clone(), arg(4))
        UUID.randomUUID()
    }
    return scenes
}
