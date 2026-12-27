package ru.arc.backpacks

import net.kyori.adventure.nbt.BinaryTagIO

import org.bukkit.NamespacedKey
import org.bukkit.entity.Player
import org.bukkit.inventory.ItemStack
import org.bukkit.persistence.PersistentDataType
import org.bukkit.plugin.Plugin
import ru.arc.ARC
import ru.arc.core.LifecycleTaskScope
import ru.arc.network.BackendServerId
import ru.arc.paper.player.PaperOfflinePlayerData
import ru.arc.paper.playerstate.NativePaperItemStackBinaryCodec
import ru.arc.paper.playerstate.NativePaperPlayerDataPersistence
import ru.arc.paper.playerstate.PaperPlayerDataPersistence
import ru.arc.redis.RedisOperations
import java.nio.ByteBuffer
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.StandardOpenOption
import java.util.Base64
import java.util.UUID
import java.util.concurrent.CompletableFuture
import java.util.concurrent.CompletionException
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executor
import java.util.logging.Level

internal data class BackpackSlots(val worn: ItemStack? = null, val ground: ItemStack? = null) {
    fun detached() = BackpackSlots(worn?.clone(), ground?.clone())
}

/** Paper 1.21.11 and 26.1.2 allocate each array from its embedded length before reading the bytes. */
internal fun validateBackpackItemFrame(bytes: ByteArray, expectedItems: Int, maximumBytes: Int) {
    require(bytes.size in 5..maximumBytes) { "Invalid backpack item payload size" }
    val input = ByteBuffer.wrap(bytes)
    require(input.get().toInt() == 1 && input.int == expectedItems) { "Invalid backpack item count or version" }
    repeat(expectedItems) {
        require(input.remaining() >= Int.SIZE_BYTES) { "Truncated backpack item length" }
        val length = input.int
        require(length in 0..input.remaining()) { "Invalid backpack item length" }
        input.position(input.position() + length)
    }
    require(!input.hasRemaining()) { "Trailing backpack item data" }
}

/**
 * Main-thread access to the two virtual slots. Native inventory and the PDC checkpoint share
 * Paper's player save. Redis hands off exclusive ownership; it never expires a checkout.
 * Crash recovery requires a unique backend ID, its original playerdata, and the same saved token.
 */
