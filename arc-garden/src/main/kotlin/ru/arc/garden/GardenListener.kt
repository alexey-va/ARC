package ru.arc.garden

import dev.lone.itemsadder.api.Events.CustomBlockBreakEvent
import dev.lone.itemsadder.api.Events.CustomBlockPlaceEvent
import dev.lone.itemsadder.api.Events.FurnitureBreakEvent
import dev.lone.itemsadder.api.Events.FurnitureInteractEvent
import dev.lone.itemsadder.api.Events.FurniturePlaceEvent
import net.kyori.adventure.text.Component
import org.bukkit.Bukkit
import org.bukkit.GameMode
import org.bukkit.Location
import org.bukkit.Material
import org.bukkit.Particle
import org.bukkit.Sound
import org.bukkit.World
import org.bukkit.block.BlockFace
import org.bukkit.entity.Player
import org.bukkit.event.Event
import org.bukkit.event.EventHandler
import org.bukkit.event.EventPriority
import org.bukkit.event.Listener
import org.bukkit.event.player.PlayerChangedWorldEvent
import org.bukkit.event.player.PlayerInteractEvent
import org.bukkit.event.player.PlayerQuitEvent
import org.bukkit.event.world.ChunkUnloadEvent
import org.bukkit.event.world.WorldUnloadEvent
import org.bukkit.inventory.EquipmentSlot
import org.bukkit.inventory.ItemStack
import org.bukkit.NamespacedKey
import org.bukkit.persistence.PersistentDataType
import org.bukkit.plugin.Plugin
import ru.arc.core.LifecycleTaskScope
import ru.arc.paper.display.PaperPacketDisplays
import ru.arc.paper.protection.PaperBlockProtection
import ru.arc.text.LocalizedMiniMessage
import java.util.UUID
import kotlin.random.Random

