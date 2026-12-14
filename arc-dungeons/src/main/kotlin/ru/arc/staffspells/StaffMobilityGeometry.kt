package ru.arc.staffspells

import org.bukkit.Material
import org.bukkit.Particle
import org.bukkit.util.Vector
import org.joml.Quaternionf
import org.joml.Vector3f
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.sin

private const val PI_M = 3.1415927f
internal const val STAFF_MOBILITY_AFTERIMAGE_TICKS = 8

/** The path keeps only the samples needed by planted details, never a predicted landing. */
internal class StaffMobilityPath(direction: Vector, private val origin: Vector = Vector(), tether: Vector? = null) {
    private val yaw = if (direction.x.isFinite() && direction.z.isFinite() &&
        direction.x * direction.x + direction.z * direction.z > 1e-9) atan2(direction.x, direction.z).toFloat() else 0f
    val facing = Quaternionf().rotationY(yaw)
    val feet = Vector3f()
    val apex = Vector3f()
    val step = Vector3f()
    val hook = tether?.let { Vector3f(it.x.toFloat(), it.y.toFloat(), it.z.toFloat()).rotateY(-yaw) }
    var apexTick = 0
        private set

    fun sample(tick: Int, at: Vector, duration: Int) {
        feet.set((at.x - origin.x).toFloat(), (at.y - origin.y).toFloat(), (at.z - origin.z).toFloat()).rotateY(-yaw)
        if (feet.y >= apex.y) {
            apex.set(feet)
            apexTick = tick
        }
        if (tick <= duration / 2) step.set(feet)
    }
}

