package ru.arc.hooks

import com.Zrips.CMI.Modules.Animations.AnimationManager
import com.Zrips.CMI.events.CMIPlayerSitEvent
import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.shouldBe
import io.mockk.every
import io.mockk.mockk
import io.mockk.verify
import org.bukkit.Location
import org.bukkit.Material
import org.bukkit.World
import org.bukkit.WorldBorder
import org.bukkit.attribute.Attribute
import org.bukkit.block.Block
import org.bukkit.block.BlockFace
import org.bukkit.block.data.Bisected
import org.bukkit.block.data.type.Stairs
import org.bukkit.entity.ArmorStand
import org.bukkit.entity.Player
import org.bukkit.event.entity.EntityDismountEvent
import org.bukkit.event.entity.EntityMountEvent
import org.bukkit.event.player.PlayerTeleportEvent
import org.bukkit.event.player.PlayerTeleportEvent.TeleportCause
import org.bukkit.util.BoundingBox
import org.bukkit.util.VoxelShape
import ru.arc.paper.testing.MockBukkitTestRuntime
import java.util.UUID

class CmiStairExitListenerTest : FunSpec({
    test("one native exit lands in front at floor height and keeps the player's view") {
        withStair {
            sit()
            dismount()
            verify(exactly = 1) { manager.removePlayerFromChair(player, false, false, false) }
            teleport().to shouldBe Location(world, 0.5, 64.0, 1.5, 34f, -9f)
            teleport().to shouldBe native
        }
    }

    test("rechecks the floor and standing headroom at dismount, including a half slab and a wall") {
        withStair {
            sit()
            set(0, 64, 1, Material.STONE_SLAB, 0.5)
            set(0, 66, 0, Material.STONE)
            dismount()
            teleport().to.y shouldBe 64.5
            sit()
            set(0, 66, 1, Material.STONE)
            set(1, 64, 0, Material.STONE)
            dismount()
            teleport().to shouldBe Location(world, -0.5, 64.0, 0.5, 34f, -9f)
        }
    }

    test("rejects a hole, a burning floor and an obstructed side before using the stair top") {
        withStair {
            set(0, 63, 1, Material.AIR)
            set(-1, 63, 0, Material.MAGMA_BLOCK)
            set(1, 65, 0, Material.STONE)
            sit()
            dismount()
            teleport().to shouldBe Location(world, 0.5, 65.0, 0.5, 34f, -9f)
            set(0, 66, 0, Material.STONE)
            sit()
            dismount()
            teleport().to shouldBe Location(world, 0.5, 64.0, 2.5, 34f, -9f)
            set(0, 63, 2, Material.AIR)
            sit(cancelled = true)
        }
    }

    test("a cancelled, redirected or unrelated teleport is never replaced, even on the same tick") {
        withStair {
            sit()
            dismount()
            teleport(cancelled = true).to shouldBe native
            teleport().to shouldBe native
            sit()
            dismount()
            teleport(TeleportCause.COMMAND).to shouldBe native
            teleport().to shouldBe native
            sit()
            dismount()
            val elsewhere = native.clone().add(0.1, 0.0, 0.0)
            teleport(to = elsewhere).to shouldBe elsewhere
            teleport().to shouldBe native
        }
    }

    test("ignores arbitrary CMI sit locations, other carriers and an already released chair") {
        withStair {
            every { chair.chairLoc } returns entry
            sit()
            dismount()
            every { chair.chairLoc } returns origin
            sit()
            listener.onMount(EntityMountEvent(player, mockk<ArmorStand>()))
            dismount()
            sit()
            every { manager.getChair(player) } returns null
            dismount()
            verify(exactly = 0) { manager.removePlayerFromChair(player, any(), any(), any()) }
            teleport().to shouldBe native
        }
    }
})

private fun withStair(run: StairFixture.() -> Unit) {
    MockBukkitTestRuntime.open().use { StairFixture().run() }
}

