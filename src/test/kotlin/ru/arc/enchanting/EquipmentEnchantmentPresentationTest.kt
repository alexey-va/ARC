package ru.arc.enchanting

import io.mockk.every
import io.mockk.mockk
import io.mockk.mockkStatic
import io.mockk.spyk
import io.mockk.unmockkStatic
import io.mockk.verify
import net.advancedplugins.ae.api.AEAPI
import net.kyori.adventure.text.Component
import net.kyori.adventure.text.ComponentIteratorType
import net.kyori.adventure.text.TranslatableComponent
import net.kyori.adventure.text.format.NamedTextColor
import net.kyori.adventure.text.format.TextDecoration
import net.kyori.adventure.text.minimessage.MiniMessage
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer
import org.bukkit.Bukkit
import org.bukkit.Material
import org.bukkit.NamespacedKey
import org.bukkit.enchantments.Enchantment
import org.bukkit.event.inventory.PrepareInventoryResultEvent
import org.bukkit.inventory.InventoryView
import org.bukkit.inventory.ItemFlag
import org.bukkit.inventory.ItemStack
import org.bukkit.persistence.PersistentDataType
import org.bukkit.plugin.ServicePriority
import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test
import ru.arc.dungeons.api.ArcDungeonsService
import ru.arc.listeners.ItemPresentationListener
import ru.arc.paper.testing.MockBukkitTestRuntime

class EquipmentEnchantmentPresentationTest {
    private val plain = PlainTextComponentSerializer.plainText()
    private val aeKey = NamespacedKey("advancedenchantments", "ae_enchantment-lightweight")

    @Test
    fun `equipment from retired owners keeps its lore without a provider`() {
        MockBukkitTestRuntime.open().use {
            val item = ItemStack(Material.DIAMOND_SWORD).apply {
                addUnsafeEnchantment(Enchantment.SHARPNESS, 2)
                editMeta { meta ->
                    meta.lore(listOf(Component.text("Старое описание")))
                    meta.persistentDataContainer.set(NamespacedKey("slimefun", "item"), PersistentDataType.STRING, "legacy")
                }
            }
            val original = item.clone()
            assertSame(item, EquipmentEnchantmentPresentation.ordinary(item))
            assertEquals(original, item)
        }
    }

