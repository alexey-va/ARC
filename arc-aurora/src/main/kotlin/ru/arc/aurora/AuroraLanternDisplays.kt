package ru.arc.aurora

import org.bukkit.Location
import org.bukkit.Material
import org.bukkit.entity.Display
import org.bukkit.entity.ItemDisplay
import org.bukkit.entity.Player
import org.bukkit.inventory.ItemStack
import org.bukkit.plugin.Plugin
import org.bukkit.util.Transformation
import org.joml.Quaternionf
import org.joml.Vector3f
import ru.arc.paper.display.PacketDisplayAudienceGroup
import ru.arc.paper.display.PacketItemDisplay
import ru.arc.paper.display.PaperPacketDisplays
import ru.arc.paper.display.PaperVisualAudience
import ru.arc.paper.display.VisualDetail
import java.util.Collections
import java.util.UUID
import java.util.concurrent.CompletableFuture

/** One sight test for the entire swept figure, including all of its animated parts. */
internal class AuroraSkyView(
    val audience: PaperVisualAudience, val center: Location, val radius: Double, val transient: Boolean = false,
) {
    fun detail(player: Player): VisualDetail = if (transient) audience.transientDetail(player, center, radius)
        else audience.detail(player, center, radius)
}

/** Main owns the handles. Core tracks their audience, sends ordered updates and retires them. */
class AuroraLanternDisplays internal constructor(private val displays: PaperPacketDisplays) {
    constructor(plugin: Plugin) : this(PaperPacketDisplays(plugin, "aurora-lanterns"))

    private class Scene(val model: Any, val world: UUID, count: Int, val group: PacketDisplayAudienceGroup?) {
        val handles = MutableList<PacketItemDisplay?>(count) { null }
        val visiblePhase = DoubleArray(count) { -1.0 }
    }
    internal data class Part(val material: Material, val transform: Transformation,
        val customModelData: Int? = null, val cyclePhase: Double = 0.0)

    private val viewers = mutableMapOf<UUID, MutableMap<AuroraSkyView, Scene>>()
    private val showcaseAudiences = mutableMapOf<UUID, Set<UUID>>()
    private var closed = false
    private var retirement: CompletableFuture<Void>? = null

    /** A show's membership is shared, but each figure can be in a different viewer's sight. */
    internal fun setShowcaseAudience(owner: UUID, audience: Set<UUID>?) {
        if (closed) return
        if (audience == null) showcaseAudiences.remove(owner) else showcaseAudiences[owner] = audience
    }

    internal fun update(key: AuroraSkyView, player: Player, model: AuroraSkyModel, centers: List<Location>, progress: Double,
        yawRadians: Double, updateTicks: Int) {
        if (closed) return
        require(centers.size in 1..AuroraLanternMotion.MAX_LANTERNS)
        updateParts(key, player, model, centers.size, 0, centers, updateTicks) { index ->
            val pose = AuroraLanternMotion.displayPose(index, progress, yawRadians, model.scale, model.pivot)
            Part(model.material, Transformation(Vector3f(pose.translation.x.toFloat(), pose.translation.y.toFloat(), pose.translation.z.toFloat()),
                Quaternionf(pose.rotationX, pose.rotationY, pose.rotationZ, pose.rotationW), Vector3f(pose.scale), Quaternionf()),
                model.customModelData)
        }
    }

    internal fun updateMiniature(key: AuroraSkyView, player: Player, profile: AuroraProfile, firstPart: Int, centers: List<Location>,
        progress: Double, yawRadians: Double, pitchRadians: Double, size: Double, updateTicks: Int = profile.updateTicks) {
        if (closed) return
        val count = AuroraSkyMiniatures.partCount(profile.shape)
        require(firstPart in 0 until count && centers.size in 1..(count - firstPart))
        val orientation = Quaternionf().rotateY(yawRadians.toFloat()).rotateX(pitchRadians.toFloat())
        updateParts(key, player, profile.shape, count, firstPart, centers, updateTicks) { index ->
            val part = AuroraSkyMiniatures.part(profile.shape, index, progress)
            Part(part.material, Transformation(Vector3f(), Quaternionf(orientation).mul(part.rotation),
                Vector3f(part.scale).mul(size.toFloat()), Quaternionf()))
        }
    }

    /** A shared fixed origin lets every part send its motion in one metadata update. */
    internal fun updateStory(key: AuroraSkyView, player: Player, profile: AuroraProfile, anchor: Location,
        parts: List<Part>, firstPart: Int, endPart: Int, interpolation: Int, delay: Int = 0): Boolean {
        if (closed) return false
        val billboard = if (profile.shape.usesBillboard) Display.Billboard.CENTER else Display.Billboard.FIXED
        // The swept sphere covers every pose, including interpolation. Leave another half block
        // on every face. Its center can differ from the original anchor in a fixed showcase.
        val winter = profile.shape == AuroraShape.SANTA_SLEIGH || profile.shape == AuroraShape.CHRISTMAS_TREE
        val radius = if (winter && anchor.world?.name == "rc_origin_spawn") (key.radius + 0.5).toFloat() else 0f
        // Native Display bounds start at the entity's feet. Rebase only the packet coordinates.
        val origin = if (radius == 0f) anchor else anchor.clone().apply { y = key.center.y - radius }
        return updateParts(key, player, profile.shape, parts.size, firstPart,
            Collections.nCopies(endPart - firstPart, origin), interpolation, fixedAnchor = true, billboardMode = billboard,
            delay = delay, cullingSize = 2f * radius, lift = (anchor.y - origin.y).toFloat(), partAt = parts::get)
    }

