package ru.arc.eliteloot

import net.kyori.adventure.text.Component
import net.kyori.adventure.text.format.TextColor
import net.kyori.adventure.text.format.TextDecoration
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer
import org.bukkit.NamespacedKey
import org.bukkit.inventory.ItemStack
import org.bukkit.persistence.PersistentDataType
import ru.arc.staffspells.WeaponControl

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
private fun ItemStack.bladeString(key: NamespacedKey): String? {
    val data = persistentDataContainer
    return if (data.has(key, PersistentDataType.STRING)) data.get(key, PersistentDataType.STRING) else null
}

internal fun bladeStyle(item: ItemStack): BladeStyle? {
    val id = item.bladeString(bladeStyleKey) ?: return null
    return BladeStyle.entries.firstOrNull { it.id == id }
}

internal fun bladeSerial(item: ItemStack): String? = item.bladeString(bladeSerialKey)

/** Match only whole, previously issued ARC blocks. A legacy renderer can change their colours. */
private fun previousBladeLore(style: BladeStyle): List<List<String>> {
    val common = listOf(style.title, "Каждый 3-й удар по элите +12% урона", "Заряд от 90%, пауза до 3 с")
    return listOf(
        common + "Бей одним мечом. Цель можно менять.",
        common + listOf(
            "Q  ${style.art} · ${style.cooldownSeconds} с",
            "3 попадания  Пробуждают следующий Q",
            "F  Парирование · 0,35 с · откат 8 с",
            "ЛКМ  Ответ обидчику за 2 с · +45%",
        ),
    )
}

private val bladeLore = BladeStyle.entries.associateWith { style ->
    val accent = TextColor.color(style.color)
    val prose = TextColor.color(0xE2E8F0)
    val move = when (style) {
        BladeStyle.RIFT -> "Рывок сквозь ${style.targets} цели"
        BladeStyle.PHOENIX -> "Прыжок и огненный удар"
        BladeStyle.LOTUS -> "Замедляет до ${style.targets} врагов"
        BladeStyle.WOLF -> "Броски к ${style.targets} целям подряд"
        BladeStyle.DRAGON -> "Стягивает до ${style.targets} врагов"
    }
    fun action(key: WeaponControl, effect: String, value: String) = key.icon
        .append(Component.text(" $effect ", prose)).append(Component.text(value, accent))
    listOf(
        Component.text(style.title, accent),
        action(WeaponControl.Q, "$move ·", "откат ${style.cooldownSeconds} с"),
        action(WeaponControl.F, "Парирование 0,35 с ·", "откат 8 с"),
        action(WeaponControl.LMB, "Ответ нападавшему за 2 с ·", "+45%"),
        Component.empty(),
        Component.text("3-й удар по элите ", prose).append(Component.text("+12%", accent))
            .append(Component.text(" · затем приём ", prose)).append(Component.text("+35%", accent)),
        Component.text("Заряд от 90% · пауза до 3 с", TextColor.color(0xBDCADA)),
    ).map { it.decoration(TextDecoration.ITALIC, false) }
}

/** Only an assigned blade owns this exact block. Native lore may have round-tripped through legacy colors. */
internal fun renderBladeLore(item: ItemStack, removeOnly: Boolean = false) {
    val style = bladeStyle(item) ?: return
    // The test sword already carries its style in the display name.
    val block = bladeLore.getValue(style).let {
        if (item.persistentDataContainer.has(testBladeKey, PersistentDataType.BYTE)) it.drop(1) else it
    }
    val plain = PlainTextComponentSerializer.plainText()
    item.editMeta { meta ->
        val lines = meta.lore().orEmpty().toMutableList()
        for (known in previousBladeLore(style) + listOf(block.map(plain::serialize))) {
            val at = (lines.size - known.size downTo 0).firstOrNull { start ->
                known.indices.all { i -> plain.serialize(lines[start + i]) == known[i] }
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
