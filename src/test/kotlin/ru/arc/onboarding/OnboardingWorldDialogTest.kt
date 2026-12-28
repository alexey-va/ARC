package ru.arc.onboarding

import com.google.gson.GsonBuilder
import io.kotest.core.spec.style.FreeSpec
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldContain
import io.mockk.every
import io.mockk.mockk
import net.kyori.adventure.text.Component
import net.kyori.adventure.text.serializer.legacy.LegacyComponentSerializer
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer
import org.bukkit.entity.Player
import ru.arc.paper.menu.PaperDialogClickContext
import java.nio.file.Files
import java.nio.file.Path

class OnboardingWorldDialogTest : FreeSpec({
    val player = mockk<Player>()
    val context = mockk<PaperDialogClickContext>()
    every { context.player } returns player
    val destinations = mutableListOf<String>()
    val dialog = OnboardingWorldDialog { actor, world ->
        actor shouldBe player
        destinations += world
    }
    val serializer = LegacyComponentSerializer.builder().character('&').hexColors().build()
    fun serialize(component: Component) = serializer.serialize(component)
    fun plain(component: Component) = PlainTextComponentSerializer.plainText().serialize(component)

    "only vanilla is offered while other destinations are paused" {
        val screen = OnboardingWorldDialog({ listOf("vanilla") }) { _, world -> destinations += world }.screen()
        screen.columns shouldBe 1
        screen.buttons.single().id.value shouldBe "vanilla"
        screen.buttons.single().onClick.handle(context)
        destinations.last() shouldBe "vanilla"
        plain(screen.body.single().text) shouldContain "в Выживании"
        plain(screen.buttons.single().label) shouldBe "Перейти в Выживание"
        screen.exitButton shouldBe null
    }

    "a temporarily paused world does not offer a dead travel action" {
        val screen = OnboardingWorldDialog({ emptyList() }) { _, _ -> error("no destination") }.screen()
        screen.buttons shouldBe emptyList()
        screen.columns shouldBe 1
        plain(screen.body.single().text) shouldContain "Попробуйте позже"
        val biomes = OnboardingWorldDialog({ listOf("survival") }) { _, world -> destinations += world }.screen()
        plain(biomes.buttons.single().label) shouldBe "Перейти в новые биомы"
        biomes.buttons.single().onClick.handle(context)
        destinations.last() shouldBe "survival"
    }

    "the two settlement choices close to gameplay and route to the existing RTP world names" {
        val screen = dialog.screen()
        screen.id shouldBe "onboarding.world"
        screen.columns shouldBe 2
        screen.buttons.map { it.id.value } shouldContainExactly listOf("vanilla", "survival")
        screen.buttons.map { plain(it.label) } shouldContainExactly listOf("Выживание", "Новые биомы")
        destinations.clear()
        screen.buttons.forEach {
            it.closeDialogBeforeAction shouldBe true
            it.onClick.handle(context)
        }
        destinations shouldContainExactly listOf("vanilla", "survival")
    }

    "the two home worlds fit one compact card with a separate readable label for each choice" {
        val screen = dialog.screen()
        val table = screen.body.single()
        table.width shouldBe 300
        val content = plain(table.text)
        content.lines().size shouldBe 4
        content shouldContain "Выживание"
        content shouldContain "знакомые биомы"
        content shouldContain "Новые биомы"
        content shouldContain "необычные ландшафты"
        serialize(table.text) shouldContain "&#9bd48d"
        serialize(table.text) shouldContain "&#6de4f2"
    }

    "exports the actual native screen for one representative preview" {
        val screen = dialog.screen().questPreview()
        val export = mapOf("world" to mapOf(
            "title" to serialize(screen.title),
            "columns" to screen.columns,
            "body" to screen.body.map { mapOf("text" to serialize(it.text), "width" to it.width) },
            "buttons" to screen.buttons.map { mapOf("id" to it.id.value, "text" to serialize(it.label),
                "tooltip" to serialize(it.tooltip), "width" to it.width) },
            "exit" to mapOf("text" to serialize(screen.exitButton!!.label), "width" to screen.exitButton!!.width),
        ))
        val output = Path.of("build/reports/onboarding-world/content.json")
        Files.createDirectories(output.parent)
        Files.writeString(output, GsonBuilder().disableHtmlEscaping().setPrettyPrinting().create().toJson(export))
    }
})