internal class BackpackSlotStore(
    private val plugin: Plugin,
    redis: RedisOperations?,
    serverId: String,
    private val worker: Executor,
    private val retireOnWorker: (() -> Unit) -> CompletableFuture<Unit>,
    private val persistence: PaperPlayerDataPersistence = NativePaperPlayerDataPersistence,
    private val savedReceipt: (Player, NamespacedKey, String) -> () -> Unit = ::nativeBackpackReceipt,
    private val onReady: (Player) -> Unit,
) {
    constructor(plugin: Plugin, redis: RedisOperations?, serverId: String, onReady: (Player) -> Unit) :
        this(plugin, redis, serverId, ARC.instance.backgroundOwner(), ARC.instance::retireInBackground, onReady = onReady)

    private val network = redis?.let { BackpackHandoff(it, BackendServerId.of(serverId).value) }
    private val key = NamespacedKey(plugin, "wearable_backpack_slots_v1")
    private val saveKey = NamespacedKey(plugin, "wearable_backpack_save")
    private val collecting = mutableSetOf<UUID>()
    private val pickupKey = NamespacedKey(plugin, "last_staff_pickup")
    private val pickupDir = plugin.dataFolder.toPath().resolve("backpack-pickups")
    // A native save made before the transfer must not resurrect the old bag after a crash.
    // Read the recovery index once, before this store admits its first checkout.
    private val recovery = CompletableFuture.supplyAsync({
        Files.createDirectories(pickupDir)
        Files.newDirectoryStream(pickupDir, "*.bin").use { files ->
            files.map { it.fileName.toString().substringBeforeLast('_') }.toSet()
        }
    }, worker)

    private fun pickupStamp(player: Player) =
        player.persistentDataContainer.get(pickupKey, PersistentDataType.STRING) ?: "initial"
    private val items = BackpackItems()
    private val tasks = LifecycleTaskScope()
    private val sessions = mutableMapOf<UUID, Session>()
    private val releases = ConcurrentHashMap<UUID, Release>()
    private var drain: CompletableFuture<Void>? = null

    private class Session(val player: Player, val request: BackpackCheckout) {
        var attempt: CompletableFuture<BackpackClaim?>? = null
        var slots: BackpackSlots? = null
        var snapshot: ByteArray? = null
        var dirty = false
        var retryTicks = 5L
        var reportedFailure = false
    }

    fun track(player: Player) {
        if (drain != null) return
        val id = player.uniqueId
        if (!recovery.isDone) {
            recovery.whenComplete { _, _ -> tasks.runSync { if (player.isOnline) track(player) } }
            return
        }
        try {
            if ("$id-${pickupStamp(player)}" in recovery.getNow(emptySet())) {
                report(id, "Pre-transfer backpack save quarantined. Check the recipient and staff pickup record before recovery.")
                return
            }
        } catch (failure: Exception) {
            report(id, "Could not read the staff pickup index", failure)
            return
        }
        val previous = sessions[id]
        if (previous?.player === player) return
        if (previous != null) quit(previous.player)
        val checkpoint = try {
            val data = player.persistentDataContainer
            if (data.has(key)) BackpackCheckpoint.read(requireNotNull(data.get(key, PersistentDataType.BYTE_ARRAY)))
            else null
        } catch (failure: Exception) {
            report(id, "invalid native checkpoint", failure)
            return
        }
        val session = Session(player, BackpackCheckout(id, UUID.randomUUID(), checkpoint))
        sessions[id] = session
        if (network != null) {
            acquire(session)
        } else if (checkpoint == null || checkpoint.token == LOCAL_TOKEN) {
            admit(session, LOCAL_TOKEN, checkpoint?.payload ?: EMPTY_SLOTS)
        } else {
            report(id, "network checkpoint needs its configured Redis owner")
        }
    }

    fun get(player: Player): BackpackSlots? =
        sessions[player.uniqueId]?.takeIf { it.player === player }?.slots?.detached()

    /** The main menu needs only the owner's mark. Avoid copying both inventories or loading chunks. */
    fun placedLocation(player: Player): BackpackPlacement? {
        val session = sessions[player.uniqueId]?.takeIf { it.player === player } ?: return null
        return BackpackPlacement.read(session.slots?.ground)
    }

    /** Native slot mutations call this on the same thread, before Paper can save the player. */
    fun replace(player: Player, slots: BackpackSlots) {
        val session = checkNotNull(sessions[player.uniqueId]?.takeIf { it.player === player && it.slots != null }) {
            "Backpack slots are not checked out"
        }
        val copy = slots.detached()
        validateItems(copy)
        val bytes = NativePaperItemStackBinaryCodec.encodeItems(listOf(copy.worn, copy.ground))
        validateBackpackItemFrame(bytes, 2, MAX_SLOT_BYTES)
        checkpoint(session, if (network == null) LOCAL_TOKEN else session.request.token, bytes, copy)
        session.dirty = true
    }

    fun collect(player: Player, ground: Boolean): Boolean = moveToInventory(player, player, ground)

    /** Exchange the exact stacks shown in the dialog. The original hotbar slot is also the return slot. */
    fun wearFromHand(player: Player, slot: Int, expectedHeld: ItemStack, expectedWorn: ItemStack?): Boolean {
        val inventory = player.inventory
        if (slot !in 0..8 || inventory.heldItemSlot != slot) return false
        val current = get(player) ?: return false
        if (current.worn != expectedWorn) return false
        val original = inventory.getItem(slot)?.takeIf { it == expectedHeld }?.clone() ?: return false
        val incoming = original.clone()
        val kind = items.kind(incoming) ?: return false
        items.loadout(incoming, kind)
        BackpackPlacement.clearMark(incoming)
        val outgoing = current.worn
        if (outgoing != null) {
            if (items.kind(outgoing) == null) return false
            items.refreshPlacementHint(outgoing)
        }
        try {
            inventory.setItem(slot, outgoing)
            check(inventory.getItem(slot)?.takeUnless(ItemStack::isEmpty) == outgoing) { "Backpack exchange was not accepted" }
            replace(player, current.copy(worn = incoming))
        } catch (failure: Exception) {
            inventory.setItem(slot, original)
            throw failure
        }
        return true
    }

    // Owner and staff have separate playerdata. Stage a recoverable native item before touching
    // either inventory. An interrupted or unverified handoff is never auto-replayed.
    fun collectAsAdmin(owner: Player, admin: Player, recheck: () -> Boolean, done: (Boolean) -> Unit) {
        val id = owner.uniqueId
        val expected = get(owner)?.ground
        if (expected == null || !admin.canCollectOtherBackpacks() || id == admin.uniqueId || id in collecting) {
            done(false)
            return
        }
        val payload = NativePaperItemStackBinaryCodec.encodeItems(listOf(expected))
        val previous = pickupStamp(owner)
        val transfer = UUID.randomUUID().toString()
        val receipt = pickupDir.resolve("$id-${previous}_${admin.uniqueId}-$transfer.bin")
        collecting.add(id)
        try {
            CompletableFuture.runAsync({
                Files.createDirectories(receipt.parent)
                Files.write(receipt, payload, StandardOpenOption.CREATE_NEW, StandardOpenOption.SYNC)
            }, worker).whenComplete { _, failure ->
                tasks.runSync {
                    collecting.remove(id)
                    if (failure != null) {
                        report(id, "Could not stage staff pickup", failure)
                        done(false)
                        return@runSync
                    }
                    val moved = try {
                        admin.canCollectOtherBackpacks() && recheck() && get(owner)?.ground == expected &&
                            moveToInventory(owner, admin, ground = true, transfer)
                    } catch (error: Exception) {
                        report(id, "Check staff pickup ${receipt.fileName}", error)
                        done(false)
                        return@runSync
                    }
                    if (moved) {
                        plugin.logger.info("Staff backpack pickup ${receipt.fileName}")
                        // Check ordinary autosaves off-thread. Never force a synchronous player save.
                        val source = prepareSave(owner, stopping = false)
                        val target = prepareSave(admin, stopping = false)
                        tasks.runLater(7200L) { retireReceipt(id, receipt) { source(); target() } }
                    } else retireReceipt(id, receipt) {}
                    done(moved)
                }
            }
        } catch (failure: Exception) {
            collecting.remove(id)
            throw failure
        }
    }

    private fun retireReceipt(id: UUID, receipt: Path, verify: () -> Unit) {
        try {
            CompletableFuture.runAsync({ verify(); Files.deleteIfExists(receipt) }, worker)
                .whenComplete { _, error ->
                    if (error != null) report(id, "Retained staff pickup ${receipt.fileName} for verification", error)
                }
        } catch (failure: Exception) {
            report(id, "Retained staff pickup ${receipt.fileName} for verification", failure)
        }
    }

    private fun moveToInventory(owner: Player, recipient: Player, ground: Boolean, transfer: String? = null): Boolean {
        val current = get(owner) ?: return false
        val stack = (if (ground) current.ground else current.worn) ?: return false
        val inventory = recipient.inventory
        val slot = inventory.firstEmpty()
        if (slot !in 0..35) return false
        val previous = pickupStamp(owner)
        // get() detached this stack. A failed transfer keeps the mark on the authoritative ground item.
        if (ground) BackpackPlacement.clearMark(stack)
        items.refreshPlacementHint(stack)
        try {
            inventory.setItem(slot, stack)
            check(inventory.getItem(slot) == stack) { "Backpack inventory insert was not accepted" }
            if (transfer != null) owner.persistentDataContainer.set(pickupKey, PersistentDataType.STRING, transfer)
            replace(owner, if (ground) current.copy(ground = null) else current.copy(worn = null))
        } catch (failure: Exception) {
            if (inventory.getItem(slot) == stack) inventory.setItem(slot, null)
            if (transfer != null) owner.persistentDataContainer.set(pickupKey, PersistentDataType.STRING, previous)
            throw failure
        }
        return true
    }

    fun quit(player: Player) {
        val session = sessions[player.uniqueId]?.takeIf { it.player === player } ?: return
        sessions.remove(player.uniqueId)
        retirement(session, stopping = false)?.let { release ->
            // Paper saves the player after the enclosing PlayerQuitEvent returns.
            tasks.runLater(1) { release.start() }
        }
    }

    fun close(): CompletableFuture<Void> {
        drain?.let { return it.copy() }
        val result = CompletableFuture<Void>()
        drain = result
        tasks.close()
        val pending = releases.values.toMutableList()
        sessions.values.mapNotNullTo(pending) { retirement(it, stopping = true) }
        sessions.clear()
        pending.forEach { it.finish() }
        CompletableFuture.allOf(*pending.map { it.done }.toTypedArray()).whenComplete { _, failure ->
            if (failure == null) result.complete(null) else result.completeExceptionally(failure)
        }
        return result.copy()
    }

    private fun acquire(session: Session) {
        val owner = checkNotNull(network)
        val request = session.request
        // A rapid reconnect on the same backend is not permission to recover its still-live writer.
        if (releases[request.id]?.done?.isDone == false) {
            retry(session)
            return
        }
        val pending = try {
            CompletableFuture.supplyAsync({ owner.claim(request) }, worker).thenCompose { it }
        } catch (failure: RuntimeException) {
            CompletableFuture.failedFuture(failure)
        }
        session.attempt = pending
        pending.whenComplete { claim, error ->
            tasks.runSync {
                if (sessions[request.id] !== session) return@runSync
                val failure = error?.let { if (it is CompletionException) it.cause ?: it else it }
                if (failure != null && !session.reportedFailure) {
                    session.reportedFailure = true
                    report(request.id, "checkout unavailable", failure)
                }
                when {
                    failure is IllegalArgumentException -> Unit // Preserve conflicting or malformed stored data.
                    claim == null -> {
                        if (session.retryTicks == 100L && !session.reportedFailure) {
                            session.reportedFailure = true
                            report(request.id, "waiting for the previous checkout to release")
                        }
                        retry(session)
                    }
                    else -> admit(session, request.token, claim.payload)
                }
            }
        }
    }

    private fun retry(session: Session) {
        tasks.runLater(session.retryTicks) {
            if (sessions[session.request.id] === session) acquire(session)
        }
        session.retryTicks = (session.retryTicks * 2).coerceAtMost(100L)
    }

    private fun admit(session: Session, token: UUID, payload: ByteArray) {
        try {
            validateBackpackItemFrame(payload, 2, MAX_SLOT_BYTES)
            val stacks = NativePaperItemStackBinaryCodec.decodeItems(payload)
            val slots = BackpackSlots(stacks[0], stacks[1])
            validateItems(slots, readContents = true)
            checkpoint(session, token, payload, slots)
        } catch (failure: Exception) {
            report(session.request.id, "unreadable backpack items", failure)
            return
        }
        onReady(session.player)
    }

    private fun validateItems(slots: BackpackSlots, readContents: Boolean = false) {
        for (stack in listOfNotNull(slots.worn, slots.ground)) {
            val kind = requireNotNull(items.kind(stack)) { "Invalid item in backpack equipment" }
            if (readContents) items.loadout(stack, kind)
        }
    }

    private fun checkpoint(session: Session, token: UUID, payload: ByteArray, slots: BackpackSlots) {
        session.player.persistentDataContainer.set(key, PersistentDataType.BYTE_ARRAY, BackpackCheckpoint(token, payload).pack())
        session.snapshot = payload
        session.slots = slots
    }

    private fun retirement(session: Session, stopping: Boolean): Release? {
        val owner = network ?: return null
        val pending = session.attempt ?: return null
        val request = session.request
        val payload = session.snapshot // Last committed native change; worker never reads Player or ItemStack.
        val verifySave = if (session.dirty) prepareSave(session.player, stopping) else null
        val closed by lazy {
            verifySave?.invoke()
            payload?.let { wire(null, request.token, it) }
        }
        val release = Release(request.id) {
            val sent = CompletableFuture<Void>()
            // Reserved ARC retirement admission also works with a full ordinary worker queue.
            retireOnWorker {
                try {
                    val replacement = closed
                    pending.handle { claim, failure ->
                        val retryNative = failure != null && (failure.cause ?: failure) !is IllegalArgumentException
                        owner.release(request, claim, replacement, retryNative)
                    }.thenCompose { it }.whenComplete { _, failure ->
                        if (failure == null) sent.complete(null) else sent.completeExceptionally(failure)
                    }
                } catch (failure: Exception) {
                    sent.completeExceptionally(failure)
                }
            }.whenComplete { _, failure -> if (failure != null) sent.completeExceptionally(failure) }
            sent
        }
        releases[request.id] = release
        release.done.whenComplete { _, failure ->
            releases.remove(request.id, release)
            if (failure != null) report(request.id, "handoff failed; checkout retained for recovery", failure)
        }
        return release
    }

    private fun prepareSave(player: Player, stopping: Boolean): () -> Unit {
        return try {
            val nonce = UUID.randomUUID().toString()
            player.persistentDataContainer.set(saveKey, PersistentDataType.STRING, nonce)
            if (stopping) persistence.persist(player)
            savedReceipt(player, saveKey, nonce)
        } catch (failure: Exception) {
            { throw IllegalArgumentException("Could not save native backpack checkpoint", failure) }
        }
    }

    /** A temporary Redis outage must not require a departed player to reconnect to this backend. */
    private inner class Release(val id: UUID, val send: () -> CompletableFuture<Void>) {
        val done = CompletableFuture<Void>()
        private var current: CompletableFuture<Void>? = null
        private var delay = 20L

        fun start() {
            if (done.isDone) return
            val attempt = send()
            current = attempt
            attempt.whenComplete { _, failure ->
                if (failure == null) done.complete(null)
                else tasks.runSync {
                    if ((failure.cause ?: failure) is IllegalArgumentException) {
                        done.completeExceptionally(failure)
                    } else {
                        if (delay == 20L) report(id, "retrying handoff after Redis failure", failure)
                        tasks.runLater(delay) { start() }
                        delay = (delay * 2).coerceAtMost(200L)
                    }
                }
            }
        }

        // The task scope has stopped. Resolve the real write without depending on another Paper tick.
        fun finish() {
            if (done.isDone) return
            val last = current?.takeUnless { it.isCompletedExceptionally } ?: send()
            last.whenComplete { _, failure ->
                if (failure == null) done.complete(null) else done.completeExceptionally(failure)
            }
        }
    }

    private fun report(id: UUID, reason: String, failure: Throwable? = null) {
        plugin.logger.log(Level.WARNING, "Backpack slots player=$id: $reason", failure)
    }
}

