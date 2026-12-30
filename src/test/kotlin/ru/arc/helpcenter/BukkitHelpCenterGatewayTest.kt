package ru.arc.helpcenter

import com.olziedev.playerwarps.api.PlayerWarpsAPI
import com.olziedev.playerwarps.api.warp.WRate
import com.olziedev.playerwarps.api.player.WPlayer
import com.olziedev.playerwarps.api.warp.WLocation
import com.olziedev.playerwarps.api.warp.Warp
import io.kotest.assertions.throwables.shouldThrow
import io.kotest.core.spec.style.StringSpec
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.shouldBe
import io.mockk.every
import io.mockk.mockk
import io.mockk.mockkStatic
import io.mockk.unmockkStatic
import io.mockk.verify
import net.william278.huskhomes.api.HuskHomesAPI
import net.william278.huskhomes.position.Home
import net.william278.huskhomes.position.World
import net.william278.huskhomes.user.OnlineUser
import org.bukkit.Bukkit
import org.bukkit.GameMode
import org.bukkit.command.Command
import org.bukkit.command.CommandSender
import org.bukkit.plugin.ServicePriority
import ru.arc.ARC
import ru.arc.common.ServerLocation
import ru.arc.dungeons.api.ArcDungeonsService
import ru.arc.hooks.HookRegistry
import ru.arc.hooks.HuskHomesHook
import ru.arc.paper.testing.MockBukkitTestRuntime
import ru.arc.xserver.playerlist.PlayerManager
import java.util.UUID
import java.util.concurrent.CompletableFuture
import java.util.function.Consumer

