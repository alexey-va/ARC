@file:Suppress("INVISIBLE_MEMBER", "INVISIBLE_REFERENCE") // Drive Core's native capture without a client connection.

package ru.arc.weaving

import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.doubles.plusOrMinus
import io.kotest.matchers.shouldBe
import io.mockk.every
import io.mockk.mockk
import io.mockk.slot
import io.mockk.verify
import io.papermc.paper.event.player.PrePlayerAttackEntityEvent
import org.bukkit.GameMode
import org.bukkit.Location
import org.bukkit.World
import org.bukkit.attribute.Attribute
import org.bukkit.block.Block
import org.bukkit.block.BlockFace
import org.bukkit.entity.Interaction
import org.bukkit.entity.Player
import org.bukkit.event.player.PlayerInteractAtEntityEvent
import org.bukkit.event.player.PlayerInteractEntityEvent
import org.bukkit.event.player.PlayerTeleportEvent
import org.bukkit.inventory.EquipmentSlot
import org.bukkit.util.RayTraceResult
import org.bukkit.util.Vector
import ru.arc.paper.display.PacketDisplayCaptureParticipant
import ru.arc.paper.display.PacketDisplayViewer
import ru.arc.paper.display.PaperPacketDisplays
import ru.arc.paper.scene.PaperSpatialControls
import ru.arc.paper.scene.PaperSpatialSpace
import ru.arc.paper.scene.SceneAudience
import ru.arc.paper.scene.SpatialControlController
import ru.arc.paper.scene.SpatialControlFrame
import ru.arc.paper.scene.SpatialSceneKey
import ru.arc.paper.testing.MockBukkitTestRuntime
import java.util.UUID
import java.util.concurrent.CompletableFuture
import java.util.function.Consumer
import java.util.function.Predicate