    @Test
    fun `Doran repair preserves one copy of the vanilla pickaxe and sword rows and one icon per AE counter`() {
        MockBukkitTestRuntime.open().use {
            val mini = MiniMessage.miniMessage()
            val reset = "<!italic><!underlined><!strikethrough><!bold><!obfuscated><white>"
            val iconKey = "ruscrafting.item_lore.icon"
            val mobs = NamespacedKey("advancedenchantments", "mobtrak")
            val souls = NamespacedKey("advancedenchantments", "souls")
            val orb = NamespacedKey("advancedenchantments", "increasedorb")
            val slots = NamespacedKey("advancedenchantments", "slots")
            val recordKey = NamespacedKey("arc", "equipment_enchantment_presentation")
            val rowsKey = NamespacedKey("arc", "rows")
            // Both forms were read from the two affected Spawn items. Denizen preserves
            // translation keys but expands inherited styles and splits the component children.
            val stats = listOf(
                "" to "<dark_aqua>Мобов: </dark_aqua><white>6569", "" to "<red>Собрано Душ: 59",
                "" to "<green>11 Слотов Зачарования </green><gray>(Сфера [</gray><green>+4</green><gray>])",
                "" to "<yellow>Осталось зачарований</yellow><gray>: 0", "" to "<bold><white>ЗАЩИЩЕНО",
            )
            val pickaxe = linkedMapOf(Enchantment.EFFICIENCY to 5, Enchantment.FORTUNE to 3,
                Enchantment.MENDING to 1, Enchantment.UNBREAKING to 3)
            val sword = linkedMapOf(Enchantment.FIRE_ASPECT to 10, Enchantment.LOOTING to 10, Enchantment.SHARPNESS to 20)
            for ((type, enchants) in listOf(Material.DIAMOND_PICKAXE to pickaxe, Material.NETHERITE_SWORD to sword)) {
                val hasCounters = type == Material.NETHERITE_SWORD
                val vanilla = enchants.map { (enchant, level) ->
                    val suffix = if (enchant.maxLevel == 1 && level == 1) "" else " <lang:enchantment.level.$level>"
                    mini.deserialize("<!italic><white> <gray><lang:${enchant.translationKey()}>$suffix")
                }
                val expanded = enchants.map { (enchant, level) ->
                    val suffix = if (enchant.maxLevel == 1 && level == 1) "" else "/></gray><gray> </gray><gray><lang:enchantment.level.$level"
                    mini.deserialize("$reset<white> </white><gray><lang:${enchant.translationKey()}$suffix>")
                }
                val authored = expanded.first().hoverEvent(Component.text("Подсказка владельца"))
                val ae = if (hasCounters) listOf(mini.deserialize("<white> <gray>Обезглавливание III")) else emptyList()
                val base = ItemStack(type).apply {
                    addUnsafeEnchantments(enchants)
                    editMeta { meta ->
                        meta.lore(listOf(authored))
                        if (hasCounters) {
                            meta.persistentDataContainer.set(mobs, PersistentDataType.STRING, "6569")
                            meta.persistentDataContainer.set(souls, PersistentDataType.INTEGER, 59)
                            meta.persistentDataContainer.set(slots, PersistentDataType.INTEGER, 0)
                            meta.persistentDataContainer.set(orb, PersistentDataType.INTEGER, 4)
                            meta.persistentDataContainer.set(aeKey, PersistentDataType.INTEGER, 3)
                        }
                    }
                }
                fun render(item: ItemStack) = EquipmentEnchantmentPresentation.render(item, vanilla, ae, true, null)
                val broken = render(base).apply {
                    editMeta { meta ->
                        val regenerated = meta.lore()!!.dropLast(1)
                        val doubleIcons = if (!hasCounters) emptyList() else stats.map { (glyph, text) ->
                            mini.deserialize("<lang_or:$iconKey::'<!italic><white>$glyph'/>" +
                                "$reset<white><lang_or:$iconKey::'<white>$glyph'/></white>$text")
                        }
                        meta.lore(regenerated + expanded + listOf(Component.empty(), authored) + doubleIcons)
                        // The Paper legacy API stores localized snapshots. MockBukkit serializes translation keys.
                        val record = meta.persistentDataContainer.get(recordKey, PersistentDataType.TAG_CONTAINER)!!
                        val native = if (hasCounters) listOf("Fire Aspect§r X", "Looting§r X", "Sharpness§r enchantment.level.20")
                            else listOf("Efficiency§r V", "Fortune§r III", "Mending", "Unbreaking§r III")
                        val rows = record.get(rowsKey, PersistentDataType.LIST.strings())!!
                        record.set(rowsKey, PersistentDataType.LIST.strings(), listOf(rows.first()) + native.map { "§f §7$it" } + rows.drop(1 + native.size))
                        meta.persistentDataContainer.set(recordKey, PersistentDataType.TAG_CONTAINER, record)
                    }
                }
                val fixed = render(broken)
                val lore = fixed.lore()!!
                for (enchant in enchants.keys) {
                    val key = enchant.translationKey()
                    assertEquals(1, lore.filter { it != authored }.count { row ->
                        row.iterable(ComponentIteratorType.DEPTH_FIRST).any { it is TranslatableComponent && it.key() == key }
                    }, key)
                }
                assertTrue(authored in lore)
                assertEquals(enchants, fixed.enchantments)
                if (hasCounters) {
                    assertEquals(1, lore.count { plain.serialize(it) == " Обезглавливание III" })
                    assertEquals(3, fixed.itemMeta.persistentDataContainer.get(aeKey, PersistentDataType.INTEGER))
                    for ((glyph, text) in stats) {
                        val label = plain.serialize(mini.deserialize(text))
                        val line = lore.singleOrNull { plain.serialize(it) == label }
                        assertNotNull(line, "Expected counter '$label' in ${lore.map(plain::serialize)}")
                        val icons = line!!.iterable(ComponentIteratorType.DEPTH_FIRST).filterIsInstance<TranslatableComponent>()
                            .filter { it.key() == iconKey }
                        assertEquals(listOf(glyph), icons.map { plain.serialize(it.arguments().single().value() as Component) }, label)
                        // Purpur emits the same exact native AE string only if the retained
                        // icon stays inside Denizen's styled span. MockBukkit omits its legacy reset.
                        assertTrue(line.iterable(ComponentIteratorType.DEPTH_FIRST).any { span ->
                            span.color() == NamedTextColor.WHITE && span.decoration(TextDecoration.BOLD) == TextDecoration.State.FALSE &&
                                span.iterable(ComponentIteratorType.DEPTH_FIRST).any { it === icons.single() }
                        }, label)
                    }
                    val sharp = lore.flatMap { it.iterable(ComponentIteratorType.DEPTH_FIRST) }.filterIsInstance<TranslatableComponent>()
                        .single { it.key() == "enchantment.level.20" }
                    assertEquals("20", sharp.fallback())
                }
                assertSame(fixed, render(fixed))
            }
        }
    }

