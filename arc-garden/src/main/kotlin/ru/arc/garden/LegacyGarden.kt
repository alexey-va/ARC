package ru.arc.garden

import io.airlift.compress.zstd.ZstdCompressor
import io.airlift.compress.zstd.ZstdDecompressor
import net.kyori.adventure.nbt.BinaryTag
import net.kyori.adventure.nbt.BinaryTagIO
import net.kyori.adventure.nbt.CompoundBinaryTag
import net.kyori.adventure.nbt.IntArrayBinaryTag
import net.kyori.adventure.nbt.IntBinaryTag
import net.kyori.adventure.nbt.ListBinaryTag
import net.kyori.adventure.nbt.StringBinaryTag
import java.io.DataInput
import java.io.DataInputStream
import java.io.File
import java.io.IOException
import java.io.InterruptedIOException
import java.io.RandomAccessFile
import java.nio.channels.ClosedByInterruptException
import java.nio.file.Files

/**
 * Read-only import from the world's old .mcc files. Both operations block; use a worker or startup.
 * A missing record is empty. A malformed record must never be acknowledged with an empty PDC.
 */
internal object LegacyGarden {
    private val regionName = Regex("""r\.(-?\d+)\.(-?\d+)\.mcc""")
    private const val CHUNK_HEADER = 9
    // The Zstandard decoder supports an 8 MiB window. Bound allocations before trusting disk lengths.
    private const val MAX_CHUNK_BYTES = 8 * 1024 * 1024
    private data class Entry(val offset: Long, val length: Int)

    fun chunks(folder: File): Set<Pair<Int, Int>> = scan(folder) { _, _, cause -> throw cause }

    /** A failed region contributes no partial index. The caller must fence its 32×32 chunks separately. */
    fun chunks(folder: File, onBadRegion: (Int, Int) -> Unit): Set<Pair<Int, Int>> =
        scan(folder) { x, z, _ -> onBadRegion(x, z) }

    private fun scan(folder: File, onBadRegion: (Int, Int, Exception) -> Unit): Set<Pair<Int, Int>> {
        val directory = folder.resolve("customcrops").toPath()
        if (Files.notExists(directory)) return emptySet()
        val chunks = mutableSetOf<Pair<Int, Int>>()
        Files.newDirectoryStream(directory, "r.*.mcc").use { files ->
            for (file in files) {
                val (x, z) = regionName.matchEntire(file.fileName.toString())?.destructured ?: continue
                val rx = x.toIntOrNull() ?: continue
                val rz = z.toIntOrNull() ?: continue
                try {
                    chunks += RandomAccessFile(file.toFile(), "r").use { it.index(rx, rz).keys }
                } catch (e: IOException) {
                    if (e is InterruptedIOException || e is ClosedByInterruptException) throw e
                    onBadRegion(rx, rz, e)
                } catch (e: IllegalArgumentException) {
                    onBadRegion(rx, rz, e)
                }
            }
        }
        return chunks
    }

    fun read(folder: File, chunkX: Int, chunkZ: Int): GardenChunk = find(folder, chunkX, chunkZ) ?: GardenChunk()

    /** A previously indexed entry may be empty, but its disappearance is a failed import. */
    fun readIndexed(folder: File, chunkX: Int, chunkZ: Int): GardenChunk =
        checkNotNull(find(folder, chunkX, chunkZ)) { "Legacy garden record disappeared" }

    private fun find(folder: File, chunkX: Int, chunkZ: Int): GardenChunk? {
        val rx = chunkX shr 5
        val rz = chunkZ shr 5
        val file = folder.resolve("customcrops/r.$rx.$rz.mcc")
        if (Files.notExists(file.toPath())) return null
        return RandomAccessFile(file, "r").use { input ->
            val entry = input.index(rx, rz)[chunkX to chunkZ] ?: return null
            input.seek(entry.offset)
            val version = input.readUnsignedByte()
            require(version in 1..2) { "Unsupported legacy chunk version" }
            val compressedSize = input.readInt()
            val size = input.readInt()
            require(size in 32..MAX_CHUNK_BYTES && compressedSize == entry.length - CHUNK_HEADER &&
                compressedSize in 1..ZstdCompressor().maxCompressedLength(size)) { "Invalid legacy chunk size" }
            val compressed = ByteArray(compressedSize).also(input::readFully)
            require(ZstdDecompressor.getDecompressedSize(compressed, 0, compressedSize) == size.toLong()) {
                "Inconsistent legacy frame size"
            }
            val raw = ByteArray(size)
            require(ZstdDecompressor().decompress(compressed, 0, compressedSize, raw, 0, size) == size)
            DataInputStream(raw.inputStream()).decode(chunkX, chunkZ, version)
        }
    }

    // Index entries and compressed payloads alternate. Seek over the latter without loading them.
    private fun RandomAccessFile.index(rx: Int, rz: Int): Map<Pair<Int, Int>, Entry> {
        require(readUnsignedByte() == 1 && readInt() == rx && readInt() == rz) { "Invalid legacy region header" }
        val count = readInt()
        require(count in 0..1024) { "Invalid legacy region count" }
        val end = length()
        val entries = mutableMapOf<Pair<Int, Int>, Entry>()
        repeat(count) {
            val x = readInt()
            val z = readInt()
            val length = readInt()
            require(x shr 5 == rx && z shr 5 == rz) { "Legacy chunk outside region" }
            require(length > CHUNK_HEADER && length <= end - filePointer) { "Truncated legacy chunk" }
            require(entries.put(x to z, Entry(filePointer, length)) == null) { "Duplicate legacy chunk" }
            seek(filePointer + length)
        }
        require(filePointer == end) { "Trailing legacy region bytes" }
        return entries
    }

