package ru.arc.backpacks

import net.kyori.adventure.text.Component
import net.kyori.adventure.text.format.NamedTextColor
import net.kyori.adventure.text.format.TextColor
import org.bukkit.Bukkit
import org.bukkit.Color
import org.bukkit.Location
import org.bukkit.Material
import org.bukkit.World
import org.bukkit.attribute.Attribute
import org.bukkit.block.Block
import org.bukkit.block.BlockFace
import org.bukkit.entity.Display
import org.bukkit.entity.Interaction
import org.bukkit.entity.LivingEntity
import org.bukkit.entity.Player
import org.bukkit.entity.Pose
import org.bukkit.inventory.ItemStack
import org.bukkit.plugin.Plugin
import org.bukkit.util.BoundingBox
import org.bukkit.util.Transformation
import org.bukkit.util.Vector
import org.joml.Quaternionf
import org.joml.Vector3f
import ru.arc.ARC
import ru.arc.core.BudgetedTaskQueue
import ru.arc.core.LifecycleTaskScope
import ru.arc.cosmetics.WardrobeVisibility
import ru.arc.paper.display.PacketBlockDisplay
import ru.arc.paper.display.PacketItemDisplay
import ru.arc.paper.display.PacketTextDisplay
import ru.arc.paper.display.PaperPacketDisplays
import ru.arc.playerseat.PlayerSeatModule
import ru.arc.playerseat.SEATED_SCALE
import ru.arc.playerseat.SeatPassengerView
import ru.arc.ui.ControlIcons
import java.util.UUID
import java.util.concurrent.CancellationException
import java.util.concurrent.CompletableFuture
import java.util.logging.Level
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.hypot
import kotlin.math.min
import kotlin.math.sin

