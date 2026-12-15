package ru.arc.weaving

import org.bukkit.Material
import org.bukkit.Material.*
import org.bukkit.Sound
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.roundToInt
import kotlin.math.sin

private val showFishBuckets = setOf(COD_BUCKET, TROPICAL_FISH_BUCKET, SALMON_BUCKET, PUFFERFISH_BUCKET)
private val showCorals = listOf(FIRE_CORAL_BLOCK, HORN_CORAL_BLOCK, BUBBLE_CORAL_BLOCK, TUBE_CORAL_BLOCK, BRAIN_CORAL_BLOCK)

/** No entity, ItemStack, bucket data or player reference survives this frame. */
internal class ShowFish(val bucket: Material, i: Int) {
    var x = 1.53 * sin(i * 2.4)
    var y = 2.11 + (i % 3) * .46
    var z = .10 + (i % 2) * .16
    var heading = 0.0
    var tail = 0.0

    fun swim(i: Int, time: Double, food: Pair<Double, Double>?) {
        val phase = time * (.67 + i * .041) + i * 2.4
        val tx = if (food == null) 1.87 * sin(phase) else {
            food.first.coerceIn(-1.38, 1.38) + (i % 3 - 1) * .48 + .08 * sin(phase * 2)
        }
        val ty = if (food == null) 2.135 + (i % 3) * .454 + .233 * sin(phase * 1.68 + i) else {
            food.second.coerceIn(2.07, 3.17) + (if (i < 3) -.163 else .163) + sin(phase * 2) * .057
        }
        val dx = tx - x
        val dy = ty - y
        val speed = minOf(.36, .262 / hypot(dx, dy).coerceAtLeast(.001))
        x += dx * speed
        y += dy * speed
        z += ((if (food == null) .17 + .056 * cos(phase + i) else .222 + .021 * (i % 2)) - z) * .33
        if (abs(dx) > .05) {
            val face = if (dx > 0) 0.0 else PI
            heading += (face - heading).coerceIn(-.82, .82)
        }
        tail = .32 * sin(time * 8 + i * 2)
    }
}

internal class ShowAquarium : Exhibit() {
    override val publicUse = true
    override val metal = true
    override val hint = "Вёдра с рыбой в ящик · корм у стекла — ламинария"
    private val reef = intArrayOf(0, 4, 1, -1, 2, 0, 3)
    internal val school = mutableMapOf<Int, ShowFish>()
    private var time = 0.0

    override fun load(c: ExhibitContext) {
        c.read("reef")?.takeIf { it.length == reef.size && it.all { s -> s in "-01234" } }
            ?.forEachIndexed { i, ch -> reef[i] = ch.digitToIntOrNull() ?: -1 }
        inventory(c)
    }

    override fun inventory(c: ExhibitContext) {
        val inventory = c.barrel.inventory
        stock { slot -> inventory.getItem(slot)?.takeIf { it.amount > 0 }?.type }
    }

    /** At most one swimmer per occupied slot. Taking a bucket back always removes that exact swimmer. */
    internal fun stock(typeAt: (Int) -> Material?) {
        var count = 0
        for (slot in 0 until 27) {
            val type = if (count < 6) typeAt(slot) else null
            if (type == null || type !in showFishBuckets) {
                school.remove(slot)
                continue
            }
            if (school[slot]?.bucket != type) school[slot] = ShowFish(type, count)
            count++
        }
    }

    override fun click(c: ExhibitContext, a: ExhibitClick) {
        if (a.hand.type in showFishBuckets || a.y < 1.1) {
            return c.tell(a.player, if (c.owner == a.player.uniqueId) "Shift + ПКМ · положи в ящик до 6 вёдер с рыбой"
                else "Поднеси ламинарию к стеклу")
        }
        if (a.player.uniqueId != c.owner || a.y > 2.03) {
            val tip = when {
                school.isEmpty() -> "В ящике пока нет вёдер с рыбой"
                c.owner == a.player.uniqueId -> "ПКМ по дну меняет коралл · ЛКМ убирает"
                else -> "Поднеси ламинарию к стеклу"
            }
            return c.tell(a.player, tip)
        }
        val i = ((a.x / .616).roundToInt() + 3).coerceIn(0, 6)
        reef[i] = if (a.left) -1 else (reef[i] + 1) % showCorals.size
        c.write("reef", reef.joinToString("") { if (it < 0) "-" else it.toString() })
        c.sound(Sound.BLOCK_BUBBLE_COLUMN_BUBBLE_POP, 1.24f, .49f)
        c.tell(a.player, if (a.left) "Место свободно · ПКМ ставит коралл" else "ПКМ меняет цвет · ЛКМ убирает коралл")
    }

