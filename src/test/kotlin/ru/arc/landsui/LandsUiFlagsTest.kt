package ru.arc.landsui

import io.kotest.core.spec.style.StringSpec
import io.kotest.matchers.shouldBe
import io.mockk.every
import io.mockk.mockk
import io.mockk.verify
import me.angeschossen.lands.api.LandsIntegration
import me.angeschossen.lands.api.applicationframework.util.ULID
import me.angeschossen.lands.api.flags.FlagRegistry
import me.angeschossen.lands.api.flags.enums.RoleFlagCategory
import me.angeschossen.lands.api.flags.type.Flags
import me.angeschossen.lands.api.flags.type.NaturalFlag
import me.angeschossen.lands.api.flags.type.RoleFlag
import me.angeschossen.lands.api.framework.holder.Changeable
import me.angeschossen.lands.api.land.Area
import me.angeschossen.lands.api.land.Land
import me.angeschossen.lands.api.player.LandPlayer
import me.angeschossen.lands.api.role.Role
import me.angeschossen.lands.api.role.enums.RoleType
import org.bukkit.entity.Player
import ru.arc.paper.testing.MockBukkitTestRuntime
import java.util.UUID
import java.util.concurrent.CompletableFuture
import java.util.function.Predicate

class LandsUiFlagsTest : StringSpec({
    "configured role actions show their native editability without exposing hidden or management flags" {
        MockBukkitTestRuntime.open().use {
            val f = FlagFixture()
            val harvest = f.roleFlag("harvest")
            val trample = f.roleFlag("trample_farmland", editable = false)
            val hidden = f.roleFlag("ender_pearl", display = false)
            val excluded = f.roleFlag("attack_player")
            val manage = f.roleFlag("player_trust")
            every { manage.category } returns RoleFlagCategory.MANAGEMENT
            every { f.registry.roleFlags } returns listOf(harvest, trample, hidden, excluded, manage)
            every { f.registry.getRole("trample_farmland") } returns trample

            f.service.roleRules(f.player, f.context, "role") shouldBe listOf(
                LandsUiRule("harvest", enabled = false, editable = true),
                LandsUiRule("trample_farmland", enabled = false, editable = false),
            )
            f.service.change(f.player, f.context, LandsUiChange.RoleFlag("role", "trample_farmland", false)) shouldBe
                LandsUiChangeResult.DENIED
            verify(exactly = 0) { f.role.toggleFlag(any()) }
        }
    }

    "a role flag hidden by a native event stays unchanged" {
        MockBukkitTestRuntime.open().use {
            val f = FlagFixture()
            val harvest = f.roleFlag("harvest")
            every { f.registry.getRole("harvest") } returns harvest
            every { f.roleEditing.isCancelled(any()) } answers {
                every { harvest.shouldDisplay(f.area, f.landPlayer) } returns false
                false
            }

            f.service.change(f.player, f.context, LandsUiChange.RoleFlag("role", "harvest", false)) shouldBe
                LandsUiChangeResult.DENIED

            verify(exactly = 0) { f.role.toggleFlag(any()) }
            verify(exactly = 0) { (f.role as Changeable).saveAndPublishToRedis() }
        }
    }

    "plant growth toggles only while visible and allowed by Lands" {
        MockBukkitTestRuntime.open().use {
            val f = FlagFixture()
            val growth = mockk<NaturalFlag>()
            var enabled = false
            every { f.registry.getNatural("plant_growth") } returns growth
            every { growth.name } returns "plant_growth"
            every { growth.isActiveInWar } returns false
            every { growth.isDisplay } returns true
            every { growth.shouldDisplay(f.area, f.landPlayer) } returns true
            every { growth.togglePermission } returns "lands.setting.plant_growth"
            every { f.player.hasPermission("lands.setting.plant_growth") } returns true
            every { f.area.hasRoleFlag(f.landPlayer, Flags.SETTING_EDIT_LAND, null, false) } returns true
            every { f.area.hasNaturalFlag(growth) } answers { enabled }
            every { f.area.toggleNaturalFlag(growth) } answers { enabled = !enabled; enabled }
            every { (f.area as Changeable).saveAndPublishToRedis() } returns CompletableFuture.completedFuture(null)

            f.service.change(f.player, f.context, LandsUiChange.NaturalFlag("plant_growth", false)) shouldBe
                LandsUiChangeResult.APPLIED

            every { growth.isDisplay } returns false
            f.service.change(f.player, f.context, LandsUiChange.NaturalFlag("plant_growth", true)) shouldBe
                LandsUiChangeResult.DENIED

            enabled shouldBe true
            verify(exactly = 1) { f.area.toggleNaturalFlag(growth) }
            verify(exactly = 1) { (f.area as Changeable).saveAndPublishToRedis() }
        }
    }
})

private class FlagFixture {
    val player = mockk<Player>()
    val landPlayer = mockk<LandPlayer>()
    val area = mockk<Area>(moreInterfaces = arrayOf(Changeable::class))
    val role = mockk<Role>(moreInterfaces = arrayOf(Changeable::class))
    val registry = mockk<FlagRegistry>()
    val roleEditing = mockk<LandsRoleEditing>()
    val context = LandsUiContext("land", LandsUiAccess.MEMBER, "area")
    val service: LandsUiManagementService

    init {
        val integration = mockk<LandsIntegration>()
        val land = mockk<Land>()
        val actorId = UUID.randomUUID()
        every { player.uniqueId } returns actorId
        every { integration.getLandPlayer(actorId) } returns landPlayer
        every { integration.flagRegistry } returns registry
        every { landPlayer.lands } returns setOf(land)
        every { land.ulid } returns ulid("land")
        every { land.exists() } returns true
        every { land.isTrusted(actorId) } returns true
        every { land.allAreas } returns listOf(area)
        every { area.ulid } returns ulid("area")
        every { area.isDefault } returns true
        every { area.roles } returns listOf(role)
        every { role.ulid } returns ulid("role")
        every { role.type } returns RoleType.NORMAL
        every { role.hasFlag(any()) } returns false
        every { roleEditing.canEdit(player, landPlayer, land, area, role, any()) } returns true
        service = LandsUiManagementService(integration, { it.name }, roleEditing)
    }

    fun roleFlag(key: String, editable: Boolean = true, display: Boolean = true): RoleFlag = mockk<RoleFlag>().also { flag ->
        every { flag.name } returns key
        every { flag.category } returns RoleFlagCategory.ACTION
        every { flag.isDisplay } returns display
        every { flag.shouldDisplay(area, landPlayer) } returns true
        every { flag.updatePredicate } returns Predicate<Role> { editable }
    }

    private fun ulid(value: String): ULID {
        val id = mockk<ULID>()
        every { id.toString() } returns value
        return id
    }
}
