package ru.arc.weaving

import org.bukkit.Bukkit
import org.bukkit.Material
import org.bukkit.Material.*
import org.bukkit.Sound
import java.util.UUID
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin

internal fun showExhibit(n: Int): Exhibit = when (n) {
    1 -> ShowModel()
    2 -> ShowRailway()
    3 -> ShowAquarium()
    4 -> ShowPlanetarium()
    else -> error("Unknown showpiece $n")
}

// The order is part of the stored format. Never persist world coordinates or block/entity state.
private val showPalette = listOf(
    AIR, STONE, COBBLESTONE, ANDESITE, GRANITE, DIORITE, SMOOTH_STONE, DEEPSLATE, STONE_BRICKS,
    BRICKS, DEEPSLATE_BRICKS, DEEPSLATE_TILES, BLACKSTONE, POLISHED_BLACKSTONE, GRASS_BLOCK, MOSS_BLOCK,
    DIRT, SPRUCE_PLANKS, OAK_PLANKS, DARK_OAK_PLANKS, CHERRY_PLANKS, BIRCH_PLANKS, MANGROVE_PLANKS,
    SPRUCE_LOG, OAK_LOG, DARK_OAK_LOG, BIRCH_LOG, MANGROVE_LOG, OAK_LEAVES, SPRUCE_LEAVES, CHERRY_LEAVES,
    SAND, SANDSTONE, GLASS, LIGHT_BLUE_STAINED_GLASS, WHITE_CONCRETE, BLACK_CONCRETE, RED_CONCRETE,
    ORANGE_CONCRETE, YELLOW_CONCRETE, GREEN_CONCRETE, BLUE_CONCRETE, CYAN_CONCRETE, GRAY_CONCRETE,
    WHITE_TERRACOTTA, TERRACOTTA, BROWN_TERRACOTTA, RED_TERRACOTTA, BLUE_TERRACOTTA, QUARTZ_BLOCK,
    SMOOTH_QUARTZ, CALCITE, TUFF, PRISMARINE, DARK_PRISMARINE, CUT_COPPER, WEATHERED_COPPER,
    OXIDIZED_COPPER, GOLD_BLOCK, IRON_BLOCK, SEA_LANTERN, GLOWSTONE, SNOW_BLOCK, NETHER_BRICKS,
    MUD_BRICKS, PACKED_ICE, STRIPPED_DARK_OAK_WOOD, STRIPPED_SPRUCE_WOOD, STRIPPED_OAK_WOOD,
)
private val showCodes = showPalette.withIndex().associate { it.value to ('!' + it.index) }

internal fun showSurface(block: Material): Material = when {
    block in showCodes -> block
    block == VOID_AIR || block == CAVE_AIR || block == SHORT_GRASS || block == TALL_GRASS -> AIR
    block == WATER || block.name.endsWith("GLASS_PANE") || block.name.endsWith("STAINED_GLASS") -> LIGHT_BLUE_STAINED_GLASS
    block.name.endsWith("_LEAVES") -> OAK_LEAVES
    block.name.startsWith("DEEPSLATE_") -> DEEPSLATE
    block.name.startsWith("BRICK_") -> BRICKS
    block.name.startsWith("DARK_OAK_") -> DARK_OAK_PLANKS
    block.name.startsWith("OAK_") -> OAK_PLANKS
    block.name.startsWith("SPRUCE_") -> SPRUCE_PLANKS
    block.name.startsWith("BIRCH_") -> BIRCH_PLANKS
    block.name.startsWith("CHERRY_") -> CHERRY_PLANKS
    block.name.startsWith("QUARTZ_") -> QUARTZ_BLOCK
    else -> STONE
}

internal data class ShowTile(val x: Int, val y: Int, val z: Int, val width: Int, val depth: Int, val material: Material)