class BukkitHelpCenterGatewayTest : StringSpec({
    afterTest { PlayerManager.readMessage("[]") }

    "server warps require an available route and do not bypass the exit of a running dungeon" {
        MockBukkitTestRuntime.open().use { paper ->
            val plugin = paper.createSimplePlugin("HuskHomes")
            val player = paper.addPlayer("Visitor")
            val service = mockk<ArcDungeonsService>(relaxed = true)
            Bukkit.getServicesManager().register(ArcDungeonsService::class.java, service, plugin, ServicePriority.Normal)
            val previousHook = HookRegistry.huskHomesHook
            val previousName = ARC.serverName
            val hook = mockk<HuskHomesHook>()
            try {
                BukkitHelpCenterGateway().use { gateway ->
                    ARC.serverName = "survival"
                    HookRegistry.huskHomesHook = null
                    gateway.serverWarps(player) shouldBe emptyList()
                    HookRegistry.huskHomesHook = hook
                    val end = ServerWarp.END
                    end.destination shouldBe ServerLocation("survival", "world_the_end", 0.5, 52.0, 0.5, 0f, 0f)
                    val spawnPlaces = ServerWarp.entries.filterNot { it == end }
                    spawnPlaces.all { it.destination.server == "spawn" } shouldBe true
                    gateway.serverWarps(player) shouldContainExactly spawnPlaces
                    paper.server.addSimpleWorld(requireNotNull(end.destination.world))
                    gateway.serverWarps(player) shouldContainExactly ServerWarp.entries
                    val museum = ServerWarp.MUSEUM
                    every { hook.teleport(player, museum.destination) } returns true
                    gateway.travelTo(player, museum) shouldBe true
                    verify(exactly = 1) { hook.teleport(player, museum.destination) }

                    ARC.serverName = "spawn"
                    gateway.serverWarps(player) shouldContainExactly listOf(end)
                    every { hook.teleport(player, end.destination) } returns true
                    gateway.travelTo(player, end) shouldBe true
                    verify(exactly = 1) { hook.teleport(player, end.destination) }
                    paper.server.addSimpleWorld(requireNotNull(museum.destination.world))
                    gateway.serverWarps(player) shouldContainExactly ServerWarp.entries.filter {
                        it == end || it.destination.world == museum.destination.world
                    }
                    every { service.usesMenuShortcut(player) } returns true
                    gateway.serverWarps(player) shouldBe emptyList()
                    player.teleport(paper.server.addSimpleWorld(requireNotNull(ServerWarp.DUNGEONS.destination.world)).spawnLocation)
                    gateway.serverWarps(player).contains(museum) shouldBe true
                    player.gameMode = GameMode.SPECTATOR
                    gateway.serverWarps(player) shouldBe emptyList()
                }
            } finally {
                ARC.serverName = previousName
                HookRegistry.huskHomesHook = previousHook
            }
        }
    }

    "dungeon menu uses the current custom provider and fails closed when native data is unavailable" {
        MockBukkitTestRuntime.open().use { paper ->
            val plugin = paper.createSimplePlugin("DungeonsGateway")
            val player = paper.addPlayer("DungeonVisitor")
            val service = mockk<ru.arc.dungeons.api.ArcDungeonsService>(relaxed = true)
            org.bukkit.Bukkit.getServicesManager().register(ru.arc.dungeons.api.ArcDungeonsService::class.java,
                service, plugin, org.bukkit.plugin.ServicePriority.Normal)
            val gateway = BukkitHelpCenterGateway()
            every { service.nativeReady() } returns false
            gateway.openDungeons(player) shouldBe false
            io.mockk.verify(exactly = 0) { service.dungeonAction(any(), any(), any()) }
            every { service.nativeReady() } returns true
            gateway.openDungeons(player) shouldBe true
            io.mockk.verify(exactly = 1) { service.dungeonAction(player, "menu", emptyList()) }
        }
    }

    "keeps provider visibility in each personal home snapshot" {
        MockBukkitTestRuntime.open().use { paper ->
            paper.createSimplePlugin("HuskHomes")
            val player = paper.addPlayer("HomeOwner")
            val api = mockk<HuskHomesAPI>()
            val user = mockk<OnlineUser>()
            every { user.uuid } returns player.uniqueId
            every { user.name } returns player.name
            val homes = listOf(false, true).map { public ->
                val id = UUID.randomUUID()
                mockk<Home> {
                    every { owner } returns user
                    every { uuid } returns id
                    every { meta.description } returns "  У реки  "
                    every { name } returns if (public) "public-home" else "private-home"
                    every { server } returns "spawn"
                    every { world } returns World.from("world")
                    every { x } returns 1.5
                    every { y } returns 70.0
                    every { z } returns -2.5
                    every { isPublic } returns public
                }
            }
            mockkStatic(HuskHomesAPI::class)
            try {
                every { HuskHomesAPI.getInstance() } returns api
                every { api.adaptUser(player) } returns user
                every { api.getMaxHomeSlots(user) } returns 5
                every { api.getUserHomes(user) } returns CompletableFuture.completedFuture(homes)

                val snapshots = BukkitHelpCenterGateway().loadHomes(player, 3).join().homes
                snapshots.map { it.isPublic }.shouldContainExactly(false, true)
                snapshots.map { it.z }.shouldContainExactly(-2.5, -2.5)
                snapshots.map { it.id } shouldBe homes.map { it.uuid }
                snapshots.first().coordinates shouldBe "1, 70, -3"
                snapshots.first().ownerId shouldBe player.uniqueId
                snapshots.first().description shouldBe "У реки"
            } finally {
                unmockkStatic(HuskHomesAPI::class)
            }
        }
    }

    "reads proxy-wide players with their server from the ARC player manager" {
        val survivalPlayer = UUID.fromString("00000000-0000-0000-0000-000000000021")
        val spawnPlayer = UUID.fromString("00000000-0000-0000-0000-000000000022")
        PlayerManager.readMessage(
            """[
                {"username":"Limonka","server":"survival","uuid":"$survivalPlayer","joinTime":1},
                {"username":"Steve","server":"spawn","uuid":"$spawnPlayer","joinTime":2}
            ]""".trimIndent(),
        )

        BukkitHelpCenterGateway().onlinePlayers()
            .sortedBy { it.name }
            .shouldContainExactly(
                HelpCenterPlayer(survivalPlayer, "Limonka", "survival"),
                HelpCenterPlayer(spawnPlayer, "Steve", "spawn"),
            )
    }

    "maps nullable, blank and populated PlayerWarps descriptions without failing" {
        MockBukkitTestRuntime.open().use { paper ->
            paper.createSimplePlugin("PlayerWarps")
            val player = paper.addPlayer("WarpViewer")
            val api = mockk<PlayerWarpsAPI>()
            val viewer = cachedWarpPlayer(player.uniqueId, "WarpViewer")
            val warps = listOf(
                testWarp(1L, "Null description", null),
                testWarp(2L, "Blank description", "   "),
                testWarp(3L, "Filled description", "  A useful place  "),
            )
            mockkStatic(PlayerWarpsAPI::class)
            try {
                readyPlayerWarpsApi(api)
                every { api.getWarpPlayers() } returns listOf(viewer)
                every { api.getPlayerWarps(false, player) } returns warps
                every { api.getConsoleName() } returns "Console"

                BukkitHelpCenterGateway().loadWarps(player).associate { it.name to it.description } shouldBe mapOf(
                    "Blank description" to null,
                    "Filled description" to "A useful place",
                    "Null description" to null,
                )
            } finally {
                unmockkStatic(PlayerWarpsAPI::class)
            }
        }
    }

    "reads the cached owner and skips price lookups for the entire free catalog" {
        MockBukkitTestRuntime.open().use { paper ->
            paper.createSimplePlugin("PlayerWarps")
            val player = paper.addPlayer("WarpViewer")
            val ownerId = UUID.fromString("00000000-0000-0000-0000-000000000077")
            val viewer = cachedWarpPlayer(player.uniqueId, "WarpViewer")
            val owner = cachedWarpPlayer(ownerId, "MarketOwner")
            val api = mockk<PlayerWarpsAPI>()
            val warp = testWarp(7L, "Market", "Goods", ownerId)
            mockkStatic(PlayerWarpsAPI::class)
            try {
                readyPlayerWarpsApi(api)
                every { api.getWarpPlayers() } returns listOf(owner, viewer)
                every { api.getPlayerWarps(false, player) } returns listOf(warp)
                val snapshot = BukkitHelpCenterGateway().loadWarps(player).single()
                snapshot.owner shouldBe "MarketOwner"
                snapshot.visibleInPlayerSection shouldBe true
                snapshot.ownerId shouldBe ownerId
                verify(exactly = 0) { warp.getTeleportPrice(any(), any()) }
                verify(exactly = 0) { api.getWarpPlayer(any()) }
                verify(exactly = 0) { warp.getWarpPlayer() }
            } finally {
                unmockkStatic(PlayerWarpsAPI::class)
            }
        }
    }

    "reports uncached viewers and warp owners instead of hydrating them or inventing an owner" {
        MockBukkitTestRuntime.open().use { paper ->
            paper.createSimplePlugin("PlayerWarps")
            val player = paper.addPlayer("WarpViewer")
            val viewer = cachedWarpPlayer(player.uniqueId, "WarpViewer")
            val api = mockk<PlayerWarpsAPI>()
            val warp = testWarp(7L, "Market", null, UUID.randomUUID())
            mockkStatic(PlayerWarpsAPI::class)
            try {
                readyPlayerWarpsApi(api)
                every { api.getWarpPlayers() } returns emptyList()
                val gateway = BukkitHelpCenterGateway()
                shouldThrow<IllegalStateException> { gateway.loadWarps(player) }
                    .message shouldBe "PlayerWarps viewer is not ready"
                verify(exactly = 0) { api.getPlayerWarps(any(), any()) }

                every { api.getWarpPlayers() } returns listOf(viewer)
                every { api.getPlayerWarps(false, player) } returns listOf(warp)
                shouldThrow<IllegalStateException> { gateway.loadWarps(player) }
                    .message shouldBe "PlayerWarps warp owner is not ready"
                verify(exactly = 0) { api.getWarpPlayer(any()) }
                verify(exactly = 0) { warp.getWarpPlayer() }
                verify(exactly = 0) { warp.getTeleportPrice(any(), any()) }
            } finally {
                unmockkStatic(PlayerWarpsAPI::class)
            }
        }
    }

    "keeps server and configured console-owned warps without a cached console player" {
        MockBukkitTestRuntime.open().use { paper ->
            paper.createSimplePlugin("PlayerWarps")
            val player = paper.addPlayer("WarpViewer")
            val viewer = cachedWarpPlayer(player.uniqueId, "WarpViewer")
            val api = mockk<PlayerWarpsAPI>()
            val consoleId = UUID.fromString("00000000-0000-0000-0000-000000000088")
            val serverWarp = testWarp(1L, "Server", null)
            val consoleWarp = testWarp(2L, "Console", null, consoleId)
            mockkStatic(PlayerWarpsAPI::class)
            try {
                readyPlayerWarpsApi(api)
                every { api.consoleUUID } returns consoleId
                every { api.consoleName } returns "Server console"
                every { api.getWarpPlayers() } returns listOf(viewer)
                every { api.getPlayerWarps(false, player) } returns listOf(serverWarp, consoleWarp)

                val items = BukkitHelpCenterGateway().loadWarps(player)
                items.map { it.owner }.shouldContainExactly("Server console", "Server console")
                items.none { it.visibleInPlayerSection } shouldBe true
                verify(exactly = 0) { api.getWarpPlayer(any()) }
                verify(exactly = 0) { serverWarp.getWarpPlayer() }
                verify(exactly = 0) { consoleWarp.getWarpPlayer() }
            } finally {
                unmockkStatic(PlayerWarpsAPI::class)
            }
        }
    }

    "reviews use public cached entries and the actual player command, rechecking access and identity" {
        MockBukkitTestRuntime.open().use { paper ->
            val plugin = paper.createSimplePlugin("PlayerWarps")
            val player = paper.addPlayer("Visitor")
            val access = player.addAttachment(plugin)
            access.setPermission("pw.warp", true)
            access.setPermission("pw.rate", true)
            val api = mockk<PlayerWarpsAPI>()
            val owner = UUID.randomUUID()
            val viewer = player.uniqueId
            val other = UUID.randomUUID()
            val warp = testWarp(7, "Старый порт", "Маяк", owner)
            val rating = mockk<WRate>()
            every { warp.warpRate } returns rating
            fun review(stars: Int, text: String?) = mockk<WRate.RateEntry> {
                every { rate } returns stars
                every { description } returns text
            }
            every { rating.rates } returns hashMapOf(
                viewer to review(4, "Маяк\nсветит"),
                other to review(3, null),
                UUID.randomUUID() to review(7, "invalid"),
            )
            val calls = mutableListOf<List<String>>()
            Bukkit.getCommandMap().register("playerwarps", object : Command("pwarp") {
                override fun execute(sender: CommandSender, label: String, args: Array<out String>): Boolean {
                    (sender === player) shouldBe true
                    calls += args.toList()
                    return true
                }
            })
            mockkStatic(PlayerWarpsAPI::class)
            try {
                readyPlayerWarpsApi(api)
                every { api.warpPlayers } returns listOf(cachedWarpPlayer(viewer, "Visitor"), cachedWarpPlayer(owner, "Keeper"))
                every { api.getPlayerWarps(false, player) } returns listOf(warp)
                every { api.getPlayerWarp("Старый порт", player) } returns warp
                every { api.getPlayerWarp("Старый_порт", player) } returns warp
                BukkitHelpCenterGateway().use { gateway ->
                    val card = gateway.loadWarps(player).single()
                    gateway.loadWarpReviews(player, card) shouldBe HelpCenterWarpReviews(listOf(
                        HelpCenterWarpReview("Visitor", 4, "Маяк светит", true),
                        HelpCenterWarpReview("Игрок", 3, null, false),
                    ), true)
                    verify(exactly = 2) { api.getWarpPlayers() } // One snapshot for the card, one for its reviews.
                    fun submit(score: Int, text: String) = gateway.submitWarpReview(player, card, score, text)
                    submit(5, "  Красиво у воды  ") shouldBe true
                    calls.single() shouldBe listOf("rate", "Старый_порт", "5", "Красиво", "у", "воды")
                    submit(1, "я".repeat(50)) shouldBe true
                    submit(0, "test") shouldBe false
                    submit(6, "test") shouldBe false
                    submit(1, "я".repeat(51)) shouldBe false
                    submit(5, "   ") shouldBe false
                    submit(5, "a\n/cmd") shouldBe false
                    access.setPermission("pw.rate", false)
                    gateway.loadWarpReviews(player, card)?.canReview shouldBe false
                    submit(4, "test") shouldBe false
                    access.setPermission("pw.rate", true)
                    every { api.getPlayerWarp("Старый_порт", player) } returns testWarp(8, "Старый_порт", null, owner)
                    submit(5, "test") shouldBe false
                    every { api.getPlayerWarp("Старый_порт", player) } returns warp
                    every { warp.getUUID() } returns viewer
                    gateway.loadWarpReviews(player, card) shouldBe null
                    val mine = gateway.loadWarps(player).single()
                    gateway.loadWarpReviews(player, mine)?.canReview shouldBe false
                    gateway.submitWarpReview(player, mine, 5, "test") shouldBe false
                    every { warp.getUUID() } returns owner
                    access.setPermission("pw.warp", false)
                    gateway.loadWarpReviews(player, card) shouldBe null
                    submit(5, "test") shouldBe false
                    access.setPermission("pw.warp", true)
                    every { api.getPlayerWarps(false, player) } returns emptyList()
                    gateway.loadWarpReviews(player, card) shouldBe null
                    submit(5, "test") shouldBe false
                    calls.size shouldBe 2
                    verify(exactly = 0) { rating.setWarpRate(any(), any(), any()) }
                    verify(exactly = 0) { api.getWarpPlayer(any()) }
                }
            } finally {
                unmockkStatic(PlayerWarpsAPI::class)
            }
        }
    }

    "keeps HuskHomes available when optional PlayerWarps data is not ready or uncached" {
        MockBukkitTestRuntime.open().use { paper ->
            paper.createSimplePlugin("HuskHomes")
            paper.createSimplePlugin("PlayerWarps")
            val player = paper.addPlayer("HomeOwner")
            val husk = mockk<HuskHomesAPI>()
            val user = mockk<OnlineUser>()
            val warps = mockk<PlayerWarpsAPI>()
            var ready: Consumer<PlayerWarpsAPI>? = null
            mockkStatic(HuskHomesAPI::class, PlayerWarpsAPI::class)
            try {
                every { HuskHomesAPI.getInstance() } returns husk
                every { husk.adaptUser(player) } returns user
                every { husk.getMaxHomeSlots(user) } returns 5
                every { husk.getUserHomes(user) } answers { CompletableFuture.completedFuture(emptyList()) }
                every { PlayerWarpsAPI.getInstance() } returns warps
                every { PlayerWarpsAPI.getInstance(any<Consumer<PlayerWarpsAPI>>()) } answers {
                    ready = firstArg<Consumer<PlayerWarpsAPI>>()
                }
                every { warps.getWarpPlayer(any()) } throws AssertionError("The help center must not load a WPlayer")
                every { warps.getWarpPlayers() } returns emptyList()
                val gateway = BukkitHelpCenterGateway()

                gateway.loadHomes(player, 3).join() shouldBe HelpCenterHomes(emptyList(), 0, 5)
                verify(exactly = 0) { warps.getWarpPlayers() }
                requireNotNull(ready).accept(warps)
                gateway.loadHomes(player, 3).join() shouldBe HelpCenterHomes(emptyList(), 0, 5)
                verify(exactly = 1) { warps.getWarpPlayers() }
                verify(exactly = 0) { warps.getWarpPlayer(any()) }
            } finally {
                unmockkStatic(HuskHomesAPI::class, PlayerWarpsAPI::class)
            }
        }
    }

    "captures native warp limits on main before the homes future completes on a worker" {
        MockBukkitTestRuntime.open().use { paper ->
            paper.createSimplePlugin("HuskHomes")
            paper.createSimplePlugin("PlayerWarps")
            val player = paper.addPlayer("HomeOwner")
            val husk = mockk<HuskHomesAPI>()
            val user = mockk<OnlineUser>()
            val warps = mockk<PlayerWarpsAPI>()
            val viewer = cachedWarpPlayer(player.uniqueId, "HomeOwner")
            val pendingHomes = CompletableFuture<List<Home>>()
            mockkStatic(HuskHomesAPI::class, PlayerWarpsAPI::class)
            try {
                every { HuskHomesAPI.getInstance() } returns husk
                every { husk.adaptUser(player) } returns user
                every { husk.getMaxHomeSlots(user) } returns 5
                every { husk.getUserHomes(user) } returns pendingHomes
                readyPlayerWarpsApi(warps)
                every { warps.getWarpPlayers() } answers {
                    Bukkit.isPrimaryThread() shouldBe true
                    listOf(viewer)
                }
                every { viewer.getUsedWarps(player) } answers {
                    Bukkit.isPrimaryThread() shouldBe true
                    2L
                }
                every { viewer.maximumWarps } answers {
                    Bukkit.isPrimaryThread() shouldBe true
                    7L
                }

                val loaded = BukkitHelpCenterGateway().loadHomes(player, 30)
                loaded.isDone shouldBe false
                verify(exactly = 1) { warps.getWarpPlayers() }
                verify(exactly = 1) { viewer.getUsedWarps(player) }
                verify(exactly = 1) { viewer.maximumWarps }

                CompletableFuture.runAsync { pendingHomes.complete(emptyList()) }.join()
                val snapshot = loaded.join()
                snapshot.usedWarps shouldBe 2L
                snapshot.maxWarps shouldBe 7L
                verify(exactly = 1) { viewer.getUsedWarps(player) }
                verify(exactly = 1) { viewer.maximumWarps }
                verify(exactly = 0) { warps.getWarpPlayer(any()) }
            } finally {
                unmockkStatic(HuskHomesAPI::class, PlayerWarpsAPI::class)
            }
        }
    }
})

