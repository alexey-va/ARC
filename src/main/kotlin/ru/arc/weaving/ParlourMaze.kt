package ru.arc.weaving

import org.bukkit.Material
import org.bukkit.Material.*
import org.bukkit.Sound
import java.util.UUID
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

/** One pulse tilts one axis. A lone operator can walk between the two controls. */
internal class ParlourBoard {
    var x = 0
        private set
    var z = 4
        private set
    var steps = 0
        private set
    val cell get() = MAP[z][x]
    val seats = arrayOfNulls<UUID>(2)

    fun control(id: UUID, right: Boolean): Int? {
        val requested = if (right) 1 else 0
        val mine = seats.indexOf(id)
        if (mine >= 0) return if (seats.contains(null)) requested else mine
        val free = if (seats[requested] == null) requested else 1 - requested
        if (seats[free] != null) return null
        seats[free] = id
        return free
    }

    fun move(axis: Int, direction: Int): Char {
        require(axis in 0..1 && (direction == 1 || direction == -1))
        if (cell == 'E' || cell == 'o') return cell
        val tx = x + if (axis == 0) direction else 0
        val tz = z + if (axis == 1) direction else 0
        if ((MAP.getOrNull(tz)?.getOrNull(tx) ?: '#') == '#') return '#'
        x = tx
        z = tz
        steps++
        return cell
    }

    fun restart() {
        x = 0
        z = 4
        steps = 0
    }

    companion object {
        val MAP = listOf(
            ".....#....E",
            ".###.#.###.",
            "...#...#..o",
            "o#.###...#.",
            "S..o...#...",
        )
    }
}

internal class ParlourMaze : ParlourGame() {
    override val tableY = 1.605
    override val hint = "Слева — вбок, справа — вперёд/назад. ЛКМ/ПКМ."
    private val board = ParlourBoard()
    private var lastMove = 0L
    private var fromX = 0
    private var fromZ = 4
    private var moving = false
    private var elapsed = 12L
    private val xHint = "ЛКМ — влево · ПКМ — вправо"
    private val zHint = "ЛКМ — вперёд · ПКМ — назад"

    override fun click(c: ExhibitContext, a: ExhibitClick) {
        tick(c)
        if (moving) return
        if (board.cell == 'E') return c.tell(a.player, "Финиш · новая игра через несколько секунд")
        val id = a.player.uniqueId
        val solo = board.seats.contains(null)
        val axis = board.control(id, a.x >= 0) ?: return c.tell(a.player, "Обе ручки заняты")
        val tip = if (axis == 0) xHint else zHint
        if (solo && !board.seats.contains(null)) {
            c.nearby.firstOrNull { it.uniqueId == board.seats[1 - axis] }?.let {
                c.tell(it, "Игра вдвоём · " + if (axis == 1) xHint else zHint)
            }
        }
        fromX = board.x
        fromZ = board.z
        val cell = board.move(axis, if (a.left) -1 else 1)
        if (cell == '#') {
            if (board.steps == 0 && lastMove == 0L) lastMove = c.now
            c.tell(a.player, "Стена · $tip")
            c.sound(Sound.BLOCK_NOTE_BLOCK_BASEDRUM, .95f, .29f)
            return
        }
        lastMove = c.now
        moving = true
        elapsed = 0
        c.tell(a.player, if (board.seats.contains(null)) hint else tip)
        c.sound(Sound.BLOCK_NOTE_BLOCK_HAT, 1.38f, .34f)
    }

    override fun advance(c: ExhibitContext): Boolean {
        if (board.seats.all { it == null }) return false
        val age = c.now - lastMove
        if (age >= if (board.cell == 'E') 150L else 1200L) {
            close()
            return true
        }
        if (!moving) return false
        elapsed = age.coerceAtLeast(0)
        if (elapsed < 12) return true
        when (board.cell) {
            'o' -> {
                if (elapsed < 20) return true
                board.restart()
                c.say("Шар в лунке · вернулись на старт")
                c.sound(Sound.BLOCK_NOTE_BLOCK_BASS, .7f, .4f)
            }
            'E' -> {
                c.say("Лабиринт пройден · ходов ${board.steps}")
                c.sound(Sound.BLOCK_NOTE_BLOCK_CHIME, 1.8f)
            }
            else -> c.sound(Sound.BLOCK_NOTE_BLOCK_XYLOPHONE, 1.2f, .21f)
        }
        moving = false
        return true
    }

    override fun leave(id: UUID) {
        val i = board.seats.indexOf(id)
        if (i < 0) return
        redrawAfterLeave = true
        board.seats[i] = null
        if (board.seats.all { it == null }) close()
    }

