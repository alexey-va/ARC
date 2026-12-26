package ru.arc.aurora

import io.kotest.assertions.withClue
import io.kotest.core.spec.style.FreeSpec
import io.kotest.matchers.shouldBe
import org.bukkit.configuration.file.YamlConfiguration
import com.github.retrooper.packetevents.protocol.particle.type.ParticleTypes
import com.github.retrooper.packetevents.PacketEvents
import com.github.retrooper.packetevents.PacketEventsAPI
import io.mockk.every
import io.mockk.mockk
import com.github.retrooper.packetevents.settings.PacketEventsSettings
import com.github.retrooper.packetevents.manager.server.ServerManager
import com.github.retrooper.packetevents.manager.server.ServerVersion

class AuroraResourcesTest : FreeSpec({
    fun resource(path: String) = YamlConfiguration().apply {
        loadFromString(checkNotNull(javaClass.classLoader.getResourceAsStream(path)).bufferedReader().use { it.readText() })
    }

    val previousApi = PacketEvents.getAPI()
    beforeSpec {
        val api = mockk<PacketEventsAPI<Any>>()
        every { api.settings } returns PacketEventsSettings()
        every { api.serverManager } returns ServerManager { ServerVersion.V_26_3 }
        PacketEvents.setAPI(api)
    }
    afterSpec { PacketEvents.setAPI(previousApi) }
    "bundled effects parse as a complete usable config and locales have the same keys" {
        val settings = AuroraConfig.parse(resource("config.yml"))
        settings.permission shouldBe "arcaurora.view"
        settings.profiles.size shouldBe 28
        val sky = settings.eventPresets.getValue("treasure-hunt")
        sky.size shouldBe 37
        val lantern = sky.single { it.shape == AuroraShape.SKY_LANTERNS }
        lantern.points shouldBe 6
        lantern.skyTracers shouldBe 6
        lantern.skyWeight shouldBe 8
        lantern.radius shouldBe 72.0
        lantern.skyModel shouldBe AuroraSkyModel(org.bukkit.Material.PAPER, 180001, 1.0, AuroraOffset(0.0, 0.53125, 0.5))
        settings.eventPresets.getValue("lanterns").single() shouldBe lantern
        sky.filter { it !== lantern }.all { it.skyWeight == 1 } shouldBe true
        val celestial = sky.filter { it.shape.isCelestial }
        (celestial + settings.profiles.filter { it.shape.isCelestial }).map { it.shape }.toSet() shouldBe AuroraShape.active.filter { it.isCelestial }.toSet()
        val miniatures = sky.filter { it.shape.isMiniature }
        val pentagramShape = AuroraShape.INFERNAL_PENTAGRAM
        val pentagram = miniatures.single { it.shape == pentagramShape }
        miniatures.associate { it.shape to it.points } shouldBe mapOf(
            AuroraShape.FEATHER_GLIDER to 4,
            pentagramShape to AuroraSkyMiniatures.partCount(pentagramShape),
        )
        miniatures.all { it.skyScene && it.updateTicks == 3 && it.skyModel == null } shouldBe true
        pentagram.id shouldBe "infernal_pentagram"
        pentagram.sceneDurationTicks shouldBe 320
        pentagram.skyTracers shouldBe 1
        pentagram.skyPalette shouldBe emptyList()
        celestial.all { it.skyTracers in 8..12 && it.skyPalette.isNotEmpty() && it.skyRefreshTicks == 0 } shouldBe true
        val gallery = settings.eventPresets.getValue("particle-gallery")
        (gallery.size >= 12) shouldBe true
        gallery.all { !it.skyScene } shouldBe true
        val wave = sky.single { it.id == "sky_wave" }
        val local = AuroraConfig.parse(YamlConfiguration().apply {
            set("event-presets.custom.custom_wave.shape", "WAVE")
            set("event-presets.custom.custom_wave.sky-scene", true)
            set("event-presets.custom.custom_wave.shape-size", 4.0)
        })
        val localWave = local.eventPresets.getValue("custom").single()
        val effects = showcaseEffects(local, settings)
        settings.showcaseIllustrations shouldBe emptyMap()
        effects.keys shouldBe AuroraShape.active.filterNot { it.isIllustration }.toSet()
        effects.all { (shape, profile) -> profile.shape == shape && profile.skyScene } shouldBe true
        effects.getValue(AuroraShape.WAVE) shouldBe localWave
        effects.getValue(AuroraShape.SKY_LANTERNS) shouldBe lantern
        effects.getValue(pentagramShape) shouldBe pentagram
        effects.getValue(AuroraShape.STAR).skyRefreshTicks shouldBe 40
        val ring = settings.profiles.first { it.shape == AuroraShape.RING }
        effects.getValue(AuroraShape.RING).particleData shouldBe ring.particleData
        (effects.getValue(AuroraShape.RING).points > ring.points) shouldBe true
        ring.skyScene shouldBe false
        wave.skyOptions shouldBe AuroraSkyOptions(freshHeadRepair = false)
        wave.skyTracers shouldBe 1
        wave.points shouldBe 192
        wave.particle shouldBe org.bukkit.Particle.END_ROD
        sky.filter { it.skyRefreshTicks > 0 }.map { it.shape } shouldBe listOf(AuroraShape.CRYSTAL)
        sky.filter { it.shape == AuroraShape.CRYSTAL }.all {
            it.skyRefreshTicks == 40 && it.skyOptions.strokeDrift == 0.0 && it.skyOptions.strokeLift == 0.0
        } shouldBe true
        val tracks = sky.filter { it.shape.isTrack }
        tracks.map { it.shape }.toSet() shouldBe AuroraShape.entries.filter { it.isTrack }.toSet()
        tracks.all { it.skyRefreshTicks == 0 && it.points / it.skyTracers <= 48 &&
            it.particle in setOf(org.bukkit.Particle.SOUL_FIRE_FLAME, org.bukkit.Particle.FLAME) } shouldBe true
        sky.single { it.id == "chamber_flyby" }.skyHeadParticles shouldBe
            listOf(org.bukkit.Particle.SOUL_FIRE_FLAME, org.bukkit.Particle.FLAME)
        settings.skyPacketsPerViewer shouldBe 36
        settings.skyField.maxScenes shouldBe 9
        settings.skyField.maxCelestialScenes shouldBe 2
        settings.skyField.maxLanternScenes shouldBe 4
        sky.filterNot { it.shape.isModel }.all { it.updateTicks == 1 && it.minDistance >= 28 && it.radius <= 96 } shouldBe true
        settings.eventPresets["treasure-hunt"].orEmpty().any { it.skyScene && it.points > 24 } shouldBe true
        settings.ping shouldBe AuroraPingSettings(250, 180, 10, 20)
        val profiles = settings.profiles + settings.eventPresets.values.flatten()
        val particles = profiles.flatMap { profile -> listOf(profile.particle) + profile.skyPalette.map { it.particle } }
        for (particle in particles.distinct()) {
            val key = particle.key.toString()
            val packet = requireNotNull(ParticleTypes.getByName(key)) { "No PacketEvents particle for $key on 26.3" }
            packet.name.toString() shouldBe key
        }
        resource("locales/ru.yml").getKeys(true) shouldBe resource("locales/en.yml").getKeys(true)
        val descriptor = resource("plugin.yml")
        descriptor.getBoolean("permissions.arcaurora.view.default") shouldBe false
        descriptor.getStringList("depend").toSet() shouldBe setOf("ArcCore", "packetevents")
    }

    "only the selected processions enter rare nights while the base presets and showcases stay separate" {
        val bundled = AuroraConfig.parse(resource("config.yml"))
        val local = AuroraConfig.parse(YamlConfiguration())
        val builtIn = showcaseEffects(bundled)
        val legacy = showcaseEffects(local, bundled)
        bundled.nightSky.rareShapes shouldBe listOf(
            AuroraShape.SKY_JELLIES, AuroraShape.FESTIVAL_KITES, AuroraShape.STAR_SEEDS,
            AuroraShape.FESTIVAL_DRAGON, AuroraShape.MOON_MOTHS, AuroraShape.SKY_KOI,
            AuroraShape.PAPER_CRANES, AuroraShape.STAR_WHALES, AuroraShape.HOT_AIR_BALLOONS,
        )
        bundled.nightSky.rareOneIn shouldBe 96
        local.nightSky.rareShapes shouldBe emptyList()
        AuroraShape.active.filter { it.isProcession }.toSet() shouldBe skyProcessions.toSet()
        val base = bundled.profiles +
            bundled.eventPresets.getValue("treasure-hunt") +
            bundled.eventPresets[bundled.nightSky.preset].orEmpty()

        (storyShapes + AuroraShape.FROG_RAIN).filterNot { it.isRetired || it.isIllustration }.forEach { shape ->
            withClue(shape) {
                (shape in AuroraShape.active) shouldBe true
                shape.isMiniature shouldBe true
                val profile = builtIn.getValue(shape)
                legacy.getValue(shape) shouldBe profile
                profile.shape shouldBe shape
                profile.skyScene shouldBe true
                profile.points shouldBe AuroraSkyMiniatures.partCount(shape)
                profile.sceneDurationTicks shouldBe shape.storyDurationTicks
                profile.skyModel shouldBe null
                base.any { it.shape == shape } shouldBe false
            }
        }
    }
})
