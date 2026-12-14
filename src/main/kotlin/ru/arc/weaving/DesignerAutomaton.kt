package ru.arc.weaving

import org.bukkit.Material
import org.bukkit.Material.*
import org.bukkit.Sound
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

private val pinMaterials = listOf(GOLD_BLOCK, OXIDIZED_COPPER, IRON_BLOCK)
private val pinNames = listOf("Поклон", "Танец", "Взмах")
private const val pinCount = 8
private const val beatTicks = 24

internal data class DesignerDrum(val pins: String = "") {
    val full: Boolean get() = pins.length == pinCount
    fun code() = "a1$pins"
    fun touch(x: Double, left: Boolean): DesignerDrum = when {
        left -> copy(pins = pins.dropLast(1))
        full -> this
        else -> copy(pins = pins + if (x < -.316) '0' else if (x > .316) '2' else '1')
    }

    companion object {
        fun read(code: String): DesignerDrum? {
            if (!code.startsWith("a1") || code.length > 2 + pinCount) return null
            return DesignerDrum(code.drop(2)).takeIf { drum -> drum.pins.all { it in '0'..'2' } }
        }
    }
}

internal class DesignerAutomaton : DesignerStation() {
    override val faceZ = .39
    override val hint = "ПКМ слева направо · Поклон, танец, взмах"
    override val metal = true
    private var drum = DesignerDrum()
    private var start: Long? = null
    private var lastSeen = -100L
    private var position = 0.0

    override fun encode() = drum.code()
    override fun decode(data: String): Boolean {
        val next = DesignerDrum.read(data) ?: return false
        if (finished && !next.full) return false
        drum = next
        position = next.pins.length.toDouble()
        return true
    }

    private fun play(c: ExhibitContext, first: Int) {
        start = c.now - first * beatTicks
        position = first.toDouble()
        c.sound(Sound.BLOCK_TRIPWIRE_CLICK_ON, 1.24f, .37f)
    }

    override fun use(c: ExhibitContext, a: ExhibitClick) {
        if (a.left) c.tell(a.player, "Автоматон · ПКМ завести барабан")
        else if (start == null) play(c, 0)
    }

    override fun work(c: ExhibitContext, a: ExhibitClick) {
        if (start != null) return
        if (drum.full && !a.left) {
            if (c.finish(a.player, encode(), "Заводной кавалер", mapOf(BIRCH_PLANKS to 4, COPPER_INGOT to 2))) {
                drum = DesignerDrum()
                position = 0.0
            }
            return
        }
        drum = drum.touch(a.x, a.left)
        val count = drum.pins.length
        if (a.left) {
            position = count.toDouble()
            c.sound(Sound.BLOCK_TRIPWIRE_CLICK_OFF)
        } else play(c, count - 1)
        c.tell(a.player, when {
            drum.full -> "Собрать · ПКМ · 4 берёзовые доски и 2 слитка меди"
            count == 0 -> "ПКМ слева направо · Поклон, танец, взмах"
            else -> "${pinNames[drum.pins.last() - '0']} · $count/8 · ПКМ штифт · ЛКМ назад"
        })
    }

    override fun tick(c: ExhibitContext): Boolean {
        // Only a new visit winds the finished piece. It comes to rest after one revolution.
        if (finished && drum.full && c.nearby.isNotEmpty()) {
            if (c.now - lastSeen > 32) play(c, 0)
            lastSeen = c.now
        }
        val origin = start ?: return false
        val total = drum.pins.length.toDouble()
        val previous = position
        position = ((c.now - origin).toDouble() / beatTicks).coerceIn(0.0, total)
        if (position >= total) start = null
        else if (previous.toInt() != position.toInt()) {
            c.sound(Sound.BLOCK_NOTE_BLOCK_HAT, .86f + .2f * (drum.pins[position.toInt()] - '0'), .24f)
        }
        return previous != position
    }

    override fun draw(f: ExhibitFrame) = f.drawAutomaton(drum, position, finished)
}

