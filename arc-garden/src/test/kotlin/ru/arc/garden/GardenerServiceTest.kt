package ru.arc.garden

import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldContain
import io.mockk.every
import io.mockk.just
import io.mockk.mockk
import io.mockk.mockkConstructor
import io.mockk.mockkObject
import io.mockk.verify
import io.mockk.Runs
import io.papermc.paper.event.player.PrePlayerAttackEntityEvent
import net.kyori.adventure.text.Component
import org.bukkit.GameMode
import org.bukkit.Location
import org.bukkit.NamespacedKey
import org.bukkit.entity.Entity
import org.bukkit.entity.Player
import org.bukkit.event.player.PlayerInteractAtEntityEvent
import org.bukkit.event.player.PlayerInteractEntityEvent
import org.bukkit.event.player.PlayerQuitEvent
import org.bukkit.inventory.EquipmentSlot
import org.bukkit.persistence.PersistentDataType
import org.bukkit.plugin.ServicePriority
import org.bukkit.util.Vector
import ru.arc.paper.api.ArcBlockProtectionService
import ru.arc.paper.testing.MockBukkitTestRuntime
import ru.arc.paper.testing.failOnUnsupportedMockBukkitOperation
import java.util.UUID

class GardenerServiceTest : FunSpec({
    test("the driest authorised planted bed wins at the radius and height limits, even without a visible entity") {
        withGardener {
            val edge = GardenPos(-4, 66, -5)
            plant(edge, 1)
            plant(GardenPos(-2, 64, -1), 2)
            plant(GardenPos(-5, 64, -5), 0) // Outside the circle.
            plant(GardenPos(-2, 67, -1), 0) // Above the work area.
            plant(GardenPos(0, 64, -1), 0)
            protected += GardenPos(0, 65, -1) // The crop is claimed even though its soil is not.
            beds[GardenPos(-1, 64, -2)] = GardenBed()
            world.unloadChunk(-1, 0, true)
            service.place(owner) shouldBe true
            visible = false
            standable = false
            run(299)
            calls.size shouldBe 0
            run(1)
            calls shouldBe listOf(Watering(owner, edge, 1))
            service.status(owner)?.contains("Пауза") shouldBe false
            world.isChunkLoaded(-1, 0) shouldBe false
            scans.toSet().size shouldBe scans.size
            (scans.size <= 4) shouldBe true
        }
    }

    test("moving, resting, logging out and opening a fresh service preserve both the current turn and fatigue") {
        withGardener {
            plant(GardenPos(-2, 64, -1), 2)
            service.place(owner) shouldBe true
            run(200)
            owner.teleport(Location(world, -3.2, 64.0, -1.3))
            service.place(owner) shouldBe true
            service.dismiss(owner)
            service.status(owner) shouldBe null
            service.place(owner) shouldBe true
            service.quit(PlayerQuitEvent(owner, Component.empty(), PlayerQuitEvent.QuitReason.DISCONNECTED))
            run(500)
            calls.size shouldBe 0
            service.join(owner)
            run(99)
            calls.size shouldBe 0
            run(1)
            calls.size shouldBe 1
            val status = checkNotNull(service.status(owner))
            status shouldContain "-4, 64, -2"
            status shouldContain "99%"
            restart()
            service.status(owner) shouldBe status
            run(309)
            calls.size shouldBe 1
            run(1)
            calls.size shouldBe 2
        }
    }

    test("another world, an unloaded home, a revoked claim and a missing hire all pause the same turn") {
        withGardener {
            plant(GardenPos(-2, 64, -1), 2)
            service.place(owner) shouldBe true
            run(299)
            owner.teleport(Location(paper.addSimpleWorld("Other"), 4.5, 64.0, 4.5))
            run(400)
            calls.size shouldBe 0
            owner.teleport(Location(world, -32.5, 64.0, -32.5))
            world.unloadChunk(-1, -1, true) shouldBe true
            run(400)
            world.isChunkLoaded(-1, -1) shouldBe false
            calls.size shouldBe 0
            world.loadChunk(-1, -1)
            employed = false
            run(50)
            calls.size shouldBe 0
            employed = true
            protected += GardenPos(-1, 64, -1)
            run(50)
            calls.size shouldBe 0
            checkNotNull(service.status(owner)) shouldContain "Пауза"
            protected.clear()
            run(11)
            calls.size shouldBe 1
        }
    }

    test("invalid placement keeps the previous site, and a creative preview never waters or persists") {
        withGardener {
            employed = false
            service.place(owner) shouldBe false
            owner.gameMode = GameMode.CREATIVE
            plant(GardenPos(-2, 64, -1), 1)
            service.place(owner) shouldBe true
            val original = service.status(owner)
            owner.teleport(Location(world, -3.1, 64.0, -2.6))
            standable = false
            service.place(owner) shouldBe false
            service.status(owner) shouldBe original
            run(300)
            calls.size shouldBe 0
            owner.persistentDataContainer.has(home) shouldBe false
            owner.persistentDataContainer.has(clock) shouldBe false
            service.quit(PlayerQuitEvent(owner, Component.empty(), PlayerQuitEvent.QuitReason.DISCONNECTED))
            service.join(owner)
            service.status(owner) shouldBe null
            standable = true
            service.place(owner) shouldBe true
            owner.gameMode = GameMode.SURVIVAL
            run(1)
            service.status(owner) shouldBe null
            calls.size shouldBe 0
        }
    }

    test("a guest right click can send two entity events but only one refusal") {
        withGardener {
            service.place(owner) shouldBe true
            val guest = mockk<Player>(relaxed = true)
            every { guest.uniqueId } returns UUID.randomUUID()
            val aimed = PlayerInteractAtEntityEvent(guest, actor, Vector(), EquipmentSlot.HAND)
            val general = PlayerInteractEntityEvent(guest, actor, EquipmentSlot.HAND)
            service.interactAt(aimed)
            service.interact(general)
            aimed.isCancelled shouldBe true
            general.isCancelled shouldBe true
            verify(exactly = 1) { guest.sendActionBar(any<Component>()) }
        }
    }

    test("both clicks restore energy for the nearby owner only, with no free or duplicate watering") {
        withGardener {
            plant(GardenPos(-2, 64, -1), 1)
            owner.persistentDataContainer.set(clock, PersistentDataType.INTEGER_ARRAY, intArrayOf(36_000, 1800))
            service.place(owner) shouldBe true
            val guest = paper.addPlayer("Visitor")
            guest.teleport(owner.location)
            val stranger = PrePlayerAttackEntityEvent(guest, actor, true)
            service.attack(stranger)
            stranger.isCancelled shouldBe true
            checkNotNull(service.status(owner)) shouldContain "0%"
            val origin = owner.location
            owner.teleport(origin.clone().add(7.0, 0.0, 0.0))
            service.interact(PlayerInteractEntityEvent(owner, actor))
            checkNotNull(service.status(owner)) shouldContain "0%"
            owner.teleport(origin)
            val right = PlayerInteractAtEntityEvent(owner, actor, Vector(), EquipmentSlot.HAND)
            service.interactAt(right)
            right.isCancelled shouldBe true
            checkNotNull(service.status(owner)) shouldContain "100%"
            run(299)
            calls.size shouldBe 0
            service.attack(PrePlayerAttackEntityEvent(owner, actor, true))
            checkNotNull(service.status(owner)) shouldContain "100%"
            run(1)
            calls.size shouldBe 1
        }
    }

    test("a failed animation cannot interrupt watering every 60 seconds at half energy") {
        withGardener {
            plant(GardenPos(-2, 64, -1), 2)
            owner.persistentDataContainer.set(clock, PersistentDataType.INTEGER_ARRAY, intArrayOf(17_998, 2))
            every { anyConstructed<GardenerWalk>().update() } throws IllegalStateException("missing model")
            service.place(owner) shouldBe true
            run(1)
            calls.size shouldBe 1
            checkNotNull(service.status(owner)) shouldContain "50%"
            run(599)
            calls.size shouldBe 1
            run(1)
            calls.size shouldBe 2
        }
    }

    test("one turn adds precisely one water every 90 seconds at minimum energy") {
        withGardener {
            plant(GardenPos(-2, 64, -1), 2)
            owner.persistentDataContainer.set(clock, PersistentDataType.INTEGER_ARRAY, intArrayOf(36_000, 1800))
            service.place(owner) shouldBe true
            run(899)
            calls.size shouldBe 0
            run(1)
            calls.size shouldBe 1
            run(900)
            calls.size shouldBe 2
        }
    }
})

