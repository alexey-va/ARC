@file:Suppress("INVISIBLE_MEMBER", "INVISIBLE_REFERENCE") // Native click context and non-interactive grid cells.

package ru.arc.adapt

import io.kotest.core.spec.style.StringSpec
import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldContain
import io.kotest.matchers.string.shouldNotContain
import io.mockk.mockk
import net.kyori.adventure.text.Component
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer
import ru.arc.paper.menu.DialogDecoration
import ru.arc.paper.menu.PaperDialogClickContext

class AdaptAtlasTest : StringSpec({
    val pickup = AdaptAbilityView("axe-drop-to-inventory", "Автосбор", "", 0, 1, 5)
    val axe = AdaptSkillView("axes", "Топоры", "Рубите деревья.", 5, 720.0, 2300.0, listOf(pickup))
    val other = axe.copy(id = "pickaxe", name = "Горное дело", level = 1,
        abilities = listOf(pickup.copy(id = "pickaxe-drop-to-inventory")))
    val profile = AdaptView(1, 1, listOf(axe, other), 1, 2040)
    val layout = AdaptDialogLayout(DialogDecoration.library())
    val serialize = PlainTextComponentSerializer.plainText()
    fun label(value: Component, illustrated: Boolean = false) = serialize.serialize(skillText(value, illustrated))
    fun input(value: String?) = PaperDialogClickContext(mockk(), { if (it.value == "skills_search") value else null }, { null })

    "find matches names, the narrow button caption and the parent skill without double-counting" {
        val lamps = listOf(pickup, pickup.copy(id = "axe-logswap", name = "Замена брёвен"),
            pickup.copy(id = "kinetics-soft-catch", name = "Мягкое приземление"))
        val view = profile.copy(skills = listOf(axe.copy(abilities = lamps), other))
        fun byName(q: String) = AdaptSearch(AdaptFilter.NAME, q).results(view).map { it.ability.id }
        byName("   аВТоСбор  ") shouldBe listOf(pickup.id, "pickaxe-drop-to-inventory")
        byName("бревен") shouldBe listOf("axe-logswap")
        byName("Мягкая посадка") shouldBe listOf("kinetics-soft-catch")
        byName("Приземление") shouldBe listOf("kinetics-soft-catch")
        byName("ТОПОР") shouldBe lamps.map { it.id }
        byName(" ") shouldBe emptyList()
        byName("%") shouldBe emptyList()
        byName(".*") shouldBe emptyList()
    }

    "the submitted field drives find, whereas quick lists recheck actual offers and ignore a draft" {
        var request: AdaptSearch? = null
        val form = layout.find("старый запрос") { request = it }
        form.inputs.single().initial shouldBe "старый запрос"
        fun press(id: String, query: String?) {
            form.buttons.single { it.id.value == id }.onClick.handle(input(query))
        }
        press("find", "  Авто  ")
        request shouldBe AdaptSearch(AdaptFilter.NAME, "Авто")
        press("find", "я".repeat(39) + "📔")
        request?.query shouldBe "я".repeat(39)
        press("find", null)
        request?.results(profile) shouldBe emptyList()
        press("ready", "нет совпадений")
        request!!.query shouldBe "нет совпадений"
        request!!.results(profile).map { it.skill.id } shouldBe listOf("axes")
        val bought = axe.copy(abilities = listOf(pickup.copy(level = 1, requiredLevel = null)))
        val changed = profile.copy(points = 0, skills = listOf(bought, other))
        request!!.results(changed) shouldBe emptyList()
        request!!.results(profile.copy(skills = listOf(axe.copy(abilities =
            listOf(pickup.copy(blockedReason = "Требуется щит.")))))) shouldBe emptyList()
        press("learned", "не показывать")
        request!!.query shouldBe "не показывать"
        request!!.results(profile) shouldBe emptyList()
        request!!.results(changed).map { it.skill.id } shouldBe listOf("axes")
    }

    "an empty quick list distinguishes a spent budget, a cap and completed skills, without applying the draft" {
        fun message(view: AdaptView): String {
            val result = layout.results(view, AdaptSearch(AdaptFilter.READY, "черновик"), 0, { _, _ -> }, {}, {})
            label(result.title) shouldBe "Можно изучить"
            return label(result.body.single().text)
        }
        val poor = profile.copy(points = 0)
        message(poor) shouldContain "2040 опыта"
        message(poor.copy(xpToNextPower = null)) shouldNotContain "опыта"
        val learned = axe.copy(abilities = listOf(pickup.copy(level = 1, requiredLevel = null)))
        message(profile.copy(skills = listOf(learned))) shouldContain "Всё изучено"
        message(poor.copy(skills = listOf(learned, other), xpToNextPower = null)) shouldContain "вернуть"
        message(profile.copy(skills = listOf(other))) shouldContain "Не хватает уровня"
    }

    "each pair routes to the source skill page or exact ability, including the last result after a page turn" {
        val skills = List(5) { axe.copy(id = "s$it", abilities =
            List(8) { id -> pickup.copy(id = "other$id", name = "Название $id") } + pickup) }
        val view = profile.copy(skills = skills)
        val query = AdaptSearch(AdaptFilter.NAME, "автосбор")
        val hits = mutableListOf<Pair<AdaptHit, Boolean>>()
        var page = 0
        fun open() = layout.results(view, query, page, { hit, direct -> hits.add(hit to direct) }, { page = it }, {})
        val first = open()
        first.buttons.size shouldBe 10
        first.buttons.takeLast(2).map { it.id.value } shouldBe listOf("previous", "next")
        first.buttons.takeLast(2).map { label(it.label) }.distinct().size shouldBe 2
        first.buttons.last().onClick.handle(input(null))
        page shouldBe 1
        val last = open()
        last.buttons.map { it.id.value } shouldBe listOf("skill_0", "ability_0", "previous", "next")
        last.buttons.take(2).forEach { it.onClick.handle(input(null)) }
        hits.map { it.second } shouldBe listOf(false, true)
        hits.map { it.first.skill.id } shouldBe listOf("s4", "s4")
        hits.last().first.ability shouldBe pickup
        hits.last().first.sourcePage shouldBe 1
        last.buttons.last().onClick.handle(input(null))
        page shouldBe 0
        first.buttons[first.buttons.lastIndex - 1].onClick.handle(input(null))
        page shouldBe 1
        val empty = layout.results(profile, AdaptSearch(AdaptFilter.NAME, "Нет"), page, { _, _ -> error("stale") },
            {}, { page = 0 })
        empty.buttons.single().onClick.handle(input(null))
        page shouldBe 0
    }

    "each source page shows each ability once and remains within the native grid budget" {
        for (n in listOf(0, 1, 7, 8, 9, 10, 11, 12, 13, 14, 17, 18, 24)) {
            val skill = axe.copy(abilities = List(n) { pickup.copy(id = "id$it", name = "Имя $it") })
            val selected = mutableListOf<String>()
            val pages = ((n + 7) / 8).coerceAtLeast(1)
            for (p in 0 until pages) {
                val screen = layout.skill(profile, skill, p, null, selected::add, {})
                (screen.buttons.size <= 10) shouldBe true
                screen.buttons.filter { it.id.value.startsWith("ability_") }.forEach { it.onClick.handle(input(null)) }
                if (pages > 1) {
                    screen.buttons.takeLast(2).map { it.id.value } shouldBe listOf("previous", "next")
                    screen.buttons.size % 2 shouldBe 0
                }
                screen.buttons.filter { it.id.value == "count" }.forEach {
                    it.isDecoration shouldBe true
                    label(it.label, true) shouldContain Character.toString(0xF5015)
                }
            }
            selected shouldBe skill.abilities.map { it.id }
        }
    }

    "the 23rd skill and a long success notice keep their counts visible in the illustrated grid" {
        val skills = List(23) { axe.copy(id = "skill-$it") }
        val root = layout.skills(profile.copy(skills = skills), 2, {}, {}, {})
        val total = root.buttons.single { it.id.value == "count" }
        label(total.label, true) shouldContain "Навыков · 23"
        val notice = "Вы изучили «Сковывающий выстрел» · 6/6"
        val skill = layout.skill(profile, axe, 0, notice, {}, {})
        label(skill.body.single().text, true) shouldContain notice
    }

    "an upgrade or mastery mark precedes the counter without moving it" {
        // Every illustrated button ends at the same x. The remaining padding pins the digits in place.
        fun checkCounter(value: String, row: String, marker: String, unmarked: String) {
            row shouldNotContain "…"
            row shouldContain value
            unmarked shouldContain value
            unmarked shouldNotContain marker
            (row.indexOf(marker) in 0 until row.indexOf(value)) shouldBe true
            row.substringAfterLast(value) shouldBe unmarked.substringAfterLast(value)
        }
        fun abilityRow(level: Int, cap: Int, points: Int): String {
            val skill = axe.copy(abilities = listOf(pickup.copy(name = "Чернильная завеса", level = level, maxLevel = cap)))
            return label(layout.skill(profile.copy(points = points), skill, 0, null, {}, {}).buttons.single().label, true)
        }
        for ((level, cap) in listOf(0 to 1, 0 to 5, 2 to 5, 9 to 10, 10 to 15)) {
            checkCounter("$level/$cap", abilityRow(level, cap, 1), "+", abilityRow(level, cap, 0))
        }
        val learned = abilityRow(1, 1, 0)
        learned shouldContain "✔"
        learned.substringAfterLast("1/1") shouldBe abilityRow(0, 5, 0).substringAfterLast("0/5")

        fun skillRow(level: Int, points: Int, full: Boolean = false): String {
            val skill = axe.copy(id = "unarmed", name = "Рукопашный бой", level = level,
                abilities = listOf(if (full) pickup.copy(level = 1) else pickup))
            val view = profile.copy(skills = listOf(skill), points = points)
            return label(layout.skills(view, 0, {}, {}, {}).buttons.first().label, true)
        }
        for (level in listOf(5, 10, 100, 1000)) {
            val plain = skillRow(level, 0)
            checkCounter(level.toString(), skillRow(level, 1), "+", plain)
            val full = skillRow(level, 0, full = true)
            checkCounter(level.toString(), full, "✔", plain)
            full.substringAfter(Character.toString(0xF5054)).substringBefore("Рукопашный бой") shouldBe
                plain.substringAfter(Character.toString(0xF5054)).substringBefore("Рукопашный бой")
        }
    }

    "the inset keeps every word, the no-pack path has no private use glyphs and the compact text fits" {
        val long = "Нажмите ПКМ по блоку. ".repeat(5).trim()
        val ability = pickup.copy(description = long)
        val detail = layout.ability(profile, axe, ability, null) { error("unexpected") }
        label(detail.body.last().text) shouldBe long
        label(detail.body.last().text, true) shouldContain Character.toString(0xF500D)
        val longSkill = axe.copy(name = "Рукопашный бой", level = 299, xp = 61000.25, nextXp = 61100.0)
        val expert = profile.copy(skills = listOf(longSkill), points = 195, maxPower = 195, xpToNextPower = 125550)
        val home = layout.skills(expert, 0, {}, {}, {})
        val skill = layout.skill(expert, longSkill, 0, null, {}, {})
        for (screen in listOf(detail, home, skill)) {
            val content = screen.body.map { it.text } + screen.buttons.map { it.label } + screen.title
            for (value in content) {
                label(value, true) shouldNotContain "…"
                label(value).codePoints().noneMatch { Character.getType(it) == Character.PRIVATE_USE.toInt() } shouldBe true
            }
        }
        label(home.buttons.first().label, true) shouldContain longSkill.name
        label(skill.body.single().text, true) shouldContain "61000,25 / 61100 опыта"
    }
})
