@file:Suppress("INVISIBLE_MEMBER", "INVISIBLE_REFERENCE") // Core's headless presenter and registered action keys.

package ru.arc.adapt

import io.kotest.core.spec.style.StringSpec
import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldContain
import io.mockk.every
import io.mockk.mockk
import io.mockk.mockkObject
import io.mockk.spyk
import io.mockk.unmockkObject
import io.papermc.paper.connection.PlayerGameConnection
import net.kyori.adventure.key.Key
import net.kyori.adventure.text.Component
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
    val profile = AdaptView(14, 6, listOf(pickaxe))

    "the offer is exact and no purchase is offered for locked, maxed or unaffordable abilities" {
        for (theme in listOf(null, DialogDecoration.library())) {
            val layout = AdaptDialogLayout(theme)
            val offers = mutableListOf<AdaptOffer>()
            fun card(a: AdaptAbilityView, v: AdaptView = profile, s: AdaptSkillView = pickaxe) =
                layout.ability(v, s, a, null, { offers.add(it) }, null)

            val permanent = card(ability.copy(permanent = true))
            permanent.bodyText() shouldContain "нельзя будет забыть"
            if (theme == null) permanent.bodyText() shouldContain "Ресурс · Нужно · Доступно\nЗнания · 5 · 17"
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
        val labels = layout.skills(profile.copy(skills = tools), 0, {}, {}).buttons.map { plain(it.label) }
        labels[0] shouldContain "🪓"
        labels[1] shouldContain "\uE18B"
        val skills = List(13) { pickaxe.copy(id = "skill-$it", name = longName, description = description) }
        val view = profile.copy(skills = skills)
        val root = layout.skills(view, 0, {}, {})
        root.buttons.size shouldBe 13
        root.buttons.last().id.value shouldBe "next"
        // A fifth 9px line pushes the pagination button below the 26.3 viewport at 512 × 288.
        val summary = root.bodyText().lines()
        summary.size shouldBe 4
        summary[1] shouldContain "Свободная сила"
        summary.last() shouldContain "13"
        val last = layout.skills(view, 999, {}, {})
        last.buttons.map { it.id.value } shouldBe listOf("skill_0", "previous")
        val item = last.buttons.first()
        plain(item.label) shouldContain "…"
        plain(item.tooltip) shouldBe "\n$longName\n$description\n\nЗнания  17\n"
        val basic = AdaptDialogLayout(null).skill(profile, pickaxe, 0, null, {}, {})
        basic.bodyText() shouldContain "45,5 / 80 опыта"
        basic.bodyText().any { it.code >= 0xE000 } shouldBe false
        plain(basic.buttons.single().label) shouldContain ability.name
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
                                val skills = List(12) { pickaxe.copy(id = "other-$it") } + pickaxe.copy(abilities = abilities)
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
private fun PaperDialogScreen.bodyText() = body.joinToString("\n") { plain(it.text) }
