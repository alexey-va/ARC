package ru.arc.garden

import io.airlift.compress.zstd.ZstdCompressor
import io.kotest.assertions.throwables.shouldThrow
import io.kotest.core.spec.style.FreeSpec
import io.kotest.matchers.shouldBe
import net.kyori.adventure.nbt.BinaryTagIO
import net.kyori.adventure.nbt.CompoundBinaryTag
import net.kyori.adventure.nbt.ListBinaryTag
import java.io.ByteArrayOutputStream
import java.io.DataOutput
import java.io.DataOutputStream
import java.io.File
import java.nio.ByteBuffer
import java.nio.file.Files
import java.util.Base64

class LegacyGardenTest : FreeSpec({
    "a world without a legacy store stays untouched" {
        world { dir ->
            LegacyGarden.chunks(dir) shouldBe emptySet()
            LegacyGarden.read(dir, -1, 0) shouldBe GardenChunk()
            shouldThrow<IllegalStateException> { LegacyGarden.readIndexed(dir, -1, 0) }
            dir.listFiles()!!.size shouldBe 0
        }
    }

    "the original lab region preserves both crops, water, 81 loaded seconds and all source bytes" {
        world { dir ->
            val source = dir.region(0, 0, labRegion)
            source.resolveSibling("r.0.0.mcc.bak").writeBytes(byteArrayOf(0))
            LegacyGarden.chunks(dir) shouldBe setOf(0 to 0)
            LegacyGarden.read(dir, 1, 0) shouldBe GardenChunk()
            shouldThrow<IllegalStateException> { LegacyGarden.readIndexed(dir, 1, 0) }
            val expected = GardenChunk(
                beds = mutableMapOf(
                    GardenPos(0, 80, 0) to GardenBed(3, plant = GardenPlant("blueberry", 8)),
                    GardenPos(1, 80, 0) to GardenBed(3, plant = GardenPlant("strawberry", 5)),
                ),
                elapsedSeconds = 81,
            )
            repeat(2) { LegacyGarden.read(dir, 0, 0) shouldBe expected }
            GardenCodec.decode(GardenCodec.encode(expected), 0, 0) shouldBe expected
            source.readBytes() shouldBe labRegion
        }
    }

    "the first cycle keeps loaded time, with the original reset behavior at the interval boundary" {
        world { dir ->
            val soil = group("pot", "default", 80) { putInt("tick", 2) }
            for ((stored, remaining) in listOf(-1 to 180, 0 to 180, 1 to 179, 60 to 120, 179 to 1, 180 to 1, 240 to 1)) {
                val old = chunk(0, 0, 5 to listOf(soil), loadedSeconds = stored)
                dir.region(0, 0, region(0, 0, Triple(0, 0, old)))
                val loaded = LegacyGarden.readIndexed(dir, 0, 0)
                GROWTH_SECONDS.toInt() - loaded.elapsedSeconds shouldBe remaining
                loaded.beds.values.single().phase shouldBe 2
                GardenCodec.decode(GardenCodec.encode(loaded), 0, 0) shouldBe loaded
            }
        }
    }

    "a damaged region is reported once, contributes no partial index and can be reindexed after repair" {
        world { dir ->
            dir.region(0, 0, labRegion)
            val entry = Triple(-33, 32, chunk(-33, 32))
            val bad = dir.region(-2, 1, region(-2, 1, entry, entry))
            shouldThrow<IllegalArgumentException> { LegacyGarden.chunks(dir) }
            val short = dir.region(1, -1, byteArrayOf(1))
            repeat(2) {
                val failures = mutableListOf<Pair<Int, Int>>()
                LegacyGarden.chunks(dir) { rx, rz -> failures += rx to rz } shouldBe setOf(0 to 0)
                failures.size shouldBe 2
                failures.toSet() shouldBe setOf(-2 to 1, 1 to -1)
                LegacyGarden.readIndexed(dir, 0, 0).beds.size shouldBe 2
            }
            bad.writeBytes(region(-2, 1, entry))
            shouldThrow<java.io.EOFException> { LegacyGarden.chunks(dir) }
            short.writeBytes(region(1, -1, Triple(32, -1, chunk(32, -1))))
            LegacyGarden.chunks(dir) { _, _ -> error("Unexpected region failure") } shouldBe
                setOf(0 to 0, -33 to 32, 32 to -1)
        }
    }

    "negative coordinates, split sections, shared groups, fertilized soil, pollination and sprinkler survive PDC" {
        world { dir ->
            val variety = "1|cherry|blueberry||00000000-0000-0000-0000-000000000001|Test|Лазурная заря"
            val pollen = "1|cherry|cherry|blueberry|00000000-0000-0000-0000-000000000002|Test|Лунная заря"
            val flower = group("crop", "cherry", 0xf3000000.toInt(), 0x23000000) {
                putInt("point", 5).putString("arcgarden:variety", variety).putString("arcgarden:pollinated", pollen)
            }
            val soil = group("pot", "default", 0xf3ffffff.toInt()) {
                putInt("water", 4).putInt("tick", 2).put("fertilizers", fertilizer("speed_grow_2", 7))
            }
            val empty = group("pot", "default", 0x32ffffff) { put("fertilizers", ListBinaryTag.empty()) }
            val sprinkler = group("sprinkler", "customcrops:sprinkler_2", 0x1afffffc) {
                putInt("water", 3).putInt("tick", 1)
            }
            val farm = chunk(-33, -1, 0 to listOf(flower), -1 to listOf(soil, empty, sprinkler))
            dir.region(-2, -1, region(-2, -1, Triple(-34, -2, chunk(-34, -2)), Triple(-33, -1, farm)))
            LegacyGarden.chunks(dir) shouldBe setOf(-34 to -2, -33 to -1)
            LegacyGarden.readIndexed(dir, -34, -2) shouldBe GardenChunk()
            val result = LegacyGarden.readIndexed(dir, -33, -1)
            val cherry = GardenPlant("cherry", 5, variety, pollen)
            result.beds shouldBe mapOf(
                GardenPos(-513, -1, -13) to GardenBed(4, "speed_grow_2", 7, cherry, 2),
                GardenPos(-526, -1, -13) to GardenBed(plant = cherry),
                GardenPos(-525, -1, -14) to GardenBed(),
            )
            result.sprinklers shouldBe mapOf(GardenPos(-527, -4, -6) to GardenSprinkler("sprinkler_2", 3, 1))
            GardenCodec.decode(GardenCodec.encode(result), -33, -1) shouldBe result
            result.beds.getValue(GardenPos(-513, -1, -13)).plant!!.point = 8
            result.beds.getValue(GardenPos(-526, -1, -13)).plant!!.point shouldBe 5
        }
    }

    "version one block names and a golden tomato use the original growth point" {
        world { dir ->
            val old = group("CROP", "tomato", 81, version = 1) { putInt("point", 99) }
            dir.region(0, 0, region(0, 0, Triple(0, 0, chunk(0, 0, 5 to listOf(old), version = 1))))
            val result = LegacyGarden.read(dir, 0, 0)
            result.beds.getValue(GardenPos(0, 80, 0)).plant shouldBe GardenPlant("tomato", 99)
            GardenCodec.decode(GardenCodec.encode(result), 0, 0) shouldBe result
        }
    }

    "crop-only records preserve their stages on a dry bed without inventing fertilizer" {
        world { dir ->
            val groups = listOf(
                group("crop", "cabbage", 81, 0x10000051) { putInt("point", 2) },
                group("crop", "cabbage", 0x20000051) { putInt("point", 3) },
            )
            dir.region(0, 0, region(0, 0, Triple(0, 0, chunk(0, 0, 5 to groups))))
            val loaded = LegacyGarden.readIndexed(dir, 0, 0)
            loaded.beds.size shouldBe 3
            listOf(2, 2, 3).forEachIndexed { x, point ->
                val bed = loaded.beds.getValue(GardenPos(x, 80, 0))
                bed shouldBe GardenBed(plant = GardenPlant("cabbage", point))
                GardenRules.grow(bed) shouldBe point
            }
            GardenCodec.decode(GardenCodec.encode(loaded), 0, 0) shouldBe loaded
        }
    }

    "every configured crop, fertilizer and sprinkler fits the new store without losing charges" {
        world { dir ->
            val expected = GardenChunk()
            val groups = buildList {
                GardenRules.crops.values.zip(GardenRules.fertilizers.values).forEachIndexed { x, (crop, food) ->
                    val slot = x shl 28
                    add(group("pot", "default", slot or 80) { put("fertilizers", fertilizer(food.id, food.times)) })
                    add(group("crop", crop.id, slot or 81) { putInt("point", crop.max) })
                    expected.beds[GardenPos(x, 80, 0)] = GardenBed(0, food.id, food.times, GardenPlant(crop.id, crop.max))
                }
                SPRINKLER_IDS.forEachIndexed { x, id ->
                    add(group("sprinkler", id, (x shl 28) or 0x01000050))
                    expected.sprinklers[GardenPos(x, 80, 1)] = GardenSprinkler(id)
                }
            }
            expected.beds.size shouldBe GardenRules.crops.size
            expected.beds.size shouldBe GardenRules.fertilizers.size
            dir.region(0, 0, region(0, 0, Triple(0, 0, chunk(0, 0, 5 to groups))))
            val loaded = LegacyGarden.readIndexed(dir, 0, 0)
            loaded shouldBe expected
            GardenCodec.decode(GardenCodec.encode(loaded), 0, 0) shouldBe loaded
        }
    }

    "bad headers, conflicting coordinates, truncation and bogus allocation sizes never mean empty" {
        world { dir ->
            val broken = listOf(
                labRegion.copyOf().apply { this[0] = 9 },
                labRegion.copyOf().apply { this[25] = 9 },
                labRegion.copyOf(labRegion.size - 1),
                labRegion + 0.toByte(),
                labRegion.copyOf().apply { ByteBuffer.wrap(this).putInt(9, Int.MAX_VALUE) },
                labRegion.copyOf().apply { ByteBuffer.wrap(this).putInt(21, Int.MAX_VALUE) },
                labRegion.copyOf().apply { ByteBuffer.wrap(this).putInt(30, Int.MAX_VALUE) },
                region(0, 0, Triple(0, 0, chunk(1, 0))),
                region(0, 0, Triple(0, 0, chunk(0, 0)), Triple(0, 0, chunk(0, 0))),
                region(0, 0, Triple(32, 0, chunk(32, 0))),
            )
            for (bytes in broken) {
                val file = dir.region(0, 0, bytes)
                shouldThrow<IllegalArgumentException> { LegacyGarden.read(dir, 0, 0) }
                file.readBytes() shouldBe bytes
            }
        }
    }

    "corruption is isolated to the selected frame and a fresh read recovers" {
        world { dir ->
            val bad = chunk(1, 0).apply { this[9] = 0 }
            val good = labRegion.copyOfRange(25, labRegion.size)
            dir.region(0, 0, region(0, 0, Triple(1, 0, bad), Triple(0, 0, good)))
            LegacyGarden.chunks(dir) shouldBe setOf(0 to 0, 1 to 0)
            repeat(2) {
                shouldThrow<io.airlift.compress.MalformedInputException> { LegacyGarden.read(dir, 1, 0) }
                LegacyGarden.read(dir, 0, 0).beds.size shouldBe 2
            }
            dir.region(0, 0, region(0, 0, Triple(1, 0, chunk(1, 0))))
            LegacyGarden.read(dir, 1, 0) shouldBe GardenChunk()
        }
    }

    "invalid NBT cannot silently erase a plant, its fertilizer or cultivar" {
        world { dir ->
            val invalid = listOf(
                group("crop", "unsupported", 81),
                group("crop", "cherry", 81) { putInt("point", 99) },
                group("crop", "cherry", 81) { putInt("arcgarden:variety", 1) },
                group("crop", "cherry", 81, 81),
                group("pot", "default", 80) { putString("water", "5") },
                group("pot", "default", 80) { put("fertilizers", fertilizer("unknown", 1)) },
                group("pot", "default", 80) { put("fertilizers", fertilizer("quality_1", 29)) },
                group("sprinkler", "sprinkler_4", 80),
                group("sprinkler", "sprinkler_3", 80) { putInt("water", 5) },
                group("pot", "default", 79),
            )
            for (group in invalid) {
                val groups = listOf(group("pot", "default", 0x10000050), group)
                dir.region(0, 0, region(0, 0, Triple(0, 0, chunk(0, 0, 5 to groups))))
                shouldThrow<IllegalArgumentException> { LegacyGarden.read(dir, 0, 0) }
            }
        }
    }
})

