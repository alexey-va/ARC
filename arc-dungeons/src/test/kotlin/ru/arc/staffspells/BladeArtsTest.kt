package ru.arc.staffspells

import com.magmaguy.elitemobs.combatsystem.CombatDamageContext
import io.kotest.core.spec.style.FreeSpec
import io.kotest.matchers.doubles.plusOrMinus
import io.kotest.matchers.shouldBe
import io.mockk.every
import io.mockk.mockk
import io.mockk.mockkObject
import io.mockk.mockkStatic
import io.mockk.unmockkObject
import io.mockk.unmockkStatic
import io.mockk.verify
import org.bukkit.Location
import org.bukkit.damage.DamageSource
import org.bukkit.entity.LivingEntity
import org.bukkit.entity.Zombie
import org.bukkit.event.entity.EntityDamageByEntityEvent
import org.bukkit.event.entity.EntityDamageEvent.DamageCause
import org.joml.Vector3f
import ru.arc.core.Tasks
import ru.arc.core.TestTaskScheduler
import ru.arc.eliteloot.BladeStyle
import ru.arc.paper.testing.MockBukkitTestRuntime
import ru.arc.paper.testing.failOnUnsupportedMockBukkitOperation
import java.util.UUID

class BladeArtsTest : FreeSpec({
    "immediate wolf Q after a charged combo lands after the native hurt window without modifying it" {
        val contact = bladeContactTick(BladeStyle.WOLF, BladeMove.AWAKENED, 0)
        for (remaining in 0..20) {
            val wait = bladeWindup(remaining, 20, contact)
            (remaining - (wait + contact - 1) <= 10) shouldBe true
        }
        bladeWindup(20, 20, contact) shouldBe 7
        bladeWindup(19, 20, contact) shouldBe 6
        bladeWindup(0, 20, contact) shouldBe 0
    }

    "priming is capped, slot-bound, spent on use and cannot bypass either recovery by sword switching" {
        val grip = BladeGrip(BladeStyle.RIFT, "one", 0)
        val state = BladeRhythm()
        val second = grip.copy(serial = "two")
        repeat(3) { state.awaken(grip) }
        state.mode(second) shouldBe BladeMove.NORMAL
        state.mode(grip.copy(slot = 1)) shouldBe BladeMove.NORMAL
        state.mode(grip) shouldBe BladeMove.AWAKENED
        state.startArt(grip, 24)
        state.mode(grip) shouldBe BladeMove.NORMAL
        state.startGuard(grip, 30)
        state.awaken(grip)
        state.reset()
        state.guarding(grip, 31) shouldBe false
        state.mode(grip) shouldBe BladeMove.NORMAL
        state.remaining(189, true) shouldBe 1
        state.remaining(190, true) shouldBe 0
        state.remaining(203, false) shouldBe 1
        state.remaining(204, false) shouldBe 0
    }

    "one frontal melee contact in seven ticks grants forty ticks to hit the same enemy exactly once" {
        val rhythm = BladeRhythm()
        val grip = BladeGrip(BladeStyle.DRAGON, "dragon", 1)
        val enemy = UUID.randomUUID()
        val stranger = UUID.randomUUID()
        rhythm.startGuard(grip, 100)
        rhythm.guarding(grip, 99) shouldBe false
        rhythm.guarding(grip, 100) shouldBe true
        rhythm.guarding(grip, 107) shouldBe false
        rhythm.block(grip.copy(serial = "copy"), enemy, 104) shouldBe false
        rhythm.block(grip, enemy, 106) shouldBe true
        rhythm.block(grip, stranger, 106) shouldBe false
        rhythm.counterTicks(grip, 105) shouldBe 0
        rhythm.counterTicks(grip, 106) shouldBe 40
        rhythm.counterTicks(grip.copy(serial = "other"), 107) shouldBe 0
        rhythm.canCounter(grip, stranger, 107) shouldBe false
        rhythm.counterTicks(grip, 145) shouldBe 1
        rhythm.counterTicks(grip, 146) shouldBe 0
        rhythm.canCounter(grip, enemy, 145) shouldBe true
        rhythm.canCounter(grip, enemy, 146) shouldBe false
        rhythm.consumeCounter()
        rhythm.canCounter(grip, enemy, 145) shouldBe false
        bladeGuardFaces(Vector3f(0f, 0f, 4.5f)) shouldBe true
        listOf(Vector3f(0f, 0f, -2f), Vector3f(1f, 0f, .1f), Vector3f(0f, 0f, 4.51f),
            Vector3f(0f, 3f, 1f), Vector3f(Float.NaN)).forEach { bladeGuardFaces(it) shouldBe false }
    }

    "the contact volume follows yaw on flat floors, with a forward cone, a lane and two bounded rings" {
        for (yaw in listOf(-180f, -90f, -33f, 0f, 90f, 180f)) {
            val frame = BladeFrame(Location(null, -12.7, 45.0, 23.1, yaw, -90f))
            val p = frame.local(frame.at(-.5, 3.5))
            (p.distance(Vector3f(-.5f, 0f, 3.5f)) < .0001f) shouldBe true
            bladeInArea(BladeStyle.RIFT, p, 5f) shouldBe true
            bladeInArea(BladeStyle.RIFT, p, 3f) shouldBe false
        }
        bladeInArea(BladeStyle.RIFT, Vector3f(1f, 0f, 2f), 5f) shouldBe false
        bladeInArea(BladeStyle.PHOENIX, Vector3f(1.45f, 0f, 4.75f), 2.4f) shouldBe true
        bladeInArea(BladeStyle.PHOENIX, Vector3f(1.45f, 0f, 1f), 2.4f) shouldBe false
        bladeInArea(BladeStyle.LOTUS, Vector3f(0f, 0f, -3.25f), 0f) shouldBe true
        bladeInArea(BladeStyle.LOTUS, Vector3f(0f, 0f, -3.26f), 0f) shouldBe false
        bladeInArea(BladeStyle.DRAGON, Vector3f(-3.59f, 0f, 0f), 0f) shouldBe true
        for (style in BladeStyle.entries) {
            bladeInArea(style, Vector3f(0f, 2f, 1f), 5f) shouldBe false
            bladeInArea(style, Vector3f(Float.NaN), 5f) shouldBe false
        }
    }

    "different leaders for one target and full packs, one charge multiplier, contacts inside visible frames" {
        val styles = BladeStyle.entries
        fun rate(s: BladeStyle, group: Boolean) =
            (s.primary + s.secondary * (if (group) s.targets - 1 else 0)) / s.cooldownSeconds
        styles.maxBy { rate(it, false) } shouldBe BladeStyle.RIFT
        styles.maxBy { rate(it, true) } shouldBe BladeStyle.PHOENIX
        val frame = BladeFrame(Location(null, 0.0, 0.0, 0.0))
        for (style in styles) for (move in BladeMove.entries) {
            val plan = BladeArtPlan(frame, BladeGrip(style, style.id, 0), move, emptyList(), frame.origin)
            for (i in 0 until style.targets) {
                val tick = bladeContactTick(style, move, i, 3.8f)
                (tick in 0 until move.duration && tick % 2 == 0) shouldBe true
                val factor = if (move == BladeMove.AWAKENED) 1.35 else 1.0
                plan.power(i) shouldBe ((if (i == 0) style.primary else style.secondary) * factor plusOrMinus .00001)
            }
        }
        val guard = bladeGuardParts(0)
        guard.size shouldBe 20
        for (t in 1..7) bladeGuardParts(t).map { it.identity } shouldBe guard.map { it.identity }
        bladeGuardParts(8) shouldBe emptyList()
    }

    "a real scheduled Q with a restored grip moves once, lands at t16 and cannot hit twice or continue after reset" {
        bladeRuntime {
            val origin = player.location
            fun hud() = arts.hudState(player.uniqueId, grip, 0)
            hud() shouldBe BladeHudState(grip)
            arts.confirmed(player, enemy, grip, 3, false)
            hud().awakened shouldBe true
            allowed = false
            arts.cast(player, grip)
            player.location shouldBe origin
            hud().awakened shouldBe true
            allowed = true
            arts.cast(player, grip)
            hud() shouldBe BladeHudState(grip, qTicks = 180)
            (player.location.distance(origin) > 4.9) shouldBe true
            arts.cast(player, grip)
            tick(15)
            hits shouldBe emptyList()
            tick(1)
            hits.single() shouldBe (1.32 * 1.35 plusOrMinus .00001)
            tick(164)
            hud().qTicks shouldBe 0
            player.teleport(origin)
            arts.cast(player, grip)
            arts.reset(player.uniqueId)
            tick(12)
            hits.size shouldBe 1
        }
    }

    "hit sparks follow a moving target and a rejected hit produces no contact feedback" {
        bladeRuntime {
            val controller = mockk<StaffSpellController>()
            val bursts = mutableListOf<Location>()
            every { controller.bladeArt(any(), any(), any(), any(), any()) } returns null
            every { controller.isBladeHudVisible(any()) } returns false
            every { controller.bladeParticles(player.uniqueId, any(), any()) } answers {
                bursts += secondArg<Location>().clone()
            }
            mockkObject(StaffSpellsModule)
            try {
                every { StaffSpellsModule.activeController() } returns controller
                val origin = player.location
                arts.cast(player, grip)
                val moved = enemy.location.add(.75, .0, .35)
                enemy.teleport(moved)
                tick(9)
                bursts shouldBe emptyList()
                tick(1)
                bursts shouldBe listOf(moved)
                tick(170)
                player.teleport(origin)
                every { BladeArtDamage.hit(player, enemy, any()) } returns false
                arts.cast(player, grip)
                tick(10)
                verify(exactly = 2) { BladeArtDamage.hit(player, enemy, any()) }
                bursts shouldBe listOf(moved)
            } finally {
                unmockkObject(StaffSpellsModule)
            }
        }
    }

    "wolf waits out a fresh LMB on a single target, then makes one jump and one empowered contact" {
        bladeRuntime {
            grip = grip.copy(style = BladeStyle.WOLF)
            enemy.maximumNoDamageTicks = 20
            enemy.noDamageTicks = 19
            arts.confirmed(player, enemy, grip, 3, false)
            val start = player.location
            arts.cast(player, grip)
            enemy.noDamageTicks shouldBe 19
            tick(9)
            player.location shouldBe start
            hits shouldBe emptyList()
            tick(1)
            player.location.distance(enemy.location) shouldBe (.95 plusOrMinus .00001)
            tick(24)
            hits.single() shouldBe (1.23 * 1.35 plusOrMinus .00001)
        }
    }

    "parrying rejects a projectile, a blocked hit and a second melee attack, and authorizes only the attacker" {
        bladeRuntime {
            fun hud() = arts.hudState(player.uniqueId, grip, 0)
            arts.parry(player, grip)
            hud() shouldBe BladeHudState(grip, fTicks = 160, guarding = true)
            blow(DamageCause.PROJECTILE) shouldBe false
            blow(amount = .0) shouldBe false
            CombatDamageContext.runEliteToPlayerMultiplier(1.75) {
                blow() shouldBe false
                bladeNativeMelee() shouldBe false
            }
            CombatDamageContext.runEliteToPlayerBypass { blow() shouldBe false }
            bladeNativeMelee() shouldBe true
            tick(6)
            blow() shouldBe true
            hud() shouldBe BladeHudState(grip, fTicks = 154, counterTicks = 40)
            blow() shouldBe false
            arts.canCounter(player.uniqueId, grip, UUID.randomUUID()) shouldBe false
            arts.canCounter(player.uniqueId, grip, enemy.uniqueId) shouldBe true
            arts.confirmed(player, enemy, grip, 1, true)
            hud().counterTicks shouldBe 0
            arts.canCounter(player.uniqueId, grip, enemy.uniqueId) shouldBe false
            arts.parry(player, grip)
            blow() shouldBe false
        }
    }
})

