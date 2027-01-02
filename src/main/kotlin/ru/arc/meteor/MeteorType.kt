package ru.arc.meteor

import net.kyori.adventure.text.Component
import net.kyori.adventure.text.format.TextColor
import org.bukkit.Material
import kotlin.random.Random

internal enum class MeteorType(
    val id: String,
    val title: String,
    val color: Int,
    val chance: Int,
    val tactic: String,
    val bonus: Material,
    val bonusChance: Int,
) {
    EMBER("ember", "Огненный метеор", 0xffaa52, 50, "Берегитесь булавы Владыки.",
        Material.NETHERITE_UPGRADE_SMITHING_TEMPLATE, 12),
    FROST("frost", "Ледяной метеор", 0x80e8ff, 35, "Победите Владыку, чтобы расколоть броню отряда.",
        Material.ENCHANTED_GOLDEN_APPLE, 15),
    VOID("void", "Метеор Бездны", 0xce9bff, 15, "Гибель каждого стража усиливает остальных.",
        Material.ELYTRA, 10),
    ;

    fun description(): Component {
        val loot = when (this) {
            EMBER -> "Кирка или лук, незеритовый лом, огненные стержни, золотые яблоки и зачарованная шкатулка."
            FROST -> "Ботинки или трезубец, алмазы, синий лёд, заряды ветра и мастерская шкатулка."
            VOID -> "Меч или арбалет, панцири шалкера, жемчуг Эндера, тотем и мастерская шкатулка."
        }
        return Component.text("$title · $id · $chance%", TextColor.color(color))
            .append(Component.text("\n$loot\nБонус $bonusChance% · ", TextColor.color(0xffe6ce)))
            .append(Component.translatable(bonus.translationKey()))
    }

    companion object {
        fun fromRoll(roll: Int): MeteorType {
            require(roll in 0..99)
            var cursor = roll
            return entries.first { type ->
                cursor -= type.chance
                cursor < 0
            }
        }

        fun random(): MeteorType = fromRoll(Random.nextInt(100))
    }
}
