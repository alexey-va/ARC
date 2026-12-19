package ru.arc.hooks.cmi

import com.Zrips.CMI.CMI
import com.Zrips.CMI.Containers.CMIUser
import com.Zrips.CMI.PlayerManager
import io.kotest.core.spec.style.FreeSpec
import io.kotest.matchers.shouldBe
import io.mockk.every
import io.mockk.mockk
import io.mockk.verify
import io.papermc.paper.event.player.AsyncChatEvent
import io.papermc.paper.event.player.PlayerTrackEntityEvent
import net.kyori.adventure.audience.Audience
import org.bukkit.entity.Player
import org.bukkit.event.player.PlayerQuitEvent
import org.bukkit.event.player.PlayerRegisterChannelEvent
import org.bukkit.plugin.Plugin
import java.nio.ByteBuffer
import java.util.UUID

class IgnoreVisibilityTest : FreeSpec({
    "join in either order, reconnect with a new entity id, unignore and preserve the reverse direction" {
        for (viewerFirst in listOf(false, true)) Fixture().use { f ->
            val viewer = f.viewer
            val target = f.target
            f.chat += target.uniqueId
            f.join(viewerFirst)
            val rules = f.visibility
            rules.entityIds(viewer.uniqueId) shouldBe setOf(42)
            rules.ignoresProfile(viewer.uniqueId, target.uniqueId) shouldBe true
            rules.ignoresProfile(target.uniqueId, viewer.uniqueId) shouldBe false
            rules.blocksPvp(target.uniqueId, viewer.uniqueId) shouldBe true
            rules.blocksPvp(viewer.uniqueId, target.uniqueId) shouldBe true
            verify(exactly = 1) { viewer.hidePlayer(f.plugin, target) }
            verify(exactly = 0) { target.hidePlayer(any(), any()) }
            val console = mockk<Audience>()
            val event = mockk<AsyncChatEvent>()
            val viewers = mutableSetOf<Audience>(viewer, target, console)
            every { event.player } returns target
            every { event.viewers() } returns viewers
            rules.onChat(event)
            viewers shouldBe setOf(target, console)
            rules.onQuit(mockk { every { player } returns target })
            rules.entityIds(viewer.uniqueId) shouldBe emptySet()
            rules.ignoresChat(viewer.uniqueId, target.uniqueId) shouldBe true
            val fresh = playerFixture(51, target.uniqueId)
            rules.join(fresh)
            rules.onQuit(mockk { every { player } returns target })
            rules.entityIds(viewer.uniqueId) shouldBe setOf(51)
            rules.blocksPvp(fresh.uniqueId, viewer.uniqueId) shouldBe true
            verify { viewer.hidePlayer(f.plugin, fresh) }
            f.chat.clear()
            rules.changed(f.owner)
            rules.entityIds(viewer.uniqueId) shouldBe emptySet()
            rules.ignoresChat(viewer.uniqueId, target.uniqueId) shouldBe false
            rules.blocksPvp(fresh.uniqueId, viewer.uniqueId) shouldBe false
            verify(exactly = 1) { viewer.showPlayer(f.plugin, fresh) }
        }
    }

    "each menu combination controls chat, TAB and entity tracking independently" {
        for (bits in 0..7) Fixture().use { f ->
            f.join()
            val choice = IgnoreOptions(bits and 1 != 0, bits and 2 != 0, bits and 4 != 0)
            val viewer = f.viewer
            val id = viewer.uniqueId
            val target = f.target
            val other = target.uniqueId
            val rules = f.visibility
            rules.update(viewer, other, choice) shouldBe true
            rules.options(viewer, other) shouldBe choice
            rules.ignoresProfile(id, other) shouldBe (choice.tab && choice.world)
            rules.ignoresChat(id, other) shouldBe choice.chat
            rules.blocksPvp(id, other) shouldBe choice.world
            rules.blocksPvp(other, id) shouldBe choice.world
            rules.blocksPvp(id, id) shouldBe false
            (other in f.chat) shouldBe choice.chat
            (42 in rules.entityIds(id)) shouldBe choice.world
            val track = mockk<PlayerTrackEntityEvent>(relaxed = true)
            every { track.player } returns viewer
            every { track.entity } returns target
            rules.onTrack(track)
            verify(exactly = if (choice.world) 1 else 0) { track.isCancelled = true }
            val unlist = if (choice.tab && !choice.world) 1 else 0
            verify(exactly = unlist) { viewer.unlistPlayer(target) }
            rules.update(viewer, other, IgnoreOptions.NONE) shouldBe true
            rules.blocksPvp(id, other) shouldBe false
            rules.blocksPvp(other, id) shouldBe false
            rules.configured(viewer) shouldBe emptyMap()
            verify(exactly = unlist) { viewer.listPlayer(target) }
            verify(exactly = if (choice.chat) 2 else 0) { f.owner.addForDelayedSave() }
        }
    }

    "PvP resumes only after the last world rule is cleared, without affecting a third player" {
        Fixture().use { f ->
            val first = f.viewer.uniqueId
            val second = f.target.uniqueId
            val third = playerFixture(43)
            f.saved[second] = mapOf(first to IgnoreOptions(world = true))
            f.users[second] = mockk(relaxed = true) { every { ignores } returns mutableSetOf<UUID>() }
            f.join()
            val rules = f.visibility
            rules.join(third)
            rules.update(f.viewer, second, IgnoreOptions.FULL) shouldBe true
            rules.blocksPvp(first, third.uniqueId) shouldBe false
            rules.blocksPvp(third.uniqueId, second) shouldBe false
            rules.update(f.viewer, second, IgnoreOptions(chat = true)) shouldBe true
            rules.blocksPvp(first, second) shouldBe true
            rules.blocksPvp(second, first) shouldBe true
            rules.update(f.target, first, IgnoreOptions(tab = true)) shouldBe true
            rules.blocksPvp(first, second) shouldBe false
            rules.blocksPvp(second, first) shouldBe false
        }
    }

    "CMI reload cannot restore a deleted entry, and the next toggle keeps unrelated custom rules" {
        Fixture().use { f ->
            f.join()
            val id = f.target.uniqueId
            val rules = f.visibility
            val next = UUID.randomUUID()
            val displayOnly = IgnoreOptions(tab = true, world = true)
            rules.update(f.viewer, id, displayOnly) shouldBe true
            f.chat += UUID.randomUUID()
            rules.beforeEdit(f.owner)
            f.chat shouldBe emptySet()
            f.chat += next
            rules.changed(f.owner)
            rules.options(f.viewer, id) shouldBe displayOnly
            rules.options(f.viewer, next) shouldBe IgnoreOptions.FULL
            f.chat.clear()
            rules.changed(f.owner)
            rules.options(f.viewer, id) shouldBe displayOnly
            rules.options(f.viewer, next) shouldBe IgnoreOptions.NONE
            rules.update(f.viewer, id, IgnoreOptions.NONE) shouldBe true
            f.chat += next
            rules.beforeEdit(f.owner)
            f.chat shouldBe emptySet()
        }
    }

    "mirror wins before CMI finishes login and snapshots are replayed on channel registration" {
        Fixture().use { f ->
            f.saved[f.viewer.uniqueId] = mapOf(f.target.uniqueId to IgnoreOptions.FULL)
            f.users.remove(f.viewer.uniqueId)
            f.join()
            f.visibility.entityIds(f.viewer.uniqueId) shouldBe setOf(42)
            f.visibility.blocksPvp(f.target.uniqueId, f.viewer.uniqueId) shouldBe true
            f.users[f.viewer.uniqueId] = f.owner
            every { f.viewer.listeningPluginChannels } returns setOf(IgnoreVisibility.CHANNEL)
            f.visibility.onChannel(PlayerRegisterChannelEvent(f.viewer, IgnoreVisibility.CHANNEL))
            f.chat shouldBe setOf(f.target.uniqueId)
            verify { f.viewer.sendPluginMessage(f.plugin, IgnoreVisibility.CHANNEL, match { it.size == 18 && it.last() == 3.toByte() }) }
        }
    }

    "all includes only real profiles, survives reset of individual state, and never reveals a default-hidden player" {
        Fixture().use { f ->
            f.chat += IGNORE_ALL
            f.chat += f.target.uniqueId
            f.join()
            val v = f.viewer
            val rules = f.visibility
            val third = playerFixture(43)
            rules.join(third)
            rules.blocksPvp(v.uniqueId, v.uniqueId) shouldBe false
            rules.blocksPvp(v.uniqueId, UUID.randomUUID()) shouldBe false
            rules.blocksPvp(third.uniqueId, v.uniqueId) shouldBe true
            rules.blocksPvp(v.uniqueId, third.uniqueId) shouldBe true
            rules.blocksPvp(f.target.uniqueId, third.uniqueId) shouldBe false
            rules.ignoresProfile(v.uniqueId, UUID.randomUUID()) shouldBe false
            rules.ignoresProfile(v.uniqueId, v.uniqueId) shouldBe false
            rules.ignoresProfile(v.uniqueId, f.target.uniqueId) shouldBe true
            rules.update(v, f.target.uniqueId, IgnoreOptions.NONE) shouldBe false
            rules.update(v, IGNORE_ALL, IgnoreOptions.NONE) shouldBe true
            rules.blocksPvp(v.uniqueId, third.uniqueId) shouldBe false
            rules.blocksPvp(f.target.uniqueId, v.uniqueId) shouldBe true
            rules.options(v, f.target.uniqueId) shouldBe IgnoreOptions.FULL
            every { f.target.isVisibleByDefault } returns false
            rules.close()
            verify(exactly = 1) { v.showPlayer(f.plugin, third) }
            verify(exactly = 0) { v.showPlayer(any(), f.target) }
        }
    }

    "menu rejects self, unknown UUID, lost permission, forged all and a stale session" {
        Fixture().use { f ->
            f.join()
            val v = f.viewer
            val rules = f.visibility
            rules.update(v, v.uniqueId, IgnoreOptions.FULL) shouldBe false
            rules.update(v, UUID.randomUUID(), IgnoreOptions.FULL) shouldBe false
            rules.update(v, IGNORE_ALL, IgnoreOptions.FULL) shouldBe false
            rules.update(playerFixture(55, v.uniqueId), f.target.uniqueId, IgnoreOptions.FULL) shouldBe false
            every { v.hasPermission("cmi.command.ignore") } returns false
            rules.update(v, f.target.uniqueId, IgnoreOptions.FULL) shouldBe false
            f.saved shouldBe emptyMap()
        }
    }

    "wire carries only big-endian target UUIDs and the public chat and TAB bits" {
        val chat = UUID(1, 2)
        val tab = UUID(3, 4)
        val world = UUID(5, 6)
        val rules = linkedMapOf(chat to IgnoreOptions(chat = true), tab to IgnoreOptions(tab = true), world to IgnoreOptions(world = true))
        ignorePayload(rules).toList() shouldBe ByteBuffer.allocate(35).put(1).putLong(1).putLong(2).put(1)
            .putLong(3).putLong(4).put(2).array().toList()
        ignorePayload(rules + (IGNORE_ALL to IgnoreOptions.FULL)).toList() shouldBe
            ByteBuffer.allocate(18).put(1).putLong(-1).putLong(-1).put(3).array().toList()
        ignorePayload(emptyMap()).toList() shouldBe listOf(1.toByte())
    }
})

