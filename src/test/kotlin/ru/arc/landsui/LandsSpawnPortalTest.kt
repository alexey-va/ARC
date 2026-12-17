package ru.arc.landsui

import io.kotest.core.spec.style.StringSpec
import io.kotest.matchers.shouldBe
import io.mockk.every
import io.mockk.mockk
import io.mockk.verify
import io.mockk.verifyOrder
import me.angeschossen.lands.api.LandsIntegration
import me.angeschossen.lands.api.applicationframework.util.ULID
import me.angeschossen.lands.api.configuration.Configuration
import me.angeschossen.lands.api.configuration.MainConfig
import me.angeschossen.lands.api.flags.type.Flags
import me.angeschossen.lands.api.flags.type.RoleFlag
import me.angeschossen.lands.api.land.Area
import me.angeschossen.lands.api.land.Land
import me.angeschossen.lands.api.player.LandPlayer
import net.kyori.adventure.text.Component
import net.kyori.adventure.text.minimessage.MiniMessage
import org.bukkit.Location
import org.bukkit.World
import org.bukkit.entity.Player
import ru.arc.PortalData
import ru.arc.blindnessTargets
import java.util.UUID

class LandsSpawnPortalTest : StringSpec({
    val spawnFlag = Flags::class.java.getField("SPAWN_TELEPORT")
    var original: Any? = null
    beforeSpec {
        original = spawnFlag.get(null)
        spawnFlag.set(null, mockk<RoleFlag>(relaxed = true))
    }
    afterSpec { spawnFlag.set(null, original) }

    "reopening never selects or teleports, only the owner's entry starts the native spawn command" {
        val f = SpawnFixture()
        f.open() shouldBe LandsUiChangeResult.DISPATCHED
        f.open() shouldBe LandsUiChangeResult.DISPATCHED
        f.placements shouldBe 2
        f.portal.requireEntry shouldBe true
        f.enter(mockk { every { uniqueId } returns UUID.randomUUID() })
        f.noCommand()
        f.enter()
        verify(exactly = 3) { f.integration.getLandPlayer(f.id) }
        verifyOrder {
            f.actor.setEditLand(f.land)
            f.owner.performCommand("lands spawn")
        }
        verify(exactly = 1) { f.owner.performCommand(any()) }
        verify(exactly = 0) { f.owner.sendMessage(any<Component>()) }
    }

    "only the owner gets the nearby blindness effect from a settlement gate" {
        val f = SpawnFixture()
        f.open()
        val center = Location(f.world, 4.0, 65.0, 4.0)
        val visitor = mockk<Player>()
        every { visitor.uniqueId } returns UUID.randomUUID()
        every { visitor.location } returns center
        every { f.owner.location } returns center
        val nearby = listOf(visitor, f.owner)
        f.portal.blindnessTargets(f.id, nearby, center, 2.0) shouldBe listOf(f.owner)
        PortalData().blindnessTargets(f.id, nearby, center, 2.0) shouldBe nearby
        PortalData(ownerAction = {}).blindnessTargets(f.id, nearby, center, 2.0) shouldBe nearby
        every { f.owner.location } returns Location(f.world, 6.0, 65.0, 4.0)
        f.portal.blindnessTargets(f.id, nearby, center, 2.0).isEmpty() shouldBe true
    }

    "a missing portal site never starts the command and ordinary portals retain their fallback" {
        val f = SpawnFixture()
        f.hasSpace = false
        f.open() shouldBe LandsUiChangeResult.DISPATCHED
        f.message("spawn-no-space")
        f.noCommand()
        PortalData().requireEntry shouldBe false
    }

    "both the Lands permission and land role are required again at entry" {
        val f = SpawnFixture()
        every { f.owner.hasPermission("lands.command.spawn") } returns false
        f.open() shouldBe LandsUiChangeResult.DENIED
        f.placements shouldBe 0
        every { f.owner.hasPermission("lands.command.spawn") } returns true
        f.open()
        every { f.area.hasRoleFlag(f.actor, Flags.SPAWN_TELEPORT, null, false) } returns false
        f.enter()
        f.message("management-denied")
        f.noCommand()

        val revoked = SpawnFixture()
        revoked.open()
        every { revoked.owner.hasPermission("lands.command.spawn") } returns false
        revoked.enter()
        revoked.message("management-denied")
        revoked.noCommand()
    }

    "lost membership and deleted areas cannot reuse the original selection" {
        val removed = SpawnFixture()
        removed.open()
        every { removed.land.isTrusted(removed.id) } returns false
        removed.enter()
        removed.message("spawn-unavailable")
        removed.noCommand()

        val deleted = SpawnFixture()
        deleted.open()
        every { deleted.land.allAreas } returns emptyList<Area>()
        deleted.enter()
        deleted.message("spawn-unavailable")
        deleted.noCommand()
    }

    "location mode rechecks the claim under the player on entry" {
        val f = SpawnFixture()
        every { f.config.getBoolean("general.edit-by-loc") } returns true
        every { f.integration.getLandByUnloadedChunk(f.world, 2, 4) } returns f.land
        f.open() shouldBe LandsUiChangeResult.DISPATCHED
        every { f.integration.getLandByUnloadedChunk(f.world, 2, 4) } returns null
        f.enter()
        f.message("spawn-unavailable")
        f.noCommand()
        f.open() shouldBe LandsUiChangeResult.STALE
        f.placements shouldBe 1
    }

    "a different world, disconnected owner, new login or inactive module invalidates entry" {
        val f = SpawnFixture()
        f.open()
        f.enter(mockk { every { uniqueId } returns f.id })
        every { f.owner.world } returns mockk<World>()
        f.enter()
        every { f.owner.world } returns f.world
        every { f.owner.isOnline } returns false
        f.enter()
        every { f.owner.isOnline } returns true
        f.active = false
        f.enter()
        f.noCommand()
    }

    "a rejected native command reports failure without a second teleport route" {
        val f = SpawnFixture()
        every { f.owner.performCommand("lands spawn") } returns false
        f.open()
        f.enter()
        f.message("action-failed")
        verify(exactly = 1) { f.owner.performCommand(any()) }
    }
})

