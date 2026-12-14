package ru.arc.weaving

import org.bukkit.Material
import org.bukkit.Material.*
import org.bukkit.Sound
import java.util.UUID
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin

/** Both lanes cover the same fraction per impulse. The inner bend cannot shorten a player's lap. */
internal class ParlourBeetle {
    data class Pose(val x: Double, val z: Double, val angle: Double)
    var lap = 0.0
        private set
    var speed = 0.0
        private set
    var flipped = false
        private set
    var lastWind = -1L
        private set
    val inTurn get() = lap in .175.. .325 || lap in .675.. .825
    val approaching get() = lap in .068.. .175 || lap in .568.. .675
    val finished get() = lap >= 1.0

    fun wind(t: Long): Boolean {
        if (flipped || finished || t < 0) return false
        val beat = (t + 6) / 12
        if (beat <= lastWind) return false
        lastWind = beat
        val inTime = t % 12 <= 3 || t % 12 >= 9
        speed = minOf(.0067, speed + if (inTime) .0026 else .0007)
        return inTime
    }

    fun brake() {
        speed *= .36
        flipped = false
    }

    fun step() {
        if (flipped || finished) return
        lap = minOf(1.0, lap + speed)
        if (inTurn && speed > .0038) {
            flipped = true
            speed = 0.0
        } else speed = (speed - .00009).coerceAtLeast(0.0)
    }

    fun pose(lane: Int): Pose {
        val radius = if (lane == 0) .453 else .182
        val local = lap % .5
        val sign = if (lap >= .5 && lap < 1.0) -1 else 1
        val angle = ((local - .175) / .15).coerceIn(0.0, 1.0) * PI
        val x = when {
            local < .175 -> 1.65 * local / .175
            local > .325 -> 1.65 * (.5 - local) / .175
            else -> 1.65 + radius * sin(angle)
        }
        // Stagger the start marks so the blue beetle stays visible behind the red one at eye level.
        val stagger = (2 * lane - 1) * .374 * (1 - abs(x) / 1.65).coerceAtLeast(0.0)
        return Pose(sign * x + stagger, sign * radius * cos(angle), angle + if (sign < 0) PI else 0.0)
    }
}

internal class ParlourRace : ParlourGame() {
    override val hint = "ПКМ в такт — завод. ЛКМ — тормоз или подъём жука."
    private val racers = arrayOfNulls<UUID>(2)
    private var bugs = List(2) { ParlourBeetle() }
    private var start: Long? = null
    private var elapsed = -100L
    private var result: String? = null
    private var resetAt = 0L
    private fun color(i: Int) = if (i == 0) "Красный" else "Голубой"

    override fun click(c: ExhibitContext, a: ExhibitClick) {
        if (start != null) tick(c)
        if (result != null) return c.tell(a.player, result!!)
        val id = a.player.uniqueId
        var lane = racers.indexOf(id)
        if (lane < 0) {
            if (start != null && elapsed >= 0) return c.tell(a.player, "Заезд идёт · ждите финиша")
            if (a.left) return c.tell(a.player, "ПКМ — выбрать жука и встать на старт")
            lane = racers.indexOf(null)
            if (lane < 0) return c.tell(a.player, "Обе дорожки заняты")
            racers[lane] = id
            if (start == null) {
                start = c.now + 100
                elapsed = -100
                c.say("До старта 5 с · ПКМ — вторая дорожка")
            }
            c.tell(a.player, "${color(lane)} жук · ПКМ в такт, ЛКМ — тормоз")
            return
        }
        if (elapsed < 0) return c.tell(a.player, "${color(lane)} жук · старт через ${(-elapsed + 19) / 20} с")
        val beetle = bugs[lane]
        if (a.left) {
            val flipped = beetle.flipped
            beetle.brake()
            c.tell(a.player, if (flipped) "Жук на лапках · ПКМ — завести" else "Сбавляем ход")
            if (flipped) c.sound(Sound.BLOCK_NOTE_BLOCK_PLING, 1.4f, .4f)
        } else if (beetle.flipped) c.tell(a.player, "Жук перевернулся · ЛКМ — поднять")
        else {
            val previous = beetle.lastWind
            val hit = beetle.wind(elapsed)
            if (previous != beetle.lastWind) {
                val cue = when {
                    beetle.approaching || beetle.inTurn -> "Поворот · ЛКМ — тормоз"
                    hit -> "В такт · ${(beetle.lap * 100).toInt()}%"
                    else -> "Ловите щелчок · ПКМ"
                }
                c.tell(a.player, cue)
            }
        }
    }

