@file:Suppress("INVISIBLE_MEMBER", "INVISIBLE_REFERENCE") // Core's headless presenter and registered action keys.

package ru.arc.adapt

import io.kotest.core.spec.style.StringSpec
import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldContain
import io.kotest.matchers.string.shouldNotContain
import io.mockk.every
import io.mockk.mockk
import io.mockk.mockkObject
import io.mockk.spyk
import io.mockk.unmockkObject
import io.papermc.paper.connection.PlayerGameConnection
import net.kyori.adventure.key.Key
import net.kyori.adventure.text.Component
import net.kyori.adventure.text.TextComponent
import net.kyori.adventure.text.TranslatableComponent
import net.kyori.adventure.text.format.NamedTextColor
import net.kyori.adventure.text.format.ShadowColor
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer
import org.bukkit.entity.Player
import ru.arc.gui.ArcMenus
import ru.arc.gui.MenuEscapeBehavior
import ru.arc.paper.menu.DialogDecoration
import ru.arc.paper.menu.PaperDialogRuntime
import ru.arc.paper.menu.PaperDialogScreen
import ru.arc.paper.menu.PaperDialogSessionRegistration
import ru.arc.paper.testing.MockBukkitTestRuntime

class AdaptDialogTest : StringSpec({
    val ability = AdaptAbilityView("vein", "Добыча жилы", "Добывайте руду крадучись.", 0, 3, 5)
    val pickaxe = AdaptSkillView("pickaxe", "Горное дело", "Добывайте руду киркой.", 7, 45.5, 80.0, listOf(ability))
    val profile = AdaptView(14, 6, listOf(pickaxe), maxPower = 9, xpToNextPower = 243)
    val jump = AdaptAbilityView("kinetics-moon-jump", "Лунный прыжок", "Прыгайте выше.", 0, 3, 8)
    val kinetics = AdaptSkillView("kinetics", "Кинетика", "Отбрасывайте мобов ударами. Бейте их булавой.",
        1, 24.0, 50.0, listOf(jump))

    "the offer is exact and no purchase is offered for locked, maxed or unaffordable abilities" {
        for (theme in listOf(null, DialogDecoration.library())) {
            val layout = AdaptDialogLayout(theme)
            val offers = mutableListOf<AdaptOffer>()
            fun card(a: AdaptAbilityView, v: AdaptView = profile, s: AdaptSkillView = pickaxe) =
                layout.ability(v, s, a, null) { offers.add(it) }

            val permanent = card(ability.copy(permanent = true))
            permanent.bodyText() shouldContain "нельзя будет забыть"
            permanent.bodyText() shouldContain "Уровень навыка   7 / 5   ✔"
            plain(permanent.buttons.single().label) shouldBe "Изучить за 1 очко"
            offers.isEmpty() shouldBe true
            permanent.buttons.single().onClick.handle(mockk())
            offers.single() shouldBe AdaptOffer("pickaxe", "vein", 1, 5, 1, true)

            val blocked = card(ability.copy(blockedReason = "Сначала изучите «Чутьё на руду»."))
            blocked.bodyText() shouldContain "Сначала изучите"
            listOf(
                blocked, card(ability.copy(requiredLevel = null)), card(ability.copy(level = 3)),
                card(ability, profile.copy(points = 0)), card(ability, s = pickaxe.copy(level = 4)),
                card(ability.copy(power = 2), profile.copy(points = 1)),
            ).forEach { it.buttons.isEmpty() shouldBe true }
        }
    }

    "returning one point only applies to learned non-permanent ranks, even at the maximum" {
        for (theme in listOf(null, DialogDecoration.library())) {
            val layout = AdaptDialogLayout(theme)
            var refunds = 0
            fun card(rank: Int, permanent: Boolean = false) = layout.ability(
                profile, pickaxe, ability.copy(level = rank, permanent = permanent,
                    requiredLevel = if (rank == ability.maxLevel) null else 5),
                null, refund = { refunds++ },
            ) { error("Refund must not purchase a rank") }
            card(0).buttons.single().id.value shouldBe "confirm"
            card(1, permanent = true).buttons.single().id.value shouldBe "confirm"
            card(3, permanent = true).buttons.isEmpty() shouldBe true
            card(ability.maxLevel + 2).buttons.isEmpty() shouldBe true
            val both = card(1)
            both.buttons.map { it.id.value } shouldBe listOf("confirm", "refund")
            plain(both.buttons.first().label) shouldBe "Получить ранг 2 за 1 очко"
            plain(both.buttons.last().label) shouldBe "Забыть · вернуть 1 очко"
            plain(both.buttons.last().tooltip) shouldContain "Вы забудете способность."
            val maxed = card(3).buttons.single()
            maxed.id.value shouldBe "refund"
            plain(maxed.label) shouldBe "Снять ранг · вернуть 1 очко"
            plain(maxed.tooltip) shouldContain "Ранг способности снизится до 2."
            refunds shouldBe 0
            maxed.onClick.handle(mockk())
            refunds shouldBe 1
        }
    }

    "full and short pages keep IDs, complete localized tooltips and a readable fallback without the pack" {
        val longName = "Очень длинное название способности, которая открывает новый рецепт"
        val description = "Нажмите ПКМ по блоку железной киркой или лучше.\nПодсветку видите только вы."
        val layout = AdaptDialogLayout(DialogDecoration.library())
        val tools = listOf(pickaxe.copy(id = "axes", name = "Топоры"), pickaxe.copy(id = "swords", name = "Мечи"))
        val labels = layout.skills(profile.copy(skills = tools), 0, {}, {}, {}).buttons.map { it.label }
        plain(art(labels[0])) shouldContain Character.toString(0xF5041)
        plain(art(labels[1])) shouldContain Character.toString(0xF5046)
        plain(labels[0]) shouldContain "Топоры"
        plain(labels[1]) shouldContain "Мечи"
        val skills = List(41) { pickaxe.copy(id = "skill-$it", name = longName, description = description) }
        val view = profile.copy(skills = skills)
        val root = layout.skills(view, 0, {}, {}, {})
        root.buttons.size shouldBe 22
        root.buttons.takeLast(4).map { it.id.value } shouldBe listOf("search", "guide", "fill_previous", "next")
        root.buttons.all { it.width == 143 } shouldBe true
        root.exitButton!!.width shouldBe 92
        root.exitButton!!.closeDialogBeforeAction shouldBe true
        plain(root.buttons[19].label) shouldBe "Где взять очки"
        plain(art(root.body.single().text)).lines().size shouldBe 2
        root.bodyText() shouldContain "Уровень персонажа 14"
        root.bodyText() shouldContain "+ Можно изучить"
        root.bodyText() shouldContain "Очки 6 из 9"
        val last = layout.skills(view, 999, {}, {}, {})
        last.bodyText() shouldContain "+ Можно изучить"
        last.buttons.map { it.id.value } shouldBe listOf("skill_0", "skill_1", "skill_2", "skill_3", "skill_4",
            "count", "search", "guide", "previous", "fill_next")
        last.buttons[5].isDecoration shouldBe true
        val item = last.buttons.first()
        plain(item.label) shouldContain "…"
        plain(item.tooltip) shouldBe ("$longName\n$description\n\n+ Можно изучить «Добыча жилы»\n" +
            "Уровень навыка  7 · нужен 5\nЦена  1 очко · свободно 6")
        val basic = AdaptDialogLayout(null).skill(profile, pickaxe, 0, null, {}, {})
        basic.bodyText() shouldContain "45,5 / 80 опыта"
        basic.bodyText().any { it.code >= 0xE000 } shouldBe false
        plain(basic.buttons.single().label) shouldContain ability.name
    }

    "skill tooltips leave paragraph wrapping to the client and preserve the original line breaks" {
        val description = "Присядьте и срубите бревно. Остальные брёвна упадут одно за другим, " +
            "пока вы крадётесь с тем же топором в руке.\nКаждое бревно расходует сытость."
        val feller = AdaptAbilityView("axe-iris-feller", "Непрерывная рубка", description, 0, 3, 9)
        val axes = pickaxe.copy(id = "axes", name = "Топоры", level = 0, abilities = listOf(feller))
        val view = profile.copy(skills = listOf(axes), points = 0)
        for (skin in listOf(null, DialogDecoration.library())) {
            val layout = AdaptDialogLayout(skin)
            val button = layout.skill(view, axes, 0, null, {}, {}).buttons.single()
            plain(button.tooltip) shouldBe ("Непрерывная рубка\n$description\n\n" +
                "Уровень навыка  0/9 · ещё 9\nЦена  1 очко · свободно 0")
            val results = layout.results(view, AdaptSearch(AdaptFilter.NAME, "Топоры"), 0, { _, _ -> }, {}, {})
            plain(results.buttons[1].tooltip) shouldBe plain(button.tooltip)
        }
    }

    "a long first-row ability keeps its title and requirements in the preview and all details on the card" {
        val opening = "Присядьте и нажмите ПКМ с костями, чтобы призвать временного слугу. " +
            "За каждый уровень можно держать ещё одного."
        val description = "$opening Слуги наследуют магию крови и атакуют ваших врагов. " +
            "При превышении лимита исчезает старейший слуга."
        val servant = AdaptAbilityView("tragoul-skeletal-servant", "Слуга-скелет", description, 0, 5, 13)
        val magic = pickaxe.copy(id = "tragoul", name = "Магия крови", level = 0, abilities = listOf(servant))
        val view = profile.copy(skills = listOf(magic), points = 1)
        for (skin in listOf(null, DialogDecoration.library())) {
            val layout = AdaptDialogLayout(skin)
            val button = layout.skill(view, magic, 0, null, {}, {}).buttons.single()
            plain(button.tooltip) shouldBe ("Слуга-скелет\n$opening\n\n" +
                "Уровень навыка  0/13 · ещё 13\nЦена  1 очко · свободно 1")
            val results = layout.results(view, AdaptSearch(AdaptFilter.NAME, "Слуга"), 0, { _, _ -> }, {}, {})
            plain(results.buttons[1].tooltip) shouldBe plain(button.tooltip)
            layout.ability(view, magic, servant, null) {}.bodyText() shouldContain description
        }
    }

    "Axes show the exact skill level threshold, a usable point and completion without relying on colour alone" {
        val pickup = AdaptAbilityView("axe-drop-to-inventory", "Автосбор", "", 0, 1, 5)
        val axes = AdaptSkillView("axes", "Топоры", "Рубите деревья.", 1, 0.0, 1500.0, listOf(pickup))
        for (theme in listOf(null, DialogDecoration.library())) {
            val layout = AdaptDialogLayout(theme)
            fun root(skill: AdaptSkillView, points: Int = 1) =
                layout.skills(AdaptView(1, points, listOf(skill), maxPower = 1), 0, {}, {}, {})
            val short = root(axes)
            short.bodyText() shouldContain "Развивайте навыки"
            short.bodyText() shouldContain "Очки 1 из 1"
            if (theme != null) plain(art(short.body.single().text)).lines().size shouldBe 2
            val button = short.buttons.first()
            if (theme != null) {
                val icon = art(button.label).children().single { it.font() == Key.key("arc:skills") &&
                    plain(it) == Character.toString(0xF5041) }
                plain(icon).codePoints().toArray().single() shouldBe 0xF5041
                icon.color() shouldBe NamedTextColor.WHITE
                icon.shadowColor() shouldBe ShadowColor.none()
                val fallback = root(axes.copy(id = "golemancy")).buttons.first().label
                plain(art(fallback)).codePoints().anyMatch { it == 0xF504D } shouldBe true
                plain(fallback) shouldContain "Топоры"
            }
            button.label.colorOf("Топоры") shouldBe 0xFFFFFF
            plain(button.label) shouldNotContain "+"
            plain(button.tooltip) shouldContain "Автосбор · ранг 1\nУровень навыка  1/5 · ещё 4\nЦена  1 очко · свободно 1"
            val list = layout.skill(profile.copy(points = 1), axes, 0, null, {}, {})
            list.bodyText() shouldContain "Рубите деревья топором"
            list.bodyText() shouldContain "Автосбор · ещё 4 ур."
            plain(list.buttons.single().tooltip) shouldContain "Уровень навыка  1/5 · ещё 4\nЦена  1 очко · свободно 1"
            val capped = root(axes.copy(nextXp = null))
            plain(capped.buttons.first().tooltip) shouldContain "Навык уже на максимальном уровне."

            val enough = axes.copy(level = 5)
            val ready = root(enough).buttons.first()
            ready.label.colorOf("+ Топоры") shouldBe AdaptArt.GREEN
            plain(ready.tooltip) shouldContain "+ Можно изучить «Автосбор»"
            plain(ready.tooltip) shouldNotContain "не хватает"
            plain(ready.tooltip) shouldContain "Цена  1 очко · свободно 1"
            val spent = root(enough, 0)
            spent.bodyText() shouldContain "Очки потрачены"
            spent.buttons.first().label.colorOf("Топоры") shouldBe 0xFFFFFF
            plain(spent.buttons.first().tooltip) shouldContain "Цена  1 очко · свободно 0"

            val complete = enough.copy(abilities = listOf(pickup.copy(level = 1, requiredLevel = null)))
            val finished = root(complete, 0)
            finished.bodyText() shouldContain "✔ Всё изучено"
            if (theme != null) plain(art(finished.body.single().text)).lines().size shouldBe 2
            finished.buttons.first().label.colorOf("✔ Топоры") shouldBe AdaptArt.VIOLET
            plain(finished.buttons.first().tooltip) shouldContain "Все способности на максимуме."
            val child = layout.skill(profile, complete, 0, null, {}, {})
            child.buttons.single().label.colorOf(" · ✔ 1/1") shouldBe AdaptArt.VIOLET
        }
    }

    "only eligible offers on either page get a plus and empty or locked skills never look completed" {
        val layout = AdaptDialogLayout(DialogDecoration.library())
        val empty = kinetics.copy(abilities = emptyList())
        val locked = pickaxe.copy(abilities = listOf(ability.copy(blockedReason = "Требуется щит.")))
        fun root(skills: List<AdaptSkillView>, page: Int = 0) =
            layout.skills(profile.copy(skills = skills), page, {}, {}, {})
        val hidden = root(listOf(empty))
        hidden.bodyText() shouldContain "Нет способностей"
        hidden.buttons.first().label.colorOf("Кинетика") shouldBe 0xFFFFFF
        plain(hidden.buttons.first().tooltip) shouldContain "Пока нет доступных способностей."
        val blocked = root(listOf(locked, empty))
        blocked.bodyText() shouldContain "Пока недоступно"
        blocked.buttons.first().label.colorOf("Горное дело") shouldBe 0xFFFFFF
        plain(blocked.buttons.first().tooltip) shouldContain "Добыча жилы · Требуется щит."
        val skills = List(18) { kinetics.copy(id = "skill-$it") } +
            pickaxe.copy(abilities = listOf(ability.copy(level = 1))) + List(16) { kinetics.copy(id = "more-$it") }
        val first = root(skills)
        first.bodyText() shouldContain "+ На стр. 2"
        first.buttons.take(18).forEach { plain(it.label) shouldNotContain "+" }
        val second = root(skills, 1)
        second.bodyText() shouldContain "+ Можно изучить"
        second.buttons.first().label.colorOf("+ Горное дело") shouldBe AdaptArt.GREEN
        plain(second.buttons.first().tooltip) shouldContain "+ Можно улучшить «Добыча жилы»"
    }

    "the guide explains the choice, limits and next point without assuming a character level or access to the example" {
        val layout = AdaptDialogLayout(null)
        val guide = layout.guide(profile.copy(skills = listOf(kinetics))) {}
        guide.bodyText() shouldContain "Уровни навыков дают опыт персонажа"
        guide.bodyText() shouldContain "Уровень навыка открывает способности"
        guide.bodyText() shouldContain "Цена — 1 очко"
        guide.bodyText() shouldContain "Уровень сохраняется."
        guide.bodyText() shouldContain "Очки общие для всех навыков."
        guide.bodyText() shouldContain "До нового очка — 243 опыта персонажа."
        guide.bodyText() shouldContain "Пример · Лунный прыжок"
        guide.bodyText() shouldContain "Ранг 1  ·  Кинетика ур. 8  ·  1 очко"
        guide.bodyText() shouldContain "между уровнями"
        guide.buttons.single().closeDialogBeforeAction shouldBe false
        fun example(a: AdaptAbilityView) =
            layout.guide(profile.copy(skills = listOf(kinetics.copy(abilities = listOf(a))))) {}.bodyText()
        example(jump.copy(level = 1, requiredLevel = 13)) shouldContain
            "Ранг 2  ·  Кинетика ур. 13  ·  1 очко"
        example(jump.copy(level = 3, requiredLevel = null)) shouldContain "Достигнут максимальный ранг."
        example(jump.copy(level = 3, requiredLevel = null)) shouldNotContain "Ранг 4"
        val hidden = layout.guide(profile.copy(skills = listOf(kinetics.copy(abilities = emptyList())), xpToNextPower = null)) {}
        hidden.buttons.isEmpty() shouldBe true
        hidden.bodyText() shouldNotContain jump.name
        hidden.bodyText() shouldNotContain "До нового очка"
    }

    "the card distinguishes a low skill level from missing points, including after a changed offer" {
        val layout = AdaptDialogLayout(null)
        fun summary(skill: AdaptSkillView = kinetics, v: AdaptView = profile, error: String? = null) =
            layout.ability(v, skill, jump, error) {}.bodyText()

        val poor = profile.copy(points = 0)
        val both = summary(v = poor, error = "Условия изменились.")
        both shouldContain "Кинетика · Ранг 0 из 3"
        both shouldContain "Уровень навыка   1 / 8   ·   ещё 7"
        both shouldContain "Общие очки   0 / 1   ·   ещё 1"
        both shouldContain "Бейте врагов булавой"
        both shouldContain "До нового очка — 243 опыта персонажа."
        both shouldContain "Условия изменились."
        val pointsOnly = summary(kinetics.copy(level = 8), poor)
        pointsOnly shouldNotContain "Бейте врагов булавой"
        pointsOnly shouldContain "Уровень навыка   8 / 8   ✔"
        pointsOnly shouldContain "Повышайте уровни любых навыков.\nДо нового очка — 243 опыта персонажа."
        summary() shouldNotContain "До нового очка"
        summary(kinetics.copy(nextXp = null), poor.copy(xpToNextPower = null)) shouldNotContain "Повышайте"
        val ready = layout.skill(profile, kinetics.copy(level = 8), 0, null, {}, {})
        ready.bodyText() shouldContain "Бейте врагов булавой"
        ready.bodyText() shouldContain "+ Можно изучить"
        ready.bodyText() shouldContain "Свободно 6 из 9"
        plain(ready.buttons.single().label) shouldContain "+ 0/3"
        val blocked = layout.skill(poor, kinetics, 0, null, {}, {})
        plain(blocked.buttons.single().label) shouldNotContain "+"
    }

    "real callbacks refresh on failure, retire completed confirmations and restore both visited pages for either Escape setting" {
        MockBukkitTestRuntime.open().use { paper ->
            val plugin = paper.createSimplePlugin("AdaptHistory")
            val player: Player = spyk(paper.addPlayer("Prospector"))
            every { player.isOnline } returns true
            var closes = 0
            every { player invokeNoArgs "closeDialog" } answers { closes++; Unit }
            val connection = mockk<PlayerGameConnection> { every { this@mockk.player } returns player }
            val field = ArcMenus.javaClass.getDeclaredField("dialogRuntime").apply { isAccessible = true }
            val previous = field.get(ArcMenus)
            lateinit var shown: PaperDialogScreen
            lateinit var keys: PaperDialogSessionRegistration
            mockkObject(MenuEscapeBehavior)
            try {
                PaperDialogRuntime(plugin) { _, screen, registration ->
                    shown = screen
                    keys = registration
                }.use { runtime ->
                    field.set(ArcMenus, runtime)
                    fun send(key: Key) = runtime.onCustomClick(mockk {
                        every { commonConnection } returns connection
                        every { identifier } returns key
                        every { dialogResponseView } returns null
                    })
                    fun press(id: String?, expected: String): Key {
                        val button = if (id == null) requireNotNull(shown.exitButton) else shown.buttons.single { it.id.value == id }
                        val key = Key.key(keys.key(button.id))
                        send(key)
                        shown.id shouldBe expected
                        return key
                    }
                    for (goesBack in listOf(true, false)) {
                        every { MenuEscapeBehavior.goesBack(player) } returns goesBack
                        var level = 0
                        var ready = false
                        var reject = true
                        var rejectRefund = true
                        val dialog = AdaptDialog(read = { _, id ->
                            if (!ready) null else {
                                val abilities = if (id == null) emptyList() else
                                    List(24) { ability.copy(id = "other-$it") } + ability.copy(level = level)
                                val skills = List(7) { pickaxe.copy(id = "other-$it") } +
                                    kinetics.copy(abilities = if (id == "kinetics") listOf(jump) else emptyList()) +
                                    pickaxe.copy(abilities = abilities)
                                profile.copy(skills = skills)
                            }
                        }, learn = { _, offer ->
                            offer shouldBe AdaptOffer("pickaxe", "vein", level + 1, 5)
                            if (reject) "Условия изменились." else {
                                level++
                                null
                            }
                        }, refund = { _, skill, id, rank ->
                            skill shouldBe "pickaxe"
                            id shouldBe "vein"
                            rank shouldBe level
                            if (rejectRefund) "От этого уровня зависит другая способность." else {
                                level--
                                null
                            }
                        })
                        dialog.open(player)
                        val initialCloses = closes
                        ready = true
                        press("retry", "adapt.skills")
                        press("search", "adapt.find")
                        press("guide", "adapt.guide")
                        press("example", "adapt.skill")
                        plain(shown.externalTitle) shouldBe "Кинетика"
                        press(null, "adapt.guide")
                        press(null, "adapt.find")
                        press(null, "adapt.skills")
                        shown.buttons.last().id.value shouldBe "search"
                        press("skill_8", "adapt.skill")
                        shown.buttons.takeLast(2).map { it.id.value } shouldBe listOf("fill_previous", "next")
                        keys.actions.keys.none { it.value == "previous" || it.value == "fill_previous" } shouldBe true
                        press("next", "adapt.skill")
                        keys.actions.keys.none { it.value == "next" || it.value == "fill_next" } shouldBe true
                        press("ability_4", "adapt.ability")
                        press("confirm", "adapt.ability")
                        shown.bodyText() shouldContain "Условия изменились."
                        reject = false
                        repeat(3) { step ->
                            if (step > 0) press("ability_4", "adapt.ability")
                            val spent = press("confirm", "adapt.skill")
                            send(spent)
                            level shouldBe step + 1
                            shown.buttons.takeLast(2).map { it.id.value } shouldBe listOf("previous", "fill_next")
                            shown.bodyText() shouldContain "✔ Ранг ${step + 1}/3"
                            plain(skillText(shown.body.single().text).hoverEvent()!!.value() as Component) shouldContain "Вы изучили"
                        }
                        press(null, "adapt.skills")
                        shown.buttons.last().id.value shouldBe "search"
                        closes shouldBe initialCloses
                        press("skill_8", "adapt.skill")
                        press("next", "adapt.skill")
                        press("ability_4", "adapt.ability")
                        press("refund", "adapt.ability")
                        shown.bodyText() shouldContain "От этого уровня зависит другая способность."
                        level shouldBe 3
                        rejectRefund = false
                        val refunded = press("refund", "adapt.skill")
                        send(refunded)
                        level shouldBe 2
                        shown.bodyText() shouldContain "Вернули 1 очко"
                        plain(skillText(shown.body.single().text).hoverEvent()!!.value() as Component) shouldContain "Вы вернули 1 очко"
                        shown.buttons.takeLast(2).map { it.id.value } shouldBe listOf("previous", "fill_next")
                        closes shouldBe initialCloses
                    }
                }
            } finally {
                field.set(ArcMenus, previous)
                unmockkObject(MenuEscapeBehavior)
            }
        }
    }
})

internal fun skillText(component: Component, artwork: Boolean = false): Component {
    if (component !is TranslatableComponent || component.key() != "arc.ui.skills.atlas") return component
    component.fallback() shouldBe "%s"
    component.arguments().size shouldBe 2
    return component.arguments()[if (artwork) 1 else 0].value() as Component
}
private fun art(component: Component) = skillText(component, artwork = true)
private fun plain(component: Component) = PlainTextComponentSerializer.plainText().serialize(skillText(component))
private fun Component.colorOf(value: String): Int? =
    if (this is TranslatableComponent && key() == "arc.ui.skills.atlas") skillText(this).colorOf(value)
    else if (this is TextComponent && content() == value) color()?.value()
    else children().firstNotNullOfOrNull { it.colorOf(value) }
private fun PaperDialogScreen.bodyText() = body.joinToString("\n") { plain(it.text) }