private fun readyPlayerWarpsApi(api: PlayerWarpsAPI) {
    every { PlayerWarpsAPI.getInstance() } returns api
    every { PlayerWarpsAPI.getInstance(any<Consumer<PlayerWarpsAPI>>()) } answers {
        firstArg<Consumer<PlayerWarpsAPI>>().accept(api)
    }
    every { api.getWarpPlayer(any()) } throws AssertionError("The help center must not load a WPlayer")
    every { api.consoleUUID } returns UUID.fromString("f78a4d8d-d51b-4b39-98a3-230f2de0c670")
}

private fun cachedWarpPlayer(id: UUID, name: String): WPlayer = mockk {
    every { getUUID() } returns id
    every { getName() } returns name
}

private fun testWarp(
    id: Long,
    name: String,
    description: String?,
    ownerId: UUID? = null,
): Warp {
    val location = mockk<WLocation>()
    every { location.getWarpServer() } returns "survival"
    every { location.getWorld() } returns "world"
    every { location.getX() } returns 1.0
    every { location.getY() } returns 70.0
    every { location.getZ() } returns 2.0
    val warp = mockk<Warp>()
    every { warp.getID() } returns id
    every { warp.getWarpName() } returns name
    every { warp.getUUID() } returns ownerId
    every { warp.getWarpPlayer() } throws AssertionError("The help center must not hydrate a warp owner")
    every { warp.getWarpLocation() } returns location
    every { warp.getWarpDescription(false) } returns description
    return warp
}
