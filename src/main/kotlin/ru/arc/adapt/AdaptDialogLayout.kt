package ru.arc.adapt

import net.kyori.adventure.text.Component
import net.kyori.adventure.text.JoinConfiguration
import ru.arc.adapt.AdaptArt.GOLD
import ru.arc.adapt.AdaptArt.GREEN
import ru.arc.adapt.AdaptArt.MUTED
import ru.arc.adapt.AdaptArt.RED
import ru.arc.adapt.AdaptArt.VIOLET
import ru.arc.adapt.AdaptArt.WHITE
import ru.arc.adapt.AdaptArt.fit
import ru.arc.adapt.AdaptArt.text
import ru.arc.paper.menu.DialogDecoration
import ru.arc.paper.menu.DialogTextLayout
import ru.arc.paper.menu.PaperDialogActionId
import ru.arc.paper.menu.PaperDialogBody
import ru.arc.paper.menu.PaperDialogButton
import ru.arc.paper.menu.PaperDialogClickContext
import ru.arc.paper.menu.PaperDialogInputId
import ru.arc.paper.menu.PaperDialogScreen
import ru.arc.paper.menu.PaperDialogTextInput
import ru.arc.text.TextAlignment
import ru.arc.text.TextLayoutResult
import ru.arc.ui.AtlasControls
import ru.arc.ui.AtlasControls.HALF
import ru.arc.ui.AtlasControls.WIDE
import java.text.NumberFormat
import java.util.Locale

internal class AdaptDialogLayout(theme: DialogDecoration?) {
    private val illustrated = theme != null

    fun skills(
        view: AdaptView, page: Int, select: (String) -> Unit, turn: (Int) -> Unit, guide: () -> Unit,
        search: () -> Unit = {}, nested: Boolean = false,
    ): PaperDialogScreen {
        // Eight rows at 320 × 240, with the last cell reserved for search and help.
        // Short lists have room for the expanded buttons. Larger future catalogues still paginate.
        if (view.skills.size in (PAGE_SIZE + 1)..23) {
            val heading = "Навыки  ·  Уровень ${view.level}  ·  ${adaptPoints(view.points)}"
            val title = if (AdaptArt.width(heading) <= 180) heading
                else "Навыки · Ур. ${view.level} · ${adaptPoints(view.points)}"
            val buttons = buildList {
                AdaptArt.indexSkills(view.skills).forEachIndexed { index, skill ->
                    add(skillRow(index, skill, view.points, compact = true) { select(skill.id) })
                }
                val width = AdaptArt.indexWidth(size)
                val label = if (width >= 103) "Поиск и помощь" else "Поиск"
                val tip = text("Очки ${view.points} из ${view.maxPower}", GOLD)
                    .let { tip -> view.xpToNextPower?.let { tip.appendNewline().append(nextPoint(it)) } ?: tip }
                    .appendNewline().append(text("Найти способность или узнать, где взять очки."))
                add(PaperDialogButton(PaperDialogActionId.of("search"), picture(text(label, WHITE)) {
                    AdaptArt.indexButton(width, label, null, "", 0xB1EBFF)
                }, tip, width) { search() })
            }
            return screen("adapt.skills", title, emptyList(), buttons, 3, nested)
        }
        val slice = Slice(view.skills, page)
        val ready = view.skills.indexOfFirst { skill -> skill.abilities.any { it.canLearn(skill.level, view.points) } }
        val candidates = view.skills.mapNotNull { it.nextAbility(view.points) }
        val status = when {
            ready >= 0 && slice.entries.any { it.nextAbility(view.points)?.canLearn(it.level, view.points) == true } ->
                "+ Можно изучить" to GREEN
            ready >= 0 -> "+ На стр. ${ready / PAGE_SIZE + 1}" to GREEN
            view.skills.all { it.abilities.isEmpty() } -> "Нет способностей" to MUTED
            view.skills.all { it.fullyLearned || it.abilities.isEmpty() } -> "✔ Всё изучено" to VIOLET
            candidates.isEmpty() -> "Пока недоступно" to MUTED
            view.points <= 0 && candidates.none { it.power == 0 } -> (if (view.maxPower == 0) "Выберите навык" else "Очки потрачены") to MUTED
            candidates.all { it.power > view.points } -> "Не хватает очков" to MUTED
            else -> "Развивайте навыки" to VIOLET
        }
        val next = view.xpToNextPower?.let { if (it < 10000) "До очка $it опыта" else "До очка $it оп." } ?: "Уровень персонажа"
        val balance = "Очки ${view.points} из ${view.maxPower}"
        val summary = text("Уровень персонажа ${view.level}  ·  $balance", GOLD)
            .appendNewline().append(text(status.first, status.second))
        val overview = overview(summary, "Уровень ${view.level}" to next, balance to status.first, status.second)
        val buttons = buildList {
            slice.entries.forEachIndexed { i, skill -> add(skillRow(i, skill, view.points) { select(skill.id) }) }
            if (size % 2 == 1) add(total("Навыков", view.skills.size))
            add(control("search", "Поиск и фильтр", AdaptArt.HALF_GREEN, "discovery",
                text("Искать по названию или показать доступные и изученные способности.")) { search() })
            add(control("guide", "Где взять очки", AdaptArt.HALF_BLUE, "enchanting",
                text("Как получить опыт, открыть способности и потратить очки.")) { guide() })
            addAll(slice.turns(turn))
        }
        return screen("adapt.skills", slice.title("Навыки"), listOf(overview), buttons, 2, nested)
    }

