package ru.arc.enchanting

import me.angeschossen.lands.api.LandsIntegration
import me.angeschossen.lands.api.flags.type.Flags
import org.bukkit.Bukkit
import org.bukkit.Location
import org.bukkit.entity.Player
import org.bukkit.plugin.Plugin
import org.bukkit.plugin.java.JavaPlugin
import java.lang.reflect.Proxy
import java.util.concurrent.atomic.AtomicBoolean
import java.util.logging.Level

/**
 * AE 9.24.15 and 9.25.1 still call the removed LandWorld.hasFlag(Player, ...) on block effects.
 * The public ProtectionHandler.register API replaces one check by name. Leave other
 * providers in place and restore AE's stateless check when this module stops.
 */
internal fun bindAdvancedLandsProtection(owner: JavaPlugin, ae: Plugin, lands: Plugin?): AutoCloseable? {
    if (lands?.description?.version != "9.4.0" || !isVerifiedAdvancedEnchantments(ae.description.version)) return null
    val loader = ae.javaClass.classLoader
    fun type(path: String) = Class.forName("net.advancedplugins.ae.impl.$path", false, loader)
    val check = type("utils.protection.ProtectionType")
    val original = type("utils.protection.external.LandsCheck").asSubclass(check).getConstructor().newInstance()
    check(check.getMethod("getName").invoke(original) == "Lands")
    val effects = type("effects.effects.EffectsHandler")
    val registry = checkNotNull(effects.getMethod("getProtection").invoke(null))
    val register = registry.javaClass.getMethod("register", JavaPlugin::class.java, check)
    // Resolve only after the enabled check on the primary thread. A failed Lands
    // startup must neither break the shop guards nor let a block effect through.
    val integration by lazy(LazyThreadSafetyMode.NONE) { LandsIntegration.of(owner) }
    val warned = AtomicBoolean()
    fun reject(cause: Throwable): Boolean {
        if (warned.compareAndSet(false, true)) {
            owner.logger.log(Level.WARNING, "Lands could not authorize an AE block effect. Denying the effect.", cause)
        }
        return false
    }
    val bridge = Proxy.newProxyInstance(loader, arrayOf(check)) { proxy, method, args ->
        when (method.name) {
            "getName" -> "Lands"
            "equals" -> proxy === args?.firstOrNull()
            "hashCode" -> System.identityHashCode(proxy)
            "toString" -> "ARC Lands protection for AdvancedEnchantments"
            "canBreak" -> try {
                Bukkit.isPrimaryThread() && lands.isEnabled && ae.isEnabled &&
                    advancedEffectCanBreak(integration, args[0] as Player, args[1] as Location)
            } catch (failure: Exception) {
                reject(failure)
            } catch (failure: LinkageError) {
                reject(failure)
            }
            // AE's own PvP and area queries use API methods supported in both Lands releases.
            "canAttack" -> if (lands.isEnabled) method.invoke(original, *args) else false
            "isProtected" -> if (lands.isEnabled) method.invoke(original, *args) else true
            else -> error("Unexpected AE protection method: $method")
        }
    }
    register.invoke(registry, owner, bridge)
    return AutoCloseable {
        if (ae.isEnabled && effects.getMethod("getProtection").invoke(null) === registry) {
            register.invoke(registry, owner, original)
        }
    }
}

internal fun advancedEffectCanBreak(integration: LandsIntegration, player: Player, at: Location): Boolean {
    val world = at.world ?: return false
    if (world !== player.world || !world.isChunkLoaded(at.blockX shr 4, at.blockZ shr 4)) return false
    val claims = integration.getWorld(world) ?: return true
    val actor = integration.getLandPlayer(player.uniqueId) ?: return false
    return claims.hasRoleFlag(actor, at, Flags.BLOCK_BREAK, player.inventory.itemInMainHand.type, false)
}
