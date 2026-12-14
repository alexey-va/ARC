package ru.arc.staffspells

import org.bukkit.Material
import org.joml.Quaternionf
import org.joml.Vector3f
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.sin

private fun mythEase(t: Float) = t.coerceIn(0f, 1f).let { it * it * (3f - 2f * it) }

private fun MutableList<StaffDisplayPart>.mythBox(id: String, material: Material, center: Vector3f,
    x: Float, y: Float, z: Float, rotation: Quaternionf, size: Float) {
    add(StaffDisplayPart(material, center, Vector3f(x, y, z).mul(size.coerceAtLeast(.001f)), rotation,
        identity = id))
}

// The wide face follows the stroke in the camera plane, even as the wings beat in depth.
private fun MutableList<StaffDisplayPart>.plume(id: String, material: Material, a: Vector3f, b: Vector3f,
    width: Float, thickness: Float, size: Float) {
    val d = Vector3f(b).sub(a)
    val orientation = Quaternionf().rotationZ(atan2(d.y, d.x)).rotateY(-atan2(d.z, hypot(d.x, d.y)))
    mythBox(id, material, Vector3f(a).lerp(b, .5f), d.length() + .022f, width, thickness, orientation, size)
}

/** The first cut opens into two banks of flight feathers. The downstroke sheds the gold tips. */
internal fun bladePhoenixParts(age: Int): List<StaffDisplayPart> {
    if (age !in 0..15) return emptyList()
    val open = .16f + .84f * mythEase((age + .27f) / 4.64f)
    val rise = mythEase((age - 6) / 5f)
    val flap = .126f - .623f * mythEase((age - 4) / 4f) + .27f * mythEase((age - 8) / 5f)
    val shoulder = .38f + .38f * open + .147f * rise
    val bird = open * (1f - mythEase((age - 8) / 4.5f))
    return buildList(36) {
        val cut = 1f - mythEase(age / 3.5f)
        mythBox("phoenix:cut", Material.GOLD_BLOCK, Vector3f(0f, .04f, -.35f),
            1.91f, .123f, .116f, Quaternionf().rotationZ(-.71f), cut)
        mythBox("phoenix:spark", Material.OCHRE_FROGLIGHT, Vector3f(0f, .04f, -.408f),
            .59f, .086f, .085f, Quaternionf().rotationZ(.86f), cut)

        for (side in intArrayOf(-1, 1)) {
            fun wing(x: Float, y: Float, z: Float) = Vector3f(side * x * open,
                shoulder + open * (y - .78f + flap * x * .7f), .19f + open * (z + flap * x * .53f))
            val root = wing(.075f, .757f, -.31f)
            plume("phoenix:$side:mantle", Material.NETHER_WART_BLOCK, root, wing(.84f, 1.03f, -.235f),
                .295f, .205f, bird)
            plume("phoenix:$side:cover", Material.RED_CONCRETE, root, wing(.782f, .777f, -.27f),
                .254f, .154f, bird)
            repeat(5) { i ->
                val flight = mythEase((age - 8f - .23f * (4 - i)) / 5.1f)
                val heat = 1f - mythEase((age - 9f - .21f * (4 - i)) / 4.7f)
                val x = 1.01f + .194f * sin(i * 3.92f + side * .24f)
                val y = 1.29f - i * .048f + .05f * side
                val z = -.16f + .325f * sin(i * 2.26f)
                val from = wing(.76f - .024f * i * i, 1.006f - i * .067f, -.136f - i * .038f)
                    .lerp(Vector3f(x * side, y, z), flight)
                val to = wing(1.49f - .071f * (i - .56f) * (i - .56f),
                    1.401f - .515f * i + .037f * i * i, .018f - .049f * i)
                    .lerp(Vector3f(side * (x + .386f - .033f * i), y + .43f - .136f * i, z - .12f), flight)
                val split = Vector3f(from).lerp(to, .693f + .009f * i).add(0f, (.023f * i - .084f) * open * (1f - flight), 0f)
                plume("phoenix:$side:red:$i", if (i % 2 == 0) Material.FIRE_CORAL_BLOCK else Material.ORANGE_CONCRETE,
                    from, split, .255f, .141f, open * heat)
                plume("phoenix:$side:tip:$i", Material.GOLD_BLOCK,
                    split, to, .135f, .106f, open * (1f - mythEase((age - 10f) / 4.8f)))
            }
            val tail = wing(.513f + .084f * sin(age * .66f), -.113f + .2f * rise, -.371f)
            plume("phoenix:$side:tail", Material.ORANGE_CONCRETE, wing(.118f, .656f, -.44f), tail,
                .155f, .111f, bird)
            plume("phoenix:$side:tail-tip", Material.GOLD_BLOCK, tail,
                wing(.44f + .129f * sin(age * .66f - 1f), -.696f + .39f * rise, -.234f), .095f, .084f, bird)
        }
        fun body(id: String, material: Material, x: Float, y: Float, z: Float,
            w: Float, h: Float, d: Float, tilt: Float) = mythBox("phoenix:$id", material,
            Vector3f(x * bird, shoulder + y * bird, -.176f + z * bird), w, h, d, Quaternionf().rotationZ(tilt), bird)
        body("breast", Material.FIRE_CORAL_BLOCK, -.025f, -.06f, -.016f, .337f, .506f, .287f, -.28f)
        body("neck", Material.ORANGE_CONCRETE, .038f, .138f, -.111f, .167f, .402f, .192f, -.19f)
        body("head", Material.ORANGE_CONCRETE, .065f, .328f, -.085f, .315f, .211f, .235f, -.189f)
        body("crest", Material.RED_CONCRETE, -.155f, .44f, -.067f, .441f, .117f, .16f, -.435f)
        body("eye", Material.BLACK_CONCRETE, .117f, .363f, -.209f, .079f, .043f, .04f, -.22f)
        body("beak", Material.GOLD_BLOCK, .248f, .282f, -.114f, .207f, .091f, .148f, -.4f)
    }
}

