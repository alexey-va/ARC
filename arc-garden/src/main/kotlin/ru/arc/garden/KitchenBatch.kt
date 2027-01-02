package ru.arc.garden

import org.bukkit.Material
import org.bukkit.NamespacedKey
import org.bukkit.entity.Player
import org.bukkit.persistence.PersistentDataType
import org.bukkit.inventory.ItemStack
import java.util.UUID

/** An order is only a preview. Bind each choice (especially a trophy) to the exact slot and metadata. */
internal data class KitchenChoice(val id: String, val slot: Int, val item: ItemStack, val quality: Int = 0)

internal class KitchenOrder(val owner: UUID, val station: KitchenStation, val creative: Boolean) {
    val choices = mutableListOf<KitchenChoice>()
    val ids get() = choices.map { it.id }
    val matches get() = station.matches(ids)
    val recipe get() = matches.singleOrNull { it.ingredients.size == choices.size }

    fun add(choice: KitchenChoice): Boolean {
        if (choices.any { it.slot == choice.slot } || station.matches(ids + choice.id).isEmpty()) return false
        choices += choice
        return true
    }

    /** Return a replacement storage snapshot, or null without touching the inventory. */
    fun debit(storage: Array<ItemStack?>): Array<ItemStack?>? {
        if (recipe == null) return null
        val after = storage.copyOf()
        for (choice in choices) {
            val current = storage.getOrNull(choice.slot) ?: return null
            if (current.amount < 1 || !current.isSimilar(choice.item)) return null
            after[choice.slot] = current.minusOne()
        }
        return after
    }
}

private fun ItemStack.minusOne() = if (amount <= 1) null else clone().also { it.amount-- }

internal fun kitchenPortion(
    storage: Array<ItemStack?>, held: Int, bowl: Boolean, dish: ItemStack,
): Array<ItemStack?>? {
    val after = storage.copyOf()
    if (bowl) {
        val vessel = storage.getOrNull(held) ?: return null
        if (vessel.amount <= 0 || !vessel.isSimilar(ItemStack(Material.BOWL))) return null
        after[held] = vessel.minusOne()
    } else if (storage[held]?.type?.isAir == false) return null
    val slot = when {
        after[held]?.type?.isAir != false -> held
        else -> after.indexOfFirst { it == null || it.type.isAir }
    }
    if (slot < 0) return null
    after[slot] = dish
    return after
}

internal enum class KitchenBeat(val bit: Int, val side: Double, val window: IntRange) {
    FIRST(1, -1.0, 8..<29), SECOND(2, 1.0, 36..<62),
}

