package ru.arc.board

import io.kotest.core.spec.style.StringSpec
import io.kotest.matchers.shouldBe
import io.mockk.every
import io.mockk.mockk
import io.mockk.mockkObject
import io.mockk.verify
import net.kyori.adventure.bossbar.BossBar
import net.kyori.adventure.text.Component
import net.kyori.adventure.text.TranslatableComponent
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer
import org.bukkit.boss.BarColor
import org.bukkit.entity.Player
import org.bukkit.event.player.PlayerResourcePackStatusEvent.Status
import ru.arc.core.LifecycleTaskScope
import ru.arc.core.TestTaskScheduler
import ru.arc.gui.ArcMenus
import ru.arc.paper.menu.DialogTextLayout
import ru.arc.util.Common
import ru.arc.xserver.XAction
import ru.arc.xserver.XMessage
import java.util.UUID

class BoardBossBarTest : StringSpec({
    val theme = ru.arc.paper.menu.DialogDecoration(net.kyori.adventure.key.Key.key("arc:dialog_ui"), 0xF9F00, 0xF9F10)
    fun advance(point: Int) = when (point) {
        in 0xF9F00..0xF9F0F -> 1 shl (point - 0xF9F00)
        in 0xF9F10..0xF9F1F -> -(1 shl (point - 0xF9F10))
        in 0xF9300..0xF9314 -> 15
        else -> 0
    }

    "each stored colour has a separate frame fitted to the visible text" {
        BoardStyle.entries.map { it.key }.toSet() shouldBe BarColor.entries.toSet()
        BoardStyle.entries.map { it.row }.toSet().size shouldBe 7
        for (style in BoardStyle.entries) {
            for (title in listOf("Ищу", "Куплю 10 стаков дуба", "Ш".repeat(40))) {
                val line = boardHeadline("Test", title, style = style)
                val width = checkNotNull(DialogTextLayout.naturalWidth(line))
                val inner = minOf(width + 6, 284)
                (width <= inner) shouldBe true
                style.frame(line, null) shouldBe line
                val frame = style.frame(line, theme)
                val codes = PlainTextComponentSerializer.plainText().serialize(frame).codePoints().toArray()
                val base = 0xf9300 + style.row * 3
                codes.count { it == base } shouldBe 1
                codes.count { it == base + 1 } shouldBe (inner + 13) / 14
                codes.count { it == base + 2 } shouldBe 1
                width + codes.sumOf(::advance) shouldBe inner + 28
            }
        }
    }

    fun receivedOrder(item: String, price: Long = 3518): XMessage {
        val message = boardMessage(
            contractHeadline(item, price), BarColor.YELLOW, 10, "arc.chat.notify", XMessage.BoardOrder(item, price),
        )
        return Common.gson.fromJson(Common.gson.toJson(message, XAction::class.java), XAction::class.java) as XMessage
    }

    fun visibleText(frame: Component): String {
        val points = PlainTextComponentSerializer.plainText().serialize(frame).codePoints().toArray()
        val glyphs = points.filter { advance(it) == 0 }.toIntArray()
        return String(glyphs, 0, glyphs.size)
    }

    fun artwork(title: Component) = (title as TranslatableComponent).arguments().last().value() as Component

    "NPC bars centre short orders with breathing room and cap the widest at 312 pixels" {
        val viewer = mockk<Player>()
        for ((item, expected) in mapOf("Хлеб" to 219, "Книги с пером" to 268, "Колотый глубинный сланец" to 312)) {
            val received = receivedOrder(item)
            val data = checkNotNull(received.bossBarData)
            data.fullWidth shouldBe true
            val line = received.component(viewer)
            OrderMarquee.create(checkNotNull(data.order), theme, line) shouldBe null
            val width = checkNotNull(DialogTextLayout.naturalWidth(line))
            val style = BoardStyle.from(data.color)
            style.frame(line, null, data.fullWidth) shouldBe line
            val frame = style.frame(line, theme, data.fullWidth)
            val points = PlainTextComponentSerializer.plainText().serialize(frame).codePoints().toArray()
            points.takeWhile { it != 'П'.code }.sumOf(::advance) shouldBe (expected - width) / 2
            points.sumOf(::advance) + width shouldBe expected
        }
    }

    "a long order scrolls the original item through a fixed window and pauses at both ends" {
        val item = "Зачарованное золотое яблоко"
        val received = receivedOrder(item)
        val order = checkNotNull(received.bossBarData?.order)
        order.item shouldBe item
        val fallback = received.component(mockk<Player>())
        val marquee = checkNotNull(OrderMarquee.create(order, theme, fallback))
        val plain = PlainTextComponentSerializer.plainText()
        val windows = (0..120 step 2).map { tick ->
            val title = marquee.title(tick, 200) as TranslatableComponent
            title.arguments().first().value() shouldBe fallback
            val frame = artwork(title)
            val text = visibleText(frame)
            val name = text.removePrefix("Продать · ").removeSuffix(" · 35.18💰  /spawn")
            item.contains(name) shouldBe true
            name.isNotEmpty() shouldBe true
            val points = plain.serialize(frame).codePoints().toArray()
            points.sumOf(::advance) + checkNotNull(DialogTextLayout.naturalWidth(Component.text(text))) shouldBe 312
            val beforePrice = points.takeWhile { it != '3'.code }.sumOf(::advance)
            beforePrice + checkNotNull(DialogTextLayout.naturalWidth(Component.text(text.substringBefore("35.18")))) shouldBe 218
            name
        }
        windows[0] shouldBe "Зачарованное золотое ябл"
        windows[14] shouldBe windows.first()
        windows[30].endsWith("золотое яблоко") shouldBe true
        windows[44] shouldBe windows[30]
        windows.last() shouldBe windows.first()
    }

    "a wide price and a one second slot still show both ends without chopping a character" {
        val item = "Начало " + "середина ".repeat(5) + "конец"
        val fallback = contractHeadline(item, 123456)
        val marquee = checkNotNull(OrderMarquee.create(XMessage.BoardOrder(item, 123456), theme, fallback))
        val start = visibleText(artwork(marquee.title(0, 20)))
        val finish = visibleText(artwork(marquee.title(18, 20)))
        start.startsWith("Продать · Начало ") shouldBe true
        finish.endsWith("конец · 1234.56💰  /spawn") shouldBe true
        OrderMarquee.create(XMessage.BoardOrder("А".repeat(300), 3518), theme, fallback) shouldBe null
    }

    "one timer moves only overflowing artwork and keeps packless and replacement titles still" {
        val scheduler = TestTaskScheduler()
        val tasks = LifecycleTaskScope(scheduler)
        val announcements = BoardAnnouncements(tasks)
        val shown = mutableListOf<BossBar>()
        fun viewer(status: Status?): Player {
            val player = mockk<Player>(relaxed = true)
            every { player.uniqueId } returns UUID.randomUUID()
            every { player.isOnline } returns true
            every { player.resourcePackStatus } returns status
            every { player.showBossBar(capture(shown)) } returns Unit
            return player
        }
        val packed = viewer(null)
        val declined = viewer(Status.DECLINED)
        val order = receivedOrder("Зачарованное золотое яблоко")
        val fallback = order.component(packed)
        try {
            mockkObject(ArcMenus) {
                every { ArcMenus.dialogDecoration } returns theme
                for (player in listOf(packed, declined)) {
                    announcements.show(player, fallback, checkNotNull(order.bossBarData))
                }
                scheduler.timerCount() shouldBe 1
                val initial = shown[0].name()
                scheduler.tick(28)
                shown[0].name() shouldBe initial
                scheduler.tick(32)
                visibleText(artwork(shown[0].name())).contains("золотое яблоко") shouldBe true
                shown[1].name() shouldBe fallback
                val short = receivedOrder("Книги с пером")
                announcements.show(packed, short.component(packed), checkNotNull(short.bossBarData))
                val still = shown.last().name()
                scheduler.tick(64)
                shown.last().name() shouldBe still
                scheduler.tick(136)
                scheduler.timerCount() shouldBe 0
                verify(exactly = 2) { packed.showBossBar(any()) }
            }
        } finally {
            announcements.close()
            tasks.close()
        }
    }

    "escaped player titles keep literal tags and placeholders all the way through XMessage" {
        val viewer = mockk<Player>()
        for (title in listOf("  /arc board", "<red>привет", "%player_name%", "<click:run_command:'/op x'>", "100% &cдом")) {
            val text = boardHeadline("Anna", title, route = BOARD_WIRE_ROUTE)
            val message = boardMessage(text, BarColor.PURPLE, 10, "arc.chat.notify")
            message.type shouldBe XMessage.Type.BOSS_BAR
            checkNotNull(message.bossBarData).fullWidth shouldBe false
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
        (checkNotNull(DialogTextLayout.naturalWidth(headline)) <= 284) shouldBe true
    }

    "the wider bar preserves the full price and command when an NPC item must be shortened" {
        val line = boardBarComponent(checkNotNull(boardMessage(
            contractHeadline("Ш".repeat(60), 3518L), BarColor.YELLOW, 10, "arc.chat.notify",
        ).serializedMessage))
        val width = checkNotNull(DialogTextLayout.naturalWidth(line))
        (width in 269..284) shouldBe true
        val text = PlainTextComponentSerializer.plainText().serialize(line)
        text.startsWith("Продать ") shouldBe true
        text.endsWith("… 35.18💰  /spawn") shouldBe true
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
            shown.single().color() shouldBe BossBar.Color.WHITE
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