/** The barrel and puppet sample one clock, including the last, neutral pose of every beat. */
internal fun ExhibitFrame.drawAutomaton(drum: DesignerDrum, position: Double, product: Boolean) {
    val wood = STRIPPED_DARK_OAK_WOOD
    val case = if (product) STRIPPED_MANGROVE_WOOD else STRIPPED_SPRUCE_WOOD
    val y = 1.54
    val z = -.051
    box("foot", wood, 0, 1.084, 0, 2.602, .168, 1.011)
    box("back", case, 0, 1.57, -.447, 2.316, .874, .135)
    box("stage", wood, 0, 2.002, -.03, 2.527, .128, .963)
    box("stage-edge", EXPOSED_COPPER, 0, 2.033, .451, 2.552, .051, .059)
    box("axle", IRON_BLOCK, 0, y, z, 2.794, .098, .103)
    for (s in listOf(-1, 1)) {
        box("cheek$s", case, s * 1.105, 1.543, -.074, .197, .846, .733)
        box("hub$s", COPPER_BLOCK, s * 1.211, y, z, .136, .348, .351, tilt = PI / 4)
        box("cap$s", GOLD_BLOCK, s * 1.299, y, z, .092, .166, .163)
        box("inlay$s", EXPOSED_COPPER, s * 1.106, 1.547, .295, .112, .656, .064)
        if (product) {
            box("pillar$s", case, s * 1.089, 2.899, -.336, .132, 1.751, .17)
            box("flute$s", GOLD_BLOCK, s * 1.089, 2.846, -.236, .048, 1.429, .045)
            box("head$s", wood, s * 1.089, 3.717, -.336, .246, .137, .267)
            beam("arch$s", EXPOSED_COPPER, s * 1.078, 3.54, -.337, s * .517, 3.883, -.337, .098)
        }
    }
    if (product) {
        box("pediment", wood, 0, 3.885, -.451, 2.456, .147, .215)
        box("cornice", GOLD_BLOCK, 0, 3.922, -.331, 2.388, .038, .064)
        box("spring", COPPER_BLOCK, 0, 1.145, .461, 2.148, .151, .131)
    } else for (i in 0..2) {
        val x = .632 * (i - 1)
        box("key$i", case, x, 1.188, .424, .597, .153, .266)
        box("key-inlay$i", pinMaterials[i], x, 1.205, .556, .44, .092, .055)
        box("reed$i", IRON_BLOCK, x, 1.349, .391, .085, .319, .101, tilt = -.19)
        box("pick$i", pinMaterials[i], x, 1.506, .348, .139, .094, .135)
    }
    // Eight staves form a faceted cylinder. Pin n occupies the reading line exactly at beat n.
    for (i in 0 until pinCount) {
        val angle = (position - i) * PI / 4.0
        fun stave(key: String, mat: Material, x: Double, r: Double, w: Double, h: Double, d: Double) {
            box("$key$i", mat, x, y - sin(angle) * r, z + cos(angle) * r, w, h, d, tilt = angle, ticks = 4)
        }
        stave("stave", if (i % 2 == 0) STRIPPED_OAK_WOOD else OAK_PLANKS, 0.0, .292, if (i % 2 == 0) 1.964 else 1.975, .241, .061)
        for (s in listOf(-1, 1)) stave("band$s-", COPPER_BLOCK, s * .915, .318, if (i % 2 == 0) .125 else .115, .265, .044)
        val pin = drum.pins.getOrNull(i)?.minus('0')
        if (pin != null) stave("pin", pinMaterials[pin], (pin - 1) * .632, .356, .124, .103, .091)
        box("score$i", pin?.let { pinMaterials[it] } ?: POLISHED_BLACKSTONE, (i - 3.5) * .237,
            1.984, .467, .167, .062, .068, lit = i == position.toInt())
    }
    puppet(drum.pins.getOrNull(position.toInt()), position % 1)
}

