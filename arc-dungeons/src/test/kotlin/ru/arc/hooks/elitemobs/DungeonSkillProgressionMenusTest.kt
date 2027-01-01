package ru.arc.hooks.elitemobs

import io.kotest.core.spec.style.FreeSpec
import io.kotest.matchers.shouldBe
import io.mockk.every
import io.mockk.mockk
import net.kyori.adventure.text.Component
import net.kyori.adventure.text.TextComponent
import net.kyori.adventure.text.TranslatableComponent
import net.kyori.adventure.text.format.TextDecoration
import net.kyori.adventure.text.minimessage.MiniMessage
import net.kyori.adventure.text.minimessage.tag.resolver.Placeholder
import net.kyori.adventure.text.minimessage.tag.resolver.TagResolver
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer
import org.bukkit.configuration.file.YamlConfiguration
import org.bukkit.entity.Player
import ru.arc.paper.menu.DialogTextLayout
import ru.arc.paper.menu.PaperDialogScreen
import ru.arc.paper.testing.MockBukkitTestRuntime
import java.io.File

class DungeonSkillProgressionMenusTest : FreeSpec({
    lateinit var paper: MockBukkitTestRuntime
    beforeEach { paper = MockBukkitTestRuntime.open() }
    afterEach { paper.close() }

    "one card per skill shows level and progress with or without the pack and exposes exact values on hover" {
        val fixture = ProgressionFixture(paper.addPlayer("overview"))
        fixture.menus.open(fixture.player)
        fixture.last.id shouldBe "dungeon.progression"
        fixture.last.columns shouldBe 2
        fixture.last.body.isEmpty() shouldBe true
        val firstPage = fixture.last.buttons.filter { it.id.value.startsWith("progression_") }
        firstPage.size shouldBe 11
        firstPage.map { it.label.variant(false).namedColor("24") }.toSet().size shouldBe 11
        firstPage.zip(fixture.view.skills).forEach { (button, entry) ->
            button.width shouldBe 143
            val art = button.label.variant(true).plain()
            val fallback = button.label.variant(false).plain()
            art.contains('\uE1D1') shouldBe true
            for (caption in listOf(art, fallback)) {
                caption.contains("24") shouldBe true
                caption.contains(entry.skill.name) shouldBe true
                caption.contains("54%") shouldBe true
                caption.contains('·') shouldBe false
            }
            fallback.codePoints().noneMatch { Character.getType(it) == Character.PRIVATE_USE.toInt() } shouldBe true
            button.tooltip.plain().contains("3 250 / 6 000 опыта") shouldBe true
        }
        val library = fixture.last.buttons.single { it.id.value == "books" }.label
        for (art in listOf(false, true)) {
            val label = library.variant(art).plain()
            label.contains("Книги") shouldBe true
            label.contains("1") shouldBe true
            label.contains('·') shouldBe false
        }
        val tooltip = firstPage.first().tooltip.plain()
        tooltip.startsWith('\n') shouldBe true
        tooltip.endsWith('\n') shouldBe true
        tooltip.contains("\n\n") shouldBe true
        tooltip.lines().none { it.startsWith(' ') } shouldBe true
        tooltip.contains("+2%") shouldBe true
        tooltip.contains("Только в данжах") shouldBe true
        // Gain descriptions are on the next screen. Keep the top-row tooltip within a 320×240 GUI.
        (tooltip.lines().size <= 10) shouldBe true
        tooltip.contains("Ур. 25 · Раскрыть слабость") shouldBe true
        tooltip.contains("Ур. 30 · +3%") shouldBe true
        firstPage.map { it.id.value } shouldBe fixture.view.skills.map { "progression_${it.skill.id.lowercase()}" }
        fixture.last.title.plain() shouldBe "Навыки героя"
        fixture.last.buttons.last().id.value shouldBe "books"
        val grid = DungeonAtlas.present(fixture.last, back = true).buttons
        grid.takeLast(4).map { it.id.value } shouldBe listOf("progression_wands", "fill_books", "books", "fill_tail")
        grid.none { it.id.value in setOf("refresh", "previous", "next") } shouldBe true
    }

    "metric cards align different percentages and the level cap at the same pixel before the arrow" {
        val fixture = ProgressionFixture(paper.addPlayer("metrics"))
        val values = listOf(0.0, 0.07, 0.54, 1.0, 0.99, 0.25, Double.NaN, 1.0)
        val labels = listOf("0%", "7%", "54%", "100%", "99%", "25%", "—", "макс.")
        fixture.view = fixture.view.copy(skills = progressionSkills().take(values.size).mapIndexed { i, entry ->
            entry.copy(skill = entry.skill.copy(progress = values[i]), maxLevel = if (i == values.lastIndex) 24 else null)
        })
        fixture.menus.open(fixture.player)
        val cards = fixture.last.buttons.filter { it.id.value.startsWith("progression_") }
        cards.size shouldBe labels.size
        // Read actual bitmap advances and signed spaces in the emitted label, independently of the layout code.
        fun advance(value: String) = value.codePoints().map { point ->
            when (point) {
                in 0xF9F00..0xF9F09 -> 1 shl (point - 0xF9F00)
                in 0xF9F10..0xF9F19 -> -(1 shl (point - 0xF9F10))
                0xE1D1 -> 142
                else -> DialogTextLayout.glyphWidth(point.toChar())
            }
        }.sum()
        cards.forEachIndexed { index, button ->
            val label = button.label.variant(true).plain()
            val value = labels[index]
            label.contains(value) shouldBe true
            advance(label.substringBefore(value) + value) shouldBe 124
            advance(label.substringBefore(fixture.view.skills[index].skill.name)) shouldBe 38
            advance(label.substringBefore("›")) shouldBe 133 - advance("›") / 2
            val plain = button.label.variant(false).plain()
            plain.contains(value) shouldBe true
            plain.contains("·") shouldBe false
        }
        exportDungeonScreens("progress-values", listOf(fixture.last))
    }

    "a single card stays on the left and a capped skill never promises another unlock" {
        val fixture = ProgressionFixture(paper.addPlayer("single"))
        val skill = progressionSkills().first().copy(maxLevel = 24)
        fixture.view = fixture.view.copy(skills = listOf(skill))
        fixture.menus.open(fixture.player)
        val grid = DungeonAtlas.present(fixture.last, back = true).buttons
        grid.map { it.id.value } shouldBe listOf("progression_swords", "fill_books", "books", "fill_tail")
        val first = grid.first()
        first.label.variant(false).plain().contains("макс.") shouldBe true
        first.tooltip.plain().contains("Максимальный уровень") shouldBe true
        first.tooltip.plain().contains("Раскрыть слабость") shouldBe false
        first.tooltip.plain().contains("Ур. 30") shouldBe false
    }

    "skill detail keeps existing perks and shows only supported passive bonuses" {
        val fixture = ProgressionFixture(paper.addPlayer("detail"))
        fixture.menus.open(fixture.player)
        val swordColor = fixture.last.buttons.single { it.id.value == "progression_swords" }.label.variant(false).namedColor("24")
        fixture.menus.detail(fixture.player, "SWORDS", 1)
        fixture.last.title.namedColor("Мечи") shouldBe swordColor
        fixture.bodyText().contains("Скорость ближних атак") shouldBe true
        fixture.bodyText().contains("+2%") shouldBe true
        fixture.bodyText().replace(Regex("[\\p{Co}\\s]+"), " ").contains("+2% только в данжах") shouldBe true
        fixture.bodyText().contains("Раскрыть слабость") shouldBe true
        fixture.bodyText().contains("Атаки имеют шанс уменьшить защиту цели") shouldBe true
        fixture.bodyText().contains("Expose Weakness") shouldBe false
        fixture.click("perks")
        fixture.openedPerks shouldBe listOf("SWORDS" to 1)
        fixture.menus.detail(fixture.player, "BOWS")
        fixture.bodyText().contains("Скорость") shouldBe false
        fixture.last.buttons.none { it.id.value == "books" } shouldBe true
        fixture.last.buttons.any { it.id.value == "perks" } shouldBe true
    }

    "loading disabled empty and capped states never invent XP or spend controls" {
        val fixture = ProgressionFixture(paper.addPlayer("states"))
        fixture.view = DungeonProgressionView(DungeonProgressionAvailability.LOADING)
        fixture.menus.open(fixture.player)
        fixture.last.buttons.map { it.id.value } shouldBe listOf("refresh")
        fixture.bodyText().contains("0 /") shouldBe false
        fixture.view = DungeonProgressionView(DungeonProgressionAvailability.DISABLED)
        fixture.menus.open(fixture.player)
        fixture.last.buttons.isEmpty() shouldBe true
        fixture.view = DungeonProgressionView(DungeonProgressionAvailability.READY)
        fixture.menus.books(fixture.player)
        fixture.bodyText().contains("Книг пока нет") shouldBe true
        fixture.bodyText().contains("10% заработанного опыта") shouldBe true
        fixture.last.buttons.none { it.id.value.startsWith("book_") } shouldBe true
        val capped = progressionSkills().first().copy(maxLevel = 24)
        fixture.view = DungeonProgressionView(DungeonProgressionAvailability.READY, listOf(capped), listOf(progressionBook()))
        fixture.menus.detail(fixture.player, "SWORDS")
        fixture.bodyText().contains("Максимальный уровень достигнут") shouldBe true
        fixture.last.buttons.none { it.id.value == "books" } shouldBe true
    }

    "one book previews every earned branch and duplicate confirmation cannot submit twice" {
        val fixture = ProgressionFixture(paper.addPlayer("book"))
        fixture.menus.books(fixture.player, "SWORDS")
        fixture.last.title.plain() shouldBe "Книги прохождений · Мечи"
        fixture.bodyText().contains("10% опыта за инстанс") shouldBe true
        fixture.last.body.size shouldBe 1
        val book = fixture.last.buttons.single { it.id.value == "book_0" }
        book.width shouldBe 250
        book.tooltip.plain().contains("+2 200 опыта") shouldBe true
        book.tooltip.plain().contains("Мечи: +1 200 опыта") shouldBe true
        fixture.click("book_0")
        fixture.bodyText().contains("Мечи") shouldBe true
        fixture.bodyText().contains("Топоры") shouldBe true
        fixture.bodyText().contains("Броня") shouldBe true
        fixture.bodyText().contains("1 200") shouldBe true
        fixture.bodyText().contains("24 → 25") shouldBe true
        fixture.bodyText().contains("Конспект спишется один раз") shouldBe true
        val apply = fixture.last.buttons.single { it.id.value == "apply_book" }
        apply.closeDialogBeforeAction shouldBe false
        apply.onClick.handle(mockk())
        fixture.last.id shouldBe "dungeon.progression.book.confirm"
        fixture.last.buttons.isEmpty() shouldBe true
        apply.onClick.handle(mockk())
        fixture.consumed shouldBe listOf("book-1")
        fixture.view = fixture.view.copy(books = emptyList())
        fixture.complete!!(DungeonProgressionBookResult.APPLIED)
        fixture.last.id shouldBe "dungeon.progression.swords"
        fixture.bodyText().contains("+2 200 опыта") shouldBe true
    }

    "a book preview returns to the selected library and skill page without changing XP" {
        val fixture = ProgressionFixture(paper.addPlayer("book-pages"))
        val extra = List(10) { index ->
            val sample = fixture.view.skills.first()
            sample.copy(skill = sample.skill.copy(id = "EXTRA_$index"))
        }
        fixture.view = fixture.view.copy(skills = extra + fixture.view.skills, books = (1..22).map { number ->
            allBranchesBook().copy(id = "run-$number", name = "Поход $number")
        })
        fixture.menus.open(fixture.player)
        fixture.last.buttons.count { it.id.value.startsWith("progression_") } shouldBe 20
        fixture.last.buttons.none { it.id.value == "previous" } shouldBe true
        fixture.click("next")
        fixture.last.buttons.map { it.id.value } shouldBe listOf("progression_wands", "books", "previous")
        fixture.click("progression_wands")
        fixture.click("books")
        fixture.last.id shouldBe "dungeon.progression.books.wands"
        fixture.last.buttons.count { it.id.value.startsWith("book_") } shouldBe 20
        fixture.last.buttons.none { it.id.value == "previous" } shouldBe true
        fixture.click("next")
        fixture.bodyText().contains("Страница 2 из 2") shouldBe true
        fixture.last.columns shouldBe 2
        fixture.last.buttons.map { it.id.value } shouldBe listOf("book_0", "book_1", "all_books", "previous")
        val lastBook = fixture.last.buttons.single { it.id.value == "book_1" }
        lastBook.width shouldBe 143
        lastBook.label.variant(false).plain().startsWith("22  Поход 22") shouldBe true
        fixture.click("book_1")
        fixture.bodyText().contains("Поход 22") shouldBe true
        fixture.last.buttons.map { it.id.value } shouldBe listOf("apply_book")
        fixture.last.exitButton!!.onClick.handle(mockk())
        fixture.last.id shouldBe "dungeon.progression.books.wands"
        fixture.bodyText().contains("Страница 2 из 2") shouldBe true
        fixture.last.exitButton!!.onClick.handle(mockk())
        fixture.last.id shouldBe "dungeon.progression.wands"
        fixture.last.exitButton!!.onClick.handle(mockk())
        fixture.last.title.plain().contains("2 / 2") shouldBe true
        fixture.click("previous")
        fixture.last.title.plain().contains("1 / 2") shouldBe true
        fixture.consumed.isEmpty() shouldBe true
    }

    "changed preview requires another confirmation and vanished book is reported inline" {
        val fixture = ProgressionFixture(paper.addPlayer("changed"))
        fixture.menus.books(fixture.player)
        fixture.click("book_0")
        fixture.view = fixture.view.copy(books = listOf(progressionBook().copy(gains = listOf(
            DungeonProgressionBookGain("SWORDS", "Мечи", 1200, 25, 26),
        ))))
        fixture.click("apply_book")
        fixture.consumed.isEmpty() shouldBe true
        fixture.bodyText().contains("Прогресс навыков изменился") shouldBe true
        fixture.bodyText().contains("25 → 26") shouldBe true
        fixture.view = fixture.view.copy(books = emptyList())
        fixture.click("apply_book")
        fixture.consumed.isEmpty() shouldBe true
        fixture.last.id shouldBe "dungeon.progression.books"
        fixture.bodyText().contains("Этой книги больше нет") shouldBe true
    }

    "dismissal fences a late result and unknown save never promises a refund" {
        val fixture = ProgressionFixture(paper.addPlayer("late"))
        fixture.menus.books(fixture.player)
        fixture.click("book_0")
        fixture.click("apply_book")
        val count = fixture.screens.size
        fixture.dismiss!!()
        fixture.complete!!(DungeonProgressionBookResult.APPLIED)
        fixture.screens.size shouldBe count
        fixture.menus.books(fixture.player)
        fixture.click("book_0")
        fixture.click("apply_book")
        fixture.complete!!(DungeonProgressionBookResult.FAILED)
        fixture.bodyText().contains("Сохранение ещё не подтверждено") shouldBe true
        fixture.bodyText().contains("Повторно книга не списывается") shouldBe true
        fixture.bodyText().contains("вернули") shouldBe false
    }

    "profile loading during confirmation is distinct from a missing book" {
        val fixture = ProgressionFixture(paper.addPlayer("loading-book"))
        fixture.menus.books(fixture.player)
        fixture.click("book_0")
        fixture.view = fixture.view.copy(availability = DungeonProgressionAvailability.LOADING)
        fixture.click("apply_book")
        fixture.consumed.isEmpty() shouldBe true
        fixture.bodyText().contains("Данные навыков загружаются") shouldBe true
        fixture.bodyText().contains("Этой книги больше нет") shouldBe false
    }

    "a book covering all eleven native skills previews and submits the whole book on one screen" {
        val fixture = ProgressionFixture(paper.addPlayer("all-branches"))
        val book = allBranchesBook()
        fixture.view = fixture.view.copy(books = listOf(book))
        fixture.menus.books(fixture.player)
        fixture.click("book_0")
        book.gains.forEach { fixture.bodyText().contains(it.name) shouldBe true }
        fixture.last.buttons.map { it.id.value } shouldBe listOf("apply_book")
        fixture.click("apply_book")
        fixture.consumed shouldBe listOf("book-1")
    }

    "a longer preview stops at the boundaries and still applies the entire book once" {
        val fixture = ProgressionFixture(paper.addPlayer("extra-branches"))
        val gain = progressionBook().gains.first()
        val book = progressionBook().copy(gains = (1..25).map { gain.copy(skillId = "SKILL_$it", name = "Навык $it") })
        fixture.view = fixture.view.copy(books = listOf(book))
        fixture.menus.books(fixture.player)
        fixture.click("book_0")
        fixture.bodyText().contains("1–12 из 25 навыков") shouldBe true
        fixture.bodyText().contains("Применится вся книга") shouldBe true
        fixture.last.buttons.map { it.id.value } shouldBe listOf("apply_book", "next")
        fixture.click("next")
        fixture.bodyText().contains("13–24 из 25 навыков") shouldBe true
        fixture.last.buttons.map { it.id.value } shouldBe listOf("apply_book", "previous", "next")
        fixture.click("next")
        fixture.bodyText().contains("25–25 из 25 навыков") shouldBe true
        fixture.bodyText().contains("Навык 25") shouldBe true
        fixture.last.buttons.map { it.id.value } shouldBe listOf("apply_book", "previous")
        fixture.click("previous")
        fixture.bodyText().contains("13–24 из 25 навыков") shouldBe true
        fixture.consumed.isEmpty() shouldBe true
        fixture.click("apply_book")
        fixture.consumed shouldBe listOf("book-1")
    }

    "repeated book cycles reuse screen identities without closing between native screens" {
        val fixture = ProgressionFixture(paper.addPlayer("cycles"))
        repeat(3) { cycle ->
            fixture.view = fixture.view.copy(books = listOf(progressionBook().copy(id = "book-$cycle")))
            fixture.menus.open(fixture.player)
            fixture.click("progression_swords")
            fixture.click("books")
            fixture.click("book_0")
            fixture.click("apply_book")
            fixture.view = fixture.view.copy(books = emptyList())
            fixture.complete!!(DungeonProgressionBookResult.APPLIED)
            fixture.last.id shouldBe "dungeon.progression.swords"
            fixture.last.exitButton!!.onClick.handle(mockk())
            fixture.last.id shouldBe "dungeon.progression"
        }
        fixture.screens.flatMap { it.buttons }.none { it.closeDialogBeforeAction } shouldBe true
        fixture.screens.map { it.id }.toSet() shouldBe setOf(
            "dungeon.progression", "dungeon.progression.swords", "dungeon.progression.books.swords", "dungeon.progression.book.confirm",
        )
    }

    "production components export readable overview detail library and confirmation with actual pack frames" {
        val fixture = ProgressionFixture(paper.addPlayer("preview"))
        val selected = mutableListOf<PaperDialogScreen>()
        fixture.menus.open(fixture.player); selected += fixture.last
        fixture.menus.detail(fixture.player, "SWORDS"); selected += fixture.last
        fixture.menus.detail(fixture.player, "STAVES"); selected += fixture.last
        fixture.menus.books(fixture.player); selected += fixture.last
        fixture.click("book_0"); selected += fixture.last
        fixture.click("apply_book"); selected += fixture.last
        fixture.dismiss!!()
        fixture.view = fixture.view.copy(books = emptyList())
        fixture.menus.books(fixture.player); selected += fixture.last
        fixture.view = fixture.view.copy(books = listOf(allBranchesBook()))
        fixture.menus.books(fixture.player)
        fixture.click("book_0"); selected += fixture.last
        fixture.view = fixture.view.copy(books = (1..21).map { run ->
            val title = when (run) {
                2 -> "[Dynamic] The Vampire Manor"
                3 -> "[lvl 100] The Binder Of Worlds"
                else -> "[lvl 000-020] Primis - Gladius Invasion"
            }
            progressionBook().copy(id = "long-name-run-$run", name = title)
        })
        fixture.menus.books(fixture.player); selected += fixture.last
        fixture.last.buttons.count { it.id.value.startsWith("book_") } shouldBe 20
        fixture.last.buttons.any { it.id.value == "next" } shouldBe true
        fixture.last.buttons.take(20).none { it.tooltip.plain().contains("[lvl") || it.tooltip.plain().contains("[Dynamic]") } shouldBe true
        val label = fixture.last.buttons.first().label.variant(true).plain()
        label.contains("Штурм Гладиуса") shouldBe true
        label.contains("[lvl") shouldBe false
        val manor = fixture.last.buttons[1]
        manor.label.variant(true).plain().contains("Вампиры") shouldBe true
        manor.tooltip.plain().contains("Поместье вампиров") shouldBe true
        shortDungeonBookName("Книга испытания") shouldBe "Книга испытания"
        dungeonBookName("&2[Dynamic] &4The Vampire Manor") shouldBe "Поместье вампиров"
        dungeonBookName("[lvl 100] The Binder Of Worlds") shouldBe "Скрепляющий миры"
        dungeonBookName("Книга испытания") shouldBe "Книга испытания"
        fixture.click("book_0"); selected += fixture.last
        fixture.menus.books(fixture.player, "SWORDS")
        fixture.click("book_0")
        fixture.click("apply_book")
        fixture.complete!!(DungeonProgressionBookResult.PENDING)
        selected += fixture.last
        fixture.last.title.plain() shouldBe "Книги прохождений · Мечи"
        fixture.last.buttons.count { it.id.value.startsWith("book_") } shouldBe 20
        fixture.last.buttons.any { it.id.value == "all_books" } shouldBe true
        fixture.bodyText().contains("Книга уже применяется") shouldBe true
        fixture.click("next"); selected += fixture.last
        fixture.last.buttons.map { it.id.value } shouldBe listOf("book_0", "all_books", "previous")
        fixture.view = fixture.view.copy(books = listOf(progressionBook()))
        fixture.menus.open(fixture.player, 1); selected += fixture.last
        fixture.last.title.plain() shouldBe "Навыки героя"
        fixture.view = fixture.view.copy(skills = listOf(progressionSkills().first().copy(maxLevel = 24)))
        fixture.menus.open(fixture.player); selected += fixture.last
        val components = selected.flatMap { screen -> listOf(screen.title) + screen.body.map { it.text } +
            screen.buttons.flatMap { listOf(it.label, it.tooltip) } + listOfNotNull(screen.exitButton?.label) }
        val darkNeutral = setOf(0xaaaaaa, 0x555555, 0x666666, 0x808080, 0x8c8c8c, 0x969696)
        fun inspect(component: Component) {
            (component.decoration(TextDecoration.ITALIC) == TextDecoration.State.TRUE) shouldBe false
            if ((component as? TextComponent)?.content()?.any { it.isLetterOrDigit() } == true) {
                (component.color()?.value() in darkNeutral) shouldBe false
            }
            component.children().forEach(::inspect)
        }
        components.forEach(::inspect)
        exportDungeonScreens("progression", selected)
    }
})

