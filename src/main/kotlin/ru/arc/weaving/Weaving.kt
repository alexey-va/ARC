package ru.arc.weaving

import org.bukkit.DyeColor
import org.bukkit.Material
import org.bukkit.inventory.ItemStack
import ru.arc.itemcatalog.FurnitureRecipe
import kotlin.math.abs
import kotlin.random.Random

internal const val LOOM_ID = "furnituresplus:fabric_machine_plus"

/** Display and input use the same path. A late click can hit only a recently shown position. */
internal class Weaving(private val started: Int) {
    enum class Stroke { IGNORED, MISSED, HIT, FINISHED }

    var progress = 0
        private set
    var target = Random.nextDouble(0.58, 0.76)
        private set
    private var lastClick = started
    private var lastStroke = started

    fun expired(now: Int): Boolean = now - lastStroke >= 20 * 30 || now - started >= 20 * 90

    fun shuttle(now: Int): Double {
        val phase = (now - started).coerceAtLeast(0) % (2 * TRAVEL)
        return 1.0 - abs(phase - TRAVEL).toDouble() / TRAVEL
    }

    fun click(now: Int, pingMs: Int): Stroke {
        if (expired(now) || progress == GOAL) return Stroke.IGNORED
        val interval = now - lastClick
        lastClick = now
        // Holding use sends repeated clicks. Require a pause between deliberate passes.
        if (interval < 8) return Stroke.IGNORED
        lastStroke = now
        val latency = 2 + (pingMs.coerceIn(0, 200) + 49) / 50
        if ((0..latency).none { abs(shuttle(now - it) - target) <= RADIUS }) {
            progress = (progress - 1).coerceAtLeast(0)
            return Stroke.MISSED
        }
        if (++progress == GOAL) return Stroke.FINISHED
        target = if (target > 0.5) Random.nextDouble(0.24, 0.42) else Random.nextDouble(0.58, 0.76)
        return Stroke.HIT
    }

    companion object {
        const val GOAL = 5
        const val TRAVEL = 28
        const val RADIUS = 0.13
    }
}

internal class LoomPattern private constructor(
    val id: String,
    val recipe: FurnitureRecipe,
    val pigment: Material,
    val color: DyeColor,
) {
    companion object {
        fun select(recipes: Map<String, FurnitureRecipe>, held: ItemStack): LoomPattern? {
            val pigment = held.type
            val color = if (pigment == Material.AMETHYST_SHARD) DyeColor.PURPLE
                else DyeColor.entries.firstOrNull { "${it.name}_DYE" == pigment.name } ?: return null
            if (!held.plain(pigment)) return null
            val slots = listOf(Material.STRING.name, pigment.name)
            val (id, recipe) = recipes.entries.singleOrNull { (_, value) ->
                value.machine == LOOM_ID && value.slots == slots
            } ?: return null
            if (id == LOOM_ID || recipe.amount !in 1..64 || recipe.costs.size != 2 || recipe.costs.any { it !in 1..64 }) return null
            return LoomPattern(id, recipe, pigment, color)
        }

        private fun ItemStack.plain(material: Material) =
            type == material && amount > 0 && isSimilar(ItemStack(material))
    }

    /** Plan against a snapshot. Even a failed capacity check leaves every original stack untouched. */
    fun exchange(storage: Array<ItemStack?>, output: ItemStack): Exchange {
        val next = storage.copyOf()
        for ((i, material) in listOf(Material.STRING, pigment).withIndex()) {
            var needed = recipe.costs[i]
            val slots = next.indices.filter { next[it]?.plain(material) == true }.sortedBy { next[it]?.amount }
            for (slot in slots) {
                val item = checkNotNull(next[slot])
                val take = minOf(needed, item.amount)
                next[slot] = if (item.amount == take) null else item.clone().apply { amount -= take }
                needed -= take
                if (needed == 0) break
            }
            if (needed > 0) return Exchange.Missing
        }
        var remaining = recipe.amount
        for (stacking in listOf(true, false)) {
            for ((slot, item) in next.withIndex()) {
                val occupied = item != null && !item.isEmpty
                if (occupied != stacking || occupied && !output.isSimilar(item)) continue
                val count = if (occupied) checkNotNull(item).amount else 0
                val add = minOf(remaining, output.maxStackSize - count)
                if (add <= 0) continue
                next[slot] = output.clone().apply { amount = count + add }
                remaining -= add
                if (remaining == 0) return Exchange.Ready(next)
            }
        }
        return Exchange.Full
    }

    sealed interface Exchange {
        class Ready(val storage: Array<ItemStack?>) : Exchange
        data object Missing : Exchange
        data object Full : Exchange
    }
}