private class BladeRuntimeFixture(paper: MockBukkitTestRuntime, val scheduler: TestTaskScheduler) : AutoCloseable {
    private val world = paper.addSimpleWorld("art")
    val player = paper.addPlayer("blade").apply { teleport(Location(world, .5, 64.0, .5)) }
    val enemy = world.spawn(Location(world, .5, 64.0, 2.55), Zombie::class.java)
    var allowed = true
    var grip = BladeGrip(BladeStyle.RIFT, "blade", 2)
    val hits = mutableListOf<Double>()
    private var now = 0
    val arts = BladeArts(now = { now })
    init {
        every { bladeGrip(player) } answers { grip }
        every { eligibleBlade(player) } returns true
        every { BladeArtDamage.target(player, any()) } answers { allowed && secondArg<LivingEntity>() == enemy }
        every { BladeArtDamage.hit(player, enemy, any()) } answers { hits += thirdArg<Double>(); true }
        every { BladeTravel.safeEnd(player, any(), any()) } answers { thirdArg<Location>() }
        every { BladeTravel.dash(player, any()) } answers { player.teleport(secondArg<Location>()) }
    }
    fun tick(n: Int) { repeat(n) { now++; scheduler.tick(1) } }
    fun blow(cause: DamageCause = DamageCause.ENTITY_ATTACK, amount: Double = 3.0): Boolean {
        var cancelled = false
        val attack = mockk<EntityDamageByEntityEvent>()
        val source = mockk<DamageSource>()
        every { attack.entity } returns player
        every { attack.damager } returns enemy
        every { attack.cause } returns cause
        every { attack.damageSource } returns source
        every { attack.finalDamage } returns amount
        every { attack.isCancelled } answers { cancelled }
        every { attack.isCancelled = any() } answers { cancelled = firstArg() }
        every { source.directEntity } returns enemy
        every { source.causingEntity } returns enemy
        arts.observeIncoming(attack)
        arts.incoming(attack)
        return cancelled
    }
    override fun close() = arts.close()
}

private fun bladeRuntime(test: BladeRuntimeFixture.() -> Unit) = failOnUnsupportedMockBukkitOperation {
    val scheduler = TestTaskScheduler()
    MockBukkitTestRuntime.open().use { paper ->
        Tasks.withScheduler(scheduler) {
            mockkObject(BladeTravel, BladeArtDamage)
            mockkStatic(::bladeGrip)
            try {
                BladeRuntimeFixture(paper, scheduler).use { it.test() }
            } finally {
                unmockkStatic(::bladeGrip)
                unmockkObject(BladeTravel, BladeArtDamage)
            }
        }
    }
}