    @Test
    fun `owned vanilla rows recover the production legacy rewrite without losing authored lore`() {
        MockBukkitTestRuntime.open().use { runtime ->
            runtime.createSimplePlugin("AdvancedEnchantments")
            Class.forName(AEAPI::class.java.name, true, AEAPI::class.java.classLoader)
            mockkStatic(AEAPI::class)
            try {
                every { AEAPI.getEnchantmentsOnItem(any()) } returns hashMapOf()
                val mini = MiniMessage.miniMessage()
                // Exact literal-row shape from the affected Survival shovel. Names and levels
                // lost their inherited gray while the intervening space retained it.
                fun orphan(name: String, level: String = "") = mini.deserialize(
                    "<!italic><!underlined><!strikethrough><!bold><!obfuscated><white> </white></!obfuscated></!bold></!strikethrough></!underlined></!italic>" +
                        "<!italic>$name" + if (level.isEmpty()) "" else "</!italic><!italic><gray> </gray></!italic><!italic>$level",
                )
                val authored = listOf(
                    Component.text("Надпись мастера"),
                    orphan("Efficiency", "V").append(Component.text(" — история")),
                    orphan("Efficiency", "V").hoverEvent(Component.text("Подсказка мастера")),
                    Component.text(" Efficiency V", NamedTextColor.GREEN),
                    Component.text("Efficiency V", NamedTextColor.GRAY),
                    orphan("Efficiency", "IIV"),
                    Component.empty(), Component.empty(),
                )
                val souls = NamespacedKey("advancedenchantments", "souls")
                val source = ItemStack(Material.DIAMOND_SHOVEL).apply {
                    addUnsafeEnchantment(Enchantment.EFFICIENCY, 5)
                    addUnsafeEnchantment(Enchantment.FORTUNE, 3)
                    addUnsafeEnchantment(Enchantment.MENDING, 1)
                    addUnsafeEnchantment(Enchantment.UNBREAKING, 1)
                    editMeta {
                        it.displayName(Component.text("Яросрал"))
                        it.lore(authored)
                        it.persistentDataContainer.set(souls, PersistentDataType.INTEGER, 13443)
                    }
                }
                val expected = EquipmentEnchantmentPresentation.ordinary(source)
                val nativeRows = listOf(orphan("Efficiency", "V"), orphan("Fortune", "III"), orphan("Mending"), orphan("Unbreaking", "I"))
                val damaged = expected.clone().apply {
                    editMeta { meta ->
                        // The legacy record below carries no frame. Cloning now preserves the new ARC frame.
                        meta.tooltipStyle = null
                        val partial = nativeRows.drop(1)
                        meta.lore(meta.lore()!!.dropLast(authored.size) + nativeRows + Component.empty() + nativeRows + Component.empty() +
                            nativeRows + Component.empty() + partial + Component.empty() + partial + Component.empty() +
                            orphan("Efficiency", "IV") + authored)
                        val record = meta.persistentDataContainer.adapterContext.newPersistentDataContainer()
                        record.set(NamespacedKey("arc", "rows"), PersistentDataType.LIST.strings(), listOf(
                            "§b§lЗачарования", "§f §7Efficiency§r V", "§f §7Fortune§r III", "§f §7Mending", "§f §7Unbreaking§r I",
                        ))
                        for (key in listOf("before_gap", "after_gap", "hide_enchants")) {
                            record.set(NamespacedKey("arc", key), PersistentDataType.BOOLEAN, true)
                        }
                        for (key in listOf("middle_gap", "tooltip_style")) {
                            record.set(NamespacedKey("arc", key), PersistentDataType.BOOLEAN, false)
                        }
                        meta.persistentDataContainer.set(NamespacedKey("arc", "equipment_enchantment_presentation"), PersistentDataType.TAG_CONTAINER, record)
                    }
                }

                val cleaned = EquipmentEnchantmentPresentation.ordinary(damaged)
                assertEquals(expected, cleaned)
                repeat(3) { assertEquals(cleaned, EquipmentEnchantmentPresentation.ordinary(cleaned)) }
                val nativeRewrite = cleaned.clone().apply {
                    editMeta { meta ->
                        // Round-trip the generated block through the same legacy API used by AE.
                        // Keep authored components outside that operation, including their hover data.
                        val body = meta.lore()!!.drop(6)
                        meta.setLore(meta.getLore()!!.take(6))
                        meta.lore(meta.lore()!! + body)
                    }
                }
                assertNotEquals(cleaned.lore()!![2], nativeRewrite.lore()!![2])
                assertEquals(expected, EquipmentEnchantmentPresentation.ordinary(nativeRewrite))
                val upgraded = cleaned.clone().apply { addUnsafeEnchantment(Enchantment.EFFICIENCY, 4) }
                val refreshed = EquipmentEnchantmentPresentation.ordinary(upgraded)
                assertEquals(authored, refreshed.lore()!!.takeLast(authored.size))
                assertEquals(refreshed, EquipmentEnchantmentPresentation.ordinary(refreshed))
                val disenchanted = refreshed.clone().apply { enchantments.keys.forEach(::removeEnchantment) }
                val bare = source.clone().apply { enchantments.keys.forEach(::removeEnchantment) }
                assertEquals(bare, EquipmentEnchantmentPresentation.ordinary(disenchanted))

                val unowned = damaged.clone().apply {
                    editMeta { it.persistentDataContainer.remove(NamespacedKey("arc", "equipment_enchantment_presentation")) }
                }
                assertSame(unowned, EquipmentEnchantmentPresentation.ordinary(unowned))
            } finally { unmockkStatic(AEAPI::class) }
        }
    }

