package ru.arc.board

import io.kotest.core.spec.style.StringSpec
import io.kotest.matchers.shouldBe
import io.mockk.every
import io.mockk.mockk
import io.mockk.verify
import net.kyori.adventure.bossbar.BossBar
import net.kyori.adventure.text.Component
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer
import org.bukkit.boss.BarColor
import org.bukkit.entity.Player
import ru.arc.core.LifecycleTaskScope
import ru.arc.core.TestTaskScheduler
import ru.arc.paper.menu.DialogTextLayout
import ru.arc.xserver.XMessage
import java.util.UUID

class BoardBossBarTest : StringSpec({
    "escaped player titles keep literal tags and placeholders all the way through XMessage" {
        val viewer = mockk<Player>()
        for (title in listOf("  /arc board", "<red>привет", "%player_name%", "<click:run_command:'/op x'>", "100% &cдом")) {
            val text = boardHeadline("Anna", title, route = BOARD_WIRE_ROUTE)
            val message = boardMessage(text, BarColor.PURPLE, 10, "arc.chat.notify")
            message.type shouldBe XMessage.Type.BOSS_BAR
            checkNotNull(message.serializedMessage).contains('%') shouldBe false
            message.serializedMessage!!.contains("  /arc board") shouldBe true
            message.conditions?.size shouldBe 2
            val received = message.component(viewer)
            val plain = PlainTextComponentSerializer.plainText().serialize(received)
            plain shouldBe "Anna  ·  $title  /board"
            fun safe(component: Component): Boolean = component.clickEvent() == null &&
                component.hoverEvent() == null && component.children().all(::safe)
            safe(received) shouldBe true
        }
    }

    "a wide name and title cannot push the command off the smallest supported screen" {
        val headline = boardHeadline("W".repeat(16), "Ш".repeat(40))
        val label = PlainTextComponentSerializer.plainText().serialize(headline)
        label.contains("…") shouldBe true
        label.endsWith("  /board") shouldBe true
        (checkNotNull(DialogTextLayout.naturalWidth(headline)) <= 296) shouldBe true
    }

    "one bar per viewer replaces the previous bar and drains the shared timer on timeout, quit and shutdown" {
        val scheduler = TestTaskScheduler()
        val tasks = LifecycleTaskScope(scheduler)
        val announcements = BoardAnnouncements(tasks)
        val viewer = mockk<Player>(relaxed = true)
        val id = UUID.randomUUID()
        every { viewer.uniqueId } returns id
        every { viewer.isOnline } returns true
        val shown = mutableListOf<BossBar>()
        val hidden = mutableListOf<BossBar>()
        every { viewer.showBossBar(capture(shown)) } returns Unit
        every { viewer.hideBossBar(capture(hidden)) } returns Unit
        fun show() = announcements.show(viewer, Component.text("Куплю дуб"), XMessage.BossBarData("board", BarColor.BLUE, 10))
        try {
            show()
            shown.single().color() shouldBe BossBar.Color.BLUE
            shown.single().progress() shouldBe 1f
            scheduler.timerCount() shouldBe 1
            scheduler.tick(100)
            shown.single().progress() shouldBe 0.5f
            show()
            hidden.single() shouldBe shown.first()
            scheduler.timerCount() shouldBe 1
            scheduler.tick(200)
            hidden shouldBe shown
            scheduler.timerCount() shouldBe 0
            show()
            every { viewer.isOnline } returns false
            scheduler.tick(2)
            scheduler.timerCount() shouldBe 0
            every { viewer.isOnline } returns true
            show()
            announcements.close()
            hidden shouldBe shown
            scheduler.timerCount() shouldBe 0
            verify(exactly = 4) { viewer.showBossBar(any()) }
        } finally {
            announcements.close()
            tasks.close()
        }
    }
})
