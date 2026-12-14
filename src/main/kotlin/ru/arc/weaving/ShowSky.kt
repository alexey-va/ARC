package ru.arc.weaving

import org.bukkit.Material.*
import org.bukkit.Sound
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.sin

/** A star keeps its index as the brass wheel turns. Only its projected position changes. */
internal data class ShowSky(val dark: Boolean = true, val turn: Int = 0, val trail: List<Int> = emptyList()) {
    val angle get() = turn * PI / 8
    val closed get() = trail.size > 3 && trail.first() == trail.last()

    fun star(i: Int): Pair<Double, Double> {
        val (x, y) = stars[i]
        val scale = if (dark) 1.0 else .19
        return scale * (x * cos(angle) - y * sin(angle)) to 3.04 + scale * (y * cos(angle) + x * sin(angle))
    }

    fun nearest(x: Double, y: Double): Int? {
        if (!dark) return null
        fun distance(i: Int) = star(i).let { hypot(it.first - x, it.second - y) }
        return stars.indices.minBy(::distance).takeIf { distance(it) <= .36 }
    }

    fun add(i: Int): ShowSky = when {
        closed || i !in stars.indices -> this
        trail.size >= 3 && i == trail.first() -> copy(trail = trail + i)
        i in trail || trail.size >= 12 -> this
        else -> copy(trail = trail + i)
    }

    fun encode() = "${if (dark) 1 else 0}|$turn|${trail.joinToString(",")}"

    companion object {
        val stars = listOf(
            -.92 to .99, -.18 to 1.38, .56 to 1.16, 1.14 to .78, 1.42 to .12,
            1.14 to -.6, .76 to -1.16, .08 to -1.36, -.57 to -1.07,
            -1.21 to -.73, -1.41 to -.11, -1.28 to .51, -.51 to .58,
            .12 to .76, .68 to .47, .73 to -.21, .22 to -.73, -.48 to -.39, -.13 to .04,
        )

        fun decode(raw: String?): ShowSky? {
            val p = raw?.split('|', limit = 4) ?: return null
            if (p.size != 3 || p[0] !in listOf("0", "1")) return null
            var state = ShowSky(p[0] == "1", p[1].toIntOrNull()?.takeIf { it in 0..15 } ?: return null)
            if (p[2].isNotEmpty()) for (s in p[2].split(',', limit = 14)) {
                state = state.add(s.toIntOrNull() ?: return null).takeUnless { it == state } ?: return null
            }
            return state
        }
    }
}

internal class ShowPlanetarium : Exhibit() {
    override val metal = true
    override val faceZ = .34
    override val hint = "ПКМ по лампе, колесу или звезде · ЛКМ отменяет"
    private var sky = ShowSky(trail = listOf(11, 12, 18, 13, 14, 3))
    private var sample = true

    override fun load(c: ExhibitContext) {
        val raw = c.read("sky") ?: return
        sky = ShowSky.decode(raw.removePrefix("sample/")) ?: return
        sample = raw.startsWith("sample/")
    }

    override fun click(c: ExhibitContext, a: ExhibitClick) {
        if (c.owner != a.player.uniqueId) return
        val lamp = a.x < -1.35 && a.y < 2.15
        val wheel = a.x > 1.35 && a.y < 2.13
        val next = when {
            lamp -> sky.copy(dark = !sky.dark)
            wheel && sky.dark -> sky.copy(turn = (sky.turn + if (a.left) 15 else 1) % 16)
            !sky.dark -> return c.tell(a.player, "Погаси лампу слева, чтобы увидеть звёзды")
            a.left -> sky.copy(trail = sky.trail.dropLast(1))
            else -> {
                val i = sky.nearest(a.x, a.y) ?: return c.tell(a.player, "ПКМ по звезде · справа колесо поворота")
                (if (sample) sky.copy(trail = emptyList()) else sky).add(i)
            }
        }
        if (next == sky) {
            val tip = when {
                sky.closed -> "Созвездие замкнуто · ЛКМ убирает линию"
                sky.trail.size == 12 -> "Замкни контур на первой звезде или нажми ЛКМ"
                else -> "Выбери другую звезду · ЛКМ отменяет шаг"
            }
            return c.tell(a.player, tip)
        }
        sky = next
        if (!lamp && !wheel) sample = false
        c.write("sky", (if (sample) "sample/" else "") + sky.encode())
        c.sound(if (lamp || wheel) Sound.BLOCK_LEVER_CLICK else Sound.BLOCK_AMETHYST_BLOCK_CHIME,
            if (wheel) .75f else 1f + sky.trail.size * .055f, .4f)
        c.tell(a.player, when {
            !sky.dark -> "ПКМ по лампе слева, чтобы развернуть небо"
            sky.closed -> "Созвездие замкнуто · ЛКМ убирает линию"
            !sample && sky.trail.size >= 3 -> "ПКМ по первой звезде замыкает созвездие"
            else -> "Соедини звёзды правой кнопкой · ЛКМ отменяет"
        })
    }