private data class Watering(val player: Player?, val bed: GardenPos, val amount: Int)

private class GardenerFixture(val paper: MockBukkitTestRuntime) {
    val owner = paper.addPlayer("Grower")
    val world = paper.addSimpleWorld("vanilla")
    val home = NamespacedKey("arcgarden", "gardener_home")
    val clock = NamespacedKey("arcgarden", "gardener_clock")
    val protected = mutableSetOf<GardenPos>()
    val beds = mutableMapOf<GardenPos, GardenBed>()
    val calls = mutableListOf<Watering>()
    val scans = mutableListOf<Pair<Int, Int>>()
    var employed = true
    var visible = true
    var standable = true
    private val anchor = Location(world, -.5, 64.0, -.5)
    val actor = mockk<Entity>()
    private val store = mockk<GardenStore>()
    var service = service()

    init {
        val plugin = paper.createSimplePlugin("GardenTest")
        GardenAccess.install(plugin)
        val claims = ArcBlockProtectionService { id, x, y, z -> id == world.uid && GardenPos(x, y, z) in protected }
        paper.server.servicesManager.register(ArcBlockProtectionService::class.java, claims, plugin, ServicePriority.Normal)
        world.loadChunk(-1, -1)
        world.loadChunk(0, -1)
        owner.teleport(anchor)
        every { store.get(any()) } answers {
            val at = firstArg<Location>()
            val cx = at.blockX shr 4
            val cz = at.blockZ shr 4
            scans += cx to cz
            GardenChunk(beds.filterKeys { it.x shr 4 == cx && it.z shr 4 == cz }.toMutableMap())
        }
        val id = UUID.randomUUID()
        every { actor.uniqueId } returns id
        every { actor.location } answers { anchor.clone() }
        every { actor.world } returns world
        every { GardenerWalk.isWorker(actor) } returns true
        every { GardenerWalk.canStand(owner, any()) } answers { standable }
        every { anyConstructed<GardenerWalk>().entityId } answers { if (visible) id else null }
        every { anyConstructed<GardenerWalk>().location } answers { if (visible) anchor.clone() else null }
        every { anyConstructed<GardenerWalk>().update() } just Runs
        every { anyConstructed<GardenerWalk>().wave(any()) } just Runs
        every { anyConstructed<GardenerWalk>().close() } just Runs
    }

    private fun service() = GardenerService(store, { player, at, amount ->
        calls += Watering(player, GardenPos(at), amount)
        true
    }, { employed && it == owner })

    fun restart() {
        service.close()
        service = service()
        service.join(owner)
    }

    fun plant(at: GardenPos, water: Int) {
        beds[at] = GardenBed(water = water, plant = GardenPlant("cherry"))
    }

    fun run(calls: Int) = repeat(calls) { service.tick() }
}

private fun withGardener(check: GardenerFixture.() -> Unit) = failOnUnsupportedMockBukkitOperation {
    MockBukkitTestRuntime.open().use { paper ->
        mockkObject(GardenerWalk.Companion) {
            mockkConstructor(GardenerWalk::class) {
                val fixture = GardenerFixture(paper)
                try { fixture.check() } finally { fixture.service.close() }
            }
        }
    }
}
