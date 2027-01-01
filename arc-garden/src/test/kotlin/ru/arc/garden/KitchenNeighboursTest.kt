package ru.arc.garden

import dev.lone.itemsadder.api.CustomFurniture
import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.shouldBe
import io.mockk.every
import io.mockk.mockk
import io.mockk.mockkObject
import io.mockk.mockkStatic
import io.mockk.verify
import net.kyori.adventure.text.Component
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer
import org.bukkit.FluidCollisionMode
import org.bukkit.GameMode
import org.bukkit.Location
import org.bukkit.Material
import org.bukkit.World
import org.bukkit.block.Block
import org.bukkit.entity.ItemDisplay
import org.bukkit.entity.Player
import org.bukkit.persistence.PersistentDataType
import org.bukkit.util.RayTraceResult
import org.bukkit.util.Vector
import ru.arc.paper.testing.MockBukkitTestRuntime
import ru.arc.paper.testing.failOnUnsupportedMockBukkitOperation
import java.util.UUID

class KitchenNeighboursTest : FunSpec({
    test("joins stay on the same level within four blocks and cannot cross a wall or a closed corner") {
        val source = GardenPos(-4, 71, -3)
        fun offset(dx: Int, dz: Int) = source.copy(x = source.x + dx, z = source.z + dz)
        kitchenJoin(source, source.copy(y = 72, x = -3)) { true } shouldBe false
        for (x in -4..4) for (z in -4..4) {
            val near = x * x + z * z in 1..16
            kitchenJoin(source, offset(x, z)) { true } shouldBe near
        }
        for (sign in listOf(-1, 1)) {
            kitchenJoin(source, offset(4 * sign, 0)) { it != offset(sign, 0) } shouldBe false
            kitchenJoin(source, offset(-sign, sign)) { false } shouldBe false
            kitchenJoin(source, offset(-sign, sign)) { it == offset(0, sign) } shouldBe true
            kitchenJoin(source, offset(sign, 2 * sign)) { it != offset(sign, sign) } shouldBe false
        }
    }

    test("a linked barrel queries its own receipt only after sight and both claim checks") {
        withNeighbours {
            val barrel = mockk<Block>()
            val cell = Location(world, 15.0, 70.0, 3.0)
            every { barrel.type } returns Material.BARREL
            every { barrel.location } returns cell
            every { world.getBlockAt(15, 70, 3) } returns barrel
            every { BrewBlocks.station(barrel) } returns BrewStation.VAT
            every { BrewBlocks.demo(barrel) } returns false
            every { BrewReceipt.nearby(player, cell) } returns "Квас · Бродильный чан · 40 с"
            inspect() shouldBe true
            hints.single() shouldBe "Квас · Бродильный чан · 40 с"
            every { GardenAccess.allowed(player, match { it.blockX == 15 && it.blockY == 71 }) } returns false
            inspect() shouldBe false
            every { GardenAccess.allowed(player, any()) } returns true
            every { world.rayTraceBlocks(any<Location>(), any(), any(), FluidCollisionMode.NEVER, true) } returns
                RayTraceResult(Vector(14.5, 71.2, 4.5))
            inspect() shouldBe false
            verify(exactly = 1) { BrewReceipt.nearby(player, cell) }
            verify(exactly = 0) { world.getBlockAt(more(15), any<Int>(), any<Int>()) }
        }
    }

    test("an accessible IA station shows the cook's order and only the furniture name for another player") {
        withNeighbours {
            val root = mockk<ItemDisplay>()
            val id = UUID.randomUUID()
            val furniture = mockk<CustomFurniture>()
            every { root.uniqueId } returns id
            every { root.isValid } returns true
            every { root.location } returns Location(world, 13.5, 70.001, 3.5)
            every { root.persistentDataContainer.get(any(), PersistentDataType.STRING) } returns "furniture"
            every { CustomFurniture.byAlreadySpawned(root) } returns furniture
            every { furniture.entity } returns root
            every { furniture.namespacedID } returns KitchenStation.GRILL.furnitureId
            every { world.getNearbyEntities(any<Location>(), any(), any(), any(), any()) } returns listOf(root)
            val meal = KitchenBatch(player.uniqueId, KitchenRecipe.CARP, 1L)
            inspect { if (it == id) meal else null } shouldBe true
            inspect { meal.copy(owner = UUID.randomUUID()) } shouldBe true
            hints shouldBe listOf("Карп с овощами · Готово", "Рядом · Гриль")
            every { furniture.namespacedID } returns "elitecreatures:forest_tent"
            inspect() shouldBe false
        }
    }
})

private fun withNeighbours(check: NeighbourFixture.() -> Unit) = failOnUnsupportedMockBukkitOperation {
    MockBukkitTestRuntime.open().use {
        mockkObject(GardenAccess, BrewBlocks.Companion, BrewReceipt) {
            mockkStatic(CustomFurniture::class) { NeighbourFixture().check() }
        }
    }
}

private class NeighbourFixture {
    val world = mockk<World>()
    val player = mockk<Player>(relaxUnitFun = true)
    val hints = mutableListOf<String>()
    private val source = Location(world, 14.5, 70.001, 3.5)

    init {
        val air = mockk<Block>()
        every { air.type } returns Material.AIR
        every { air.isPassable } returns true
        every { world.name } returns "vanilla"
        every { world.isChunkLoaded(any<Int>(), any()) } answers { firstArg<Int>() == 0 }
        every { world.getBlockAt(any<Int>(), any<Int>(), any<Int>()) } returns air
        every { world.getNearbyEntities(any<Location>(), any(), any(), any(), any()) } returns emptyList()
        every { world.rayTraceBlocks(any<Location>(), any(), any(), FluidCollisionMode.NEVER, true) } returns null
        every { player.isOnline } returns true
        every { player.isDead } returns false
        every { player.uniqueId } returns UUID.randomUUID()
        every { player.world } returns world
        every { player.gameMode } returns GameMode.SURVIVAL
        every { player.location } returns source.clone().add(.0, .0, 2.0)
        every { player.eyeLocation } returns source.clone().add(.0, 1.6, 2.0)
        every { player.sendActionBar(any<Component>()) } answers {
            hints += PlainTextComponentSerializer.plainText().serialize(firstArg<Component>())
        }
        every { GardenAccess.allowed(player, any()) } returns true
    }

    fun inspect(cooking: (UUID) -> KitchenBatch? = { null }) = kitchenNeighbours(player, source, cooking)
}
