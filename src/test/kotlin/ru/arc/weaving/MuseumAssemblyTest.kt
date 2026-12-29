package ru.arc.weaving

import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.shouldBe
import io.mockk.mockk
import io.mockk.verify
import net.kyori.adventure.text.Component
import org.bukkit.GameMode
import org.bukkit.Material
import org.bukkit.NamespacedKey
import org.bukkit.block.BlockFace
import org.bukkit.inventory.ItemStack
import ru.arc.ARC
import ru.arc.core.BudgetedTaskQueue
import ru.arc.core.LifecycleTaskScope
import ru.arc.core.TestTaskScheduler
import ru.arc.onetime.OneTimeUseAbandonResult
import ru.arc.onetime.OneTimeUseClaim
import ru.arc.onetime.OneTimeUseClaimRequest
import ru.arc.onetime.OneTimeUseClaimResult
import ru.arc.onetime.OneTimeUseCommitResult
import ru.arc.onetime.OneTimeUseLedger
import ru.arc.onetime.OneTimeUseReleaseResult
import ru.arc.paper.testing.MockBukkitTestRuntime
import ru.arc.weaving.MuseumRewards.Result
import java.util.UUID
import java.util.concurrent.CompletableFuture
import java.util.logging.Logger

class MuseumAssemblyTest : FunSpec({
    test("only the north-facing spawn crafting table restores the assembly bench without a placement record") {
        MockBukkitTestRuntime.open().use { paper ->
            val saved = ARC.serverName
            try {
                val plugin = paper.createSimplePlugin("Museum")
                val world = paper.addSimpleWorld("rc_origin_spawn")
                val base = world.getBlockAt(-18, 72, -47)
                val chunk = base.chunk
                base.type = Material.CRAFTING_TABLE
                val neighbour = base.getRelative(2, 0, 0)
                neighbour.type = Material.CRAFTING_TABLE
                val other = paper.addSimpleWorld("other").getBlockAt(-18, 72, -47)
                other.type = Material.CRAFTING_TABLE
                ARC.serverName = "survival"
                MuseumBench.anchor(chunk) shouldBe null
                ARC.serverName = "spawn"
                MuseumBench.matches(other) shouldBe false
                MuseumBench.matches(neighbour) shouldBe false
                MuseumBench.anchor(chunk) shouldBe base
                val cells = LoomSites.footprint(base, BlockFace.NORTH, LoomType.ASSEMBLY)
                cells.size shouldBe 18
                for (x in -19..-17) for (z in -47..-46) world.getBlockAt(x, 71, z).type = Material.STONE
                val clock = TestTaskScheduler()
                val display = mockk<LoomDisplay>(relaxUnitFun = true)
                LifecycleTaskScope(clock).use { tasks ->
                    BudgetedTaskQueue(tasks).use { work ->
                        val sites = LoomSites(plugin, work, display) {}
                        sites.discover(chunk)
                        clock.tick(2)
                        sites.museum(base) shouldBe true
                        sites.museum(neighbour) shouldBe false
                        sites.type(base) shouldBe LoomType.ASSEMBLY
                        cells.all(sites::occupied) shouldBe true
                        verify(exactly = 1) { display.show(base, BlockFace.NORTH, LoomType.ASSEMBLY) }
                        val lamp = base.getRelative(1, 2, 1)
                        lamp.type = Material.STONE
                        sites.refresh(base) shouldBe false
                        lamp.type = Material.AIR
                        sites.refresh(base) shouldBe true
                        sites.unload(chunk)
                        sites.museum(base) shouldBe false
                        sites.discover(chunk)
                        sites.refresh(base) shouldBe true
                        base.type = Material.AIR
                        sites.refresh(base) shouldBe false
                        sites.museum(base) shouldBe false
                        sites.restoreMuseum(base) shouldBe false
                        base.type = Material.CRAFTING_TABLE
                        sites.restoreMuseum(base) shouldBe true
                        sites.refresh(base) shouldBe true
                        chunk.persistentDataContainer.has(NamespacedKey(plugin, "home_looms")) shouldBe false
                    }
                }
            } finally { ARC.serverName = saved }
        }
    }

    test("first assembly grants the exact chair, with no inputs, skill bonus or repeat after mode and controller changes") {
        MockBukkitTestRuntime.open().use { paper ->
            val owner = paper.addPlayer("Weaver")
            val visitor = paper.addPlayer("Guest")
            owner.gameMode = GameMode.CREATIVE
            owner.inventory.setItem(0, ItemStack(Material.STICK, 7))
            val skill = FurnitureSkill(180, mapOf(WorkshopProduct.RED.id to 90))
            FurnitureSkills.save(owner, skill)
            val item = sample()
            val ledger = SampleLedger()
            val clock = TestTaskScheduler()
            LifecycleTaskScope(clock).use { scope ->
                val rewards = MuseumRewards(ledger, scope, Logger.getAnonymousLogger())
                val first = rewards.collectChair(owner) { item }
                val double = rewards.collectChair(owner) { error("Second click must not deliver") }
                clock.executeImmediate()
                first.join() shouldBe Result.RECEIVED
                double.join() shouldBe Result.UNAVAILABLE
                owner.inventory.getItem(0)?.amount shouldBe 7
                owner.inventory.storageContents.filterNotNull().filter { item.isSimilar(it) }.sumOf { it.amount } shouldBe 1
                FurnitureSkills.read(owner) shouldBe skill
                ledger.committed.size shouldBe 1
            }
            owner.gameMode = GameMode.SURVIVAL
            owner.inventory.clear()
            LifecycleTaskScope(clock).use { scope ->
                val restarted = MuseumRewards(ledger, scope, Logger.getAnonymousLogger())
                restarted.collectChair(owner) { error("No second sample") }.join() shouldBe Result.PRACTICE
                owner.inventory.storageContents.all { it == null || it.isEmpty } shouldBe true
                val next = restarted.collectChair(visitor) { item }
                clock.executeImmediate()
                next.join() shouldBe Result.RECEIVED
                ledger.committed.size shouldBe 2
            }
        }
    }

    test("a past cloth claim never consumes the chair or the independent rod, even after reconnect") {
        MockBukkitTestRuntime.open().use { paper ->
            val owner = paper.addPlayer("Visitor")
            val ledger = SampleLedger()
            val old = UUID.nameUUIDFromBytes("arc:museum-assembly:${owner.uniqueId}".toByteArray())
            ledger.committed.add(old)
            val clock = TestTaskScheduler()
            val chair = sample()
            LifecycleTaskScope(clock).use { scope ->
                val rewards = MuseumRewards(ledger, scope, Logger.getAnonymousLogger())
                val first = rewards.collectChair(owner) { chair.asQuantity(8) }
                val rod = rewards.collectRod(owner) { true }
                clock.executeImmediate()
                first.join() shouldBe Result.RECEIVED
                rod.join() shouldBe Result.RECEIVED
                val contents = owner.inventory.storageContents.filterNotNull()
                contents.single { chair.isSimilar(it) }.amount shouldBe 1
                contents.single { it.type == Material.FISHING_ROD }.amount shouldBe 1
                ledger.committed.size shouldBe 3
            }
            owner.inventory.clear()
            LifecycleTaskScope(clock).use { scope ->
                val rewards = MuseumRewards(ledger, scope, Logger.getAnonymousLogger())
                rewards.collectChair(owner) { error("Repeated chair") }.join() shouldBe Result.PRACTICE
                rewards.collectRod(owner) { error("Repeated rod") }.join() shouldBe Result.PRACTICE
                ledger.committed.contains(old) shouldBe true
            }
        }
    }

    test("walking away or lacking a free slot lets the angler retry without a lost or duplicate rod") {
        MockBukkitTestRuntime.open().use { paper ->
            val owner = paper.addPlayer("Angler")
            val ledger = SampleLedger()
            val clock = TestTaskScheduler()
            LifecycleTaskScope(clock).use { scope ->
                val rewards = MuseumRewards(ledger, scope, Logger.getAnonymousLogger())
                val left = rewards.collectRod(owner) { false }
                clock.executeImmediate()
                left.join() shouldBe Result.CANCELLED
                owner.inventory.storageContents = Array<ItemStack?>(36) { ItemStack(Material.FISHING_ROD) }
                val full = rewards.collectRod(owner) { true }
                clock.executeImmediate()
                full.join() shouldBe Result.FULL
                owner.inventory.setItem(20, null)
                val retried = rewards.collectRod(owner) { true }
                clock.executeImmediate()
                retried.join() shouldBe Result.RECEIVED
                owner.inventory.getItem(20)?.type shouldBe Material.FISHING_ROD
                ledger.released shouldBe 2
                ledger.committed.size shouldBe 1
            }
        }
    }

    test("a full bag releases the claim, then a matching stack can take exactly one unit on retry") {
        MockBukkitTestRuntime.open().use { paper ->
            val player = paper.addPlayer("Visitor")
            val item = sample()
            val ledger = SampleLedger()
            val clock = TestTaskScheduler()
            LifecycleTaskScope(clock).use { scope ->
                val rewards = MuseumRewards(ledger, scope, Logger.getAnonymousLogger())
                val first = rewards.collectChair(player) { item }
                player.inventory.storageContents = Array<ItemStack?>(36) { ItemStack(Material.PAPER, 63) }
                clock.executeImmediate()
                first.join() shouldBe Result.FULL
                ledger.released shouldBe 1
                ledger.committed.size shouldBe 0
                player.inventory.storageContents.all { it?.amount == 63 } shouldBe true
                player.inventory.setItem(18, item.clone().also { it.amount = 63 })
                val again = rewards.collectChair(player) { item }
                clock.executeImmediate()
                again.join() shouldBe Result.RECEIVED
                player.inventory.getItem(18)?.amount shouldBe 64
                ledger.committed.size shouldBe 1
            }
        }
    }

    test("stale sessions and shutdown before the Paper callback release without delivery") {
        MockBukkitTestRuntime.open().use { paper ->
            val player = paper.addPlayer("Visitor")
            val ledger = SampleLedger()
            val clock = TestTaskScheduler()
            val scope = LifecycleTaskScope(clock)
            val rewards = MuseumRewards(ledger, scope, Logger.getAnonymousLogger())
            val earlierSession = rewards.collectChair(player) { null }
            clock.executeImmediate()
            earlierSession.join() shouldBe Result.CANCELLED
            val pending = rewards.collectChair(player) { error("Old scope cannot issue a sample") }
            val drain = rewards.drained()
            drain.isDone shouldBe false
            scope.close()
            clock.executeImmediate()
            pending.join() shouldBe Result.CANCELLED
            drain.isDone shouldBe true
            ledger.released shouldBe 2
            ledger.committed.size shouldBe 0
            player.inventory.storageContents.all { it == null || it.isEmpty } shouldBe true
        }
    }

    test("ambiguous commit leaves a durable claim and a reconnect cannot replay the inventory write") {
        MockBukkitTestRuntime.open().use { paper ->
            val player = paper.addPlayer("Visitor")
            val item = sample()
            val ledger = SampleLedger(failCommit = true)
            val clock = TestTaskScheduler()
            LifecycleTaskScope(clock).use { scope ->
                val rewards = MuseumRewards(ledger, scope, Logger.getAnonymousLogger())
                val first = rewards.collectChair(player) { item }
                clock.executeImmediate()
                first.join() shouldBe Result.RECEIVED
                val reconnect = MuseumRewards(ledger, scope, Logger.getAnonymousLogger())
                reconnect.collectChair(player) { error("Recovery must not issue again") }.join() shouldBe Result.UNAVAILABLE
                ledger.released shouldBe 0
                ledger.held.size shouldBe 1
                player.inventory.storageContents.filterNotNull().filter { item.isSimilar(it) }.sumOf { it.amount } shouldBe 1
            }
        }
    }
})

