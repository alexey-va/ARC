package ru.arc.weaving

import org.bukkit.Material
import org.bukkit.Material.*
import org.bukkit.Sound
import java.util.UUID
import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.sign

internal fun parlourExhibit(n: Int): Exhibit = when (n) {
    17 -> ParlourPool()
    18 -> ParlourRace()
    23 -> ParlourMaze()
    24 -> ParlourGuess()
    else -> error("Unknown parlour game $n")
}

/** The runtime calls leave outside its click/render path. Flush exactly one new frame even after a reset. */
internal abstract class ParlourGame : Exhibit() {
    final override val publicUse = true
    final override var redrawAfterLeave = false
        protected set
    final override fun tick(c: ExhibitContext): Boolean {
        val redraw = redrawAfterLeave
        redrawAfterLeave = false
        return advance(c) || redraw
    }
    protected abstract fun advance(c: ExhibitContext): Boolean
}

/** The wings rest on turned end supports. The centre has its own full-height storage pedestal. */
internal fun ExhibitFrame.parlourTable(span: Double, wood: Material, trim: Material = GOLD_BLOCK) {
    box("skirt", STRIPPED_DARK_OAK_WOOD, 0, .918, 0, span - .13, .213, 1.065)
    box("edging", trim, 0, .834, 0, span - .1, .035, 1.09)
    box("cap", wood, 0, 1.052, 0, span, .105, 1.218)
    for (s in listOf(-1, 1)) {
        val x = s * (span / 2 - .35)
        box("shoe$s", STRIPPED_DARK_OAK_WOOD, x, .072, 0, .425, .144, 1.018)
        box("ankle$s", trim, x, .162, 0, .341, .067, .895)
        box("pier$s", wood, x, .493, 0, .244, .62, .748)
        box("collar$s", STRIPPED_DARK_OAK_WOOD, x, .762, 0, .369, .144, .919)
        box("stud$s", trim, x, .501, .378, .124, .124, .035, roll = .7854)
    }
}

internal fun ExhibitFrame.parlourBall(key: String, mat: Material, x: Double, y: Double, z: Double, size: Double, ticks: Int) {
    box("$key-mid", mat, x, y, z, size * .884, size * .67, size * .455, ticks = ticks)
    box("$key-side", mat, x, y, z, size * .456, size * .698, size * .884, ticks = ticks)
    box("$key-top", mat, x, y, z, size * .63, size, size * .665, ticks = ticks)
    box("$key-glint", WHITE_CONCRETE, x - size * .175, y + size * .48, z + size * .19,
        size * .207, size * .073, size * .181, lit = true, ticks = ticks)
}

internal class ParlourBilliards {
    class Ball(var x: Double, var z: Double) {
        var vx = 0.0
        var vz = 0.0
        var pocketed = false
        fun stop() { vx = 0.0; vz = 0.0 }
    }

    val balls = buildList {
        add(Ball(-1.18, 0.0))
        for (row in 0..2) for (i in 0..row) add(Ball(.75 + .126 * row, .144 * (i - row * .5)))
    }
    val cleared get() = balls.drop(1).all { it.pocketed }
    val cue get() = balls.first()
    var rolling = false
        private set
    var contacts = 0
        private set
    var pocketed = 0
        private set
    var scratch = false
        private set
    private var age = 0

    fun strike(x: Double, z: Double, power: Double): Boolean {
        val dx = x - cue.x
        val dz = z - cue.z
        val length = hypot(dx, dz)
        if (rolling || cleared || !length.isFinite() || length < .055 || !power.isFinite()) return false
        val speed = .05 + .116 * power.coerceIn(0.0, 1.0)
        cue.vx = dx / length * speed
        cue.vz = dz / length * speed
        age = 0
        contacts = 0
        pocketed = 0
        scratch = false
        rolling = true
        return true
    }

