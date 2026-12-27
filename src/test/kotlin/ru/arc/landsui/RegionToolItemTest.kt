package ru.arc.landsui

import io.kotest.core.spec.style.FreeSpec
import io.kotest.matchers.shouldBe
import io.mockk.spyk
import io.mockk.verify
import net.kyori.adventure.text.Component
import net.kyori.adventure.text.format.TextDecoration
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer
import org.bukkit.Material
import ru.arc.config.ConfigManager
import ru.arc.paper.testing.MockBukkitTestRuntime
import java.nio.file.Files

class RegionToolItemTest : FreeSpec({
    "creates a branded marker item and rejects debug-stick lookalikes" {
        MockBukkitTestRuntime.open().use {
            val root = Files.createTempDirectory("arc-region-tool")
            try {
                ConfigManager.clear()
                val settings = LandsUiConfig.load(root).snapshot()
                val item = RegionToolItem.create(settings)

                item.type shouldBe Material.DEBUG_STICK
                RegionToolItem.matches(item) shouldBe true
                RegionToolItem.matches(ItemStackLookalike.debugStick()) shouldBe false
                RegionToolItem.matches(item.clone().also { it.type = Material.STICK }) shouldBe false
                PlainTextComponentSerializer.plainText().serialize(checkNotNull(item.itemMeta.displayName())) shouldBe "Мультитул регионов"
                item.itemMeta.lore()?.map(PlainTextComponentSerializer.plainText()::serialize) shouldBe listOf(
                    "ЛКМ — первый угол",
                    "ПКМ — второй угол",
                    "С Shift — выбрать точку в воздухе",
                    "На панели — создать или сбросить",
                )
                checkNotNull(item.itemMeta.displayName()).decoration(TextDecoration.ITALIC) shouldBe TextDecoration.State.FALSE

                item.editMeta { it.lore(listOf(Component.text("Моя заметка"))) }
                val existing = spyk(item)
                RegionToolItem.matches(existing) shouldBe true
                verify(exactly = 0) { existing.itemMeta }
                existing.lore() shouldBe listOf(Component.text("Моя заметка"))
            } finally {
                ConfigManager.clear()
                root.toFile().deleteRecursively()
            }
        }
    }
})

private object ItemStackLookalike {
    fun debugStick() = org.bukkit.inventory.ItemStack(Material.DEBUG_STICK)
}