/** Once started, only the paid order survives on its furniture root. Elapsed time needs no chunk ticket. */
internal data class KitchenBatch(
    val owner: UUID, val recipe: KitchenRecipe, val start: Long, val stirred: Boolean = false, val hits: Int = 0,
    val stage: Int = 0, val priorHits: Int = 0, val quality: Int = 0,
) {
    val station get() = recipe.stages[stage]
    val next get() = recipe.stages.getOrNull(stage + 1)
    private val duration get() = station.seconds * 1000L
    private fun elapsed(now: Long) = (now - start).coerceAtLeast(0L) + (if (stirred) duration / 4 else 0L)
    fun progress(now: Long) = (elapsed(now).toDouble() / duration).coerceAtMost(1.0)
    fun left(now: Long) = ((duration - elapsed(now) + 999L) / 1000L).coerceAtLeast(0L)
    fun canStir(now: Long) = !stirred && progress(now) in 0.30..0.80
    fun stir(now: Long) = if (canStir(now)) copy(stirred = true) else this
    fun canCollect(player: UUID, now: Long) = left(now) == 0L && owner == player
    fun abandoned(now: Long) = now - start >= 86_400_000L
    val marks get() = priorHits + hits.countOneBits()
    val totalMarks get() = recipe.stages.size * KitchenBeat.entries.size
    val mastered get() = next == null && marks == totalMarks

    fun advance(at: KitchenStation, now: Long): KitchenBatch? {
        if (at != next || left(now) != 0L) return null
        return KitchenBatch(owner, recipe, now, stage = stage + 1, priorHits = marks, quality = quality)
    }

    // The existing one-off time saving must never jump over either cue.
    fun beat(now: Long): KitchenBeat? {
        val age = now - start
        if (age !in 0L..<duration) return null
        val percent = (age * 100 / duration).toInt()
        return KitchenBeat.entries.firstOrNull { hits and it.bit == 0 && percent in it.window }
    }

    fun hit(player: UUID, now: Long, target: KitchenBeat) =
        if (owner == player && beat(now) == target) copy(hits = hits or target.bit) else this

    fun dish(): ItemStack {
        check(next == null) { "A tray is not a serving" }
        return KitchenFood.serve(recipe, marks, quality)
    }

    fun encode(): String {
        val order = "$owner|${recipe.name}|$start|${if (stirred) 1 else 0}"
        if (recipe.stages.size > 1 || quality > 0) return "3|$order|$hits|$stage|$priorHits|$quality"
        return if (hits == 0) "1|$order" else "2|$order|$hits"
    }

    companion object {
        fun read(raw: String): KitchenBatch? {
            if (raw.length > 200) return null
            val fields = raw.split('|', limit = 10)
            val hits = when {
                fields.size == 5 && fields[0] == "1" -> 0
                fields.size == 6 && fields[0] == "2" || fields.size == 9 && fields[0] == "3" ->
                    fields[5].toIntOrNull()?.takeIf { it in 0..3 } ?: return null
                else -> return null
            }
            if (fields[4] !in listOf("0", "1")) return null
            val owner = runCatching { UUID.fromString(fields[1]) }.getOrNull() ?: return null
            val recipe = KitchenRecipe.entries.find { it.name == fields[2] } ?: return null
            val start = fields[3].toLongOrNull()?.takeIf { it > 0 } ?: return null
            if (fields[0] != "3" && recipe.stages.size > 1) return null
            val stage = fields.getOrNull(6)?.let { it.toIntOrNull() ?: return null } ?: 0
            val prior = fields.getOrNull(7)?.let { it.toIntOrNull() ?: return null } ?: 0
            if (stage !in recipe.stages.indices || prior !in 0..stage * KitchenBeat.entries.size) return null
            val quality = fields.getOrNull(8)?.let { it.toIntOrNull() ?: return null } ?: 0
            if (quality !in 0..recipe.maxQuality) return null
            return KitchenBatch(owner, recipe, start, fields[4] == "1", hits, stage, prior, quality)
        }
    }
}

/** One receipt per uncollected meal, kept alongside the player's inventory on Survival. */
internal object KitchenReceipt {
    private fun key(root: UUID) = NamespacedKey("arcgarden", "meal_$root")
    private val format = PersistentDataType.STRING
    private val tasted = NamespacedKey("arcgarden", "cooked")

    fun cooked(player: Player): Set<String> {
        if (!player.persistentDataContainer.has(tasted, format)) return emptySet()
        val known = player.persistentDataContainer.get(tasted, format)?.split(',').orEmpty()
        return KitchenRecipe.entries.map { it.name }.filterTo(mutableSetOf()) { it in known }
    }

    fun record(player: Player, recipe: KitchenRecipe) {
        if (player.persistentDataContainer.has(tasted) && !player.persistentDataContainer.has(tasted, format)) return
        val known = cooked(player)
        if (recipe.name !in known) player.persistentDataContainer.set(tasted, format, (known + recipe.name).joinToString(","))
    }


    fun has(player: Player, root: UUID) = player.persistentDataContainer.has(key(root))

    fun read(player: Player, root: UUID): KitchenBatch? {
        val tags = player.persistentDataContainer
        if (!tags.has(key(root), format)) return null
        return tags.get(key(root), format)?.let(KitchenBatch::read)?.takeIf { it.owner == player.uniqueId }
    }

    fun save(player: Player, root: UUID, batch: KitchenBatch) =
        player.persistentDataContainer.set(key(root), format, batch.encode())

    fun remove(player: Player, root: UUID) = player.persistentDataContainer.remove(key(root))
}
