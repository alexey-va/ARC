package ru.arc.weaving

import org.bukkit.Material
import org.bukkit.Material.*
import org.bukkit.Sound
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin

private val greenhouseFlowers = listOf(
    POPPY, DANDELION, ALLIUM, AZURE_BLUET, BLUE_ORCHID, WHITE_TULIP, ORANGE_TULIP,
    RED_TULIP, PINK_TULIP, OXEYE_DAISY, CORNFLOWER, LILY_OF_THE_VALLEY,
    WITHER_ROSE, TORCHFLOWER, OPEN_EYEBLOSSOM, CLOSED_EYEBLOSSOM,
)

private data class FlowerPot(val x: Double, val y: Double, val z: Double)
private val pots = List(5) { FlowerPot((it - 2) * .81, 1.265, .292) } +
    List(3) { FlowerPot((it - 1) * .803, 1.993, -.018) } + FlowerPot(0.0, 2.71, -.244)

internal class KineticGarden : Exhibit() {
    override val faceZ = .08
    override val hint = "ПКМ цветком по горшку · Посадить   ЛКМ · Убрать"
    // The exhibit copies only the species. It cannot consume, store or return an inventory item.
    private val flowers = mutableListOf<Material?>(
        CORNFLOWER, PINK_TULIP, OXEYE_DAISY, RED_TULIP, BLUE_ORCHID,
        ALLIUM, ORANGE_TULIP, ALLIUM, TORCHFLOWER,
    )
    private var bloom = 1.0
    private var open = 0.0
    private var last: Long? = null
    private var rainStep = -1

    override fun load(c: ExhibitContext) {
        restore(c.read("flowers"))
        advance(c.now, c.base.world.time, c.base.world.hasStorm())
    }

    internal fun restore(value: String?) {
        val names = value?.split(',')?.takeIf { it.size == pots.size } ?: return
        names.forEachIndexed { index, name ->
            flowers[index] = greenhouseFlowers.firstOrNull { it.name == name }
        }
    }

    internal fun layout() = flowers.joinToString(",") { it?.name ?: "-" }

    internal fun target(x: Double, y: Double): Int {
        val row = when (y) {
            in 1.08..1.77 -> 0..4
            in 1.77..2.49 -> 5..7
            in 2.49..3.47 -> 8..8
            else -> return -1
        }
        return row.firstOrNull { abs(x - pots[it].x) <= .405 } ?: -1
    }

    override fun click(c: ExhibitContext, a: ExhibitClick) {
        if (c.owner != a.player.uniqueId) return
        val slot = target(a.x, a.y)
        if (slot < 0) return c.tell(a.player, "Наведи прицел на горшок или цветок")
        val species = if (a.left) null else a.hand.type
        if (!a.left && species !in greenhouseFlowers) return c.tell(a.player, "Возьми невысокий цветок и нажми ПКМ")
        if (flowers[slot] == species) return c.tell(a.player, if (a.left) "Горшок уже пуст" else "Такой цветок уже растёт")
        flowers[slot] = species
        c.write("flowers", layout())
        c.sound(if (a.left) Sound.BLOCK_AZALEA_BREAK else Sound.ITEM_CROP_PLANT, 1.24f)
        c.tell(a.player, when {
            a.left -> "Горшок свободен · ПКМ с цветком"
            bloom < .5 -> "Бутон раскроется на рассвете"
            else -> "Цветок посажен · В дождь купол откроется"
        })
    }

    /** Dawn crosses the world's 23999 -> 0 seam. Only send new petal poses during twilight. */
    internal fun advance(now: Long, time: Long, rain: Boolean): Boolean {
        val dt = last?.let { (now - it).coerceIn(0, 40) } ?: 40
        last = now
        val daylight = when (val t = Math.floorMod(time, 24000L)) {
            in 23000..23999 -> (t - 23000) / 1400.0
            in 0..399 -> (t + 1000) / 1400.0
            else -> (13400 - t) / 1400.0
        }
        val petals = (kineticEase(daylight) * 32).toInt() / 32.0
        val roof = (open + (if (rain) dt else -dt) / 40.0).coerceIn(0.0, 1.0)
        val drops = if (rain && roof >= .92) ((now / 4) % 8).toInt() else -1
        if (bloom == petals && roof == open && drops == rainStep) return false
        bloom = petals
        open = roof
        rainStep = drops
        return true
    }

    override fun tick(c: ExhibitContext): Boolean =
        advance(c.now, c.base.world.time, c.base.world.hasStorm())

