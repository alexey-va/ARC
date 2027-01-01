package ru.arc.enchanting

import io.kotest.core.spec.style.StringSpec
import io.kotest.matchers.shouldBe
import io.mockk.every
import io.mockk.mockk
import io.mockk.verify
import net.kyori.adventure.text.Component
import org.bukkit.Color
import org.bukkit.GameMode
import org.bukkit.Location
import org.bukkit.Material
import org.bukkit.NamespacedKey
import org.bukkit.Particle
import org.bukkit.block.Block
import org.bukkit.block.BlockFace
import org.bukkit.block.data.Ageable
import org.bukkit.entity.Item
import org.bukkit.event.block.BlockBreakEvent
import org.bukkit.event.block.BlockDropItemEvent
import org.bukkit.event.block.BlockPistonExtendEvent
import org.bukkit.event.world.ChunkLoadEvent
import org.bukkit.event.world.ChunkUnloadEvent
import org.bukkit.inventory.ItemStack
import org.bukkit.persistence.PersistentDataType
import org.bukkit.util.Transformation
import ru.arc.core.LifecycleTaskScope
import ru.arc.core.BudgetedTaskQueue
import ru.arc.core.TestTaskScheduler
import ru.arc.paper.api.ArcNativeCleanupService
import ru.arc.paper.display.PacketBlockDisplay
import ru.arc.paper.display.PacketItemDisplay
import ru.arc.paper.display.PaperPacketDisplays
import ru.arc.paper.particle.PaperViewerParticles
import ru.arc.paper.testing.MockBukkitTestRuntime
import java.util.concurrent.CompletableFuture
import java.util.function.BooleanSupplier

