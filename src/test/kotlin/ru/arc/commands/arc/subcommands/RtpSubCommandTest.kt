package ru.arc.commands.arc.subcommands

import io.kotest.core.spec.style.FreeSpec
import io.kotest.matchers.shouldBe
import io.mockk.every
import io.mockk.mockk
import org.bukkit.command.CommandSender
import org.bukkit.entity.Player
import ru.arc.rtp.BackendRtpRequest
import ru.arc.rtp.NetworkRtpMode
import ru.arc.rtp.RtpWorldBinding
import java.util.UUID

class RtpSubCommandTest :
    FreeSpec({
        "sends one normalized backend request for a player" {
            val player = mockk<Player>(relaxed = true)
            val playerId = UUID.randomUUID()
            val sent = mutableListOf<BackendRtpRequest>()
            var rejections = 0

            every { player.uniqueId } returns playerId

            RtpCommandHandler(
                send = { _, request -> sent += request },
                reject = { rejections++ },
            ).execute(player, arrayOf(" Mining "))

            sent shouldBe listOf(BackendRtpRequest.create(playerId, "mining"))
            rejections shouldBe 0
        }

        "a bare backend command selects vanilla when it is the only destination" {
            val player = mockk<Player>()
            val id = UUID.randomUUID()
            every { player.uniqueId } returns id
            val sent = mutableListOf<BackendRtpRequest>()
            RtpCommandHandler(
                send = { _, request -> sent += request },
                reject = { error("unexpected rejection") },
                worlds = { RtpWorldBinding(allowedWorlds = setOf("vanilla")) },
            ).execute(player, emptyArray())
            sent shouldBe listOf(BackendRtpRequest.create(id, "vanilla"))
        }

        "during the Iris pause vanilla is the default and only open selectors can be requested or completed" {
            val player = mockk<Player>()
            val id = UUID.randomUUID()
            every { player.uniqueId } returns id
            val sent = mutableListOf<BackendRtpRequest>()
            var rejections = 0
            val handler = RtpCommandHandler(
                send = { _, request -> sent += request },
                reject = { rejections++ },
                worlds = { RtpWorldBinding("world_iris_survival", setOf("mining", "vanilla")) },
            )
            handler.execute(player, emptyArray())
            handler.execute(player, arrayOf(" Mining ", "--only-if-first"))
            handler.execute(player, arrayOf("survival"))
            handler.execute(player, arrayOf("world_iris_survival", "--only-if-first"))
            sent shouldBe listOf(
                BackendRtpRequest.create(id, "vanilla"),
                BackendRtpRequest.create(id, "mining", NetworkRtpMode.FIRST_ENTRY),
            )
            rejections shouldBe 2
            handler.tabComplete(arrayOf("")) shouldBe listOf("mining", "vanilla", "--only-if-first")
            handler.tabComplete(arrayOf("--only-if-first", "")) shouldBe listOf("mining", "vanilla")
            handler.tabComplete(arrayOf("survival", "")) shouldBe emptyList()
            handler.tabComplete(arrayOf("mining", "")) shouldBe listOf("--only-if-first")
        }

        "defaults a missing world to survival" {
            val player = mockk<Player>(relaxed = true)
            val playerId = UUID.randomUUID()
            val sent = mutableListOf<BackendRtpRequest>()

            every { player.uniqueId } returns playerId

            RtpCommandHandler(
                send = { _, request -> sent += request },
                reject = {},
            ).execute(player, emptyArray())

            sent shouldBe listOf(BackendRtpRequest.create(playerId, "survival"))
        }

        "preserves first-entry behavior only behind the explicit flag" {
            val player = mockk<Player>(relaxed = true)
            val playerId = UUID.randomUUID()
            val sent = mutableListOf<BackendRtpRequest>()

            every { player.uniqueId } returns playerId

            RtpCommandHandler(
                send = { _, request -> sent += request },
                reject = {},
            ).execute(player, arrayOf("mining", "--only-if-first"))

            sent shouldBe
                listOf(
                    BackendRtpRequest.create(
                        playerId,
                        "mining",
                        NetworkRtpMode.FIRST_ENTRY,
                    ),
                )
        }

        "rejects console, missing, extra, and unsafe arguments" {
            val console = mockk<CommandSender>(relaxed = true)
            val player = mockk<Player>(relaxed = true)
            var sends = 0
            var rejections = 0
            val handler =
                RtpCommandHandler(
                    send = { _, _ -> sends++ },
                    reject = { rejections++ },
                )

            handler.execute(console, arrayOf("mining"))
            handler.execute(player, arrayOf("mining", "extra"))
            handler.execute(player, arrayOf("../world"))

            sends shouldBe 0
            rejections shouldBe 3
        }

        "offers the three public worlds for tab completion" {
            RtpSubCommand.tabComplete(
                mockk(relaxed = true),
                arrayOf("v"),
            ) shouldBe listOf("vanilla")
        }

        "offers the first-entry flag as the second argument" {
            RtpSubCommand.tabComplete(
                mockk(relaxed = true),
                arrayOf("vanilla", ""),
            ) shouldBe listOf("--only-if-first")
        }
    })