private fun playerFixture(entity: Int, id: UUID = UUID.randomUUID()) = mockk<Player>(relaxed = true) {
    every { uniqueId } returns id
    every { entityId } returns entity
    every { name } returns "Test$entity"
    every { isVisibleByDefault } returns true
    every { canSee(any<Player>()) } returns true
    every { unlistPlayer(any()) } returns true
    every { hasPermission("cmi.command.ignore") } returns true
    every { listeningPluginChannels } returns emptySet()
}

private class Fixture : AutoCloseable {
    val plugin = mockk<Plugin>(relaxed = true)
    val viewer = playerFixture(41)
    val target = playerFixture(42)
    val chat = mutableSetOf<UUID>()
    val owner = mockk<CMIUser>(relaxed = true) {
        every { uniqueId } returns viewer.uniqueId
        every { ignores } answers { chat }
        every { ignores = any() } answers { chat.clear(); chat.addAll(firstArg<Set<UUID>>()); Unit }
    }
    val users = mutableMapOf(viewer.uniqueId to owner)
    val saved = mutableMapOf<UUID, IgnoreRules>()
    private val mirror = mockk<IgnoreMirror> {
        every { current(any()) } answers { saved[firstArg()] }
        every { changed(any(), any()) } answers { saved[firstArg()] = secondArg() }
    }
    private val manager = mockk<PlayerManager> { every { allUsers } returns users }
    private val cmi = mockk<CMI> { every { playerManager } returns manager }
    val visibility = IgnoreVisibility(plugin, cmi, mirror)

    fun join(viewerFirst: Boolean = true) {
        if (viewerFirst) visibility.join(viewer)
        visibility.join(target)
        if (!viewerFirst) visibility.join(viewer)
    }

    override fun close() = visibility.close()
}
