@file:Suppress("INVISIBLE_MEMBER", "INVISIBLE_REFERENCE") // Run Core's capture and real native click path offline.

package ru.arc.weaving

import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.shouldBe
import io.mockk.every
import io.mockk.mockk
import io.mockk.slot
import io.mockk.verify
import org.bukkit.GameMode
import org.bukkit.Location
import org.bukkit.Material
import org.bukkit.World
import org.bukkit.attribute.Attribute
import org.bukkit.block.Block
import org.bukkit.entity.Interaction
import org.bukkit.entity.Player
import org.bukkit.event.Listener
import org.bukkit.event.player.PlayerInteractEntityEvent
import org.bukkit.inventory.EquipmentSlot
import org.bukkit.plugin.Plugin
import ru.arc.helpcenter.HelpCenterPage
import ru.arc.paper.display.PacketDisplayCaptureParticipant
import ru.arc.paper.display.PacketDisplayViewer
import ru.arc.paper.display.PaperPacketDisplays
import ru.arc.paper.scene.PaperSpatialControls
import ru.arc.paper.testing.MockBukkitTestRuntime
import java.util.UUID
import java.util.concurrent.CompletableFuture
import java.util.function.Consumer

class MuseumShelvesTest : FunSpec({
    // Positions of the SICON artwork in museum.json, independent of the Interaction bounds.
    listOf(
        Artwork(-13.48, 72.33, -59.48, HelpCenterPage.BACKPACKS),
        Artwork(-12.50, 72.42, -59.48, HelpCenterPage.BACKPACKS),
        Artwork(-11.52, 72.34, -59.48, HelpCenterPage.BACKPACKS),
        Artwork(-20.44, 73.36, -52.50, HelpCenterPage.BUILD_BOOKS),
        Artwork(-20.44, 73.36, -51.50, HelpCenterPage.BUILD_BOOKS),
        Artwork(-16.50, 73.53, -59.45, HelpCenterPage.DISKS),
        Artwork(-9.57, 72.22, -59.45, HelpCenterPage.DRAWERS),
        Artwork(-7.43, 72.22, -59.45, HelpCenterPage.DRAWERS),
    ).forEach { art ->
        test("Adventure visitor sees ${art.page} once from the icon at ${art.x}, ${art.z}") {
            withShelves {
                aim(art.x, art.y, art.z)
                val part = parts.single { it.location.x == art.x && it.location.z == art.z }
                click(part, EquipmentSlot.OFF_HAND)
                click(part, cancelled = true)
                opened shouldBe emptyList()
                click(part)
                click(part)
                opened shouldBe listOf(player to art.page)
                verify(exactly = 0) { player.performCommand(any()) }
            }
        }
    }

    test("storage, drawer, lecterns and command labels stay outside the clickable artwork") {
        withShelves {
            for ((x, y, z) in listOf(
                Triple(-18.5, 73.53, -59.45), Triple(-17.5, 73.53, -59.45), Triple(-8.5, 72.22, -59.45),
                Triple(-20.44, 72.80, -52.50), Triple(-20.44, 72.80, -51.50),
                Triple(-12.50, 71.64, -58.96), Triple(-17.50, 72.64, -58.96), Triple(-19.96, 72.34, -52.0),
            )) {
                aim(x, y, z)
                click(parts.first())
            }
            val foreign = mockk<Interaction> { every { uniqueId } returns UUID.randomUUID() }
            click(foreign).isCancelled shouldBe false
            opened shouldBe emptyList()
        }
    }

    test("a removed lectern immediately revokes the book and leaves the other seven active") {
        withShelves {
            val book = parts.single { it.location.z == -52.50 }
            every { world.getBlockAt(-21, 72, -53).type } returns Material.AIR
            aim(-20.44, 73.36, -52.50)
            click(book)
            opened shouldBe emptyList()
            capture(20)
            verify { book.remove() }
            parts.filterNot { it === book }.forEach { other -> verify(exactly = 0) { other.remove() } }
        }
    }

    test("spectators, NPCs and players without player help permission cannot open a chapter") {
        withShelves {
            aim(-13.48, 72.33, -59.48)
            every { player.gameMode } returns GameMode.SPECTATOR
            click(parts.first())
            every { player.gameMode } returns GameMode.ADVENTURE
            every { player.hasMetadata("NPC") } returns true
            click(parts.first())
            every { player.hasMetadata("NPC") } returns false
            every { player.hasPermission("arc.help.ui.use") } returns false
            click(parts.first())
            opened shouldBe emptyList()
        }
    }

    test("unloaded or emptied display areas retire the targets without reading unloaded blocks") {
        withShelves {
            every { world.isChunkLoaded(-2, -4) } returns false
            every { world.getBlockAt(-21, 73, -53) } throws AssertionError("read book in unloaded chunk")
            capture(20)
            parts.filter { it.location.x < -16 }.forEach { part -> verify { part.remove() } }
            every { world.getNearbyPlayers(any<Location>(), 11.0, 4.0, 9.0) } returns emptyList()
            shelves.tick(30)
            parts.forEach { part -> verify { part.remove() } }
        }
    }
})