    @Test
    fun `unchanged equipment serializes lore once and still repairs a missing owned flag`() {
        MockBukkitTestRuntime.open().use {
            val vanilla = listOf(Component.text(" Прочность III"))
            fun render(item: ItemStack) =
                EquipmentEnchantmentPresentation.render(item, vanilla, emptyList(), true, null)
            val first = render(ItemStack(Material.DIAMOND_PICKAXE))
            val snapshot = spyk(first.itemMeta)
            val measured = mockk<ItemStack> { every { itemMeta } returns snapshot }
            render(measured)
            verify(exactly = 1) { snapshot.getLore() }

            val stale = first.clone().apply { editMeta { it.removeItemFlags(ItemFlag.HIDE_ENCHANTS) } }
            assertEquals(first.lore(), stale.lore())
            assertEquals(first, render(stale))
            assertFalse(stale.itemMeta.hasItemFlag(ItemFlag.HIDE_ENCHANTS))
        }
    }

    @Test
    fun `ordinary gear keeps native labels stats counters and authored spacing across refresh and disenchantment`() {
        MockBukkitTestRuntime.open().use {
            val body = listOf("", "История клинка", "", "", "Мобов: 2540", "").map(Component::text)
            val item = ItemStack(Material.NETHERITE_SWORD).apply {
                // MockBukkit displayName indexes only vanilla levels; native over-level labels are not simulated.
                addUnsafeEnchantment(Enchantment.SHARPNESS, 3)
                addUnsafeEnchantment(Enchantment.MENDING, 1)
                editMeta { it.lore(body) }
            }
            val original = item.clone()
            val presented = EquipmentEnchantmentPresentation.ordinary(item)
            assertEquals(original, item)
            assertEquals(original.enchantments, presented.enchantments)
            assertFalse(presented.itemMeta.hasItemFlag(ItemFlag.HIDE_ATTRIBUTES))
            assertTrue(presented.itemMeta.hasItemFlag(ItemFlag.HIDE_ENCHANTS))
            assertEquals(NamespacedKey("lzblocks", "tooltip/common"), presented.itemMeta.tooltipStyle)
            assertEquals(body, presented.lore()!!.takeLast(body.size))
            assertEquals(presented, EquipmentEnchantmentPresentation.ordinary(presented))

            val renamed = presented.clone().apply { addUnsafeEnchantment(Enchantment.SHARPNESS, 4) }
            val preview = PrepareInventoryResultEvent(mockk<InventoryView>(relaxed = true), renamed)
            ItemPresentationListener().onPrepareResult(preview)
            assertEquals(4, preview.result!!.getEnchantmentLevel(Enchantment.SHARPNESS))
            assertNotEquals(presented.lore(), preview.result!!.lore())
            val cleared = preview.result!!.clone().apply { enchantments.keys.forEach(::removeEnchantment) }
            val cleaned = EquipmentEnchantmentPresentation.ordinary(cleared)
            val expected = original.clone().apply { enchantments.keys.forEach(::removeEnchantment) }
            assertEquals(expected, cleaned)
            assertNull(cleaned.itemMeta.tooltipStyle)
        }
    }

    @Test
    fun `ordinary presentation waits for the registered dungeon integration to become ready`() {
        MockBukkitTestRuntime.open().use { runtime ->
            runtime.createSimplePlugin("EliteMobs")
            val plugin = runtime.createSimplePlugin("ArcDungeons")
            val dungeons = mockk<ArcDungeonsService>()
            every { dungeons.nativeReady() } returnsMany listOf(false, true, true)
            every { dungeons.isEliteItem(any()) } returnsMany listOf(false, true)
            Bukkit.getServicesManager().register(ArcDungeonsService::class.java, dungeons, plugin, ServicePriority.Normal)
            val sword = ItemStack(Material.NETHERITE_SWORD).apply {
                addUnsafeEnchantment(Enchantment.SHARPNESS, 3)
            }

            assertSame(sword, EquipmentEnchantmentPresentation.ordinary(sword))
            verify(exactly = 0) { dungeons.isEliteItem(any()) }
            assertTrue(EquipmentEnchantmentPresentation.ordinary(sword).itemMeta.hasItemFlag(ItemFlag.HIDE_ENCHANTS))
            assertSame(sword, EquipmentEnchantmentPresentation.ordinary(sword))
        }
    }

