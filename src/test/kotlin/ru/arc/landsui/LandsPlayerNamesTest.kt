package ru.arc.landsui

import io.kotest.core.spec.style.StringSpec
import io.kotest.matchers.shouldBe
import io.mockk.every
import io.mockk.mockk
import io.mockk.verify
import me.angeschossen.lands.api.LandsIntegration
import me.angeschossen.lands.api.player.OfflinePlayer
import org.bukkit.Bukkit
import ru.arc.paper.testing.MockBukkitTestRuntime
import java.util.UUID
import java.util.concurrent.CompletableFuture

class LandsPlayerNamesTest : StringSpec({
    "known offline owner and member use the Lands index even with an empty Paper cache" {
        MockBukkitTestRuntime.open().use {
            val owner = UUID.randomUUID()
            val member = UUID.randomUUID()
            val known = mapOf(owner to "OfflineOwner", member to "OfflineMember")
            val integration = mockk<LandsIntegration>()
            val directory = LandsPlayerNameDirectory(known::get) { name -> known.entries.singleOrNull { it.value == name }?.key }
            val gateway = BukkitLandsUiGateway(integration, nameDirectory = directory)

            Bukkit.getPlayer(owner) shouldBe null
            Bukkit.getPlayer(member) shouldBe null
            gateway.playerName(owner) shouldBe "OfflineOwner"
            gateway.playerName(member) shouldBe "OfflineMember"
            gateway.directoryOwner("OfflineMember", setOf(owner, member)) shouldBe member
            gateway.directoryOwner("offlinemember", setOf(owner, member)) shouldBe member
            gateway.directoryOwner("OfflineMember", setOf(owner)) shouldBe null
            gateway.directoryOwner("Offline", setOf(owner, member)) shouldBe null
            gateway.directoryOwner("Offline Member", setOf(owner, member)) shouldBe null
            val reused = LandsPlayerNameDirectory({ "Reused" }) { error("must not scan global profiles") }
            LandsPlayerNames(integration, reused).indexedId("Reused", setOf(owner, member)) shouldBe null
            LandsPlayerNames(integration, directory).commandName(member) shouldBe "OfflineMember"
            verify(exactly = 0) { integration.getOfflineLandPlayer(any()) }
        }
    }

    "unresolved in the Lands index and persisted profile is not a real username" {
        MockBukkitTestRuntime.open().use {
            val unknown = UUID.randomUUID()
            val integration = mockk<LandsIntegration>()
            every { integration.getLandPlayer(unknown) } returns null
            every { integration.getOfflineLandPlayer(unknown) } returns
                CompletableFuture.completedFuture(offlinePlayer(unknown, "unresolved"))
            val names = LandsPlayerNames(integration, LandsPlayerNameDirectory({ "unresolved" }, { unknown }))
            names.knownName(unknown) shouldBe null
            names.commandName(unknown) shouldBe null
        }
    }

    "a cold index reads persisted Lands names asynchronously and keeps them outside command resolution" {
        MockBukkitTestRuntime.open().use {
            val member = UUID.randomUUID()
            val unknown = UUID.randomUUID()
            val integration = mockk<LandsIntegration>()
            val lookup = CompletableFuture<OfflinePlayer?>()
            every { integration.getLandPlayer(member) } returns null
            every { integration.getLandPlayer(unknown) } returns null
            every { integration.getOfflineLandPlayer(member) } returns lookup
            every { integration.getOfflineLandPlayer(unknown) } returns CompletableFuture.completedFuture(offlinePlayer(unknown, unknown.toString()))
            val names = LandsPlayerNames(integration)

            names.knownName(member) shouldBe null
            names.knownName(member) shouldBe null
            lookup.complete(offlinePlayer(member, "StoredMember"))
            names.knownName(member) shouldBe "StoredMember"
            names.commandName(member) shouldBe null
            names.knownName(unknown) shouldBe null
            names.commandName(unknown) shouldBe null
            verify(exactly = 1) { integration.getOfflineLandPlayer(member) }
        }
    }

    "late storage completion cannot overwrite a newer observed name or authorize a reused name" {
        MockBukkitTestRuntime.open().use {
            val member = UUID.randomUUID()
            val other = UUID.randomUUID()
            val integration = mockk<LandsIntegration>()
            val lookup = CompletableFuture<OfflinePlayer?>()
            val olderName = "OldBuilder"
            var currentName: String? = null
            every { integration.getLandPlayer(member) } returns null
            every { integration.getOfflineLandPlayer(member) } returns lookup
            val directory = LandsPlayerNameDirectory({ currentName }) { other }
            val names = LandsPlayerNames(integration, directory)

            names.knownName(member) shouldBe null
            currentName = "NewBuilder"
            names.knownName(member) shouldBe "NewBuilder"
            names.commandName(member) shouldBe null
            lookup.complete(offlinePlayer(member, olderName))
            currentName = null
            names.knownName(member) shouldBe "NewBuilder"
            names.commandName(member) shouldBe null
        }
    }
})

private fun offlinePlayer(id: UUID, storedName: String): OfflinePlayer = mockk {
    every { uid } returns id
    every { name } returns storedName
}
