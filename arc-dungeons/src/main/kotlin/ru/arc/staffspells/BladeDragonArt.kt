package ru.arc.staffspells

import org.bukkit.Material
import org.joml.Quaternionf
import org.joml.Vector3f
import ru.arc.eliteloot.BladeStyle
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.sin

/** Local +Z is the caster's forward. The counter coils around the attacker, never the caster. */
internal fun bladeDragonArt(age: Int, move: BladeMove, points: List<Vector3f>, end: Vector3f): List<StaffDisplayPart> {
    if (age !in 0 until move.duration) return emptyList()
    val counter = move == BladeMove.COUNTER
    val awake = move == BladeMove.AWAKENED
    val contact = bladeContactTick(BladeStyle.DRAGON, move, 0)
    fun ease(from: Int, to: Int): Float {
        val u = ((age - from).toFloat() / (to - from)).coerceIn(0f, 1f)
        return u * u * (3f - 2f * u)
    }
    val target = if (counter) points.firstOrNull() ?: Vector3f(0f, 0f, 2.45f) else Vector3f(end).add(0f, 0f, 2f)
    val born = if (counter) 1f else .34f + .66f * ease(0, 4)
    val fade = 1f - .997f * ease(move.duration - 8, move.duration - 2)
    val gather = if (counter) 1f else ease(8, if (awake) 16 else 10)
    val lift = if (awake) ease(6, 16) else 0f
    val bite = ease(contact - if (awake) 5 else 4, contact)
    val plunge = lift * (1f - bite)
    val release = ease(contact, contact + 6)
    val leave = ease(contact + 4, move.duration - 2)
    val sweep = born * (1f - bite)
    val size = (if (counter) 1.4f else 1.48f + .22f * lift) * (.27f + .73f * born) * fade

    // Pose the nose first. The hinged jaw, horns and whiskers follow even through the vertical dive.
    val nose = Vector3f(target).add(
        .055f + 1.06f * (1f - born) + .75f * sweep - .68f * plunge + .47f * release - 1.62f * leave,
        1.41f + .79f * sweep + 2.19f * plunge + .69f * release + .65f * leave,
        -.59f + 1.12f * sweep + .87f * plunge + .62f * release + 1.17f * leave,
    )
    // Let the jaw shear across the gathered targets without putting the skull over the reticle.
    if (!counter) nose.fma(bite * (1f - release), Vector3f(.38f, -.19f, .19f))
    val pitch = -.53f + .45f * sweep + .94f * plunge - .9f * lift * ease(13, 20) +
        (if (awake) .99f else .42f) * release + .44f * leave
    val yaw = 3.43f + .22f * sweep - .41f * plunge - .55f * leave
    val pose = Quaternionf().rotationY(yaw).rotateZ(pitch)
    fun place(x: Float, y: Float, z: Float) = Vector3f(x - .54f, y, z).mul(size).rotate(pose).add(nose)
    return buildList(48) {
        fun box(id: String, mat: Material, center: Vector3f, scale: Vector3f, rotation: Quaternionf) {
            add(StaffDisplayPart(mat, center, scale, rotation, identity = "embrace:$id"))
        }
        fun link(id: String, mat: Material, a: Vector3f, b: Vector3f, width: Float, overlap: Float, neck: Boolean = false) {
            val axis = Vector3f(b).sub(a)
            // Pitch the neck through vertical without a half turn of the dorsal crests.
            val direction = if (neck) {
                Quaternionf().rotationZ(atan2(axis.y, axis.x)).rotateY(atan2(hypot(axis.x, axis.y), axis.z))
            } else {
                Quaternionf().rotationY(atan2(axis.x, axis.z)).rotateX(-atan2(axis.y, hypot(axis.x, axis.z)))
            }
            box(id, mat, Vector3f(a).lerp(b, .5f), Vector3f(width, width, axis.length() + overlap), direction)
        }

        // The large, low sweep pulls in around the feet. A counter starts as a tight double coil.
        val radius = if (counter) .98f - .29f * ease(0, 5) + .62f * leave
            else (1f - gather) * (1.1f + (DRAGON_RADIUS - 1.1f) * born) + gather * (1.27f + .32f * leave)
        // Pull the retiring coil behind the group before it rises across the aim line.
        val center = Vector3f(end).lerp(target, gather).add(0f, 0f, 5f * (1f - fade))
        val arc = if (counter) 9.5f + 1.53f * ease(0, 5) - 5.3f * leave
            else 3.26f + 2.28f * born + 1.53f * gather - 2.77f * leave
        fun coil(u: Float): Vector3f {
            val angle = if (counter) 2.11f - arc * u else .76f + .57f * born + .35f * gather + arc * u
            val wave = sin(2f * angle - age * .28f)
            // While circling, skim the attack radius. Uncoil only once the pull starts.
            val r = radius * if (counter) 1f + .114f * wave + .08f * u * (1f - gather)
                else 1f - .044f * (1f - wave) * (1f - gather) + .114f * wave * gather
            val rise = .5f + .5f * cos(angle)
            val height = if (counter) .23f + 1.22f * (1f - u) + .11f * wave
                else .38f + (.54f + .7f * plunge + .39f * wave) * rise + .12f * wave
            return Vector3f(center).add(r * sin(angle), height + .74f * leave * rise, r * cos(angle))
        }
        // A cubic neck joins the back of the skull to the tangent of the moving coil.
        val root = place(-.16f, 0f, 0f)
        val bend = place(-1f, -.06f, 0f)
        val shoulder = coil(0f)
        val arch = Vector3f(shoulder).sub(coil(.08f)).mul(.86f).add(shoulder)
            .add(1.02f + 1.94f * plunge, 1.35f + 2.11f * lift * (1f - release), -1.18f * plunge)
        fun neck(u: Float): Vector3f {
            val v = 1f - u
            return Vector3f(root).mul(v * v * v).fma(3f * v * v * u, bend)
                .fma(3f * v * u * u, arch).fma(u * u * u, shoulder)
        }
        var a = root
        for (i in 0 until 19) {
            val u = i / 18f
            val b = (if (i < 5) neck((i + 1) / 5f) else coil((i - 4) / 14f)).lerp(root, 1f - fade)
            val width = (.56f - .17f * u - .24f * u * u) * (if (counter) .74f else 1f) * (.27f + .73f * born) * fade
            val material = if (i % 3 == 1) Material.PRISMARINE else Material.OXIDIZED_COPPER
            link("body:$i", material, a, b, width, width * .36f, neck = i < 5 && !counter)
            if (i % 3 == 0) {
                val part = last()
                val crest = Vector3f(0f, .56f * width, .09f * width).rotate(part.rotation).add(part.center)
                box("crest:$i", Material.GOLD_BLOCK, crest, Vector3f(.28f, .83f, .43f).mul(width),
                    Quaternionf(part.rotation).rotateX(.72f))
            }
            a = b
        }
        fun feature(id: String, mat: Material, x: Float, y: Float, z: Float, w: Float, h: Float, d: Float,
            roll: Float = 0f, tilt: Float = 0f) {
            box(id, mat, place(x, y, z), Vector3f(w, h, d).mul(size), Quaternionf(pose).rotateZ(roll).rotateX(tilt))
        }
        val gape = (1f - bite) * (.38f + .62f * ease(contact - 8, contact - 2)) + .35f * release
        feature("skull", Material.OXIDIZED_COPPER, 0f, .015f, 0f, .498f, .399f, .473f)
        feature("muzzle", Material.PRISMARINE, .343f, -.026f, 0f, .419f, .18f, .337f)
        feature("nose", Material.DARK_PRISMARINE, .54f, 0f, 0f, .123f, .159f, .351f)
        feature("jaw", Material.OXIDIZED_COPPER, .312f, -.18f - .118f * gape, 0f,
            .411f, .085f, .284f, -.065f - .52f * gape)
        for (s in intArrayOf(-1, 1)) {
            feature("eye:$s", Material.OCHRE_FROGLIGHT, .129f, .089f, s * .239f, .209f, .095f, .052f, -.282f)
            feature("pupil:$s", Material.RED_CONCRETE, .165f, .076f, s * .263f, .046f, .095f, .026f, -.282f)
            feature("horn:$s", Material.GOLD_BLOCK, -.139f, .258f, s * .181f, .109f, .336f, .122f, .369f, s * .4f)
            feature("antler:$s", Material.BONE_BLOCK, -.305f, .436f, s * .279f, .075f, .331f, .092f, .953f, s * .219f)
            feature("tooth:$s", Material.QUARTZ_BLOCK, .425f, -.137f, s * .131f, .068f, .143f, .061f, -.224f)
            feature("mane:$s", Material.DARK_PRISMARINE, -.126f, -.092f, s * .224f, .401f, .14f, .125f, .34f, s * .29f)
            val elbow = place(.225f, -.325f - .11f * gape, s * .491f)
            link("whisker:$s", Material.GOLD_BLOCK, place(.526f, -.03f, s * .149f), elbow, size * .039f, size * .018f)
            link("tip:$s", Material.GOLD_BLOCK, elbow, place(-.14f, -.29f - .13f * gape, s * .602f),
                size * .026f, size * .015f)
        }
        val flash = .002f + ease(contact - 2, contact) * (1f - ease(contact, contact + 4))
        for (s in intArrayOf(-1, 1)) {
            box("bite:$s", if (s == 1) Material.SEA_LANTERN else Material.VERDANT_FROGLIGHT,
                Vector3f(target).add(0f, 1.02f, -.69f), Vector3f(.076f, if (awake) 2.77f else 1.97f, .071f).mul(flash),
                Quaternionf().rotationZ(s * (if (awake) .47f else .93f)).rotateX(.26f))
        }
    }
}
