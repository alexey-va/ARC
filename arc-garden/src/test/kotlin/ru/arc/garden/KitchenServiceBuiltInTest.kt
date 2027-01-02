package ru.arc.garden

import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.shouldBe
import io.mockk.every
import io.mockk.mockk
import io.mockk.mockkObject
import io.mockk.mockkStatic
import io.mockk.verify
import org.bukkit.FluidCollisionMode
import org.bukkit.GameMode
import org.bukkit.Location
import org.bukkit.Material
import org.bukkit.NamespacedKey
import org.bukkit.attribute.Attribute
import org.bukkit.block.TileState
import org.bukkit.inventory.ItemStack
import org.bukkit.persistence.PersistentDataType
import org.bukkit.util.RayTraceResult
import org.bukkit.util.Vector
import org.mockbukkit.mockbukkit.attribute.AttributesMock
import org.mockbukkit.mockbukkit.world.WorldMock
import ru.arc.paper.display.PacketBlockDisplay
import ru.arc.paper.display.PaperPacketDisplays
import ru.arc.paper.testing.MockBukkitTestRuntime
import ru.arc.paper.testing.failOnUnsupportedMockBukkitOperation
import java.util.UUID

class KitchenServiceBuiltInTest : FunSpec({
    test("one debit, two persistent transfers, one serving, even with a wrong target or a locked inventory") {
        withWorktop {
            val recipe = KitchenRecipe.PIKE_PIE
            val table = place(BrewStation.PREP)
            val pot = place(BrewStation.HOB, x = 5)
            val grill = place(BrewStation.GRILL, x = 6)
            choose(table, recipe, quality = 2)
            kitchen.inventoryReady = { false }
            click(table)
            for (slot in 0..3) owner.inventory.getItem(slot)?.amount shouldBe 2
            kitchen.inventoryReady = { true }
            click(table)
            for (slot in 0..3) owner.inventory.getItem(slot)?.amount shouldBe 1
            val id = KitchenWorktop(table).uniqueId
            val first = requireNotNull(KitchenReceipt.read(owner, id))
            first.quality shouldBe 2
            now += 10_000L
            click(table, 0)
            kitchenTray(owner) shouldBe null
            click(table)
            kitchenTray(owner) shouldBe first
            kitchen.occupied(table) shouldBe false
            KitchenReceipt.has(owner, id) shouldBe false
            owner.gameMode = GameMode.CREATIVE
            click(pot)
            kitchen.occupied(pot) shouldBe false
            owner.gameMode = GameMode.SURVIVAL
            click(grill)
            kitchenTray(owner) shouldBe first
            kitchen.occupied(grill) shouldBe false
            kitchen.close()
            KitchenService(book, null) { now }.use { restored ->
                restored.attach(pot)
                restored.attach(grill)
                fun use(module: BrewModule) {
                    ticks()
                    restored.useBuiltIn(owner, module)
                }
                now += 200_000L
                use(pot)
                kitchenTray(owner) shouldBe null
                val second = requireNotNull(KitchenReceipt.read(owner, KitchenWorktop(pot).uniqueId))
                second shouldBe first.advance(KitchenStation.POT, now)
                use(pot)
                kitchenTray(owner) shouldBe null
                now += 18_000L
                use(pot)
                kitchenTray(owner) shouldBe second
                KitchenReceipt.cooked(owner) shouldBe emptySet()
                use(grill)
                now += 14_000L
                restored.inventoryReady = { false }
                use(grill)
                restored.occupied(grill) shouldBe true
                restored.inventoryReady = { true }
                use(grill)
                owner.inventory.itemInMainHand shouldBe KitchenFood.serve(recipe, 0, 2)
                KitchenReceipt.cooked(owner) shouldBe setOf(recipe.name)
                restored.occupied(grill) shouldBe false
                owner.inventory.heldItemSlot = 7
                use(grill)
                owner.inventory.itemInMainHand.type.isAir shouldBe true
                for (slot in 0..3) owner.inventory.getItem(slot)?.amount shouldBe 1
            }
        }
    }

    test("a single tray exchanges two ready orders without losing either or requiring another station") {
        withWorktop {
            val pot = place(BrewStation.HOB)
            val table = place(BrewStation.PREP, x = 5)
            choose(pot, KitchenRecipe.CANDIED_PINEAPPLE)
            click(pot)
            choose(table, KitchenRecipe.VARENYKY)
            click(table)
            now += 18_000L
            click(pot)
            kitchenTray(owner)?.recipe shouldBe KitchenRecipe.CANDIED_PINEAPPLE
            click(table)
            kitchenTray(owner)?.recipe shouldBe KitchenRecipe.VARENYKY
            kitchen.view(table, now)?.recipe shouldBe KitchenRecipe.CANDIED_PINEAPPLE
            click(pot)
            kitchenTray(owner) shouldBe null
            now += 18_000L
            click(table)
            owner.inventory.itemInMainHand shouldBe KitchenFood.serve(KitchenRecipe.CANDIED_PINEAPPLE)
            click(pot, 7)
            kitchen.occupied(pot) shouldBe true
            owner.inventory.setItem(7, ItemStack(Material.BOWL))
            click(pot, 7)
            owner.inventory.itemInMainHand shouldBe KitchenFood.serve(KitchenRecipe.VARENYKY)
            KitchenReceipt.cooked(owner).size shouldBe 2
        }
    }

    test("trial transfers cannot give actual portions or replace the Survival tray") {
        withWorktop {
            val table = place(BrewStation.PREP)
            val grill = place(BrewStation.GRILL, x = 5)
            choose(table, KitchenRecipe.VARENYKY)
            click(table)
            now += 10_000L
            click(table)
            val paid = requireNotNull(kitchenTray(owner))
            owner.gameMode = GameMode.CREATIVE
            choose(table, KitchenRecipe.PIZZA)
            click(table)
            now += 10_000L
            click(table)
            click(grill)
            kitchen.occupied(grill) shouldBe true
            now += 14_000L
            click(grill)
            kitchen.occupied(grill) shouldBe false
            owner.inventory.itemInMainHand.type.isAir shouldBe true
            for (slot in 0..2) owner.inventory.getItem(slot)?.amount shouldBe 2
            owner.gameMode = GameMode.SURVIVAL
            kitchenTray(owner) shouldBe paid
            KitchenReceipt.cooked(owner) shouldBe emptySet()
        }
    }

    test("real gestures can miss, stir and then complete both private cues on the same paid portion") {
        withWorktop(interactive = true) {
            val module = place(BrewStation.PREP)
            choose(module, KitchenRecipe.FRUIT)
            click(module)
            val id = UUID.fromString(tags().get(identity, string))
            fun receipt() = requireNotNull(KitchenReceipt.read(owner, id))
            now += 1_100L
            kitchen.tick()
            aim(module, KitchenBeat.FIRST)
            wall = true
            click(module)
            receipt().hits shouldBe 0
            wall = false
            click(module)
            receipt().hits shouldBe 1
            now += 2_900L
            kitchen.tick()
            // Still looking at the first side counts as a normal stir, not as the second hit.
            click(module)
            receipt().stirred shouldBe true
            receipt().hits shouldBe 1
            aim(module, KitchenBeat.SECOND)
            click(module)
            val earned = receipt()
            earned.mastered shouldBe true
            verify(exactly = 6) { displays.spawnBlock(any(), any()) }
            now += 3_500L
            click(module)
            owner.inventory.itemInMainHand shouldBe earned.dish()
            kitchen.occupied(module) shouldBe false
        }
    }

    test("a built-in counter uses the regular recipe, debits once and restores the cook's order after unload") {
        withWorktop {
            val recipe = KitchenRecipe.FRUIT
            val module = place(BrewStation.PREP)
            click(module)
            verify { book.kitchen(owner, KitchenStation.TABLE, emptyList(), builtIn = true) }
            choose(module, recipe)
            kitchen.view(module, 0) shouldBe BrewDishView(recipe.ingredients, recipe, -1.0, null)
            click(module)
            for (slot in 0..2) owner.inventory.getItem(slot)?.amount shouldBe 1
            kitchen.occupied(module) shouldBe true
            val id = UUID.fromString(tags().get(identity, string))
            val paid = requireNotNull(KitchenReceipt.read(owner, id))
            tags().get(meal, string) shouldBe paid.encode()
            kitchen.view(module, paid.start + 1_000)?.target shouldBe -1
            kitchen.view(module, paid.start + 5_000)?.target shouldBe 1
            kitchen.detach(module)
            kitchen.view(module, paid.start + 5_000) shouldBe null
            val restored = reload(BrewStation.PREP)
            kitchen.detach(module)
            kitchen.view(restored, paid.start + 10_000) shouldBe BrewDishView(recipe.ingredients, recipe, 1.0, null)
            kitchen.occupied(restored) shouldBe true
            KitchenWorktop(restored).uniqueId shouldBe id
            kitchen.detach(restored)

            val ready = paid.copy(start = paid.start - 20_000L, stirred = true, hits = 3)
            KitchenWorktop(restored).write(ready) shouldBe true
            KitchenReceipt.save(owner, id, ready)
            val loaded = reload(BrewStation.PREP)
            click(loaded)
            owner.inventory.itemInMainHand shouldBe ready.dish()
            tags().has(meal) shouldBe false
            KitchenReceipt.read(owner, id) shouldBe null
            kitchen.occupied(loaded) shouldBe false
            BrewBlocks.station(block) shouldBe BrewStation.PREP
        }
    }

    test("a trial cooks without debit, persistence or a claim on a replacement at the same spot") {
        withWorktop {
            owner.gameMode = GameMode.CREATIVE
            val old = place(BrewStation.GRILL, demo = true)
            choose(old, KitchenRecipe.EGGPLANT)
            click(old)
            kitchen.occupied(old) shouldBe true
            for (slot in 0..1) owner.inventory.getItem(slot)?.amount shouldBe 2
            tags().has(meal) shouldBe false
            tags().has(identity) shouldBe false
            kitchen.detach(old)
            val fresh = place(BrewStation.GRILL)
            kitchen.occupied(fresh) shouldBe false
            kitchen.view(fresh, System.currentTimeMillis()) shouldBe null
            click(old)
            verify(exactly = 0) { book.kitchen(any(), any(), any(), any()) }
        }
    }

    test("the hob honours a paid bowl order but never a previous installation's receipt or damaged tile") {
        withWorktop {
            val first = place(BrewStation.HOB)
            val root = KitchenWorktop(first)
            val order = KitchenBatch(owner.uniqueId, KitchenRecipe.PERCH_SOUP, 1L)
            root.write(order) shouldBe true
            KitchenReceipt.save(owner, root.uniqueId, order)
            kitchen.detach(first)
            val loaded = reload(BrewStation.HOB)
            click(loaded)
            kitchen.occupied(loaded) shouldBe true
            owner.inventory.setItem(8, ItemStack(Material.BOWL))
            click(loaded)
            owner.inventory.itemInMainHand shouldBe order.dish()
            kitchen.detach(loaded)

            KitchenReceipt.save(owner, root.uniqueId, order)
            owner.inventory.setItem(8, ItemStack(Material.BOWL))
            val replacement = place(BrewStation.HOB)
            click(replacement)
            owner.inventory.itemInMainHand.type shouldBe Material.BOWL
            kitchen.occupied(replacement) shouldBe false
            kitchen.detach(replacement)
            val state = block.state as TileState
            state.persistentDataContainer.set(meal, string, "damaged")
            state.update(false, false) shouldBe true
            val damaged = reload(BrewStation.HOB)
            kitchen.occupied(damaged) shouldBe true
            click(damaged)
            tags().get(meal, string) shouldBe "damaged"
        }
    }
})

