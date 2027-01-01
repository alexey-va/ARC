package ru.arc.onboarding

import io.kotest.assertions.throwables.shouldThrow
import io.kotest.core.spec.style.StringSpec
import io.kotest.matchers.shouldBe
import io.mockk.every
import io.mockk.mockk
import io.mockk.verify
import org.bukkit.Chunk
import org.bukkit.Location
import org.bukkit.World
import org.bukkit.entity.Player
import ru.arc.core.BudgetedTaskQueue
import ru.arc.core.LifecycleTaskScope
import ru.arc.core.TestTaskScheduler
import ru.arc.paper.display.PacketTextDisplay
import ru.arc.paper.display.PaperPacketDisplays
import ru.arc.paper.scene.ScenePart
import ru.arc.paper.testing.MockBukkitTestRuntime
import java.util.UUID

class ClaimGuideSceneTest : StringSpec({
    "only the central lattice glows and focusing the menu keeps the complete lattice" {
        MockBukkitTestRuntime.open().use { paper ->
            val world = paper.addPlayer("GridOwner").world
            val shapes = claimGuideShapes(ClaimGuideMap(emptyMap(), emptyMap()), GuideChunk(-1, -1), -5.8, -2.6,
                ClaimGuideView(), ClaimGuideGridMode.NEARBY_GRID, walls = true)
            val lit = shapes.values.flatMap { it.parts(world, 72.0, glow = true, expanded = false) }
            val quiet = shapes.values.flatMap { it.parts(world, 72.0, glow = false, expanded = false) }
            lit.count { it.style.glowing } shouldBe 4
            quiet.count { it.style.glowing } shouldBe 0
            lit.map { it.pose } shouldBe quiet.map { it.pose }
            lit.size shouldBe 24
            for (part in lit) {
                val scale = part.pose.transformation().scale
                minOf(scale.x, scale.z) shouldBe if (part.style.glowing) .11f else .07f
            }
        }
    }

    "private wall layers remain anchored in a sent chunk on all sides of the last received land" {
        val world = mockk<World>()
        val sent = Chunk.getChunkKey(-8, -1)
        val map = claimGuideMap(setOf(sent)) { if (it == GuideChunk(-8, -1)) GuideLand("edge", false) else null }
        val shapes = claimGuideShapes(map, GuideChunk(0, 0), 0.0, 0.0, ClaimGuideView(), ClaimGuideGridMode.NEARBY_GRID, true)
        val wall = shapes.values.filter { it is GuideShape.Span || it is GuideShape.Jewel }
            .flatMap { it.parts(world, 70.0, glow = true, expanded = false) }
        wall.size shouldBe 28
        for (part in wall) {
            (part is ScenePart.Text) shouldBe true
            val at = part.pose.location()
            Chunk.getChunkKey(at.blockX shr 4, at.blockZ shr 4) shouldBe sent
            (part.style.viewRange * 64f >= 128f) shouldBe true
            part.style.interpolationDuration shouldBe 0
        }
    }

    "a failed native step cleans partial artwork and reports to the viewer guard before another build" {
        val packets = mockk<PaperPacketDisplays>()
        val player = mockk<Player>()
        every { player.world } returns mockk<World>()
        val scheduler = TestTaskScheduler()
        val scope = LifecycleTaskScope(scheduler)
        val work = BudgetedTaskQueue(scope, nanoTime = { 0L })
        val scene = ClaimGuideScene(packets, UUID(0, 5), work)
        val point = GuideChunk(0, 0)
        val shapes = mapOf<GuideKey, GuideShape>(point to GuideShape.Jewel(point, GuideWall(true, point), 0.0, false))
        val first = mockk<PacketTextDisplay>(relaxed = true)
        val fault = IllegalStateException("failed to attach the next layer")
        every { packets.spawnText(any(), any()) } returns first andThenThrows fault
        scene.refresh(player, shapes, 72.0, true, true, 1)
        scheduler.tick()
        verify(exactly = 1) { first.remove() }
        shouldThrow<IllegalStateException> { scene.refresh(player, shapes, 72.0, true, true, 5) }.cause shouldBe fault
        verify(exactly = 2) { packets.spawnText(any(), any()) }
        scene.close()
        work.close()
        scope.close()
    }

    "a jewel is personal, changes pose without respawn and is retired on removal" {
        val world = mockk<World>()
        val owner = UUID(7, 3)
        val player = mockk<Player>()
        every { player.world } returns world
        val packets = mockk<PaperPacketDisplays>(relaxed = true)
        val parts = mutableListOf<PacketTextDisplay>()
        every { packets.spawnText(any(), any()) } answers {
            val at = firstArg<Location>()
            val text = mockk<PacketTextDisplay>(relaxed = true)
            every { text.isValid } returns true
            every { text.location } returns at
            parts += text
            text
        }
        val anchor = GuideChunk(0, 0)
        val jewel = GuideShape.Jewel(anchor, GuideWall(false, anchor), anchor.jewelYaw(GuideChunk(-1, -1)), true)
        val scheduler = TestTaskScheduler()
        val scope = LifecycleTaskScope(scheduler)
        val work = BudgetedTaskQueue(scope, nanoTime = { 0L })
        val scene = ClaimGuideScene(packets, owner, work)
        scene.refresh(player, mapOf(anchor to jewel), 72.0, true, true, 1)
        parts.size shouldBe 0
        scheduler.tick()
        scene.move(73.0, true, true, 2)
        scene.move(73.0, true, true, 20)
        scene.move(73.0, true, true, 40)
        scene.refresh(player, emptyMap(), 73.0, true, true, 41)
        scene.refresh(player, mapOf(anchor to jewel), 73.0, true, true, 42)
        scene.close()
        scheduler.tick()
        work.close()
        scope.close()
        parts.size shouldBe 11
        for ((index, part) in parts.withIndex()) {
            verify(exactly = 1) { part.isVisibleByDefault = false }
            verify(exactly = 1) { part.showTo(owner) }
            verify(exactly = if (index < 5) 3 else 1) { part.transformation = any() }
            verify(exactly = 1) { part.teleport(any()) }
            verify(exactly = 1) { part.remove() }
        }
    }
})