    fun skill(
        view: AdaptView, skill: AdaptSkillView, page: Int, notice: AdaptSkillNotice?,
        select: (String) -> Unit, turn: (Int) -> Unit,
    ): PaperDialogScreen {
        val pageSize = abilityPageSize(skill.abilities.size)
        val slice = Slice(skill.abilities, page, pageSize)
        val next = skill.nextAbility(view.points)
        val current = skill.xp.takeIf { it.isFinite() && it >= 0 }
        val target = skill.nextXp?.takeIf { it.isFinite() && it > 0 }
        val levels = if (target == null) "${skill.level}" else "${skill.level} → ${skill.level + 1}"
        val level = "Уровень $levels"
        val balance = "Свободно ${view.points} из ${view.maxPower}"
        val amount = when {
            skill.nextXp == null -> "Максимальный уровень"
            current == null || target == null -> "Опыт пока неизвестен"
            else -> "${number.format(current)} / ${number.format(target)} опыта"
        }
        val tip = tooltip(skill.name, skill.description, skillStatus(skill, next, view.points))
        val action = when {
            notice != null -> notice.message to GREEN
            skill.abilities.isEmpty() -> "Пока нет доступных способностей" to MUTED
            skill.fullyLearned -> "✔ Все способности на максимуме" to VIOLET
            next == null -> "Наведите курсор, чтобы узнать условия" to MUTED
            next.canLearn(skill.level, view.points) -> {
                val verb = if (next.level == 0) "изучить" else "улучшить"
                "+ Можно $verb «${next.name}»" to GREEN
            }
            skill.level < next.requiredLevel!! && skill.nextXp == null -> "${next.name} · нужен ур. ${next.requiredLevel}" to MUTED
            skill.level < next.requiredLevel -> "${next.name} · ещё ${next.requiredLevel - skill.level} ур." to GOLD
            else -> "${next.name} · нужно ${adaptPoints(next.power)}" to GOLD
        }
        val headline = "$level   ·   Очки ${view.points} из ${view.maxPower}"
        val hint = AdaptArt.hint(skill).lineSequence().first()
        val ratio = if (current != null && target != null) current / target else null
        val plain = text("$level   ·   $balance", GOLD).appendNewline()
            .append(AdaptArt.plainProgress(amount, ratio, WIDTH - 8)).appendNewline()
            .append(text(hint, WHITE)).appendNewline().append(text(action.first, action.second))
        // Keep the same two-line panel even on the last page of a six-row grid.
        val compact = if (slice.pages == 1) skill.abilities.size > 10 else pageSize > 8
        val body = when {
            compact -> {
                val status = when {
                    notice != null -> notice.compact
                    skill.fullyLearned -> "✔ Всё изучено"
                    next == null -> "См. условия"
                    next.canLearn(skill.level, view.points) -> if (next.level == 0) "+ Можно изучить" else "+ Можно улучшить"
                    skill.level < next.requiredLevel!! -> "Нужен ур. ${next.requiredLevel}"
                    else -> "Нужно ${adaptPoints(next.power)}"
                }
                val points = "Очки ${view.points} из ${view.maxPower}".takeIf {
                    AdaptArt.width(hint) + AdaptArt.width(it) <= 267
                } ?: "Очки ${view.points}/${view.maxPower}"
                val instruction = fit(hint, 267 - AdaptArt.width(points))
                val available = WIDTH - 8 - AdaptArt.width(" · $status")
                val summary = text(instruction, WHITE).append(text(" · $points", GOLD)).appendNewline()
                    .append(AdaptArt.plainProgress(amount, ratio, available)).append(text(" · $status", action.second))
                    .hoverEvent(plain)
                if (illustrated) AdaptArt.compactSkill(summary, instruction, points, amount, ratio, status to action.second, plain)
                else PaperDialogBody(summary, WIDTH)
            }
            illustrated -> AdaptArt.card(plain, skill.id, listOf(headline to GOLD, amount to VIOLET,
                hint to WHITE, action), ratio, tip)
            else -> PaperDialogBody(plain, WIDTH)
        }
        val buttons = buildList {
            slice.entries.forEachIndexed { i, ability ->
                add(abilityRow(i, skill, ability, view.points) { select(ability.id) })
            }
            if (size % 2 == 1 && (slice.pages > 1 || size > 8)) add(total("Изучено", skill.abilities.count { it.level > 0 }))
            addAll(slice.turns(turn))
        }
        val title = if (!compact) slice.title(skill.name) else {
            val heading = slice.title("${skill.name} · $level")
            if (AdaptArt.width(heading) <= 180) heading
            else "${skill.name} · ур. ${levels.replace(" ", "")}" +
                if (slice.pages == 1) "" else "  ${slice.page + 1}/${slice.pages}"
        }
        return screen("adapt.skill", title, listOf(body), buttons, 2)
    }

