package ru.arc.aurora

import io.kotest.core.spec.style.FreeSpec
import io.kotest.matchers.shouldBe
import io.mockk.mockk
import org.bukkit.configuration.file.YamlConfiguration
import org.bukkit.plugin.ServicePriority
import ru.arc.paper.api.ArcVisualPacketBudget
import ru.arc.paper.testing.MockBukkitTestRuntime
import ru.arc.paper.testing.failOnUnsupportedMockBukkitOperation

class AuroraReloadTest : FreeSpec({
    "the reload command replaces valid settings and retains the current engine after an invalid candidate" {
        failOnUnsupportedMockBukkitOperation {
            MockBukkitTestRuntime.open().use { paper ->
                val host = paper.createSimplePlugin("ArcCore")
                paper.createSimplePlugin("packetevents")
                paper.server.servicesManager.register(
                    ArcVisualPacketBudget::class.java,
                    mockk<ArcVisualPacketBudget>(relaxed = true),
                    host,
                    ServicePriority.Normal,
                )
                paper.server.onlinePlayers.size shouldBe 0
                val plugin = paper.loadPlugin(ArcAuroraPlugin::class.java)
                plugin.isEnabled shouldBe true
                val initial = checkNotNull(plugin.engine)
                val profileId = initial.settings.profiles.first().id
                val file = plugin.dataFolder.resolve("config.yml")
                val candidate = YamlConfiguration.loadConfiguration(file)
                candidate.set("night-sky.rare-shapes", emptyList<String>())
                candidate.save(file)
                paper.server.dispatchCommand(paper.server.consoleSender, "arcaurora reload") shouldBe true
                plugin.engine!!.settings.nightSky.rareShapes shouldBe emptyList()

                candidate.set("night-sky.rare-shapes", null)
                candidate.save(file)
                paper.server.dispatchCommand(paper.server.consoleSender, "arcaurora reload") shouldBe true
                plugin.engine!!.settings.nightSky.rareShapes shouldBe initial.settings.nightSky.rareShapes

                candidate.set("profiles.$profileId.radius", 14.0)
                candidate.set("profiles.$profileId.sky-options.wave-amplitude", null)
                candidate.set("sky-defaults.wave-amplitude", 0.31)
                candidate.set("sky-defaults.lens-spread", 0.7)
                candidate.set("sky-defaults.knot-radius", 0.4)
                candidate.set("sky-defaults.flyby-gap", 0.45)
                candidate.set("sky-defaults.flock-spread", 0.2)
                candidate.set("sky-defaults.kink-angle-degrees", 85.0)
                candidate.set("sky-defaults.ripple-spacing", 0.4)
                candidate.set("sky-defaults.eye-opening", 0.5)
                candidate.set("sky-defaults.slingshot-radius", 0.4)
                candidate.set("sky-defaults.skip-height", 0.7)
                candidate.set("event-presets.treasure-hunt.chamber_flyby.sky-head-particles", listOf("flame", "soul_fire_flame"))
                candidate.set("sky-field.cell-size", 52.0)
                candidate.set("sky-field.jitter", 0.25)
                candidate.set("sky-field.view-distance", 112.0)
                candidate.set("sky-field.cull-hysteresis", 24.0)
                candidate.set("sky-field.max-scenes", 8)
                candidate.set("sky-field.max-lantern-scenes", 3)
                candidate.set("night-sky.enabled", true)
                candidate.set("night-sky.rare-shapes", listOf("PAPER_CRANES", "STAR_WHALES"))
                candidate.set("night-sky.rare-one-in", 125)
                candidate.set("night-sky.preset", "treasure-hunt")
                candidate.set("night-sky.time-start", 12500)
                candidate.set("night-sky.time-end", 23500)
                candidate.set("night-sky.worlds", listOf("night_*"))
                candidate.set("night-sky.environments", listOf("NORMAL"))
                candidate.save(file)

                paper.server.dispatchCommand(paper.server.consoleSender, "arcaurora reload") shouldBe true

                val replacement = checkNotNull(plugin.engine)
                (replacement === initial) shouldBe false
                val reloaded = replacement.settings.profiles.single { it.id == profileId }
                reloaded.radius shouldBe 14.0
                reloaded.skyOptions.waveAmplitude shouldBe 0.31
                reloaded.skyOptions.lensSpread shouldBe 0.7
                reloaded.skyOptions.knotRadius shouldBe 0.4
                reloaded.skyOptions.flybyGap shouldBe 0.45
                reloaded.skyOptions.flockSpread shouldBe 0.2
                reloaded.skyOptions.kinkAngleDegrees shouldBe 85.0
                reloaded.skyOptions.rippleSpacing shouldBe 0.4
                reloaded.skyOptions.eyeOpening shouldBe 0.5
                reloaded.skyOptions.slingshotRadius shouldBe 0.4
                reloaded.skyOptions.skipHeight shouldBe 0.7
                replacement.settings.eventPresets.getValue("treasure-hunt").single { it.id == "chamber_flyby" }
                    .skyHeadParticles shouldBe listOf(org.bukkit.Particle.FLAME, org.bukkit.Particle.SOUL_FIRE_FLAME)
                val reloadedField = AuroraSkyFieldSettings(
                    cellSize = 52.0, jitter = 0.25, viewDistance = 112.0, cullHysteresis = 24.0, maxScenes = 8,
                    maxLanternScenes = 3,
                )
                replacement.settings.skyField shouldBe reloadedField
                val reloadedNight = AuroraNightSkySettings(enabled = true, timeStart = 12500,
                    timeEnd = 23500, worlds = listOf("night_*"),
                    rareShapes = listOf(AuroraShape.PAPER_CRANES, AuroraShape.STAR_WHALES), rareOneIn = 125)
                replacement.settings.nightSky shouldBe reloadedNight

                candidate.set("profiles.$profileId.radius", 20.0)
                candidate.set("sky-defaults.wave-amplitude", 2.0)
                candidate.save(file)

                paper.server.dispatchCommand(paper.server.consoleSender, "arcaurora reload") shouldBe true

                plugin.isEnabled shouldBe true
                (plugin.engine === replacement) shouldBe true
                plugin.engine!!.settings.profiles.single { it.id == profileId }.let { retained ->
                    retained.radius shouldBe 14.0
                    retained.skyOptions.waveAmplitude shouldBe 0.31
                }

                candidate.set("sky-defaults.wave-amplitude", 0.31)
                candidate.set("sky-field.cell-size", 0.0)
                candidate.save(file)

                paper.server.dispatchCommand(paper.server.consoleSender, "arcaurora reload") shouldBe true

                plugin.isEnabled shouldBe true
                (plugin.engine === replacement) shouldBe true
                plugin.engine!!.settings.skyField shouldBe reloadedField
                plugin.engine!!.settings.profiles.single { it.id == profileId }.radius shouldBe 14.0

                candidate.set("sky-field.cell-size", 52.0)
                candidate.set("night-sky.preset", "missing-night-preset")
                candidate.save(file)

                paper.server.dispatchCommand(paper.server.consoleSender, "arcaurora reload") shouldBe true

                (plugin.engine === replacement) shouldBe true
                plugin.engine!!.settings.nightSky shouldBe reloadedNight

                candidate.set("night-sky.preset", "treasure-hunt")
                candidate.set("sky-defaults.flyby-gap", 0.8)
                candidate.save(file)
                paper.server.dispatchCommand(paper.server.consoleSender, "arcaurora reload") shouldBe true
                (plugin.engine === replacement) shouldBe true
                candidate.set("sky-defaults.flyby-gap", 0.45)
                for (field in listOf("eye-opening", "slingshot-radius", "skip-height")) {
                    val previous = candidate.getDouble("sky-defaults.$field")
                    candidate.set("sky-defaults.$field", 1.0)
                    candidate.save(file)
                    paper.server.dispatchCommand(paper.server.consoleSender, "arcaurora reload") shouldBe true
                    (plugin.engine === replacement) shouldBe true
                    candidate.set("sky-defaults.$field", previous)
                }
                candidate.set("event-presets.treasure-hunt.chamber_flyby.sky-head-particles", listOf("flame"))
                candidate.save(file)
                paper.server.dispatchCommand(paper.server.consoleSender, "arcaurora reload") shouldBe true
                (plugin.engine === replacement) shouldBe true
                plugin.engine!!.settings.eventPresets.getValue("treasure-hunt").single { it.id == "chamber_flyby" }
                    .skyHeadParticles shouldBe listOf(org.bukkit.Particle.FLAME, org.bukkit.Particle.SOUL_FIRE_FLAME)

                val viewer = paper.addPlayer("NightToggleViewer")
                viewer.hasPermission(replacement.settings.permission) shouldBe false
                paper.server.dispatchCommand(viewer, "arcaurora off") shouldBe true
                replacement.personallyEnabled(viewer) shouldBe false
                paper.server.dispatchCommand(viewer, "arcaurora on") shouldBe true
                replacement.personallyEnabled(viewer) shouldBe true
                paper.server.dispatchCommand(viewer, "arcaurora toggle") shouldBe true
                replacement.personallyEnabled(viewer) shouldBe false
            }
        }
    }
})
