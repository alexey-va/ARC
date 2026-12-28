package ru.arc.spy

import com.destroystokyo.paper.profile.ProfileProperty
import io.kotest.core.spec.style.FreeSpec
import io.kotest.matchers.collections.shouldHaveSize
import io.kotest.matchers.shouldBe
import io.mockk.every
import io.mockk.mockk
import io.mockk.verify
import io.papermc.paper.chat.ChatRenderer
import io.papermc.paper.event.player.AsyncChatEvent
import net.kyori.adventure.audience.Audience
import net.kyori.adventure.chat.SignedMessage
import net.kyori.adventure.text.Component
import org.bukkit.entity.Player
import org.bukkit.event.player.PlayerJoinEvent
import org.bukkit.event.player.PlayerQuitEvent
import org.bukkit.command.Command
import org.bukkit.command.CommandSender
import org.bukkit.command.FormattedCommandAlias
import org.bukkit.event.server.ServerCommandEvent
import org.bukkit.event.server.RemoteServerCommandEvent
import ru.arc.TitleInput
import ru.arc.board.guis.Inputable
import ru.arc.chat.ChatMode
import ru.arc.chat.ChatMessageColorVariation
import ru.arc.chat.FirstJoinChatDelay
import ru.arc.listeners.ChatListener
import java.util.UUID
import ru.arc.core.Tasks
import ru.arc.core.TestTaskScheduler
import ru.arc.paper.testing.MockBukkitTestRuntime
import ru.arc.paper.testing.failOnUnsupportedMockBukkitOperation
import ru.arc.redis.InMemoryRedis
import ru.arc.redis.RedisOperations

