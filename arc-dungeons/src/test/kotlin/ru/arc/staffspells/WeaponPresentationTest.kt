package ru.arc.staffspells

import io.kotest.core.spec.style.FreeSpec
import io.kotest.matchers.shouldBe
import net.kyori.adventure.text.Component
import net.kyori.adventure.text.TextComponent
import net.kyori.adventure.text.TranslatableComponent
import net.kyori.adventure.text.format.NamedTextColor
import net.kyori.adventure.text.format.Style
import net.kyori.adventure.text.format.TextDecoration
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer
import org.bukkit.configuration.file.YamlConfiguration
import ru.arc.eliteloot.BladeStyle
import ru.arc.paper.testing.MockBukkitTestRuntime

/** Load authored strings, excluding only the optional ItemsAdder model lookup. */
internal fun bundledStaffPresentation(): StaffSpellConfig {
    val source = requireNotNull(WeaponPresentationTest::class.java.getResourceAsStream("/modules/staff-spells.yml"))
    val yaml = source.bufferedReader().use { YamlConfiguration.loadConfiguration(it) }
    val values = yaml.getKeys(true).filter { yaml.isString(it) && !it.endsWith(".skin") }
        .associateWith { requireNotNull(yaml.getString(it)) }
    return StaffSpellConfig(StaffTestConfig(values))
}

internal fun controlKeys(component: Component): List<String> = buildList {
    if (component is TranslatableComponent && component.key().startsWith("arc.ui.control.")) {
        add(component.key().removePrefix("arc.ui.control."))
    }
    component.children().forEach { addAll(controlKeys(it)) }
}

class WeaponPresentationTest : FreeSpec({
    val plain = PlainTextComponentSerializer.plainText()

    "all weapon controls use one untinted pack glyph and have a readable fallback" {
        val expected = mapOf("lmb" to "🂠", "rmb" to "🂡", "shift" to "\uE53D", "q" to "\uE53E", "f" to "\uE5B5")
        WeaponControl.entries.forEach { control ->
            val icon = control.icon as TranslatableComponent
            icon.fallback() shouldBe control.fallback
            plain.serialize(icon) shouldBe control.fallback
            val bitmap = icon.arguments().single().value() as TextComponent
            bitmap.content() shouldBe expected.getValue(controlKeys(icon).single())
            bitmap.font() shouldBe Style.DEFAULT_FONT
            bitmap.color() shouldBe NamedTextColor.WHITE
            bitmap.decoration(TextDecoration.ITALIC) shouldBe TextDecoration.State.FALSE
            bitmap.decoration(TextDecoration.BOLD) shouldBe TextDecoration.State.FALSE
        }
    }

    "admin, duel and elite staves share one compact control block without leaked templates" {
        MockBukkitTestRuntime.open().use {
            val config = bundledStaffPresentation()
            config.eliteStaffLore(StaffSpell.INFERNO) shouldBe listOf(config.text("retired"))
            val expected = listOf(emptyList(), listOf("rmb"), listOf("shift", "rmb"),
                listOf("q"), listOf("f"), listOf("lmb"), listOf("shift", "lmb"))
            for (spell in StaffSpell.available) {
                val rows = config.eliteStaffLore(spell)
                rows.map(::controlKeys) shouldBe expected
                val texts = rows.map(plain::serialize)
                texts.first() shouldBe ""
                texts.drop(1).all { it.isNotBlank() && '<' !in it && '\n' !in it && ".lore." !in it } shouldBe true
                texts[5].contains(if (staffHasHeavyGuard(spell)) "3 удара за 1,6 с" else "2 удара за 1,2 с") shouldBe true
                for ((stack, label) in listOf(config.item(spell) to "Пробный посох",
                    config.duelItem(spell) to "Только в активной дуэли")) {
                    val meta = stack.itemMeta
                    val lore = requireNotNull(meta.lore())
                    lore.dropLast(1) shouldBe rows
                    plain.serialize(lore.last()) shouldBe label
                    (lore + requireNotNull(meta.displayName())).all { line ->
                        line.decoration(TextDecoration.ITALIC) == TextDecoration.State.FALSE
                    } shouldBe true
                }
            }
        }
    }

    "both weapon HUDs keep the active gesture and a live counter replaces the parry hint" {
        val config = bundledStaffPresentation()
        val spell = StaffSpell.GRAVITY
        controlKeys(config.staffHudReady(spell, true)) shouldBe listOf("shift", "rmb")
        val held = StaffSpellHudState(spell, false, StaffSpellHudPhase.CHANNEL)
        controlKeys(config.staffHudBossbar(held)) shouldBe listOf("rmb")
        plain.serialize(config.staffHudBossbar(held)) shouldBe "ПКМ Бросить глыбу"
        plain.serialize(config.staffHudBossbar(held.copy(phase = StaffSpellHudPhase.COOLDOWN, remainingTicks = 18))) shouldBe
            "ПКМ Ещё 0.9 с"
        plain.serialize(config.staffHudBossbar(held.copy(spell = StaffSpell.ICICLE, phase = StaffSpellHudPhase.CHARGING,
            progress = 0.55))) shouldBe "ПКМ Заряд 55%"
        controlKeys(config.hotkeyHud(StaffHotkeyHudState(0, 9, "Бросить цель"))) shouldBe listOf("q", "f")
        val unavailable = config.hotkeyUnavailable(StaffSpell.MARK, StaffHotkey.Q)
        plain.serialize(unavailable) shouldBe "Q Приём недоступен · Гравитационная привязь"
        plain.serialize(unavailable.hoverEvent()!!.value() as Component) shouldBe "Разрыв привязи ранит врага"
        controlKeys(config.defense(spell, false, 3.0, allAround = true)) shouldBe listOf("shift", "lmb")
        for (style in BladeStyle.entries) for (bossbar in listOf(false, true)) {
            val state = BladeHudState(BladeGrip(style, "fixture", 0), hits = 2)
            val ready = bladeHudText(state, bossbar)
            controlKeys(ready) shouldBe listOf("q", "f")
            plain.serialize(ready).contains("2/3") shouldBe true
            plain.serialize(ready).lines().size shouldBe if (bossbar) 1 else 2
            val counter = bladeHudText(state.copy(awakened = true, counterTicks = 28, qTicks = 12), bossbar)
            controlKeys(counter) shouldBe listOf("q", "lmb")
            plain.serialize(counter).contains("+35%") shouldBe true
            plain.serialize(counter).contains(if (bossbar) "Ответ +45% 1.4 с" else "Контрудар +45%  1.4 с") shouldBe true
        }
    }
})
