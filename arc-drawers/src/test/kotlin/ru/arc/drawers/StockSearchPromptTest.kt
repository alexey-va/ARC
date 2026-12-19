package ru.arc.drawers

import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.shouldBe
import ru.arc.paper.testing.failOnUnsupportedMockBukkitOperation

class StockSearchPromptTest : FunSpec({
    test("only the owner can submit the prompt and only once") {
        withWarehouse {
            failOnUnsupportedMockBukkitOperation {
                player.openInventory(plugin.server.createInventory(null, 54))
                val submitted = mutableListOf<String>()
                val response = StockSearchResponse(player, submitted::add)
                response.finish(paper.addPlayer("WarehouseB"), "чужой")
                response.finish(player, "железо")
                response.finish(player, "повтор")
                submitted shouldBe listOf("железо")
            }
        }
    }

    test("cancel and replacement of the warehouse window reject late clicks, empty input clears the filter") {
        withWarehouse {
            failOnUnsupportedMockBukkitOperation {
                player.openInventory(plugin.server.createInventory(null, 54))
                val submitted = mutableListOf<String>()
                val cancelled = StockSearchResponse(player, submitted::add)
                cancelled.finish(player, null)
                cancelled.finish(player, "отменён")
                val closed = StockSearchResponse(player, submitted::add)
                player.openInventory(plugin.server.createInventory(null, 54))
                closed.finish(player, "закрыт")
                StockSearchResponse(player, submitted::add).finish(player, "")
                submitted shouldBe listOf("")
            }
        }
    }
})
