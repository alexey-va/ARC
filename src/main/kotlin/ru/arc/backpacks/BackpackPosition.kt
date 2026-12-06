package ru.arc.backpacks

import org.bukkit.entity.Player
import ru.arc.hooks.HookRegistry
import java.util.concurrent.CompletableFuture

internal enum class BackpackPosition(val id: String, val label: String) {
    BACK("back", "На спине"), FRONT("front", "Спереди"), HEAD("head", "На голове"), TRAIL("trail", "На верёвке");

    fun saveFor(player: Player): CompletableFuture<Boolean> =
        HookRegistry.luckPermsHook?.setMeta(player.uniqueId, META_KEY, id)?.thenApply { true }
            ?: CompletableFuture.completedFuture(false)

    companion object {
        const val META_KEY = "arc-backpack-position"

        fun fromStored(value: String?): BackpackPosition = entries.firstOrNull { it.id == value } ?: BACK

        fun forPlayer(player: Player): BackpackPosition =
            fromStored(HookRegistry.luckPermsHook?.getCachedMeta(player.uniqueId, META_KEY))
    }
}
