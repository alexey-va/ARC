package ru.arc.weaving

import org.bukkit.Material
import org.bukkit.Material.*
import org.bukkit.Sound
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

internal fun kineticExhibit(n: Int): Exhibit = when (n) {
    5 -> KineticBottle()
    6 -> KineticGarden()
    7 -> KineticDragon()
    8 -> KineticWhale()
    else -> error("Unknown kinetic exhibit $n")
}

internal fun kineticEase(t: Double): Double {
    val u = t.coerceIn(0.0, 1.0)
    return u * u * (3 - 2 * u)
}

/** The stopper moves first, then the swell catches the hull and the crew reefs all three sails. */
internal class KineticBottle : Exhibit() {
    override val publicUse = true
    override val hint = "ПКМ по пробке · Поднять шторм"
    private var start: Long? = null
    private var sample = 0L
    private var age = -1
    private val gust get() = kineticEase(age / 30.0) * kineticEase((180 - age) / 44.0)
    private val flash get() = when (age) {
        in 36..42, in 112..118 -> -1
        in 76..82 -> 1
        else -> 0
    }

    internal fun pull(now: Long): Boolean {
        if (start?.let { now - it in 0..179 } == true) return false
        start = now
        age = 0
        return true
    }

    internal fun advance(now: Long): Boolean {
        val elapsed = start?.let { now - it }
        if (elapsed == null && now - sample in 0..7) return false
        sample = now
        age = elapsed?.takeIf { it in 0..179 }?.toInt() ?: -1
        if (age < 0) start = null
        return true
    }

    override fun click(c: ExhibitContext, a: ExhibitClick) {
        if (a.left) return c.tell(a.player, hint)
        if (!pull(c.now)) return c.tell(a.player, "Шторм в разгаре · Дождись штиля")
        c.sound(Sound.BLOCK_WOODEN_BUTTON_CLICK_ON, .68f)
        c.tell(a.player, "Пробка открыта · Команда убирает паруса")
    }

    override fun tick(c: ExhibitContext): Boolean {
        val previous = flash
        if (!advance(c.now)) return false
        if (flash != 0 && flash != previous) c.sound(Sound.ENTITY_LIGHTNING_BOLT_THUNDER, 1.55f, .22f)
        if (age in 8..11) c.sound(Sound.ENTITY_FISHING_BOBBER_SPLASH, .68f)
        return true
    }