    @Test
    fun `ordinary presentation works on a backend without EliteMobs`() {
        MockBukkitTestRuntime.open().use { runtime ->
            val plugin = runtime.createSimplePlugin("ArcDungeons")
            val dungeons = mockk<ArcDungeonsService>()
            every { dungeons.nativeReady() } returns false
            Bukkit.getServicesManager().register(ArcDungeonsService::class.java, dungeons, plugin, ServicePriority.Normal)
            val sword = ItemStack(Material.NETHERITE_SWORD).apply {
                addUnsafeEnchantment(Enchantment.SHARPNESS, 3)
            }

            assertTrue(EquipmentEnchantmentPresentation.ordinary(sword).itemMeta.hasItemFlag(ItemFlag.HIDE_ENCHANTS))
            verify(exactly = 0) { dungeons.isEliteItem(any()) }
        }
    }

    @Test
    fun `AE display preserves original components metadata and native prefixes after legacy rewrite and upgrade`() {
        MockBukkitTestRuntime.open().use {
            val native = Component.text("Лёгкий III", NamedTextColor.GREEN).hoverEvent(Component.text("Подсказка"))
                .decoration(TextDecoration.ITALIC, false)
            val counters = listOf(Component.text("Убийств: 0"), Component.empty(), Component.empty(), Component.text("Собрано душ: 2926"))
            val item = ItemStack(Material.NETHERITE_SWORD).apply {
                editMeta {
                    it.lore(listOf(native) + counters)
                    it.persistentDataContainer.set(aeKey, PersistentDataType.INTEGER, 3)
                }
            }
            val vanilla = listOf(Component.text(" Острота VIII", NamedTextColor.GRAY))
            val first = EquipmentEnchantmentPresentation.render(item, vanilla, listOf(native), true, null)
            assertTrue(first.lore()!!.contains(native))
            assertEquals(counters, first.lore()!!.takeLast(counters.size))
            assertTrue(first.itemMeta.getLore()!!.contains("§aЛёгкий III"))
            assertEquals(3, first.itemMeta.persistentDataContainer.get(aeKey, PersistentDataType.INTEGER))
            assertEquals(first, EquipmentEnchantmentPresentation.render(first, vanilla, listOf(native), true, null))

            // AE flattens the existing lore and prepends its replacement, retaining ARC's old heading.
            val nativeUpgrade = first.clone().apply {
                editMeta { meta ->
                    meta.setLore(listOf("§aЛёгкий IV") + meta.getLore()!!.filterNot { it.startsWith("§aЛёгкий III") })
                    meta.persistentDataContainer.set(aeKey, PersistentDataType.INTEGER, 4)
                }
            }
            val upgraded = Component.text("Лёгкий IV", NamedTextColor.GREEN)
            val second = EquipmentEnchantmentPresentation.render(nativeUpgrade, vanilla, listOf(upgraded), true, null)
            assertEquals(1, second.lore()!!.count { plain.serialize(it) == "Дополнительные чары" })
            assertEquals(1, second.lore()!!.count { plain.serialize(it) == "Лёгкий IV" })
            assertEquals(counters.map(plain::serialize), second.lore()!!.takeLast(counters.size).map(plain::serialize))
            assertEquals(second, EquipmentEnchantmentPresentation.render(second, vanilla, listOf(upgraded), true, null))
        }
    }

    @Test
    fun `counter icon has an empty server fallback and keeps the existing row after AE updates`() {
        MockBukkitTestRuntime.open().use {
            val killsKey = NamespacedKey("advancedenchantments", "stattrak")
            val initial = Component.text("Убийств: 0", NamedTextColor.YELLOW)
            val authored = Component.text("Мобов: 13", NamedTextColor.AQUA)
            val item = ItemStack(Material.NETHERITE_SWORD).apply {
                editMeta {
                    it.lore(listOf(initial, authored))
                    it.persistentDataContainer.set(killsKey, PersistentDataType.STRING, "0")
                }
            }
            fun render(input: ItemStack) =
                EquipmentEnchantmentPresentation.render(input, emptyList(), emptyList(), true, null)

            val decorated = render(item)
            val row = decorated.lore()!![1]
            val icon = row.children().first() as TranslatableComponent
            assertEquals("ruscrafting.item_lore.icon", icon.key())
            assertEquals("", icon.fallback())
            assertEquals("", plain.serialize(icon.arguments().single().value() as Component))
            assertEquals(initial, row.children().last())
            assertEquals(authored, decorated.lore()!!.last())
            assertEquals(decorated, render(decorated))

            val updated = Component.text("Убийств: 1", NamedTextColor.YELLOW)
            decorated.editMeta {
                it.lore(listOf(updated, authored))
                it.persistentDataContainer.set(killsKey, PersistentDataType.STRING, "1")
            }
            assertEquals(updated, render(decorated).lore()!![1].children().last())
        }
    }

