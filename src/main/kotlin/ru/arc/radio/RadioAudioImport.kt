package ru.arc.radio

import javazoom.jl.decoder.Bitstream
import javazoom.jl.decoder.Decoder
import javazoom.jl.decoder.Header
import javazoom.jl.decoder.Obuffer
import javazoom.jl.decoder.SampleBuffer
import java.io.DataInput
import java.io.DataInputStream
import java.io.EOFException
import java.io.FilterInputStream
import java.io.IOException
import java.io.InputStream
import java.io.RandomAccessFile
import java.nio.ByteBuffer
import java.nio.ByteOrder.LITTLE_ENDIAN
import java.nio.channels.Channels
import java.nio.file.Files
import java.nio.file.LinkOption.NOFOLLOW_LINKS
import java.nio.file.Path
import java.nio.file.StandardOpenOption.READ
import javax.sound.sampled.AudioFileFormat
import javax.sound.sampled.AudioFormat
import javax.sound.sampled.AudioInputStream
import javax.sound.sampled.AudioSystem

/** File import and live playback share one worker-only MP3 decoder and PCM format. */
internal object RadioAudioImport {
    private const val SAMPLE_RATE = 48_000
    private const val MAX_SECONDS = 10 * 60
    private const val MAX_PCM_BYTES = MAX_SECONDS * SAMPLE_RATE * Short.SIZE_BYTES
    private val pcmFormat = AudioFormat(SAMPLE_RATE.toFloat(), Short.SIZE_BITS, 1, true, false)

    fun normalize(input: Path, output: Path) {
        try {
            RandomAccessFile(input.toFile(), "r").use { file ->
                if (file.length() < 4) throw RadioImportException("Файл должен быть WAV или MP3.")
                val signature = file.readInt()
                when {
                    signature == 0x52494646 -> normalizeWave(input, file, output) // RIFF
                    signature ushr 8 == 0x494433 || isMp3Frame(signature) -> normalizeMp3(file, output) // ID3 or MPEG frame
                    else -> throw RadioImportException("Файл должен быть WAV или MP3.")
                }
            }
        } catch (failure: RadioImportException) {
            throw failure
        } catch (failure: Exception) {
            throw RadioImportException("Не удалось декодировать или сохранить аудио.", failure)
        }
    }

    private fun normalizeWave(input: Path, file: RandomAccessFile, output: Path) {
        val (dataBytes, blockAlign) = readWaveData(file)
        AudioSystem.getAudioInputStream(input.toFile()).use { source ->
            val format = source.format
            if (format.frameSize != blockAlign || source.frameLength != dataBytes / blockAlign) invalidWave()
            if (format.channels !in 1..8 || format.sampleRate !in 8_000f..384_000f ||
                !AudioSystem.isConversionSupported(pcmFormat, format)
            ) {
                throw RadioImportException("Формат аудио в WAV не поддерживается.")
            }
            if (source.frameLength > format.sampleRate.toLong() * MAX_SECONDS) tooLong()
            AudioSystem.getAudioInputStream(pcmFormat, source).use { writePcm(it, output) }
        }
    }

    private fun readWaveData(file: RandomAccessFile): Pair<Long, Int> {
        val riffEnd = 8 + file.readUnsignedIntLE()
        if (riffEnd !in 12L..file.length() || file.readInt() != 0x57415645) invalidWave() // WAVE

        var dataBytes = -1L
        var blockAlign = 0
        // Match the catalog's cap on RIFF chunk headers, skipping large ancillary blocks by seeking.
        repeat(256) {
            if (file.filePointer + 8 > riffEnd) invalidWave()
            val type = file.readInt()
            val size = file.readUnsignedIntLE()
            val end = file.filePointer + size
            if (end > riffEnd) invalidWave()
            when (type) {
                0x666d7420 -> { // fmt␠
                    if (blockAlign != 0 || size < 16) invalidWave()
                    file.skipBytes(12)
                    blockAlign = java.lang.Short.toUnsignedInt(java.lang.Short.reverseBytes(file.readShort()))
                    if (blockAlign == 0) invalidWave()
                }
                0x64617461 -> { // data
                    if (dataBytes != -1L || blockAlign == 0 || size == 0L || size % blockAlign != 0L) invalidWave()
                    dataBytes = size
                }
            }
            // Some writers omit the pad byte for a final odd-sized chunk.
            val next = if (end == riffEnd) end else end + size % 2
            if (next == riffEnd) {
                if (dataBytes < 0) invalidWave()
                return dataBytes to blockAlign
            }
            file.seek(next)
        }
        throw RadioImportException("В WAV слишком много блоков.")
    }

