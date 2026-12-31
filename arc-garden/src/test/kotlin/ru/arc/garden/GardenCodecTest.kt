package ru.arc.garden

import io.kotest.assertions.throwables.shouldThrow
import io.kotest.core.spec.style.StringSpec
import io.kotest.matchers.shouldBe
import java.io.EOFException
import java.nio.ByteBuffer

class GardenCodecTest : StringSpec({
    "negative chunk edges keep all bed, plant and sprinkler fields" {
        val data = GardenChunk(
            beds = mutableMapOf(
                GardenPos(-16, -24, -17) to GardenBed(
                    water = 5, fertilizer = "quality_2", uses = 7, phase = 2,
                    plant = GardenPlant("cherry", 5, "old|Лунная заря", "future|Север"),
                ),
                GardenPos(-1, 64, -32) to GardenBed(),
            ),
            sprinklers = mutableMapOf(GardenPos(-1, 63, -17) to GardenSprinkler("sprinkler_3", 4, 1)),
            elapsedSeconds = 120, elapsedTicks = 19,
        )
        val bytes = GardenCodec.encode(data)
        GardenCodec.decode(bytes, -1, -2) shouldBe data
        shouldThrow<IllegalArgumentException> { GardenCodec.decode(bytes, 0, -2) }
        shouldThrow<IllegalArgumentException> { GardenCodec.decode(bytes, -1, -1) }
    }

    "empty migration markers are valid but unknown versions, truncation and extra bytes are rejected" {
        val marker = GardenCodec.encode(GardenChunk())
        GardenCodec.decode(marker, -1, -1) shouldBe GardenChunk()
        for (version in listOf(-1, 0, 3)) {
            val bytes = marker.copyOf()
            ByteBuffer.wrap(bytes).putInt(version)
            shouldThrow<IllegalArgumentException> { GardenCodec.decode(bytes, -1, -1) }
        }
        shouldThrow<EOFException> { GardenCodec.decode(marker.copyOf(marker.size - 1), -1, -1) }
        shouldThrow<IllegalArgumentException> { GardenCodec.decode(marker + 0, -1, -1) }
    }

    "version one has no trailing timer and resumes at zero while version two bounds its elapsed ticks" {
        val old = GardenChunk(beds = mutableMapOf(GardenPos(-1, 64, -17) to GardenBed(water = 3)))
        // Original v1 layout, independent of the current writer.
        val versionOne = ByteBuffer.allocate(39).apply {
            putInt(1).putInt(1) // Version, bed count.
            putInt(-1).putInt(64).putInt(-17)
            putInt(3).putInt(0).putShort(0).putInt(0).put(0) // Water, phase, empty fertilizer, uses, no plant.
            putInt(0) // No sprinklers.
        }.array()
        GardenCodec.decode(versionOne, -1, -2) shouldBe old
        val bytes = GardenCodec.encode(old.copy(elapsedSeconds = 81, elapsedTicks = 11))
        val timer = ByteBuffer.wrap(bytes)
        timer.getInt(bytes.size - Int.SIZE_BYTES) shouldBe 81 * 20 + 11
        for (invalid in listOf(-1, GROWTH_TICKS.toInt() + 1)) {
            timer.putInt(bytes.size - Int.SIZE_BYTES, invalid)
            shouldThrow<IllegalArgumentException> { GardenCodec.decode(bytes, -1, -2) }
        }
    }

    "a sprinkler cannot occupy a bed position, including in an existing record" {
        val pos = GardenPos(-1, 64, -17)
        val data = GardenChunk(
            beds = mutableMapOf(pos to GardenBed()),
            sprinklers = mutableMapOf(pos.copy(y = 65) to GardenSprinkler("sprinkler_1")),
        )
        val bytes = GardenCodec.encode(data)
        // Header, one empty bed, sprinkler count, sprinkler X, then sprinkler Y.
        ByteBuffer.wrap(bytes).putInt(8 + 27 + 4 + 4, pos.y)
        shouldThrow<IllegalArgumentException> { GardenCodec.decode(bytes, -1, -2) }
        data.sprinklers[pos] = GardenSprinkler("sprinkler_2")
        shouldThrow<IllegalArgumentException> { GardenCodec.encode(data) }
    }
})