private class SpawnFixture {
    val id: UUID = UUID.randomUUID()
    val integration = mockk<LandsIntegration>()
    val actor = mockk<LandPlayer>(relaxed = true)
    val land = mockk<Land>()
    val area = mockk<Area>()
    val owner = mockk<Player>(relaxed = true)
    val world = mockk<World>()
    val config = mockk<MainConfig>()
    val settings = LandsUiConfig.defaults()
    lateinit var portal: PortalData
    var active = true
    var hasSpace = true
    var placements = 0
    private val service = LandsUiManagementService(integration, { it.name }, openSpawnPortal = { player, enter ->
        openLandsSpawnPortal(player, settings, { active }, enter) { playerId, data ->
            playerId shouldBe id
            placements++
            if (hasSpace) portal = data
            hasSpace
        }
    })

    init {
        val landId = mockk<ULID>()
        val areaId = mockk<ULID>()
        val configuration = mockk<Configuration>()
        val position = mockk<Location>()
        every { owner.uniqueId } returns id
        every { owner.isOnline } returns true
        every { owner.world } returns world
        every { owner.location } returns position
        every { position.world } returns world
        every { position.blockX } returns 32
        every { position.blockZ } returns 64
        every { owner.hasPermission("lands.command.spawn") } returns true
        every { owner.performCommand("lands spawn") } returns true
        every { integration.configuration } returns configuration
        every { configuration.mainConfig } returns config
        every { config.hasValue("general.edit-by-loc") } returns true
        every { config.getBoolean("general.edit-by-loc") } returns false
        every { integration.getLandPlayer(id) } returns actor
        every { actor.lands } returns setOf(land)
        every { land.exists() } returns true
        every { land.ulid } returns landId
        every { landId.toString() } returns "land"
        every { land.isTrusted(id) } returns true
        every { land.defaultArea } returns area
        every { land.allAreas } returns listOf(area)
        every { area.ulid } returns areaId
        every { areaId.toString() } returns "area"
        every { area.hasRoleFlag(actor, Flags.SPAWN_TELEPORT, null, false) } returns true
    }

    fun open() = service.change(owner, LandsUiContext("land", LandsUiAccess.MEMBER, "area"), LandsUiChange.Spawn)

    fun enter(visitor: Player = owner) = portal.executeOwnerAction(id, visitor)

    fun noCommand() {
        verify(exactly = 0) { actor.setEditLand(any()) }
        verify(exactly = 0) { owner.performCommand(any()) }
    }

    fun message(key: String) {
        val expected = MiniMessage.miniMessage().deserialize(settings.text(key))
        verify(exactly = 1) { owner.sendMessage(expected) }
    }
}
