package ru.arc.radio

import java.util.UUID

internal sealed interface RadioScope {
    data object Network : RadioScope
    data class Server(val id: String) : RadioScope
    data class World(val id: UUID, val name: String) : RadioScope
    data class Radius(val dj: UUID, val blocks: Int) : RadioScope

    fun networkRoute(localServer: String?): Boolean = this == Network || this is Server && id != localServer

    fun localAudience(localServer: String?, players: List<RadioListener>): Set<UUID> = when (this) {
        Network -> players.mapTo(linkedSetOf(), RadioListener::id)
        is Server -> if (id == localServer) players.mapTo(linkedSetOf(), RadioListener::id) else emptySet()
        is World -> players.filter { it.world == id }.mapTo(linkedSetOf(), RadioListener::id)
        is Radius -> {
            val center = players.firstOrNull { it.id == dj }
            if (center == null) emptySet() else players.filter { player ->
                val dx = player.x - center.x
                val dy = player.y - center.y
                val dz = player.z - center.z
                player.world == center.world && dx * dx + dy * dy + dz * dz <= blocks.toDouble() * blocks
            }.mapTo(linkedSetOf(), RadioListener::id)
        }
    }

    fun description(): String = when (this) {
        Network -> "вся сеть"
        is Server -> "сервер $id"
        is World -> "мир $name"
        is Radius -> "радиус $blocks бл. вокруг ведущего"
    }
}

internal data class RadioListener(val id: UUID, val world: UUID, val x: Double, val y: Double, val z: Double)