/** Capture Paper's primary save path on Main. PlayerDataStorage.save logs disk failures and returns void. */
private fun nativeBackpackReceipt(player: Player, key: NamespacedKey, nonce: String): () -> Unit {
    val directory = PaperOfflinePlayerData.capture(player.server).playerDataDirectory
    val path = directory.resolve("${player.uniqueId}.dat")
    val name = key.toString()
    return { verifyBackpackSave(path, name, nonce) }
}

internal fun verifyBackpackSave(path: Path, key: String, nonce: String) {
    require(Files.size(path) in 1..PaperOfflinePlayerData.DEFAULT_MAXIMUM_COMPRESSED_BYTES.toLong()) {
        "Invalid native player save size"
    }
    val root = BinaryTagIO.reader(PaperOfflinePlayerData.DEFAULT_MAXIMUM_NBT_BYTES.toLong())
        .read(path, BinaryTagIO.Compression.GZIP)
    require(root.getCompound("BukkitValues").getString(key) == nonce) { "Native player save did not contain the new backpack checkpoint" }
}

private const val MAX_SLOT_BYTES = 2 * 1024 * 1024
private val EMPTY_SLOTS = NativePaperItemStackBinaryCodec.encodeItems(listOf(null, null))
private val LOCAL_TOKEN = UUID(0, 0)