class WorkshopControlsTest : FunSpec({
    test("off-hand, visitor, spectator and cancelled clicks on either button cannot consume a part") {
        withWorkshop {
            repeat(3) { show() }
            val part = spawned.single()
            verify(exactly = 1) { displays.refresh() }
            verify { part.isPersistent = false; part.isVisibleByDefault = false; owner.showEntity(plugin, part) }
            verify(exactly = 0) { guest.showEntity(plugin, part) }
            click(part, guest)
            click(part, hand = EquipmentSlot.OFF_HAND)
            paper.callEvent(PlayerInteractEntityEvent(owner, part).apply { isCancelled = true })
            paper.callEvent(PrePlayerAttackEntityEvent(owner, part, true).apply { isCancelled = true })
            paper.callEvent(PrePlayerAttackEntityEvent(guest, part, false))
            every { owner.gameMode } returns GameMode.SPECTATOR
            click(part)
            paper.callEvent(PrePlayerAttackEntityEvent(owner, part, false))
            accepted.size shouldBe 0

            every { owner.gameMode } returns GameMode.CREATIVE
            every { owner.isSneaking } returns true
            paper.callEvent(PrePlayerAttackEntityEvent(owner, part, false))
            accepted.size shouldBe 0
            verify(exactly = 0) { part.remove() }
            paper.callEvent(PlayerInteractAtEntityEvent(owner, part, Vector(), EquipmentSlot.HAND))
            click(part)
            show()
            accepted shouldBe listOf(target)
            spawned.size shouldBe 1
            verify(exactly = 1) { part.remove() }
        }
    }

    test("both clicks on all seven machines share the same target, visibility and single-use guard in either mode") {
        withWorkshop {
            for (mode in listOf(GameMode.SURVIVAL, GameMode.CREATIVE)) {
                every { owner.gameMode } returns mode
                for (type in LoomType.entries) for (left in listOf(false, true)) {
                    val point = checkNotNull(WorkshopMotion(type, 0).target)
                    show(point = point)
                    val part = spawned.last()
                    val before = accepted.size
                    fun hit() = paper.callEvent(PrePlayerAttackEntityEvent(owner, part, false))
                    eye = point.center(base, BlockFace.SOUTH).add(0.0, 0.0, 4.0).setDirection(Vector(0, 0, -1))
                    hit()
                    click(part)
                    eye.z -= 2.0
                    wall = mockk()
                    hit()
                    click(part)
                    wall = null
                    accepted.size shouldBe before
                    if (left) hit() else click(part)
                    accepted.size shouldBe before + 1
                    accepted.last() shouldBe point
                    // The client may deliver a second packet for the same gesture.
                    click(part)
                    hit()
                    accepted.size shouldBe before + 1
                    controls.hide(base)
                }
            }
        }
    }

    test("alternating hits and uses on the shared wheel resolve just the potter's current mark once per stroke") {
        withWorkshop {
            val at = Location(world, 8.5, 100.0, 8.5)
            val key = SpatialSceneKey("origin:pottery")
            val markKey = SpatialSceneKey("pottery:mark:${owner.uniqueId}")
            val carrier = potteryWheelFrame(at)
            val wheel = PotterySession(PotteryStudio.STARTER, 0)
            val audience = SceneAudience.Private(owner.uniqueId)
            val face = BlockFace.SOUTH
            var tick = 6L
            var activations = 0
            var mark: SpatialControlFrame<Location, Int>? = null
            lateinit var inputs: PaperSpatialControls<Location, Int>
            val controller = object : SpatialControlController<Location, Int>() {
                override fun current(player: Player, scene: SpatialSceneKey) = when (scene) {
                    key -> carrier
                    markKey -> mark
                    else -> null
                }

                override fun activate(player: Player, scene: SpatialSceneKey, context: Location, action: Int) {
                    activations++
                    wheel.press(inputs.target(markKey, player) != null, tick)
                }
            }
            every { world.rayTraceBlocks(any(), any(), any(), any(), any(), any()) } returns null
            inputs = PaperSpatialControls(plugin, displays, controller, PaperSpatialSpace()) { tick * 50_000_000L }
            inputs.use {
                inputs.apply(key, carrier)
                captureViews()
                val part = spawned.single()
                fun hit() = inputs.workshopHit(key, PrePlayerAttackEntityEvent(owner, part, false))
                wheel.click(PotteryButton.START, false, tick)
                repeat(PotterySession.STROKES) { step ->
                    tick += 6
                    val point = wheel.design.drawClay(ExhibitFrame(), step, wheel.angle(tick))
                    val frame = potteryMark(at, face, point, audience)
                    mark = frame
                    inputs.apply(markKey, frame)
                    eye = at.potteryPoint(face, 0.0, 1.68, 2.4)
                    eye.direction = frame.controls.single().planes.single().center().toVector().subtract(eye.toVector())
                    inputs.target(markKey, guest) shouldBe null
                    inputs.workshopHit(key, PrePlayerAttackEntityEvent(owner, part, true).apply { isCancelled = true })
                    paper.callEvent(PlayerInteractEntityEvent(owner, part).apply { isCancelled = true })
                    activations shouldBe step
                    if (step % 2 == 0) hit() else click(part)
                    wheel.strokes shouldBe step + 1
                    hit()
                    click(part)
                    activations shouldBe step + 1
                }
                wheel.page shouldBe PotterySession.Page.READY
            }
        }
    }

    test("the approach hint respects the nearest hitbox face and the actual player reach") {
        withWorkshop {
            eye = Location(world, 8.7, 100.77, 12.15)
            target.outOfReach(owner, base, BlockFace.SOUTH) shouldBe false
            eye.z = 12.3
            target.outOfReach(owner, base, BlockFace.SOUTH) shouldBe true
            every { owner.getAttribute(Attribute.ENTITY_INTERACTION_RANGE) } returns mockk { every { value } returns 5.0 }
            target.outOfReach(owner, base, BlockFace.SOUTH) shouldBe false
            target.outOfReach(owner, base, BlockFace.NORTH) shouldBe false
        }
    }

    test("the side face accepts an edge hit in reach and skips only the anchor when tracing past it") {
        withWorkshop {
            show()
            val part = spawned.single()
            eye = Location(world, 12.0, 100.96, 9.20).setDirection(Vector(-1, 0, 0))
            click(part) // Nearest face is 3.10 away.
            eye.x = 10.7
            eye.y = 100.98
            click(part) // Just outside the top.
            eye.y = 100.96
            wall = mockk()
            click(part)
            wall = null
            every { owner.isChunkSent(any<Long>()) } returns false
            click(part)
            accepted.size shouldBe 0
            every { owner.isChunkSent(any<Long>()) } returns true
            click(part)
            accepted shouldBe listOf(target)
        }
    }

    test("a cancelled teleport revokes the carrier and a repeated hint restores it without accepting the stale click") {
        withWorkshop {
            show()
            val old = spawned.single()
            paper.callEvent(PlayerTeleportEvent(owner, eye, eye).apply { isCancelled = true })
            verify(exactly = 1) { old.remove() }
            show()
            spawned.size shouldBe 2
            click(old)
            paper.callEvent(PrePlayerAttackEntityEvent(owner, old, true))
            accepted.size shouldBe 0
            click(spawned.last())
            accepted shouldBe listOf(target)
        }
    }

    test("a finished item keeps a single pickup target across cancelled and nearby teleports") {
        withWorkshop {
            val point = AssemblyBench.pickup
            eye = point.center(base, BlockFace.SOUTH).add(0.0, 0.0, 1.8).setDirection(Vector(0, 0, -1))
            show(point = point)
            for (cancelled in listOf(true, false)) {
                val previous = spawned.last()
                val count = spawned.size
                paper.callEvent(PlayerTeleportEvent(owner, eye, eye.clone().add(1.0, 0.0, 0.0)).apply { isCancelled = cancelled })
                verify(exactly = 1) { previous.remove() }
                repeat(3) { show(point = point) }
                spawned.size shouldBe count + 1
                click(previous)
                accepted.size shouldBe 0
            }
            click(spawned.last())
            click(spawned.last())
            accepted shouldBe listOf(point)
        }
    }

    test("rotation, a new step at the same spot, reentrant replacement, hide and close revoke the old carrier") {
        withWorkshop {
            for ((facing, x, z) in listOf(
                Triple(BlockFace.NORTH, 8.3, 7.99), Triple(BlockFace.WEST, 7.99, 8.7),
                Triple(BlockFace.EAST, 9.01, 8.3), Triple(BlockFace.SOUTH, 8.7, 9.01),
            )) {
                show(facing)
                val part = spawned.last()
                part.location.x shouldBe (x plusOrMinus 1e-6)
                part.location.y shouldBe (100.57 plusOrMinus 1e-6)
                part.location.z shouldBe (z plusOrMinus 1e-6)
                verify { part.interactionHeight = .4f; part.interactionWidth = .4f }
            }
            val old = spawned.last()
            val next = target.copy(step = 1)
            show(point = next)
            click(old)
            accepted.size shouldBe 0
            val current = spawned.last()
            onClick = { show(point = target.copy(step = 2)) }
            eye = Location(world, 8.7, 102.5, 9.01).setDirection(Vector(0, -1, 0))
            click(current)
            accepted shouldBe listOf(next)
            spawned.size shouldBe 6
            val last = spawned.last()
            verify(exactly = 0) { last.remove() }
            controls.hide(base)
            click(last)
            show()
            controls.close()
            click(spawned.last())
            accepted shouldBe listOf(next)
            spawned.forEach { part -> verify(exactly = 1) { part.remove() } }
        }
    }
})