private class ProgressionFixture(val player: Player) {
    var view = DungeonProgressionView(DungeonProgressionAvailability.READY, progressionSkills(), listOf(progressionBook()))
    val screens = mutableListOf<PaperDialogScreen>()
    val last get() = screens.last()
    val consumed = mutableListOf<String>()
    val openedPerks = mutableListOf<Pair<String, Int>>()
    var complete: ((DungeonProgressionBookResult) -> Unit)? = null
    var dismiss: (() -> Unit)? = null
    private val dungeon = mockk<EMDungeonQol>(relaxed = true)
    init {
        val defaults = YamlConfiguration.loadConfiguration(File("src/main/resources/modules/elitemobs.yml"))
        every { dungeon.text(any(), any(), *anyVararg()) } answers {
            val values = thirdArg<Array<out Pair<String, Component>>>()
            val template = defaults.getString("dungeon-qol.${firstArg<String>()}") ?: secondArg<String>()
            MiniMessage.miniMessage().deserialize(template, TagResolver.resolver(values.map { (name, value) -> Placeholder.component(name, value) }))
        }
    }
    val menus = DungeonSkillProgressionMenus(
        dungeon = dungeon,
        read = { view },
        preview = { _, id -> if (view.availability == DungeonProgressionAvailability.READY) view.books.firstOrNull { it.id == id } else null },
        consume = { _, id, callback -> consumed += id; complete = callback },
        openPerks = { _, skill, page -> openedPerks += skill to page },
        returnTo = {},
        show = { _, screen, _ -> screens += screen },
        showConfirmation = { _, screen, _, onDismiss -> screens += screen; dismiss = onDismiss },
    )
    fun click(id: String) = last.buttons.single { it.id.value == id }.onClick.handle(mockk())
    fun bodyText() = last.body.joinToString("\n") { it.text.variant(false).plain() }
}