class EnchantmentVisibleFindsTest : StringSpec({
    "reward bands are exclusive absolute probabilities" {
        enchantmentFindReward(0.0, .02, .001) shouldBe EnchantmentFindReward.KEY
        enchantmentFindReward(.00001, .02, .001) shouldBe EnchantmentFindReward.LOOTBOX
        enchantmentFindReward(.000209999, .02, .001) shouldBe EnchantmentFindReward.LOOTBOX
        enchantmentFindReward(.00021, .02, .001) shouldBe null
        enchantmentFindReward(0.0, 0.0, 0.0) shouldBe null
    }

    "missed rolls schedule no break tasks for either manual source" {
        MockBukkitTestRuntime.open().use { paper ->
            EnchantmentFindFixture(paper).use { f ->
                f.mining.close()
                f.mining = f.newMining(EnchantmentMiningLootSettings(true, setOf("survival"), setOf(Material.STONE), .02))
                f.roll = .9
                val crop = f.world.getBlockAt(8, 64, 6)
                f.mature(crop)
                f.farming(EnchantmentFarmingLootSettings(true, setOf("survival"), setOf(Material.WHEAT), .01)).use { farm ->
                    f.dispatchBreak(f.origin, f.mining::onBlockBreak)
                    f.dispatchBreak(crop, farm::onBlockBreak)
                    f.rolls shouldBe 2
                    f.scheduler.pendingCount() shouldBe 0
                    f.resolved.size shouldBe 0
                }
            }
        }
    }

    "async key preparation coalesces one host and revalidates the host before reserving anything" {
        MockBukkitTestRuntime.open().use { paper ->
            EnchantmentFindFixture(paper).use { f ->
                val pending = CompletableFuture<ItemStack?>()
                f.resolve = { pending }
                f.finds.reveal(f.host, EnchantmentFindSource.MINING, BlockFace.WEST, EnchantmentFindReward.KEY)
                f.finds.reveal(f.host, EnchantmentFindSource.MINING, BlockFace.WEST, EnchantmentFindReward.KEY)
                f.resolved.size shouldBe 1
                f.miningClaim() shouldBe null
                f.visualItems.size shouldBe 0
                f.host.type = Material.AIR
                pending.complete(f.key)
                f.scheduler.executeImmediate()
                f.miningClaim() shouldBe null
                f.visualItems.size shouldBe 0
                f.items().size shouldBe 0
            }
        }
    }

    "null timeout and retired generation cannot turn an unavailable key into a box" {
        MockBukkitTestRuntime.open().use { paper ->
            EnchantmentFindFixture(paper).use { f ->
                f.resolve = { CompletableFuture.completedFuture(null) }
                f.finds.reveal(f.host, EnchantmentFindSource.MINING, BlockFace.WEST, EnchantmentFindReward.KEY)
                f.scheduler.executeImmediate()
                f.miningClaim() shouldBe null
                val pending = CompletableFuture<ItemStack?>()
                f.resolve = { pending }
                f.finds.reveal(f.host, EnchantmentFindSource.MINING, BlockFace.WEST, EnchantmentFindReward.KEY)
                f.scheduler.tick(201)
                pending.complete(f.key)
                f.scheduler.executeImmediate()
                f.miningClaim() shouldBe null
                val retired = CompletableFuture<ItemStack?>()
                f.resolve = { retired }
                f.finds.reveal(f.host, EnchantmentFindSource.MINING, BlockFace.WEST, EnchantmentFindReward.KEY)
                f.finds.close()
                retired.complete(f.key)
                f.scheduler.executeImmediate()
                f.miningClaim() shouldBe null
                f.visualItems.size shouldBe 0
                f.scheduler.timerCount() shouldBe 0
            }
        }
    }

    "one inset glow outlines the host and nearby sparks follow the exposed stone face until collection" {
        MockBukkitTestRuntime.open().use { paper ->
            EnchantmentFindFixture(paper).use { f ->
                f.breakMining()
                val outline = f.outlines.single()
                val centre = f.host.location.clone().add(.5, .5, .5)
                val transforms = mutableListOf<Transformation>()
                verify(exactly = 1) {
                    f.displays.spawnBlock(centre, match { it.material == Material.STONE })
                    outline.transformation = capture(transforms)
                    outline.isGlowing = true
                    outline.glowColorOverride = Color.fromRGB(0xFFBB45)
                }
                val pose = transforms.single()
                for (i in 0..2) {
                    pose.translation[i] shouldBe -.498f
                    pose.scale[i] shouldBe .996f
                }
                f.host.type shouldBe Material.STONE
                f.scheduler.tick(16)
                val flashes = mutableListOf<Location>()
                verify(exactly = 2) {
                    f.sparks.emit(f.player, capture(flashes), Particle.ELECTRIC_SPARK, 1, any(), any(), any(), any())
                    f.sparks.dust(f.player, any(), match { it.color == Color.fromRGB(0xFFD577) }, 1, any(), any(), any(), any())
                }
                flashes.all { it.x in 4.954..4.956 && it.blockY == 64 && it.blockZ == 6 } shouldBe true
                flashes.distinct().size shouldBe 2
                f.breakMining(f.host)
                f.scheduler.tick(20)
                verify(exactly = 1) { outline.remove() }
                verify(exactly = 2) { f.sparks.emit(any(), any(), any(), any(), any(), any(), any(), any()) }
                f.items().single().itemStack.isSimilar(f.box) shouldBe true
            }
        }
    }

    "a broken glow or particle transport leaves the item displays and single claim intact" {
        for (failOutline in listOf(true, false)) MockBukkitTestRuntime.open().use { paper ->
            EnchantmentFindFixture(paper).use { f ->
                if (failOutline) every { f.displays.spawnBlock(any(), any()) } throws IllegalStateException("outline")
                else every { f.sparks.emit(any(), any(), any(), any(), any(), any(), any(), any()) } throws IllegalStateException("spark")
                f.breakMining()
                f.scheduler.tick(12)
                f.assertMiningBoxScenes(1)
                f.breakMining(f.host)
                f.items().single().itemStack.isSimilar(f.box) shouldBe true
                f.handles.forEach { verify(exactly = 1) { it.remove() } }
            }
        }
    }

    "chunk unload and a fresh generation restore the same find and exact reward without a new factory call" {
        MockBukkitTestRuntime.open().use { paper ->
            EnchantmentFindFixture(paper).use { f ->
                f.revealMining()
                f.resolved.size shouldBe 1
                f.finds.onChunkUnload(ChunkUnloadEvent(f.host.chunk, true))
                f.handles.size shouldBe f.miningBoxParts
                verify(exactly = 1) { f.outlines.single().remove() }
                f.handles.forEach { verify(exactly = 1) { it.remove() } }
                f.finds.onChunkLoad(ChunkLoadEvent(f.host.chunk, false))
                f.advance()
                f.assertMiningBoxScenes(2)
                f.finds.closeAsync().join()
                f.resolve = { CompletableFuture.completedFuture(ItemStack(Material.DIAMOND)) }
                f.finds = f.newFinds()
                f.mining = f.newMining()
                f.finds.onChunkLoad(ChunkLoadEvent(f.host.chunk, false))
                f.advance()
                f.assertMiningBoxScenes(3)
                f.breakMining(f.host)
                f.items().single().itemStack.type shouldBe Material.PAPER
                f.items().single().itemStack.itemMeta.displayName() shouldBe Component.text("saved AE box")
                f.resolved.size shouldBe 1
                f.miningClaim() shouldBe null
                f.finds.onChunkLoad(ChunkLoadEvent(f.host.chunk, false))
                f.advance()
                f.assertMiningBoxScenes(3)
            }
        }
    }

    "old unclaimed finds coexist with fresh hosts and keep the exact saved items through a reload" {
        MockBukkitTestRuntime.open().use { paper ->
            EnchantmentFindFixture(paper).use { f ->
                val data = f.host.chunk.persistentDataContainer
                val crop = f.world.getBlockAt(9, 64, 6)
                f.mature(crop)
                val oldMine = NamespacedKey("arc", "ae_mining_find_v1")
                val oldMineItem = NamespacedKey("arc", "ae_mining_find_item_v1")
                val oldFarm = NamespacedKey("arc", "ae_farming_find_v1")
                val oldFarmItem = NamespacedKey("arc", "ae_farming_find_item_v1")
                data.set(oldMine, PersistentDataType.STRING, "1|5|64|6|STONE|WEST|KEY|1000000000")
                data.set(oldMineItem, PersistentDataType.BYTE_ARRAY, f.key.serializeAsBytes())
                data.set(oldFarm, PersistentDataType.STRING, "1|9|64|6|WHEAT|EAST|LOOTBOX|1000000000")
                data.set(oldFarmItem, PersistentDataType.BYTE_ARRAY, f.box.serializeAsBytes())
                data.set(enchantmentMiningChunkClaimKey, PersistentDataType.BYTE, 1.toByte())
                data.set(enchantmentFarmingChunkClaimKey, PersistentDataType.LONG, Long.MAX_VALUE)
                // A legacy host stays occupied even before its display is restored.
                f.finds.reveal(f.host, EnchantmentFindSource.MINING, BlockFace.EAST, EnchantmentFindReward.LOOTBOX)
                f.resolved.size shouldBe 0
                val fresh = f.world.getBlockAt(3, 64, 6).apply { type = Material.STONE }
                f.breakMining()
                f.finds.isFind(fresh, EnchantmentFindSource.MINING) shouldBe true
                f.resolved shouldBe listOf(EnchantmentFindReward.LOOTBOX)
                f.mining.close()
                f.finds.closeAsync().join()
                f.finds = f.newFinds()
                f.mining = f.newMining()
                f.farming().use { farm ->
                    f.finds.onChunkLoad(ChunkLoadEvent(f.host.chunk, false))
                    f.scheduler.tick(4)
                    // The fresh stone cluster was shown twice. The saved crop and key each use one display.
                    f.outlines.size shouldBe 2
                    f.visualItems.size shouldBe 2 * f.miningBoxParts + 2
                    f.visualItems.count { it.isSimilar(f.key) } shouldBe 1
                    f.visualItems.count { it.isSimilar(f.box) } shouldBe 2 * f.miningBoxParts + 1
                    f.breakMining(f.host)
                    f.items().single().itemStack.isSimilar(f.key) shouldBe true
                    data.has(oldMine) shouldBe false
                    data.has(oldMineItem) shouldBe false
                    f.finds.isFind(fresh, EnchantmentFindSource.MINING) shouldBe true
                    f.breakBlock(crop, farm::onBlockBreak)
                    data.has(oldFarm) shouldBe false
                    data.has(oldFarmItem) shouldBe false
                    f.breakMining(fresh)
                    f.items().count { it.itemStack.isSimilar(f.box) } shouldBe 2
                    f.items().size shouldBe 3
                    f.resolved.size shouldBe 1
                    f.miningClaim() shouldBe 1.toByte()
                    f.farmingClaim() shouldBe Long.MAX_VALUE
                }
            }
        }
    }

    "more than 128 simultaneous breaks preparations and active hosts can coexist and restore without loss" {
        MockBukkitTestRuntime.open().use { paper ->
            EnchantmentFindFixture(paper).use { f ->
                val pending = CompletableFuture<ItemStack?>()
                f.resolve = { pending }
                val hosts = (0..128).map { i ->
                    val x = i % 5 * 3 + 1
                    val z = (i / 5) % 5 * 3 + 1
                    val y = 80 + i / 25 * 3
                    val origin = f.world.getBlockAt(x, y, z).apply { type = Material.STONE }
                    val host = f.world.getBlockAt(x + 1, y, z).apply { type = Material.STONE }
                    f.dispatchBreak(origin, f.mining::onBlockBreak)
                    host
                }
                f.advance()
                f.rolls shouldBe hosts.size
                f.resolved.size shouldBe hosts.size
                f.visualItems.size shouldBe 0
                pending.complete(f.box)
                f.scheduler.executeImmediate()
                f.assertMiningBoxScenes(hosts.size)
                f.breakMining()
                f.assertMiningBoxScenes(hosts.size + 1)
                f.finds.isFind(f.host, EnchantmentFindSource.MINING) shouldBe true
                f.finds.onChunkUnload(ChunkUnloadEvent(f.host.chunk, true))
                f.finds.onChunkLoad(ChunkLoadEvent(f.host.chunk, false))
                // A player can claim a saved item while the chunk's display queue is still pending.
                f.dispatchBreak(f.host, f.mining::onBlockBreak)
                f.scheduler.tick((hosts.size + 2).toLong())
                f.items().single().itemStack.isSimilar(f.box) shouldBe true
                f.assertMiningBoxScenes(2 * hosts.size + 1)
                hosts.forEach { f.dispatchBreak(it, f.mining::onBlockBreak) }
                f.advance()
                f.items().size shouldBe hosts.size + 1
                f.finds.isFind(f.host, EnchantmentFindSource.MINING) shouldBe false
                f.rolls shouldBe hosts.size + 1
            }
        }
    }

    "failed display creation cannot withhold the saved reward or affect the next host" {
        MockBukkitTestRuntime.open().use { paper ->
            EnchantmentFindFixture(paper).use { f ->
                f.failDisplayAt = 0
                f.revealMining(EnchantmentFindReward.KEY)
                f.visualItems.size shouldBe 0
                f.breakMining(f.host)
                f.items().single().itemStack.isSimilar(f.key) shouldBe true
                f.failDisplayAt = null
                f.host.type = Material.STONE
                f.breakMining()
                f.assertMiningBoxScenes(1)
                f.breakMining(f.host)
                f.items().size shouldBe 2
            }
        }
    }

    "a partially spawned stone cluster removes every fragment and still pays one saved box" {
        MockBukkitTestRuntime.open().use { paper ->
            EnchantmentFindFixture(paper).use { f ->
                f.failDisplayAt = f.miningBoxParts - 1
                f.revealMining()
                f.handles.size shouldBe f.miningBoxParts - 1
                f.outlines.size shouldBe 0
                f.handles.forEach { verify(exactly = 1) { it.remove() } }
                f.breakMining(f.host)
                f.items().single().itemStack.isSimilar(f.box) shouldBe true
            }
        }
    }

    "a cancelled break during queued restore leaves the original find visible and claimable" {
        MockBukkitTestRuntime.open().use { paper ->
            EnchantmentFindFixture(paper).use { f ->
                f.revealMining()
                f.finds.onChunkUnload(ChunkUnloadEvent(f.host.chunk, true))
                f.finds.onChunkLoad(ChunkLoadEvent(f.host.chunk, false))
                val event = BlockBreakEvent(f.host, f.player)
                f.mining.onBlockBreak(event)
                event.isCancelled = true
                f.advance()
                f.assertMiningBoxScenes(2)
                f.items().size shouldBe 0
                f.breakMining(f.host)
                f.items().single().itemStack.isSimilar(f.box) shouldBe true
            }
        }
    }

    "unloading a chunk retires its preparations and queued restores without touching a new generation" {
        MockBukkitTestRuntime.open().use { paper ->
            EnchantmentFindFixture(paper).use { f ->
                f.revealMining()
                val pending = CompletableFuture<ItemStack?>()
                f.resolve = { pending }
                f.finds.reveal(f.origin, EnchantmentFindSource.MINING, BlockFace.EAST, EnchantmentFindReward.KEY)
                f.finds.onChunkUnload(ChunkUnloadEvent(f.host.chunk, true))
                f.finds.onChunkLoad(ChunkLoadEvent(f.host.chunk, false))
                f.finds.onChunkUnload(ChunkUnloadEvent(f.host.chunk, true))
                f.advance()
                f.assertMiningBoxScenes(1)
                f.finds.onChunkLoad(ChunkLoadEvent(f.host.chunk, false))
                pending.complete(f.key)
                f.advance()
                f.assertMiningBoxScenes(2)
                f.finds.isFind(f.origin, EnchantmentFindSource.MINING) shouldBe false
                f.finds.isFind(f.host, EnchantmentFindSource.MINING) shouldBe true
            }
        }
    }

    "cancelled break preserves a visible find while cancelled native drops cannot award it" {
        MockBukkitTestRuntime.open().use { paper ->
            EnchantmentFindFixture(paper).use { f ->
                f.revealMining()
                val cancelled = BlockBreakEvent(f.host, f.player)
                f.mining.onBlockBreak(cancelled)
                cancelled.isCancelled = true
                f.advance()
                f.finds.isFind(f.host, EnchantmentFindSource.MINING) shouldBe true
                f.items().size shouldBe 0
                f.breakMining(f.host, cancelDrop = true)
                f.finds.isFind(f.host, EnchantmentFindSource.MINING) shouldBe false
                f.items().size shouldBe 0
                f.miningClaim() shouldBe null
            }
        }
    }

    "retirement drains accepted claims after native dispatch even when consumer tasks have been reset" {
        for (cancelAfterClose in listOf(false, true)) MockBukkitTestRuntime.open().use { paper ->
            EnchantmentFindFixture(paper).use { f ->
                f.revealMining()
                val state = f.host.state
                f.mining.onBlockBreak(BlockBreakEvent(f.host, f.player))
                f.host.type = Material.AIR
                val drop = BlockDropItemEvent(f.host, state, f.player, mutableListOf())
                f.finds.onBlockDrop(drop)
                f.mining.close()
                val drain = f.finds.closeAsync()
                drain.isDone shouldBe false
                f.items().size shouldBe 0
                // A later listener may still cancel this same native event after retirement was requested.
                drop.isCancelled = cancelAfterClose
                f.scheduler.cancelAll()
                f.cleanupScheduler.tick()
                drain.join()
                f.items().size shouldBe if (cancelAfterClose) 0 else 1
                if (!cancelAfterClose) f.items().single().itemStack.itemMeta.displayName() shouldBe Component.text("saved AE box")
                f.finds = f.newFinds()
                f.mining = f.newMining()
                f.finds.onChunkLoad(ChunkLoadEvent(f.host.chunk, false))
                f.advance()
                f.items().size shouldBe if (cancelAfterClose) 0 else 1
                f.resolved.size shouldBe 1
                f.miningClaim() shouldBe null
            }
        }
    }

    "full server stop settles accepted claims synchronously without depending on another tick" {
        MockBukkitTestRuntime.open().use { paper ->
            EnchantmentFindFixture(paper).use { f ->
                f.revealMining()
                val state = f.host.state
                f.mining.onBlockBreak(BlockBreakEvent(f.host, f.player))
                f.host.type = Material.AIR
                f.finds.onBlockDrop(BlockDropItemEvent(f.host, state, f.player, mutableListOf()))
                f.stopping = true
                f.finds.closeAsync().isDone shouldBe true
                f.items().single().itemStack.itemMeta.displayName() shouldBe Component.text("saved AE box")
                f.scheduler.cancelAll()
                f.cleanupScheduler.pendingCount() shouldBe 0
                f.finds.close()
                f.items().size shouldBe 1
            }
        }
    }

    "server stop overtaking a retired generation settles its receipts before native cleanup is cancelled" {
        for (cancelAfterClose in listOf(false, true)) MockBukkitTestRuntime.open().use { paper ->
            EnchantmentFindFixture(paper).use { f ->
                f.revealMining()
                val state = f.host.state
                f.mining.onBlockBreak(BlockBreakEvent(f.host, f.player))
                f.host.type = Material.AIR
                val drop = BlockDropItemEvent(f.host, state, f.player, mutableListOf())
                f.finds.onBlockDrop(drop)
                val drain = f.finds.closeAsync()
                drain.isDone shouldBe false
                f.scheduler.cancelAll()
                drop.isCancelled = cancelAfterClose
                f.stopping = true
                f.finds.flushRetiredClaimsForServerStop()
                f.items().size shouldBe if (cancelAfterClose) 0 else 1
                f.finds.isFind(f.host, EnchantmentFindSource.MINING) shouldBe false
                // No cleanup tick occurs. The host cancels its queue during full shutdown.
                f.stopNativeCleanup()
                drain.isCompletedExceptionally shouldBe true
                f.finds.closeAsync()
                f.finds.flushRetiredClaimsForServerStop()
                f.items().size shouldBe if (cancelAfterClose) 0 else 1
                f.resolved.size shouldBe 1
                f.miningClaim() shouldBe null
            }
        }
    }

    "creative and piston removal consume a find without moving or multiplying its reward" {
        MockBukkitTestRuntime.open().use { paper ->
            EnchantmentFindFixture(paper).use { f ->
                f.revealMining()
                f.player.gameMode = GameMode.CREATIVE
                f.breakMining(f.host, emitDrop = false)
                f.items().size shouldBe 0
                f.finds.isFind(f.host, EnchantmentFindSource.MINING) shouldBe false
                f.miningClaim() shouldBe null
            }
        }
        MockBukkitTestRuntime.open().use { paper ->
            EnchantmentFindFixture(paper).use { f ->
                f.revealMining()
                val event = BlockPistonExtendEvent(f.origin, listOf(f.host), BlockFace.EAST)
                f.finds.onPistonExtend(event)
                // Same-material piston chains can leave stone at the old coordinate; the event still invalidates it.
                f.advance()
                f.finds.isFind(f.host, EnchantmentFindSource.MINING) shouldBe false
                f.items().size shouldBe 0
                f.miningClaim() shouldBe null
            }
        }
    }

    "normal and opted-in Creative claims honor final native break drop and no-drop vetoes" {
        for (mode in listOf(GameMode.SURVIVAL, GameMode.CREATIVE)) {
            for (veto in listOf("cancel-break", "cancel-drop", "no-drop", "missing-drop")) MockBukkitTestRuntime.open().use { paper ->
                EnchantmentFindFixture(paper).use { f ->
                    f.player.gameMode = mode
                    f.mining.close()
                    f.mining = f.newMining(EnchantmentMiningLootSettings(true, setOf("survival"), setOf(Material.STONE), 0.0, 0.0,
                        mapOf("Finder" to EnchantmentFindChances(50.0, 50.0)), setOf("Finder")))
                    f.revealMining()
                    val state = f.host.state
                    val event = BlockBreakEvent(f.host, f.player)
                    f.mining.onBlockBreak(event)
                    f.host.type = Material.AIR
                    val drop = BlockDropItemEvent(f.host, state, f.player, mutableListOf())
                    if (veto != "missing-drop") f.finds.onBlockDrop(drop)
                    when (veto) {
                        "cancel-break" -> event.isCancelled = true
                        "cancel-drop" -> drop.isCancelled = true
                        "no-drop" -> event.isDropItems = false
                    }
                    f.advance()
                    f.items().size shouldBe 0
                    f.miningClaim() shouldBe null
                }
            }
        }
    }

    "a Creative claim cannot pay for an unbroken host even with an empty native drop event" {
        MockBukkitTestRuntime.open().use { paper ->
            EnchantmentFindFixture(paper).use { f ->
                f.player.gameMode = GameMode.CREATIVE
                f.mining.close()
                f.mining = f.newMining(EnchantmentMiningLootSettings(true, setOf("survival"), setOf(Material.STONE), 0.0, 0.0,
                    mapOf("Finder" to EnchantmentFindChances(50.0, 50.0)), setOf("Finder")))
                f.revealMining()
                f.mining.onBlockBreak(BlockBreakEvent(f.host, f.player))
                f.finds.onBlockDrop(BlockDropItemEvent(f.host, f.host.state, f.player, mutableListOf()))
                f.advance()
                f.finds.isFind(f.host, EnchantmentFindSource.MINING) shouldBe true
                f.items().size shouldBe 0
            }
        }
    }

    "retired Creative claims retain captured eligibility exact item PDC and final cancellation without replay after reload" {
        for (veto in listOf("none", "cancel-break", "cancel-drop", "no-drop", "missing-drop")) MockBukkitTestRuntime.open().use { paper ->
            EnchantmentFindFixture(paper).use { f ->
                f.player.gameMode = GameMode.CREATIVE
                f.key.editMeta { it.persistentDataContainer.set(NamespacedKey("fixture", "native_key"), PersistentDataType.STRING, "saved-native-pdc") }
                f.mining.close()
                f.mining = f.newMining(EnchantmentMiningLootSettings(true, setOf("survival"), setOf(Material.STONE), 0.0, 0.0,
                    mapOf("Finder" to EnchantmentFindChances(50.0, 50.0)), setOf("Finder")))
                f.revealMining(EnchantmentFindReward.KEY)
                val state = f.host.state
                val event = BlockBreakEvent(f.host, f.player)
                f.mining.onBlockBreak(event)
                f.host.type = Material.AIR
                val drop = BlockDropItemEvent(f.host, state, f.player, mutableListOf())
                if (veto != "missing-drop") f.finds.onBlockDrop(drop)
                val drain = f.finds.closeAsync()
                drain.isDone shouldBe false
                when (veto) {
                    "cancel-break" -> event.isCancelled = true
                    "cancel-drop" -> drop.isCancelled = true
                    "no-drop" -> event.isDropItems = false
                }
                f.scheduler.cancelAll()
                f.cleanupScheduler.tick()
                drain.join()
                f.items().size shouldBe if (veto == "none") 1 else 0
                if (veto == "none") f.items().single().itemStack.isSimilar(f.key) shouldBe true
                f.finds = f.newFinds()
                // A replacement generation has no Creative opt-in; the already captured claim stays settled.
                f.mining = f.newMining()
                f.finds.onChunkLoad(ChunkLoadEvent(f.host.chunk, false))
                f.advance()
                f.items().size shouldBe if (veto == "none") 1 else 0
                f.resolved.size shouldBe 1
                f.miningClaim() shouldBe null
            }
        }
    }

    "explosion water and other host changes retire visuals through bounded reconciliation without a reward" {
        MockBukkitTestRuntime.open().use { paper ->
            EnchantmentFindFixture(paper).use { f ->
                f.revealMining()
                f.host.type = Material.AIR
                f.advance()
                f.finds.isFind(f.host, EnchantmentFindSource.MINING) shouldBe false
                f.handles.forEach { verify(exactly = 1) { it.remove() } }
                f.items().size shouldBe 0
                f.miningClaim() shouldBe null
            }
        }
    }
})

