package ru.arc.garden

import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.shouldBe
import io.mockk.every
import io.mockk.mockk
import io.mockk.verify
import org.bukkit.Location
import org.bukkit.Material
import org.bukkit.block.BlockFace
import org.bukkit.inventory.meta.PotionMeta
import org.joml.Vector3f
import ru.arc.paper.display.PacketBlockDisplay
import ru.arc.paper.display.PaperPacketDisplays
import ru.arc.paper.scene.ScenePart
import ru.arc.paper.testing.MockBukkitTestRuntime
import ru.arc.paper.testing.failOnUnsupportedMockBukkitOperation
import kotlin.math.abs

class BrewSceneTest : FunSpec({
    test("the top and bottom rails close both inside turns at every heading and stop at our cell boundary") {
        withBrewBase { base ->
            val angles = mapOf(BlockFace.SOUTH to 0f, BlockFace.WEST to 90f,
                BlockFace.NORTH to 180f, BlockFace.EAST to -90f)
            for ((front, yaw) in angles) for ((other, nextYaw) in angles) {
                val side = wallReturnSide(front, other)
                fun rails(origin: Location, turn: Int) = BrewSceneLayout(origin, BrewStation.COUNTER,
                    emptySet(), null, false, fittings = KitchenFittings(true, KitchenWall.HERBS), turn = WallReturn(turn, true))
                    .frame(0.0, 0, false, null).parts.associateBy { it.key }
                val main = rails(base.clone().apply { this.yaw = yaw }, side)
                if (other == front || other == front.oppositeFace) {
                    main.keys.none { it.startsWith("wall-turn-") } shouldBe true
                    continue
                }
                val next = rails(base.clone().add(front.direction).apply { this.yaw = nextYaw }, 0)
                fun extent(piece: ScenePart<String>, axis: BlockFace): Pair<Double, Double> {
                    val coords = (0..7).map { i ->
                        val v = piece.worldPoint(corner(i))
                        (v.x - base.x) * axis.modX + (v.z - base.z) * axis.modZ
                    }
                    return coords.min() to coords.max()
                }
                fun near(a: Double, b: Double) = (abs(a - b) < .00001) shouldBe true
                for (id in listOf("cornice", "sill", "board")) {
                    val part = main.getValue("wall-turn-$id")
                    val previous = main.getValue("wall-$id")
                    val following = next.getValue("wall-$id")
                    val (start, end) = extent(part, front)
                    near(start, extent(previous, front).second)
                    near(end, .5)
                    near(end, extent(following, front).first)
                    near(extent(part, other).first, extent(following, other).first)
                    near(extent(part, other).second, extent(following, other).second)
                    near(part.pose.location().y, following.pose.location().y)
                }
            }
        }
    }

    test("the operator side follows persisted Bukkit yaw and local links follow world neighbours") {
        withBrewBase { base ->
            val headings = mapOf(0f to BlockFace.SOUTH, 90f to BlockFace.WEST, 180f to BlockFace.NORTH,
                -180f to BlockFace.NORTH, -90f to BlockFace.EAST, 269f to BlockFace.EAST, 361f to BlockFace.SOUTH)
            for ((angle, front) in headings) {
                val facing = base.clone().apply { yaw = angle }
                val builder = BrewSceneBuilder(facing, BrewStation.KETTLE, setOf(front), null, false) { null }
                sides.filter(builder::linked) shouldBe listOf(BlockFace.SOUTH)
                val position = builder.at(0f, .5f, .5f)
                position.yaw shouldBe 0f
                val delta = position.subtract(base).toVector()
                (abs(delta.dot(front.direction) - .5) < .0001) shouldBe true
                facing.yaw shouldBe angle
            }
        }
    }

    test("the stone worktop meets the next section exactly even when the neighbour faces another way") {
        withBrewBase { base ->
            for (face in sides) {
                fun edge(at: Location, side: BlockFace): Float {
                    val layout = BrewSceneLayout(at, BrewStation.KETTLE, setOf(side), null, false) { null }
                    val slab = layout.frame(0.0, 0, false, null).parts.single { it.key == "cab-stone" }
                    val points = (0..7).map { slab.worldPoint(corner(it)) }
                    (abs(points.maxOf { it.y } - base.y - 1.08) < .0001) shouldBe true
                    return points.maxOf { it.x * side.modX + it.z * side.modZ }
                }
                val other = base.clone().add(face.direction).apply { yaw = -90f }
                (abs(edge(base, face) + edge(other, face.oppositeFace)) < .0001f) shouldBe true
            }
        }
    }

    test("each module stays within the connected face and keeps its part keys unique through an animation") {
        withBrewBase { base ->
            for (station in BrewStation.entries) {
                val recipe = BrewRecipe.WHISKEY.takeIf { station in it.stages }
                for (links in listOf(emptySet(), setOf(BlockFace.NORTH), setOf(BlockFace.SOUTH, BlockFace.EAST), sides)) {
                    val machine = BrewSceneLayout(base, station, links, recipe, false) { null }
                    for (tick in 0L..80L step 4) {
                        val frame = machine.frame(tick / 80.0, tick, tick < 8, tick)
                        frame.teleportTicks shouldBe 4
                        frame.parts.map { it.key }.distinct().size shouldBe frame.parts.size
                        for (part in frame.parts.filterIsInstance<ScenePart.Block<String>>()) {
                            for (i in 0..7) {
                                val p = part.worldPoint(corner(i))
                                val x = p.x - base.x
                                val z = p.z - base.z
                                val side = if (x > 0) BlockFace.EAST else BlockFace.WEST
                                val end = if (z > 0) BlockFace.SOUTH else BlockFace.NORTH
                                check(abs(x) <= (if (side in links) .5001 else .54) &&
                                    abs(z) <= (if (end in links) .5001 else .62) &&
                                    p.y - base.y in -.005..1.9601) { "$station ${part.key} @ $tick: $p" }
                            }
                        }
                    }
                }
            }
        }
    }

    test("only the final stage presents the recipe-coloured bottle and the action cue vanishes on completion") {
        withBrewBase { base ->
            for (recipe in BrewRecipe.entries) for (station in recipe.stages) {
                fun parts(done: Boolean, cue: Boolean) =
                    BrewSceneLayout(base, station, emptySet(), recipe, done) { null }
                        .frame(if (done) 1.0 else .5, 6, cue, null).parts
                parts(false, false).none { it.key == "cue" || it.key == "bottle" } shouldBe true
                parts(false, true).filterIsInstance<ScenePart.Text<String>>().single().text shouldBe GardenWaterCan.RMB
                val finished = parts(true, true)
                finished.none { it.key == "cue" } shouldBe true
                val bottle = finished.filterIsInstance<ScenePart.Item<String>>().singleOrNull { it.key == "bottle" }
                (bottle != null) shouldBe (recipe.stages.last() == station)
                if (bottle != null) {
                    bottle.item().type shouldBe Material.POTION
                    (bottle.item().itemMeta as PotionMeta).color?.asRGB() shouldBe recipe.color
                }
            }
        }
    }

    test("the ladle moves independently of the kettle and is removed once cooking stops") {
        withBrewBase { base ->
            val kettle = BrewSceneLayout(base, BrewStation.KETTLE, emptySet(), BrewRecipe.MEAD, false) { null }
            val early = kettle.frame(.05, 0, false, null).parts.associateBy { it.key }
            val later = kettle.frame(.92, 20, true, null).parts.associateBy { it.key }
            (early.getValue("ladle").pose != later.getValue("ladle").pose) shouldBe true
            early.getValue("bowl").pose shouldBe later.getValue("bowl").pose
            val idle = BrewSceneLayout(base, BrewStation.KETTLE, emptySet(), null, false) { null }
            idle.frame(0.0, 0, false, null).parts.none { it.key == "ladle" || it.key == "liquid" } shouldBe true
        }
    }

    test("foam, the receiving glass and the tankard fill from their floor without rebuilding the housing") {
        withBrewBase { base ->
            val vessels = mapOf(BrewStation.VAT to "brew", BrewStation.STILL to "distillate", BrewStation.CASK to "sample")
            for ((station, key) in vessels) {
                val machine = BrewSceneLayout(base, station, emptySet(), BrewRecipe.WHISKEY, false) { null }
                val start = machine.frame(.05, 0, false, null).parts.associateBy { it.key }
                val end = machine.frame(.91, 24, true, 8).parts.associateBy { it.key }
                val early = start.getValue(key)
                val late = end.getValue(key)
                (abs(early.worldPoint(Vector3f()).y - late.worldPoint(Vector3f()).y) < .0001f) shouldBe true
                (late.pose.transformation().scale.y > early.pose.transformation().scale.y) shouldBe true
                (start.getValue("cab-case") === end.getValue("cab-case")) shouldBe true
            }
        }
    }

    test("idle updates reuse packet handles and closing a station removes every handle exactly once") {
        withBrewBase { base ->
            val displays = mockk<PaperPacketDisplays>(relaxed = true)
            val handles = mutableListOf<PacketBlockDisplay>()
            every { displays.spawnBlock(any(), any()) } answers {
                mockk<PacketBlockDisplay>(relaxed = true) { every { isValid } returns true }.also(handles::add)
            }
            val scene = BrewScene(displays, base, BrewStation.KETTLE)
            scene.update(emptySet(), null, 0.0, false)
            val count = handles.size
            (count > 0) shouldBe true
            repeat(3) { scene.update(emptySet(), null, 0.0, false) }
            scene.close()
            scene.close()
            scene.update(emptySet(), null, 0.0, false)
            handles.size shouldBe count
            handles.forEach { handle -> verify(exactly = 1) { handle.remove() } }
        }
    }
})

private val sides = setOf(BlockFace.NORTH, BlockFace.EAST, BlockFace.SOUTH, BlockFace.WEST)

private fun corner(i: Int) = Vector3f((i and 1).toFloat(), (i shr 1 and 1).toFloat(), (i shr 2 and 1).toFloat())

private fun ScenePart<String>.worldPoint(local: Vector3f): Vector3f {
    val t = pose.transformation()
    val at = pose.location()
    return local.rotate(t.rightRotation).mul(t.scale).rotate(t.leftRotation).add(t.translation)
        .add(at.x.toFloat(), at.y.toFloat(), at.z.toFloat())
}

private fun withBrewBase(check: (Location) -> Unit) = failOnUnsupportedMockBukkitOperation {
    MockBukkitTestRuntime.open().use { paper ->
        check(Location(paper.addPlayer("Brewer").world, 20.5, 80.0, 1.5))
    }
}
