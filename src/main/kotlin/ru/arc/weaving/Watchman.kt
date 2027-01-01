package ru.arc.weaving

import ru.arc.pillory.visible as publiclyVisible
import java.util.UUID
import kotlin.math.atan2

/** Only the head moves. Each placed figure keeps its own direction relative to its base. */
internal class Watchman(private val design: Cabinet) : Exhibit() {
    override val hint = "ПКМ · Сменить направление взгляда"
    override val metal = design == Cabinet.SPEAR_GUARD || design == Cabinet.COPPER_WARDEN

    private enum class Gaze(val message: String, val angle: Double?) {
        SCAN("Осматривается по сторонам", null),
        FOLLOW("Следит за прохожими", 0.0),
        FRONT("Смотрит прямо", 0.0),
        LEFT("Смотрит влево", .58),
        RIGHT("Смотрит вправо", -.58),
    }

    private var gaze = Gaze.SCAN
    private var yaw = 0.0
    private var phase = 0
    private var visitor: UUID? = null
    override var redrawAfterLeave = false
        private set

    override fun load(c: ExhibitContext) {
        val saved = c.read("gaze")
        gaze = Gaze.entries.firstOrNull { it.name == saved } ?: Gaze.SCAN
        // Stagger adjacent figures in scan mode.
        phase = c.base.x * 71 + c.base.z * 97
        yaw = idleYaw(c.now)
    }

    override fun click(c: ExhibitContext, a: ExhibitClick) {
        if (a.left || a.player.uniqueId != c.owner) return
        gaze = Gaze.entries[(gaze.ordinal + 1) % Gaze.entries.size]
        visitor = null
        c.write("gaze", gaze.takeUnless { it == Gaze.SCAN }?.name)
        c.tell(a.player, gaze.message)
    }

    private fun idleYaw(now: Long): Double = gaze.angle ?: when (Math.floorMod(now + phase, 240)) {
        in 0..55 -> .58
        in 116..175 -> -.58
        else -> 0.0
    }

    private fun follow(c: ExhibitContext): Double {
        val eyes = c.at(0, if (design == Cabinet.COPPER_WARDEN) 1.91 else 1.81, -.04)
        var best = Double.POSITIVE_INFINITY
        var target: UUID? = null
        var angle = 0.0
        for (player in c.nearby) {
            val eye = player.eyeLocation
            val distance = eye.distanceSquared(eyes)
            if (distance > 8.0 * 8.0) continue
            // Keep watching the same passer-by when two players cross at similar distances.
            val score = if (player.uniqueId == visitor) distance * .8 else distance
            if (score >= best) continue
            val p = c.local(eye)
            if (p.z <= 0 || player.hasMetadata("NPC") || !publiclyVisible(player, null) ||
                !player.hasLineOfSight(eyes)) continue
            best = score
            target = player.uniqueId
            angle = atan2(p.x, p.z + .04).coerceIn(-.58, .58)
        }
        visitor = target
        return angle
    }

    override fun leave(id: UUID) {
        if (visitor == id) rest() else redrawAfterLeave = false
    }

    override fun rest() {
        visitor = null
        redrawAfterLeave = gaze == Gaze.FOLLOW && yaw != 0.0
        if (redrawAfterLeave) yaw = 0.0
    }

    override fun tick(c: ExhibitContext): Boolean {
        val next = if (gaze == Gaze.FOLLOW) follow(c) else idleYaw(c.now)
        if (next == yaw) return false
        yaw = next.coerceIn(yaw - .145, yaw + .145)
        return true
    }

    override fun draw(f: ExhibitFrame) = drawWatchman(f, design, yaw)
}
