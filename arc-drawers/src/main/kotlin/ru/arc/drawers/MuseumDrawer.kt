package ru.arc.drawers

import org.bukkit.Chunk
import org.bukkit.FluidCollisionMode
import org.bukkit.GameMode
import org.bukkit.Material
import org.bukkit.NamespacedKey
import org.bukkit.block.Barrel
import org.bukkit.block.Block
import org.bukkit.block.BlockFace
import org.bukkit.block.data.type.Barrel as BarrelData
import org.bukkit.entity.Player
import org.bukkit.event.block.Action
import org.bukkit.event.player.PlayerInteractEvent
import org.bukkit.inventory.EquipmentSlot
import org.bukkit.persistence.PersistentDataType.BYTE
import org.bukkit.plugin.Plugin
import java.util.UUID
import java.util.logging.Level

/** A real barrel in the museum, never an arbitrarily selected container or a shared inventory. */
internal class MuseumDrawer(
    private val plugin: Plugin,
    private val store: DrawerStore,
    private val visuals: DrawerVisuals,
) : AutoCloseable {
    private val stock = plugin.server.pluginManager.getPlugin("HuskSync")?.takeIf { it.isEnabled }?.let(::SharedMuseumStock)
    private val views = HashMap<UUID, DrawerVisuals>()
    private var anchor: Block? = null
    private var reported = false

    fun discover(chunk: Chunk) {
        if (!inMuseum(chunk) || stock == null) return
        val block = chunk.getBlock(X and 15, Y, Z and 15)
        if (store.find(block) != null || !install(block, stock.serverName)) {
            plugin.logger.warning("Museum drawer position occupied. Preserved the existing block and stock.")
            return
        }
        anchor = block
    }

    fun unload(chunk: Chunk) {
        if (inMuseum(chunk)) close()
    }

    override fun close() {
        val block = anchor ?: return
        views.values.forEach { it.forget(block) }
        views.clear()
        anchor = null
    }

    fun leave(viewer: UUID) {
        val view = views.remove(viewer) ?: return
        anchor?.let(view::forget)
    }

    /** One facade per nearby UUID. Never send a sample from one visitor to another. */
    fun refreshNearby() {
        val block = anchor ?: return
        if (!block.world.isChunkLoaded(X shr 4, Z shr 4) || !owns(block)) return close()
        val nearby = block.world.getNearbyPlayers(block.location.toCenterLocation(), 16.0)
        val present = nearby.mapTo(HashSet()) { it.uniqueId }
        views.keys.filterNot { it in present }.forEach(::leave)
        for (player in nearby) {
            if (player.uniqueId in views) continue
            val drawer = read(player) ?: continue
            show(player, block, drawer)
        }
    }

    private fun show(player: Player, block: Block, drawer: Drawer, index: Int? = null) {
        val view = views.getOrPut(player.uniqueId) { visuals.forViewer(player.uniqueId) }
        view.refresh(block, MuseumStorage.facade(drawer), index)
    }

    /** Keep vanilla use denied, including offhand, sneaking placement, tools and Creative breaking. */
    fun selectedSlot(event: PlayerInteractEvent, block: Block): Int? {
        event.isCancelled = true
        val player = event.player
        if (block != anchor || !player.isOnline || player.isDead || player.world != block.world ||
            player.gameMode == GameMode.SPECTATOR || event.hand != EquipmentSlot.HAND ||
            event.blockFace != BlockFace.SOUTH ||
            event.action != Action.LEFT_CLICK_BLOCK && event.action != Action.RIGHT_CLICK_BLOCK) return null
        val eye = player.eyeLocation
        val reach = player.drawerReach().coerceAtMost(8.0)
        if (!reach.isFinite() || reach <= 0.0) return null
        // Both buttons must hit this precise unobstructed face, even when Spawn denies block use.
        val hit = eye.world.rayTraceBlocks(eye, eye.direction, reach, FluidCollisionMode.NEVER) ?: return null
        if (hit.hitBlock != block || hit.hitBlockFace != BlockFace.SOUTH) return null
        return slotAt(block, BlockFace.SOUTH, hit.hitPosition, DrawerLayout.FOUR)
    }

    fun read(player: Player): Drawer? = try {
        stock?.read(player)
    } catch (failure: RuntimeException) {
        report(failure)
        null
    } catch (failure: LinkageError) {
        report(failure)
        null
    }

    fun transfer(player: Player, drawer: Drawer, exchange: () -> Unit): Boolean {
        return try {
            val raw = MuseumStorage.encode(drawer)
            when {
                raw == null -> { player.tell("museum_large"); false }
                stock?.transfer(player, raw, exchange) == true -> true
                else -> { player.tell("museum_busy"); false }
            }
        } catch (failure: RuntimeException) {
            report(failure)
            player.tell("damaged")
            false
        } catch (failure: LinkageError) {
            report(failure)
            player.tell("museum_busy")
            false
        }
    }

    fun refresh(player: Player, block: Block, next: Drawer, index: Int) = show(player, block, next, index)

    private fun report(failure: Throwable) {
        if (!reported) {
            reported = true
            plugin.logger.log(Level.WARNING, "Cannot use personal museum stock. Existing data kept.", failure)
        }
    }

    companion object {
        private const val WORLD = "rc_origin_spawn"
        private const val X = -9
        private const val Y = 72
        private const val Z = -60
        private val marker = NamespacedKey("arcdrawers", "museum_anchor")

        private fun inMuseum(chunk: Chunk) =
            chunk.x == X shr 4 && chunk.z == Z shr 4 && chunk.world.name == WORLD

        private fun at(block: Block) =
            block.x == X && block.y == Y && block.z == Z && block.world.name == WORLD

        fun owns(block: Block): Boolean = at(block) && block.type == Material.BARREL &&
            (block.getState(false) as? Barrel)?.persistentDataContainer?.get(marker, BYTE) == 1.toByte()

        fun install(block: Block, serverName: String): Boolean {
            if (serverName != "spawn" || !at(block)) return false
            if (block.type == Material.AIR) {
                block.setType(Material.BARREL, false)
                val tile = block.state as Barrel
                tile.blockData = (tile.blockData as BarrelData).apply { facing = BlockFace.SOUTH }
                tile.persistentDataContainer.set(marker, BYTE, 1.toByte())
                if (!tile.update(false, false)) return false
            }
            return owns(block) && (block.blockData as BarrelData).facing == BlockFace.SOUTH
        }
    }
}
