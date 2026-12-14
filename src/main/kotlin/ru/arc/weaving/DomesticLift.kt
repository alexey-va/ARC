package ru.arc.weaving

import org.bukkit.Material.*
import org.bukkit.Sound
import org.bukkit.block.Barrel
import org.bukkit.block.Block
import org.bukkit.inventory.Inventory
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

internal fun domesticExhibit(n: Int): Exhibit = when (n) {
    14 -> DomesticLift()
    15 -> DomesticTrophy()
    16 -> DomesticMirror()
    21 -> DomesticBooth()
    else -> error("Unknown home exhibit $n")
}

private fun Inventory.tray() = getItem(0)?.takeUnless { it.isEmpty }

/**
 * Both barrels are live in the same loaded chunk. Paper runs this transaction on the
 * main thread without a yield, scheduled delivery or a second persistent copy.
 * Only slot zero is a tray. The remaining 26 slots are always private storage.
 */
internal fun moveDomesticTray(from: Inventory, to: Inventory): Boolean {
    if (from === to || from.viewers.isNotEmpty() || to.viewers.isNotEmpty() || to.tray() != null) return false
    val stack = from.tray()?.clone() ?: return false
    if (stack.amount > minOf(to.maxStackSize, stack.maxStackSize)) return false
    try {
        from.setItem(0, null)
        if (from.tray() != null) return false
        to.setItem(0, stack.clone())
        if (to.tray() == stack) return true
    } catch (_: RuntimeException) {
        // A provider can fail even after applying a write. Inspect both slots before rollback.
    }
    if (to.tray() != null) to.setItem(0, null)
    check(to.tray() == null) { "Lift destination rejected rollback" }
    if (from.tray() == null) from.setItem(0, stack)
    check(from.tray() == stack) { "Lift source rejected rollback" }
    return false
}

internal class DomesticLift : Exhibit() {
    override val hint = "Поднос в первой ячейке · ПКМ вверх, ЛКМ вниз"
    private var loaded = false
    private var travel = 0
    private var started = 0L
    private var age = 0

    override fun load(c: ExhibitContext) {
        loaded = c.barrel.inventory.tray() != null
    }

    override fun inventory(c: ExhibitContext) {
        val wasLoaded = loaded
        load(c)
        if (!wasLoaded && loaded) {
            travel = 2
            started = c.now
            age = 0
        } else if (!loaded) travel = 0
    }

    private fun loaded(base: Block, site: CabinetSite): Boolean {
        val world = base.world
        for (i in -site.design.radius..site.design.radius) {
            val x = base.x + i * site.facing.modZ
            val z = base.z - i * site.facing.modX
            if (!world.isChunkLoaded(x shr 4, z shr 4)) return false
        }
        return true
    }

    private fun destination(c: ExhibitContext, up: Boolean): Barrel? {
        val base = c.base
        val world = base.world
        val range = if (up) base.y + 1 until world.maxHeight else base.y - 1 downTo world.minHeight
        for (y in range) {
            val other = world.getBlockAt(base.x, y, base.z).cabinetBarrel() ?: continue
            val site = CabinetSite.read(other) ?: continue
            if (site.design != c.site.design) continue
            if (site.owner != c.owner || !loaded(other.block, site)) return null
            return other
        }
        return null
    }

    override fun click(c: ExhibitContext, a: ExhibitClick) {
        val player = a.player
        if (player.uniqueId != c.owner || !loaded(c.base, c.site) || !c.allows(player, c.base)) return
        val source = c.base.cabinetBarrel() ?: return
        if (CabinetSite.read(source) != c.site || source.lootTable != null) return
        if (source.inventory.tray() == null) return c.tell(player, "Shift + ПКМ · Положи груз в первую ячейку")
        val target = destination(c, !a.left)
            ?: return c.tell(player, "Поставь второй подъёмник прямо " + if (a.left) "под этим" else "над этим")
        if (!c.allows(player, target.block) || target.lootTable != null) {
            return c.tell(player, "Нет доступа к другой кабине")
        }
        if (target.inventory.tray() != null) return c.tell(player, "Сначала освободи поднос на другом этаже")
        if (!moveDomesticTray(source.inventory, target.inventory)) {
            return c.tell(player, "Закрой оба ящика и проверь груз")
        }

        loaded = false
        travel = if (a.left) -1 else 1
        started = c.now
        age = 0
        c.refresh(target.block)
        c.sound(Sound.BLOCK_CHAIN_PLACE, .78f)
        target.world.playSound(target.location.add(.5, 2.0, .5), Sound.BLOCK_BELL_USE, .65f, 1.65f)
        c.tell(player, if (a.left) "Поднос доставлен вниз" else "Поднос доставлен наверх")
    }

    override fun tick(c: ExhibitContext): Boolean {
        if (travel == 0) return false
        age = (c.now - started).coerceIn(0, 24).toInt()
        if (age >= 24) travel = 0
        return true
    }

