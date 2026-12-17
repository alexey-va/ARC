package ru.arc.integrations.origin

import io.kotest.core.spec.style.StringSpec
import io.kotest.matchers.shouldBe
import io.kotest.matchers.nulls.shouldNotBeNull
import io.mockk.every
import io.mockk.mockk
import io.mockk.mockkObject
import io.mockk.slot
import io.mockk.verify
import org.bukkit.Location
import org.bukkit.Material
import org.bukkit.Particle
import org.bukkit.World
import org.bukkit.entity.Display
import org.bukkit.entity.ItemDisplay
import org.bukkit.entity.Player
import org.bukkit.inventory.ItemStack
import org.bukkit.util.Transformation
import org.joml.Vector3f
import ru.arc.BukkitPortalOriginGate
import ru.arc.PortalVisualStyle
import ru.arc.origin.api.ArcOriginPortalVisuals
import ru.arc.paper.display.PacketDisplayAudienceGroup
import ru.arc.paper.display.PacketItemDisplay
import ru.arc.paper.display.PaperPacketDisplays
import ru.arc.paper.display.PaperVisualAudience
import ru.arc.paper.display.VisualDetail
import ru.arc.paper.particle.PaperViewerParticles
import ru.arc.paper.testing.MockBukkitTestRuntime
import java.util.UUID
import java.util.concurrent.CompletableFuture

