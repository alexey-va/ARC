package ru.arc.sidebar

import io.kotest.core.spec.style.StringSpec
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.shouldBe
import io.mockk.every
import io.mockk.mockk
import io.mockk.verify
import net.kyori.adventure.text.Component
import org.bukkit.event.server.PluginDisableEvent
import ru.arc.paper.api.ArcSidebarFrame
import ru.arc.paper.api.ArcSidebarHandle
import ru.arc.paper.api.ArcSidebarPriorities
import ru.arc.paper.api.ArcSidebarSelectionSnapshot
import ru.arc.paper.api.ArcSidebarService
import ru.arc.paper.sidebar.PaperArcSidebarService
import ru.arc.paper.testing.MockBukkitTestRuntime

class SectionedSidebarServiceTest : StringSpec({
    "disabling an activity refreshes the base once but disabling ARC never reopens its retired source" {
        MockBukkitTestRuntime.open().use { runtime ->
            val host = runtime.createSimplePlugin("ARC")
            val owner = runtime.createSimplePlugin("ArcEvents")
            val player = runtime.addPlayer("Viewer")
            val previousBoard = player.scoreboard
            val native = PaperArcSidebarService(host)
            SectionedSidebarService(host, native).use { service ->
                val base = service.register(host, "base", ArcSidebarPriorities.BASE)
                val activity = service.register(owner, "event", ArcSidebarPriorities.EVENT)
                val frame = ArcSidebarFrame(Component.text("Base"), emptyList())
                base.show(player, frame)
                activity.show(player, frame)
                var refreshes = 0
                service.refreshPlayer = {
                    refreshes++
                    base.show(it, frame)
                }
                // Native registered its MONITOR listener first. Paper invokes both before plugin.onDisable().
                fun disable(event: PluginDisableEvent) {
                    native.onPluginDisable(event)
                    service.onDisable(event)
                }
                disable(PluginDisableEvent(owner))
                refreshes shouldBe 1
                service.active(player.uniqueId)?.id shouldBe "base"
                disable(PluginDisableEvent(host))
                refreshes shouldBe 1
                service.refreshPlayer shouldBe null
                service.active(player.uniqueId) shouldBe null
                player.scoreboard shouldBe previousBoard
                base.close()
                activity.close()
            }
        }
    }

    "hiding an absent activity keeps native cleanup without refreshing the base sidebar" {
        MockBukkitTestRuntime.open().use { runtime ->
            val host = runtime.createSimplePlugin("ARC")
            val owner = runtime.createSimplePlugin("ArcCasino")
            val player = runtime.addPlayer("Viewer")
            val nativeHandle = mockk<ArcSidebarHandle>(relaxed = true)
            val native = mockk<ArcSidebarService> {
                every { register(any(), any(), any()) } returns nativeHandle
            }
            SectionedSidebarService(host, native).use { service ->
                var refreshes = 0
                service.refreshPlayer = { refreshes++ }
                val handle = service.register(owner, "casino", ArcSidebarPriorities.ACTIVITY)
                handle.hide(player.uniqueId)
                refreshes shouldBe 0
                handle.show(player, ArcSidebarFrame(Component.text("Game"), emptyList()))
                refreshes shouldBe 1
                handle.hide(player.uniqueId)
                refreshes shouldBe 2
                repeat(40) { handle.hide(player.uniqueId) }
                refreshes shouldBe 2
                verify(exactly = 42) { nativeHandle.hide(player.uniqueId) }
            }
        }
    }

    "activity composition follows Core selection and preserves names before restoring original frames" {
        MockBukkitTestRuntime.open().use { runtime ->
            val host = runtime.createSimplePlugin("ARC")
            val farmPlugin = runtime.createSimplePlugin("ArcFarms")
            val eventPlugin = runtime.createSimplePlugin("ArcEvents")
            val player = runtime.addPlayer("Viewer")
            // MockBukkit does not implement Score.customName; test the existing typed service port.
            val native = mockk<ArcSidebarService>()
            var selected = ArcSidebarSelectionSnapshot("ARC", "base", 0)
            var rendered: ArcSidebarFrame? = null
            every { native.active(any()) } answers { selected }
            every { native.register(any(), any(), any()) } answers {
                mockk<ArcSidebarHandle>(relaxed = true).also { handle ->
                    every { handle.show(any(), any()) } answers { rendered = secondArg() }
                }
            }
            val service = SectionedSidebarService(host, native)
            val base = service.register(host, "base", ArcSidebarPriorities.BASE)
            val farm = service.register(farmPlugin, "worksite", ArcSidebarPriorities.ACTIVITY)
            val event = service.register(eventPlugin, "event", ArcSidebarPriorities.EVENT)
            var merged = false
            service.refreshPlayer = { viewer ->
                val rows = composeSidebarSections({ it == SidebarSection.RANK || it == SidebarSection.ACTIVITY && merged }, {
                    if (it == SidebarSection.RANK) listOf(Component.text("Rank")) else service.activity(viewer.uniqueId)?.rows.orEmpty()
                }, Component.empty()) { it == Component.empty() }
                val frame = ArcSidebarFrame(Component.text("Base"), rows)
                base.show(viewer, frame)
                service.present(viewer, frame, merged)
            }
            service.refreshPlayer!!(player)
            selected = ArcSidebarSelectionSnapshot("ArcFarms", "worksite", 100)
            farm.show(player, ArcSidebarFrame(Component.text("Farm"), listOf(Component.text("Harvest"))))
            rendered!!.title shouldBe Component.text("Farm")
            merged = true
            service.refreshPlayer!!(player)
            rendered!!.rows shouldContainExactly listOf(Component.text("Rank"), Component.empty(), Component.text("Harvest"))
            selected = ArcSidebarSelectionSnapshot("ArcEvents", "event", 300)
            event.show(player, ArcSidebarFrame(Component.text("Event"), listOf(Component.text("Goal")), setOf("Alpha")))
            service.active(player.uniqueId)!!.owner shouldBe "ArcEvents"
            rendered!!.rows.last() shouldBe Component.text("Goal")
            rendered!!.hiddenNameEntries shouldBe setOf("Alpha")
            selected = ArcSidebarSelectionSnapshot("ArcFarms", "worksite", 100)
            event.hide(player)
            rendered!!.rows.last() shouldBe Component.text("Harvest")
            rendered!!.hiddenNameEntries shouldBe emptySet()
            merged = false
            service.refreshPlayer!!(player)
            rendered!!.title shouldBe Component.text("Farm")
            selected = ArcSidebarSelectionSnapshot("ARC", "base", 0)
            farm.close()
            rendered!!.rows shouldContainExactly listOf(Component.text("Rank"))
            service.close()
        }
    }
})
