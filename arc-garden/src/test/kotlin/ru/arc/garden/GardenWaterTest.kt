package ru.arc.garden

import dev.lone.itemsadder.api.CustomStack
import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldContain
import io.mockk.every
import io.mockk.mockk
import io.mockk.mockkStatic
import io.mockk.verify
import net.kyori.adventure.text.Component
import net.kyori.adventure.text.format.TextDecoration
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer
import org.bukkit.FluidCollisionMode
import org.bukkit.GameMode
import org.bukkit.Location
import org.bukkit.Material
import org.bukkit.NamespacedKey
import org.bukkit.World
import org.bukkit.block.Block
import org.bukkit.block.BlockFace
import org.bukkit.block.data.Waterlogged
import org.bukkit.entity.Player
import org.bukkit.inventory.EquipmentSlot
import org.bukkit.inventory.ItemStack
import org.bukkit.persistence.PersistentDataType
import org.bukkit.util.RayTraceResult
import org.bukkit.util.Vector
import ru.arc.config.Config
import ru.arc.core.LifecycleTaskScope
import ru.arc.core.TaskScheduler
import ru.arc.paper.display.PacketItemDisplay
import ru.arc.paper.display.PacketTextDisplay
import ru.arc.paper.display.PaperPacketDisplays
import ru.arc.paper.testing.MockBukkitTestRuntime
import ru.arc.paper.testing.failOnUnsupportedMockBukkitOperation
import ru.arc.text.ConfigLocaleCatalog
import ru.arc.text.LocalizedMiniMessage
import java.nio.file.Path

