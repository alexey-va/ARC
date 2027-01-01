package ru.arc.radio

import io.kotest.core.spec.style.FreeSpec
import io.kotest.matchers.shouldBe
import org.bukkit.GameMode
import org.bukkit.metadata.FixedMetadataValue
import ru.arc.core.Tasks
import ru.arc.core.TestTaskScheduler
import ru.arc.paper.testing.MockBukkitTestRuntime
import java.nio.file.Files
import java.util.UUID
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit.SECONDS

private const val TRACK = "valley_comes_alive"
private const val KEY = "arcfarms-radio-track"
private val settings = RadioSettings(true, emptySet(), 128, 35)

class RadioFarmPlaybackTest : FreeSpec({
    "only eligible ArcFarms listeners share a loop, including late arrivals and reconnects" {
        withFarmRadio { paper, radio, voice, clock ->
            val farms = paper.createSimplePlugin("ArcFarms")
            val visitor = paper.addPlayer("Visitor")
            val farmer = paper.addPlayer("Farmer")
            farmer.gameMode = GameMode.CREATIVE
            val late = paper.addPlayer("Late")
            visitor.setMetadata(KEY, FixedMetadataValue(paper.createSimplePlugin("Other"), TRACK))
            farmer.setMetadata(KEY, FixedMetadataValue(farms, TRACK))
            late.setMetadata(KEY, FixedMetadataValue(farms, "other"))
            voice.listeners += setOf(visitor.uniqueId, late.uniqueId)
            clock.tick(10)
            voice.channels.size shouldBe 0

            voice.ready = false
            voice.listeners += farmer.uniqueId
            clock.tick(10)
            voice.channels.size shouldBe 0
            voice.ready = true
            clock.tick(10)
            val loop = voice.channels.single()
            loop.targets shouldBe setOf(farmer.uniqueId)
            // A one-frame WAV repeats on the same channel, at the configured gain.
            repeat(3) { loop.frames.poll(3, SECONDS) shouldBe 35 }
            radio.broadcastId() shouldBe null
            radio.status() shouldBe emptyList()
            radio.stop() shouldBe false

            late.setMetadata(KEY, FixedMetadataValue(farms, TRACK))
            clock.tick(10)
            voice.channels.single().targets shouldBe setOf(farmer.uniqueId, late.uniqueId)
            radio.setMuted(farmer.uniqueId, true)
            loop.targets shouldBe setOf(late.uniqueId)
            radio.setMuted(farmer.uniqueId, false)
            clock.tick(10)
            loop.targets shouldBe setOf(farmer.uniqueId, late.uniqueId)
            farmer.removeMetadata(KEY, farms)
            clock.tick()
            loop.targets shouldBe setOf(late.uniqueId)
            voice.listeners.remove(late.uniqueId)
            clock.tick()
            loop.active shouldBe false

            voice.listeners += late.uniqueId
            clock.tick(10)
            val resumed = voice.channels.last()
            resumed.targets shouldBe setOf(late.uniqueId)
            resumed.frames.poll(3, SECONDS) shouldBe 35
            paper.server.pluginManager.disablePlugin(farms)
            clock.tick()
            resumed.active shouldBe false
        }
    }

    "farm files rotate on the same channel without admitting unrelated catalog entries" {
        withFarmRadio { paper, radio, voice, clock ->
            val farms = paper.createSimplePlugin("ArcFarms")
            val dir = checkNotNull(paper.server.pluginManager.getPlugin("ARC")).dataPath.resolve("radio-tracks")
            Files.write(dir.resolve("farm_02.wav"), wave(shortArrayOf(300)))
            Files.write(dir.resolve("farm_01.wav"), wave(shortArrayOf(200)))
            Files.write(dir.resolve("import-unrelated.wav"), wave(shortArrayOf(50)))
            clock.tick(60)
            clock.await { "farm_01" in radio.trackIds && "import-unrelated" in radio.trackIds }

            val farmer = paper.addPlayer("Farmer")
            farmer.setMetadata(KEY, FixedMetadataValue(farms, TRACK))
            voice.listeners += farmer.uniqueId
            clock.tick(10)
            val loop = voice.channels.single()
            repeat(2) {
                loop.frames.poll(3, SECONDS) shouldBe 35
                loop.frames.poll(3, SECONDS) shouldBe 70
                loop.frames.poll(3, SECONDS) shouldBe 105
            }
            farmer.removeMetadata(KEY, farms)
            clock.tick()
            loop.active shouldBe false
        }
    }

    "a broken farm file is skipped and the metadata contract survives removal of the original recording" {
        withFarmRadio { paper, radio, voice, clock ->
            val farms = paper.createSimplePlugin("ArcFarms")
            val dir = checkNotNull(paper.server.pluginManager.getPlugin("ARC")).dataPath.resolve("radio-tracks")
            Files.delete(dir.resolve("$TRACK.wav"))
            Files.write(dir.resolve("farm_01.wav"), wave(shortArrayOf()))
            Files.write(dir.resolve("farm_02.wav"), wave(shortArrayOf(200)))
            clock.tick(60)
            clock.await { TRACK !in radio.trackIds && "farm_02" in radio.trackIds }

            val farmer = paper.addPlayer("Farmer")
            farmer.setMetadata(KEY, FixedMetadataValue(farms, TRACK))
            val other = paper.addPlayer("Other")
            other.setMetadata(KEY, FixedMetadataValue(farms, "farm_02"))
            voice.listeners += setOf(farmer.uniqueId, other.uniqueId)
            clock.tick(10)
            val loop = voice.channels.single()
            loop.targets shouldBe setOf(farmer.uniqueId)
            repeat(2) { loop.frames.poll(3, SECONDS) shouldBe 70 }
        }
    }

    "a missing or empty WAV never spins and a replacement recovers on reload" {
        withFarmRadio { paper, radio, voice, clock ->
            val farms = paper.createSimplePlugin("ArcFarms")
            val file = checkNotNull(paper.server.pluginManager.getPlugin("ARC")).dataPath.resolve("radio-tracks/$TRACK.wav")
            Files.delete(file)
            clock.tick(60)
            clock.await { TRACK !in radio.trackIds }
            val farmer = paper.addPlayer("Farmer")
            farmer.setMetadata(KEY, FixedMetadataValue(farms, TRACK))
            voice.listeners += farmer.uniqueId
            clock.tick(10)
            voice.channels.size shouldBe 0

            Files.write(file, wave(shortArrayOf()))
            clock.tick(60)
            clock.await { TRACK in radio.trackIds }
            clock.tick(10)
            clock.await { !voice.channels.single().active }
            clock.tick(60)
            voice.channels.size shouldBe 1

            Files.write(file, wave(shortArrayOf(100)))
            radio.configure(settings)
            clock.tick(10)
            val loop = voice.channels.last()
            loop.frames.poll(3, SECONDS) shouldBe 35
            farmer.disconnect() shouldBe true
            loop.active shouldBe false
        }
    }

    "a presenter takes only their own audience, then background playback resumes" {
        withFarmRadio { paper, radio, voice, clock ->
            val farms = paper.createSimplePlugin("ArcFarms")
            val local = paper.addPlayer("Local")
            val other = paper.addPlayer("Other")
            other.teleport(paper.addSimpleWorld("OtherWorld").spawnLocation)
            for (player in listOf(local, other)) {
                player.setMetadata(KEY, FixedMetadataValue(farms, TRACK))
                voice.listeners += player.uniqueId
            }
            clock.tick(10)
            val loop = voice.channels.single()
            loop.targets shouldBe voice.listeners
            radio.play(TRACK, RadioScope.World(local.world.uid, local.world.name)) {}
            voice.channels.size shouldBe 2
            val manual = voice.channels.last()
            manual.targets shouldBe setOf(local.uniqueId)
            loop.targets shouldBe setOf(other.uniqueId)
            manual.frames.poll(3, SECONDS) shouldBe 35
            clock.await { radio.broadcastId() == null }
            manual.active shouldBe false
            clock.tick(10)
            loop.targets shouldBe voice.listeners

            radio.configure(settings.copy(enabled = false))
            loop.active shouldBe false
            clock.tick(20)
            voice.channels.size shouldBe 2
            radio.configure(settings)
            clock.await { TRACK in radio.trackIds }
            clock.tick(10)
            voice.channels.last().targets shouldBe voice.listeners
        }
    }
})

