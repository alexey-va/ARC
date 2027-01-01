package ru.arc.eliteloot

import com.magmaguy.elitemobs.api.EliteMobDeathEvent
import com.magmaguy.elitemobs.api.utils.EliteItemManager
import com.magmaguy.elitemobs.config.ItemSettingsConfig
import com.magmaguy.elitemobs.items.customloottable.SharedLootTable
import com.magmaguy.elitemobs.mobconstructor.EliteEntity
import com.magmaguy.elitemobs.parties.Party
import com.magmaguy.elitemobs.parties.PartyManager
import com.magmaguy.elitemobs.skills.SkillType
import com.magmaguy.elitemobs.skills.WeaponIdentityResolver
import io.kotest.core.spec.style.FreeSpec
import io.kotest.matchers.shouldBe
import io.mockk.every
import io.mockk.confirmVerified
import io.mockk.mockk
import io.mockk.mockkObject
import io.mockk.mockkStatic
import io.mockk.unmockkObject
import io.mockk.unmockkStatic
import io.mockk.verify
import net.kyori.adventure.text.Component
import net.kyori.adventure.text.format.TextDecoration
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer
import io.papermc.paper.datacomponent.DataComponentTypes
import org.bukkit.Material
import org.bukkit.NamespacedKey
import org.bukkit.entity.Item
import org.bukkit.entity.Player
import org.bukkit.event.EventHandler
import org.bukkit.event.EventPriority
import org.bukkit.event.entity.ItemSpawnEvent
import org.bukkit.inventory.ItemStack
import org.bukkit.inventory.meta.Damageable
import org.bukkit.persistence.PersistentDataType
import ru.arc.dungeons.ElitePickupListener
import ru.arc.paper.testing.MockBukkitTestRuntime
import ru.arc.dungeons.ArcDungeonsPlugin
import ru.arc.dungeons.DungeonsServiceProvider
import ru.arc.paper.testing.failOnUnsupportedMockBukkitOperation
import ru.arc.staffspells.StaffEliteItems
import ru.arc.staffspells.StaffSpell
import ru.arc.staffspells.StaffSpellConfig
import ru.arc.staffspells.StaffSpellsModule
import ru.arc.staffspells.StaffTestConfig
import ru.arc.testing.ArcDungeonItemsFixture
import java.util.UUID

