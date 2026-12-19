package ru.arc.graves

import io.kotest.assertions.throwables.shouldThrow
import io.kotest.core.spec.style.FreeSpec
import io.kotest.matchers.shouldBe
import org.mockito.kotlin.mock
import org.mockito.kotlin.whenever
import java.security.MessageDigest
import java.sql.ResultSet
import java.util.HexFormat
import java.util.UUID

class NativeGraveRefreshTest : FreeSpec({
    "identical SQL bytes reuse a deeply immutable receipt independent of the JDBC buffer" {
        val refresh = NativeGraveRefresh()
        val grave = pendingGrave()
        val bytes = NativeGravePayload.encode(grave)
        val first = refresh.load(row(grave, bytes)).single()
        first shouldBe grave
        refresh.diagnostics() shouldBe "reused=0 decoded=1 cachedRows=1 cachedBytes=${bytes.size}"
        bytes.fill(0)
        val second = refresh.load(row(grave)).single()
        (second === first) shouldBe true
        refresh.diagnostics() shouldBe "reused=1 decoded=0 cachedRows=1 cachedBytes=${bytes.size}"
        shouldThrow<UnsupportedOperationException> { (second.items as MutableList<String>).clear() }
        val operation = requireNotNull(second.operation)
        listOf(operation.before, operation.after, requireNotNull(second.checkpoint)).forEach {
            shouldThrow<UnsupportedOperationException> { (it.slots as MutableList<String?>)[0] = null }
        }
        refresh.load(row(grave)).single() shouldBe grave
    }

    "a warm read rejects changed bytes, hash, version or any inconsistent index and discards a failed batch" {
        val refresh = NativeGraveRefresh()
        val grave = pendingGrave()
        val bytes = NativeGravePayload.encode(grave)
        val changed = NativeGravePayload.encode(grave.copy(experience = 99))
        val inconsistent = listOf(
            grave.copy(id = UUID.randomUUID()), grave.copy(ownerId = UUID.randomUUID()), grave.copy(server = "spawn"),
            grave.copy(phase = NativeGravePhase.REVIEW), grave.copy(revision = 1), grave.copy(expiresAt = 3_000),
            grave.copy(operation = requireNotNull(grave.operation).copy(inventoryScope = "local:classic")),
        ).map { row(it, bytes) }
        val corrupt = listOf(
            row(grave, changed, hash = checksum(bytes)), row(grave, bytes, hash = checksum(changed)),
            row(grave, bytes, version = 2), row(grave, bytes + " ".toByteArray()),
        )
        for (invalid in inconsistent + corrupt) {
            refresh.load(row(grave))
            shouldThrow<IllegalStateException> { refresh.load(row(grave), invalid) }
            refresh.diagnostics() shouldBe "refresh=none"
        }
    }

    "changed payload at the same revision and independent cosmetics are read afresh" {
        val refresh = NativeGraveRefresh()
        val grave = pendingGrave()
        refresh.load(row(grave))
        val changed = grave.copy(experience = 99)
        refresh.load(row(changed)).single() shouldBe changed
        val decorated = changed.copy(appearance = GraveAppearanceChoice("slate", true, "Память"))
        refresh.load(row(decorated)).single() shouldBe decorated
        refresh.load(row(decorated, appearance = "invalid")).single() shouldBe changed
    }

    "row and byte limits bound retention without truncating results, and absent rows are retired" {
        val grave = pendingGrave()
        val bytes = NativeGravePayload.encode(grave).size
        val other = grave.copy(id = UUID.randomUUID())
        for (refresh in listOf(NativeGraveRefresh(maxRows = 1), NativeGraveRefresh(maxPayloadBytes = bytes))) {
            val first = refresh.load(row(grave), row(other))
            val second = refresh.load(row(grave), row(other))
            second shouldBe listOf(grave, other)
            (first[0] === second[0]) shouldBe true
            (first[1] === second[1]) shouldBe false
            refresh.diagnostics() shouldBe "reused=1 decoded=1 cachedRows=1 cachedBytes=$bytes"
            refresh.load()
            (refresh.load(row(grave)).single() === first[0]) shouldBe false
        }
    }

    "an overlapping older refresh cannot replace or clear the newest snapshot, even after shutdown" {
        val refresh = NativeGraveRefresh()
        val grave = pendingGrave()
        for (success in listOf(true, false)) {
            val older = refresh.begin()
            older.decode(row(grave))
            val changed = grave.copy(revision = 1)
            val current = refresh.load(row(changed)).single()
            older.finish(success)
            (refresh.load(row(changed)).single() === current) shouldBe true
        }
        val closing = refresh.begin()
        closing.decode(row(grave))
        refresh.clear()
        closing.finish(true)
        refresh.diagnostics() shouldBe "refresh=none"
    }
})

private fun NativeGraveRefresh.load(vararg rows: ResultSet): List<NativeGraveRecord> {
    val read = begin()
    return runCatching { rows.map(read::decode) }.also { read.finish(it.isSuccess) }.getOrThrow()
}

private fun pendingGrave(): NativeGraveRecord {
    val inventory = NativeGraveInventory(List(41) { if (it == 0) "AQID" else null }, 4, .5f, 43)
    return NativeGraveRecord(
        UUID.randomUUID(), UUID.randomUUID(), "Player", "classic", "world", 1, 64, -3,
        1_000, 2_000, 7, listOf("AQID"), phase = NativeGravePhase.CLAIMING,
        operation = NativeGraveOperation(UUID.randomUUID(), "classic", NativeGraveOperationKind.CLAIM,
            inventory, inventory.copy(level = 5), sequence = 2),
        completedSequence = 1, checkpoint = inventory,
    )
}

private fun checksum(bytes: ByteArray): String = HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes))

private fun row(
    index: NativeGraveRecord,
    bytes: ByteArray = NativeGravePayload.encode(index),
    hash: String = checksum(bytes),
    version: Int = NativeGravePayload.VERSION,
    appearance: String? = index.appearance?.let(GraveAppearancePayload::encode),
): ResultSet = mock<ResultSet>().also {
    whenever(it.getString("id")).thenReturn(index.id.toString())
    whenever(it.getInt("payload_version")).thenReturn(version)
    whenever(it.getBytes("payload")).thenReturn(bytes)
    whenever(it.getString("payload_hash")).thenReturn(hash)
    whenever(it.getString("appearance_payload")).thenReturn(appearance)
    whenever(it.getString("owner_id")).thenReturn(index.ownerId.toString())
    whenever(it.getString("server")).thenReturn(index.server)
    whenever(it.getString("phase")).thenReturn(index.phase.name)
    whenever(it.getLong("revision")).thenReturn(index.revision)
    whenever(it.getLong("expires_at")).thenReturn(index.expiresAt)
    whenever(it.getString("pending_owner")).thenReturn(index.pendingOwnerId())
}
