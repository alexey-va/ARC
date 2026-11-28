package ru.arc.radio

import ru.arc.network.BackendServerId
import ru.arc.redis.RedisOperations
import ru.arc.redis.network.ValidatedRedisTopic
import ru.arc.redis.safety.RedisWireCodec
import java.nio.ByteBuffer
import java.util.Base64
import java.util.UUID

/** A broadcast has no target. An empty frame list ends the session. */
internal data class RadioBatch(
    val id: UUID,
    val target: String?,
    val track: String,
    val firstFrame: Long,
    val sentAt: Long,
    val frames: List<ByteArray>,
)

/** Owns the topic subscription. Remote batches are delivered on the Redis listener thread. */
internal class RadioNetwork(
    redis: RedisOperations,
    localServer: String,
    servers: Set<String>,
    onBatch: (String, RadioBatch) -> Unit,
    private val onFailure: (Throwable) -> Unit,
) : AutoCloseable {
    private data class Publication(val id: UUID, val firstFrame: Long, val sentAt: Long, val terminal: Boolean) {
        val usesStopPermit: Boolean get() = terminal && firstFrame > 0
    }

    private val serverId = BackendServerId.of(localServer).value
    private val allowedServers = (servers + serverId).mapTo(mutableSetOf()) { BackendServerId.of(it).value }
    private val pending = mutableSetOf<Publication>()
    @Volatile private var closed = false

    private val topic = ValidatedRedisTopic.open(
        redis = redis,
        channel = CHANNEL,
        codec = RadioBatchCodec,
        originAllowed = allowedServers::contains,
        onMessage = { batch, origin ->
            if (origin == serverId) {
                synchronized(pending) { pending.remove(batch.publication()) }
            } else if (!closed && (batch.target == null || batch.target == serverId)) {
                onBatch(origin, batch)
            }
        },
        onHandlerFailure = onFailure,
    )

    /**
     * Returns whether the batch was admitted for publication. A self-echo releases its permit.
     * Missing echoes keep their permits until close so a Redis stall cannot queue more writes.
     */
    fun publish(batch: RadioBatch): Boolean {
        val publication = batch.publication()
        val limit = if (publication.usesStopPermit) 1 else MAX_PENDING_AUDIO
        val result = synchronized(pending) {
            if (closed || pending.count { it.usesStopPermit == publication.usesStopPermit } >= limit) return false
            if (!pending.add(publication)) return false
            runCatching {
                require(batch.target == null || batch.target in allowedServers) { "Unknown radio destination" }
                topic.publish(batch)
            }.onFailure { pending.remove(publication) }
        }
        return result.onFailure(onFailure).isSuccess
    }

    override fun close() {
        synchronized(pending) {
            if (closed) return
            closed = true
            pending.clear()
            topic.close()
        }
    }

    private fun RadioBatch.publication() = Publication(id, firstFrame, sentAt, frames.isEmpty())

    companion object {
        const val CHANNEL = "arc:radio:v1:frames"
        private const val MAX_PENDING_AUDIO = 3
    }
}

/** Base64 transports the versioned binary header and length-prefixed Opus packets over Redis. */
internal object RadioBatchCodec : RedisWireCodec<RadioBatch> {
    const val MAX_FRAMES = 5
    const val MAX_PACKET_BYTES = 1_275
    private const val VERSION = 1
    private const val MAX_TRACK_BYTES = 64
    private const val HEADER_BYTES = 1 + 4 * Long.SIZE_BYTES + 3
    private val maxTargetBytes = BackendServerId.DEFAULT_POLICY.maxLength
    private val maxBinaryBytes = HEADER_BYTES + maxTargetBytes + MAX_TRACK_BYTES +
        MAX_FRAMES * (Short.SIZE_BYTES + MAX_PACKET_BYTES)
    private val maxWireCharacters = (maxBinaryBytes + 2) / 3 * 4
    private val trackIdPattern = Regex("[A-Za-z0-9_-]{1,$MAX_TRACK_BYTES}")
    private val encoder = Base64.getEncoder()
    private val decoder = Base64.getDecoder()

    override fun encode(value: RadioBatch): String {
        validate(value)
        val target = value.target.orEmpty().toByteArray(Charsets.US_ASCII)
        val track = value.track.toByteArray(Charsets.US_ASCII)
        val size = HEADER_BYTES + target.size + track.size + value.frames.sumOf { Short.SIZE_BYTES + it.size }
        val output = ByteBuffer.allocate(size)
            .put(VERSION.toByte())
            .putLong(value.id.mostSignificantBits)
            .putLong(value.id.leastSignificantBits)
            .putLong(value.firstFrame)
            .putLong(value.sentAt)
            .put(target.size.toByte()).put(target)
            .put(track.size.toByte()).put(track)
            .put(value.frames.size.toByte())
        value.frames.forEach { output.putShort(it.size.toShort()).put(it) }
        return encoder.encodeToString(output.array())
    }

    override fun decode(raw: String): RadioBatch {
        require(raw.length in 1..maxWireCharacters && raw.length % 4 == 0) { "Invalid radio payload length" }
        val bytes = decoder.decode(raw)
        require(bytes.size in HEADER_BYTES..maxBinaryBytes) { "Invalid radio payload size" }
        val input = ByteBuffer.wrap(bytes)
        require(input.get().toInt() == VERSION) { "Unsupported radio payload version" }
        val id = UUID(input.long, input.long)
        val firstFrame = input.long
        val sentAt = input.long
        val target = input.readAscii(maxTargetBytes).ifEmpty { null }
        val track = input.readAscii(MAX_TRACK_BYTES)
        val count = input.get().toUByte().toInt()
        require(count <= MAX_FRAMES) { "Too many radio packets" }
        val frames = List(count) {
            val size = input.short.toUShort().toInt()
            require(size in 1..MAX_PACKET_BYTES && size <= input.remaining()) { "Invalid radio packet size" }
            ByteArray(size).also { input.get(it) }
        }
        require(!input.hasRemaining()) { "Unexpected trailing radio payload" }
        return RadioBatch(id, target, track, firstFrame, sentAt, frames).also(::validate)
    }

    private fun ByteBuffer.readAscii(maxBytes: Int): String {
        val size = get().toUByte().toInt()
        require(size <= maxBytes && size <= remaining()) { "Invalid radio identifier length" }
        return ByteArray(size).also { get(it) }.toString(Charsets.US_ASCII)
    }

    private fun validate(batch: RadioBatch) {
        require(batch.target == null || BackendServerId.parseOrNull(batch.target) != null) { "Invalid radio destination" }
        require(trackIdPattern.matches(batch.track)) { "Invalid radio track identifier" }
        require(batch.frames.size <= MAX_FRAMES) { "Too many radio packets" }
        require(batch.firstFrame in 0..(Long.MAX_VALUE - batch.frames.size)) { "Invalid radio frame index" }
        require(batch.frames.all { it.size in 1..MAX_PACKET_BYTES }) { "Invalid radio packet size" }
    }
}
