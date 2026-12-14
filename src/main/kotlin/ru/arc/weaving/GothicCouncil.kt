package ru.arc.weaving

import org.bukkit.Material.*
import org.bukkit.Sound
import java.util.UUID
import kotlin.math.PI
import kotlin.math.roundToInt
import kotlin.math.sin

internal class GothicChart {
    val worlds = mutableMapOf(0 to "Маяк", 2 to "Лира", 4 to "Аврора", 5 to "Нерея", 7 to "Корона")
    val lanes = mutableSetOf(4, 24, 25, 45, 47, 57)
    val ports = intArrayOf(0, 7)

    fun lane(a: Int, b: Int) = minOf(a, b) * 10 + maxOf(a, b)
    fun joins(a: Int, b: Int) = a in worlds && b in worlds && lane(a, b) in lanes

    fun toggle(a: Int, b: Int): Boolean {
        require(a in worlds && b in worlds && a != b)
        val route = lane(a, b)
        return if (lanes.remove(route)) false else lanes.add(route)
    }

    fun move(a: Int, b: Int) {
        require(a in worlds && b in 0..8 && b !in worlds)
        val links = worlds.keys.filter { joins(a, it) }
        worlds[b] = worlds.getValue(a)
        for (i in ports.indices) if (ports[i] == a) ports[i] = b
        remove(a)
        for (destination in links) lanes.add(lane(b, destination))
    }

    fun remove(index: Int) {
        worlds.remove(index)
        lanes.removeIf { it / 10 == index || it % 10 == index }
        moor()
    }

    fun moor() {
        for (i in ports.indices) if (ports[i] !in worlds || i > 0 && ports[0] == ports[i]) {
            ports[i] = worlds.keys.firstOrNull { it !in ports } ?: -1
        }
    }

    fun encode() = listOf((0..8).joinToString("|") { worlds[it].orEmpty() }, lanes.sorted().joinToString(","),
        ports.joinToString(",")).joinToString("\n")

    fun restore(data: String?) {
        val fields = data?.takeIf { it.length <= 640 }?.lines() ?: return
        if (fields.size != 3) return
        val names = fields[0].split('|')
        if (names.size != 9) return
        worlds.clear()
        for ((i, raw) in names.withIndex()) gothicLine(raw, 12).takeIf { it.isNotBlank() }?.let { worlds[i] = it }
        lanes.clear()
        for (raw in fields[1].split(',')) {
            val r = raw.toIntOrNull() ?: continue
            if (r / 10 in worlds && r % 10 in worlds && r / 10 < r % 10) lanes.add(r)
        }
        val moorings = fields[2].split(',')
        for (i in ports.indices) ports[i] = moorings.getOrNull(i)?.toIntOrNull() ?: -1
        moor()
    }
}

internal class GothicCouncil : Exhibit() {
    override val publicUse = true
    override val faceZ = .131
    override val metal = true
    override val hint = "ПКМ по кораблю и цели · ЛКМ по паре планет проложит путь"
    private val chart = GothicChart()
    private var edit: Int? = null
    private val chosen = mutableMapOf<UUID, Int>()
    private var cruise: Voyage? = null

    internal data class Voyage(val ship: Int, val from: Int, val to: Int, val start: Long, var fraction: Double = 0.0)

    override fun load(c: ExhibitContext) = chart.restore(c.read("council"))
    override fun leave(id: UUID) { chosen.remove(id) }

