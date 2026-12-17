package ru.arc.enchanting

import net.kyori.adventure.text.Component
import net.kyori.adventure.text.format.TextDecoration
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer
import org.bukkit.Material
import org.bukkit.NamespacedKey
import org.bukkit.configuration.file.YamlConfiguration
import org.bukkit.inventory.ItemStack
import org.bukkit.persistence.PersistentDataType
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import ru.arc.paper.testing.MockBukkitTestRuntime

class AdvancedConsumableLoreTest {
    private val plain = PlainTextComponentSerializer.plainText()
    private val ownerKey = NamespacedKey("server", "source")
    private fun key(value: String) = NamespacedKey("advancedenchantments", value)

    private val groups = YamlConfiguration().apply {
        set("ELITE.global-color", "&b")
        set("ELITE.group-name", "Редкая")
        set("ELITE.item.type", "FIREWORK_CHARGE")
    }
    private val config = YamlConfiguration().apply {
        set("items.magic-dust.name", "&r%group-color%Магическая пыль")
        set("items.magic-dust.type", "IRON_INGOT")
        set("items.magic-dust.lore", listOf("", "&r{#8C8C8C}• Успех  {#70E0A0}+%percent%%",
            "&r• Риск разрушения  −%percent%%", "&r• Редкость  %group-color%%group-name%", "", "&rЛКМ по книге"))
        set("items.orb.weapon.name", "&6&lСфера Зачарования Оружия &6[&a&n%max%&6]")
        set("items.orb.weapon.material", "IRON_INGOT")
        set("items.orb.weapon.lore", listOf("", "&r• %max% (+%new%)", "&r• %success%%"))
        set("enchanter-books.name", "%group-color%&l%group-name% Зачарованная Книга &7(ПКМ)")
        set("enchanter-books.lore", listOf("", "&r• %group-name%"))
        set("slots.max", 7)
    }

    private fun dust() = ItemStack(Material.IRON_INGOT, 7).apply {
        editMeta { meta ->
            meta.displayName(Component.text("Магическая пыль").decoration(TextDecoration.ITALIC, true))
            meta.setCustomModelData(73013)
            meta.lore(listOf("", "+12 п. п. к шансу успеха", "Риск разрушения: −12 п. п.", "",
                "Книги AE: Редкая", "Книги EliteMobs: любые", "Предел успеха: 100%", "",
                "[▶] Перетащите на книгу — усилить").map { Component.text(it) })
            meta.persistentDataContainer.run {
                set(key("magic"), PersistentDataType.STRING, "12")
                set(key("grouptype"), PersistentDataType.STRING, "ELITE")
                set(key("shift-click"), PersistentDataType.STRING, "false")
                set(ownerKey, PersistentDataType.STRING, "keep")
            }
        }
    }

    @Test
    fun `native dust uses the original percentage and group and is only updated once`() {
        MockBukkitTestRuntime.open().use {
            val renderer = AdvancedConsumableLore(config, groups)
            val source = dust()
            val old = source.clone()
            val updated = requireNotNull(renderer.replacement(source))
            assertEquals(old, source)
            assertEquals(source.amount, updated.amount)
            assertEquals(source.itemMeta.customModelData, updated.itemMeta.customModelData)
            val pdc = updated.itemMeta.persistentDataContainer
            assertEquals(source.itemMeta.persistentDataContainer.keys, pdc.keys)
            pdc.keys.forEach { assertEquals(source.itemMeta.persistentDataContainer.get(it, PersistentDataType.STRING),
                pdc.get(it, PersistentDataType.STRING)) }
            val lines = requireNotNull(updated.itemMeta.lore())
            assertEquals(listOf("", "• Успех  +12%", "• Риск разрушения  −12%", "• Редкость  Редкая", "", "ЛКМ по книге"),
                lines.map(plain::serialize))
            assertTrue((lines + requireNotNull(updated.itemMeta.displayName())).all {
                it.decoration(TextDecoration.ITALIC) == TextDecoration.State.FALSE
            })
            assertNull(renderer.replacement(updated))
        }
    }

    @Test
    fun `already upright bullets are refreshed only for the exact previous layout`() {
        MockBukkitTestRuntime.open().use {
            val renderer = AdvancedConsumableLore(config, groups)
            val previous = dust().apply {
                editMeta { meta ->
                    meta.displayName(Component.text("Магическая пыль").decoration(TextDecoration.ITALIC, false))
                    meta.lore(listOf("", "• Шанс успеха  +12 п. п. (до 100%)", "• Риск разрушения  −12 п. п. (до 0%)",
                        "• Редкость книги AE  Редкая", "• Книги EliteMobs  любые", "• Расход  1 порция за усиление", "",
                        "Обычные книги Minecraft не подходят.", "Отделите одну книгу от стопки.",
                        "Возьмите пыль на курсор → ЛКМ по книге").map { Component.text(it).decoration(TextDecoration.ITALIC, false) })
                }
            }
            val updated = requireNotNull(renderer.replacement(previous))
            assertEquals(renderer.replacement(dust()), updated)
            assertNull(renderer.replacement(updated))
            previous.editMeta { meta ->
                meta.lore(meta.lore()!!.toMutableList().apply { set(2, Component.text("• Моя подпись")) })
            }
            assertNull(renderer.replacement(previous))
            updated.editMeta { it.lore(it.lore()!! + Component.text("Подпись")) }
            assertNull(renderer.replacement(updated))
        }
    }

