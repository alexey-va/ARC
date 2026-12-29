package ru.arc.drawers

import org.bukkit.Chunk
import org.bukkit.FluidCollisionMode
import org.bukkit.GameMode
import org.bukkit.Material
import org.bukkit.NamespacedKey
import org.bukkit.Sound
import org.bukkit.SoundCategory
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
import org.bukkit.util.Vector
import java.util.UUID
import java.util.logging.Level

/** Spawn owns the shared barrel and the disk terminal. HuskSync owns only the old personal balances. */
internal class MuseumDrawer(
    private val plugin: Plugin,
    private val store: DrawerStore,
    private val items: DrawerItems,
    private val accounts: MuseumAccounts?,
    private val render: (Block, Drawer?) -> Unit,
) : AutoCloseable {
    private val greeted = HashSet<UUID>()
    private val gestures = HashMap<UUID, Int>()
    private var anchor: Block? = null
    private var reported = false

    fun discover(chunk: Chunk) {
        if (accounts?.serverName != "spawn") return
        if (MuseumNetwork.inMuseum(chunk)) {
            guarded {
                if (!MuseumNetwork.install(chunk, accounts.serverName, store, items)) {
                    plugin.logger.warning("Museum storage pair unavailable at -19/-18 73 -60. Existing blocks and disks kept.")
                }
            }
        }
        if (!inMuseum(chunk)) return
        guarded {
            val block = chunk.getBlock(X and 15, Y, Z and 15)
            if (store.find(block) != null || !install(block, accounts.serverName)) {
                plugin.logger.warning("Museum drawer position occupied. Preserved the existing block and stock.")
                return@guarded
            }
            val drawer = MuseumStorage.read(MuseumStorage.publicRecord(block))
            anchor = block
            render(block, MuseumStorage.facade(drawer))
        }
    }

    fun unload(chunk: Chunk) {
        if (inMuseum(chunk)) close()
    }

    override fun close() {
        anchor?.let { render(it, null) }
        anchor = null
        gestures.clear()
        greeted.clear()
    }

    fun leave(viewer: UUID) {
        gestures.remove(viewer)
        greeted.remove(viewer)
    }

    fun ready(player: Player): Boolean = guarded {
        accounts?.serverName == "spawn" && accounts.unlocked(player)
    } == true

    /** Only the owner sees the recovery hint. Never render old samples on the public face. */
    fun refreshNearby() {
        val block = anchor ?: return
        if (!block.world.isChunkLoaded(X shr 4, Z shr 4) || !owns(block)) return close()
        val nearby = block.world.getNearbyPlayers(block.location.toCenterLocation(), 5.0)
        val present = nearby.mapTo(HashSet()) { it.uniqueId }
        greeted.retainAll(present)
        gestures.keys.retainAll(present)
        for (player in nearby) {
            if (player.uniqueId in greeted || !eligible(player, block)) continue
            val personal = guarded { accounts?.read(player) } ?: continue
            greeted.add(player.uniqueId)
            if (personal.slots.any { it.count > 0 }) player.tell("museum_claim")
        }
    }

    fun interact(event: PlayerInteractEvent, block: Block) {
        event.isCancelled = true
        if (block != anchor || event.hand != EquipmentSlot.HAND || event.blockFace != BlockFace.SOUTH ||
            event.action != Action.LEFT_CLICK_BLOCK && event.action != Action.RIGHT_CLICK_BLOCK) return
        val hit = hit(event.player, block) ?: return
        use(event.player, block, slotAt(block, BlockFace.SOUTH, hit, DrawerLayout.FOUR), event.action)
    }

    /** Adventure may send only an arm swing for an unbreakable surface. Do not repeat a block click. */
    fun swing(player: Player) {
        val block = anchor ?: return
        if (player.gameMode != GameMode.ADVENTURE || player.world != block.world ||
            player.location.distanceSquared(block.location.toCenterLocation()) > 81.0) return
        val hit = hit(player, block) ?: return
        if (player.getTargetEntity(8, false) != null) return
        use(player, block, slotAt(block, BlockFace.SOUTH, hit, DrawerLayout.FOUR), Action.LEFT_CLICK_BLOCK)
    }

    fun use(player: Player, block: Block, index: Int, action: Action) {
        if (block != anchor || !eligible(player, block) || !owns(block)) return
        val tick = plugin.server.currentTick
        if (gestures[player.uniqueId]?.let { tick - it in 0..1 } == true) return
        gestures[player.uniqueId] = tick
        if (!ready(player)) return player.tell("museum_busy")
        guarded {
            val held = player.inventory.itemInMainHand
            if (action == Action.RIGHT_CLICK_BLOCK && player.isSneaking && held.isEmpty) {
                claim(player, block)
                return@guarded
            }
            val raw = MuseumStorage.publicRecord(block)
            val drawer = MuseumStorage.read(raw)
            val slot = drawer.slots[index]
            if (action == Action.LEFT_CLICK_BLOCK) {
                val sample = slot.sample?.item ?: return@guarded player.tell("museum_try")
                val transfer = DrawerWithdrawal(player.inventory, sample)
                val count = minOf(transfer.room, slot.count, if (player.isSneaking) transfer.limit else 1)
                if (count <= 0) return@guarded player.tell("museum_full")
                val next = drawer.take(index, count)
                change(player, block, raw, next, Sound.BLOCK_BARREL_OPEN) { transfer.credit(count) }
            } else if (action == Action.RIGHT_CLICK_BLOCK) {
                if (held.isEmpty) return@guarded player.tell("museum_try")
                val result = drawer.insert(index, held, held.amount)
                    ?: return@guarded player.tell(if (slot.sample?.item?.isSimilar(held) == false) "different" else "full")
                // A public deposit always affects only the selected hand, including a rapid second click.
                change(player, block, raw, result.drawer, Sound.BLOCK_BARREL_CLOSE) {
                    player.inventory.setItemInMainHand(held.remainder(result.consumed))
                }
            }
            Unit
        } ?: player.tell("damaged")
    }

    private fun change(player: Player, block: Block, raw: String?, next: Drawer, sound: Sound, move: () -> Unit) {
        val encoded = MuseumStorage.encode(next) ?: return player.tell("museum_large")
        if (!ready(player) || !MuseumStorage.exchange(block, player, raw, encoded, move)) return player.tell("museum_busy")
        render(block, MuseumStorage.facade(next))
        if (sound == Sound.BLOCK_BARREL_CLOSE) player.tell("museum_shared")
        player.playSound(block.location.toCenterLocation(), sound, SoundCategory.BLOCKS, 0.55f, 1.15f)
    }

    private fun claim(player: Player, block: Block) {
        val personal = accounts?.read(player) ?: return player.tell("museum_busy")
        for ((index, slot) in personal.slots.withIndex()) {
            val sample = slot.sample?.item ?: continue
            val transfer = DrawerWithdrawal(player.inventory, sample)
            val count = minOf(transfer.room, slot.count, transfer.limit)
            if (count == 0) continue
            val next = personal.take(index, count)
            val encoded = MuseumStorage.encode(next) ?: return player.tell("museum_large")
            if (!accounts.withdraw(player, encoded) { transfer.credit(count) }) return player.tell("museum_busy")
            player.tell(if (next.slots.any { it.count > 0 }) "museum_claim_more" else "museum_claimed")
            return player.playSound(block.location.toCenterLocation(), Sound.BLOCK_BARREL_OPEN, SoundCategory.BLOCKS, 0.55f, 1.15f)
        }
        player.tell(if (personal.slots.any { it.count > 0 }) "museum_full" else "museum_no_personal")
    }

    private inline fun <T> guarded(work: () -> T): T? = try {
        work()
    } catch (failure: RuntimeException) {
        report(failure)
        null
    } catch (failure: LinkageError) {
        report(failure)
        null
    }

    private fun report(failure: Throwable) {
        if (!reported) {
            reported = true
            plugin.logger.log(Level.WARNING, "Cannot use museum storage. Check stock before retrying.", failure)
        }
    }

    companion object {
        const val WORLD = "rc_origin_spawn"
        private const val X = -9
        private const val Y = 72
        private const val Z = -60
        private val marker = NamespacedKey("arcdrawers", "museum_anchor")

        private fun eligible(player: Player, block: Block) = player.isOnline && !player.isDead &&
            player.world == block.world && player.gameMode != GameMode.SPECTATOR

        /** Only the actual unobstructed face is interactive, even if Spawn denies vanilla block use. */
        fun hit(player: Player, block: Block): Vector? {
            if (!eligible(player, block)) return null
            val eye = player.eyeLocation
            val reach = player.drawerReach().coerceAtMost(8.0)
            if (!reach.isFinite() || reach <= 0.0) return null
            val hit = eye.world.rayTraceBlocks(eye, eye.direction, reach, FluidCollisionMode.NEVER) ?: return null
            if (hit.hitBlock != block || hit.hitBlockFace != BlockFace.SOUTH) return null
            return hit.hitPosition
        }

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