    override fun draw(f: ExhibitFrame) {
        // A broad, clear face leaves the rigging legible. The turquoise edge traces the shoulder.
        f.box("keel-board", DARK_OAK_PLANKS, 0, 1.075, 0, 4.3, .15, 1.04)
        f.box("lip", GOLD_BLOCK, 0, 1.14, 0, 4.34, .037, 1.065)
        for (s in listOf(-1, 1)) {
            f.box("saddle$s", STRIPPED_SPRUCE_LOG, -.32 + 1.27*s, 1.23, 0, .38, .20, 1.082)
            f.box("stud$s", GOLD_BLOCK, -.32 + 1.27*s, 1.235, .56, .12, .12, .045, roll = .785)
            f.box("brace$s", SPRUCE_PLANKS, 1.01*s, .815, -.04, 1.12, .14, .53, roll = .36*s)
        }
        f.box("bottle", GLASS, -.585, 2.57, 0, 3.47, 2.53, 1.10)
        f.box("heel", LIGHT_BLUE_STAINED_GLASS, -2.332, 2.57, 0, .15, 2.18, 1.03)
        f.box("neck", LIGHT_BLUE_STAINED_GLASS, 1.84, 2.57, 0, .68, .69, .72)
        f.box("mouth", CYAN_STAINED_GLASS, 2.081, 2.57, 0, .148, .825, .815)
        for (s in listOf(-1, 1)) {
            f.box("pane$s", LIGHT_BLUE_STAINED_GLASS, 1.375, 2.57 + s*.646, 0, 1.141, .13, 1.01, roll = -s*.966)
            f.box("glaze$s", LIGHT_BLUE_STAINED_GLASS, -.6, 2.57 + s*1.25, 0, 3.21, .116, 1.045)
            for (p in listOf(-1, 1)) {
                val z = p * .55
                val y = 2.57 + s*1.27
                f.beam("glass$s-$p", OXIDIZED_COPPER, -2.14, y, z, .982, y, z, .044)
                f.beam("round$s-$p", PRISMARINE_BRICKS, -2.36, y - .23*s, z, -2.135, y, z, .055)
                f.beam("shoulder$s-$p", PRISMARINE_BRICKS, .97, y, z, 1.626, 2.57 + .352*s, p*.36, .053)
            }
            f.box("edge$s", OXIDIZED_COPPER, -2.36, 2.57, .55*s, .064, 2.1, .064)
        }
        f.box("gleam", SEA_LANTERN, -1.895, 3.725, .567, .418, .032, .027, lit = true)
        f.box("glint", SEA_LANTERN, -1.56, 3.725, .567, .12, .032, .027, lit = true)
        val out = kineticEase(age / 8.0) * kineticEase((180 - age) / 13.0)
        f.box("cork", STRIPPED_OAK_LOG, 2.096 + out*.184, 2.57, 0, .405, .508, .56, ticks = 4)
        f.box("seal", RED_WOOL, 2.219 + out*.184, 2.57, 0, .116, .584, .622, ticks = 4)
        f.box("stamp", GOLD_BLOCK, 2.219 + out*.184, 2.57, .333, .124, .124, .045, roll = .785, ticks = 4)

        val storm = gust
        val t = sample * .056 + age.coerceAtLeast(0) * (PI / 30)
        val ticks = if (age < 0) 8 else 4
        f.box("deep", DARK_PRISMARINE, -.595, 1.518, 0, 3.39, .33, .978)
        for (i in 0..11) {
            val x = -2.135 + i * .285
            val h = .16 + .14*storm + (.035 + .188*storm)*sin(t - i*.91)
            val cap = 1.62 + h
            f.box("wave$i", if (i%2 == 0) CYAN_CONCRETE else WARPED_PLANKS,
                x, 1.62 + h/2, .075, .282, h, .848, ticks = ticks)
            f.box("foam$i", if (i%3 == 0) SNOW_BLOCK else LIGHT_BLUE_CONCRETE,
                x, cap, .366, .278, .058 + storm*.04, .285 + (i%2)*.012, roll = -.46*storm*cos(t - i*.91), ticks = ticks)
        }
        val roll = -(.045 + .168*storm)*cos(t - 5.16)
        val y = 1.875 + .115*storm + (.025 + .073*storm)*sin(t - 5.16)
        ship(f, -.517, y, roll, ticks)
        sky(f, storm)
    }