class BladeLootTest : FreeSpec({
    "native loot presentation does not subscribe to stored inventory updates" {
        ElitePickupListener::class.java.declaredMethods
            .filter { it.isAnnotationPresent(EventHandler::class.java) }
            .map { it.parameterTypes.single().simpleName }
            .filter { it in setOf("InventoryOpenEvent", "InventoryCloseEvent", "PlayerJoinEvent",
                "PlayerItemHeldEvent", "PlayerInventorySlotChangeEvent", "EntityPickupItemEvent") } shouldBe emptyList()
    }

    "each tier has one exclusive draw and gives exactly the same weight to each blade" {
        val expected = mapOf(-1 to 0, 0 to 0, 19 to 0, 20 to 10, 39 to 10, 40 to 15, 59 to 15,
            60 to 20, 79 to 20, 80 to 25, 99 to 25, 100 to 30, 200 to 30)
        for ((level, chance) in expected) {
            val outcomes = (0 until 100).mapNotNull { rolledBladeStyle(level, it) }
            outcomes.size shouldBe chance
            BladeStyle.entries.forEach { style -> outcomes.count { it == style } shouldBe chance / 5 }
        }
    }

    "the listener brackets both native loot handlers and skips cancelled spawns" {
        fun handler(name: String, type: Class<*>) = ElitePickupListener::class.java
            .getDeclaredMethod(name, type).getAnnotation(EventHandler::class.java)
        handler("beginNativeLoot", EliteMobDeathEvent::class.java).priority shouldBe EventPriority.LOWEST
        handler("finishNativeLoot", EliteMobDeathEvent::class.java).priority shouldBe EventPriority.MONITOR
        val spawn = handler("prepareLootSpawn", ItemSpawnEvent::class.java)
        spawn.priority shouldBe EventPriority.HIGHEST
        spawn.ignoreCancelled shouldBe true
    }

    "manual throws, old rewards, case swords, other sources and unrelated weapons never roll" {
        withBladeItems { player, other ->
            var rolls = 0
            val loot = BladeLoot { rolls++; 0 }
            val death = bladeDeath(player)
            val old = bladeSword(player)
            loot.spawned(bladeDrop(player, old)) shouldBe null
            loot.begin(death)
            loot.spawned(bladeDrop(player, old, thrower = player.uniqueId)) shouldBe null
            loot.spawned(bladeDrop(player, old, manual = true)) shouldBe null
            loot.spawned(bladeDrop(player, bladeSword(other)))
            loot.spawned(bladeDrop(player, bladeSword(player, "Магазин")))
            loot.spawned(bladeDrop(player, bladeSword(player, "От другого моба")))
            val case = bladeSword(player)
            case.editMeta { it.persistentDataContainer.set(lostLootCaseKey, PersistentDataType.BYTE, 1) }
            loot.spawned(bladeDrop(player, case)) shouldBe null
            every { EliteItemManager.isEliteMobsItem(any()) } returns false
            loot.spawned(bladeDrop(player, old))
            every { EliteItemManager.isEliteMobsItem(any()) } returns true
            every { WeaponIdentityResolver.progressionSkill(any()) } returns SkillType.STAVES
            loot.spawned(bladeDrop(player, old))
            every { WeaponIdentityResolver.progressionSkill(any()) } returns SkillType.SWORDS
            every { EliteItemManager.getRoundedItemLevel(any()) } returns 19
            loot.spawned(bladeDrop(player, old))
            loot.finish(death)
            every { EliteItemManager.getRoundedItemLevel(any()) } returns 100
            loot.spawned(bladeDrop(player, old))
            rolls shouldBe 0
            old.persistentDataContainer.has(bladeStyleKey) shouldBe false
            bladeStyle(prepareEliteDrop(old, processor = null)) shouldBe null
            bladeSerial(old) shouldBe null
        }
    }

    "nested deaths isolate their sources, record a miss and never reroll a moved or upgraded sword" {
        withBladeItems { player, _ ->
            var rolls = 0
            val loot = BladeLoot(partyTables = null) { if (rolls++ == 0) 10 else 0 }
            val outer = bladeDeath(player)
            val inner = bladeDeath(player, "Паук")
            val missed = bladeSword(player, "От Паук")
            val sword = bladeSword(player)
            loot.begin(outer)
            loot.begin(inner)
            loot.spawned(bladeDrop(player, sword))
            bladeStyle(sword) shouldBe null
            loot.spawned(bladeDrop(player, missed))
            missed.persistentDataContainer.get(bladeStyleKey, PersistentDataType.STRING) shouldBe "none"
            bladeSerial(missed) shouldBe null
            every { EliteItemManager.getRoundedItemLevel(any()) } returns 100
            loot.spawned(bladeDrop(player, missed.clone()))
            loot.finish(inner)
            loot.spawned(bladeDrop(player, sword))
            val serial = requireNotNull(bladeSerial(sword))
            UUID.fromString(serial).toString() shouldBe serial
            bladeStyle(sword) shouldBe BladeStyle.RIFT
            val upgraded = sword.clone()
            upgraded.editMeta { (it as Damageable).damage = 12 }
            loot.spawned(bladeDrop(player, upgraded))
            bladeSerial(upgraded) shouldBe serial
            val second = requireNotNull(loot.spawned(bladeDrop(player, bladeSword(player))))
            bladeStyle(second) shouldBe BladeStyle.RIFT
            (bladeSerial(second) != serial) shouldBe true
            loot.finish(outer)
            rolls shouldBe 3
        }
    }

    "a new AE result keeps blade identity and renders only a copy of native gear" {
        withBladeItems { player, _ ->
            val plugin = mockk<ArcDungeonsPlugin>()
            every { plugin.isEnabled } returns true
            every { plugin.emHook } returns mockk()
            every { plugin.server.pluginManager.isPluginEnabled("EliteMobs") } returns true
            val provider = DungeonsServiceProvider(plugin)
            val result = bladeSword(player)
            markBladeStyle(result, BladeStyle.WOLF)
            val before = result.clone()
            val prepared = provider.presentEliteEnchantmentResult(result)
            result shouldBe before
            bladeSerial(prepared) shouldBe bladeSerial(before)
            plainBladeLore(prepared).count { it == BladeStyle.WOLF.title } shouldBe 1

            val plain = ItemStack(Material.DIAMOND_SWORD)
            every { EliteItemManager.isEliteMobsItem(plain) } returns false
            (provider.presentEliteEnchantmentResult(plain) === plain) shouldBe true
            every { plugin.isEnabled } returns false
            (provider.presentEliteEnchantmentResult(result) === result) shouldBe true
        }
    }

    "a broken item presentation does not interrupt later rolls in the same vote" {
        withBladeItems { player, _ ->
            val event = bladeDeath(player)
            val bad = ItemStack(Material.STONE)
            val before = bad.clone()
            val winner = bladeSword(null)
            val entries = mutableListOf<ItemStack>()
            val table = mockk<SharedLootTable>()
            every { table.getLoot() } answers { entries.toList() }
            every { EliteItemManager.isEliteMobsItem(bad) } throws IllegalStateException("bad presentation")
            val tables = SharedLootTable.getSharedLootTables()
            tables[event.eliteEntity] = table
            try {
                val loot = BladeLoot(partyTables = null) { 3 }
                loot.begin(event)
                entries.addAll(listOf(bad, winner))
                loot.finish(event)
                bad shouldBe before
                bladeStyle(winner) shouldBe BladeStyle.WOLF
                plainBladeLore(winner).count { it == BladeStyle.WOLF.title } shouldBe 1
            } finally {
                tables.remove(event.eliteEntity)
            }
        }
    }

    "a charged staff in a fresh vote retains its native identity and use component" {
        withBladeItems(staffProviders = true) { player, _ ->
            val event = bladeDeath(player)
            val item = ItemStack(Material.WOODEN_SPEAR)
            val model = NamespacedKey("freeminecraftmodels", "fmm_item_id")
            item.editMeta {
                it.persistentDataContainer.set(model, PersistentDataType.STRING, "fmm_default_arcane_staff")
                it.persistentDataContainer.set(StaffEliteItems.itemKey, PersistentDataType.STRING, StaffSpell.EMBER.id)
            }
            val entries = mutableListOf<ItemStack>()
            val table = mockk<SharedLootTable>()
            every { table.getLoot() } answers { entries.toList() }
            every { WeaponIdentityResolver.progressionSkill(any()) } returns SkillType.STAVES
            val tables = SharedLootTable.getSharedLootTables()
            tables[event.eliteEntity] = table
            val config = StaffSpellConfig(StaffTestConfig())
            mockkObject(StaffSpellsModule)
            try {
                every { StaffSpellsModule.itemConfig() } returns config
                val loot = BladeLoot(partyTables = null) { error("No blade roll for staff") }
                loot.begin(event)
                entries.add(item)
                loot.finish(event)
                (entries.single() === item) shouldBe true
                item.persistentDataContainer.get(model, PersistentDataType.STRING) shouldBe "fmm_default_arcane_staff"
                StaffSpell.from(item) shouldBe StaffSpell.EMBER
                item.getData(DataComponentTypes.CONSUMABLE)?.consumeSeconds() shouldBe 3600f
                (item.getData(DataComponentTypes.TOOLTIP_STYLE) != null) shouldBe true
            } finally {
                unmockkObject(StaffSpellsModule)
                tables.remove(event.eliteEntity)
            }
        }
    }

    "only newly appended dungeon vote entries roll before a winner is bound" {
        withBladeItems { player, _ ->
            val event = bladeDeath(player)
            val previous = bladeSword(null)
            val winner = bladeSword(null)
            val entries = mutableListOf(previous)
            val table = mockk<SharedLootTable>()
            every { table.getLoot() } answers { entries.toList() }
            val tables = SharedLootTable.getSharedLootTables()
            tables[event.eliteEntity] = table
            try {
                var rolls = 0
                val loot = BladeLoot(partyTables = null) { rolls++; 3 }
                loot.begin(event)
                entries.add(winner)
                entries.add(bladeSword(null, "Магазин"))
                loot.finish(event)
                loot.begin(event)
                loot.finish(event)
                rolls shouldBe 1
                bladeStyle(previous) shouldBe null
                bladeStyle(winner) shouldBe BladeStyle.WOLF
                plainBladeLore(winner).count { it == BladeStyle.WOLF.title } shouldBe 1
                val serial = requireNotNull(bladeSerial(winner))
                winner.editMeta {
                    it.persistentDataContainer.set(lostLootSoulbindKey, PersistentDataType.STRING, player.uniqueId.toString())
                    it.lore(listOf(Component.text("Новая строка EliteMobs")))
                }
                renderBladeLore(winner)
                bladeSerial(winner) shouldBe serial
                plainBladeLore(winner).first() shouldBe "Новая строка EliteMobs"
                plainBladeLore(winner).count { it == BladeStyle.WOLF.title } shouldBe 1
            } finally {
                tables.remove(event.eliteEntity)
            }
        }
    }

    "ordinary party votes touch only new stacks once, without scanning other groups or issuing a second item" {
        withBladeItems { player, teammate ->
            (BladePartyLoot.tables != null) shouldBe true
            val event = bladeDeath(player)
            every { event.eliteEntity.damagers } returns mapOf(player to 12.0, teammate to 8.0)
            val party = mockk<Party>()
            val partyId = UUID.randomUUID()
            every { party.id } returns partyId
            val previous = bladeSword(null)
            val incoming = previous.clone() // Same mob, tier and metadata. Only this object is new.
            val entries = mutableListOf(previous)
            val vote = mockk<SharedLootTable>()
            every { vote.getLoot() } answers { entries.toList() }
            val lookups = mutableListOf<UUID>()
            val tables = object : AbstractMap<UUID, SharedLootTable>() {
                override val entries: Set<Map.Entry<UUID, SharedLootTable>>
                    get() = error("The party registry must never be enumerated")
                override fun get(key: UUID): SharedLootTable {
                    lookups += key
                    key shouldBe partyId
                    return vote
                }
            }
            mockkStatic(PartyManager::class)
            try {
                every { PartyManager.getParty(player.uniqueId) } returns party
                every { PartyManager.getParty(teammate.uniqueId) } returns party
                var rolls = 0
                val loot = BladeLoot(tables) { rolls++; 1 }
                loot.begin(event)
                entries.add(incoming)
                loot.finish(event)
                lookups shouldBe listOf(partyId, partyId)
                verify(exactly = 2) { vote.getLoot() }
                confirmVerified(vote)
                entries.size shouldBe 2
                (entries.last() === incoming) shouldBe true
                bladeStyle(previous) shouldBe null
                bladeStyle(incoming) shouldBe BladeStyle.PHOENIX
                val serial = requireNotNull(bladeSerial(incoming))
                player.inventory.contents.filterNotNull().none { bladeSerial(it) == serial } shouldBe true
                // Native distribution binds this same stack and owns the only inventory insertion.
                incoming.editMeta {
                    it.persistentDataContainer.set(lostLootSoulbindKey, PersistentDataType.STRING, player.uniqueId.toString())
                }
                player.inventory.addItem(incoming).isEmpty() shouldBe true
                val received = player.inventory.contents.filterNotNull().single { bladeSerial(it) == serial }
                repeat(2) { presentEliteItem(received, teammate) }
                plainBladeLore(received).count { it == BladeStyle.PHOENIX.title } shouldBe 1
                bladeSerial(received) shouldBe serial
                rolls shouldBe 1
            } finally {
                unmockkStatic(PartyManager::class)
            }
        }
    }

    "viewing foreign non-string blade markers keeps both values untouched" {
        withBladeItems { player, _ ->
            val item = bladeSword(player)
            item.editMeta { meta ->
                meta.persistentDataContainer.set(bladeStyleKey, PersistentDataType.INTEGER, 7)
                meta.persistentDataContainer.set(bladeSerialKey, PersistentDataType.BYTE, 1)
            }
            bladeStyle(item) shouldBe null
            bladeSerial(item) shouldBe null
            item.persistentDataContainer.get(bladeStyleKey, PersistentDataType.INTEGER) shouldBe 7
            item.persistentDataContainer.get(bladeSerialKey, PersistentDataType.BYTE) shouldBe 1.toByte()
        }
    }

    "spawn and inventory presentation keep the serial and exactly one non-italic combat block" {
        withBladeItems { player, viewer ->
            val loot = BladeLoot { 2 }
            val death = bladeDeath(player)
            loot.begin(death)
            val sword = requireNotNull(loot.spawned(bladeDrop(player, bladeSword(player))))
            loot.finish(death)
            val serial = requireNotNull(bladeSerial(sword))
            val prepared = prepareEliteDrop(sword, processor = null)
            repeat(2) { presentEliteItem(prepared, viewer) }
            bladeStyle(prepared) shouldBe BladeStyle.LOTUS
            bladeSerial(prepared) shouldBe serial
            prepared.persistentDataContainer.get(lostLootSoulbindKey, PersistentDataType.STRING) shouldBe player.uniqueId.toString()
            (prepared.itemMeta as Damageable).damage shouldBe 7
            plainBladeLore(prepared) shouldBe listOf("Острота", "", "Ледяной лотос",
                "Q Замедляет до 4 врагов · откат 12 с", "F Парирование 0,35 с · откат 8 с",
                "ЛКМ Ответ нападавшему за 2 с · +45%", "",
                "3-й удар по элите +12% · затем приём +35%", "Заряд от 90% · пауза до 3 с")
            val old = listOf("Острота", "", "Ледяной лотос", "Каждый 3-й удар по элите +12% урона",
                "Заряд от 90%, пауза до 3 с")
            for (legacyRows in listOf(
                old + "Бей одним мечом. Цель можно менять.",
                old + listOf("Q  Абсолютный ноль · 12 с", "3 попадания  Пробуждают следующий Q",
                    "F  Парирование · 0,35 с · откат 8 с", "ЛКМ  Ответ обидчику за 2 с · +45%"),
            )) {
                val legacy = prepared.clone()
                legacy.editMeta { meta -> meta.lore(legacyRows.map { Component.text(it) }) }
                repeat(2) { renderBladeLore(legacy) }
                plainBladeLore(legacy) shouldBe plainBladeLore(prepared)
            }
            prepared.itemMeta.lore()!!.all { it.decoration(TextDecoration.ITALIC) == TextDecoration.State.FALSE } shouldBe true
            val nativeCopy = prepared.clone()
            renderBladeLore(nativeCopy, removeOnly = true)
            plainBladeLore(nativeCopy) shouldBe listOf("Острота")
            bladeSerial(nativeCopy) shouldBe serial
        }
    }
})

