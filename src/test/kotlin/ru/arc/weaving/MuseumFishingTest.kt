@file:Suppress("INVISIBLE_MEMBER", "INVISIBLE_REFERENCE") // Drive Core's capture without a client connection.

package ru.arc.weaving

import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.shouldBe
import io.mockk.every
import io.mockk.mockk
import io.mockk.slot
import io.mockk.verify
import io.papermc.paper.event.player.PrePlayerAttackEntityEvent
import net.kyori.adventure.text.Component
import org.bukkit.Chunk
import org.bukkit.GameMode
import org.bukkit.Location
import org.bukkit.Material
import org.bukkit.World
import org.bukkit.attribute.Attribute
import org.bukkit.block.Block
import org.bukkit.block.BlockFace
import org.bukkit.command.PluginCommand
import org.bukkit.entity.Interaction
import org.bukkit.entity.Player
import org.bukkit.event.Listener
import org.bukkit.event.block.Action
import org.bukkit.event.block.BlockBreakEvent
import org.bukkit.event.player.PlayerInteractEntityEvent
import org.bukkit.event.player.PlayerInteractEvent
import org.bukkit.event.player.PlayerTeleportEvent.TeleportCause
import org.bukkit.inventory.EquipmentSlot
import org.bukkit.plugin.Plugin
import org.bukkit.util.RayTraceResult
import org.bukkit.util.Vector
import ru.arc.core.Tasks
import ru.arc.core.TestTaskScheduler
import ru.arc.paper.display.PacketDisplayCaptureParticipant
import ru.arc.paper.display.PacketDisplayViewer
import ru.arc.paper.display.PaperPacketDisplays
import ru.arc.paper.scene.PaperSpatialControls
import ru.arc.paper.testing.MockBukkitTestRuntime
import java.util.UUID
import java.util.concurrent.CompletableFuture
import java.util.function.Consumer

