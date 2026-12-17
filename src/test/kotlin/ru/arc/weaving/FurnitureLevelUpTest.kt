package ru.arc.weaving

import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.shouldBe
import io.mockk.every
import io.mockk.mockk
import io.mockk.verify
import net.kyori.adventure.text.Component
import net.kyori.adventure.text.ComponentIteratorType
import net.kyori.adventure.text.TextComponent
import net.kyori.adventure.text.format.NamedTextColor
import net.kyori.adventure.text.format.TextDecoration
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer
import org.bukkit.GameMode
import org.bukkit.Location
import org.bukkit.Particle
import org.bukkit.Sound
import org.bukkit.entity.Player
import ru.arc.core.LifecycleTaskScope
import ru.arc.core.TestTaskScheduler
import ru.arc.paper.menu.DialogTextLayout
import ru.arc.paper.testing.MockBukkitTestRuntime

class FurnitureLevelUpTest : FunSpec({
    val plain = PlainTextComponentSerializer.plainText()
    fun gap(px: Int) = plain.serialize(DialogTextLayout.spacing.padding(px))

    test("one framed notice aligns all three lines and isolates the large badge from hover events") {
        val message = FurnitureLevelUp.notice(FurnitureSkill(4), emptyList())
        plain.serialize(message).split('\n') shouldBe listOf(
            "",
            "${gap(31)}Мебельное дело  ·  Уровень 2",
            "${gap(31)}На 10% больше ткани, щитов и петель",
            "${gap(1)}\uE53A${gap(5)}На этом уровне нет новых чертежей",
            "",
        )
        val badge = message.iterable(ComponentIteratorType.DEPTH_FIRST)
            .filterIsInstance<TextComponent>().single { it.content() == "\uE53A" }
        badge.color() shouldBe NamedTextColor.WHITE
        badge.font()?.asString() shouldBe "minecraft:default"
        badge.decoration(TextDecoration.BOLD) shouldBe TextDecoration.State.FALSE
        badge.hoverEvent() shouldBe null
        badge.clickEvent() shouldBe null
    }

    test("at maximum all names remain available in short hovers without spilling onto the chat rows") {
        for (size in listOf(1, 7, 10, 11, 21, 30, 31)) {
            val names = (1..size).map { Component.text("Дубовая прикроватная тумба с красной отделкой №$it") }
            val notice = FurnitureLevelUp.notice(FurnitureSkill(180), names)
            val rows = plain.serialize(notice).split('\n')
            rows.size shouldBe 5
            rows[1] shouldBe "${gap(31)}Мебельное дело  ·  Уровень 10 (максимум)"
            rows[2] shouldBe "${gap(31)}На 50% больше ткани, щитов и петель"
            rows[3].contains(if (size == 1) "Открыт новый чертёж" else "Новые чертежи ($size)") shouldBe true
            rows[3].contains("тумба") shouldBe false
            if (size == 30) rows[3].endsWith("1–10   11–20   21–30") shouldBe true
            val hovers = notice.iterable(ComponentIteratorType.DEPTH_FIRST)
                .mapNotNull { it.hoverEvent()?.value() as? Component }
            hovers.size shouldBe (size + 9).div(10).coerceAtMost(3)
            hovers.flatMap { plain.serialize(it).lines() } shouldBe names.map(plain::serialize)
        }
    }

    test("private threads meet before the burst and its gold tips fall once, unless the viewer leaves") {
        MockBukkitTestRuntime.open().use { runtime ->
            val stage = runtime.addSimpleWorld("studio")
            val who = mockk<Player>(relaxed = true)
            val eye = Location(stage, .0, 1.62, 3.0, 180f, 4f)
            val base = Location(stage, .0, .5, .0)
            every { who.world } returns stage
            every { who.eyeLocation } returns eye
            every { who.isOnline } returns true
            every { who.isDead } returns false
            every { who.gameMode } returns GameMode.SURVIVAL
            val starts = mutableListOf<Location>()
            val trails = mutableListOf<Particle.Trail>()
            every { who.spawnParticle(Particle.TRAIL, capture(starts), 1, .0, .0, .0, .0, capture(trails)) } returns Unit
            val clock = TestTaskScheduler()
            LifecycleTaskScope(clock).use { tasks ->
                fun show() = FurnitureLevelUp.show(who, base, FurnitureSkill(4), emptyList(), tasks)
                show()
                verify(exactly = 1) { who.sendMessage(any<Component>()) }
                clock.tick(3)
                trails.size shouldBe 2
                val bloom = trails.first().target
                trails.last().target shouldBe bloom
                check(starts.all { it.y < bloom.y } && starts.first().x < .0 && starts.last().x > .0)
                clock.tick()
                trails.size shouldBe 17
                starts.drop(2).all { it == bloom } shouldBe true
                trails.drop(2).map { it.color.asRGB() }.toSet() shouldBe setOf(0xFFD385, 0xFFEBCE, 0x76E6D0)
                clock.tick(5)
                trails.size shouldBe 22
                for (i in 17..21) {
                    check(starts[i] in trails.take(17).map { it.target } && trails[i].target.y < starts[i].y)
                }
                clock.tick(40)
                tasks.trackedTaskCount() shouldBe 0
                show()
                every { who.isOnline } returns false
                clock.tick(12)
                trails.size shouldBe 24
                verify(exactly = 1) { who.playSound(any<Location>(), Sound.BLOCK_AMETHYST_BLOCK_CHIME, any(), any()) }
                every { who.isOnline } returns true
                // The wheel is at x=2.79. A burst over the base would be offscreen at this distance.
                val wheel = Location(stage, 2.79, 1.62, 1.64, 180f, 0f)
                every { who.eyeLocation } returns wheel
                every { who.gameMode } returns GameMode.CREATIVE
                show()
                check(kotlin.math.abs(trails.last().target.x - wheel.x) < .01)
                check(trails.last().target.y > wheel.y)
                every { who.world } returns runtime.addSimpleWorld("outside")
                clock.tick(12)
                trails.size shouldBe 26
                every { who.world } returns stage
                show()
            }
            clock.tick(12)
            trails.size shouldBe 28
            base shouldBe Location(stage, .0, .5, .0)
            eye shouldBe Location(stage, .0, 1.62, 3.0, 180f, 4f)
        }
    }
})
