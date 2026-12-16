package ru.arc.integrations.origin

import net.kyori.adventure.text.Component
import net.kyori.adventure.text.ComponentIteratorType
import net.kyori.adventure.text.event.ClickEvent
import net.kyori.adventure.text.event.HoverEvent
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import ru.arc.ARC
import ru.arc.paper.testing.MockBukkitTestRuntime
import ru.arc.paper.testing.failOnUnsupportedMockBukkitOperation
import ru.arc.util.Common
import ru.arc.util.TextUtils
import ru.arc.xserver.XAction
import ru.arc.xserver.XMessage
import ru.arc.xserver.matches

class OriginPilloryAudienceTest {
    @Test
    fun `one invitation retains its audience and all three spawn links across xserver`() = withSpawn { paper ->
        val target = paper.addPlayer("WWWWWWWWWWWWWWWW")
        val viewer = paper.addPlayer("Viewer")
        val published = mutableListOf<XMessage>()
        OriginPilloryAudience { published += it }.announce(target)

        val json = Common.gson.toJson(published.single(), XAction::class.java)
        val message = Common.gson.fromJson(json, XAction::class.java) as XMessage
        assertTrue(message.appliesToServer("spawn"))
        assertTrue(message.appliesToServer("survival"))
        assertFalse(message.appliesToServer("parkour"))
        val condition = message.conditions.orEmpty().single()
        assertFalse(condition.matches(viewer))
        viewer.addAttachment(paper.createSimplePlugin("PilloryTest"), "arc.chat.notify", true)
        assertTrue(condition.matches(viewer))
        message.deliverTo(viewer)

        assertInvitation(requireNotNull(viewer.nextComponentMessage()), target.name)
        assertNull(target.nextComponentMessage())
    }

    @Test
    fun `QA invitations stay on the affected bot and never go to xserver`() = withSpawn { paper ->
        val observer = paper.addPlayer("Observer")
        val audience = OriginPilloryAudience { error("Unexpected public announcement") }
        for (name in listOf("CodexQA_728", "CodexQA_729", "CodexQA_730", "CodexQA_731", "CodexQA_732", "codexqa_999")) {
            val bot = paper.addPlayer(name)
            audience.announce(bot)
            assertInvitation(requireNotNull(bot.nextComponentMessage()), name)
            assertNull(bot.nextComponentMessage())
        }
        assertNull(observer.nextComponentMessage())
    }

    @Test
    fun `another backend cannot originate an invitation`() = withSpawn { paper ->
        ARC.serverName = "survival"
        val target = paper.addPlayer("Target")
        OriginPilloryAudience { error("Unexpected public announcement") }.announce(target)
        assertNull(target.nextComponentMessage())
    }

    private fun assertInvitation(component: Component, name: String) {
        val title = "На спавне наказан $name!"
        val body = "Приходи закидать его тухлыми помидорами!"
        val footer = "На спавн — /spawn"
        val indent = "󰼅󰼄󰼃󰼂󰼁"
        assertEquals("\n$indent$title\n$indent$body\n󰼁\uE539󰼃󰼁$footer\n", TextUtils.plain(component))
        val links = component.iterable(ComponentIteratorType.DEPTH_FIRST).filter { it.clickEvent() != null }
        assertEquals(listOf(title, body, footer), links.map { TextUtils.plain(it) })
        links.forEach {
            assertEquals(ClickEvent.runCommand("/spawn"), it.clickEvent())
            assertEquals(HoverEvent.showText(Component.text("Нажми, чтобы попасть на спавн.")), it.hoverEvent())
        }
    }

    private fun withSpawn(test: (MockBukkitTestRuntime) -> Unit) = failOnUnsupportedMockBukkitOperation {
        MockBukkitTestRuntime.open().use { paper ->
            val previous = ARC.serverName
            try {
                ARC.serverName = "spawn"
                test(paper)
            } finally {
                ARC.serverName = previous
            }
        }
    }
}
