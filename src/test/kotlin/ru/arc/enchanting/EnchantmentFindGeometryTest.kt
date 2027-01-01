package ru.arc.enchanting

import com.google.gson.GsonBuilder
import io.kotest.core.spec.style.StringSpec
import io.kotest.matchers.shouldBe
import org.bukkit.block.BlockFace
import org.bukkit.Material
import org.joml.Vector3f
import java.nio.file.Files
import java.nio.file.Path

// Opaque columns of the 32×32 arc:scifichest_4 texture, starting at row 2.
private val boxPixels = buildList {
    val rows = listOf(
        13..16, 12..19, 11..22, 10..25, 9..27, 8..28, 7..29, 6..29, 5..29, 4..29,
        3..29, 3..29, 3..29, 3..29, 3..29, 3..29, 3..29, 3..29, 3..29,
        3..28, 3..27, 3..26, 3..25, 3..24, 5..23, 7..22, 12..21, 14..20, 17..19,
    )
    rows.forEachIndexed { index, columns ->
        val y = index + 2
        for (x in columns) if (y != 27 || x !in 10..11) add((x + .5f) to (y + .5f))
    }
}

class EnchantmentFindGeometryTest : StringSpec({
    "six small reward items spread across each stone face with at least half of each buried" {
        boxPixels.size shouldBe 594
        for (face in listOf(BlockFace.NORTH, BlockFace.EAST, BlockFace.SOUTH, BlockFace.WEST, BlockFace.UP, BlockFace.DOWN)) {
            val normal = Vector3f(face.modX.toFloat(), face.modY.toFloat(), face.modZ.toFloat())
            val poses = EnchantmentFindGeometry.mining(face, EnchantmentFindReward.LOOTBOX)
            poses.size shouldBe 6
            // The opaque part of arc:scifichest_4 spans 27 columns in the 32-pixel texture.
            poses.all { it.scale * 27f / 32f in .14f..0.19f } shouldBe true
            val centres = poses.map { Vector3f(it.offset).fma(-it.offset.dot(normal), normal) }
            (centres.minOf { it.length() } in .145f..0.22f) shouldBe true
            for (axis in 0..2) {
                if (normal[axis] != 0f) continue
                (centres.minOf { it[axis] } in -.39f..-.33f) shouldBe true
                (centres.maxOf { it[axis] } in .33f..0.39f) shouldBe true
            }
            for (i in centres.indices) for (j in 0 until i) {
                (centres[i].distance(centres[j]) > .28f) shouldBe true
            }
            val directions = poses.map { pose ->
                // Opaque samples on arc:scifichest_4. Each generated cap is 1/32 from the mid-plane.
                fun depth(u: Float, v: Float, z: Float = 1f) = Vector3f(u - 16f, 16f - v, z)
                    .div(32f).mul(pose.itemScale()).rotate(pose.rotation).add(pose.offset).dot(normal)
                val visible = boxPixels.count { (u, v) -> depth(u, v) > .5f }
                (visible.toFloat() / boxPixels.size in .35f..0.5f) shouldBe true
                // Every pixel has the same symmetric thickness. Its centre determines the
                // midpoint of the two depth extremes, which must stay behind the stone.
                val middle = boxPixels.map { (u, v) -> depth(u, v, 0f) }
                ((middle.max() + middle.min()) / 2f <= .5f) shouldBe true
                (depth(15f, 2f) > .51f) shouldBe true
                (maxOf(depth(23f, 19f), depth(5.5f, 19f)) > .505f) shouldBe true
                (pose.itemScale().z / pose.scale in 2f..2.5f) shouldBe true
                Vector3f(0f, 0f, 1f).rotate(pose.rotation)
            }
            directions.all { it.dot(normal) in .5f..0.95f } shouldBe true
            directions.any { a -> directions.any { b -> a.dot(b) < .4f } } shouldBe true
        }

        System.getenv("ENCHANTMENT_FIND_PREVIEW_OUTPUT")?.let { destination ->
            fun export(poses: List<EnchantmentFindPose>) = poses.map { pose ->
                val angles = pose.rotation.getEulerAnglesXYZ(Vector3f())
                mapOf(
                    "x" to pose.offset.x, "y" to pose.offset.y, "z" to pose.offset.z,
                    "scale" to pose.scale, "scaleZ" to pose.itemScale().z,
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
            pose.itemScale() shouldBe Vector3f(pose.scale)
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
            box.itemScale() shouldBe Vector3f(box.scale)
            (Vector3f(0f, 0f, 1f).rotate(box.rotation).dot(normal) > .9f) shouldBe true
            (box.offset.dot(normal) > .2f) shouldBe true
            (box.offset.y + box.scale * 14f / 32f > 9f / 16f - .5f) shouldBe true
        }
    }
})
