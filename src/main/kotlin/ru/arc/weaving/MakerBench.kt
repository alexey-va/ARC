package ru.arc.weaving

import org.bukkit.Material
import org.bukkit.Material.*
import org.bukkit.Sound
import java.util.UUID
import kotlin.math.PI

/** Only the shape is durable. A confirmation never follows a player or survives a reload. */
internal abstract class MakerBench(
    private val prefix: String,
    private val title: String,
    private val blank: String,
) : Exhibit() {
    var profile = blank
        protected set
    internal var product = false
        private set
    protected var phase = 0.0
        private set
    private var turnedAt: Long? = null
    private var startPhase = 0.0
    private var pressedAt: Long? = null
    private var pressedBy: UUID? = null
    protected val pressed get() = pressedBy != null

    protected abstract fun valid(value: String): Boolean
    internal abstract fun supplies(): Map<Material, Int>
    protected abstract val cost: String
    protected abstract val missing: String?
    protected abstract val workSound: Sound
    internal abstract fun edit(left: Boolean, x: Double, y: Double, z: Double, now: Long): String
    protected open fun resetTool() {}
    protected open val sample get() = blank

    internal open fun blueprint() = prefix + profile

    internal open fun restore(data: String?, finished: Boolean) {
        product = finished
        profile = data?.takeIf { it.startsWith(prefix) }?.drop(prefix.length)?.takeIf(::valid)
            ?: if (finished) sample else blank
        release()
        turnedAt = null
        phase = 0.0
        resetTool()
    }

    override fun load(c: ExhibitContext) = restore(c.product ?: c.read("maker_work"), c.product != null)

    override fun leave(id: UUID) {
        if (pressedBy == id) pressedBy = null
    }

    private fun release() {
        pressedAt = null
        pressedBy = null
    }

    /** Confirm with the other button. Holding use generates repeated right clicks in Minecraft. */
    internal fun confirm(id: UUID, left: Boolean, now: Long): Boolean {
        if (product || missing != null) return false
        if (!left) {
            pressedBy = id
            pressedAt = now
            return false
        }
        val accepted = pressedBy == id && pressedAt?.let { now - it in 0..140 } == true
        release()
        return accepted
    }

    override fun click(c: ExhibitContext, a: ExhibitClick) {
        if (a.sneaking || c.owner != a.player.uniqueId) return
        if (product) return c.tell(a.player, c.site.product?.title ?: title)
        if (a.x >= 1.035 && a.y in .82..1.51) {
            missing?.let { return c.tell(a.player, it) }
            if (!confirm(c.owner, a.left, c.now)) {
                if (a.left) return c.tell(a.player, "ПКМ по золоту · Узнать расход")
                c.sound(Sound.BLOCK_WOODEN_BUTTON_CLICK_ON)
                return c.tell(a.player, "ЛКМ здесь · $cost")
            }
            if (c.finish(a.player, blueprint(), title, supplies())) {
                restore(null, false)
                c.write("maker_work", null)
            }
            return
        }
        release()
        val before = profile
        val message = edit(a.left, a.x, a.y, a.z, c.now)
        if (before != profile) {
            c.write("maker_work", blueprint())
            c.sound(workSound, if (a.left) .86f else 1.17f)
        }
        c.tell(a.player, message)
    }

    protected fun turn(now: Long) {
        advance(now)
        startPhase = phase
        turnedAt = now
    }

    /** A short spin that slows to a stop. When the audience returns after a pause, settle in one frame. */
    internal fun advance(now: Long): Boolean {
        var changed = false
        if (pressedAt?.let { !pressed || now - it !in 0..140 } == true) {
            release()
            changed = true
        }
        val start = turnedAt ?: return changed
        val t = ((now - start) / 40.0).coerceIn(0.0, 1.0)
        val angle = (startPhase + PI * .55 * t * (2 - t)) % (PI * 2)
        if (t >= 1) turnedAt = null
        if (angle == phase) return changed
        phase = angle
        return true
    }

    override fun tick(c: ExhibitContext) = advance(c.now)

    protected fun ExhibitFrame.stamp() = makerStamp(pressed)
}

internal fun ExhibitFrame.makerStamp(pressed: Boolean) {
    box("stamp-base", POLISHED_BLACKSTONE, 1.246, 1.119, .34, .364, .073, .356)
    box("stamp-band", COPPER_BLOCK, 1.246, 1.169, .34, .303, .036, .295)
    box("stamp-button", GOLD_BLOCK, 1.246, if (pressed) 1.187 else 1.227, .34,
        .224, .104, .224, yaw = PI / 4, lit = pressed, ticks = 3)
}

/** Side trestles leave the owner's central drawer clear. */
internal fun ExhibitFrame.makerWorktop(wood: Material, trim: Material) {
    box("bench-top", wood, 0, 1.038, 0, 2.92, .112, 1.176)
    box("bench-rail", trim, 0, .951, 0, 2.83, .067, 1.127)
    for (s in listOf(-1, 1)) {
        val x = s * 1.24
        box("trestle$s", trim, x, .48, 0, .173, .9, .764)
        box("trestle-foot$s", wood, x, .064, 0, .3, .128, 1.045)
        box("trestle-knee$s", wood, x, .86, 0, .286, .14, .968)
        box("trestle-pin$s", COPPER_BLOCK, x, .85, .494, .093, .093, .036, roll = PI / 4)
    }
}

/** Four intersecting bars give a flat-sided octagon. Offset their caps to avoid coplanar faces. */
internal fun ExhibitFrame.makerDisc(
    key: String, mat: Material, x: Double, y: Double, z: Double,
    diameter: Double, height: Double, angle: Double = 0.0, ticks: Int = 0,
) {
    for (i in 0..3) box("$key-$i", mat, x, y, z, diameter, height - i * .0035, diameter * .414214,
        yaw = i * PI / 4 + angle, ticks = ticks)
}

internal fun makerExhibit(n: Int): Exhibit = when (n) {
    33 -> MakerPottery()
    34 -> MakerGlass()
    35 -> MakerLathe()
    36 -> MakerInlay()
    else -> error("Unknown maker exhibit $n")
}
