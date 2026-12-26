package ru.arc.backpacks

import org.bukkit.entity.Player
import java.util.UUID
import java.util.concurrent.CompletableFuture

internal data class WardrobeBackpack(
    val available: Boolean = false,
    val design: BackpackDesign? = null,
    val position: BackpackPosition = BackpackPosition.BACK,
    val designs: List<BackpackDesign> = emptyList(),
    val size: Int = 0,
    internal val identity: UUID? = null,
) {
    fun matchesWorn(kind: BackpackKind?, currentIdentity: UUID?): Boolean =
        available && identity != null && identity == currentIdentity &&
            kind != null && kind.design == design && kind.tier.size == size
}

/** Worn-slot operations for Paper menu actions on the server thread. */
internal object BackpackWardrobe {
    fun snapshot(player: Player): WardrobeBackpack =
        BackpacksModule.wardrobeRuntime?.wardrobeSnapshot(player) ?: WardrobeBackpack()

    fun changeDesign(player: Player, expected: WardrobeBackpack, target: BackpackDesign): Boolean =
        BackpacksModule.wardrobeRuntime?.changeWardrobeDesign(player, expected, target) ?: false

    fun changePosition(player: Player, expected: WardrobeBackpack, target: BackpackPosition): CompletableFuture<Boolean> =
        BackpacksModule.wardrobeRuntime?.changeWardrobePosition(player, expected, target)
            ?: CompletableFuture.completedFuture(false)

    fun refresh(player: Player) {
        BackpacksModule.wardrobeRuntime?.refreshWorn(player)
    }

    /** Called from a dialog action to retain the current flow as the Back target. */
    fun openManagement(player: Player): Boolean = BackpacksModule.wardrobeRuntime?.openManagement(player) ?: false
}

internal fun BackpackItems.redesignWorn(
    current: BackpackSlots,
    design: BackpackDesign,
    expected: WardrobeBackpack?,
    identity: UUID?,
): BackpackSlots? {
    val worn = current.worn ?: return null
    val kind = kind(worn) ?: return null
    if (expected != null && (!expected.matchesWorn(kind, identity) || design !in expected.designs)) return null
    if (design == kind.design) return current
    val updated = create(kind.copy(design = design), contents(worn, kind)) ?: return null
    return current.copy(worn = updated)
}
