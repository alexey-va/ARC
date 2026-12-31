package ru.arc.garden

import org.bukkit.Location
import org.bukkit.World
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.DataInputStream
import java.io.DataOutputStream

internal const val GROWTH_SECONDS = 180L
internal const val GROWTH_TICKS = GROWTH_SECONDS * 20
internal const val BED_LIMIT = 64
internal const val SPRINKLER_LIMIT = 8
internal fun gardenWorld(world: World) = world.name == "vanilla" || world.name == "world_iris_survival"

internal data class GardenPos(val x: Int, val y: Int, val z: Int) {
    constructor(at: Location) : this(at.blockX, at.blockY, at.blockZ)
    fun at(world: World) = Location(world, x.toDouble(), y.toDouble(), z.toDouble())
}

internal data class GardenPlant(
    val id: String,
    var point: Int = 0,
    var variety: String? = null,
    var pollinated: String? = null,
)

internal data class GardenBed(
    var water: Int = 0,
    var fertilizer: String? = null,
    var uses: Int = 0,
    var plant: GardenPlant? = null,
    var phase: Int = 0,
)

internal data class GardenSprinkler(val id: String, var water: Int = 0, var phase: Int = 0)

internal data class GardenChunk(
    val beds: MutableMap<GardenPos, GardenBed> = mutableMapOf(),
    val sprinklers: MutableMap<GardenPos, GardenSprinkler> = mutableMapOf(),
    var elapsedSeconds: Int = 0,
    var elapsedTicks: Int = 0, // Fraction of a second, retained across short unloads.
) {
    var progressTicks: Int
        get() = elapsedSeconds * 20 + elapsedTicks
        set(value) {
            elapsedSeconds = value / 20
            elapsedTicks = value % 20
        }
}

/** One small, versioned record per occupied chunk. Empty migrated records prevent resurrection. */
internal object GardenCodec {
    private const val VERSION = 2

    fun encode(data: GardenChunk): ByteArray {
        require(data.sprinklers.keys.none { it in data.beds })
        // A whole interval can be due while the owning-thread queue is still waiting for its turn.
        require(data.elapsedSeconds in 0..GROWTH_SECONDS && data.elapsedTicks in 0..19 && data.progressTicks <= GROWTH_TICKS)
        val bytes = ByteArrayOutputStream()
        DataOutputStream(bytes).use { out ->
            fun position(pos: GardenPos) {
                out.writeInt(pos.x)
                out.writeInt(pos.y)
                out.writeInt(pos.z)
            }
            out.writeInt(VERSION)
            out.writeInt(data.beds.size)
            for ((pos, bed) in data.beds) {
                position(pos)
                out.writeInt(bed.water)
                out.writeInt(bed.phase)
                out.writeUTF(bed.fertilizer.orEmpty())
                out.writeInt(bed.uses)
                val plant = bed.plant
                out.writeBoolean(plant != null)
                if (plant != null) {
                    out.writeUTF(plant.id)
                    out.writeInt(plant.point)
                    out.writeUTF(plant.variety.orEmpty())
                    out.writeUTF(plant.pollinated.orEmpty())
                }
            }
            out.writeInt(data.sprinklers.size)
            for ((pos, sprinkler) in data.sprinklers) {
                position(pos)
                out.writeUTF(sprinkler.id)
                out.writeInt(sprinkler.water)
                out.writeInt(sprinkler.phase)
            }
            out.writeInt(data.progressTicks)
        }
        return bytes.toByteArray()
    }

    fun decode(bytes: ByteArray, x: Int, z: Int) = DataInputStream(ByteArrayInputStream(bytes)).use { input ->
        fun position() = GardenPos(input.readInt(), input.readInt(), input.readInt()).also {
            require(it.x shr 4 == x && it.z shr 4 == z)
        }
        fun text() = input.readUTF().ifEmpty { null }
        val version = input.readInt()
        require(version in 1..VERSION)
        val data = GardenChunk()
        repeat(input.readInt().also { require(it in 0..BED_LIMIT) }) {
            val pos = position()
            val water = input.readInt()
            val phase = input.readInt()
            val fertilizer = text()
            val uses = input.readInt()
            require(water in 0..GardenRules.MAX_WATER && phase in 0..2)
            if (fertilizer == null) require(uses == 0)
            else require(uses in 1..GardenRules.fertilizers.getValue(fertilizer).times)
            val plant = if (input.readBoolean()) {
                GardenPlant(input.readUTF(), input.readInt(), text(), text()).also {
                    require(GardenRules.crops.getValue(it.id).valid(it.point))
                    // Preserve unknown cultivar payloads. Interactions reject them without overwriting them.
                }
            } else null
            require(data.beds.put(pos, GardenBed(water, fertilizer, uses, plant, phase)) == null)
        }
        repeat(input.readInt().also { require(it in 0..SPRINKLER_LIMIT) }) {
            val pos = position()
            val sprinkler = GardenSprinkler(input.readUTF(), input.readInt(), input.readInt())
            require(sprinkler.id in SPRINKLER_IDS && sprinkler.water in 0..4 && sprinkler.phase in 0..1)
            require(pos !in data.beds && data.sprinklers.put(pos, sprinkler) == null)
        }
        if (version >= 2) data.progressTicks = input.readInt().also { require(it in 0..GROWTH_TICKS) }
        require(input.read() == -1)
        data
    }
}

internal val SPRINKLER_IDS = setOf("sprinkler_1", "sprinkler_2", "sprinkler_3")