internal class BackpackDisplays(
    private val plugin: Plugin,
    private val items: BackpackItems,
    private val work: BudgetedTaskQueue,
    private val seatViewFor: (Player) -> SeatPassengerView?,
    createDisplays: () -> PaperPacketDisplays = { PaperPacketDisplays(plugin, "wearable-backpacks", work) },
) {
    constructor(plugin: ARC, items: BackpackItems) : this(plugin, items, plugin.nativeWork, PlayerSeatModule::viewFor)

    private val tasks = LifecycleTaskScope()
    private val worn = mutableMapOf<UUID, Worn>()
    private var frame: CompletableFuture<Unit>? = null

    init {
        tasks.runTimer(1L, 1L) {
            if (worn.isEmpty() || frame?.isDone == false) return@runTimer
            val pending = worn.values.toList().iterator()
            frame = work.submit({ pending.hasNext() }) {
                val wearer = pending.next()
                if (worn[wearer.player.uniqueId] === wearer) wearer.update()
                !pending.hasNext()
            }
        }
    }

    // Queue poses before Core's same-tick capture drains the shared native work budget.
    private val displays = createDisplays()

    fun wear(player: Player, kind: BackpackKind?, position: BackpackPosition) {
        val previous = worn[player.uniqueId]
        if (previous?.player === player && kind != null && previous.kind.design == kind.design && previous.position == position) {
            previous.kind = kind
            previous.update()
            return
        }
        worn.remove(player.uniqueId)?.remove()
        if (kind == null) return
        val model = items.wornModel(kind.design, position) ?: return
        val location = player.location.apply { yaw = 0f; pitch = 0f }
        val display = displays.spawnItem(location, model)
        display.pauseWhenNotObserved = false
        // Establish the native relation before any fallible pose/wardrobe lookup.
        if (position != BackpackPosition.TRAIL) display.attachTo(player)
        val ownerDisplay = if (position == BackpackPosition.BACK || position == BackpackPosition.FRONT) {
            display.hideFrom(player)
            displays.spawnItem(location, model).apply {
                isVisibleByDefault = false
                showTo(player)
                pauseWhenNotObserved = false
                attachTo(player)
            }
        } else null
        val trail = if (position == BackpackPosition.TRAIL) {
            display.teleportDuration = 2
            display.interpolationDuration = 2
            val rope = Material.STRIPPED_SPRUCE_WOOD.createBlockData()
            Trail(List(2) { displays.spawnBlock(location, rope).apply {
                pauseWhenNotObserved = false
                teleportDuration = 2
                interpolationDuration = 2
            } })
        } else null
        // An appearance/position change replaces the displays, not the walking player.
        val torso = previous?.torsoFor(player) ?: BackpackTorso()
        val wearer = Worn(player, kind, position, display, ownerDisplay, trail, torso)
        worn[player.uniqueId] = wearer
        wearer.update()
    }

    fun resetMotion(player: Player) {
        worn[player.uniqueId]?.resetMotion()
    }

    fun swing(player: Player) {
        worn[player.uniqueId]?.torso?.swing(Bukkit.getCurrentTick())
    }

    fun showJaw(player: Player, placed: Placed?, open: Boolean) {
        if (placed != null) {
            items.displayModel(BackpackDesign.MIMIC, BackpackPosition.BACK, open)?.let(placed::setModel)
            return
        }
        val wearer = worn[player.uniqueId]?.takeIf { it.player === player && it.kind.design == BackpackDesign.MIMIC } ?: return
        val model = items.displayModel(BackpackDesign.MIMIC, wearer.position, open) ?: return
        wearer.setModel(model)
        wearer.trail?.jawOpen = open
    }

    fun place(support: Block, surface: Location, kind: BackpackKind, facing: Float, owner: Player): Placed? {
        val model = items.model(kind.design) ?: return null
        val fit = kind.design.fit
        val size = kind.tier.displayScale
        val at = surface.clone().apply { y += fit.groundY * size; yaw = 0f; pitch = 0f }
        val hitbox = support.world.spawn(surface, Interaction::class.java) {
            it.isPersistent = false
            it.interactionWidth = BASE_HITBOX * size
            it.interactionHeight = BASE_HITBOX * size
            it.isResponsive = true
        }
        if (!hitbox.isValid) {
            hitbox.remove()
            return null
        }
        var display: PacketItemDisplay? = null
        val hints = mutableListOf<PacketTextDisplay>()
        val position = surface.clone().add(0.0, kind.groundHintY, 0.0)
        fun hint(text: Component, everyone: Boolean = false): PacketTextDisplay {
            return displays.spawnText(position, text).apply {
                hints.add(this)
                isVisibleByDefault = everyone
                viewRange = 6f / 64f
                billboard = Display.Billboard.CENTER
                brightness = Display.Brightness(15, 15)
                backgroundColor = Color.fromARGB(184, 28, 23, 21)
                isShadowed = true
                transformation = Transformation(Vector3f(), Quaternionf(), Vector3f(0.55f), Quaternionf())
            }
        }
        return try {
            display = displays.spawnItem(at, model)
            display.transformation = fit.transform(Vector3f(), facing, size)
            val label = groundOwner(owner.name)
            val publicLabel = hint(label, everyone = true).apply { hideFrom(owner) }
            hint(ownerHint(label)).showTo(owner)
            val pickup = hint(adminHint(label))
            Placed(support, surface, kind, facing, hitbox, display, hints, publicLabel, pickup).apply {
                updateCollectors(owner.uniqueId, Bukkit.getOnlinePlayers().filter { it.canCollectOtherBackpacks() }.map { it.uniqueId }.toSet())
            }
        } catch (failure: Exception) {
            hints.forEach { it.remove() }
            display?.remove()
            hitbox.remove()
            throw failure
        }
    }

    fun close(): CompletableFuture<Void> {
        tasks.close()
        worn.clear()
        return displays.closeAsync()
    }

    internal class Placed(
        val support: Block,
        private val surface: Location,
        private val kind: BackpackKind,
        val facing: Float,
        val hitbox: Interaction,
        private val display: PacketItemDisplay,
        private val hints: List<PacketTextDisplay>,
        private val publicLabel: PacketTextDisplay,
        private val pickup: PacketTextDisplay,
    ) {
        private var collectors = emptySet<UUID>()

        fun updateCollectors(owner: UUID, admins: Set<UUID>) {
            for (id in collectors) if (id != owner && id !in admins) {
                pickup.hideFrom(id)
                publicLabel.showTo(id)
            }
            for (id in admins) if (id != owner && id !in collectors) {
                publicLabel.hideFrom(id)
                pickup.showTo(id)
            }
            collectors = admins
        }

        fun setModel(model: ItemStack) {
            display.itemStack = model
        }

        fun stillSupported(): Boolean = hitbox.isValid && surface == groundSurface(support, kind)

        fun inReach(player: Player): Boolean {
            if (player.world !== surface.world || !hitbox.isValid) return false
            val box = hitbox.boundingBox
            val eye = player.eyeLocation
            val nearest = Location(player.world, eye.x.coerceIn(box.minX, box.maxX),
                eye.y.coerceIn(box.minY, box.maxY), eye.z.coerceIn(box.minZ, box.maxZ))
            return eye.distanceSquared(nearest) <= 25.0 && player.hasLineOfSight(nearest)
        }

        fun remove() {
            hints.forEach { it.remove() }
            hitbox.remove()
            display.remove()
        }
    }

    private inner class Worn(val player: Player, var kind: BackpackKind, val position: BackpackPosition,
                             val display: PacketItemDisplay, val ownerDisplay: PacketItemDisplay?, val trail: Trail?,
                             val torso: BackpackTorso) {
        private var previous: WornPose? = null
        private var previousWorld: UUID? = null
        private var previousVehicle: Int? = null
        private var lastSampleTick = 0
        private var failed = false
        private val audience = WornBackpackAudience(player, position)
        private val group = displays.createAudienceGroup { !failed && audience.allows(it) }
        private var miniature: PacketItemDisplay? = null

        init {
            display.audienceGroup = group
            ownerDisplay?.audienceGroup = group
            trail?.rope?.forEach { it.audienceGroup = group }
        }

        fun torsoFor(wearer: Player) = torso.takeIf { player === wearer && previousWorld == wearer.world.uid }

        fun resetMotion() {
            previous = null
            torso.reset()
        }

        fun setModel(model: ItemStack) {
            display.itemStack = model
            ownerDisplay?.itemStack = model
            miniature?.itemStack = model
        }

        fun update() {
            if (!player.isOnline || player.isDead) return
            try {
                updatePose()
                failed = false
            } catch (failure: RuntimeException) {
                if (failure is CancellationException) throw failure
                // A failed step would otherwise discard every later wearer in this budgeted frame.
                // Withhold incomplete poses and retry from current state on the next normal sweep.
                resetMotion()
                if (!failed) plugin.logger.log(Level.WARNING, "Could not update a worn backpack pose", failure)
                failed = true
            }
        }

        private fun updatePose() {
            val scale = (player.getAttribute(Attribute.SCALE)?.value ?: 1.0).toFloat()
            val crouch = player.pose == Pose.SNEAKING
            val world = player.world.uid
            val vehicle = player.vehicle
            val tick = Bukkit.getCurrentTick()
            // Keep tracking the wearer even when a temporary head or trail model has its own rotation.
            if (vehicle != null || (previousWorld != null && previousWorld != world)) torso.reset()
            val walkingYaw = if (vehicle == null) torso.sample(player.location, player.bodyYaw, player.isBlocking, tick) else null
            if (trail != null) {
                previousWorld = world
                trail.update(player, kind, display, scale, crouch)
                return
            }
            audience.refresh()
            val seat = seatViewFor(player)
            // The client uses the actual living vehicle for torso yaw. Only ARC seats shrink
            // the passenger for the player(s) carrying them.
            val vehicleId = vehicle?.entityId
            val before = previous.takeIf { previousWorld == world && previousVehicle == vehicleId }
            val pose = wornPose(player, position, kind.tier, scale, crouch, vehicle as? LivingEntity, before, walkingYaw)
            val carriers = if (scale > SEATED_SCALE.toFloat()) seat?.carriersOf(player).orEmpty() else emptySet()
            // A stationary rider can acquire a new carrier without changing pose.
            val entering = updateCarriers(carriers)
            val missedSample = tick - lastSampleTick !in 0..1
            lastSampleTick = tick
            if (pose == before && !entering) return
            val duration = if (missedSample) 0 else pose.interpolationFrom(before)
            display.interpolationDuration = duration
            display.transformation = kind.wearTransform(position, pose)
            ownerDisplay?.let {
                it.interpolationDuration = duration
                it.transformation = kind.wearTransform(position, pose, selfView = true)
            }
            miniature?.let {
                it.interpolationDuration = if (entering) 0 else duration
                it.transformation = kind.wearTransform(position, pose.forSeat())
            }
            previous = pose
            previousWorld = world
            previousVehicle = vehicleId
        }

        private fun updateCarriers(carriers: Set<UUID>): Boolean {
            if (audience.carriers == carriers) return false
            // Replacing a gate invalidates a sliced Core capture for both sizes of this rider.
            val old = miniature
            old?.audienceGroup?.close()
            if (carriers.isEmpty()) {
                old?.remove()
                miniature = null
                audience.carriers = emptySet()
                return false
            }
            val small = old ?: displays.spawnItem(player.location.apply { yaw = 0f; pitch = 0f }, display.itemStack).apply {
                pauseWhenNotObserved = false
                attachTo(player)
            }
            small.audienceGroup = displays.createAudienceGroup { !failed && audience.allows(it, miniature = true) }
            miniature = small
            audience.carriers = carriers
            return old == null
        }

        fun remove() {
            group.close()
            miniature?.audienceGroup?.close()
            miniature?.remove()
            ownerDisplay?.remove()
            display.remove()
            trail?.remove()
        }
    }

    private class Trail(val rope: List<PacketBlockDisplay>) {
        private var previous: Location? = null
        private var lastFeet: Location? = null
        private var lastShape: Triple<BackpackTier, Float, Boolean>? = null
        private var lastYaw: Float? = null
        private var settling = false
        private var lastTick: Int? = null
        private var idle = 0
        private var hopTicks = 0
        var jawOpen = false
            set(value) {
                if (field == value) return
                field = value
                lastShape = null // Reattach to the moving handle even if the player is idle.
            }

        fun update(player: Player, kind: BackpackKind, display: PacketItemDisplay, scale: Float, crouch: Boolean) {
            val shape = Triple(kind.tier, scale, crouch)
            val tick = Bukkit.getCurrentTick()
            if (shape == lastShape && tick == lastTick) return
            lastTick = tick
            val feet = player.location.apply { yaw = player.bodyYaw; pitch = 0f }
            if (!settling && feet == lastFeet && shape == lastShape && ++idle < 20) return
            idle = 0
            lastShape = shape
            lastFeet = feet
            val anchor = previous?.takeIf { it.isWorldLoaded && it.world === feet.world && it.distanceSquared(feet) < 64.0 }
            val target = trailingPoint(feet, anchor, scale)
            val candidate = pullToward(anchor, target)
            val fit = kind.design.fit
            val factor = kind.tier.displayScale
            val facing = Math.toDegrees(atan2(candidate.x - feet.x, feet.z - candidate.z)).toFloat()
            val yaw = followYaw(if (anchor == null) null else lastYaw, facing)
            val pose = kind.trailPose(yaw, jawOpen)
            val floor = trailFloor(candidate, feet.y, pose)
            display.isVisibleByDefault = floor != null
            rope.forEach { it.isVisibleByDefault = floor != null }
            if (floor == null) {
                // Keep the tether direction across a short obstruction rather than resetting behind the player.
                previous = candidate
                lastYaw = null
                settling = false
                return
            }
            // The mimic hops only while being pulled. Keep collision and movement on the floor,
            // and lift both the visual and its tether for the same short arc.
            val hop = if (kind.design == BackpackDesign.MIMIC) {
                val moving = anchor != null && hypot(floor.x - anchor.x, floor.z - anchor.z) > .025
                hopTicks = nextMimicStep(hopTicks, moving)
                mimicLift(hopTicks) * factor
            } else 0.0
            previous = floor
            lastYaw = yaw
            settling = hopTicks != 0 || candidate !== target || abs(Location.normalizeYaw(yaw - facing)) > .01f
            // Strapless meshes pivot at the sole, with the decorated side facing away from the player.
            val pivot = if (hop > 0 && hasClearance(floor, pose.halfX, pose.halfZ, pose.height + hop)) {
                floor.clone().add(0.0, hop, 0.0)
            } else floor
            display.teleport(pivot)
            display.transformation = fit.transform(Vector3f(), yaw, factor)

            val hand = Vector3f(-0.31f, if (crouch) 0.87f else 1.02f, -0.05f).mul(scale).rotateY(radians(-feet.yaw))
            val from = feet.toVector().add(Vector(hand.x, hand.y, hand.z))
            val eyelet = pose.eyelet
            val end = pivot.toVector().add(Vector(eyelet.x, eyelet.y, eyelet.z))
            val middle = from.getMidpoint(end).subtract(Vector(0.0, min(0.13 * scale, from.distance(end) * 0.10), 0.0))
            segment(rope[0], from, middle, player.world, scale)
            segment(rope[1], middle, end, player.world, scale)
        }

        fun remove() = rope.forEach { it.remove() }

        private fun segment(display: PacketBlockDisplay, start: Vector, end: Vector, world: World, playerScale: Float) {
            val axis = end.clone().subtract(start).toVector3f()
            val length = axis.length().coerceAtLeast(0.0001f)
            val rotation = Quaternionf().rotationTo(0f, 1f, 0f, axis.x / length, axis.y / length, axis.z / length)
            val width = 0.038f * playerScale.coerceIn(0.5f, 2f)
            val center = Vector3f(-width / 2f, 0f, -width / 2f).rotate(rotation)
            display.teleport(start.toLocation(world))
            display.transformation = Transformation(center, rotation, Vector3f(width, length, width), Quaternionf())
        }
    }

    companion object {
        private const val BASE_HITBOX = 0.96f
        internal fun groundOwner(name: String) = Component.text("Рюкзак · ", NamedTextColor.WHITE)
            .append(Component.text(name, TextColor.color(0xf4bd6a)))
        private val OWNER_ACTIONS = ControlIcons.render(Component.text(
            "ПКМ — открыть\nЛКМ — настройки\nShift + ПКМ — надеть", NamedTextColor.WHITE,
        ))
        private val ADMIN_ACTION = ControlIcons.render(Component.text("Shift + ПКМ — забрать", NamedTextColor.WHITE))

        internal fun ownerHint(label: Component) = OWNER_ACTIONS.appendNewline().append(label)
        internal fun adminHint(label: Component) = ADMIN_ACTION.appendNewline().append(label)

        fun groundSurface(support: Block, kind: BackpackKind): Location? {
            if (!support.getRelative(BlockFace.UP).isEmpty) return null
            val box = support.collisionShape.boundingBoxes.singleOrNull() ?: return null
            val edge = (1.0 - BASE_HITBOX) / 2.0
            if (box.minX > edge || box.maxX < 1.0 - edge || box.minZ > edge || box.maxZ < 1.0 - edge ||
                box.maxY !in 0.25..1.0) return null
            val surface = support.location.add(0.5, box.maxY, 0.5)
            val fit = kind.design.fit
            val radius = fit.radius * kind.tier.displayScale
            return surface.takeIf { hasClearance(it, radius, radius, fit.height * kind.tier.displayScale) }
        }

        internal fun trailFloor(candidate: Location, playerY: Double, pose: TrailPose): Location? {
            val world = candidate.world ?: return null
            val x = candidate.blockX
            val z = candidate.blockZ
            if (!world.isChunkLoaded(x shr 4, z shr 4)) return null
            val localX = candidate.x - x
            val localZ = candidate.z - z
            val start = floor(playerY + 1.15).toInt().coerceAtMost(world.maxHeight - 1)
            val bottom = floor(playerY - 3.0).toInt().coerceAtLeast(world.minHeight)
            for (y in start downTo bottom) {
                val block = world.getBlockAt(x, y, z)
                if (block.isEmpty) continue
                val top = block.collisionShape.boundingBoxes.filter { localX in it.minX..it.maxX && localZ in it.minZ..it.maxZ }
                    .maxOfOrNull { it.maxY } ?: continue
                val point = Location(world, candidate.x, y + top, candidate.z)
                if (point.y > playerY + 1.15) return null
                if (hasClearance(point, pose.halfX, pose.halfZ, pose.height)) return point
                // The leading edge can already be on the next tread while the centre is still below it.
                val step = highestTread(point, pose) ?: return null
                if (step <= point.y || step > point.y + 1.0 || step > playerY + 1.15) return null
                point.y = step
                return point.takeIf { hasClearance(it, pose.halfX, pose.halfZ, pose.height) }
            }
            return null
        }

        private fun highestTread(at: Location, pose: TrailPose): Double? {
            val world = at.world
            var top = at.y
            for (x in floor(at.x - pose.halfX).toInt()..floor(at.x + pose.halfX).toInt()) {
                for (z in floor(at.z - pose.halfZ).toInt()..floor(at.z + pose.halfZ).toInt()) {
                    if (!world.isChunkLoaded(x shr 4, z shr 4)) return null
                    for (y in at.blockY..minOf(at.blockY + 1, world.maxHeight - 1)) {
                        val block = world.getBlockAt(x, y, z)
                        if (block.isEmpty) continue
                        for (box in block.collisionShape.boundingBoxes) {
                            if (box.minX + x < at.x + pose.halfX && box.maxX + x > at.x - pose.halfX &&
                                box.minZ + z < at.z + pose.halfZ && box.maxZ + z > at.z - pose.halfZ &&
                                box.minY + y < at.y + 1.0) top = maxOf(top, box.maxY + y)
                        }
                    }
                }
            }
            return top
        }

        private fun hasClearance(surface: Location, halfX: Double, halfZ: Double, height: Double): Boolean {
            val world = surface.world ?: return false
            val volume = BoundingBox(surface.x - halfX, surface.y + 0.0001, surface.z - halfZ,
                surface.x + halfX, surface.y + height, surface.z + halfZ)
            if (volume.maxY > world.maxHeight || volume.minY < world.minHeight) return false
            for (x in floor(volume.minX).toInt()..floor(volume.maxX).toInt()) {
                for (z in floor(volume.minZ).toInt()..floor(volume.maxZ).toInt()) {
                    if (!world.isChunkLoaded(x shr 4, z shr 4)) return false
                    for (y in floor(volume.minY).toInt()..floor(volume.maxY - 0.000001).toInt()) {
                        val block = world.getBlockAt(x, y, z)
                        if (!block.isEmpty && block.collisionShape.overlaps(volume.clone().shift(-x.toDouble(), -y.toDouble(), -z.toDouble()))) return false
                    }
                }
            }
            return true
        }
    }
}