private fun withWorktop(interactive: Boolean = false, check: WorktopFixture.() -> Unit) = failOnUnsupportedMockBukkitOperation {
    MockBukkitTestRuntime.open().use { paper ->
        mockkObject(KitchenFood) {
            val fixture = WorktopFixture(paper, interactive)
            fixture.kitchen.use { fixture.check() }
        }
    }
}

private class WorktopFixture(private val paper: MockBukkitTestRuntime, interactive: Boolean) {
    val owner = paper.addPlayer("Chef")
    val book = mockk<GardenJournal>(relaxed = true)
    val displays = mockk<PaperPacketDisplays>(relaxed = true)
    var now = 1_800_000_000_000L
    var wall = false
    val kitchen = KitchenService(book, if (interactive) displays else null) { now }
    private val world = object : WorldMock() {
        override fun rayTraceBlocks(
            start: Location, direction: Vector, maxDistance: Double, fluidCollisionMode: FluidCollisionMode,
            ignorePassableBlocks: Boolean,
        ) = if (wall) RayTraceResult(start.toVector()) else null
    }.apply {
        name = "vanilla"
        paper.server.addWorld(this)
    }
    val block = world.getBlockAt(4, 65, 4)
    val meal = NamespacedKey("arcgarden", "meal")
    val identity = NamespacedKey("arcgarden", "meal_root")
    val string = PersistentDataType.STRING

