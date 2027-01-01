package ru.arc.staffspells

import org.bukkit.Material
import org.joml.Quaternionf
import org.joml.Vector3f
import ru.arc.eliteloot.BladeStyle
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.sin

/** All positions are relative to the caster's original feet. The dash does not drag the cuts. */
internal fun bladeRiftArt(age: Int, move: BladeMove, points: List<Vector3f>, end: Vector3f): List<StaffDisplayPart> {
    if (age !in 0 until move.duration || points.isEmpty() || !end.lengthSquared().isFinite()) return emptyList()
    val count = if (move == BladeMove.COUNTER) 1 else minOf(3, points.size)
    for (i in 0 until count) if (!points[i].lengthSquared().isFinite()) return emptyList()
    val hit = bladeContactTick(BladeStyle.RIFT, move, 0)
    return buildList(48) {
        val cuts = if (move == BladeMove.COUNTER) 2 else 3
        repeat(cuts) { i -> riftCut(points[i % count], i, age, hit, move) }
        if (move != BladeMove.COUNTER) riftLane(age, hit, end.z)
        when (move) {
            BladeMove.AWAKENED -> repeat(3) { i -> riftShade(points[0], i, age, hit) }
            BladeMove.COUNTER -> riftShade(points[0], 0, age, hit)
            BladeMove.NORMAL -> Unit
        }
    }
}

/** The player has already dashed. A transverse blade sweeps back along the two banks of the actual lane. */
private fun MutableList<StaffDisplayPart>.riftLane(age: Int, hit: Int, distance: Float) {
    val fade = 1f - riftEase((age - hit) / 5f)
    val sweep = riftEase(age.toFloat() / hit)
    val z = distance + (RIFT_START - distance) * sweep
    val skew = minOf(.59f, distance - z, z - RIFT_START).coerceAtLeast(0f)
    val flare = 1f - riftEase(age / 4f) + riftEase((age - hit + 2f) / 2f)
    for (s in -1..1 step 2) {
        val x = RIFT_HALF_WIDTH * s
        riftBar("rift:bank:$s", Material.AMETHYST_BLOCK, Vector3f(x, .09f, RIFT_START),
            Vector3f(x, .09f, distance), .085f + .096f * flare, .1f, fade)
    }
    riftBar("rift:return", Material.PEARLESCENT_FROGLIGHT, Vector3f(-RIFT_HALF_WIDTH, .13f, z + skew),
        Vector3f(RIFT_HALF_WIDTH, .13f, z - skew), .08f, .09f + .17f * flare, fade)
}

private fun riftEase(value: Float): Float {
    val t = value.coerceIn(0f, 1f)
    return t * t * (3f - 2f * t)
}

private fun MutableList<StaffDisplayPart>.riftBar(
    id: String, mat: Material, from: Vector3f, to: Vector3f, width: Float, depth: Float, fade: Float,
) {
    val delta = Vector3f(to).sub(from)
    val length = delta.length()
    val q = if (length > .0001f) Quaternionf().rotationTo(Vector3f(0f, 0f, 1f), delta.div(length)) else Quaternionf()
    add(StaffDisplayPart(mat, Vector3f(from).lerp(to, .5f),
        Vector3f(width, depth, length.coerceAtLeast(.001f)).mul(fade.coerceAtLeast(.001f)), q, identity = id))
}