internal fun withFarmRadio(test: (MockBukkitTestRuntime, RadioPlayback, TestVoice, TestTaskScheduler) -> Unit) {
    MockBukkitTestRuntime.open().use { paper ->
        val arc = paper.createSimplePlugin("ARC")
        val dir = Files.createDirectories(arc.dataPath.resolve("radio-tracks"))
        Files.write(dir.resolve("$TRACK.wav"), wave(shortArrayOf(100)))
        val clock = TestTaskScheduler()
        val voice = TestVoice()
        Tasks.withScheduler(clock) {
            val radio = RadioPlayback(arc, voice)
            try {
                radio.configure(settings)
                clock.await { TRACK in radio.trackIds }
                test(paper, radio, voice, clock)
            } finally {
                radio.close().get(3, SECONDS)
            }
            voice.channels.none { it.active } shouldBe true
            clock.timerCount() shouldBe 0
        }
    }
}

private fun TestTaskScheduler.await(done: () -> Boolean) {
    val deadline = System.nanoTime() + SECONDS.toNanos(5)
    while (!done()) {
        check(System.nanoTime() < deadline) { "Timed out waiting for radio worker" }
        executeImmediate()
        Thread.sleep(2)
    }
}

internal class TestVoice : RadioVoice {
    val listeners = mutableSetOf<UUID>()
    val channels = mutableListOf<TestChannel>()
    override var ready = true
    @Volatile var encodePacket: (ShortArray, Int) -> ByteArray = { samples, _ -> byteArrayOf(samples.first().toByte()) }
    override fun canListen(id: UUID) = id in listeners
    override fun channel(id: UUID) = TestChannel().also(channels::add)
    override fun encoder() = object : RadioEncoder {
        private var encodedFrames = 0
        override fun encode(samples: ShortArray): ByteArray = encodePacket(samples, ++encodedFrames)
        override fun close() = Unit
    }
    override fun close() { ready = false }
}

internal class TestChannel : RadioVoiceChannel {
    val frames = LinkedBlockingQueue<Int>()
    var targets = emptySet<UUID>()
    @Volatile override var active = true
    override fun updateTargets(players: Set<UUID>) { targets = players }
    override fun send(opus: ByteArray) { if (active) frames.add(opus.single().toInt()) }
    override fun close() { active = false }
}