    private inline fun updateParts(key: AuroraSkyView, player: Player, model: Any, count: Int, firstPart: Int,
        centers: List<Location>, updateTicks: Int, fixedAnchor: Boolean = false,
        billboardMode: Display.Billboard = Display.Billboard.FIXED, delay: Int = 0,
        cullingSize: Float = 0f, lift: Float = 0f, partAt: (Int) -> Part): Boolean {
        val viewer = player.uniqueId
        val world = player.world.uid
        if (centers.any { it.world?.uid != world }) {
            viewers[viewer]?.remove(key)?.remove()
            return false
        }
        val scenes = viewers.getOrPut(viewer) { mutableMapOf() }
        val previous = scenes[key]
        if (previous != null && (previous.model != model || previous.world != world || previous.handles.size != count)) {
            previous.remove()
            scenes.remove(key)
        }
        val scene = scenes.getOrPut(key) {
            val group = if (viewer in showcaseAudiences) {
                displays.createDetailGroup(key.audience, key.center, key.radius) {
                    it.uniqueId in showcaseAudiences[viewer].orEmpty()
                }
            } else null
            Scene(model, world, count, group)
        }
        val interpolation = updateTicks.coerceIn(1, 59)
        for ((offset, location) in centers.withIndex()) {
            val index = firstPart + offset
            val part = partAt(index)
            val pose = if (lift == 0f) part.transform else with(part.transform) {
                Transformation(Vector3f(translation).add(0f, lift, 0f), leftRotation, scale, rightRotation)
            }
            val handle = scene.handles[index]
            val visible = pose.scale.lengthSquared() > 0f
            val previousPhase = scene.visiblePhase[index]
            val wasVisible = previousPhase >= 0.0
            scene.visiblePhase[index] = if (visible) part.cyclePhase else -1.0
            if (!visible) {
                if (fixedAnchor) {
                    if (handle != null && wasVisible) {
                        handle.interpolationDuration = 0
                        handle.transformation = pose
                    }
                } else {
                    handle?.remove()
                    scene.handles[index] = null
                }
                continue
            }
            val center = if (fixedAnchor) location else location.clone().apply { yaw = 0f; pitch = 0f }
            if (handle == null) {
                val created = displays.spawnItem(center, item(part))
                scene.handles[index] = created // Retain ownership even if later metadata preparation fails.
                created.apply {
                    if (scene.group == null) {
                        isVisibleByDefault = false
                        showTo(player)
                    } else {
                        audienceGroup = scene.group
                    }
                    billboard = billboardMode
                    itemDisplayTransform = ItemDisplay.ItemDisplayTransform.NONE
                    brightness = Display.Brightness(15, 15)
                    shadowRadius = 0f
                    shadowStrength = 0f
                    viewRange = 2f
                    displayWidth = cullingSize
                    displayHeight = cullingSize
                    interpolationDelay = delay
                    interpolationDuration = interpolation
                    teleportDuration = interpolation
                    transformation = pose
                }
            } else {
                handle.interpolationDelay = delay
                // A late frame can skip the entire zero-scale trip back to the start.
                val skippedReturn = part.cyclePhase < previousPhase || (interpolation > 7 &&
                    (model == AuroraShape.NIGHT_EXPRESS || model == AuroraShape.HOT_AIR_BALLOONS) &&
                    handle.transformation.translation.distanceSquared(pose.translation) > 4f * 4f)
                handle.interpolationDuration = if (fixedAnchor && (!wasVisible || skippedReturn)) 0 else interpolation
                if (!fixedAnchor) {
                    handle.teleportDuration = interpolation
                    handle.teleport(center)
                }
                handle.transformation = pose
            }
        }
        return scene.visiblePhase.any { it >= 0.0 }
    }

    internal fun remove(viewer: UUID, key: AuroraSkyView) {
        val scenes = viewers[viewer] ?: return
        scenes.remove(key)?.remove()
        if (scenes.isEmpty()) viewers.remove(viewer)
    }

    internal fun retain(viewer: UUID, keys: Set<AuroraSkyView>) {
        val scenes = viewers[viewer] ?: return
        val iterator = scenes.iterator()
        while (iterator.hasNext()) {
            val entry = iterator.next()
            if (entry.key !in keys) {
                entry.value.remove()
                iterator.remove()
            }
        }
        if (scenes.isEmpty()) viewers.remove(viewer)
    }

    fun removeViewer(viewer: UUID) {
        viewers.remove(viewer)?.values?.forEach { it.remove() }
        setShowcaseAudience(viewer, null)
    }

    fun closeAsync(): CompletableFuture<Void> {
        retirement?.let { return it }
        closed = true
        viewers.clear()
        showcaseAudiences.clear()
        return displays.closeAsync().also { retirement = it }
    }

    private fun Scene.remove() {
        handles.forEach { it?.remove() }
        group?.close()
    }

    private fun item(part: Part): ItemStack = ItemStack(part.material).also { item ->
        part.customModelData?.let { value ->
            val meta = item.itemMeta
            meta.setCustomModelData(value)
            item.itemMeta = meta
        }
    }
}
