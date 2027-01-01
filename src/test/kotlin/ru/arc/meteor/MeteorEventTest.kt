package ru.arc.meteor

import io.kotest.core.spec.style.StringSpec
import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldContain
import io.mockk.every
import io.mockk.mockk
import io.mockk.verify
import net.kyori.adventure.text.Component
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer
import org.bukkit.GameMode
import org.bukkit.Location
import org.bukkit.Material
import org.bukkit.Server
import org.bukkit.World
import org.bukkit.entity.Interaction
import org.bukkit.entity.Player
import org.bukkit.event.player.PlayerInteractEntityEvent
import org.bukkit.inventory.EquipmentSlot
import org.bukkit.inventory.ItemStack
import org.bukkit.inventory.PlayerInventory
import org.bukkit.plugin.Plugin
import org.bukkit.plugin.PluginManager
import ru.arc.core.TestTaskScheduler
import ru.arc.paper.chunk.PaperChunkKey
import ru.arc.paper.chunk.PaperChunkTicketAddResult
import ru.arc.paper.chunk.PaperChunkTicketBackend
import ru.arc.paper.chunk.PaperChunkTicketRegistry
import ru.arc.paper.testing.MockBukkitTestRuntime
import java.util.UUID
import java.util.concurrent.CompletableFuture
import java.util.logging.Logger

class MeteorEventTest : StringSpec({
    "only one round, scene falls after the warning, four deaths unlock a single shared item" {
        meteor {
            event.start() shouldContain "45 с"
            event.start() shouldContain "45 с"
            held.size shouldBe 9
            lines.single() shouldContain "vanilla   X -19   Y 70   Z 34"
            scheduler.tick(779)
            verify(exactly = 0) { scene.fall(any()) }
            scheduler.tick(121)
            verify(exactly = 1) {
                scene.warning()
                scene.fall(0.0)
                scene.fall(1.0)
                scene.impact()
                guards.spawn(site.spawns)
                scene.guarding(4)
            }
            click()
            received.size shouldBe 0
            remaining = 1
            scheduler.tick(10)
            verify { scene.guarding(1) }
            verify(exactly = 0) { scene.unlock(any()) }
            remaining = 0
            scheduler.tick(10)
            verify(exactly = 1) { scene.unlock(reward) }
            lines.last() shouldContain "3 минут"
            click(hand = EquipmentSlot.OFF_HAND)
            click(cancelled = true)
            every { player.gameMode } returns GameMode.CREATIVE
            click()
            every { player.gameMode } returns GameMode.SURVIVAL
            full = true
            click()
            received.size shouldBe 0
            verify { player.sendActionBar(any<Component>()) }
            full = false
            giving = { click(other) }
            click()
            click(other)
            received shouldBe listOf(reward)
            held.size shouldBe 0
            verify(exactly = 1) { target.remove(); scene.closeAsync() }
            lines.last() shouldContain "забрал шкатулку"
        }
    }

    "a claim at any transition prevents the next spawn or the payout and releases tickets" {
        for (tick in listOf(899L, 905L, 910L)) meteor {
            event.start()
            remaining = 0
            scheduler.tick(tick)
            safe = false
            if (tick == 910L) click() else scheduler.tick(20)
            held.size shouldBe 0
            received.size shouldBe 0
            if (tick == 899L) verify(exactly = 0) { guards.spawn(any()) }
            if (tick < 910L) verify(exactly = 0) { scene.unlock(any()) }
        }
    }

    "the biomes world uses its loaded Bukkit name, not the backend name" {
        meteor {
            every { world.name } returns "survival"
            event.start() shouldContain "Нужен игрок"
            every { world.name } returns "world_iris_survival"
            event.start(player) shouldContain "До падения"
            lines.single() shouldContain "world_iris_survival   X -19   Y 70   Z 34"
        }
    }

    "world type, missing site, invalid reward and a partial lease cannot announce a fight" {
        meteor {
            every { player.gameMode } returns GameMode.SPECTATOR
            event.start() shouldContain "Нужен игрок"
            every { player.gameMode } returns GameMode.SURVIVAL
            every { world.name } returns "survival_nether"
            event.start() shouldContain "Нужен игрок"
            every { world.name } returns "vanilla"
            candidate = null
            event.start() shouldContain "нет безопасной"
            candidate = site
            prize = null
            event.start() shouldContain "Не удалось"
            prize = reward
            failAt = 4
            event.start() shouldContain "недоступно"
            lines shouldBe emptyList()
            held.size shouldBe 0
        }
    }

    "a missing guard or a cancelled spawn never unlocks the meteor" {
        for (spawned in listOf(false, true)) meteor {
            every { guards.spawn(any()) } returns spawned
            every { guards.tick() } returns false
            remaining = 0
            event.start()
            scheduler.tick(920)
            held.size shouldBe 0
            verify(exactly = 0) { scene.unlock(any()) }
            verify { guards.close() }
        }
    }

    "stop, natural expiry, and shutdown remove the scene and release all chunks" {
        for (end in listOf("stop", "shutdown", "timeout", "abandoned")) meteor {
            event.start()
            if (end == "abandoned") remaining = 0
            scheduler.tick(920)
            when (end) {
                "stop" -> event.stop()
                "shutdown" -> event.closeAsync()
                "timeout" -> scheduler.tick(12 * 1200L)
                else -> scheduler.tick(3 * 1200L)
            }
            click()
            held.size shouldBe 0
            received.size shouldBe 0
            verify(exactly = 1) { scene.closeAsync() }
        }
    }

    "automatic start retries a missing site without duplicate broadcasts or a lingering timer" {
        meteor {
            candidate = null
            scheduler.tick(120000)
            lines.size shouldBe 0
            candidate = site
            scheduler.tick(6000)
            lines.size shouldBe 1
            event.closeAsync()
            scheduler.tick(120000)
            lines.size shouldBe 1
            held.size shouldBe 0
        }
    }
})

