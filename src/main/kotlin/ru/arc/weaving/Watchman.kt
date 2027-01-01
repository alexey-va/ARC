package ru.arc.weaving

/** Only the head moves. Each placed figure keeps its own direction relative to its base. */
internal class Watchman(private val design: Cabinet) : Exhibit() {
    override val hint = "ПКМ · Сменить направление взгляда"
    override val metal = design == Cabinet.SPEAR_GUARD || design == Cabinet.COPPER_WARDEN

    private enum class Gaze(val message: String, val angle: Double?) {
        SCAN("Осматривается по сторонам", null),
        FRONT("Смотрит прямо", 0.0),
        LEFT("Смотрит влево", .58),
        RIGHT("Смотрит вправо", -.58),
    }

    private var gaze = Gaze.SCAN
    private var yaw = 0.0
    private var phase = 0

    override fun load(c: ExhibitContext) {
        val saved = c.read("gaze")
        gaze = Gaze.entries.firstOrNull { it.name == saved } ?: Gaze.SCAN
        // Stagger adjacent figures without a per-figure timer or a player scan.
        phase = c.base.x * 71 + c.base.z * 97
        yaw = target(c.now)
    }

    override fun click(c: ExhibitContext, a: ExhibitClick) {
        if (a.left || a.player.uniqueId != c.owner) return
        gaze = Gaze.entries[(gaze.ordinal + 1) % Gaze.entries.size]
        c.write("gaze", gaze.takeUnless { it == Gaze.SCAN }?.name)
        c.tell(a.player, gaze.message)
    }

    private fun target(now: Long): Double = gaze.angle ?: when (Math.floorMod(now + phase, 240)) {
        in 0..55 -> .58
        in 116..175 -> -.58
        else -> 0.0
    }

    override fun tick(c: ExhibitContext): Boolean {
        val next = target(c.now)
        if (next == yaw) return false
        yaw = next.coerceIn(yaw - .145, yaw + .145)
        return true
    }

    override fun draw(f: ExhibitFrame) = drawWatchman(f, design, yaw)
}