private fun withWorkshop(check: WorkshopFixture.() -> Unit) {
    MockBukkitTestRuntime.open().use { paper ->
        val fixture = WorkshopFixture(paper)
        fixture.controls.use { fixture.check() }
    }
}

private class WorkshopFixture(val paper: MockBukkitTestRuntime) {
    val plugin = paper.createSimplePlugin("WorkshopTest")
    val displays = mockk<PaperPacketDisplays>(relaxed = true)
    private val participant = slot<PacketDisplayCaptureParticipant>()
    val world = mockk<World>()
    val base = mockk<Block>()
    val owner = mockk<Player>(relaxed = true)
    val guest = mockk<Player>(relaxed = true)
    val spawned = mutableListOf<Interaction>()
    val accepted = mutableListOf<WorkshopTarget>()
    val target = WorkshopTarget(.2, .77, .51, .4, 0)
    var eye = Location(world, 8.7, 100.77, 11.0).setDirection(Vector(0, 0, -1))
    var wall: Block? = null
    var onClick: () -> Unit = {}

    init {
        every { world.uid } returns UUID.randomUUID()
        every { world.minHeight } returns -64
        every { world.maxHeight } returns 320
        every { world.isChunkLoaded(any<Int>(), any<Int>()) } returns true
        every { base.world } returns world
        every { base.x } returns 8
        every { base.y } returns 100
        every { base.z } returns 8
        every { world.rayTraceBlocks(any(), any(), any(), any(), any(), any()) } answers {
            val blocks = arg<Predicate<Block>>(5)
            if (blocks.test(base) || wall?.let(blocks::test) == true) RayTraceResult(Vector()) else null
        }
        for (player in listOf(owner, guest)) {
            every { player.uniqueId } returns UUID.randomUUID()
            every { player.world } returns world
            every { player.isOnline } returns true
            every { player.gameMode } returns GameMode.SURVIVAL
            every { player.isChunkSent(any<Long>()) } returns true
            every { player.eyeLocation } answers { eye.clone() }
            every { player.getAttribute(Attribute.ENTITY_INTERACTION_RANGE) } returns mockk { every { value } returns 3.0 }
        }
        every { world.spawn(any<Location>(), eq(Interaction::class.java), any<Consumer<Interaction>>()) } answers {
            val at = firstArg<Location>()
            val part = mockk<Interaction>(relaxed = true)
            every { part.uniqueId } returns UUID.randomUUID()
            every { part.isValid } returns true
            every { part.location } answers { at.clone() }
            thirdArg<Consumer<Interaction>>().accept(part)
            spawned += part
            part
        }
        every { displays.participate(capture<PacketDisplayCaptureParticipant>(participant)) } returns Unit
        every { displays.retireNative(any(), any()) } answers {
            secondArg<Iterator<Unit>>().forEach { }
            CompletableFuture.completedFuture(null)
        }
    }

    val controls = WorkshopControls(plugin, displays) { player, block, part ->
        player shouldBe owner
        block shouldBe base
        accepted += part
        onClick()
    }

    fun show(facing: BlockFace = BlockFace.SOUTH, point: WorkshopTarget = target) {
        controls.show(base, owner.uniqueId, facing, point)
        captureViews()
    }

    fun captureViews() {
        val viewers = listOf(owner, guest).map { p -> mockk<PacketDisplayViewer> { every { player } returns p } }
        participant.captured.captureSteps(viewers).forEach { }
    }

    fun click(part: Interaction, player: Player = owner, hand: EquipmentSlot = EquipmentSlot.HAND) =
        paper.callEvent(PlayerInteractEntityEvent(player, part, hand))
}
