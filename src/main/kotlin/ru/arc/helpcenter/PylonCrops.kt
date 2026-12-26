package ru.arc.helpcenter

import org.bukkit.GameMode
import org.bukkit.Material
import org.bukkit.block.Block
import org.bukkit.entity.Player
import org.bukkit.event.Event
import org.bukkit.event.block.BlockBreakEvent
import org.bukkit.metadata.FixedMetadataValue
import org.bukkit.plugin.Plugin
import ru.arc.paper.protection.PaperBlockProtection

/** Protection checks for Pylon 0.45.2's placement-item bug. Redstone, string and custom
 * furniture may have non-block placement items too. Only allow known vanilla crops. */
internal object PylonCrops {
    private const val PREVENT_MINE_TRIGGER = "blockbreakevent-prevent-trigger"
    private val seeds = mapOf(
        Material.WHEAT to Material.WHEAT_SEEDS,
        Material.CARROTS to Material.CARROT,
        Material.POTATOES to Material.POTATO,
        Material.BEETROOTS to Material.BEETROOT_SEEDS,
        Material.MELON_STEM to Material.MELON_SEEDS,
        Material.PUMPKIN_STEM to Material.PUMPKIN_SEEDS,
    )

    fun supports(block: Material, item: Material) = seeds[block] == item

    fun canRemove(plugin: Plugin, player: Player, block: Block, item: Material): Boolean {
        val original = block.type
        if (!supports(original, item) || (player.gameMode != GameMode.SURVIVAL && player.gameMode != GameMode.CREATIVE) ||
            PaperBlockProtection.isProtected(block)) return false
        val permission = BlockBreakEvent(block, player).apply {
            isDropItems = false
            expToDrop = 0
        }
        // libreforge KEEP_EVENTS convention. Let protection listeners veto the break while
        // preventing EcoJobs from treating a scan (including a late veto) as a harvest.
        val mark = !block.hasMetadata(PREVENT_MINE_TRIGGER)
        if (mark) block.setMetadata(PREVENT_MINE_TRIGGER, FixedMetadataValue(plugin, true))
        val allowed = try {
            val adapt = plugin.server.pluginManager.getPlugin("Adapt")?.takeIf { it.isEnabled }
            if (adapt == null) permission.callEvent() else {
                // Adapt exposes this dispatcher in its runtime, outside the compile-only API.
                // It calls Bukkit once, suppressing Herbalism's XP for the synthetic break.
                val probe = adapt.javaClass.classLoader.loadClass("art.arcane.adapt.util.common.plugin.ProtectionEventProbe")
                probe.getMethod("dispatch", Event::class.java).invoke(null, permission)
                !permission.isCancelled
            }
        } catch (failure: ReflectiveOperationException) {
            plugin.logger.log(java.util.logging.Level.WARNING, "Could not check loupe crop protection", failure)
            false
        } finally {
            if (mark) block.removeMetadata(PREVENT_MINE_TRIGGER, plugin)
        }
        return allowed && block.type == original && !PaperBlockProtection.isProtected(block)
    }
}
