package ru.arc.radio

import io.kotest.assertions.throwables.shouldThrow
import io.kotest.core.spec.style.FreeSpec
import io.kotest.matchers.shouldBe
import java.io.IOException
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.file.Files
import java.nio.file.Path

class RadioTracksTest : FreeSpec({
    "streams signed PCM in 20 ms frames and pads the final frame exactly once" {
        withTempDirectory { root ->
            val frame = ShortArray(960) { (it * 71 - 32_000).toShort() }
            val tail = shortArrayOf(Short.MIN_VALUE, -42, Short.MAX_VALUE)
            Files.write(root.resolve("Intro.wav"), wave(frame + tail))

            RadioTracks(root).open("Intro").use { track ->
                track.nextFrame()?.toList() shouldBe frame.toList()
                track.nextFrame()?.toList() shouldBe tail.copyOf(960).toList()
                track.nextFrame() shouldBe null
                track.nextFrame() shouldBe null
            }
        }
    }

    "rejects malformed, truncated and incompatible WAV files" {
        withTempDirectory { root ->
            val valid = wave(shortArrayOf(1, 2))
            val invalidFiles = mapOf(
                "NotWav" to byteArrayOf(1, 2, 3),
                "Truncated" to valid.copyOf(valid.size - 12),
                "WrongRate" to wave(shortArrayOf(1), sampleRate = 44_100),
                "Stereo" to wave(shortArrayOf(1, 2), channels = 2),
            )
            val tracks = RadioTracks(root)
            invalidFiles.forEach { (id, bytes) ->
                Files.write(root.resolve("$id.wav"), bytes)
                shouldThrow<IOException> { tracks.open(id).close() }
            }
        }
    }

    "lists safe exact-case names and refuses traversal and symbolic links" {
        withTempDirectory { root ->
            val directory = Files.createDirectory(root.resolve("tracks"))
            val wav = wave(shortArrayOf(1))
            val outside = Files.write(root.resolve("outside.wav"), wav)
            Files.write(directory.resolve("Intro-Track_2.wav"), wav)
            Files.write(directory.resolve("lower.wav"), wav)
            Files.write(directory.resolve("upper.WAV"), wav)
            Files.write(directory.resolve("bad.id.wav"), wav)
            Files.createDirectory(directory.resolve("folder.wav"))
            Files.createSymbolicLink(directory.resolve("linked.wav"), outside)

            val tracks = RadioTracks(directory)
            tracks.ids() shouldBe listOf("Intro-Track_2", "lower")
            shouldThrow<IllegalArgumentException> { tracks.open("../outside").close() }
            shouldThrow<IOException> { tracks.open("intro-track_2").close() }
            shouldThrow<IOException> { tracks.open("linked").close() }
            shouldThrow<IOException> { tracks.open("folder").close() }

            val linkedRoot = Files.createSymbolicLink(root.resolve("linked-tracks"), directory)
            shouldThrow<IOException> { RadioTracks(linkedRoot).ids() }
            shouldThrow<IOException> { RadioTracks(linkedRoot).open("lower").close() }
        }
    }

    "treats a missing directory as an empty catalog" {
        withTempDirectory { root ->
            val tracks = RadioTracks(root.resolve("tracks"))
            tracks.ids() shouldBe emptyList()
            shouldThrow<IOException> { tracks.open("Intro").close() }
        }
    }
})

private fun withTempDirectory(action: (Path) -> Unit) {
    val directory = Files.createTempDirectory("arc-radio-")
    try {
        action(directory)
    } finally {
        Files.walk(directory).use { paths ->
            paths.sorted(Comparator.reverseOrder()).forEach { Files.delete(it) }
        }
    }
}

internal fun wave(samples: ShortArray, sampleRate: Int = 48_000, channels: Int = 1): ByteArray {
    val blockAlign = channels * Short.SIZE_BYTES
    val dataBytes = samples.size * Short.SIZE_BYTES
    // Standard 44-byte WAV header, an odd-sized chunk and pad before data, one chunk after data.
    return ByteBuffer.allocate(44 + 12 + dataBytes + 10).order(ByteOrder.LITTLE_ENDIAN).apply {
        put("RIFF".toByteArray())
        putInt(capacity() - 8)
        put("WAVEfmt ".toByteArray())
        putInt(16)
        putShort(1)
        putShort(channels.toShort())
        putInt(sampleRate)
        putInt(sampleRate * blockAlign)
        putShort(blockAlign.toShort())
        putShort(16)
        put("JUNK".toByteArray())
        putInt(3)
        put(byteArrayOf(3, 4, 5, 0))
        put("data".toByteArray())
        putInt(dataBytes)
        samples.forEach { putShort(it) }
        put("JUNK".toByteArray())
        putInt(2)
        putShort(0x1234)
    }.array()
}
