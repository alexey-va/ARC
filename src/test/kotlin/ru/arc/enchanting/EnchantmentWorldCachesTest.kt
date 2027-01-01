package ru.arc.enchanting

import io.kotest.assertions.throwables.shouldThrow
import io.kotest.core.spec.style.StringSpec
import io.kotest.matchers.shouldBe
import io.mockk.every
import io.mockk.mockk
import io.mockk.verify
import net.kyori.adventure.text.Component
import org.bukkit.Chunk
import org.bukkit.GameMode
import org.bukkit.HeightMap
import org.bukkit.Location
import org.bukkit.Material
import org.bukkit.NamespacedKey
import org.bukkit.Server
import org.bukkit.World
import org.bukkit.block.Block
import org.bukkit.entity.Interaction
import org.bukkit.entity.Player
import org.bukkit.event.player.PlayerInteractEntityEvent
import org.bukkit.event.player.PlayerMoveEvent
import org.bukkit.event.world.ChunkLoadEvent
import org.bukkit.event.world.ChunkUnloadEvent
import org.bukkit.inventory.EquipmentSlot
import org.bukkit.inventory.PlayerInventory
import org.bukkit.inventory.ItemStack
import org.bukkit.persistence.PersistentDataContainer
import org.bukkit.persistence.PersistentDataType
import org.bukkit.plugin.Plugin
import ru.arc.core.TestTaskScheduler
import ru.arc.paper.display.PaperPacketDisplays
import ru.arc.paper.testing.MockBukkitTestRuntime
import java.util.UUID
import java.util.concurrent.CompletableFuture
import java.util.logging.Logger

