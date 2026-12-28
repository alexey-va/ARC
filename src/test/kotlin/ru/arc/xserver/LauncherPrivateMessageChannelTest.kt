package ru.arc.xserver

import com.Zrips.CMI.CMI
import com.Zrips.CMI.Containers.CMIUser
import com.Zrips.CMI.PlayerManager
import io.kotest.core.spec.style.FreeSpec
import io.kotest.matchers.shouldBe
import io.mockk.every
import io.mockk.mockk
import io.mockk.verify
import net.kyori.adventure.text.Component
import org.bukkit.Server
import org.bukkit.entity.Player
import org.bukkit.plugin.Plugin
import org.bukkit.plugin.PluginManager
import org.bukkit.plugin.messaging.Messenger
import org.bukkit.plugin.messaging.PluginMessageListenerRegistration
import java.io.ByteArrayOutputStream
import java.io.DataOutputStream
import java.nio.ByteBuffer
import java.util.UUID
import java.util.logging.Logger

class LauncherPrivateMessageChannelTest : FreeSpec({
    "accepts only once and returns the exact acknowledgement over the recipient connection" {
        PaperFixture().use { paper ->
            val content = "<red>Привет 🙂"
            paper.receive(42, content)
            paper.receive(42, content)

            paper.messages shouldBe listOf(Component.text("ЛС из лаунчера · Sender_1: $content"))
            paper.acknowledgements shouldBe List(2) { acknowledgement(42, true) }
        }
    }

    "enforces live CMI privacy and refuses unavailable or still-loading CMI state" {
        PaperFixture().use { paper ->
            every { paper.user.isVanished } returns true
            paper.receive(1)
            every { paper.user.isVanished } returns false
            every { paper.user.isAcceptingPM } returns false
            paper.receive(2)
            every { paper.user.isAcceptingPM } returns true
            every { paper.user.isIgnoring(SENDER) } returns true
            paper.receive(3)
            every { paper.user.isIgnoring(SENDER) } returns false
            every { paper.user.isSilenceMode } returns true
            paper.receive(4)
            every { paper.user.isSilenceMode } returns false
            every { paper.cmi.isFullyLoaded } returns false
            paper.receive(5)
            every { paper.cmi.isFullyLoaded } returns true
            every { paper.playerManager.allUsers } returns emptyMap()
            paper.receive(6)
            every { paper.cmi.isEnabled } returns false
            paper.receive(7)
            every { paper.plugins.getPlugin("CMI") } returns null
            paper.receive(8)
            every { paper.plugins.getPlugin("CMI") } returns paper.cmi
            every { paper.cmi.isEnabled } returns true
            every { paper.playerManager.allUsers } throws IllegalStateException("Текст из ошибочного запроса")
            paper.receive(9)

            paper.messages shouldBe emptyList()
            paper.acknowledgements shouldBe (1L..9L).map { acknowledgement(it, false) }
            verify(exactly = 1) { paper.logger.warning("Launcher PM submission failed for request 9 (IllegalStateException)") }
        }
    }

    "confines delivery to Classic, the current live carrier, and the primary thread" {
        PaperFixture().use { paper ->
            paper.backend = "test-node"
            paper.receive(1)
            paper.backend = "parkour"
            every { paper.player.uniqueId } returns SENDER
            paper.receive(2)
            every { paper.player.uniqueId } returns RECIPIENT
            every { paper.player.isOnline } returns false
            paper.receive(3)
            every { paper.player.isOnline } returns true
            every { paper.server.getPlayer(RECIPIENT) } returns mockk<Player>()
            paper.receive(4)
            every { paper.server.getPlayer(RECIPIENT) } returns paper.player
            every { paper.server.isPrimaryThread } returns false
            paper.receive(5)
            every { paper.server.isPrimaryThread } returns true
            every { paper.player.listeningPluginChannels } returns emptySet()
            paper.receive(6)

            paper.messages shouldBe emptyList()
            paper.acknowledgements shouldBe listOf(acknowledgement(1, false))
        }
    }

    "registers both directions and closes the listener and its receipts once" {
        PaperFixture().use { paper ->
            verify(exactly = 1) { paper.messenger.registerIncomingPluginChannel(paper.plugin, CHANNEL, paper.channel) }
            verify(exactly = 1) { paper.messenger.registerOutgoingPluginChannel(paper.plugin, CHANNEL) }
            paper.channel.close()
            paper.channel.close()
            paper.receive(1)
            verify(exactly = 1) { paper.messenger.unregisterIncomingPluginChannel(paper.plugin, CHANNEL, paper.channel) }
            verify(exactly = 1) { paper.messenger.unregisterOutgoingPluginChannel(paper.plugin, CHANNEL) }
            paper.messages shouldBe emptyList()
            paper.acknowledgements shouldBe emptyList()
        }
    }

    "validates the exact modified UTF frame and bounds before delivery" {
        val now = 1_700_000_000_000L
        val maximum = "界".repeat(300)
        val valid = request(1, now + 55_000, content = maximum, senderName = "A".repeat(16))
        LauncherPrivateMessageRequest.decode(valid, now)?.content shouldBe maximum
        val malformedUtf = request(1, now + 45_000, content = "a").also { it[it.lastIndex] = 0xC0.toByte() }
        val invalid = listOf(
            valid.copyOf(1),
            valid + 0,
            ByteArray(1_025),
            valid.clone().also { it[0] = 2 },
            valid.clone().also { it[1] = 2 },
            request(0, now + 45_000),
            request(9_007_199_254_740_992L, now + 45_000),
            request(1, now),
            request(1, now + 55_001),
            request(1, now + 45_000, sender = UUID(0, 0)),
            request(1, now + 45_000, recipient = UUID(0, 0)),
            request(1, now + 45_000, recipient = SENDER),
            request(1, now + 45_000, senderName = "ab"),
            request(1, now + 45_000, senderName = "A".repeat(17)),
            request(1, now + 45_000, senderName = ".Bedrock"),
            request(1, now + 45_000, content = maximum + "x"),
            request(1, now + 45_000, content = ""),
            request(1, now + 45_000, content = "   "),
            request(1, now + 45_000, content = "a\nb"),
            request(1, now + 45_000, content = "a\u0000b"),
            request(1, now + 45_000, content = "a\u2028b"),
            request(1, now + 45_000, content = "a\u2029b"),
            request(1, now + 45_000, content = "a\uD800b"),
            malformedUtf,
        )
        for (frame in invalid) LauncherPrivateMessageRequest.decode(frame, now) shouldBe null
    }
})