/** A staggered opening, a frozen bevel, a single white snap. The banks become glass splinters. */
private fun MutableList<StaffDisplayPart>.riftCut(
    foot: Vector3f, i: Int, age: Int, hit: Int, move: BladeMove,
) {
    val counter = hit == 0
    val beat = age - hit
    val open = if (counter) 1f else riftEase((age + 2f - i * 1.5f) / 4f)
    val snap = riftEase((beat + 2f) / 2f)
    val breakUp = riftEase(beat / 6f)
    val vanish = 1f - riftEase((beat - 2f) / 9f)
    val glass = 1f - riftEase((beat - 5f) / 7f)
    val live = open * vanish
    val sign = if (i == 1) -1f else 1f
    val roll = when (i) { 0 -> -.64f; 1 -> .58f; else -> -.87f }
    val yaw = if (counter) .17f + .29f * i else when (i) { 0 -> .94f; 1 -> .81f; else -> -.76f }
    val plane = Quaternionf().rotationY(yaw).rotateZ(roll + .09f * sign * (open - breakUp))
    val height = when (i) { 0 -> .98f; 1 -> 1.04f; else -> .91f }
    val origin = Vector3f(foot).add(.08f * sign, height, if (i == 1 && !counter) .29f else -.31f)
    val drift = .16f * sin(age * .38f + i) * (1f - snap)
    val half = (if (i == 0) 1.56f else 1.33f) * (.78f + .22f * open + .14f * snap - .34f * breakUp)
    val gap = (.025f + .116f * open * (1f - snap)) * (1f - breakUp)
    val id = "rift:cut:$i:"
    fun at(x: Float, y: Float, z: Float = 0f) = plane.transform(Vector3f(x, y, z)).add(origin)
    fun edge(name: String, mat: Material, a: Vector3f, b: Vector3f, w: Float, fade: Float = live) =
        riftBar(id + name, mat, a, b, w, w * .85f, fade)

    // Each side keeps its own dark facet. Neither face fills the aiming lane above the cut.
    val ink = Material.BLACK_CONCRETE
    val pearl = Material.PEARLESCENT_FROGLIGHT
    val amethyst = Material.AMETHYST_BLOCK
    for (s in -1..1 step 2) {
        val step = .19f * breakUp * s
        edge("void:$s", ink, at(-.04f * s, step), at(half * .82f * s, step),
            .027f + gap * 1.23f, live * (1f - breakUp))
        edge("rim:$s", if (s == 1) amethyst else Material.PURPLE_CONCRETE,
            at(-half * (.77f - .66f * breakUp), s * (gap + .69f * breakUp), -.017f + s * .47f * breakUp),
            at(half * (1f - .72f * breakUp), s * (gap * .24f + .41f * breakUp), .018f), .082f + .071f * breakUp, live)
    }
    val returning = if (counter) 0f else riftEase((age - 4f) / (hit - 4f))
    val runner = half * (1f - 1.7f * open + 1.42f * returning) + drift
    val flash = (1f - riftEase(beat / 4f)) * snap
    val center = runner * (1f - snap)
    val span = .33f + (half - .33f) * snap
    val h = .07f + gap + .48f * breakUp
    edge("flash", pearl, at(center - span, h - .09f * snap, -.052f),
        at(center + span, h - .09f * snap, -.052f), .092f + .117f * flash,
        live * (1f - riftEase(beat / 5f)))

    if (counter) edge("wake", Material.SEA_LANTERN, at(-half * .96f, -h, .044f),
        at(half * .42f, -h, .044f), .058f + .041f * flash, vanish * (1f - .48f * breakUp))

    if (move == BladeMove.AWAKENED) return
    // Smaller companion cuts have different lengths and slopes. Their tips fly out after the snap.
    for (s in -1..1 step 2) {
        val away = s * (.27f * (1f - snap) + .17f + .59f * breakUp)
        val start = at(-half * .85f * s, away, .17f * s)
        val finish = at(half * .43f * s, away * .49f, .037f * s)
        edge("echo:$s", if (s == 1) Material.MAGENTA_CONCRETE else amethyst, start, finish, .064f, live)
        val x = half * s * (.86f + .1f * breakUp)
        val y = s * (.096f + .18f * breakUp)
        edge("spark:$s", pearl, at(x - .08f, y - .18f), at(x + .08f, y + .18f),
            .063f, live * (.31f + 1.27f * flash))
    }
    repeat(6) { j ->
        val s = if (j % 2 == 0) -1f else 1f
        val spin = sin(i * 3f + j * 2.4f)
        val u = riftEase((beat + 1f - (j % 3) * .52f) / 10f)
        val x = (j - 2.5f) * .4f + .3f * spin * u
        val y = s * (.25f * (1f - snap) + .125f + u * (.46f + abs(spin) * .53f))
        val point = at(x, y, spin * (.29f + u * .58f))
        point.y = (point.y + .32f * sin(PI * u).toFloat() - .56f * u * u).coerceAtLeast(.09f)
        val mat = when (j % 3) { 0 -> amethyst; 1 -> Material.CRYING_OBSIDIAN; else -> pearl }
        val scale = (.42f * open + .76f * snap) * glass
        add(StaffDisplayPart(mat, point, Vector3f(.23f + .084f * spin, .079f, .115f).mul(scale.coerceAtLeast(.001f)),
            Quaternionf(plane).rotateY(spin * (.5f + 3.2f * u)).rotateZ(s * (.23f + 2.8f * u)),
            identity = id + "glass:$j"))
    }
}