class EnchantmentWorldCachesTest : StringSpec({
    "each new entry rolls once, including a return to the same negative chunk" {
        for (x in listOf(-1000, -1, 0, 1000)) for (z in listOf(-1000, -1, 0, 1000)) {
            val rolls = ArrayDeque(listOf(127, 0, 0, 11))
            enchantmentWorldCacheColumn(x, z, 128) { rolls.removeFirst() } shouldBe null
            val hit = requireNotNull(enchantmentWorldCacheColumn(x, z, 128) { rolls.removeFirst() })
            hit.x shouldBe 16 * x + 2
            hit.z shouldBe 16 * z + 13
            rolls.isEmpty() shouldBe true
        }
        shouldThrow<IllegalArgumentException> { enchantmentWorldCacheColumn(0, 0, 0) { 0 } }
    }

    "only the explicit natural ground palette is accepted" {
        for (ground in listOf(Material.STONE, Material.DEEPSLATE, Material.GRASS_BLOCK, Material.SAND)) {
            isEnchantmentWorldCacheGround(ground) shouldBe true
        }
        for (ground in listOf(Material.WATER, Material.LAVA, Material.OAK_LEAVES, Material.POWDER_SNOW, Material.OAK_PLANKS, Material.CHEST)) {
            isEnchantmentWorldCacheGround(ground) shouldBe false
        }
    }

    "movement inside a chunk, cancelled events and ineligible players do no terrain work" {
        MockBukkitTestRuntime.open().use {
            CacheFixture().use { f ->
                val player = f.player(0, 0)
                val location = player.location
                f.controller.onMove(PlayerMoveEvent(player, location, location.clone().add(1.0, 0.0, 0.0)))
                f.enter(player, cancelled = true)
                for (mode in listOf(GameMode.CREATIVE, GameMode.ADVENTURE, GameMode.SPECTATOR)) {
                    every { player.gameMode } returns mode
                    f.enter(player)
                }
                f.scheduler.tick(3)
                f.heights shouldBe 0
                f.markers.size shouldBe 0
                f.scheduler.pendingCount() shouldBe 0
            }
        }
    }

    "the real preset is displayed above natural ground and exactly one of two players can take it" {
        MockBukkitTestRuntime.open().use {
            CacheFixture().use { f ->
                val player = f.player(-1, -2)
                val other = f.player(-1, -2, name = "Other")
                f.enter(player)
                f.scheduler.tick()
                f.markers.keys shouldBe setOf(-1 to -2)
                val target = f.applied.single()
                target.location shouldBe player.location
                target.item shouldBe f.reward
                (target.item === f.reward) shouldBe false
                f.types.size shouldBe 0
                f.blockReads.all { (x, _, z) -> (x shr 4) == -1 && (z shr 4) == -2 } shouldBe true
                f.click(player, target, hand = EquipmentSlot.OFF_HAND)
                f.click(player, target, cancelled = true)
                f.received.size shouldBe 0
                f.click(player, target)
                f.click(other, target)
                f.click(player, target)
                f.received shouldBe listOf(player.uniqueId to f.reward)
                f.markers.size shouldBe 0
                target.closed shouldBe true
                verify(exactly = 1) { target.hitbox.remove() }
                verify(exactly = 0) { f.world.getChunkAtAsync(any<Int>(), any<Int>(), any<Boolean>()) }
            }
        }
    }

    "an old chest marker cannot block a new find and collecting permits another roll on re-entry" {
        MockBukkitTestRuntime.open().use {
            CacheFixture().use { f ->
                val player = f.player(2, 3)
                f.legacyMarker = true
                f.enter(player)
                f.scheduler.tick()
                f.enter(player)
                f.scheduler.tick()
                f.applied.size shouldBe 1
                f.click(player, f.applied.single())
                f.enter(player)
                f.scheduler.tick()
                f.applied.size shouldBe 2
                f.click(player, f.applied.last())
                f.received.size shouldBe 2
                f.rewardCalls shouldBe 2
            }
        }
    }

    "a full inventory keeps the box for a later click and a reentrant click cannot duplicate it" {
        MockBukkitTestRuntime.open().use {
            CacheFixture().use { f ->
                val player = f.player(0, 0)
                f.enter(player)
                f.scheduler.tick()
                val target = f.applied.single()
                f.full = true
                f.click(player, target)
                f.received.size shouldBe 0
                f.markers.size shouldBe 1
                target.closed shouldBe false
                f.full = false
                f.whenGiving = { f.click(player, target) }
                f.click(player, target)
                f.received.size shouldBe 1
                f.markers.size shouldBe 0
            }
        }
    }

    "an occupied support, claim, blocked sight or wrong mode denies collection" {
        MockBukkitTestRuntime.open().use {
            CacheFixture().use { f ->
                val player = f.player(0, 0)
                f.enter(player)
                f.scheduler.tick()
                val target = f.applied.single()
                f.unclaimed = { false }
                f.click(player, target)
                f.unclaimed = { true }
                every { player.gameMode } returns GameMode.SPECTATOR
                f.click(player, target)
                every { player.gameMode } returns GameMode.SURVIVAL
                f.canSee = false
                f.click(player, target)
                f.canSee = true
                val at = target.location
                f.types[Triple(at.blockX, at.blockY, at.blockZ)] = Material.GLASS
                f.click(player, target)
                f.received.size shouldBe 0
                f.controller.start()
                f.scheduler.tick(10)
                target.closed shouldBe true
                f.markers.size shouldBe 0
            }
        }
    }

    "unload and ARC reload restore exactly the same unopened item and reject stale click targets" {
        MockBukkitTestRuntime.open().use {
            CacheFixture().use { f ->
                val player = f.player(0, 0)
                f.enter(player)
                f.scheduler.tick()
                val original = f.applied.single()
                val chunk = f.chunk(0, 0)
                f.controller.onChunkUnload(ChunkUnloadEvent(chunk))
                original.closed shouldBe true
                f.controller.onChunkLoad(ChunkLoadEvent(chunk, false))
                f.applied.size shouldBe 2
                val restored = f.applied.last()
                restored.item shouldBe original.item
                f.controller.close()
                restored.closed shouldBe true
                f.controller = f.newController()
                every { f.world.loadedChunks } returns arrayOf(chunk)
                f.controller.start()
                f.applied.size shouldBe 3
                f.rewardCalls shouldBe 1
                f.click(player, original)
                f.click(player, restored)
                f.received.size shouldBe 0
                f.click(player, f.applied.last())
                f.received shouldBe listOf(player.uniqueId to f.reward)
                f.controller.onChunkLoad(ChunkLoadEvent(chunk, false))
                f.applied.size shouldBe 3
            }
        }
    }

    "failed scene setup removes its target without consuming future entries" {
        MockBukkitTestRuntime.open().use {
            CacheFixture().use { f ->
                val player = f.player(0, 0)
                f.failScene = true
                f.enter(player)
                f.scheduler.tick()
                f.markers.size shouldBe 0
                verify(exactly = 1) { f.hitboxes.single().remove() }
                f.failScene = false
                f.enter(player)
                f.scheduler.tick()
                f.applied.size shouldBe 1
            }
        }
    }

    "underground visits defer the attempt until someone crosses the same chunk on the surface" {
        MockBukkitTestRuntime.open().use {
            CacheFixture().use { f ->
                val player = f.player(0, 0, y = 20.0)
                f.enter(player)
                f.scheduler.tick()
                f.markers.size shouldBe 0
                f.applied.size shouldBe 0
                f.locations[player.uniqueId] = player.location.clone().apply { y = 65.0 }
                f.enter(player)
                f.scheduler.tick()
                f.applied.size shouldBe 1
                f.heights shouldBe 2
            }
        }
    }

    "unsafe ground and protected space never replace terrain or reserve a chunk" {
        MockBukkitTestRuntime.open().use {
            for (case in listOf("placed", "unknown-protection", "ground-claim", "head-claim", "water", "grass", "container", "roof", "border")) {
                CacheFixture().use { f ->
                    val column = f.column(0, 0)
                    when (case) {
                        "placed" -> f.natural = false
                        "unknown-protection" -> f.unclaimed = { null }
                        "ground-claim" -> f.unclaimed = { it.blockY != 64 }
                        "head-claim" -> f.unclaimed = { it.blockY != 66 }
                        "water" -> f.types[Triple(column.x, 64, column.z)] = Material.WATER
                        "grass" -> f.types[Triple(column.x, 65, column.z)] = Material.SHORT_GRASS
                        "container" -> f.types[Triple(column.x + 1, 65, column.z)] = Material.BARREL
                        "roof" -> f.types[Triple(column.x, 64, column.z)] = Material.OAK_PLANKS
                        "border" -> f.insideBorder = false
                    }
                    f.enter(f.player(0, 0))
                    f.scheduler.tick()
                    f.markers.size shouldBe 0
                    f.applied.size shouldBe 0
                    f.rewardCalls shouldBe 0
                }
            }
        }
    }

    "invalid empty overflow and unavailable presets never create a target or drop a replacement" {
        MockBukkitTestRuntime.open().use {
            for (case in listOf("empty", "air", "amount", "overflow", "not-ae", "wrong-key", "reader-failure", "unavailable")) {
                CacheFixture().use { f ->
                    if (case == "wrong-key") f.readTreasureKey = { "other" }
                    if (case == "reader-failure") f.readTreasureKey = { error("Custom data unavailable") }
                    f.resolve = {
                        when (case) {
                            "empty" -> emptyList()
                            "air" -> listOf(ItemStack(Material.AIR))
                            "amount" -> listOf(f.reward.clone().apply { amount = 2 })
                            "overflow" -> listOf(f.reward, f.reward)
                            "not-ae", "wrong-key" -> listOf(ItemStack(Material.PAPER))
                            "reader-failure" -> listOf(f.reward)
                            else -> error("catalogue unavailable")
                        }
                    }
                    f.enter(f.player(0, 0))
                    f.scheduler.tick()
                    f.markers.size shouldBe 0
                    f.applied.size shouldBe 0
                    f.types.size shouldBe 0
                    verify(exactly = 0) { f.world.dropItemNaturally(any(), any()) }
                }
            }
        }
    }

    "final revalidation preserves a block changed while preparing the reward" {
        MockBukkitTestRuntime.open().use {
            CacheFixture().use { f ->
                val column = f.column(0, 0)
                f.resolve = {
                    f.types[Triple(column.x, 65, column.z)] = Material.DIAMOND_BLOCK
                    listOf(f.reward)
                }
                f.enter(f.player(0, 0))
                f.scheduler.tick()
                f.applied.size shouldBe 0
                f.types[Triple(column.x, 65, column.z)] shouldBe Material.DIAMOND_BLOCK
                f.markers.size shouldBe 0
            }
        }
    }

    "queue spreads work across ticks without dropping the sixty-fifth eligible entry" {
        MockBukkitTestRuntime.open().use {
            CacheFixture().use { f ->
                f.natural = false
                val players = (0..64).map { f.player(it, 0) }
                players.forEach { f.enter(it); f.enter(it) }
                f.scheduler.pendingCount() shouldBe 1
                f.heights shouldBe 0
                f.scheduler.tick()
                f.heights shouldBe 1
                f.scheduler.tick(63)
                f.heights shouldBe 64
                f.markers.size shouldBe 0
                ((64 to 0) in f.markers) shouldBe false
                f.scheduler.tick()
                f.heights shouldBe 65
                f.markers.size shouldBe 0
                f.applied.size shouldBe 0
            }
        }
    }

    "unloaded chunks and players who left are skipped without creating markers or loading terrain" {
        MockBukkitTestRuntime.open().use {
            for (case in listOf("unloaded", "left", "offline")) CacheFixture().use { f ->
                val player = f.player(0, 0)
                f.enter(player)
                when (case) {
                    "unloaded" -> f.loaded = false
                    "left" -> f.locations[player.uniqueId] = Location(f.world, 80.0, 65.0, 80.0)
                    "offline" -> every { player.isOnline } returns false
                }
                f.scheduler.tick()
                f.heights shouldBe 0
                f.markers.size shouldBe 0
                if (case == "unloaded") verify(exactly = 1) { f.world.getChunkAt(any<Int>(), any<Int>()) }
            }
        }
    }

    "shutdown cancels queued work and a close during preparation prevents a stale write" {
        MockBukkitTestRuntime.open().use {
            for (duringPreparation in listOf(false, true)) CacheFixture().use { f ->
                if (duringPreparation) f.resolve = { f.controller.close(); listOf(f.reward) }
                f.enter(f.player(0, 0))
                if (!duringPreparation) f.controller.close()
                f.scheduler.tick(3)
                f.applied.size shouldBe 0
                f.scheduler.pendingCount() shouldBe 0
                f.enter(f.player(1, 0))
                f.scheduler.tick()
                f.applied.size shouldBe 0
            }
        }
    }

    "settings snapshots cannot change a running generation through a mutable world set" {
        MockBukkitTestRuntime.open().use {
            val worlds = mutableSetOf("survival")
            CacheFixture(EnchantmentWorldCacheSettings(true, true, worlds, 1)).use { f ->
                worlds.clear()
                f.controller.settingsSnapshot().worldNames shouldBe setOf("survival")
                shouldThrow<UnsupportedOperationException> {
                    (f.controller.settingsSnapshot().worldNames as MutableSet<String>).clear()
                }
                f.enter(f.player(0, 0))
                f.scheduler.tick()
                f.applied.size shouldBe 1
            }
        }
    }

    "a named personal denominator admits Creative exploration while a public miss stays a miss" {
        MockBukkitTestRuntime.open().use {
            CacheFixture(EnchantmentWorldCacheSettings(true, true, setOf("survival"), 128,
                mapOf("GrocerMC" to 1), setOf("GROCermc"))).use { f ->
                val chunkX = 3
                f.enter(f.player(chunkX, 0, name = "OrdinaryPlayer"))
                val unlisted = f.player(chunkX, 0, name = "OtherAdmin")
                every { unlisted.gameMode } returns GameMode.CREATIVE
                every { unlisted.isOp } returns true
                f.enter(unlisted)
                f.scheduler.tick()
                f.heights shouldBe 0
                val player = f.player(chunkX, 0, name = "gRoCeRmC")
                every { player.gameMode } returns GameMode.CREATIVE
                f.enter(player)
                f.scheduler.tick()
                f.applied.size shouldBe 1
                f.applied.single().location.blockX shouldBe f.column(chunkX, 0).x
                f.applied.single().location.blockZ shouldBe f.column(chunkX, 0).z
                f.controller.settingsSnapshot().chanceDenominator shouldBe 128
                f.controller.close()
                f.controller = f.newController()
                f.enter(player)
                f.scheduler.tick()
                f.applied.size shouldBe 2
                f.applied.last().item shouldBe f.reward
                f.rewardCalls shouldBe 1
            }
        }
    }

    "Creative exploration rechecks the same named mode policy before terrain work and final placement" {
        MockBukkitTestRuntime.open().use {
            for (case in listOf("admission", "queued", "preparation")) {
                CacheFixture(EnchantmentWorldCacheSettings(true, true, setOf("survival"), 128,
                    mapOf("GrocerMC" to 1), setOf("GrocerMC"))).use { f ->
                    val player = f.player(0, 0, name = "GrocerMC")
                    every { player.gameMode } returns GameMode.CREATIVE
                    if (case == "admission") every { player.gameMode } returns GameMode.ADVENTURE
                    if (case == "preparation") f.resolve = {
                        every { player.gameMode } returns GameMode.SPECTATOR
                        listOf(f.reward)
                    }
                    f.enter(player)
                    if (case == "queued") every { player.gameMode } returns GameMode.ADVENTURE
                    f.scheduler.tick()
                    f.applied.size shouldBe 0
                    f.heights shouldBe if (case == "preparation") 1 else 0
                }
            }
        }
    }

    "Creative world override keeps loaded natural protected and surface height guards" {
        MockBukkitTestRuntime.open().use {
            for (case in listOf("unloaded", "placed", "protected", "underground")) {
                CacheFixture(EnchantmentWorldCacheSettings(true, true, setOf("survival"), 128,
                    mapOf("GrocerMC" to 1), setOf("GrocerMC"))).use { f ->
                    val player = f.player(0, 0, y = if (case == "underground") 20.0 else 65.0, name = "GrocerMC")
                    every { player.gameMode } returns GameMode.CREATIVE
                    when (case) {
                        "unloaded" -> f.loaded = false
                        "placed" -> f.natural = false
                        "protected" -> f.unclaimed = { false }
                    }
                    f.enter(player)
                    f.scheduler.tick()
                    f.applied.size shouldBe 0
                    f.rewardCalls shouldBe 0
                }
            }
        }
    }

    "world override maps and Creative names cannot mutate a running settings generation" {
        MockBukkitTestRuntime.open().use {
            val overrides = mutableMapOf("GrocerMC" to 1)
            val names = mutableSetOf("GrocerMC")
            CacheFixture(EnchantmentWorldCacheSettings(true, true, setOf("survival"), 128, overrides, names)).use { f ->
                overrides.clear(); names.clear()
                val snapshot = f.controller.settingsSnapshot()
                snapshot.denominatorFor("GROCermc") shouldBe 1
                snapshot.allowsGameMode("GROCermc", GameMode.CREATIVE) shouldBe true
                shouldThrow<UnsupportedOperationException> { (snapshot.testOverrides as MutableMap<String, Int>).clear() }
                shouldThrow<UnsupportedOperationException> { (snapshot.creativeTestPlayers as MutableSet<String>).clear() }
            }
        }
    }
})

