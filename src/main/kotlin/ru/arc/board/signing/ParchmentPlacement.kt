package ru.arc.board.signing

import org.bukkit.FluidCollisionMode
import org.bukkit.Location
import org.bukkit.World
import org.bukkit.block.Block
import org.bukkit.block.BlockFace
import org.bukkit.block.data.BlockData
import org.bukkit.block.data.type.Shelf
import org.bukkit.entity.Player
import org.bukkit.util.BoundingBox
import org.bukkit.util.Vector
import ru.arc.paper.actionpanel.ActionPanelGeometry
import ru.arc.paper.actionpanel.ActionPanelPlane
import ru.arc.paper.actionpanel.ActionPanelPoint
import ru.arc.paper.display.DisplayGeometry
import ru.arc.paper.scene.PaperSpatialSpace
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.round
import kotlin.math.sin

/** Fixed on a desk or standing on a shelf. Displays and hit tests use the same local axes. */
internal class ParchmentPlacement private constructor(
    private val center: Vector,
    private val yaw: Float,
    val pixel: Double,
    private val shelf: ShelfMount? = null,
) {
    private class ShelfMount(val face: BlockFace, val bottom: Double, val supports: Map<Block, BlockData>)

    private val right = Vector(-cos(Math.toRadians(yaw.toDouble())), 0.0, -sin(Math.toRadians(yaw.toDouble())))
    private val up = if (shelf == null) Vector(right.z, 0.0, -right.x) else Vector(0, 1, 0)
    private val normal = shelf?.face?.direction ?: Vector(0, 1, 0)
    private val clearance = ContractParchment.HEIGHT * pixel + MARGIN
    private val halfWidth = ContractParchment.WIDTH * pixel / 2
    private val halfDepth = ContractParchment.DEPTH * pixel / 2
    private val bounds = if (shelf == null) {
        BoundingBox.of(center, abs(right.x) * halfWidth + abs(up.x) * halfDepth + MARGIN,
            0.0, abs(right.z) * halfWidth + abs(up.z) * halfDepth + MARGIN)
            .expandDirectional(0.0, clearance, 0.0)
    } else {
        // Both contact faces are flush. Keep clearance only to the sides, above and towards the reader.
        BoundingBox.of(center.clone().setY(shelf.bottom), abs(normal.z) * (halfWidth + MARGIN), 0.0,
            abs(normal.x) * (halfWidth + MARGIN))
            .expandDirectional(normal.x * clearance, 2 * halfDepth + MARGIN, normal.z * clearance)
    }
    private val fields = listOf(true, false).map { customer ->
        ActionPanelPlane(customer, ActionPanelPoint(ContractParchment.signatureX(customer) * pixel,
            -ContractParchment.SIGN_Y * pixel, ContractParchment.TARGET_DEPTH * pixel),
            0f, ContractParchment.SIGN_W * pixel, ContractParchment.SIGN_H * pixel, true)
    }

    fun anchor(world: World?): Location = Location(world, center.x, center.y, center.z, yaw + 180f, if (shelf == null) -90f else 0f)

    val upright get() = shelf != null

    /** Locate the supporting block, even when the anchor lies exactly on a chunk boundary. */
    fun foot() = bounds.center.setY(bounds.minY - .001)

    fun unchanged() = shelf == null || shelf.supports.all { (block, state) -> block.blockData == state }

    fun distanceSquared(eye: Location) = eye.toVector().distanceSquared(center)
    fun closeEnough(eye: Location) = distanceSquared(eye) <= REACH * REACH

    /** A read-only invitation opens anywhere on the paper or its raised rollers, from the front only. */
    fun invitationHit(eye: Location, reach: Double): Vector? {
        fun local(v: Vector) = Vector(v.dot(right), -v.dot(up), v.dot(normal))
        val start = local(eye.toVector().subtract(center))
        if (start.z <= clearance || !reach.isFinite() || reach <= 0.0) return null
        start.multiply(1.0 / pixel)
        val ray = local(eye.direction)
        // A ray parallel to a box and exactly on its edge can produce a non-finite Bukkit hit.
        val distance = invitationBounds.asSequence().mapNotNull {
            it.rayTrace(start, ray, reach / pixel)?.hitPosition?.distance(start)?.takeIf(Double::isFinite)
        }.minOrNull() ?: return null
        return eye.toVector().add(eye.direction.multiply(distance * pixel))
    }

    fun samples() = DisplayGeometry.rectangleSamples(center.clone().add(normal.clone().multiply(.002)),
        right, up, halfWidth, if (upright) halfDepth - .002 else halfDepth)

    class Hit(val point: Vector, val blockedByRoller: Boolean)

    /** A miss or the other player's field is distinct from a line hidden by the page's own roller. */
    fun aim(eye: Location, customer: Boolean): Hit? {
        fun local(v: Vector) = ActionPanelPoint(v.dot(right), v.dot(up), v.dot(normal))
        val origin = local(eye.toVector().subtract(center))
        if (origin.z <= clearance) return null
        val direction = local(eye.direction)
        val ray = ActionPanelGeometry.nearestHit(origin, direction, fields, REACH, null) ?: return null
        if (ray.key != customer) return null
        // Convert to the same pixel coordinates as the displays (+Y down). Trace only up to the field.
        val start = Vector(origin.x / pixel, -origin.y / pixel, origin.z / pixel)
        val path = Vector(direction.x, -direction.y, direction.z)
        val blocked = rollerBounds.any { it.rayTrace(start, path, ray.distance / pixel) != null }
        return Hit(eye.toVector().add(eye.direction.multiply(ray.distance)), blocked)
    }

    /** Test the whole footprint, including seams between blocks. Corners alone miss a gap in the middle. */
    fun supported(boxes: List<BoundingBox>): Boolean {
        if (boxes.any { it.overlaps(bounds) }) return false
        if (!covered(bounds, boxes.filter { abs(it.maxY - bounds.minY) < EPS })) return false
        if (shelf == null) return true
        // Project the touching wall faces onto width × height, then check every seam just as for a table.
        fun wallFace(box: BoundingBox) = if (normal.z != 0.0)
            BoundingBox(box.minX, 0.0, box.minY, box.maxX, 0.0, box.maxY)
        else BoundingBox(box.minZ, 0.0, box.minY, box.maxZ, 0.0, box.maxY)
        val wall = boxes.filter {
            when (shelf.face) {
                BlockFace.NORTH -> abs(it.minZ - center.z) < EPS
                BlockFace.SOUTH -> abs(it.maxZ - center.z) < EPS
                BlockFace.WEST -> abs(it.minX - center.x) < EPS
                BlockFace.EAST -> abs(it.maxX - center.x) < EPS
                else -> false
            }
        }
        return covered(wallFace(bounds), wall.map(::wallFace))
    }

    private fun covered(bounds: BoundingBox, faces: List<BoundingBox>): Boolean {
        val tops = faces.filter { it.minX < bounds.maxX && it.maxX > bounds.minX }.sortedBy { it.minZ }
        val cuts = tops.flatMap { listOf(it.minX, it.maxX) }.filter { it > bounds.minX && it < bounds.maxX }
        return (cuts + bounds.minX + bounds.maxX).distinct().sorted().zipWithNext().all { (left, right) ->
            var covered = bounds.minZ
            for (box in tops) {
                if (box.minX > left || box.maxX < right || box.minZ > covered + EPS) continue
                covered = maxOf(covered, box.maxZ)
            }
            covered >= bounds.maxZ - EPS
        }
    }

    companion object {
        const val REACH = 3.0
        private const val EPS = 1e-6
        private const val MARGIN = .02
        private val rollerBounds = ContractParchment.rollers.values.flatten().map { part ->
            val at = Vector(part.x, part.y, part.z)
            when (part) {
                is ParchmentPart.Roller -> BoundingBox.of(at, part.w / 2, part.h / 2, part.d / 2)
                is ParchmentPart.Strip -> BoundingBox.of(at, part.w / 2, part.h / 2, 0.0)
                else -> error("Unsupported roller part ${part.key}")
            }
        }
        private val invitationBounds = rollerBounds + BoundingBox(-128.0, -96.0, 0.0, 128.0, 96.0, 1.8)

        /** Only the selected collision face can anchor a page. Adjacent level faces may extend the table. */
        fun fit(top: BoundingBox, yaw: Float, boxes: List<BoundingBox>): ParchmentPlacement? {
            val facing = round(yaw / 90f) * 90f
            val tops = boxes.filter { abs(it.maxY - top.maxY) < EPS }
            if (tops.isEmpty()) return null
            val left = tops.minOf { it.minX }
            val right = tops.maxOf { it.maxX }
            val front = tops.minOf { it.minZ }
            val back = tops.maxOf { it.maxZ }
            val northSouth = facing % 180f == 0f
            val selected = top.center
            for (width in listOf(2.50, 1.88, 1.60, 1.26, .94, .80, .58)) {
                val pixel = width / ContractParchment.WIDTH
                val depth = ContractParchment.DEPTH * pixel
                val xs = centers(selected.x, left, right, if (northSouth) width else depth)
                val zs = centers(selected.z, front, back, if (northSouth) depth else width)
                for (x in xs) for (z in zs) {
                    val page = ParchmentPlacement(Vector(x, top.maxY, z), facing, pixel)
                    if (page.supported(boxes)) return page
                }
            }
            return null
        }

        /** The clicked shelf and its neighbours carry the lower roller. Only the back wall supports the sheet. */
        fun fitShelf(top: BoundingBox, face: BlockFace, boxes: List<BoundingBox>, world: World? = null): ParchmentPlacement? {
            val yaw = when (face) {
                BlockFace.NORTH -> 0f
                BlockFace.EAST -> 90f
                BlockFace.SOUTH -> 180f
                BlockFace.WEST -> -90f
                else -> return null
            }
            val acrossX = face.modZ != 0
            val selected = floor(if (acrossX) top.centerX else top.centerZ).toInt()
            val wall = floor(if (acrossX) top.centerZ else top.centerX) + if (face.modX + face.modZ < 0) 1.0 else 0.0
            if (top.maxY != floor(top.maxY)) return null
            val bottom = top.maxY.toInt()
            fun position(along: Double, y: Double, outward: Double) = if (acrossX)
                Vector(along, y, wall + face.modZ * outward) else Vector(wall + face.modX * outward, y, along)

            for ((count, width) in listOf(3 to 2.50, 2 to 1.88, 1 to .94)) {
                val pixel = width / ContractParchment.WIDTH
                val height = pixel * ContractParchment.DEPTH
                val starts = (selected - count + 1..selected).sortedBy { abs(it + count / 2.0 - selected - .5) }
                for (start in starts) {
                    val center = position(start + count / 2.0, bottom + height / 2, 0.0)
                    val supports = mutableMapOf<Block, BlockData>()
                    if (world != null) {
                        if (bottom + ceil(height) > world.maxHeight) continue
                        for (i in start until start + count) {
                            val foot = position(i + .5, bottom - .5, .5).toLocation(world).block
                            val data = foot.blockData as? Shelf ?: break
                            if (data.facing != face) break
                            supports[foot] = data
                            for (dy in 0 until ceil(height).toInt()) {
                                val back = position(i + .5, bottom + dy + .5, -.5).toLocation(world).block
                                if (back.isEmpty || back.collisionShape.boundingBoxes.isEmpty()) break
                                supports[back] = back.blockData
                            }
                        }
                        if (supports.size != count * (1 + ceil(height).toInt())) continue
                    }
                    val page = ParchmentPlacement(center, yaw, pixel, ShelfMount(face, top.maxY, supports))
                    if (page.supported(boxes)) return page
                }
            }
            return null
        }

        // A click on the outside board should still find the centre seam on a 2×2 or 3×2 desk.
        // On a floor, keep the page over the chosen face. Never move it onto a neighbouring island.
        private fun centers(hit: Double, low: Double, high: Double, span: Double): List<Double> {
            val inset = span / 2 + MARGIN
            val min = low + inset
            val max = high - inset
            if (min > max) return emptyList()
            return listOf((min + max) / 2, hit.coerceIn(min, max), min, max)
                .distinct().filter { abs(it - hit) <= span / 2 + EPS }
        }
    }
}

