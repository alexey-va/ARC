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
import kotlin.random.Random

class MeteorEventTest : StringSpec({
    "only one round, scene falls after the warning, four deaths unlock a single shared collection" {
        meteor {
            event.start(requested = MeteorType.FROST) shouldContain "45 с"
            event.start() shouldContain "45 с"
            held.size shouldBe 9
            lines.single() shouldContain "vanilla   X -19   Y 70   Z 34"
            scheduler.tick(779)
            verify(exactly = 0) { scene.fall(any()) }
            scheduler.tick(121)
            verify(exactly = 1) {
                scene.warning(MeteorType.FROST)
                scene.fall(0.0)
                scene.fall(1.0)
                scene.impact()
                guards.spawn(site.spawns, MeteorType.FROST)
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
            verify(exactly = 1) { scene.unlock(rolled.items) }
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
            received shouldBe rolled.items
            rolls shouldBe 1
            held.size shouldBe 0
            verify(exactly = 1) { target.remove(); scene.closeAsync() }
            lines[lines.lastIndex - 1] shouldContain "забрал добычу"
            lines.last() shouldContain "Ваша добыча"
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
            if (tick == 899L) verify(exactly = 0) { guards.spawn(any(), any()) }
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
            every { guards.spawn(any(), any()) } returns spawned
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

    "a restart preserves the next attempt and does not replay missed encounters" {
        meteor {
            event.status() shouldContain "100 мин."
            event.closeAsync()
            now += 98 * 60_000
            event = freshEvent()
            event.status() shouldContain "2 мин."
            scheduler.tick(2 * 1200L - 1)
            lines.size shouldBe 0
            scheduler.tick(1)
            lines.size shouldBe 1
            event.closeAsync()
            now += 7 * 24 * 60 * 60_000
            event = freshEvent()
            scheduler.tick(2)
            lines.size shouldBe 2
            rolls shouldBe 2
        }
    }

    "all themes pass their own type through the fight and pay the displayed stacks once" {
        for (type in MeteorType.entries) meteor {
            event.start(player, type) shouldContain type.title
            lines.single() shouldContain type.tactic
            remaining = 0
            scheduler.tick(910)
            verify { scene.warning(type); guards.spawn(site.spawns, type); scene.unlock(rolled.items) }
            click()
            click(other)
            received shouldBe rolled.items
            (received.size in 5..6) shouldBe true
            rolls shouldBe 1
        }
    }

    "aftershock frames end after the initial impact and never cancel a fight on rendering failure" {
        for (fail in listOf(false, true)) meteor {
            if (fail) every { scene.afterImpact(4) } throws IllegalStateException("missing effect")
            event.start()
            scheduler.tick(900)
            verify(exactly = 0) { scene.afterImpact(any()) }
            scheduler.tick(40)
            verify(exactly = if (fail) 3 else 15) { scene.afterImpact(any()) }
            verify(exactly = 1) { scene.afterImpact(30) }
            remaining = 0
            scheduler.tick(10)
            click()
            received shouldBe rolled.items
        }
    }

    "automatic start retries a missing site without duplicate broadcasts or a lingering timer" {
        meteor {
            candidate = null
            scheduler.tick(120000)
            event.status() shouldContain "5 мин."
            event.status() shouldContain "нет безопасной"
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
        val fixture = MeteorFixture(it.addSimpleWorld("schedule"))
        try { fixture.check() } finally { fixture.event.closeAsync().join() }
    }
}

private class MeteorFixture(private val primary: World) {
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
    var event: MeteorEvent
    var rolls = 0
    var now = 1_800_000_000_000L
    lateinit var rolled: MeteorLoot
    private val tickets: PaperChunkTicketRegistry

    init {
        every { plugin.server } returns server
        every { plugin.logger } returns Logger.getAnonymousLogger().apply { useParentHandlers = false }
        every { server.pluginManager } returns manager
        every { server.worlds } returns listOf(primary)
        every { server.onlinePlayers } returns listOf(player)
        every { world.uid } returns UUID.randomUUID()
        every { world.name } returns "vanilla"
        every { world.isChunkLoaded(any<Int>(), any<Int>()) } returns true
        every { sites.choose(any()) } answers { candidate }
        every { sites.safe(any()) } answers { safe }
        every { scene.closeAsync() } returns CompletableFuture.completedFuture(null)
        every { guards.spawn(any(), any()) } returns true
        every { guards.tick() } returns true
        every { guards.remaining } answers { remaining }
        every { target.isValid } returns true
        tickets = PaperChunkTicketRegistry(object : PaperChunkTicketBackend {
            override fun add(key: PaperChunkKey): PaperChunkTicketAddResult {
                if (held.size == failAt) return PaperChunkTicketAddResult.WORLD_UNAVAILABLE
                held.add(key)
                return PaperChunkTicketAddResult.ADDED
            }
            override fun remove(key: PaperChunkKey) = held.remove(key)
        })
        event = freshEvent()
    }

    fun freshEvent() = MeteorEvent(plugin, tickets, scheduler, sites, { _, _ -> scene }, { _, _ -> guards }, { type ->
        rolls++
        rolled = MeteorLoot.roll(type, Random(231), { prize }, {
            if (type == MeteorType.EMBER) "ae_enchanted" else "ae_master"
        })
        rolled
    }, { target }, { now }).also { it.enable() }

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
        var storage = arrayOfNulls<ItemStack>(36)
        every { bag.storageContents } answers {
            if (full) Array(36) { ItemStack(Material.STONE, 64) } else storage
        }
        every { bag.storageContents = any() } answers {
            giving()
            storage = firstArg<Array<ItemStack?>>()
            received.addAll(storage.filterNotNull())
        }
        return actor
    }

    fun click(actor: Player = player, hand: EquipmentSlot = EquipmentSlot.HAND, cancelled: Boolean = false) {
        event.onUse(PlayerInteractEntityEvent(actor, target, hand).also { it.isCancelled = cancelled })
    }
}