    override fun advance(c: ExhibitContext): Boolean {
        val origin = start ?: return false
        if (result != null) {
            if (c.now < resetAt) return false
            close()
            return true
        }
        val t = c.now - origin
        if (t == elapsed) return false
        if (t >= 1500) {
            close()
            c.say("Время вышло · ПКМ — новый заезд")
            return true
        }
        if (t < 0) {
            val changed = (-elapsed + 19) / 20 != (-t + 19) / 20
            elapsed = t
            if (changed) c.sound(Sound.BLOCK_NOTE_BLOCK_HAT, .8f, .28f)
            return changed
        }
        if (elapsed < 0 || elapsed / 12 != t / 12) c.sound(Sound.BLOCK_NOTE_BLOCK_HAT, 1.62f, .48f)
        // Advance the lanes together, so equal finish ticks are a draw.
        val before = elapsed.coerceAtLeast(0)
        elapsed = t
        for (frame in before until t) {
            for ((i, bug) in bugs.withIndex()) {
                val racer = racers[i] ?: continue
                val wasFlipped = bug.flipped
                val warned = bug.approaching
                bug.step()
                if (bug.flipped && !wasFlipped) {
                    c.nearby.firstOrNull { it.uniqueId == racer }?.let { c.tell(it, "Жук на спине · ЛКМ — поднять") }
                    c.sound(Sound.BLOCK_NOTE_BLOCK_BASEDRUM, .8f, .45f)
                } else if (bug.approaching && !warned) {
                    c.nearby.firstOrNull { it.uniqueId == racer }?.let { c.tell(it, "Впереди поворот · ЛКМ — тормоз") }
                }
            }
            val winner = bugs.indices.firstOrNull { racers[it] != null && bugs[it].finished } ?: continue
            val seconds = (frame + 1) / 20.0
            result = when {
                racers.contains(null) -> "Круг за $seconds с"
                bugs.all { it.finished } -> "Одновременный финиш"
                else -> "${color(winner)} жук победил"
            }
            resetAt = c.now + 140
            c.say(result!!)
            c.sound(Sound.BLOCK_NOTE_BLOCK_BELL, 1.7f)
            break
        }
        return true
    }

    override fun leave(id: UUID) {
        val lane = racers.indexOf(id)
        if (lane < 0) return
        redrawAfterLeave = true
        racers[lane] = null
        if (racers.all { it == null }) close()
    }

    override fun close() {
        racers.fill(null)
        bugs = List(2) { ParlourBeetle() }
        start = null
        elapsed = -100
        result = null
    }

