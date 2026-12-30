package ru.arc.onboarding

import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.shouldBe
import org.bukkit.GameMode
import org.bukkit.Location
import org.bukkit.Material
import org.bukkit.NamespacedKey
import org.bukkit.inventory.ItemStack
import org.bukkit.persistence.PersistentDataType
import ru.arc.core.LifecycleTaskScope
import ru.arc.core.TestTaskScheduler
import ru.arc.onetime.OneTimeUseAbandonResult
import ru.arc.onetime.OneTimeUseClaim
import ru.arc.onetime.OneTimeUseClaimRequest
import ru.arc.onetime.OneTimeUseClaimResult
import ru.arc.onetime.OneTimeUseCommitResult
import ru.arc.onetime.OneTimeUseFingerprint
import ru.arc.onetime.OneTimeUseIdentity
import ru.arc.onetime.OneTimeUseLedger
import ru.arc.onetime.OneTimeUseReleaseResult
import ru.arc.onetime.OneTimeUseScope
import ru.arc.paper.testing.MockBukkitTestRuntime
import java.util.UUID
import java.util.concurrent.CompletableFuture

class StarterBonusTest : FunSpec({
    test("the delayed startup check assembles templates once without granting or reserving a parcel") {
        BonusFixture().use { f ->
            f.owner.checkTemplates()
            f.scheduler.tick(199)
            f.preparations shouldBe 0
            f.advance()
            f.scheduler.tick(240)
            f.preparations shouldBe 1
            f.quantity() shouldBe emptyMap()
            f.ledger.claims shouldBe 0
            f.saves shouldBe 0
        }
    }

    test("the complete first Spawn parcel uses seven ordinary key templates, personal anchors and one IA ammo box") {
        BonusFixture().use { f ->
            val oldSword = ItemStack.of(Material.WOODEN_SWORD)
            f.player.inventory.setItem(0, oldSword)
            f.player.inventory.setHelmet(ItemStack.of(Material.LEATHER_HELMET))
            f.player.inventory.setItemInOffHand(ItemStack.of(Material.SHIELD))
            f.enter()
            f.scheduler.tick(9)
            f.preparations shouldBe 0
            f.advance()
            f.quantity() shouldBe expectedParcel
            f.player.inventory.getItem(0) shouldBe oldSword
            f.player.inventory.helmet?.type shouldBe Material.LEATHER_HELMET
            f.player.inventory.itemInOffHand.type shouldBe Material.SHIELD
            f.saves shouldBe 1
            f.ledger.commits shouldBe 1
            f.player.inventory.clear()
            f.reconnect()
            f.advance()
            f.quantity() shouldBe emptyMap()
            f.preparations shouldBe 1
            // Even a replayed first-join signal after restoring old native playerdata cannot repay.
            f.enter()
            f.advance()
            f.quantity() shouldBe emptyMap()
            f.saves shouldBe 1
            f.ledger.commits shouldBe 1
        }
    }

    test("the loose-ammo ledger still recognizes a completed gift and recovers a saved receipt") {
        for (committed in listOf(true, false)) BonusFixture().use { f ->
            val marker = NamespacedKey("arc", "starter_bonus")
            f.ledger.seedLooseAmmoClaim(f.player.uniqueId, committed)
            if (committed) {
                f.enter()
            } else {
                f.player.persistentDataContainer.set(marker, PersistentDataType.BYTE, 2.toByte())
                f.reconnect()
            }
            f.advance()
            f.quantity() shouldBe emptyMap()
            f.ledger.claims shouldBe 1
            f.ledger.commits shouldBe 1
            f.saves shouldBe 0
            f.player.persistentDataContainer.has(marker) shouldBe false
        }
    }

    test("a returning player, a first visit to another backend and a module reload never create eligibility") {
        BonusFixture().use { f ->
            f.enter(firstJoin = false)
            f.advance()
            f.enter(server = "survival")
            f.advance()
            f.owner.attach(f.player, reloaded = true)
            f.advance()
            f.preparations shouldBe 0
            f.ledger.claims shouldBe 0
            f.saves shouldBe 0
        }
    }

    test("leaving before synchronization preserves the right, but isolated worlds, creative and a quest inventory reset never receive items") {
        BonusFixture().use { f ->
            f.synchronized = false
            f.enter()
            f.advance()
            f.owner.leave(f.player.uniqueId)
            f.synchronized = true
            f.scheduler.tick(150)
            f.player.teleport(Location(f.isolated, 10.0, 64.0, 2.0)) shouldBe true
            f.reconnect()
            f.advance()
            f.player.teleport(Location(f.spawn, 10.0, 64.0, 2.0)) shouldBe true
            f.player.gameMode = GameMode.CREATIVE
            f.scheduler.tick(105)
            f.player.gameMode = GameMode.ADVENTURE
            f.available = false
            f.scheduler.tick(105)
            f.preparations shouldBe 0
            f.available = true
            f.scheduler.tick(105)
            f.advance()
            f.quantity() shouldBe expectedParcel
            f.ledger.commits shouldBe 1
        }
    }

    test("one missing slot blocks the entire parcel without a drop or a SQL claim, even across a reload") {
        BonusFixture().use { f ->
            f.fill(27)
            f.enter()
            f.advance()
            f.quantity() shouldBe emptyMap()
            f.ledger.claims shouldBe 0
            f.spawn.entities.filterIsInstance<org.bukkit.entity.Item>().size shouldBe 0
            f.reload()
            f.advance()
            f.quantity() shouldBe emptyMap()
            f.player.inventory.clear(26)
            f.scheduler.tick(105)
            f.advance()
            f.quantity() shouldBe expectedParcel
            f.ledger.commits shouldBe 1
        }
    }

    test("a transfer or a full inventory after reservation releases only the unapplied claim") {
        BonusFixture().use { f ->
            f.ledger.delay = true
            f.enter()
            f.advance()
            f.owner.leave(f.player.uniqueId)
            f.ledger.resume()
            f.advance()
            f.ledger.releases shouldBe 1
            f.reconnect()
            f.advance()
            f.fill(36)
            f.ledger.resume()
            f.advance()
            f.ledger.releases shouldBe 2
            f.quantity() shouldBe emptyMap()
            f.player.inventory.clear()
            f.ledger.delay = false
            f.scheduler.tick(105)
            f.advance()
            f.quantity() shouldBe expectedParcel
            f.saves shouldBe 1
        }
    }

    test("an unknown save or commit is held until native data reload and never repeats spent items") {
        for (saveFailure in listOf(true, false)) BonusFixture().use { f ->
            f.failSave = saveFailure
            f.ledger.failCommit = !saveFailure
            f.enter()
            f.advance()
            f.quantity() shouldBe expectedParcel
            f.ledger.abandons shouldBe 1
            f.player.inventory.clear()
            f.failSave = false
            f.ledger.failCommit = false
            f.scheduler.tick(300)
            f.reload()
            f.advance()
            f.ledger.claims shouldBe 1
            f.reconnect()
            f.advance()
            f.ledger.commits shouldBe 1
            f.saves shouldBe 1
            f.quantity() shouldBe emptyMap()
        }
    }

    test("unresolved prior claim without receipt is held and a missing provider cannot partially issue the parcel") {
        BonusFixture().use { f ->
            f.missing = "case_rank_knight"
            f.enter()
            f.advance()
            f.quantity() shouldBe emptyMap()
            f.ledger.claims shouldBe 0
            f.missing = null
            f.ledger.reserved = true
            f.scheduler.tick(25)
            f.advance()
            f.ledger.abandons shouldBe 1
            f.saves shouldBe 0
            f.quantity() shouldBe emptyMap()
        }
    }

    test("shutdown drains a late claim and releases it without touching inventory") {
        BonusFixture().use { f ->
            f.ledger.delay = true
            f.enter()
            f.advance()
            val drain = f.owner.closeAsync()
            f.scope.close()
            drain.isDone shouldBe false
            f.ledger.resume()
            f.advance()
            drain.isDone shouldBe true
            f.ledger.releases shouldBe 1
            f.saves shouldBe 0
        }
    }
})