// LivingEntityRenderer.solveBodyRot: a seated player's torso follows the mount until
// the passenger turns their head far enough. Headwear still follows the head itself.
internal fun seatedBodyYaw(head: Float, carrierBody: Float): Float {
    val twist = Location.normalizeYaw(head - carrierBody).coerceIn(-85f, 85f)
    return head - twist + if (abs(twist) > 50f) twist * .2f else 0f
}

internal fun nextMimicStep(step: Int, moving: Boolean): Int =
    if (moving || step != 0) (step + 1) % 10 else 0

internal fun mimicLift(step: Int): Double = .008 * step * (10 - step)

/** The towed pack turns independently while the rope tightens. */
internal fun followYaw(previous: Float?, target: Float): Float =
    if (previous == null) target else previous + Location.normalizeYaw(target - previous).coerceIn(-36f, 36f)

/** Ease into a taut rope. Bound extra slack on a sprint and settle exactly at rest. */
internal fun pullToward(previous: Location?, target: Location): Location {
    if (previous == null) return target
    val dx = previous.x - target.x
    val dz = previous.z - target.z
    val distance = hypot(dx, dz)
    if (distance < .005) return target
    val remaining = min(.38, .20 / distance)
    return Location(target.world, target.x + dx * remaining, target.y, target.z + dz * remaining)
}

