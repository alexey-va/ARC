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
import org.bukkit.entity.ItemDisplay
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

    "each meteor has a distinct silhouette, core and angular motion" {
        val types = MeteorType.entries
        types.map { shape.fragments(it).first().material }.distinct().size shouldBe types.size
        types.map { shape.fragments(it).map { part -> part.sealed.scale } }.distinct().size shouldBe types.size
        types.map { type ->
            val start = shape.fragments(type).first().sealed.leftRotation
            shape.falling(type, .4).first().leftRotation.dot(start)
        }.distinct().size shouldBe types.size
    }

    "the three inventory sprites fit one 1.8 by 2 interaction from every camera angle" {
        val poses = shape.prizePoses
        poses.size shouldBe 3
        val (main, left, right) = poses
        main.translation.x shouldBe 0f
        (main.scale.x > left.scale.x && left.scale == right.scale) shouldBe true
        (left.translation.x + left.scale.x / 2 < -main.scale.x / 2) shouldBe true
        (right.translation.x - right.scale.x / 2 > main.scale.x / 2) shouldBe true
        for (pose in poses) {
            // Generated items span one block and are 1/16 thick. CENTER billboards turn in yaw and pitch, with no roll.
            val half = pose.scale.x / 2
            val x = abs(pose.translation.x) + half
            val yz = kotlin.math.hypot(abs(pose.translation.y) + half, half / 16)
            (kotlin.math.hypot(x, yz) < .9f) shouldBe true
            (MeteorSceneGeometry.PRIZE_Y + yz < 2 && yz < .72f) shouldBe true
        }
    }

    "the low front expands once and the six chips return to the ground under constant gravity" {
        for (type in MeteorType.entries) {
            val front = MeteorImpact.front(type)
            val shards = MeteorImpact.shards(type)
            front.size shouldBe 8
            shards.size shouldBe 6
            for (piece in front) {
                val frames = (0..piece.lifetime step 2).map(piece.pose)
                val radii = frames.map { centerOf(it).apply { y = 0f }.length() }
                radii.zipWithNext().all { (a, b) -> b > a } shouldBe true
                (radii.last() in 4f..4.5f) shouldBe true
                (frames.flatMap(::corners).maxOf { it.y } < .4f) shouldBe true
                (frames.last().scale.y < .04f) shouldBe true
            }
            for (piece in shards) {
                (piece.lifetime in 14..24) shouldBe true
                val poses = (0..piece.lifetime step 2).map(piece.pose)
                val centers = poses.map(::centerOf)
                (centers.maxOf { it.y } in 1.6f..3.1f) shouldBe true
                centers.windowed(3).all { (a, b, c) ->
                    abs(c.y - 2 * b.y + a.y + .176f) < .0001f &&
                        abs(c.x - 2 * b.x + a.x) < .0001f && abs(c.z - 2 * b.z + a.z) < .0001f
                } shouldBe true
                (abs(centers.last().y) < .0001f) shouldBe true
                (centers.last().length() < 4.5f) shouldBe true
            }
        }
    }

    "the impact is local, idempotent and retired by its clock or by early scene closure" {
        MockBukkitTestRuntime.open().use {
            val world = mockk<World>(relaxed = true)
            val near = mockk<Player>(relaxed = true)
            val far = mockk<Player>(relaxed = true)
            val base = Location(world, .5, 65.0, .5)
            every { near.location } returns base.clone().add(25.0, 0.0, 0.0)
            every { far.location } returns base.clone().add(40.0, 0.0, 40.0)
            every { world.getNearbyPlayers(any(), MeteorImpact.RANGE) } returns listOf(near, far)
            for (stopAt in listOf(4, 30)) {
                val displays = mockk<PaperPacketDisplays>(relaxed = true)
                val particles = mockk<PaperViewerParticles>(relaxed = true)
                val blocks = mutableListOf<PacketBlockDisplay>()
                every { displays.closeAsync() } returns CompletableFuture.completedFuture(null)
                every { displays.spawnBlock(any(), any()) } answers {
                    mockk<PacketBlockDisplay>(relaxed = true).also(blocks::add)
                }
                val scene = MeteorScene(base, particles, displays)
                scene.afterImpact(2)
                scene.impact()
                scene.impact()
                val burst = blocks.drop(8)
                burst.size shouldBe MeteorImpact.SECTORS + MeteorImpact.SHARDS
                burst.forEach { part ->
                    verify { part.isVisibleByDefault = false; part.showTo(near) }
                    verify(exactly = 0) { part.showTo(far) }
                }
                for (tick in 2..stopAt step 2) {
                    scene.afterImpact(tick)
                    scene.afterImpact(tick)
                }
                if (stopAt == 4) {
                    every { particles.close() } throws IllegalStateException("particle owner unavailable")
                    every { burst.first().remove() } throws IllegalStateException("individual removal unavailable")
                }
                val drained = scene.closeAsync()
                drained.isCompletedExceptionally shouldBe (stopAt == 4)
                (scene.closeAsync() === drained) shouldBe true
                scene.afterImpact(30)
                val removals = if (stopAt == 30) 1 else 0
                burst.forEach { part -> verify(exactly = removals) { part.remove() } }
                verify(exactly = 1) { particles.close(); displays.closeAsync() }
            }
        }
    }

    for (type in MeteorType.entries) {
        val fragments = shape.fragments(type)

        "${type.id} moving plates fit one pose group, accelerate together and meet the ground at impact" {
            fragments.size shouldBe 8
            val poses = fragments.map { it.sealed }
            val offsets = poses.map { it.translation.distance(shape.center(1.0)) }
            var previousSpeed = 0f
            for (sample in 0..60) {
                val t = sample * MeteorSceneGeometry.FALL_STEP
                val center = shape.center(t)
                val frame = shape.falling(type, t)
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
            shape.falling(type, 1.0).forEachIndexed { i, part ->
                (part.translation.distance(poses[i].translation) < .00001f) shouldBe true
                part.leftRotation shouldBe poses[i].leftRotation
            }
            (poses.flatMap(::corners).minOf { it.y } < 0) shouldBe true
        }

        "${type.id} released pieces rest on the checked pad with room for the entire camera-facing reward" {
            val bottom = MeteorSceneGeometry.PRIZE_Y - shape.prizePoses.maxOf {
                kotlin.math.hypot(abs(it.translation.y) + it.scale.y / 2, it.scale.z / 32)
            }
            for (fragment in fragments) {
                val points = corners(fragment.released)
                points.all { abs(it.x) <= 1.5 && abs(it.z) <= 1.5 && it.y < bottom } shouldBe true
                (points.minOf { it.y } <= 0f && points.maxOf { it.y } > 0f) shouldBe true
            }
        }

        "${type.id} public handles land and split only once, then retirement fences late callbacks" {
            MockBukkitTestRuntime.open().use {
                val world = mockk<World>(relaxed = true)
                every { world.getNearbyPlayers(any(), any<Double>()) } returns emptyList<Player>()
                val displays = mockk<PaperPacketDisplays>(relaxed = true)
                val particles = mockk<PaperViewerParticles>(relaxed = true)
                val blocks = mutableListOf<PacketBlockDisplay>()
                val labels = mutableListOf<PacketTextDisplay>()
                val prizes = mutableListOf<PacketItemDisplay>()
                val drain = CompletableFuture<Void>()
                every { displays.closeAsync() } returns drain
                every { displays.spawnBlock(any(), any()) } answers { mockk<PacketBlockDisplay>(relaxed = true).also(blocks::add) }
                every { displays.spawnText(any(), any()) } answers { mockk<PacketTextDisplay>(relaxed = true).also(labels::add) }
                every { displays.spawnItem(any(), any()) } answers {
                    mockk<PacketItemDisplay>(relaxed = true).also(prizes::add)
                }
                val base = Location(world, .5, 65.0, .5)
                val scene = MeteorScene(base, particles, displays)
                val items = listOf(Material.TRIDENT, Material.DIAMOND, Material.IRON_INGOT, Material.COAL).map { ItemStack(it) }
                scene.warning(type)
                scene.warning(MeteorType.VOID)
                scene.fall(0.0)
                scene.fall(.8)
                scene.fall(1.0)
                scene.impact()
                scene.guarding(4)
                scene.guarding(1)
                verify(exactly = 0) { displays.spawnItem(any(), any()) }
                scene.unlock(items)
                scene.unlock(items)
                blocks.size shouldBe fragments.size
                blocks.forEachIndexed { index, block ->
                    verify { block.transformation = fragments[index].released }
                    verify { block.poseGroup = any(); block.interpolationDuration = MeteorSceneGeometry.OPEN_TICKS }
                    verify(exactly = 0) { block.remove(); block.isVisibleByDefault = false }
                }
                labels.size shouldBe 2
                val title = type.title.replaceFirstChar { it.lowercase() }
                verify(exactly = 1) {
                    displays.spawnText(any(), Component.text("Здесь упадёт $title", TextColor.color(type.color)))
                }
                val warning = labels.first()
                val action = labels.last()
                verify(exactly = 1) { warning.remove() }
                verify { action.text(Component.text("Остался 1 страж", TextColor.color(type.color))) }
                verify { action.text(ControlIcons.render(Component.text("ПКМ Забрать добычу", TextColor.color(0xA8F5FF)))) }
                prizes.size shouldBe 3
                prizes.forEachIndexed { index, prize ->
                    verify(exactly = 1) { displays.spawnItem(any(), items[index]) }
                    verify {
                        prize.itemDisplayTransform = ItemDisplay.ItemDisplayTransform.GUI
                        prize.billboard = Display.Billboard.CENTER
                        prize.transformation = shape.prizePoses[index]
                    }
                }
                verify { prizes.first().isGlowing = true }
                verify(exactly = 0) { displays.spawnItem(any(), items.last()) }
                (scene.closeAsync() === drain) shouldBe true
                scene.close()
                scene.fall(.5)
                scene.warning(type)
                scene.unlock(items)
                verify(exactly = 3) { displays.spawnItem(any(), any()) }
                verify(exactly = 1) { particles.close(); displays.closeAsync() }
                verify(exactly = 2) { displays.spawnText(any(), any()) }
            }
        }
    }
})

private fun corners(part: Transformation) = (0..7).map { bits ->
    Vector3f((bits and 1).toFloat(), (bits shr 1 and 1).toFloat(), (bits shr 2).toFloat())
        .rotate(part.rightRotation).mul(part.scale).rotate(part.leftRotation).add(part.translation)
}

private fun centerOf(part: Transformation) =
    Vector3f(part.scale).mul(.5f).rotate(part.leftRotation).add(part.translation)