    /** Three substeps keep a full-power ball below one radius per step. Equal masses exchange normal velocity. */
    fun step() {
        if (!rolling) return
        repeat(3) {
            for (ball in balls) if (!ball.pocketed) {
                ball.x += ball.vx / 3
                ball.z += ball.vz / 3
                if (abs(ball.z) >= .315 &&
                    hypot(minOf(abs(ball.x), abs(abs(ball.x) - EDGE_X)), abs(ball.z) - EDGE_Z) <= .119) {
                    ball.pocketed = true
                    ball.stop()
                    if (ball === cue) scratch = true else pocketed++
                } else cushion(ball)
            }
            for (i in balls.indices) {
                val a = balls[i]
                if (a.pocketed) continue
                for (j in i + 1 until balls.size) {
                    val b = balls[j]
                    if (b.pocketed) continue
                    val dx = b.x - a.x
                    val dz = b.z - a.z
                    val d = hypot(dx, dz)
                    if (d >= DIAMETER) continue
                    val nx = if (d < 1e-8) 1.0 else dx / d
                    val nz = if (d < 1e-8) 0.0 else dz / d
                    val overlap = (DIAMETER - d) / 2
                    a.x -= nx * overlap
                    a.z -= nz * overlap
                    b.x += nx * overlap
                    b.z += nz * overlap
                    val impulse = ((a.vx - b.vx) * nx + (a.vz - b.vz) * nz) * .975
                    if (impulse > 0) {
                        a.vx -= nx * impulse
                        a.vz -= nz * impulse
                        b.vx += nx * impulse
                        b.vz += nz * impulse
                        if (impulse > .012) contacts++
                    }
                }
            }
        }
        age++
        rolling = false
        for (b in balls) if (!b.pocketed) {
            cushion(b)
            val speed = hypot(b.vx, b.vz)
            if (speed <= .0022 || age >= 110) b.stop() else {
                val drag = 1 - .0022 / speed
                b.vx *= drag
                b.vz *= drag
                rolling = true
            }
        }
        if (!rolling && scratch) {
            // Seven disjoint spots and at most six remaining balls guarantee a free spot.
            cue.x = (0..6).map { -1.18 + it * .32 }
                .first { x -> balls.none { !it.pocketed && hypot(it.x - x, it.z) < DIAMETER } }
            cue.z = 0.0
            cue.pocketed = false
        }
    }

    private fun cushion(b: Ball) {
        if (abs(b.x) > EDGE_X) {
            b.x = sign(b.x) * EDGE_X
            if (b.vx * b.x > 0) { b.vx *= -.885; contacts++ }
        }
        if (abs(b.z) > EDGE_Z) {
            b.z = sign(b.z) * EDGE_Z
            if (b.vz * b.z > 0) { b.vz *= -.885; contacts++ }
        }
    }

    companion object {
        const val DIAMETER = .136
        const val EDGE_X = 2.142
        const val EDGE_Z = .44
    }
}

/**
 * Holding use on a native interaction produces repeated right-clicks. Use only observed pulses
 * to measure power. ArcCore filters clicks within 250 ms, so the 4-tick client repeats can
 * arrive 8 ticks apart. Allow a little jitter. The quiet period never adds to the stroke.
 */
internal class PoolCharge {
    private val releaseTicks = 11L
    private var start = 0L
    private var last: Long? = null
    val aiming get() = last != null
    val power get() = last?.let { 10 + ((it - start).coerceIn(0, 36) * 90 / 36).toInt() } ?: 0

    fun pulse(now: Long) {
        if (last?.let { now - it in 0L until releaseTicks } != true) start = now
        last = now
    }

    fun released(now: Long) = last?.let { now - it >= releaseTicks } == true
    fun stale(now: Long) = last?.let { now - it !in 0L..20L } != false
    fun reset() { last = null }
}

internal class ParlourPool : ParlourGame() {
    // Project the reticle through the centres of the balls, not the felt below them.
    override val tableY = 1.203
    override val hint = "Зажми ПКМ по сукну · Отпусти для удара · ЛКМ отмена"
    private val colors = listOf(WHITE_CONCRETE, RED_CONCRETE, YELLOW_CONCRETE, BLUE_CONCRETE,
        ORANGE_CONCRETE, PURPLE_CONCRETE, BLACK_CONCRETE)
    private var game = ParlourBilliards()
    private val seats = arrayOfNulls<UUID>(2)
    private val points = IntArray(2)
    private var turn = 0
    private val charge = PoolCharge()
    private var targetX = 0.0
    private var targetZ = 0.0
    private var lastStep = 0L
    private var turnStart = 0L
    private var lastPlay = 0L
    private val side get() = if (turn == 0) "Красные" else "Синие"

