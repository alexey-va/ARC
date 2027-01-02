package ru.arc.travelanchors

import com.google.gson.GsonBuilder
import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.doubles.plusOrMinus
import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldContain
import net.kyori.adventure.text.Component
import net.kyori.adventure.text.serializer.gson.GsonComponentSerializer
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer
import org.bukkit.Location
import ru.arc.config.Config
import java.nio.file.Files
import java.nio.file.Path
import java.util.UUID

class TravelAnchorHudTest : FunSpec({
    val config = Config(Path.of("src/main/resources"), "modules/teleport-anchors.yml")
    val hud = TravelAnchorHud(config, mapOf("vanilla_the_end" to "&3Ванильный Энд", "world_iris_survival" to "&aМир с биомами"))
    val serializer = GsonComponentSerializer.gson()
    fun plain(value: Component) = PlainTextComponentSerializer.plainText().serialize(value)

    test("a real distance replaces the same-world projection radius and actions keep their keycaps") {
        val pos = TravelAnchorPosition(UUID.randomUUID(), 4000, 90, 0)
        val eye = Location(null, 0.5, 82.62, 0.5, 0f, -24f)
        val distance = pos.distanceFrom(eye)
        distance shouldBe 4000
        val far = hud.aim(TravelAnchorAim("target-anchor", distance, null, "Дом"))
        plain(far) shouldContain "4000 м"
        serializer.serialize(far) shouldContain "arc.ui.control.shift"
        val remote = hud.aim(TravelAnchorAim("target-staff", 16, "vanilla_the_end", "Башня"))
        plain(remote) shouldContain "Ванильный Энд"
        plain(remote).contains("16 м") shouldBe false
        serializer.serialize(remote) shouldContain "arc.ui.control.rmb"
        plain(hud.marker("<red>Shift", "RiverFox")) shouldBe "<red>Shift\nВладелец: RiverFox"
        plain(hud.arrival("Shift %world%", "vanilla_the_end", null)) shouldContain "Shift %world%"
    }

    test("off aim hints obey the lift and only advertise a picker when it is available") {
        hud.idle(false, false, false) shouldBe null
        val lift = requireNotNull(hud.idle(true, true, true))
        plain(lift).contains("список") shouldBe false
        serializer.serialize(lift) shouldContain "arc.ui.control.space"
        serializer.serialize(lift) shouldContain "arc.ui.control.shift"
        plain(requireNotNull(hud.idle(false, false, true))) shouldContain "список якорей"
        val floor = TravelAnchorPosition(UUID.randomUUID(), -129, 70, 248)
        hud.unnamed(floor, true) shouldBe "Высота 71"
        hud.unnamed(floor, false) shouldBe "Якорь  -129, 70, 248"
        plain(hud.arrival("Склад", null, -8)) shouldContain "Вниз на 8 м"
        plain(hud.arrival("Мастерская", null, 8)) shouldContain "Вверх на 8 м"
    }

    test("steady aim is throttled and a result survives the immediate and delayed return marker refresh") {
        val prompts = TravelAnchorPrompts()
        val id = UUID.randomUUID()
        val key = TravelAnchorAim("target-anchor", 40, null, "Дом")
        val line = Component.text("next")
        fun aim(time: Long, target: TravelAnchorAim = key) = prompts.prompt(id, time, target, true) { line }
        aim(0) shouldBe line
        aim(50) shouldBe null
        aim(100, key.copy(distance = 39)) shouldBe line
        aim(1500, key.copy(distance = 39)) shouldBe line
        prompts.notice(id, 1600)
        for (tick in listOf(0, 2, 10, 14)) aim(1600 + 50L * tick) shouldBe null
        aim(2900) shouldBe line
        prompts.leave(id, 2950) shouldBe Component.empty()
        prompts.leave(id, 3000) shouldBe null
        val source = TravelAnchorPosition(UUID.randomUUID(), 0, 70, 0)
        prompts.prompt(id, 3100, source, false) { line } shouldBe line
        prompts.prompt(id, 5000, source, false) { line } shouldBe null
        prompts.prompt(id, 6500, source, false) { Component.text("lift") } shouldBe Component.text("lift")
        prompts.leave(id, 9550) shouldBe null
        prompts.notice(id, 9600)
        prompts.leave(id, 9650) shouldBe null
        prompts.forget(id)
        aim(9700) shouldBe line
    }

    test("label stays above the crosshair when looking up, down or at an oblique wall") {
        for (pitch in listOf(-90f, -50f, 0f, 50f, 90f)) {
            val eye = Location(null, 8.0, 65.62, -4.0, 43f, pitch)
            val marker = eye.clone().add(eye.direction.multiply(0.5))
            val center = marker.clone()
            val offset = travelAnchorLabelLocation(eye, marker, 0.10f, 0.5, emptyList(), marker, true).subtract(center).toVector()
            offset.dot(eye.direction) shouldBe (0.0 plusOrMinus 1e-8)
            offset.dot(eye.clone().apply { this.pitch = pitch - 90f }.direction) shouldBe (0.0675 plusOrMinus 1e-6)
            marker shouldBe center
        }
    }

    test("a three block floor stays below the label when viewed from above") {
        val world = UUID.randomUUID()
        val blocks = (-1..1).map { TravelAnchorPosition(world, 0, 60, it) }
        val eye = Location(null, 0.5, 65.5, 0.5, 0f, 90f)
        val center = Location(null, 0.5, 60.5, 0.5)
        val label = travelAnchorLabelLocation(eye, center, 1f, 5.0, blocks, center, false)
        label.z shouldBe (2.175 plusOrMinus 1e-6)
    }

    test("export the production components for the client preview") {
        val inputs = linkedMapOf<String, Component>()
        val markers = linkedMapOf<String, Component>()
        fun aim(key: String, name: String, distance: Int = 38, world: String? = null, guest: Boolean = false) {
            markers[key] = hud.marker(name, if (guest) "RiverFox" else null)
            inputs[key] = hud.aim(TravelAnchorAim(if (key == "staff") "target-staff" else "target-anchor", distance, world, name))
        }
        aim("anchor", "Дом у водопада")
        aim("staff", "Причал", guest = true)
        aim("other-world", "Башня", world = "vanilla_the_end")
        aim("far", "Якорь  -129, 70, 248", 4000)
        aim("long", "Ж".repeat(32), world = "world_iris_survival", guest = true)
        inputs["success"] = hud.arrival("Дом у водопада", null, null)
        inputs["end"] = hud.arrival("Башня", "vanilla_the_end", null)
        inputs["up"] = hud.arrival("Мастерская", null, 8)
        inputs["down"] = hud.arrival("Склад", null, -8)
        inputs["lift"] = requireNotNull(hud.idle(true, true, false))
        inputs["list"] = requireNotNull(hud.idle(false, false, true))
        inputs["loading"] = hud.loading("Дом у водопада")
        inputs["long-arrival"] = hud.arrival("Ж".repeat(32), "world_iris_survival", null)
        val folder = Files.createDirectories(Path.of("build/reports/travel-anchors"))
        for ((file, data) in mapOf("inputs" to inputs, "markers" to markers)) {
            val elements = data.mapValues { serializer.serializeToTree(it.value) }
            val json = GsonBuilder().disableHtmlEscaping().setPrettyPrinting().create().toJson(elements)
            Files.writeString(folder.resolve("hud-$file.json"), json)
        }
    }
})