private val expectedParcel = mapOf(
    "case_daily" to 5, "case_weekly" to 3, "case_rank_artisan" to 1, "case_rank_knight" to 1,
    "case_furniture" to 1, "case_mounts" to 1, "case_collections" to 1, "anchor:NewPlayer" to 3,
    "gold_guns:gold_five_seven" to 1, "arc:firearm_ammo_box" to 1,
)

private class BonusFixture : AutoCloseable {
    private val paper = MockBukkitTestRuntime.open()
    val spawn = paper.addSimpleWorld("rc_origin_spawn")
    val isolated = paper.addSimpleWorld("rc_event")
    val player = paper.addPlayer("NewPlayer").also {
        check(it.teleport(Location(spawn, 10.0, 64.0, 2.0)))
        it.gameMode = GameMode.SURVIVAL
    }
    private val itemId = NamespacedKey("fixture", "item_id")
    val ledger = BonusLedger()
    val scheduler = TestTaskScheduler()
    var scope = LifecycleTaskScope(scheduler)
    var available = true
    var synchronized = true
    var saves = 0
    var preparations = 0
    var failSave = false
    var missing: String? = null
    var owner = controller()

    private fun controller() = StarterBonus(
        ledger, scope, available = { available }, synchronizedInventory = { synchronized },
        persist = { saves++; check(!failSave) { "unknown save" } },
        prepare = { name, _ ->
            preparations++
            CompletableFuture.completedFuture(StarterBonusItems.assemble(name, { id -> item(id).takeUnless { id == missing } },
                { owner, count -> listOf(item("anchor:$owner").apply { amount = count }) }, ::item))
        },
    )

