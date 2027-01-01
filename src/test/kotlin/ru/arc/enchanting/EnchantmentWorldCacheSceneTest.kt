package ru.arc.enchanting

import io.kotest.assertions.throwables.shouldThrow
import io.kotest.core.spec.style.StringSpec
import io.kotest.matchers.shouldBe
import io.mockk.every
import io.mockk.mockk
import io.mockk.verify
import org.bukkit.Location
import org.bukkit.Material
import org.bukkit.block.data.BlockData
import org.bukkit.entity.Display
import org.bukkit.entity.ItemDisplay
import org.bukkit.inventory.ItemStack
import ru.arc.paper.display.PacketBlockDisplay
import ru.arc.paper.display.PacketItemDisplay
import ru.arc.paper.display.PaperPacketDisplays
import ru.arc.paper.testing.MockBukkitTestRuntime
import kotlin.math.hypot

class EnchantmentWorldCacheSceneTest : StringSpec({
    "the reward clears the stone and stays inside the interaction even when viewed from above" {
        val parts = EnchantmentWorldCacheScene.baseParts()
        val stone = parts.single { it.first == Material.GILDED_BLACKSTONE }.second
        stone.translation.y shouldBe 0f
        for ((material, pose) in parts) {
            if (material == Material.AMETHYST_CLUSTER) pose.translation.y shouldBe stone.scale.y
            (pose.translation.x >= -.45f && pose.translation.x + pose.scale.x <= .45f) shouldBe true
            (pose.translation.z >= -.45f && pose.translation.z + pose.scale.z <= .45f) shouldBe true
            (pose.translation.y + pose.scale.y <= .9f) shouldBe true
        }
        val box = EnchantmentWorldCacheScene.boxPose()
        val center = EnchantmentWorldCacheScene.boxCenterY
        // The lowest opaque pixel is 15 texels below centre. The front cap is 1 texel forward.
        box.translation.lengthSquared() shouldBe 0f
        (center - hypot(15.0 * box.scale.y, box.scale.z.toDouble()) / 32.0 - stone.scale.y in 0.0..1e-4) shouldBe true
        (center + hypot(14.0 * box.scale.y, box.scale.z.toDouble()) / 32.0 <= .9) shouldBe true
        // The most distant opaque corner of the 32px image is 13 by 10 texels off-centre.
        (hypot(hypot(13f * box.scale.x, 10f * box.scale.y), box.scale.z) / 32f <= .45f) shouldBe true
    }

    "a surface cache displays the supplied item once and retires only its own four parts" {
        MockBukkitTestRuntime.open().use { paper ->
            val base = Location(paper.addSimpleWorld("find"), -2.5, 65.0, 3.5)
            val reward = ItemStack(Material.IRON_INGOT).apply { editMeta { it.setCustomModelData(73023) } }
            val displays = mockk<PaperPacketDisplays>()
            val item = mockk<PacketItemDisplay>(relaxed = true)
            val blocks = mutableListOf<Pair<Material, PacketBlockDisplay>>()
            val center = base.clone().add(0.0, EnchantmentWorldCacheScene.boxCenterY, 0.0)
            every { displays.spawnItem(center, reward) } returns item
            every { displays.spawnBlock(base, any()) } answers {
                mockk<PacketBlockDisplay>(relaxed = true).also { blocks += secondArg<BlockData>().material to it }
            }
            val scene = EnchantmentWorldCacheScene.spawn(displays, base, reward)
            verify(exactly = 1) {
                displays.spawnItem(center, reward)
                item.itemDisplayTransform = ItemDisplay.ItemDisplayTransform.NONE
                item.billboard = Display.Billboard.CENTER
                item.transformation = EnchantmentWorldCacheScene.boxPose()
            }
            blocks.map { it.first } shouldBe listOf(Material.GILDED_BLACKSTONE, Material.AMETHYST_CLUSTER, Material.AMETHYST_CLUSTER)
            scene.close()
            scene.close()
            verify(exactly = 1) { item.remove() }
            for ((_, part) in blocks) verify(exactly = 1) { part.remove() }
            verify(exactly = 0) { displays.closeAsync() }
        }
    }

    "an interrupted assembly leaves no partial scene" {
        MockBukkitTestRuntime.open().use { paper ->
            val base = Location(paper.addSimpleWorld("find"), .5, 65.0, .5)
            val displays = mockk<PaperPacketDisplays>()
            val item = mockk<PacketItemDisplay>(relaxed = true)
            val stone = mockk<PacketBlockDisplay>(relaxed = true)
            every { displays.spawnItem(any(), any()) } returns item
            every { displays.spawnBlock(any(), any()) } returns stone andThenThrows IllegalStateException("assembly")
            shouldThrow<IllegalStateException> {
                EnchantmentWorldCacheScene.spawn(displays, base, ItemStack(Material.IRON_INGOT))
            }.message shouldBe "assembly"
            verify(exactly = 1) {
                item.remove()
                stone.remove()
            }
        }
    }
})
