package ru.arc.cosmetics

import io.kotest.core.spec.style.StringSpec
import io.kotest.matchers.shouldBe
import io.mockk.every
import io.mockk.mockk
import org.bukkit.GameMode
import org.bukkit.Location
import org.bukkit.Particle
import org.bukkit.Server
import org.bukkit.World
import org.bukkit.entity.Player
import org.bukkit.metadata.MetadataValue
import org.bukkit.plugin.Plugin
import org.bukkit.plugin.PluginManager
import org.bukkit.plugin.ServicesManager
import ru.arc.core.Tasks
import ru.arc.core.TestTaskScheduler
import ru.arc.origin.api.ArcOriginPillory
import java.util.UUID
import java.util.logging.Logger
import kotlin.math.abs

class WardrobeParticleRendererTest : StringSpec({
    val geometry = WardrobeParticleGeometry

    "fixed decorations keep the five original pairs, directed note colour and full halo" {
        val note = geometry.scene("NOTE", "normal", 12, 0).single()
        note.type shouldBe Particle.NOTE
        note.count shouldBe 0
        note.offsetX shouldBe .5
        note.spread shouldBe .0
        note.speed shouldBe 1.0
        for (hue in listOf(0, 24, 98, 99)) {
            (geometry.scene("note", "normal", hue, 2).single().offsetX in .0..1.0) shouldBe true
        }
        geometry.scene("note", "normal", -1, 0) shouldBe emptyList()
        geometry.scene("crit", "normal", 0, 0).single().type shouldBe Particle.CRIT
        for (type in listOf(Particle.FLAME, Particle.SNEEZE, Particle.NAUTILUS)) {
            val halo = (0..1).flatMap { geometry.scene(type.name.lowercase(), "halo", 0, it) }
            halo.distinct().size shouldBe 16
            halo.all { it.type == type && it.y == 1.0 && abs(it.x * it.x + it.z * it.z - .65 * .65) < 1e-8 } shouldBe true
            geometry.scene(type.name, "normal", 0, 0) shouldBe emptyList()
        }
        geometry.scene("crit", "halo", 0, 0) shouldBe emptyList()
        geometry.scene("note", "halo", 0, 0) shouldBe emptyList()
        geometry.scene("flame", "unknown", 0, 0) shouldBe emptyList()
    }

    "bounded audience passes include late viewers and tolerate a changed roster" {
        for ((size, budget) in listOf(17 to 16, 41 to 40)) {
            val viewers = (1..size).toCollection(linkedSetOf())
            val seen = mutableListOf<Int>()
            var offset = 0
            repeat(2) {
                var left = budget
                offset = visitAudience(viewers, offset, { left > 0 }) { seen.add(it); left-- }
                left shouldBe 0
            }
            seen.take(size) shouldBe viewers.toList()
            seen.size shouldBe budget * 2
            val reduced = mutableListOf<Int>()
            visitAudience(listOf(2, 4), offset, { true }) { reduced.add(it) }
            reduced.sorted() shouldBe listOf(2, 4)
            visitAudience(emptyList<Int>(), offset, { true }) { error("no audience") } shouldBe 0
        }
    }

    "unloaded scenes and distant viewers are skipped before the shared visibility lookup" {
        val scheduler = TestTaskScheduler()
        val server = mockk<Server>()
        val plugin = mockk<Plugin>()
        val world = mockk<World>()
        val viewer = mockk<Player>()
        val id = UUID.randomUUID()
        val fixed = WardrobeSceneEffect("map", -.25, 70.0, -16.1, "flame", "halo", 0)
        var loaded = false
        var position = Location(world, 50.0, fixed.y, fixed.z)
        var audiences = 0
        var lookups = 0
        every { plugin.server } returns server
        every { plugin.logger } returns mockk<Logger>(relaxed = true)
        every { server.pluginManager } returns mockk<PluginManager>(relaxed = true)
        every { server.onlinePlayers } returns listOf(viewer)
        every { server.getPlayer(id) } returns viewer
        every { server.getWorld("map") } returns world
        every { server.currentTick } returns 1
        every { world.isChunkLoaded(-1, -2) } answers { loaded }
        every { world.getPlayersSeeingChunk(-1, -2) } answers { audiences++; listOf(viewer) }
        every { viewer.uniqueId } returns id
        every { viewer.isOnline } returns true
        every { viewer.isDead } returns false
        every { viewer.world } returns world
        every { viewer.location } answers { position }
        Tasks.withScheduler(scheduler) {
            WardrobeParticleRenderer(plugin, { emptyList() }, { lookups++; false },
                { listOf(fixed, fixed.copy(effect = "note", style = "normal")) }).use {
                scheduler.timerCount() shouldBe 1
                scheduler.tick()
                audiences shouldBe 0
                loaded = true
                scheduler.tick(3)
                audiences shouldBe 2
                lookups shouldBe 0
                position = Location(world, fixed.x, fixed.y, fixed.z)
                scheduler.tick(3)
                lookups shouldBe 1
            }
            scheduler.timerCount() shouldBe 0
        }
    }

    "ambient effects have bounded frames and the four action effects stay silent at rest" {
        val ambient = setOf("arc_angel", "arc_rainbow", "arc_raincloud", "arc_meadow", "arc_petals")
        val action = setOf("arc_frost", "arc_ember", "arc_angler", "arc_wayfarer")
        WardrobeCollection.effects.keys shouldBe ambient + action
        for (id in ambient + action + "unknown") {
            val frames = List(160) { geometry.ambient(id, it, 35f, 1.8, 1.0) }
            frames.any { it.isNotEmpty() } shouldBe (id in ambient)
            frames.all { it.size <= geometry.MAX_FRAME_PACKETS } shouldBe true
            for (p in frames.flatten()) {
                (p.type == Particle.DUST) shouldBe (p.dust != null)
                p.type.dataType shouldBe (p.dust?.javaClass ?: Void::class.java)
                (abs(p.x) < 1.6 && abs(p.z) < 1.6 && p.y in .0..2.7) shouldBe true
            }
        }
        val cloud = List(28) { geometry.ambient("arc_raincloud", it, 0f, 1.8, 1.0) }
        cloud.first().single().type shouldBe Particle.CLOUD
        cloud.indexOfFirst { points -> points.any { it.type == Particle.FALLING_WATER } } shouldBe 5
        cloud.last().isEmpty() shouldBe true
    }

    "wings move with the torso, stay mirrored behind it and lower together with the halo" {
        fun pose(yaw: Float, height: Double = 1.8) = geometry.ambient("arc_angel", 5, yaw, height, 1.0)
        val straight = pose(0f)
        val wings = straight.dropLast(3)
        wings.all { it.z < -.22 } shouldBe true
        for ((left, right) in wings.chunked(2)) left.copy(x = -left.x) shouldBe right
        for ((p, q) in wings.zip(pose(90f))) {
            (abs(q.x + p.z) < 1e-8 && abs(q.z - p.x) < 1e-8) shouldBe true
        }
        straight.takeLast(3).all { it.y > 2.0 && it.dust?.color?.asRGB() == 0xFFD34F } shouldBe true
        for ((p, q) in straight.zip(pose(0f, 1.5))) (abs(p.y - q.y - .30) < 1e-8) shouldBe true
        pose(0f, .6) shouldBe emptyList()
    }

    "step trails sample the traversed segment and never bridge idle jitter or teleports" {
        for (id in listOf("arc_frost", "arc_ember", "arc_rainbow")) {
            for (length in listOf(.0, .02, 3.0, 1000.0)) geometry.steps(id, 1, length, .0, .0) shouldBe emptyList()
            val trail = geometry.steps(id, 5, -1.2, .0, .0)
            (trail.size in 4..8) shouldBe true
            trail.all { it.x in .0..1.2 && abs(it.z) <= .15 } shouldBe true
        }
        geometry.steps("arc_ember", 1, .2, .0, .0).first().type shouldBe Particle.SMALL_FLAME
        geometry.steps("arc_frost", 1, .2, .0, .0).first().type shouldBe Particle.SNOWFLAKE
    }

    "the cast uses real hook displacement, and arrival reverses the portal flash" {
        val flight = geometry.cast(4.0, 1.0, .0, false)
        flight.size shouldBe 5
        flight.all { it.x in -4.0..0.0 && it.y in -1.0..0.0 && it.z == .0 } shouldBe true
        geometry.cast(.0, .0, .0, false) shouldBe emptyList()
        val splash = geometry.cast(.0, .0, .0, true)
        splash.size shouldBe 5
        splash.all { it.type == Particle.SPLASH && it.count == 2 } shouldBe true
        geometry.portal(0f, false).count { it.type == Particle.PORTAL } shouldBe 4
        geometry.portal(0f, true).count { it.type == Particle.REVERSE_PORTAL } shouldBe 4
    }

    "grandfathered trails use the original particles and do not become collection cards" {
        val legacy = setOf("legacy_rain", "legacy_dolphin", "legacy_dragon_breath")
        WardrobeCollection.effects.keys.intersect(legacy) shouldBe emptySet()
        val rain = geometry.ambient("legacy_rain", 1, 0f, 1.8, 1.0).single()
        rain.type shouldBe Particle.DRIPPING_WATER
        (rain.y > 1.8) shouldBe true
        geometry.deathCloud().map { it.type }.toSet() shouldBe setOf(Particle.CLOUD)
        for (type in listOf(Particle.DOLPHIN, Particle.DRAGON_BREATH)) {
            val trail = geometry.trail(type, 6.0, .0, .0)
            trail.size shouldBe 5
            trail.all { it.type == type && it.x in -6.0..0.0 } shouldBe true
            geometry.trail(type, .0, .0, .0) shouldBe emptyList()
        }
    }

    "a hidden player cannot emit even for staff and ignoring a world entity does not depend on TAB" {
        val world = mockk<World>()
        val server = mockk<Server>()
        val manager = mockk<PluginManager>()
        val services = mockk<ServicesManager>()
        every { server.pluginManager } returns manager
        every { server.servicesManager } returns services
        every { services.load(ArcOriginPillory::class.java) } returns null
        every { manager.getPlugin("CMI") } returns null
        val owner = mockk<Player> {
            every { uniqueId } returns UUID.randomUUID()
            every { getServer() } returns server
            every { isOnline } returns true
            every { isDead } returns false
            every { isInvisible } returns false
            every { isVisibleByDefault } returns true
            every { gameMode } returns GameMode.SURVIVAL
            every { getWorld() } returns world
            every { getMetadata("vanished") } returns emptyList()
        }
        wardrobeSourceVisible(owner) shouldBe true
        wardrobeObserverEligible(owner, owner) shouldBe true
        val pillory = mockk<ArcOriginPillory>()
        val ownerId = owner.uniqueId
        every { services.load(ArcOriginPillory::class.java) } returns pillory
        every { pillory.active(ownerId) } returns true
        wardrobeSourceVisible(owner) shouldBe false
        wardrobeSourceVisible(owner, death = true) shouldBe false
        every { pillory.active(ownerId) } returns false
        wardrobeSourceVisible(owner) shouldBe true
        every { owner.gameMode } returns GameMode.SPECTATOR
        wardrobeSourceVisible(owner) shouldBe false
        every { owner.gameMode } returns GameMode.SURVIVAL
        every { owner.isInvisible } returns true
        wardrobeSourceVisible(owner) shouldBe false
        every { owner.isInvisible } returns false
        val vanished = mockk<MetadataValue> { every { asBoolean() } returns true }
        every { owner.getMetadata("vanished") } returns listOf(vanished)
        wardrobeSourceVisible(owner) shouldBe false

        val observer = mockk<Player> {
            every { isOnline } returns true
            every { isDead } returns false
            every { getWorld() } returns world
            every { canSee(owner) } returns true
        }
        every { owner.isTrackedBy(observer) } returns true
        wardrobeObserverEligible(owner, observer) shouldBe true
        every { owner.isTrackedBy(observer) } returns false
        wardrobeObserverEligible(owner, observer) shouldBe false
        every { owner.isTrackedBy(observer) } returns true
        every { observer.canSee(owner) } returns false
        wardrobeObserverEligible(owner, observer) shouldBe false
        every { observer.canSee(owner) } returns true
        every { observer.world } returns mockk<World>()
        wardrobeObserverEligible(owner, observer) shouldBe false
    }

    "one failed selection cannot stop a neighbour, the following frame or shutdown" {
        val scheduler = TestTaskScheduler()
        val manager = mockk<PluginManager>(relaxed = true)
        val players = List(2) { mockk<Player> { every { uniqueId } returns UUID.randomUUID() } }
        val server = mockk<Server>()
        every { server.onlinePlayers } returns players
        every { server.pluginManager } returns manager
        every { server.currentTick } returns 1
        for (p in players) {
            val id = p.uniqueId
            every { server.getPlayer(id) } returns p
        }
        val plugin = mockk<Plugin>()
        every { plugin.server } returns server
        every { plugin.logger } returns mockk<Logger>(relaxed = true)
        val reads = mutableListOf<Player>()
        Tasks.withScheduler(scheduler) {
            WardrobeParticleRenderer(plugin, { p ->
                reads += p
                if (p === players.first()) error("one unavailable selection")
                emptyList()
            }, { false }).use {
                scheduler.tick(4)
                reads shouldBe players + players
            }
            scheduler.timerCount() shouldBe 0
            scheduler.tick(6)
            reads.size shouldBe 4
        }
    }
})