    override fun click(c: ExhibitContext, a: ExhibitClick) {
        if (seats.any { it != null } && c.now - lastPlay >= 1800) close()
        if (game.cleared) return c.tell(a.player, "Партия окончена · скоро новая расстановка")
        val id = a.player.uniqueId
        if (id !in seats) {
            if (a.left) return c.tell(a.player, "ПКМ по сукну — занять место")
            val seat = seats.indexOf(null)
            if (seat < 0) return c.tell(a.player, "За столом двое · счёт ${points[0]}:${points[1]}")
            seats[seat] = id
            if (seat != turn) return c.tell(a.player, "Ваш цвет — ${if (seat == 0) "красный" else "синий"} · сейчас ход соперника")
            turnStart = c.now
            lastPlay = c.now
        }
        if (game.rolling) return c.tell(a.player, "Шары ещё катятся")
        if (seats[turn] != id) return c.tell(a.player, "Ход соперника · ${points[0]}:${points[1]}")
        if (a.left) {
            charge.reset()
            return c.tell(a.player, "Прицел сброшен · Зажми ПКМ для удара")
        }
        if (hypot(a.x - game.cue.x, a.z - game.cue.z) < .055) {
            charge.reset()
            return c.tell(a.player, "Цельтесь от белого шара к цветному")
        }
        targetX = a.x
        targetZ = a.z
        charge.pulse(c.now)
        lastPlay = c.now
        c.tell(a.player, "Сила ${charge.power}% · Отпусти ПКМ для удара")
    }

    override fun rest() {
        if (charge.aiming) redrawAfterLeave = true
        charge.reset()
    }

    private fun pass(now: Long) {
        charge.reset()
        if (seats[1 - turn] != null) turn = 1 - turn
        turnStart = now
    }

    override fun advance(c: ExhibitContext): Boolean {
        if (seats.all { it == null }) return false
        if (c.now - lastPlay >= if (game.cleared) 160L else 1800L) {
            close()
            return true
        }
        if (game.rolling) {
            val contacts = game.contacts
            val scored = game.pocketed
            repeat((c.now - lastStep).coerceIn(0, 110).toInt()) { game.step() }
            lastStep = c.now
            if (game.pocketed > scored) {
                points[turn] += game.pocketed - scored
                c.sound(Sound.BLOCK_NOTE_BLOCK_CHIME, 1.4f)
            } else if (game.contacts != contacts) c.sound(Sound.BLOCK_NOTE_BLOCK_HAT, 1.15f, .34f)
            if (!game.rolling) {
                lastPlay = c.now
                if (game.cleared) {
                    val result = when {
                        seats.contains(null) -> "Все шары в лузах"
                        points[0] == points[1] -> "Ничья"
                        points[0] > points[1] -> "Победили красные"
                        else -> "Победили синие"
                    }
                    c.say("$result · ${points[0]}:${points[1]}")
                    c.sound(Sound.BLOCK_NOTE_BLOCK_BELL, 1.45f)
                } else {
                    if (game.scratch || game.pocketed == 0 || seats[turn] == null) pass(c.now)
                    turnStart = c.now
                    c.say((if (game.scratch) "Белый в лузе · " else "") + "$side, ваш ход · ПКМ — прицел")
                }
            }
            return true
        }
        if (game.cleared) return false
        if (c.now - turnStart >= 500 && seats[1 - turn] != null) {
            pass(c.now)
            c.say("$side, ваш ход · ПКМ — прицел")
            return true
        }
        if (!charge.released(c.now)) return false
        val power = charge.power
        val ready = !charge.stale(c.now) && c.nearby.any { it.uniqueId == seats[turn] }
        charge.reset()
        if (ready && game.strike(targetX, targetZ, power / 100.0)) {
            lastStep = c.now
            lastPlay = c.now
            c.sound(Sound.BLOCK_NOTE_BLOCK_BASEDRUM, 1.6f)
        }
        return true
    }

    override fun leave(id: UUID) {
        val i = seats.indexOf(id)
        if (i < 0) return
        redrawAfterLeave = true
        seats[i] = null
        if (seats.all { it == null }) close()
        else if (turn == i && !game.rolling) pass(lastPlay)
    }

    override fun close() {
        game = ParlourBilliards()
        seats.fill(null)
        points.fill(0)
        charge.reset()
        turn = 0
    }