    private fun normalizeMp3(file: RandomAccessFile, output: Path) {
        val start = mp3Start(file)
        var end = file.length()
        if (end - start > 128) {
            file.seek(end - 128)
            if (file.readInt() ushr 8 == 0x544147) end -= 128 // ID3v1 TAG
        }
        file.seek(start)
        val source = object : InputStream() {
            override fun read(): Int = if (file.filePointer < end) file.read() else -1

            override fun read(target: ByteArray, offset: Int, length: Int): Int {
                if (length == 0) return 0
                val count = minOf(length.toLong(), end - file.filePointer).toInt()
                return if (count > 0) file.read(target, offset, count) else -1
            }
        }
        try {
            openMp3(source).use { writePcm(it, output) }
        } catch (_: EOFException) {
            invalidMp3()
        }
    }

    /** The caller owns the source and must position it at an MPEG frame before JLayer can inspect ID3. */
    internal fun openMp3(source: InputStream): AudioInputStream {
        val bitstream = Bitstream(source)
        val first = bitstream.readFrame() ?: throw EOFException()
        val input = Mp3PcmInput(bitstream, first)
        if (!input.hasSamples()) throw EOFException()
        val decoded = AudioInputStream(input, input.format, AudioSystem.NOT_SPECIFIED.toLong())
        return AudioSystem.getAudioInputStream(pcmFormat, decoded)
    }

    /** Opens the private local file on an audio worker. The decoded stream owns its file handle. */
    internal fun openLocalMp3(path: Path, cancelled: () -> Boolean = { false }): AudioInputStream {
        if (!Files.isRegularFile(path, NOFOLLOW_LINKS)) throw IOException("Radio MP3 must be a regular file")
        val channel = Files.newByteChannel(path, READ, NOFOLLOW_LINKS)
        try {
            val raw = DataInputStream(Channels.newInputStream(channel))
            val start = id3Length(raw)
            val size = channel.size()
            if (start + Int.SIZE_BYTES > size) invalidMp3()
            channel.position(start)
            if (!isMp3Frame(raw.readInt())) invalidMp3()
            var end = size
            if (size - start > 128) {
                channel.position(size - 128)
                if (raw.readInt() ushr 8 == 0x544147) end -= 128 // ID3v1 TAG
            }
            channel.position(start)
            val audio = object : FilterInputStream(raw) {
                private var remaining = end - start

                override fun read(): Int {
                    if (remaining == 0L || cancelled()) return -1
                    return super.read().also { if (it >= 0) remaining-- }
                }

                override fun read(target: ByteArray, offset: Int, length: Int): Int {
                    if (length == 0) return 0
                    if (remaining == 0L || cancelled()) return -1
                    val count = minOf(length.toLong(), remaining).toInt()
                    return super.read(target, offset, count).also { if (it > 0) remaining -= it }
                }
            }
            return openMp3(audio)
        } catch (failure: Throwable) {
            try {
                channel.close()
            } catch (closeFailure: IOException) {
                failure.addSuppressed(closeFailure)
            }
            throw failure
        }
    }

    private fun mp3Start(file: RandomAccessFile): Long {
        file.seek(0)
        val start = id3Length(file)
        if (start + 4 > file.length()) invalidMp3()
        file.seek(start)
        if (!isMp3Frame(file.readInt())) invalidMp3()
        return start
    }

