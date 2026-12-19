package ru.arc.garden

import dev.lone.itemsadder.api.CustomBlock
import net.kyori.adventure.text.Component
import net.momirealms.customcrops.api.BukkitCustomCropsAPI
import net.momirealms.customcrops.api.BukkitCustomCropsPlugin
import net.momirealms.customcrops.api.core.block.CropBlock
import net.momirealms.customcrops.api.core.world.CustomCropsBlockState
import net.momirealms.customcrops.api.core.world.Pos3
import net.momirealms.customcrops.api.event.CropInteractEvent
import net.momirealms.customcrops.api.event.CropPlantEvent
import org.bukkit.Bukkit
import org.bukkit.Location
import org.bukkit.Material
import org.bukkit.NamespacedKey
import org.bukkit.entity.Player
import org.bukkit.event.Event
import org.bukkit.event.EventHandler
import org.bukkit.event.EventPriority
import org.bukkit.event.Listener
import org.bukkit.event.block.Action
import org.bukkit.event.player.PlayerChangedWorldEvent
import org.bukkit.event.player.PlayerInteractEvent
import org.bukkit.event.player.PlayerQuitEvent
import org.bukkit.inventory.EquipmentSlot
import org.bukkit.persistence.PersistentDataType
import ru.arc.core.LifecycleTaskScope
import ru.arc.text.LocalizedMiniMessage
import java.util.UUID

