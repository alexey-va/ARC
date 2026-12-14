package ru.arc.garden

import com.flowpowered.nbt.StringTag
import dev.lone.itemsadder.api.CustomStack
import net.kyori.adventure.text.Component
import net.kyori.adventure.text.format.TextColor
import net.kyori.adventure.text.format.TextDecoration
import net.momirealms.customcrops.api.core.world.CustomCropsBlockState
import org.bukkit.Material
import org.bukkit.NamespacedKey
import org.bukkit.entity.Player
import org.bukkit.inventory.ItemStack
import org.bukkit.persistence.PersistentDataType

internal const val BRUSH_ID = "customcrops:garden_brush"
internal const val SHEARS_ID = "customcrops:garden_shears"

internal fun itemId(stack: ItemStack?): String? =
    when (stack?.type) {
        Material.PAPER, Material.GOLDEN_HORSE_ARMOR -> CustomStack.byItemStack(stack)?.namespacedID
        else -> null
    }

internal object GardenSeeds {
    private val marker = NamespacedKey("arcgarden", "variety")
    private const val CULTIVAR = "arcgarden:variety"
    private const val POLLINATED = "arcgarden:pollinated"

    fun marked(seed: ItemStack) = seed.hasItemMeta() && seed.itemMeta.persistentDataContainer.has(marker)
    fun unknown(state: CustomCropsBlockState, planted: GardenVariety?, pending: GardenVariety?) =
        (planted == null && state.get(CULTIVAR) != null) || (pending == null && state.get(POLLINATED) != null)

    fun planted(state: CustomCropsBlockState, species: GardenSpecies) = read(state, CULTIVAR, species)
    fun pending(state: CustomCropsBlockState, species: GardenSpecies) = read(state, POLLINATED, species)
    fun pollinate(state: CustomCropsBlockState, child: GardenVariety) {
        state.set(POLLINATED, StringTag(POLLINATED, child.encode()))
    }
    fun clearPollen(state: CustomCropsBlockState) { state.remove(POLLINATED) }

    fun plant(state: CustomCropsBlockState, seed: ItemStack, species: GardenSpecies): GardenVariety? {
        val variety = from(seed, species) ?: return null
        state.set(CULTIVAR, StringTag(CULTIVAR, variety.encode()))
        return variety
    }

    private fun read(state: CustomCropsBlockState, key: String, species: GardenSpecies) =
        GardenVariety.decode((state.get(key) as? StringTag)?.value, species)

    private fun from(stack: ItemStack, species: GardenSpecies): GardenVariety? {
        if (stack.type != Material.PAPER || !stack.hasItemMeta()) return null
        val tags = stack.itemMeta.persistentDataContainer
        if (!tags.has(marker, PersistentDataType.STRING)) return null
        val encoded = tags.get(marker, PersistentDataType.STRING) ?: return null
        if (itemId(stack) != species.seedId) return null
        return GardenVariety.decode(encoded, species)
    }

    private fun held(player: Player): GardenVariety? {
        val stack = player.inventory.itemInMainHand
        val id = itemId(stack) ?: return null
        val species = GardenSpecies.entries.firstOrNull { it.seedId == id } ?: return null
        return from(stack, species)?.takeIf { it.author == player.uniqueId }
    }

    fun heldName(player: Player) = held(player)?.name

    fun rename(player: Player, before: String, proposed: String): Boolean {
        val updated = held(player)?.rename(player.uniqueId, before, proposed) ?: return false
        val seed = player.inventory.itemInMainHand.clone()
        decorate(seed, updated)
        player.inventory.setItemInMainHand(seed)
        return true
    }

    fun create(child: GardenVariety): ItemStack? {
        val stack = CustomStack.getInstance(child.species.seedId)?.itemStack?.clone() ?: return null
        if (itemId(stack) != child.species.seedId) return null
        stack.amount = 1
        decorate(stack, child)
        return stack
    }

    private fun decorate(seed: ItemStack, variety: GardenVariety) {
        fun literal(value: String, color: Int) = Component.text(value, TextColor.color(color))
            .decoration(TextDecoration.ITALIC, false)
        val meta = seed.itemMeta
        meta.persistentDataContainer.set(marker, PersistentDataType.STRING, variety.encode())
        meta.customName(literal("${variety.species.seedTitle} «${variety.name}»", 0xD5F392))
        meta.lore(listOf(
            literal("Сорт «${variety.name}»", 0xD5F392),
            literal("Вывел садовод ", 0xB4C7BC).append(literal(variety.breeder, 0xFFE0A0)),
            literal("✿  ", variety.pigment.rgb).append(literal(variety.pigment.hue, variety.pigment.rgb))
                .append(variety.accent?.let { literal(" + ${it.hue}", it.rgb) } ?: Component.empty())
                .append(literal("  •  ${variety.species.pattern}", 0xE2DFD1)),
            Component.empty(),
            literal("Секатор сохранит сорт для новой посадки.", 0xB4C7BC),
            literal("/garden  •  Садовая книга", 0xA8DC98),
        ))
        seed.itemMeta = meta
    }
}