private fun ExhibitFrame.puppet(step: Char?, phase: Double) {
    val beat = sin(PI * phase).let { it * it }
    val wave = if (step == '2') beat else 0.0
    val bow = if (step == '0') beat else 0.0
    val swing = if (step == '1') sin(PI * 2 * phase) * sin(PI * phase) else 0.0
    val dance = if (step == '1') beat else 0.0
    val roll = swing * .231
    val tilt = bow * .448
    val hipX = swing * .243
    val hipY = 2.457 + dance * .073 - bow * .057
    val hipZ = -.048 - bow * .222
    val face = STRIPPED_BIRCH_WOOD
    val coat = STRIPPED_MANGROVE_WOOD
    val boots = STRIPPED_DARK_OAK_WOOD
    val gold = GOLD_BLOCK
    // Torso, neck, face and hat rotate together about the hip pin.
    fun part(key: String, material: Material, x: Double, y: Double, z: Double, w: Double, h: Double, d: Double) {
        val dy = y * cos(roll) + x * sin(roll)
        box(key, material, hipX + x * cos(roll) - y * sin(roll), hipY + dy * cos(tilt) - z * sin(tilt),
            hipZ + dy * sin(tilt) + z * cos(tilt), w, h, d, roll = roll, tilt = tilt, ticks = 4)
    }
    part("jacket", coat, .0, .236, .0, .427, .51, .29)
    part("belt", boots, .0, .087, .0, .452, .085, .326)
    part("buckle", gold, .0, .088, .174, .128, .095, .042)
    part("cravat", WHITE_WOOL, .0, .468, .02, .339, .101, .31)
    for (i in 0..2) part("brass$i", gold, .0, .203 + i * .086, .153, .049, .045, .041)
    part("head", face, .0, .737, .016, .462, .446, .391)
    part("hair", boots, .0, .832, -.14, .481, .333, .137)
    part("nose", STRIPPED_OAK_WOOD, .0, .691, .244, .091, .093, .083)
    part("mouth", RED_TERRACOTTA, .0, .602, .217, .121, .034, .032)
    part("brim", POLISHED_BLACKSTONE, .0, .969, .0, .651, .079, .551)
    part("topper", POLISHED_DEEPSLATE, .0, 1.102, -.01, .439, .238, .411)
    part("ribbon", CYAN_WOOL, .0, 1.07, -.01, .469, .109, .432)
    part("badge", gold, .0, 1.068, .216, .078, .083, .042)
    for (s in listOf(-1, 1)) {
        part("eye$s", BLACK_CONCRETE, s * .098, .765, .214, .059, .076, .032)
        part("ear$s", STRIPPED_OAK_WOOD, s * .239, .705, .024, .077, .151, .097)
        part("cheek-dot$s", PINK_TERRACOTTA, s * .159, .674, .212, .073, .045, .025)
        val lift = maxOf(0.0, s * swing)
        val footX = s * (.16 + lift * .21)
        val heel = 2.131 + lift * .176
        box("boot$s", boots, footX, heel, .014, .192, .13, .29, roll = s * lift * .18, ticks = 4)
        beam("shin$s", STRIPPED_SPRUCE_WOOD, footX, heel, -.056, hipX + s * .126, hipY + .057, hipZ, .132, ticks = 4)
        val shoulder = .406
        val upper = .24 + dance * 1.06 + (if (s == 1) wave * 1.49 else bow * .386)
        val fore = .16 + dance * (1.704 + s * swing) +
            if (s == 1) wave * (2.76 + .56 * sin(4 * PI * phase)) else .36 * bow
        val sx = hipX + s * .259 * cos(roll) - shoulder * sin(roll)
        val dy = shoulder * cos(roll) + s * .259 * sin(roll)
        val sy = hipY + dy * cos(tilt)
        val sz = hipZ + dy * sin(tilt)
        val ex = sx + s * sin(upper) * .286
        val ey = sy - cos(upper) * .286
        val wx = ex + s * sin(fore) * .299
        val wy = ey - cos(fore) * .299
        box("epaulette$s", gold, sx, sy, sz, .168, .143, .197, roll = roll, ticks = 4)
        beam("sleeve$s", coat, sx, sy, sz, ex, ey, sz + .02, .131, ticks = 4)
        box("pin-joint$s", COPPER_BLOCK, ex, ey, sz + .02, .148, .149, .151, ticks = 4)
        beam("forearm$s", STRIPPED_OAK_WOOD, ex, ey, sz + .02, wx, wy, sz + .096, .104, ticks = 4)
        box("glove$s", face, wx, wy, sz + .096, .162, .178, .139, roll = s * fore, ticks = 4)
    }
}
