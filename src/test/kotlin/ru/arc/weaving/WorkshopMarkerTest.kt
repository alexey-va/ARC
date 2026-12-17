package ru.arc.weaving

import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.shouldBe
import org.bukkit.DyeColor
import org.bukkit.block.BlockFace
import org.joml.Vector3f
import kotlin.math.abs

class WorkshopMarkerTest : FunSpec({
    test("the diamond stays centred on the click and has a visible edge from every station bearing") {
        val point = WorkshopParts.pins(0)
        val marker = point.marker()
        for (facing in listOf(BlockFace.NORTH, BlockFace.EAST, BlockFace.SOUTH, BlockFace.WEST)) {
            val t = marker.transform(facing)
            val centre = t.leftRotation.transform(Vector3f(t.scale).mul(.5f)).add(t.translation)
            check(centre.length() < .00001)
            val outward = t.leftRotation.transform(Vector3f(0f, 0f, 1f))
            check(outward.x * facing.modX + outward.z * facing.modZ > .99999f)
            check(t.scale.z > .08f && t.scale.z < t.scale.x)
            val tip = t.leftRotation.transform(Vector3f(t.scale.x / 2, t.scale.y / 2, 0f))
            check(abs(tip.x) + abs(tip.z) < .00001 && tip.y in .09..point.size / 2)
        }
    }

    test("the radio grille and the drawer knob no longer cut through a mark on the panel behind them") {
        for ((id, fitted) in listOf("furnituresplus:radio" to 1, "furnituresplus:red_bedside_table" to 3)) {
            val plan = AssemblyPlan(id)
            val pose = WorkshopPose(assembly = plan, fitted = fitted)
            val raw = plan.steps[fitted].target
            val point = raw.frontContact(LoomType.ASSEMBLY, pose)
            val raised = AssemblyBench.moving(pose, DyeColor.CYAN).single { it.key == "fit/$fitted/1" }
            val front = raised.z + raised.depth / 2
            check(raw.z < front)
            check(point.z - point.marker().depth / 2 > front + .01)
            point.x shouldBe raw.x
            point.y shouldBe raw.y
        }
    }

    test("a recessed handle, a low foot and both vise contacts stay inside the intended click area") {
        for ((id, i) in listOf("royal:royal_vase_1" to 3, "arc:sun_window_cabinet" to 2)) {
            val plan = AssemblyPlan(id)
            val pose = WorkshopPose(assembly = plan, fitted = i)
            val raw = plan.steps[i].target
            val point = raw.frontContact(LoomType.ASSEMBLY, pose)
            check(maxOf(abs(point.x - raw.x), abs(point.y - raw.y), abs(point.z - raw.z)) < raw.size / 2)
            check(point.y - point.marker().height / kotlin.math.sqrt(2.0) > AssemblyBench.DECK)
            for (fitted in listOf(i, plan.steps.size)) {
                val lock = AssemblyBench.lock.frontContact(LoomType.ASSEMBLY, pose.copy(fitted = fitted))
                lock.y shouldBe AssemblyBench.lock.y
                check(lock.z - lock.marker().depth / 2 > .453)
            }
        }
    }

    test("the upper peg remains near the thread end and the plane stays on the board") {
        val pin = WorkshopParts.pins(5)
        val peg = pin.frontContact(LoomType.TABLE, WorkshopPose(pins = 5))
        check(peg.z in .0..(.5 * pin.size + pin.z))
        val plane = WorkshopParts.plane
        val tool = plane.frontContact(LoomType.CARPENTER, WorkshopPose(feed = -1f, clamp = 1f))
        tool.x shouldBe plane.x
        tool.y shouldBe plane.y
        check(tool.z - plane.z in .05..0.1)
    }
})
