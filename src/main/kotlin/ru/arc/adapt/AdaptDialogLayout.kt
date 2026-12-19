package ru.arc.adapt

import net.kyori.adventure.text.Component
import net.kyori.adventure.text.JoinConfiguration
import net.kyori.adventure.text.format.TextColor
import net.kyori.adventure.text.format.TextDecoration
import ru.arc.paper.menu.DialogDecoration
import ru.arc.paper.menu.DialogTables
import ru.arc.paper.menu.DialogTextLayout
import ru.arc.paper.menu.PaperDialogActionId
import ru.arc.paper.menu.PaperDialogBody
import ru.arc.paper.menu.PaperDialogButton
import ru.arc.paper.menu.PaperDialogNavigation
import ru.arc.paper.menu.PaperDialogScreen
import java.text.NumberFormat
import java.util.Locale

internal class AdaptDialogLayout(private val theme: DialogDecoration?) {
    fun skills(view: AdaptView, page: Int, select: (String) -> Unit, turn: (Int) -> Unit): PaperDialogScreen {
        val summary = facts(
            "Общий уровень" to text(view.level, VIOLET),
            "Свободная сила" to text(view.points, GOLD),
            "Всего навыков" to text(view.skills.size, WHITE),
        )
        return catalog("adapt.skills", "Навыки", listOf(summary), view.skills, page, 12, turn) { index, skill ->
            val tip = tooltip(skill.name, skill.description, text("Знания  ", PROSE).append(text(skill.knowledge, GOLD)))
            val label = row(skill.name, text("ур. ${skill.level}", VIOLET), skillIcons[skill.id] ?: 0xE507)
            button("skill_$index", label, tip) { select(skill.id) }
        }
    }

    fun skill(
        view: AdaptView, skill: AdaptSkillView, page: Int, learned: String?,
        select: (String) -> Unit, turn: (Int) -> Unit,
    ): PaperDialogScreen {
        val explanation = when {
            learned != null -> text(learned, GREEN)
            skill.abilities.isEmpty() -> text(skill.description).appendNewline().append(text("Пока нет доступных способностей."))
            else -> text(skill.description)
        }
        val resources = text("Знания  ").append(text(skill.knowledge, GOLD))
            .appendNewline().append(text("Свободная сила  ")).append(text(view.points, GOLD))
        val summary = panel(listOf(listOf(explanation, resources)), listOf(2, 1))
        val level = text("Уровень ${skill.level}", VIOLET)
        val current = skill.xp.takeIf { it.isFinite() && it >= 0 }
        val target = skill.nextXp?.takeIf { it.isFinite() && it > 0 }
        val amount = when {
            current == null -> null
            target == null -> text("${number.format(current)} опыта")
            else -> text("${number.format(current)} / ${number.format(target)} опыта")
        }
        val progress = when {
            amount == null -> PaperDialogBody(level)
            theme == null -> PaperDialogBody(level.append(text(" · ")).append(amount))
            else -> theme.progressBody(level, current, target, amount, WIDTH, 18, DialogDecoration.ProgressColor.VIOLET)
        }
        return catalog("adapt.skill", skill.name, listOf(summary, progress), skill.abilities, page, 8, turn) { index, ability ->
            val full = ability.level >= ability.maxLevel
            val levelText = "${ability.level} / ${ability.maxLevel}"
            val value = when {
                full -> text("✔ $levelText", GREEN)
                ability.level > 0 -> text(levelText, VIOLET)
                else -> text(levelText)
            }
            val label = if (!full && ability.blockedReason != null) {
                row("[Недоступно] ${ability.name}", Component.empty())
            } else row(ability.name, value)
            val status = when (val reason = blockedReason(view, skill, ability)) {
                null -> text("Знания  ").append(text(ability.cost.toString(), GOLD)).append(text(" · Сила  ")).append(text(ability.power, GOLD))
                else -> text(reason, if (full) GREEN else PROSE)
            }
            button("ability_$index", label, tooltip(ability.name, ability.description, status)) { select(ability.id) }
        }
    }