private data class BackpackCheckpoint(val token: UUID, val payload: ByteArray) {
    fun pack(): ByteArray = ByteBuffer.allocate(16 + payload.size)
        .putLong(token.mostSignificantBits).putLong(token.leastSignificantBits).put(payload).array()

    companion object {
        fun read(raw: ByteArray): BackpackCheckpoint {
            require(raw.size in 17..(16 + MAX_SLOT_BYTES)) { "Invalid native backpack checkpoint size" }
            val input = ByteBuffer.wrap(raw)
            val token = UUID(input.long, input.long)
            val payload = raw.copyOfRange(16, raw.size)
            validateBackpackItemFrame(payload, 2, MAX_SLOT_BYTES)
            return BackpackCheckpoint(token, payload)
        }
    }
}

private class BackpackCheckout(val id: UUID, val token: UUID, var local: BackpackCheckpoint?) {
    // Keep the exact CAS operands when its reply is lost, including if the player leaves immediately.
    @Volatile var proposal: BackpackClaim? = null
}

private data class BackpackClaim(val expected: String?, val raw: String, val payload: ByteArray)

private fun wire(node: String?, token: UUID, payload: ByteArray): String =
    "1|${node.orEmpty()}|$token|${Base64.getEncoder().encodeToString(payload)}"

