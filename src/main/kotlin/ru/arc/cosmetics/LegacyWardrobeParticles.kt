package ru.arc.cosmetics

import java.nio.file.Files
import java.nio.file.Path
import java.sql.DriverManager
import java.util.UUID

internal data class WardrobeSceneEffect(
    val world: String, val x: Double, val y: Double, val z: Double,
    val effect: String, val style: String, val note: Int,
)

/** Read once off the server thread. An explicit ARC selection, including "off", always wins. */
internal data class LegacyWardrobeParticles(
    val hidden: Set<UUID> = emptySet(),
    val selected: Map<UUID, String> = emptyMap(),
    val scenes: List<WardrobeSceneEffect> = emptyList(),
    val skippedInvalidUuids: Int = 0,
) {
    companion object {
        // Only complete active selections are portable. Never infer ownership from a database row.
        private val selections = mapOf(
            listOf("splash/fishing") to "arc_angler",
            listOf("portal/teleport") to "arc_wayfarer",
            listOf("snowflake/move") to "arc_frost",
            listOf("firefly/orbit") to "arc_meadow",
            listOf("small_flame/move") to "arc_ember",
            listOf("cherry_leaves/orbit") to "arc_petals",
            listOf("cloud/overhead", "dripping_water/overhead") to "arc_raincloud",
            listOf("dust/orbit", "entity_effect/feet") to "arc_rainbow",
            listOf("dust/halo", "dust/wings") to "arc_angel",
            listOf("dolphin/arrows") to "legacy_dolphin",
            listOf("dragon_breath/arrows") to "legacy_dragon_breath",
            listOf("cloud/death", "dripping_water/overhead") to "legacy_rain",
        )

        fun read(path: Path): LegacyWardrobeParticles {
            if (Files.notExists(path)) return LegacyWardrobeParticles()
            val hidden = mutableSetOf<UUID>()
            val scenes = mutableListOf<WardrobeSceneEffect>()
            val pairs = mutableMapOf<UUID, MutableList<String>>()
            var skippedInvalidUuids = 0
            fun parseOwner(raw: String?): UUID? {
                val uuid = try {
                    raw?.let(UUID::fromString)
                } catch (_: IllegalArgumentException) {
                    null
                }
                if (uuid != null && uuid.toString().equals(raw, ignoreCase = true)) return uuid
                skippedInvalidUuids++
                return null
            }
            DriverManager.getConnection("jdbc:sqlite:${path.toUri()}?mode=ro").use { db ->
                db.createStatement().use { statement ->
                    statement.execute("PRAGMA query_only = ON")
                    statement.executeQuery("SELECT player_uuid FROM playerparticles_settings WHERE particles_hidden <> 0").use {
                        while (it.next()) parseOwner(it.getString(1))?.let(hidden::add)
                    }
                    val fixed = """
                        SELECT f.world, f.xPos, f.yPos, f.zPos, lower(p.effect), lower(p.style), p.note
                        FROM playerparticles_fixed f JOIN playerparticles_particle p ON f.particle_uuid=p.uuid
                        LIMIT 64
                    """.trimIndent()
                    statement.executeQuery(fixed).use {
                        while (it.next()) {
                            val scene = WardrobeSceneEffect(it.getString(1), it.getDouble(2), it.getDouble(3),
                                it.getDouble(4), it.getString(5), it.getString(6), it.getInt(7))
                            if (scene.x.isFinite() && scene.y.isFinite() && scene.z.isFinite()) scenes.add(scene)
                        }
                    }
                    val query = """
                        SELECT g.owner_uuid, lower(p.effect), lower(p.style)
                        FROM playerparticles_group g JOIN playerparticles_particle p ON g.uuid = p.group_uuid
                        WHERE lower(g.name) = 'active'
                    """.trimIndent()
                    statement.executeQuery(query).use {
                        while (it.next()) {
                            val owner = parseOwner(it.getString(1)) ?: continue
                            pairs.getOrPut(owner) { mutableListOf() }.add("${it.getString(2)}/${it.getString(3)}")
                        }
                    }
                }
            }
            return LegacyWardrobeParticles(hidden, pairs.mapNotNull { (id, entries) ->
                selections[entries.sorted()]?.let { id to it }
            }.toMap(), scenes, skippedInvalidUuids)
        }
    }
}
