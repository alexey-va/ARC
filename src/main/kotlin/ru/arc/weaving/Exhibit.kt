package ru.arc.weaving

import org.bukkit.Material
import org.bukkit.entity.Player
import org.bukkit.inventory.ItemStack
import java.util.UUID
import kotlin.math.atan2
import kotlin.math.hypot

/**
 * One loaded piece owns one mechanism. Draw is world-free, including the initial workbench
 * miniature. Inventory and authority live on the anchor, never in a render snapshot.
 */
internal abstract class Exhibit {
    open val publicUse = false
    abstract val hint: String
    open val metal = false
    open val tableY: Double? = null
    open val faceZ: Double = .52
    open fun load(c: ExhibitContext) {}
    open fun inventory(c: ExhibitContext) {}
    abstract fun draw(f: ExhibitFrame)
    abstract fun click(c: ExhibitContext, a: ExhibitClick)
    open fun tick(c: ExhibitContext): Boolean = false
    open fun leave(id: UUID) {}
    open fun rest() {}
    open val redrawAfterLeave: Boolean get() = false
    open fun close() {}
}

internal data class ExhibitClick(
    val player: Player, val left: Boolean, val x: Double, val y: Double, val z: Double,
) {
    val slot = player.inventory.heldItemSlot
    val hand = player.inventory.itemInMainHand
    val empty = hand.isEmpty
    val sneaking = player.isSneaking
}

internal class ExhibitFrame {
    class Prop(val key: String, val stack: ItemStack, val pos: LoomDisplayPart)
    class Label(val key: String, val text: String, val color: Int, val pos: LoomDisplayPart)
    val boxes = ArrayList<LoomDisplayPart>()
    val items = ArrayList<Prop>()
    val labels = ArrayList<Label>()
    /** One actionable part of a personal scene. Public displays never inherit the outline. */
    var focus: String? = null

    fun box(
        key: String, material: Material, x: Number, y: Number, z: Number, w: Number, h: Number, d: Number,
        roll: Number = 0, tilt: Number = 0, yaw: Number = 0, lit: Boolean = false, ticks: Int = 0,
    ) {
        boxes.add(LoomDisplayPart(key, material, x.toFloat(), y.toFloat(), z.toFloat(),
            w.toFloat(), h.toFloat(), d.toFloat(), tilt.toFloat(), lit, ticks, roll.toFloat(), yaw.toFloat()))
    }

    /** Local +Y along the segment, with the same YXZ rotation order as the block renderer. */
    fun beam(
        key: String, material: Material, x1: Number, y1: Number, z1: Number, x2: Number, y2: Number, z2: Number,
        thickness: Number, lit: Boolean = false, ticks: Int = 0,
    ) {
        val x = x1.toDouble()
        val y = y1.toDouble()
        val z = z1.toDouble()
        val dx = x2.toDouble() - x
        val dy = y2.toDouble() - y
        val dz = z2.toDouble() - z
        val planar = hypot(dx, dy)
        val length = hypot(planar, dz)
        if (length < 1E-6) return
        box(key, material, x + dx / 2, y + dy / 2, z + dz / 2, thickness, length, thickness,
            roll = atan2(-dx, hypot(dy, dz)), tilt = atan2(dz, dy), lit = lit, ticks = ticks)
    }

    fun item(
        key: String, stack: ItemStack, x: Number, y: Number, z: Number, scale: Number,
        yaw: Number = 0, tilt: Number = 0, roll: Number = 0, lit: Boolean = false, ticks: Int = 0,
    ) {
        if (stack.isEmpty) return
        items.add(Prop(key, stack, LoomDisplayPart(key, Material.AIR, x.toFloat(), y.toFloat(), z.toFloat(),
            scale.toFloat(), scale.toFloat(), scale.toFloat(), tilt.toFloat(), lit, ticks, roll.toFloat(), yaw.toFloat())))
    }

    fun text(
        key: String, text: String, x: Number, y: Number, z: Number, scale: Number, color: Int = 0xFFDE9C, ticks: Int = 0,
    ) {
        val line = text.filterNot { it.isISOControl() || it == '§' }.take(90)
        if (line.isEmpty()) return
        labels.add(Label(key, line, color, LoomDisplayPart(key, Material.AIR, x.toFloat(), y.toFloat(), z.toFloat(),
            scale.toFloat(), scale.toFloat(), scale.toFloat(), lit = true, ticks = ticks)))
    }
}
