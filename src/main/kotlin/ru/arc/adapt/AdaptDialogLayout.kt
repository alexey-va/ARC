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
    fun skills(
        view: AdaptView, page: Int, select: (String) -> Unit, turn: (Int) -> Unit, guide: () -> Unit,
    ): PaperDialogScreen {
        val choices = view.skills.map { skill -> skill to skill.nextAbility(view.points) }
        val readyPages = choices.mapIndexedNotNull { index, (skill, next) ->
            if (next?.canLearn(skill.knowledge, view.points) == true) index / SKILLS_PER_PAGE else null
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
            candidates.any { it.power > view.points } -> text("Не хватает знаний или очков")
            else -> {
                val missing = text("Не хватает знаний", GOLD)
                if (choices.any { (skill, next) -> next != null && skill.nextXp != null })
                    missing.appendNewline().append(text("Повышайте уровни навыков"))
                else missing
            }
        }
        val level = text("Уровень персонажа  ", WHITE).append(text(view.level, VIOLET))
            .appendNewline().append(text("Свободно очков  ", WHITE)).append(pointBalance(view))
        val summary = panel(listOf(listOf(level, hint)), listOf(1, 1))
        val help = button(
            "guide", text("Как развиваться ›", VIOLET),
            text("Как получать знания и очки навыков."), guide,
        )
        return catalog("adapt.skills", "Навыки", listOf(summary), choices, page, SKILLS_PER_PAGE, turn, help) { index, (skill, next) ->
            val ready = next?.canLearn(skill.knowledge, view.points) == true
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
            val status = when {
                skill.fullyLearned -> text("✔ Все способности на максимуме.", VIOLET)
                locked != null -> text("${locked.name} · ${blockedReason(locked)}")
                else -> text("Пока нет доступных способностей.")
            }
            return knowledge(skill).appendNewline().append(status)
        }
        val target = if (next.canLearn(skill.knowledge, points)) {
            val action = if (next.level == 0) "изучить" else "улучшить"
            text("+ Можно $action «${next.name}»", GREEN)
        } else text("${next.name} · ур. ${next.level + 1}", VIOLET)
        fun resource(label: String, have: Long, needed: Int): Component {
            val line = text("$label  ").append(text(have, WHITE))
            return if (have < needed) line.append(text("/")).append(text(needed, GOLD))
                .append(text(" · не хватает ")).append(text(needed - have, GOLD))
            else line.append(text(" · нужно ")).append(text(needed, GOLD))
        }
        val cost = requireNotNull(next.cost)
        val status = target.appendNewline().append(resource("Знания", skill.knowledge, cost))
            .appendNewline().append(resource("Общие очки", points.toLong(), next.power))
        if (skill.knowledge >= cost) return status
        val hint = if (skill.nextXp == null) "Навык уже на максимальном уровне." else "Знания дают за уровни навыка."
        return status.appendNewline().append(text(hint, VIOLET))
    }

    fun guide(view: AdaptView?, select: (String) -> Unit): PaperDialogScreen {
        val title = text("Как развиваться", VIOLET)
        val skill = view?.skills?.firstOrNull { it.id == "kinetics" }
        val jump = skill?.abilities?.firstOrNull { it.id == "kinetics-moon-jump" }
        val guide = text("Играйте в своём темпе. ", VIOLET)
            .append(text("Опыт копится сам за добычу руды, стройку и бои. "))
            .append(text("Вы сами выбираете, какую способность изучить."))
            .append(text("\n\nНовый уровень навыка даёт ")).append(text("знания", GOLD))
            .append(text(" и опыт персонажа. Знания можно тратить только на способности этого навыка."))
            .append(text("\n\nС ростом ")).append(text("уровня персонажа", VIOLET))
            .append(text(" вы получаете ")).append(text("очки навыков", GOLD))
            .append(text(". Они могут появиться и между уровнями. Очки подходят любому навыку. "))
            .append(text("Каждый уровень способности занимает одно очко."))
        val paragraphs = buildList {
            add(guide)
            view?.xpToNextPower?.let { add(nextPoint(it)) }
            if (jump != null) {
                add(text("\nПример · ${jump.name}", VIOLET)
                    .append(text("\n\nУдары булавой развивают Кинетику. Её способность «${jump.name}» помогает прыгать выше.")))
                val reason = blockedReason(jump)
                if (reason != null) add(text(reason, if (jump.level >= jump.maxLevel) VIOLET else PROSE))
                else add(text("Для уровня ${jump.level + 1}  ·  Знания Кинетики ").append(text(jump.cost!!, GOLD))
                    .append(text("  ·  Очки навыков ")).append(text(jump.power, GOLD)))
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
        val resources = knowledge(skill).appendNewline().append(points(view))
        val summary = panel(listOf(listOf(explanation, resources)), listOf(2, 1))
        val current = skill.xp.takeIf { it.isFinite() && it >= 0 }
        val target = skill.nextXp?.takeIf { it.isFinite() && it > 0 }
        val level = text(if (target == null) "Уровень ${skill.level}" else "Уровень ${skill.level} → ${skill.level + 1}", VIOLET)
        val caption = if (skill.abilities.any { it.canLearn(skill.knowledge, view.points) })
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
                ability.canLearn(skill.knowledge, view.points) -> text("$levelText  +", GREEN)
                ability.level > 0 -> text(levelText, VIOLET)
                else -> text(levelText)
            }
            val label = if (!full && ability.blockedReason != null) {
                row("[Недоступно] ${ability.name}", Component.empty())
            } else row(ability.name, value)
            val status = when (val reason = blockedReason(ability)) {
                null -> text("Знания навыка  ").append(text(ability.cost.toString(), GOLD))
                    .appendNewline().append(text("Очки навыков  ")).append(text(ability.power, GOLD))
                else -> text(reason, if (full) VIOLET else PROSE)
            }
            button("ability_$index", label, tooltip(ability.name, ability.description, status)) { select(ability.id) }
        }
    }

    fun ability(
        view: AdaptView, skill: AdaptSkillView, ability: AdaptAbilityView, failure: String?,
        learn: (AdaptOffer) -> Unit, details: (() -> Unit)?,
    ): PaperDialogScreen {
        val reason = blockedReason(ability)
        val available = ability.canLearn(skill.knowledge, view.points)
        val cost = ability.cost
        val target = ability.level + 1
        val level = text("${skill.name} · ", VIOLET)
            .append(text("Уровень способности ${ability.level} из ${ability.maxLevel}"))
        val body = buildList {
            val shortage = !available && reason == null
            val description = level.appendNewline().append(text(ability.description))
            val tips = buildList {
                if (shortage && cost != null && skill.knowledge < cost) {
                    if (skill.nextXp == null) add(text("Навык уже на максимальном уровне."))
                    else add(text("Знания дают за уровни навыка. ", VIOLET)
                        .append(text(skill.description.substringBefore(". ").removeSuffix(".") + ".")))
                }
                if (shortage && view.points < ability.power) {
                    val next = view.xpToNextPower
                    add(if (next == null) text("Очки навыков подходят для любой способности.")
                    else text("Развивайте любой навык. ", VIOLET).append(nextPoint(next)))
                }
            }
            val content = if (tips.isEmpty()) description else description.append(text("\n\n"))
                .append(Component.join(JoinConfiguration.newlines(), tips))
            add(panel(listOf(listOf(content)), listOf(1)))
            if (cost != null && cost >= 0 && ability.power >= 0 && ability.level < ability.maxLevel) {
                fun balance(label: String, needed: Int, have: Long) = buildList {
                    add(text(label))
                    add(text(needed, GOLD))
                    add(text(have, WHITE))
                    if (shortage) add(if (have < needed) text(needed - have, GOLD) else text("—"))
                }
                val rows = listOf(balance("Знания навыка", cost, skill.knowledge),
                    balance("Очки навыков", ability.power, view.points.toLong()))
                val headers = listOf(text("Ресурс"), text("Нужно"), text("Есть"))
                add(if (shortage) panel(rows, listOf(11, 5, 6, 8), WIDTH, headers + text("Не хватает"))
                    else panel(rows, listOf(11, 5, 6), 300, headers))
            }
            if (ability.permanent && available) {
                add(PaperDialogBody(text("Эту способность нельзя будет забыть.", RED)))
            }
            if (failure != null) add(PaperDialogBody(text(failure, RED)))
            else if (reason != null) add(PaperDialogBody(text(reason, if (ability.level >= ability.maxLevel) VIOLET else PROSE)))
        }
        val buttons = buildList {
            if (available && cost != null) {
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

    private fun blockedReason(ability: AdaptAbilityView): String? = when {
        ability.level >= ability.maxLevel -> "Достигнут максимальный уровень."
        ability.blockedReason != null -> ability.blockedReason
        ability.cost == null || ability.cost < 0 || ability.power < 0 -> "Изучение пока недоступно."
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

    private fun knowledge(skill: AdaptSkillView) = text("Знания навыка  ", WHITE).append(text(skill.knowledge, GOLD))

    private fun pointBalance(view: AdaptView) = text("${view.points} из ${view.maxPower}", GOLD)

    private fun points(view: AdaptView) = text("Очки навыков", WHITE).appendNewline()
        .append(text("Свободно ")).append(pointBalance(view))

    private fun nextPoint(xp: Long) = text("До нового очка — ").append(text(xp, GOLD)).append(text(" опыта персонажа."))

    private fun row(name: String, value: Component, icon: Int? = null, color: Int = WHITE): Component {
        val caption = text(name, color)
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
            shown = text(name.take(end) + "…", color)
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