    init {
        GardenAccess.install(paper.createSimplePlugin("WorktopTest"))
        world.loadChunk(0, 0)
        owner.teleport(Location(world, 4.5, 65.0, 6.5))
        owner.gameMode = GameMode.SURVIVAL
        if (interactive) {
            // MockBukkit does not install the vanilla reach attribute on a fresh player.
            val reach = Attribute.BLOCK_INTERACTION_RANGE
            if (owner.getAttribute(reach) == null) mockkStatic(AttributesMock::class) {
                every { AttributesMock.getDefaultValue(reach) } returns 4.5
                owner.registerAttribute(reach)
            }
            requireNotNull(owner.getAttribute(reach)).baseValue = 4.5
        }
        every { displays.spawnBlock(any(), any()) } answers {
            mockk<PacketBlockDisplay>(relaxed = true) { every { isValid } returns true }
        }
    }

    fun tags() = (block.state as TileState).persistentDataContainer
    fun reload(type: BrewStation) = BrewModule(block, type, mutableMapOf()).also(kitchen::attach)

    fun place(type: BrewStation, demo: Boolean = false, x: Int = 4): BrewModule {
        val block = world.getBlockAt(x, 65, 4)
        block.type = Material.AIR
        block.type = Material.BARREL
        val state = block.state as TileState
        state.persistentDataContainer.set(NamespacedKey("arcgarden", "brew_station"), string, type.name)
        if (demo) state.persistentDataContainer.set(NamespacedKey("arcgarden", "brew_demo"), PersistentDataType.BYTE, 1)
        state.update(false, false) shouldBe true
        return BrewModule(block, type, mutableMapOf()).also(kitchen::attach)
    }

    fun ticks() = paper.performTicks(4L)

    fun click(module: BrewModule, slot: Int = 8) {
        paper.performTicks(4L)
        owner.inventory.heldItemSlot = slot
        kitchen.useBuiltIn(owner, module)
    }

    fun aim(module: BrewModule, side: KitchenBeat) {
        val point = KitchenLayout(module.base, requireNotNull(module.type.kitchen), true).target(side)
        owner.teleport(owner.location.setDirection(point.toVector().subtract(owner.eyeLocation.toVector())))
    }

    fun choose(module: BrewModule, recipe: KitchenRecipe, quality: Int = 0) {
        val products = listOf(Material.CARROT, Material.APPLE, Material.POTATO, Material.EGG)
        every { KitchenFood.read(any()) } answers {
            val index = products.indexOf(firstArg<ItemStack>().type)
            recipe.ingredients.getOrNull(index)?.let { KitchenIngredient(it, quality = if (index == 1) quality else 0) }
        }
        for (i in recipe.ingredients.indices) {
            owner.inventory.setItem(i, ItemStack(products[i], 2))
            click(module, i)
        }
    }
}