    override fun draw(f: ExhibitFrame) {
        val phase = age * PI / 24
        val lift = when (travel) {
            -1, 1 -> .34 * travel * sin(phase)
            2 -> -.31 * (.5 + .5 * cos(phase))
            else -> 0.0
        }
        val cover = loaded || travel in -1..1 && travel != 0 && age < 12
        val pull = if (travel == 0) 0.0 else .19 * sin(phase)
        with(f) {
            box("sill", DARK_OAK_PLANKS, 0, 1.04, 0, 2.72, .12, 1.08)
            box("sill-inlay", CUT_COPPER, 0, 1.115, 0, 2.56, .046, .94)
            box("recess", DARK_PRISMARINE, -.12, 1.94, -.43, 1.79, 1.63, .14)
            box("lining", WARPED_PLANKS, -.12, 1.94, -.34, 1.54, 1.51, .05)
            for (s in listOf(-1, 1)) {
                val post = -.12 + .89 * s
                box("foot-$s", DARK_OAK_PLANKS, post, .095, 0, .39, .19, .89)
                box("foot-cap-$s", CUT_COPPER, post, .224, 0, .32, .068, .8)
                box("leg-$s", STRIPPED_SPRUCE_LOG, post, .615, 0, .235, .73, .68)
                beam("knee-$s", SPRUCE_PLANKS, post, .65, .21, post + s * .29, .97, .21, .135)
                box("upright-$s", STRIPPED_DARK_OAK_LOG, post, 1.91, -.045, .18, 1.62, .83)
                box("flute-$s", STRIPPED_SPRUCE_LOG, post, 1.91, .39, .11, 1.43, .06)
                for (y in listOf(1.235, 2.61)) box("brace-$s-$y", CUT_COPPER, post, y, -.01, .235, .115, .91)
                box("guide-$s", RAW_GOLD_BLOCK, -.12 + s * .706, 1.91, -.21, .045, 1.48, .055)
            }
            box("cornice", DARK_OAK_PLANKS, 0, 2.744, 0, 2.68, .148, 1.02)
            box("cornice-lip", CUT_COPPER, 0, 2.837, 0, 2.79, .054, 1.1)
            box("cap", SPRUCE_PLANKS, 0, 2.907, 0, 2.59, .09, .96)

            // Ropes pay out with the carriage. The brass counterweight travels the other way.
            val floor = 1.58 + lift
            val roof = floor + .64
            for (s in listOf(-1, 1)) {
                val x = -.12 + s * .58
                box("rope-$s", STRIPPED_OAK_LOG, x, (roof + 2.7) / 2, -.04, .044, 2.7 - roof, .045, ticks = 4)
                box("cage-$s", EXPOSED_COPPER, x, floor + .32, -.035, .06, .62, .51, ticks = 4)
                box("handle-$s", GOLD_BLOCK, x, floor + .13, .293, .066, .18, .066, ticks = 4)
            }
            box("cage-top", CUT_COPPER, -.12, roof, -.015, 1.37, .08, .73, ticks = 4)
            box("car", STRIPPED_OAK_LOG, -.12, floor, 0, 1.385, .11, .83, ticks = 4)
            box("car-lip", GOLD_BLOCK, -.12, floor + .046, .423, 1.35, .038, .034, ticks = 4)
            box("linen", WHITE_WOOL, -.12, floor + .079, .032, 1.10, .044, .655, ticks = 4)
            if (cover) {
                box("tray", IRON_BLOCK, -.12, floor + .124, .071, .965, .051, .558, ticks = 4)
                box("dome", IRON_BLOCK, -.12, floor + .226, .07, .784, .16, .465, ticks = 4)
                box("dome-top", SMOOTH_QUARTZ, -.12, floor + .357, .075, .58, .105, .365, ticks = 4)
                box("dome-crown", IRON_BLOCK, -.12, floor + .434, .07, .35, .055, .23, ticks = 4)
                box("knob", GOLD_BLOCK, -.12, floor + .503, .07, .1, .085, .1, ticks = 4)
            }

            val tug = 1.665 - pull
            box("pulley", STRIPPED_DARK_OAK_LOG, 1.135, 2.59, .16, .31, .31, .21, roll = PI / 4 + lift * 2, ticks = 4)
            box("pulley-pin", GOLD_BLOCK, 1.135, 2.59, .295, .134, .134, .065, roll = lift * 2, ticks = 4)
            box("cord", STRIPPED_OAK_LOG, 1.22, (tug + 2.58) / 2, .175, .046, 2.58 - tug, .045, ticks = 4)
            box("cord-end", RED_WOOL, 1.22, tug, .175, .105, .22, .105, ticks = 4)
            box("cord-grip", GOLD_BLOCK, 1.22, tug - .115, .175, .225, .071, .13, ticks = 4)
            box("bell-anchor", STRIPPED_DARK_OAK_LOG, -1.244, 2.54, .12, .05, .27, .05)
            val lean = if (travel == 0) 0.0 else sin(phase * 3) * .19
            box("bell", RAW_GOLD_BLOCK, -1.244 + .09 * lean, 2.345, .12, .213, .19, .216, roll = lean, ticks = 4)
            box("bell-lip", GOLD_BLOCK, -1.244 + .18 * lean, 2.232, .12, .316, .063, .302, roll = lean, ticks = 4)
            box("clapper", CUT_COPPER, -1.244 + .27 * lean, 2.16, .12, .075, .092, .074, ticks = 4)
        }
    }
}
