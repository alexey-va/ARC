package ru.arc.weaving

import org.bukkit.GameMode
import org.bukkit.Location
import org.bukkit.Material
import org.bukkit.Sound
import org.bukkit.World
import org.bukkit.block.BlockFace
import org.bukkit.block.data.BlockData
import org.bukkit.event.block.Action
import org.bukkit.event.player.PlayerInteractEvent
import org.bukkit.inventory.EquipmentSlot
import org.bukkit.plugin.Plugin
import ru.arc.paper.display.PaperPacketDisplays
import ru.arc.paper.scene.SceneAudience
import java.util.logging.Level

/** One physical, shared line. Only labels and the material travelling between machines are packet displays. */
internal class MuseumFoundry(
    private val plugin: Plugin,
    private val displays: Lazy<PaperPacketDisplays>,
    private val blocks: MutableMap<Material, BlockData>,
) : AutoCloseable {
    private val model = FoundryModel()
    private var line: FoundryMachines? = null
    private var renderer: ExhibitRenderer? = null
    private var drawn: FoundryReading? = null
    private var retryAt: Int? = null

    private fun center(world: World) = Location(world, FoundryStand.X + .5, FoundryStand.Y.toDouble(), FoundryStand.Z + .5)

    fun tick(now: Int) {
        if (now % 2 != 0 || retryAt?.let { now - it < 0 } == true) return
        guarded(now) {
            if (now % 10 == 0) {
                val world = plugin.server.getWorld(FoundryStand.WORLD)
                if (world == null || !FoundryStand.present(world) ||
                    world.getNearbyPlayers(center(world).add(0.0, 1.0, 0.0), 10.0, 3.0, 10.0)
                        .none { it.isOnline && !it.hasMetadata("NPC") }
                ) return close()
                if (line?.connected() != true) {
                    close()
                    line = FoundryMachines.connect(plugin, world) ?: return
                    renderer = ExhibitRenderer(displays.value, blocks, center(world), BlockFace.EAST, 5.3f, 4.1f)
                }
            }
            val machines = line ?: return
            if (!machines.connected()) return close()
            val reading = machines.step(now)
            if (reading == drawn) return
            renderer?.render(model.frame(reading.stage, reading.progress, reading.ingots), SceneAudience.Public())
            if (reading.stage == FoundryStage.DONE && drawn?.stage == FoundryStage.GRIND) {
                val world = plugin.server.getWorld(FoundryStand.WORLD) ?: return close()
                world.playSound(center(world), Sound.BLOCK_NOTE_BLOCK_BELL, .35f, 1.15f)
            }
            drawn = reading
            retryAt = null
        }
    }

    fun use(event: PlayerInteractEvent) {
        val block = event.clickedBlock ?: return
        if (!FoundryStand.at(block) || !FoundryStand.present(block.world)) return
        // Deny the native GUI before Rebar's HIGHEST listener. Never touch the visitor's inventory.
        event.isCancelled = true
        val player = event.player
        if (event.action != Action.RIGHT_CLICK_BLOCK || event.hand != EquipmentSlot.HAND ||
            player.isDead || !player.isOnline || player.gameMode == GameMode.SPECTATOR || player.world !== block.world) return
        guarded(plugin.server.currentTick) { line?.start() }
    }

    private inline fun guarded(now: Int, action: () -> Unit) {
        try {
            action()
        } catch (failure: Exception) {
            suspendLine(now, failure)
        } catch (failure: LinkageError) {
            suspendLine(now, failure)
        }
    }

    private fun suspendLine(now: Int, failure: Throwable) {
        if (retryAt == null) plugin.logger.log(Level.WARNING, "Museum Pylon line paused, retaining machine contents", failure)
        retryAt = now + 200
        close()
    }

    override fun close() {
        line = null
        drawn = null
        renderer?.close()
        renderer = null
    }
}