    @Test
    fun `old items group statistics once and keep native enchant strings through upgrade and removal`() {
        MockBukkitTestRuntime.open().use {
            val legacy = net.kyori.adventure.text.serializer.legacy.LegacyComponentSerializer.legacySection()
            val kills = NamespacedKey("advancedenchantments", "stattrak")
            val mobs = NamespacedKey("advancedenchantments", "mobtrak")
            val oldEnchant = "§fЛегкий III"
            val nativeEnchant = "§f Легкий III"
            val nextEnchant = "§f Легкий IV"
            val poison = "§f Отрава II"
            val authorLine = "§7Надпись мастера"
            val item = ItemStack(Material.NETHERITE_SWORD).apply {
                editMeta {
                    it.setLore(listOf(oldEnchant, "§3Мобов: §f12", authorLine, "§eУбийств: §60"))
                    it.persistentDataContainer.set(kills, PersistentDataType.STRING, "0")
                    it.persistentDataContainer.set(mobs, PersistentDataType.STRING, "12")
                }
            }
            fun render(input: ItemStack, enchants: List<String>, icons: Map<Int, String>, migrate: Boolean = false) =
                EquipmentEnchantmentPresentation.render(input, emptyList(), enchants.map(legacy::deserialize), true, null,
                    legacyDisplays = if (migrate) mapOf(nativeEnchant to oldEnchant) else emptyMap(), iconOverrides = icons)
            val heading = "Состояние предмета"

            val decorated = render(item, listOf(nativeEnchant), mapOf(0 to ""), migrate = true)
            assertEquals(1, decorated.itemMeta.getLore()!!.count { it == nativeEnchant })
            assertFalse(oldEnchant in decorated.itemMeta.getLore()!!)
            val enchantRow = decorated.lore()!!.single { plain.serialize(it) == " Легкий III" }
            val prefix = (enchantRow as? TranslatableComponent) ?: enchantRow.children().first() as TranslatableComponent
            assertEquals("ruscrafting.item_lore.enchantment_icon", prefix.key())
            assertEquals("", plain.serialize(prefix.arguments().first().value() as Component))
            assertEquals(listOf(heading, "Убийств: 0", "Мобов: 12", "Надпись мастера"),
                decorated.lore()!!.takeLast(4).map(plain::serialize))
            assertSame(decorated, render(decorated, listOf(nativeEnchant), mapOf(0 to ""), migrate = true))

            val changed = decorated.clone().apply {
                editMeta { meta ->
                    // AE copies legacy rows, changes one level, adds a spell, then appends its updated counter.
                    val body = meta.getLore()!!.filterNot { it == nativeEnchant || it.contains("Мобов: ") }
                    meta.setLore(listOf(poison, nextEnchant) + body + "§3Мобов: §f13")
                    meta.persistentDataContainer.set(mobs, PersistentDataType.STRING, "13")
                }
            }
            val updated = render(changed, listOf(nextEnchant, poison), mapOf(0 to "", 1 to ""))
            val text = updated.lore()!!.map(plain::serialize)
            assertEquals(1, text.count { it == heading })
            assertEquals(1, text.count { it == "Мобов: 13" })
            assertTrue(updated.itemMeta.getLore()!!.containsAll(listOf(nextEnchant, poison)))
            assertSame(updated, render(updated, listOf(nextEnchant, poison), mapOf(0 to "", 1 to "")))

            updated.editMeta { meta ->
                meta.setLore(meta.getLore()!!.filterNot { it.contains("Убийств:") || it.contains("Мобов:") })
                meta.persistentDataContainer.remove(kills)
                meta.persistentDataContainer.remove(mobs)
            }
            val cleaned = render(updated, listOf(poison), mapOf(0 to ""))
            assertFalse(heading in cleaned.lore()!!.map(plain::serialize))
            assertTrue(authorLine in cleaned.itemMeta.getLore()!!)
            assertFalse(nextEnchant in cleaned.itemMeta.getLore()!!)
            assertTrue(poison in cleaned.itemMeta.getLore()!!)
        }
    }