    private fun item(id: String) = ItemStack.of(Material.PAPER).apply {
        editMeta { it.persistentDataContainer.set(itemId, PersistentDataType.STRING, id) }
    }

    fun quantity() = player.inventory.storageContents.filterNotNull().mapNotNull { item ->
        item.itemMeta?.persistentDataContainer?.get(itemId, PersistentDataType.STRING)?.let { it to item.amount }
    }.groupBy({ it.first }, { it.second }).mapValues { it.value.sum() }

    fun fill(slots: Int) = repeat(slots) { player.inventory.setItem(it, ItemStack.of(Material.STONE, 64)) }
    fun enter(firstJoin: Boolean = true, server: String = "spawn") {
        StarterBonus.markFirstJoin(player, server, firstJoin)
        owner.attach(player)
    }
    fun reconnect() {
        owner.leave(player.uniqueId)
        enter(firstJoin = false)
    }
    fun advance() { scheduler.tick(12); repeat(8) { scheduler.executeImmediate() } }
    fun reload() {
        owner.closeAsync().isDone shouldBe true
        scope.close()
        scope = LifecycleTaskScope(scheduler)
        owner = controller()
        owner.attach(player, reloaded = true)
    }
    override fun close() {
        owner.closeAsync()
        scope.close()
        paper.close()
    }
}

private class BonusLedger : OneTimeUseLedger {
    var claims = 0
    var commits = 0
    var releases = 0
    var abandons = 0
    var failCommit = false
    var delay = false
    var reserved = false
    private var request: OneTimeUseClaimRequest? = null
    private var delayed: CompletableFuture<OneTimeUseClaimResult>? = null
    private var delayedResult: OneTimeUseClaimResult? = null

    fun seedLooseAmmoClaim(playerId: UUID, committed: Boolean) {
        val useId = UUID.nameUUIDFromBytes("arc:starter-bonus:$playerId".toByteArray())
        val looseAmmoParcel = "case_daily=5,case_weekly=3,case_rank_artisan=1,case_rank_knight=1," +
            "case_furniture=1,case_mounts=1,case_collections=1|personal-anchors=3|gold_guns:gold_five_seven=1|arc:firearm_ammo=24"
        val fingerprint = OneTimeUseFingerprint.sha256Fields("starter-bonus:v1", playerId.toString(), looseAmmoParcel)
        request = OneTimeUseClaimRequest(OneTimeUseIdentity(useId, fingerprint), useId, playerId, OneTimeUseScope.parse("onboarding"))
        reserved = true
        if (committed) commits = 1
    }

    override fun claim(request: OneTimeUseClaimRequest): CompletableFuture<OneTimeUseClaimResult> {
        claims++
        this.request?.let {
            if (it.identity != request.identity) return CompletableFuture.completedFuture(OneTimeUseClaimResult.IdentityConflict)
            check(it == request)
        }
        this.request = request
        val result = if (commits != 0) OneTimeUseClaimResult.AlreadyConsumed else {
            OneTimeUseClaimResult.Acquired(OneTimeUseClaim.acquired(request, !reserved)).also { reserved = true }
        }
        if (!delay) return CompletableFuture.completedFuture(result)
        delayedResult = result
        return CompletableFuture<OneTimeUseClaimResult>().also { delayed = it }
    }

    fun resume() { checkNotNull(delayed).complete(checkNotNull(delayedResult)) }

    override fun commit(claim: OneTimeUseClaim): CompletableFuture<OneTimeUseCommitResult> {
        if (failCommit) return CompletableFuture.failedFuture(IllegalStateException("unknown commit"))
        check(reserved && commits == 0)
        commits++
        return CompletableFuture.completedFuture(OneTimeUseCommitResult.COMMITTED)
    }

    override fun release(claim: OneTimeUseClaim): CompletableFuture<OneTimeUseReleaseResult> {
        check(reserved)
        reserved = false
        releases++
        return CompletableFuture.completedFuture(OneTimeUseReleaseResult.RELEASED)
    }

    override fun abandon(claim: OneTimeUseClaim): CompletableFuture<OneTimeUseAbandonResult> {
        abandons++
        return CompletableFuture.completedFuture(OneTimeUseAbandonResult.RETAINED_FOR_RECOVERY)
    }
}
