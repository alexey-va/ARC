package ru.arc.weaving

import org.bukkit.Material
import org.bukkit.Material.*
import org.bukkit.Sound
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

internal class KineticWhale : Exhibit() {
    override val hint = "ПКМ по цепочке · Зажечь или спрятать фонари"
    private var on = true
    private var pose = 1.0
    private var last = 0L
    private var tailSample = 0L
    private var tug = 0.0
    private var pulled: Long? = null

    override fun load(c: ExhibitContext) = restore(c.read("lanterns"), c.now)

    internal fun restore(value: String?, now: Long) {
        on = value == "on"
        pose = if (on) 1.0 else 0.0
        last = now
        tailSample = now
    }

    internal fun pull(now: Long): Boolean {
        advance(now)
        pulled = now
        on = !on
        return on
    }

    override fun click(c: ExhibitContext, a: ExhibitClick) {
        if (c.owner != a.player.uniqueId) return
        if (a.left) return c.tell(a.player, hint)
        val lit = pull(c.now)
        c.write("lanterns", if (lit) "on" else "off")
        c.sound(Sound.BLOCK_CHAIN_PLACE, if (lit) 1.16f else .77f)
        c.tell(a.player, if (lit) "Кит расправляет плавники" else "Фонари поднимаются под плавники")
    }

    internal fun advance(now: Long): Boolean {
        val dt = (now - last).coerceIn(0, 40)
        last = now
        val next = (pose + (if (on) dt else -dt)/40.0).coerceIn(.0, 1.0)
        val age = pulled?.let { now - it }
        val drop = if (age != null && age in 0..15) sin(PI*age/16.0) else .0
        val tailMoves = now - tailSample !in 0..7
        if (tailMoves) tailSample = now
        if (pose == next && tug == drop && !tailMoves) return false
        pose = next
        tug = drop
        return true
    }

    override fun tick(c: ExhibitContext): Boolean {
        val previous = pose
        val changed = advance(c.now)
        if (previous < .58 && pose >= .58) c.sound(Sound.BLOCK_AMETHYST_BLOCK_CHIME, .76f, .49f)
        return changed
    }

    override fun draw(f: ExhibitFrame) {
        for (s in listOf(-1, 1)) {
            val x = .344 + s*.857
            f.box("rosace$s", DARK_OAK_PLANKS, x, 4.908, 0, .51, .121, .548)
            f.box("copper$s", CUT_COPPER, x, 4.809, 0, .317, .109, .376)
            for (p in listOf(-1, 1)) {
                f.beam("guy$s-$p", EXPOSED_COPPER, x, 4.77, p*.089, x + .19*s, 3.739, .303*p, .056)
            }
        }
        // The hull is static on its two bridles. The caudal joint just behind it is free to swim.
        f.box("back", STRIPPED_DARK_OAK_LOG, .617, 3.453, 0, 2.67, .98, .904)
        f.box("brow", DARK_OAK_PLANKS, 1.878, 3.422, 0, .732, .863, .788, roll = -.136)
        f.box("nose", STRIPPED_DARK_OAK_LOG, 2.144, 3.303, 0, .391, .561, .611, roll = -.115)
        f.box("crown", DARK_OAK_PLANKS, .867, 3.919, 0, 1.824, .239, .779, roll = -.015)
        f.box("loin", DARK_OAK_PLANKS, -.72, 3.461, 0, 1.212, .757, .755, roll = .124)
        f.box("slope", STRIPPED_DARK_OAK_LOG, -1.085, 3.437, 0, 1.11, .466, .53, roll = -.006)
        f.box("dorsal", OXIDIZED_COPPER, -.511, 3.96, 0, .39, .419, .135, roll = .786)
        f.box("belly", STRIPPED_SPRUCE_LOG, .507, 2.979, 0, 2.405, .407, .782)
        f.box("jaw", STRIPPED_SPRUCE_LOG, 1.683, 2.979, 0, 1.038, .257, .729, roll = .11)
        f.box("tail-root", CUT_COPPER, -1.416, 3.464, 0, .178, .561, .61, roll = -.091)
        for (s in listOf(-1, 1)) {
            val z = .462*s
            f.box("gilt$s", EXPOSED_COPPER, .414, 3.061, z, 2.267, .083, .047, roll = -.027)
            f.box("smile$s", POLISHED_BLACKSTONE, 1.825, 3.108, .446*s, .799, .059, .062, roll = .122)
            f.box("chin$s", CUT_COPPER, 1.851, 3.037, .431*s, .709, .065, .054, roll = .122)
            f.box("brow$s", EXPOSED_COPPER, 1.404, 3.61, z, .484, .067, .055, roll = -.137)
            f.box("iris$s", OXIDIZED_COPPER, 1.427, 3.429, .472*s, .287, .287, .082, roll = PI/4)
            f.box("pupil$s", BLACK_CONCRETE, 1.427, 3.429, .517*s, .197, .197, .057, roll = PI/4)
            f.box("gleam$s", SEA_LANTERN, 1.473, 3.477, .551*s, .066, .066, .044, lit = true)
            for (i in 0..2) {
                val x = -.47 + i*.287
                f.box("gill-$s-$i", if (i == 1) WEATHERED_COPPER else COPPER_BLOCK,
                    x, 3.51, z, .093, .694 - i*.054, .069, roll = -.203 - .066*i)
            }
        }
        // The blowhole branches into two arched jets of sea glass above the head.
        f.box("vent", WEATHERED_COPPER, .609, 4.07, 0, .262, .105, .276)
        f.box("plume", CYAN_STAINED_GLASS, .609, 4.276, 0, .11, .326, .124, lit = true)
        for (s in listOf(-1, 1)) {
            val x = .609 + .23*s
            val h = 4.648 + .062*s
            f.beam("jet$s", LIGHT_BLUE_STAINED_GLASS, .609, 4.379, 0, x, h, 0, .095+s*.004, lit = true)
            f.beam("spray$s", LIGHT_BLUE_CONCRETE, x, h, 0, x+.192*s, h-.04, 0, .064, lit = true)
            f.box("droplet$s", SEA_LANTERN, x+.274*s, h-.186, .0, .085, .098, .087, roll = .785, lit = true)
        }
        // The pull cord stays reachable when the lamps are stowed.
        val end = 1.573 - .205*tug
        f.box("cord", EXPOSED_COPPER, 2.062, (end+2.996)/2, .02, .051, 2.996-end, .051, ticks = 4)
        f.box("knob", OXIDIZED_COPPER, 2.062, end, .02, .203, .204, .156, roll = PI/4, ticks = 4)
        f.box("ring", GOLD_BLOCK, 2.062, end, .109, .118, .118, .067, roll = PI/4, lit = true, ticks = 4)
        for (s in listOf(-1, 1)) fin(f, s)
        for (i in -1..1) lantern(f, i)
        flukes(f)
        // The carved pedestal is a second, low pull for a player standing directly below the whale.
        f.box("switch", OXIDIZED_COPPER, 0, 1.098, 0, .85, .178, .641)
        f.box("channel", CUT_COPPER, 0, 1.177, 0, .727, .095, .368)
        f.box("handle", GOLD_BLOCK, 0, 1.297-.069*tug, 0, .231, .193, .225, roll = PI/4, ticks = 4)
    }