    fun ability(
        view: AdaptView, skill: AdaptSkillView, ability: AdaptAbilityView, failure: String?,
        learn: (AdaptOffer) -> Unit, details: (() -> Unit)?,
    ): PaperDialogScreen {
        val reason = blockedReason(view, skill, ability)
        val cost = ability.cost
        val target = ability.level + 1
        val level = text("${skill.name} · ", VIOLET).append(text("Уровень ${ability.level} из ${ability.maxLevel}"))
        val description = level.append(text("\n\n")).append(text(ability.description))
        val body = buildList {
            add(panel(listOf(listOf(description)), listOf(1)))
            if (cost != null && cost >= 0 && ability.power >= 0 && ability.level < ability.maxLevel) {
                val rows = listOf(
                    listOf(text("Знания"), text(cost, GOLD), text(skill.knowledge, WHITE)),
                    listOf(text("Сила"), text(ability.power, GOLD), text(view.points, WHITE)),
                )
                add(panel(rows, listOf(4, 3, 5), 260, listOf(text("Ресурс"), text("Нужно"), text("Доступно"))))
            }
            if (ability.permanent && reason == null) {
                add(PaperDialogBody(text("Эту способность нельзя будет забыть.", RED)))
            }
            if (failure != null) add(PaperDialogBody(text(failure, RED)))
            else if (reason != null) add(PaperDialogBody(text(reason, if (ability.level >= ability.maxLevel) GREEN else PROSE)))
        }
        val buttons = buildList {
            if (reason == null && cost != null) {
                val offer = AdaptOffer(skill.id, ability.id, target, cost, ability.power, ability.permanent)
                val label = if (target == 1) "Изучить способность" else "Улучшить до ур. $target"
                add(button("confirm", text(label, GREEN)) { learn(offer) })
            }
            if (details != null) {
                val tip = text("Эффекты уровней и доступные рецепты.")
                add(button("details", text("Подробности ›", WHITE), tip, details).copy(closeDialogBeforeAction = true))
            }
        }
        val title = text(ability.name, VIOLET)
        return PaperDialogScreen(
            id = "adapt.ability", title = heading(title), externalTitle = title, body = body,
            buttons = buttons, columns = 2, exitButton = back,
        )
    }

    fun unavailable(skillId: String?, abilityId: String?, noProfile: Boolean, retry: () -> Unit): PaperDialogScreen {
        val (id, message) = when {
            abilityId != null -> "adapt.ability" to "Эта способность больше недоступна."
            skillId != null -> "adapt.skill" to "Этот навык больше недоступен."
            else -> "adapt.skills" to "Пока нет доступных навыков."
        }
        val problem = if (noProfile) text("Не удалось получить данные навыков.", RED) else text(message)
        return PaperDialogScreen(
            id = id, title = text("Навыки", VIOLET), body = listOf(PaperDialogBody(problem)),
            buttons = listOf(button("retry", text("Обновить", WHITE), click = retry)),
            exitButton = if (skillId == null) null else back,
        )
    }

    private fun blockedReason(view: AdaptView, skill: AdaptSkillView, ability: AdaptAbilityView): String? = when {
        ability.level >= ability.maxLevel -> "Достигнут максимальный уровень."
        ability.blockedReason != null -> ability.blockedReason
        ability.cost == null || ability.cost < 0 || ability.power < 0 -> "Изучение пока недоступно."
        skill.knowledge < ability.cost && view.points < ability.power -> "Не хватает знаний и свободной силы."
        skill.knowledge < ability.cost -> "Не хватает знаний. Развивайте навык «${skill.name}»."
        view.points < ability.power -> "Не хватает свободной силы."
        else -> null
    }

    private fun panel(
        rows: List<List<Component>>, weights: List<Int>, width: Int = WIDTH, headers: List<Component>? = null,
    ): PaperDialogBody {
        if (theme != null) return DialogTables.filledBody(
            rows, headers?.map { it.appendNewline() }, width, weights, DialogTables.PanelSkin.ORNATE)
        val lines = (listOfNotNull(headers) + rows).map { Component.join(JoinConfiguration.separator(text(" · ")), it) }
        return PaperDialogBody(Component.join(JoinConfiguration.newlines(), lines), width)
    }

    private fun <T> catalog(
        id: String, title: String, body: List<PaperDialogBody>, entries: List<T>, requested: Int,
        limit: Int, turn: (Int) -> Unit, entry: (Int, T) -> PaperDialogButton,
    ): PaperDialogScreen {
        val last = (entries.size - 1).coerceAtLeast(0) / limit
        val page = requested.coerceIn(0, last)
        val start = page * limit
        val caption = text(title, VIOLET).let {
            if (last == 0) it else it.append(text(" · ${page + 1} / ${last + 1}", PROSE))
        }
        val screen = PaperDialogScreen(
            id = id, title = heading(caption), externalTitle = caption, body = body, columns = 2,
            buttons = entries.subList(start, minOf(start + limit, entries.size)).mapIndexed(entry),
            exitButton = if (id == "adapt.skills") null else back,
        )
        val previous = if (page == 0) null else PaperDialogNavigation.previous(
            button("previous", Component.empty()) { turn(page - 1) }, text("Предыдущая страница"))
        val next = if (page == last) null else PaperDialogNavigation.next(
            button("next", Component.empty()) { turn(page + 1) }, text("Следующая страница"))
        return PaperDialogNavigation.bottom(screen, previous, next)
    }

