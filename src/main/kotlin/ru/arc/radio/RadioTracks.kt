package ru.arc.radio

import java.io.Closeable
import java.io.EOFException
import java.io.IOException
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.channels.SeekableByteChannel
import java.nio.file.DirectoryIteratorException
import java.nio.file.DirectoryStream
import java.nio.file.Files
import java.nio.file.LinkOption.NOFOLLOW_LINKS
import java.nio.file.NoSuchFileException
import java.nio.file.Path
import java.nio.file.StandardOpenOption.READ
import java.nio.file.attribute.BasicFileAttributes

private const val SAMPLE_RATE = 48_000
private const val FRAME_SAMPLES = 960
private const val SAMPLE_BYTES = Short.SIZE_BYTES
private const val WAV_SUFFIX = ".wav"
private val TRACK_ID = Regex("[A-Za-z0-9_-]{1,64}")

/** Local WAV catalog under the trusted plugin data folder. All I/O belongs on the radio worker. */
internal class RadioTracks(private val directory: Path) {
    fun ids(): List<String> = scanDirectory { entries ->
        entries.mapNotNull { path ->
            val name = path.fileName.toString()
            if (!name.endsWith(WAV_SUFFIX)) return@mapNotNull null
            name.removeSuffix(WAV_SUFFIX).takeIf { TRACK_ID.matches(it) && Files.isRegularFile(path, NOFOLLOW_LINKS) }
        }.sorted()
    }.orEmpty()

    fun open(id: String): RadioTrack {
        require(TRACK_ID.matches(id)) { "A radio track ID must contain 1–64 ASCII letters, digits, underscores or hyphens" }
        val name = "$id$WAV_SUFFIX"
        // Use the listed filename to preserve exact case on case-insensitive filesystems.
        val path = scanDirectory { entries -> entries.firstOrNull { it.fileName.toString() == name } }
            ?: throw IOException("Radio track '$id' was not found")
        if (!Files.isRegularFile(path, NOFOLLOW_LINKS)) {
            throw IOException("Radio track '$id' must be a regular WAV file")
        }
        return try {
            openRadioWave(path)
        } catch (failure: IOException) {
            throw IOException("Radio track '$id': ${failure.message}", failure)
        }
    }

    private fun <T> scanDirectory(scan: (DirectoryStream<Path>) -> T): T? = try {
        if (!Files.readAttributes(directory, BasicFileAttributes::class.java, NOFOLLOW_LINKS).isDirectory) {
            throw IOException("Radio track directory must be a real directory: $directory")
        }
        Files.newDirectoryStream(directory).use(scan)
    } catch (_: NoSuchFileException) {
        null
    } catch (failure: DirectoryIteratorException) {
        throw IOException("Unable to read radio track directory: $directory", failure)
    }
}

internal fun openRadioWave(path: Path): RadioTrack {
    val channel = Files.newByteChannel(path, READ, NOFOLLOW_LINKS)
    return try {
        RadioTrack(channel, readPcmDataSize(channel))
    } catch (failure: Throwable) {
        runCatching { channel.close() }.exceptionOrNull()?.let(failure::addSuppressed)
        throw failure
    }
}

/** A worker-confined WAV handle. Close it on EOF, replacement or read failure. */
internal class RadioTrack(private val channel: SeekableByteChannel, private var remainingBytes: Long) : Closeable {
    private val buffer = ByteBuffer.allocate(FRAME_SAMPLES * SAMPLE_BYTES).order(ByteOrder.LITTLE_ENDIAN)

    /** Returns 20 ms of PCM, padding the final partial frame with silence, or null at EOF. */
    fun nextFrame(): ShortArray? {
        if (remainingBytes == 0L) return null
        val byteCount = minOf(remainingBytes, buffer.capacity().toLong()).toInt()
        channel.readFully(buffer, byteCount)
        remainingBytes -= byteCount
        return ShortArray(FRAME_SAMPLES).also { samples ->
            for (index in 0 until byteCount / SAMPLE_BYTES) samples[index] = buffer.getShort()
        }
    }

    override fun close() = channel.close()
}

private fun readPcmDataSize(channel: SeekableByteChannel): Long {
    val header = ByteBuffer.allocate(16).order(ByteOrder.LITTLE_ENDIAN)
    channel.readFully(header, 12)
    val riffEnd = 8L + Integer.toUnsignedLong(header.getInt(4))
    if (header.tag(0) != "RIFF" || header.tag(8) != "WAVE" || riffEnd !in 12L..channel.size()) {
        throw IOException("Invalid or truncated RIFF/WAVE header")
    }

    var formatFound = false
    // ponytail: cap the work before the audio chunk to 256 chunk headers. Ancillary data is skipped by seeking.
    repeat(256) {
        if (channel.position() == riffEnd) throw IOException("Missing WAV data chunk")
        if (channel.position() + 8 > riffEnd) throw IOException("Truncated WAV chunk header")
        channel.readFully(header, 8)
        val size = Integer.toUnsignedLong(header.getInt(4))
        val nextChunk = channel.position() + size + (size % 2)
        if (nextChunk > riffEnd) throw IOException("Truncated WAV chunk")

        when (header.tag(0)) {
            "fmt " -> {
                if (formatFound || size < 16) throw IOException("Invalid WAV format chunk")
                channel.readFully(header, 16)
                if (header.getShort(0).toInt() != 1 || header.getShort(2).toInt() != 1 ||
                    header.getInt(4) != SAMPLE_RATE || header.getInt(8) != SAMPLE_RATE * SAMPLE_BYTES ||
                    header.getShort(12).toInt() != SAMPLE_BYTES || header.getShort(14).toInt() != Short.SIZE_BITS
                ) {
                    throw IOException("Expected 48 kHz mono signed 16-bit PCM WAV")
                }
                formatFound = true
            }
            "data" -> {
                if (!formatFound || size % SAMPLE_BYTES != 0L) throw IOException("Invalid WAV audio data chunk")
                return size
            }
        }
        channel.position(nextChunk)
    }
    throw IOException("Too many WAV chunks before the audio data")
}

private fun ByteBuffer.tag(offset: Int): String = String(array(), offset, 4, Charsets.US_ASCII)

private fun SeekableByteChannel.readFully(buffer: ByteBuffer, length: Int) {
    buffer.clear().limit(length)
    while (buffer.hasRemaining()) {
        if (read(buffer) < 0) throw EOFException("Unexpected end of WAV file")
    }
    buffer.flip()
}
