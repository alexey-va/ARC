package ru.arc.helpcenter

import ru.arc.common.ServerLocation

/** Public destinations. Menu actions and shortcuts select a place, never a client-supplied position. */
enum class ServerWarp(
    val id: String,
    x: Double, y: Double, z: Double, yaw: Float,
    world: String = "rc_origin_spawn",
    server: String = "spawn",
) {
    FARM("farm", 201.65, 49.0, 453.46, -45.97f, "sp11"),
    DUNGEONS("dungeons", 308.5, 78.0, 206.5, 180f, "em_adventurers_guild"),
    FORGE("forge", 68.5, 70.0, 63.5, -90f),
    WORKSHOP("workshop", -38.5, 71.0, -73.5, -90f),
    RESTAURANT("restaurant", -55.5, 72.0, 57.5, -90f),
    STABLES("stables", 58.5, 70.0, -131.5, 180f),
    AUCTION("auction", -59.5, 73.0, 0.5, 90f),
    BANK("bank", -56.5, 72.0, 14.5, 90f),
    MUSEUM("museum", -2.5, 72.0, -41.5, 180f),
    GUILD("guild", 55.5, 72.5, 34.5, -90f),
    CASINO("casino", 31.5, 65.0, 44.5, 180f, "rc_atelier_casino"),
    END("end", 0.5, 52.0, 0.5, 0f, world = "world_the_end", server = "survival");

    val destination = ServerLocation(server, world, x, y, z, yaw, 0f)
}
