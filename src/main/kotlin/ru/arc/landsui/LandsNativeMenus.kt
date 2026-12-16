package ru.arc.landsui

import me.angeschossen.lands.api.land.Area
import me.angeschossen.lands.api.land.Land
import me.angeschossen.lands.api.player.LandPlayer
import org.bukkit.plugin.Plugin
import ru.arc.util.Logging.warn
import java.util.concurrent.CompletableFuture

/**
 * Lands 8.9.6 (b0057ed700bda1ed190beb4b7d8e38ead8f2c4221999d8021f1445947ad273ca).
 * The menu command reads the player's edit land and has no roles destination.
 * Bind only the same public GUI constructors and open method used by Lands.
 * Its own create prompt, role limit, validation and writes stay inside Lands.
 */
internal class LandsNativeMenus(
    private val show: (LandPlayer, Land, Area, Boolean) -> CompletableFuture<*>,
) {
    fun open(player: LandPlayer, land: Land, area: Area, roles: Boolean): Boolean = try {
        val result = show(player, land, area, roles)
        result.whenComplete { _, failure ->
            if (failure != null) warn("Failed to open Lands menu: {}", failure.message, failure)
        }
        !result.isCompletedExceptionally
    } catch (failure: Exception) {
        warn("Failed to open Lands menu: {}", failure.message, failure)
        false
    } catch (failure: LinkageError) {
        warn("Incompatible Lands menu: {}", failure.message, failure)
        false
    }

    companion object {
        fun bind(plugin: Plugin): LandsNativeMenus? = try {
            bind(plugin.javaClass.classLoader, plugin.description.version)
        } catch (failure: Exception) {
            warn("Contextual Lands menus disabled: {}", failure.message, failure)
            null
        } catch (failure: LinkageError) {
            warn("Contextual Lands menus disabled: {}", failure.message, failure)
            null
        }

        internal fun bind(loader: ClassLoader, version: String): LandsNativeMenus {
            require(version == "8.9.6") { "Unsupported Lands menu version: $version" }
            fun type(name: String) = Class.forName("me.angeschossen.lands.$name", false, loader)
            val viewer = type("framework.rndpt.Dgduf")
            val land = type("Dgduf.RLHXh.ztTjN.RLHXh.RLHXh")
            val area = type("Dgduf.RLHXh.ztTjN.RLHXh.RLHXh.RLHXh")
            val menu = type("framework.SknVT.pdjAO.Dgduf")
            check(Land::class.java.isAssignableFrom(land) && Area::class.java.isAssignableFrom(area))
            val open = menu.getMethod("ocaDd")
            check(open.returnType == CompletableFuture::class.java)
            fun screen(name: String, target: Class<*>) = type("ztTjN.RLHXh.$name")
                .asSubclass(menu).getConstructor(viewer, viewer, target)
            val landMenu = screen("HXvGq.UhzX.RLHXh", land)
            val areaMenu = screen("HXvGq.HXvGq.RLHXh", area)
            val roleMenu = screen("RLHXh.JHesM.RLHXh", area)
            return LandsNativeMenus { player, targetLand, targetArea, roles ->
                val gui = when {
                    roles -> roleMenu.newInstance(player, player, targetArea)
                    targetArea.isDefault -> landMenu.newInstance(player, player, targetLand)
                    else -> areaMenu.newInstance(player, player, targetArea)
                }
                open.invoke(gui) as CompletableFuture<*>
            }
        }
    }
}
