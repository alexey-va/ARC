package ru.arc.hooks.citizens

import ru.arc.config.Config
import ru.arc.config.ConfigManager
import ru.arc.util.Logging.warn
import java.nio.file.Path
import java.util.UUID

internal data class ArcNpcHologramConfig(
    val enabled: Boolean,
    val followIntervalTicks: Long,
    val reconcileIntervalTicks: Long,
    val teleportDurationTicks: Int,
    val nameOffset: Double,
    val bodyGap: Double,
    val viewRange: Float,
    val scale: Float,
    val lineWidth: Int,
    val backgroundAlpha: Int,
    val speechDurationTicks: Int,
    val nameOffsetByUuid: Map<UUID, Double> = emptyMap(),
    val scaleByUuid: Map<UUID, Double> = emptyMap(),
    val headingScaleByUuid: Map<UUID, Double> = emptyMap(),
    val serviceLabelUuids: Set<UUID> = emptySet(),
) {
    companion object {
        private fun citizensUuid(key: String): UUID? = try {
            UUID.fromString(key).takeIf { it.toString().equals(key, ignoreCase = true) }
        } catch (_: IllegalArgumentException) {
            null
        }

        private fun overrides(source: Config, path: String, range: ClosedFloatingPointRange<Double>) = buildMap {
            for (key in source.keys(path)) {
                val uuid = citizensUuid(key)
                val value = source.doubleOrNull("$path.$key")
                if (uuid == null || value == null || value !in range) {
                    warn("ARC_NPC_HOLOGRAM phase=IGNORED_OVERRIDE path={} key={} expected=Citizens-UUID-and-{}", path, key, range)
                    continue
                }
                put(uuid, value)
            }
        }

        fun load(dataPath: Path): ArcNpcHologramConfig {
            val source: Config = ConfigManager.of(dataPath, "modules/npc-holograms.yml")
            return ArcNpcHologramConfig(
                enabled = source.bool("enabled", true),
                followIntervalTicks = source.integer("follow-interval-ticks", 2).toLong().coerceIn(1L, 20L),
                reconcileIntervalTicks = source.integer("reconcile-interval-ticks", 40).toLong().coerceIn(20L, 1_200L),
                teleportDurationTicks = source.integer("teleport-duration-ticks", 2).coerceIn(0, 59),
                nameOffset = source.real("layout.name-offset", 0.20).coerceIn(0.0, 2.0),
                bodyGap = source.real("layout.body-gap", 0.26).coerceIn(0.05, 2.0),
                viewRange = source.real("display.view-range", 1.0).toFloat().coerceIn(0.25f, 4.0f),
                scale = source.real("display.scale", 0.92).toFloat().coerceIn(0.25f, 2.0f),
                lineWidth = source.integer("display.line-width", 230).coerceIn(40, 1_024),
                backgroundAlpha = source.integer("display.background-alpha", 112).coerceIn(0, 255),
                speechDurationTicks = source.integer("speech.duration-ticks", 100).coerceIn(20, 600),
                nameOffsetByUuid = overrides(source, "layout.name-offset-by-uuid", 0.0..2.0),
                scaleByUuid = overrides(source, "display.scale-by-uuid", 0.25..2.0),
                headingScaleByUuid = overrides(source, "display.heading-scale-by-uuid", 0.25..2.0),
                serviceLabelUuids = source.stringList("layout.service-label-uuids").mapNotNullTo(mutableSetOf()) { key ->
                    val uuid = citizensUuid(key)
                    if (uuid == null) warn("ARC_NPC_HOLOGRAM phase=IGNORED_OVERRIDE path=layout.service-label-uuids key={} expected=Citizens-UUID", key)
                    uuid
                },
            )
        }
    }
}