private data class BackpackRecord(val node: String?, val token: UUID, val payload: ByteArray) {
    companion object {
        fun read(raw: String): BackpackRecord {
            require(raw.length in 1..(4 * ((MAX_SLOT_BYTES + 2) / 3) + 128)) { "Invalid backpack Redis record size" }
            val parts = raw.split('|', limit = 4)
            require(parts.size == 4 && parts[0] == "1") { "Unsupported backpack Redis record" }
            val node = parts[1].takeIf(String::isNotEmpty)?.let { BackendServerId.of(it).value }
            val token = UUID.fromString(parts[2])
            require(token != LOCAL_TOKEN && token.toString() == parts[2]) { "Invalid backpack checkout token" }
            val payload = Base64.getDecoder().decode(parts[3])
            validateBackpackItemFrame(payload, 2, MAX_SLOT_BYTES)
            return BackpackRecord(node, token, payload)
        }
    }
}

/** Every transition compares the exact wire value. A unique checkout token also fences repeated releases. */
private class BackpackHandoff(private val redis: RedisOperations, private val node: String) {
    private val hash = "arc:wearable-backpack-slots:v1"

    fun claim(request: BackpackCheckout): CompletableFuture<BackpackClaim?> = read(request.id).thenCompose { raw ->
        val record = raw?.let(BackpackRecord::read)
        val local = request.local
        val payload = when {
            record == null -> {
                require(local == null || local.token == LOCAL_TOKEN) { "Redis is missing a previously fenced backpack record" }
                local?.payload ?: EMPTY_SLOTS
            }
            record.node == null -> {
                require(local?.token != record.token || local.payload.contentEquals(record.payload)) {
                    "Released snapshot conflicts with its native checkpoint"
                }
                require(local?.token != LOCAL_TOKEN || local.payload.contentEquals(EMPTY_SLOTS) || local.payload.contentEquals(record.payload)) {
                    "Local-only backpack contents conflict with a network snapshot"
                }
                record.payload
            }
            record.node != node -> return@thenCompose CompletableFuture.completedFuture(null)
            record.token == request.token -> {
                // This was our own uncertain CAS, never gameplay from a different owner.
                return@thenCompose CompletableFuture.completedFuture(BackpackClaim(null, checkNotNull(raw), record.payload))
            }
            local?.token == record.token -> local.payload // Same-node crash: local changes outrank the pre-crash checkout.
            else -> return@thenCompose CompletableFuture.completedFuture(null)
        }
        val claim = BackpackClaim(raw, wire(node, request.token, payload), payload)
        request.proposal = claim
        exchange(request.id, claim.expected, claim.raw).thenApply { if (it) claim else null }
    }.thenApply { claim ->
        if (claim == null) null else {
            // Once confirmed, keep only the current claim for the online lifetime of this player.
            request.local = null
            request.proposal = null
            claim.copy(expected = null)
        }
    }