class CrossServerSpyBridgeTest :
    FreeSpec({
        "first network join blocks local and global chat before Spy until the original deadline" {
            failOnUnsupportedMockBukkitOperation {
                MockBukkitTestRuntime.open().use { paper ->
                    val scheduler = TestTaskScheduler()
                    Tasks.withScheduler(scheduler) {
                        val plugin = paper.createSimplePlugin("FirstChatTest")
                        val redis = RecordingRedis()
                        val started = 1_780_000_000_000L
                        var now = started
                        val playerId = UUID.randomUUID()
                        fun session() = mockk<Player>(relaxed = true) {
                            every { uniqueId } returns playerId
                            every { name } returns "NewPlayer"
                            every { isOnline } returns true
                            every { playerProfile.properties } returns mutableSetOf(
                                ProfileProperty("arc_chat_until", (started + 180_000).toString()),
                            )
                        }
                        val handled = mutableListOf<String>()
                        val listener = ChatListener(
                            npcMessageHandler = { message, _ -> handled += message },
                            modeProvider = { ChatMode.LOCAL },
                            titleInputProvider = { false },
                            messageColorVariationProvider = { ChatMessageColorVariation.DISABLED },
                            firstJoinDelay = FirstJoinChatDelay(now = { now }),
                        )
                        plugin.server.pluginManager.registerEvents(listener, plugin)
                        CrossServerSpyBridge(plugin, redis, "spawn", testSettings(), VisibleSpyState, now = { now }).use { bridge ->
                            bridge.start()
                            val player = session()
                            listener.onJoin(mockk<PlayerJoinEvent> { every { this@mockk.player } returns player })
                            val local = chatEvent(player, "Rank us up, vote")
                            paper.callEvent(local)
                            local.isCancelled shouldBe true
                            scheduler.executeImmediate()
                            verify { player.sendMessage(match<Component> { ru.arc.util.TextUtils.plain(it) == "Писать в чат можно через 3:00" }) }
                            val input = mockk<Inputable>(relaxed = true) {
                                every { startMessage(1) } returns Component.text("Введите текст")
                                every { satisfy("название", 1) } returns true
                            }
                            try {
                                TitleInput(player, input, 1)
                                val response = chatEvent(player, "название", asynchronous = true)
                                listener.onPlayerChat(response)
                                response.isCancelled shouldBe true
                                scheduler.executeImmediate()
                                verify { input.setParameter(1, "название") }
                            } finally {
                                TitleInput.shutdown()
                            }
                            now += 90_000
                            listener.onQuit(mockk<PlayerQuitEvent> { every { this@mockk.player } returns player })
                            val next = session()
                            listener.onJoin(mockk<PlayerJoinEvent> { every { this@mockk.player } returns next })
                            now = started + 179_999
                            val global = chatEvent(next, "!привет")
                            paper.callEvent(global)
                            global.isCancelled shouldBe true
                            scheduler.executeImmediate()
                            verify { next.sendMessage(match<Component> { ru.arc.util.TextUtils.plain(it) == "Писать в чат можно через 0:01" }) }
                            redis.publications shouldHaveSize 0
                            handled shouldHaveSize 0
                            now++
                            val allowed = chatEvent(next, "привет")
                            paper.callEvent(allowed)
                            allowed.isCancelled shouldBe false
                            scheduler.executeImmediate()
                            handled shouldBe listOf("привет")
                            redis.publications shouldHaveSize 1
                        }
                    }
                }
            }
        }

        "a large sticker is relayed to spy viewers as its literal alias without tall Unicode" {
            failOnUnsupportedMockBukkitOperation {
                MockBukkitTestRuntime.open().use { paper ->
                    val player = paper.addPlayer("StickerPlayer")
                    val redis = RecordingRedis()
                    CrossServerSpyBridge(
                        plugin = paper.createSimplePlugin("SpyStickerTest"),
                        redis = redis,
                        localServer = "spawn",
                        settings = testSettings(),
                        cmi = VisibleSpyState,
                        now = { 1_780_000_000_000L },
                        stickerLabel = { _, signed ->
                            signed shouldBe ":wh_emperor:"
                            ":wh_emperor:"
                        },
                    ).use { bridge ->
                        bridge.start()
                        paper.callEvent(chatEvent(player, "\uE3BE\uE000", originalMessage = ":wh_emperor:"))
                        redis.publications shouldHaveSize 1
                        SpyRelayCodec.decode(redis.publications.single().second, 4096, 1000)!!.content shouldBe
                            ":wh_emperor:"
                    }
                }
            }
        }

        "a non-cancelled local chat message is published for remote SocialSpy viewers" {
            failOnUnsupportedMockBukkitOperation {
                MockBukkitTestRuntime.open().use { paper ->
                    val player = paper.addPlayer("LocalPlayer")
                    val redis = RecordingRedis()
                    CrossServerSpyBridge(
                        plugin = paper.createSimplePlugin("SpyBridgeTest"),
                        redis = redis,
                        localServer = "spawn",
                        settings = testSettings(),
                        cmi = VisibleSpyState,
                        now = { 1_780_000_000_000L },
                    ).use { bridge ->
                        bridge.start()

                        paper.callEvent(chatEvent(player, "рядом с кузницей"))

                        redis.publications shouldHaveSize 1
                        val (channel, payload) = redis.publications.single()
                        channel shouldBe "arc.spy.v1"
                        val decoded = requireNotNull(SpyRelayCodec.decode(payload, 4096, 1000))
                        decoded shouldBe
                            SpyRelayMessage(
                                id = decoded.id,
                                type = SpyRelayType.CHAT,
                                senderUuid = player.uniqueId,
                                senderName = "LocalPlayer",
                                targetUuid = null,
                                targetName = null,
                                content = "рядом с кузницей",
                                createdAt = 1_780_000_000_000L,
                            )
                    }
                }
            }
        }

        "a shout-prefixed chat message is not published as local chat" {
            failOnUnsupportedMockBukkitOperation {
                MockBukkitTestRuntime.open().use { paper ->
                    val redis = RecordingRedis()
                    CrossServerSpyBridge(
                        plugin = paper.createSimplePlugin("SpyBridgeTest"),
                        redis = redis,
                        localServer = "spawn",
                        settings = testSettings(),
                        cmi = VisibleSpyState,
                        now = { 1_780_000_000_000L },
                    ).use { bridge ->
                        bridge.start()

                        paper.callEvent(chatEvent(paper.addPlayer("GlobalPlayer"), "!всем привет"))

                        redis.publications shouldHaveSize 0
                    }
                }
            }
        }

        "chat from a player in global mode is not published as local chat" {
            failOnUnsupportedMockBukkitOperation {
                MockBukkitTestRuntime.open().use { paper ->
                    val redis = RecordingRedis()
                    CrossServerSpyBridge(
                        plugin = paper.createSimplePlugin("SpyBridgeTest"),
                        redis = redis,
                        localServer = "spawn",
                        settings = testSettings(),
                        cmi = VisibleSpyState,
                        now = { 1_780_000_000_000L },
                        chatMode = { ChatMode.GLOBAL },
                    ).use { bridge ->
                        bridge.start()

                        paper.callEvent(chatEvent(paper.addPlayer("GlobalPlayer"), "всем привет"))

                        redis.publications shouldHaveSize 0
                    }
                }
            }
        }

        "local chat publishes the final filtered message instead of the original input" {
            failOnUnsupportedMockBukkitOperation {
                MockBukkitTestRuntime.open().use { paper ->
                    val player = paper.addPlayer("FilteredPlayer")
                    val redis = RecordingRedis()
                    CrossServerSpyBridge(
                        plugin = paper.createSimplePlugin("SpyBridgeTest"),
                        redis = redis,
                        localServer = "spawn",
                        settings = testSettings(),
                        cmi = VisibleSpyState,
                        now = { 1_780_000_000_000L },
                    ).use { bridge ->
                        bridge.start()

                        paper.callEvent(
                            chatEvent(
                                player = player,
                                message = "сообщение прошло фильтр",
                                originalMessage = "неотфильтрованный ввод",
                            ),
                        )

                        redis.publications shouldHaveSize 1
                        SpyRelayCodec.decode(redis.publications.single().second, 4096, 1000)!!.content shouldBe
                            "сообщение прошло фильтр"
                    }
                }
            }
        }

        "console and RCON publish once each on their separate topic and cancelled events publish nothing" {
            failOnUnsupportedMockBukkitOperation {
                MockBukkitTestRuntime.open().use { paper ->
                    val redis = RecordingRedis()
                    CrossServerSpyBridge(
                        paper.createSimplePlugin("ConsoleSpyTest"), redis, "spawn", testSettings(), VisibleSpyState,
                        now = { 1_780_000_000_000L },
                    ).use { bridge ->
                        bridge.start()
                        val sender = paper.server.consoleSender
                        paper.callEvent(ServerCommandEvent(sender, "list"))
                        paper.callEvent(RemoteServerCommandEvent(sender, "version"))
                        paper.callEvent(ServerCommandEvent(sender, "stop").apply { isCancelled = true })
                        paper.callEvent(RemoteServerCommandEvent(sender, "stop").apply { isCancelled = true })
                        redis.publications shouldHaveSize 2
                        redis.publications.forEach { (channel, payload) ->
                            channel shouldBe StaffConsoleObservationCodec.CHANNEL
                            StaffConsoleObservationCodec.decode(payload).actor shouldBe "CONSOLE"
                        }
                        redis.publications.map { StaffConsoleObservationCodec.decode(it.second).command } shouldBe listOf("list", "version")
                    }
                }
            }
        }

        "sensitive namespaced CMI and registered aliases never reach Redis" {
            failOnUnsupportedMockBukkitOperation {
                MockBukkitTestRuntime.open().use { paper ->
                    val login = object : Command("login") {
                        override fun execute(sender: CommandSender, commandLabel: String, args: Array<out String>) = true
                    }.apply { aliases = listOf("signin") }
                    paper.server.commandMap.register("authfixture", login)
                    paper.server.commandMap.register("aliasfixture", FormattedCommandAlias("opaque", arrayOf("login $1")))
                    val redis = RecordingRedis()
                    val policy = object : SpyStateAccess by VisibleSpyState {
                        override fun commandBlacklist() = listOf("cmi hiddenmetadata")
                    }
                    CrossServerSpyBridge(paper.createSimplePlugin("ConsoleRedactionTest"), redis, "spawn", testSettings(), policy).use { bridge ->
                        bridge.start()
                        listOf(
                            "login private-value", "authfixture:signin private-value", "signin private-value",
                            "cmi:cmi cmi:login private-value", "cmi   register private-value",
                            "hiddenmetadata private-value", "cmi:cmi cmi:hiddenmetadata private-value", "opaque private-value",
                            "minecraft:execute run login private-value", "cmi sudo Player login private-value", "ex narrate private-value",
                        ).forEach { command ->
                            paper.callEvent(ServerCommandEvent(paper.server.consoleSender, command))
                        }
                        redis.publications shouldHaveSize 0
                        bridge.publishConsoleCommand(java.util.UUID.randomUUID(), java.util.UUID.randomUUID().toString(), "list")
                        redis.publications shouldHaveSize 1
                    }
                }
            }
        }

        "asynchronous chat marshals CMI state access to the main scheduler" {
            failOnUnsupportedMockBukkitOperation {
                MockBukkitTestRuntime.open().use { paper ->
                    val scheduler = TestTaskScheduler()
                    Tasks.withScheduler(scheduler) {
                        val redis = RecordingRedis()
                        CrossServerSpyBridge(
                            plugin = paper.createSimplePlugin("SpyBridgeTest"),
                            redis = redis,
                            localServer = "spawn",
                            settings = testSettings(),
                            cmi = VisibleSpyState,
                            now = { 1_780_000_000_000L },
                        ).use { bridge ->
                            bridge.start()

                            bridge.onPlayerChat(
                                chatEvent(
                                    player = paper.addPlayer("AsyncPlayer"),
                                    message = "асинхронный чат",
                                    asynchronous = true,
                                ),
                            )

                            redis.publications shouldHaveSize 0
                            scheduler.executeImmediate()
                            redis.publications shouldHaveSize 1
                        }
                    }
                }
            }
        }
    })