private class PaperFixture : AutoCloseable {
    val plugin = mockk<Plugin>()
    val server = mockk<Server>()
    val messenger = mockk<Messenger>(relaxUnitFun = true)
    val plugins = mockk<PluginManager>()
    val cmi = mockk<CMI>()
    val playerManager = mockk<PlayerManager>()
    val user = mockk<CMIUser>()
    val player = mockk<Player>()
    val logger = mockk<Logger>(relaxUnitFun = true)
    var backend = "spawn"
    val messages = mutableListOf<Component>()
    val acknowledgements = mutableListOf<List<Byte>>()
    val channel: LauncherPrivateMessageChannel

    init {
        every { plugin.server } returns server
        every { plugin.logger } returns logger
        every { plugin.isEnabled } returns true
        every { server.isPrimaryThread } returns true
        every { server.messenger } returns messenger
        every { server.pluginManager } returns plugins
        every { server.getPlayer(RECIPIENT) } returns player
        every { messenger.registerIncomingPluginChannel(plugin, CHANNEL, any()) } returns mockk<PluginMessageListenerRegistration>()
        every { plugins.getPlugin("CMI") } returns cmi
        every { cmi.isEnabled } returns true
        every { cmi.isFullyLoaded } returns true
        every { cmi.playerManager } returns playerManager
        every { playerManager.allUsers } returns mapOf(RECIPIENT to user)
        every { user.isVanished } returns false
        every { user.isSilenceMode } returns false
        every { user.isAcceptingPM } returns true
        every { user.isIgnoring(SENDER) } returns false
        every { player.uniqueId } returns RECIPIENT
        every { player.isOnline } returns true
        every { player.listeningPluginChannels } returns setOf(CHANNEL)
        every { player.sendMessage(any<Component>()) } answers { messages.add(firstArg()); Unit }
        every { player.sendPluginMessage(plugin, CHANNEL, any()) } answers { acknowledgements.add(thirdArg<ByteArray>().toList()); Unit }
        channel = LauncherPrivateMessageChannel(plugin) { backend }
    }

    fun receive(id: Long, content: String = "Привет") {
        channel.onPluginMessageReceived(CHANNEL, player, request(id, System.currentTimeMillis() + 45_000, content = content))
    }

    override fun close() = channel.close()
}

private val CHANNEL = LauncherPrivateMessageChannel.CHANNEL
private val SENDER = UUID.fromString("f933e205-ffd1-4d87-a4fa-3dcb7e0af85e")
private val RECIPIENT = UUID.fromString("256dbea4-9f2d-4873-b85f-b7fa8a9e6500")

private fun request(
    id: Long,
    expiry: Long,
    sender: UUID = SENDER,
    recipient: UUID = RECIPIENT,
    senderName: String = "Sender_1",
    content: String = "Привет",
): ByteArray = ByteArrayOutputStream().also { bytes ->
    DataOutputStream(bytes).use { out ->
        out.writeByte(1)
        out.writeByte(1)
        out.writeLong(id)
        out.writeLong(expiry)
        out.writeLong(sender.mostSignificantBits)
        out.writeLong(sender.leastSignificantBits)
        out.writeUTF(senderName)
        out.writeLong(recipient.mostSignificantBits)
        out.writeLong(recipient.leastSignificantBits)
        out.writeUTF(content)
    }
}.toByteArray()

private fun acknowledgement(id: Long, accepted: Boolean): List<Byte> =
    ByteBuffer.allocate(27).put(1).put(2).putLong(id)
        .putLong(RECIPIENT.mostSignificantBits).putLong(RECIPIENT.leastSignificantBits)
        .put(if (accepted) 1 else 0).array().toList()