    fun find(initial: String, guide: (String) -> Unit, search: (AdaptSearch) -> Unit): PaperDialogScreen {
        fun draft(context: PaperDialogClickContext) =
            context.text(SEARCH).orEmpty().trim().take(QUERY_LIMIT).dropLastWhile(Char::isHighSurrogate)
        fun submit(filter: AdaptFilter): (PaperDialogClickContext) -> Unit = { context ->
            search(AdaptSearch(filter, draft(context)))
        }
        val body = prose(listOf(
            text("Уровни навыков дают ").append(text("опыт персонажа.", VIOLET)),
            text("За этот опыт вы получаете ").append(text("общие очки.", GOLD)),
        ))
        val buttons = listOf(
            control("find", "Найти по названию", AdaptArt.GREEN_BUTTON, "discovery", click = submit(AdaptFilter.NAME)),
            control("ready", "Можно изучить", icon = "enchanting",
                tip = text("Все улучшения, на которые хватает уровня и очков."), click = submit(AdaptFilter.READY)),
            control("learned", "Уже изучено", icon = "crafting",
                tip = text("Все ваши изученные способности."), click = submit(AdaptFilter.LEARNED)),
            control("guide", "Где взять очки", icon = "enchanting",
                tip = text("Как получить опыт и открыть способности.")) { guide(draft(it)) },
        )
        return screen("adapt.find", "Поиск и помощь", listOf(body), buttons).copy(inputs = listOf(
            PaperDialogTextInput(SEARCH, text("Например, «Топоры» или «Автосбор»"), initial = initial, width = WIDE,
                maxLength = QUERY_LIMIT)))
    }

