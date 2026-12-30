package ru.arc.survival

import net.kyori.adventure.text.Component
import net.kyori.adventure.text.format.NamedTextColor
import org.bukkit.Bukkit
import org.bukkit.Location
import org.bukkit.block.Block
import org.bukkit.block.data.Directional
import org.bukkit.entity.EnderCrystal
import org.bukkit.entity.Player
import org.bukkit.event.Cancellable
import org.bukkit.event.EventHandler
import org.bukkit.event.EventPriority.LOWEST
import org.bukkit.event.Listener
import org.bukkit.event.block.BlockBreakEvent
import org.bukkit.event.block.BlockDispenseEvent
import org.bukkit.event.block.BlockExplodeEvent
import org.bukkit.event.block.BlockFromToEvent
import org.bukkit.event.block.BlockIgniteEvent
import org.bukkit.event.block.BlockMultiPlaceEvent
import org.bukkit.event.block.BlockPistonExtendEvent
import org.bukkit.event.block.BlockPistonRetractEvent
import org.bukkit.event.block.BlockPlaceEvent
import org.bukkit.event.block.BlockSpreadEvent
import org.bukkit.event.entity.EntityChangeBlockEvent
import org.bukkit.event.entity.EntityExplodeEvent
import org.bukkit.event.entity.EntityPlaceEvent
import org.bukkit.event.player.PlayerBucketEmptyEvent
import org.bukkit.event.world.StructureGrowEvent
import org.bukkit.plugin.Plugin
import org.bukkit.plugin.ServicePriority
import ru.arc.helpcenter.ServerWarp
import ru.arc.paper.api.ArcBlockProtectionService
import java.util.UUID
import kotlin.math.floor

/** Leave the ground below the pad alone. No roofs above it, no PvP immunity up in the sky. */
internal object EndWarpPlatform : Listener, ArcBlockProtectionService {
    private val target = ServerWarp.END.destination
    private val floorY = floor(target.y).toInt() - 1
    private val xRange = floor(target.x).toInt().let { it - 3..it + 3 }
    private val zRange = floor(target.z).toInt().let { it - 3..it + 3 }
    private val message = Component.text("На площадке Энда нельзя менять блоки.", NamedTextColor.YELLOW)

    // Installed once per plugin lifetime, independently of optional Survival features and menu reloads.
    fun install(plugin: Plugin, server: String?) {
        if (server != target.server) return
        plugin.server.pluginManager.registerEvents(this, plugin)
        plugin.server.servicesManager.register(ArcBlockProtectionService::class.java, this, plugin, ServicePriority.Normal)
        plugin.logger.info("End warp protection active: ${target.world}, x=$xRange z=$zRange floor=$floorY")
    }

    private fun inside(x: Int, y: Int, z: Int) = x in xRange && z in zRange && y >= floorY

    fun blocksPvp(location: Location): Boolean =
        inside(location.blockX, location.blockY, location.blockZ) && location.blockY <= floorY + 6 &&
            location.world?.name == target.world

    override fun isProtected(worldId: UUID, x: Int, y: Int, z: Int): Boolean =
        inside(x, y, z) && Bukkit.getWorld(worldId)?.name == target.world

    private fun protected(block: Block) =
        inside(block.x, block.y, block.z) && block.world.name == target.world

    private fun Cancellable.refuse(player: Player?) {
        isCancelled = true
        player?.sendActionBar(message)
    }

    @EventHandler(priority = LOWEST, ignoreCancelled = true)
    fun breakBlock(event: BlockBreakEvent) {
        if (protected(event.block)) event.refuse(event.player)
    }

    @EventHandler(priority = LOWEST, ignoreCancelled = true)
    fun place(event: BlockPlaceEvent) {
        if (protected(event.blockPlaced) || event is BlockMultiPlaceEvent &&
            event.replacedBlockStates.any { protected(it.block) }) event.refuse(event.player)
    }

    @EventHandler(priority = LOWEST, ignoreCancelled = true)
    fun entity(event: EntityPlaceEvent) {
        // Bedrock is an end crystal base. Crystals can be placed even without BlockPlaceEvent.
        if (protected(event.entity.location.block) || event.entity is EnderCrystal && protected(event.block)) {
            event.refuse(event.player)
        }
    }

    @EventHandler(priority = LOWEST, ignoreCancelled = true)
    fun bucket(event: PlayerBucketEmptyEvent) {
        if (protected(event.block)) event.refuse(event.player)
    }

    @EventHandler(priority = LOWEST, ignoreCancelled = true)
    fun ignite(event: BlockIgniteEvent) {
        if (protected(event.block)) event.refuse(event.player)
    }

    @EventHandler(priority = LOWEST, ignoreCancelled = true)
    fun flow(event: BlockFromToEvent) {
        if (protected(event.toBlock)) event.isCancelled = true
    }

    @EventHandler(priority = LOWEST, ignoreCancelled = true)
    fun dispense(event: BlockDispenseEvent) {
        val face = (event.block.blockData as? Directional)?.facing ?: return
        if (protected(event.block.getRelative(face))) event.isCancelled = true
    }

    @EventHandler(priority = LOWEST, ignoreCancelled = true)
    fun spread(event: BlockSpreadEvent) {
        if (protected(event.block)) event.isCancelled = true
    }

    @EventHandler(priority = LOWEST, ignoreCancelled = true)
    fun grow(event: StructureGrowEvent) {
        if (event.blocks.any { protected(it.block) }) event.isCancelled = true
    }

    @EventHandler(priority = LOWEST, ignoreCancelled = true)
    fun change(event: EntityChangeBlockEvent) {
        if (protected(event.block)) event.isCancelled = true
    }

    @EventHandler(priority = LOWEST, ignoreCancelled = true)
    fun extend(event: BlockPistonExtendEvent) {
        if (protected(event.block.getRelative(event.direction)) ||
            event.blocks.any { protected(it) || protected(it.getRelative(event.direction)) }) event.isCancelled = true
    }

    @EventHandler(priority = LOWEST, ignoreCancelled = true)
    fun retract(event: BlockPistonRetractEvent) {
        if (event.blocks.any { protected(it) || protected(it.getRelative(event.direction)) }) event.isCancelled = true
    }

    @EventHandler(priority = LOWEST, ignoreCancelled = true)
    fun explode(event: EntityExplodeEvent) { event.blockList().removeIf(::protected) }

    @EventHandler(priority = LOWEST, ignoreCancelled = true)
    fun explode(event: BlockExplodeEvent) { event.blockList().removeIf(::protected) }
}