internal class ShowShell private constructor(
    val width: Int, val height: Int, val depth: Int, val tiles: List<ShowTile>, val encoded: String,
) {
    companion object {
        fun fits(w: Int, h: Int, d: Int) = w in 1..12 && h in 1..10 && d in 1..12 && w * h * d <= 720

        fun decode(raw: String?): ShowShell? {
            val p = raw?.split(',', limit = 4) ?: return null
            if (p.size != 4) return null
            val w = p[0].toIntOrNull() ?: return null
            val h = p[1].toIntOrNull() ?: return null
            val d = p[2].toIntOrNull() ?: return null
            if (!fits(w, h, d) || p[3].length != w * h * d) return null
            val cells = p[3].map { showPalette.getOrNull(it - '!') ?: return null }
            return compact(w, h, d, cells.toMutableList())
        }

        /** Each scan line keeps only its first and last opaque block. The roof is sampled from above. */
        fun capture(w: Int, h: Int, d: Int, cells: List<Material>): ShowShell? {
            if (!fits(w, h, d) || cells.size != w * h * d) return null
            val shell = MutableList(cells.size) { AIR }
            fun scan(start: Int, increment: Int, length: Int) {
                for (j in 0 until length) {
                    val i = start + j * increment
                    val material = showSurface(cells[i])
                    if (material == AIR) continue
                    shell[i] = material
                    break
                }
            }
            for (y in 0 until h) {
                val layer = y * w * d
                for (z in 0 until d) {
                    scan(layer + z * w, 1, w)
                    scan(layer + z * w + w - 1, -1, w)
                }
                for (x in 0 until w) {
                    scan(layer + x, w, d)
                    scan(layer + x + (d - 1) * w, -w, d)
                }
            }
            for (i in 0 until w * d) scan((h - 1) * w * d + i, -w * d, h)
            return compact(w, h, d, shell)
        }

        /** Merge coplanar rectangles within, never across, a liftable layer. */
        private fun compact(w: Int, h: Int, d: Int, shell: MutableList<Material>): ShowShell? {
            val encoded = "$w,$h,$d," + shell.joinToString("") { showCodes.getValue(it).toString() }
            val tiles = mutableListOf<ShowTile>()
            for (i in shell.indices) {
                val material = shell[i]
                if (material == AIR) continue
                val x = i % w
                val z = i / w % d
                var sx = 1
                while (x + sx < w && shell[i + sx] == material) sx++
                var sz = 1
                while (z + sz < d && (0 until sx).all { shell[i + sz * w + it] == material }) sz++
                for (dz in 0 until sz) for (dx in 0 until sx) shell[i + dz * w + dx] = AIR
                tiles += ShowTile(x, i / w / d, z, sx, sz, material)
                if (tiles.size > 104) return null
            }
            return if (tiles.isEmpty()) null else ShowShell(w, h, d, tiles, encoded)
        }

        fun cottage(): ShowShell {
            val cells = List(11 * 7 * 5) { i ->
                val x = i % 11
                val y = i / 55
                val z = i / 11 % 5
                when {
                    y == 0 -> MOSS_BLOCK
                    x == 8 && y >= 4 && z == 2 -> BRICKS
                    y >= 4 && abs(z - 2) <= 6 - y -> OXIDIZED_COPPER
                    y > 3 || x !in 1..9 || z !in 1..3 -> AIR
                    x == 5 && z == 3 && y < 3 -> DARK_OAK_PLANKS
                    (x == 3 || x == 7) && y == 2 -> SEA_LANTERN
                    x in listOf(1, 4, 6, 9) -> STRIPPED_SPRUCE_WOOD
                    else -> SMOOTH_QUARTZ
                }
            }
            return checkNotNull(capture(11, 7, 5, cells))
        }
    }
}

private class ShowSurvey(
    val x: Int, val y: Int, val z: Int, val width: Int, val height: Int, val depth: Int, val owner: UUID, val expires: Long,
) {
    val cells = ArrayList<Material>(width * height * depth)
}

internal class ShowModel : Exhibit() {
    override val hint = "ПКМ палкой · справа слои, слева поворот"
    private var shell = ShowShell.cottage()
    private var turn = 0
    private var cut = 0
    private var growth = 1.0
    private var survey: ShowSurvey? = null

    override fun load(c: ExhibitContext) {
        shell = ShowShell.decode(c.read("model")) ?: shell
        val state = c.read("model_view")?.toIntOrNull()?.takeIf { it in 0..39 } ?: return
        turn = state / 10
        cut = (state % 10).takeIf { it < shell.height } ?: 0
    }

    override fun click(c: ExhibitContext, a: ExhibitClick) {
        if (c.owner != a.player.uniqueId) return
        if (!a.left && a.hand.type == STICK) {
            survey = null
            val owner = c.owner
            c.tell(a.player, "За минуту отметь палкой два угла участка · ПКМ")
            c.selectCorners(a.player) { from, to ->
                val player = Bukkit.getPlayer(owner) ?: return@selectCorners
                val w = abs(from.x - to.x) + 1
                val h = abs(from.y - to.y) + 1
                val d = abs(from.z - to.z) + 1
                if (from.world != c.base.world || to.world != c.base.world || !ShowShell.fits(w, h, d)) {
                    c.tell(player, "Выбери до 12 × 10 × 12 и не более 720 блоков")
                } else {
                    survey = ShowSurvey(minOf(from.x, to.x), minOf(from.y, to.y), minOf(from.z, to.z), w, h, d, owner, c.now + 1200)
                    c.tell(player, "Вернись к столу, чтобы собрать макет")
                }
            }
            return
        }
        adjust(a.x, a.left)
        if (a.x < -.78) {
            c.tell(a.player, "Поворот · правая ручка поднимает крышу")
        } else {
            c.tell(a.player, if (cut == 0) "Крыша закрыта · ПКМ палкой для нового макета" else
                "Открыт слой $cut из ${shell.height} · ЛКМ назад")
        }
        c.write("model_view", (turn * 10 + cut).toString())
        c.sound(Sound.BLOCK_WOODEN_BUTTON_CLICK_ON, .88f + .06f * cut, .46f)
    }