    fun results(
        view: AdaptView, search: AdaptSearch, page: Int, select: (AdaptHit, Boolean) -> Unit,
        turn: (Int) -> Unit, change: () -> Unit, notice: String? = null,
    ): PaperDialogScreen {
        val hits = search.results(view)
        val slice = Slice(hits, page, PAGE_SIZE / 2)
        val summary = if (hits.isEmpty()) {
            val (headline, tip) = when (search.filter) {
                AdaptFilter.NAME -> if (search.query.isBlank())
                    "Введите название" to "Подойдёт часть названия навыка или способности."
                else "Ничего не найдено" to "Попробуйте ввести часть названия."
                AdaptFilter.LEARNED -> "Нет изученных способностей" to "В карточке навыка видно, как открыть первую способность."
                AdaptFilter.READY -> noOffers(view)
            }
            prose(listOf(text(headline, GOLD), text(tip)))
        } else {
            val left = "Найдено ${hits.size}"
            val right = "Очки ${view.points} из ${view.maxPower}"
            overview(text("$left · $right\nНавык     /     Способность"), "Навык" to left,
                "Способность" to right, VIOLET)
        }
        val buttons = buildList {
            slice.entries.forEachIndexed { index, hit ->
                add(skillRow(index, hit.skill, view.points) { select(hit, false) })
                add(abilityRow(index, hit.skill, hit.ability, view.points) { select(hit, true) })
            }
            if (hits.isEmpty()) add(control("change", "Изменить поиск", icon = "discovery") { change() })
            addAll(slice.turns(turn))
        }
        val label = if (search.filter == AdaptFilter.NAME && search.query.isNotBlank()) "Поиск · ${fit(search.query, 78)}" else search.filter.title
        val body = listOfNotNull(notice?.let { PaperDialogBody(text(it, GREEN), WIDTH) }, summary)
        return screen("adapt.results", slice.title(label), body, buttons, if (hits.isEmpty()) 1 else 2)
    }

    private fun noOffers(view: AdaptView): Pair<String, String> {
        val visible = view.skills.filter { it.abilities.isNotEmpty() }
        val candidates = visible.mapNotNull { it.nextAbility(view.points) }
        return when {
            visible.isEmpty() -> "Нет доступных способностей" to "Проверьте список навыков позже."
            visible.all { it.fullyLearned } -> "Всё изучено" to "У всех способностей максимальный ранг."
            candidates.isEmpty() -> "Нет доступных улучшений" to "Проверьте условия в карточках способностей."
            candidates.all { it.power > view.points } -> "Не хватает очков" to when {
                view.xpToNextPower != null -> "До нового очка — ${view.xpToNextPower} опыта персонажа."
                visible.any { s -> s.abilities.any { it.level > 0 && !it.permanent } } ->
                    "В разделе «Уже изучено» можно проверить, какие очки получится вернуть."
                else -> "Очки общие для всех навыков."
            }
            else -> "Не хватает уровня" to "Откройте навык, чтобы узнать, как получить опыт."
        }
    }

    fun ability(
        view: AdaptView, skill: AdaptSkillView, ability: AdaptAbilityView, failure: String?,
        refund: (() -> Unit)? = null, learn: (AdaptOffer) -> Unit,
    ): PaperDialogScreen {
        val reason = blockedReason(ability)
        val available = ability.canLearn(skill.level, view.points)
        val required = ability.requiredLevel
        val target = ability.level + 1
        val full = ability.level >= ability.maxLevel
        val rank = "${skill.name} · Ранг ${ability.level} из ${ability.maxLevel}"
        val inlineError = failure?.takeIf { available && AdaptArt.width(it) <= 222 }
        val status = when {
            inlineError != null -> inlineError to RED
            full -> "✔ Достигнут максимальный ранг" to VIOLET
            reason != null -> "Изучение пока недоступно" to MUTED
            available -> (if (target == 1) "Можно изучить" else "Можно получить ранг $target") to GREEN
            required != null && skill.level < required -> (if (skill.nextXp == null) "Навык уже на максимальном уровне" else AdaptArt.hint(skill)) to GOLD
            else -> "Не хватает общих очков" to GOLD
        }
        fun balance(label: String, have: Int, need: Int?): Pair<String, Int> = when {
            need == null || need < 0 || full -> "$label   $have" to WHITE
            have < need -> "$label   $have / $need   ·   ещё ${need - have}" to GOLD
            else -> "$label   $have / $need   ✔" to GREEN
        }
        val conditions = listOf(rank to VIOLET, status, balance("Уровень навыка", skill.level, required),
            balance("Общие очки", view.points, ability.power))
        val card = card(skill.id, conditions)
        val details = buildList {
            if (ability.description.isNotBlank()) add(text(ability.description))
            if (reason != null && !full) add(text(reason, GOLD))
            if (reason == null && view.points < ability.power) {
                val next = view.xpToNextPower
                add(if (next == null) text("Очки общие для всех навыков.")
                    else text("Повышайте уровни любых навыков.", VIOLET).appendNewline().append(nextPoint(next)))
            }
            if (ability.permanent && available) add(text("Эту способность нельзя будет забыть.", RED))
            if (failure != null && inlineError == null) add(text(failure, RED))
        }
        val buttons = buildList {
            if (available && required != null) {
                val offer = AdaptOffer(skill.id, ability.id, target, required, ability.power, ability.permanent)
                val action = if (target == 1) "Изучить" else "Получить ранг $target"
                add(control("confirm", "$action за ${adaptPoints(ability.power)}", AdaptArt.GREEN_BUTTON, "enchanting") {
                    learn(offer)
                })
            }
            if (refund != null && ability.level in 1..ability.maxLevel && !ability.permanent) {
                val action = if (ability.level == 1) "Забыть" else "Снять ранг"
                val effect = if (ability.level == 1) "Вы забудете способность."
                    else "Ранг способности снизится до ${ability.level - 1}."
                val tip = text(effect).appendNewline().append(text("Очко можно потратить снова."))
                add(control("refund", "$action · вернуть 1 очко", AdaptArt.RED_BUTTON, "chronos", tip) { refund() })
            }
        }
        val body = if (details.isEmpty()) listOf(card) else listOf(card, prose(details))
        return screen("adapt.ability", ability.name, body, buttons)
    }