    /** Reads only the leading header. Includes the v2.4 footer in the skip, never allocates the tag. */
    internal fun id3Length(input: DataInput): Long {
        val signature = input.readInt()
        if (signature ushr 8 != 0x494433) return 0L
        val version = signature and 0xff
        if (version !in 2..4 || input.readUnsignedByte() == 0xff) invalidMp3()
        val flags = input.readUnsignedByte()
        if (flags and (0xff ushr version) != 0) invalidMp3()
        var tagSize = 0
        repeat(4) {
            val part = input.readUnsignedByte()
            if (part >= 128) invalidMp3()
            tagSize = (tagSize shl 7) or part
        }
        return 10L + tagSize + if (version == 4 && flags and 0x10 != 0) 10 else 0
    }

    private fun writePcm(pcm: AudioInputStream, output: Path) {
        var bytes = 0
        val limited = object : AudioInputStream(pcm, pcmFormat, AudioSystem.NOT_SPECIFIED.toLong()) {
            override fun read(target: ByteArray, offset: Int, length: Int): Int {
                val count = super.read(target, offset, length)
                if (count > 0) {
                    bytes += count
                    if (bytes > MAX_PCM_BYTES) tooLong()
                }
                return count
            }
        }
        AudioSystem.write(limited, AudioFileFormat.Type.WAVE, output.toFile())
        if (bytes == 0) throw RadioImportException("В аудиофайле нет сэмплов.")
    }

    private fun RandomAccessFile.readUnsignedIntLE(): Long = Integer.toUnsignedLong(Integer.reverseBytes(readInt()))

    internal fun isMp3Frame(header: Int): Boolean = header ushr 21 == 0x7ff &&
        (header ushr 19 and 3) != 1 && (header ushr 17 and 3) == 1 &&
        (header ushr 12 and 15) in 1..14 && (header ushr 10 and 3) != 3

    private fun invalidWave(): Nothing = throw RadioImportException("WAV повреждён или обрезан.")
    private fun invalidMp3(): Nothing = throw RadioImportException("MP3 повреждён или пуст.")
    private fun tooLong(): Nothing = throw RadioImportException("Трек длиннее 10 минут.")

    private class Mp3PcmInput(private val bitstream: Bitstream, first: Header) : InputStream() {
        private val decoder = Decoder()
        private val buffer = ByteBuffer.allocate(Obuffer.OBUFFERSIZE * Short.SIZE_BYTES).order(LITTLE_ENDIAN).apply { limit(0) }
        private var firstFrame: Header? = first
        val format = AudioFormat(first.frequency().toFloat(), Short.SIZE_BITS, channelCount(first), true, false)

        fun hasSamples(): Boolean {
            while (!buffer.hasRemaining()) {
                val frame = firstFrame ?: bitstream.readFrame() ?: return false
                firstFrame = null
                try {
                    if (frame.layer() != 3 || frame.frequency().toFloat() != format.sampleRate || channelCount(frame) != format.channels) {
                        invalidMp3()
                    }
                    val decoded = decoder.decodeFrame(frame, bitstream) as SampleBuffer
                    buffer.clear()
                    for (index in 0 until decoded.bufferLength) buffer.putShort(decoded.buffer[index])
                    buffer.flip()
                } finally {
                    bitstream.closeFrame()
                }
            }
            return true
        }

        override fun read(): Int = if (hasSamples()) buffer.get().toInt() and 0xff else -1

        override fun read(target: ByteArray, offset: Int, length: Int): Int {
            if (length == 0) return 0
            if (!hasSamples()) return -1
            val count = minOf(length, buffer.remaining())
            buffer.get(target, offset, count)
            return count
        }

        override fun close() = bitstream.close()

        private fun channelCount(frame: Header): Int = if (frame.mode() == Header.SINGLE_CHANNEL) 1 else 2
    }
}
