package ru.arc.garden

import org.bukkit.potion.PotionEffectType
import ru.arc.garden.KitchenEffect.FIRE_RESISTANCE
import ru.arc.garden.KitchenEffect.HASTE
import ru.arc.garden.KitchenEffect.JUMP_BOOST
import ru.arc.garden.KitchenEffect.NIGHT_VISION
import ru.arc.garden.KitchenEffect.SPEED
import ru.arc.garden.KitchenEffect.WATER_BREATHING

// The recipe book and grade calculation do not need a live Bukkit effect registry.
internal enum class KitchenEffect(val title: String, private val resolve: () -> PotionEffectType) {
    HASTE("Спешка", { PotionEffectType.HASTE }),
    SPEED("Скорость", { PotionEffectType.SPEED }),
    NIGHT_VISION("Ночное зрение", { PotionEffectType.NIGHT_VISION }),
    WATER_BREATHING("Подводное дыхание", { PotionEffectType.WATER_BREATHING }),
    FIRE_RESISTANCE("Огнестойкость", { PotionEffectType.FIRE_RESISTANCE }),
    JUMP_BOOST("Прыгучесть", { PotionEffectType.JUMP_BOOST });

    val type: PotionEffectType get() = resolve()
}

internal data class KitchenBenefits(val minutes: Int, val effects: List<KitchenEffect>, val grade: String)

// Apple trees drop vanilla apples. Only the other crops can carry a silver or gold star.
internal val KitchenRecipe.maxQuality: Int
    get() = if (ingredients.any { it != "apple" && it in GardenRules.crops }) 2 else 0

internal fun KitchenRecipe.benefits(marks: Int, quality: Int = 0): KitchenBenefits {
    val maximum = stages.size * KitchenBeat.entries.size
    require(marks in 0..maximum)
    require(quality in 0..2)
    val (grade, base) = when (marks) {
        0 -> "Домашнее" to 8
        maximum -> "Мастерское" to 25
        else -> "Отличное" to 15
    }
    val minutes = base + 2 * (stages.size - 1) + 2 * quality
    return KitchenBenefits(minutes, mealEffects(), grade)
}