internal val enchantmentMiningChunkClaimKey = NamespacedKey("arc", "ae_mining_lootbox_claim_v1")
internal val enchantmentFarmingChunkClaimKey = NamespacedKey("arc", "ae_farming_lootbox_at_v1")

/** Real chunk PDC/item serialization; only the shared packet renderer is recorded. */
internal class EnchantmentFindFixture(paper: MockBukkitTestRuntime) : AutoCloseable {
    val world = paper.addSimpleWorld("survival")
    val plugin = paper.createSimplePlugin("FindsTest")
    val player = paper.addPlayer("Finder")
    val scheduler = TestTaskScheduler()
    val cleanupScheduler = TestTaskScheduler()
    private val cleanupScope = LifecycleTaskScope(cleanupScheduler)
    private val cleanupQueue = BudgetedTaskQueue(cleanupScope)
    private val cleanup = object : ArcNativeCleanupService {
        override fun submit(owner: String, step: BooleanSupplier) = cleanupQueue.submit({ true }, step::getAsBoolean).thenApply<Void> { null }
    }
    val displays = mockk<PaperPacketDisplays>()
    val visualItems = mutableListOf<ItemStack>()
    val visualLocations = mutableListOf<Location>()
    val handles = mutableListOf<PacketItemDisplay>()
    val outlines = mutableListOf<PacketBlockDisplay>()
    val sparks = mockk<PaperViewerParticles>(relaxed = true)
    val resolved = mutableListOf<EnchantmentFindReward>()
    val origin: Block = world.getBlockAt(4, 64, 6)
    val host: Block = world.getBlockAt(5, 64, 6)
    val box = ItemStack(Material.PAPER).apply { editMeta { it.displayName(Component.text("saved AE box")) } }
    val key = ItemStack(Material.TRIPWIRE_HOOK).apply { editMeta { it.displayName(Component.text("native daily key")) } }
    var resolve: (EnchantmentFindReward) -> CompletableFuture<ItemStack?> = {
        CompletableFuture.completedFuture(if (it == EnchantmentFindReward.LOOTBOX) box.clone() else key.clone())
    }
    var rolls = 0
    var roll = 0.0
    var failDisplayAt: Int? = null
    var natural = true
    var stopping = false
    var finds: EnchantmentVisibleFinds
    var mining: EnchantmentMiningLoot

