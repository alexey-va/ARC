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
    val ability = AdaptAbilityView("vein", "Добыча жилы", "Добывайте руду крадучись.", 0, 3, 5, power = 2)
    val pickaxe = AdaptSkillView("pickaxe", "Горное дело", "Добывайте руду киркой.", 7, 45.5, 80.0, listOf(ability), 17)
    val profile = AdaptView(14, 6, listOf(pickaxe), maxPower = 9, xpToNextPower = 243)
    val jump = AdaptAbilityView("kinetics-moon-jump", "Лунный прыжок", "Прыгайте выше.", 0, 3, 8)
    val kinetics = AdaptSkillView("kinetics", "Кинетика", "Отбрасывайте мобов ударами. Бейте их булавой.",
        1, 24.0, 50.0, listOf(jump), 3)

    "the offer is exact and no purchase is offered for locked, maxed or unaffordable abilities" {
        for (theme in listOf(null, DialogDecoration.library())) {
            val layout = AdaptDialogLayout(theme)
            val offers = mutableListOf<AdaptOffer>()
            fun card(a: AdaptAbilityView, v: AdaptView = profile, s: AdaptSkillView = pickaxe) =
                layout.ability(v, s, a, null, { offers.add(it) }, null)

            val permanent = card(ability.copy(permanent = true))
            permanent.bodyText() shouldContain "нельзя будет забыть"
            if (theme == null) permanent.bodyText() shouldContain "Ресурс · Нужно · Есть\nЗнания навыка · 5 · 17"
            offers.isEmpty() shouldBe true
            permanent.buttons.single().onClick.handle(mockk())
            offers.single() shouldBe AdaptOffer("pickaxe", "vein", 1, 5, 2, true)

            val blocked = card(ability.copy(blockedReason = "Сначала изучите «Чутьё на руду»."))
            blocked.bodyText() shouldContain "Сначала изучите"
            listOf(
                blocked, card(ability.copy(cost = null)), card(ability.copy(level = 3)),
                card(ability, profile.copy(points = 1)), card(ability, s = pickaxe.copy(knowledge = 4)),
            ).forEach { it.buttons.isEmpty() shouldBe true }
            val maxed = layout.ability(profile, pickaxe, ability.copy(level = 3), null, {}, {})
            maxed.buttons.single().id.value shouldBe "details"
            maxed.buttons.single().closeDialogBeforeAction shouldBe true
        }
    }

    "full and short pages keep IDs, complete localized tooltips and a readable fallback without the pack" {
        val longName = "Очень длинное название способности, которая открывает новый рецепт"
        val description = "Нажмите ПКМ по блоку железной киркой или лучше.\nПодсветку видите только вы."
        val layout = AdaptDialogLayout(DialogDecoration.library())
        val tools = listOf(pickaxe.copy(id = "axes", name = "Топоры"), pickaxe.copy(id = "swords", name = "Мечи"))
        val labels = layout.skills(profile.copy(skills = tools), 0, {}, {}, {}).buttons.map { plain(it.label) }
        labels[0] shouldContain "🪓"
        labels[1] shouldContain "\uE18B"
        val skills = List(13) { pickaxe.copy(id = "skill-$it", name = longName, description = description) }
        val view = profile.copy(skills = skills)
        val root = layout.skills(view, 0, {}, {}, {})
        root.buttons.size shouldBe 14
        root.buttons.takeLast(2).map { it.id.value } shouldBe listOf("guide", "next")
        plain(root.buttons[12].label) shouldBe "Как развиваться ›"
        // A fifth 9px line pushes the pagination button below the 26.3 viewport at 512 × 288.
        val summary = root.bodyText().lines()
        summary.size shouldBe 4
        summary[1] shouldContain "Уровень персонажа"
        summary[1] shouldContain "+ Можно выбрать способность"
        summary[2] shouldContain "Очки общие для всех навыков"
        summary[2] shouldContain "Свободно очков  6 из 9"
        val last = layout.skills(view, 999, {}, {}, {})
        last.bodyText() shouldContain "+ Можно выбрать способность"
        last.buttons.map { it.id.value } shouldBe listOf("skill_0", "guide", "previous")
        val item = last.buttons.first()
        plain(item.label) shouldContain "…"
        plain(item.tooltip) shouldBe "\n$longName\n$description\n\n+ Можно изучить «Добыча жилы»\n" +
            "Знания  17 · нужно 5\nОбщие очки  6 · нужно 2\n"
        val basic = AdaptDialogLayout(null).skill(profile, pickaxe, 0, null, {}, {})
        basic.bodyText() shouldContain "45,5 / 80 опыта"
        basic.bodyText().any { it.code >= 0xE000 } shouldBe false
        plain(basic.buttons.single().label) shouldContain ability.name
    }

    "Axes show the exact knowledge shortage, a usable point and completion without relying on colour alone" {
        val pickup = AdaptAbilityView("axe-drop-to-inventory", "Автосбор", "", 0, 1, 5)
        val axes = AdaptSkillView("axes", "Топоры", "Рубите деревья.", 1, 0.0, 1500.0, listOf(pickup), 1)
        for (theme in listOf(null, DialogDecoration.library())) {
            val layout = AdaptDialogLayout(theme)
            fun root(skill: AdaptSkillView, points: Int = 1) =
                layout.skills(AdaptView(1, points, listOf(skill), maxPower = 1), 0, {}, {}, {})
            val short = root(axes)
            short.bodyText() shouldContain "Не хватает знаний"
            short.bodyText() shouldContain "Повышайте уровни навыков"
            short.bodyText() shouldContain "Свободно очков  1 из 1"
            val button = short.buttons.first()
            button.label.colorOf("Топоры") shouldBe 0xFFFFFF
            plain(button.label) shouldNotContain "+"
            plain(button.tooltip) shouldContain "Автосбор · ур. 1\nЗнания  1/5 · не хватает 4\nОбщие очки  1 · нужно 1"
            plain(button.tooltip) shouldContain "Знания дают за уровни навыка."
            val capped = root(axes.copy(nextXp = null))
            capped.bodyText() shouldNotContain "Повышайте уровни навыков"
            plain(capped.buttons.first().tooltip) shouldContain "Навык уже на максимальном уровне."

            val enough = axes.copy(knowledge = 5)
            val ready = root(enough).buttons.first()
            ready.label.colorOf("+ Топоры") shouldBe 0x9BD48D
            plain(ready.tooltip) shouldContain "+ Можно изучить «Автосбор»"
            plain(ready.tooltip) shouldNotContain "не хватает"
            plain(ready.tooltip) shouldNotContain "Знания дают"
            val spent = root(enough, 0)
            spent.bodyText() shouldContain "Нет свободных очков"
            spent.buttons.first().label.colorOf("Топоры") shouldBe 0xFFFFFF
            plain(spent.buttons.first().tooltip) shouldContain "Общие очки  0/1 · не хватает 1"

            val complete = axes.copy(abilities = listOf(pickup.copy(level = 1, cost = null)))
            val finished = root(complete, 0)
            finished.bodyText() shouldContain "✔ Все способности на максимуме"
            if (theme != null) finished.bodyText().lines().size shouldBe 4
            finished.buttons.first().label.colorOf("✔ Топоры") shouldBe 0xC4ABFF
            plain(finished.buttons.first().tooltip) shouldContain "Все способности на максимуме."
            val child = layout.skill(profile, complete, 0, null, {}, {})
            child.buttons.single().label.colorOf("✔ 1 / 1") shouldBe 0xC4ABFF
        }
    }

    "only eligible offers on either page get a plus and empty or locked skills never look completed" {
        val layout = AdaptDialogLayout(DialogDecoration.library())
        val empty = kinetics.copy(abilities = emptyList())
        val locked = pickaxe.copy(abilities = listOf(ability.copy(blockedReason = "Требуется щит.")))
        fun root(skills: List<AdaptSkillView>, page: Int = 0) =
            layout.skills(profile.copy(skills = skills), page, {}, {}, {})
        val hidden = root(listOf(empty))
        hidden.bodyText() shouldContain "Пока нет способностей"
        hidden.buttons.first().label.colorOf("Кинетика") shouldBe 0xFFFFFF
        plain(hidden.buttons.first().tooltip) shouldContain "Пока нет доступных способностей."
        val blocked = root(listOf(locked, empty))
        blocked.bodyText() shouldContain "Изучение пока недоступно"
        blocked.buttons.first().label.colorOf("Горное дело") shouldBe 0xFFFFFF
        plain(blocked.buttons.first().tooltip) shouldContain "Добыча жилы · Требуется щит."
        val skills = List(12) { kinetics.copy(id = "skill-$it") } +
            pickaxe.copy(abilities = listOf(ability.copy(level = 1)))
        val first = root(skills)
        first.bodyText() shouldContain "+ Улучшения на стр. 2"
        first.buttons.take(12).forEach { plain(it.label) shouldNotContain "+" }
        val second = root(skills, 1)
        second.bodyText() shouldContain "+ Можно выбрать способность"
        second.buttons.first().label.colorOf("+ Горное дело") shouldBe 0x9BD48D
        plain(second.buttons.first().tooltip) shouldContain "+ Можно улучшить «Добыча жилы»"
    }

    "the guide explains the choice, limits and next point without assuming a character level or access to the example" {
        val layout = AdaptDialogLayout(null)
        val guide = layout.guide(profile.copy(skills = listOf(kinetics))) {}
        guide.bodyText() shouldContain "Вы сами выбираете, какую способность изучить."
        guide.bodyText() shouldContain "только на способности этого навыка"
        guide.bodyText() shouldContain "вы получаете очки навыков"
        guide.bodyText() shouldContain "подходят любому навыку"
        guide.bodyText() shouldContain "До нового очка — 243 опыта персонажа."
        guide.bodyText() shouldContain "Пример · Лунный прыжок"
        guide.bodyText() shouldContain "Для уровня 1  ·  Знания Кинетики 8  ·  Очки навыков 1"
        guide.bodyText() shouldContain "между уровнями"
        guide.buttons.single().closeDialogBeforeAction shouldBe false
        fun example(a: AdaptAbilityView) =
            layout.guide(profile.copy(skills = listOf(kinetics.copy(abilities = listOf(a))))) {}.bodyText()
        example(jump.copy(level = 1, cost = 13, power = 2)) shouldContain
            "Для уровня 2  ·  Знания Кинетики 13  ·  Очки навыков 2"
        example(jump.copy(level = 3, cost = null)) shouldContain "Достигнут максимальный уровень."
        example(jump.copy(level = 3, cost = null)) shouldNotContain "Для уровня"
        val hidden = layout.guide(profile.copy(skills = listOf(kinetics.copy(abilities = emptyList())), xpToNextPower = null)) {}
        hidden.buttons.isEmpty() shouldBe true
        hidden.bodyText() shouldNotContain jump.name
        hidden.bodyText() shouldNotContain "До нового очка"
    }

    "only missing resources get exact deficits and earning instructions, including after a changed offer" {
        val layout = AdaptDialogLayout(null)
        fun summary(skill: AdaptSkillView = kinetics, v: AdaptView = profile, error: String? = null) =
            layout.ability(v, skill, jump, error, {}, null).bodyText()

        val poor = profile.copy(points = 0)
        val both = summary(v = poor, error = "Условия изменились.")
        both shouldContain "Кинетика · Уровень способности 0 из 3"
        both shouldContain "Знания навыка · 8 · 3 · 5"
        both shouldContain "Очки навыков · 1 · 0 · 1"
        both shouldContain "Отбрасывайте мобов ударами."
        both shouldContain "До нового очка — 243 опыта персонажа."
        both shouldContain "Условия изменились."
        val pointsOnly = summary(kinetics.copy(knowledge = 8), poor)
        pointsOnly shouldNotContain "Отбрасывайте мобов ударами."
        pointsOnly shouldContain "Знания навыка · 8 · 8 · —"
        pointsOnly shouldContain "Развивайте любой навык"
        summary() shouldNotContain "До нового очка"
        summary(kinetics.copy(nextXp = null), poor.copy(xpToNextPower = null)) shouldNotContain "Развивайте"
        val ready = layout.skill(profile, kinetics.copy(knowledge = 8), 0, null, {}, {})
        ready.bodyText() shouldContain kinetics.description
        ready.bodyText() shouldContain "Очки навыков"
        ready.bodyText() shouldContain "Свободно 6 из 9"
        plain(ready.buttons.single().label) shouldContain "0 / 3  +"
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
                        val details = mutableListOf<Pair<String, String>>()
                        val dialog = AdaptDialog(read = { _, id ->
                            if (!ready) null else {
                                val abilities = if (id == null) emptyList() else
                                    List(8) { ability.copy(id = "other-$it") } + ability.copy(level = level)
                                val skills = List(11) { pickaxe.copy(id = "other-$it") } +
                                    kinetics.copy(abilities = if (id == "kinetics") listOf(jump) else emptyList()) +
                                    pickaxe.copy(abilities = abilities)
                                profile.copy(skills = skills)
                            }
                        }, learn = { _, offer ->
                            offer shouldBe AdaptOffer("pickaxe", "vein", level + 1, 5, 2)
                            if (reject) "Цена изменилась." else {
                                level++
                                null
                            }
                        }, details = { _, skill, id -> details.add(skill to id) })
                        dialog.open(player)
                        val initialCloses = closes
                        ready = true
                        press("retry", "adapt.skills")
                        press("next", "adapt.skills")
                        press("guide", "adapt.guide")
                        press("example", "adapt.skill")
                        plain(shown.externalTitle) shouldBe "Кинетика"
                        press(null, "adapt.guide")
                        press(null, "adapt.skills")
                        shown.buttons.last().id.value shouldBe "previous"
                        press("skill_0", "adapt.skill")
                        press("next", "adapt.skill")
                        press("ability_0", "adapt.ability")
                        press("confirm", "adapt.ability")
                        shown.bodyText() shouldContain "Цена изменилась."
                        reject = false
                        repeat(3) { step ->
                            if (step > 0) press("ability_0", "adapt.ability")
                            val spent = press("confirm", "adapt.skill")
                            send(spent)
                            level shouldBe step + 1
                            shown.buttons.last().id.value shouldBe "previous"
                            shown.bodyText() shouldContain "Вы изучили"
                        }
                        press(null, "adapt.skills")
                        shown.buttons.last().id.value shouldBe "previous"
                        closes shouldBe initialCloses
                        press("skill_0", "adapt.skill")
                        press("next", "adapt.skill")
                        press("ability_0", "adapt.ability")
                        val handedOff = press("details", "adapt.ability")
                        send(handedOff)
                        details shouldBe listOf("pickaxe" to "vein")
                        closes shouldBe initialCloses + 1
                    }
                }
            } finally {
                field.set(ArcMenus, previous)
                unmockkObject(MenuEscapeBehavior)
            }
        }
    }
})

private fun plain(component: Component) = PlainTextComponentSerializer.plainText().serialize(component)
private fun Component.colorOf(value: String): Int? =
    if (this is TextComponent && content() == value) color()?.value()
    else children().firstNotNullOfOrNull { it.colorOf(value) }
private fun PaperDialogScreen.bodyText() = body.joinToString("\n") { plain(it.text) }
