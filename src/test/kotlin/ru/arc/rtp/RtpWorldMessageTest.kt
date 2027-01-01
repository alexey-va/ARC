package ru.arc.rtp

import io.kotest.core.spec.style.FreeSpec
import io.kotest.matchers.ints.shouldBeLessThanOrEqual
import io.kotest.matchers.shouldBe
import net.kyori.adventure.text.Component
import net.kyori.adventure.text.ComponentIteratorType
import net.kyori.adventure.text.event.ClickEvent
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer
import ru.arc.paper.menu.DialogTextLayout

class RtpWorldMessageTest : FreeSpec({
    val plain = PlainTextComponentSerializer.plainText()

    fun checkMessage(worlds: List<String>, vararg commands: String) {
        val message = rtpWorldMessage(worlds)
        val lines = plain.serialize(message).lines()
        lines shouldBe listOf("В этом мире RTP запрещён.") + commands.map { "  $it" }
        for (line in lines) {
            requireNotNull(DialogTextLayout.naturalWidth(Component.text(line))) shouldBeLessThanOrEqual 280
        }
        val links = message.iterable(ComponentIteratorType.DEPTH_FIRST).filter { it.clickEvent() != null }
        links.map { plain.serialize(it) to it.clickEvent() } shouldBe commands.map { it to ClickEvent.runCommand(it) }
    }

    "no active world leaves only the denial without links or a blank line" {
        checkMessage(emptyList())
    }

    "a single active world has its own runnable Russian command" {
        checkMessage(listOf("биомы"), "/ртп биомы")
    }

    "each destination runs exactly the command shown in the supplied order" {
        checkMessage(listOf("ванила", "добыча", "биомы"), "/ртп ванила", "/ртп добыча", "/ртп биомы")
    }
})
