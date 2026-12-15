package ru.arc.ops

import io.kotest.core.spec.style.FreeSpec
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.shouldBe
import io.mockk.every
import io.mockk.mockkObject
import io.mockk.unmockkObject
import java.util.concurrent.CancellationException
import java.util.concurrent.ExecutionException
import java.util.concurrent.TimeoutException

class OpsContentHealthHandlersTest :
    FreeSpec({
        "content health summary" - {
            "health reads location pools on the calling HTTP worker without a native wrapper" {
                mockkObject(OpsLocationPoolHandlers, OpsBukkitSync)
                try {
                    val worker = Thread.currentThread()
                    every { OpsBukkitSync.call<Any?>(any(), any()) } answers {
                        error("Catalog aggregation must not move onto the native thread")
                    }
                    every { OpsLocationPoolHandlers.list(any()) } answers {
                        Thread.currentThread() shouldBe worker
                        mapOf("count" to 0, "pools" to emptyList<Any>())
                    }
                    val result = OpsContentHealthHandlers.health(
                        TestOpsHttpConfig(
                            itemPresetsReadEnabled = false,
                            itemsReadEnabled = false,
                            scheduledCommandsReadEnabled = false,
                            treasurePoolsReadEnabled = false,
                        ),
                    )
                    @Suppress("UNCHECKED_CAST")
                    val components = result["components"] as Map<String, Map<String, Any?>>
                    components["locationPools"]?.get("available") shouldBe true
                } finally {
                    unmockkObject(OpsLocationPoolHandlers, OpsBukkitSync)
                }
            }

            "reports a complete healthy audit while listing intentionally disabled content" {
                val result =
                    OpsContentHealthHandlers.collect(
                        TestOpsHttpConfig(),
                        readers(
                            kits =
                                mapOf(
                                    "count" to 2,
                                    "kits" to
                                        listOf(
                                            mapOf("name" to "starter", "enabled" to true),
                                            mapOf("name" to "retired", "enabled" to false),
                                        ),
                                ),
                            schedules =
                                mapOf(
                                    "count" to 1,
                                    "entries" to listOf(mapOf("id" to "weekend", "enabled" to false)),
                                ),
                        ),
                    )

                result["complete"] shouldBe true
                result["healthy"] shouldBe true
                result["issueCount"] shouldBe 0
                @Suppress("UNCHECKED_CAST")
                val components = result["components"] as Map<String, Map<String, Any?>>
                components["cmiKits"]?.get("disabled") shouldBe listOf("retired")
                components["scheduledCommands"]?.get("disabled") shouldBe listOf("weekend")
            }

            "reports unhealthy location and treasure pools with bounded diagnostics" {
                val result =
                    OpsContentHealthHandlers.collect(
                        TestOpsHttpConfig(),
                        readers(
                            locations =
                                mapOf(
                                    "count" to 1,
                                    "pools" to
                                        listOf(
                                            mapOf(
                                                "id" to "spawn",
                                                "healthyForCurrentServer" to false,
                                                "localCount" to 1,
                                                "localUsable" to 0,
                                            ),
                                        ),
                                ),
                            treasures =
                                mapOf(
                                    "count" to 1,
                                    "pools" to
                                        listOf(
                                            mapOf(
                                                "id" to "event",
                                                "healthy" to false,
                                                "totalWeight" to 0,
                                                "cyclic" to false,
                                                "missingSubPools" to listOf("rare"),
                                                "unusableSubPools" to emptyList<String>(),
                                            ),
                                        ),
                                ),
                        ),
                    )

                result["complete"] shouldBe true
                result["healthy"] shouldBe false
                result["issueCount"] shouldBe 2
                @Suppress("UNCHECKED_CAST")
                val unhealthy = result["unhealthyComponents"] as List<String>
                unhealthy.shouldContainExactly("locationPools", "treasurePools")
            }

            "keeps the existing reward payload and respects the treasure read gate" {
                val rewards = mapOf("enabled" to true, "entries" to 3)
                val result = OpsContentHealthHandlers.collect(TestOpsHttpConfig(), readers()) { rewards }
                result["rewardCatalog"] shouldBe rewards
                result["healthy"] shouldBe true
                (result["components"] as Map<*, *>).size shouldBe 5

                val disabled = OpsContentHealthHandlers.collect(
                    TestOpsHttpConfig(treasurePoolsReadEnabled = false), readers(),
                ) { error("Disabled catalog must not be queried") }
                disabled.containsKey("rewardCatalog") shouldBe false
                disabled["unavailableComponents"] shouldBe listOf("treasurePools")
            }

            "reports cancelled or late reward scans without losing other catalogs" {
                for (failure in listOf(ExecutionException(CancellationException("reload")), TimeoutException())) {
                    val result = OpsContentHealthHandlers.collect(TestOpsHttpConfig(), readers()) { throw failure }
                    result["complete"] shouldBe false
                    result["healthy"] shouldBe false
                    result["unavailableComponents"] shouldBe listOf("rewardCatalog")
                    result["issueCount"] shouldBe 1
                    (result["rewardCatalog"] as Map<*, *>)["reason"] shouldBe "read-failed"
                    val components = result["components"] as Map<*, *>
                    components.size shouldBe 6
                    (components["treasurePools"] as Map<*, *>)["healthy"] shouldBe true
                }
            }

            "isolates failed and disabled component reads" {
                val config = TestOpsHttpConfig(treasurePoolsReadEnabled = false)
                val failingReaders =
                    readers().copy(
                        cmiKits = { error("CMI is not ready") },
                    )

                val result = OpsContentHealthHandlers.collect(config, failingReaders)

                result["complete"] shouldBe false
                result["healthy"] shouldBe false
                result["issueCount"] shouldBe 2
                @Suppress("UNCHECKED_CAST")
                val unavailable = result["unavailableComponents"] as List<String>
                unavailable.shouldContainExactly("cmiKits", "treasurePools")
                @Suppress("UNCHECKED_CAST")
                val components = result["components"] as Map<String, Map<String, Any?>>
                components["cmiKits"]?.get("reason") shouldBe "read-failed"
                components["treasurePools"]?.get("reason") shouldBe "read-disabled"
            }
        }
    })

private fun readers(
    kits: Map<String, Any?> =
        mapOf(
            "count" to 1,
            "kits" to listOf(mapOf("name" to "starter", "enabled" to true)),
        ),
    schedules: Map<String, Any?> =
        mapOf(
            "count" to 1,
            "entries" to listOf(mapOf("id" to "weekend", "enabled" to true)),
        ),
    locations: Map<String, Any?> =
        mapOf(
            "count" to 1,
            "pools" to listOf(mapOf("id" to "spawn", "healthyForCurrentServer" to true)),
        ),
    treasures: Map<String, Any?> =
        mapOf(
            "count" to 1,
            "pools" to listOf(mapOf("id" to "generic", "healthy" to true)),
        ),
): ContentCatalogReaders =
    ContentCatalogReaders(
        itemPresets = { mapOf("count" to 2, "presets" to emptyList<Any>()) },
        cmiKits = { kits },
        scheduledCommands = { schedules },
        locationPools = { locations },
        treasurePools = { treasures },
    )