    private fun DataInputStream.decode(x: Int, z: Int, version: Int): GardenChunk {
        require(readInt() == x && readInt() == z) { "Legacy chunk coordinate mismatch" }
        // The old timer resets negative counters to zero and rolls an overdue cycle on its next second.
        val elapsed = readInt().coerceIn(0, GROWTH_SECONDS.toInt() - 1)
        skipNBytes(8) // Last unload time. The old profile did not grow plants while unloaded.
        skipNBytes(count(8) * 8L) // Queued ticks: time and position
        skipNBytes(count(4) * 4L) // Already ticked positions
        val result = GardenChunk(elapsedSeconds = elapsed)
        val sections = mutableSetOf<Int>()
        repeat(count(12)) {
            val section = readInt()
            require(sections.add(section)) { "Duplicate legacy section" }
            val seen = mutableSetOf<Int>()
            sized {
                repeat(count(4)) {
                    // Adventure charges two bytes per UTF-16 code unit. The on-disk length is checked separately.
                    val group = sized { length -> BinaryTagIO.reader(length * 2L).read(this as DataInput) }
                    val type = group.getString("type").let { if (version == 1) "customcrops:${it.lowercase()}" else it }
                    val data = requireNotNull(group.tag<CompoundBinaryTag>("data"))
                    val positions = requireNotNull(group.tag<IntArrayBinaryTag>("pos"))
                    require(positions.size() in 1..4096) { "Invalid legacy position count" }
                    for (packed in positions.value()) {
                        val y = packed shl 8 shr 8 // Signed 24-bit Y, with local X and Z in the high nibbles.
                        require(y shr 4 == section && seen.add(packed)) { "Invalid or duplicate legacy position" }
                        val pos = GardenPos(x * 16 + (packed ushr 28), y, z * 16 + (packed ushr 24 and 15))
                        result.add(pos, type, data)
                        require(result.beds.size <= BED_LIMIT && result.sprinklers.size <= SPRINKLER_LIMIT) {
                            "Legacy chunk exceeds garden storage limits"
                        }
                    }
                }
            }
        }
        require(available() == 0) { "Trailing legacy chunk bytes" }
        require(result.sprinklers.keys.none { it in result.beds }) { "Legacy sprinkler overlaps bed" }
        return result
    }

    private fun GardenChunk.add(pos: GardenPos, type: String, data: CompoundBinaryTag) {
        val id = data.getString("key").removePrefix("customcrops:")
        when (type) {
            "customcrops:pot" -> {
                require(id == "default") { "Unsupported legacy bed" }
                val fertilizers = data.tag<ListBinaryTag>("fertilizers")
                require(fertilizers == null || fertilizers.size() <= 1) { "Multiple legacy fertilizers" }
                val fertilizer = fertilizers?.firstOrNull()?.let { it as? CompoundBinaryTag ?: error("Invalid fertilizer") }
                val key = fertilizer?.getString("id")?.removePrefix("customcrops:")
                val uses = if (key == null) 0 else {
                    val max = requireNotNull(GardenRules.fertilizers[key]) { "Unknown legacy fertilizer" }.times
                    fertilizer.number("times", 1..max)
                }
                // Crops and beds are separate records and may arrive in either order or in different sections.
                beds[pos] = GardenBed(
                    data.number("water", 0..GardenRules.MAX_WATER), key, uses, beds[pos]?.plant, data.number("tick", 0..2),
                )
            }
            "customcrops:crop" -> {
                val crop = requireNotNull(GardenRules.crops[id]) { "Unknown legacy crop" }
                val soil = GardenPos(pos.x, pos.y - 1, pos.z)
                val point = data.tag<IntBinaryTag>("point")?.value() ?: 0
                require(crop.valid(point)) { "Invalid legacy growth point" }
                beds.getOrPut(soil) { GardenBed() }.plant = GardenPlant(
                    id, point, data.tag<StringBinaryTag>("arcgarden:variety")?.value(),
                    data.tag<StringBinaryTag>("arcgarden:pollinated")?.value(),
                )
            }
            "customcrops:sprinkler" -> {
                require(id in SPRINKLER_IDS) { "Unknown legacy sprinkler" }
                sprinklers[pos] = GardenSprinkler(id, data.number("water", 0..4), data.number("tick", 0..1))
            }
            else -> error("Unsupported legacy block type")
        }
    }

    private inline fun <reified T : BinaryTag> CompoundBinaryTag.tag(name: String): T? {
        val tag = get(name) ?: return null
        require(tag is T) { "Invalid legacy field type for $name" }
        return tag
    }

    private fun CompoundBinaryTag.number(name: String, range: IntRange): Int {
        val value = tag<IntBinaryTag>(name)?.value() ?: 0
        require(value in range) { "Invalid legacy value for $name" }
        return value
    }

    private fun DataInputStream.count(width: Int): Int =
        readInt().also { require(it in 0..available() / width) { "Invalid legacy count" } }

    private inline fun <T> DataInputStream.sized(read: (Int) -> T): T {
        val size = readInt()
        require(size in 1..available()) { "Invalid legacy record size" }
        val end = available() - size
        val result = read(size)
        require(available() == end) { "Inconsistent legacy record size" }
        return result
    }
}
