package ru.arc.itemcatalog

import io.kotest.core.spec.style.StringSpec
import io.kotest.matchers.shouldBe
import org.bukkit.Material
import org.bukkit.inventory.ItemStack
import ru.arc.core.BudgetedTaskQueue
import ru.arc.core.LifecycleTaskScope
import ru.arc.core.TestTaskScheduler
import ru.arc.paper.testing.MockBukkitTestRuntime

class RewardHealthScanTest : StringSpec({
    "audit shares concurrent work, respects the tick budget, and rechecks on the next request" {
        MockBukkitTestRuntime.open().use { paper ->
            val provider = paper.createSimplePlugin("TestProvider")
            val scheduler = TestTaskScheduler()
            val scope = LifecycleTaskScope(scheduler)
            val work = BudgetedTaskQueue(scope, maximumSteps = 1, nanoTime = { 0L })
            val entry = anchor("a").copy(requires = listOf("testprovider"))
            val other = entry.copy(source = RewardCatalogSource.TravelAnchors(2))
            val planned = anchor("p").copy(source = RewardCatalogSource.Planned("later"))
            val categories = listOf(
                category("base", listOf(entry, planned)),
                category("case", listOf(entry.copy(weight = 7), planned.copy(weight = 3)), rolls = 1),
                category("different", listOf(other)),
            )
            var previews = 0
            val controller = controller(categories) {
                previews++
                if (it.source == other.source) null else ItemStack(Material.PAPER)
            }
            try {
                val report = controller.healthSnapshot(work)
                (report === controller.healthSnapshot(work)) shouldBe true
                previews shouldBe 0
                scheduler.tick()
                previews shouldBe 1
                report.isDone shouldBe false
                scheduler.tick(8)
                report.isDone shouldBe true
                previews shouldBe 2
                val result = report.join()
                val rows = result["categories"] as List<*>
                (rows[0] as Map<*, *>)["planned"] shouldBe listOf("p")
                (rows[1] as Map<*, *>)["totalWeight"] shouldBe 10L
                (rows[1] as Map<*, *>)["unavailable"] shouldBe emptyList<String>()
                (rows[2] as Map<*, *>)["unavailable"] shouldBe listOf("a")
                controller.healthSnapshot() shouldBe result
                previews shouldBe 4

                paper.server.pluginManager.disablePlugin(provider)
                val updated = controller.healthSnapshot(work)
                scheduler.tick(8)
                val current = updated.join()["categories"] as List<*>
                (current[0] as Map<*, *>)["unavailable"] shouldBe listOf("a")
                (current[1] as Map<*, *>)["unavailable"] shouldBe listOf("a")
                previews shouldBe 4
            } finally {
                work.close()
                scope.close()
            }
        }
    }

    "reload cancels an incomplete report before the next provider access" {
        MockBukkitTestRuntime.open().use {
            val scheduler = TestTaskScheduler()
            val scope = LifecycleTaskScope(scheduler)
            val work = BudgetedTaskQueue(scope, maximumSteps = 1, nanoTime = { 0L })
            var previews = 0
            val controller = controller(listOf(category("base", listOf(anchor("a"), anchor("b"))))) {
                previews++
                ItemStack(Material.PAPER)
            }
            try {
                val report = controller.healthSnapshot(work)
                scheduler.tick()
                controller.shutdown()
                scheduler.tick(4)
                report.isCompletedExceptionally shouldBe true
                previews shouldBe 1
            } finally {
                work.close()
                scope.close()
            }
        }
    }
})

private fun anchor(id: String) = RewardCatalogEntry(
    id, null, emptyList(), null, emptyList(), RewardCatalogSource.TravelAnchors(1), null,
)

private fun category(id: String, entries: List<RewardCatalogEntry>, rolls: Int? = null) =
    RewardCatalogCategory(id, id, emptyList(), CatalogIconStyle("CHEST"), entries, rolls = rolls)

private fun controller(categories: List<RewardCatalogCategory>, preview: (RewardCatalogEntry) -> ItemStack?) =
    RewardCatalogGuiController(
        RewardCatalogSettings(true, "Rewards", categories, RewardCatalogMessages.DEFAULT),
        "test.give",
        physicalPreview = preview,
        physicalCreate = { error("A health check must not issue an item") },
    )