    override fun draw(f: ExhibitFrame) = with(f) {
        parlourTable(4.786, STRIPPED_MANGROVE_WOOD)
        box("baize", GREEN_WOOL, 0, 1.112, 0, 4.489, .046, 1.061)
        box("baulk", WHITE_TERRACOTTA, -1.18, 1.136, 0, .014, .003, 1.004)
        for (s in listOf(-1, 1)) {
            box("rail$s", STRIPPED_DARK_OAK_WOOD, 2.291 * s, 1.149, 0, .18, .133, 1.202)
            box("cushion$s", GREEN_CONCRETE, 2.215 * s, 1.152, 0, .044, .079, .738)
            box("sill$s", STRIPPED_DARK_OAK_WOOD, 0, 1.157, .564 * s, 4.426, .105, .11)
            for (j in listOf(-1, 1)) {
                box("welt$s-$j", GREEN_CONCRETE, 1.074 * s, 1.147, .514 * j, 1.898, .075, .05)
                box("brass$s-$j", GOLD_BLOCK, 2.285 * s, 1.183, .499 * j, .209, .083, .22)
                box("marker$s-$j", SMOOTH_QUARTZ, 1.069 * s, 1.214, .559 * j, .06, .012, .06, yaw = .7854)
            }
            for (i in -1..1) {
                val x = 2.142 * i
                box("pocket$s-$i", BLACK_CONCRETE, x, 1.161, s * .466, .186, .061, .167)
                box("pocketcap$s-$i", BLACK_CONCRETE, x, 1.192, s * .466, .15, .012, .15, yaw = .7854)
            }
        }
        for (i in -1..1) {
            box("post$i", STRIPPED_MANGROVE_WOOD, i * 1.326, 1.543, -.55, .082, .701, .092)
            box("finial$i", GOLD_BLOCK, i * 1.326, 1.9, -.55, .106, .089, .106)
        }
        box("scorebeam", STRIPPED_DARK_OAK_WOOD, 0, 1.815, -.55, 2.742, .082, .111)
        for (i in 0..1) {
            val s = 2 * i - 1
            box("rod$i", GOLD_BLOCK, s * .663, 1.608, -.55, 1.26, .029, .028)
            for (j in 0..5) {
                val x = if (j < points[i]) .137 + j * .115 else .622 + j * .115
                box("bead$i-$j", if (i == 0) RED_CONCRETE else LIGHT_BLUE_CONCRETE,
                    s * x, 1.608, -.55, .092, .15, .127, ticks = 5)
            }
            if (seats[i] != null) text("number$i", points[i].toString(), .665 * s, 1.333, -.48,
                .61, if (i == turn) 0xFFE6A5 else 0xCABBA5)
        }
        game.balls.forEachIndexed { index, b ->
            if (!b.pocketed) parlourBall("ball$index", colors[index], b.x, tableY, b.z, ParlourBilliards.DIAMETER, 4)
        }
        if (charge.aiming) {
            val power = charge.power
            val dx = targetX - game.cue.x
            val dz = targetZ - game.cue.z
            val length = hypot(dx, dz).coerceAtLeast(.055)
            for (i in 1..16) {
                val x = game.cue.x + dx / length * i * .145
                val z = game.cue.z + dz / length * i * .145
                if (abs(x) > 2.155 || abs(z) > .445) break
                if (game.balls.any { !it.pocketed && hypot(it.x - x, it.z - z) < .099 }) break
                box("aim$i", SMOOTH_QUARTZ, x, tableY, z, .034, .023, .034, lit = true)
            }
            box("meter", BLACK_CONCRETE, 0, 1.003, .616, 1.47, .088, .025)
            val width = .02 + power * .014
            box("force", if (power < 85) LIME_CONCRETE else ORANGE_CONCRETE,
                -.71 + width / 2, 1.003, .634, width, .057, .013, lit = true, ticks = 3)
        } else {
            box("cue-butt", STRIPPED_DARK_OAK_WOOD, -.625, .954, .562, .581, .068, .068)
            box("cue-ivory", BIRCH_PLANKS, .494, .954, .562, 1.672, .05, .051)
            box("tip", LIGHT_BLUE_CONCRETE, 1.343, .954, .562, .042, .055, .056)
            for (s in listOf(-1, 1)) box("holder$s", GOLD_BLOCK, s * .819, .94, .562, .073, .099, .102)
        }
    }
}
