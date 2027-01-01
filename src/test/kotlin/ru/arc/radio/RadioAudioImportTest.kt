package ru.arc.radio

import io.kotest.assertions.throwables.shouldThrow
import io.kotest.core.spec.style.FreeSpec
import io.kotest.matchers.shouldBe
import java.io.IOException
import java.io.RandomAccessFile
import java.nio.ByteBuffer
import java.nio.ByteOrder.LITTLE_ENDIAN
import java.nio.file.Files
import java.nio.file.Path
import javax.sound.sampled.AudioFormat
import javax.sound.sampled.AudioSystem

class RadioAudioImportTest : FreeSpec({
    "mixes and resamples stereo WAV into readable radio frames" {
        withAudioFiles { root ->
            val stereo = ByteBuffer.allocate(4_410 * 4).order(LITTLE_ENDIAN).apply {
                repeat(4_410) {
                    putShort(20_000)
                    putShort(-10_000)
                }
            }.array()
            val raw = Files.write(root.resolve("stereo.bin"), waveHeader(stereo.size, 44_100, 2) + stereo)
            val output = root.resolve("normalized.wav")
            RadioAudioImport.normalize(raw, output)

            (normalizedFrameCount(output) in 4_790..4_820) shouldBe true
            RadioTracks(root).open("normalized").use { track ->
                val frame = checkNotNull(track.nextFrame())
                (frame[200].toInt() in 4_998..5_002) shouldBe true
            }
        }
    }

    "decodes MP3 by content and skips leading and trailing ID3 tags" {
        withAudioFiles { root ->
            val mp3 = silentRadioMp3()
            val raw = Files.write(root.resolve("raw.bin"), mp3)
            val id3v2 = byteArrayOf(0x49, 0x44, 0x33, 3, 0, 0, 0, 1, 0, 0) + ByteArray(16_384)
            val id3v1 = ByteArray(128).also { "TAG".encodeToByteArray().copyInto(it) }
            val tagged = Files.write(root.resolve("tagged.bin"), id3v2 + mp3 + id3v1)
            val first = root.resolve("first.wav")
            val second = root.resolve("second.wav")

            RadioAudioImport.normalize(raw, first)
            RadioAudioImport.normalize(tagged, second)

            (normalizedFrameCount(first) in 5_005..5_035) shouldBe true
            Files.mismatch(first, second) shouldBe -1L

            val direct = RadioAudioImport.openLocalMp3(tagged).use { it.readAllBytes() }
            (direct.size / Short.SIZE_BYTES in 5_005..5_035) shouldBe true
            direct.contentEquals(RadioAudioImport.openLocalMp3(raw).use { it.readAllBytes() }) shouldBe true

            val link = Files.createSymbolicLink(root.resolve("link.mp3"), tagged)
            shouldThrow<IOException> { RadioAudioImport.openLocalMp3(link).close() }
        }
    }

    "rejects incomplete WAV chunks, oversized ID3 headers and unrelated files" {
        withAudioFiles { root ->
            val wave = waveHeader(4, 48_000, 1) + byteArrayOf(1, 2, 3, 4)
            val invalidData = wave.copyOf().also { ByteBuffer.wrap(it).order(LITTLE_ENDIAN).putInt(40, 8) }
            val invalid = listOf(
                wave.copyOf(wave.size - 2),
                invalidData,
                byteArrayOf(0x49, 0x44, 0x33, 3, 0, 0, 127, 127, 127, 127),
                "<html>".encodeToByteArray(),
            )
            val input = root.resolve("invalid.wav")
            val output = root.resolve("output.wav")
            for (data in invalid) {
                Files.write(input, data)
                shouldThrow<RadioImportException> { RadioAudioImport.normalize(input, output) }
                Files.exists(output) shouldBe false
            }
        }
    }

    "refuses WAV longer than ten minutes before writing the output" {
        withAudioFiles { root ->
            val input = root.resolve("long.wav")
            val dataBytes = (8_000 * 600 + 1) * Short.SIZE_BYTES
            val header = waveHeader(dataBytes, 8_000, 1)
            RandomAccessFile(input.toFile(), "rw").use { file ->
                file.write(header)
                file.setLength(header.size.toLong() + dataBytes)
            }
            val output = root.resolve("output.wav")

            shouldThrow<RadioImportException> { RadioAudioImport.normalize(input, output) }.message shouldBe
                "Трек длиннее 10 минут."
            Files.exists(output) shouldBe false
        }
    }
})

// Four 128 kbps, 44.1 kHz MPEG-1 Layer III frames containing silence.
internal fun silentRadioMp3(): ByteArray = ByteBuffer.allocate(417 * 4).apply {
    repeat(4) { putInt(it * 417, 0xfffb9000.toInt()) }
}.array()

private fun normalizedFrameCount(path: Path): Int {
    val file = AudioSystem.getAudioFileFormat(path.toFile())
    file.format.encoding shouldBe AudioFormat.Encoding.PCM_SIGNED
    file.format.sampleRate shouldBe 48_000f
    file.format.channels shouldBe 1
    file.format.sampleSizeInBits shouldBe 16
    file.format.isBigEndian shouldBe false
    return file.frameLength
}

private fun waveHeader(dataBytes: Int, sampleRate: Int, channels: Int): ByteArray {
    val blockAlign = channels * Short.SIZE_BYTES
    return ByteBuffer.allocate(44).order(LITTLE_ENDIAN).apply {
        put("RIFF".encodeToByteArray())
        putInt(36 + dataBytes)
        put("WAVEfmt ".encodeToByteArray())
        putInt(16)
        putShort(1)
        putShort(channels.toShort())
        putInt(sampleRate)
        putInt(sampleRate * blockAlign)
        putShort(blockAlign.toShort())
        putShort(16)
        put("data".encodeToByteArray())
        putInt(dataBytes)
    }.array()
}

private fun withAudioFiles(action: (Path) -> Unit) {
    val directory = Files.createTempDirectory("arc-radio-import-")
    try {
        action(directory)
    } finally {
        Files.walk(directory).use { paths -> paths.sorted(Comparator.reverseOrder()).forEach(Files::delete) }
    }
}