/** No chunk loads. Only client-known, visible collision shapes can receive a signature. */
internal class SigningTable {
    private val space = PaperSpatialSpace()

    fun find(player: Player, clicked: Block): ParchmentPlacement? {
        val eye = player.eyeLocation
        val ray = eye.direction
        val end = eye.toVector().add(ray.clone().multiply(ParchmentPlacement.REACH))
        if (!space.known(player.world, BoundingBox.of(eye.toVector(), end).expand(.001), player)) return null
        val hit = player.world.rayTraceBlocks(eye, ray, ParchmentPlacement.REACH, FluidCollisionMode.NEVER, true) ?: return null
        if (hit.hitBlock != clicked || hit.hitBlockFace != BlockFace.UP) return null
        val point = hit.hitPosition
        // Leave enough height for the lowered eye to see and reach the signature as well.
        if (eye.y - point.y < .45) return null
        val top = shapes(clicked).firstOrNull {
            abs(it.maxY - point.y) < 1e-5 && point.x in it.minX..it.maxX && point.z in it.minZ..it.maxZ
        } ?: return null
        val shelf = clicked.blockData as? Shelf
        val boxes = nearby(player, clicked.x, clicked.y, clicked.z, 2, shelf != null) ?: return null
        val page = if (shelf != null) ParchmentPlacement.fitShelf(top, shelf.facing, boxes, player.world)
            else ParchmentPlacement.fit(top, eye.yaw, boxes)
        if (page == null) return null
        return page.takeIf { it.closeEnough(eye) && visible(player, it) }
    }

