package ru.arc.hooks.elitemobs

import com.magmaguy.elitemobs.config.contentpackages.ContentPackagesConfigFields
import com.magmaguy.elitemobs.config.contentpackages.ContentPackagesConfigFields.ContentType
import com.magmaguy.elitemobs.config.custombosses.CustomBossesConfig
import com.magmaguy.elitemobs.config.custombosses.CustomBossesConfigFields
import com.magmaguy.elitemobs.dungeons.DungeonBossLockout
import com.magmaguy.elitemobs.dungeons.EMPackage
import com.magmaguy.elitemobs.playerdata.database.PlayerData
import io.kotest.core.spec.style.FreeSpec
import io.kotest.matchers.shouldBe
import io.mockk.every
import io.mockk.mockk
import io.mockk.mockkStatic
import io.mockk.unmockkStatic
import io.mockk.verify
import org.bukkit.entity.Player
import java.util.UUID

class DungeonLootAvailabilityTest : FreeSpec({
    "only this player's active spawn keys for the exact package appear, without expiring native records" {
        mockkStatic(PlayerData::class, EMPackage::class, CustomBossesConfig::class)
        try {
            val playerId = UUID.randomUUID()
            val player = mockk<Player> { every { uniqueId } returns playerId }
            val now = 1_800_000_000_000L
            val native = DungeonBossLockout()
            val records = mapOf(
                "keeper.yml:1,65,-3" to now + 800,
                "keeper.yml:2,65,-3" to now + 1,
                "keeper.yml:3,65,-3" to now,
                "keeper.yml:4,65,-3" to now - 1,
                "keeper.yml:5,65,-3" to now + 900,
                "keeper.yml:unknown" to now + 1_000,
                "keeper.yml:11,65,-3" to now + 1_100,
                "missing.yml:1,65,-3" to now + 1_200,
            )
            native.lockouts.putAll(records)
            val data = mockk<PlayerData> { every { dungeonBossLockout } returns native }
            every { PlayerData.isDataLoaded(playerId) } returns true
            every { PlayerData.getPlayerData(playerId) } returns data
            val fields = mockk<ContentPackagesConfigFields> {
                every { filename } returns "crypt.yml"
                every { contentType } returns ContentType.INSTANCED_DUNGEON
                every { dungeonLockoutMinutes } returns 60
                every { worldName } returns "crypt"
            }
            val pkg = mockk<EMPackage> {
                every { isInstalled() } returns true
                every { contentPackagesConfigFields } returns fields
            }
            every { EMPackage.getEmPackages() } returns mapOf("crypt.yml" to pkg, "other.yml" to pkg)
            val boss = mockk<CustomBossesConfigFields> {
                every { filename } returns "keeper.yml"
                every { isRegionalBoss } returns true
                every { isInstanced } returns true
                every { spawnLocations } returns listOf(
                    "crypt,1.5,65,-2.5,90,0",
                    "crypt,2,65,-3",
                    "crypt,3,65,-3",
                    "crypt,4,65,-3",
                    "crypt_extra,5,65,-3",
                )
            }
            every { CustomBossesConfig.getCustomBoss("keeper.yml") } returns boss
            every { CustomBossesConfig.getCustomBoss("missing.yml") } returns null

            dungeonLootWaits(player, "crypt.yml", now).sortedBy { it.remainingMillis } shouldBe listOf(DungeonLootWait(1), DungeonLootWait(800))
            verify(exactly = 1) { boss.spawnLocations }
            dungeonLootWaits(player, "other.yml", now) shouldBe emptyList()
            dungeonLootWaits(player, "crypt.yml", now + 800) shouldBe emptyList()
            every { fields.contentType } returns ContentType.DYNAMIC_DUNGEON
            dungeonLootWaits(player, "crypt.yml", now + 799) shouldBe listOf(DungeonLootWait(1))
            every { fields.dungeonLockoutMinutes } returns 0
            dungeonLootWaits(player, "crypt.yml", now) shouldBe emptyList()
            native.lockouts shouldBe records
            verify(exactly = 0) { PlayerData.getDungeonBossLockout(any<UUID>()) }
            verify(exactly = 0) { CustomBossesConfig.getCustomBosses() }
        } finally {
            unmockkStatic(PlayerData::class, EMPackage::class, CustomBossesConfig::class)
        }
    }

    "a player still loading has no snapshot and never falls back to the database" {
        mockkStatic(PlayerData::class)
        try {
            val playerId = UUID.randomUUID()
            val player = mockk<Player> { every { uniqueId } returns playerId }
            every { PlayerData.isDataLoaded(playerId) } returns false

            dungeonLootWaits(player, "crypt.yml") shouldBe emptyList()
            verify(exactly = 0) { PlayerData.getPlayerData(any<UUID>()) }
            verify(exactly = 0) { PlayerData.getDungeonBossLockout(any<UUID>()) }
        } finally {
            unmockkStatic(PlayerData::class)
        }
    }
})
