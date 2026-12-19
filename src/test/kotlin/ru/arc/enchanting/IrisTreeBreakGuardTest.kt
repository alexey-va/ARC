package ru.arc.enchanting

import io.kotest.core.spec.style.StringSpec
import io.kotest.matchers.shouldBe
import io.mockk.every
import io.mockk.mockk
import org.bukkit.block.Block
import org.bukkit.entity.Player
import org.bukkit.event.EventPriority
import org.bukkit.event.HandlerList
import org.bukkit.event.Listener
import org.bukkit.event.block.BlockBreakEvent
import org.bukkit.plugin.Plugin
import org.bukkit.plugin.RegisteredListener
import ru.arc.paper.testing.MockBukkitTestRuntime

private class TreeProbe(block: Block, player: Player) : BlockBreakEvent(block, player)

class IrisTreeBreakGuardTest : StringSpec({
    "only the first hit reaches BlockTrack; other listeners see all probes and can veto" {
        MockBukkitTestRuntime.open().use { runtime ->
            val player = runtime.addPlayer("Woodcutter")
            val block = player.location.block
            val original = BlockBreakEvent(block, player)
            val repeat = TreeProbe(block, player)
            val leaf = TreeProbe(block, player)
            val other = TreeProbe(block, player)
            val handlers = HandlerList()
            val ae = mockk<Plugin>()
            every { ae.isEnabled } returns true
            val tracked = mutableListOf<BlockBreakEvent>()
            val native = RegisteredListener(object : Listener {}, { _, event ->
                tracked += event as BlockBreakEvent
            }, EventPriority.NORMAL, ae, false)
            handlers.register(native)
            var seen = 0
            handlers.register(RegisteredListener(object : Listener {}, { _, event ->
                seen++
                if (event === leaf) leaf.isCancelled = true
            }, EventPriority.HIGH, ae, false))
            fun dispatch(event: BlockBreakEvent) = handlers.registeredListeners.forEach { it.callEvent(event) }
            val guard = IrisTreeBreakGuard(handlers, native) { it !== other }
            try {
                dispatch(original)
                dispatch(repeat)
                dispatch(leaf)
                dispatch(other)
                tracked shouldBe listOf(original, other)
                seen shouldBe 4
                leaf.isCancelled shouldBe true
                original.isCancelled shouldBe false
                guard.diagnostics() shouldBe "irisTreeBlockTrack=on skipped=2"
            } finally {
                guard.close()
            }
            guard.close()
            dispatch(leaf)
            tracked shouldBe listOf(original, other, leaf)
            handlers.registeredListeners.count { it === native } shouldBe 1
            handlers.unregister(ae)
        }
    }

    "a removed provider registration stays removed on close" {
        val handlers = HandlerList()
        val ae = mockk<Plugin>()
        val native = RegisteredListener(object : Listener {}, { _, _ -> }, EventPriority.NORMAL, ae, false)
        handlers.register(native)
        val guard = IrisTreeBreakGuard(handlers, native) { true }
        handlers.unregister(ae)
        guard.close()
        handlers.registeredListeners.size shouldBe 0
        guard.diagnostics() shouldBe "irisTreeBlockTrack=inactive skipped=0"
    }

    "missing Iris or an unknown AE release never changes the event bus" {
        val ae = mockk<Plugin>()
        val owner = mockk<Plugin>()
        val iris = mockk<Plugin>()
        IrisTreeBreakGuard.bind(owner, ae, null) shouldBe null
        every { ae.isEnabled } returns true
        every { ae.pluginMeta.version } returns "9.25.2"
        every { iris.isEnabled } returns true
        every { owner.logger } returns java.util.logging.Logger.getAnonymousLogger()
        IrisTreeBreakGuard.bind(owner, ae, iris) shouldBe null
    }
})
