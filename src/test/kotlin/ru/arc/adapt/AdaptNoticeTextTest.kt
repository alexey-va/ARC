package ru.arc.adapt

import io.kotest.assertions.throwables.shouldThrow
import io.kotest.core.spec.style.StringSpec
import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldContain
import io.kotest.matchers.string.shouldNotContain
import net.kyori.adventure.text.Component
import net.kyori.adventure.text.ComponentIteratorType
import net.kyori.adventure.text.event.ClickEvent
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer

class AdaptNoticeTextTest : StringSpec({
    val plain = PlainTextComponentSerializer.plainText()

    "announce only the new skill points on one line with one link to the catalog" {
        val forms = mapOf(
            1 to "очко", 2 to "очка", 5 to "очков",
            11 to "очков", 12 to "очков", 13 to "очков", 14 to "очков",
            21 to "очко", 22 to "очка", 650 to "очков",
        )
        for ((points, noun) in forms) {
            val notice = adaptNoticeText(points)
            plain.serialize(notice).lines() shouldBe listOf("✦ Вы получили $points $noun навыков! [Распределить]")
            val link = notice.iterable(ComponentIteratorType.DEPTH_FIRST).single { it.clickEvent() != null }
            plain.serialize(link) shouldBe "[Распределить]"
            link.clickEvent() shouldBe ClickEvent.runCommand("/skills")
            val hover = plain.serialize(link.hoverEvent()!!.value() as Component)
            hover shouldContain "/skills"
            hover shouldNotContain " из "
            hover shouldNotContain "Свободно"
        }
    }

    "a level without new points cannot produce a reward notice" {
        shouldThrow<IllegalArgumentException> { adaptNoticeText(0) }
        shouldThrow<IllegalArgumentException> { adaptNoticeText(-1) }
    }
})