internal fun trailingPoint(feet: Location, previous: Location?, scale: Float): Location {
    val radius = (1.7 * scale).coerceIn(0.5, 3.0)
    val minDistance = radius * 0.56
    var dx = (previous?.x ?: feet.x) - feet.x
    var dz = (previous?.z ?: feet.z) - feet.z
    val distance = hypot(dx, dz)
    if (previous == null || distance < 0.001) {
        val facing = Vector3f(0f, 0f, -1f).rotateY(radians(-feet.yaw))
        dx = facing.x * radius
        dz = facing.z * radius
    } else {
        val ratio = distance.coerceIn(minDistance, radius) / distance
        dx *= ratio
        dz *= ratio
    }
    return Location(feet.world, feet.x + dx, feet.y, feet.z + dz)
}

private fun radians(degrees: Float): Float = Math.toRadians(degrees.toDouble()).toFloat()

// Storage keeps growing after tier III, but the models have three measured fits.
private enum class BackpackSize(val scale: Float) { SMALL(1f), MEDIUM(1.15f), LARGE(1.30f) }

private val BackpackTier.displaySize: BackpackSize get() = when (this) {
    BackpackTier.ONE -> BackpackSize.SMALL
    BackpackTier.TWO -> BackpackSize.MEDIUM
    BackpackTier.THREE, BackpackTier.FOUR, BackpackTier.FIVE, BackpackTier.SIX -> BackpackSize.LARGE
}