private data class Artwork(val x: Double, val y: Double, val z: Double, val page: HelpCenterPage)

private fun withShelves(test: ShelfFixture.() -> Unit) {
    MockBukkitTestRuntime.open().use {
        val fixture = ShelfFixture()
        fixture.shelves.use {
            fixture.capture(10)
            fixture.parts.size shouldBe 8
            fixture.test()
        }
    }
}

private class ShelfFixture {
    private val plugin = mockk<Plugin>(relaxed = true)
    private val displays = mockk<PaperPacketDisplays>(relaxed = true)
    private val participant = slot<PacketDisplayCaptureParticipant>()
    private val listener = slot<Listener>()
    val world = mockk<World>(relaxed = true)
    val player = mockk<Player>(relaxed = true)
    val parts = mutableListOf<Interaction>()
    val opened = mutableListOf<Pair<Player, HelpCenterPage>>()
    val shelves = MuseumShelves(plugin, lazy { displays }) { who, page -> opened.add(who to page) }

    init {
        every { plugin.server.getWorld("rc_origin_spawn") } returns world
        every { plugin.server.pluginManager.registerEvents(capture(listener), plugin) } returns Unit
        every { player.uniqueId } returns UUID.randomUUID()
        every { player.world } returns world
        every { player.isOnline } returns true
        every { player.gameMode } returns GameMode.ADVENTURE
        every { player.hasPermission("arc.help.ui.use") } returns true
        every { player.isChunkSent(any<Long>()) } returns true
        every { player.getAttribute(Attribute.ENTITY_INTERACTION_RANGE) } returns mockk { every { value } returns 3.0 }
        every { world.uid } returns UUID.randomUUID()
        every { world.minHeight } returns -64
        every { world.maxHeight } returns 320
        every { world.isChunkLoaded(any<Int>(), any<Int>()) } returns true
        every { world.getNearbyPlayers(any<Location>(), 11.0, 4.0, 9.0) } returns listOf(player)
        every { world.rayTraceBlocks(any(), any(), any(), any(), any(), any()) } returns null
        val blocks = mutableMapOf<Triple<Int, Int, Int>, Block>()
        fun column(x: Int, z: Int, start: Int, vararg materials: Material) {
            materials.forEachIndexed { index, material ->
                blocks[Triple(x, start + index, z)] = mockk { every { type } returns material }
            }
        }
        for (z in -53..-52)
            column(-21, z, 71, Material.STRIPPED_JUNGLE_LOG, Material.LECTERN, Material.LIGHT)
        for (x in -14..-12) {
            val base = if (x == -13) Material.CHISELED_TUFF_BRICKS else Material.DARK_OAK_SLAB
            column(x, -60, 71, base, Material.CYAN_CARPET)
        }
        for (x in listOf(-10, -8)) column(x, -60, 71, Material.DARK_OAK_SLAB, Material.ORANGE_CARPET)
        column(-17, -60, 72, Material.DARK_OAK_SLAB, Material.PURPLE_CARPET)
        for (x in listOf(-17, -14, -13, -12, -10, -8))
            column(x, -61, if (x == -17) 73 else 72, Material.STRIPPED_DARK_OAK_WOOD)
        every { world.getBlockAt(any(), any(), any()) } answers {
            blocks.getValue(Triple(firstArg(), secondArg(), thirdArg()))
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

    fun capture(tick: Int) {
        shelves.tick(tick)
        val viewer = mockk<PacketDisplayViewer>()
        every { viewer.player } returns player
        participant.captured.captureSteps(listOf(viewer)).forEach { }
    }

    fun aim(x: Double, y: Double, z: Double) {
        val eye = if (x < -19) Location(world, x + 2.0, 72.62, z) else Location(world, x, 72.62, z + 2.0)
        eye.direction = Location(world, x, y, z).toVector().subtract(eye.toVector())
        every { player.eyeLocation } answers { eye.clone() }
    }

    fun click(part: Interaction, hand: EquipmentSlot = EquipmentSlot.HAND, cancelled: Boolean = false) =
        PlayerInteractEntityEvent(player, part, hand).also { event ->
            event.isCancelled = cancelled
            (listener.captured as PaperSpatialControls<*, *>).onClick(event)
        }
}