    init {
        world.getChunkAt(0, 0).load()
        world.isChunkLoaded(0, 0) shouldBe true
        player.teleport(Location(world, 4.0, 64.0, 4.0))
        player.gameMode = GameMode.SURVIVAL
        player.inventory.setItemInMainHand(ItemStack(Material.DIAMOND_PICKAXE))
        origin.type = Material.STONE
        host.type = Material.STONE
        every { displays.spawnItem(any(), any()) } answers {
            check(handles.size != failDisplayAt) { "Injected display creation failure" }
            val at = firstArg<Location>().clone()
            visualLocations += at
            visualItems += secondArg<ItemStack>().clone()
            mockk<PacketItemDisplay>(relaxed = true).also { display ->
                every { display.location } answers { at.clone() }
                handles += display
            }
        }
        every { displays.spawnBlock(any(), any()) } answers {
            mockk<PacketBlockDisplay>(relaxed = true).also(outlines::add)
        }
        every { displays.closeAsync() } returns CompletableFuture.completedFuture(null)
        finds = newFinds()
        mining = newMining()
    }

    fun newFinds() = EnchantmentVisibleFinds(plugin, { kind -> resolved += kind; resolve(kind) }, displays,
        LifecycleTaskScope(scheduler), { if (it.type == Material.PAPER) "ae" else null }, cleanup, { stopping }, sparks)