// Literal region from the isolated vanilla lab. This chunk has no cultivar or player metadata.
private val labRegion = Base64.getDecoder().decode(
    "AQAAAAAAAAAAAAAAAQAAAAAAAAAAAAAAwAIAAAC3AAABVSi1L/1gVQBtBQCiSR4iYEWcMTAMFGp+wcvlJWLXG2unDDdcwccw" +
        "DAOEDqrxCcXuFP8fNdCyVb51VFtXmtzznMCxMBYUyJskRvAyIBjbWkn5GMrJncnVi3TErXPYyfonjPrAMCOUzQLunBrlF6tl" +
        "I5/oT1jf/qUsChvgP/yJ//ifBiIKWL98FAD+FuzLJNTt3ZXRBvADxuASV0AUZo7FGx4hxIt5QQhESoxLhQ8G3hw2M7R+DlyANg==",
)

private fun world(test: (File) -> Unit) {
    val dir = Files.createTempDirectory("legacy-garden-").toFile()
    try { test(dir) } finally { dir.deleteRecursively() }
}

private fun File.region(x: Int, z: Int, bytes: ByteArray) =
    resolve("customcrops/r.$x.$z.mcc").also { it.parentFile.mkdirs(); it.writeBytes(bytes) }

private fun bytes(write: DataOutputStream.() -> Unit) = ByteArrayOutputStream().also {
    DataOutputStream(it).use(write)
}.toByteArray()