    @Test
    fun `native display icon migrates an existing AE row once and preserves its component and unrelated lore`() {
        MockBukkitTestRuntime.open().use { runtime ->
            runtime.createSimplePlugin("AdvancedEnchantments")
            Class.forName(AEAPI::class.java.name, true, AEAPI::class.java.classLoader)
            mockkStatic(AEAPI::class)
            try {
                every { AEAPI.getEnchantmentsOnItem(any()) } returns hashMapOf("lightweight" to 3)
                every { AEAPI.getEnchantLore("lightweight", 3) } returns listOf("§f §aЛегкий III", "§7Ускоряет атаку.")
                val original = Component.text("Легкий III", NamedTextColor.GREEN)
                    .append(Component.text(" [метка]", NamedTextColor.AQUA))
                    .hoverEvent(Component.text("Подсказка"))
                    .decoration(TextDecoration.ITALIC, false)
                val body = listOf(Component.text("Легкий III — цитата"), Component.empty(), Component.text("Мобов: 2540"))
                val authoredSameName = Component.text("Легкий III", NamedTextColor.GRAY)
                val item = ItemStack(Material.NETHERITE_SWORD).apply {
                    editMeta {
                        it.lore(listOf(authoredSameName, original, Component.text("Ускоряет атаку.", NamedTextColor.GRAY)) + body)
                        it.persistentDataContainer.set(aeKey, PersistentDataType.INTEGER, 3)
                    }
                }
                val output = EquipmentEnchantmentPresentation.ordinary(item)
                val expected = Component.text(" ", NamedTextColor.WHITE).append(original)
                    .decoration(TextDecoration.ITALIC, false)
                assertTrue(output.lore()!!.contains(expected))
                assertTrue(output.lore()!!.contains(authoredSameName))
                assertEquals(body, output.lore()!!.takeLast(body.size))
                assertEquals(1, output.lore()!!.count { plain.serialize(it) == "Ускоряет атаку." })
                assertEquals(3, output.itemMeta.persistentDataContainer.get(aeKey, PersistentDataType.INTEGER))
                assertEquals(output, EquipmentEnchantmentPresentation.ordinary(output))
                assertEquals(original, item.lore()!![1])
            } finally { unmockkStatic(AEAPI::class) }
        }
    }

    @Test
    fun `first refresh after native upgrade removes only the exact old AE name style and valid Roman level`() {
        MockBukkitTestRuntime.open().use { runtime ->
            runtime.createSimplePlugin("AdvancedEnchantments")
            Class.forName(AEAPI::class.java.name, true, AEAPI::class.java.classLoader)
            mockkStatic(AEAPI::class)
            try {
                every { AEAPI.getEnchantmentsOnItem(any()) } returns hashMapOf("lightweight" to 4)
                every { AEAPI.getEnchantLore("lightweight", 4) } returns listOf("§f §aЛегкий IV")
                val authored = listOf(
                    Component.text("Легкий III — история", NamedTextColor.GREEN),
                    Component.text("Легкий III", NamedTextColor.GRAY),
                    Component.text("Легкий IIV", NamedTextColor.GREEN),
                    Component.text("Легкий iii", NamedTextColor.GREEN),
                    Component.text("легкий III", NamedTextColor.GREEN),
                )
                val item = ItemStack(Material.NETHERITE_SWORD).apply {
                    editMeta {
                        it.lore(listOf(Component.text(" ", NamedTextColor.WHITE).append(Component.text("Легкий IV", NamedTextColor.GREEN)),
                            Component.text("Легкий III", NamedTextColor.GREEN)) + authored)
                        it.persistentDataContainer.set(aeKey, PersistentDataType.INTEGER, 4)
                    }
                }
                val output = EquipmentEnchantmentPresentation.ordinary(item)
                assertEquals(authored, output.lore()!!.takeLast(authored.size))
                assertEquals(1, output.lore()!!.count { plain.serialize(it) == " Легкий IV" })
                assertFalse(output.lore()!!.contains(Component.text("Легкий III", NamedTextColor.GREEN)))
                assertEquals(output, EquipmentEnchantmentPresentation.ordinary(output))
                assertEquals(4, output.itemMeta.persistentDataContainer.get(aeKey, PersistentDataType.INTEGER))
            } finally { unmockkStatic(AEAPI::class) }
        }
    }

    @Test
    fun `icon migration requires the current PDC display and does not reinterpret descriptions or default names`() {
        MockBukkitTestRuntime.open().use { runtime ->
            runtime.createSimplePlugin("AdvancedEnchantments")
            Class.forName(AEAPI::class.java.name, true, AEAPI::class.java.classLoader)
            mockkStatic(AEAPI::class)
            try {
                every { AEAPI.getEnchantmentsOnItem(any()) } returns hashMapOf("lightweight" to 3)
                every { AEAPI.getEnchantLore("lightweight", 3) } returns listOf("§aЛегкий III", "§f §7Справка II")
                val authored = Component.text("Справка II", NamedTextColor.GRAY)
                val item = ItemStack(Material.NETHERITE_SWORD).apply {
                    editMeta {
                        it.lore(listOf(Component.text("Легкий III", NamedTextColor.GREEN), authored))
                        it.persistentDataContainer.set(aeKey, PersistentDataType.INTEGER, 3)
                    }
                }
                val output = EquipmentEnchantmentPresentation.ordinary(item)
                assertEquals(1, output.lore()!!.count { plain.serialize(it) == "Легкий III" })
                assertTrue(output.lore()!!.contains(authored))
                assertTrue(output.lore()!!.any { plain.serialize(it) == " Справка II" })
                every { AEAPI.getEnchantmentsOnItem(any()) } returns hashMapOf()
                val removedBeforeRefresh = item.clone().apply { editMeta { it.persistentDataContainer.remove(aeKey) } }
                // With no PDC or previous ARC ownership an old row is indistinguishable from authored text.
                assertEquals(removedBeforeRefresh, EquipmentEnchantmentPresentation.ordinary(removedBeforeRefresh))
            } finally { unmockkStatic(AEAPI::class) }
        }
    }

