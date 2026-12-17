package ru.arc.landsui

import io.kotest.assertions.throwables.shouldThrow
import io.kotest.core.spec.style.StringSpec
import io.kotest.core.test.Enabled
import io.kotest.matchers.shouldBe
import io.mockk.every
import io.mockk.just
import io.mockk.mockk
import io.mockk.mockkObject
import io.mockk.runs
import io.mockk.unmockkObject
import io.mockk.verify
import io.mockk.verifyOrder
import me.angeschossen.lands.api.LandsIntegration
import me.angeschossen.lands.api.applicationframework.util.ULID
import me.angeschossen.lands.api.configuration.Configuration
import me.angeschossen.lands.api.configuration.MainConfig
import me.angeschossen.lands.api.flags.FlagRegistry
import me.angeschossen.lands.api.flags.type.Flags
import me.angeschossen.lands.api.flags.type.NaturalFlag
import me.angeschossen.lands.api.flags.type.RoleFlag
import me.angeschossen.lands.api.framework.holder.Changeable
import me.angeschossen.lands.api.land.Area
import me.angeschossen.lands.api.land.Land
import me.angeschossen.lands.api.player.LandPlayer
import me.angeschossen.lands.api.player.Selection
import me.angeschossen.lands.api.role.Role
import me.angeschossen.lands.api.role.enums.RoleType
import org.bukkit.GameMode
import org.bukkit.Location
import org.bukkit.World
import org.bukkit.entity.Player
import ru.arc.paper.testing.MockBukkitTestRuntime
import java.util.UUID