    @Test
    fun `stored orb is never rerolled and its bonus is relative to the configured base`() {
        MockBukkitTestRuntime.open().use {
            val renderer = AdvancedConsumableLore(config, groups)
            val orb = ItemStack(Material.IRON_INGOT).apply {
                editMeta { meta ->
                    meta.displayName(Component.text("Сфера Зачарования Оружия [10]"))
                    meta.lore(listOf("", "Устанавливает новый лимит чар AE.", "", "Лимит после успеха: 10 слотов.",
                        "От базового лимита: +3.", "Шанс успеха: 37%", "", "Для мечей, топоров, луков, арбалетов,",
                        "трезубцев и булав.", "На предмете должна быть строка", "«Осталось зачарований» от чар AE.",
                        "При неудаче сфера тоже расходуется.", "", "В инвентаре возьмите сферу на курсор.", "",
                        "[▶] ЛКМ по предмету — применить сферу").map { Component.text(it) })
                    meta.persistentDataContainer.set(key("orb"), PersistentDataType.STRING, "weapon;10;37")
                }
            }
            val result = requireNotNull(renderer.replacement(orb))
            assertEquals(listOf("", "• 10 (+3)", "• 37%"), result.itemMeta.lore()!!.map(plain::serialize))
            assertEquals("weapon;10;37", result.itemMeta.persistentDataContainer.get(key("orb"), PersistentDataType.STRING))
            for (bad in listOf("weapon;10;101", "weapon;10", "weapon;10;37;x", "fake;10;37", "weapon;10;12")) {
                orb.editMeta { it.persistentDataContainer.set(key("orb"), PersistentDataType.STRING, bad) }
                assertNull(renderer.replacement(orb), bad)
            }
        }
    }

    @Test
    fun `legacy closed books require the same rarity in their marker name and description`() {
        MockBukkitTestRuntime.open().use {
            val renderer = AdvancedConsumableLore(config, groups)
            val item = ItemStack(Material.FIREWORK_STAR).apply {
                editMeta { meta ->
                    meta.displayName(Component.text("Сильная Зачарованная Книга (ПКМ)"))
                    meta.lore(listOf(Component.text("ПКМ держа в руке чтобы получить"),
                        Component.text("Сильная зачарованную книгу.")))
                    meta.persistentDataContainer.set(key("rcbook"), PersistentDataType.STRING, "1;ELITE")
                }
            }
            val updated = requireNotNull(renderer.replacement(item))
            assertEquals("Редкая Зачарованная Книга (ПКМ)", plain.serialize(updated.itemMeta.displayName()!!))
            assertEquals("• Редкая", plain.serialize(updated.itemMeta.lore()!![1]))
            assertEquals("1;ELITE", updated.itemMeta.persistentDataContainer.get(key("rcbook"), PersistentDataType.STRING))
            assertNull(renderer.replacement(updated))
            item.editMeta { it.displayName(Component.text("Мощная Зачарованная Книга (ПКМ)")) }
            assertNull(renderer.replacement(item))
            item.editMeta { it.persistentDataContainer.set(key("rcbook"), PersistentDataType.STRING, "ELITE") }
            assertNull(renderer.replacement(item))
        }
    }

    @Test
    fun `lookalikes unknown groups edited rows and incomplete replacements are preserved`() {
        MockBukkitTestRuntime.open().use {
            val renderer = AdvancedConsumableLore(config, groups)
            fun refused(change: (org.bukkit.inventory.meta.ItemMeta) -> Unit) {
                val item = dust()
                item.editMeta { change(it) }
                assertNull(renderer.replacement(item))
            }
            refused { it.persistentDataContainer.remove(key("magic")) }
            refused { it.persistentDataContainer.set(key("magic"), PersistentDataType.INTEGER, 12) }
            refused { it.persistentDataContainer.set(key("grouptype"), PersistentDataType.STRING, "UNKNOWN") }
            refused { it.persistentDataContainer.set(key("magic"), PersistentDataType.STRING, "-1") }
            refused { it.persistentDataContainer.set(key("blackscroll"), PersistentDataType.STRING, "true") }
            refused { it.displayName(Component.text("Личная пыль")) }
            refused { it.lore(it.lore()!! + Component.text("Подпись")) }
            refused { it.lore(it.lore()!!.also { rows -> rows[4] = Component.text("Другой текст") }) }
            config.set("items.magic-dust.lore", listOf("", "&r• %unknown%"))
            assertNull(renderer.replacement(dust()))
            assertNull(renderer.replacement(ItemStack(Material.DIAMOND_SWORD)))
        }
    }
}