    fun guide(view: AdaptView?, select: (String) -> Unit): PaperDialogScreen {
        val skill = view?.skills?.firstOrNull { it.id == "kinetics" }
        val jump = skill?.abilities?.firstOrNull { it.id == "kinetics-moon-jump" }
        val body = buildList {
            add(card("enchanting", listOf(
                "1. Уровни навыков дают опыт персонажа" to GOLD,
                "Уровень навыка открывает способности" to WHITE,
                "2. Выберите строку с плюсом" to GREEN,
                "Цена — 1 очко. Уровень сохраняется." to WHITE,
            )))
            val tips = buildList {
                add(text("Очки общие для всех навыков. ", GOLD)
                    .append(text("Вы получаете их за опыт персонажа даже между уровнями.")))
                view?.xpToNextPower?.let {
                    add(nextPoint(it))
                    add(text("Селин на спавне даёт задание на 1 очко в сутки.", GOLD))
                }
                if (jump != null) {
                    add(text("Пример · ${jump.name}", VIOLET))
                    add(text("Развивайте Кинетику ударами булавы. Изучите способность, чтобы прыгать выше."))
                    val reason = blockedReason(jump)
                    add(if (reason != null) text(reason, VIOLET) else text("Ранг ${jump.level + 1}  ·  Кинетика ур. ")
                        .append(text(jump.requiredLevel!!, VIOLET)).append(text("  ·  ${adaptPoints(jump.power)}", GOLD)))
                }
            }
            add(prose(tips))
        }
        val example = skill?.takeIf { jump != null }?.let { exampleSkill ->
            control("example", "Открыть Кинетику", icon = exampleSkill.id) { select(exampleSkill.id) }
        }
        return screen("adapt.guide", "Как развиваться", body, listOfNotNull(example))
    }

    fun training(route: Training, skills: () -> Unit, nested: Boolean = false, accept: () -> Unit): PaperDialogScreen {
        val icon = when (route) {
            Training.CRAFT -> "crafting"
            Training.MINE -> "pickaxe"
            Training.KILL -> "hunter"
            else -> "discovery"
        }
        val target = card(icon, listOf(route.objective to GOLD, route.hint to WHITE,
            "+1 очко навыков" to GREEN, "Задание доступно раз в сутки" to MUTED))
        return screen("adapt.training", "Задание Селин", listOf(target), listOf(
            control("accept", "Взять задание", AdaptArt.GREEN_BUTTON, icon) { accept() },
            control("skills", "Навыки", icon = "enchanting") { skills() },
        ), nested = nested)
    }

