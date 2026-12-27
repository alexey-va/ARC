package ru.arc.backpacks

import io.kotest.assertions.throwables.shouldThrow
import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.shouldBe
import net.kyori.adventure.nbt.BinaryTagIO
import net.kyori.adventure.nbt.CompoundBinaryTag
import org.bukkit.Material
import org.bukkit.NamespacedKey
import org.bukkit.entity.Player
import org.bukkit.inventory.ItemStack
import org.bukkit.persistence.PersistentDataType
import org.bukkit.plugin.Plugin
import org.mockbukkit.mockbukkit.entity.PlayerMock
import ru.arc.core.Tasks
import ru.arc.core.TestTaskScheduler
import ru.arc.paper.testing.MockBukkitTestRuntime
import ru.arc.paper.playerstate.PaperPlayerDataPersistence
import ru.arc.redis.InMemoryRedis
import ru.arc.redis.RedisOperations
import java.nio.ByteBuffer
import java.nio.file.Files
import java.util.Base64
import java.util.concurrent.CompletableFuture
import java.util.concurrent.CompletionException
import java.util.concurrent.Executor

class BackpackSlotStoreTest : FunSpec({
    test("wearing and swapping two loaded bags use the selected hand even with a full inventory") {
        withSlots { paper, plugin, _ ->
            val player = paper.addPlayer("Exchange")
            val slots = store(plugin, null, "local")
            slots.track(player)
            val items = BackpackItems()
            val first = items.withContents(backpack("bear"), arrayOfNulls<ItemStack>(9).apply {
                this[3] = ItemStack(Material.DIAMOND, 5)
            })
            items.saveCharms(first, arrayOf(BackpackCharm.FALL.item(), null, null))
            val second = backpack("cat")
            items.saveModules(second, arrayOf(null, BackpackModuleType.BUILDER.item(), null, null))
            val ground = backpack("gothic")
            slots.replace(player, BackpackSlots(ground = ground))
            val inventory = player.inventory
            inventory.heldItemSlot = 3
            inventory.setItem(3, first)
            slots.wearFromHand(player, 3, first, null) shouldBe true
            inventory.itemInMainHand.isEmpty shouldBe true
            slots.get(player) shouldBe BackpackSlots(first, ground)
            repeat(36) { inventory.setItem(it, ItemStack(Material.STONE, 64)) }
            inventory.setItem(3, second)
            slots.collect(player, ground = false) shouldBe false
            slots.wearFromHand(player, 3, second, first) shouldBe true
            inventory.itemInMainHand shouldBe first
            slots.get(player) shouldBe BackpackSlots(second, ground)
            slots.wearFromHand(player, 3, second, first) shouldBe false
            inventory.itemInMainHand shouldBe first
            inventory.setItem(11, null)
            slots.collect(player, ground = false) shouldBe true
            inventory.getItem(11) shouldBe second
            slots.get(player) shouldBe BackpackSlots(null, ground)
            slots.close().join()
        }
    }

    test("a stale hand, changed worn item or malformed incoming bag cannot replace the equipped bag") {
        withSlots { paper, plugin, _ ->
            val player = paper.addPlayer("StaleHand")
            val slots = store(plugin, null, "local")
            slots.track(player)
            val first = backpack("bear")
            val second = backpack("cat")
            val inventory = player.inventory
            inventory.heldItemSlot = 3
            inventory.setItem(3, second)
            inventory.setItem(4, second)
            slots.replace(player, BackpackSlots(first))
            slots.wearFromHand(player, 4, second, first) shouldBe false
            slots.wearFromHand(player, 3, second, null) shouldBe false
            slots.wearFromHand(player, 3, first, first) shouldBe false
            slots.wearFromHand(player, 3, second, backpack("gothic")) shouldBe false
            inventory.itemInMainHand shouldBe second
            val broken = second.clone().apply {
                editMeta { it.persistentDataContainer.set(NamespacedKey("arc", "wearable_backpack_modules_v1"),
                    PersistentDataType.BYTE_ARRAY, byteArrayOf(0)) }
            }
            inventory.setItem(3, broken)
            shouldThrow<IllegalArgumentException> { slots.wearFromHand(player, 3, broken, first) }
            inventory.itemInMainHand shouldBe broken
            inventory.getItem(4) shouldBe second
            slots.get(player) shouldBe BackpackSlots(first)
            slots.close().join()
        }
    }

    test("ground collection transfers the exact payload once and never touches either worn slot") {
        withSlots { paper, plugin, clock ->
            val owner = paper.addPlayer("Owner")
            val visitor = paper.addPlayer("Visitor")
            val saves = mutableListOf<Player>()
            val slots = store(plugin, null, "local", PaperPlayerDataPersistence { saves.add(it) })
            slots.track(owner)
            slots.track(visitor)
            val worn = backpack("bear")
            val cargo = BackpackItems().withContents(backpack("cat"), arrayOfNulls<ItemStack>(9).apply {
                this[3] = ItemStack(Material.DIAMOND, 5)
            })
            // Collecting a previously stored bag must not rewrite its historical controls or payload.
            val savedLore = listOf(backpackGesture("ПКМ", "в воздухе — снаряжение"))
            cargo.editMeta { it.lore(savedLore) }
            slots.replace(owner, BackpackSlots(worn, cargo))
            val own = BackpackSlots(backpack("gothic"), backpack("pumpkin"))
            slots.replace(visitor, own)
            fun collect(recheck: Boolean = true): Boolean {
                var result: Boolean? = null
                slots.collectAsAdmin(owner, visitor, { recheck }) { result = it }
                clock.tick()
                return checkNotNull(result)
            }
            collect() shouldBe false
            visitor.addAttachment(plugin, "arc.admin", true)
            visitor.gameMode = org.bukkit.GameMode.SPECTATOR
            collect() shouldBe false
            visitor.gameMode = org.bukkit.GameMode.CREATIVE
            collect(recheck = false) shouldBe false
            repeat(36) { visitor.inventory.setItem(it, ItemStack(Material.STONE)) }
            collect() shouldBe false
            slots.get(owner) shouldBe BackpackSlots(worn, cargo)
            visitor.inventory.setItem(12, null)
            collect() shouldBe true
            saves.isEmpty() shouldBe true
            visitor.inventory.getItem(12) shouldBe cargo
            visitor.inventory.getItem(12)?.lore() shouldBe savedLore
            slots.get(owner) shouldBe BackpackSlots(worn, null)
            slots.get(visitor) shouldBe own
            visitor.inventory.setItem(11, null)
            collect() shouldBe false
            visitor.inventory.getItem(11) shouldBe null
            slots.collect(visitor, true) shouldBe true
            visitor.inventory.getItem(11) shouldBe own.ground
            slots.get(visitor) shouldBe own.copy(ground = null)
            clock.tick(7200)
            plugin.dataFolder.resolve("backpack-pickups").listFiles()!!.isEmpty() shouldBe true
            slots.close().join()
        }
    }

    test("unconfirmed staff pickup retains a recovery record without replaying it") {
        withSlots { paper, plugin, clock ->
            val owner = paper.addPlayer("Source")
            val admin = paper.addPlayer("Staff")
            admin.addAttachment(plugin, "arc.admin", true)
            val local = store(plugin, null, "local", receipt = { who, _, _ -> { check(who != admin) } })
            local.track(owner)
            val cargo = backpack("pumpkin")
            local.replace(owner, BackpackSlots(ground = cargo))
            val checkpoint = NamespacedKey(plugin, "wearable_backpack_slots_v1")
            val before = owner.persistentDataContainer.get(checkpoint, PersistentDataType.BYTE_ARRAY)!!
            var moved = false
            local.collectAsAdmin(owner, admin, { true }) { moved = it }
            clock.tick(7202)
            moved shouldBe true
            val record = plugin.dataFolder.resolve("backpack-pickups").listFiles()!!.single()
            record.name.startsWith("${owner.uniqueId}-initial_${admin.uniqueId}-") shouldBe true
            ru.arc.paper.playerstate.NativePaperItemStackBinaryCodec.decodeItems(record.readBytes()).single() shouldBe cargo
            local.get(owner) shouldBe BackpackSlots()
            admin.inventory.getItem(0) shouldBe cargo
            admin.inventory.getItem(1) shouldBe null
            local.close().join()
            val delivered = store(plugin, null, "local")
            delivered.track(owner)
            delivered.get(owner) shouldBe BackpackSlots()
            delivered.close().join()
            // Only the recipient was saved. The old owner checkpoint must not pay out again.
            owner.persistentDataContainer.set(checkpoint, PersistentDataType.BYTE_ARRAY, before)
            owner.persistentDataContainer.remove(NamespacedKey(plugin, "last_staff_pickup"))
            val recovered = store(plugin, null, "local")
            recovered.track(owner)
            recovered.get(owner) shouldBe null
            recovered.collect(owner, true) shouldBe false
            recovered.close().join()
        }
    }

    test("the fourth page, sockets and a second placed bag arrive in the same handoff") {
        withSlots { paper, plugin, clock ->
            val redis = SlotRedis()
            val spawn = store(plugin, redis, "spawn")
            val survival = store(plugin, redis, "survival")
            val source = paper.addPlayer("PackTransfer")
            val target = PlayerMock(paper.server, source.name, source.uniqueId)
            val items = BackpackItems { ItemStack(Material.PAPER) }
            val kind = BackpackKind(BackpackDesign.CAT, BackpackTier.SIX)
            val cargo = arrayOfNulls<ItemStack>(108).apply {
                this[0] = ItemStack(Material.DIAMOND, 3)
                this[107] = ItemStack(Material.EMERALD, 5)
            }
            val worn = checkNotNull(items.create(kind, cargo))
            val charms = arrayOf(BackpackCharm.STEP.item(), null, BackpackCharm.WATER.item())
            items.saveCharms(worn, charms)
            val ground = backpack("bear")
            val point = BackpackPlacement("spawn", source.world.uid, source.world.name, -9, 63, 23, 64, 51f)
            point.mark(ground)
            spawn.track(source)
            clock.tick()
            spawn.replace(source, BackpackSlots(worn, ground))
            spawn.quit(source)
            clock.tick()
            survival.track(target)
            clock.tick()
            val received = checkNotNull(survival.get(target))
            val arrived = checkNotNull(received.worn)
            items.kind(arrived) shouldBe kind
            items.contents(arrived, kind).toList() shouldBe cargo.toList()
            items.charms(arrived).map(BackpackCharm::of) shouldBe listOf(BackpackCharm.STEP, null, BackpackCharm.WATER)
            BackpackPlacement.read(received.ground) shouldBe point
            spawn.get(source) shouldBe null
            survival.close().join()
            spawn.close().join()
        }
    }

    test("foreign backend waits for the quit save and receives the latest two slots exactly once") {
        withSlots { paper, plugin, clock ->
            val redis = SlotRedis()
            val spawn = store(plugin, redis, "spawn")
            var arrivals = 0
            val survival = store(plugin, redis, "survival") { arrivals++ }
            val source = paper.addPlayer("Traveller")
            val destination = PlayerMock(paper.server, source.name, source.uniqueId)
            val items = BackpackItems()
            val cargo = ItemStack(Material.DIAMOND, 3)
            val contents = arrayOfNulls<ItemStack>(9).apply { this[7] = cargo }
            val worn = items.withContents(backpack("bear"), contents)
            val ground = backpack("cat")
            val contentKey = NamespacedKey("arc", "wearable_backpack_contents_v1")
            val bytes = worn.persistentDataContainer.get(contentKey, PersistentDataType.BYTE_ARRAY)!!
            fun assertWorn(delivered: ItemStack) {
                items.kind(delivered) shouldBe items.kind(worn)
                val data = delivered.persistentDataContainer.get(contentKey, PersistentDataType.BYTE_ARRAY)!!
                data.contentEquals(bytes) shouldBe true
                items.contents(delivered, items.kind(delivered)!!).toList() shouldBe contents.toList()
            }

            spawn.track(source)
            spawn.get(source) shouldBe null
            clock.tick()
            spawn.get(source) shouldBe BackpackSlots()
            spawn.replace(source, BackpackSlots(worn, ground))
            spawn.get(source)!!.worn!!.amount = 2
            spawn.get(source)!!.worn!!.amount shouldBe 1
            survival.track(destination)
            clock.tick()
            survival.get(destination) shouldBe null
            redis.loseNextReply = true
            spawn.quit(source)
            spawn.get(source) shouldBe null
            redis.value(source).split('|')[1] shouldBe "spawn"
            clock.tick(20)
            arrivals shouldBe 1
            val arrived = survival.get(destination)!!
            items.kind(arrived.ground) shouldBe items.kind(ground)
            assertWorn(arrived.worn!!)

            // The older spawn PDC must not put a withdrawn ground bag back on the return trip.
            spawn.track(source)
            clock.tick()
            spawn.get(source) shouldBe null
            survival.replace(destination, BackpackSlots(worn))
            survival.close().join()
            clock.tick(20)
            val returned = spawn.get(source)!!
            returned.ground shouldBe null
            assertWorn(returned.worn!!)
            spawn.close().join()
        }
    }

    test("a source backend finishes the detached quit write after Redis recovers") {
        withSlots { paper, plugin, clock ->
            val redis = SlotRedis()
            val spawn = store(plugin, redis, "spawn")
            val survival = store(plugin, redis, "survival")
            val source = paper.addPlayer("Delayed")
            val destination = PlayerMock(paper.server, source.name, source.uniqueId)
            val bag = backpack("gothic")
            spawn.track(source)
            clock.tick()
            spawn.replace(source, BackpackSlots(ground = bag))
            redis.offline = true
            spawn.quit(source)
            survival.track(destination)
            clock.tick(45)
            survival.get(destination) shouldBe null
            redis.value(source).split('|')[1] shouldBe "spawn"
            redis.offline = false
            clock.tick(200)
            survival.get(destination) shouldBe BackpackSlots(ground = bag)
            spawn.close().join()
            survival.close().join()
        }
    }

    test("a pending successful checkout releases on shutdown without a native callback or another tick") {
        withSlots { paper, plugin, clock ->
            val redis = SlotRedis()
            val ack = CompletableFuture<Void>()
            redis.holdNextReply = ack
            val source = paper.addPlayer("Closing")
            val store = store(plugin, redis, "spawn") { error("late native admission") }
            store.track(source)
            store.get(source) shouldBe null
            store.quit(source)
            val drain = store.close()
            drain.isDone shouldBe false
            ack.complete(null)
            drain.join()
            redis.value(source).split('|')[1] shouldBe ""
            clock.tick(20)
            store.get(source) shouldBe null
        }
    }

    test("a player who leaves the recovered backend during the initial Redis outage still gets a handoff") {
        withSlots { paper, plugin, clock ->
            val redis = SlotRedis()
            val crashed = store(plugin, redis, "spawn")
            val player = paper.addPlayer("Reconnect")
            val replacement = PlayerMock(paper.server, player.name, player.uniqueId)
            val destination = PlayerMock(paper.server, player.name, player.uniqueId)
            val bag = backpack("cat")
            crashed.track(player)
            clock.tick()
            crashed.replace(player, BackpackSlots(bag))
            player.persistentDataContainer.copyTo(replacement.persistentDataContainer, true)
            val origin = store(plugin, redis, "spawn")
            val survival = store(plugin, redis, "survival")
            redis.offline = true
            origin.track(replacement)
            clock.tick()
            origin.get(replacement) shouldBe null
            origin.quit(replacement)
            survival.track(destination)
            clock.tick(25)
            redis.offline = false
            clock.tick(200)
            survival.get(destination) shouldBe BackpackSlots(bag)
            crashed.close().join()
            origin.close().join()
            survival.close().join()
        }
    }

    test("crash recovery needs matching node and PDC, and a delayed old owner cannot overwrite its successor") {
        withSlots { paper, plugin, clock ->
            val redis = SlotRedis().apply { loseNextReply = true }
            val original = store(plugin, redis, "spawn")
            val player = paper.addPlayer("Recovery")
            val recoveredPlayer = PlayerMock(paper.server, player.name, player.uniqueId)
            val foreign = store(plugin, redis, "survival")
            val missing = store(plugin, redis, "spawn")
            val worn = backpack("cat")
            original.track(player)
            clock.tick()
            original.replace(player, BackpackSlots(worn))
            missing.track(recoveredPlayer)
            foreign.track(player)
            clock.tick(6)
            missing.get(recoveredPlayer) shouldBe null
            foreign.get(player) shouldBe null
            missing.close().join()
            foreign.close().join()

            player.persistentDataContainer.copyTo(recoveredPlayer.persistentDataContainer, true)
            val recovered = store(plugin, redis, "spawn")
            recovered.track(recoveredPlayer)
            clock.tick()
            recovered.get(recoveredPlayer) shouldBe BackpackSlots(worn)
            val successor = redis.value(player)
            original.close().join()
            redis.value(player) shouldBe successor
            recovered.replace(recoveredPlayer, BackpackSlots(ground = worn))
            recovered.close().join()
            val destination = store(plugin, redis, "survival")
            destination.track(player)
            clock.tick()
            destination.get(player) shouldBe BackpackSlots(ground = worn)
            destination.close().join()
        }
    }

    test("Redis failures, missing fenced state, conflicting checkpoints and malformed lengths stay closed") {
        withSlots { paper, plugin, clock ->
            val redis = SlotRedis().apply { offline = true }
            val source = store(plugin, redis, "spawn")
            val player = paper.addPlayer("Corruption")
            source.track(player)
            clock.tick()
            source.get(player) shouldBe null
            redis.offline = false
            clock.tick(20)
            source.get(player) shouldBe BackpackSlots()
            source.replace(player, BackpackSlots(backpack("cat")))
            source.close().join()
            val free = redis.value(player)
            redis.base.setHash(HASH, emptyMap())
            val noRecord = store(plugin, redis, "spawn")
            noRecord.track(player)
            clock.tick()
            noRecord.get(player) shouldBe null
            redis.base.getHash(HASH).isEmpty() shouldBe true
            noRecord.close().join()

            val empty = ItemStack.serializeItemsAsBytes(arrayOfNulls<ItemStack>(2))
            val malformed = ByteBuffer.allocate(9).put(1).putInt(2).putInt(Int.MAX_VALUE).array()
            for (bytes in listOf(empty, malformed)) {
                val bad = free.substringBeforeLast('|') + "|" + Base64.getEncoder().encodeToString(bytes)
                redis.base.setHash(HASH, mapOf(player.uniqueId.toString() to bad))
                val conflict = store(plugin, redis, "spawn")
                conflict.track(player)
                clock.tick()
                conflict.get(player) shouldBe null
                conflict.close().join()
                redis.value(player) shouldBe bad
            }
            shouldThrow<IllegalArgumentException> { validateBackpackItemFrame(empty + 1.toByte(), 2, 1024) }
        }
    }

    test("explicit local storage restores the native checkpoint and never opens a fenced network copy") {
        withSlots { paper, plugin, clock ->
            val local = store(plugin, null, "local")
            val player = paper.addPlayer("Local")
            val ground = backpack("pumpkin")
            local.track(player)
            local.get(player) shouldBe BackpackSlots()
            local.replace(player, BackpackSlots(ground = ground))
            local.quit(player)
            local.track(player)
            local.get(player) shouldBe BackpackSlots(ground = ground)
            shouldThrow<IllegalArgumentException> { local.replace(player, BackpackSlots(ItemStack(Material.STONE))) }
            local.get(player) shouldBe BackpackSlots(ground = ground)
            local.close().join()

            val shared = store(plugin, SlotRedis(), "spawn")
            shared.track(player)
            clock.tick()
            shared.get(player) shouldBe BackpackSlots(ground = ground)
            shared.close().join()
            val fenced = store(plugin, null, "local")
            fenced.track(player)
            fenced.get(player) shouldBe null
            fenced.close().join()
        }
    }

    test("stop saves dirty online players before release; a thrown or silently failed disk write retains ownership") {
        withSlots { paper, plugin, clock ->
            val directory = Files.createTempDirectory("backpack-playerdata")
            try {
                val redis = SlotRedis()
                val saved = mutableListOf<String>()
                val key = NamespacedKey(plugin, "wearable_backpack_save")
                val persist = PaperPlayerDataPersistence { player ->
                    saved += player.name
                    when (player.name) {
                        "Thrown" -> error("Native save rejected")
                        "Silent" -> Unit // Paper logs an I/O failure and returns normally.
                        else -> {
                            val nonce = player.persistentDataContainer.get(key, PersistentDataType.STRING)!!
                            val values = CompoundBinaryTag.builder().putString(key.toString(), nonce).build()
                            val root = CompoundBinaryTag.builder().put("BukkitValues", values).build()
                            BinaryTagIO.writer().write(root, directory.resolve("${player.uniqueId}.dat"), BinaryTagIO.Compression.GZIP)
                        }
                    }
                }
                val store = store(plugin, redis, "spawn", persist, { player, name, nonce ->
                    val file = directory.resolve("${player.uniqueId}.dat")
                    val verify = { verifyBackpackSave(file, name.toString(), nonce) }
                    verify
                })
                val players = listOf("Saved", "Silent", "Thrown", "Clean").map(paper::addPlayer)
                val leaving = paper.addPlayer("Leaving")
                store.track(leaving)
                players.forEach(store::track)
                clock.tick()
                players.take(3).forEach { store.replace(it, BackpackSlots(backpack("bear"))) }
                store.replace(leaving, BackpackSlots(backpack("cat")))
                store.quit(leaving)
                saved.isEmpty() shouldBe true
                redis.value(leaving).split('|')[1] shouldBe "spawn"
                persist.persist(leaving) // The enclosing vanilla quit saves after the event.
                clock.tick()
                redis.value(leaving).split('|')[1] shouldBe ""
                // A previous valid NBT file exists; it cannot confirm the new save.
                val old = CompoundBinaryTag.builder().put("BukkitValues", CompoundBinaryTag.builder()
                    .putString(key.toString(), "previous").build()).build()
                BinaryTagIO.writer().write(old, directory.resolve("${players[1].uniqueId}.dat"), BinaryTagIO.Compression.GZIP)
                shouldThrow<CompletionException> { store.close().join() }
                saved.toSet() shouldBe setOf("Leaving", "Saved", "Silent", "Thrown")
                players.map { redis.value(it).split('|')[1] } shouldBe listOf("", "spawn", "spawn", "")
            } finally {
                Files.list(directory).use { it.forEach(Files::deleteIfExists) }
                Files.deleteIfExists(directory)
            }
        }
    }
})