/** A blink has two stationary ends. All other bodies are local to the caster's sampled feet. */
internal fun staffMobilityDisplayParts(
    spell: StaffSpell,
    ageTicks: Int,
    durationTicks: Int,
    direction: Vector,
    path: StaffMobilityPath = StaffMobilityPath(direction),
): List<StaffDisplayPart> {
    if (spell == StaffSpell.INFERNO || ageTicks >= durationTicks + STAFF_MOBILITY_AFTERIMAGE_TICKS) return emptyList()
    val t = ageTicks.toFloat()
    val stop = durationTicks.toFloat()
    val feet = path.feet
    fun ease(a: Float, b: Float) = staffPhase(t, a, b)
    val life = 1f - ease(stop, stop + 7f)
    val frame = StaffLocalParts("mobility:${spell.id}:", fixedSlots = true)
    with(frame) {
        when (spell) {
            StaffSpell.MARK, StaffSpell.LUNAR, StaffSpell.NECROMANCER, StaffSpell.REQUIEM ->
                blinkEnd(spell, t, life, entry = false)
            StaffSpell.CHAIN -> {
                val strike = ease(0f, 4f)
                val tail = ease(3f, 10.5f)
                for (s in -1..1 step 2) {
                    fun knot(i: Int): Vector3f {
                        val u = lightningKnots[i]
                        val spread = lightningSpread[i] + if (i == lightningKnots.lastIndex) .44f * (1f - strike) else 0f
                        return Vector3f(-feet.x * (1f - u) + s * spread,
                            .09f - feet.y * (1f - u) + sin(PI_M * u) * (.21f + .12f * sin(i * 5.3f + s)),
                            (.14f - feet.z) * (1f - u) - .16f * u - .8f * (1f - strike) * u * u)
                    }
                    var prev = knot(0)
                    for (i in 1..lightningKnots.lastIndex) {
                        val u = lightningKnots[i]
                        val p = knot(i)
                        val f = 1f - staffPhase(tail, u - .14f, u + .015f)
                        val lit = abs(u - strike) < .16f
                        line("spark-$s-$i", if (lit || s < 0) Material.SEA_LANTERN else Material.BLUE_ICE,
                            prev, p, (if (lit) .112f else .077f) * f)
                        if (i == 3 || i == 7) line("fork-$s-$i", Material.LIGHT_BLUE_STAINED_GLASS, p,
                            Vector3f(p).add(s * .31f, .09f, -.56f), .061f * f)
                        prev = p
                    }
                }
            }
            StaffSpell.FROST -> {
                // Both rails and the frost between them occupy fixed intervals along the actual slide.
                val front = feet.z - .09f
                val back = maxOf(-.16f, front - 5.7f + 5.7f * ease(stop, stop + 7f))
                repeat(9) { i ->
                    val a = maxOf(back, i * 1.36f - .16f)
                    val b = minOf(front, (i + 1) * 1.36f - .16f)
                    val mid = (a + b) / 2f
                    val white = staffPhase(front - mid, .18f, 1.95f)
                    val w = staffPhase(mid - back, 0f, 1.36f) * life
                    val x = -feet.x * (1f - (mid / maxOf(.1f, front)).coerceIn(0f, 1f))
                    val z = mid - feet.z
                    val ice = if (white > .72f) Material.PACKED_ICE else if (white > .18f) Material.ICE
                        else Material.LIGHT_BLUE_STAINED_GLASS
                    box("track-$i", ice, Vector3f(x, .023f, z), Vector3f(.62f * w, .043f, b - a))
                    for (s in -1..1 step 2) box("rail-$s-$i", if (white > .48f) Material.SNOW_BLOCK else Material.SEA_LANTERN,
                        Vector3f(x + s * .345f, .055f, z), Vector3f(.079f * w, .065f * w, b - a))
                }
                for (s in -1..1 step 2) {
                    box("runner-$s", Material.PACKED_ICE, Vector3f(s * .32f, .066f, .09f), Vector3f(.14f, .07f, 1.64f).mul(life))
                    box("fin-$s", Material.BLUE_ICE, Vector3f(s * .35f, .26f, .52f), Vector3f(.14f, .40f, .18f).mul(life))
                }
                box("frost-nose", Material.SNOW_BLOCK, Vector3f(0f, .18f, .86f), Vector3f(.55f, .16f, .46f).mul(life))
            }
            StaffSpell.ICICLE -> {
                val kick = stop / 2f
                val build = ease(kick - 3f, kick)
                val split = ease(kick + 4f, kick + 10f)
                val at = Vector3f(path.step).sub(feet).add(.10f, -.12f - .45f * (1f - build), 0f)
                step(at, build * (1f - ease(kick + 5f, kick + 11f)), split, falling = true)
                for (s in -1..1 step 2) line("spur-$s", Material.ICE,
                    Vector3f(.27f * s, .01f, -.07f), Vector3f(.39f * s, .41f, .17f), .145f * life)
            }
            StaffSpell.LANCE -> {
                val bend = sin(PI_M * (t / 4f).coerceIn(0f, 1f))
                val settle = 1f - ease(stop, stop + 5f)
                val grip = Vector3f(-.33f, .13f + .76f * settle, .34f)
                val tip = Vector3f(-.21f, .11f + .75f * settle, 2.2f)
                    .lerp(Vector3f(-.3f, .041f, 1.66f).sub(feet), 1f - ease(3f, 6.5f))
                val axis = Vector3f(tip).sub(grip)
                if (axis.lengthSquared() < .0001f) axis.set(0f, 0f, 1f) else axis.normalize()
                fun along(d: Float) = Vector3f(tip).fma(-d, axis)
                val butt = Vector3f(grip).fma(-.47f + .39f * bend, axis)
                butt.y = minOf(butt.y, 1.04f)
                line("shaft", Material.IRON_BLOCK, butt, along(.47f), .126f * life)
                line("tip", Material.QUARTZ_BLOCK, along(.49f), tip, .154f * life)
                for (s in -1..1 step 2) line("wing-$s", Material.GOLD_BLOCK, along(.45f),
                    along(.85f).add(s * (.33f - .13f * bend), 0f, 0f), .107f * life)
                repeat(3) { i -> box("collar-$i", Material.GOLD_BLOCK, along(.56f + i * (.29f - .14f * bend)), Vector3f(.18f * life)) }
                box("butt", Material.COPPER_BLOCK, butt, Vector3f(.235f * life))
            }
            StaffSpell.EMBER -> {
                for (s in -1..1 step 2) {
                    fun jet(u: Float) = Vector3f(s * (.17f + .47f * u), .38f - (.23f + .6f * feet.y) * u, .04f + 2.04f * u)
                    for (i in 0..5) {
                        val f = (1f - ease(3f + i * 1.13f, 6f + i * 1.13f)) * life
                        val a = jet(i / 6f)
                        val b = jet((i + 1f) / 6f)
                        line("jet-$s-$i", if (i % 2 == 0) Material.ORANGE_CONCRETE else Material.MAGMA_BLOCK,
                            a, b, (.235f - .021f * i) * f)
                        line("core-$s-$i", if (i < 3) Material.OCHRE_FROGLIGHT else Material.GOLD_BLOCK,
                            a.add(0f, .09f * f, 0f), b.add(0f, .09f * f, 0f), .087f * f)
                    }
                }
                box("nozzle", Material.BLACKSTONE, Vector3f(0f, .39f, -.25f), Vector3f(.33f * (1f - ease(4f, 9f))))
            }
            StaffSpell.NOVA -> {
                val end = path.hook?.let { Vector3f(it).sub(feet) } ?: Vector3f(-.36f, .67f, 2.6f)
                val reach = minOf(2.6f, end.z)
                val hook = Vector3f(-.36f, .67f, reach).lerp(end, ease(0f, 5f))
                val wrap = maxOf(ease(stop - 6f, stop + 1f), 1f - staffPhase(end.z, .5f, 2.4f))
                fun vine(u: Float): Vector3f {
                    val a = PI_M * 2f * u
                    val slack = (1f - ease(6f - 5f * u, 10f - 5f * u)) * sin(PI_M * u)
                    val p = Vector3f(-.36f, .91f, .4f).lerp(hook, u)
                        .add(.33f * sin(2 * a) * slack, (.28f * cos(2 * a) - .16f) * slack, 0f)
                    return p.lerp(Vector3f(-.36f - .34f * sin(a), .91f + .41f * u - .12f * sin(a),
                        .4f + .64f * sin(PI_M * u) - .32f * u), wrap)
                }
                var head = vine(0f)
                for (i in 0 until 16) {
                    val u = (i + 1) / 16f
                    val p = vine(u)
                    line("vine-$i", if (i % 3 == 0) Material.BIRCH_LEAVES else Material.MOSS_BLOCK,
                        head, p, (.128f - .044f * u) * life)
                    if (i % 4 == 2) line("thorn-$i", Material.BIRCH_LEAVES, p,
                        Vector3f(p).add(if (i % 8 == 2) .21f else -.21f, .16f, -.15f), .087f * life)
                    head = p
                }
                for (s in -1..1 step 2) line("hook-$s", Material.FLOWERING_AZALEA_LEAVES, head,
                    Vector3f(head).add(.31f * s, .18f, -.38f), .146f * life)
            }
            StaffSpell.FAULT -> {
                for (s in -1..1 step 2) repeat(5) { i ->
                    val head = 1f - i / 4f
                    val drop = ease(stop - 2f, stop) * (1f - ease(stop, stop + 3.4f)) * head * head
                    val f = ease(-2f, 1.3f + i * .42f) * (1f - ease(stop + .4f * i, stop + 5f + .4f * i))
                    val q = Quaternionf().rotationXYZ(-.39f + .95f * drop, .1f * s, s * (.12f + .05f * i))
                    val h = (.34f + .5f * head) * (1f - .32f * drop)
                    val w = .35f + .16f * head
                    val at = Vector3f(s * (.75f + .105f * i), (.48f * h - .11f * drop) * f - feet.y.coerceIn(0f, .3f),
                        1.14f - i * .63f)
                    box("bank-$s-$i", if (i % 2 == 0) Material.POLISHED_BASALT else Material.DEEPSLATE,
                        at, Vector3f(w, h, .54f).mul(f), q)
                    box("lip-$s-$i", if (i == 0) Material.AMETHYST_BLOCK else Material.PURPUR_BLOCK,
                        q.transform(Vector3f(0f, (h * .5f + .016f) * f, 0f)).add(at), Vector3f(w * .92f, .06f, .45f).mul(f),
                        Quaternionf(q))
                }
            }
            StaffSpell.GALE -> {
                val bank = ease(3f, 10f) * (1f - ease(13f, 21f))
                val open = .69f + .31f * ease(0f, 5f)
                for (s in -1..1 step 2) {
                    val span = open * (1.55f - s * bank * .63f)
                    val fold = s * bank
                    var last = Vector3f(.21f * s, 1.02f, -.18f)
                    repeat(5) { i ->
                        val u = (i + 1) / 5f
                        val land = ease(stop - 4f + 2f * u, stop + 2f + u)
                        val rise = (.46f - fold * .48f) * u + .17f * sin(PI_M * u)
                        val base = Vector3f(s * (.21f + span * .66f * u), 1.04f + rise - .42f * land * u,
                            -.2f - u * (.34f + .22f * fold))
                        val tip = Vector3f(s * (.24f + span * (.19f + u * .88f)),
                            .98f + rise + .12f * u - land * (.75f + .32f * u), -.85f - u * (.73f + .37f * fold))
                        val mid = Vector3f(base).lerp(tip, .69f).add(0f, .092f, 0f)
                        line("spar-$s-$i", Material.QUARTZ_BLOCK, last, base, .121f * life)
                        line("feather-$s-$i", if (i % 2 == 0) Material.WHITE_CONCRETE else Material.LIGHT_BLUE_STAINED_GLASS,
                            base, mid, .202f * life, .136f * life)
                        line("tip-$s-$i", Material.SNOW_BLOCK, mid, tip, .097f * life, .086f * life)
                        last = base
                    }
                }
            }
            StaffSpell.TIDE -> {
                val wake = ease(-1f, 4f)
                val wash = ease(stop - 3f, stop + 3f)
                val swell = sin(PI_M * wash)
                for (s in -1..1 step 2) {
                    fun crest(u: Float) = Vector3f(s * (.18f + u * (1.37f - 1.11f * wash) * wake),
                        .078f - feet.y.coerceIn(0f, .85f) * u + .28f * sin(PI_M * u) * wake + .59f * swell * (.33f + .67f * u),
                        -.12f - u * (3.25f - 2.85f * wash) * wake + .75f * wash)
                    for (i in 0..6) {
                        val u = i / 7f
                        val a = crest(u)
                        val b = crest((i + 1) / 7f)
                        val w = life * (.235f - .11f * u)
                        line("wake-$s-$i", Material.CYAN_STAINED_GLASS, a, b, w)
                        line("foam-$s-$i", if (i % 3 == 0) Material.BLUE_ICE else Material.SEA_LANTERN,
                            a.add(0f, w * .45f, 0f), b.add(0f, w * .45f, 0f), w * .39f)
                    }
                }
            }
            StaffSpell.PRISM -> {
                val turn = ease(2f, 7f) * (1f - ease(11f, 17f))
                val growth = ease(-1f, 5f)
                for (i in -1..1) {
                    fun strand(u: Float): Vector3f {
                        val bow = sin(PI_M * u) * turn
                        return Vector3f(-.13f + (1.04f + i * .28f) * bow,
                            .3f - feet.y.coerceIn(0f, .6f) * u + (.49f + i * .28f) * bow,
                            -.28f - (.49f + 3.49f * growth) * u * life)
                    }
                    var last = strand(0f)
                    repeat(9) { j ->
                        val p = strand((j + 1) / 9f)
                        val w = (.119f - .032f * j / 9f) * life * (if (i == 0) 1f else staffPhase(turn, .035f, .23f))
                        line("ray-$i-$j", if (turn < .16f || j == 0 || j == 8) Material.SEA_LANTERN else spectrum(i),
                            last, p, w)
                        last = p
                    }
                }
            }
            StaffSpell.GRAVITY -> {
                repeat(7) { i ->
                    val peak = path.apexTick.toFloat()
                    val release = peak + 4.4f + .24f * i
                    val catchUp = ease(minOf(release, stop - 1f), stop)
                    val clock = peak + (minOf(t, stop) - peak) * catchUp
                    val a = 2f * PI_M * i / 7f + .151f * clock
                    val radius = .81f + .22f * (i % 3) + .27f * staffPhase(clock, 5f, 12f)
                    val sink = staffPhase(clock, stop * .69f, stop)
                    val lift = .36f + .153f * i + .47f * staffPhase(clock, 6f, 12f)
                    val p = Vector3f(path.apex).sub(feet).mul(1f - catchUp).add(cos(a) * radius,
                        lift + (.17f - lift) * sink, sin(a) * radius)
                    val size = (.26f + .021f * i) * life
                    val q = Quaternionf().rotationXYZ(.18f + .34f * sin(a), a, -.27f * cos(a))
                    box("stone-$i", if (i % 2 == 0) Material.DEEPSLATE_BRICKS else Material.OBSIDIAN, p,
                        Vector3f(size, size * .79f, size), q)
                    box("mineral-$i", if (i % 2 == 0) Material.PURPUR_BLOCK else Material.AMETHYST_BLOCK,
                        q.transform(Vector3f(0f, size * .407f, 0f)).add(p), Vector3f(.96f, .079f, .78f).mul(size), Quaternionf(q))
                }
            }
            StaffSpell.OSSUARY -> {
                repeat(10) { i ->
                    val base = 10f * i / 9f
                    val s = if (i % 2 == 0) -1f else 1f
                    val past = feet.z - base + maxOf(0f, t - stop) * .52f
                    val rise = staffPhase(past, -1.6f, -.38f)
                    val fall = staffPhase(past, .09f, 2.17f)
                    val bend = staffPhase(past, .46f, 2.28f)
                    val f = rise * (1f - staffPhase(past, 1.73f, 2.84f)) * life
                    val floor = .05f - feet.y.coerceIn(0f, .38f)
                    val z = base - feet.z
                    val a = Vector3f(s * .72f, floor, z)
                    val elbow = Vector3f(s * (.72f + .43f * rise), floor + .62f * rise * (1f - fall), z - .57f * fall)
                    val tip = Vector3f(s * (.50f + .48f * bend), floor + 1.05f * rise * (1f - bend), z - .17f - 1.06f * bend)
                    line("rib-$i", Material.BONE_BLOCK, a, elbow, .184f * f)
                    box("joint-$i", Material.CALCITE, elbow, Vector3f(.216f * f))
                    line("tip-$i", Material.BONE_BLOCK, elbow, tip, .115f * f)
                }
            }
            StaffSpell.INFERNO -> return emptyList()
        }
    }
    return frame.pose(path.facing)
}

