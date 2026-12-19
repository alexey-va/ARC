package ru.arc.drawers

import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.shouldBe
import net.kyori.adventure.text.Component
import net.kyori.adventure.text.format.NamedTextColor
import org.bukkit.Material
import org.bukkit.inventory.ItemStack
import ru.arc.paper.testing.failOnUnsupportedMockBukkitOperation
import java.nio.file.Files

class StockSearchTest : FunSpec({
    test("Russian item and block names, partial words in any order, material ids and custom names") {
        withWarehouse {
            failOnUnsupportedMockBukkitOperation {
                val lang = Files.createTempFile("drawers-lang", ".yml")
                val entries = try {
                    Files.writeString(lang, "IRON_INGOT: Железный слиток\nSTONE: Камень\nBIRCH_LOG: Берёзовое бревно\nCOPPER_SWORD: Медный меч\n")
                    StockSearch.readNames(lang, plugin.logger)
                } finally {
                    Files.deleteIfExists(lang)
                }
                val search = StockSearch(entries)
                val ingot = ItemStack.of(Material.IRON_INGOT)
                search.matches(ingot, "жеЛ  слит") shouldBe true
                search.matches(ingot, "слит жел") shouldBe true
                search.matches(ingot, "жел руд") shouldBe false
                search.matches(ingot, "iron_ingot") shouldBe true
                search.matches(ingot, "minecraft:iron_ingot") shouldBe true
                search.matches(stone, "каме") shouldBe true
                search.matches(ItemStack.of(Material.BIRCH_LOG), "берез") shouldBe true
                search.matches(ItemStack.of(Material.COPPER_SWORD), "меч медн") shouldBe true
                search.matches(stone, "minecraft:iron_ingot") shouldBe false
                search.matches(stone, "mine") shouldBe false
                val named = ingot.clone().apply {
                    editMeta {
                        it.customName(Component.text("Серёжин ", NamedTextColor.BLUE).append(Component.text("запас")))
                        it.itemName(Component.text("Лунный металл"))
                        it.lore(listOf(Component.text("Только описание")))
                    }
                }
                search.matches(named, "СЕРЕЖ зап") shouldBe true
                search.matches(named, "Лунный") shouldBe true
                search.matches(named, "серёжин слит") shouldBe true
                search.matches(named, "описание") shouldBe false
                search.matches(ingot, "запас") shouldBe false
                search.matches(ingot, "") shouldBe true
                val fallback = StockSearch(StockSearch.readNames(lang, plugin.logger))
                fallback.matches(named, "запас") shouldBe true
                fallback.matches(named, "iron ing") shouldBe true
                fallback.matches(named, "железный") shouldBe false
            }
        }
    }

    test("blank input clears search, invalid responses do not turn into a different search") {
        withWarehouse {
            val submitted = mutableListOf<String>()
            val search = StockSearch(emptyMap()) { who, initial, send ->
                who shouldBe player
                initial shouldBe "жел"
                listOf("  Меч  ", "   ", "a".repeat(48), "a".repeat(49), "a\nb").forEach(send)
            }
            search.prompt(player, "жел", submitted::add)
            submitted shouldBe listOf("Меч", "", "a".repeat(48))
        }
    }
})
