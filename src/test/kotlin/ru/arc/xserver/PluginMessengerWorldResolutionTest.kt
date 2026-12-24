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

class PluginMessengerWorldResolutionTest :
    FreeSpec({
        "the survival selector uses the new Bukkit world without remapping a bare or vanilla request" {
            val current = "world_iris_wild_263"
            resolveNetworkRtpWorld("survival", "mining", current) shouldBe current
            resolveNetworkRtpWorld("vanilla", current, current) shouldBe "vanilla"
            resolveNetworkRtpWorld("mining", current, current) shouldBe "mining"
            resolveNetworkRtpWorld(NetworkRtpRequest.CURRENT_WORLD, "survival_nether", current) shouldBe "survival_nether"
            resolveNetworkRtpWorld("survival", "mining") shouldBe "survival"
        }

        "resolves a bare proxy request to the carrier current world" {
            resolveNetworkRtpWorld(NetworkRtpRequest.CURRENT_WORLD, "Vanilla") shouldBe "vanilla"
        }

        "a bare request from Iris uses the only open destination without rewriting explicit worlds" {
            val allowed = setOf("vanilla")
            val iris = "world_iris_survival"
            resolveNetworkRtpWorld(NetworkRtpRequest.CURRENT_WORLD, iris, "vanilla", allowed) shouldBe "vanilla"
            resolveNetworkRtpWorld("survival", iris, "vanilla", allowed) shouldBe "vanilla"
            resolveNetworkRtpWorld("mining", iris, "vanilla", allowed) shouldBe "mining"
            resolveNetworkRtpWorld(NetworkRtpRequest.CURRENT_WORLD, iris, iris, allowed + iris) shouldBe iris
        }

        "preserves an explicitly requested world" {
            resolveNetworkRtpWorld("mining", "vanilla") shouldBe "mining"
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