    private fun food(c: ExhibitContext): Pair<Double, Double>? {
        for (p in c.nearby) {
            val held = p.inventory.itemInMainHand.type
            if (held != KELP && held != SEAGRASS) continue
            val eye = p.eyeLocation
            val start = c.local(eye)
            if (start.z !in .6..3.25 || abs(start.x) > 3.2) continue
            val ray = c.local(eye.clone().add(eye.direction)).subtract(start)
            if (ray.z > -.15) continue
            val length = (.576 - start.z) / ray.z
            if (length > 3.25) continue
            val x = start.x + length * ray.x
            val y = start.y + length * ray.y
            if (abs(x) > 2.25 || y !in 1.28..3.74 || !p.hasLineOfSight(c.at(x, y, .58))) continue
            return x to y
        }
        return null
    }

    override fun tick(c: ExhibitContext): Boolean {
        val before = school.size
        val inventory = c.barrel.inventory
        if (inventory.viewers.isNotEmpty() || school.any { (slot, fish) -> inventory.getItem(slot)?.type != fish.bucket }) {
            inventory(c)
        }
        if (school.isEmpty()) return before > 0
        val food = food(c)
        swim(c.now / 20.0, food)
        return true
    }

    internal fun swim(seconds: Double, food: Pair<Double, Double>?) {
        time = seconds
        val fish = school.values.toList()
        fish.forEachIndexed { i, swimmer -> swimmer.swim(i, seconds, food) }
        // Keep turning silhouettes apart as the two rows close in on the same hand.
        repeat(2) {
            for (i in fish.indices) for (j in 0 until i) {
                val a = fish[i]
                val b = fish[j]
                val gap = a.y - b.y
                if (abs(a.x - b.x) >= .389 || abs(gap) >= .283) continue
                val delta = (.283 - abs(gap)) * if (gap < 0) -.5 else .5
                a.y = (a.y + delta).coerceIn(1.93, 3.397)
                b.y = (b.y - delta).coerceIn(1.93, 3.397)
            }
        }
    }