    fun release(
        request: BackpackCheckout, claim: BackpackClaim?, closed: String?, retryNative: Boolean,
    ): CompletableFuture<Void> {
        // A failed checkout may already have reached Redis. Finish that exact attempt before handing it back.
        val confirmed = if (claim != null || request.proposal == null) CompletableFuture.completedFuture(claim)
        else checkNotNull(request.proposal).let { uncertain ->
            exchange(request.id, uncertain.expected, uncertain.raw).thenApply { if (it) uncertain else null }
        }
        return confirmed.thenCompose { owned ->
            if (owned != null) {
                handoff(request.id, request.token, owned.raw, closed ?: wire(null, request.token, owned.payload))
            } else {
                // A restart may see the matching native save, then lose Redis before it can reclaim it.
                // If this player has already moved on, finish that same-node handoff on their behalf.
                val local = request.local?.takeIf { retryNative && it.token != LOCAL_TOKEN }
                    ?: return@thenCompose CompletableFuture.completedFuture(null)
                read(request.id).thenCompose { raw ->
                    val record = raw?.let(BackpackRecord::read)
                    if (record?.node == node && record.token == local.token) {
                        handoff(request.id, local.token, checkNotNull(raw), wire(null, local.token, local.payload))
                    } else CompletableFuture.completedFuture(null)
                }
            }
        }
    }

    private fun handoff(id: UUID, token: UUID, claim: String, replacement: String): CompletableFuture<Void> =
        exchange(id, claim, replacement).thenCompose { written ->
            if (written) CompletableFuture.completedFuture(null) else read(id).thenApply { raw ->
                // A successor may already have taken a release whose acknowledgement was lost.
                val successor = BackpackRecord.read(requireNotNull(raw) { "Redis lost a backpack checkout" })
                require(successor.token != token) { "Backpack checkout changed during release" }
                null
            }
        }

    private fun read(id: UUID) = redis.loadMapEntries(hash, id.toString()).thenApply { it.single() }

    private fun exchange(id: UUID, expected: String?, replacement: String, attempts: Int = 3): CompletableFuture<Boolean> {
        val result = try {
            redis.compareAndSetMapEntry(hash, id.toString(), expected, replacement).thenCompose { changed ->
                if (changed) CompletableFuture.completedFuture(true) else read(id).thenApply { it == replacement }
            }
        } catch (failure: RuntimeException) {
            CompletableFuture.failedFuture(failure)
        }
        return if (attempts == 1) result else result.exceptionallyCompose {
            exchange(id, expected, replacement, attempts - 1)
        }
    }
}