class OriginPortalSettingsTest : StringSpec({
    "permanent portals preserve style models, opening offset and bounded particle load" {
        val settings = originPortalSettings(request()).shouldNotBeNull()
        settings.defaultStyle shouldBe PortalVisualStyle.ASTRAL
        settings.itemIds[PortalVisualStyle.ORIGIN] shouldBe "arc:origin_gate"
        settings.itemIds[PortalVisualStyle.ASTRAL] shouldBe "arc:astral_gate"
        settings.itemIds[PortalVisualStyle.VOID] shouldBe "arc:void_gate"
        settings.entryTick shouldBe 12
        settings.openingDurationTicks shouldBe 1
        settings.openingSoundEnabled shouldBe false
        settings.height shouldBe 18.0f
        settings.suctionStreams shouldBe 8
        settings.suctionPointsPerStream shouldBe 4
    }

    "invalid style and dimensions fail before any entity can be spawned" {
        originPortalSettings(request(style = "missing")) shouldBe null
        originPortalSettings(request(height = Double.NaN)) shouldBe null
        originPortalSettings(request(height = 21.0)) shouldBe null
        originPortalSettings(request(models = mapOf("origin" to "arc:origin_gate"))) shouldBe null
    }

    "one permanent display keeps its anchor, neutral distant pose and per-viewer suction limits" {
        MockBukkitTestRuntime.open().use { paper ->
            val world: World = paper.addSimpleWorld("spawn")
            val center = Location(world, 4.0, 76.5, 5.0, 117f, 35f)
            val model = ItemStack(Material.PAPER)
            val owner = mockk<PaperPacketDisplays>()
            val particles = mockk<PaperViewerParticles>(relaxUnitFun = true)
            val group = mockk<PacketDisplayAudienceGroup>(relaxUnitFun = true)
            val display = mockk<PacketItemDisplay>(relaxUnitFun = true)
            val audience = slot<PaperVisualAudience>()
            val rest = slot<Transformation>()
            val poses = mutableListOf<Transformation>()
            val drain = CompletableFuture<Void>()
            val dust = mutableListOf<Player>()
            val core = mutableMapOf<Player, Int>()
            every { owner.createDetailGroup(capture(audience), any(), any(), capture(rest), any()) } returns group
            every { owner.spawnItem(any(), model) } returns display
            every { owner.closeAsync() } returns drain
            every { display.isValid } returns true
            every { display.transformation = capture(poses) } returns Unit
            every { particles.emit(any(), any(), any(), any(), any(), any(), any(), any(), any(), any()) } answers {
                when (arg<Particle>(2)) {
                    Particle.DUST_COLOR_TRANSITION -> {
                        check(arg<Any>(8) is Particle.DustTransition)
                        dust.add(firstArg())
                    }
                    Particle.REVERSE_PORTAL -> core[firstArg()] = arg(3)
                    else -> error("Unexpected portal particle")
                }
                Unit
            }

            mockkObject(BukkitPortalOriginGate, world) {
                every { BukkitPortalOriginGate.resolveItem(any(), PortalVisualStyle.ASTRAL) } returns model
                every { world.isChunkLoaded(any<Int>(), any<Int>()) } returns true
                every { world.rayTraceBlocks(any(), any(), any(), any(), any<Boolean>(), any()) } returns null
                val provider = OriginPortalVisualProvider(lazyOf(owner), lazyOf(particles))
                val gate = provider.open(center, request()).shouldNotBeNull()
                gate.gateSpawned() shouldBe true
                repeat(5) { gate.tick(it) shouldBe true }
                center.pitch shouldBe 35f
                val anchor = center.clone().apply { pitch = 0f }
                verify(exactly = 1) { owner.spawnItem(anchor, model) }
                verify {
                    display.audienceGroup = group
                    display.itemDisplayTransform = ItemDisplay.ItemDisplayTransform.FIXED
                    display.billboard = Display.Billboard.FIXED
                    display.brightness = Display.Brightness(15, 15)
                    display.viewRange = 2f
                }
                poses.single() shouldBe rest.captured
                rest.captured.scale shouldBe Vector3f(4f, 18f, 1f)
                rest.captured.translation shouldBe Vector3f()
                gate.updateScale(1.025f, 0.125)
                poses.last().scale shouldBe Vector3f(4f * 1.025f, 18f * 1.025f, 1f)
                poses.last().translation shouldBe Vector3f(0f, 0.125f, 0f)
                listOf(16.0, 32.0, 128.0, 128.01).map { audience.captured.atOffset(0.0, 0.0, it) } shouldBe
                    listOf(VisualDetail.FULL, VisualDetail.REDUCED, VisualDetail.STATIC, VisualDetail.HIDDEN)

                fun viewer(distance: Double, yaw: Float = 0f, sent: Boolean = true): Player {
                    val player = mockk<Player>()
                    every { player.uniqueId } returns UUID.randomUUID()
                    every { player.world } returns world
                    every { player.x } returns anchor.x
                    every { player.y } returns anchor.y
                    every { player.z } returns anchor.z - distance
                    every { player.eyeLocation } returns anchor.clone().add(0.0, 1.62, -distance).apply { this.yaw = yaw }
                    every { player.isChunkSent(any<Long>()) } returns sent
                    return player
                }
                val near = viewer(16.0)
                val middle = viewer(20.0)
                val capped = viewer(8.0)
                val full = listOf(near, middle, viewer(16.0, yaw = 180f), viewer(8.0, sent = false), viewer(33.0))
                val reduced = listOf(capped, viewer(40.0))
                gate.renderSuction(2, full, reduced)
                dust.groupingBy { it }.eachCount() shouldBe mapOf(near to 32)
                dust.clear()
                gate.renderSuction(12, full, reduced)
                dust.groupingBy { it }.eachCount() shouldBe mapOf(near to 32, middle to 8, capped to 8)
                core shouldBe mapOf(near to 6, middle to 2, capped to 2)

                gate.close()
                gate.close()
                gate.tick(13) shouldBe false
                gate.updateScale(1f)
                gate.renderSuction(16, full, reduced)
                dust.size shouldBe 48
                poses.size shouldBe 2
                verify(exactly = 1) { display.remove(); group.close() }
                provider.closeAsync() shouldBe drain
                verify(exactly = 1) { particles.close() }
                provider.open(center, request()) shouldBe null
                drain.complete(null)
            }
        }
    }

    "missing models and an unused provider never start a renderer" {
        MockBukkitTestRuntime.open().use { paper ->
            val provider = OriginPortalVisualProvider(lazy { error("unused displays") }, lazy { error("unused particles") })
            provider.open(Location(paper.addSimpleWorld("spawn"), 0.0, 64.0, 0.0), request()) shouldBe null
            provider.closeAsync().isDone shouldBe true
        }
    }
})

private fun request(
    style: String = "astral",
    height: Double = 18.0,
    models: Map<String, String> = mapOf("origin" to "arc:origin_gate", "astral" to "arc:astral_gate", "void" to "arc:void_gate"),
) = ArcOriginPortalVisuals.Settings(
    style, models, 4.0, height, 1.0, true, 10, 4, 6, 2, 2.0, 2.0, 1.0, 1.0, 6,
)