private class StairFixture {
    val world = mockk<World>()
    val player = mockk<Player>()
    val manager = mockk<AnimationManager>(relaxUnitFun = true)
    val chair = mockk<AnimationManager.Chair>()
    val listener = CmiStairExitListener({ manager })
    val origin = Location(world, 0.0, 64.0, 0.0)
    val entry = Location(world, 0.5, 64.0, 2.5)
    val native = Location(world, 0.5, 64.575, 0.75, 34f, -9f)
    private val stand = mockk<ArmorStand>()
    private val blocks = mutableMapOf<Triple<Int, Int, Int>, Block>()
    private val air = block(Material.AIR, 0.0)

    init {
        every { player.uniqueId } returns UUID.randomUUID()
        every { player.world } returns world
        every { player.location } answers { entry.clone() }
        every { player.hasMetadata("NPC") } returns false
        every { player.getAttribute(Attribute.SCALE) } returns null
        every { player.isChunkSent(any<Long>()) } returns true
        every { player.isOnline } returns true
        every { player.isDead } returns false
        val border = mockk<WorldBorder>()
        every { border.isInside(any<Location>()) } returns true
        every { world.worldBorder } returns border
        every { world.uid } returns UUID.randomUUID()
        every { world.minHeight } returns -64
        every { world.maxHeight } returns 320
        every { world.isChunkLoaded(any<Int>(), any()) } returns true
        every { world.getBlockAt(any<Int>(), any(), any()) } answers {
            blocks[Triple(firstArg<Int>(), secondArg<Int>(), thirdArg<Int>())] ?: air
        }
        every { world.getBlockAt(any<Location>()) } answers {
            val at = firstArg<Location>()
            world.getBlockAt(at.blockX, at.blockY, at.blockZ)
        }
        every { chair.chairLoc } returns origin
        every { chair.ent } returns stand
        every { manager.getChair(player) } returns stand
        every { stand.world } returns world
        every { stand.location } answers { Location(world, 0.5, 62.6, 0.75) }
        every { stand.boundingBox } returns BoundingBox(0.25, 62.6, 0.5, 0.75, native.y, 1.0)
        val stairs = mockk<Stairs>()
        every { stairs.facing } returns BlockFace.NORTH
        every { stairs.half } returns Bisected.Half.BOTTOM
        val base = set(0, 64, 0, Material.OAK_STAIRS)
        every { base.blockData } returns stairs
        for ((x, z) in listOf(0 to 1, 0 to 2, -1 to 0, 1 to 0)) set(x, 63, z, Material.STONE)
    }

    private fun block(type: Material, height: Double): Block {
        val shape = mockk<VoxelShape>()
        every { shape.boundingBoxes } returns if (height == 0.0) emptyList() else
            listOf(BoundingBox(0.0, 0.0, 0.0, 1.0, height, 1.0))
        val block = mockk<Block>()
        every { block.collisionShape } returns shape
        every { block.type } returns type
        every { block.isLiquid } returns false
        return block
    }

    fun set(x: Int, y: Int, z: Int, type: Material, height: Double = if (type == Material.AIR) 0.0 else 1.0): Block {
        val block = block(type, height)
        every { block.world } returns world
        every { block.x } returns x
        every { block.y } returns y
        every { block.z } returns z
        every { block.location } answers { Location(world, x.toDouble(), y.toDouble(), z.toDouble()) }
        blocks[Triple(x, y, z)] = block
        return block
    }

    fun sit(cancelled: Boolean = false) {
        val event = mockk<CMIPlayerSitEvent>(relaxUnitFun = true)
        every { event.player } returns player
        every { event.chair } returns chair
        listener.onSit(event)
        verify(exactly = if (cancelled) 1 else 0) { event.isCancelled = true }
        if (!cancelled) listener.onMount(EntityMountEvent(player, stand))
    }

    fun dismount() = listener.onDismount(EntityDismountEvent(player, stand))

    fun teleport(cause: TeleportCause = TeleportCause.DISMOUNT, to: Location = native, cancelled: Boolean = false) =
        PlayerTeleportEvent(player, entry, to.clone(), cause).also {
            it.isCancelled = cancelled
            listener.onTeleport(it)
        }
}
