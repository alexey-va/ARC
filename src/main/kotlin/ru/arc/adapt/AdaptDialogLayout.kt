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
    fun training(route: Training, skills: () -> Unit, accept: () -> Unit): PaperDialogScreen {
        val title = text("Задание Селин", VIOLET)
        val target = text(route.objective, GOLD)
            .appendNewline().append(text(route.hint, WHITE))
            .appendNewline().append(text("+1 очко навыков · раз в сутки", GREEN))
        return PaperDialogScreen(
            id = "adapt.training", title = heading(title), externalTitle = title,
            body = listOf(panel(listOf(listOf(target)), listOf(1))),
            buttons = listOf(button("accept", text("Взять задание", GREEN), click = accept),
                button("skills", text("Навыки ›", WHITE), click = skills)), columns = 2,
        )
    }

    fun skills(
        view: AdaptView, page: Int, select: (String) -> Unit, turn: (Int) -> Unit, guide: () -> Unit,
    ): PaperDialogScreen {
        val choices = view.skills.map { skill -> skill to skill.nextAbility(view.points) }
        val readyPages = choices.mapIndexedNotNull { index, (skill, next) ->
            if (next?.canLearn(skill.level, view.points) == true) index / SKILLS_PER_PAGE else null
        }
        val candidates = choices.mapNotNull { it.second }
        val currentPage = page.coerceIn(0, choices.lastIndex.coerceAtLeast(0) / SKILLS_PER_PAGE)
        val hint = when {
            readyPages.isNotEmpty() -> {
                val where = if (currentPage in readyPages) "+ Можно выбрать способность"
                    else "+ Улучшения на стр. ${readyPages.first() + 1}"
                text(where, GREEN).appendNewline().append(text("Очки общие для всех навыков"))
            }
            view.skills.all { it.abilities.isEmpty() } -> text("Пока нет способностей")
            view.skills.all { it.fullyLearned || it.abilities.isEmpty() } -> text("✔ Все способности на максимуме", VIOLET)
            candidates.isEmpty() -> text("Изучение пока недоступно")
            view.points <= 0 && candidates.none { it.power == 0 } -> {
                val empty = text("Нет свободных очков", GOLD)
                if (view.xpToNextPower == null) empty else empty.appendNewline().append(text("Развивайте любой навык"))
            }
            candidates.all { it.power > view.points } -> text("Не хватает очков навыков")
            candidates.any { it.power > view.points } -> text("Не хватает уровня или очков")
            else -> text("Не хватает уровня навыка", GOLD)
                .appendNewline().append(text("Наведите курсор на навык"))
        }
        val level = text("Уровень персонажа  ", WHITE).append(text(view.level, VIOLET))
            .appendNewline().append(text("Свободно очков  ", WHITE)).append(pointBalance(view))
        val summary = panel(listOf(listOf(level, hint)), listOf(1, 1))
        val help = button(
            "guide", text("Как развиваться ›", VIOLET),
            text("Как открыть способности и получить очки."), guide,
        )
        return catalog("adapt.skills", "Навыки", listOf(summary), choices, page, SKILLS_PER_PAGE, turn, help) { index, (skill, next) ->
            val ready = next?.canLearn(skill.level, view.points) == true
            val (name, color) = when {
                ready -> "+ ${skill.name}" to GREEN
                skill.fullyLearned -> "✔ ${skill.name}" to VIOLET
                else -> skill.name to WHITE
            }
            val tip = tooltip(skill.name, skill.description, skillStatus(skill, next, view.points))
            val label = row(name, text("ур. ${skill.level}", VIOLET), skillIcons[skill.id] ?: 0xE507, color)
            button("skill_$index", label, tip) { select(skill.id) }
        }
    }

    private fun skillStatus(skill: AdaptSkillView, next: AdaptAbilityView?, points: Int): Component {
        if (next == null) {
            val locked = skill.abilities.firstOrNull { it.level < it.maxLevel }
            return when {
                skill.fullyLearned -> text("✔ Все способности на максимуме.", VIOLET)
                locked != null -> text("${locked.name} · ${blockedReason(locked)}")
                else -> text("Пока нет доступных способностей.")
            }
        }
        val target = if (next.canLearn(skill.level, points)) {
            val action = if (next.level == 0) "изучить" else "улучшить"
            text("+ Можно $action «${next.name}»", GREEN)
        } else text("${next.name} · ур. ${next.level + 1}", VIOLET)
        return target.appendNewline().append(requirements(skill, next, points))
    }

    private fun requirements(skill: AdaptSkillView, ability: AdaptAbilityView, points: Int): Component {
        val needed = requireNotNull(ability.requiredLevel)
        val level = text("Уровень навыка  ").append(text(skill.level, WHITE))
        val progress = if (skill.level < needed)
            level.append(text("/")).append(text(needed, GOLD)).append(text(" · ещё ")).append(text(needed - skill.level, GOLD))
        else level.append(text(" · нужен ")).append(text(needed, VIOLET))
        val status = progress.appendNewline().append(text("Цена  ")).append(text(adaptPoints(ability.power), GOLD))
            .append(text(" · свободно ")).append(text(points, if (points < ability.power) GOLD else WHITE))
        return if (skill.level < needed && skill.nextXp == null)
            status.appendNewline().append(text("Навык уже на максимальном уровне."))
        else status
    }

    fun guide(view: AdaptView?, select: (String) -> Unit): PaperDialogScreen {
        val title = text("Как развиваться", VIOLET)
        val skill = view?.skills?.firstOrNull { it.id == "kinetics" }
        val jump = skill?.abilities?.firstOrNull { it.id == "kinetics-moon-jump" }
        val guide = text("Уровень навыка", VIOLET)
            .append(text(" открывает способности. Вы сами выбираете, какую изучить."))
            .append(text("\n\nНа изучение или улучшение уходит ")).append(text("1 очко", GOLD))
            .append(text(". Уровень навыка сохраняется."))
            .append(text("\n\nОчки общие для всех навыков. ", GOLD))
            .append(text("Развивая любой навык, вы получаете опыт персонажа. "))
            .append(text("Новое очко можно получить и между уровнями персонажа."))
        val paragraphs = buildList {
            add(guide)
            view?.xpToNextPower?.let { add(nextPoint(it)) }
            if (jump != null) {
                add(text("\nПример · ${jump.name}", VIOLET)
                    .append(text("\n\nУдары булавой развивают Кинетику. Её способность «${jump.name}» помогает прыгать выше.")))
                val reason = blockedReason(jump)
                if (reason != null) add(text(reason, if (jump.level >= jump.maxLevel) VIOLET else PROSE))
                else add(text("Для уровня ${jump.level + 1}  ·  Кинетика ур. ").append(text(jump.requiredLevel!!, VIOLET))
                    .append(text("  ·  ")).append(text(adaptPoints(jump.power), GOLD)))
            }
        }
        val example = skill?.takeIf { jump != null }?.let {
            button("example", text("${it.name} ›", WHITE)) { select(it.id) }
        }
        return PaperDialogScreen(
            id = "adapt.guide", title = heading(title), externalTitle = title,
            body = listOf(panel(listOf(listOf(Component.join(JoinConfiguration.newlines(), paragraphs))), listOf(1))),
            buttons = listOfNotNull(example), exitButton = back,
        )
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
        val summary = panel(listOf(listOf(explanation, points(view))), listOf(2, 1))
        val current = skill.xp.takeIf { it.isFinite() && it >= 0 }
        val target = skill.nextXp?.takeIf { it.isFinite() && it > 0 }
        val level = text(if (target == null) "Уровень ${skill.level}" else "Уровень ${skill.level} → ${skill.level + 1}", VIOLET)
        val caption = if (skill.abilities.any { it.canLearn(skill.level, view.points) })
            level.append(text("   + можно выбрать", GREEN)) else level
        val amount = when {
            current == null -> null
            target == null -> text("${number.format(current)} опыта")
            else -> text("${number.format(current)} / ${number.format(target)} опыта")
        }
        val progress = when {
            amount == null -> PaperDialogBody(caption)
            theme == null -> PaperDialogBody(caption.append(text(" · ")).append(amount))
            else -> theme.progressBody(caption, current, target, amount, WIDTH, 20, DialogDecoration.ProgressColor.VIOLET)
        }
        return catalog("adapt.skill", skill.name, listOf(summary, progress), skill.abilities, page, 8, turn) { index, ability ->
            val full = ability.level >= ability.maxLevel
            val levelText = "${ability.level} / ${ability.maxLevel}"
            val value = when {
                full -> text("✔ $levelText", VIOLET)
                ability.canLearn(skill.level, view.points) -> text("$levelText  +", GREEN)
                ability.level > 0 -> text(levelText, VIOLET)
                else -> text(levelText)
            }
            val label = if (!full && ability.blockedReason != null) {
                row("[Недоступно] ${ability.name}", Component.empty())
            } else row(ability.name, value)
            val status = when (val reason = blockedReason(ability)) {
                null -> requirements(skill, ability, view.points)
                else -> text(reason, if (full) VIOLET else PROSE)
            }
            button("ability_$index", label, tooltip(ability.name, ability.description, status)) { select(ability.id) }
        }
    }

    fun ability(
        view: AdaptView, skill: AdaptSkillView, ability: AdaptAbilityView, failure: String?,
        refund: (() -> Unit)? = null, learn: (AdaptOffer) -> Unit,
    ): PaperDialogScreen {
        val reason = blockedReason(ability)
        val available = ability.canLearn(skill.level, view.points)
        val requiredLevel = ability.requiredLevel
        val target = ability.level + 1
        val level = text("${skill.name} · ", VIOLET)
            .append(text("Уровень способности ${ability.level} из ${ability.maxLevel}"))
        val body = buildList {
            val shortage = !available && reason == null
            val description = level.appendNewline().append(text(ability.description))
            val tips = buildList {
                if (shortage && requiredLevel != null && skill.level < requiredLevel) {
                    if (skill.nextXp == null) add(text("Навык уже на максимальном уровне."))
                    else add(text(skill.description.substringBefore(". ").removeSuffix(".") + ".", VIOLET))
                }
                if (shortage && view.points < ability.power) {
                    val next = view.xpToNextPower
                    add(if (next == null) text("Очки общие для всех навыков.")
                    else text("Развивайте любой навык. ", VIOLET).append(nextPoint(next)))
                }
            }
            val content = if (tips.isEmpty()) description else description.append(text("\n\n"))
                .append(Component.join(JoinConfiguration.newlines(), tips))
            add(panel(listOf(listOf(content)), listOf(1)))
            if (requiredLevel != null && requiredLevel >= 0 && ability.power >= 0 && ability.level < ability.maxLevel) {
                fun balance(label: String, needed: Int, have: Int) = buildList {
                    add(text(label))
                    add(text(needed, GOLD))
                    add(text(have, WHITE))
                    if (shortage) add(if (have < needed) text(needed - have, GOLD) else text("—"))
                }
                val rows = listOf(balance("Уровень навыка", requiredLevel, skill.level),
                    balance("Общие очки", ability.power, view.points))
                val headers = listOf(text("Условие"), text("Нужно"), text("Есть"))
                add(if (shortage) panel(rows, listOf(11, 5, 6, 8), WIDTH, headers + text("Не хватает"))
                    else panel(rows, listOf(11, 5, 6), 300, headers))
            }
            if (ability.permanent && available) {
                add(PaperDialogBody(text("Эту способность нельзя будет забыть.", RED)))
            }
            if (failure != null) add(PaperDialogBody(text(failure, RED)))
            else if (reason != null) add(PaperDialogBody(text(reason, if (ability.level >= ability.maxLevel) VIOLET else PROSE)))
        }
        val confirm = if (available && requiredLevel != null) {
            val offer = AdaptOffer(skill.id, ability.id, target, requiredLevel, ability.power, ability.permanent)
            val action = if (target == 1) "Изучить" else "Улучшить до ур. $target"
            button("confirm", text("$action за ${adaptPoints(ability.power)}", GREEN)) { learn(offer) }
        } else null
        val lower = if (refund != null && ability.level in 1..ability.maxLevel && !ability.permanent) {
            val action = if (ability.level == 1) "Забыть" else "Снять уровень"
            val effect = if (ability.level == 1) "Вы забудете способность."
                else "Уровень способности снизится до ${ability.level - 1}."
            val tip = text(effect).appendNewline().append(text("Очко можно потратить снова."))
            button("refund", text("$action · вернуть 1 очко", RED), tip, refund)
        } else null
        val title = text(ability.name, VIOLET)
        val buttons = listOfNotNull(confirm, lower)
        return PaperDialogScreen(
            id = "adapt.ability", title = heading(title), externalTitle = title, body = body,
            buttons = buttons, columns = buttons.size.coerceAtLeast(1), exitButton = back,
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

    private fun blockedReason(ability: AdaptAbilityView): String? = when {
        ability.level >= ability.maxLevel -> "Достигнут максимальный уровень."
        ability.blockedReason != null -> ability.blockedReason
        ability.learnableLevel == null -> "Изучение пока недоступно."
        else -> null
    }

    private fun panel(
        rows: List<List<Component>>, weights: List<Int>, width: Int = WIDTH, headers: List<Component>? = null,
    ): PaperDialogBody {
        if (theme != null) return DialogTables.filledBody(
            rows, headers?.map { it.appendNewline() }, width, weights, DialogTables.PanelSkin.ORNATE)
        val separator = if (headers == null) JoinConfiguration.newlines() else JoinConfiguration.separator(text(" · "))
        val lines = (listOfNotNull(headers) + rows).map { Component.join(separator, it) }
        return PaperDialogBody(Component.join(JoinConfiguration.newlines(), lines), width)
    }

    private fun <T> catalog(
        id: String, title: String, body: List<PaperDialogBody>, entries: List<T>, requested: Int,
        limit: Int, turn: (Int) -> Unit, guide: PaperDialogButton? = null, entry: (Int, T) -> PaperDialogButton,
    ): PaperDialogScreen {
        val last = (entries.size - 1).coerceAtLeast(0) / limit
        val page = requested.coerceIn(0, last)
        val start = page * limit
        val caption = text(title, VIOLET).let {
            if (last == 0) it else it.append(text(" · ${page + 1} / ${last + 1}", PROSE))
        }
        val screen = PaperDialogScreen(
            id = id, title = heading(caption), externalTitle = caption, body = body, columns = 2,
            buttons = entries.subList(start, minOf(start + limit, entries.size)).mapIndexed(entry) + listOfNotNull(guide),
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

    private fun pointBalance(view: AdaptView) = text("${view.points} из ${view.maxPower}", GOLD)

    private fun points(view: AdaptView) = text("Общие очки", WHITE).appendNewline()
        .append(text("Свободно ")).append(pointBalance(view))

    private fun nextPoint(xp: Long) = text("До нового очка — ").append(text(xp, GOLD)).append(text(" опыта персонажа."))

    private fun row(name: String, value: Component, icon: Int? = null, color: Int = WHITE): Component {
        val caption = text(name, color)
        val arrow = text("›", WHITE)
        fun plain() = (if (value == Component.empty()) caption else caption.append(text(" · ")).append(value))
            .appendSpace().append(arrow)
        val skin = theme ?: return plain()
        val left = if (icon == null) 10 else DialogDecoration.BUTTON_TEXT_X
        val length = DialogTextLayout.naturalWidth(value) ?: return plain()
        val right = if (length == 0) BUTTON - 17 else BUTTON - 28 - length
        var shown: Component = caption
        var width = DialogTextLayout.naturalWidth(shown) ?: return plain()
        var end = name.length
        while (left + width + 6 > right && end > 0) {
            end = name.offsetByCodePoints(end, -1)
            shown = text(name.take(end) + "…", color)
            width = DialogTextLayout.naturalWidth(shown) ?: return plain()
        }
        return skin.buttonLabel(BUTTON) {
            if (icon != null && !buttonIcon(icon)) {
                val glyph = text(Character.toString(icon), if (icon == AXE) GOLD else WHITE)
                // Optional skills and custom themes retain their native providers.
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
        const val SKILLS_PER_PAGE = 12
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

        // The button face reuses these scalar IDs without changing their inline fonts.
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
