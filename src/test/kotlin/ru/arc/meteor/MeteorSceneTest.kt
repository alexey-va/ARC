package ru.arc.meteor

import io.kotest.core.spec.style.StringSpec
import io.kotest.matchers.shouldBe
import io.mockk.every
import io.mockk.mockk
import io.mockk.verify
import net.kyori.adventure.text.Component
import net.kyori.adventure.text.format.TextColor
import org.bukkit.Location
import org.bukkit.Material
import org.bukkit.World
import org.bukkit.entity.Display
import org.bukkit.entity.Player
import org.bukkit.inventory.ItemStack
import org.bukkit.util.Transformation
import org.joml.Vector3f
import ru.arc.paper.display.PacketBlockDisplay
import ru.arc.paper.display.PacketItemDisplay
import ru.arc.paper.display.PacketTextDisplay
import ru.arc.paper.display.PaperPacketDisplays
import ru.arc.paper.particle.PaperViewerParticles
import ru.arc.paper.testing.MockBukkitTestRuntime
import ru.arc.ui.ControlIcons
import java.util.concurrent.CompletableFuture
import kotlin.math.abs

class MeteorSceneTest : StringSpec({
    val shape = MeteorSceneGeometry

    "all moving plates fit one pose group, accelerate together and meet the ground at impact" {
        (shape.fragments.size in 1..8) shouldBe true
        val poses = shape.fragments.map { it.sealed }
        val offsets = poses.map { it.translation.distance(shape.center(1.0)) }
        var previousSpeed = 0f
        for (sample in 0..60) {
            val t = sample * MeteorSceneGeometry.FALL_STEP
            val center = shape.center(t)
            val frame = shape.falling(t)
            frame.size shouldBe poses.size
            frame.forEachIndexed { index, part ->
                (abs(part.translation.distance(center) - offsets[index]) < .0001f) shouldBe true
                part.scale shouldBe poses[index].scale
            }
            if (sample < 60) {
                val direction = shape.center(t + MeteorSceneGeometry.FALL_STEP).sub(center)
                (direction.length() > previousSpeed) shouldBe true
                previousSpeed = direction.length()
                (shape.fire(t).sub(center).dot(direction) < 0f) shouldBe true
                (shape.smoke(t).sub(shape.fire(t)).dot(direction) < 0f) shouldBe true
                (frame.flatMap(::corners).minOf { it.y } > 0) shouldBe true
            }
        }
        shape.falling(1.0).forEachIndexed { i, part ->
            (part.translation.distance(poses[i].translation) < .00001f) shouldBe true
            part.leftRotation shouldBe poses[i].leftRotation
        }
        (poses.flatMap(::corners).minOf { it.y } < 0) shouldBe true
    }

    "the released pieces rest on the checked pad with room for the entire camera-facing reward" {
        val prize = shape.prizePose()
        val radius = prize.scale.y * .57f // Bounds the corners of the visible 32px item under any camera rotation.
        (MeteorSceneGeometry.PRIZE_Y + radius < 2 && radius < .9) shouldBe true
        val bottom = MeteorSceneGeometry.PRIZE_Y - radius
        for (fragment in shape.fragments) {
            val points = corners(fragment.released)
            points.all { abs(it.x) <= 1.5 && abs(it.z) <= 1.5 && it.y < bottom } shouldBe true
            (points.minOf { it.y } <= 0f && points.maxOf { it.y } > 0f) shouldBe true
        }
    }

    "the same public handles land and split only once, then retirement fences late callbacks" {
        MockBukkitTestRuntime.open().use {
            val world = mockk<World>(relaxed = true)
            every { world.getNearbyPlayers(any(), any<Double>()) } returns emptyList<Player>()
            val displays = mockk<PaperPacketDisplays>(relaxed = true)
            val particles = mockk<PaperViewerParticles>(relaxed = true)
            val blocks = mutableListOf<PacketBlockDisplay>()
            val labels = mutableListOf<PacketTextDisplay>()
            val prize = mockk<PacketItemDisplay>(relaxed = true)
            val drain = CompletableFuture<Void>()
            every { displays.closeAsync() } returns drain
            every { displays.spawnBlock(any(), any()) } answers { mockk<PacketBlockDisplay>(relaxed = true).also(blocks::add) }
            every { displays.spawnText(any(), any()) } answers { mockk<PacketTextDisplay>(relaxed = true).also(labels::add) }
            every { displays.spawnItem(any(), any()) } returns prize
            val base = Location(world, .5, 65.0, .5)
            val scene = MeteorScene(base, particles, displays)
            val item = ItemStack(Material.IRON_INGOT)
            scene.warning()
            scene.fall(0.0)
            scene.fall(.8)
            scene.fall(1.0)
            scene.impact()
            scene.guarding(4)
            scene.guarding(1)
            verify(exactly = 0) { displays.spawnItem(any(), any()) }
            scene.unlock(item)
            scene.unlock(item)
            blocks.size shouldBe shape.fragments.size
            blocks.forEach { block ->
                verify { block.poseGroup = any(); block.interpolationDuration = MeteorSceneGeometry.OPEN_TICKS }
                verify(exactly = 0) { block.remove(); block.isVisibleByDefault = false }
            }
            labels.size shouldBe 2
            val warning = labels.first()
            val action = labels.last()
            verify(exactly = 1) { warning.remove() }
            verify { action.text(Component.text("Остался 1 страж", TextColor.color(0xFFBD69))) }
            verify { action.text(ControlIcons.render(Component.text("ПКМ Забрать шкатулку", TextColor.color(0xA8F5FF)))) }
            verify { prize.billboard = Display.Billboard.CENTER; prize.isGlowing = true }
            (scene.closeAsync() === drain) shouldBe true
            scene.close()
            scene.fall(.5)
            scene.warning()
            scene.unlock(item)
            verify(exactly = 1) { displays.spawnItem(any(), item); particles.close(); displays.closeAsync() }
            verify(exactly = 2) { displays.spawnText(any(), any()) }
        }
    }
})

private fun corners(part: Transformation) = (0..7).map { bits ->
    Vector3f((bits and 1).toFloat(), (bits shr 1 and 1).toFloat(), (bits shr 2).toFloat())
        .rotate(part.rightRotation).mul(part.scale).rotate(part.leftRotation).add(part.translation)
}