private fun KitchenRecipe.mealEffects(): List<KitchenEffect> = when (this) {
    KitchenRecipe.PERCH_SOUP -> listOf(WATER_BREATHING)
    KitchenRecipe.COMPOTE -> listOf(NIGHT_VISION)
    KitchenRecipe.CHOWDER -> listOf(HASTE)
    KitchenRecipe.CARP -> listOf(FIRE_RESISTANCE)
    KitchenRecipe.SARDINE -> listOf(WATER_BREATHING)
    KitchenRecipe.EGGPLANT -> listOf(FIRE_RESISTANCE)
    KitchenRecipe.TARTARE -> listOf(SPEED)
    KitchenRecipe.FRUIT -> listOf(SPEED)
    KitchenRecipe.SLAW -> listOf(JUMP_BOOST)

    KitchenRecipe.STURGEON_BROTH -> listOf(HASTE)
    KitchenRecipe.GOLDEN_CHOWDER -> listOf(NIGHT_VISION)
    KitchenRecipe.STEWED_MULLET -> listOf(WATER_BREATHING)
    KitchenRecipe.EGG_DROP_SOUP -> listOf(JUMP_BOOST)
    KitchenRecipe.VOID_SOUP -> listOf(NIGHT_VISION)
    KitchenRecipe.RAGOUT -> listOf(HASTE)
    KitchenRecipe.CHERRY_JAM -> listOf(SPEED)
    KitchenRecipe.CORN_CAKES -> listOf(JUMP_BOOST)
    KitchenRecipe.PIKE_CUTLETS -> listOf(JUMP_BOOST)
    KitchenRecipe.CANDIED_PINEAPPLE -> listOf(SPEED)
    KitchenRecipe.OCTOPUS_SALAD -> listOf(WATER_BREATHING)
    KitchenRecipe.CABBAGE_ROLLS -> listOf(NIGHT_VISION)
    KitchenRecipe.HONEY_APPLE -> listOf(SPEED)
    KitchenRecipe.GLAZED_SNAPPER -> listOf(WATER_BREATHING)
    KitchenRecipe.OCTOPUS_BURGER -> listOf(WATER_BREATHING, HASTE)
    KitchenRecipe.FISH_ZRAZY -> listOf(HASTE, FIRE_RESISTANCE)
    KitchenRecipe.CHERRY_TOAST -> listOf(NIGHT_VISION, SPEED)

    KitchenRecipe.TUNA_STEAK -> listOf(SPEED)
    KitchenRecipe.CHARRED_CATFISH -> listOf(FIRE_RESISTANCE)
    KitchenRecipe.GRAPE_STURGEON -> listOf(JUMP_BOOST)
    KitchenRecipe.GRILLED_SUNFISH -> listOf(FIRE_RESISTANCE)
    KitchenRecipe.HONEY_CORN -> listOf(HASTE)
    KitchenRecipe.HOP_BREAD -> listOf(HASTE)
    KitchenRecipe.CLAFOUTIS -> listOf(JUMP_BOOST)
    KitchenRecipe.BRUSCHETTA -> listOf(HASTE)
    KitchenRecipe.SMOKY_SOUP -> listOf(FIRE_RESISTANCE)
    KitchenRecipe.PEPPER_SOUP -> listOf(FIRE_RESISTANCE)
    KitchenRecipe.WOODSKIP_SALAD -> listOf(JUMP_BOOST)
    KitchenRecipe.SNAPPER_TACO -> listOf(WATER_BREATHING)
    KitchenRecipe.SALMON_TOAST -> listOf(NIGHT_VISION)
    KitchenRecipe.EGGPLANT_DIP -> listOf(JUMP_BOOST)
    KitchenRecipe.FISH_SOLYANKA -> listOf(FIRE_RESISTANCE, JUMP_BOOST)
    KitchenRecipe.SHCHI -> listOf(HASTE, NIGHT_VISION)
    KitchenRecipe.LAYERED_PERCH -> listOf(JUMP_BOOST, WATER_BREATHING)

    KitchenRecipe.VOID_SASHIMI -> listOf(NIGHT_VISION)
    KitchenRecipe.SNAPPER_CEVICHE -> listOf(FIRE_RESISTANCE)
    KitchenRecipe.MULLET_HEH -> listOf(NIGHT_VISION)
    KitchenRecipe.BLUE_JELLYFISH -> listOf(WATER_BREATHING)
    KitchenRecipe.PINK_SALAD -> listOf(JUMP_BOOST)
    KitchenRecipe.SARDINE_SANDWICH -> listOf(WATER_BREATHING)
    KitchenRecipe.HONEY_BERRIES -> listOf(SPEED)
    KitchenRecipe.STUFFED_CABBAGE -> listOf(NIGHT_VISION)
    KitchenRecipe.STUFFED_PEPPER -> listOf(FIRE_RESISTANCE)
    KitchenRecipe.DRANIKI -> listOf(HASTE)
    KitchenRecipe.VARENYKY -> listOf(SPEED)
    KitchenRecipe.NOODLE_SOUP -> listOf(NIGHT_VISION)
    KitchenRecipe.PIZZA -> listOf(HASTE)
    KitchenRecipe.GOLDEN_SKEWERS -> listOf(FIRE_RESISTANCE)
    KitchenRecipe.APPLE_PIE -> listOf(SPEED, JUMP_BOOST)
    KitchenRecipe.PIKE_PIE -> listOf(WATER_BREATHING, NIGHT_VISION)
    KitchenRecipe.BOUILLABAISSE -> listOf(SPEED, FIRE_RESISTANCE)
}
