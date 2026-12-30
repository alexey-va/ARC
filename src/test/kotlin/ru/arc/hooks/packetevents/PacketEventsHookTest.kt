package ru.arc.hooks.packetevents

import io.kotest.core.spec.style.StringSpec
import io.kotest.assertions.throwables.shouldThrow
import io.kotest.matchers.shouldBe
import io.mockk.every
import io.mockk.mockk
import io.mockk.verify
import io.mockk.verifySequence
import net.kyori.adventure.text.Component
import net.kyori.adventure.util.TriState
import org.bukkit.entity.LivingEntity
import org.bukkit.event.player.PlayerChangedWorldEvent
import org.bukkit.event.player.PlayerQuitEvent
import org.bukkit.plugin.ServicePriority
import ru.arc.paper.api.ArcNativeCleanupService
import ru.arc.paper.entity.PaperViewerEntityGlow
import ru.arc.paper.testing.MockBukkitTestRuntime
import java.util.concurrent.CompletableFuture
import java.util.concurrent.CancellationException
import java.util.function.BooleanSupplier

class PacketEventsHookTest : StringSpec({
    "bulk retirement visits one pair per host step and never erases a newer selection" {
        MockBukkitTestRuntime.open().use { paper ->
            val host = ManualGlowCleanup()
            paper.server.servicesManager.register(ArcNativeCleanupService::class.java, host,
                paper.createSimplePlugin("Cleanup"), ServicePriority.Normal)
            val viewer = paper.addPlayer("Buyer")
            val actors = (0..5).map { paper.addPlayer("Actor$it") }
            val packets = CompletableFuture<Void>()
            val restored = mutableListOf<LivingEntity>()
            val glow = mockk<PaperViewerEntityGlow>(relaxed = true) {
                every { cleanupDrained() } answers { packets.copy() }
                every { set(viewer, any<LivingEntity>(), false) } answers { restored.add(secondArg()); Unit }
            }
            val hook = PacketEventsHook(glow)
            for (actor in actors) hook.setEntityGlowingFor(actor, viewer, true, "contract-desks")
            hook.setEntityGlowingFor(actors[4], viewer, true, "investigation")
            val observer = hook.clearEntityGlow("contract-desks")
            val completion = hook.clearEntityGlow("contract-desks")
            observer.cancel(false) shouldBe true
            restored.size shouldBe 0
            host.step()
            restored shouldBe listOf(actors[0])
            hook.setEntityGlowingFor(actors[3], viewer, true, "contract-desks")
            repeat(8) {
                val count = restored.size
                host.step()
                (restored.size - count <= 1) shouldBe true
            }
            restored shouldBe listOf(actors[0], actors[1], actors[2], actors[5])
            completion.isDone shouldBe false
            packets.complete(null)
            completion.join() shouldBe null
            hook.setEntityGlowingFor(actors[3], viewer, false, "contract-desks")
            hook.setEntityGlowingFor(actors[4], viewer, false, "investigation")
            restored.takeLast(2) shouldBe listOf(actors[3], actors[4])
        }
    }

    "one failed native restore does not skip the next pair or acknowledge undrained packets" {
        MockBukkitTestRuntime.open().use { paper ->
            val host = ManualGlowCleanup()
            paper.server.servicesManager.register(ArcNativeCleanupService::class.java, host,
                paper.createSimplePlugin("Cleanup"), ServicePriority.Normal)
            val viewer = paper.addPlayer("Buyer")
            val first = paper.addPlayer("First")
            val second = paper.addPlayer("Second")
            val packets = CompletableFuture<Void>()
            val glow = mockk<PaperViewerEntityGlow>(relaxed = true) {
                every { cleanupDrained() } returns packets.copy()
                every { set(viewer, first, false) } throws IllegalStateException("metadata unavailable")
            }
            val hook = PacketEventsHook(glow)
            hook.setEntityGlowingFor(first, viewer, true, "contract-desks")
            hook.setEntityGlowingFor(second, viewer, true, "contract-desks")
            val completion = hook.clearEntityGlow("contract-desks")
            repeat(3) { host.step() }
            verify(exactly = 1) { glow.set(viewer, second, false) }
            completion.isDone shouldBe false
            packets.complete(null)
            completion.isCompletedExceptionally shouldBe true
            hook.setEntityGlowingFor(second, viewer, true, "contract-desks")
            val retry = hook.clearEntityGlow("contract-desks")
            repeat(2) { host.step() }
            retry.join() shouldBe null
            verify(exactly = 2) { glow.set(viewer, second, false) }
        }
    }

    "failed initial callback restores the previous figure or the native owner" {
        MockBukkitTestRuntime.open().use { paper ->
            val viewer = paper.addPlayer("Viewer")
            val buyer = paper.addPlayer("Buyer")
            val glow = mockk<PaperViewerEntityGlow>(relaxed = true)
            val targets = ViewerGlowTargets(glow)
            targets.set(viewer, buyer, true, "contract-desks")
            shouldThrow<IllegalStateException> { targets.bind(viewer, buyer) { error("bind") } }
            verifySequence {
                glow.set(viewer, buyer, true)
                glow.set(viewer, buyer, false)
                glow.set(viewer, buyer, true)
            }
            val prior = mutableListOf<Boolean>()
            val figure = targets.bind(viewer, buyer) { prior.add(it) }
            shouldThrow<IllegalStateException> { targets.bind(viewer, buyer) { error("replace") } }
            targets.set(viewer, buyer, false, "contract-desks")
            prior shouldBe listOf(true, false, true, false)
            figure.close()
            shouldThrow<IllegalStateException> { targets.bind(viewer, buyer) { error("empty") } }
            targets.set(viewer, buyer, true, "new-request")
            verify(exactly = 3) { glow.set(viewer, buyer, true) }
        }
    }

    "native retirement runs and drains even when a figure cancels during hook shutdown" {
        MockBukkitTestRuntime.open().use { paper ->
            val viewer = paper.addPlayer("Viewer")
            val buyer = paper.addPlayer("Buyer")
            val packets = CompletableFuture<Void>()
            val glow = mockk<PaperViewerEntityGlow>(relaxed = true) {
                every { closeAsync() } returns packets.copy()
            }
            val hook = PacketEventsHook(glow)
            var closing = false
            hook.bindFigure(buyer, viewer) { if (closing) throw CancellationException("closing") }
            closing = true
            val done = hook.closeAsync()
            verify(exactly = 1) { glow.closeAsync() }
            done.isDone shouldBe false
            packets.complete(null)
            done.isCompletedExceptionally shouldBe true
        }
    }

    "a broken figure cannot block another viewer or shutdown and recovers on the next request" {
        MockBukkitTestRuntime.open().use { paper ->
            val first = paper.addPlayer("First")
            val second = paper.addPlayer("Second")
            val buyer = paper.addPlayer("Buyer")
            val glow = mockk<PaperViewerEntityGlow>(relaxed = true) {
                every { closeAsync() } returns CompletableFuture.completedFuture(null)
            }
            val hook = PacketEventsHook(glow)
            var broken = false
            val updates = mutableListOf<Boolean>()
            val other = mutableListOf<Boolean>()
            hook.bindFigure(buyer, first) { check(!broken); updates.add(it) }
            hook.bindFigure(buyer, second) { other.add(it) }
            broken = true
            repeat(2) { hook.setEntityGlowingFor(buyer, first, true, "contract-desks") }
            hook.setEntityGlowingFor(buyer, second, true, "contract-desks")
            broken = false
            hook.setEntityGlowingFor(buyer, first, true, "contract-desks")
            updates shouldBe listOf(false, true)
            broken = true
            hook.closeAsync().join()
            other shouldBe listOf(false, true, false)
            verify(exactly = 1) { glow.closeAsync() }
            verify(exactly = 0) { glow.set(first, buyer, any()) }
        }
    }

    "native glow follows one viewer onto the visible figure and back while sources overlap" {
        MockBukkitTestRuntime.open().use { paper ->
            val first = paper.addPlayer("First")
            val second = paper.addPlayer("Second")
            val buyer = paper.addPlayer("Buyer")
            val other = paper.addPlayer("Other")
            val glow = mockk<PaperViewerEntityGlow>(relaxed = true)
            val targets = ViewerGlowTargets(glow)
            val highlighted = mutableListOf<Boolean>()
            targets.set(first, buyer, true, "contract-desks")
            val figure = targets.bind(first, buyer) { highlighted.add(it) }
            targets.set(second, buyer, true, "investigation")
            targets.set(first, buyer, true, "waiter")
            targets.set(first, buyer, true, "waiter")
            targets.set(first, buyer, false, "contract-desks")
            highlighted shouldBe listOf(true)
            targets.set(first, buyer, false, "waiter")
            targets.set(first, other, true, "waiter")
            highlighted shouldBe listOf(true, false)
            targets.set(first, buyer, true, "odd-jobs")
            figure.close()
            figure.close()
            targets.set(first, buyer, false, "odd-jobs")
            targets.set(second, buyer, false, "investigation")
            highlighted shouldBe listOf(true, false, true)
            verifySequence {
                glow.set(first, buyer, true)
                glow.set(first, buyer, false)
                glow.set(second, buyer, true)
                glow.set(first, other, true)
                glow.set(first, buyer, true)
                glow.set(first, buyer, false)
                glow.set(second, buyer, false)
            }
        }
    }

    "replaced figure leases and disconnected viewers cannot reactivate a hidden body" {
        MockBukkitTestRuntime.open().use { paper ->
            val viewer = paper.addPlayer("Viewer")
            val guest = paper.addPlayer("Guest")
            val glow = mockk<PaperViewerEntityGlow>(relaxed = true)
            val targets = ViewerGlowTargets(glow)
            val highlighted = mutableListOf<Boolean>()
            val first = targets.bind(viewer, guest) { highlighted.add(it) }
            targets.set(viewer, guest, true, "waiter")
            val second = targets.bind(viewer, guest) { highlighted.add(it) }
            first.close()
            targets.onQuit(PlayerQuitEvent(viewer, Component.empty(), PlayerQuitEvent.QuitReason.DISCONNECTED))
            second.close()
            highlighted shouldBe listOf(false, true, false, true, false)
            val world = viewer.world
            val third = targets.bind(viewer, guest) { highlighted.add(it) }
            targets.set(viewer, guest, true, "contract-desks")
            viewer.teleport(paper.addSimpleWorld("Other").spawnLocation)
            targets.onWorld(PlayerChangedWorldEvent(viewer, world))
            third.close()
            highlighted.takeLast(3) shouldBe listOf(false, true, false)
            verify(exactly = 0) { glow.set(viewer, guest, any()) }
        }
    }

    "untracking and closing remove private selections without touching the public flag" {
        MockBukkitTestRuntime.open().use { paper ->
            val viewer = paper.addPlayer("Viewer")
            val guide = paper.addPlayer("Guide")
            val glow = mockk<PaperViewerEntityGlow>(relaxed = true) {
                every { closeAsync() } returns CompletableFuture.completedFuture(null)
            }
            val hook = PacketEventsHook(glow)
            val highlighted = mutableListOf<Boolean>()
            val figure = hook.bindFigure(guide, viewer) { highlighted.add(it) }
            hook.setEntityGlowingFor(guide, viewer, true)
            hook.untrackEntityGlow(guide, viewer)
            hook.setEntityGlowingFor(guide, viewer, true)
            hook.closeAsync().join()
            figure.close()
            highlighted shouldBe listOf(false, true, false, true, false)
            guide.isGlowing shouldBe false
            verify(exactly = 0) { glow.set(viewer, guide, any()) }
        }
    }

    "rider-only invisibility preserves common flags and suppresses the glow outline" {
        val entity = mockk<LivingEntity> {
            every { fireTicks } returns 0
            every { visualFire } returns TriState.FALSE
            every { isSneaking } returns true
            every { isSwimming } returns true
            every { isInvisible } returns false
            every { isGlowing } returns true
            every { isGliding } returns false
        }

        commonEntityFlags(entity, invisibleForViewer = false) shouldBe 0x52.toByte()
        commonEntityFlags(entity, invisibleForViewer = true) shouldBe 0x32.toByte()
        commonEntityFlags(entity, glowingForViewer = false) shouldBe 0x12.toByte()
        commonEntityFlags(entity, glowingForViewer = true) shouldBe 0x52.toByte()
    }

    "a retiring hook delegates restoration to the captured Core owner and observers cannot cancel it" {
        MockBukkitTestRuntime.open().use { paper ->
            val viewer = paper.addPlayer("Viewer")
            val target = paper.addPlayer("Target")
            val drain = CompletableFuture<Void>()
            val glow = mockk<PaperViewerEntityGlow>(relaxed = true) {
                every { closeAsync() } returns drain.copy()
            }
            val hook = PacketEventsHook(glow)
            val observer = hook.closeAsync()
            observer.cancel(false) shouldBe true
            hook.restoreEntityGlowingFor(target, viewer)
            val actual = hook.glowCleanupDrained()
            actual.isDone shouldBe false
            drain.complete(null)
            actual.join() shouldBe null
            verify(exactly = 1) { glow.closeAsync() }
            verify(exactly = 0) { glow.set(viewer, target, false) }
        }
    }
})

private class ManualGlowCleanup : ArcNativeCleanupService {
    private val pending = ArrayDeque<Pair<BooleanSupplier, CompletableFuture<Void>>>()

    override fun submit(owner: String, step: BooleanSupplier) = CompletableFuture<Void>().also {
        pending.addLast(step to it)
    }.minimalCompletionStage()

    fun step() {
        val (cursor, done) = pending.removeFirstOrNull() ?: return
        if (cursor.asBoolean) done.complete(null) else pending.addLast(cursor to done)
    }
}