    override fun draw(f: ExhibitFrame) = with(f) {
        parlourTable(4.79, OXIDIZED_COPPER, COPPER_BLOCK)
        box("asphalt", GRAY_CONCRETE, 0, 1.117, 0, 4.586, .055, 1.184)
        box("infield", GREEN_TERRACOTTA, 0, 1.15, 0, 3.282, .029, .118)
        for (s in listOf(-1, 1)) {
            box("rail$s", EXPOSED_COPPER, 0, 1.158, s * .601, 3.342, .085, .047)
            box("end$s", STRIPPED_DARK_OAK_WOOD, s * 2.339, 1.147, 0, .119, .108, 1.18)
            for (j in 0..8) {
                val a = (j + .5) * PI / 9
                box("curve$s-$j", if (j % 2 == 0) RED_CONCRETE else SMOOTH_QUARTZ,
                    s * (1.65 + .594 * sin(a)), 1.167 + j % 2 * .003, .594 * cos(a),
                    .21, .074, .059, yaw = s * a)
            }
            for (j in -4..4) if (j != 0 && (s < 0 || j !in -1..1)) {
                box("stripe$s-$j", LIGHT_GRAY_CONCRETE, j * .374, 1.146, .318 * s, .174, .006, .021)
            }
            for (j in 0..2) {
                val a = (j + .5) * PI / 3
                box("guide$s-$j", YELLOW_CONCRETE, s * (1.65 + .318 * sin(a)), 1.146,
                    .318 * cos(a), .15, .006, .033, yaw = s * a)
            }
        }
        for (j in 0..3) for (i in 0..1) {
            box("line$j-$i", if ((i + j) % 2 == 0) BLACK_CONCRETE else WHITE_CONCRETE,
                (if (j < 2) .374 else -.374) + i * .108 - .054, 1.15, .124 + j * .118, .106, .008, .117)
        }
        box("mast", STRIPPED_DARK_OAK_WOOD, 0, 1.662, -.6, .077, 1.012, .075)
        box("crown", GOLD_BLOCK, 0, 2.193, -.6, .121, .098, .094)
        box("clock", STRIPPED_DARK_OAK_WOOD, 0, 1.916, -.532, 1.29, .398, .128)
        box("dial", BLACK_CONCRETE, 0, 1.91, -.462, 1.205, .307, .021)
        val running = start != null && elapsed >= 0 && result == null
        val caption = when {
            result != null -> result!!
            start == null -> "Старт"
            elapsed < 0 -> "Старт · ${(-elapsed + 19) / 20}"
            else -> "${elapsed / 20} с"
        }
        text("caption", caption, 0, 1.823, -.437, if (caption.length > 10) .32 else .55)
        for (s in listOf(-1, 1)) {
            val active = running && (elapsed / 12) % 2 == if (s < 0) 0L else 1L
            box("lamp$s", if (active) SEA_LANTERN else YELLOW_CONCRETE, s * .718, 1.916, -.527,
                .162, .162, .136, roll = PI / 4, lit = active)
            box("socket$s", COPPER_BLOCK, s * .64, 1.917, -.546, .118, .206, .125)
        }
        for (i in 0..1) if (!running || racers[i] != null) beetle(f, i, bugs[i])
    }

    private fun beetle(f: ExhibitFrame, lane: Int, bug: ParlourBeetle) {
        val pose = bug.pose(lane)
        val color = if (lane == 0) RED_CONCRETE else LIGHT_BLUE_CONCRETE
        val flip = if (bug.flipped) -1 else 1
        val floor = if (bug.flipped) 1.415 else 1.153
        val step = if (bug.speed == 0.0) 0.0 else if (elapsed / 4 % 2 == 0L) .014 else -.014
        val cs = cos(pose.angle)
        val sn = sin(pose.angle)
        fun piece(k: String, mat: Material, u: Double, h: Double, v: Double, w: Double, height: Double, d: Double, turn: Double = 0.0) {
            f.box("bug$lane-$k", mat, pose.x + u * cs + v * sn, floor + flip * h,
                pose.z - u * sn + v * cs, w, height, d, yaw = pose.angle + turn, tilt = if (bug.flipped) PI else 0.0, ticks = 4)
        }
        piece("body", BLACK_CONCRETE, 0.0, .068, 0.0, .253, .061, .139)
        piece("shell", color, -.046, .114, 0.0, .204, .081, .179)
        piece("dome", color, -.046, .165, 0.0, .146, .036, .134)
        piece("seam", BLACK_CONCRETE, -.046, .185, 0.0, .15, .013, .018)
        piece("head", POLISHED_BLACKSTONE, .108, .104, 0.0, .089, .087, .13)
        for (s in listOf(-1, 1)) {
            piece("eye$s", SEA_LANTERN, .15, .128, s * .051, .027, .028, .032)
            piece("spot$s", BLACK_CONCRETE, -.077, .153, s * .063, .055, .026, .037)
            piece("feel$s", POLISHED_BLACKSTONE, .164, .153, s * .069, .089, .016, .017, -s * .52)
            piece("tip$s", GOLD_BLOCK, .201, .157, s * .089, .027, .027, .027)
            for (j in -1..1) piece("foot$s-$j", POLISHED_BLACKSTONE, j * .084 + s * (if (j == 0) -step else step),
                .024, s * .09, .038, .046, .055)
        }
        piece("key", GOLD_BLOCK, -.018, .215, 0.0, .024, .077, .024)
        piece("grip", GOLD_BLOCK, -.018, .254, 0.0, .098, .029, .035, (bug.lastWind + 1) % 4 * (PI / 2))
    }
}