internal val BackpackTier.displayScale: Float get() = displaySize.scale

internal data class WornPose(val tier: BackpackTier, val yaw: Float, val pitch: Float, val height: Float, val scale: Float, val sneaking: Boolean)
// The client moves the passenger origin along with the scaled player. Shrink both the
// offset from that origin and the mesh; the server's physical height stays unchanged.
internal fun WornPose.forSeat(): WornPose {
    val size = min(scale, SEATED_SCALE.toFloat())
    return if (size == scale) this else copy(scale = size, height = height * (size / scale))
}

/** Core first checks range, world, chunk and explicit audiences, then evaluates this gate on Paper. */
internal class WornBackpackAudience(private val wearer: Player, private val position: BackpackPosition) {
    var carriers: Set<UUID> = emptySet()
    private var covered = false

    fun refresh() {
        covered = position == BackpackPosition.BACK && WardrobeVisibility.obscured(wearer)
    }

    fun allows(viewer: Player, miniature: Boolean = false): Boolean {
        if (covered || (viewer.uniqueId in carriers) != miniature) return false
        if (viewer.uniqueId == wearer.uniqueId) return !WardrobeVisibility.hideOwn(viewer)
        // Core checks tracking and vanish for passengers. The rope and its pack are world-space.
        if (position == BackpackPosition.TRAIL && (!wearer.isTrackedBy(viewer) || !viewer.canSee(wearer))) return false
        return !WardrobeVisibility.hideOthers(viewer)
    }
}

/** Both cameras see the torso turn with the body. Only a head mount follows an independent glance. */
internal fun wornPose(player: Player, position: BackpackPosition, tier: BackpackTier, scale: Float,
                      crouch: Boolean, carrier: LivingEntity?, previous: WornPose?, walkingYaw: Float? = null): WornPose {
    val head = if (position == BackpackPosition.HEAD) player.location else null
    val target = when {
        head != null -> head.yaw
        carrier != null -> seatedBodyYaw(player.location.yaw, carrier.bodyYaw)
        else -> walkingYaw ?: player.bodyYaw
    }
    val yaw = previous?.let {
        val delta = Location.normalizeYaw(target - it.yaw)
        // Ignore sub-pixel tail motion as the native body settles; compare to the last sent pose.
        if (abs(delta) < .35f) it.yaw else it.yaw + delta
    } ?: target
    return WornPose(tier, yaw, head?.pitch ?: 0f, player.height.toFloat(), scale, crouch)
}

/** The client lerps offsets along a chord, independently of mesh rotation. Never sweep a reversal
 * through the player, or chase it for several more ticks after the torso has already turned. */
internal fun WornPose.interpolationFrom(previous: WornPose?): Int =
    if (previous == null || abs(yaw - previous.yaw) > 50f || abs(pitch - previous.pitch) > 50f ||
        abs(height - previous.height) > .4f * scale) 0 else 1

private const val STANDING_SHOULDER = 1.4071875f
private const val CROUCHING_SHOULDER = 1.0946875f
private const val SELF_SCALE = .8f
private const val TORSO_DEPTH = .119f
// Head mounts sit just inside the base skin, including skins without a hat layer.
private const val CROWN = 0.46f

private data class Mount(val y: Float, val z: Float, val tilt: Float = 0f)
private data class Mounts(val standing: Mount, val backCrouched: Mount, val frontCrouched: Mount)

// Half extents and the tether point of the strapless mesh, in blocks at tier I.
// +Z points toward the player. The gothic eyelet sits on the low hinge behind the lid.
private class TrailMount(val halfX: Double, val halfZ: Double, val height: Double, val tieY: Float, val tieZ: Float)

internal class TrailPose(val halfX: Double, val halfZ: Double, val height: Double, val eyelet: Vector3f)

internal fun BackpackKind.trailPose(yaw: Float): TrailPose = trailPose(yaw, false)

internal fun BackpackKind.trailPose(yaw: Float, jawOpen: Boolean): TrailPose {
    val mount = if (jawOpen && design == BackpackDesign.MIMIC) MIMIC_OPEN_TRAIL else design.fit.trail
    val scale = tier.displayScale
    val angle = radians(-yaw)
    val x = sin(angle)
    val z = cos(angle)
    return TrailPose(
        (mount.halfX * abs(z) + mount.halfZ * abs(x)) * scale,
        (mount.halfZ * abs(z) + mount.halfX * abs(x)) * scale,
        mount.height * scale,
        Vector3f(mount.tieZ * x, mount.tieY, mount.tieZ * z).mul(scale),
    )
}

