package ru.arc.radio

import io.kotest.core.spec.style.FreeSpec
import io.kotest.matchers.shouldBe
import org.bukkit.metadata.FixedMetadataValue
import ru.arc.core.TestTaskScheduler
import java.nio.file.Files
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit.MILLISECONDS
import java.util.concurrent.TimeUnit.SECONDS

private const val BAR_KEY = "arc_casino_bar_music"
private const val BAR_SESSION = "femme-soule"
private const val BAR_PAUSED = "femme-soule-paused"

class RadioBarPlaybackTest : FreeSpec({
    "switches the private guest while the presenter and farm keep playing for their other listeners" {
        withFarmRadio { paper, radio, voice, clock ->
            val casino = paper.createSimplePlugin("ArcCasino")
            Files.write(Files.createDirectories(casino.dataPath).resolve("bar.mp3"), silentRadioMp3())
            val farms = paper.createSimplePlugin("ArcFarms")
            val arc = checkNotNull(paper.server.pluginManager.getPlugin("ARC"))
            Files.write(arc.dataPath.resolve("radio-tracks/presenter.wav"), wave(ShortArray(48_000 * 20) { 200 }))
            clock.tick(60)
            clock.awaitTicks { "presenter" in radio.trackIds }
            radio.trackIds shouldBe listOf("presenter", "valley_comes_alive")

            val first = paper.addPlayer("FirstGuest")
            val second = paper.addPlayer("SecondGuest")
            val witness = paper.addPlayer("Witness")
            val farmer = paper.addPlayer("Farmer")
            farmer.teleport(paper.addSimpleWorld("FarmWorld").spawnLocation)
            voice.listeners += setOf(first.uniqueId, second.uniqueId, witness.uniqueId, farmer.uniqueId)
            for (player in listOf(first, second, farmer)) {
                player.setMetadata("arcfarms-radio-track", FixedMetadataValue(farms, "valley_comes_alive"))
            }
            clock.tick(10)
            val farm = voice.channels.single()
            farm.targets shouldBe setOf(first.uniqueId, second.uniqueId, farmer.uniqueId)

            first.setMetadata(BAR_KEY, FixedMetadataValue(casino, BAR_SESSION))
            clock.awaitTicks { voice.channels.size == 2 && voice.channels.last().targets == setOf(first.uniqueId) }
            val firstBar = voice.channels.last()
            farm.targets shouldBe setOf(second.uniqueId, farmer.uniqueId)
            // The fixture is shorter than ten packets. Receiving ten proves that the MP3 repeats.
            repeat(10) { firstBar.frames.poll(3, SECONDS) shouldBe 0 }
            radio.broadcastId() shouldBe null
            radio.status() shouldBe emptyList()

            radio.play("presenter", RadioScope.World(first.world.uid, first.world.name)) {}
            val presenter = voice.channels.last()
            presenter.targets shouldBe setOf(second.uniqueId, witness.uniqueId)
            farm.targets shouldBe setOf(farmer.uniqueId)
            presenter.frames.poll(3, SECONDS) shouldBe 70
            val broadcastId = radio.broadcastId()

            first.removeMetadata(BAR_KEY, casino)
            second.setMetadata(BAR_KEY, FixedMetadataValue(casino, BAR_SESSION))
            clock.tick()
            firstBar.active shouldBe false
            presenter.targets shouldBe setOf(first.uniqueId, second.uniqueId, witness.uniqueId)
            clock.awaitTicks { voice.channels.size == 4 && voice.channels.last().targets == setOf(second.uniqueId) }
            val secondBar = voice.channels.last()
            secondBar.frames.poll(3, SECONDS) shouldBe 0
            presenter.targets shouldBe setOf(first.uniqueId, witness.uniqueId)
            farm.targets shouldBe setOf(farmer.uniqueId)
            radio.broadcastId() shouldBe broadcastId

            second.disconnect() shouldBe true
            secondBar.active shouldBe false
            presenter.active shouldBe true
            farm.active shouldBe true
        }
    }

    "requires the ArcCasino session and a listening client, and drops the private channel on mute or reload" {
        withFarmRadio { paper, radio, voice, clock ->
            val casino = paper.createSimplePlugin("ArcCasino")
            val other = paper.createSimplePlugin("Other")
            Files.write(Files.createDirectories(casino.dataPath).resolve("bar.mp3"), silentRadioMp3())
            val guest = paper.addPlayer("Guest")
            val bystander = paper.addPlayer("Bystander")
            voice.listeners += setOf(guest.uniqueId, bystander.uniqueId)
            bystander.setMetadata(BAR_KEY, FixedMetadataValue(other, BAR_SESSION))
            guest.setMetadata(BAR_KEY, FixedMetadataValue(casino, "other"))
            clock.tick(30)
            voice.channels.size shouldBe 0

            guest.setMetadata(BAR_KEY, FixedMetadataValue(casino, BAR_SESSION))
            voice.ready = false
            clock.tick(30)
            voice.channels.size shouldBe 0
            voice.ready = true
            voice.listeners -= guest.uniqueId
            clock.tick(30)
            voice.channels.size shouldBe 0

            voice.listeners += guest.uniqueId
            clock.awaitTicks { voice.channels.singleOrNull()?.targets == setOf(guest.uniqueId) }
            val first = voice.channels.single()
            radio.setMuted(guest.uniqueId, true)
            first.active shouldBe false
            clock.tick(30)
            voice.channels.size shouldBe 1

            radio.setMuted(guest.uniqueId, false)
            clock.awaitTicks { voice.channels.size == 2 && voice.channels.last().targets == setOf(guest.uniqueId) }
            val unmuted = voice.channels.last()
            voice.listeners -= guest.uniqueId
            clock.tick()
            unmuted.active shouldBe false

            voice.listeners += guest.uniqueId
            clock.awaitTicks { voice.channels.size == 3 && voice.channels.last().targets == setOf(guest.uniqueId) }
            val beforeReload = voice.channels.last()
            guest.setMetadata(BAR_KEY, FixedMetadataValue(casino, BAR_PAUSED))
            clock.awaitTicks { beforeReload.targets.isEmpty() }
            beforeReload.active shouldBe true
            radio.configure(radio.settings)
            beforeReload.active shouldBe false
            clock.tick(20)
            voice.channels.size shouldBe 3
            guest.setMetadata(BAR_KEY, FixedMetadataValue(casino, BAR_SESSION))
            clock.awaitTicks { voice.channels.size == 4 && voice.channels.last().targets == setOf(guest.uniqueId) }
            val afterReload = voice.channels.last()
            paper.server.pluginManager.disablePlugin(casino)
            clock.tick()
            afterReload.active shouldBe false
        }
    }

    "a pause routes the guest back to the presenter and resumes the same decoder at the pending packet" {
        withFarmRadio { paper, radio, voice, clock ->
            val casino = paper.createSimplePlugin("ArcCasino")
            val barFile = Files.write(Files.createDirectories(casino.dataPath).resolve("bar.mp3"), silentRadioMp3())
            val arc = checkNotNull(paper.server.pluginManager.getPlugin("ARC"))
            Files.write(arc.dataPath.resolve("radio-tracks/presenter.wav"), wave(ShortArray(48_000 * 20) { 200 }))
            clock.tick(60)
            clock.awaitTicks { "presenter" in radio.trackIds }
            val guest = paper.addPlayer("Guest")
            val witness = paper.addPlayer("Witness")
            voice.listeners += setOf(guest.uniqueId, witness.uniqueId)
            val secondPacket = CountDownLatch(1)
            val release = CountDownLatch(1)
            voice.encodePacket = { samples, index ->
                if (samples.first().toInt() != 0) {
                    byteArrayOf(samples.first().toByte())
                } else {
                    if (index == 2) {
                        secondPacket.countDown()
                        check(release.await(5, SECONDS)) { "Timed out holding the next bar packet" }
                    }
                    byteArrayOf(index.toByte())
                }
            }
            radio.play("presenter", RadioScope.World(guest.world.uid, guest.world.name)) {}
            val presenter = voice.channels.single()
            guest.setMetadata(BAR_KEY, FixedMetadataValue(casino, BAR_SESSION))
            try {
                clock.awaitTicks { voice.channels.size == 2 && voice.channels.last().targets == setOf(guest.uniqueId) }
                val bar = voice.channels.last()
                bar.frames.poll(3, SECONDS) shouldBe 1
                secondPacket.await(3, SECONDS) shouldBe true
                presenter.targets shouldBe setOf(witness.uniqueId)

                guest.setMetadata(BAR_KEY, FixedMetadataValue(casino, BAR_PAUSED))
                clock.tick()
                bar.active shouldBe true
                bar.targets shouldBe emptySet()
                presenter.targets shouldBe setOf(guest.uniqueId, witness.uniqueId)
                // The original file handle stays readable, but reopening it would fail.
                Files.move(barFile, barFile.resolveSibling("parked.mp3"))
                release.countDown()
                bar.frames.poll(150, MILLISECONDS) shouldBe null

                radio.setMuted(guest.uniqueId, true)
                presenter.targets shouldBe setOf(witness.uniqueId)
                radio.setMuted(guest.uniqueId, false)
                presenter.targets shouldBe setOf(guest.uniqueId, witness.uniqueId)
                bar.targets shouldBe emptySet()

                guest.setMetadata(BAR_KEY, FixedMetadataValue(casino, BAR_SESSION))
                clock.tick()
                voice.channels shouldBe listOf(presenter, bar)
                presenter.targets shouldBe setOf(witness.uniqueId)
                bar.targets shouldBe setOf(guest.uniqueId)
                bar.frames.poll(3, SECONDS) shouldBe 2
                bar.frames.poll(3, SECONDS) shouldBe 3
            } finally {
                release.countDown()
            }
        }
    }

    "leaving a paused session before the first live packet releases the worker for the next guest" {
        withFarmRadio { paper, _, voice, clock ->
            val casino = paper.createSimplePlugin("ArcCasino")
            Files.write(Files.createDirectories(casino.dataPath).resolve("bar.mp3"), silentRadioMp3())
            val first = paper.addPlayer("FirstGuest")
            val second = paper.addPlayer("SecondGuest")
            voice.listeners += setOf(first.uniqueId, second.uniqueId)
            val encoding = CountDownLatch(1)
            val release = CountDownLatch(1)
            voice.encodePacket = { samples, _ ->
                encoding.countDown()
                check(release.await(5, SECONDS)) { "Timed out holding the first packet" }
                byteArrayOf(samples.first().toByte())
            }
            first.setMetadata(BAR_KEY, FixedMetadataValue(casino, BAR_SESSION))
            clock.tick(10)
            try {
                encoding.await(3, SECONDS) shouldBe true
                val staleChannel = voice.channels.single()
                staleChannel.targets shouldBe emptySet()

                first.setMetadata(BAR_KEY, FixedMetadataValue(casino, BAR_PAUSED))
                clock.tick()
                release.countDown()
                staleChannel.frames.poll(150, MILLISECONDS) shouldBe null
                staleChannel.active shouldBe true

                first.removeMetadata(BAR_KEY, casino)
                second.setMetadata(BAR_KEY, FixedMetadataValue(casino, BAR_SESSION))
                clock.tick()
                staleChannel.active shouldBe false
                clock.awaitTicks { voice.channels.size == 2 && voice.channels.last().targets == setOf(second.uniqueId) }
                voice.channels.last().frames.poll(3, SECONDS) shouldBe 0
                staleChannel.frames.isEmpty() shouldBe true
            } finally {
                release.countDown()
            }
        }
    }

    "a missing bar file keeps the guest in the farm audience and backs off until recovery" {
        withFarmRadio { paper, radio, voice, clock ->
            val casino = paper.createSimplePlugin("ArcCasino")
            val farms = paper.createSimplePlugin("ArcFarms")
            val guest = paper.addPlayer("Guest")
            voice.listeners += guest.uniqueId
            guest.setMetadata("arcfarms-radio-track", FixedMetadataValue(farms, "valley_comes_alive"))
            clock.tick(10)
            val farm = voice.channels.single()
            guest.setMetadata(BAR_KEY, FixedMetadataValue(casino, BAR_SESSION))
            clock.awaitTicks { voice.channels.size == 2 && !voice.channels.last().active }
            farm.targets shouldBe setOf(guest.uniqueId)
            voice.channels.last().targets shouldBe emptySet()
            clock.tick(100)
            voice.channels.size shouldBe 2
            farm.active shouldBe true

            Files.write(Files.createDirectories(casino.dataPath).resolve("bar.mp3"), silentRadioMp3())
            val nextChannel = voice.channels.size
            radio.configure(radio.settings)
            clock.awaitTicks {
                voice.channels.getOrNull(nextChannel)?.let { it.targets == setOf(guest.uniqueId) && it.frames.peek() == 0 } == true
            }
            val bar = voice.channels[nextChannel]
            guest.removeMetadata(BAR_KEY, casino)
            clock.tick()
            bar.active shouldBe false
            clock.awaitTicks { voice.channels.last().active && voice.channels.last().targets == setOf(guest.uniqueId) }
            voice.channels.last().frames.poll(3, SECONDS) shouldBe 35
        }
    }
})

private fun TestTaskScheduler.awaitTicks(done: () -> Boolean) {
    val deadline = System.nanoTime() + SECONDS.toNanos(5)
    while (!done()) {
        check(System.nanoTime() < deadline) { "Timed out waiting for a radio audience update" }
        tick()
        Thread.sleep(2)
    }
}