private fun progressionSkills(): List<DungeonProgressionSkill> = listOf(
    "SWORDS" to "Мечи", "AXES" to "Топоры", "ARMOR" to "Броня", "BOWS" to "Луки",
    "CROSSBOWS" to "Арбалеты", "TRIDENTS" to "Трезубцы", "HOES" to "Косы", "MACES" to "Булавы",
    "SPEARS" to "Копья", "STAVES" to "Посохи", "WANDS" to "Жезлы",
).map { (id, name) ->
    val passive = when (id) {
        "ARMOR" -> "Защита от элитных мобов"
        "STAVES", "WANDS" -> "Скорость заклинаний"
        "BOWS", "CROSSBOWS" -> null
        else -> "Скорость ближних атак"
    }
    DungeonProgressionSkill(
        DungeonSkillInfo(id, name, 24, 3250, 6000, 3250.0 / 6000), maxLevel = null,
        gainDescription = if (id in setOf("STAVES", "WANDS"))
            "Ускоряет обычные заклинания посохов и жезлов; отдельные способности сохраняют свои перезарядки."
        else "Опыт за бой с элитными мобами. Оружейная пара развивается автоматически.",
        passive = passive?.let { DungeonProgressionPassive(it, 2.0, 30, 3.0) },
        nextUnlock = nativeNextUnlock(id),
    )
}