private val lightningKnots = floatArrayOf(0f, .09f, .16f, .29f, .35f, .48f, .56f, .67f, .73f, .85f, .89f, 1f)
private val lightningSpread = floatArrayOf(0f, .37f, .31f, .8f, .54f, .93f, .55f, .72f, .38f, .48f, .19f, 0f)
private val faultLine = floatArrayOf(0f, .22f, -.04f, .21f, -.19f, -.03f, -.21f, 0f)

private fun StaffLocalParts.blinkEnd(spell: StaffSpell, t: Float, life: Float, entry: Boolean) {
    fun ease(a: Float, b: Float) = staffPhase(t, a, b)
    when (spell) {
        StaffSpell.MARK -> {
            val gap = if (entry) ease(0f, 5f) else 1f - ease(4f, 10f)
            for (s in -1..1 step 2) {
                fun edge(i: Int): Vector3f {
                    val u = i / 7f
                    val arch = sin(PI_M * u)
                    val x = faultLine[i] + s * (.018f + gap * (.38f + .69f * arch))
                    return Vector3f(x, .07f + u * 2.35f,
                        (if (entry) -.75f * x else -.59f - .36f * x) + arch * .14f)
                }
                var last = edge(0)
                for (i in 1..7) {
                    val b = edge(i)
                    val w = (.10f + .19f * sin(PI_M * (i - .5f) / 7f)) * life
                    fun panel(p: Vector3f) = Vector3f(p).add(s * w * .64f, 0f, .03f)
                    line("rift-$s-$i", if (i % 3 == 0) Material.CRYING_OBSIDIAN else Material.PURPLE_CONCRETE,
                        panel(last), panel(b), w, .15f * life)
                    line("edge-$s-$i", if (gap < .15f) Material.PEARLESCENT_FROGLIGHT else Material.AMETHYST_BLOCK,
                        last, b, .082f * life)
                    if (i == 2 || i == 5) line("pin-$s-$i", Material.AMETHYST_BLOCK,
                        panel(b), panel(b).add(s * w * 1.41f, s * .18f, .12f), .135f * life)
                    last = b
                }
            }
        }
        StaffSpell.LUNAR -> {
            val travel = ease(0f, 11f)
            val phase = if (entry) 1f - ease(1f, 9f) else ease(0f, 7f)
            val r = if (entry) .91f else .79f
            fun point(i: Int): Vector3f {
                val a = (i / 14f - .5f) * 3.54f
                val dx = (if (entry) r else -r) * cos(a)
                return Vector3f((if (entry) .11f else -.71f) + .79f * dx,
                    (if (entry) 1.13f + .14f * travel else .88f + .6f * travel) + r * sin(a),
                    (if (entry) .08f else -1.06f + 2.12f * travel) - .72f * dx)
            }
            var prev = point(0)
            for (i in 0..13) {
                val p = point(i + 1)
                val w = (.027f + (.07f + .14f * phase) * sin(PI_M * (i + .5f) / 14f)) * life
                line("moon-$i", if (i % 3 == 0) Material.SEA_LANTERN else Material.SNOW_BLOCK, prev, p, w)
                prev = p
            }
        }
        StaffSpell.REQUIEM -> {
            val angle = if (entry) -.25f + 1.33f * ease(0f, 5f) else .99f * exp(-.146f * t) * cos(.57f * t)
            val q = Quaternionf().rotationX(-angle)
            val pivot = Vector3f(-.66f, 1.65f, if (entry) 0f else .16f)
            fun at(x: Float, y: Float, z: Float) = q.transform(Vector3f(x, y, z).mul(life)).add(pivot)
            line("chain", Material.IRON_CHAIN, pivot, at(0f, -.43f, 0f), .085f * life)
            box("lantern", Material.SOUL_LANTERN, at(0f, -.635f, 0f), Vector3f(.54f, .59f, .54f).mul(life), Quaternionf(q))
            for (s in -1..1 step 2) {
                box("cap-$s", Material.COPPER_BLOCK, at(0f, -.635f + .215f * s, 0f),
                    Vector3f(.436f, .073f, .436f).mul(life), Quaternionf(q))
                for (b in -1..1 step 2) line("wire-$s-$b", Material.GOLD_BLOCK,
                    at(s * .164f, -.43f, b * .164f), at(s * .164f, -.83f, b * .164f), .045f * life)
            }
            box("loop", Material.GOLD_BLOCK, at(0f, -.325f, 0f), Vector3f(.161f, .113f, .141f).mul(life), Quaternionf(q))
        }
        StaffSpell.NECROMANCER -> {
            for (s in -1..1 step 2) repeat(3) { i ->
                val open = if (entry) ease(.56f * i, 5f + .44f * i) else 1f - ease(4f + .52f * i, 11f + .5f * i)
                val drift = .12f * sin(.53f * t + i + s)
                val x = s * (.21f + .32f * i + open * ((if (entry) .85f else 1.15f) - .12f * i) + .51f * drift)
                val y = .91f + .47f * i + drift + .38f * (1f - life)
                val z = if (entry) .11f - .55f * x else -.78f - .37f * x + .22f * open
                val head = Vector3f(x, y, z)
                val mid = Vector3f(x - .085f * s, y - .36f * life, z - .11f)
                val tip = Vector3f(x - s * (.21f + drift), y - (.74f + .11f * i) * life, z - .17f)
                line("shroud-$s-$i", Material.LIGHT_BLUE_STAINED_GLASS, head, mid, .234f * life, .183f * life)
                line("wisp-$s-$i", Material.CYAN_STAINED_GLASS, mid, tip, .11f * life)
                box("head-$s-$i", Material.SEA_LANTERN, head, Vector3f(.27f, .259f, .23f).mul(life))
                for (eye in -1..1 step 2) box("eye-$s-$i-$eye", Material.DARK_PRISMARINE,
                    Vector3f(x + eye * .065f * life, y + .021f * life, z - .121f * life), Vector3f(.049f, .075f, .025f).mul(life))
            }
        }
        else -> Unit
    }
}

