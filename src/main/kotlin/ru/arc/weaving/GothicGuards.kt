package ru.arc.weaving

import org.bukkit.Material
import org.bukkit.Material.*
import org.bukkit.Sound
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin

internal class GothicGuards : Exhibit() {
    override val metal = true
    override val hint = "Пройди между стражами · ПКМ со знаменем задаст цвет дома"
    private var silk = RED_WOOL
    private var holdUntil = 0L
    private var kneel = 0.0
    private var previous: Long? = null

    override fun load(c: ExhibitContext) {
        silk = c.read("house")?.let(::cloth) ?: RED_WOOL
    }

    private fun cloth(name: String): Material? {
        if (!name.endsWith("_BANNER") && !name.endsWith("_WOOL")) return null
        return Material.getMaterial(name.removeSuffix("_BANNER").removeSuffix("_WOOL") + "_WOOL")
            ?.takeIf { it.name.endsWith("_WOOL") && it.isBlock }
    }

    override fun click(c: ExhibitContext, a: ExhibitClick) {
        if (a.player.uniqueId != c.owner) return
        val colour = cloth(a.hand.type.name)
        if (!a.left && colour != null) {
            silk = colour
            c.write("house", silk.name)
            c.sound(Sound.ITEM_ARMOR_EQUIP_LEATHER, .79f)
            c.tell(a.player, "Знамёна дома сменили цвет")
        } else {
            holdUntil = c.now + 62
            c.tell(a.player, "Стражи приветствуют хозяина у входа")
        }
    }

    internal fun inPassage(x: Double, y: Double, z: Double) = abs(x) <= 1.464 &&
        y in -.562..1.175 && abs(z) <= 1.617

    override fun tick(c: ExhibitContext): Boolean {
        val owner = c.nearby.firstOrNull { it.uniqueId == c.owner }
        if (owner != null) {
            val p = c.local(owner.location)
            if (inPassage(p.x, p.y, p.z)) holdUntil = maxOf(holdUntil, c.now + 42)
        }
        val dt = (c.now - (previous ?: (c.now - 4))).coerceIn(0, 8)
        previous = c.now
        val next = (kneel + if (c.now < holdUntil) dt / 27.0 else -dt / 31.0).coerceIn(0.0, 1.0)
        if (next == kneel) return false
        if (next == 1.0) c.sound(Sound.ITEM_ARMOR_EQUIP_NETHERITE, .57f, .52f)
        kneel = next
        return true
    }

    override fun draw(f: ExhibitFrame) = drawStage(f, gothicEase(kneel))

    internal fun drawStage(f: ExhibitFrame, bow: Double) {
        for (s in listOf(-1, 1)) knight(f, s, bow)
    }