private const val HASH = "arc:wearable-backpack-slots:v1"

private fun withSlots(block: (MockBukkitTestRuntime, Plugin, TestTaskScheduler) -> Unit) {
    MockBukkitTestRuntime.open().use { paper ->
        val scheduler = TestTaskScheduler()
        Tasks.withScheduler(scheduler) { block(paper, paper.createSimplePlugin("BackpackSlotTest"), scheduler) }
    }
}

private fun store(
    plugin: Plugin, redis: RedisOperations?, node: String,
    persistence: PaperPlayerDataPersistence = PaperPlayerDataPersistence {},
    receipt: (Player, NamespacedKey, String) -> () -> Unit = { _, _, _ -> {} },
    onReady: (Player) -> Unit = {},
) =
    BackpackSlotStore(plugin, redis, node, Executor { it.run() }, { task ->
        task()
        CompletableFuture.completedFuture(Unit)
    }, persistence, receipt, onReady)

private fun backpack(design: String) = ItemStack(Material.PAPER).apply {
    editMeta {
        it.persistentDataContainer.set(NamespacedKey("arc", "wearable_backpack_design"), PersistentDataType.STRING, design)
        it.persistentDataContainer.set(NamespacedKey("arc", "wearable_backpack_tier"), PersistentDataType.INTEGER, 0)
    }
}