private fun meteor(check: MeteorFixture.() -> Unit) {
    MockBukkitTestRuntime.open().use {
        val fixture = MeteorFixture()
        try { fixture.check() } finally { fixture.event.closeAsync().join() }
    }
}

private class MeteorFixture {
    val scheduler = TestTaskScheduler()
    val plugin = mockk<Plugin>()
    val server = mockk<Server>()
    val manager = mockk<PluginManager>(relaxed = true)
    val world = mockk<World>()
    val site = MeteorSite(Location(world, -18.5, 70.0, 34.5), List(4) { Location(world, -15.5 + it, 70.0, 32.5) })
    val sites = mockk<MeteorSites>()
    val scene = mockk<MeteorScene>(relaxUnitFun = true)
    val guards = mockk<MeteorGuards>(relaxUnitFun = true)
    val target = mockk<Interaction>(relaxUnitFun = true)
    val held = mutableSetOf<PaperChunkKey>()
    val lines = mutableListOf<String>()
    val received = mutableListOf<ItemStack>()
    val reward = ItemStack(Material.AMETHYST_SHARD)
    var prize: ItemStack? = reward
    var failAt = -1
    var safe = true
    var full = false
    var remaining = 4
    var candidate: MeteorSite? = site
    var giving: () -> Unit = {}
    val player = actor("Hunter")
    val other = actor("Other")
    val event: MeteorEvent

    init {
        every { plugin.server } returns server
        every { plugin.logger } returns Logger.getAnonymousLogger().apply { useParentHandlers = false }
        every { server.pluginManager } returns manager
        every { server.onlinePlayers } returns listOf(player)
        every { world.uid } returns UUID.randomUUID()
        every { world.name } returns "vanilla"
        every { world.isChunkLoaded(any<Int>(), any<Int>()) } returns true
        every { sites.choose(any()) } answers { candidate }
        every { sites.safe(any()) } answers { safe }
        every { scene.closeAsync() } returns CompletableFuture.completedFuture(null)
        every { guards.spawn(any()) } returns true
        every { guards.tick() } returns true
        every { guards.remaining } answers { remaining }
        every { target.isValid } returns true
        val tickets = PaperChunkTicketRegistry(object : PaperChunkTicketBackend {
            override fun add(key: PaperChunkKey): PaperChunkTicketAddResult {
                if (held.size == failAt) return PaperChunkTicketAddResult.WORLD_UNAVAILABLE
                held.add(key)
                return PaperChunkTicketAddResult.ADDED
            }
            override fun remove(key: PaperChunkKey) = held.remove(key)
        })
        event = MeteorEvent(plugin, tickets, scheduler, sites, { _, _ -> scene }, { _, _ -> guards }, { prize }, { target })
        event.enable()
    }

    private fun actor(name: String): Player {
        val actor = mockk<Player>(relaxUnitFun = true)
        val bag = mockk<PlayerInventory>()
        every { actor.name } returns name
        every { actor.uniqueId } returns UUID.randomUUID()
        every { actor.isOnline } returns true
        every { actor.isDead } returns false
        every { actor.gameMode } returns GameMode.SURVIVAL
        every { actor.location } answers { site.base.clone().add(2.0, 0.0, 0.0) }
        every { actor.world } returns world
        every { actor.hasLineOfSight(any<org.bukkit.entity.Entity>()) } returns true
        every { actor.inventory } returns bag
        every { actor.sendMessage(any<Component>()) } answers {
            lines += PlainTextComponentSerializer.plainText().serialize(firstArg<Component>())
        }
        every { bag.addItem(any<ItemStack>()) } answers {
            val item = firstArg<Array<ItemStack>>().single()
            giving()
            if (full) hashMapOf(0 to item) else {
                received += item
                hashMapOf()
            }
        }
        return actor
    }

    fun click(actor: Player = player, hand: EquipmentSlot = EquipmentSlot.HAND, cancelled: Boolean = false) {
        event.onUse(PlayerInteractEntityEvent(actor, target, hand).also { it.isCancelled = cancelled })
    }
}
