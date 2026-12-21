package ru.arc.listeners

import com.Zrips.CMI.Containers.CMIUser
import com.Zrips.CMI.events.CMIUserHomeCreateEvent
import io.kotest.core.spec.style.StringSpec
import io.mockk.every
import io.mockk.justRun
import io.mockk.mockk
import io.mockk.verify
import org.bukkit.entity.Player
import ru.arc.hooks.HomePlacementPolicy

class CmiHomePlacementTest : StringSpec({
    "CMI creation is cancelled on Spawn for online and offline targets only" {
        val player = mockk<Player>()
        justRun { player.sendMessage(HomePlacementPolicy.denied) }
        val user = mockk<CMIUser>()
        val event = mockk<CMIUserHomeCreateEvent>()
        every { event.user } returns user
        justRun { event.isCancelled = true }
        every { user.player } returns player

        CMIListener(mockk()) { "survival" }.onHomeCreate(event)
        verify(exactly = 0) { event.isCancelled = true }
        val spawn = CMIListener(mockk()) { "spawn" }
        spawn.onHomeCreate(event)
        every { user.player } returns null
        spawn.onHomeCreate(event)
        verify(exactly = 2) { event.isCancelled = true }
        verify(exactly = 1) { player.sendMessage(HomePlacementPolicy.denied) }
    }
})