private class BackpackFit(
    val scale: Float, val yawOffset: Float, val groundY: Double, val radius: Double, val height: Double,
    val trail: TrailMount, val headScale: Float, vararg val mounts: Mounts,
) {
    fun transform(offset: Vector3f, yaw: Float, size: Float, tilt: Float = 0f, front: Boolean = false): Transformation {
        val facing = (if (front) 180f else 0f) - yawOffset
        val rotation = Quaternionf().rotateY(radians(-yaw)).rotateX(tilt).rotateY(radians(facing))
        return Transformation(offset, rotation, Vector3f(scale * size), Quaternionf())
    }
}

// Model-space contact with the actual opaque faces of the ItemsAdder designs, in blocks.
// Mounts are measured relative to upright feet; crouched mounts are applied around the native shoulder pivot.

private val BEAR_FIT = BackpackFit(
    1.17f, 180f, 0.237656250, 0.4647516, 0.9168074,
    TrailMount(.346923, .302795, .916808, .43875f, .2733f), .47f,
    Mounts(Mount(0.826656f, -0.289f), Mount(0.64139f, -0.27173f), Mount(0.760789f, 0.448869f, -0.35f)),
    Mounts(Mount(0.743305f, -0.315f), Mount(0.64777f, -0.24095f, -0.275f), Mount(0.84511f, 0.532445f, -0.375f)),
    Mounts(Mount(0.661f, -0.341f), Mount(0.57906f, -0.24793f, -0.275f), Mount(0.970067f, 0.672947f, -0.375f)),
)
private val CAT_FIT = BackpackFit(
    1.3f, 0f, 0.406209375, 0.3816372, 0.9343344,
    TrailMount(.325, .264063, .934335, .5078125f, .1625f), .49f,
    Mounts(Mount(1.036209f, -0.213086f), Mount(0.93722f, -0.20897f), Mount(0.884127f, 0.348581f, -0.3f)),
    Mounts(Mount(0.997141f, -0.246f), Mount(0.88374f, -0.24286f), Mount(0.945016f, 0.330153f, -0.325f)),
    Mounts(Mount(0.978072f, -0.292f), Mount(0.78876f, -0.27268f, -0.2f), Mount(1.033639f, 0.405772f, -0.425f)),
)
private val PUMPKIN_FIT = BackpackFit(
    1.3f, 0f, 0.467187500, 0.4469489, 0.8896875,
    TrailMount(.410761, .24375, .889688, .40625f, .24375f), .485f,
    Mounts(Mount(1.145f, -0.331f), Mount(1.03455f, -0.33566f, -0.15f), Mount(0.940109f, 0.353584f, -0.425f)),
    Mounts(Mount(1.159f, -0.351f), Mount(0.98537f, -0.38726f, -0.25f), Mount(1.137204f, 0.413462f, -0.2f)),
    Mounts(Mount(1.178f, -0.411f), Mount(0.88924f, -0.42305f, -0.25f), Mount(1.209248f, 0.436605f, -0.3f)),
)
private val GOTHIC_FIT = BackpackFit(
    0.884f, 0f, 0.456833998, 0.4462678, 0.9136680,
    TrailMount(.437261, .240847, .388538, .1964f, .2282f), .64f,
    Mounts(Mount(1.066834f, -0.351f), Mount(1.02441f, -0.30861f, -0.275f), Mount(0.960665f, 0.327302f, -0.275f)),
    Mounts(Mount(1.074f, -0.363748f), Mount(0.96306f, -0.31886f, -0.25f), Mount(1.095869f, 0.398622f, -0.05f)),
    Mounts(Mount(1.104f, -0.377f), Mount(0.88325f, -0.31191f, -0.25f), Mount(1.159545f, 0.407718f, -0.05f)),
)

// Keep the strap against the torso and the top at shoulder level.
private fun travelMounts(displaySize: BackpackSize, top: Float, strapDepth: Float = 4.25f): Mounts {
    val size = TRAVEL_SCALE * displaySize.scale / 16f
    val y = STANDING_SHOULDER - top * size
    val z = TORSO_DEPTH + strapDepth * size
    val back = Mount(y, -z)
    return Mounts(back, back, Mount(y, z))
}

private const val TRAVEL_SCALE = .875f

private fun TrailMount.scaled(factor: Float) =
    TrailMount(halfX * factor, halfZ * factor, height * factor, tieY * factor, tieZ * factor)

// Upright and flat envelopes from the pack meshes. The rope meets the handle or the bedroll.
private val LEATHER_FIT = BackpackFit(
    TRAVEL_SCALE, 0f, .40625 * TRAVEL_SCALE, .381855 * TRAVEL_SCALE, .8125 * TRAVEL_SCALE,
    TrailMount(.328125, .40625, .46484375, .109375f, .390625f).scaled(TRAVEL_SCALE), .64f,
    *BackpackSize.entries.map { travelMounts(it, 6.5f) }.toTypedArray(),
)
private val HIKER_FIT = BackpackFit(
    TRAVEL_SCALE, 0f, .4375 * TRAVEL_SCALE, .435263 * TRAVEL_SCALE, .87890625 * TRAVEL_SCALE,
    TrailMount(.40625, .44140625, .4375, .15625f, .40625f).scaled(TRAVEL_SCALE), .60f,
    *BackpackSize.entries.map { travelMounts(it, 7.0625f) }.toTypedArray(),
)

// Both insulated boxes share the same shell and carry handle.
private val COURIER_FIT = BackpackFit(
    TRAVEL_SCALE, 0f, .40625 * TRAVEL_SCALE, .488141 * TRAVEL_SCALE, .8125 * TRAVEL_SCALE,
    TrailMount(.40234375, .40625, .625, .3125f, .390625f).scaled(TRAVEL_SCALE), .56f,
    *BackpackSize.entries.map { travelMounts(it, 6.5f, strapDepth = 6.25f) }.toTypedArray(),
)