    internal fun adjust(x: Double, left: Boolean) {
        val step = if (left) -1 else 1
        if (x < -.78) turn = Math.floorMod(turn + step, 4)
        else cut = Math.floorMod(cut - step, shell.height)
    }

    override fun leave(id: UUID) {
        if (survey?.owner == id) survey = null
    }

    override fun tick(c: ExhibitContext): Boolean {
        val scan = survey
        if (scan != null) {
            if (c.now > scan.expires) {
                survey = null
                return false
            }
            val owner = c.nearby.firstOrNull { it.uniqueId == scan.owner && it.uniqueId == c.owner } ?: return false
            val world = c.base.world
            val volume = scan.width * scan.height * scan.depth
            repeat(minOf(36, volume - scan.cells.size)) {
                val i = scan.cells.size
                val x = scan.x + i % scan.width
                val y = scan.y + i / scan.width / scan.depth
                val z = scan.z + i / scan.width % scan.depth
                if (!world.isChunkLoaded(x shr 4, z shr 4) || y !in world.minHeight until world.maxHeight) {
                    survey = null
                    c.tell(owner, "Часть участка не загружена · выбери другой")
                    return false
                }
                val b = world.getBlockAt(x, y, z)
                if (!c.canBuild(owner, b) || !c.allows(owner, b)) {
                    survey = null
                    c.tell(owner, "Нужны права на весь выбранный участок")
                    return false
                }
                scan.cells += showSurface(b.type)
            }
            if (scan.cells.size < volume) return false
            survey = null
            val captured = ShowShell.capture(scan.width, scan.height, scan.depth, scan.cells)
            if (captured == null) {
                c.tell(owner, "Выбери участок поменьше с видимой постройкой")
                return false
            }
            shell = captured
            cut = 0
            turn = 0
            growth = .0
            c.write("model", captured.encoded)
            c.write("model_view", null)
            c.sound(Sound.BLOCK_AMETHYST_BLOCK_CHIME, 1.32f, .52f)
            c.tell(owner, "Макет готов · справа слои, слева поворот")
        }
        if (growth >= 1.0) return false
        growth = minOf(1.0, growth + .2)
        return true
    }

    override fun draw(f: ExhibitFrame) = with(f) {
        box("bench", DARK_OAK_PLANKS, 0, 1.094, 0, 2.946, .17, 1.18)
        box("plinth", STRIPPED_SPRUCE_WOOD, 0, 1.205, 0, 2.342, .075, 1.145)
        box("edge", GOLD_BLOCK, 0, 1.102, .597, 2.831, .029, .028)
        for (s in listOf(-1, 1)) {
            val x = s * 1.235
            box("leg$s", SPRUCE_LOG, x, .518, 0, .224, 1.033, .816)
            box("boot$s", CUT_COPPER, x, .12, 0, .289, .24, .877)
            box("post$s", DARK_OAK_PLANKS, x, 1.29, .263, .242, .24, .299)
            val a = if (s == 1) -cut * PI / 3 else turn * PI / 2
            box("wheel$s", if (s == 1) CUT_COPPER else OXIDIZED_COPPER, x, 1.352, .434,
                .306, .306, .09, a, ticks = 7)
            box("knob$s", GOLD_BLOCK, x + .113 * cos(a), 1.352 + .113 * sin(a), .541,
                .084, .084, .154, a, ticks = 7)
        }
        val angle = turn * PI / 2
        val w = if (turn % 2 == 0) shell.width else shell.depth
        val d = if (turn % 2 == 0) shell.depth else shell.width
        val scale = minOf(2.121 / w, 1.084 / d, 1.242 / shell.height, .32)
        val lift = if (cut == 0) 0.0 else .431
        for ((i, tile) in shell.tiles.withIndex()) {
            val x = (tile.x + tile.width / 2.0 - shell.width / 2.0) * scale
            val z = (tile.z + tile.depth / 2.0 - shell.depth / 2.0) * scale
            val y = 1.24 + (tile.y + .5) * scale * growth + if (tile.y >= cut) lift else .0
            box("tile$i", tile.material, x * cos(angle) + z * sin(angle), y, z * cos(angle) - x * sin(angle),
                tile.width * scale, scale * growth, tile.depth * scale, yaw = angle,
                lit = tile.material == SEA_LANTERN || tile.material == GLOWSTONE, ticks = if (growth < 1.0) 4 else 7)
        }
    }
}