    private fun ship(f: ExhibitFrame, cx: Double, cy: Double, roll: Double, ticks: Int) {
        val cos = cos(roll)
        val sin = sin(roll)
        fun x(u: Double, v: Double) = cx + u*cos - v*sin
        fun y(u: Double, v: Double) = cy + u*sin + v*cos
        fun part(key: String, mat: Material, u: Double, v: Double, z: Double, w: Double, h: Double, d: Double,
                 angle: Double = 0.0, lit: Boolean = false) =
            f.box(key, mat, x(u, v), y(u, v), z, w, h, d, roll + angle, lit = lit, ticks = ticks)
        fun line(key: String, mat: Material, u: Double, v: Double, a: Double, b: Double, z: Double, w: Double) =
            f.beam(key, mat, x(u, v), y(u, v), z, x(a, b), y(a, b), z, w, ticks = ticks)
        part("keel", STRIPPED_DARK_OAK_LOG, -.038, -.109, -.02, 1.438, .197, .493)
        part("hull", DARK_OAK_PLANKS, -.024, .085, .0, 1.76, .31, .54)
        part("bulwark", STRIPPED_MANGROVE_LOG, .0, .207, .0, 2.005, .135, .593)
        part("rail", GOLD_BLOCK, .0, .266, .0, 2.04, .036, .61)
        part("stern", MANGROVE_PLANKS, -.875, .338, .0, .333, .205, .487)
        part("aft", DARK_OAK_PLANKS, -.86, .45, .0, .406, .055, .57)
        part("prow", DARK_OAK_PLANKS, .948, .176, .0, .453, .206, .508, .605)
        line("sprit", STRIPPED_OAK_LOG, .87, .202, 1.291, .52, .0, .048)
        for (i in 0..4) {
            part("port$i", OCHRE_FROGLIGHT, -.716 + .342*i, .126, .315, .094, .083, .032, lit = true)
        }
        line("stay-aft", SPRUCE_PLANKS, -.985, .46, -.35, 1.422, -.137, .023)
        line("stay-bow", SPRUCE_PLANKS, .457, 1.19, 1.254, .491, -.137, .023)
        part("mainmast", STRIPPED_OAK_LOG, -.35, .902, .0, .067, 1.343, .067)
        part("foremast", STRIPPED_OAK_LOG, .457, .748, .0, .062, 1.037, .062)
        part("pennant", RED_WOOL, -.548, 1.487, .05, .393, .126, .043, -.12)
        part("fork", RED_WOOL, -.818, 1.47, .05, .176, .061, .054, .24)
        val reef = kineticEase((age - 9) / 27.0) * kineticEase((171 - age) / 28.0)
        fun sail(id: Int, u: Double, v: Double, w: Double, height: Double) {
            val h = .072 + (height - .072) * (1 - reef)
            part("yard$id", SPRUCE_PLANKS, u, v, .076, w+.106, .052, .063)
            part("cloth$id", WHITE_WOOL, u, v - h*.32, .109, w, h*.61, .078)
            part("wind$id", SMOOTH_QUARTZ, u - .019, v - h*.762, .134, w+.05, h*.33, .101)
            part("hem$id", RED_WOOL, u - .015, v - h*.957, .136, w+.055, .043, .115)
        }
        sail(0, -.35, 1.375, .521, .329)
        sail(1, -.35, .974, .71, .467)
        sail(2, .457, 1.128, .571, .577)
        for (s in listOf(-1, 1)) {
            val u = .09 + s * (.059 + reef * .332)
            part("coat$s", BLUE_WOOL, u, .345, .2, .069, .124, .067)
            part("face$s", STRIPPED_BIRCH_LOG, u, .43, .2, .073, .067, .071)
        }
    }

    private fun sky(f: ExhibitFrame, storm: Double) {
        if (storm <= 0) return
        for (s in listOf(-1, 1)) {
            val x = if (s < 0) -1.704 else .604
            f.box("squall$s", GRAY_WOOL, x, 3.328, -.31, .946*storm, .21*storm, .364*storm, ticks = 4)
            f.box("cloud$s", DEEPSLATE, x - .048, 3.45, -.295, .63*storm, .204*storm, .316*storm, ticks = 4)
        }
        val sign = flash
        if (sign == 0) return
        val x = if (sign < 0) -1.78 else .658
        val z = .358
        f.beam("bolt-a", SEA_LANTERN, x, 3.258, z, x - .19, 2.765, z, .06, lit = true)
        f.beam("bolt-b", SEA_LANTERN, x - .19, 2.765, z, x + .008, 2.808, z, .052, lit = true)
        f.beam("bolt-c", SEA_LANTERN, x, 2.824, z, x - .225, 2.102, z, .045, lit = true)
        f.beam("fork-a", END_STONE, x - .086, 3.04, z, x + .16, 2.865, z, .028, lit = true)
    }
}
