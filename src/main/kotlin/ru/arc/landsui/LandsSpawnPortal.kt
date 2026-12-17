package ru.arc.landsui

import net.kyori.adventure.text.minimessage.MiniMessage
import org.bukkit.entity.Player
import ru.arc.Portal
import ru.arc.PortalData
import java.util.UUID

/** A personal ARC gate. Only a physical entry in the original session can start the native command. */
internal fun openLandsSpawnPortal(
    owner: Player,
    settings: LandsUiSettings,
    isActive: () -> Boolean,
    enter: (Player) -> LandsUiChangeResult,
    place: (UUID, PortalData) -> Boolean = { id, data -> Portal(id, data).isOpen },
): LandsUiChangeResult {
    if (!isActive() || !owner.isOnline) return LandsUiChangeResult.REJECTED
    val world = owner.world
    fun feedback(key: String) = owner.sendMessage(MiniMessage.miniMessage().deserialize(settings.text(key)))
    val portal = PortalData(requireEntry = true, ownerAction = entry@{ player ->
        if (player !== owner || !isActive() || !owner.isOnline || owner.world != world) return@entry
        when (enter(owner)) {
            LandsUiChangeResult.DISPATCHED -> Unit
            LandsUiChangeResult.DENIED -> feedback("management-denied")
            LandsUiChangeResult.NOT_FOUND, LandsUiChangeResult.STALE -> feedback("spawn-unavailable")
            else -> feedback("action-failed")
        }
    })
    if (!place(owner.uniqueId, portal)) feedback("spawn-no-space")
    return LandsUiChangeResult.DISPATCHED
}