class LandsUiManagementGatewayTest : StringSpec({
    val originalFlags = mutableMapOf<String, Any?>()
    val staticRoleFlags = listOf("PLAYER_TRUST", "PLAYER_UNTRUST", "PLAYER_SETROLE", "LAND_CLAIM",
        "SETTING_EDIT_LAND", "SETTING_EDIT_ROLE", "SETTING_EDIT_VARIOUS", "AREA_ASSIGN")

    beforeSpec {
        staticRoleFlags.forEach { name ->
            val field = Flags::class.java.getField(name)
            originalFlags[name] = field.get(null)
            field.set(null, mockk<RoleFlag>(relaxed = true))
        }
    }

    afterSpec {
        staticRoleFlags.forEach { name ->
            Flags::class.java.getField(name).set(null, originalFlags[name])
        }
    }

    "command menus preserve selected land and resolve named areas without selecting" {
        val fixture = adminFixture()
        every { fixture.landPlayer.getEditLand(false) } returns fixture.land
        val playerId = fixture.player.uniqueId
        every { fixture.land.isTrusted(playerId) } returns true
        val gateway = BukkitLandsUiGateway(fixture.integration)
        gateway.commandContext(fixture.player, "Green_House") shouldBe
            LandsUiContext(fixture.landId, LandsUiAccess.MEMBER, fixture.areaId)
        gateway.commandContext(fixture.player, "GreenHouse") shouldBe
            LandsUiContext(fixture.landId, LandsUiAccess.MEMBER, fixture.areaId)
        val other = mockk<Area>()
        every { other.name } returns "Green_House"
        every { fixture.land.allAreas } returns listOf(fixture.area, other)
        gateway.commandContext(fixture.player, "Green_House") shouldBe null
        gateway.commandContext(fixture.player, "Missing") shouldBe null
        verify(exactly = 0) { fixture.landPlayer.setEditLand(any()) }
        verify(exactly = 0) { fixture.player.performCommand(any()) }
    }

    "command menus cannot promote a foreign selected land without native admin authority" {
        val fixture = adminFixture()
        every { fixture.landPlayer.getEditLand(false) } returns fixture.land
        val playerId = fixture.player.uniqueId
        every { fixture.land.isTrusted(playerId) } returns false
        every { fixture.player.hasPermission("lands.admin.command.edit") } returns false
        BukkitLandsUiGateway(fixture.integration).commandContext(fixture.player, "Green_House") shouldBe null
        verify(exactly = 0) { fixture.landPlayer.setEditLand(any()) }
    }

    "location mode does not fall back to the edit land while the player is in wilderness" {
        val fixture = adminFixture()
        val location = mockk<Location>()
        val world = mockk<World>()
        every { fixture.mainConfig.getBoolean("general.edit-by-loc") } returns true
        every { fixture.player.location } returns location
        every { location.world } returns world
        every { location.blockX } returns 32
        every { location.blockZ } returns 64
        every { fixture.integration.getLandByUnloadedChunk(world, 2, 4) } returns null
        BukkitLandsUiGateway(fixture.integration).commandContext(fixture.player, null) shouldBe null
        verify(exactly = 0) { fixture.landPlayer.getEditLand(any()) }
        verify(exactly = 0) { fixture.landPlayer.setEditLand(any()) }
    }

    "management prices use the active Lands configuration without treating a missing key as free" {
        val f = adminFixture()
        val gateway = BukkitLandsUiGateway(f.integration)
        every { f.mainConfig.hasValue("land.name.rename.costs_5") } returns true
        every { f.mainConfig.getDouble("land.name.rename.costs_5") } returns 10000.0
        every { f.mainConfig.hasValue("land.spawn.creation.cost.change") } returns true
        every { f.mainConfig.getDouble("land.spawn.creation.cost.change") } returns 5000.0
        gateway.renameCost() shouldBe 10000.0
        gateway.spawnChangeCost() shouldBe 5000.0
        every { f.mainConfig.hasValue("land.name.rename.costs_5") } returns false
        gateway.renameCost() shouldBe null
    }

    "membership from default region settings must name the area and cannot fall back to all areas" {
        val f = adminFixture()
        val scoped = LandsUiContext(f.landId, LandsUiAccess.ADMIN, f.areaId, areaOnly = true)
        val command = "lands member trust NewBuilder GreenHouse"
        val gateway = BukkitLandsUiGateway(f.integration)
        every { f.area.isDefault } returns true
        every { f.land.getArea("GreenHouse") } returns f.area
        every { f.player.hasPermission("lands.command.member.trust") } returns true
        every { f.player.performCommand(command) } returns true
        gateway.change(f.player, scoped, LandsUiChange.Trust("NewBuilder")) shouldBe LandsUiChangeResult.DISPATCHED
        every { f.land.getArea("GreenHouse") } returns null
        gateway.change(f.player, scoped, LandsUiChange.Trust("NewBuilder")) shouldBe LandsUiChangeResult.INVALID
        gateway.change(f.player, scoped, LandsUiChange.Transfer(UUID.randomUUID(), UUID.randomUUID())) shouldBe
            LandsUiChangeResult.DENIED
        verify(exactly = 1) { f.player.performCommand(command) }
        verify(exactly = 0) { f.player.performCommand("lands member trust NewBuilder") }
        val global = "lands member trust NewBuilder"
        every { f.player.performCommand(global) } returns true
        gateway.change(f.player, scoped.copy(areaOnly = false), LandsUiChange.Trust("NewBuilder")) shouldBe
            LandsUiChangeResult.DISPATCHED
        verify(exactly = 1) { f.player.performCommand(global) }
    }

    "removing a member from default region settings never removes them from the other regions" {
        MockBukkitTestRuntime.open().use { paper ->
            val target = paper.addPlayer("Builder").uniqueId
            val f = adminFixture()
            val scoped = LandsUiContext(f.landId, LandsUiAccess.ADMIN, f.areaId, areaOnly = true)
            every { f.area.isDefault } returns true
            every { f.area.ownerUID } returns f.player.uniqueId
            every { f.area.isTrusted(target) } returns true
            every { f.area.getRole(any<UUID>()) } returns mockk<Role>()
            every { f.land.getArea("GreenHouse") } returns f.area
            every { f.player.hasPermission("lands.command.member.untrust") } returns true
            val command = "lands member untrust Builder GreenHouse"
            every { f.player.performCommand(command) } returns true
            val gateway = BukkitLandsUiGateway(f.integration)
            gateway.change(f.player, scoped, LandsUiChange.Remove(target)) shouldBe LandsUiChangeResult.DISPATCHED
            every { f.land.getArea("GreenHouse") } returns null
            gateway.change(f.player, scoped, LandsUiChange.Remove(target)) shouldBe LandsUiChangeResult.INVALID
            verify(exactly = 1) { f.player.performCommand(command) }
            verify(exactly = 0) { f.player.performCommand("lands member untrust Builder") }
        }
    }

    "admin trust targets the selected subarea with the area-scoped native permission" {
        val fixture = adminFixture()
        val command = "lands area GreenHouse member trust NewBuilder"
        every { fixture.land.getArea("GreenHouse") } returns fixture.area
        every { fixture.player.hasPermission("lands.command.area.member.trust") } returns true
        every { fixture.player.performCommand(command) } returns true

        val result = BukkitLandsUiGateway(fixture.integration).change(
            fixture.player,
            LandsUiContext(fixture.landId, LandsUiAccess.ADMIN, fixture.areaId),
            LandsUiChange.Trust("NewBuilder"),
        )

        result shouldBe LandsUiChangeResult.DISPATCHED
        verifyOrder {
            fixture.landPlayer.setEditLand(fixture.land)
            fixture.player.performCommand(command)
        }
        every { fixture.land.getArea("GreenHouse") } returns null
        BukkitLandsUiGateway(fixture.integration).change(
            fixture.player,
            LandsUiContext(fixture.landId, LandsUiAccess.ADMIN, fixture.areaId),
            LandsUiChange.Trust("NewBuilder"),
        ) shouldBe LandsUiChangeResult.INVALID
        verify(exactly = 1) { fixture.player.performCommand(any()) }
    }

    "native menus bind only the inspected Lands implementation" {
        shouldThrow<IllegalArgumentException> { LandsNativeMenus.bind(Role::class.java.classLoader, "8.9.7") }
    }

    "binds the installed Lands menu constructors and opening method".config(enabledOrReasonIf = {
        if (runCatching {
            Class.forName("me.angeschossen.lands.Dgduf.RLHXh.BdHcv.pdjAO", false, Role::class.java.classLoader)
        }.isSuccess) Enabled.enabled else Enabled.disabled("Requires -PlandsJar=/path/to/Lands-8.9.6.jar")
    }) {
        LandsNativeMenus.bind(Role::class.java.classLoader, "8.9.6")
    }

    "native role menu rechecks rights and opens only the requested area without selecting it" {
        val fixture = adminFixture()
        val menus = mockk<LandsNativeMenus>()
        val context = LandsUiContext(fixture.landId, LandsUiAccess.ADMIN, fixture.areaId)
        val gateway = BukkitLandsUiGateway(fixture.integration, nativeMenus = menus)
        every { fixture.player.hasPermission("lands.command.menu") } returns true
        every { fixture.player.hasPermission("lands.command.area.menu") } returns true
        every { menus.openRoles(fixture.landPlayer, fixture.area) } returns true
        gateway.change(fixture.player, context, LandsUiChange.NativeRoles) shouldBe LandsUiChangeResult.DENIED
        every { fixture.player.hasPermission("lands.admin.setting_edit_role") } returns true
        gateway.change(fixture.player, context, LandsUiChange.NativeRoles) shouldBe LandsUiChangeResult.DISPATCHED
        every { fixture.player.hasPermission("lands.command.area.menu") } returns false
        gateway.change(fixture.player, context, LandsUiChange.NativeRoles) shouldBe LandsUiChangeResult.DENIED
        every { fixture.land.allAreas } returns emptyList<Area>()
        gateway.change(fixture.player, context, LandsUiChange.NativeRoles) shouldBe LandsUiChangeResult.NOT_FOUND
        verify(exactly = 1) { menus.openRoles(fixture.landPlayer, fixture.area) }
        verify(exactly = 0) { fixture.landPlayer.setEditLand(any()) }
        verify(exactly = 0) { fixture.player.performCommand(any()) }
    }

    "trust from a suggestion keeps the chosen UUID and rejects renamed or reassigned names" {
        MockBukkitTestRuntime.open().use {
            val fixture = adminFixture()
            val target = UUID.randomUUID()
            val differentPlayer = UUID.randomUUID()
            val context = LandsUiContext(fixture.landId, LandsUiAccess.ADMIN, fixture.areaId)
            val change = LandsUiChange.Trust("Builder", target)
            val command = "lands area GreenHouse member trust Builder"
            every { fixture.land.getArea("GreenHouse") } returns fixture.area
            every { fixture.player.hasPermission("lands.command.area.member.trust") } returns true
            every { fixture.player.performCommand(command) } returns true
            var targetName = "Builder"
            var nativeResult = target
            val directory = LandsPlayerNameDirectory({ targetName }) { nativeResult }
            val gateway = BukkitLandsUiGateway(fixture.integration, nameDirectory = directory)

            gateway.change(fixture.player, context, change) shouldBe LandsUiChangeResult.DISPATCHED
            nativeResult = differentPlayer
            gateway.change(fixture.player, context, change) shouldBe LandsUiChangeResult.STALE
            targetName = "NewBuilder"
            nativeResult = target
            gateway.change(fixture.player, context, change) shouldBe LandsUiChangeResult.STALE
            verify(exactly = 1) { fixture.player.performCommand(command) }
            verify(exactly = 1) { fixture.landPlayer.setEditLand(fixture.land) }
        }
    }

    "role assignments address only the displayed area and reject stale aliases or peers" {
        MockBukkitTestRuntime.open().use { paper ->
            val target = paper.addPlayer("Builder")
            for (main in listOf(true, false)) {
                val f = adminFixture()
                val context = LandsUiContext(f.landId, LandsUiAccess.MEMBER, f.areaId)
                val gateway = BukkitLandsUiGateway(f.integration)
                val actor = mockk<Role>()
                val current = mockk<Role>()
                val role = mockk<Role>()
                val actorId = f.player.uniqueId
                val targetId = target.uniqueId
                val change = LandsUiChange.AssignRole(targetId, "foreman", "worker")
                val permission = if (main) "lands.command.member.setrole" else "lands.command.area.member.setrole"
                val command = if (main) "lands member setrole Builder Site_Lead GreenHouse"
                    else "lands area GreenHouse member setrole Builder Site_Lead"
                every { f.player.hasPermission(permission) } returns true
                every { f.landPlayer.lands } returns setOf(f.land)
                every { f.land.isTrusted(actorId) } returns true
                every { f.land.getArea("GreenHouse") } returns f.area
                every { f.area.isDefault } returns main
                every { f.area.ownerUID } returns actorId
                every { f.area.hasRoleFlag(f.landPlayer, Flags.PLAYER_SETROLE, null, false) } returns true
                every { f.area.isTrusted(targetId) } returns true
                every { f.area.roles } returns listOf(role)
                every { f.area.getRole(targetId) } returns current
                every { f.area.getRole(actorId) } returns actor
                every { f.area.getRole("Site_Lead") } returns role
                every { actor.priority } returns 10
                every { current.priority } returns 1
                val currentId = mockk<ULID>()
                every { current.ulid } returns currentId
                every { currentId.toString() } returns "worker"
                every { role.priority } returns 2
                every { role.type } returns RoleType.NORMAL
                every { role.name } returns "Site Lead"
                val roleId = mockk<ULID>()
                every { role.ulid } returns roleId
                every { roleId.toString() } returns "foreman"
                every { f.player.performCommand(command) } returns true
                gateway.change(f.player, context, change) shouldBe LandsUiChangeResult.DISPATCHED
                every { currentId.toString() } returns "farmer"
                gateway.change(f.player, context, change) shouldBe LandsUiChangeResult.STALE
                every { currentId.toString() } returns "worker"
                every { f.land.getArea("GreenHouse") } returns null
                gateway.change(f.player, context, change) shouldBe LandsUiChangeResult.STALE
                every { current.priority } returns 10
                gateway.change(f.player, context, change) shouldBe LandsUiChangeResult.DENIED
                every { f.player.hasPermission(permission) } returns false
                gateway.change(f.player, context, change) shouldBe LandsUiChangeResult.DENIED
                verify(exactly = 1) { f.player.performCommand(command) }
                verify(exactly = 1) { f.landPlayer.setEditLand(f.land) }
            }
        }
    }

    "region tool requires the displayed settlement, current rights and permission to switch in both game modes" {
        mockkObject(LandsUiModule)
        try {
            for (mode in listOf(GameMode.SURVIVAL, GameMode.CREATIVE)) {
                val f = memberAreaFixture()
                val gateway = BukkitLandsUiGateway(f.integration)
                val context = LandsUiContext(f.landId, LandsUiAccess.MEMBER, f.areaId)
                every { f.player.gameMode } returns mode
                every { f.land.defaultArea } returns f.area
                every { f.player.hasPermission("lands.command.area.create") } returns true
                every { f.player.hasPermission("lands.command.area.assign") } returns true
                every { f.area.hasRoleFlag(f.landPlayer, Flags.AREA_ASSIGN, null, false) } returns true
                every { f.landPlayer.getEditLand(false) } returns null
                every { LandsUiModule.giveRegionTool(f.player, f.landId) } just runs
                gateway.change(f.player, context, LandsUiChange.RegionTool) shouldBe LandsUiChangeResult.DENIED
                every { f.landPlayer.getEditLand(false) } returns f.land
                gateway.change(f.player, context, LandsUiChange.RegionTool) shouldBe LandsUiChangeResult.DISPATCHED
                every { f.area.hasRoleFlag(f.landPlayer, Flags.AREA_ASSIGN, null, false) } returns false
                gateway.change(f.player, context, LandsUiChange.RegionTool) shouldBe LandsUiChangeResult.DENIED
                every { f.land.allAreas } returns emptyList<Area>()
                gateway.change(f.player, context, LandsUiChange.RegionTool) shouldBe LandsUiChangeResult.NOT_FOUND
                verify(exactly = 1) { LandsUiModule.giveRegionTool(f.player, f.landId) }
                verify(exactly = 0) { f.landPlayer.setEditLand(any()) }
            }
        } finally {
            unmockkObject(LandsUiModule)
        }
    }

    "rename checks the miscellaneous settings flag and map availability follows the current world" {
        val f = memberAreaFixture()
        val gateway = BukkitLandsUiGateway(f.integration)
        val context = LandsUiContext(f.landId, LandsUiAccess.MEMBER, f.areaId)
        every { f.land.defaultArea } returns f.area
        every { f.player.hasPermission("lands.command.rename") } returns true
        every { f.area.hasRoleFlag(f.landPlayer, Flags.SETTING_EDIT_LAND, null, false) } returns true
        every { f.area.hasRoleFlag(f.landPlayer, Flags.SETTING_EDIT_VARIOUS, null, false) } returns false
        gateway.change(f.player, context, LandsUiChange.Rename("Changed")) shouldBe LandsUiChangeResult.DENIED
        val world = mockk<World>()
        every { f.player.world } returns world
        every { f.integration.getWorld(world) } returns null
        gateway.supportsMap(f.player) shouldBe false
        every { f.integration.getWorld(world) } returns mockk()
        gateway.supportsMap(f.player) shouldBe true
        verify(exactly = 0) { f.player.performCommand(any()) }
    }

    "revoked scoped admin permission denies the action before selection or dispatch" {
        val fixture = adminFixture()
        every { fixture.player.hasPermission("lands.command.area.member.trust") } returns false

        val result = BukkitLandsUiGateway(fixture.integration).change(
            fixture.player,
            LandsUiContext(fixture.landId, LandsUiAccess.ADMIN, fixture.areaId),
            LandsUiChange.Trust("NewBuilder"),
        )

        result shouldBe LandsUiChangeResult.DENIED
        verify(exactly = 0) { fixture.landPlayer.setEditLand(any()) }
        verify(exactly = 0) { fixture.player.performCommand(any()) }
    }

    "edit-by-location rejects a land command when the player is at another land" {
        val fixture = adminFixture()
        val otherLand = mockk<Land>()
        val otherUlid = mockk<ULID>()
        val location = mockk<Location>()
        val world = mockk<World>()
        every { fixture.land.defaultArea } returns mockk<Area>()
        every { fixture.player.hasPermission("lands.command.rename") } returns true
        every { fixture.player.hasPermission("lands.admin.setting_edit_land") } returns true
        every { fixture.player.location } returns location
        every { location.world } returns world
        every { location.blockX } returns 32
        every { location.blockZ } returns 64
        every { fixture.integration.getLandByUnloadedChunk(world, 2, 4) } returns otherLand
        every { otherLand.ulid } returns otherUlid
        every { fixture.mainConfig.getBoolean("general.edit-by-loc") } returns true

        val result = BukkitLandsUiGateway(fixture.integration).change(
            fixture.player,
            LandsUiContext(fixture.landId, LandsUiAccess.ADMIN, fixture.areaId),
            LandsUiChange.Rename("Changed"),
        )

        result shouldBe LandsUiChangeResult.STALE
        verify(exactly = 0) { fixture.landPlayer.setEditLand(any()) }
        verify(exactly = 0) { fixture.player.performCommand(any()) }
    }

    "current-land borders handoff runs in place without changing selected land" {
        val playerId = UUID.randomUUID()
        val integration = mockk<LandsIntegration>()
        val landPlayer = mockk<LandPlayer>()
        val land = mockk<Land>()
        val landUlid = mockk<ULID>()
        val area = mockk<Area>()
        val player = mockk<Player>()
        val location = mockk<Location>()
        val world = mockk<World>()
        every { player.uniqueId } returns playerId
        every { player.location } returns location
        every { location.world } returns world
        every { location.blockX } returns 32
        every { location.blockZ } returns 64
        every { integration.getLandPlayer(playerId) } returns landPlayer
        every { integration.getLandByUnloadedChunk(world, 2, 4) } returns land
        every { land.exists() } returns true
        every { land.ulid } returns landUlid
        every { landUlid.toString() } returns "01KCURRENT"
        every { land.allAreas } returns listOf(area)
        every { land.getArea(location) } returns area
        every { player.hasPermission("lands.command.view") } returns true
        every { player.performCommand("lands view") } returns true

        val result = BukkitLandsUiGateway(integration).change(
            player,
            LandsUiContext("01KCURRENT", LandsUiAccess.CURRENT),
            LandsUiChange.Borders,
        )

        result shouldBe LandsUiChangeResult.DISPATCHED
        verify(exactly = 0) { landPlayer.setEditLand(any()) }
        verify(exactly = 1) { player.performCommand("lands view") }
    }

    "claim is rejected while a Lands selection is active" {
        val playerId = UUID.randomUUID()
        val integration = mockk<LandsIntegration>()
        val landPlayer = mockk<LandPlayer>()
        val land = mockk<Land>()
        val landUlid = mockk<ULID>()
        val area = mockk<Area>()
        val selection = mockk<Selection>()
        val player = mockk<Player>()
        every { player.uniqueId } returns playerId
        every { integration.getLandPlayer(playerId) } returns landPlayer
        every { landPlayer.lands } returns setOf(land)
        every { landPlayer.selection } returns selection
        every { land.exists() } returns true
        every { land.ulid } returns landUlid
        every { landUlid.toString() } returns "01KCLAIM"
        every { land.isTrusted(playerId) } returns true
        every { land.defaultArea } returns area
        every { land.allAreas } returns listOf(area)
        every { area.hasRoleFlag(landPlayer, Flags.LAND_CLAIM, null, false) } returns true
        every { player.hasPermission("lands.command.claim") } returns true

        val result = BukkitLandsUiGateway(integration).change(
            player,
            LandsUiContext("01KCLAIM", LandsUiAccess.MEMBER),
            LandsUiChange.Claim,
        )

        result shouldBe LandsUiChangeResult.ACTIVE_SELECTION
        verify(exactly = 0) { landPlayer.setEditLand(any()) }
        verify(exactly = 0) { player.performCommand(any()) }
    }

    "natural flag toggle requires both flag permission and effective area setting permission" {
        listOf(false to true, true to false).forEach { (toggleAllowed, settingAllowed) ->
            val fixture = memberAreaFixture()
            every { fixture.flag.togglePermission } returns "lands.flag.fire_spread"
            every { fixture.flag.isDisplay } returns true
            every { fixture.flag.shouldDisplay(fixture.area, fixture.landPlayer) } returns true
            every { fixture.flag.isApplyInSubareas } returns true
            every { fixture.area.isDefault } returns false
            every { fixture.player.hasPermission("lands.flag.fire_spread") } returns toggleAllowed
            every { fixture.area.hasRoleFlag(fixture.landPlayer, Flags.SETTING_EDIT_LAND, null, false) } returns settingAllowed
            every { fixture.area.hasNaturalFlag(fixture.flag) } returns false

            val result = BukkitLandsUiGateway(fixture.integration).change(
                fixture.player,
                LandsUiContext(fixture.landId, LandsUiAccess.MEMBER, fixture.areaId),
                LandsUiChange.NaturalFlag("fire_spread", expected = false),
            )

            result shouldBe LandsUiChangeResult.DENIED
            verify(exactly = 0) { fixture.area.toggleNaturalFlag(fixture.flag) }
            verify(exactly = 0) { (fixture.area as Changeable).saveAndPublishToRedis() }
        }
    }

    "stale natural flag state is rejected without mutation" {
        val fixture = memberAreaFixture()
        every { fixture.area.hasNaturalFlag(fixture.flag) } returns false

        val result = BukkitLandsUiGateway(fixture.integration).change(
            fixture.player,
            LandsUiContext(fixture.landId, LandsUiAccess.MEMBER, fixture.areaId),
            LandsUiChange.NaturalFlag("fire_spread", expected = true),
        )

        result shouldBe LandsUiChangeResult.STALE
        verify(exactly = 0) { fixture.area.toggleNaturalFlag(fixture.flag) }
        verify(exactly = 0) { (fixture.area as Changeable).saveAndPublishToRedis() }
    }

    "the hidden native PvP flag is editable only in the main region with native setting permissions" {
        listOf(true, false).forEach { main ->
            val fixture = memberAreaFixture()
            var banned = false
            every { fixture.integration.flagRegistry.getNatural("arc_no_pvp") } returns fixture.flag
            every { fixture.flag.name } returns "arc_no_pvp"
            every { fixture.flag.togglePermission } returns "lands.setting.arc_no_pvp"
            every { fixture.flag.isDisplay } returns false
            every { fixture.flag.isApplyInSubareas } returns false
            every { fixture.flag.isActiveInWar } returns false
            every { fixture.land.isInWar } returns true
            every { fixture.area.isDefault } returns main
            every { fixture.player.hasPermission("lands.setting.arc_no_pvp") } returns true
            every { fixture.area.hasRoleFlag(fixture.landPlayer, Flags.SETTING_EDIT_LAND, null, false) } returns true
            every { fixture.area.hasNaturalFlag(fixture.flag) } answers { banned }
            every { fixture.area.toggleNaturalFlag(fixture.flag) } answers { banned = !banned; true }
            every { (fixture.area as Changeable).saveAndPublishToRedis() } returns java.util.concurrent.CompletableFuture.completedFuture(null)

            val result = BukkitLandsUiGateway(fixture.integration).change(fixture.player,
                LandsUiContext(fixture.landId, LandsUiAccess.MEMBER, fixture.areaId),
                LandsUiChange.NaturalFlag("arc_no_pvp", expected = false))

            result shouldBe if (main) LandsUiChangeResult.APPLIED else LandsUiChangeResult.DENIED
            verify(exactly = if (main) 1 else 0) { fixture.area.toggleNaturalFlag(fixture.flag) }
        }
    }

    "natural flag toggle persists the selected area only" {
        val fixture = memberAreaFixture()
        var enabled = false
        every { fixture.flag.togglePermission } returns "lands.flag.fire_spread"
        every { fixture.flag.isDisplay } returns true
        every { fixture.flag.shouldDisplay(fixture.area, fixture.landPlayer) } returns true
        every { fixture.flag.isApplyInSubareas } returns true
        every { fixture.area.isDefault } returns false
        every { fixture.player.hasPermission("lands.flag.fire_spread") } returns true
        every { fixture.area.hasRoleFlag(fixture.landPlayer, Flags.SETTING_EDIT_LAND, null, false) } returns true
        every { fixture.area.hasNaturalFlag(fixture.flag) } answers { enabled }
        every { fixture.area.toggleNaturalFlag(fixture.flag) } answers { enabled = !enabled; true }
        every { (fixture.area as Changeable).saveAndPublishToRedis() } returns java.util.concurrent.CompletableFuture.completedFuture(null)

        val result = BukkitLandsUiGateway(fixture.integration).change(
            fixture.player,
            LandsUiContext(fixture.landId, LandsUiAccess.MEMBER, fixture.areaId),
            LandsUiChange.NaturalFlag("fire_spread", expected = false),
        )

        result shouldBe LandsUiChangeResult.APPLIED
        verify(exactly = 1) { fixture.area.toggleNaturalFlag(fixture.flag) }
        verify(exactly = 1) { (fixture.area as Changeable).saveAndPublishToRedis() }
        verify(exactly = 0) { fixture.land.saveAndPublishToRedis() }
    }

    "subarea setting permission cannot edit the land-wide entry message" {
        val fixture = memberAreaFixture()
        val mainArea = mockk<Area>()
        val mainAreaUlid = mockk<ULID>()
        every { fixture.land.defaultArea } returns mainArea
        every { fixture.land.allAreas } returns listOf(mainArea, fixture.area)
        every { mainArea.ulid } returns mainAreaUlid
        every { mainAreaUlid.toString() } returns "01KMAINAREA"
        every { mainArea.hasRoleFlag(fixture.landPlayer, Flags.SETTING_EDIT_LAND, null, false) } returns false
        every { fixture.area.isDefault } returns false
        every { fixture.area.hasRoleFlag(fixture.landPlayer, Flags.SETTING_EDIT_LAND, null, false) } returns true

        val result = BukkitLandsUiGateway(fixture.integration).change(
            fixture.player,
            LandsUiContext(fixture.landId, LandsUiAccess.MEMBER, fixture.areaId),
            LandsUiChange.Description("entry text"),
        )

        result shouldBe LandsUiChangeResult.DENIED
        verify(exactly = 0) { fixture.land.setTitleMessage(any()) }
        verify(exactly = 0) { fixture.land.saveAndPublishToRedis() }
    }

    "empty entry message clears the native title message" {
        val fixture = memberAreaFixture()
        every { fixture.land.defaultArea } returns fixture.area
        every { fixture.area.hasRoleFlag(fixture.landPlayer, Flags.SETTING_EDIT_LAND, null, false) } returns true
        every { fixture.land.saveAndPublishToRedis() } returns java.util.concurrent.CompletableFuture.completedFuture(null)

        val result = BukkitLandsUiGateway(fixture.integration).change(
            fixture.player,
            LandsUiContext(fixture.landId, LandsUiAccess.MEMBER, fixture.areaId),
            LandsUiChange.Description(""),
        )

        result shouldBe LandsUiChangeResult.APPLIED
        verify(exactly = 1) { fixture.land.setTitleMessage(null) }
        verify(exactly = 1) { fixture.land.saveAndPublishToRedis() }
    }
})