// Atlas profiles are measured in 1/16 block units. Height and radius cover both jaw positions.
// Strapless models pivot at ground level. Their tether points are relative to that pivot.
private fun collectionFit(
    bottom: Double, top: Double, radius: Double, halfX: Double, halfZ: Double, height: Double,
    tieY: Double, tieZ: Double, crownScale: Float,
): BackpackFit {
    val unit = TRAVEL_SCALE / 16.0
    return BackpackFit(
        TRAVEL_SCALE, 0f, (8 - bottom) * unit, radius * unit, (top - bottom) * unit,
        TrailMount(halfX * unit, halfZ * unit, height * unit, (tieY * unit).toFloat(), (tieZ * unit).toFloat()),
        crownScale,
        *BackpackSize.entries.map { size ->
            val mounts = travelMounts(size, (top - 8).toFloat(), strapDepth = 5.235f)
            if (size != BackpackSize.LARGE) return@map mounts
            // Clear the floor in a crouch while keeping the top buckle below the chin.
            val front = mounts.frontCrouched
            mounts.copy(frontCrouched = Mount(front.y + .185f, front.z + .008f, tilt = .05f))
        }.toTypedArray(),
    )
}

private val MIMIC_FIT = collectionFit(1.83, 14.36, 7.362, 6.18, 5.49, 12.53, 10.43, 0.51, 0.66f)
// The handle rides on the lid. Both poses use the same sole, footprint and clearance.
private val MIMIC_OPEN_TRAIL = MIMIC_FIT.trail.let {
    TrailMount(it.halfX, it.halfZ, it.height, 12.225f * TRAVEL_SCALE / 16f, .54f * TRAVEL_SCALE / 16f)
}
private val AQUARIUM_FIT = collectionFit(1.68, 14.48, 7.178, 5.96, 4.0, 12.8, 12.475, 0.55, 0.66f)
private val SNAIL_FIT = collectionFit(1.66, 14.48, 8.215, 6.45, 5.48, 12.82, 12.5, 1.15, 0.66f)
private val MINECART_FIT = collectionFit(1.5, 13.98, 7.542, 4.31, 6.48, 12.48, 4.9, 6.2, 0.66f)
private val PORTAL_FIT = collectionFit(1.58, 14.4, 6.882, 5.97, 6.42, 7.95, 3.0, 6.0, 0.66f)
private val COTTAGE_FIT = collectionFit(1.53, 14.49, 8.063, 6.5, 6.49, 9.43, 2.885, 5.92, 0.66f)
private val SCHOOL_FIT = collectionFit(1.9, 14.4, 7.126, 6.5, 6.4, 8.48, 3.0, 6.0, 0.66f)
private val TACTICAL_FIT = collectionFit(1.66, 14.4, 7.164, 6.5, 6.4, 9.07, 3.0, 6.0, 0.66f)
private val SUITCASE_FIT = collectionFit(1.5, 14.4, 7.212, 6.12, 4.7, 12.9, 12.5, 0.54, 0.66f)
private val COSMOS_FIT = collectionFit(1.78, 14.49, 6.765, 6.29, 6.49, 8.04, 3.21, 6.08, 0.66f)
private val GROCERIES_FIT = collectionFit(1.55, 14.48, 7.093, 5.87, 4.23, 12.93, 11.48, 1.58, 0.66f)
private val CARRIER_FIT = collectionFit(1.66, 14.48, 7.3, 5.92, 4.85, 12.82, 12.48, 0.55, 0.66f)
private val LUMBER_FIT = collectionFit(1.68, 14.32, 7.038, 5.98, 6.32, 8.82, 1.0, 3.67, 0.66f)
private val HARVEST_FIT = collectionFit(1.65, 14.4, 7.145, 6.12, 6.4, 9.23, 1.16, 5.97, 0.66f)
private val ENCHANTER_FIT = collectionFit(1.9, 14.18, 6.882, 6.09, 6.18, 8.23, 2.2, 5.84, 0.66f)
private val OUTBREAK_FIT = collectionFit(1.78, 14.4, 6.934, 6.27, 6.4, 8.04, 1.83, 5.94, 0.66f)
private val WAYSTONE_FIT = collectionFit(1.72, 14.14, 7.194, 6.07, 6.28, 8.83, 1.83, 5.78, 0.66f)
private val HIVE_FIT = collectionFit(1.63, 14.47, 7.565, 6.35, 6.47, 9.94, 3.0, 6.07, 0.63f)
private val SAMOKAT_FIT = collectionFit(1.88, 14.35, 7.041, 6.02, 6.35, 8.34, 3.1, 6.08, 0.66f)
private val WILDBERRIES_FIT = collectionFit(1.89, 14.35, 7.237, 6.3, 6.35, 8.58, 3.1, 6.08, 0.66f)
private val OZON_FIT = collectionFit(1.77, 14.35, 7.224, 6.19, 6.35, 8.93, 3.1, 6.08, 0.66f)
private val CDEK_FIT = collectionFit(1.93, 14.35, 7.298, 6.41, 6.35, 8.31, 3.1, 6.08, 0.66f)
private val TAXI_FIT = collectionFit(2.14, 14.48, 6.907, 5.63, 6.48, 7.76, 2.86, 5.8, 0.66f)
private val MEDIC_FIT = collectionFit(2.52, 14.35, 7.232, 6.5, 6.35, 7.58, 2.91, 6.0, 0.66f)
private val IKEA_FIT = collectionFit(2.4, 14.4, 7.633, 6.5, 4.24, 12.0, 11.64, 1.91, 0.66f)
private val SHUTTLE_FIT = collectionFit(2.12, 14.18, 7.607, 6.47, 4.0, 12.06, 11.79, 1.29, 0.66f)
private val PARCEL_FIT = collectionFit(1.93, 14.28, 7.45, 6.16, 4.73, 12.35, 11.9, 0.76, 0.66f)
private val ADIDAS_FIT = collectionFit(1.66, 14.31, 6.628, 5.82, 6.34, 7.8, 2.15, 6.02, 0.66f)
private val DODO_FIT = collectionFit(1.79, 14.01, 7.329, 6.05, 6.21, 8.46, 3.24, 5.76, 0.66f)
private val POSTMAN_FIT = collectionFit(2.38, 14.23, 7.326, 6.27, 6.23, 7.19, 2.86, 5.85, 0.66f)
private val ENDER_DELIVERY_FIT = collectionFit(1.72, 14.48, 6.947, 6.26, 6.48, 8.17, 3.0, 6.14, 0.66f)
private val CREEPER_MARKET_FIT = collectionFit(1.96, 14.48, 7.597, 6.2, 6.48, 8.46, 2.95, 6.08, 0.66f)
private val END_POST_FIT = collectionFit(1.8, 14.4, 7.295, 6.5, 6.4, 6.53, 2.68, 6.05, 0.66f)