private fun StaffLocalParts.step(at: Vector3f, life: Float, split: Float, falling: Boolean) {
    for (a in -1..1 step 2) for (b in -1..1 step 2) {
        val drift = if (a == b) .16f else .05f
        val p = Vector3f(at).add(a * (.305f + split * (.32f + drift)),
            split * (if (falling) -.49f else .46f + drift) - split * split * .91f, b * (.235f + split * (.21f + drift)))
        val q = Quaternionf().rotationXYZ(b * split * .82f, split * .3f, a * split * .96f)
        box("step-$a-$b", if (a == b) Material.PACKED_ICE else Material.BLUE_ICE, p,
            Vector3f(.60f, .175f, .46f).mul(life), q)
        box("cap-$a-$b", Material.ICE, q.transform(Vector3f(0f, .10f * life, 0f)).add(p),
            Vector3f(.58f, .043f, .44f).mul(life), Quaternionf(q))
    }
    line("crack", Material.SNOW_BLOCK, Vector3f(at).add(-.49f, .126f, -.2f),
        Vector3f(at).add(.48f, .126f, .2f), .047f * life * (1f - staffPhase(split, .08f, .45f)))
}

/** This stays at the release point. Braking continues the moving rig on its original handles. */
internal fun staffMobilityAfterimageParts(spell: StaffSpell, ageTicks: Int, direction: Vector): List<StaffDisplayPart> {
    if (ageTicks >= STAFF_MOBILITY_AFTERIMAGE_TICKS) return emptyList()
    val t = ageTicks.toFloat()
    val life = 1f - staffPhase(t, 3f, 8f)
    val frame = StaffLocalParts("afterimage:${spell.id}:", fixedSlots = true)
    with(frame) {
        when (spell) {
            StaffSpell.MARK, StaffSpell.LUNAR, StaffSpell.NECROMANCER, StaffSpell.REQUIEM ->
                blinkEnd(spell, t, life, entry = true)
            StaffSpell.CHAIN -> line("root", Material.SEA_LANTERN, Vector3f(0f, .12f, -.86f),
                Vector3f(0f, .09f, .14f), .091f * life)
            StaffSpell.ICICLE -> step(Vector3f(-.1f, .078f, 0f), life, staffPhase(t, 1.4f, 6f), falling = false)
            StaffSpell.LANCE -> {
                val pin = Vector3f(-.3f, .041f, 1.66f)
                for (s in -1..1 step 2) {
                    line("notch-$s", Material.GOLD_BLOCK, pin,
                        Vector3f(pin).add(s * .44f, 0f, -.35f), .096f * life)
                    line("spark-$s", Material.OCHRE_FROGLIGHT, pin,
                        Vector3f(pin).add(s * .19f, 0f, .23f), .071f * life)
                }
            }
            StaffSpell.EMBER -> {
                for (s in -1..1 step 2) repeat(5) { i ->
                    val age = t - i * .43f
                    val f = staffPhase(age, -1.5f, 1f) * (1f - staffPhase(age, 4f, 7f))
                    val x = s * (.19f + .078f * i)
                    val z = -.79f + i * .37f
                    box("coal-$s-$i", if (age > 4f) Material.BLACKSTONE else Material.MAGMA_BLOCK,
                        Vector3f(x, .025f, z), Vector3f((.28f - .025f * i) * f, .048f, .42f * f))
                    box("lava-$s-$i", Material.ORANGE_CONCRETE, Vector3f(x, .057f, z),
                        Vector3f(.112f * (1f - staffPhase(age, 2f, 5f)) * f, .031f, .32f * f))
                }
            }
            StaffSpell.INFERNO -> return emptyList()
            else -> {
                val material = when (spell) {
                    StaffSpell.FROST -> Material.PACKED_ICE
                    StaffSpell.TIDE -> Material.CYAN_STAINED_GLASS
                    StaffSpell.NOVA -> Material.FLOWERING_AZALEA_LEAVES
                    StaffSpell.PRISM -> Material.PEARLESCENT_FROGLIGHT
                    StaffSpell.GRAVITY -> Material.AMETHYST_BLOCK
                    StaffSpell.FAULT -> Material.DEEPSLATE
                    StaffSpell.OSSUARY -> Material.BONE_BLOCK
                    else -> Material.WHITE_STAINED_GLASS
                }
                for (s in -1..1 step 2) repeat(3) { i ->
                    val spread = .24f + i * .11f + t * .067f
                    box("chip-$s-$i", material, Vector3f(spread * s, .07f + .24f * sin(t * PI_M / 8f), .28f - .28f * i),
                        Vector3f(.12f, .08f, .26f).mul(life), Quaternionf().rotationZ(s * (.23f * i + .27f * t)))
                }
            }
        }
    }
    return frame.pose(StaffMobilityPath(direction).facing)
}