    fun valid(player: Player, page: ParchmentPlacement) = supported(player, page) && visible(player, page)

    fun supported(player: Player, page: ParchmentPlacement): Boolean {
        val at = page.foot()
        val radius = if (page.pixel * ContractParchment.WIDTH > 2.0) 2 else 1
        val boxes = nearby(player, at.blockX, at.blockY, at.blockZ, radius, page.upright) ?: return false
        return page.unchanged() && page.supported(boxes)
    }

    fun sees(player: Player, target: Vector) = space.rayClear(player, player.eyeLocation.toVector(), target)

    fun visible(player: Player, page: ParchmentPlacement) =
        space.visible(player, player.eyeLocation.toVector(), page.samples(), 0.0)

    private fun nearby(player: Player, x: Int, y: Int, z: Int, radius: Int, upright: Boolean): List<BoundingBox>? {
        val world = player.world
        val low = maxOf(world.minHeight, y - 1)
        val high = minOf(world.maxHeight - 1, y + if (upright) 2 else 1)
        val area = BoundingBox(x.toDouble() - radius, low.toDouble(), z.toDouble() - radius,
            x + radius + 1.0, high + .999, z + radius + 1.0)
        if (!space.known(world, area, player)) return null
        return buildList {
            for (i in x - radius..x + radius) for (j in low..high) for (k in z - radius..z + radius) {
                val block = world.getBlockAt(i, j, k)
                if (block.isEmpty) continue
                val shapes = shapes(block)
                if (shapes.isEmpty()) {
                    // Plants, liquids and other non-solid decorations above a table are not blank air.
                    if (j > y) add(BoundingBox.of(block))
                } else addAll(shapes)
            }
        }
    }

    private fun shapes(block: Block) = block.collisionShape.boundingBoxes.map {
        it.clone().shift(block.x.toDouble(), block.y.toDouble(), block.z.toDouble())
    }
}