private data class AdminAreaFixture(
    val integration: LandsIntegration,
    val landPlayer: LandPlayer,
    val land: Land,
    val area: Area,
    val player: Player,
    val mainConfig: MainConfig,
    val landId: String,
    val areaId: String,
)

private fun adminFixture(): AdminAreaFixture {
    val actorId = UUID.randomUUID()
    val integration = mockk<LandsIntegration>()
    val landPlayer = mockk<LandPlayer>()
    val land = mockk<Land>()
    val area = mockk<Area>()
    val landUlid = mockk<ULID>()
    val areaUlid = mockk<ULID>()
    val player = mockk<Player>(relaxed = true)
    val landsConfig = mockk<Configuration>()
    val mainConfig = mockk<MainConfig>()
    val landId = "01KADMINLAND"
    val areaId = "01KADMINAREA"

    every { player.uniqueId } returns actorId
    every { player.hasPermission("lands.admin.command.edit") } returns true
    every { integration.getLandPlayer(actorId) } returns landPlayer
    every { integration.lands } returns listOf(land)
    every { integration.configuration } returns landsConfig
    every { landsConfig.mainConfig } returns mainConfig
    every { mainConfig.hasValue("general.edit-by-loc") } returns true
    every { mainConfig.getBoolean("general.edit-by-loc") } returns false
    every { land.exists() } returns true
    every { land.ulid } returns landUlid
    every { landUlid.toString() } returns landId
    every { land.allAreas } returns listOf(area)
    every { landPlayer.setEditLand(land) } just runs
    every { area.ulid } returns areaUlid
    every { areaUlid.toString() } returns areaId
    every { area.isDefault } returns false
    every { area.name } returns "Green House"

    return AdminAreaFixture(integration, landPlayer, land, area, player, mainConfig, landId, areaId)
}