    fun newMining(settings: EnchantmentMiningLootSettings = EnchantmentMiningLootSettings(true, setOf("survival"), setOf(Material.STONE), 100.0)) =
        EnchantmentMiningLoot(settings, finds, { natural }, { rolls++; roll })

    fun farming(settings: EnchantmentFarmingLootSettings = EnchantmentFarmingLootSettings(true, setOf("survival"), setOf(Material.WHEAT), 100.0, 86_400)) =
        EnchantmentFarmingLoot(settings, finds, { rolls++; roll })

    fun mature(block: Block) {
        block.type = Material.WHEAT
        block.blockData = (Material.WHEAT.createBlockData() as Ageable).apply { age = maximumAge }
    }

    val miningBoxParts = EnchantmentFindGeometry.mining(BlockFace.WEST, EnchantmentFindReward.LOOTBOX).size

    fun assertMiningBoxScenes(count: Int) {
        visualItems.size shouldBe count * miningBoxParts
        visualItems.all { it.isSimilar(box) } shouldBe true
    }

    fun revealMining(reward: EnchantmentFindReward = EnchantmentFindReward.LOOTBOX) {
        finds.reveal(host, EnchantmentFindSource.MINING, BlockFace.WEST, reward)
        scheduler.executeImmediate()
        finds.isFind(host, EnchantmentFindSource.MINING) shouldBe true
    }