/** Quiet travel accents, with a wider material burst only at departure and arrival. */
internal fun staffMobilityParticleBurst(spell: StaffSpell, impulse: Boolean = false): List<StaffParticleSample> {
    val offsets = if (impulse) listOf(Vector(0.0, 0.18, -0.9), Vector(-0.85, 0.22, -0.3),
        Vector(0.85, 0.22, -0.3), Vector(-0.72, 0.2, 0.64), Vector(0.72, 0.2, 0.64),
        Vector(0.0, 0.26, 1.0))
    else listOf(Vector(0.0, 0.14, -0.2), Vector(-0.32, 0.18, 0.0), Vector(0.32, 0.18, 0.0))
    val particles = when (spell) {
        StaffSpell.MARK -> listOf(Particle.REVERSE_PORTAL, Particle.END_ROD, Particle.REVERSE_PORTAL)
        StaffSpell.CHAIN -> listOf(Particle.ELECTRIC_SPARK, Particle.END_ROD, Particle.ELECTRIC_SPARK)
        StaffSpell.REQUIEM -> listOf(Particle.SOUL, Particle.REVERSE_PORTAL, Particle.SOUL)
        StaffSpell.NECROMANCER -> listOf(Particle.SOUL, Particle.SOUL_FIRE_FLAME, Particle.SOUL)
        StaffSpell.FROST, StaffSpell.ICICLE -> listOf(Particle.SNOWFLAKE, Particle.SNOWFLAKE, Particle.SNOWFLAKE)
        StaffSpell.TIDE -> listOf(Particle.SPLASH, Particle.BUBBLE, Particle.SPLASH)
        StaffSpell.FAULT, StaffSpell.OSSUARY -> listOf(Particle.BLOCK, Particle.DUST, Particle.BLOCK)
        StaffSpell.LANCE -> listOf(Particle.END_ROD, Particle.CRIT, Particle.END_ROD)
        StaffSpell.EMBER -> listOf(Particle.FLAME, Particle.FLAME, Particle.LAVA)
        StaffSpell.GRAVITY -> listOf(Particle.REVERSE_PORTAL, Particle.DUST, Particle.REVERSE_PORTAL)
        StaffSpell.GALE -> listOf(Particle.CLOUD, Particle.END_ROD, Particle.CLOUD)
        StaffSpell.NOVA -> listOf(Particle.HAPPY_VILLAGER, Particle.DUST, Particle.HAPPY_VILLAGER)
        StaffSpell.PRISM -> listOf(Particle.DUST_COLOR_TRANSITION, Particle.END_ROD, Particle.DUST_COLOR_TRANSITION)
        StaffSpell.LUNAR -> listOf(Particle.END_ROD, Particle.REVERSE_PORTAL, Particle.END_ROD)
        StaffSpell.INFERNO -> return emptyList()
    }
    return offsets.mapIndexed { index, offset ->
        val particle = particles[index % particles.size]
        val data = when (particle) {
            Particle.DUST -> staffDust(when (spell) {
                StaffSpell.NOVA -> 0x8FD59A
                StaffSpell.OSSUARY -> 0xDED8C8
                else -> 0x7468C9
            }, 1.05f)
            Particle.DUST_COLOR_TRANSITION -> staffFade(0x8B63FF, 0xF1F6FF, 1.15f)
            Particle.BLOCK -> (if (spell == StaffSpell.OSSUARY) Material.BONE_BLOCK else Material.DEEPSLATE).createBlockData()
            else -> null
        }
        StaffParticleSample(particle, offset, count = if (impulse) 4 else 3,
            spread = if (impulse) Vector(0.25, 0.18, 0.25) else Vector(0.16, 0.12, 0.16), data = data)
    }
}