    @Test
    fun `native AE metadata restores its current rows after EliteMobs rebuild without changing price or binding`() {
        MockBukkitTestRuntime.open().use { runtime ->
            val plugin = runtime.createSimplePlugin("AdvancedEnchantments")
            if (!plugin.isEnabled) runtime.server.pluginManager.enablePlugin(plugin)
            Class.forName(AEAPI::class.java.name, true, AEAPI::class.java.classLoader)
            mockkStatic(AEAPI::class)
            try {
                every { AEAPI.getEnchantmentsOnItem(any()) } answers {
                    hashMapOf("lightweight" to firstArg<ItemStack>().itemMeta.persistentDataContainer.get(aeKey, PersistentDataType.INTEGER)!!)
                }
                every { AEAPI.getEnchantLore("lightweight", 3) } returns listOf("§aЛёгкий III")
                val owner = NamespacedKey("elitemobs", "soulbind")
                val price = NamespacedKey("elitemobs", "itemvalue")
                val item = ItemStack(Material.TRIDENT).apply {
                    editMeta {
                        it.lore(listOf("Уровень: 15", "", "Описание", "", "", "Эффекты", "Слабость 2", "").map(Component::text))
                        it.persistentDataContainer.set(aeKey, PersistentDataType.INTEGER, 3)
                        it.persistentDataContainer.set(owner, PersistentDataType.STRING, "owner")
                        it.persistentDataContainer.set(price, PersistentDataType.DOUBLE, 206.4)
                        it.tooltipStyle = NamespacedKey("lzblocks", "tooltip/rare")
                        it.addItemFlags(ItemFlag.HIDE_ATTRIBUTES, ItemFlag.HIDE_ENCHANTS)
                    }
                }
                val output = EquipmentEnchantmentPresentation.advanced(item, "Эффекты")
                assertEquals(listOf("Уровень: 15", "", "Описание", "", "", "Дополнительные чары", "Лёгкий III", "", "Эффекты", "Слабость 2", ""),
                    output.lore()!!.map(plain::serialize))
                assertEquals(output, EquipmentEnchantmentPresentation.advanced(output, "Эффекты"))
                assertEquals(item.itemMeta.itemFlags, output.itemMeta.itemFlags)
                assertEquals(NamespacedKey("lzblocks", "tooltip/rare"), output.itemMeta.tooltipStyle)
                assertEquals("owner", output.itemMeta.persistentDataContainer.get(owner, PersistentDataType.STRING))
                assertEquals(206.4, output.itemMeta.persistentDataContainer.get(price, PersistentDataType.DOUBLE))
                assertEquals(3, output.itemMeta.persistentDataContainer.get(aeKey, PersistentDataType.INTEGER))
                assertFalse(item.lore()!!.any { plain.serialize(it) == "Лёгкий III" })
            } finally { unmockkStatic(AEAPI::class) }
        }
    }

    @Test
    fun `does not restyle stackable items or foreign hidden equipment or fabricate absent AE enchants`() {
        MockBukkitTestRuntime.open().use {
            val stacked = ItemStack(Material.DIAMOND, 2).apply { addUnsafeEnchantment(Enchantment.MENDING, 1) }
            val hidden = ItemStack(Material.DIAMOND_SWORD).apply {
                addUnsafeEnchantment(Enchantment.SHARPNESS, 5)
                editMeta { it.addItemFlags(ItemFlag.HIDE_ENCHANTS) }
            }
            val nativeElite = ItemStack(Material.TRIDENT).apply { editMeta { it.lore(listOf(Component.text("Эффекты"))) } }
            assertSame(stacked, EquipmentEnchantmentPresentation.ordinary(stacked))
            assertSame(hidden, EquipmentEnchantmentPresentation.ordinary(hidden))
            assertSame(nativeElite, EquipmentEnchantmentPresentation.advanced(nativeElite, "Эффекты"))
            nativeElite.editMeta { it.persistentDataContainer.set(aeKey, PersistentDataType.INTEGER, 3) }
            assertSame(nativeElite, EquipmentEnchantmentPresentation.advanced(nativeElite, "Эффекты"))
        }
    }
}
