package ru.arc.garden

import org.bukkit.Location
import org.bukkit.NamespacedKey
import org.bukkit.entity.Player
import org.bukkit.persistence.PersistentDataType
import java.util.UUID
import kotlin.math.roundToInt

internal val brewBatchKey = NamespacedKey("arcgarden", "brew_batch")

internal data class BrewCell(val world: UUID, val pos: GardenPos) {
    constructor(at: Location) : this(requireNotNull(at.world).uid, GardenPos(at))
    fun move(dx: Int, dz: Int) = copy(pos = pos.copy(x = pos.x + dx, z = pos.z + dz))
    val coords get() = "${pos.x} ${pos.y} ${pos.z}"
}

// Each cycle offers one deliberate press. The rest of fermentation and ageing can run unattended.
internal data class BrewBeat(val round: Int, val cursor: Int, val target: IntRange, val pressed: Boolean) {
    val cue get() = !pressed && cursor in target
    val bit get() = 1 shl round
}

private val BrewStation.tempo get() = when (this) {
    BrewStation.KETTLE -> 5_500L
    BrewStation.VAT -> 8_000L
    BrewStation.STILL -> 4_500L
    BrewStation.CASK -> 7_000L
    else -> error("Not a brewing stage")
}
private val BrewStation.beats get() = when (this) {
    BrewStation.KETTLE, BrewStation.STILL -> 3
    else -> 2
}

/** The paid receipt stays with the inventory. The tile is just its current physical reservation. */
internal data class BrewBatch(
    val owner: UUID, val recipe: BrewRecipe, val cell: BrewCell, val start: Long,
    val index: Int = 0, val presses: Int = 0, val hits: Int = 0,
) {
    val station get() = recipe.stages[index]
    val next get() = recipe.stages.getOrNull(index + 1)
    val quality get() = 3 + (7.0 * hits / recipe.stages.sumOf { it.beats }).roundToInt()
    private val duration get() = station.seconds * 1000L
    private fun elapsed(now: Long) = (now - start).coerceAtLeast(0L)
    fun progress(now: Long) = (elapsed(now).toDouble() / duration).coerceAtMost(1.0)
    fun left(now: Long) = ((duration - elapsed(now) + 999L) / 1000L).coerceAtLeast(0L)
    fun stale(now: Long) = elapsed(now) >= 86_400_000L

    fun beat(now: Long): BrewBeat? {
        val time = elapsed(now)
        val tempo = station.tempo
        if (time >= tempo * station.beats) return null
        val round = (time / tempo).toInt()
        val first = 5 + (recipe.ordinal + round * 3 + index) % 4
        return BrewBeat(round, ((time % tempo) * 13 / tempo).toInt(), first..first + 3, presses and (1 shl round) != 0)
    }

    fun tap(now: Long): BrewBatch {
        val beat = beat(now) ?: return this
        if (beat.pressed) return this
        return copy(presses = presses or beat.bit, hits = if (beat.cue) hits + 1 else hits)
    }

    fun advance(destination: BrewCell, type: BrewStation, now: Long): BrewBatch? {
        if (type != next || left(now) != 0L || cell.world != destination.world || cell.pos.y != destination.pos.y) return null
        return copy(cell = destination, index = index + 1, start = now, presses = 0)
    }

    fun note(now: Long): String {
        val time = left(now)
        val step = if (time > 0) "${station.title} · $time с"
        else next?.let { "Дальше · ${it.title}" } ?: "Розлив · Возьмите бутылку"
        return "${recipe.title} · $step"
    }

    fun encode() = listOf("1", owner, recipe.id, cell.world, cell.pos.x, cell.pos.y, cell.pos.z,
        start, index, presses, hits).joinToString("|")

    companion object {
        fun read(raw: String): BrewBatch? {
            if (raw.length > 200) return null
            val f = raw.split('|', limit = 12)
            if (f.size != 11 || f[0] != "1") return null
            val recipe = BrewRecipe.find(f[2]) ?: return null
            val index = f[8].toIntOrNull()?.takeIf { it in recipe.stages.indices } ?: return null
            val owner = runCatching { UUID.fromString(f[1]) }.getOrNull() ?: return null
            val world = runCatching { UUID.fromString(f[3]) }.getOrNull() ?: return null
            val cell = BrewCell(world, GardenPos(f[4].toIntOrNull() ?: return null,
                f[5].toIntOrNull() ?: return null, f[6].toIntOrNull() ?: return null))
            val start = f[7].toLongOrNull()?.takeIf { it > 0 } ?: return null
            val presses = f[9].toIntOrNull()?.takeIf { it in 0 until (1 shl recipe.stages[index].beats) } ?: return null
            val maxHits = recipe.stages.take(index).sumOf { it.beats } + presses.countOneBits()
            val hits = f[10].toIntOrNull()?.takeIf { it in 0..maxHits } ?: return null
            return BrewBatch(owner, recipe, cell, start, index, presses, hits)
        }
    }
}

internal object BrewReceipt {
    fun present(player: Player) = player.persistentDataContainer.has(brewBatchKey)
    fun read(player: Player): BrewBatch? {
        val data = player.persistentDataContainer
        if (!data.has(brewBatchKey, PersistentDataType.STRING)) return null
        return data.get(brewBatchKey, PersistentDataType.STRING)?.let(BrewBatch::read)?.takeIf { it.owner == player.uniqueId }
    }
    fun put(player: Player, batch: BrewBatch?) {
        if (batch == null) player.persistentDataContainer.remove(brewBatchKey)
        else player.persistentDataContainer.set(brewBatchKey, PersistentDataType.STRING, batch.encode())
    }
    fun nearby(player: Player, at: Location): String? {
        val batch = read(player) ?: return null
        if (player.world !== at.world || batch.cell != BrewCell(at) || !GardenAccess.allowed(player, at)) return null
        return batch.note(System.currentTimeMillis())
    }
}