/** Records the native interaction and packet scene separately from the durable item. */
private class CacheFixture(
    val settings: EnchantmentWorldCacheSettings = EnchantmentWorldCacheSettings(true, true, setOf("survival"), 1),
) : AutoCloseable {
    data class Applied(val location: Location, val hitbox: Interaction, val item: ItemStack, var closed: Boolean = false)
    val worldId = UUID.fromString("cce4558f-c5ef-4866-9e37-168b648927b2")
    val world = mockk<World>()
    val plugin = mockk<Plugin>()
    val server = mockk<Server>()
    val scheduler = TestTaskScheduler()
    val locations = mutableMapOf<UUID, Location>()
    val players = mutableMapOf<UUID, Player>()
    val markers = mutableMapOf<Pair<Int, Int>, ByteArray>()
    val hitboxes = mutableListOf<Interaction>()
    val received = mutableListOf<Pair<UUID, ItemStack>>()
    var full = false
    var canSee = true
    var failScene = false
    var legacyMarker = false
    var whenGiving: () -> Unit = {}
    private val chunks = mutableMapOf<Pair<Int, Int>, Chunk>()
    val types = mutableMapOf<Triple<Int, Int, Int>, Material>()
    val blockReads = mutableListOf<Triple<Int, Int, Int>>()
    val applied = mutableListOf<Applied>()
    val reward = ItemStack(Material.PAPER).apply { editMeta { it.displayName(Component.text("AE find")) } }
    var readTreasureKey: (ItemStack) -> String? = { if (it == reward) "ae" else null }
    var resolve: () -> List<ItemStack> = { listOf(reward) }
    var unclaimed: (Location) -> Boolean? = { true }
    var natural = true
    var loaded = true
    var insideBorder = true
    var heights = 0
    var rewardCalls = 0
    var controller: EnchantmentWorldCaches

    init {
        every { plugin.name } returns "WorldCachesTest"
        every { plugin.namespace() } returns "worldcachestest"
        every { plugin.server } returns server
        every { plugin.logger } returns mockk<Logger>(relaxed = true)
        every { server.getWorld(worldId) } returns world
        every { server.worlds } returns listOf(world)
        every { world.loadedChunks } returns emptyArray()
        every { server.getPlayer(any<UUID>()) } answers { players[firstArg()] }
        every { world.uid } returns worldId
        every { world.name } returns "survival"
        every { world.minHeight } returns -64
        every { world.maxHeight } returns 320
        every { world.isChunkLoaded(any<Int>(), any<Int>()) } answers { loaded }
        every { world.getChunkAt(any<Int>(), any<Int>()) } answers { chunk(firstArg(), secondArg()) }
        every { world.getHighestBlockYAt(any<Int>(), any<Int>(), HeightMap.WORLD_SURFACE) } answers { heights++; 64 }
        every { world.getBlockAt(any<Int>(), any<Int>(), any<Int>()) } answers { block(firstArg(), secondArg(), thirdArg()) }
        every { world.worldBorder.isInside(any()) } answers { insideBorder }
        controller = newController()
    }

    fun column(x: Int, z: Int): EnchantmentWorldCacheColumn = EnchantmentWorldCacheColumn(x * 16 + 7, z * 16 + 7)

    fun player(chunkX: Int, chunkZ: Int, y: Double = 65.0, name: String = "Finder"): Player {
        val player = mockk<Player>()
        val id = UUID.randomUUID()
        val column = column(chunkX, chunkZ)
        locations[id] = Location(world, column.x + 0.5, y, column.z + 0.5)
        players[id] = player
        every { player.uniqueId } returns id
        every { player.name } returns name
        every { player.location } answers { locations.getValue(id).clone() }
        every { player.gameMode } returns GameMode.SURVIVAL
        every { player.isOnline } returns true
        every { player.isDead } returns false
        every { player.world } returns world
        every { player.hasLineOfSight(any<org.bukkit.entity.Entity>()) } answers { canSee }
        val inventory = mockk<PlayerInventory>()
        every { player.inventory } returns inventory
        every { inventory.addItem(any<ItemStack>()) } answers {
            val item = firstArg<Array<ItemStack>>().single()
            whenGiving()
            if (full) hashMapOf(0 to item) else {
                received += id to item.clone()
                hashMapOf()
            }
        }
        every { player.playSound(any<Location>(), any<String>(), any<Float>(), any<Float>()) } returns Unit
        every { player.sendActionBar(any<Component>()) } returns Unit
        return player
    }

    fun enter(player: Player, cancelled: Boolean = false) {
        val to = player.location
        controller.onMove(PlayerMoveEvent(player, to.clone().subtract(16.0, 0.0, 0.0), to).also { it.isCancelled = cancelled })
    }

    fun click(player: Player, target: Applied, hand: EquipmentSlot = EquipmentSlot.HAND, cancelled: Boolean = false) {
        controller.onUse(PlayerInteractEntityEvent(player, target.hitbox, hand).also { it.isCancelled = cancelled })
    }

    fun newController(): EnchantmentWorldCaches = EnchantmentWorldCaches(
        settings = settings,
        plugin = plugin,
        isNaturalBlock = { natural },
        isUnclaimed = { unclaimed(it) },
        resolveReward = { rewardCalls++; resolve() },
        scheduler = scheduler,
        displays = mockk<PaperPacketDisplays>().also { every { it.closeAsync() } returns CompletableFuture.completedFuture(null) },
        nextInt = { bound -> when (bound) { 1 -> 0; 12 -> 5; else -> bound - 1 } },
        spawnInteraction = {
            val hitbox = mockk<Interaction>()
            every { hitbox.uniqueId } returns UUID.randomUUID()
            every { hitbox.isValid } returns true
            every { hitbox.remove() } returns Unit
            hitboxes += hitbox
            hitbox
        },
        showScene = { base, item ->
            check(!failScene)
            val view = Applied(base.clone(), hitboxes.last(), item)
            applied += view
            AutoCloseable { view.closed = true }
        },
        readTreasureKey = { this.readTreasureKey(it) },
    )

    fun chunk(x: Int, z: Int): Chunk = chunks.getOrPut(x to z) {
        val key = x to z
        val data = mockk<PersistentDataContainer>()
        every { data.has(any<NamespacedKey>()) } answers {
            when (firstArg<NamespacedKey>().key) {
                "ae_world_cache_inspected" -> legacyMarker
                "ae_surface_find_v1" -> key in markers
                else -> false
            }
        }
        every { data.set(any(), PersistentDataType.BYTE_ARRAY, any<ByteArray>()) } answers { markers[key] = thirdArg() }
        every { data.get(any(), PersistentDataType.BYTE_ARRAY) } answers { markers[key] }
        every { data.remove(any<NamespacedKey>()) } answers { markers.remove(key); Unit }
        mockk<Chunk>().also { chunk ->
            every { chunk.x } returns x
            every { chunk.z } returns z
            every { chunk.world } returns world
            every { chunk.persistentDataContainer } returns data
        }
    }

    private fun block(x: Int, y: Int, z: Int): Block {
        val key = Triple(x, y, z)
        blockReads += key
        return mockk<Block>().also { block ->
            every { block.type } answers { types[key] ?: if (y == 64) Material.GRASS_BLOCK else Material.AIR }
        }
    }

    override fun close() = controller.close()
}