    override fun draw(f: ExhibitFrame) {
        f.box("sill", DARK_OAK_PLANKS, 0, 1.08, 0, 4.754, .16, 1.152)
        f.box("sill-edge", EXPOSED_COPPER, 0, 1.133, .586, 4.794, .073, .045)
        f.box("shelf", SPRUCE_PLANKS, 0, 1.83, -.026, 2.47, .114, .56)
        f.box("shelf-edge", COPPER_BLOCK, 0, 1.861, .264, 2.491, .061, .044)
        f.box("crown", SPRUCE_PLANKS, 0, 2.55, -.234, .935, .112, .532)
        f.box("crown-edge", COPPER_BLOCK, 0, 2.58, .051, .956, .058, .047)
        for (s in listOf(-1, 1)) {
            f.box("pillar$s", DARK_OAK_PLANKS, .979*s, 1.477, -.154, .119, .682, .211)
            f.box("pillar-high$s", DARK_OAK_PLANKS, .368*s, 2.195, -.253, .096, .676, .18)
            f.box("corbel$s", STRIPPED_SPRUCE_LOG, 1.37*s, .764, -.012, 1.854, .141, .514, roll = .316*s)
            f.box("pane$s", LIGHT_BLUE_STAINED_GLASS, 2.275*s, 1.543, 0, .058, .816, 1.04)
            for (p in listOf(-1, 1)) {
                f.box("post$s-$p", OXIDIZED_COPPER, 2.275*s, 1.533, p*.537, .097, .837, .088)
            }
            f.box("hinge$s", CUT_COPPER, 2.275*s, 1.946, 0, .19, .145, 1.172)
            roof(f, s)
        }
        pots.forEachIndexed { i, pot ->
            val (x, y, z) = pot
            val copper = if (i%2 == 0) WEATHERED_COPPER else TERRACOTTA
            f.box("pot$i", copper, x, y, z, .358, .233, .345)
            f.box("pot-rim$i", if (i%2 == 0) OXIDIZED_COPPER else RED_TERRACOTTA,
                x, y+.093, z, .446, .091, .418)
            f.box("soil$i", ROOTED_DIRT, x, y+.134, z, .378, .024, .349)
            val flower = flowers[i] ?: return@forEachIndexed
            val h = .314 + bloom * (if (i == 8) .26 else .13)
            val w = .186 + bloom*.472
            f.box("flower$i", flower, x, y+.139+h/2, z, w, h, w, ticks = 11)
            for (s in listOf(-1, 1)) {
                f.box("leaf$i-$s", if (s == 1) MOSS_BLOCK else GREEN_WOOL,
                    x+s*(.063 + bloom*.062), y+.23, z+.082+s*.004, .214, .059, .095, roll = s*(1.15 - bloom*.696), ticks = 11)
            }
        }
        if (rainStep >= 0) {
            for (i in 0..8) {
                val k = (rainStep + i*3) % 8
                val x = (i - 4)*.394
                val y = 3.78 - k*(.139 + .102*abs(x))
                f.box("rain$i", LIGHT_BLUE_STAINED_GLASS, x, y, .385, .043, .137, .048, lit = true, ticks = if (k == 0) 0 else 4)
            }
        }
    }

    private fun roof(f: ExhibitFrame, side: Int) {
        // Alternate hinges retract first so the end of the canopy clears the highest pot.
        var x = 2.275*side
        var y = 1.946
        val t = kineticEase(open)
        val panels = doubleArrayOf(1.17, .82, .45, .17)
        for ((i, rest) in panels.withIndex()) {
            val a = if (i%2 == 0) rest + (1.54 - rest)*t*(2 - t) else rest - (1.35 + rest)*t*t
            val nextX = x - side*.767*cos(a)
            val nextY = y + .767*sin(a)
            f.box("glass$side-$i", LIGHT_BLUE_STAINED_GLASS, (x + nextX)/2, (y + nextY)/2, 0,
                .763, .041, 1.014, roll = -side*a, ticks = 4)
            for (p in listOf(-1, 1)) {
                f.beam("rib$side-$i-$p", if (i%2 == 0) WEATHERED_COPPER else OXIDIZED_COPPER,
                    x, y, p*.53, nextX, nextY, p*.53, .065 + .004*i + .002*side, ticks = 4)
            }
            if (i < 3) f.box("pivot$side-$i", GOLD_BLOCK, nextX, nextY, .577, .103, .103, .066, roll = .785, ticks = 4)
            else f.box("catch$side", CUT_COPPER, nextX + side*.047, nextY, 0, .089, .108, 1.162, ticks = 4)
            x = nextX
            y = nextY
        }
    }
}
