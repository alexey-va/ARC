package ru.arc.garden

import net.kyori.adventure.text.Component
import net.kyori.adventure.text.format.TextColor
import net.kyori.adventure.text.format.TextDecoration
import org.bukkit.Material
import org.bukkit.NamespacedKey
import org.bukkit.entity.Player
import org.bukkit.persistence.PersistentDataType
import org.bukkit.inventory.ItemStack
import java.util.UUID

/** An order is only a preview. Bind each choice (especially a trophy) to the exact slot and metadata. */
internal data class KitchenChoice(val id: String, val slot: Int, val item: ItemStack)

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
) {
    private val duration get() = recipe.station.seconds * 1000L
    private fun elapsed(now: Long) = (now - start).coerceAtLeast(0L) + (if (stirred) duration / 4 else 0L)
    fun progress(now: Long) = (elapsed(now).toDouble() / duration).coerceAtMost(1.0)
    fun left(now: Long) = ((duration - elapsed(now) + 999L) / 1000L).coerceAtLeast(0L)
    fun canStir(now: Long) = !stirred && progress(now) in 0.30..0.80
    fun stir(now: Long) = if (canStir(now)) copy(stirred = true) else this
    fun canServe(player: UUID, now: Long) = left(now) == 0L && owner == player
    fun abandoned(now: Long) = now - start >= 86_400_000L
    val mastered get() = hits == 3

    // The existing one-off time saving must never jump over either cue.
    fun beat(now: Long): KitchenBeat? {
        val age = now - start
        if (age !in 0L..<duration) return null
        val percent = (age * 100 / duration).toInt()
        return KitchenBeat.entries.firstOrNull { hits and it.bit == 0 && percent in it.window }
    }

    fun hit(player: UUID, now: Long, target: KitchenBeat) =
        if (owner == player && beat(now) == target) copy(hits = hits or target.bit) else this

    fun dish() = KitchenFood.serve(recipe).apply {
        if (mastered) editMeta { meta ->
            val mark = Component.text("★ Мастерская подача", TextColor.color(0xffdb87)).decoration(TextDecoration.ITALIC, false)
            meta.lore(meta.lore().orEmpty() + mark)
        }
    }

    fun encode(): String {
        val order = "$owner|${recipe.name}|$start|${if (stirred) 1 else 0}"
        return if (hits == 0) "1|$order" else "2|$order|$hits"
    }

    companion object {
        fun read(raw: String): KitchenBatch? {
            val fields = raw.split('|', limit = 7)
            val hits = when {
                fields.size == 5 && fields[0] == "1" -> 0
                fields.size == 6 && fields[0] == "2" -> fields[5].toIntOrNull()?.takeIf { it in 0..3 } ?: return null
                else -> return null
            }
            if (fields[4] !in listOf("0", "1")) return null
            val owner = runCatching { UUID.fromString(fields[1]) }.getOrNull() ?: return null
            val recipe = KitchenRecipe.entries.find { it.name == fields[2] } ?: return null
            val start = fields[3].toLongOrNull()?.takeIf { it > 0 } ?: return null
            return KitchenBatch(owner, recipe, start, fields[4] == "1", hits)
        }
    }
}

/** One receipt per uncollected meal, kept alongside the player's inventory on Survival. */
internal object KitchenReceipt {
    private fun key(root: UUID) = NamespacedKey("arcgarden", "meal_$root")
    private val format = PersistentDataType.STRING
    private val tasted = NamespacedKey("arcgarden", "cooked")

    fun cooked(player: Player): Set<String> {
        val known = player.persistentDataContainer.get(tasted, format)?.split(',').orEmpty()
        return KitchenRecipe.entries.map { it.name }.filterTo(mutableSetOf()) { it in known }
    }

    fun record(player: Player, recipe: KitchenRecipe) {
        val known = cooked(player)
        if (recipe.name !in known) player.persistentDataContainer.set(tasted, format, (known + recipe.name).joinToString(","))
    }


    fun read(player: Player, root: UUID): KitchenBatch? =
        player.persistentDataContainer.get(key(root), format)?.let(KitchenBatch::read)?.takeIf { it.owner == player.uniqueId }

    fun save(player: Player, root: UUID, batch: KitchenBatch) =
        player.persistentDataContainer.set(key(root), format, batch.encode())

    fun remove(player: Player, root: UUID) = player.persistentDataContainer.remove(key(root))
}
