package ru.arc.cosmetics

import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.shouldBe
import io.mockk.every
import io.mockk.mockk
import io.mockk.verify
import org.bukkit.GameMode
import org.bukkit.Location
import org.bukkit.Material
import org.bukkit.Server
import org.bukkit.attribute.Attribute
import org.bukkit.entity.ItemDisplay
import org.bukkit.entity.Player
import org.bukkit.entity.Pose
import org.bukkit.inventory.ItemStack
import org.bukkit.plugin.Plugin
import org.bukkit.util.Transformation
import ru.arc.core.Tasks
import ru.arc.core.TestTaskScheduler
import ru.arc.paper.display.PacketItemDisplay
import ru.arc.paper.display.PaperPacketDisplays
import ru.arc.paper.testing.MockBukkitTestRuntime
import java.util.UUID
import java.util.concurrent.CompletableFuture
import kotlin.math.abs

class CreativeHatsTest : FunSpec({
    test("only the Creative wearer receives the hat, walking and switching to the fox retain the attachment") {
        MockBukkitTestRuntime.open().use { paper ->
            val clock = TestTaskScheduler()
            Tasks.withScheduler(clock) {
                val world = paper.addSimpleWorld("studio")
                val owner = mockk<Player>()
                val bystander = mockk<Player>()
                val server = mockk<Server>()
                val plugin = mockk<Plugin>()
                val displays = mockk<PaperPacketDisplays>()
                val display = mockk<PacketItemDisplay>(relaxed = true)
                val poses = mutableListOf<Transformation>()
                var mode = GameMode.CREATIVE
                var choice: String? = "potion:300003"
                var feet = Location(world, 4.0, 60.0, 4.0)
                val cowboy = ItemStack(Material.POTION)
                val fox = ItemStack(Material.POTION)
                every { owner.uniqueId } returns UUID.randomUUID()
                every { owner.gameMode } answers { mode }
                every { bystander.gameMode } returns GameMode.SURVIVAL
                every { owner.isOnline } returns true
                every { owner.isDead } returns false
                every { owner.isInvisible } returns false
                every { owner.isSneaking } returns false
                every { owner.pose } returns Pose.STANDING
                every { owner.height } returns 1.8
                every { owner.location } answers { feet.clone() }
                every { owner.getAttribute(Attribute.SCALE) } returns null
                every { plugin.server } returns server
                every { server.onlinePlayers } returns listOf(owner, bystander)
                every { displays.spawnItem(any(), any()) } returns display
                every { display.transformation = capture(poses) } returns Unit
                every { displays.closeAsync() } returns CompletableFuture.completedFuture(null)
                val hats = CreativeHats(plugin, { choice }, { if (it == "potion:300003") cowboy else fox }) { displays }
                try {
                    repeat(40) {
                        feet = feet.clone().add(.3, 0.0, .1)
                        clock.tick()
                    }
                    poses.size shouldBe 1
                    verify(exactly = 1) {
                        displays.spawnItem(any(), refEq(cowboy))
                        display.isVisibleByDefault = false
                        display.itemDisplayTransform = ItemDisplay.ItemDisplayTransform.HEAD
                        display.showTo(owner)
                        display.attachTo(owner)
                    }
                    choice = "potion:400005"
                    feet.yaw = 35f
                    feet.pitch = 20f
                    clock.tick(5)
                    poses.size shouldBe 2
                    verify(exactly = 1) { display.itemStack = refEq(fox) }
                    verify(exactly = 0) {
                        owner.inventory
                        owner.addPassenger(any())
                        display.showTo(bystander)
                        display.remove()
                        display.teleport(any())
                    }
                    mode = GameMode.SURVIVAL
                    clock.tick()
                    verify(exactly = 1) { display.remove() }
                    mode = GameMode.CREATIVE
                    choice = null
                    clock.tick(6)
                    verify(exactly = 1) { displays.spawnItem(any(), any()) }
                } finally {
                    hats.closeAsync().join()
                }
                clock.timerCount() shouldBe 0
            }
        }
    }

    test("model follows the head pivot across crouch, scale, wraparound and abrupt turns") {
        val upright = HatPose(0f, 0f, 1f, 1.8f, false)
        val crouch = upright.copy(height = 1.5f, sneaking = true)
        val standingY = upright.transform().translation.y + upright.height
        val crouchingY = crouch.transform().translation.y + crouch.height
        (abs(standingY - 1.6415625f) < .0001f) shouldBe true
        (abs(standingY - crouchingY - .37109375f) < .0001f) shouldBe true
        val small = upright.copy(height = .9f, scale = .5f)
        (abs(small.transform().translation.y + small.height - standingY / 2) < .0001f) shouldBe true
        upright.copy(yaw = -179f).duration(upright.copy(yaw = 179f)) shouldBe 1
        upright.copy(pitch = 80f).duration(upright) shouldBe 0
        crouch.duration(upright) shouldBe 0
    }
})