    override fun draw(f: ExhibitFrame) = with(f) {
        box("sill", DARK_PRISMARINE, 0, 1.122, 0, 4.93, .23, 1.181)
        box("sand", SAND, 0, 1.314, .02, 4.54, .16, 1.016)
        box("sand-edge", SMOOTH_SANDSTONE, 0, 1.267, .52, 4.559, .078, .094)
        box("deep", BLUE_TERRACOTTA, 0, 1.82, -.466, 4.544, 1.2, .138)
        box("lagoon", CYAN_CONCRETE, 0, 2.886, -.465, 4.542, .932, .139)
        box("crest", LIGHT_BLUE_CONCRETE, 0, 3.552, -.462, 4.544, .40, .141)
        box("lid", DARK_PRISMARINE, 0, 3.838, -.01, 4.931, .206, 1.173)
        box("gold", GOLD_BLOCK, 0, 3.796, .575, 4.83, .067, .055)
        box("glass", GLASS, 0, 2.5, .544, 4.58, 2.47, .036)
        for (s in listOf(-1, 1)) {
            val x = s * 2.33
            box("leg$s", POLISHED_DEEPSLATE, x * .87, .594, 0, .38, .854, .881)
            box("shoe$s", WAXED_EXPOSED_COPPER, x * .87, .102, .017, .52, .204, 1.021)
            beam("bracket$s", OXIDIZED_CUT_COPPER, s * 1.906, .309, -.083, s * 1.092, 1.034, -.083, .136)
            box("side$s", PRISMARINE_BRICKS, x, 2.48, -.016, .161, 2.561, 1.08)
            box("side-edge$s", CUT_COPPER, x, 2.483, .493, .141, 2.539, .182)
            box("seam$s", GOLD_BLOCK, x, 2.483, .59, .044, 2.514, .033)
            box("lamp$s", SEA_LANTERN, x * .64, 3.686, .053, .592, .119, .601, lit = true)
            box("pebble$s", TUFF, x * .824, 1.517, -.129, .622, .266, .494, s * .156)
            box("stone$s", DARK_PRISMARINE, x * .873, 1.752, -.213, .312, .594, .312, -s * .28)
            for (j in 0..2) {
                val u = s * (1.34 + j * .297)
                val height = .74 + j * .287
                val tip = u + .19 * sin(2.6 * j + s)
                beam("stem$s-$j", GREEN_CONCRETE, u, 1.37, -.218 - j * .048, tip, 1.4 + height, -.217 - j * .048, .075)
                beam("blade$s-$j", LIME_TERRACOTTA, tip, 1.38 + height, -.217 - j * .048, u + s * .096, 1.71 + height, -.213 - j * .048, .083)
            }
        }
        // The broken arch and the sand behind it stay visible even when the drawer is empty.
        box("bank", SANDSTONE, -.588, 1.418, -.237, 1.66, .293, .239, .071)
        box("ruin-base", PRISMARINE_BRICKS, -.437, 1.555, -.236, 1.121, .141, .243)
        for (s in listOf(-1, 1)) {
            val x = -.431 + s * .376
            box("column$s", PRISMARINE, x, 1.876, -.239, .176, .55, .198)
            box("capital$s", OXIDIZED_CUT_COPPER, x, 2.118, -.234, .269, .106, .246)
            beam("arch$s", PRISMARINE_BRICKS, x, 2.141, -.227, -.431, 2.401, -.227, .129 + s * .006)
        }
        box("keystone", GOLD_BLOCK, -.431, 2.394, -.217, .157, .157, .18, PI / 4)
        box("boulder", TUFF, .919, 1.428, -.243, .576, .299, .281, .11)
        for (i in reef.indices) {
            val mat = showCorals.getOrNull(reef[i]) ?: continue
            val x = (i - 3) * .616
            val h = .281 + .091 * (i * 2 % 3)
            box("reef$i", mat, x, 1.379 + h / 2, .122, .128, h, .199)
            for (s in listOf(-1, 1)) {
                beam("fan$i-$s", mat, x, 1.404 + h * .38, .114, x + s * .189, 1.42 + h * .82 + s * .051, .149,
                    if (s < 0) .085 else .101)
            }
            box("pearl$i", if (i % 2 == 0) SMOOTH_SANDSTONE else TUFF, x + .126, 1.437, .332, .183, .122, .138, .255)
        }
        for ((slot, fish) in school) drawFish(this, slot, fish)
        if (school.isNotEmpty()) for (j in 0..4) {
            val step = time * .24 + j * .2
            val a = step % 1
            val size = .039 + .049 * a
            val x = (if (j % 2 == 0) -1.62 else 1.569) + .088 * sin(8 * a + j)
            box("air$j-${step.toInt() % 2}", LIGHT_BLUE_STAINED_GLASS, x, 1.584 + 1.934 * a, .315,
                size, size, size, .785, lit = true, ticks = 4)
        }
    }

    private fun drawFish(f: ExhibitFrame, slot: Int, fish: ShowFish) = with(fish) {
        val round = bucket == PUFFERFISH_BUCKET
        val body = when (bucket) {
            PUFFERFISH_BUCKET -> YELLOW_CONCRETE
            TROPICAL_FISH_BUCKET -> ORANGE_CONCRETE
            SALMON_BUCKET -> RED_TERRACOTTA
            else -> STRIPPED_BIRCH_WOOD
        }
        val fin = when (bucket) {
            TROPICAL_FISH_BUCKET -> WHITE_CONCRETE
            SALMON_BUCKET -> CYAN_TERRACOTTA
            else -> BROWN_TERRACOTTA
        }
        fun piece(key: String, mat: Material, u: Double, v: Double, dx: Double, dy: Double, dz: Double, roll: Double = 0.0) {
            f.box("fish$slot-$key", mat, x + u * cos(heading), y + v, z - u * sin(heading), dx, dy, dz,
                roll, yaw = heading, ticks = 4)
        }
        piece("body", body, 0.0, 0.0, if (round) .222 else .292, if (round) .221 else .156, .123)
        piece("belly", SMOOTH_SANDSTONE, .011, if (round) -.087 else -.061, .206, .054, .131)
        piece("eye", BLACK_CONCRETE, .085, .021, .034, .04, .142)
        piece("stripe", fin, -.056, .016, .045, if (round) .20 else .136, .134)
        piece("crest", fin, -.021, if (round) .118 else .087, .108, .061, .045, -.25)
        piece("tail", fin, -.184, .01 * sin(tail), .116, .121, .048, PI / 4 + tail)
    }
}