private class SlotRedis(val base: InMemoryRedis = InMemoryRedis()) : RedisOperations by base {
    var offline = false
    var loseNextReply = false
    var holdNextReply: CompletableFuture<Void>? = null

    fun value(player: Player) = base.getHash(HASH).getValue(player.uniqueId.toString())

    override fun loadMapEntries(key: String, vararg mapKeys: String): CompletableFuture<List<String?>> =
        if (offline) CompletableFuture.failedFuture(IllegalStateException("Disconnected"))
        else CompletableFuture.completedFuture(base.loadMapEntries(key, *mapKeys).join())

    override fun compareAndSetMapEntry(
        key: String, mapKey: String, expectedValue: String?, replacementValue: String?,
    ): CompletableFuture<Boolean> {
        if (offline) return CompletableFuture.failedFuture(IllegalStateException("Disconnected"))
        val applied = base.compareAndSetMapEntry(key, mapKey, expectedValue, replacementValue).join()
        if (applied && loseNextReply) {
            loseNextReply = false
            return CompletableFuture.failedFuture(IllegalStateException("Lost acknowledgement"))
        }
        holdNextReply?.let { gate ->
            holdNextReply = null
            return gate.thenApply { applied }
        }
        return CompletableFuture.completedFuture(applied)
    }
}