/** Main thread only. No chunk loads or independent position database. */
internal class GardenListener(
    private val tasks: LifecycleTaskScope,
    private val messages: LocalizedMiniMessage,
    private val placement: GardenPlacement,
) : Listener {
    private data class Sample(val world: UUID, val position: Pos3, val pollen: GardenPollen)
    private val samples = mutableMapOf<UUID, Sample>()
    val pollenSamples get() = samples.size
    private var blockedPlantings = 0L
    private var lastPlantingBlock = "none"

    fun debugDetails() = listOf(
        "pollen_samples" to pollenSamples, "tracked_tasks" to tasks.trackedTaskCount(),
        "furniture_limit_per_chunk" to placement.limit, "blocked_plantings" to blockedPlantings,
        "last_planting_block" to lastPlantingBlock,
    )

    private val clicks = GardenClicks()
    private val discovered = NamespacedKey("arcgarden", "discoveries")

    fun discoveries(player: Player): Set<String> =
        player.persistentDataContainer.get(discovered, PersistentDataType.STRING)
            ?.splitToSequence(',')?.filter { it.isNotBlank() }?.take(128)?.toSet().orEmpty()

    private fun record(player: Player, id: String): Boolean {
        val known = discoveries(player)
        if (id in known || known.size >= 128 || !CROP_ID.matches(id)) return false
        player.persistentDataContainer.set(discovered, PersistentDataType.STRING, (known + id).joinToString(","))
        return true
    }

    private fun hint(player: Player, key: String, vararg fields: Pair<String, String>) {
        player.sendActionBar(messages.render(key, "ru", fields.associate { it.first to Component.text(it.second) }))
    }

    private fun current(at: Location): CustomCropsBlockState? {
        val world = at.world ?: return null
        return BukkitCustomCropsAPI.get().getCustomCropsWorld(world)
            ?.getLoadedBlockState(Pos3.from(at))?.orElse(null)
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    fun onPlant(event: CropPlantEvent) {
        if (!Bukkit.isPrimaryThread() || BukkitCustomCropsPlugin.isReloading()) return
        val id = event.cropConfig().id()
        val state = event.blockState()
        val species = GardenSpecies.find(id)
        // SeedItem fires before assigning the initial points. Automatic replant actions already have them.
        val sowing = state.get("point") == null
        if (sowing) {
            clicks.useSupply(event.player.uniqueId, Bukkit.getCurrentTick())
            placement.blocked(event)?.let { reason ->
                blockedPlantings++
                lastPlantingBlock = reason
                event.isCancelled = true
                hint(event.player, reason)
                return
            }
        }
        val inherited = if (species != null && sowing)
            GardenSeeds.plant(state, event.itemInHand(), species) else null
        if (sowing && inherited == null && GardenSeeds.marked(event.itemInHand())) {
            blockedPlantings++
            lastPlantingBlock = "unknown"
            event.isCancelled = true
            return hint(event.player, "unknown")
        }
        val location = event.location().clone()
        val player = event.player
        tasks.runLater(1) {
            // The cancellable event precedes registration. Discover only after that very plant exists.
            if (!player.isOnline || event.isCancelled || current(location) !== state) return@runLater
            val first = record(player, id)
            if (inherited != null) {
                GardenBloom.show(player, location, inherited.species, inherited)
                inspect(player, inherited.species, inherited)
            } else if (first) {
                val label = gardenPlantLabel(id) ?: return@runLater
                hint(player, "discovery", "crop" to label)
            }
        }
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    fun onCrop(event: CropInteractEvent) {
        if (!Bukkit.isPrimaryThread() || event.hand() != EquipmentSlot.HAND || BukkitCustomCropsPlugin.isReloading()) return
        val held = event.itemInHand()
        val tool = itemId(held)
        if (!held.type.isAir && tool != BRUSH_ID && tool != SHEARS_ID) return
        val player = event.player
        // Using the final seed empties the hand before IA ray-traces the same click again.
        // Consume this second event even if a different, previously planted crop is under the cursor.
        val tick = Bukkit.getCurrentTick()
        if (held.type.isAir && clicks.supplyUsed(player.uniqueId, tick)) {
            event.isCancelled = true
            return
        }
        val species = GardenSpecies.find(event.cropConfig().id())
        if (species == null) {
            if (tool == BRUSH_ID || tool == SHEARS_ID) hint(player, "different")
            return
        }
        // CustomCrops has checked the world, claim, item and per-stage requirements before dispatch.
        val state = event.blockState()
        val crop = state.type() as? CropBlock ?: return
        if (current(event.location()) !== state || crop.config(state) !== event.cropConfig()) return
        val stage = event.cropStageItemID()
        if (event.cropConfig().stageWithModelByPoint(crop.point(state))?.stageID() != stage) return
        event.isCancelled = true
        // IA may dispatch both a precise hit and an interaction for the same click.
        if (!clicks.begin(player.uniqueId, tick)) return
        if (GardenPlacement.isProtected(event.location())) return hint(player, "protected")
        val planted = GardenSeeds.planted(state, species)
        val pending = GardenSeeds.pending(state, species)
        if (GardenSeeds.unknown(state, planted, pending)) return hint(player, "unknown")
        val ready = stage == species.stage(4) && crop.point(state) == event.cropConfig().maxPoints()
        when {
            tool == BRUSH_ID -> {
                if (ready || stage == species.stage(3)) pollinate(event, species, planted, pending)
                else hint(player, "budding")
            }
            held.type.isAir && player.isSneaking -> {
                GardenBloom.show(player, event.location(), species, pending ?: planted)
                inspect(player, species, pending ?: planted)
            }
            !ready -> hint(player, "young")
            tool == SHEARS_ID -> propagate(event, species, planted, pending)
            pending != null -> hint(player, "pollinated")
            !GardenRegrowth.harvest(event, fruit = true) -> hint(player, "failed")
            else -> {
                record(player, species.id)
                GardenBloom.show(player, event.location(), species, planted, harvest = true)
                hint(player, "regrow")
            }
        }
    }

    private fun inspect(player: Player, species: GardenSpecies, variety: GardenVariety?) {
        if (variety == null) hint(player, "base", "crop" to species.label)
        else hint(player, "inspect", "crop" to species.label, "name" to variety.name, "author" to variety.breeder)
    }

    private fun pollinate(event: CropInteractEvent, species: GardenSpecies, planted: GardenVariety?, pending: GardenVariety?) {
        val player = event.player
        val at = event.location()
        val origin = Pos3.from(at)
        val source = samples[player.uniqueId]
        if (source == null || player.isSneaking || source.world != player.world.uid) {
            val pollen = planted?.pollen() ?: GardenPollen(species, false)
            samples[player.uniqueId] = Sample(player.world.uid, origin, pollen)
            GardenBloom.show(player, at, species, planted)
            hint(player, "pollen", "crop" to (planted?.name ?: species.label))
            return
        }
        if (source.position == origin) return hint(player, "same")
        if (pending != null) return hint(player, "pending")
        val child = GardenVariety.cross(species, planted, source.pollen, player.uniqueId, player.name)
        GardenSeeds.pollinate(event.blockState(), child)
        samples.remove(player.uniqueId)
        GardenBloom.show(player, at, species, child)
        hint(player, "cross", "name" to child.name)
    }

    private fun propagate(event: CropInteractEvent, species: GardenSpecies, planted: GardenVariety?, pending: GardenVariety?) {
        val player = event.player
        val variety = pending ?: planted ?: return hint(player, "plain")
        val seed = GardenSeeds.create(variety) ?: return hint(player, "failed")
        val inventory = player.inventory
        if (inventory.firstEmpty() < 0 && inventory.storageContents.none {
                it != null && it.amount < it.maxStackSize && it.isSimilar(seed)
            }) return hint(player, "space")
        if (!GardenRegrowth.harvest(event, fruit = false)) return hint(player, "failed")
        GardenSeeds.clearPollen(event.blockState())
        inventory.addItem(seed).values.forEach { player.world.dropItem(player.location, it).owner = player.uniqueId }
        record(player, species.id)
        GardenBloom.show(player, event.location(), species, variety, harvest = true)
        val notifyAuthor = pending != null && variety.author == player.uniqueId
        hint(player, if (notifyAuthor) "picked" else "copy", "name" to variety.name)
    }

    /**
     * IA 4.0.18 may place a block from the other hand at MONITOR and debit the active instrument.
     * Keep the pot interaction intact, but do not pass a second use through to the placement code.
     */
    @EventHandler(priority = EventPriority.HIGHEST)
    fun guardPot(event: PlayerInteractEvent) {
        val block = event.clickedBlock ?: return
        if (event.action != Action.RIGHT_CLICK_BLOCK || block.type != Material.NOTE_BLOCK) return
        val player = event.player
        val active = if (event.hand == EquipmentSlot.HAND) event.item else player.inventory.itemInMainHand
        val tick = Bukkit.getCurrentTick()
        val id = itemId(active)
        val supply = active?.type == Material.WATER_BUCKET || active?.type == Material.APPLE || protectsHand(id)
        val isUsingSupply = supply || clicks.supplyUsed(player.uniqueId, tick)
        val canPlaceOffhand = player.inventory.itemInOffHand.type.let { !it.isAir && it.isBlock }
        if (!isUsingSupply && !canPlaceOffhand) return
        val pot = CustomBlock.byAlreadyPlaced(block)?.namespacedID
        if (pot != "customcrops:dry_pot" && pot != "customcrops:wet_pot") return
        // Fruit picking uses an empty main hand. IA must not place the off-hand block inside the plant.
        if (!isUsingSupply && current(block.location.add(0.0, 1.0, 0.0))?.type() !is CropBlock) return
        if (event.hand == EquipmentSlot.HAND && supply && id != BRUSH_ID && id != SHEARS_ID) {
            clicks.useSupply(player.uniqueId, tick)
        }
        event.setUseItemInHand(Event.Result.DENY)
    }

    @EventHandler fun quit(event: PlayerQuitEvent) = forget(event.player)
    @EventHandler fun move(event: PlayerChangedWorldEvent) = forget(event.player)
    private fun forget(player: Player) {
        samples.remove(player.uniqueId)
        clicks.forget(player.uniqueId)
    }

    companion object {
        private val CROP_ID = Regex("[a-z0-9_]{1,48}")
        private val SUPPLY = Regex("customcrops:(watering_can_[1-4]|(quality|yield_increase|speed_grow|variation|soil_retain)_[1-3])")

        internal fun protectsHand(id: String?): Boolean = id != null && (
            id == "customcrops:soil_surveyor" || id == BRUSH_ID || id == SHEARS_ID ||
                SUPPLY.matches(id) || (id.startsWith("customcrops:") && id.endsWith("_seeds"))
            )
    }
}


/** The state belongs to this player session only, with at most one entry per participant. */
internal class GardenClicks {
    private data class Click(val tick: Int, val supply: Boolean)
    private val last = mutableMapOf<UUID, Click>()
    fun useSupply(player: UUID, tick: Int) { last[player] = Click(tick, true) }
    fun supplyUsed(player: UUID, tick: Int) = last[player]?.let { it.tick == tick && it.supply } == true
    fun begin(player: UUID, tick: Int): Boolean {
        if (last[player]?.tick == tick) return false
        last[player] = Click(tick, false)
        return true
    }
    fun forget(player: UUID) { last.remove(player) }
}