    fun unavailable(
        skillId: String?, abilityId: String?, noProfile: Boolean, retry: () -> Unit,
        nested: Boolean = skillId != null, screenId: String? = null,
    ): PaperDialogScreen {
        val (id, message) = when {
            abilityId != null -> "adapt.ability" to "Эта способность больше недоступна."
            skillId != null -> "adapt.skill" to "Этот навык больше недоступен."
            else -> "adapt.skills" to "Пока нет доступных навыков."
        }
        val problem = if (noProfile) text("Не удалось получить данные навыков.", RED) else text(message)
        return screen(screenId ?: id, "Навыки", listOf(PaperDialogBody(problem, WIDTH)),
            listOf(control("retry", "Обновить", icon = "chronos") { retry() }), nested = nested)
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
        } else text("${next.name} · ранг ${next.level + 1}", VIOLET)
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

    private fun blockedReason(ability: AdaptAbilityView): String? = when {
        ability.level >= ability.maxLevel -> "Достигнут максимальный ранг."
        ability.blockedReason != null -> ability.blockedReason
        ability.learnableLevel == null -> "Изучение пока недоступно."
        else -> null
    }

    private fun skillRow(
        index: Int, skill: AdaptSkillView, points: Int, compact: Boolean = false, click: () -> Unit,
    ): PaperDialogButton {
        val next = skill.nextAbility(points)
        val ready = next?.canLearn(skill.level, points) == true
        val prefix = AdaptArt.entryMark(ready, skill.fullyLearned)
        val color = when {
            ready -> GREEN
            skill.fullyLearned -> VIOLET
            else -> WHITE
        }
        val width = if (compact) AdaptArt.indexWidth(index) else HALF
        val caption = (prefix + " " + fit(skill.name, if (compact) width - 14 else 84)).trimStart()
        val plain = if (compact) text(caption, color) else text(caption, color).append(text(" · ур. ${skill.level}", VIOLET))
        val face = picture(plain) {
            if (compact) AdaptArt.indexButton(width, skill.name, skill.id, prefix, color)
            else AdaptArt.entry(skill.name, skill.level.toString(), skill.id, ready, skill.fullyLearned, false)
        }
        val title = if (compact && next == null) "${skill.name} · ур. ${skill.level}" else skill.name
        return PaperDialogButton(PaperDialogActionId.of("skill_$index"), face,
            tooltip(title, skill.description, skillStatus(skill, next, points)), width) { click() }
    }

    private fun abilityRow(
        index: Int, skill: AdaptSkillView, ability: AdaptAbilityView, points: Int, click: () -> Unit,
    ): PaperDialogButton {
        val ready = ability.canLearn(skill.level, points)
        val full = ability.level >= ability.maxLevel
        val rank = if (!full && ability.blockedReason != null) "—" else "${ability.level}/${ability.maxLevel}"
        val status = (AdaptArt.entryMark(ready, full) + " " + rank).trimStart()
        val tone = when {
            ready -> GREEN
            ability.level > 0 -> VIOLET
            else -> GOLD
        }
        val name = ability.shortName ?: ability.name
        val label = text(fit(name, 100), WHITE).append(text(" · $status", tone))
        val face = picture(label) { AdaptArt.entry(name, rank, null, ready, full, ability.level > 0) }
        val detail = when (val reason = blockedReason(ability)) {
            null -> requirements(skill, ability, points)
            else -> text(reason, if (full) VIOLET else MUTED)
        }
        val description = ability.description.ifBlank { skill.name }
        return PaperDialogButton(PaperDialogActionId.of("ability_$index"), face,
            tooltip(ability.name, abilityPreview(description), detail), HALF) { click() }
    }

    private fun total(label: String, count: Int) = PaperDialogButton.decoration(PaperDialogActionId.of("count"),
        picture(text("$label · $count", MUTED)) { AdaptArt.inscription("$label · $count") }, HALF)

