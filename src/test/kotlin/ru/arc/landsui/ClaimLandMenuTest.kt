package ru.arc.landsui

import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.doubles.shouldBeLessThanOrEqual
import io.kotest.matchers.shouldBe
import io.mockk.every
import io.mockk.mockk
import io.mockk.verify
import net.kyori.adventure.text.Component
import org.bukkit.Location
import org.bukkit.World
import org.bukkit.block.Block
import org.bukkit.entity.Player
import org.bukkit.plugin.Plugin
import org.bukkit.util.VoxelShape
import ru.arc.paper.actionpanel.ActionPanelGeometry
import ru.arc.paper.display.PacketTextDisplay
import ru.arc.paper.display.PaperPacketDisplays
import ru.arc.paper.testing.MockBukkitTestRuntime
import java.util.UUID

class ClaimLandMenuTest : FunSpec({
    aroundTest { (test, execute) ->
        MockBukkitTestRuntime.open().use { execute(test) }
    }
    test("six localized controls keep the Lands footprint and interpolation contract") {
        val labels = LandsUiPanelAction.entries.associateWith { Component.text(it.name) }
        val layout = claimLandMenuLayout(Component.text("Дом"), labels)
        layout.buttons.map { it.action } shouldBe LandsUiPanelAction.entries.toList()
        layout.buttons.forEach {
            it.text shouldBe labels.getValue(it.action)
            it.rect.width shouldBe 1.5
            kotlin.math.abs(it.rect.height - 0.23) shouldBeLessThanOrEqual 1e-8
            it.style.scale shouldBe 0.8f
            it.style.lineWidth shouldBe 190
            it.style.baselineInset shouldBe 0.025
            it.style.interpolationDelay shouldBe -1
            it.style.interpolationDuration shouldBe 2
        }
        layout.buttons.first().rect.center.x shouldBe -0.775
        layout.buttons.last().rect.center.y shouldBe -0.26
        layout.labels.first().let {
            kotlin.math.abs(it.rect.center.y - 0.535) shouldBeLessThanOrEqual 1e-8
            it.rect.width shouldBe 3.0
            it.rect.height shouldBe 0.24
            it.style.scale shouldBe 0.48f
            it.style.displayHeight shouldBe 0.55f
            it.style.lineWidth shouldBe 240
            it.style.baselineInset shouldBe 0.025
        }
        layout.labels.last().text shouldBe Component.empty()
        claimLandMenuLayout(Component.empty(), labels).labels.first().visible shouldBe true
    }

    test("shared runtime keeps identities through head turns, tiny body movement and title changes") {
        val fixture = ClaimMenuFixture()
        with(fixture) {
            menu.show(player, "home", "Дом")
            made.size shouldBe 8
            val initial = positions.map { it.clone() }
            eye = eye.clone().apply { yaw = 20f }
            body = body.clone().add(0.02, 0.0, 0.0)
            menu.show(player, "home", "Новый дом")
            made.size shouldBe 8
            positions shouldBe initial
            texts[6] shouldBe Component.text("Новый дом")
            val viewerId = player.uniqueId
            made.forEach { display ->
                verify { display.isVisibleByDefault = false }
                verify { display.showTo(viewerId) }
            }
            menu.contains(player.uniqueId) shouldBe true
            menu.landId(player.uniqueId) shouldBe "home"
            menu.close()
            made.forEach { verify(exactly = 1) { it.remove() } }
            verify(exactly = 1) { packetOwner.close() }
        }
    }

    test("looking down and turning in place follows in bounded steps and frees the ground ray") {
        with(ClaimMenuFixture()) {
            menu.show(player, "home", "Дом")
            val initial = positions.first().clone()
            val trace = mutableListOf(initial)
            for (pitch in listOf(80f, 0f)) {
                eye.yaw = 90f
                eye.pitch = pitch
                repeat(10) {
                    menu.show(player, "home", "Дом")
                    trace += positions.first().clone()
                    menu.target(player) shouldBe null
                }
            }
            (trace[1].y < initial.y) shouldBe true
            (trace[1].yaw != initial.yaw) shouldBe true
            (trace[10].y < initial.y - 0.25) shouldBe true
            ActionPanelGeometry.yawDelta(trace[10].yaw, 270f) shouldBeLessThanOrEqual 1e-4
            kotlin.math.abs(trace.last().y - initial.y) shouldBeLessThanOrEqual 1e-6
            trace.zipWithNext().forEach { (from, to) ->
                ActionPanelGeometry.yawDelta(from.yaw, to.yaw) shouldBeLessThanOrEqual 12.001
                kotlin.math.abs(to.y - from.y) shouldBeLessThanOrEqual 0.20
            }
            made.size shouldBe 8
            made.forEach { display ->
                verify { display.isSeeThrough = true }
                verify { display.teleportDuration = 2 }
            }
            verify(exactly = 0) { world.getBlockAt(any<Int>(), any<Int>(), any<Int>()) }
            verify(exactly = 0) { world.rayTraceBlocks(any(), any(), any(), any(), any(), any()) }
            menu.close()
        }
    }

    test("slowly leaving the aim cone starts with a small turn instead of snapping to full speed") {
        with(ClaimMenuFixture()) {
            menu.show(player, "home", "Дом")
            val start = positions.first().yaw
            for (yaw in listOf(20f, 35f, 40f)) {
                eye.yaw = yaw
                menu.show(player, "home", "Дом")
                positions.first().yaw shouldBe start
            }
            eye.yaw = 41f
            menu.show(player, "home", "Дом")
            val first = positions.first().yaw
            ActionPanelGeometry.yawDelta(first, start) shouldBeLessThanOrEqual 1.001
            eye.yaw = 42f
            menu.show(player, "home", "Дом")
            ActionPanelGeometry.yawDelta(positions.first().yaw, first) shouldBeLessThanOrEqual 3.001
            repeat(10) { menu.show(player, "home", "Дом") }
            ActionPanelGeometry.yawDelta(positions.first().yaw, start + 42f) shouldBeLessThanOrEqual 1e-4
            menu.close()
        }
    }

    test("turning past north leaves a five-block ground click clear, even between refreshes") {
        with(ClaimMenuFixture()) {
            eye.yaw = 173f
            menu.show(player, "home", "Дом")
            eye.yaw = -97f
            eye.pitch = 90f
            var yaw = positions.first().yaw
            repeat(8) {
                menu.show(player, "home", "Дом")
                val next = positions.first().yaw
                (Location.normalizeYaw(next - yaw) in 0f..12.001f) shouldBe true
                yaw = next
            }
            ActionPanelGeometry.yawDelta(yaw, 83f) shouldBeLessThanOrEqual 1e-4
            // Aim through a column, not the gap between columns. The ray reaches the ground at 5 m.
            eye.yaw += 12f
            eye.pitch = Math.toDegrees(kotlin.math.asin(1.62 / 5.0)).toFloat()
            menu.target(player) shouldBe null
            repeat(5) {
                menu.show(player, "home", "Дом")
                menu.target(player) shouldBe null
            }
            menu.close()
        }
    }

    test("standing up after opening crouched leaves a ground click below the bottom row") {
        with(ClaimMenuFixture()) {
            eye.y = body.y + 1.27
            eye.pitch = 80f
            menu.show(player, "home", "Дом")
            eye.y = body.y + 1.62
            eye.yaw = 12f
            eye.pitch = 22f
            // A reachable ground ray (4.32 blocks) must miss even before the next refresh.
            menu.target(player) shouldBe null
            repeat(3) {
                menu.show(player, "home", "Дом")
                menu.target(player) shouldBe null
            }
            val button = positions[5].clone().add(0.0, 0.23 / 2.0 - 0.025, 0.0)
            eye.setDirection(button.toVector().subtract(eye.toVector()))
            menu.show(player, "home", "Дом")
            menu.target(player) shouldBe LandsUiPanelAction.OVERVIEW
            made.size shouldBe 8
            menu.close()
        }
    }

    test("an aimed raised button stays put while climbing a step") {
        with(ClaimMenuFixture()) {
            eye.pitch = -70f
            menu.show(player, "home", "Дом")
            val center = positions.first().clone().add(0.0, 0.23 / 2.0 - 0.025, 0.0)
            eye.setDirection(center.toVector().subtract(eye.toVector()))
            menu.target(player) shouldBe LandsUiPanelAction.CLAIM
            repeat(2) {
                body.add(0.0, 0.30, 0.0)
                eye.add(0.0, 0.30, 0.0)
                menu.show(player, "home", "Дом")
                menu.target(player) shouldBe LandsUiPanelAction.CLAIM
            }
            menu.close()
        }
    }

    test("walking across a chunk holds each aimed button through cost and land changes") {
        with(ClaimMenuFixture()) {
            menu.show(player, "home", "Дом")
            val yaw = positions.first().yaw
            LandsUiPanelAction.entries.forEachIndexed { index, action ->
                val center = positions[index].clone().add(0.0, 0.23 / 2.0 - 0.025, 0.0)
                eye.setDirection(center.toVector().subtract(eye.toVector()))
                menu.target(player) shouldBe action
                body.add(-0.21, 0.0, 0.0)
                eye.add(-0.21, 0.0, 0.0)
                menu.show(player, "land-$index", "Дом", Component.text("Стоимость: ${1000 + index}"))
                positions[index].yaw shouldBe yaw
                menu.target(player) shouldBe action
                menu.landId(player.uniqueId) shouldBe "land-$index"
            }
            made.size shouldBe 8
            menu.close()
        }
    }

    test("the optional price is below all controls without moving their rectangles") {
        val labels = LandsUiPanelAction.entries.associateWith { Component.text(it.name) }
        val free = claimLandMenuLayout(Component.text("Дом"), labels)
        val price = Component.text("Стоимость: 1250💰")
        val paid = claimLandMenuLayout(Component.text("Дом"), labels, price)
        paid.buttons.map { it.rect } shouldBe free.buttons.map { it.rect }
        paid.labels.map { it.rect } shouldBe free.labels.map { it.rect }
        paid.labels.last().let {
            it.key shouldBe "expansion-cost"
            it.text shouldBe price
            kotlin.math.abs(it.rect.center.y + 0.535) shouldBeLessThanOrEqual 1e-8
            it.rect.width shouldBe 3.0
            it.rect.height shouldBe 0.24
            it.style.scale shouldBe 0.48f
            it.style.interpolationDuration shouldBe 2
        }
    }

    test("price updates and clearing retain original placement and the aimed control") {
        val fixture = ClaimMenuFixture()
        with(fixture) {
            menu.show(player, "home", "Дом")
            made.size shouldBe 8
            val controls = made.take(7)
            val initial = positions.take(7).map { it.clone() }
            kotlin.math.abs(positions.first().y - (eye.y + 0.03)) shouldBeLessThanOrEqual 1e-8
            texts.last() shouldBe Component.empty()
            val button = positions.first().clone().add(0.0, 0.23 / 2.0 - 0.025, 0.0)
            eye = eye.clone().setDirection(button.toVector().subtract(eye.toVector()))
            menu.target(player) shouldBe LandsUiPanelAction.CLAIM
            menu.show(player, "home", "Дом", Component.text("Стоимость: 1000💰"))
            made.size shouldBe 8
            positions.take(7) shouldBe initial
            menu.target(player) shouldBe LandsUiPanelAction.CLAIM
            val priceDisplay = made.last()
            menu.show(player, "home", "Дом", Component.text("Стоимость: 2100💰"))
            made.size shouldBe 8
            texts.last() shouldBe Component.text("Стоимость: 2100💰")
            menu.show(player, "home", "Дом")
            positions.take(7) shouldBe initial
            menu.target(player) shouldBe LandsUiPanelAction.CLAIM
            texts.last() shouldBe Component.empty()
            verify(exactly = 0) { priceDisplay.remove() }
            controls.forEach { verify(exactly = 0) { it.remove() } }
            menu.close()
        }
    }

    test("whole-panel gaze keeps its entry and restoration margins while clicks use the actual eye") {
        val fixture = ClaimMenuFixture()
        with(fixture) {
            menu.show(player, "home", "Дом")
            menu.isLookingAt(player) shouldBe true
            eye = eye.clone().apply { yaw = -40f }
            menu.show(player, "home", "Дом")
            menu.isLookingAt(player) shouldBe true
            eye = eye.clone().apply { yaw = -90f }
            menu.show(player, "home", "Дом")
            menu.isLookingAt(player) shouldBe false
            // The plane has turned twice, so the same 40-degree margin is now at -64.
            eye = eye.clone().apply { yaw = -64f }
            menu.show(player, "home", "Дом")
            menu.isLookingAt(player) shouldBe false
            val button = positions.first().clone().add(0.0, 0.23 / 2.0 - 0.025, 0.0)
            eye = eye.clone().setDirection(button.toVector().subtract(eye.toVector()))
            menu.target(player) shouldBe LandsUiPanelAction.CLAIM
            menu.landId(player.uniqueId) shouldBe "home"
            menu.hide(player.uniqueId)
            menu.target(player) shouldBe null
            menu.landId(player.uniqueId) shouldBe null
            menu.isLookingAt(player) shouldBe false
            menu.close()
        }
    }

    test("an unloaded or unsent placement produces no panel and never loads chunks") {
        val fixture = ClaimMenuFixture()
        with(fixture) {
            every { player.isChunkSent(any<Long>()) } returns false
            menu.show(player, "home", "Дом")
            made.size shouldBe 0
            menu.contains(player.uniqueId) shouldBe false
            menu.landId(player.uniqueId) shouldBe null
            verify(exactly = 0) { world.getChunkAt(any<Int>(), any<Int>()) }
            menu.close()
        }
    }
})