private fun plainBladeLore(item: ItemStack) =
    item.itemMeta.lore().orEmpty().map(PlainTextComponentSerializer.plainText()::serialize)

private fun bladeDeath(player: Player, mob: String = "Волк"): EliteMobDeathEvent {
    val elite = mockk<EliteEntity>()
    every { elite.unsyncedLivingEntity } returns player
    every { elite.name } returns mob
    every { elite.isTriggeredAntiExploit } returns false
    every { elite.level } returns 26
    every { elite.damagers } returns mapOf(player to 1.0)
    return EliteMobDeathEvent(elite)
}

private fun bladeSword(owner: Player?, source: String = "От Волк") = ItemStack(Material.DIAMOND_SWORD).apply {
    editMeta {
        it.persistentDataContainer.set(lostLootSourceKey, PersistentDataType.STRING, source)
        if (owner != null) it.persistentDataContainer.set(lostLootSoulbindKey, PersistentDataType.STRING, owner.uniqueId.toString())
        it.lore(listOf(Component.text("Острота")))
        (it as Damageable).damage = 7
    }
}

private fun bladeDrop(player: Player, stack: ItemStack, thrower: UUID? = null, manual: Boolean = false): Item {
    // Paper exposes Item.thrower, while this MockBukkit release throws from that getter.
    val entity = mockk<Item>()
    val data = ItemStack(Material.STONE).itemMeta.persistentDataContainer
    if (manual) data.set(lostLootManualKey, PersistentDataType.BYTE, 1)
    every { entity.itemStack } returns stack
    every { entity.world } returns player.world
    every { entity.thrower } returns thrower
    every { entity.persistentDataContainer } returns data
    return entity
}

