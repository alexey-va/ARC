package ru.arc.meteor

import io.kotest.core.spec.style.StringSpec
import io.kotest.matchers.shouldBe
import io.mockk.every
import io.mockk.mockk
import io.mockk.verify
import me.angeschossen.lands.api.LandsIntegration
import me.angeschossen.lands.api.land.Land
import me.angeschossen.lands.api.land.LandWorld
import org.bukkit.HeightMap
import org.bukkit.Location
import org.bukkit.Material
import org.bukkit.Server
import org.bukkit.World
import org.bukkit.WorldBorder
import org.bukkit.block.Block
import org.bukkit.entity.Player
import org.bukkit.plugin.Plugin
import org.bukkit.plugin.PluginManager
import ru.arc.paper.testing.MockBukkitTestRuntime
import java.util.UUID
import java.util.logging.Logger
import kotlin.math.hypot

class MeteorSitesTest : StringSpec({
    "an online player gets an open surface site within loaded range and four separate guards" {
        MockBukkitTestRuntime.open().use {
            val f = SiteFixture()
            val player = mockk<Player> {
                every { isOnline } returns true
                every { isDead } returns false
                every { location } returns Location(f.world, -345.8, 24.0, -690.5)
            }
            val site = requireNotNull(f.sites.choose(listOf(player)))
            val base = site.base
            (hypot(base.x - player.location.x, base.z - player.location.z) in 50.0..130.0) shouldBe true
            base.y shouldBe 65.0
            base.x shouldBe base.blockX + .5
            base.z shouldBe base.blockZ + .5
            site.spawns.distinct().size shouldBe 4
            site.spawns.all { it.y == 65.0 && it.distance(base) in 3.0..5.0 } shouldBe true
            f.sites.safe(site) shouldBe true
            f.sites.choose(emptyList()) shouldBe null
            every { player.isOnline } returns false
            f.sites.choose(listOf(player)) shouldBe null
            verify(exactly = 0) { f.world.getChunkAt(any<Int>(), any<Int>()) }
        }
    }

    "negative edges cover the complete nine chunks and a new claim vetoes the next check" {
        MockBukkitTestRuntime.open().use {
            val f = SiteFixture()
            val site = f.site(-17, -96)
            f.wg = f.worldGuard
            f.sites.safe(site) shouldBe true
            val expected = (-3..-1).flatMap { x -> (-7..-5).map { z -> x to z } }.toSet()
            f.checkedChunks shouldBe expected
            f.regionBounds shouldBe ((-3..-1) to (-7..-5))
            f.claim = -1 to -5
            f.sites.safe(site) shouldBe false
            f.sites.clear(Location(f.world, -0.5, 65.9, -79.5)) shouldBe false
            f.sites.clear(site.base.clone().add(0.0, 1.25, 0.0)) shouldBe true
            f.claim = null
            f.sites.safe(site) shouldBe true
            f.regionClear = false
            f.sites.safe(site) shouldBe false
            f.regionClear = null
            f.sites.safe(site) shouldBe false
            verify(exactly = 0) { f.claims.getArea(any<Int>(), any<Int>(), any<Int>()) }
        }
    }

    "missing chunks, stale worlds, spawn and border intersections stop before any heightmap or block read" {
        MockBukkitTestRuntime.open().use {
            val f = SiteFixture()
            val site = f.site(-17, -96)
            f.unloaded = -3 to -7
            f.sites.safe(site) shouldBe false
            f.sites.clear(Location(f.world, -32.5, 65.0, -96.5)) shouldBe false
            f.unloaded = null
            f.wg = f.worldGuard
            f.afterRegions = { f.unloaded = -3 to -7 }
            f.sites.safe(site) shouldBe false
            f.afterRegions = {}
            f.unloaded = null
            f.minX = -32.0
            f.sites.safe(site) shouldBe false
            f.minX = -1000.0
            f.sites.safe(f.site(0, 0)) shouldBe false
            f.registered = false
            f.sites.safe(site) shouldBe false
            verify(exactly = 0) { f.world.getHighestBlockYAt(any<Int>(), any<Int>(), any<HeightMap>()) }
            verify(exactly = 0) { f.world.getBlockAt(any<Int>(), any<Int>(), any<Int>()) }
            verify(exactly = 0) { f.world.getChunkAt(any<Int>(), any<Int>()) }
        }
    }

    "an optional provider stays required once seen and unreadable protection never authorizes a site" {
        MockBukkitTestRuntime.open().use {
            val f = SiteFixture()
            val at = f.site(-17, -96).base
            f.deferLoad = true
            f.sites.clear(at) shouldBe false
            f.deferLoad = false
            f.ready.run()
            f.sites.clear(at) shouldBe true
            f.wg = f.worldGuard
            f.sites.clear(at) shouldBe true
            f.wg = null
            f.sites.clear(at) shouldBe false
            f.wg = f.worldGuard
            every { f.worldGuard.isEnabled } returns false
            f.sites.clear(at) shouldBe false
            every { f.worldGuard.isEnabled } returns true
            f.landsEnabled = false
            f.sites.clear(at) shouldBe false
            f.landsEnabled = true
            f.lands = null
            f.sites.clear(at) shouldBe false
            f.lands = f.provider
            f.managed = false
            f.sites.clear(at) shouldBe false
            f.managed = true
            f.locked = -2 to -6
            f.sites.clear(at) shouldBe false
            f.locked = null
            f.readable = false
            f.sites.clear(at) shouldBe false
            f.readable = true
            f.failure = true
            f.sites.clear(at) shouldBe false
            f.failure = false
            f.sites.clear(at) shouldBe true
        }
    }

    "water, roofs, uneven support, a placed natural block and a blocked third air block veto a live site" {
        MockBukkitTestRuntime.open().use {
            val f = SiteFixture()
            val site = f.site(-17, -96)
            f.sites.safe(site) shouldBe true
            for (hazard in listOf(Material.WATER, Material.OAK_PLANKS, Material.CHEST, Material.OAK_LEAVES)) {
                f.blocks[Triple(-19, 64, -93)] = hazard
                f.sites.safe(site) shouldBe false
            }
            f.blocks.clear()
            f.heights[-18 to -95] = 65
            f.sites.safe(site) shouldBe false
            f.heights.clear()
            f.placed = true
            f.sites.safe(site) shouldBe false
            f.placed = false
            f.blocks[Triple(-13, 67, -96)] = Material.GLASS
            f.sites.safe(site) shouldBe false
            f.blocks.clear()
            // A guard already posted three blocks away must not move if the fourth block opens up.
            val closer = site.spawns.first().clone().subtract(1.0, 0.0, 0.0)
            f.sites.safe(site.copy(spawns = listOf(closer) + site.spawns.drop(1))) shouldBe true
            f.heights[-14 to -93] = 65
            f.blocks[Triple(-14, 65, -93)] = Material.SHORT_GRASS
            f.sites.safe(site) shouldBe true
            f.eco = false
            f.sites.safe(site) shouldBe false
        }
    }
})

