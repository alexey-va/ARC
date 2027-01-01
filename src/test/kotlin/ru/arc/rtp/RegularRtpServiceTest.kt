package ru.arc.rtp

import io.kotest.core.spec.style.FreeSpec
import io.kotest.matchers.shouldBe
import io.mockk.every
import io.mockk.mockk
import org.bukkit.World
import org.bukkit.entity.Player

class RegularRtpServiceTest :
    FreeSpec({
        val player = mockk<Player>()
        val world = mockk<World>()
        every { player.hasPermission(any<String>()) } returns false

        "preserves the BetterRTP player command with provider cooldowns" {
            every { world.name } returns "mining"
            RegularRtpService.buildCommand(RtpProvider.BETTERRTP, player, world) shouldBe
                "betterrtp world mining"
        }

        "uses the permanent LeafRTP region for a regular player request" {
            every { world.name } returns "vanilla"
            RegularRtpService.buildCommand(RtpProvider.LEAFRTP, player, world) shouldBe
                "rtp region=vanilla"
        }

        "a transferred player whose saved Nether world denies rtp.use can use the permitted destination" {
            every { world.name } returns "vanilla"
            var apiCalls = 0
            var commandCalls = 0
            val result =
                RegularRtpService.start(
                    RtpProvider.LEAFRTP, player, world, serverTransfer = true,
                    destinationAllowed = { true },
                    startLeafTransfer = { apiCalls++; FirstRtpResult.Started(RtpProvider.LEAFRTP, "api") },
                    dispatch = { commandCalls++; false },
                )

            result shouldBe FirstRtpResult.Started(RtpProvider.LEAFRTP, "api")
            apiCalls shouldBe 1
            commandCalls shouldBe 0
        }

        "an explicit vanilla choice from the End uses destination permissions and submits only once" {
            val worlds = RtpWorldBinding("world_iris_survival", setOf("vanilla", "mining"))
            val source = mockk<World>()
            every { source.name } returns "world_the_end"
            every { player.world } returns source
            every { player.hasPermission("rtp.use") } returns false
            worlds.networkWorld(NetworkRtpRequest.CURRENT_WORLD, source.name) shouldBe null
            val target = worlds.networkWorld("vanilla", source.name)
            target shouldBe "vanilla"
            every { world.name } returns requireNotNull(target)
            var checks = 0
            var apiCalls = 0
            var commands = 0
            val result =
                RegularRtpService.start(
                    RtpProvider.LEAFRTP, player, world, serverTransfer = false,
                    worlds = worlds,
                    destinationAllowed = { checks++; true },
                    startLeafTransfer = { apiCalls++; FirstRtpResult.Started(RtpProvider.LEAFRTP, "api") },
                    dispatch = { commands++; false },
                )

            result shouldBe FirstRtpResult.Started(RtpProvider.LEAFRTP, "api")
            checks shouldBe 1
            apiCalls shouldBe 1
            commands shouldBe 0
        }

        "a denied destination from the End does not start either route" {
            val source = mockk<World>()
            every { source.name } returns "world_the_end"
            every { player.world } returns source
            every { player.hasPermission("rtp.use") } returns false
            every { world.name } returns "mining"
            RegularRtpService.start(
                RtpProvider.LEAFRTP, player, world, serverTransfer = false,
                destinationAllowed = { false },
                startLeafTransfer = { error("must not start API transfer") },
                dispatch = { error("must not dispatch a player command") },
            ) shouldBe FirstRtpResult.Rejected("нет доступа к выбранному направлению")
        }

        "does not bypass a direct denial inside an open world" {
            every { world.name } returns "vanilla"
            every { player.world } returns world
            var apiCalls = 0
            val result =
                RegularRtpService.start(
                    RtpProvider.LEAFRTP, player, world, serverTransfer = false,
                    destinationAllowed = { error("must respect a direct denial") },
                    startLeafTransfer = { apiCalls++; FirstRtpResult.Started(RtpProvider.LEAFRTP, "api") },
                    dispatch = { error("the player command is unavailable") },
                )

            result shouldBe FirstRtpResult.Rejected("нет доступа к выбранному направлению")
            apiCalls shouldBe 0
        }

        "a missing command is not retried as a second teleport or shown as a provider error" {
            every { world.name } returns "vanilla"
            every { player.hasPermission("rtp.use") } returns true
            var dispatches = 0
            RegularRtpService.start(
                RtpProvider.LEAFRTP, player, world, serverTransfer = false,
                destinationAllowed = { error("not a transfer") },
                startLeafTransfer = { error("must not replay") },
                dispatch = { dispatches++; false },
            ) shouldBe FirstRtpResult.Rejected("телепортация временно недоступна")
            dispatches shouldBe 1
        }

        "does not start a transferred RTP when the destination permission is denied" {
            every { world.name } returns "vanilla"
            every { player.hasPermission("rtp.use") } returns false
            var apiCalls = 0
            var commandCalls = 0
            val result =
                RegularRtpService.start(
                    RtpProvider.LEAFRTP, player, world, serverTransfer = true,
                    destinationAllowed = { false },
                    startLeafTransfer = { apiCalls++; FirstRtpResult.Started(RtpProvider.LEAFRTP, "api") },
                    dispatch = { commandCalls++; true },
                )

            result shouldBe FirstRtpResult.Rejected("нет доступа к выбранному направлению")
            apiCalls shouldBe 0
            commandCalls shouldBe 0
        }

        "uses the normal player command when the player already has rtp.use" {
            every { world.name } returns "vanilla"
            every { player.hasPermission("rtp.use") } returns true
            var apiCalls = 0
            val commands = mutableListOf<String>()
            val result =
                RegularRtpService.start(
                    RtpProvider.LEAFRTP, player, world, serverTransfer = true,
                    destinationAllowed = { error("must not look up destination permissions") },
                    startLeafTransfer = { apiCalls++; FirstRtpResult.Started(RtpProvider.LEAFRTP, "api") },
                    dispatch = { commands.add(it); true },
                )

            result shouldBe FirstRtpResult.Started(RtpProvider.LEAFRTP, "rtp region=vanilla")
            apiCalls shouldBe 0
            commands shouldBe listOf("rtp region=vanilla")
        }

        "checks the provider's selector permissions for managed transfers" {
            every { world.name } returns "event_world"
            every { player.hasPermission("rtp.region") } returns true
            every { player.hasPermission("rtp.world") } returns true
            every { player.hasPermission("rtp.worlds.event_world") } returns false
            LeafRtpTransfer.selectorAllowed(player, world, "vanilla") shouldBe true
            LeafRtpTransfer.selectorAllowed(player, world, null) shouldBe false
            every { player.hasPermission("rtp.worlds.event_world") } returns true
            LeafRtpTransfer.selectorAllowed(player, world, null) shouldBe true
        }
    })
