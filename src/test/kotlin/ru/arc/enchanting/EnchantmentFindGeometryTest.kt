package ru.arc.enchanting

import com.google.gson.GsonBuilder
import io.kotest.core.spec.style.StringSpec
import io.kotest.matchers.shouldBe
import org.bukkit.block.BlockFace
import org.bukkit.Material
import org.joml.Vector3f
import java.nio.file.Files
import java.nio.file.Path

class EnchantmentFindGeometryTest : StringSpec({
    "one reward sprite projects from every stone face with its clasp and lid outside" {
        for (face in listOf(BlockFace.NORTH, BlockFace.EAST, BlockFace.SOUTH, BlockFace.WEST, BlockFace.UP, BlockFace.DOWN)) {
            val normal = Vector3f(face.modX.toFloat(), face.modY.toFloat(), face.modZ.toFloat())
            val pose = EnchantmentFindGeometry.mining(face, EnchantmentFindReward.LOOTBOX).single()
            // Opaque edge samples on the 32px arc:scifichest_4 image. The front cap is at Z = 8.5/16.
            fun depth(u: Float, v: Float) = Vector3f(u - 16f, 16f - v, 1f)
                .mul(pose.scale / 32f).rotate(pose.rotation).add(pose.offset).dot(normal)
            (depth(18f, 31f) in .45f..<.5f) shouldBe true
            (depth(20f, 18f) > .52f) shouldBe true
            (depth(15f, 2f) in 0.56f..0.75f) shouldBe true
            (Vector3f(0f, 0f, 1f).rotate(pose.rotation).dot(normal) > .9f) shouldBe true
        }

        System.getenv("ENCHANTMENT_FIND_PREVIEW_OUTPUT")?.let { destination ->
            fun export(poses: List<EnchantmentFindPose>) = poses.map { pose ->
                val angles = pose.rotation.getEulerAnglesXYZ(Vector3f())
                mapOf(
                    "x" to pose.offset.x, "y" to pose.offset.y, "z" to pose.offset.z,
                    "scale" to pose.scale,
                    "rotationX" to Math.toDegrees(angles.x.toDouble()),
                    "rotationY" to Math.toDegrees(angles.y.toDouble()),
                    "rotationZ" to Math.toDegrees(angles.z.toDouble()),
                )
            }
            val output = Path.of(destination)
            Files.createDirectories(output.parent)
            Files.writeString(output, GsonBuilder().setPrettyPrinting().create().toJson(mapOf(
                "source" to "EnchantmentFindGeometry and EnchantmentWorldCacheScene, reward stack in NONE context",
                "box" to "arc:scifichest_4",
                "surface" to EnchantmentWorldCacheScene.boxPose(),
                "surfaceCenterY" to EnchantmentWorldCacheScene.boxCenterY,
                "surfaceBlocks" to EnchantmentWorldCacheScene.baseParts().map { (material, transform) ->
                    mapOf("material" to material.name, "transform" to transform)
                },
                "mining" to export(EnchantmentFindGeometry.mining(BlockFace.NORTH, EnchantmentFindReward.LOOTBOX)),
                "farming" to export(EnchantmentFindGeometry.farming(EnchantmentFindGeometry.cropVisualTop(Material.WHEAT)!!, EnchantmentFindReward.LOOTBOX)),
                "shortCrop" to export(EnchantmentFindGeometry.farming(EnchantmentFindGeometry.cropVisualTop(Material.BEETROOTS)!!, EnchantmentFindReward.LOOTBOX)),
                "keyMining" to export(EnchantmentFindGeometry.mining(BlockFace.NORTH, EnchantmentFindReward.KEY)),
                "keyFarming" to export(EnchantmentFindGeometry.farming(EnchantmentFindGeometry.cropVisualTop(Material.WHEAT)!!, EnchantmentFindReward.KEY)),
                "keyFarmingWest" to export(EnchantmentFindGeometry.farming(EnchantmentFindGeometry.cropVisualTop(Material.WHEAT)!!, EnchantmentFindReward.KEY, BlockFace.WEST)),
            )))
        }
    }

    "crop props follow actual visible texture tops rather than collision heights" {
        val wheat = EnchantmentFindGeometry.cropVisualTop(Material.WHEAT)!!
        EnchantmentFindGeometry.cropVisualTop(Material.POTATOES)!! shouldBe wheat
        EnchantmentFindGeometry.cropVisualTop(Material.BEETROOTS)!! shouldBe 9f / 16f
        EnchantmentFindGeometry.cropVisualTop(Material.CARROTS)!! shouldBe 12f / 16f
        EnchantmentFindGeometry.cropVisualTop(Material.NETHER_WART)!! shouldBe 13f / 16f
        EnchantmentFindGeometry.cropVisualTop(Material.COCOA) shouldBe null
        EnchantmentFindGeometry.mining(BlockFace.NORTH, EnchantmentFindReward.KEY).size shouldBe 1
    }

    "the native daily key presents its broad side toward the exposed stone face" {
        for (face in listOf(BlockFace.NORTH, BlockFace.EAST, BlockFace.SOUTH, BlockFace.WEST, BlockFace.UP, BlockFace.DOWN)) {
            val normal = Vector3f(face.modX.toFloat(), face.modY.toFloat(), face.modZ.toFloat())
            val pose = EnchantmentFindGeometry.mining(face, EnchantmentFindReward.KEY).single()
            (Vector3f(1f, 0f, 0f).rotate(pose.rotation).dot(normal) > .9f) shouldBe true
        }
    }

    "crop finds keep their hanging height and face the harvested gap in all four directions" {
        for (face in listOf(BlockFace.NORTH, BlockFace.EAST, BlockFace.SOUTH, BlockFace.WEST)) {
            val normal = Vector3f(face.modX.toFloat(), 0f, face.modZ.toFloat())
            val pose = EnchantmentFindGeometry.farming(15f / 16f, EnchantmentFindReward.KEY, face).single()
            (Vector3f(1f, 0f, 0f).rotate(pose.rotation).dot(normal) > .9f) shouldBe true
            (pose.offset.dot(normal) > .19f) shouldBe true
            (kotlin.math.abs(pose.offset.y - .3075f) < .0001f) shouldBe true
            val box = EnchantmentFindGeometry.farming(9f / 16f, EnchantmentFindReward.LOOTBOX, face).single()
            (Vector3f(0f, 0f, 1f).rotate(box.rotation).dot(normal) > .9f) shouldBe true
            (box.offset.dot(normal) > .2f) shouldBe true
            (box.offset.y + box.scale * 14f / 32f > 9f / 16f - .5f) shouldBe true
        }
    }
})
