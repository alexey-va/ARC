package ru.arc.hooks.elitemobs

import com.magmaguy.elitemobs.config.ClassLootSettingsConfig
import com.magmaguy.elitemobs.config.ItemSettingsConfig
import com.magmaguy.elitemobs.config.contentpackages.ContentPackagesConfig
import com.magmaguy.elitemobs.config.contentpackages.ContentPackagesConfigFields
import com.magmaguy.elitemobs.config.custombosses.CustomBossesConfig
import com.magmaguy.elitemobs.config.custombosses.CustomBossesConfigFields
import com.magmaguy.elitemobs.config.customitems.CustomItemsConfigFields
import com.magmaguy.elitemobs.items.customitems.CustomItem
import com.magmaguy.elitemobs.items.customloottable.CommandLootTable
import com.magmaguy.elitemobs.items.customloottable.CustomLootEntry
import com.magmaguy.elitemobs.items.customloottable.CustomLootTable
import com.magmaguy.elitemobs.items.customloottable.EliteCustomLootEntry
import com.magmaguy.elitemobs.items.customloottable.VanillaCustomLootEntry
import com.magmaguy.elitemobs.mobconstructor.BossType
import io.kotest.core.spec.style.FreeSpec
import io.kotest.matchers.collections.shouldContain
import io.kotest.matchers.collections.shouldContainExactlyInAnyOrder
import io.kotest.matchers.collections.shouldNotContain
import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldContain
import io.kotest.matchers.string.shouldNotContain
import io.mockk.every
import io.mockk.mockk
import io.mockk.mockkStatic
import io.mockk.unmockkStatic
import io.mockk.verify
import org.bukkit.Material
import java.io.File

