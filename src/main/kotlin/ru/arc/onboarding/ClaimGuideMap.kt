package ru.arc.onboarding

import org.bukkit.Chunk
import kotlin.math.PI

internal data class GuideLand(val id: String, val red: Boolean)
internal data class GuideWall(val red: Boolean, val anchor: GuideChunk)
internal data class ClaimGuideMap(
    val walls: Map<GuideEdge, GuideWall>,
    val corners: Map<GuideChunk, GuideWall>,
)

/** The Paper sent-key snapshot is the actual footprint, including holes and a player's lower view distance. */
internal fun claimGuideMap(sent: Set<Long>, lookup: (GuideChunk) -> GuideLand?): ClaimGuideMap {
    val occupied = mutableMapOf<GuideChunk, GuideLand>()
    for (key in sent) {
        // Chunk.getChunkKey stores signed X in the low word and signed Z in the high word.
        val chunk = GuideChunk(key.toInt(), (key shr 32).toInt())
        lookup(chunk)?.let { occupied[chunk] = it }
    }
    val walls = linkedMapOf<GuideEdge, GuideWall>()
    val outside = mutableMapOf<GuideChunk, GuideLand?>()
    for ((chunk, land) in occupied) {
        val x = chunk.x
        val z = chunk.z
        fun side(other: GuideChunk, edge: GuideEdge) {
            // A missing client chunk is not necessarily wilderness. Check Lands without loading it.
            val adjacent = if (Chunk.getChunkKey(other.x, other.z) in sent) occupied[other]
                else outside.getOrPut(other) { lookup(other) }
            if (adjacent?.id == land.id) return
            // A boundary shared with another settlement is drawn once. A restriction wins ties.
            if (land.red || edge !in walls) walls[edge] = GuideWall(land.red || adjacent?.red == true, chunk)
        }
        side(GuideChunk(x, z - 1), GuideEdge(x * 16, z * 16, true))
        side(GuideChunk(x, z + 1), GuideEdge(x * 16, z * 16 + 16, true))
        side(GuideChunk(x - 1, z), GuideEdge(x * 16, z * 16, false))
        side(GuideChunk(x + 1, z), GuideEdge(x * 16 + 16, z * 16, false))
    }
    val corners = linkedMapOf<GuideChunk, GuideWall>()
    for ((edge, wall) in walls) {
        if (!edge.alongX) continue
        for (x in listOf(edge.x, edge.x + 16)) {
            val north = walls[GuideEdge(x, edge.z - 16, false)]
            val south = walls[GuideEdge(x, edge.z, false)]
            if (north == null && south == null) continue
            val point = GuideChunk(x shr 4, edge.z shr 4)
            val color = wall.red || north?.red == true || south?.red == true
            if (color || point !in corners) corners[point] = GuideWall(color, wall.anchor)
        }
    }
    return ClaimGuideMap(walls, corners)
}

internal fun GuideEdge.start() = GuideChunk(x shr 4, z shr 4)
internal fun GuideEdge.end() = GuideChunk((x shr 4) + if (alongX) 1 else 0, (z shr 4) + if (alongX) 0 else 1)

/** A bend faces the quadrant the viewer occupies, even when viewing the wall from inside. */
internal fun GuideChunk.jewelYaw(viewer: GuideChunk): Double =
    (if (viewer.x < x) 1 else -1) * (if (viewer.z < z) 3 else 1) * PI / 4

internal fun GuideEdge.positiveSide(viewer: GuideChunk): Boolean =
    if (alongX) viewer.z >= (z shr 4) else viewer.x >= (x shr 4)
