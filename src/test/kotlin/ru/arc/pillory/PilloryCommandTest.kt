package ru.arc.pillory

import io.kotest.core.spec.style.FreeSpec
import io.kotest.matchers.shouldBe
import io.mockk.every
import io.mockk.mockk
import io.mockk.verify
import net.kyori.adventure.text.Component
import org.bukkit.Server
import org.bukkit.command.Command
import org.bukkit.metadata.FixedMetadataValue
import org.bukkit.permissions.PermissionDefault
import org.bukkit.plugin.PluginDescriptionFile
import org.bukkit.plugin.ServicePriority
import ru.arc.ARC
import ru.arc.core.Tasks
import ru.arc.core.TestTaskScheduler
import ru.arc.origin.api.ArcOriginPillory
import ru.arc.origin.api.ArcOriginPillory.Result
import ru.arc.paper.testing.MockBukkitTestRuntime
import ru.arc.paper.testing.failOnUnsupportedMockBukkitOperation
import ru.arc.redis.InMemoryRedis
import ru.arc.redis.ServerIdentity
import ru.arc.util.Common
import ru.arc.xserver.PluginMessenger
import ru.arc.xserver.playerlist.PlayerManager
import java.util.UUID

class PilloryCommandTest : FreeSpec({
    "only the three classic backends expose the operator-only command" {
        val resource = requireNotNull(PilloryCommandTest::class.java.classLoader.getResourceAsStream("plugin.yml"))
        val descriptor = resource.bufferedReader().use(::PluginDescriptionFile)
        descriptor.commands.getValue("pillory")["permission"] shouldBe PilloryCommand.PERMISSION
        descriptor.permissions.single { it.name == PilloryCommand.PERMISSION }.default shouldBe PermissionDefault.OP
        listOf("spawn", "survival", "parkour").all(PilloryModule::supported) shouldBe true
        listOf(null, "dev", "test-node", "Spawn").any(PilloryModule::supported) shouldBe false
    }

    "exact visible local names are canonicalized, hidden players stay indistinguishable from offline players" {
        failOnUnsupportedMockBukkitOperation {
            MockBukkitTestRuntime.open().use { paper ->
                val plugin = paper.createSimplePlugin("Origin")
                val admin = paper.addPlayer("Moderator")
                val target = paper.addPlayer("RealName")
                val service = RecordingPillory()
                paper.server.servicesManager.register(ArcOriginPillory::class.java, service, plugin, ServicePriority.Normal)
                val command = mockk<Command>()
                fun execute(vararg args: String) = PilloryCommand.onCommand(admin, command, "pillory", arrayOf(*args))
                fun complete(vararg args: String) = PilloryCommand.onTabComplete(admin, command, "pillory", arrayOf(*args))
                val previous = ARC.serverName
                try {
                    ARC.serverName = "spawn"
                    PilloryModule.init()
                    complete("") shouldBe emptyList()
                    execute("stocks", "RealName", "Флуд")
                    service.calls.size shouldBe 0
                    admin.addAttachment(plugin, PilloryCommand.PERMISSION, true)
                    complete("s") shouldBe listOf("stocks", "spin")
                    complete("d") shouldBe listOf("dunk")
                    complete("stocks", "rea") shouldBe listOf("RealName")
                    execute("cage", "realname", "Обман", "на", "торгах")
                    service.calls.single() shouldBe Call("Moderator", listOf("cage", "RealName", "Обман", "на", "торгах"), target.uniqueId)
                    admin.nextComponentMessage() shouldBe Component.text(service.reply.message())
                    target.setMetadata("vanished", FixedMetadataValue(plugin, true))
                    complete("stocks", "rea") shouldBe emptyList()
                    execute("stocks", "realname", "Флуд")
                    service.calls.last() shouldBe Call("Moderator", listOf("stocks", "realname", "Флуд"), null)
                    target.disconnect()
                    execute("stocks", "realname", "Флуд")
                    service.calls.last() shouldBe service.calls[1]
                    execute("release", "RealName")
                    service.calls.last() shouldBe Call("Moderator", listOf("release", "RealName"), null)
                    PilloryCommand.onCommand(paper.server.consoleSender, command, "pillory", arrayOf("list"))
                    service.calls.last() shouldBe Call("CONSOLE", listOf("list"), null)
                    paper.server.servicesManager.unregister(ArcOriginPillory::class.java, service)
                    execute("list")
                    service.calls.size shouldBe 5
                } finally {
                    PilloryModule.shutdown()
                    ARC.serverName = previous
                }
            }
        }
    }

    "Tab uses verified public names from both other backends, and the same roster can precede the proxy" {
        failOnUnsupportedMockBukkitOperation {
            MockBukkitTestRuntime.open().use { paper ->
                val scheduler = TestTaskScheduler()
                val moderator = paper.addPlayer("Moderator")
                val plugin = paper.createSimplePlugin("Origin")
                val hidden = paper.addPlayer("NetHidden")
                hidden.setMetadata("vanished", FixedMetadataValue(plugin, true))
                val command = mockk<Command>()
                fun complete(vararg args: String) = PilloryCommand.onTabComplete(moderator, command, "pillory", arrayOf(*args))
                val proxySnapshot = PlayerManager.getPlayerUuids().mapNotNull(PlayerManager::getPlayerData)
                val target = PilloryMember(UUID.randomUUID(), "NetSurvival")
                val other = PilloryMember(UUID.randomUUID(), "NetParkour")
                val redis = InMemoryRedis(ServerIdentity { "spawn" })
                fun announce(server: String, vararg players: PilloryMember) {
                    val roster = PilloryRoster(server, System.currentTimeMillis(), players.toList())
                    redis.simulateExternalMessage(PilloryDirectory.CHANNEL, PilloryDirectory.codec.encode(roster), server)
                    scheduler.executeImmediate()
                }
                Tasks.withScheduler(scheduler) {
                    try {
                        PilloryModule.start(paper.server, "spawn", redis)
                        PlayerManager.readMessage(Common.gson.toJson(listOf(
                            PlayerManager.PlayerData("NetPrivate", "survival", UUID.randomUUID(), 1),
                        )))
                        announce("survival", target, PilloryMember(hidden.uniqueId, hidden.name))
                        announce("parkour", other)
                        complete("net") shouldBe emptyList()
                        complete("release", "net") shouldBe emptyList()
                        moderator.addAttachment(plugin, PilloryCommand.PERMISSION, true)
                        complete("net") shouldBe listOf("NetParkour", "NetSurvival")
                        for (action in PilloryCommand.assignments + "release") {
                            complete(action, "nEt") shouldBe listOf("NetParkour", "NetSurvival")
                        }
                        fun lookup() {
                            PilloryModule.execute(moderator, listOf("dunk", "netsurvival", "Флуд"), "ru")
                            scheduler.executeImmediate()
                            val request = redis.packet()
                            request.action shouldBe PilloryAction.TARGET
                            request.destination shouldBe "survival"
                            request.playerId shouldBe target.id.toString()
                        }
                        lookup()
                        PlayerManager.readMessage(Common.gson.toJson(listOf(
                            PlayerManager.PlayerData(target.name, "parkour", target.id, 1),
                        )))
                        lookup()
                        val sent = redis.getPublishedMessages().size
                        PlayerManager.readMessage(Common.gson.toJson(listOf(
                            PlayerManager.PlayerData(target.name, "parkour", UUID.randomUUID(), 1),
                        )))
                        PilloryModule.execute(moderator, listOf("stocks", "netsurvival", "Флуд"), "ru")
                        scheduler.executeImmediate()
                        redis.getPublishedMessages().size shouldBe sent
                    } finally {
                        PilloryModule.shutdown()
                        PlayerManager.readMessage(Common.gson.toJson(proxySnapshot))
                    }
                }
                redis.listenerCount(PilloryDirectory.CHANNEL) shouldBe 0
                scheduler.timerCount() shouldBe 0
            }
        }
    }

    "an old roster yields to a newer proxy route only after an explicit session miss" {
        failOnUnsupportedMockBukkitOperation {
            MockBukkitTestRuntime.open().use { paper ->
                val scheduler = TestTaskScheduler()
                val moderator = paper.addPlayer("Moderator")
                val target = paper.addPlayer("RealName")
                val plugin = paper.createSimplePlugin("Origin")
                moderator.addAttachment(plugin, PilloryCommand.PERMISSION, true)
                val service = RecordingPillory()
                paper.server.servicesManager.register(ArcOriginPillory::class.java, service, plugin, ServicePriority.Normal)
                val spawnServer = mockk<Server>()
                every { spawnServer.getPlayerExact("realname") } returns null
                every { spawnServer.getPlayer(moderator.uniqueId) } returns moderator
                every { spawnServer.servicesManager } returns paper.server.servicesManager
                val oldServer = mockk<Server>()
                var present = false
                every { oldServer.getPlayer(target.uniqueId) } answers { target.takeIf { present } }
                every { oldServer.getPlayerExact("realname") } answers { target.takeIf { present } }
                every { oldServer.getPlayerExact("Moderator") } returns moderator
                val source = InMemoryRedis(ServerIdentity { "spawn" })
                val old = InMemoryRedis(ServerIdentity { "survival" })
                val current = InMemoryRedis(ServerIdentity { "parkour" })
                val previous = PlayerManager.getPlayerUuids().mapNotNull(PlayerManager::getPlayerData)
                fun flush() = repeat(3) { scheduler.executeImmediate() }
                fun targets() = source.getPublishedMessages().map { PilloryWire.codec.decode(it.message) }
                    .filter { it.action == PilloryAction.TARGET && it.replyTo == null }
                try {
                    PlayerManager.readMessage(Common.gson.toJson(listOf(
                        PlayerManager.PlayerData(target.name, "parkour", target.uniqueId, 1),
                    )))
                    Tasks.withScheduler(scheduler) {
                        PilloryRuntime(spawnServer, "spawn", source).use { admin ->
                            PilloryRuntime(oldServer, "survival", old).use {
                                PilloryRuntime(paper.server, "parkour", current).use {
                                    var timestamp = 0L
                                    fun begin(): PilloryPacket {
                                        timestamp = maxOf(timestamp + 1, System.currentTimeMillis())
                                        val snapshot = PilloryRoster("survival", timestamp, listOf(PilloryMember(target.uniqueId, target.name)))
                                        source.simulateExternalMessage(PilloryDirectory.CHANNEL, PilloryDirectory.codec.encode(snapshot), "survival")
                                        flush()
                                        admin.execute(moderator, listOf("stocks", "realname", "Флуд"), "ru")
                                        flush()
                                        return targets().last().also { it.destination shouldBe "survival" }
                                    }
                                    val first = begin()
                                    old.deliver(first)
                                    flush()
                                    old.packet().replyTo shouldBe first.id
                                    service.calls.size shouldBe 0
                                    source.deliver(old.packet())
                                    flush()
                                    val second = targets().last()
                                    (second.id != first.id) shouldBe true
                                    second shouldBe first.copy(id = second.id, destination = "parkour")
                                    current.deliver(second)
                                    flush()
                                    source.deliver(current.packet())
                                    flush()
                                    current.deliver(source.packet())
                                    flush()
                                    source.deliver(current.packet())
                                    flush()
                                    service.calls.single() shouldBe Call("Moderator", listOf("stocks", target.name, "Флуд"), target.uniqueId)
                                    targets().size shouldBe 2
                                    moderator.nextComponentMessage() shouldBe Component.text(service.reply.message())

                                    // A hidden session goes straight to the normal unresolved response.
                                    present = true
                                    target.setMetadata("vanished", FixedMetadataValue(plugin, true))
                                    service.reply = Result(false, "")
                                    old.deliver(begin())
                                    flush()
                                    old.packet().action shouldBe PilloryAction.EXECUTE
                                    old.packet().playerId shouldBe null
                                    source.deliver(old.packet())
                                    flush()
                                    old.deliver(source.packet())
                                    flush()
                                    source.deliver(old.packet())
                                    flush()
                                    targets().size shouldBe 3
                                    service.calls.size shouldBe 2

                                    // A late miss after timeout cannot send a second TARGET.
                                    present = false
                                    old.deliver(begin())
                                    flush()
                                    val late = old.packet()
                                    scheduler.advanceMs(PilloryWire.TIMEOUT_MS)
                                    flush()
                                    source.deliver(late)
                                    flush()
                                    targets().size shouldBe 4
                                    service.calls.size shouldBe 2
                                }
                            }
                        }
                    }
                } finally {
                    PlayerManager.readMessage(Common.gson.toJson(previous))
                }
            }
        }
    }

    "a pending transfer retries quickly even after local delivery and stops when the reservation ends" {
        activeChecks {
            enableSpawn()
            local.redirectIfActive(player, pendingTransfer = true)
            flush()
            val first = host.packet()
            answer()
            transfers shouldBe 1
            advance(1_999)
            host.getPublishedMessages().size shouldBe 1
            advance(1)
            host.packet().action shouldBe PilloryAction.ACTIVE
            (host.packet().id != first.id) shouldBe true
            transfers shouldBe 1
            answer()
            transfers shouldBe 2
            service.active = null
            advance(4_000)
            answer()
            transfers shouldBe 2
            scheduler.pendingCount() shouldBe 0
        }
    }

    "pending transfers are bounded and the retry belongs to the original connection" {
        activeChecks {
            enableSpawn()
            accepted = false
            local.redirectIfActive(player, pendingTransfer = true)
            flush()
            answer()
            for (delay in listOf(2_000L, 4_000L, 6_000L)) {
                advance(delay)
                answer()
            }
            transfers shouldBe 4
            scheduler.pendingCount() shouldBe 0
            local.redirectIfActive(player, pendingTransfer = true)
            flush()
            answer()
            player.disconnect()
            advance(2_000)
            host.getPublishedMessages().size shouldBe 5
            scheduler.pendingCount() shouldBe 0
        }
    }

    "a rejoin still on Survival after an accepted Connect retries only with fresh confirmation" {
        activeChecks {
            enableSpawn()
            checkJoin()
            answer()
            transfers shouldBe 1
            for ((index, delay) in listOf(10_000L, 30_000L, 60_000L).withIndex()) {
                val previous = host.packet()
                advance(delay - 1)
                host.getPublishedMessages().size shouldBe index + 1
                advance(1)
                host.getPublishedMessages().size shouldBe index + 2
                val request = host.packet()
                request.action shouldBe PilloryAction.ACTIVE
                request.playerId shouldBe player.uniqueId.toString()
                (request.id != previous.id) shouldBe true
                transfers shouldBe index + 1
                answer()
                transfers shouldBe index + 2
            }
            scheduler.pendingCount() shouldBe 0
        }
    }

    "a rejoin that left Survival after Connect never requests a second transfer" {
        activeChecks {
            enableSpawn()
            checkJoin()
            answer()
            transfers shouldBe 1
            player.disconnect()
            advance(10_000)
            host.getPublishedMessages().size shouldBe 1
            scheduler.pendingCount() shouldBe 0
        }
    }

    "Spawn can finish starting after a join, and a subsequent release retires the retry" {
        activeChecks {
            checkJoin()
            val original = host.packet()
            answer()
            transfers shouldBe 0
            scheduler.pendingCount() shouldBe 1
            advance(9_999)
            host.getPublishedMessages().size shouldBe 1
            enableSpawn()
            advance(1)
            host.getPublishedMessages().size shouldBe 2
            (host.packet().id != original.id) shouldBe true
            answer()
            transfers shouldBe 1
            scheduler.pendingCount() shouldBe 1
            service.active = null
            advance(30_000)
            host.getPublishedMessages().size shouldBe 3
            answer()
            scheduler.pendingCount() shouldBe 0
            transfers shouldBe 1
        }
    }

    "a missing or failed transfer route must recheck the sentence, stopping after release" {
        activeChecks {
            enableSpawn()
            ARC.pluginMessenger = null
            checkJoin()
            answer()
            advance(10_000)
            host.getPublishedMessages().size shouldBe 2
            ARC.pluginMessenger = messenger
            accepted = false
            answer()
            transfers shouldBe 1
            service.active = null
            advance(30_000)
            host.getPublishedMessages().size shouldBe 3
            answer()
            scheduler.pendingCount() shouldBe 0
            transfers shouldBe 1
        }
    }

    "lost ACTIVE replies permit only three retries and never transfer without confirmation" {
        activeChecks {
            checkJoin()
            listOf(10_000L, 30_000L, 60_000L).forEachIndexed { index, pause ->
                advance(PilloryWire.TIMEOUT_MS)
                advance(pause)
                host.getPublishedMessages().size shouldBe index + 2
            }
            advance(PilloryWire.TIMEOUT_MS)
            scheduler.pendingCount() shouldBe 0
            transfers shouldBe 0
        }
    }

    "leaving invalidates the delayed check and closing cancels it even for a connected player" {
        activeChecks {
            checkJoin()
            advance(PilloryWire.TIMEOUT_MS)
            player.disconnect()
            advance(10_000)
            host.getPublishedMessages().size shouldBe 1
            scheduler.pendingCount() shouldBe 0
            local.redirectIfActive(paper.addPlayer("Next"))
            flush()
            advance(PilloryWire.TIMEOUT_MS)
            scheduler.pendingCount() shouldBe 1
            local.close()
            scheduler.pendingCount() shouldBe 0
            advance(90_000)
            host.getPublishedMessages().size shouldBe 2
            transfers shouldBe 0
        }
    }

    "a Survival moderator targets Parkour, only a fresh Spawn reservation moves the exact connection" {
        failOnUnsupportedMockBukkitOperation {
            MockBukkitTestRuntime.open().use { paper ->
                val scheduler = TestTaskScheduler()
                val moderator = paper.addPlayer("Moderator")
                val target = paper.addPlayer("RealName")
                val actorServer = mockk<Server>()
                every { actorServer.getPlayerExact("realname") } returns null
                every { actorServer.getPlayer(moderator.uniqueId) } returns moderator
                val plugin = paper.createSimplePlugin("Origin")
                moderator.addAttachment(plugin, PilloryCommand.PERMISSION, true)
                val service = RecordingPillory().apply { reply = Result(true, "Ожидает перевода.") }
                paper.server.servicesManager.register(ArcOriginPillory::class.java, service, plugin, ServicePriority.Normal)
                val messenger = mockk<PluginMessenger>()
                every { messenger.sendPlayerToServer(any(), "spawn") } returns true
                val previous = ARC.pluginMessenger
                val snapshot = PlayerManager.getPlayerUuids().mapNotNull(PlayerManager::getPlayerData)
                val source = InMemoryRedis(ServerIdentity { "survival" })
                val host = InMemoryRedis(ServerIdentity { "parkour" })
                val spawn = InMemoryRedis(ServerIdentity { "spawn" })
                fun flush() = repeat(3) { scheduler.executeImmediate() }
                try {
                    ARC.pluginMessenger = messenger
                    PlayerManager.readMessage(Common.gson.toJson(listOf(PlayerManager.PlayerData(target.name, "parkour", target.uniqueId, 1))))
                    Tasks.withScheduler(scheduler) {
                        PilloryRuntime(actorServer, "survival", source).use { admin ->
                            PilloryRuntime(paper.server, "parkour", host).use { parkour ->
                                PilloryRuntime(paper.server, "spawn", spawn).use {
                                    admin.execute(moderator, listOf("hanging", "realname", "5", "Флуд"), "ru")
                                    flush()
                                    val lookup = source.packet()
                                    lookup.destination shouldBe "parkour"
                                    host.deliver(lookup)
                                    flush()
                                    spawn.deliver(host.packet())
                                    flush()
                                    service.calls.single() shouldBe Call("Moderator", listOf("hanging", "RealName", "5", "Флуд"), target.uniqueId)
                                    host.deliver(spawn.packet())
                                    flush()
                                    val responses = host.getPublishedMessages().map { PilloryWire.codec.decode(it.message) }
                                    source.deliver(responses.single { it.replyTo == lookup.id })
                                    val confirmation = responses.single { it.action == PilloryAction.ACTIVE }
                                    confirmation.playerId shouldBe target.uniqueId.toString()
                                    verify(exactly = 0) { messenger.sendPlayerToServer(any(), any()) }
                                    service.active = target.uniqueId
                                    spawn.deliver(confirmation)
                                    flush()
                                    moderator.nextComponentMessage() shouldBe Component.text(service.reply.message())
                                    host.deliver(spawn.packet())
                                    flush()
                                    verify(exactly = 1) { messenger.sendPlayerToServer(target, "spawn") }

                                    val viewer = paper.addPlayer("Viewer")
                                    parkour.redirectIfActive(viewer)
                                    flush()
                                    spawn.deliver(host.packet())
                                    flush()
                                    host.deliver(spawn.packet())
                                    flush()
                                    parkour.redirectIfActive(target)
                                    flush()
                                    spawn.deliver(host.packet())
                                    flush()
                                    target.disconnect()
                                    host.deliver(spawn.packet())
                                    flush()
                                    verify(exactly = 1) { messenger.sendPlayerToServer(any(), any()) }
                                }
                            }
                        }
                    }
                } finally {
                    PlayerManager.readMessage(Common.gson.toJson(snapshot))
                    ARC.pluginMessenger = previous
                }
            }
        }
    }
})