class GardenWaterTest : FunSpec({
    test("only the integer saved in the legacy custom data compound carries water") {
        val can = GardenWaterCan.COPPER
        fun patch(value: String) = """{"minecraft:custom_data":{CustomCrops:{water:$value},itemsadder:{id:"watering_can_1"}}}"""
        can.legacyWater(patch("2")) shouldBe 2
        can.legacyWater(patch("0")) shouldBe 0
        can.legacyWater(patch("4")) shouldBe null
        can.legacyWater(patch("-1")) shouldBe null
        can.legacyWater(patch("\"3\"")) shouldBe null
        can.legacyWater("""{"minecraft:custom_data":{CustomCrops:4}}""") shouldBe null
        can.legacyWater("""{"minecraft:custom_data":{CustomCrops:{water:1}},"minecraft:lore":["",{text:"Полив"}]}""") shouldBe 1
        can.legacyWater("""{"minecraft:custom_name":"CustomCrops.water=3"}""") shouldBe 0
        can.legacyWater("""{"minecraft:custom_data":{itemsadder:{water:3}}}""") shouldBe 0
    }

    test("watering starts at the clicked bed and follows the eight aim sectors") {
        val directions = listOf(0 to -1, 1 to 0, 1 to 0, 0 to 1, 0 to 1, -1 to 0, -1 to 0, 0 to -1)
        val secondColumn = listOf(1 to 0, 0 to -1, 0 to 1, 1 to 0, -1 to 0, 0 to 1, 0 to -1, -1 to 0)
        fun GardenWaterCan.area(yaw: Float) = buildSet {
            add(0 to 0)
            neighbours(yaw) { x, z -> add(x to z) }
        }
        GardenWaterCan.entries.map { it.capacity } shouldBe listOf(3, 4, 5, 3)
        directions.forEachIndexed { index, (x, z) ->
            val yaw = -180f + index * 45f
            val (dx, dz) = secondColumn[index]
            GardenWaterCan.COPPER.area(yaw) shouldBe setOf(0 to 0)
            GardenWaterCan.STEEL.area(yaw) shouldBe setOf(0 to 0, x to z, 2 * x to 2 * z)
            GardenWaterCan.GOLD.area(yaw) shouldBe setOf(0 to 0, x to z, dx to dz, x + dx to z + dz)
            GardenWaterCan.IRIDIUM.area(yaw) shouldBe setOf(0 to 0, x to z, dx to dz, -dx to -dz,
                x + dx to z + dz, x - dx to z - dz)
        }
    }

    test("the returned bucket is in the used hand and only an accepted Survival fill consumes it") {
        withWater {
            val hand = EquipmentSlot.OFF_HAND
            val bed = GardenBed(3)
            var allowed = false
            val water = watering { actor, target, amount ->
                actor shouldBe player
                target shouldBe at
                amount shouldBe 3
                if (allowed) bed.water = (bed.water + amount).coerceAtMost(5)
                allowed
            }
            player.inventory.setItemInMainHand(ItemStack(Material.STICK))
            player.inventory.setItem(hand, ItemStack(Material.WATER_BUCKET))
            water.bed(player, at, bed, null, hand) shouldBe true
            player.inventory.getItem(hand).type shouldBe Material.WATER_BUCKET
            bed.water shouldBe 3
            allowed = true
            water.bed(player, at, bed, null, hand) shouldBe true
            bed.water shouldBe 5
            player.inventory.getItem(hand).type shouldBe Material.BUCKET
            player.inventory.itemInMainHand.type shouldBe Material.STICK
            player.inventory.setItem(hand, ItemStack(Material.WATER_BUCKET))
            water.bed(player, at, bed, null, hand) shouldBe true
            player.inventory.getItem(hand).type shouldBe Material.WATER_BUCKET
            hint() shouldContain "полностью полита"
            player.gameMode = GameMode.CREATIVE
            bed.water = 0
            water.bed(player, at, bed, null, hand) shouldBe true
            bed.water shouldBe 3
            player.inventory.getItem(hand).type shouldBe Material.WATER_BUCKET
        }
    }

    test("refill accepts water and waterlogged blocks, stops at capacity and preserves identity") {
        withWater {
            val can = GardenWaterCan.COPPER
            val source = mockk<Block>()
            val sourceWorld = mockk<World>(relaxed = true)
            val user = object : Player by player {
                override fun getWorld() = sourceWorld
                override fun sendActionBar(message: Component) = this@withWater.player.sendActionBar(message)
            }
            every { sourceWorld.rayTraceBlocks(any(), any(), 5.0, FluidCollisionMode.ALWAYS) } returns
                RayTraceResult(Vector(2.0, 65.0, 1.0), source, BlockFace.UP)
            every { source.type } returns Material.OAK_SLAB
            val slab = mockk<Waterlogged>()
            every { source.blockData } returns slab
            every { slab.isWaterlogged } returns false
            val id = NamespacedKey("itemsadder", "fixture")
            val start = ItemStack(Material.GOLDEN_HORSE_ARMOR)
            start.editMeta { it.persistentDataContainer.set(id, PersistentDataType.STRING, can.id) }
            player.inventory.setItemInMainHand(can.update(start, 0, messages))
            val water = watering { _, _, _ -> error("refill must not water a bed") }
            fun refill() = water.refill(user, "customcrops:${can.id}", EquipmentSlot.HAND)
            refill() shouldBe false
            every { slab.isWaterlogged } returns true
            refill() shouldBe true
            can.read(player.inventory.itemInMainHand) shouldBe 1
            every { source.type } returns Material.WATER
            repeat(3) { refill() shouldBe true }
            val result = player.inventory.itemInMainHand
            can.read(result) shouldBe 3
            result.itemMeta.persistentDataContainer.get(id, PersistentDataType.STRING) shouldBe can.id
            val lore = checkNotNull(result.itemMeta.lore())
            lore.size shouldBe 5
            lore.all { it.decoration(TextDecoration.ITALIC) == TextDecoration.State.FALSE } shouldBe true
            plain(lore[1]) shouldBe "Полив 1×1"
            plain(lore[2]) shouldBe "\uB002\uB001\uB003\uB001\uB003\uB001\uB003\uB001\uB005"
            plain(lore[4]) shouldContain "по воде — наполнить"
            repeat(3) { hint() }
            hint() shouldContain "Лейка полна"
        }
    }

    test("a can spends one charge per authorized footprint in either mode and none on a denied or full origin") {
        withWater {
            val can = GardenWaterCan.IRIDIUM
            val hand = EquipmentSlot.HAND
            val bed = GardenBed()
            val checked = mutableListOf<Location>()
            val accepted = mutableSetOf<Location>()
            var allowOrigin = false
            val water = watering { actor, target, amount ->
                actor shouldBe player
                amount shouldBe 1
                checked.add(target)
                if (!allowOrigin || target.blockX > at.blockX) false else accepted.add(target)
            }
            for (mode in listOf(GameMode.SURVIVAL, GameMode.CREATIVE)) {
                player.gameMode = mode
                hold(can, 1)
                allowOrigin = false
                bed.water = 0
                checked.clear()
                accepted.clear()
                water.bed(player, at, bed, can.id, hand) shouldBe true
                checked shouldBe listOf(at)
                can.read(player.inventory.itemInMainHand) shouldBe 1
                allowOrigin = true
                bed.water = 5
                water.bed(player, at, bed, can.id, hand) shouldBe true
                checked shouldBe listOf(at)
                can.read(player.inventory.itemInMainHand) shouldBe 1
                checked.clear()
                bed.water = 0
                water.bed(player, at, bed, can.id, hand) shouldBe true
                checked.distinct().size shouldBe 6
                accepted.size shouldBe 4
                can.read(player.inventory.itemInMainHand) shouldBe 0
                water.bed(player, at, bed, can.id, hand) shouldBe true
                checked.size shouldBe 6
            }
        }
    }

    test("a sprinkler checks every horizontal and lower position on forced and scheduled pulses") {
        withWater {
            for ((id, count) in mapOf("sprinkler_1" to 10, "sprinkler_2" to 18, "sprinkler_3" to 50)) {
                val sprinkler = GardenSprinkler(id, 2, 1)
                val calls = mutableListOf<Pair<Player?, GardenPos>>()
                val water = watering { actor, target, amount ->
                    calls += actor to GardenPos(target)
                    amount shouldBe 1
                    false
                }
                player.isSneaking = false
                water.sprinkler(player, at, sprinkler, null, EquipmentSlot.HAND) shouldBe true
                calls.size shouldBe 0
                player.isSneaking = true
                water.sprinkler(player, at, sprinkler, null, EquipmentSlot.HAND) shouldBe true
                sprinkler.water shouldBe 1
                sprinkler.phase shouldBe 1
                calls.size shouldBe count
                calls.all { it.first == player } shouldBe true
                val manual = calls.map { it.second }.toSet()
                manual.size shouldBe count
                manual.map { it.y }.toSet() shouldBe setOf(64, 65)
                (GardenPos(at).copy(y = 64) in manual) shouldBe true
                (GardenPos(at).copy(x = 16, z = 16) in manual) shouldBe (id != "sprinkler_1")
                calls.clear()
                water.tick(at, sprinkler)
                water.tick(at, sprinkler)
                calls.size shouldBe count
                calls.all { it.first == null } shouldBe true
                calls.map { it.second }.toSet() shouldBe manual
                sprinkler.water shouldBe 0
            }
        }
    }

    test("tank caps at four and the surveyor displays moisture and remaining uses only to the gardener") {
        withWater {
            val other = paper.addPlayer("Neighbour")
            val sprinkler = GardenSprinkler("sprinkler_1")
            val water = watering { _, _, _ -> error("inspection and filling do not run a pulse") }
            player.inventory.setItemInMainHand(ItemStack(Material.WATER_BUCKET))
            water.sprinkler(player, at, sprinkler, null, EquipmentSlot.HAND) shouldBe true
            sprinkler.water shouldBe 3
            player.inventory.itemInMainHand.type shouldBe Material.BUCKET
            hint()
            val can = GardenWaterCan.STEEL
            hold(can, 2)
            repeat(2) { water.sprinkler(player, at, sprinkler, can.id, EquipmentSlot.HAND) shouldBe true }
            sprinkler.water shouldBe 4
            can.read(player.inventory.itemInMainHand) shouldBe 1
            hint()
            hint()
            hint() shouldContain "Разбрызгиватель полон"
            val bed = GardenBed(2, "quality_1", 19)
            player.inventory.setItemInMainHand(ItemStack(Material.PAPER))
            water.bed(player, at, bed, "customcrops:soil_surveyor", EquipmentSlot.HAND) shouldBe true
            val readout = hint()
            readout.count { it == '\uB003' } shouldBe 2
            readout.count { it == '\uB004' } shouldBe 3
            readout shouldContain "\uB006 19/28"
            other.nextActionBar() shouldBe null
            player.inventory.itemInMainHand.type shouldBe Material.PAPER
            bed shouldBe GardenBed(2, "quality_1", 19)
        }
    }

    test("private readouts refresh in place for 45 ticks and the public spray lasts 25 ticks") {
        withWater {
            val scheduler = mockk<TaskScheduler>()
            val closeLabels = mutableListOf<Runnable>()
            val closeSpray = mutableListOf<Runnable>()
            every { scheduler.runLater(45, capture(closeLabels)) } answers { mockk(relaxed = true) }
            every { scheduler.runLater(25, capture(closeSpray)) } answers { mockk(relaxed = true) }
            val displays = mockk<PaperPacketDisplays>(relaxed = true)
            val labels = List(2) { mockk<PacketTextDisplay>(relaxed = true) { every { isValid } returns true } }
            val spray = mockk<PacketItemDisplay>(relaxed = true)
            every { displays.spawnText(any(), any()) } returnsMany labels
            every { displays.spawnItem(any(), any()) } returns spray
            LifecycleTaskScope(scheduler).use { clock ->
                val effects = GardenWaterEffects(clock, displays)
                repeat(2) { effects.inspect(player, at, GardenBed(it, "quality_1", 27)) }
                verify(exactly = 2) { displays.spawnText(any(), any()) }
                labels.forEach { label ->
                    verify { label.isVisibleByDefault = false }
                    verify { label.showTo(player.uniqueId) }
                }
                clock.trackedTaskCount() shouldBe 1
                closeLabels.size shouldBe 2
                closeLabels.last().run()
                labels.forEach { label -> verify(exactly = 1) { label.remove() } }
                mockkStatic(CustomStack::class) {
                    val model = mockk<CustomStack>()
                    every { model.itemStack } returns ItemStack(Material.PAPER)
                    every { CustomStack.getInstance("customcrops:water_effect") } returns model
                    effects.work(at)
                }
                verify { spray.isVisibleByDefault = true }
                closeSpray.single().run()
                verify(exactly = 1) { spray.remove() }
                clock.trackedTaskCount() shouldBe 0
            }
        }
    }
})

private fun withWater(check: WaterFixture.() -> Unit) = failOnUnsupportedMockBukkitOperation {
    MockBukkitTestRuntime.open().use { paper ->
        LifecycleTaskScope(mockk()).use { tasks -> WaterFixture(paper, tasks).check() }
    }
}

private class WaterFixture(val paper: MockBukkitTestRuntime, private val tasks: LifecycleTaskScope) {
    val player = paper.addPlayer("Gardener").apply { gameMode = GameMode.SURVIVAL }
    val at = Location(player.world, 15.0, 65.0, 15.0)
    private val locale = ConfigLocaleCatalog(Config(Path.of("src/main/resources"), "locales/ru.yml"))
    val messages = LocalizedMiniMessage(mapOf("ru" to locale), { "ru" })
    fun watering(apply: (Player?, Location, Int) -> Boolean) = GardenWater(tasks, null, messages, apply)
    fun hold(can: GardenWaterCan, water: Int) {
        player.inventory.setItemInMainHand(can.update(ItemStack(Material.GOLDEN_HORSE_ARMOR), water, messages))
    }
    fun plain(component: Component) = PlainTextComponentSerializer.plainText().serialize(component)
    fun hint() = plain(checkNotNull(player.nextActionBar()))
}