private class SiteFixture {
    val world = mockk<World>()
    val provider = mockk<Plugin>()
    val worldGuard = mockk<Plugin>()
    val claims = mockk<LandWorld>()
    val checkedChunks = mutableSetOf<Pair<Int, Int>>()
    val heights = mutableMapOf<Pair<Int, Int>, Int>()
    val blocks = mutableMapOf<Triple<Int, Int, Int>, Material>()
    var claim: Pair<Int, Int>? = null
    var locked: Pair<Int, Int>? = null
    var unloaded: Pair<Int, Int>? = null
    var regionBounds: Pair<IntRange, IntRange>? = null
    var regionClear: Boolean? = true
    var afterRegions: () -> Unit = {}
    var deferLoad = false
    lateinit var ready: Runnable
    var wg: Plugin? = null
    var lands: Plugin? = provider
    var landsEnabled = true
    var eco = true
    var placed = false
    var registered = true
    var managed = true
    var readable = true
    var failure = false
    var minX = -1000.0
    val sites: MeteorSites

    init {
        val owner = mockk<Plugin>()
        val server = mockk<Server>()
        val manager = mockk<PluginManager>()
        val id = UUID.randomUUID()
        val border = mockk<WorldBorder>()
        every { owner.server } returns server
        every { owner.logger } returns mockk<Logger>(relaxed = true)
        every { server.pluginManager } returns manager
        every { server.isPrimaryThread } returns true
        every { server.getWorld(id) } answers { if (registered) world else null }
        every { server.spawnRadius } returns 0
        every { manager.getPlugin("Lands") } answers { lands }
        every { manager.getPlugin("WorldGuard") } answers { wg }
        every { manager.isPluginEnabled("eco") } answers { eco }
        every { provider.isEnabled } answers { landsEnabled }
        every { worldGuard.isEnabled } returns true
        every { world.uid } returns id
        every { world.viewDistance } returns 8
        every { world.simulationDistance } returns 8
        every { world.minHeight } returns -64
        every { world.maxHeight } returns 320
        every { world.spawnLocation } returns Location(world, .5, 64.0, .5)
        every { world.worldBorder } returns border
        every { border.isInside(any()) } answers { firstArg<Location>().x >= minX }
        every { world.isChunkLoaded(any<Int>(), any<Int>()) } answers { (firstArg<Int>() to secondArg<Int>()) != unloaded }
        every { world.getHighestBlockYAt(any<Int>(), any<Int>(), HeightMap.WORLD_SURFACE) } answers {
            heights[firstArg<Int>() to secondArg<Int>()] ?: 64
        }
        val byType = mutableMapOf<Material, Block>()
        every { world.getBlockAt(any<Int>(), any<Int>(), any<Int>()) } answers {
            val y = secondArg<Int>()
            val type = blocks[Triple(firstArg<Int>(), y, thirdArg<Int>())] ?: if (y <= 64) Material.GRASS_BLOCK else Material.AIR
            byType.getOrPut(type) { mockk<Block>().also { every { it.type } returns type } }
        }

        val land = mockk<Land>()
        val api = mockk<LandsIntegration>()
        every { api.onLoad(any()) } answers {
            ready = firstArg()
            if (!deferLoad) ready.run()
        }
        every { api.getWorld(world) } answers { if (managed) claims else null }
        every { claims.world } returns world
        every { claims.getLandByUnloadedChunk(any(), any()) } answers {
            if (failure) throw NoSuchMethodError("getLandByUnloadedChunk")
            val chunk = firstArg<Int>() to secondArg<Int>()
            checkedChunks += chunk
            if (chunk == claim) land else null
        }
        val health = mockk<MeteorSiteLands.Health>()
        every { health.readable(claims) } answers { readable }
        every { health.locked(claims, any(), any()) } answers { (secondArg<Int>() to thirdArg<Int>()) == locked }
        sites = MeteorSites(
            owner,
            bindLands = { _, _ -> MeteorSiteLands(api, health) },
            worldGuard = MeteorSiteProtection { _, x, z ->
                regionBounds = x to z
                afterRegions()
                regionClear
            },
            placed = { placed },
        )
    }

    fun site(x: Int, z: Int): MeteorSite {
        fun point(dx: Int, dz: Int) = Location(world, x + dx + .5, 65.0, z + dz + .5)
        return MeteorSite(point(0, 0), listOf(point(4, 0), point(0, 4), point(-4, 0), point(0, -4)))
    }
}
