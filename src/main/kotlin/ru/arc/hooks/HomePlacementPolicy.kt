package ru.arc.hooks

import net.kyori.adventure.text.Component
import net.kyori.adventure.text.format.NamedTextColor

/** Spawn hosts many worlds. Only placing a home there is forbidden, never visiting one elsewhere. */
internal object HomePlacementPolicy {
    fun canPlace(server: String?): Boolean = !server.equals("spawn", ignoreCase = true)

    val denied: Component = Component.text(
        "На спавне нельзя ставить дом. Установите его на сервере выживания.",
        NamedTextColor.RED,
    )
}