private class ClaimMenuFixture {
    val world = mockk<World>(relaxed = true)
    val player = mockk<Player>(relaxed = true)
    val plugin = mockk<Plugin>(relaxed = true)
    val packetOwner = mockk<PaperPacketDisplays>(relaxed = true)
    val made = mutableListOf<PacketTextDisplay>()
    val positions = mutableListOf<Location>()
    val texts = mutableListOf<Component>()
    var body = Location(world, 0.0, 64.0, 0.0)
    var eye = Location(world, 0.0, 65.62, 0.0)
    val menu: ClaimLandMenu

    init {
        val playerId = UUID.randomUUID()
        every { world.uid } returns UUID.randomUUID()
        every { world.minHeight } returns 0
        every { world.maxHeight } returns 256
        every { world.isChunkLoaded(any<Int>(), any<Int>()) } returns true
        val shape = mockk<VoxelShape>()
        every { shape.boundingBoxes } returns emptyList()
        val block = mockk<Block>(relaxed = true)
        every { block.collisionShape } returns shape
        every { world.getBlockAt(any<Int>(), any<Int>(), any<Int>()) } returns block
        every { world.rayTraceBlocks(any(), any(), any(), any(), any(), any()) } returns null
        every { player.uniqueId } returns playerId
        every { player.world } returns world
        every { player.location } answers { body.clone() }
        every { player.eyeLocation } answers { eye.clone() }
        every { player.getEyeHeight(true) } returns 1.62
        every { player.isOnline } returns true
        every { player.isDead } returns false
        every { player.isChunkSent(any<Long>()) } returns true
        every { plugin.server.getPlayer(playerId) } returns player
        every { packetOwner.spawnText(any<Location>(), any<Component>()) } answers {
            val index = made.size
            positions += firstArg<Location>().clone()
            texts += secondArg<Component>()
            mockk<PacketTextDisplay>(relaxed = true).also { display ->
                made += display
                every { display.isValid } returns true
                every { display.location } answers { positions[index].clone() }
                every { display.text() } answers { texts[index] }
                every { display.text(any<Component>()) } answers { texts[index] = firstArg(); Unit }
                every { display.teleport(any<Location>()) } answers { positions[index] = firstArg<Location>().clone(); Unit }
            }
        }
        menu = ClaimLandMenu(plugin, Component::text,
            LandsUiPanelAction.entries.associateWith { Component.text(it.name) }, packetOwner)
    }
}