/** One continuous jade spine coils across the target's feet, then follows the horned head skyward. */
internal fun bladeDragonParts(age: Int): List<StaffDisplayPart> {
    if (age !in 0..15) return emptyList()
    val open = .08f + .92f * mythEase((age + .3f) / 4.7f)
    val lunge = mythEase((age - 3) / 5f)
    val climb = mythEase((age - 7) / 7f)
    // Arc away from the rising sword in first person. The neck follows with a slight delay.
    val arcIn = mythEase((age - 7) / 5f)
    val head = Vector3f(-open * (.938f - .123f * lunge - .35f * arcIn),
        .104f + open * (.42f + .234f * lunge + .842f * climb), -.33f + open * (.33f - .173f * lunge + .392f * arcIn))
    val size = open * (1f - mythEase((age - 9f) / 5.6f)).coerceAtLeast(.001f)
    val pose = Quaternionf().rotationY(.523f + .22f * lunge).rotateZ(-.24f + .24f * lunge + .9f * climb)
    fun place(x: Float, y: Float, z: Float) = pose.transform(Vector3f(x, y, z).mul(size)).add(head)

    return buildList(36) {
        val flash = 1f - mythEase(age / 3.25f)
        mythBox("dragon:flash", Material.VERDANT_FROGLIGHT, Vector3f(.126f, .065f, -.367f),
            1.53f, .134f, .115f, Quaternionf().rotationZ(.956f), flash)
        mythBox("dragon:glint", Material.SEA_LANTERN, Vector3f(-.119f, -.042f, -.359f),
            1.159f, .102f, .129f, Quaternionf().rotationZ(1.194f), flash)
        var a = place(-.16f, -.08f, .01f)
        repeat(12) { i ->
            val theta = i * (.324f + .16f * lunge) + (age - 5) * .033f * i / 11f
            val wave = mythEase((age - 7f - i * .37f) / 6f)
            val curl = mythEase((theta - 2.92f) / 1.49f)
            val arc = .288f - .791f * sin(theta) + .085f * sin(age * .602f - i * .94f) +
                curl * (.5f * sin(age * .51f - i * 1.16f) - .558f)
            val b = Vector3f(-(1.083f + .16f * cos(age * .54f - i)) * cos(theta) * open,
                .048f + open * (arc + wave * (1.22f - .158f * i).coerceAtLeast(.18f)),
                -.33f + open * (.361f - .695f * sin(theta) + .114f * cos(theta * 2f - .3f)))
            if (i < 2) {
                val follow = mythEase((age - 7.5f - i * .42f) / 5f) * (2 - i)
                b.add(.157f * follow, 0f, .088f * follow)
            }
            val scale = mythEase((age + 1.02f - i * .245f) / 3.59f) *
                (1f - mythEase((age - 10.05f + i * .32f) / 4.31f))
            val d = Vector3f(b).sub(a)
            // The neck passes through vertical, so a yaw angle alone would flip its roll.
            val joint = if (i == 0) Quaternionf().rotationTo(0f, 0f, 1f, d.x, d.y, d.z)
                else Quaternionf().rotationY(atan2(d.x, d.z)).rotateX(-atan2(d.y, hypot(d.x, d.z)))
            val w = .331f - .014f * i
            val center = Vector3f(a).lerp(b, .5f)
            mythBox("dragon:spine:$i", if (i % 3 == 1) Material.PRISMARINE else Material.OXIDIZED_COPPER,
                center, w, w, d.length() + .121f, joint, scale)
            if (i == 0 || i == 1 || i == 2 || i == 4 || i == 6 || i == 9) {
                val crest = Vector3f(center).add(-cos(theta) * w * .53f, .079f, -sin(theta) * w * .412f)
                mythBox("dragon:crest:$i", Material.GOLD_BLOCK, crest, .412f * w, 1.18f * w, .45f * w,
                    Quaternionf().rotationY(1.57f - theta).rotateX(.83f).rotateZ(.264f), scale)
            }
            a = b
        }
        fun feature(id: String, mat: Material, x: Float, y: Float, z: Float, w: Float, h: Float, d: Float,
            roll: Float = 0f, tilt: Float = 0f) = mythBox("dragon:$id", mat, place(x, y, z), w, h, d,
            Quaternionf(pose).rotateZ(roll).rotateX(tilt), size)
        val bite = sin(lunge * 2.66f)
        feature("skull", Material.OXIDIZED_COPPER, 0f, .015f, 0f, .498f, .399f, .473f)
        feature("muzzle", Material.PRISMARINE, .343f, -.026f, 0f, .419f, .18f, .337f)
        feature("nose", Material.DARK_PRISMARINE, .541f, -.008f, 0f, .123f, .159f, .351f)
        feature("jaw", Material.OXIDIZED_COPPER, .312f, -.208f - .076f * bite, 0f,
            .411f, .085f, .284f, -.113f - .318f * bite)
        for (s in intArrayOf(-1, 1)) {
            feature("eye:$s", Material.OCHRE_FROGLIGHT, .129f, .089f, s * .239f,
                .209f, .095f, .052f, -.282f)
            feature("pupil:$s", Material.RED_CONCRETE, .165f, .076f, s * .263f,
                .046f, .095f, .026f, -.282f)
            feature("horn:$s", Material.GOLD_BLOCK, -.139f, .258f, s * .181f,
                .109f, .336f, .122f, .369f, s * .40f)
            feature("antler:$s", Material.BONE_BLOCK, -.305f, .436f, s * .279f,
                .075f, .331f, .092f, .953f, s * .219f)
            feature("tooth:$s", Material.QUARTZ_BLOCK, .425f, -.137f, s * .131f,
                .068f, .143f, .061f, -.224f)
            plume("dragon:whisker:$s", Material.GOLD_BLOCK, place(.526f, -.03f, s * .149f),
                place(.14f, -.402f - .086f * bite, s * .571f), .04f, .041f, size)
        }
    }
}
