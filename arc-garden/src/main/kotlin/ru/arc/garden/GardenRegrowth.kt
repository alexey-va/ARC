package ru.arc.garden

import dev.lone.itemsadder.api.CustomFurniture
import net.momirealms.customcrops.api.BukkitCustomCropsAPI
import net.momirealms.customcrops.api.BukkitCustomCropsPlugin
import net.momirealms.customcrops.api.action.builtin.ActionQualityCrops
import net.momirealms.customcrops.api.context.Context
import net.momirealms.customcrops.api.context.ContextKeys
import net.momirealms.customcrops.api.core.block.CropBlock
import net.momirealms.customcrops.api.core.mechanic.crop.CropConfig
import net.momirealms.customcrops.api.core.mechanic.crop.CropStageConfig
import net.momirealms.customcrops.api.core.world.Pos3
import net.momirealms.customcrops.api.event.CropInteractEvent
import net.momirealms.customcrops.api.util.LocationUtils
import org.bukkit.entity.ItemDisplay

internal object GardenRegrowth {
    fun regrowthStage(config: CropConfig): CropStageConfig? =
        config.stages().filter { !it.stageID().isNullOrEmpty() }.sortedBy { it.point() }
            .getOrNull(1)?.takeIf { it.point() < config.maxPoints() }

    /** Called synchronously after the interaction and tool checks. A failed transition yields nothing. */
    fun harvest(event: CropInteractEvent, fruit: Boolean): Boolean {
        if (BukkitCustomCropsPlugin.isReloading()) return false
        val location = event.location()
        val world = location.world ?: return false
        val crops = BukkitCustomCropsAPI.get().getCustomCropsWorld(world) ?: return false
        val pos = Pos3.from(location)
        val state = event.blockState()
        if (crops.getLoadedBlockState(pos).orElse(null) !== state) return false
        val crop = state.type() as? CropBlock ?: return false
        val config = event.cropConfig()
        if (crop.config(state) !== config || crop.point(state) != config.maxPoints()) return false
        val mature = config.stageByPoint(config.maxPoints()) ?: return false
        if (mature.stageID() != event.cropStageItemID()) return false
        val next = regrowthStage(config) ?: return false
        val nextId = next.stageID() ?: return false
        if (nextId == mature.stageID()) return false
        val produce = if (fruit) {
            mature.breakActions().singleOrNull { it is ActionQualityCrops<*> } ?: return false
        } else null

        // CustomCrops' addPointToCrop removes the whole block and nearby furniture on a model change.
        // Replace only this plant's display, keeping the same CustomCrops state and inherited traits.
        val center = LocationUtils.toSurfaceCenterLocation(location)
        val model = world.getNearbyEntities(center, 0.5, 0.51, 0.5).asSequence()
            .filterIsInstance<ItemDisplay>()
            .filter { it.isValid && Pos3.from(it.location) == pos }
            .mapNotNull { CustomFurniture.byAlreadySpawned(it) }
            .singleOrNull { it.namespacedID == mature.stageID() } ?: return false
        val root = model.entity ?: return false
        try {
            model.replaceFurniture(nextId)
        } catch (_: NoSuchElementException) {
            return false
        }
        if (CustomFurniture.byAlreadySpawned(root)?.namespacedID != nextId) return false
        crop.point(state, next.point())

        if (produce != null) {
            val context = Context.player(event.player).arg(ContextKeys.SLOT, event.hand())
            context.updateLocation(location)
            produce.trigger(context)
        }
        return true
    }
}
