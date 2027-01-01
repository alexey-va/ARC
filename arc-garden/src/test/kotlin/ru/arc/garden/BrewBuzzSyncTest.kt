package ru.arc.garden

import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldContain
import io.mockk.Runs
import io.mockk.every
import io.mockk.just
import io.mockk.mockk
import io.mockk.mockkObject
import io.mockk.mockkStatic
import io.mockk.slot
import io.mockk.verify
import net.kyori.adventure.text.Component
import net.william278.husksync.HuskSync
import net.william278.husksync.api.BukkitHuskSyncAPI
import net.william278.husksync.data.Data
import net.william278.husksync.data.Identifier
import net.william278.husksync.data.Serializer
import net.william278.husksync.event.BukkitSyncCompleteEvent
import net.william278.husksync.user.BukkitUser
import org.bukkit.GameMode
import org.bukkit.NamespacedKey
import org.bukkit.entity.Player
import org.bukkit.event.HandlerList
import org.bukkit.event.player.PlayerJoinEvent
import org.bukkit.event.player.PlayerQuitEvent
import org.bukkit.persistence.PersistentDataType
import ru.arc.paper.testing.MockBukkitTestRuntime
import ru.arc.paper.testing.failOnUnsupportedMockBukkitOperation
import java.util.Optional

class BrewBuzzSyncTest : FunSpec({
    test("a round trip retains quiet and the exact deadline without touching any local player data") {
        withSync {
            val local = player.persistentDataContainer
            val receipt = NamespacedKey("arcgarden", "brew_receipt")
            val dose = NamespacedKey("arcgarden", "brew_buzz")
            local.set(receipt, PersistentDataType.STRING, "local-only")
            local.set(dose, PersistentDataType.STRING, "1|310000|rum|4")
            val before = local.keys
            buzz.status(player) shouldBe "Ясная голова 0/100"
            buzz.toggle(player) shouldContain "включён"
            buzz.sip(player, BrewDrink(BrewRecipe.BEER, 7))
            val outbound = snapshot()
            outbound shouldBe "1|1|1|46000|beer|7"
            join()
            load(outbound)
            now += 6_001
            complete()
            locked = false
            buzz.tick()
            buzz.status(player) shouldBe "Тепло 5/100 · 0:30 · Тихо"
            buzz.sip(player, BrewDrink(BrewRecipe.COFFEE, 9))
            val inbound = snapshot()
            inbound shouldBe "1|1|"
            join()
            load(inbound)
            complete()
            locked = false
            buzz.tick()
            buzz.status(player) shouldBe "Ясная голова 0/100 · Тихо"
            buzz.toggle(player) shouldContain "выключен"
            snapshot() shouldBe "1|0|"
            local.keys shouldBe before
            local.get(receipt, PersistentDataType.STRING) shouldBe "local-only"
            local.get(dose, PersistentDataType.STRING) shouldBe "1|310000|rum|4"
        }
    }

    test("only the current session can finish loading and its bar waits for the unlock") {
        withSync {
            join()
            val raw = "1|0|1|46000|beer|7"
            load(raw)
            locked = false
            val stale = mockk<Player> {
                every { uniqueId } returns this@withSync.player.uniqueId
                every { isOnline } returns true
            }
            complete(mockk { every { player } returns stale })
            buzz.tick()
            buzz.status(player) shouldContain "недоступны"
            locked = true
            complete()
            buzz.tick()
            buzz.toggle(player) shouldContain "недоступны"
            buzz.sip(player, BrewDrink(BrewRecipe.RUM, 9))
            snapshot() shouldBe raw
            verify(exactly = 0) { player.showBossBar(any()) }
            locked = false
            buzz.tick()
            buzz.tick()
            verify(exactly = 1) { player.showBossBar(any()) }
            now = 46_000
            buzz.tick()
            snapshot() shouldBe "1|0|"
            verify(exactly = 1) { player.hideBossBar(any()) }
            quit()
            complete()
            buzz.status(player) shouldContain "недоступны"
        }
    }

    test("a missing record clears only this component, while future and malformed records survive writes") {
        withSync {
            val other = Identifier.from("arc", "furniture_skill")
            val unrelated = mockk<Data>()
            custom[other] = unrelated
            load("1|1|1|46000|beer|7")
            join()
            custom.keys shouldBe setOf(other)
            complete()
            locked = false
            buzz.tick()
            buzz.status(player) shouldBe "Ясная голова 0/100"
            for (raw in listOf("2|0|", "1|2|", "1|1|2|46000|beer|7", "1|1|1|46000|rum|11", "1|0|" + "x".repeat(130))) {
                load(raw)
                buzz.toggle(player) shouldContain "недоступны"
                buzz.sip(player, BrewDrink(BrewRecipe.BEER, 1))
                snapshot() shouldBe raw
            }
            load("1|1|1|9999|beer|7")
            buzz.status(player) shouldBe "Ясная голова 0/100 · Тихо"
            custom[other] shouldBe unrelated
        }
    }

    test("reload reuses the installed serializer and refuses a disconnected player's writes") {
        withSync {
            buzz.toggle(player)
            buzz.sip(player, BrewDrink(BrewRecipe.MEAD, 8))
            val saved = snapshot()
            HandlerList.unregisterAll(buzz)
            buzz.close()
            BrewBuzz { now }.use { fresh ->
                fresh.connect(plugin)
                fresh.tick()
                fresh.status(player) shouldContain "9/100"
                every { player.isOnline } returns false
                fresh.toggle(player) shouldContain "недоступны"
                snapshot() shouldBe saved
            }
            verify(exactly = 1) { api.registerDataSerializer<Data>(key, any()) }
        }
    }
})