/** Two low flanks and a diving third silhouette. A counter starts at the meeting of the blades. */
private fun MutableList<StaffDisplayPart>.riftShade(foot: Vector3f, i: Int, age: Int, hit: Int) {
    val counter = hit == 0
    val high = i == 2
    val beat = age - hit
    val rise = if (counter) 1f else riftEase((beat + 11f) / 5f)
    val bind = riftEase((beat + 5f) / 5f)
    val pass = riftEase(beat / 5f)
    val leave = riftEase((beat - 3f) / 9f)
    val scale = (rise * (1f - leave)).coerceAtLeast(.001f)
    val side = if (i == 1) -1f else 1f
    // Inward local +Z always points at the first target. Its feet remain the fixed pivot.
    val heading = when {
        counter -> 2.12f
        high -> -.33f
        i == 0 -> -2.13f
        else -> 1.07f
    }
    val angle = heading + side * (.18f * (1f - bind) - .14f * pass)
    val facing = Quaternionf().rotationY(angle)
    val range = (if (high) 1.91f else 2.01f) + (1f - bind) * (if (high) .37f else .81f) - .29f * pass + .68f * leave
    val root = facing.transform(Vector3f(0f, 0f, -range)).add(foot)
    val hip = if (high) 2.21f + .26f * (1f - bind) - .34f * pass else .64f + .11f * (1f - bind)
    val pitch = if (high) .47f + .47f * bind + .18f * pass else .11f + .29f * bind - .08f * pass
    val body = Quaternionf(facing).rotateX(pitch).rotateZ(.09f * side)
    val id = "rift:shade:$i:"
    val ink = Material.BLACK_CONCRETE
    val cloak = Material.CRYING_OBSIDIAN
    val pearl = Material.PEARLESCENT_FROGLIGHT
    fun place(p: Vector3f): Vector3f = p.mul(scale).add(root).add(0f, if (high) 1.1f * (1f - scale) else 0f, 0f)
    fun bodyAt(x: Float, y: Float, z: Float = 0f) = body.transform(Vector3f(x, y, z)).add(0f, hip, 0f)
    fun local(x: Float, y: Float, z: Float) = facing.transform(Vector3f(x, y, z))
    fun box(name: String, mat: Material, center: Vector3f, size: Vector3f, q: Quaternionf) =
        add(StaffDisplayPart(mat, place(center), size.mul(scale), Quaternionf(q), identity = id + name))
    fun bar(name: String, mat: Material, a: Vector3f, b: Vector3f, w: Float, h: Float = w) {
        val l = Vector3f(b).sub(a)
        val len = l.length()
        val q = Quaternionf().rotationTo(Vector3f(0f, 0f, 1f), l.div(len))
        box(name, mat, Vector3f(a).lerp(b, .5f), Vector3f(w, h, len), q)
    }
    box("body", cloak, bodyAt(0f, .34f), Vector3f(.51f, .72f, .31f), body)
    val head = bodyAt(0f, .93f)
    val look = Quaternionf(facing).rotateX(if (high) .7f else .16f)
    box("hood", ink, Vector3f(head), Vector3f(.525f, .51f, .53f), look)
    box("eyes", pearl, look.transform(Vector3f(0f, -.012f, .27f)).add(head), Vector3f(.40f, .061f, .033f), look)
    bar("scarf", Material.AMETHYST_BLOCK, bodyAt(.17f * side, .65f, -.07f),
        bodyAt(.47f * side, .34f + .16f * sin(age * .57f + i), -.66f - bind * .27f), .235f, .126f)
    for (s in -1..1 step 2) {
        val step = if (s * side < 0f) .32f - .18f * pass else -.51f - .19f * bind
        val ankle = if (high) local(.23f * s, hip - .36f + .21f * s, -.55f - .15f * s)
            else local(.17f * s, if (step > 0) .04f else .21f, step)
        bar("leg:$s", if (s * side < 0f) ink else cloak, local(.127f * s, hip + .065f, 0f), ankle, .241f, .249f)
    }
    bar("free", ink, bodyAt(.351f * side, .56f), bodyAt(.54f * side, .17f, -.46f - .16f * bind), .237f)
    val shoulder = bodyAt(-.336f * side, .56f)
    val wind = 1f - bind
    val hand = local(-side * (.28f + .42f * wind - .37f * pass),
        hip + (if (high) .06f else .39f) + .59f * wind - .31f * pass,
        (if (high) 1.04f else .83f) - .68f * wind - .22f * pass)
    bar("sleeve", cloak, shoulder, hand, .247f)
    val contactHeight = when { high -> 1.39f; i == 1 -> .72f; else -> 1.07f }
    val aim = Vector3f(0f, contactHeight, range).sub(Vector3f(hand).rotateY(-angle))
    val reach = aim.length()
    aim.normalize().rotateX(-1.34f * wind + .72f * pass).rotateY(side * (.83f * wind - .86f * pass))
    val blade = Quaternionf(facing).mul(Quaternionf().rotationTo(Vector3f(0f, 0f, 1f), aim))
    val length = 1.22f + (reach - 1.22f) * bind * (1f - pass)
    fun steel(z: Float) = blade.transform(Vector3f(0f, 0f, z)).add(hand)
    box("guard", Material.MAGENTA_CONCRETE, steel(.115f), Vector3f(.48f, .146f, .12f), blade)
    box("blade", pearl, steel((.14f + length) * .5f), Vector3f(.157f, .085f, length - .14f), blade)
}