private fun withBladeItems(staffProviders: Boolean = false, test: (Player, Player) -> Unit) = failOnUnsupportedMockBukkitOperation {
    MockBukkitTestRuntime.open().use { runtime ->
        if (staffProviders) {
            runtime.createSimplePlugin("EliteMobs")
            runtime.createSimplePlugin("FreeMinecraftModels")
        }
        val items = ArcDungeonItemsFixture(runtime)
        Class.forName(WeaponIdentityResolver::class.java.name)
        mockkStatic(EliteItemManager::class, ItemSettingsConfig::class, WeaponIdentityResolver::class)
        try {
            every { ItemSettingsConfig.getMobItemSource() } returns "От \$mob"
            every { ItemSettingsConfig.getWeaponEntry() } returns ""
            every { ItemSettingsConfig.getLoreStructure() } returns emptyList()
            every { EliteItemManager.isEliteMobsItem(any()) } returns true
            every { EliteItemManager.getRoundedItemLevel(any()) } returns 20
            every { WeaponIdentityResolver.progressionSkill(any()) } returns SkillType.SWORDS
            every { WeaponIdentityResolver.isMagicWeapon(any()) } returns false
            every { WeaponIdentityResolver.progressionSkillIncludingArmor(any()) } returns null
            test(runtime.addPlayer("BladeOwner"), runtime.addPlayer("BladeViewer"))
        } finally {
            unmockkStatic(EliteItemManager::class, ItemSettingsConfig::class, WeaponIdentityResolver::class)
            items.close()
        }
    }
}