private fun region(x: Int, z: Int, vararg chunks: Triple<Int, Int, ByteArray>) = bytes {
    writeByte(1)
    writeInt(x)
    writeInt(z)
    writeInt(chunks.size)
    for ((cx, cz, chunk) in chunks) {
        writeInt(cx)
        writeInt(cz)
        writeInt(chunk.size)
        write(chunk)
    }
}

private fun chunk(
    x: Int, z: Int, vararg sections: Pair<Int, List<ByteArray>>, version: Int = 2, loadedSeconds: Int = 0,
): ByteArray {
    val raw = bytes {
        writeInt(x)
        writeInt(z)
        writeInt(loadedSeconds)
        writeLong(1L) // Old unload timestamp must not advance the cycle.
        writeInt(0)
        writeInt(0)
        writeInt(sections.size)
        for ((section, groups) in sections) {
            writeInt(section)
            writeInt(4 + groups.sumOf { it.size + 4 })
            writeInt(groups.size)
            for (group in groups) {
                writeInt(group.size)
                write(group)
            }
        }
    }
    val compressor = ZstdCompressor()
    val buffer = ByteArray(compressor.maxCompressedLength(raw.size))
    val size = compressor.compress(raw, 0, raw.size, buffer, 0, buffer.size)
    return bytes {
        writeByte(version)
        writeInt(size)
        writeInt(raw.size)
        write(buffer, 0, size)
    }
}

private fun group(
    type: String, key: String, vararg positions: Int, version: Int = 2, data: CompoundBinaryTag.Builder.() -> Unit = {},
) = bytes {
    val tag = CompoundBinaryTag.builder()
        .putString("type", if (version == 1) type else "customcrops:$type")
        .putIntArray("pos", positions)
        .put("data", CompoundBinaryTag.builder().putString("key", key).apply(data).build())
        .build()
    BinaryTagIO.writer().write(tag, this as DataOutput)
}

private fun fertilizer(id: String, uses: Int) = ListBinaryTag.from(
    listOf(CompoundBinaryTag.builder().putString("id", id).putInt("times", uses).build()),
)