private data class Call(val actor: String, val args: List<String>, val id: UUID?)

private class RecordingPillory : ArcOriginPillory {
    val calls = mutableListOf<Call>()
    var reply = Result(false, "<red>Строка 1\nСтрока 2")
    var active: UUID? = null

    override fun execute(actor: String, language: String, args: Array<out String>, targetId: UUID?): Result {
        calls += Call(actor, args.toList(), targetId)
        return reply
    }

    override fun active(playerId: UUID) = playerId == active
}

private fun activeChecks(test: ActiveChecks.() -> Unit) = failOnUnsupportedMockBukkitOperation {
    MockBukkitTestRuntime.open().use { paper ->
        val scheduler = TestTaskScheduler()
        Tasks.withScheduler(scheduler) {
            ActiveChecks(paper, scheduler).use { it.test() }
        }
    }
}

private class ActiveChecks(val paper: MockBukkitTestRuntime, val scheduler: TestTaskScheduler) : AutoCloseable {
    val player = paper.addPlayer("Sentenced")
    val service = RecordingPillory().apply { active = player.uniqueId }
    val host = InMemoryRedis(ServerIdentity { "survival" })
    private val spawn = InMemoryRedis(ServerIdentity { "spawn" })
    val local = PilloryRuntime(paper.server, "survival", host)
    private val remote = PilloryRuntime(paper.server, "spawn", spawn)
    private val previous = ARC.pluginMessenger
    var transfers = 0
    var accepted = true
    val messenger = mockk<PluginMessenger>()

    init {
        every { messenger.sendPlayerToServer(player, "spawn") } answers { transfers++; accepted }
        ARC.pluginMessenger = messenger
    }

    fun enableSpawn() = paper.server.servicesManager.register(
        ArcOriginPillory::class.java, service, paper.createSimplePlugin("Origin"), ServicePriority.Normal,
    )

    fun flush() = repeat(3) { scheduler.executeImmediate() }

    fun advance(millis: Long) {
        scheduler.advanceMs(millis)
        flush()
    }

    fun checkJoin() {
        local.redirectIfActive(player)
        flush()
    }

    fun answer() {
        spawn.deliver(host.packet())
        flush()
        host.deliver(spawn.packet())
        flush()
    }

    override fun close() {
        ARC.pluginMessenger = previous
        local.close()
        remote.close()
    }
}
