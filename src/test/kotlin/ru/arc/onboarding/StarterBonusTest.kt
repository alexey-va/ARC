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

    test("new players get a complete hotbar, equipped iron and only two key stacks in their bag") {
        BonusFixture().use { f ->
            f.enter()
            f.advance()
            val inv = f.player.inventory
            (0..8).map { inv.getItem(it)?.type } shouldBe listOf(
                Material.DIAMOND_SWORD, Material.DIAMOND_PICKAXE, Material.DIAMOND_AXE, Material.APPLE,
                Material.WHITE_BED, Material.GRASS_BLOCK, Material.BOOK, Material.PAPER, Material.PAPER,
            )
            inv.getItem(3)?.amount shouldBe 16
            isOnboardingBuildBook(checkNotNull(inv.getItem(6))) shouldBe true
            f.itemAt(7) shouldBe "anchor:NewPlayer"
            f.itemAt(8) shouldBe "gold_guns:gold_five_seven"
            f.itemAt(9) shouldBe "case_daily"
            f.itemAt(10) shouldBe "case_weekly"
            f.itemAt(11) shouldBe "arc:firearm_ammo_box"
            inv.armorContents.map { it?.type } shouldBe listOf(
                Material.IRON_BOOTS, Material.IRON_LEGGINGS, Material.IRON_CHESTPLATE, Material.IRON_HELMET,
            )
            f.quantity() shouldBe expectedParcel
            f.requests shouldBe listOf("case_daily", "case_weekly")
            f.books shouldBe 1
            f.saves shouldBe 1
            f.reconnect()
            f.advance()
            f.books shouldBe 1
            f.ledger.commits shouldBe 1
        }
    }

    test("a crowded hotbar is relocated without replacing worn armor, touching offhand or paying twice") {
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
            f.player.inventory.getItem(0)?.type shouldBe Material.DIAMOND_SWORD
            f.player.inventory.storageContents.count { it == oldSword } shouldBe 1
            f.player.inventory.storageContents.count { it?.type == Material.IRON_HELMET } shouldBe 1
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

    test("a refusal by the native starter book issuer restores everything before a retry") {
        BonusFixture().use { f ->
            val inv = f.player.inventory
            inv.setItem(2, ItemStack.of(Material.DIAMOND, 17))
            inv.setItem(6, ItemStack.of(Material.CLOCK))
            inv.setBoots(ItemStack.of(Material.NETHERITE_BOOTS))
            val before = inv.contents.map { it?.clone() }
            f.refuseBook = true
            f.enter()
            f.advance()
            inv.contents.toList() shouldBe before
            f.ledger.releases shouldBe 1
            f.saves shouldBe 0
            f.refuseBook = false
            f.scheduler.tick(105)
            f.advance()
            f.quantity() shouldBe expectedParcel
            inv.storageContents.filterNotNull().single { it.type == Material.DIAMOND }.amount shouldBe 17
            inv.storageContents.count { it?.type == Material.CLOCK } shouldBe 1
            inv.boots?.type shouldBe Material.NETHERITE_BOOTS
            f.ledger.commits shouldBe 1
        }
    }

    test("a pending pre-upgrade CMI grant never gets a second bed, food, book or protection block") {
        BonusFixture().use { f ->
            val inv = f.player.inventory
            inv.setItem(2, ItemStack.of(Material.APPLE, 16))
            inv.setItem(3, ItemStack.of(Material.WHITE_BED))
            f.player.persistentDataContainer.set(NamespacedKey("arc", "starter_bonus"), PersistentDataType.BYTE, 1.toByte())
            f.reconnect()
            f.scheduler.tick(21)
            f.ledger.claims shouldBe 0
            f.advance()
            f.quantity() shouldBe expectedParcel
            inv.storageContents.filterNotNull().single { it.type == Material.APPLE }.amount shouldBe 16
            inv.storageContents.count { it?.type == Material.WHITE_BED } shouldBe 1
            inv.storageContents.none { it?.type == Material.GRASS_BLOCK } shouldBe true
            f.books shouldBe 0
            f.ledger.commits shouldBe 1
        }
    }

    test("a CMI auto-kit encountered during a rolling rollback selects only the old supplemental path") {
        BonusFixture().use { f ->
            StarterBonus.markFirstJoin(f.player, "spawn", true, cmiAutoKit = true)
            f.owner.attach(f.player)
            f.scheduler.tick(20)
            f.player.inventory.setItem(3, ItemStack.of(Material.WHITE_BED))
            f.advance()
            f.books shouldBe 0
            f.quantity() shouldBe expectedParcel
            f.player.inventory.storageContents.count { it?.type == Material.WHITE_BED } shouldBe 1
        }
    }

    test("a late item movement during the SQL claim is preserved and cannot put a key into the hotbar") {
        BonusFixture().use { f ->
            f.ledger.delay = true
            f.enter()
            f.advance()
            val inv = f.player.inventory
            inv.setItem(0, ItemStack.of(Material.EMERALD, 5))
            inv.setItem(9, ItemStack.of(Material.DIAMOND, 3))
            f.ledger.resume()
            f.advance()
            inv.getItem(0)?.type shouldBe Material.DIAMOND_SWORD
            inv.getItem(9)?.type shouldBe Material.DIAMOND
            inv.storageContents.filterNotNull().single { it.type == Material.EMERALD }.amount shouldBe 5
            (0..8).none { f.itemAt(it)?.startsWith("case_") == true } shouldBe true
            f.quantity() shouldBe expectedParcel
            f.saves shouldBe 1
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
            f.fill(25)
            f.enter()
            f.advance()
            f.quantity() shouldBe emptyMap()
            f.ledger.claims shouldBe 0
            f.spawn.entities.filterIsInstance<org.bukkit.entity.Item>().size shouldBe 0
            f.reload()
            f.advance()
            f.quantity() shouldBe emptyMap()
            f.player.inventory.clear(24)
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
            f.missing = "case_weekly"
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
    "case_daily" to 3, "case_weekly" to 2, "anchor:NewPlayer" to 3,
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
    var refuseBook = false
    var books = 0
    val requests = mutableListOf<String>()
    var missing: String? = null
    var owner = controller()

    private fun controller() = StarterBonus(
        ledger, scope, available = { available }, synchronizedInventory = { synchronized },
        persist = { saves++; check(!failSave) { "unknown save" } },
        prepare = { name, _ ->
            preparations++
            CompletableFuture.completedFuture(StarterBonusItems.assemble(name, { id -> requests += id; item(id).takeUnless { id == missing } },
                { owner, count -> listOf(item("anchor:$owner").apply { amount = count }) }, ::item))
        },
        claimBlock = { ItemStack.of(Material.GRASS_BLOCK) },
        issueBook = { target ->
            if (!refuseBook) {
                books++
                target.inventory.setItem(target.inventory.firstEmpty(), ItemStack.of(Material.BOOK).apply {
                    editMeta {
                        it.persistentDataContainer.set(NamespacedKey("arc", "build_book_id"), PersistentDataType.STRING, "starter-house")
                        it.persistentDataContainer.set(NamespacedKey("arc", "build_book_schema"), PersistentDataType.INTEGER, 1)
                    }
                })
            }
        },
    )

    fun itemAt(slot: Int) = player.inventory.getItem(slot)?.itemMeta?.persistentDataContainer?.get(itemId, PersistentDataType.STRING)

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
