package ru.arc.staffspells

import net.kyori.adventure.text.Component
import net.kyori.adventure.text.format.NamedTextColor
import net.kyori.adventure.text.format.ShadowColor
import net.kyori.adventure.text.format.Style
import net.kyori.adventure.text.format.TextColor
import net.kyori.adventure.text.format.TextDecoration
import java.util.Locale

/** Pack translations render one bitmap. The fallback stays readable on clients without the pack.
 * ArcEvents' compact mouse sprites have no baked-in key names. */
internal enum class WeaponControl(val fallback: String, glyph: String) {
    LMB("ЛКМ", "🂠"), RMB("ПКМ", "🂡"), SHIFT("Shift", "\uE53D"), Q("Q", "\uE53E"), F("F", "\uE5B5");

    private val bitmap = Component.text(glyph, NamedTextColor.WHITE).font(Style.DEFAULT_FONT)
        .decoration(TextDecoration.ITALIC, false).decoration(TextDecoration.BOLD, false)
        .shadowColor(ShadowColor.none())

    val icon = withFallback(fallback)

    fun withFallback(label: String): Component =
        Component.translatable("arc.ui.control.${name.lowercase(Locale.ROOT)}", label, bitmap)
            .color(TextColor.color(0x73D9FF)).decoration(TextDecoration.ITALIC, false)
            .decoration(TextDecoration.BOLD, false)
}

private val weaponStatus = TextColor.color(0xBDCADA)
private val weaponAccent = TextColor.color(0xFFE7A3)

internal fun bladeHudText(state: BladeHudState, bossbar: Boolean): Component {
    val accent = TextColor.color(state.style.color)
    val gap = if (bossbar) " " else "  "
    fun time(ticks: Int) = if (ticks <= 0) "" else gap + String.format(Locale.ROOT, "%.1f с", ticks / 20.0)
    val charge = if (state.awakened) "+35%" else "${state.hits}/3"
    val attack = WeaponControl.Q.icon
        .append(Component.text(" ${state.style.art}", accent))
        .append(Component.text("$gap$charge", if (state.awakened) weaponAccent else weaponStatus))
        .append(Component.text(time(state.qTicks), weaponStatus))
    val defense = when {
        state.counterTicks > 0 -> WeaponControl.LMB.icon
            .append(Component.text(if (bossbar) " Ответ +45%" else " Контрудар +45%", weaponAccent))
            .append(Component.text(time(state.counterTicks), weaponStatus))
        state.guarding -> WeaponControl.F.icon.append(Component.text(" Блок активен", weaponAccent))
        else -> WeaponControl.F.icon.append(Component.text(" Парирование", accent))
            .append(Component.text(time(state.fTicks), weaponStatus))
    }
    return attack.append(if (bossbar) Component.text("   ") else Component.newline()).append(defense)
}