    fun breakMining(block: Block = origin, cancelDrop: Boolean = false, emitDrop: Boolean = true) =
        breakBlock(block, mining::onBlockBreak, cancelDrop, emitDrop)

    fun breakBlock(block: Block, listener: (BlockBreakEvent) -> Unit, cancelDrop: Boolean = false, emitDrop: Boolean = true) {
        dispatchBreak(block, listener, cancelDrop, emitDrop)
        advance()
    }

    fun dispatchBreak(block: Block, listener: (BlockBreakEvent) -> Unit, cancelDrop: Boolean = false, emitDrop: Boolean = true) {
        val state = block.state
        val event = BlockBreakEvent(block, player)
        listener(event)
        block.type = Material.AIR
        if (emitDrop) finds.onBlockDrop(BlockDropItemEvent(block, state, player, mutableListOf()).also { it.isCancelled = cancelDrop })
    }

    fun advance() { scheduler.tick(); scheduler.executeImmediate(); cleanupScheduler.tick() }
    fun items(): List<Item> = world.entities.filterIsInstance<Item>()
    fun miningClaim(): Byte? = host.chunk.persistentDataContainer.get(enchantmentMiningChunkClaimKey, PersistentDataType.BYTE)
    fun farmingClaim(): Long? = host.chunk.persistentDataContainer.get(enchantmentFarmingChunkClaimKey, PersistentDataType.LONG)
    fun stopNativeCleanup() { cleanupQueue.close(); cleanupScope.close() }

    override fun close() {
        mining.close(); finds.close(); cleanupScheduler.tick()
        stopNativeCleanup()
    }
}