    override fun click(c: ExhibitContext, a: ExhibitClick) {
        val id = a.player.uniqueId
        val owner = id == c.owner
        val target = cell(a.x, a.y)
        fun tell(message: String) = c.tell(a.player, message)
        fun save() {
            chosen.clear()
            edit = null
            c.write("council", chart.encode())
            c.sound(Sound.BLOCK_AMETHYST_BLOCK_CHIME, 1.18f)
        }
        if (a.y < 1.23) {
            return tell(if (owner) "Звезда — новая планета · бирка даст имя" else "ПКМ по кораблю, затем по соседней планете")
        }
        if (cruise != null) return tell("Подожди, пока корабль причалит")
        if (a.left && owner) {
            val from = edit
            when {
                a.hand.type == SHEARS && target in chart.worlds -> {
                    chart.remove(target)
                    save()
                    tell("Планета снята с карты")
                }
                from == null && target in chart.worlds -> {
                    edit = target
                    chosen.remove(id)
                    tell("ЛКМ по планете — путь, по звезде — перенос")
                }
                from == null -> tell("ПКМ по звезде добавит планету")
                from == target -> {
                    edit = null
                    tell("Выбор снят · ЛКМ с ножницами уберёт планету")
                }
                target !in chart.worlds -> {
                    chart.move(from, target)
                    save()
                    tell("Планета перемещена вместе с маршрутами")
                }
                else -> {
                    val added = chart.toggle(from, target)
                    save()
                    tell(if (added) "Путь открыт · ПКМ выберет корабль" else "Путь закрыт")
                }
            }
            return
        }
        if (a.left) return tell("ПКМ по кораблю, затем по соседней планете")
        if (owner && (target !in chart.worlds || a.hand.type == NAME_TAG)) {
            val named = if (a.hand.type == NAME_TAG) gothicItemName(a, 12) ?: return tell("Дай бирке имя на наковальне") else null
            chart.worlds[target] = named ?: "Мир ${target + 1}"
            chart.moor()
            save()
            return tell(if (named != null) "Имя на карте · ЛКМ начнёт маршрут" else "ПКМ с именной биркой даст планете имя")
        }
        val ship = chart.ports.indexOf(target)
        if (ship >= 0) {
            chosen[id] = target
            if (owner) edit = null
            return tell("ПКМ по свободной планете на светящемся пути")
        }
        val start = chosen[id] ?: return tell("Сначала выбери корабль по ПКМ")
        val vessel = chart.ports.indexOf(start)
        if (vessel < 0 || !chart.joins(start, target)) return tell("Нет прямого пути · выбери другую планету")
        cruise = Voyage(vessel, start, target, c.now)
        chart.ports[vessel] = target
        save()
        tell("Корабль летит к планете «${chart.worlds[target]}»")
    }

    override fun tick(c: ExhibitContext): Boolean {
        val path = cruise ?: return false
        path.fraction = gothicEase((c.now - path.start) / 42.0)
        if (path.fraction >= 1.0) {
            cruise = null
            c.sound(Sound.BLOCK_NOTE_BLOCK_BELL, 1.63f)
        }
        return true
    }

    internal fun cell(u: Double, v: Double): Int = (u / 1.55).roundToInt().coerceIn(-1, 1) + 1 +
        3 * ((v - 1.667) / .86).roundToInt().coerceIn(0, 2)

    private fun x(i: Int) = (i % 3 - 1) * 1.55
    private fun y(i: Int) = 1.667 + i / 3 * .86

    override fun draw(f: ExhibitFrame) = drawMap(f, chart, edit, cruise)