    override fun draw(f: ExhibitFrame) = with(f) {
        box("bench", POLISHED_BLACKSTONE, 0, 1.105, 0, 4.62, .18, 1.08)
        box("bench-edge", GOLD_BLOCK, 0, 1.112, .545, 4.53, .036, .03)
        for (s in listOf(-1, 1)) {
            beam("brace$s", CUT_COPPER, s * .43, .22, 0, s * 1.83, 1.04, 0, .13)
            box("axis$s", OXIDIZED_COPPER, s * 1.92, 2.08, -.18, .16, 1.82, .44)
            box("knob$s", GOLD_BLOCK, s * 1.92, 3.04, -.04, .27, .27, .46, PI / 4)
            box("joint$s", NETHERITE_BLOCK, s * 1.92, 3.04, .222, .135, .135, .09, PI / 4)
            beam("bar$s", CUT_COPPER, s * 1.92, 1.97, -.19, s * 1.01, 1.17, -.19, .13)
        }

        // Four overlapping deep blue plates give the sky an octagonal outline behind the astrolabe.
        for (i in 0..3) {
            box("sky$i", if (sky.dark) BLUE_TERRACOTTA else POLISHED_BLACKSTONE, 0, 3.04, -.174 + i * .006,
                3.34, 1.385, .18, i * PI / 4)
        }
        for (i in 0..15) {
            val a = i * PI / 8
            val b = a + PI / 8
            beam("rim$i", if (i % 4 == 0) GOLD_BLOCK else CUT_COPPER,
                1.8 * cos(a), 3.04 + 1.8 * sin(a), .035, 1.8 * cos(b), 3.04 + 1.8 * sin(b), .035, .104 + i % 2 * .008)
            if (i % 2 == 0) box("point$i", GOLD_BLOCK, 1.665 * cos(a), 3.04 + 1.665 * sin(a),
                .066, .165, .065, .075, a)
        }
        for (i in ShowSky.stars.indices) {
            val (x, y) = sky.star(i)
            val chosen = i in sky.trail
            val size = if (!sky.dark) .038 else if (chosen) .148 else if (i % 3 == 0) .123 else .087
            val material = when {
                !sky.dark -> WAXED_EXPOSED_COPPER
                sky.trail.firstOrNull() == i -> GOLD_BLOCK
                chosen -> DIAMOND_BLOCK
                i % 3 == 0 -> OCHRE_FROGLIGHT
                else -> SEA_LANTERN
            }
            box("star$i", material, x, y, .339, size, size, size, PI / 4, lit = sky.dark, ticks = 7)
            if (i % 3 == 0) {
                box("ray$i", material, x, y, .318, size * .29, size * 2.15, .043, sky.angle,
                    lit = sky.dark, ticks = 7)
            }
        }
        for (i in 1 until sky.trail.size) {
            val (x, y) = sky.star(sky.trail[i - 1])
            val (u, v) = sky.star(sky.trail[i])
            beam("line$i", if (sky.closed) GOLD_BLOCK else LIGHT_BLUE_CONCRETE,
                x, y, .222 + i * .004, u, v, .222 + i * .004, if (sky.dark) .029 else .008, sky.dark, 7)
        }

        box("lamp-seat", CUT_COPPER, -1.89, 1.295, .24, .45, .2, .47)
        box("lamp", if (sky.dark) CYAN_STAINED_GLASS else OCHRE_FROGLIGHT,
            -1.89, 1.59, .24, .32, .39, .31, lit = !sky.dark)
        box("hat", GOLD_BLOCK, -1.89, 1.82, .24, .41, .09, .43)
        box("finial", CUT_COPPER, -1.89, 1.921, .24, .14, .14, .14, PI / 4)
        for (i in 0..7) {
            val a = i * PI / 4 + sky.angle
            val b = a + PI / 4
            val x = 1.89 + .366 * cos(a)
            val y = 1.616 + .366 * sin(a)
            beam("wheel$i", GOLD_BLOCK, x, y, .27, 1.89 + .366 * cos(b), 1.616 + .366 * sin(b), .27, .064 + i % 2 * .008, ticks = 7)
            if (i % 2 == 0) beam("spoke$i", CUT_COPPER, 1.89, 1.616, .27, x, y, .27, .058, ticks = 7)
            if (i == 0) box("handle", STRIPPED_DARK_OAK_WOOD, x, y, .414, .108, .108, .3, ticks = 7)
        }
        box("hub", GOLD_BLOCK, 1.89, 1.616, .135, .16, .16, .538, sky.angle, ticks = 7)
    }
}