    override fun close() {
        board.seats.fill(null)
        board.restart()
        moving = false
        lastMove = 0L
    }

    override fun draw(f: ExhibitFrame) = with(f) {
        parlourTable(2.915, STRIPPED_SPRUCE_WOOD, EXPOSED_COPPER)
        // A sloped cradle leaves the marble and the nearest row visible from normal eye height.
        box("pivot", OXIDIZED_COPPER, 0, 1.315, 0, .684, .454, .312)
        box("hub", GOLD_BLOCK, 0, 1.284, .166, .135, .135, .034, roll = PI / 4)
        val u = if (moving) (elapsed / 12.0).coerceIn(0.0, 1.0) else 1.0
        val angle = if (u == 1.0) 0.0 else sin(PI * u)
        val roll = (fromX - board.x) * .068 * angle
        val tilt = .535 + (board.z - fromZ) * .137 * angle
        val cr = cos(roll)
        val sr = sin(roll)
        val ct = cos(tilt)
        val st = sin(tilt)
        fun px(x: Double, y: Double) = x * cr - y * sr
        fun py(x: Double, y: Double, z: Double) = tableY + (x * sr + y * cr) * ct - z * st
        fun pz(x: Double, y: Double, z: Double) = z * ct + (x * sr + y * cr) * st
        fun tile(k: String, mat: Material, x: Double, y: Double, z: Double, w: Double, h: Double, d: Double) {
            box(k, mat, px(x, y), py(x, y, z), pz(x, y, z), w, h, d, roll, tilt, ticks = 4)
        }
        tile("floor", STRIPPED_BIRCH_WOOD, 0.0, -.038, 0.0, 2.405, .076, 1.045)
        for (s in listOf(-1, 1)) {
            tile("edge$s", DARK_OAK_PLANKS, 0.0, if (s > 0) -.015 else .031,
                s * .541, 2.518, if (s > 0) .101 else .197, .066)
            tile("side$s", DARK_OAK_PLANKS, s * 1.225, .029, 0.0, .063, .197, 1.032)
            tile("hinge$s", COPPER_BLOCK, s * 1.31, .024, 0.0, .141, .145, .131)
            tile("handle$s", OXIDIZED_COPPER, s * 1.388, .024, 0.0, .128, .148, .684)
            for (end in listOf(-1, 1)) {
                tile("ferrule$s-$end", GOLD_BLOCK, s * 1.388, .024, end * .297, .138, .158, .053)
            }
            val key = if (s == -1) 0 else 1
            val mat = if (board.seats[key] == null) STRIPPED_DARK_OAK_WOOD else WARPED_PLANKS
            box("guide$s", mat, s * .676, .943, .569, 1.221, .164, .095)
            text("control$s", if (s < 0) "Влево / вправо" else "Вперёд / назад", s * .676, .89, .624, .398)
        }
        for ((z, row) in ParlourBoard.MAP.withIndex()) for ((x, cell) in row.withIndex()) {
            val centerX = (x - 5) * .216
            val centerZ = (z - 2) * .2
            when (cell) {
                '#' -> {
                    tile("wall$x-$z", WARPED_PLANKS, centerX, .041, centerZ, .211, .082, .195)
                    tile("wallTop$x-$z", OXIDIZED_COPPER, centerX, .084, centerZ, .194, .014, .181)
                }
                'o' -> {
                    tile("rim$x-$z", RED_TERRACOTTA, centerX, .006, centerZ, .183, .016, .179)
                    tile("sink$x-$z", BLACK_CONCRETE, centerX, .015, centerZ, .144, .012, .142)
                }
                'S', 'E' -> {
                    tile("mat$cell", if (cell == 'S') BLUE_CONCRETE else EMERALD_BLOCK,
                        centerX, .004, centerZ, .206, .014, .196)
                    tile("mark$cell", if (cell == 'S') LIGHT_BLUE_CONCRETE else LIME_CONCRETE,
                        centerX, .012, centerZ, .12, .011, .115)
                }
            }
        }
        val drop = board.cell == 'o' && elapsed >= 12
        if (!drop) {
            val progress = u * u * (3 - 2 * u)
            val x = ((if (moving) fromX + (board.x - fromX) * progress else board.x.toDouble()) - 5) * .216
            val z = ((if (moving) fromZ + (board.z - fromZ) * progress else board.z.toDouble()) - 2) * .2
            val y = .074
            parlourBall("marble", RED_CONCRETE, px(x, y), py(x, y, z), pz(x, y, z), .123, if (board.cell == 'S' && !moving) 0 else 4)
        }
        tile("lid", LIGHT_BLUE_STAINED_GLASS, 0.0, .161, 0.0, 2.455, .032, 1.092)
    }
}
