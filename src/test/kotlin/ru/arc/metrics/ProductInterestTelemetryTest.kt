package ru.arc.metrics

import io.kotest.core.spec.style.StringSpec
import io.kotest.matchers.doubles.shouldBeExactly
import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldNotContain
import io.micrometer.prometheusmetrics.PrometheusConfig
import io.micrometer.prometheusmetrics.PrometheusMeterRegistry
import ru.arc.redis.InMemoryRedis
import ru.arc.redis.ServerIdentity
import ru.arc.product.ProductOnboardingHint
import java.nio.file.Files
import java.time.Instant
import java.time.ZoneId

class ProductInterestTelemetryTest :
    StringSpec({
        "legacy features remain readable without new interests or meters" {
            val retired = ProductFeature.entries.single { it !in activeProductFeatures }
            ProductCommandClassifier.classify("/" + retired.label) shouldBe null
            ProductCommandClassifier.classify("/sf help") shouldBe null
            ProductCommandClassifier.classify("/jobs")?.feature shouldBe ProductFeature.JOBS
            productUiFeature("arc:main", retired.label) shouldBe null
            productUiFeature("arc:" + retired.label, "other") shouldBe null
            productUiFeature("arc:main", "shop") shouldBe ProductFeature.SHOP
            val now = Instant.parse("2026-08-16T12:00:00Z").toEpochMilli()
            val registry = PrometheusMeterRegistry(PrometheusConfig.DEFAULT)
            val telemetry = ProductInterestProcessor(
                registry, ProductInterestConfig(networkEnabled = false), "survival",
                Files.createTempDirectory("product-retired-").resolve("state.json"), true, clockMillis = { now },
            )
            val player = "00000000-0000-0000-0000-000000000042"
            telemetry.featureInterest(player, retired, ProductEntryPoint.API, now)
            telemetry.outcome(player, ProductOutcome.HOME_CREATED, retired, now = now)
            telemetry.featureInterest(player, ProductFeature.JOBS, ProductEntryPoint.API, now)
            registry.find("arc_product_feature_interest").tag("feature", retired.label).counter() shouldBe null
            registry.get("arc_product_feature_interest").tags("feature", "jobs", "entry_point", ProductEntryPoint.API.label)
                .counter().count() shouldBeExactly 1.0
            registry.get("arc_product_meaningful_outcomes").tag("outcome", ProductOutcome.HOME_CREATED.label)
                .counter().count() shouldBeExactly 1.0
            telemetry.report(1, 10, true, now).toString() shouldNotContain retired.label
        }

        "confirmed rollover archives the old period and standby and restart select the same new boundary" {
            var now = Instant.parse("2026-08-16T12:00:00Z").toEpochMilli()
            val redis = InMemoryRedis()
            val path = Files.createTempDirectory("product-reset-network-").resolve("product-interest-v1.json")
            val standbyPath = Files.createTempDirectory("product-reset-standby-").resolve("product-interest-v1.json")
            val config = ProductInterestConfig(networkEnabled = true, zoneId = ZoneId.of("UTC"))
            fun telemetry(file: java.nio.file.Path, primary: Boolean) = ProductInterestProcessor(
                PrometheusMeterRegistry(PrometheusConfig.DEFAULT), config, if (primary) "spawn" else "survival",
                file, primary, redis, clockMillis = { now })
            val leader = telemetry(path, true)
            val follower = telemetry(standbyPath, false)
            leader.start(); follower.start()
            leader.pollMeasurementReset()
            follower.pollMeasurementReset()
            val id = "00000000-0000-0000-0000-000000000042"
            leader.join(id, true, sample(id, "vanilla"), now = now)
            leader.command(id, "/before_reset", now)
            now += 10_000
            val period = leader.requestMeasurementReset(0)
            follower.pollMeasurementReset()
            follower.measurementResetStatus()["generation"] shouldBe period.generation
            leader.report(1, 10, true)["players"] shouldBe 0
            Files.readString(path).contains("before_reset") shouldBe true
            leader.command(id, "/after_reset", now + 1)
            leader.report(1, 10, true).toString().contains("before_reset") shouldBe false
            now += 1_000
            leader.shutdown(now)
            follower.shutdown(now)
            val reopened = telemetry(path, true)
            reopened.start()
            reopened.pollMeasurementReset()
            reopened.report(1, 10, true).toString().contains("after_reset") shouldBe true
            reopened.report(1, 10, true).toString().contains("before_reset") shouldBe false
            reopened.measurementResetStatus()["boundaryAt"] shouldBe period.boundaryAt
            Files.readString(path).contains("before_reset") shouldBe true
            reopened.shutdown(now)
        }

        "records detailed journey and safe aggregate metrics" {
            var now = Instant.parse("2026-08-16T12:00:00Z").toEpochMilli()
            val registry = PrometheusMeterRegistry(PrometheusConfig.DEFAULT)
            val telemetry =
                ProductInterestProcessor(
                    registry = registry,
                    config = ProductInterestConfig(networkEnabled = false, buildingThreshold = 2, zoneId = ZoneId.of("UTC")),
                    rawServerName = "survival",
                    statePath = Files.createTempDirectory("product-telemetry-").resolve("product-interest-v1.json"),
                    primaryAggregator = true,
                    clockMillis = { now },
                )
            val playerId = "00000000-0000-0000-0000-000000000042"
            telemetry.join(playerId, true, sample(playerId, "vanilla"), now = now)
            now += 1_000
            telemetry.command(playerId, "/rtp secret-player 100 200", now)
            telemetry.npcClick(playerId, 17, "<gold>Проводник</gold>", now)
            telemetry.teleport(playerId, ProductWorldType.SURVIVAL, ProductWorldType.RESOURCE, "mining", "PLUGIN", now)
            telemetry.onboardingHint(playerId, ProductOnboardingHint.FOOTHOLD_MISMATCH, now)
            telemetry.action(playerId, ProductAction.BLOCK_PLACE, now)
            telemetry.action(playerId, ProductAction.BLOCK_PLACE, now)
            now += 60_000
            telemetry.leave(playerId, now)

            val report = telemetry.report(7, 20, networkReady = false, now = now)
            report["complete"] shouldBe true
            report.toString().contains("rtp") shouldBe true
            report.toString().contains("secret-player") shouldBe false
            report.toString().contains("Проводник") shouldBe true
            report.toString().contains("mining") shouldBe true
            report.toString().contains("world=vanilla") shouldBe true
            report.toString().contains("npc=17") shouldBe true
            report.toString().contains("onboarding_hint=foothold_mismatch") shouldBe true
            report.toString().contains(playerId) shouldBe false

            val scrape = registry.scrape()
            scrape shouldNotContain playerId
            scrape shouldNotContain "secret-player"
            scrape shouldNotContain "vanilla"
            registry.get("arc_product_meaningful_outcomes").tag("outcome", "building_threshold").counter().count() shouldBeExactly 1.0
            registry.get("arc_product_detail_events").tag("dimension", "command").counter().count() shouldBeExactly 1.0
            registry.get("arc_product_detail_events").tag("dimension", "onboarding_hint").counter().count() shouldBeExactly 1.0
            registry
                .get("arc_product_teleports")
                .tags("cause", "plugin", "from", "survival", "to", "resource")
                .counter()
                .count() shouldBeExactly 1.0
        }

        "separates known QA activity from organic rolling data" {
            val now = Instant.parse("2026-08-16T12:00:00Z").toEpochMilli()
            val registry = PrometheusMeterRegistry(PrometheusConfig.DEFAULT)
            val telemetry =
                ProductInterestProcessor(
                    registry,
                    ProductInterestConfig(networkEnabled = false, zoneId = ZoneId.of("UTC")),
                    "survival",
                    Files.createTempDirectory("product-telemetry-qa-").resolve("product-interest-v1.json"),
                    true,
                    clockMillis = { now },
                )
            val qa = "00000000-0000-0000-0000-000000000099"
            telemetry.join(qa, false, sample(qa, "vanilla"), qa = true, now = now)
            telemetry.command(qa, "/rtp private target", now)
            telemetry.npcClick(qa, 17, "Проводник", now)
            telemetry.ui(qa, ProductUiKind.OPEN, ProductUiView("arc:help.root", "0123456789ab", emptyMap()), now = now)
            telemetry.leave(qa, now + 1_000)

            telemetry.report(1, 20, networkReady = false, now = now + 1_000)["players"] shouldBe 0
            registry.get("arc_product_qa_events").tag("event", "command").counter().count() shouldBeExactly 1.0
            registry.get("arc_product_qa_events").tag("event", "ui_open").counter().count() shouldBeExactly 1.0
            registry.get("arc_product_detail_events").tag("dimension", "command").counter().count() shouldBeExactly 0.0
        }

        "records funnel latency only on the first transition" {
            var now = Instant.parse("2026-08-16T12:00:00Z").toEpochMilli()
            val registry = PrometheusMeterRegistry(PrometheusConfig.DEFAULT)
            val telemetry =
                ProductInterestProcessor(
                    registry,
                    ProductInterestConfig(networkEnabled = false, zoneId = ZoneId.of("UTC")),
                    "spawn",
                    Files.createTempDirectory("product-telemetry-latency-").resolve("product-interest-v1.json"),
                    true,
                    clockMillis = { now },
                )
            val player = "00000000-0000-0000-0000-000000000077"
            telemetry.join(player, true, sample(player, "world"), now = now)
            telemetry.command(player, "/mm", now)
            registry.get("arc_product_funnel_latency").tags("transition", "join_to_menu", "path", "none")
                .timer().count() shouldBe 0
            now += 1_000
            telemetry.ui(player, ProductUiKind.OPEN, ProductUiView("arc:help.root", "0123456789ab", emptyMap()), now = now)
            now += 1_000
            telemetry.ui(player, ProductUiKind.OPEN, ProductUiView("arc:help.root", "0123456789ab", emptyMap()), now = now)
            // A new calendar day changes the daily aggregate, but is not a first transition.
            now += 24 * 60 * 60 * 1_000L
            telemetry.ui(player, ProductUiKind.OPEN, ProductUiView("arc:help.root", "0123456789ab", emptyMap()), now = now)

            registry
                .get("arc_product_funnel_latency")
                .tags("transition", "join_to_menu", "path", "none")
                .timer()
                .count() shouldBe 1
        }

        "successful play does not require opening a menu to count as engaged" {
            val now = Instant.parse("2026-08-16T12:00:00Z").toEpochMilli()
            val registry = PrometheusMeterRegistry(PrometheusConfig.DEFAULT)
            val telemetry = ProductInterestProcessor(
                registry, ProductInterestConfig(networkEnabled = false), "survival",
                Files.createTempDirectory("product-direct-play-").resolve("state.json"), true,
                clockMillis = { now },
            )
            val player = "direct-player"
            telemetry.join(player, true, sample(player, "vanilla"), now = now)
            telemetry.outcome(player, ProductOutcome.BUILDING_THRESHOLD, now = now + 1_000)
            telemetry.leave(player, now + 2_000)
            @Suppress("UNCHECKED_CAST")
            val exits = telemetry.report(1, 20, false, now + 3_000)["exitContexts"] as List<Map<String, Any?>>
            exits.single()["stage"] shouldBe "engaged"
        }

        "first visit to a secondary backend does not create a network newcomer" {
            val now = Instant.parse("2026-08-16T12:00:00Z").toEpochMilli()
            val telemetry = ProductInterestProcessor(
                PrometheusMeterRegistry(PrometheusConfig.DEFAULT), ProductInterestConfig(networkEnabled = true),
                "survival", Files.createTempDirectory("product-backend-cohort-").resolve("state.json"), false,
                clockMillis = { now },
            )
            telemetry.join("veteran", true, sample("veteran", "vanilla"), now = now)
            @Suppress("UNCHECKED_CAST")
            val activation = telemetry.report(1, 20, true, now + 3_600_000)["activation"] as List<Map<String, Any?>>
            activation.first()["eligiblePlayers"] shouldBe 0
        }

        "a full backend forwards a new mechanic and accepted choice without forwarding discarded attempts" {
            val now = Instant.parse("2026-08-16T12:00:00Z").toEpochMilli()
            val redis = InMemoryRedis(ServerIdentity { "survival" })
            val telemetry = ProductInterestProcessor(
                PrometheusMeterRegistry(PrometheusConfig.DEFAULT), ProductInterestConfig(networkEnabled = true),
                "survival", Files.createTempDirectory("ui-forward-").resolve("state.json"), false, redis,
                clockMillis = { now },
            )
            val player = "network-player"
            telemetry.join(player, true, sample(player, "vanilla"), now = now)
            val view = ProductUiView("arc:travel", "0123456789ab", mapOf("home" to ProductUiButton(1, ProductFeature.HOMES)))
            repeat(128) { telemetry.ui(player, ProductUiKind.IMPRESSION, view, "filler$it", now = now) }
            val before = redis.getPublishedMessages().size
            telemetry.ui(player, ProductUiKind.IMPRESSION, view, "home", now = now)
            telemetry.ui(player, ProductUiKind.ATTEMPT, view, "home", now = now)
            telemetry.ui(player, ProductUiKind.CLICK, view, "home", now = now)
            val forwarded = redis.getPublishedMessages().drop(before).filter { it.channel == ProductUiCodec.CHANNEL }
                .map { ProductUiCodec.decode(it.message, it.originServer, now, 35, com.google.gson.Gson()) }
            forwarded.map { it?.kind } shouldBe listOf(ProductUiKind.IMPRESSION, ProductUiKind.CLICK)
            forwarded.map { it?.feature } shouldBe listOf("homes", "homes")
        }

        "accepts validated network detail once and rejects origin spoofing" {
            val now = Instant.parse("2026-08-16T12:00:00Z").toEpochMilli()
            val registry = PrometheusMeterRegistry(PrometheusConfig.DEFAULT)
            val redis = InMemoryRedis(ServerIdentity { "spawn" })
            val telemetry =
                ProductInterestProcessor(
                    registry,
                    ProductInterestConfig(networkEnabled = true, zoneId = ZoneId.of("UTC")),
                    "spawn",
                    Files.createTempDirectory("product-telemetry-network-").resolve("product-interest-v1.json"),
                    true,
                    redis,
                    clockMillis = { now },
                )
            telemetry.start()
            val player = ProductPseudonym.of("remote-player")
            val signal =
                ProductSignal(
                    ProductPseudonym.eventId(),
                    "survival",
                    player,
                    now,
                    ProductEventKind.DETAIL,
                    detail = ProductDetail(ProductDetailType.WORLD, "vanilla"),
                )
            val payload = ProductWireCodec.encode(signal, com.google.gson.Gson())
            redis.simulateExternalMessage(ProductInterestProcessor.CHANNEL, payload, "survival")
            redis.simulateExternalMessage(ProductInterestProcessor.CHANNEL, payload, "survival")
            redis.simulateExternalMessage(ProductInterestProcessor.CHANNEL, payload, "spawn")

            telemetry.report(1, 20, networkReady = true, now = now)["players"] shouldBe 1
            registry.get("arc_product_telemetry_transport").tag("result", "receive").counter().count() shouldBeExactly 1.0
            registry.get("arc_product_telemetry_transport").tag("result", "duplicate").counter().count() shouldBeExactly 1.0
            registry.get("arc_product_telemetry_transport").tag("result", "invalid").counter().count() shouldBeExactly 1.0
        }
    })

private fun sample(
    playerId: String,
    world: String,
): ProductPlayerSample =
    ProductPlayerSample(playerId, ProductWorldType.classify(world), world, 0.0, 64.0, 0.0)