    private fun heading(title: Component): Component {
        val length = DialogTextLayout.naturalWidth(title) ?: return title
        if (length > 128 || theme == null) return title
        return theme.headingBody(title, length + 152, DialogDecoration.HeadingStyle.DIAMOND).text
    }

    private fun facts(vararg values: Pair<String, Component>): PaperDialogBody {
        val rows = values.map { text(it.first) to it.second }
        if (theme == null) return PaperDialogBody(Component.join(
            JoinConfiguration.newlines(), rows.map { it.first.appendSpace().append(it.second) }))
        val summary = DialogTables.factsBody(rows, DialogTables.FactsLayout.METRICS,
            DialogTables.PanelSpec(DialogTables.PanelSkin.ORNATE, WIDTH, rows.size, true))
        // Core paints the whole frame on the first baseline. Omit only the trailing spacer
        // so the seventh button row fits the 512 × 288 viewport without scrolling.
        val padding = DialogTextLayout.spacing.padding(summary.width - 10)
        val emptyRow = Component.empty().children(listOf(padding)).decoration(TextDecoration.ITALIC, false)
        val parts = summary.text.children()
        if (parts.takeLast(2) != listOf(Component.newline(), emptyRow)) return summary
        return summary.copy(text = summary.text.children(parts.dropLast(2)))
    }

    private fun row(name: String, value: Component, icon: Int? = null): Component {
        val caption = text(name, WHITE)
        val arrow = text("›", WHITE)
        fun plain() = (if (value == Component.empty()) caption else caption.append(text(" · ")).append(value))
            .appendSpace().append(arrow)
        val skin = theme ?: return plain()
        val left = if (icon == null) 10 else 29
        val length = DialogTextLayout.naturalWidth(value) ?: return plain()
        val right = if (length == 0) BUTTON - 17 else BUTTON - 28 - length
        var shown: Component = caption
        var width = DialogTextLayout.naturalWidth(shown) ?: return plain()
        var end = name.length
        while (left + width + 6 > right && end > 0) {
            end = name.offsetByCodePoints(end, -1)
            shown = text(name.take(end) + "…", WHITE)
            width = DialogTextLayout.naturalWidth(shown) ?: return plain()
        }
        return skin.buttonLabel(BUTTON) {
            if (icon != null) {
                val glyph = text(Character.toString(icon), if (icon == AXE) GOLD else WHITE)
                // The pinned metrics omit these 9px and 10px equipment icons.
                val advance = DialogTextLayout.naturalWidth(glyph) ?: if (icon in 0xE5B1..0xE5B3) 9 else 10
                at(11 + (10 - advance) / 2, glyph, advance)
            }
            at(left, shown, width)
            at(right, value, length)
            at(BUTTON - 17, arrow, 4)
        }
    }

    private fun tooltip(name: String, description: String, status: Component) =
        text("\n$name\n", VIOLET).append(text(description)).append(text("\n\n")).append(status).appendNewline()

    private fun button(id: String, label: Component, tip: Component = Component.empty(), click: () -> Unit) =
        PaperDialogButton(PaperDialogActionId.of(id), label, tip, BUTTON) { click() }

    private companion object {
        const val BUTTON = 202
        const val WIDTH = 2 * BUTTON + 2
        const val GREEN = 0x9BD48D
        const val RED = 0xFF6B61
        const val WHITE = 0xFFFFFF
        const val PROSE = 0xE8DFD2
        const val VIOLET = 0xC4ABFF
        const val GOLD = 0xF4D87A
        val number = NumberFormat.getNumberInstance(Locale.forLanguageTag("ru")).apply {
            isGroupingUsed = false
            maximumFractionDigits = 2
        }
        val back = PaperDialogButton(PaperDialogActionId.of("back"), text("‹ Назад", WHITE), width = 200) {}
        fun text(value: Any, color: Int = PROSE) = Component.text(value.toString(), TextColor.color(color))
            .decoration(TextDecoration.ITALIC, false)

        // Vanilla axe and existing ItemsAdder symbols in minecraft:default.
        const val AXE = 0x1FA93
        val skillIcons = mapOf(
            "agility" to 0xE5C5, "architect" to 0xE519, "axes" to AXE, "brewing" to 0xE508,
            "blocking" to 0xE5B3, "crafting" to 0xE506, "discovery" to 0xE500, "enchanting" to 0xE507,
            "excavation" to 0xE510, "herbalism" to 0xE509, "hunter" to 0xE5B1, "nether" to 0xE5C1,
            "pickaxe" to 0xE5C7, "ranged" to 0xE5C0, "rift" to 0xE501, "seaborne" to 0xE504,
            "stealth" to 0xE5B2, "swords" to 0xE18B, "taming" to 0xE50E, "tragoul" to 0xE5C6,
            "chronos" to 0xE521, "unarmed" to 0xE50B, "kinetics" to 0xE51B, "golemancy" to 0xE511,
        )
    }
}