    private fun control(
        id: String, label: String, skin: Int = AdaptArt.BLUE_BUTTON, icon: String? = null,
        tip: Component = Component.empty(), click: (PaperDialogClickContext) -> Unit,
    ): PaperDialogButton {
        val button = if (skin == AdaptArt.HALF_GREEN || skin == AdaptArt.HALF_BLUE) HALF else WIDE
        val color = when (skin) {
            AdaptArt.GREEN_BUTTON, AdaptArt.HALF_GREEN -> GREEN
            AdaptArt.RED_BUTTON -> RED
            else -> WHITE
        }
        return PaperDialogButton(PaperDialogActionId.of(id),
            picture(text(label, color)) { AdaptArt.control(label, skin, button, icon) }, tip, button, onClick = click)
    }

    private fun overview(summary: Component, left: Pair<String, String>, right: Pair<String, String>, accent: Int) =
        if (illustrated) AdaptArt.overview(summary, left, right, accent) else PaperDialogBody(summary, WIDTH)

    private fun card(id: String, lines: List<Pair<String, Int>>): PaperDialogBody {
        val fallback = Component.join(JoinConfiguration.newlines(), lines.map { (line, color) -> text(line, color) })
        return if (illustrated) AdaptArt.card(fallback, id, lines, hover = fallback) else PaperDialogBody(fallback, WIDTH)
    }

    private fun prose(lines: List<Component>): PaperDialogBody {
        val fallback = Component.join(JoinConfiguration.newlines(), lines)
        return if (illustrated) AdaptArt.prose(fallback) else PaperDialogBody(fallback, WIDTH)
    }

    private fun screen(
        id: String, title: String, body: List<PaperDialogBody>, buttons: List<PaperDialogButton>,
        columns: Int = 1, nested: Boolean = true,
    ): PaperDialogScreen {
        val plain = text(title, VIOLET)
        val footer = when {
            illustrated -> AtlasControls.exit(nested, ::skillPicture)
            nested -> PaperDialogButton(PaperDialogActionId.of("back"), text("‹ Назад", WHITE), width = 92) {}
            else -> null
        }
        return PaperDialogScreen(id = id, title = picture(plain) { AdaptArt.title(title) }, externalTitle = plain,
            body = body, buttons = buttons, columns = columns, exitButton = footer)
    }

    private inline fun picture(plain: Component, draw: () -> Component) =
        if (illustrated) skillPicture(plain, draw()) else plain

    private inner class Slice<T>(all: List<T>, requested: Int, size: Int = PAGE_SIZE) {
        val pages = all.lastIndex.coerceAtLeast(0) / size + 1
        val page = requested.coerceIn(0, pages - 1)
        val entries = all.subList(page * size, minOf((page + 1) * size, all.size))
        fun title(caption: String) = if (pages == 1) caption else "$caption   ${page + 1} / $pages"
        fun turns(turn: (Int) -> Unit) = AtlasControls.turns(page, pages, illustrated, ::skillPicture, turn, directional = pages == 2)
    }

    private fun nextPoint(xp: Long) = text("До нового очка — ").append(text(xp, GOLD)).append(text(" опыта персонажа."))

    // At 320 × 240, a first-row tooltip has room for six lines plus title, gap and requirements.
    // Measure only. Keep the client's wrapping and the full description on the ability card.
    private fun abilityPreview(description: String): String {
        val wrapped = DialogTextLayout.layout(text(description), TextAlignment.LEFT, 170 + 8)
        if (wrapped !is TextLayoutResult.Aligned || wrapped.lineCount <= 6) return description
        val prefix = description.take(150)
        val stop = prefix.lastIndexOf(". ")
        return if (stop >= 0) prefix.take(stop + 1) else prefix.substringBeforeLast(' ').trimEnd() + "…"
    }

    // Buttons wrap at 170 px, text hovers at a viewport-dependent width. Send only intentional breaks.
    private fun tooltip(name: String, description: String, status: Component) =
        text(name, VIOLET).appendNewline().append(text(description))
            .append(text("\n\n")).append(status)

    private companion object {
        const val PAGE_SIZE = 8
        private const val WIDTH = 298
        private const val QUERY_LIMIT = 40
        private val SEARCH = PaperDialogInputId.of("skills_search")
        private val number = NumberFormat.getNumberInstance(Locale.forLanguageTag("ru")).apply {
            isGroupingUsed = false
            maximumFractionDigits = 2
        }
    }
}
