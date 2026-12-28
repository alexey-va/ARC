package ru.arc.cosmetics

import io.kotest.core.spec.style.StringSpec
import io.kotest.matchers.shouldBe
import io.mockk.every
import io.mockk.mockk
import io.mockk.slot
import org.bukkit.entity.Player
import org.bukkit.plugin.Plugin
import ru.arc.core.Tasks
import ru.arc.core.TestTaskScheduler
import java.io.ByteArrayOutputStream
import java.io.DataInputStream
import java.io.DataOutputStream
import java.util.UUID

class WardrobeSkinsTest : StringSpec({
    "only the current request accepts a receipt, with timeout and shutdown releasing pending selections" {
        val scheduler = TestTaskScheduler()
        Tasks.withScheduler(scheduler) {
            val channel = "arc:wardrobe_skin_v1"
            val plugin = mockk<Plugin>(relaxed = true)
            val player = mockk<Player>(relaxed = true)
            val sent = slot<ByteArray>()
            every { player.uniqueId } returns UUID.randomUUID()
            every { player.isOnline } returns true
            every { player.listeningPluginChannels } returns setOf(channel)
            every { player.hasPermission(any<String>()) } returns true
            every { player.sendPluginMessage(plugin, channel, capture(sent)) } returns Unit
            val skins = WardrobeSkinChannel(plugin)
            val fox = SkinChoice.Preset("fox")
            val first = skins.apply(player, fox)
            val payload = sent.captured
            val input = DataInputStream(payload.inputStream())
            val nonce = UUID(input.readLong(), input.readLong())
            input.readUTF() shouldBe "PRESET"
            input.readUTF() shouldBe "fox"
            input.available() shouldBe 0
            skins.apply(player, SkinChoice.Clear).join() shouldBe SkinResult.COOLDOWN
            fun reply(id: UUID) = ByteArrayOutputStream().also {
                DataOutputStream(it).apply { writeLong(id.mostSignificantBits); writeLong(id.leastSignificantBits); writeUTF("APPLIED") }
            }.toByteArray()
            skins.onPluginMessageReceived(channel, player, reply(UUID.randomUUID()))
            skins.onPluginMessageReceived(channel, player, reply(nonce) + 1.toByte())
            first.isDone shouldBe false
            skins.onPluginMessageReceived(channel, player, reply(nonce))
            first.join() shouldBe SkinResult.APPLIED
            val second = skins.apply(player, SkinChoice.Nickname("Alice_23"))
            skins.onPluginMessageReceived(channel, player, reply(nonce))
            second.isDone shouldBe false
            scheduler.tick(1300)
            second.join() shouldBe SkinResult.TIMEOUT
            every { player.hasPermission("skinsrestorer.command.set.url") } returns false
            skins.apply(player, SkinChoice.Upload("https://example.org/a.png")).join() shouldBe SkinResult.DENIED
            val third = skins.apply(player, SkinChoice.Clear)
            val rejoined = mockk<Player>(relaxed = true)
            val uuid = player.uniqueId
            every { rejoined.uniqueId } returns uuid
            every { rejoined.isOnline } returns true
            every { rejoined.listeningPluginChannels } returns setOf(channel)
            every { rejoined.hasPermission(any<String>()) } returns true
            val fourth = skins.apply(rejoined, fox)
            third.join() shouldBe SkinResult.UNAVAILABLE
            fourth.isDone shouldBe false
            skins.close()
            fourth.join() shouldBe SkinResult.UNAVAILABLE
            scheduler.pendingCount() shouldBe 0
        }
    }

    "skin selection validates before transport and sends no other player identifier" {
        val nonce = UUID(1, 2)
        wardrobePresets.distinctBy { it.texture }.size shouldBe 12
        wardrobePresets.distinctBy { it.id }.size shouldBe 12
        listOf(SkinChoice.Nickname("a b"), SkinChoice.Nickname("a".repeat(17)),
            SkinChoice.Preset("not-offered"), SkinChoice.Upload("file:///input.png"),
            SkinChoice.Upload("https://a.com/" + "a".repeat(512))).forEach {
            encodeSkinChoice(nonce, it) shouldBe null
        }
        encodeSkinChoice(nonce, SkinChoice.Clear)?.size shouldBe 25
    }
})