class MuseumFishingTest : FunSpec({
    test("an Adventure visitor gets one request from a rod click, never a trip or an automatic bait change") {
        withFishing {
            click(0, EquipmentSlot.OFF_HAND)
            click(0, cancelled = true)
            hit(0)
            requests shouldBe 0
            click(0)
            click(0)
            requests shouldBe 1
            stand.canReceiveRod(player) shouldBe true
            eye.z -= 3
            stand.canReceiveRod(player) shouldBe false
            eye.z += 3
            every { player.hasPermission("arcfishing.use") } returns false
            stand.canReceiveRod(player) shouldBe false
            verify(exactly = 0) { player.performCommand(any()) }
            noTravel()
        }
    }

    test("the carp opens the real atlas as the player without giving or moving anything") {
        withFishing {
            click(1)
            verify(exactly = 1) { player.performCommand("arcfishing:arcfishing") }
            requests shouldBe 0
            noTravel()
        }
    }

    test("a plain bucket click and a crouching attack only explain the gesture") {
        withFishing {
            every { player.isSneaking } returns true
            hit(2)
            every { player.isSneaking } returns false
            click(2)
            verify(exactly = 2) { player.sendActionBar(any<Component>()) }
            noTravel()
        }
    }

    test("the explicit bucket gesture faces the open water and respects a cancelled plugin teleport") {
        withFishing {
            every { player.isSneaking } returns true
            every { player.teleport(any<Location>(), TeleportCause.PLUGIN) } returns false
            click(2)
            verify(exactly = 1) { player.teleport(Location(world, 12.5, 68.0, 54.5, -155f, 26f), TeleportCause.PLUGIN) }
            verify(exactly = 0) { player.inventory }
            requests shouldBe 0
        }
    }

    test("the surveyed shore is checked on Paper after one non-generating chunk load") {
        withFishing {
            unloaded()
            click(2)
            noTravel()
            complete()
            verify(exactly = 1) { world.getChunkAtAsync(0, 3, false) }
            verify(exactly = 1) { player.teleport(any<Location>(), TeleportCause.PLUGIN) }
            val inventory = player.inventory
            verify(exactly = 1) { inventory.firstEmpty() }
        }
    }

    test("leaving before the chunk arrives cancels only this visitor's trip") {
        withFishing {
            unloaded()
            click(2)
            stand.leave(player.uniqueId)
            complete()
            noTravel()
        }
    }

    test("walking away without a quit event invalidates a delayed trip") {
        withFishing {
            unloaded()
            click(2)
            eye.z -= 5
            complete()
            noTravel()
        }
    }

    test("a block placed at head height while the destination is loading prevents arrival") {
        withFishing {
            unloaded()
            click(2)
            every { world.getBlockAt(12, 69, 54).isEmpty } returns false
            complete()
            noTravel()
        }
    }

    test("the pond cannot be reached through a wall, after a miss, or when the water freezes") {
        withFishing {
            every { player.isSneaking } returns true
            wall = true
            click(2)
            wall = false
            eye.y += 1.5
            click(2)
            eye.y -= 1.5
            every { world.getBlockAt(15, 63, 48).type } returns Material.ICE
            click(2)
            noTravel()
        }
    }

    test("a broken foundation, a spectator and a disabled fishing plugin cannot grant a rod") {
        withFishing {
            every { player.gameMode } returns GameMode.SPECTATOR
            click(0)
            every { player.gameMode } returns GameMode.ADVENTURE
            val base = world.getBlockAt(-8, 71, -45)
            every { base.type } returns Material.AIR
            click(0)
            every { base.type } returns Material.CHISELED_TUFF_BRICKS
            every { command.plugin.isEnabled } returns false
            click(0)
            requests shouldBe 0
            stand.tick(20)
            stand.canReceiveRod(player) shouldBe false
            parts.forEach { verify { it.remove() } }
        }
    }

    test("the stand protects only its own blocks while a click away from the images does nothing") {
        withFishing {
            val carpet = world.getBlockAt(-8, 72, -45)
            val event = PlayerInteractEvent(player, Action.RIGHT_CLICK_BLOCK, null, carpet, BlockFace.UP, EquipmentSlot.HAND)
            eye.y += 1.5
            stand.use(event)
            event.useInteractedBlock() shouldBe org.bukkit.event.Event.Result.DENY
            BlockBreakEvent(carpet, player).also { stand.protect(it) }.isCancelled shouldBe true
            val garden = world.getBlockAt(-12, 72, -45)
            BlockBreakEvent(garden, player).also { stand.protect(it) }.isCancelled shouldBe false
            requests shouldBe 0
            verify(exactly = 0) { player.performCommand(any()) }
            noTravel()
        }
    }
})

private fun withFishing(test: FishingFixture.() -> Unit) {
    MockBukkitTestRuntime.open().use {
        val clock = TestTaskScheduler()
        Tasks.withScheduler(clock) {
            val fixture = FishingFixture(clock)
            fixture.stand.use {
                fixture.show()
                fixture.test()
            }
        }
    }
}

private class FishingFixture(private val clock: TestTaskScheduler) {
    private val plugin = mockk<Plugin>(relaxed = true)
    private val displays = mockk<PaperPacketDisplays>(relaxed = true)
    private val participant = slot<PacketDisplayCaptureParticipant>()
    private val listener = slot<Listener>()
    private val load = CompletableFuture<Chunk>()
    val world = mockk<World>(relaxed = true)
    val player = mockk<Player>(relaxed = true)
    val command = mockk<PluginCommand>(relaxed = true)
    val parts = mutableListOf<Interaction>()
    val eye = Location(world, -6.57, 72.62, -46.6)
    var wall = false
    var requests = 0
    val stand = MuseumFishing(plugin, lazy { displays }) { requests++ }

