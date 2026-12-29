package ru.arc.weaving

import io.github.pylonmc.pylon.PylonFluids
import io.github.pylonmc.pylon.PylonItems
import io.github.pylonmc.pylon.PylonKeys
import io.github.pylonmc.pylon.content.machines.diesel.machines.DieselFurnace
import io.github.pylonmc.pylon.content.machines.diesel.machines.DieselGrindstone
import io.github.pylonmc.pylon.content.machines.simple.CrudeAlloyFurnace
import io.github.pylonmc.rebar.block.BlockStorage
import io.github.pylonmc.rebar.block.RebarBlock
import io.github.pylonmc.rebar.block.context.BlockCreateContext
import io.github.pylonmc.rebar.block.interfaces.LogisticRebarBlock
import io.github.pylonmc.rebar.block.interfaces.RecipeProcessorRebarBlock
import io.github.pylonmc.rebar.event.RebarBlockLoadEvent
import io.github.pylonmc.rebar.item.RebarItem
import io.github.pylonmc.rebar.logistics.slot.LogisticSlot
import org.bukkit.Material
import org.bukkit.World
import org.bukkit.block.BlockFace
import org.bukkit.event.EventHandler
import org.bukkit.event.EventPriority
import org.bukkit.event.Listener
import org.bukkit.inventory.ItemStack
import org.bukkit.plugin.Plugin

/** DieselGrindstone.write saves rotation but omits GenericMachine's pending results.
 * Re-run only the interrupted museum grind, using the already consumed sample. */
internal class FoundryReload : Listener {
    @EventHandler(priority = EventPriority.HIGH)
    fun loaded(event: RebarBlockLoadEvent) {
        val mill = event.rebarBlock as? DieselGrindstone ?: return
        val block = event.block
        if (block.x != FoundryStand.X || block.y != FoundryStand.Y + 1 || block.z != FoundryStand.Z - 2 ||
            !FoundryStand.present(block.world) || mill.currentRecipe?.key != bronzeRecipe) return
        val input = mill.getLogisticGroupOrThrow("input").slots.single()
        if (input.getAmount() != 0L || mill.getLogisticGroupOrThrow("output").slots.any { it.getAmount() != 0L }) return
        val sample = PylonItems.BRONZE_INGOT.clone()
        if (!input.canSet(sample, 1L)) return
        mill.stopRecipe()
        mill.setFluid(PylonFluids.BIODIESEL, mill.dieselBuffer)
        input.set(sample, 1L)
    }

    private val bronzeRecipe = org.bukkit.NamespacedKey("pylon", "bronze_dust_from_bronze_ingot")
}

