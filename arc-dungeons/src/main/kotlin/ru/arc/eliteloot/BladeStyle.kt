package ru.arc.eliteloot

import net.kyori.adventure.text.Component
import net.kyori.adventure.text.format.TextColor
import net.kyori.adventure.text.format.TextDecoration
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer
import org.bukkit.NamespacedKey
import org.bukkit.inventory.ItemStack
import org.bukkit.persistence.PersistentDataType

internal enum class BladeStyle(
    val id: String, val title: String, val color: Int, val glyph: String,
    val art: String, val cooldownSeconds: Int, val targets: Int, val primary: Double, val secondary: Double,
) {
    RIFT("rift", "Ночной разлом", 0xD5A1FF, "☽", "Тысяча разрезов", 9, 3, 1.32, .58),
    PHOENIX("phoenix", "Жар-птица", 0xFFAB54, "☀", "Пылающее падение", 13, 4, 1.48, 1.03),
    LOTUS("lotus", "Ледяной лотос", 0x8EEFFF, "❄", "Абсолютный ноль", 12, 4, 1.08, .65),
    WOLF("wolf", "Грозовой волк", 0x81ACFF, "⚡", "Дикая охота", 10, 3, 1.23, .82),
    DRAGON("dragon", "Нефритовый дракон", 0x6CE4AA, "◆", "Объятия дракона", 14, 4, 1.36, .79),
}

internal val bladeStyleKey = NamespacedKey("arc", "elite_blade_style")
internal val bladeSerialKey = NamespacedKey("arc", "elite_blade_serial")

// Combat reads the Paper PDC view. Reading an old item must never create an identity or roll a style.
internal fun bladeStyle(item: ItemStack): BladeStyle? {
    val id = item.persistentDataContainer.get(bladeStyleKey, PersistentDataType.STRING) ?: return null
    return BladeStyle.entries.firstOrNull { it.id == id }
}

internal fun bladeSerial(item: ItemStack): String? =
    item.persistentDataContainer.get(bladeSerialKey, PersistentDataType.STRING)

private val oldBladeLore = BladeStyle.entries.associateWith { style ->
    val accent = TextColor.color(style.color)
    val prose = TextColor.color(0xE2E8F0)
    listOf(
        Component.text(style.title, accent),
        Component.text("Каждый 3-й удар по элите ", prose)
            .append(Component.text("+12% урона", accent)),
        Component.text("Заряд от ", prose).append(Component.text("90%", accent))
            .append(Component.text(", пауза до ", prose)).append(Component.text("3 с", accent)),
        Component.text("Бей одним мечом. Цель можно менять.", prose),
    ).map { it.decoration(TextDecoration.ITALIC, false) }
}

private val bladeLore = BladeStyle.entries.associateWith { style ->
    val accent = TextColor.color(style.color)
    val prose = TextColor.color(0xE2E8F0)
    fun line(key: String, value: String) = Component.text(key, accent).append(Component.text(value, prose))
        .decoration(TextDecoration.ITALIC, false)
    oldBladeLore.getValue(style).take(3) + listOf(
        line("Q  ", "${style.art} · ${style.cooldownSeconds} с"),
        line("3 попадания  ", "Пробуждают следующий Q"),
        line("F  ", "Парирование · 0,35 с · откат 8 с"),
        line("ЛКМ  ", "Ответ обидчику за 2 с · +45%"),
    )
}

/** Only an assigned blade owns this exact block. Native lore may have round-tripped through legacy colors. */
internal fun renderBladeLore(item: ItemStack, removeOnly: Boolean = false) {
    val style = bladeStyle(item) ?: return
    val block = bladeLore.getValue(style)
    val plain = PlainTextComponentSerializer.plainText()
    item.editMeta { meta ->
        val lines = meta.lore().orEmpty().toMutableList()
        for (known in listOf(block, oldBladeLore.getValue(style))) {
            val at = (lines.size - known.size downTo 0).firstOrNull { start ->
                known.indices.all { i -> plain.serialize(lines[start + i]) == plain.serialize(known[i]) }
            } ?: continue
            lines.subList(at, at + known.size).clear()
            if (at > 0 && plain.serialize(lines[at - 1]).isBlank()) lines.removeAt(at - 1)
        }
        if (!removeOnly) {
            if (lines.isEmpty() || plain.serialize(lines.last()).isNotBlank())
                lines += Component.empty().decoration(TextDecoration.ITALIC, false)
            lines += block
        }
        meta.lore(lines)
    }
}