/** Existing tier-two definitions in the native russian.csv locale, not a second production registry. */
private fun nativeNextUnlock(skill: String): DungeonProgressionUnlock {
    val (name, description) = when (skill) {
        "SWORDS" -> "Раскрыть слабость" to "Атаки имеют шанс уменьшить защиту цели."
        "AXES" -> "Палач" to "Наносите огромный бонусный урон врагам с менее 40% здоровья."
        "ARMOR" -> "Выброс Адреналина" to "Получайте боевые усиления при падении здоровья ниже 30%. КД 45с."
        "BOWS" -> "Метка охотника" to "Помечайте врагов своими стрелами. Помеченные цели получают бонусный урон."
        "CROSSBOWS" -> "Взрывной наконечник" to "Шанс взорвать болты при попадании и задеть врагов рядом."
        "TRIDENTS" -> "Благосклонность Посейдона" to "Получай водные бонусы при попаданиях трезубцем по врагам. (Лучше всего в водных зонах)"
        "HOES" -> "Метка смерти" to "Помечает врагов на смерть. Помеченные цели получают дополнительный урон."
        "MACES" -> "Божественный Щит" to "При получении смертельного урона ненадолго становишься неуязвимым. КД 120с."
        "SPEARS" -> "Пронзающий удар" to "Шанс вызвать кровотечение, которое наносит урон со временем."
        "STAVES" -> "Отталкивание" to "Удары посохом могут отбрасывать врагов."
        else -> "Дуговая молния" to "Снаряд может дугой перелететь к другому врагу поблизости."
    }
    return DungeonProgressionUnlock(name, 25, description)
}

private fun progressionBook() = DungeonProgressionBook(
    id = "book-1", name = "Катакомбы ледяного короля", earnedAt = 1792080000000,
    gains = listOf(
        DungeonProgressionBookGain("SWORDS", "Мечи", 1200, 24, 25),
        DungeonProgressionBookGain("AXES", "Топоры", 600, 18, 18),
        DungeonProgressionBookGain("ARMOR", "Броня", 400, 22, 22),
    ),
)

private fun allBranchesBook() = progressionBook().copy(gains = progressionSkills().map { entry ->
    DungeonProgressionBookGain(entry.skill.id, entry.skill.name, 100, entry.skill.level, entry.skill.level)
})

private fun Component.variant(art: Boolean): Component =
    if (this is TranslatableComponent && key() == "arc.ui.dungeons.atlas") arguments()[if (art) 1 else 0].value() as Component else this

private fun Component.plain() = PlainTextComponentSerializer.plainText().serialize(this)
private fun Component.namedColor(name: String): Int? =
    if ((this as? TextComponent)?.content() == name && color() != null) color()!!.value()
    else children().firstNotNullOfOrNull { it.namedColor(name) }