/** Only loaded on Spawn with Rebar and Pylon enabled. Pylon owns recipes, fuel, storage and ticks. */
internal class FoundryMachines private constructor(
    private val smelter: DieselFurnace,
    private val furnace: CrudeAlloyFurnace,
    private val mill: DieselGrindstone,
) {
    companion object {
        fun connect(plugin: Plugin, world: World): FoundryMachines? {
            if (!FoundryStand.present(world)) return null
            val keys = listOf(PylonKeys.DIESEL_FURNACE, PylonKeys.CRUDE_ALLOY_FURNACE, PylonKeys.DIESEL_GRINDSTONE)
            val cells = keys.indices.map { world.getBlockAt(FoundryStand.X, FoundryStand.Y + 1, FoundryStand.Z + 2 - 2 * it) }
            val existing = cells.map { BlockStorage.get(it) }
            // Preflight all three before writing. Never replace a foreign machine or a building block.
            for (i in cells.indices) {
                val machine = existing[i]
                if (machine == null) {
                    if (!cells[i].isEmpty || !cells[i].getRelative(BlockFace.UP).isEmpty) return null
                } else if (machine.key != keys[i] || cells[i].type != machine.schema.material) return null
            }
            // ARC and Rebar load separate Kotlin runtimes. Omitted arguments would pass
            // ARC's DefaultConstructorMarker to the constructor in Rebar's class loader.
            val line = cells.mapIndexed { i, block ->
                existing[i] ?: BlockStorage.placeBlock(block, keys[i], BlockCreateContext.PluginGenerate(
                    plugin, player = null, facing = BlockFace.EAST, facingVertical = BlockFace.EAST,
                    block = block, item = null, shouldSetType = true,
                )) ?: error("Museum machine placement rejected for ${keys[i]}")
            }
            return FoundryMachines(line[0] as DieselFurnace, line[1] as CrudeAlloyFurnace, line[2] as DieselGrindstone)
        }
    }

    private val machines = listOf<RebarBlock>(smelter, furnace, mill)
    private val copper = smelter.slot("output")
    private val bronze = furnace.slot("output")
    private val powder = mill.slot("output")
    private val fuel = furnace.slot("fuel")
    private var transfer: FoundryStage? = null
    private var since = 0

    fun connected() = machines.all { BlockStorage.get(it.block) === it }

    private fun LogisticRebarBlock.slot(name: String) = getLogisticGroupOrThrow(name).slots.first()

    private fun LogisticSlot.insert(item: ItemStack) {
        check(getAmount() == 0L && canSet(item, item.amount.toLong())) { "Museum input occupied or rejected" }
        set(item.clone(), item.amount.toLong())
    }

    private fun LogisticSlot.remove(count: Int): ItemStack {
        val stack = checkNotNull(getItemStack()).clone()
        val left = getAmount() - count
        check(left >= 0)
        set(if (left == 0L) null else stack.clone(), left)
        check(getAmount() == left)
        return stack.asQuantity(count)
    }

    private fun emptyInputs() = smelter.slot("input").getAmount() == 0L &&
        mill.slot("input").getAmount() == 0L && (1..3).all { furnace.slot("input$it").getAmount() == 0L }

    /** Retain one ingot and the actual powder until the next visitor starts a batch. */
    fun start(): Boolean {
        if (!connected() || smelter.isProcessingRecipe || furnace.isProcessingRecipe || mill.isProcessingRecipe ||
            !emptyInputs() || copper.getAmount() != 0L) return false
        if (bronze.getAmount() != 0L || powder.getAmount() != 0L) {
            if (!finished()) return false
            bronze.remove(1)
            powder.remove(1)
        }
        check(smelter.setFluid(PylonFluids.BIODIESEL, smelter.dieselBuffer))
        smelter.slot("input").insert(ItemStack.of(Material.RAW_COPPER, 2))
        check(smelter.isProcessingRecipe) { "Pylon did not start smelting raw copper" }
        return true
    }

    private fun finished() = bronze.getAmount() == 1L && powder.getAmount() == 1L &&
        RebarItem.isRebarItem(bronze.getItemStack(), PylonKeys.BRONZE_INGOT) &&
        RebarItem.isRebarItem(powder.getItemStack(), PylonKeys.BRONZE_DUST)

    /** Use actual output slots as the hand-off point, including after a chunk reload. */
    fun step(now: Int): FoundryReading {
        if (mill.isProcessingRecipe) return mill.reading(FoundryStage.GRIND)
        if (finished()) return FoundryReading(FoundryStage.DONE)
        if (bronze.getAmount() == 2L && RebarItem.isRebarItem(bronze.getItemStack(), PylonKeys.BRONZE_INGOT)) {
            return convey(FoundryStage.FEED, now) {
                check(mill.setFluid(PylonFluids.BIODIESEL, mill.dieselBuffer))
                check(mill.slot("input").getAmount() == 0L && powder.getAmount() == 0L)
                mill.slot("input").insert(bronze.remove(1))
                check(mill.isProcessingRecipe) { "Pylon did not start grinding bronze" }
            }
        }
        if (furnace.isProcessingRecipe) {
            // A partial stack left by the previous batch may burn out mid-recipe.
            if (fuel.getAmount() == 0L) fuel.insert(ItemStack.of(Material.COAL))
            return furnace.reading(FoundryStage.ALLOY)
        }
        val count = copper.getAmount().toInt()
        if (count == 2 && !smelter.isProcessingRecipe) {
            return convey(FoundryStage.TRANSFER, now) {
                val stack = checkNotNull(copper.getItemStack())
                // Pylon bronze uses the vanilla copper material too.
                check(stack.type == Material.COPPER_INGOT && !RebarItem.isRebarItem(stack) && emptyInputs())
                if (fuel.getAmount() == 0L) fuel.insert(ItemStack.of(Material.COAL))
                furnace.slot("input1").insert(copper.remove(2))
                furnace.slot("input2").insert(PylonItems.TIN_INGOT.clone())
                check(furnace.isProcessingRecipe) { "Pylon did not start alloying copper and tin" }
            }
        }
        if (smelter.isProcessingRecipe) {
            if (count == 1 && smelter.fluidAmount(PylonFluids.BIODIESEL) < 10.0) {
                check(smelter.setFluid(PylonFluids.BIODIESEL, smelter.dieselBuffer))
            }
            return smelter.reading(FoundryStage.SMELT, count)
        }
        check(count == 0 && bronze.getAmount() == 0L && powder.getAmount() == 0L && emptyInputs()) {
            "Unexpected Pylon museum output, preserving the contents"
        }
        return FoundryReading(FoundryStage.IDLE)
    }

    private fun RecipeProcessorRebarBlock<*>.reading(stage: FoundryStage, ingots: Int = 0) =
        FoundryReading(stage, (recipeProgress ?: 0.0).coerceIn(0.0, 1.0), ingots)

    private inline fun convey(stage: FoundryStage, now: Int, move: () -> Unit): FoundryReading {
        if (stage != transfer) {
            transfer = stage
            since = now
        }
        val elapsed = now - since
        if (elapsed >= 16) {
            move()
            transfer = null
        }
        return FoundryReading(stage, (elapsed / 16.0).coerceIn(0.0, 1.0), 2)
    }
}