    init {
        every { plugin.server.getWorld("rc_origin_spawn") } returns world
        every { plugin.server.getPluginCommand("arcfishing:arcfishing") } returns command
        every { plugin.server.pluginManager.registerEvents(capture(listener), plugin) } returns Unit
        every { command.plugin.name } returns "ArcFishing"
        every { command.plugin.isEnabled } returns true
        every { command.testPermissionSilent(player) } returns true
        every { player.hasPermission("arcfishing.use") } returns true
        every { player.performCommand(any()) } returns true
        every { player.uniqueId } returns UUID.randomUUID()
        every { player.world } returns world
        every { player.isOnline } returns true
        every { player.gameMode } returns GameMode.ADVENTURE
        every { player.isChunkSent(any<Long>()) } returns true
        every { player.eyeLocation } answers { eye.clone() }
        every { player.getAttribute(Attribute.ENTITY_INTERACTION_RANGE) } returns mockk { every { value } returns 3.0 }
        every { player.teleport(any<Location>(), TeleportCause.PLUGIN) } returns true
        every { world.name } returns "rc_origin_spawn"
        every { world.uid } returns UUID.randomUUID()
        every { world.minHeight } returns -64
        every { world.maxHeight } returns 320
        every { world.isChunkLoaded(any<Int>(), any<Int>()) } returns true
        every { world.worldBorder.isInside(any()) } returns true
        every { world.getNearbyPlayers(any<Location>(), 9.0, 3.0, 9.0) } returns listOf(player)
        every { world.rayTraceBlocks(any(), any(), any(), any(), any(), any()) } answers {
            if (wall) RayTraceResult(Vector()) else null
        }
        val blocks = mutableMapOf<Triple<Int, Int, Int>, Block>()
        every { world.getBlockAt(any(), any(), any()) } answers {
            val a = firstArg<Int>()
            val b = secondArg<Int>()
            val c = thirdArg<Int>()
            blocks.getOrPut(Triple(a, b, c)) {
                mockk<Block>(relaxed = true) {
                    every { world } returns this@FishingFixture.world
                    every { x } returns a
                    every { y } returns b
                    every { z } returns c
                    every { type } returns when {
                        b == 71 && a == -8 -> Material.CHISELED_TUFF_BRICKS
                        b == 71 -> Material.DARK_OAK_SLAB
                        b == 72 && c == -45 -> Material.BLUE_CARPET
                        b == 72 && c == -44 -> Material.STRIPPED_DARK_OAK_WOOD
                        b == 67 -> Material.STONE
                        b == 63 -> Material.WATER
                        else -> Material.AIR
                    }
                    every { isEmpty } answers { type == Material.AIR }
                }
            }
        }
        every { world.spawn(any<Location>(), eq(Interaction::class.java), any<Consumer<Interaction>>()) } answers {
            val at = firstArg<Location>()
            val part = mockk<Interaction>(relaxed = true)
            every { part.uniqueId } returns UUID.randomUUID()
            every { part.isValid } returns true
            every { part.location } answers { at.clone() }
            thirdArg<Consumer<Interaction>>().accept(part)
            parts += part
            part
        }
        every { displays.participate(capture<PacketDisplayCaptureParticipant>(participant)) } returns Unit
        every { displays.retireNative(any(), any()) } answers {
            secondArg<Iterator<Unit>>().forEach { }
            CompletableFuture.completedFuture(null)
        }
    }

    fun show() {
        stand.tick(10)
        val viewer = mockk<PacketDisplayViewer>()
        every { viewer.player } returns player
        participant.captured.captureSteps(listOf(viewer)).forEach { }
        parts.map { it.location.x } shouldBe listOf(-6.57, -7.68, -8.60)
    }

    fun click(index: Int, hand: EquipmentSlot = EquipmentSlot.HAND, cancelled: Boolean = false) {
        eye.x = parts[index].location.x
        val event = PlayerInteractEntityEvent(player, parts[index], hand).apply { isCancelled = cancelled }
        (listener.captured as PaperSpatialControls<*, *>).onClick(event)
    }

    fun hit(index: Int) {
        eye.x = parts[index].location.x
        stand.left(PrePlayerAttackEntityEvent(player, parts[index], false))
    }

    fun unloaded() {
        every { player.isSneaking } returns true
        every { world.isChunkLoaded(0, 3) } returns false
        every { world.getChunkAtAsync(0, 3, false) } returns load
    }

    fun complete() {
        every { world.isChunkLoaded(0, 3) } returns true
        load.complete(mockk())
        clock.tick()
    }

    fun noTravel() = verify(exactly = 0) { player.teleport(any<Location>(), TeleportCause.PLUGIN) }
}