private fun sample() = ItemStack(Material.PAPER).apply {
    editMeta { it.displayName(Component.text("Красный деревянный стул")) }
}

private class SampleLedger(private val failCommit: Boolean = false) : OneTimeUseLedger {
    val committed = mutableSetOf<UUID>()
    val held = mutableSetOf<UUID>()
    private val locks = mutableSetOf<UUID>()
    var released = 0

    override fun claim(request: OneTimeUseClaimRequest): CompletableFuture<OneTimeUseClaimResult> {
        val id = request.identity.useId
        return CompletableFuture.completedFuture(when {
            id in committed -> OneTimeUseClaimResult.AlreadyConsumed
            !locks.add(id) -> OneTimeUseClaimResult.Busy
            else -> OneTimeUseClaimResult.Acquired(OneTimeUseClaim.acquired(request, held.add(id)))
        })
    }

    override fun commit(claim: OneTimeUseClaim): CompletableFuture<OneTimeUseCommitResult> {
        if (failCommit) return CompletableFuture.failedFuture(IllegalStateException("unknown"))
        val id = claim.identity.useId
        check(locks.remove(id) && held.remove(id) && committed.add(id))
        return CompletableFuture.completedFuture(OneTimeUseCommitResult.COMMITTED)
    }

    override fun release(claim: OneTimeUseClaim): CompletableFuture<OneTimeUseReleaseResult> {
        val id = claim.identity.useId
        check(locks.remove(id) && held.remove(id))
        released++
        return CompletableFuture.completedFuture(OneTimeUseReleaseResult.RELEASED)
    }

    override fun abandon(claim: OneTimeUseClaim): CompletableFuture<OneTimeUseAbandonResult> {
        check(locks.remove(claim.identity.useId))
        return CompletableFuture.completedFuture(OneTimeUseAbandonResult.RETAINED_FOR_RECOVERY)
    }
}
