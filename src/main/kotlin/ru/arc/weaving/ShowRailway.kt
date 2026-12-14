package ru.arc.weaving

import org.bukkit.Material
import org.bukkit.Material.*
import org.bukkit.Sound
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin

private const val HALF = 1.85
private const val BEND = .302
private const val LENGTH = 4 * HALF + 2 * PI * BEND
private const val SPAN = 2 * HALF / 5

internal data class ShowCar(val x: Double, val z: Double, val yaw: Double)

/** Distance along two straights and two semicircles. Both carriages run on the same centre line. */
internal fun showCar(distance: Double): ShowCar {
    val t = ((distance % LENGTH) + LENGTH) % LENGTH
    val half = LENGTH / 2
    val d = t % half
    val sign = if (t < half) 1 else -1
    val a = ((d - 2 * HALF) / BEND).coerceIn(0.0, PI)
    val x = if (d < 2 * HALF) d - HALF else HALF + BEND * sin(a)
    return ShowCar(sign * x, sign * BEND * cos(a), if (sign > 0) a else a + PI)
}

internal class ShowRailway : Exhibit() {
    override val hint = "ПКМ меняет секцию · ЛКМ снимает · пуск на пульте"
    internal var sections = "srbrs"
        private set
    internal var running = true
        private set
    internal var distance = HALF + .08
        private set
    internal var waiting = 0
        private set
    private var steam = 0
    private var lastTick = -1L
    private var speed = .042

    override fun load(c: ExhibitContext) {
        val raw = c.read("railway") ?: return
        if (raw.length != 6 || raw.take(5).any { it !in "rbs-" } || raw.last() !in "01") return
        sections = raw.take(5)
        running = raw.last() == '1' && '-' !in sections
    }

    internal fun assemble(index: Int, remove: Boolean) {
        val next = when {
            remove -> '-'
            sections[index] == 'r' -> 'b'
            sections[index] == 'b' -> 's'
            else -> 'r'
        }
        sections = sections.replaceRange(index, index + 1, next.toString())
        if (next == '-') running = false
        waiting = 0
    }

    override fun click(c: ExhibitContext, a: ExhibitClick) {
        if (c.owner != a.player.uniqueId) return
        if (a.y < 1.65) {
            if ('-' in sections) return c.tell(a.player, "Поставь рельсы на красные крепления")
            running = !running
            lastTick = c.now
            c.tell(a.player, if (running) "Поезд отправился · ПКМ по пульту для паузы" else "Поезд остановлен · ПКМ по секции меняет её")
        } else {
            val i = ((a.x + HALF) / SPAN).toInt().coerceIn(0, 4)
            assemble(i, a.left)
            c.tell(a.player, when (sections[i]) {
                '-' -> "Путь разобран · ПКМ по креплению ставит рельсы"
                'r' -> if (!running && '-' !in sections) "Путь собран · запусти поезд с пульта" else "Рельсы · ещё раз для моста"
                'b' -> "Мост · ещё раз для станции"
                else -> "Станция · ещё раз для обычных рельсов"
            })
        }
        c.write("railway", sections + if (running) "1" else "0")
        c.sound(Sound.BLOCK_COPPER_PLACE, if (a.left) .72f else 1.28f, .43f)
    }

    /** Stops at the platform once on the outward journey. Coasting prevents a skipped station at low TPS. */
    internal fun advance(elapsed: Int): Boolean {
        var arrival = false
        if (!running) return false
        repeat(elapsed.coerceIn(0, 8)) {
            steam = (steam + 1) % 84
            if (waiting > 0) {
                waiting--
                return@repeat
            }
            val stop = sections.indices.firstOrNull { sections[it] == 's' && (it + .5) * SPAN > distance + .00001 }
            val gap = if (stop != null) (stop + .5) * SPAN - distance else LENGTH
            speed = minOf(.048, speed + .003, .014 + gap * .096)
            if (gap <= speed) {
                distance += gap
                speed = 0.0
                waiting = 27
                arrival = true
            } else {
                distance = (distance + speed) % LENGTH
            }
        }
        return arrival
    }