    private fun fin(f: ExhibitFrame, side: Int) {
        val a = .213 + 1.848*kineticEase(pose/.7)
        val x = .283 + side*1.065
        val y = 3.071
        val c = cos(a)
        val s = sin(a)
        fun feather(id: String, mat: Material, u: Double, v: Double, z: Double, w: Double, h: Double, d: Double) {
            f.box("$id$side", mat, x - side*(u*c + v*s), y - u*s + v*c, z,
                w, h, d, roll = a*side, ticks = 4)
        }
        feather("flipper", DARK_OAK_PLANKS, .425, .0, .478, .987, .362, .17)
        feather("fin-tip", STRIPPED_DARK_OAK_LOG, .913, -.047, .483, .229, .241, .135)
        feather("feather", WEATHERED_COPPER, .473, -.121, .576, .977, .071, .044)
        feather("inlay", CUT_COPPER, .474, .061, .568, .729, .046, .044)
        feather("shoulder", OXIDIZED_COPPER, 0.0, .0, .55, .254, .287, .092)
        feather("pin", GOLD_BLOCK, 0.0, .0, .598, .115, .114, .048)
    }

    private fun lantern(f: ExhibitFrame, i: Int) {
        val x = .275 + i*.714
        val center = i == 0
        val drop = kineticEase((pose - if (center) .287 else .404)/.596)
        val y = 3.184 - drop*(if (center) 1.409 else 1.055)
        val size = if (center) .382 else .313
        val lit = drop > .32
        f.box("chain$i", EXPOSED_COPPER, x, (y+3.516)/2, 0, .041, 3.516-y, .041, ticks = 4)
        f.box("light$i", if (!lit) EXPOSED_COPPER else if (center) OCHRE_FROGLIGHT else PEARLESCENT_FROGLIGHT,
            x, y, 0, size, size*1.32, size, lit = lit, ticks = 4)
        for (s in listOf(-1, 1)) {
            f.box("rim$i-$s", OXIDIZED_COPPER, x, y + s*size*.652, 0, size*1.18, .088, size*1.18, ticks = 4)
            f.box("brace$i-$s", CUT_COPPER, x+s*size*.478, y, size*.475,
                .041, size*1.259, .059, ticks = 4)
        }
        f.box("drop$i", GOLD_BLOCK, x, y - size*.891, 0, .105, .105, .103, roll = .785, ticks = 4)
    }

    private fun flukes(f: ExhibitFrame) {
        val t = (tailSample % 128) * PI / 64
        val pivot = .131 + sin(t)*.235
        val x = -1.483 - .311*cos(pivot)
        val y = 3.466 + .311*sin(pivot)
        f.beam("tail", DARK_OAK_PLANKS, -1.483, 3.466, 0, x, y, 0, .348, ticks = 8)
        f.box("fluke-hinge", WEATHERED_COPPER, x, y, 0, .213, .275, .356, roll = -pivot, ticks = 8)
        for (s in listOf(-1, 1)) {
            val a = s*.972 + .122*sin(t-.728)
            val u = .701*cos(a)
            val v = .701*sin(a)
            f.box("fluke$s", DARK_OAK_PLANKS, x - u*.51, y + v*.51, s*.034, .787, .23, .251, roll = -a, ticks = 8)
            f.box("fluke-blade$s", STRIPPED_DARK_OAK_LOG, x-u*.783-.119, y+v*.74, s*.034,
                .376, .178, .231, roll = -a*.608, ticks = 8)
            f.box("finial$s", EXPOSED_COPPER, x-u, y+v, s*.034, .176, .245, .271, roll = -a, ticks = 8)
        }
    }
}