    private fun knight(f: ExhibitFrame, s: Int, bow: Double) {
        // Positive U is outwards for both statues. The standard stays grounded while
        // the gauntlet slides down its staff. The inside hand crosses the breastplate.
        fun x(u: Double) = s * (2.095 + u)
        fun block(k: String, m: Material, u: Double, v: Double, d: Double, w: Double, h: Double, l: Double,
                  roll: Double = .0, tilt: Double = .0, lit: Boolean = false, fixed: Boolean = false) {
            f.box("$k$s", m, x(u), v, d, w, h, l, roll = s * roll, tilt = tilt,
                lit = lit, ticks = if (fixed) 0 else 4)
        }
        fun limb(k: String, m: Material, u: Double, v: Double, z: Double, u2: Double, v2: Double, z2: Double, size: Double) {
            f.beam("$k$s", m, x(u), v, z, x(u2), v2, z2, size, ticks = 4)
        }
        block("stone", POLISHED_BLACKSTONE_BRICKS, .117, .083, -.018, 2.013, .166, 1.168, fixed = true)
        block("stone-edge", GOLD_BLOCK, .117, .118, .569, 1.877, .04, .051, fixed = true)
        block("standard", EXPOSED_COPPER, .957, 2.435, .055, .089, 4.649, .095, fixed = true)
        block("finial", GOLD_BLOCK, .957, 4.799, .139, .193, .193, .174, PI / 4, fixed = true)
        block("crossbar", GOLD_BLOCK, .933, 4.573, .167, .914, .084, .145, fixed = true)
        block("banner", silk, .943, 3.812, .047, .798, 1.46, .127, fixed = true)
        for (p in listOf(-1, 1)) {
            block("band$p-", GOLD_BLOCK, .943 + .345 * p, 3.817, .122, .033, 1.412, .055, fixed = true)
            block("streamer$p-", silk, .943 + .205 * p, 3.035, .043, .352, .355, .104, .168 * p, fixed = true)
        }
        block("device", GOLD_BLOCK, .943, 4.021, .162, .311, .311, .083, PI / 4, fixed = true)
        block("enamel", POLISHED_BLACKSTONE, .943, 4.021, .217, .179, .179, .067, PI / 4, fixed = true)
        block("star", OCHRE_FROGLIGHT, .943, 4.021, .269, .067, .067, .071, PI / 4, lit = true, fixed = true)

        val hip = 2.175 - .905 * bow
        val back = -.092 - .065 * bow
        for (p in listOf(-1, 1)) {
            val k = "$p-"
            val footX = if (p > 0) .273 + .457 * bow else -.284 - .346 * bow
            val footZ = if (p > 0) .006 - .327 * bow else .023 + .15 * bow
            val kneeX = if (p > 0) .273 - .057 * bow else -.284 - .347 * bow
            val kneeY = 1.247 - if (p > 0) .878 * bow else .046 * bow
            val kneeZ = .073 + if (p > 0) .117 * bow else .202 * bow
            block("boot$k", NETHERITE_BLOCK, footX, .311, footZ, .421, .294, .584, tilt = if (p > 0) .061 * bow else .0)
            block("toe$k", EXPOSED_COPPER, footX, .293, footZ + .248, .399, .174, .148)
            limb("greave$k", POLISHED_DEEPSLATE, footX, .416, footZ - .039, kneeX, kneeY, kneeZ, .353)
            limb("thigh$k", NETHERITE_BLOCK, kneeX, kneeY, kneeZ, .209 * p, hip, back, .354)
            block("guard$k", CHISELED_DEEPSLATE, kneeX, kneeY, kneeZ + .109, .438, .406, .366)
            block("knee$k", GOLD_BLOCK, kneeX, kneeY, kneeZ + .291, .176, .176, .036, PI / 4)
        }

        val lean = .076 * bow
        val shift = -.072 * bow
        fun body(k: String, m: Material, u: Double, v: Double, d: Double, w: Double, h: Double, l: Double,
                 angle: Double = .0) {
            block(k, m, u + shift, hip + v * cos(lean) - d * sin(lean), back + v * sin(lean) + d * cos(lean),
                w, h, l, angle, lean)
        }
        body("cape", silk, .0, .464, -.318, 1.018, 1.857, .207)
        body("waist", NETHERITE_BLOCK, .0, .114, .0, .823, .45, .559)
        body("belt", GOLD_BLOCK, .0, .157, .046, .872, .101, .61)
        body("tabard", silk, .0, -.171, .343, .284, .678, .102)
        body("buckle", GILDED_BLACKSTONE, .0, .163, .382, .234, .234, .089, PI / 4)
        body("torso", POLISHED_DEEPSLATE, .0, .779, .006, .90, .941, .652)
        body("cuirass", NETHERITE_BLOCK, .0, .871, .125, 1.043, .598, .525)
        body("collar", GOLD_BLOCK, .0, 1.248, .026, .811, .119, .643)
        body("coat", GOLD_BLOCK, .0, .934, .403, .316, .316, .074, PI / 4)
        body("seal", silk, .0, .934, .453, .206, .206, .059, PI / 4)
        for (p in listOf(-1, 1)) {
            body("pauldron$p-", NETHERITE_BLOCK, p * .603, 1.067, .082, .445, .475, .621, -.192 * p)
            body("trim$p-", GOLD_BLOCK, p * .646, .907, .076, .477, .074, .654, -.192 * p)
            body("chevron$p-", BONE_BLOCK, p * .286, .944, .431, .246, .048, .052, .38 * p)
        }

        val elbow = hip + .471
        limb("upper", CHISELED_DEEPSLATE, .625 + shift, hip + 1.004, back, .692, elbow, .028, .289)
        limb("outer", POLISHED_BLACKSTONE, .692, elbow, .028, .957, hip + .547, .206, .274)
        block("fist", NETHERITE_BLOCK, .957, hip + .547, .206, .304, .298, .379)
        block("cuff", GOLD_BLOCK, .957, hip + .548, .409, .23, .056, .054)
        val armX = -.673 + .435 * bow
        val armY = hip + .081 + .636 * bow
        val armZ = .241 + .18 * bow
        limb("arm", POLISHED_DEEPSLATE, -.609 + shift, hip + 1.014, back, -.658, elbow, .085, .301)
        limb("brace", POLISHED_BLACKSTONE, -.658, elbow, .085, armX, armY, armZ, .261)
        block("palm", NETHERITE_BLOCK, armX, armY, armZ, .294, .314, .3, -.42 * bow)
        block("ring", GOLD_BLOCK, armX, armY, armZ + .156, .126, .126, .044, PI / 4)

        val nod = .315 * bow
        fun head(k: String, m: Material, u: Double, v: Double, d: Double, w: Double, h: Double, l: Double,
                 angle: Double = .0, lit: Boolean = false) {
            block(k, m, shift + u, hip + 1.334 + v * cos(nod) - d * sin(nod),
                -.092 + .042 * bow + v * sin(nod) + d * cos(nod), w, h, l, angle, nod, lit)
        }
        head("helm", CHISELED_DEEPSLATE, .0, .425, .011, .649, .763, .658)
        head("crown", POLISHED_BLACKSTONE, .0, .816, -.016, .548, .143, .547)
        head("visor", BLACK_CONCRETE, .0, .494, .336, .617, .236, .095)
        head("mask", NETHERITE_BLOCK, .0, .254, .364, .433, .269, .143)
        head("brow", GOLD_BLOCK, .0, .663, .336, .694, .071, .162)
        head("ridge", EXPOSED_COPPER, .0, .476, .426, .069, .633, .087)
        head("comb", GOLD_BLOCK, .0, .914, -.064, .093, .179, .569)
        head("plume", silk, .0, 1.102, -.076, .166, .238, .579)
        head("crest", silk, .0, 1.289, -.188, .141, .159, .327)
        for (p in listOf(-1, 1)) {
            head("gaze$p-", OCHRE_FROGLIGHT, .153 * p, .505, .397, .169, .051, .059, .091 * p, true)
            head("ear$p-", GOLD_BLOCK, .324 * p, .366, -.021, .124, .34, .403)
        }
    }
}