private fun withSync(check: SyncFixture.() -> Unit) = failOnUnsupportedMockBukkitOperation {
    MockBukkitTestRuntime.open().use { paper ->
        val player = paper.addPlayer("Traveler")
        player.gameMode = GameMode.SURVIVAL
        mockkStatic(BukkitHuskSyncAPI::class) {
            mockkObject(player) {
                val fixture = SyncFixture(paper, player)
                fixture.buzz.use { fixture.check() }
            }
        }
    }
}

private class SyncFixture(val paper: MockBukkitTestRuntime, val player: Player) {
    val plugin = paper.createSimplePlugin("ArcGarden")
    val api = mockk<BukkitHuskSyncAPI>()
    val key: Identifier = Identifier.from("arcgarden", "brew_buzz")
    val custom = mutableMapOf<Identifier, Data>()
    private val user = mockk<BukkitUser>()
    private val husk = mockk<HuskSync>()
    private val codec = slot<Serializer<Data>>()
    var now = 10_000L
    var locked = false
    val buzz = BrewBuzz { now }

    init {
        paper.createSimplePlugin("HuskSync")
        every { player.isDead } returns false
        every { player.showBossBar(any()) } just Runs
        every { player.hideBossBar(any()) } just Runs
        every { BukkitHuskSyncAPI.getInstance() } returns api
        every { api.getDataSerializer(key) } answers {
            if (codec.isCaptured) Optional.of(codec.captured) else Optional.empty()
        }
        every { api.registerDataSerializer<Data>(key, capture(codec)) } just Runs
        every { api.getUser(player) } returns user
        every { user.player } returns player
        every { user.customDataStore } returns custom
        every { user.isLocked } answers { locked }
        buzz.connect(plugin)
        paper.server.pluginManager.registerEvents(buzz, plugin)
    }

    fun snapshot(): String = codec.captured.serialize(custom.getValue(key))
    fun load(raw: String) = codec.captured.deserialize(raw).apply(user, husk)
    fun quit() = paper.callEvent(PlayerQuitEvent(player, Component.empty(), PlayerQuitEvent.QuitReason.DISCONNECTED))
    fun join() {
        quit()
        locked = true
        paper.callEvent(PlayerJoinEvent(player, Component.empty()))
    }
    fun complete(source: BukkitUser = user) {
        paper.callEvent(object : BukkitSyncCompleteEvent(source, husk) {})
    }
}

class BrewBuzzSyncFallbackTest : FunSpec({
    test("on a standalone server listener discovery and local persistence work without the HuskSync API") {
        failOnUnsupportedMockBukkitOperation {
            MockBukkitTestRuntime.open().use { paper ->
                val plugin = paper.createSimplePlugin("ArcGarden")
                val player = paper.addPlayer("Local")
                player.gameMode = GameMode.SURVIVAL
                BrewBuzz { 10_000L }.use { buzz ->
                    buzz.connect(plugin)
                    paper.server.pluginManager.registerEvents(buzz, plugin)
                    buzz.toggle(player)
                    buzz.sip(player, BrewDrink(BrewRecipe.BEER, 10))
                }
                BrewBuzz { 16_000L }.use { buzz ->
                    buzz.connect(plugin)
                    buzz.status(player) shouldBe "Тепло 5/100 · 0:30 · Тихо"
                }
            }
        }
    }
})