class DungeonBestiaryCatalogIntegrationTest : FreeSpec({
    "a cold discovery reads each boss path and spawn list once across dungeon packages" {
        mockkStatic(ContentPackagesConfig::class, CustomBossesConfig::class)
        NativeDungeonBestiaryCatalog.invalidate()
        try {
            val folder = contentFields("by_folder.yml", "  TaRgEt  ")
            val regular = contentFields("by_world.yml", "other")
            val wormhole = contentFields("by_wormhole.yml", "other")
            val outside = contentFields("outside.yml", "outer")
            every { regular.worldName } returns "shared_world"
            every { wormhole.wormholeWorldName } returns "SHARED_WORLD"
            every { outside.worldName } returns " shared_world "
            val boss = bossFields("keeper.yml", "outer/custombosses/target/nested", "Keeper",
                spawnLocations = listOf(" Shared_World ,1,64,1", "shared_world,2,64,2"))
            val orphan = bossFields("orphan.yml", "target", "Unused", bossType = BossType.REINFORCEMENT)
            every { ContentPackagesConfig.getDungeonPackages() } returns
                listOf(folder, regular, outside).associateBy { it.filename }
            every { ContentPackagesConfig.getEnchantedChallengeDungeonPackages() } returns
                mapOf(wormhole.filename to wormhole)
            every { CustomBossesConfig.getCustomBosses() } returns hashMapOf(boss.filename to boss, orphan.filename to orphan)
            every { CustomBossesConfig.getCustomBoss(boss.filename) } returns boss

            NativeDungeonBestiaryCatalog.discoveryId(boss.filename) shouldBe boss.filename
            for (content in listOf(folder, regular, wormhole)) {
                NativeDungeonBestiaryCatalog.entries(content.filename, refresh = false).map { it.id } shouldBe listOf(boss.filename)
            }
            NativeDungeonBestiaryCatalog.entries(outside.filename, refresh = false) shouldBe emptyList()
            NativeDungeonBestiaryCatalog.contains(orphan.filename) shouldBe false
            NativeDungeonBestiaryCatalog.discoveryId(boss.filename) shouldBe boss.filename
            verify(exactly = 1) { boss.file }
            verify(exactly = 1) { boss.spawnLocations }
        } finally {
            NativeDungeonBestiaryCatalog.invalidate()
            unmockkStatic(ContentPackagesConfig::class, CustomBossesConfig::class)
        }
    }

    "loaded registries build a dungeon roster from folder ownership, phases, and summons" {
        mockkStatic(ContentPackagesConfig::class, CustomBossesConfig::class, ItemSettingsConfig::class)
        NativeDungeonBestiaryCatalog.invalidate()
        try {
            val content = contentFields("crypt_dungeon.yml", "crypt")
            val dungeons = hashMapOf("crypt_dungeon.yml" to content)
            val challenges = hashMapOf<String, ContentPackagesConfigFields>()
            val bosses = hashMapOf<String, CustomBossesConfigFields>()
            val keeper = bossFields(
                filename = "crypt_keeper.yml",
                folder = "crypt",
                name = "Crypt Keeper",
                bossType = BossType.BOSS,
                phases = listOf("crypt_keeper_p2.yml:0.5"),
                powers = listOf(mapOf(
                    "summonType" to "ONCE",
                    "filename" to "crypt_summon.yml",
                )),
                loot = lootTable(
                    commandEntry(.25),
                    vanillaEntry(.9, amount = 3),
                ),
            )
            val phaseTwo = bossFields(
                filename = "crypt_keeper_p2.yml",
                folder = "crypt",
                name = "Crypt Keeper Phase Two",
                bossType = BossType.BOSS,
                loot = lootTable(commandEntry(.5)),
            )
            val summon = bossFields(
                filename = "crypt_summon.yml",
                folder = "reinforcements",
                name = "Cryptling",
                bossType = BossType.REINFORCEMENT,
                reinforcement = true,
            )
            val unrelated = bossFields(
                filename = "unrelated.yml",
                folder = "other_dungeon",
                name = "Other Dungeon Mob",
                spawnLocations = listOf("other_world,1,64,1"),
            )
            bosses[keeper.filename] = keeper
            bosses[phaseTwo.filename] = phaseTwo
            bosses[summon.filename] = summon
            bosses[unrelated.filename] = unrelated

            every { ContentPackagesConfig.getDungeonPackages() } returns dungeons
            every { ContentPackagesConfig.getEnchantedChallengeDungeonPackages() } returns challenges
            every { CustomBossesConfig.getCustomBosses() } returns bosses
            every { CustomBossesConfig.getCustomBoss(any()) } answers { checkNotNull(bosses[firstArg<String>()]) }
            every { ItemSettingsConfig.isPutLootDirectlyIntoPlayerInventory() } returns true

            val withExtension = NativeDungeonBestiaryCatalog.entries("crypt_dungeon.yml")
            val withoutExtension = NativeDungeonBestiaryCatalog.entries("crypt_dungeon")
            withExtension.map { it.id } shouldContainExactlyInAnyOrder withoutExtension.map { it.id }
            withExtension.map { it.id }.toSet() shouldBe setOf("crypt_keeper.yml", "crypt_summon.yml")
            withExtension.map { it.id } shouldNotContain "crypt_keeper_p2.yml"
            withExtension.map { it.id } shouldNotContain "unrelated.yml"
            NativeDungeonBestiaryCatalog.contains("unrelated.yml") shouldBe false
            NativeDungeonBestiaryCatalog.discoveryId("crypt_keeper_p2.yml") shouldBe "crypt_keeper.yml"

            val keeperEntry = withExtension.single { it.id == "crypt_keeper.yml" }
            keeperEntry.name shouldBe "Crypt Keeper"
            keeperEntry.abilities.map { it.name } shouldContain "Призыв: Cryptling"
            keeperEntry.loot.single { it.name == "Фаза: Crypt Keeper — Серверная награда" }.description shouldContain "18,75%"
            keeperEntry.loot.single { it.name == "Фаза: Crypt Keeper — Печенье" }.description shouldContain "89,91%"
            keeperEntry.loot.map { it.name } shouldContain "Фаза: Crypt Keeper — Серверная награда"
            keeperEntry.loot.map { it.name } shouldContain "Фаза: Crypt Keeper Phase Two — Серверная награда"

            // Replacing one boss in the existing native map keeps its size and identity unchanged.
            // Reading the same cached package again must still use the replacement's current fields.
            bosses[keeper.filename] = bossFields(
                filename = keeper.filename,
                folder = "crypt",
                name = "Renamed Crypt Keeper",
                bossType = BossType.BOSS,
                phases = listOf("crypt_keeper_p2.yml:0.5"),
                powers = listOf(mapOf("summonType" to "ONCE", "filename" to "crypt_summon.yml")),
            )
            NativeDungeonBestiaryCatalog.entries("crypt_dungeon").single { it.id == "crypt_keeper.yml" }.name shouldBe
                "Renamed Crypt Keeper"
        } finally {
            NativeDungeonBestiaryCatalog.invalidate()
            unmockkStatic(ContentPackagesConfig::class, CustomBossesConfig::class, ItemSettingsConfig::class)
        }
    }

    "class equipment is represented by one truthful pool fact, not per-item 100 percent rows" {
        mockkStatic(ContentPackagesConfig::class, CustomBossesConfig::class, ItemSettingsConfig::class, ClassLootSettingsConfig::class, CustomItem::class)
        NativeDungeonBestiaryCatalog.invalidate()
        try {
            val content = contentFields("class_loot_dungeon.yml", "class_loot")
            val dungeons = hashMapOf("class_loot_dungeon.yml" to content)
            val challenges = hashMapOf<String, ContentPackagesConfigFields>()
            val helmet = classItem("Железный шлем", Material.IRON_HELMET)
            val chestplate = classItem("Железный нагрудник", Material.IRON_CHESTPLATE)
            every { CustomItem.getCustomItem("class_helmet.yml") } returns helmet
            every { CustomItem.getCustomItem("class_chestplate.yml") } returns chestplate
            val boss = bossFields(
                filename = "class_loot_boss.yml",
                folder = "class_loot",
                name = "Armored Keeper",
                bossType = BossType.BOSS,
                level = 42,
                classLoot = true,
                loot = lootTable(classLootEntry("class_helmet.yml"), classLootEntry("class_chestplate.yml")),
            )
            val bosses = hashMapOf<String, CustomBossesConfigFields>(boss.filename to boss)

            every { ContentPackagesConfig.getDungeonPackages() } returns dungeons
            every { ContentPackagesConfig.getEnchantedChallengeDungeonPackages() } returns challenges
            every { CustomBossesConfig.getCustomBosses() } returns bosses
            every { CustomBossesConfig.getCustomBoss(any()) } answers { checkNotNull(bosses[firstArg<String>()]) }
            every { ClassLootSettingsConfig.enabled() } returns true
            every { ClassLootSettingsConfig.dropChance(ClassLootSettingsConfig.Rank.BOSS) } returns .05

            val mob = NativeDungeonBestiaryCatalog.entries("class_loot_dungeon").single()
            mob.level shouldBe "42"
            mob.loot.map { it.name } shouldBe listOf("Классовая экипировка")
            mob.loot.single().description shouldContain "До 5%"
            mob.loot.single().description shouldContain "10%"
            mob.loot.single().description shouldContain "Железный шлем"
            mob.loot.single().description shouldContain "Железный нагрудник"
            mob.loot.single().description shouldNotContain "запис"
            mob.loot.single().description shouldNotContain "100%"
        } finally {
            NativeDungeonBestiaryCatalog.invalidate()
            unmockkStatic(ContentPackagesConfig::class, CustomBossesConfig::class, ItemSettingsConfig::class, ClassLootSettingsConfig::class, CustomItem::class)
        }
    }
})

