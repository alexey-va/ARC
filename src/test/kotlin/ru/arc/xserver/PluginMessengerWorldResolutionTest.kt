package ru.arc.xserver

import io.kotest.core.spec.style.FreeSpec
import io.kotest.matchers.shouldBe
import io.mockk.every
import io.mockk.mockk
import io.mockk.slot
import io.mockk.verify
import org.bukkit.entity.Player
import org.bukkit.potion.PotionEffect
import org.bukkit.potion.PotionEffectType.BLINDNESS
import ru.arc.rtp.NetworkRtpMode
import ru.arc.rtp.NetworkRtpRequest
import ru.arc.rtp.PlayerRtpState
import ru.arc.rtp.RtpWorldBinding

class PluginMessengerWorldResolutionTest :
    FreeSpec({
        "the survival selector uses the new Bukkit world without remapping a bare or vanilla request" {
            val current = "world_iris_wild_263"
            val worlds = RtpWorldBinding(current, setOf(current, "vanilla", "mining"))
            worlds.networkWorld("survival", "mining") shouldBe current
            worlds.networkWorld("vanilla", current) shouldBe "vanilla"
            worlds.networkWorld("mining", current) shouldBe "mining"
            worlds.networkWorld(NetworkRtpRequest.CURRENT_WORLD, "survival_nether") shouldBe null
            RtpWorldBinding().networkWorld("survival", "mining") shouldBe "survival"
        }

        "resolves a bare proxy request to the carrier current world" {
            RtpWorldBinding().networkWorld(NetworkRtpRequest.CURRENT_WORLD, "Vanilla") shouldBe "vanilla"
        }

        "a bare request outside the only open world never chooses it for the player" {
            val allowed = setOf("vanilla")
            val iris = "world_iris_survival"
            val worlds = RtpWorldBinding("vanilla", allowed)
            worlds.networkWorld(NetworkRtpRequest.CURRENT_WORLD, iris) shouldBe null
            worlds.networkWorld("survival", iris) shouldBe null
            worlds.networkWorld("vanilla", iris) shouldBe "vanilla"
            worlds.russianChoices() shouldBe listOf("ванила")
            worlds.networkWorld("mining", iris) shouldBe null
            RtpWorldBinding(iris, allowed + iris).networkWorld(NetworkRtpRequest.CURRENT_WORLD, iris) shouldBe iris
        }

        "during the pause the End and Nether require an explicit choice of an open world" {
            val iris = "world_iris_survival"
            for (binding in listOf(iris, "survival", "vanilla")) {
                val worlds = RtpWorldBinding(binding, setOf("vanilla", "mining"))
                for (from in listOf(iris, "vanilla_nether", "nether", "world_the_end")) {
                    worlds.networkWorld(NetworkRtpRequest.CURRENT_WORLD, from) shouldBe null
                    worlds.networkWorld("vanilla", from) shouldBe "vanilla"
                    worlds.networkWorld("mining", from) shouldBe "mining"
                }
                worlds.russianChoices() shouldBe listOf("ванила", "добыча")
                worlds.russianChoices { it == "mining" } shouldBe listOf("добыча")
                worlds.networkWorld(NetworkRtpRequest.CURRENT_WORLD, " Mining ") shouldBe "mining"
                worlds.networkWorld("survival", "mining") shouldBe null
                worlds.networkWorld(iris, "vanilla") shouldBe null
                worlds.networkWorld("vanilla_nether", "vanilla") shouldBe null
            }
        }

        "preserves an explicitly requested world" {
            RtpWorldBinding().networkWorld("mining", "vanilla") shouldBe "mining"
            val iris = "world_iris_survival"
            val worlds = RtpWorldBinding(iris, setOf("vanilla", "mining", iris))
            worlds.russianChoices() shouldBe listOf("ванила", "добыча", "биомы")
            worlds.russianChoices { it == iris } shouldBe listOf("биомы")
            worlds.networkWorld("survival", "world_the_end") shouldBe iris
        }

        "routes an ordinary first world RTP through the tracked first flow" {
            selectNetworkRtpDispatch(
                NetworkRtpMode.REGULAR,
                PlayerRtpState(hasTeleported = false, hasTeleportedToWorld = false),
            ) shouldBe NetworkRtpDispatch.FIRST_ENTRY
        }

        "tracks the first RTP separately for each world" {
            selectNetworkRtpDispatch(
                NetworkRtpMode.REGULAR_AFTER_TRANSFER,
                PlayerRtpState(hasTeleported = true, hasTeleportedToWorld = false),
            ) shouldBe NetworkRtpDispatch.FIRST_ENTRY
        }

        "keeps later ordinary RTP requests regular" {
            selectNetworkRtpDispatch(
                NetworkRtpMode.REGULAR,
                PlayerRtpState(hasTeleported = true, hasTeleportedToWorld = true),
            ) shouldBe NetworkRtpDispatch.REGULAR
        }

        "preserves explicit only-if-first behavior for a returning player" {
            selectNetworkRtpDispatch(
                NetworkRtpMode.FIRST_ENTRY,
                PlayerRtpState(hasTeleported = true, hasTeleportedToWorld = true),
            ) shouldBe NetworkRtpDispatch.FIRST_ENTRY
        }

        "reapplies blindness on the target backend after a server transfer" {
            val player = mockk<Player>()
            val effect = slot<PotionEffect>()
            every { player.addPotionEffect(capture(effect)) } returns true

            applyNetworkTransferBlindness(player, enabled = true, durationTicks = 40) shouldBe true

            effect.captured.type shouldBe BLINDNESS
            effect.captured.duration shouldBe 40
            effect.captured.amplifier shouldBe 0
        }

        "does not add a target effect when transfer blindness is disabled" {
            val player = mockk<Player>(relaxed = true)

            applyNetworkTransferBlindness(player, enabled = false, durationTicks = 40) shouldBe false

            verify(exactly = 0) { player.addPotionEffect(any()) }
        }
    })