private data class MemberAreaFixture(
    val integration: LandsIntegration,
    val landPlayer: LandPlayer,
    val land: Land,
    val area: Area,
    val flag: NaturalFlag,
    val player: Player,
    val landId: String,
    val areaId: String,
)

private fun memberAreaFixture(): MemberAreaFixture {
    val actorId = UUID.randomUUID()
    val integration = mockk<LandsIntegration>()
    val registry = mockk<FlagRegistry>()
    val landPlayer = mockk<LandPlayer>()
    val land = mockk<Land>(relaxed = true)
    val area = mockk<Area>(moreInterfaces = arrayOf(Changeable::class), relaxed = true)
    val flag = mockk<NaturalFlag>()
    val landUlid = mockk<ULID>()
    val areaUlid = mockk<ULID>()
    val player = mockk<Player>(relaxed = true)
    val landId = "01KMEMBERLAND"
    val areaId = "01KMEMBERAREA"

    every { player.uniqueId } returns actorId
    every { integration.getLandPlayer(actorId) } returns landPlayer
    every { integration.flagRegistry } returns registry
    every { registry.getNatural("fire_spread") } returns flag
    every { flag.name } returns "fire_spread"
    every { flag.isActiveInWar } returns false
    every { landPlayer.lands } returns setOf(land)
    every { land.exists() } returns true
    every { land.ulid } returns landUlid
    every { landUlid.toString() } returns landId
    every { land.isTrusted(actorId) } returns true
    every { land.allAreas } returns listOf(area)
    every { area.ulid } returns areaUlid
    every { areaUlid.toString() } returns areaId
    every { area.isDefault } returns true

    return MemberAreaFixture(integration, landPlayer, land, area, flag, player, landId, areaId)
}
