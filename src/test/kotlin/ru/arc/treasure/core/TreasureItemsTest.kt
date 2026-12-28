package ru.arc.treasure.core

import io.kotest.matchers.shouldBe
import org.bukkit.Material
import org.bukkit.inventory.ItemStack
import ru.arc.KotestTestBase

class TreasureItemsTest :
    KotestTestBase({
        describe("TreasureItems") {
            it("keeps vanilla items as ItemStack treasures") {
                val stack = ItemStack(Material.DIAMOND, 4)

                val treasure = TreasureItems.fromStack(stack, amount = 4, weight = 2)

                treasure.stack.type shouldBe Material.DIAMOND
                treasure.stack.amount shouldBe 1
                stack.amount shouldBe 4
                treasure.min shouldBe 4
                treasure.max shouldBe 4
                treasure.weight shouldBe 2
            }
        }
    })