private val BackpackDesign.fit: BackpackFit get() = when (this) {
    BackpackDesign.BEAR -> BEAR_FIT
    BackpackDesign.CAT -> CAT_FIT
    BackpackDesign.PUMPKIN -> PUMPKIN_FIT
    BackpackDesign.GOTHIC -> GOTHIC_FIT
    BackpackDesign.LEATHER -> LEATHER_FIT
    BackpackDesign.HIKER -> HIKER_FIT
    BackpackDesign.EXPRESS, BackpackDesign.PIZZA -> COURIER_FIT
    BackpackDesign.MIMIC -> MIMIC_FIT
    BackpackDesign.AQUARIUM -> AQUARIUM_FIT
    BackpackDesign.SNAIL -> SNAIL_FIT
    BackpackDesign.MINECART -> MINECART_FIT
    BackpackDesign.PORTAL -> PORTAL_FIT
    BackpackDesign.COTTAGE -> COTTAGE_FIT
    BackpackDesign.SCHOOL -> SCHOOL_FIT
    BackpackDesign.TACTICAL -> TACTICAL_FIT
    BackpackDesign.SUITCASE -> SUITCASE_FIT
    BackpackDesign.COSMOS -> COSMOS_FIT
    BackpackDesign.GROCERIES -> GROCERIES_FIT
    BackpackDesign.CARRIER -> CARRIER_FIT
    BackpackDesign.LUMBER -> LUMBER_FIT
    BackpackDesign.HARVEST -> HARVEST_FIT
    BackpackDesign.ENCHANTER -> ENCHANTER_FIT
    BackpackDesign.OUTBREAK -> OUTBREAK_FIT
    BackpackDesign.WAYSTONE -> WAYSTONE_FIT
    BackpackDesign.HIVE -> HIVE_FIT
    BackpackDesign.SAMOKAT -> SAMOKAT_FIT
    BackpackDesign.WILDBERRIES -> WILDBERRIES_FIT
    BackpackDesign.OZON -> OZON_FIT
    BackpackDesign.CDEK -> CDEK_FIT
    BackpackDesign.TAXI -> TAXI_FIT
    BackpackDesign.MEDIC -> MEDIC_FIT
    BackpackDesign.IKEA -> IKEA_FIT
    BackpackDesign.SHUTTLE -> SHUTTLE_FIT
    BackpackDesign.PARCEL -> PARCEL_FIT
    BackpackDesign.ADIDAS -> ADIDAS_FIT
    BackpackDesign.DODO -> DODO_FIT
    BackpackDesign.POSTMAN -> POSTMAN_FIT
    BackpackDesign.ENDER_DELIVERY -> ENDER_DELIVERY_FIT
    BackpackDesign.CREEPER_MARKET -> CREEPER_MARKET_FIT
    BackpackDesign.END_POST -> END_POST_FIT
}

internal val BackpackKind.groundHintY: Double get() = design.fit.height * tier.displayScale + 0.14

// Keep the scaled strap at the skin. Legacy straps extend inside the torso and can cross its
// centre, so leave a small margin even at the midpoint of a client's interpolated turn.
private fun BackpackKind.selfDepth(depth: Float, sneaking: Boolean): Float {
    val strap = when (design) {
        BackpackDesign.BEAR -> 4.1635f
        BackpackDesign.CAT -> 3.75f
        BackpackDesign.PUMPKIN -> 4.9f
        BackpackDesign.GOTHIC -> 5.4f
        else -> return TORSO_DEPTH + (depth - TORSO_DEPTH) * SELF_SCALE
    }
    if (sneaking) return depth // The crouched mounts already pull the straps clear of the head.
    return maxOf(depth, .08f + strap * design.fit.scale * tier.displayScale * SELF_SCALE / 16f)
}

internal fun BackpackKind.wearTransform(position: BackpackPosition, pose: WornPose, selfView: Boolean = false): Transformation {
    val fit = design.fit
    // F5 and first person share one connection. Keep the same mount and yaw, with more clearance
    // around the eyes for the private torso model, including the straps of the original designs.
    val size = tier.displayScale * when {
        position == BackpackPosition.HEAD -> fit.headScale
        selfView -> SELF_SCALE
        else -> 1f
    }
    val front = position == BackpackPosition.FRONT
    val tilt: Float
    val local: Vector3f
    if (position == BackpackPosition.HEAD) {
        tilt = radians(pose.pitch)
        val headPivot = if (pose.sneaking) STANDING_SHOULDER - 0.37109375f else STANDING_SHOULDER
        // Each strapless model is centred on its contact point at (8, 8, 8).
        local = Vector3f(0f, CROWN, 0f)
            .rotateX(tilt).add(0f, headPivot, 0f)
    } else {
        val mounts = fit.mounts[tier.displaySize.ordinal]
        val mount = when {
            !pose.sneaking -> mounts.standing
            front -> mounts.frontCrouched
            else -> mounts.backCrouched
        }
        val depth = if (selfView) selfDepth(abs(mount.z), pose.sneaking) else abs(mount.z)
        local = Vector3f(0f, mount.y, if (front) depth else -depth)
        tilt = if (pose.sneaking) 0.5f + mount.tilt else 0f
        if (pose.sneaking) local.sub(0f, STANDING_SHOULDER, 0f).rotateX(0.5f).add(0f, CROUCHING_SHOULDER, 0f)
    }
    local.mul(pose.scale).sub(0f, pose.height, 0f).rotateY(radians(-pose.yaw))
    return fit.transform(local, pose.yaw, size * pose.scale, tilt, front || position == BackpackPosition.HEAD)
}