    internal fun drawMap(f: ExhibitFrame, map: GothicChart, selected: Int?, flight: Voyage?) {
        f.box("table", POLISHED_BLACKSTONE_BRICKS, 0, 1.032, 0, 4.837, .191, 1.175)
        f.box("rail", GOLD_BLOCK, 0, 1.074, .588, 4.76, .046, .051)
        f.box("atlas", BLUE_TERRACOTTA, 0, 1.149, 0, 4.459, .059, 1.019)
        for (s in listOf(-1, 1)) {
            f.box("leg$s", CHISELED_DEEPSLATE, s * 1.89, .516, -.015, .476, .858, .796)
            f.box("foot$s", POLISHED_BLACKSTONE, s * 1.89, .092, -.015, .646, .184, .987)
            f.box("flute$s", GOLD_BLOCK, s * 1.89, .569, .392, .048, .728, .041)
            f.beam("corbel$s", OXIDIZED_COPPER, s * 1.772, .286, -.075, s * 1.033, .963, -.075, .158)
            f.box("astrolabe$s", NETHERITE_BLOCK, s * 2.179, 1.285, -.268, .276, .302, .295, roll = PI / 4)
            f.box("lens$s", SEA_LANTERN, s * 2.179, 1.285, -.096, .138, .138, .101, roll = PI / 4, lit = true)
        }
        for (r in map.lanes) {
            val a = r / 10
            val b = r % 10
            val z = -.153 - .003 * r
            f.beam("route$r", if (selected == a || selected == b) GOLD_BLOCK else LIGHT_BLUE_CONCRETE,
                x(a), y(a), z, x(b), y(b), z, .032, lit = true)
        }
        val mineral = listOf(WARPED_WART_BLOCK, RED_TERRACOTTA, AMETHYST_BLOCK, GOLD_BLOCK, BLUE_ICE,
            EXPOSED_COPPER, MAGMA_BLOCK, PURPUR_BLOCK, OXIDIZED_COPPER)
        for (i in 0..8) {
            val u = x(i)
            val v = y(i)
            val name = map.worlds[i]
            if (name == null) {
                f.box("spark$i", SEA_LANTERN, u, v, -.027, .099, .099, .063, roll = PI / 4, lit = true)
                continue
            }
            val globe = mineral[i]
            val r = if (i == 4) .241 else .176 + .015 * (i % 3)
            f.box("world$i", globe, u, v, .016, r * 2, r * 1.39, r * 1.47, lit = true)
            f.box("circle$i", globe, u, v, .021, r * 1.41, r * 1.974, r * 1.416, lit = true)
            f.box("sphere$i", globe, u, v, .016, r * 1.45, r * 1.49, r * 2, lit = true)
            f.box("belt$i", if (i == selected || i % 2 == 0) GOLD_BLOCK else CALCITE, u, v - .019, r + .02,
                r * 2.76, if (i == selected) .077 else .03, .042, roll = if (i % 2 == 0) .238 else -.28, lit = true)
            f.box("ice$i", QUARTZ_BLOCK, u - .024, v + r * .846, .07, r * .926, .056, .114, lit = true)
            f.text("name$i", name, u, v + .294, .308, .527, if (i == selected) 0xFFE472 else 0xC0F2FF)
        }
        for ((ship, port) in map.ports.withIndex()) {
            if (port !in map.worlds) continue
            val path = flight?.takeIf { it.ship == ship }
            val t = path?.fraction ?: 1.0
            val from = path?.from ?: port
            val to = path?.to ?: port
            val dx = x(to) - x(from)
            val s = if (ship == 0) 1 else -1
            val u = x(from) + dx * t + .414 * s
            val v = y(from) + (y(to) - y(from)) * t + .186 * sin(PI * t)
            val colour = if (ship == 0) GOLD_BLOCK else IRON_BLOCK
            f.box("hull$ship", colour, u, v, .378, .314, .084, .145, ticks = 4)
            f.box("keel$ship", POLISHED_BLACKSTONE, u - s * .013, v - .046, .379, .207, .063, .105, ticks = 4)
            f.box("prow$ship", colour, u + s * .148, v + .011, .38, .085, .083, .099, roll = PI / 4, ticks = 4)
            f.box("spire$ship", colour, u - s * .054, v + .091, .376, .052, .141, .077, ticks = 4)
            f.box("bridge$ship", DARK_PRISMARINE, u, v + .052, .379, .148, .052, .112, ticks = 4)
            if (path != null) f.box("drive$ship", SEA_LANTERN, u - s * .204, v, .38, .12, .057, .065, lit = true, ticks = 4)
        }
    }
}