internal class GardenListener(
    private val owner: Plugin,
    private val tasks: LifecycleTaskScope,
    private val messages: LocalizedMiniMessage,
    private val placement: GardenPlacement,
    private val store: GardenStore,
    displays: PaperPacketDisplays?,
) : Listener {
    private val rain = GardenRain { Bukkit.getLogger().warning("[ArcGarden] $it") }
    private val water = GardenWater(tasks, displays, messages, ::waterBed)
    private val sprinklerModels = SPRINKLER_IDS.mapTo(mutableSetOf()) { "customcrops:$it" }
    private val sprinklerItems = SPRINKLER_IDS.associateBy { "customcrops:${it}_item" }
    private val stageIds = GardenRules.crops.values.flatMap { rule ->
        (0..rule.max).map(rule::model)
    }.toSet() + "customcrops:tomato_stage_golden"

    private data class Sample(val world: UUID, val position: GardenPos, val pollen: GardenPollen)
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
    private val placing = mutableMapOf<Pair<UUID, Long>, MutableSet<GardenPos>>()
    private val breaking = mutableMapOf<Pair<UUID, GardenPos>, () -> Unit>()

    fun reload() {
        finishBreaks()
        placement.refresh()
        store.reload()
    }

    // Drain deferred IA removals while their chunk and record are still available.
    fun finishBreaks(world: UUID? = null, x: Int? = null, z: Int? = null) {
        for (key in breaking.keys.toList()) {
            val (id, pos) = key
            if (world != null && world != id) continue
            if (x != null && (pos.x shr 4 != x || pos.z shr 4 != z)) continue
            breaking.remove(key)?.invoke()
        }
    }

    @EventHandler(priority = EventPriority.HIGHEST)
    fun unloading(event: ChunkUnloadEvent) = finishBreaks(event.world.uid, event.chunk.x, event.chunk.z)

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    fun unloadingWorld(event: WorldUnloadEvent) = finishBreaks(event.world.uid)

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

    private inner class Visit(
        val player: Player, val soil: Location, val data: GardenChunk, val bed: GardenBed, val plant: GardenPlant,
    ) {
        val at = soil.clone().add(0.0, 1.0, 0.0)
        fun save() = store.save(soil.chunk, data)
    }

    private fun allowed(player: Player, soil: Location) = GardenAccess.allowed(player, soil) &&
        GardenAccess.allowed(player, soil.clone().add(0.0, 1.0, 0.0))

    private fun spend(player: Player, item: ItemStack) {
        if (player.gameMode != GameMode.CREATIVE) {
            player.inventory.setItemInMainHand(if (item.amount == 1) null else item.asQuantity(item.amount - 1))
        }
        player.swingMainHand()
    }

    internal fun waterBed(player: Player?, at: Location, amount: Int): Boolean {
        val data = store.get(at) ?: return false
        val bed = data.beds[GardenPos(at)] ?: return false
        if (player != null && !allowed(player, at)) return false
        if (PaperBlockProtection.isProtected(at.block) || PaperBlockProtection.isProtected(at.block.getRelative(BlockFace.UP))) return false
        val level = (bed.water + amount).coerceAtMost(GardenRules.MAX_WATER)
        if (level <= bed.water || !GardenModels.moisture(at, level)) return false
        bed.water = level
        store.save(at.chunk, data)
        return true
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    fun place(event: CustomBlockPlaceEvent) {
        if (!isPot(event.namespacedID) || !gardenWorld(event.player.world)) return
        val soil = event.block.location
        val data = store.get(soil)
        val pos = GardenPos(soil)
        val key = event.player.world.uid to soil.chunk.chunkKey
        val pending = placing[key].orEmpty()
        val reason = when {
            data == null -> "loading"
            !allowed(event.player, soil) || !event.isCanBuild -> "protected"
            pos in data.beds || pos in data.sprinklers || pos in pending ||
                data.beds[pos.copy(y = pos.y - 1)]?.plant != null -> "occupied"
            data.beds.size + pending.size >= BED_LIMIT -> "bed-limit"
            else -> null
        }
        if (reason != null) {
            event.isCancelled = true
            return hint(event.player, reason)
        }
        // Reserve the slot immediately. IA only finalizes the actual block after event dispatch.
        val reserved = placing.getOrPut(key) { mutableSetOf() }
        reserved.add(pos)
        tasks.runLater(1) {
            reserved.remove(pos)
            if (reserved.isEmpty()) placing.remove(key)
            if (!event.isCancelled) store.get(soil)?.let { bedAt(it, soil) }
        }
    }

    /** IA can own a real bed without a record after an interrupted placement. Never infer
     * an empty bed while the old chunk is still being imported or when its data is invalid. */
    private fun bedAt(data: GardenChunk, soil: Location): GardenBed? {
        val pos = GardenPos(soil)
        data.beds[pos]?.let { return it }
        val model = GardenModels.pot(soil) ?: return null
        val pending = placing[soil.world.uid to soil.chunk.chunkKey].orEmpty()
        if (pos in data.sprinklers || pos in pending || data.beds.size + pending.size >= BED_LIMIT) return null
        val bed = GardenBed(water = if (model == WET) 1 else 0)
        data.beds[pos] = bed
        store.save(soil.chunk, data)
        return bed
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    fun remove(event: CustomBlockBreakEvent) {
        if (!isPot(event.namespacedID) || !gardenWorld(event.player.world)) return
        val soil = event.block.location
        val data = store.get(soil)
        val pos = GardenPos(soil)
        val reason = when {
            data == null -> "loading"
            !GardenAccess.allowedBreak(event.player, soil) -> "protected"
            (soil.world.uid to pos) in breaking || pos.copy(y = pos.y + 1) in data.sprinklers -> "occupied"
            data.beds[pos]?.plant != null && !GardenAccess.allowedBreak(event.player, soil.clone().add(0.0, 1.0, 0.0)) -> "protected"
            else -> null
        }
        if (reason != null) {
            event.isCancelled = true
            return hint(event.player, reason)
        }
        val bed = data?.beds?.get(pos) ?: return
        val plant = bed.plant
        val at = soil.clone().add(0.0, 1.0, 0.0)
        val model = plant?.let { GardenModels.find(at, GardenRules.crops.getValue(it.id).model(it.point)) }
        val loot = GardenModels.produce(bed, regrow = false)
        if ((plant != null && model == null) || loot == null) {
            event.isCancelled = true
            return hint(event.player, "failed")
        }
        // Confirm that IA actually broke the bed. A later veto must not remove the crop or pay loot.
        val key = soil.world.uid to pos
        // Purpur stops tracking displays before ChunkUnloadEvent. Keep this already loaded
        // chunk available for one tick, until the IA veto and removal can both be checked.
        val chunk = soil.chunk
        val ticket = model != null && chunk.addPluginChunkTicket(owner)
        fun confirm() {
            if (event.isCancelled) return
            val loaded = store.get(soil) ?: return
            if (GardenModels.pot(soil) != null || loaded.beds[pos] !== bed || bed.plant !== plant) return
            if (model != null && !GardenModels.remove(model)) return
            loaded.beds.remove(pos)
            store.save(soil.chunk, loaded)
            for (item in loot) soil.world.dropItemNaturally(at, item)
        }
        val settle = {
            try { confirm() } finally { if (ticket) chunk.removePluginChunkTicket(owner) }
        }
        breaking[key] = settle
        tasks.runLater(1) { if (breaking.remove(key, settle)) settle() }
    }

    /** Only the 2-D sprinkler item and real seeds may create garden furniture. */
    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    fun rejectModels(event: FurniturePlaceEvent) {
        if (event.namespacedID in stageIds || event.namespacedID in sprinklerModels) {
            event.isCancelled = true
        }
    }

    @EventHandler(priority = EventPriority.HIGHEST)
    fun interact(event: PlayerInteractEvent) {
        val player = event.player
        if (!gardenWorld(player.world) || !event.action.isRightClick) return
        val hand = event.hand ?: return
        val block = event.clickedBlock
        val item = player.inventory.itemInMainHand
        val id = itemId(item)
        val tick = Bukkit.getCurrentTick()
        if (hand == EquipmentSlot.OFF_HAND) {
            if (clicks.used(player.uniqueId, tick) || (block?.type == Material.NOTE_BLOCK &&
                    GardenModels.pot(block.location) != null && (protectsHand(id) ||
                    store.get(block.location)?.beds?.get(GardenPos(block.location))?.plant != null))) {
                event.setUseItemInHand(Event.Result.DENY)
            }
            return
        }
        // Air clicks are cancelled by prediction when the client has no vanilla action.
        if (block != null && event.useInteractedBlock() == Event.Result.DENY) return
        if (clicks.used(player.uniqueId, tick)) {
            event.isCancelled = true
            return
        }
        if (GardenWaterCan.find(id) != null && water.refill(player, id, hand)) {
            clicks.useSupply(player.uniqueId, tick)
            event.isCancelled = true
            return
        }
        if (block == null) return
        val sprinkler = sprinklerItems[id]
        if (sprinkler != null) {
            event.isCancelled = true
            if (event.blockFace != BlockFace.UP) return
            clicks.useSupply(player.uniqueId, tick)
            placeSprinkler(player, block.getRelative(BlockFace.UP).location, sprinkler, item)
            return
        }
        if (GardenModels.pot(block.location) == null) {
            if (id in GardenRules.bySeed) hint(player, "wrong-pot")
            if (id in GardenRules.byFertilizerItem) {
                player.playSound(block.location, Sound.ITEM_BUNDLE_INSERT, 1f, 1f)
                hint(player, "fertilizer-pot")
            }
            return
        }
        if (!item.type.isAir && item.type != Material.WATER_BUCKET && item.type != Material.APPLE && !protectsHand(id)) return
        event.isCancelled = true
        if (event.blockFace != BlockFace.UP && (id in GardenRules.bySeed || item.type == Material.APPLE || GardenWaterCan.find(id) != null)) return
        useBed(player, block.location, id, item)
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    fun furniture(event: FurnitureInteractEvent) {
        val player = event.player
        if (!gardenWorld(player.world)) return
        val id = event.namespacedID ?: return
        val sprinkler = id in sprinklerModels
        if (!sprinkler && id !in stageIds) return
        event.isCancelled = true
        val furniture = event.furniture ?: return
        val at = furniture.entity?.location?.block?.location ?: return
        val data = store.get(at) ?: return hint(player, "loading")
        val item = player.inventory.itemInMainHand
        if (sprinkler) {
            if (!clicks.begin(player.uniqueId, Bukkit.getCurrentTick())) return
            if (!GardenAccess.allowed(player, at)) return hint(player, "protected")
            val tank = data.sprinklers[GardenPos(at)] ?: return
            if (id != "customcrops:${tank.id}") return
            water.sprinkler(player, at, tank, itemId(item), EquipmentSlot.HAND)
            store.save(at.chunk, data)
            return
        }
        val soil = at.subtract(0.0, 1.0, 0.0)
        val plant = data.beds[GardenPos(soil)]?.plant ?: return
        if (GardenRules.crops.getValue(plant.id).model(plant.point) != id) return
        useBed(player, soil, itemId(item), item)
    }

    private fun placeSprinkler(player: Player, at: Location, id: String, item: ItemStack) {
        val data = store.get(at) ?: return hint(player, "loading")
        val pos = GardenPos(at)
        if (!GardenAccess.allowed(player, at)) return hint(player, "protected")
        if (data.sprinklers.size >= SPRINKLER_LIMIT) return hint(player, "sprinkler-limit")
        if (pos in data.beds || pos in data.sprinklers || data.beds[pos.copy(y = pos.y - 1)]?.plant != null) return hint(player, "occupied")
        val model = "customcrops:$id"
        placement.blocked(at, model)?.let { return hint(player, it) }
        if (!GardenModels.spawn(at, model, false)) return hint(player, "unavailable")
        data.sprinklers[pos] = GardenSprinkler(id)
        store.save(at.chunk, data)
        spend(player, item)
        player.world.playSound(at, Sound.BLOCK_BONE_BLOCK_PLACE, 1f, 1f)
    }

    private fun useBed(player: Player, soil: Location, id: String?, item: ItemStack) {
        if (!clicks.begin(player.uniqueId, Bukkit.getCurrentTick())) return
        if (!allowed(player, soil)) return hint(player, "protected")
        val data = store.get(soil) ?: return hint(player, "loading")
        val pos = GardenPos(soil)
        if (GardenModels.pot(soil) == null) return
        val bed = bedAt(data, soil) ?: return hint(player, "loading")
        bed.plant?.let { plant ->
            val stage = GardenRules.crops.getValue(plant.id).model(plant.point)
            val at = soil.clone().add(0.0, 1.0, 0.0)
            if (GardenModels.find(at, stage) == null) GardenModels.restore(at, stage, placement)
        }
        if (water.bed(player, soil, bed, id, EquipmentSlot.HAND)) return
        val fertilizer = GardenRules.byFertilizerItem[id]
        if (fertilizer != null) {
            if (bed.fertilizer != null) return hint(player, "fertilized")
            if (bed.plant != null && fertilizer.beforePlant) return hint(player, "before-plant")
            bed.fertilizer = fertilizer.id
            bed.uses = fertilizer.times
            store.save(soil.chunk, data)
            spend(player, item)
            player.world.playSound(soil, Sound.ITEM_HOE_TILL, 1f, 1f)
            val effect = when {
                fertilizer == GardenFertilizer.QUALITY_1 -> Particle.SCRAPE
                fertilizer == GardenFertilizer.QUALITY_2 -> Particle.WAX_OFF
                fertilizer == GardenFertilizer.QUALITY_3 -> Particle.WAX_ON
                fertilizer.retainsWater -> Particle.SPLASH
                fertilizer.growth.isNotEmpty() -> Particle.WITCH
                fertilizer.variation > 0 -> Particle.SOUL
                else -> Particle.TOTEM_OF_UNDYING
            }
            player.world.spawnParticle(effect, soil.clone().add(.5, 1.3, .5), 5, .3, 0.0, .3, 0.0)
            return
        }
        val rule = GardenRules.bySeed[if (item.type == Material.APPLE && item.isSimilar(ItemStack(Material.APPLE))) "APPLE" else id]
        if (rule != null) {
            if (bed.plant != null || pos.copy(y = pos.y + 1) in data.sprinklers) return hint(player, "occupied")
            return sow(player, soil, bed, data, rule, item)
        }
        val plant = bed.plant ?: return
        if (!item.type.isAir && id != SHEARS_ID && id != BRUSH_ID) return
        val visit = Visit(player, soil, data, bed, plant)
        val crop = GardenRules.crops.getValue(plant.id)
        val species = GardenSpecies.find(plant.id)
        if (species == null) {
            if (!item.type.isAir) return hint(player, "different")
            if (!crop.mature(plant.point)) return hint(player, "young")
            if (!harvest(visit)) hint(player, "failed")
            return
        }
        val stage = crop.model(plant.point)
        if (GardenModels.find(visit.at, stage) == null) return hint(player, "failed")
        val planted = GardenSeeds.planted(plant, species)
        val pending = GardenSeeds.pending(plant, species)
        if (GardenSeeds.unknown(plant, planted, pending)) return hint(player, "unknown")
        val ready = crop.mature(plant.point)
        when {
            id == BRUSH_ID -> {
                if (ready || stage == species.stage(3)) pollinate(visit, species, planted, pending)
                else hint(player, "budding")
            }
            item.type.isAir && player.isSneaking -> {
                GardenBloom.show(player, visit.at, species, pending ?: planted)
                inspect(player, species, pending ?: planted)
            }
            !ready -> hint(player, "young")
            id == SHEARS_ID -> propagate(visit, species, planted, pending)
            pending != null -> hint(player, "pollinated")
            !harvest(visit) -> hint(player, "failed")
            else -> {
                record(player, species.id)
                GardenBloom.show(player, visit.at, species, planted, harvest = true)
                hint(player, "regrow")
            }
        }
    }

    private fun sow(player: Player, soil: Location, bed: GardenBed, data: GardenChunk, rule: GardenRule, item: ItemStack) {
        val at = soil.clone().add(0.0, 1.0, 0.0)
        val stage = rule.model(0)
        fun blocked(reason: String) {
            blockedPlantings++
            lastPlantingBlock = reason
            hint(player, reason)
        }
        placement.blocked(at, stage)?.let { return blocked(it) }
        val plant = GardenPlant(rule.id)
        val species = GardenSpecies.find(rule.id)
        val inherited = species?.let { GardenSeeds.plant(plant, item, it) }
        if (inherited == null && GardenSeeds.marked(item)) return blocked("unknown")
        if (!GardenModels.spawn(at, stage, rule.id != "hop")) return blocked("unavailable")
        bed.plant = plant
        store.save(soil.chunk, data)
        spend(player, item)
        player.world.playSound(at, Sound.ITEM_HOE_TILL, 1f, 1f)
        val first = record(player, rule.id)
        if (inherited != null) {
            GardenBloom.show(player, at, inherited.species, inherited)
            inspect(player, inherited.species, inherited)
        } else if (first) hint(player, "discovery", "crop" to (gardenPlantLabel(rule.id) ?: return))
    }

    /** A single confirmed visual transition precedes every reward, including a cultivar cutting. */
    private fun harvest(visit: Visit, cutting: Boolean = false, breaking: Boolean = false): Boolean {
        val plant = visit.plant
        val rule = GardenRules.crops.getValue(plant.id)
        val repeat = rule.repeat?.takeUnless { breaking }
        if (!breaking && !rule.mature(plant.point)) return false
        val drops = if (cutting) emptyList() else GardenModels.produce(visit.bed, repeat != null) ?: return false
        if (repeat != null) {
            if (!GardenModels.advance(visit.at, plant, repeat)) return false
            if (cutting) GardenSeeds.clearPollen(plant)
        } else {
            val model = GardenModels.find(visit.at, rule.model(plant.point)) ?: return false
            if (!GardenModels.remove(model)) return false
            visit.bed.plant = null
            if (breaking && GardenModels.pot(visit.soil) == null) visit.data.beds.remove(GardenPos(visit.soil))
        }
        visit.save()
        if (!breaking) visit.player.swingMainHand()
        val world = visit.player.world
        for (stack in drops) world.dropItemNaturally(visit.at.clone().add(.5, .3, .5), stack)
        world.playSound(visit.at, if (rule.id == "apple") Sound.BLOCK_WOOD_BREAK else Sound.BLOCK_CROP_BREAK, 1f, 1f)
        return true
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    fun breakFurniture(event: FurnitureBreakEvent) {
        val player = event.player
        if (!gardenWorld(player.world)) return
        val id = event.namespacedID ?: return
        val sprinkler = id in sprinklerModels
        if (!sprinkler && id !in stageIds) return
        event.isCancelled = true
        val furniture = event.furniture ?: return
        val at = furniture.entity?.location?.block?.location ?: return
        val data = store.get(at) ?: return hint(player, "loading")
        if (!GardenAccess.allowedBreak(player, at)) return hint(player, "protected")
        if (sprinkler) {
            val pos = GardenPos(at)
            if (data.sprinklers[pos]?.let { "customcrops:${it.id}" } != id) return
            val item = dev.lone.itemsadder.api.CustomStack.getInstance("${id}_item")?.itemStack?.clone() ?: return
            if (!GardenModels.remove(furniture)) return hint(player, "failed")
            data.sprinklers.remove(pos)
            store.save(at.chunk, data)
            if (player.gameMode != GameMode.CREATIVE) player.world.dropItemNaturally(at, item)
            return
        }
        val soil = at.subtract(0.0, 1.0, 0.0)
        if (!GardenAccess.allowedBreak(player, soil)) return hint(player, "protected")
        val bed = data.beds[GardenPos(soil)] ?: return
        val plant = bed.plant ?: return
        if (GardenRules.crops.getValue(plant.id).model(plant.point) != id) return
        if (!harvest(Visit(player, soil, data, bed, plant), breaking = true)) hint(player, "failed")
    }

    fun tick(world: World, data: GardenChunk) {
        for ((pos, sprinkler) in data.sprinklers) {
            val at = pos.at(world)
            val model = "customcrops:${sprinkler.id}"
            if (GardenModels.find(at, model) == null && !GardenModels.restore(at, model, placement)) continue
            sprinkler.phase = (sprinkler.phase + 1) % 2
            if (sprinkler.phase == 0) water.tick(at, sprinkler)
        }
        for ((pos, bed) in data.beds) {
            val soil = pos.at(world)
            if (GardenModels.pot(soil) == null) continue
            val at = soil.clone().add(0.0, 1.0, 0.0)
            fun grow() {
                val plant = bed.plant ?: return
                val stage = GardenRules.crops.getValue(plant.id).model(plant.point)
                if (GardenModels.find(at, stage) == null && !GardenModels.restore(at, stage, placement)) return
                val point = GardenRules.grow(bed)
                if (point != plant.point) GardenModels.advance(at, plant, point)
            }
            bed.phase = (bed.phase + 1) % 3
            // The old engine scheduled the pot and plant independently inside the same time window.
            val growFirst = bed.phase != 0 || Random.nextBoolean()
            if (growFirst) grow()
            if (bed.phase == 0) {
                val proposed = bed.copy()
                GardenRules.tickPot(proposed, rain.at(at))
                if (GardenModels.moisture(soil, proposed.water)) {
                    bed.water = proposed.water
                    bed.fertilizer = proposed.fertilizer
                    bed.uses = proposed.uses
                }
            }
            if (!growFirst) grow()
        }
        (data.beds.keys.firstOrNull() ?: data.sprinklers.keys.firstOrNull())?.let { store.save(it.at(world).chunk, data) }
    }

    private fun inspect(player: Player, species: GardenSpecies, variety: GardenVariety?) {
        if (variety == null) hint(player, "base", "crop" to species.label)
        else hint(player, "inspect", "crop" to species.label, "name" to variety.name, "author" to variety.breeder)
    }

    private fun pollinate(event: Visit, species: GardenSpecies, planted: GardenVariety?, pending: GardenVariety?) {
        val player = event.player
        val at = event.at
        val origin = GardenPos(at)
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
        GardenSeeds.pollinate(event.plant, child)
        event.save()
        samples.remove(player.uniqueId)
        GardenBloom.show(player, at, species, child)
        hint(player, "cross", "name" to child.name)
    }

    private fun propagate(event: Visit, species: GardenSpecies, planted: GardenVariety?, pending: GardenVariety?) {
        val player = event.player
        val variety = pending ?: planted ?: return hint(player, "plain")
        val seed = GardenSeeds.create(variety) ?: return hint(player, "failed")
        val inventory = player.inventory
        if (inventory.firstEmpty() < 0 && inventory.storageContents.none {
                it != null && it.amount < it.maxStackSize && it.isSimilar(seed)
            }) return hint(player, "space")
        if (!harvest(event, cutting = true)) return hint(player, "failed")
        inventory.addItem(seed).values.forEach { player.world.dropItem(player.location, it).owner = player.uniqueId }
        record(player, species.id)
        GardenBloom.show(player, event.at, species, variety, harvest = true)
        val notifyAuthor = pending != null && variety.author == player.uniqueId
        hint(player, if (notifyAuthor) "picked" else "copy", "name" to variety.name)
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
internal class GardenClicks(private val guardTicks: Int = 1) {
    private data class Click(val tick: Int, val supply: Boolean)
    private val last = mutableMapOf<UUID, Click>()
    fun useSupply(player: UUID, tick: Int) { last[player] = Click(tick, true) }
    fun supplyUsed(player: UUID, tick: Int) = last[player]?.let { it.tick == tick && it.supply } == true
    fun used(player: UUID, tick: Int) = last[player]?.tick == tick
    fun recent(player: UUID, tick: Int) = last[player]?.let { tick - it.tick in 0 until guardTicks } == true
    fun begin(player: UUID, tick: Int): Boolean {
        if (recent(player, tick)) return false
        last[player] = Click(tick, false)
        return true
    }
    fun forget(player: UUID) { last.remove(player) }
}