private fun chatEvent(
    player: Player,
    message: String,
    originalMessage: String = message,
    asynchronous: Boolean = false,
): AsyncChatEvent {
    val component = Component.text(message)
    return AsyncChatEvent(
        asynchronous,
        player,
        mutableSetOf<Audience>(player),
        ChatRenderer.defaultRenderer(),
        component,
        Component.text(originalMessage),
        mockk<SignedMessage> { every { message() } returns originalMessage },
    )
}

private class RecordingRedis(
    private val delegate: InMemoryRedis = InMemoryRedis(),
) : RedisOperations by delegate {
    val publications = mutableListOf<Pair<String, String>>()

    override fun publish(channel: String, message: String) {
        publications += channel to message
    }
}

private object VisibleSpyState : SpyStateAccess {
    override fun isChatSpy(player: Player): Boolean = true

    override fun isCommandSpy(player: Player): Boolean = true

    override fun senderHidesChatSpy(player: Player): Boolean = false

    override fun senderHidesCommandSpy(player: Player): Boolean = false

    override fun canSeeUnlistedCommands(player: Player): Boolean = true

    override fun commandBlacklist(): List<String> = emptyList()

    override fun commandList(): List<String> = emptyList()

    override fun replyTarget(playerName: String): String? = null

    override fun targetUuid(playerName: String): java.util.UUID? = null
}