private fun contentFields(filename: String, folder: String): ContentPackagesConfigFields =
    mockk<ContentPackagesConfigFields>().also { content ->
        every { content.filename } returns filename
        every { content.contentType } returns ContentPackagesConfigFields.ContentType.DYNAMIC_DUNGEON
        every { content.dungeonConfigFolderName } returns folder
        every { content.worldName } returns "crypt_world"
        every { content.wormholeWorldName } returns ""
    }

private fun bossFields(
    filename: String,
    folder: String,
    name: String,
    bossType: BossType = BossType.NORMAL,
    level: Int = 0,
    reinforcement: Boolean = false,
    classLoot: Boolean = false,
    phases: List<String> = emptyList(),
    powers: List<Any> = emptyList(),
    spawnLocations: List<String> = emptyList(),
    loot: CustomLootTable? = null,
): CustomBossesConfigFields = mockk<CustomBossesConfigFields>().also { fields ->
    every { fields.filename } returns filename
    every { fields.file } returns File("/plugins/EliteMobs/custombosses/$folder/$filename")
    every { fields.name } returns name
    every { fields.level } returns level
    every { fields.bossType } returns bossType
    every { fields.isReinforcement } returns reinforcement
    every { fields.spawnLocations } returns spawnLocations
    every { fields.phases } returns phases
    every { fields.mountedEntity } returns null
    every { fields.powers } returns powers
    every { fields.rawEliteScripts } returns null
    every { fields.eliteScript } returns emptyList()
    every { fields.customLootTable } returns loot
    every { fields.isDropsEliteMobsLoot() } returns false
    every { fields.isDropsVanillaLoot() } returns false
    every { fields.isDropsRandomLoot() } returns false
    every { fields.isClassLoot() } returns classLoot
    every { fields.classLootRank } returns if (classLoot) "BOSS" else "AUTO"
}

private fun lootTable(vararg entries: CustomLootEntry): CustomLootTable = mockk<CustomLootTable>().also { table ->
    every { table.entries } returns entries.toMutableList()
}

private fun commandEntry(chance: Double): CommandLootTable = mockk<CommandLootTable>().also { entry ->
    every { entry.chance } returns chance
    every { entry.amount } returns 1
    every { entry.wave } returns -1
    every { entry.permission } returns ""
}

private fun vanillaEntry(chance: Double, amount: Int): VanillaCustomLootEntry =
    mockk<VanillaCustomLootEntry>().also { entry ->
        every { entry.chance } returns chance
        every { entry.amount } returns amount
        every { entry.wave } returns -1
        every { entry.permission } returns ""
        every { entry.material } returns Material.COOKIE
    }

private fun classLootEntry(filename: String): EliteCustomLootEntry = mockk<EliteCustomLootEntry> {
    every { isClassLoot() } returns true
    every { this@mockk.filename } returns filename
    every { chance } returns 1.0
    every { amount } returns 1
    every { permission } returns ""
    every { difficultyIDs } returns emptyList()
}

private fun classItem(name: String, material: Material): CustomItem {
    val fields = mockk<CustomItemsConfigFields>()
    every { fields.name } returns name
    every { fields.material } returns material
    every { fields.permission } returns ""
    return mockk<CustomItem> {
        every { customItemsConfigFields } returns fields
    }
}
