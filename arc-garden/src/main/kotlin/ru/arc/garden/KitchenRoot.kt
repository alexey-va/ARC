package ru.arc.garden

import org.bukkit.Location
import org.bukkit.NamespacedKey
import org.bukkit.block.TileState
import org.bukkit.entity.Entity
import org.bukkit.persistence.PersistentDataContainer
import org.bukkit.persistence.PersistentDataType
import java.util.UUID

private val mealKey = NamespacedKey("arcgarden", "meal")
private val rootKey = NamespacedKey("arcgarden", "meal_root")
private val string = PersistentDataType.STRING

/** A missing order is null. An unreadable one stays occupied and cannot be overwritten by a new order. */
internal sealed interface KitchenRoot {
    val uniqueId: UUID
    val location: Location
    val isValid: Boolean
    fun stored(): String?
    fun write(order: KitchenBatch?): Boolean
}

private fun PersistentDataContainer.meal() = when {
    !has(mealKey) -> null
    has(mealKey, string) -> get(mealKey, string)
    else -> ""
}

private fun PersistentDataContainer.saveMeal(order: KitchenBatch?) {
    if (order == null) remove(mealKey) else set(mealKey, string, order.encode())
}

internal class KitchenFurniture(val entity: Entity) : KitchenRoot {
    override val uniqueId get() = entity.uniqueId
    override val location get() = entity.location
    override val isValid get() = entity.isValid
    override fun stored() = entity.persistentDataContainer.meal()
    override fun write(order: KitchenBatch?): Boolean {
        if (!isValid) return false
        entity.persistentDataContainer.saveMeal(order)
        return true
    }
}

/** A receipt belongs to one installation, never just to its coordinates. Install its ID with the first paid meal. */
internal class KitchenWorktop(val module: BrewModule) : KitchenRoot {
    private fun data() = (module.block.getState(false) as? TileState)?.persistentDataContainer
    private val savedId = data()?.takeIf { it.has(rootKey, string) }?.get(rootKey, string)
    private var identified = savedId != null
    override val uniqueId = savedId?.let { runCatching { UUID.fromString(it) }.getOrNull() } ?: UUID.randomUUID()
    override val location get() = module.base.clone()
    override val isValid get() = module.valid()

    private fun PersistentDataContainer.matches() = when {
        has(rootKey, string) -> get(rootKey, string) == uniqueId.toString()
        else -> !has(rootKey) && !has(mealKey) && !identified
    }

    override fun stored(): String? {
        if (!isValid) return ""
        val tags = data() ?: return ""
        return if (tags.matches()) tags.meal() else ""
    }

    override fun write(order: KitchenBatch?): Boolean {
        if (!isValid || module.demo || module.corrupt || order != null && order.recipe.station != module.type.kitchen) return false
        val state = module.block.state as? TileState ?: return false
        val tags = state.persistentDataContainer
        if (!tags.matches()) return false
        tags.set(rootKey, string, uniqueId.toString())
        tags.saveMeal(order)
        if (!state.update(false, false)) return false
        identified = true
        return true
    }
}
