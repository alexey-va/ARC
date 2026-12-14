package ru.arc.weaving

import org.bukkit.Sound
import org.bukkit.SoundCategory
import org.bukkit.block.Block
import ru.arc.core.LifecycleTaskScope
import ru.arc.core.ScheduledTask
import kotlin.math.pow

/** Each organ plays one short phrase. Keep no player references and tick only while playing. */
internal class CabinetOrgan(private val tasks: LifecycleTaskScope) : AutoCloseable {
    private val songs = mutableMapOf<Block, ScheduledTask>()

    fun toggle(base: Block): Boolean {
        if (stop(base)) return false
        var beat = 0
        val at = base.location.add(.5, 1.8, .5)
        val song = tasks.runTimer(1, 5) {
            if (beat >= melody.size || !base.world.isChunkLoaded(base.x shr 4, base.z shr 4)) {
                stop(base)
                return@runTimer
            }
            val lead = melody[beat]
            val bass = if (beat % 4 == 0) pedals[beat / 4] else null
            for (p in base.world.getNearbyPlayers(at, 12.0)) {
                if (p.location.distanceSquared(at) > 144.0) continue
                if (lead >= 0) p.playSound(at, Sound.BLOCK_NOTE_BLOCK_FLUTE, SoundCategory.RECORDS, .58f, pitches[lead])
                if (bass != null) {
                    p.playSound(at, Sound.BLOCK_NOTE_BLOCK_DIDGERIDOO, SoundCategory.RECORDS, .43f, pitches[bass])
                    p.playSound(at, Sound.BLOCK_NOTE_BLOCK_HARP, SoundCategory.RECORDS, .34f, pitches[bass + 7])
                }
            }
            beat++
        } ?: return false
        songs[base] = song
        return true
    }

    fun stop(base: Block): Boolean {
        val song = songs.remove(base) ?: return false
        song.cancel()
        return true
    }

    override fun close() {
        songs.values.forEach { it.cancel() }
        songs.clear()
    }

    private companion object {
        // Semitones above F#3. A negative step lets the preceding note ring.
        val pitches = FloatArray(25) { 2.0.pow((it - 12) / 12.0).toFloat() }
        val melody = intArrayOf(
            8, 15, 17, 20, 19, -1, 15, 12, 13, 17, 20, 22, 18, -1, 15, 13,
            12, 15, 20, 24, 22, -1, 17, 13, 15, 19, 22, 19, 20, -1, -1, -1,
        )
        val pedals = intArrayOf(8, 3, 10, 6, 8, 1, 3, 8)
    }
}
