package ru.arc.backpacks

import org.bukkit.entity.Player
import ru.arc.hooks.HookRegistry

internal enum class BackpackPosition(val id: String) {
    BACK("back"), FRONT("front"), HEAD("head"), TRAIL("trail");

    companion object {
        const val META_KEY = "arc-backpack-position"

        fun fromStored(value: String?): BackpackPosition = entries.firstOrNull { it.id == value } ?: BACK

        fun forPlayer(player: Player): BackpackPosition =
            fromStored(HookRegistry.luckPermsHook?.getCachedMeta(player.uniqueId, META_KEY))
    }
}