    override fun tick(c: ExhibitContext): Boolean {
        if (!running) return false
        val dt = if (lastTick < 0) 4 else (c.now - lastTick).coerceIn(0, 8).toInt()
        lastTick = c.now
        if (advance(dt)) {
            c.sound(Sound.BLOCK_NOTE_BLOCK_FLUTE, 1.48f, .38f)
            c.sound(Sound.BLOCK_FIRE_EXTINGUISH, 1.85f, .15f)
        }
        return dt > 0
    }

    override fun draw(f: ExhibitFrame) = with(f) {
        // The small dispatch desk stays at hand height. The loop is hung from two brass hangers.
        box("panel", STRIPPED_DARK_OAK_WOOD, 0, 1.135, 0, 1.28, .208, .95)
        box("lip", CUT_COPPER, 0, 1.255, .002, 1.32, .058, .99)
        box("switch", if (running) EMERALD_BLOCK else REDSTONE_BLOCK, 0, 1.35, if ('-' in sections) -.331 else .18, .27, .14, .21)
        for (i in sections.indices) {
            box("route$i", when (sections[i]) {
                '-' -> REDSTONE_BLOCK
                's' -> GOLD_BLOCK
                'b' -> CUT_COPPER
                else -> IRON_BLOCK
            }, (i - 2) * .19, 1.143, .488, .133, .092, .04)
        }
        for (s in listOf(-1, 1)) {
            box("hanger$s", DARK_OAK_PLANKS, s * 2.295, 3.262, -.06, .117, 1.43, .22)
            box("cap$s", CUT_COPPER, s * 2.257, 3.882, -.052, .39, .173, .46)
            box("foot$s", GOLD_BLOCK, s * 2.243, 2.57, -.057, .32, .13, .45)
            for (r in 0..1) for (j in 0..5) {
                val a = j * PI / 6
                val b = a + PI / 6
                val radius = BEND + if (r == 0) -.094 else .094
                beam("curve$s-$r-$j", POLISHED_ANDESITE,
                    s * (HALF + radius * sin(a)), 2.688, radius * cos(a),
                    s * (HALF + radius * sin(b)), 2.688, radius * cos(b), .045 + j % 2 * .01)
            }
        }
        for (i in sections.indices) {
            val x = (i - 2) * SPAN
            val key = "span$i"
            box("$key-mount", if (sections[i] == '-') REDSTONE_BLOCK else CUT_COPPER,
                x, 2.554, -.468, .157, .182, .25, lit = sections[i] == '-')
            if (sections[i] == '-') continue
            box("$key-tie", STRIPPED_SPRUCE_WOOD, x, 2.603, 0, .135, .12, .922)
            for (j in 0..3) {
                val z = (if (j < 2) -BEND else BEND) + (if (j % 2 == 0) -.094 else .094)
                box("$key-bar$j", POLISHED_ANDESITE, x, 2.688, z, SPAN, .05, .048)
            }
            when (sections[i]) {
                'b' -> {
                    box("$key-girder", CUT_COPPER, x, 2.55, .28, SPAN, .126, .365)
                    box("$key-sill", WAXED_EXPOSED_COPPER, x, 2.216, .28, SPAN, .075, .288)
                    for (s in listOf(-1, 1)) {
                        beam("$key-strut$s", GOLD_BLOCK, x + s * .33, 2.52, .345, x, 2.22, .345, .066 + s * .004)
                        box("$key-peg$s", CUT_COPPER, x + s * .327, 2.377, .259, .068, .29, .222)
                    }
                }
                's' -> {
                    val halted = waiting > 0 && abs(distance - HALF - x) < .02
                    box("$key-house", STRIPPED_SPRUCE_WOOD, x, 2.228, .045, .539, .55, .628)
                    box("$key-deck", DARK_OAK_PLANKS, x, 1.947, .055, .712, .099, .817)
                    box("$key-roof", OXIDIZED_CUT_COPPER, x, 2.516, .052, .726, .111, .88)
                    box("$key-door", DARK_OAK_PLANKS, x - .127, 2.175, .38, .162, .363, .057)
                    box("$key-window", OCHRE_FROGLIGHT, x + .113, 2.289, .376, .208, .165, .042, lit = true)
                    box("$key-lamp", if (halted) EMERALD_BLOCK else RED_CONCRETE, x - .216, 2.516, .518,
                        .094, .094, .073, lit = halted)
                }
            }
        }
        val depot = '-' in sections
        val y = if (depot) 1.293 else 2.712
        fun car(offset: Double) = if (depot) ShowCar(.296 + offset, 0.0, 0.0) else showCar(distance + offset)
        val engine = car(0.0)
        val support = car(if (depot) -.628 else -.782)
        beam("coupler", IRON_BLOCK, engine.x - .283 * cos(engine.yaw), y + .117, engine.z + .283 * sin(engine.yaw),
            support.x + .21 * cos(support.yaw), y + .117, support.z - .21 * sin(support.yaw), .042, ticks = 4)
        fun ShowCar.part(key: String, mat: Material, u: Double, v: Double, w: Double, dx: Double, dy: Double,
                         dz: Double, roll: Double = 0.0, lit: Boolean = false) {
            box(key, mat, x + u * cos(yaw) + w * sin(yaw), y + v, z - u * sin(yaw) + w * cos(yaw),
                dx, dy, dz, roll, yaw = yaw, lit = lit, ticks = 4)
        }
        for ((i, wagon) in listOf(engine, support).withIndex()) {
            wagon.part("chassis$i", POLISHED_BLACKSTONE, 0.0, .115, 0.0, if (i == 0) .645 else .493, .073, .338)
            for (s in listOf(-1, 1)) {
                wagon.part("wheel$i-$s", NETHERITE_BLOCK, .151 * s, .082, 0.0, .134, .134, .357, -distance * 36 * PI / LENGTH)
                wagon.part("axle$i-$s", GOLD_BLOCK, .151 * s, .082, 0.0, .062, .062, .367, -distance * 36 * PI / LENGTH)
            }
        }
        engine.part("boiler", COPPER_BLOCK, .113, .255, 0.0, .395, .212, .261)
        engine.part("lamp", OCHRE_FROGLIGHT, .32, .246, 0.0, .063, .113, .132, lit = true)
        engine.part("cab", WEATHERED_COPPER, -.172, .305, 0.0, .23, .348, .294)
        engine.part("window", OCHRE_FROGLIGHT, -.171, .374, 0.0, .133, .127, .31, lit = true)
        engine.part("roof", DARK_OAK_PLANKS, -.175, .506, 0.0, .315, .064, .364)
        engine.part("chimney", POLISHED_BLACKSTONE, .219, .443, 0.0, .088, .211, .095)
        engine.part("crown", GOLD_BLOCK, .219, .547, 0.0, .151, .048, .143)
        engine.part("dome", GOLD_BLOCK, .04, .382, 0.0, .098, .069, .129)
        support.part("tender", RED_TERRACOTTA, 0.0, .206, 0.0, .454, .156, .302)
        support.part("coal", COAL_BLOCK, 0.0, .293, 0.0, .341, .084, .24)
        if (running) for (i in 0..2) {
            val t = (steam + i * 14) % 42 / 42.0
            val source = showCar(distance - t * if (waiting > 0) .06 else .44)
            val size = (.067 + .092 * t) * minOf(1.0, (1.0 - t) * 5)
            source.part("puff$i-${(steam + i * 14) / 42 % 2}", WHITE_STAINED_GLASS, .219, .646 + .46 * t, 0.0, size, size, size, .7 * t)
        }
    }
}
