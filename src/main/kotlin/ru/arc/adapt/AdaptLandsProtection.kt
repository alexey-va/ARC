package ru.arc.adapt

import art.arcane.adapt.Adapt
import art.arcane.adapt.api.adaptation.Adaptation
import art.arcane.adapt.api.protection.Protector
import me.angeschossen.lands.api.LandsIntegration
import me.angeschossen.lands.api.flags.type.Flags
import me.angeschossen.lands.api.flags.type.RoleFlag
import org.bukkit.Bukkit
import org.bukkit.Location
import org.bukkit.Material
import org.bukkit.entity.Enemy
import org.bukkit.entity.Entity
import org.bukkit.entity.Player
import org.bukkit.plugin.Plugin
import org.bukkit.plugin.java.JavaPlugin
import ru.arc.paper.protection.PaperBlockProtection
import ru.arc.pvp.LandsPvpFlag
import java.util.logging.Level

/** Install alongside Adapt's own protectors, including WorldGuard. */
internal fun bindAdaptLandsProtection(owner: JavaPlugin, adapt: Plugin, lands: Plugin?): AutoCloseable? {
    if (lands == null || !adapt.isEnabled) return null
    val registry = checkNotNull((adapt as Adapt).protectorRegistry)
    val guard = AdaptLandsProtection(owner, adapt, lands) { LandsIntegration.of(owner) }
    registry.registerProtector(guard)
    check(guard in registry.defaultProtectors) { "Adapt failed to enable Lands protection" }
    return AutoCloseable {
        registry.unregisterProtector(guard)
        if (adapt.isEnabled && adapt.protectorRegistry === registry) {
            // Adapt 2.2.7 caches by protector names. Refresh while Lands is absent so
            // an ARC-only reload cannot reuse a guard from the old class loader.
            adapt.adaptServer?.skillRegistry?.allSkills?.forEach { skill ->
                skill.adaptations.forEach { it.protectors }
            }
        }
    }
}

/** Resolve only loaded targets on the server thread. A broken or stopped provider vetoes the effect. */
internal class AdaptLandsProtection(
    private val owner: Plugin,
    private val adapt: Plugin,
    private val lands: Plugin,
    resolve: () -> LandsIntegration,
) : Protector {
    private val integration by lazy(LazyThreadSafetyMode.NONE, resolve)
    private var closed = false
    private var warned = false

    override fun getName() = "Lands"
    override fun isEnabledByDefault() = true
    override fun unregister() { closed = true }

    override fun checkRegion(player: Player?, at: Location?, adaptation: Adaptation<*>?) =
        allows(player, at, Action.ENTER)

    override fun canBlockBreak(player: Player?, at: Location?, adaptation: Adaptation<*>?) =
        allows(player, at, Action.BREAK)

    override fun canBlockPlace(player: Player?, at: Location?, adaptation: Adaptation<*>?) =
        allows(player, at, Action.PLACE)

    override fun canInteract(player: Player?, at: Location?, adaptation: Adaptation<*>?) =
        allows(player, at, Action.INTERACT)

    override fun canAccessChest(player: Player?, at: Location?, adaptation: Adaptation<*>?) =
        allows(player, at, Action.CONTAINER)

    override fun canPVP(player: Player?, at: Location?, adaptation: Adaptation<*>?) =
        allows(player, at, Action.PVP)

    override fun canPVE(player: Player?, at: Location?, adaptation: Adaptation<*>?) =
        allows(player, at, Action.PVE)

    override fun canPVE(player: Player?, victim: Entity?, adaptation: Adaptation<*>?) =
        allows(player, null, if (victim is Player) Action.PVP else Action.PVE, victim)

    private enum class Action { ENTER, BREAK, PLACE, INTERACT, CONTAINER, PVP, PVE }

    private fun allows(player: Player?, target: Location?, action: Action, victim: Entity? = null): Boolean {
        try {
            if (!Bukkit.isPrimaryThread() || closed || !owner.isEnabled || !adapt.isEnabled ||
                !lands.isEnabled || player?.isOnline != true || victim?.isValid == false) return false
            val at = victim?.location ?: target ?: return false
            val world = at.world ?: return false
            if (world !== player.world || !at.x.isFinite() || !at.y.isFinite() || !at.z.isFinite() ||
                !world.isChunkLoaded(at.blockX shr 4, at.blockZ shr 4) || !world.worldBorder.isInside(at)) return false
            if (action == Action.BREAK || action == Action.PLACE || action == Action.INTERACT || action == Action.CONTAINER) {
                if (at.blockY !in world.minHeight until world.maxHeight ||
                    PaperBlockProtection.isProtected(world.uid, at.blockX, at.blockY, at.blockZ)) return false
            }
            if (action == Action.PVP && !world.getPVP()) return false
            val claims = integration.getWorld(world) ?: return true // Lands does not manage this world.
            val actor = integration.getLandPlayer(player.uniqueId) ?: return false
            val canEnter = claims.getArea(at.blockX, at.blockY, at.blockZ)?.canEnter(actor, false)
                ?: claims.hasWildernessRoleFlag(actor, at, Flags.LAND_ENTER, false)
            if (!canEnter) return false
            fun has(flag: RoleFlag, material: Material? = null) = claims.hasRoleFlag(actor, at, flag, material, false)
            return when (action) {
                Action.ENTER -> true
                Action.BREAK -> has(Flags.BLOCK_BREAK, at.block.type)
                Action.PLACE -> has(Flags.BLOCK_PLACE, player.inventory.itemInMainHand.type)
                Action.CONTAINER -> has(Flags.INTERACT_CONTAINER, at.block.type)
                Action.INTERACT -> {
                    val block = at.block
                    val flag = integration.flagRegistry.getInteract(block, player.inventory.itemInMainHand)
                    has(flag ?: Flags.INTERACT_GENERAL, block.type)
                }
                // Adapt only supplies the impact position. Respect the settlement-wide veto at both ends.
                Action.PVP -> {
                    val origin = player.location
                    !LandsPvpFlag.prohibits(origin) && !LandsPvpFlag.prohibits(at) &&
                        has(Flags.ATTACK_PLAYER) && claims.hasRoleFlag(actor, origin, Flags.ATTACK_PLAYER, null, false)
                }
                Action.PVE -> when (victim) {
                    is Enemy -> has(Flags.ATTACK_MONSTER)
                    null -> has(Flags.ATTACK_ANIMAL) && has(Flags.ATTACK_MONSTER)
                    else -> has(Flags.ATTACK_ANIMAL)
                }
            }
        } catch (failure: Exception) {
            return reject(failure)
        } catch (failure: LinkageError) {
            return reject(failure)
        }
    }

    private fun reject(failure: Throwable): Boolean {
        if (!warned) {
            warned = true
            owner.logger.log(Level.WARNING, "Lands could not authorize an Adapt ability. Denying the effect.", failure)
        }
        return false
    }
}
