package ru.arc.weaving

import org.bukkit.Material.*
import org.bukkit.Sound
import org.bukkit.inventory.ItemStack
import kotlin.math.PI
import kotlin.math.sin

/** Only an owner who has turned both seals can exhibit the item in the first slot. */
internal class GothicStasis : Exhibit() {
    override val metal = true
    override val hint = "Shift + ПКМ · трофей в первую ячейку, затем ПКМ по двум печатям"
    private var trophy: ItemStack? = null
    private var seals = 0
    private var started: Long? = null
    private var age = 0

    override fun inventory(c: ExhibitContext) = reset()

    private fun reset() {
        seals = 0
        trophy = null
        started = null
        age = 0
    }

    override fun click(c: ExhibitContext, a: ExhibitClick) {
        if (a.player.uniqueId != c.owner) return
        if (a.left && started != null) {
            if (age < 52) return c.tell(a.player, "Дождись подъёма трофея")
            if (age < 154) started = c.now - 154
            return
        }
        if (a.left) {
            reset()
            return c.tell(a.player, "Печати закрыты · ПКМ повернёт печать")
        }
        if (started != null) return c.tell(a.player, "ЛКМ опустит трофей и закроет створки")
        val item = c.barrel.inventory.getItem(0)
        if (item == null || item.isEmpty) {
            reset()
            return c.tell(a.player, "Shift + ПКМ · положи трофей в первую ячейку")
        }
        val index = if (a.x < 0) 1 else 2
        if (seals and index == 0) c.sound(Sound.BLOCK_IRON_TRAPDOOR_OPEN, .62f)
        seals = seals or index
        if (seals != 3) {
            return c.tell(a.player, if (seals == 1) "ПКМ по правой печати" else "ПКМ по левой печати")
        }
        trophy = displayCopy(item)
        started = c.now
        c.tell(a.player, "Обе печати открыты · ЛКМ закроет саркофаг")
    }

    override fun tick(c: ExhibitContext): Boolean {
        val start = started ?: return false
        val before = age
        age = (c.now - start).coerceIn(0, 204).toInt()
        if (before < 30 && age in 30..176) c.sound(Sound.BLOCK_BEACON_ACTIVATE, 1.55f)
        if (age >= 204) {
            reset()
            c.sound(Sound.BLOCK_IRON_TRAPDOOR_CLOSE, .58f)
        }
        return true
    }

    override fun draw(f: ExhibitFrame) = drawStage(f, seals, age, trophy)

    internal fun drawStage(f: ExhibitFrame, locks: Int, t: Int, prize: ItemStack? = null) {
        val slide = gothicEase((t - 5) / 25.0) * gothicEase((201 - t) / 24.0)
        val lift = gothicEase((t - 28) / 25.0) * gothicEase((177 - t) / 23.0)
        f.box("foot", NETHERITE_BLOCK, 0, 1.079, 0, 2.67, .168, 1.058)
        f.box("bed", POLISHED_DEEPSLATE, 0, 1.206, -.044, 2.341, .156, .87)
        f.box("lining", BLUE_TERRACOTTA, 0, 2.241, -.343, 1.84, 2.059, .201)
        f.box("well", BLACK_CONCRETE, 0, 2.23, -.227, 1.481, 1.956, .058)
        f.box("lintel", NETHERITE_BLOCK, 0, 3.269, -.052, 2.165, .209, .89)
        f.box("ridge", GILDED_BLACKSTONE, 0, 3.47, -.069, 1.45, .246, .637)
        f.box("crest", GOLD_BLOCK, 0, 3.595, .263, .424, .424, .098, roll = PI / 4)
        f.box("crest-gem", DIAMOND_BLOCK, 0, 3.595, .323, .268, .268, .065, roll = PI / 4, lit = true)
        f.box("altar", POLISHED_BLACKSTONE, 0, 1.346, .033, 1.257, .131, .616)
        f.box("emitter", SEA_LANTERN, 0, 1.422, .033, 1.002, .047, .494, lit = slide > .12)
        for (s in listOf(-1, 1)) {
            f.box("pier$s", POLISHED_BLACKSTONE_BRICKS, s * .948, 2.275, -.153, .39, 2.047, .483)
            f.box("rune$s", OXIDIZED_COPPER, s * .948, 2.302, .11, .13, 1.73, .087)
            f.box("support$s", CHISELED_DEEPSLATE, s * 1.013, .529, -.064, .344, 1.045, .677)
            f.box("base$s", NETHERITE_BLOCK, s * 1.013, .098, -.056, .467, .196, .784)
            f.beam("brace$s", GOLD_BLOCK, s * .798, 3.388, .268, s * .208, 3.57, .268, .063)
            f.box("crystal$s", LIGHT_BLUE_STAINED_GLASS, s * .582, 2.335, -.13, .067, 1.808, .097, lit = true)
            val x = s * (.367 + .708 * slide)
            val open = locks and (if (s < 0) 1 else 2) != 0
            f.box("leaf$s", NETHERITE_BLOCK, x, 2.285, .301, .729, 1.728, .163, ticks = 4)
            f.box("inset$s", CHISELED_DEEPSLATE, x, 2.285, .399, .576, 1.589, .076, ticks = 4)
            f.box("flange$s", GOLD_BLOCK, x - .283 * s, 2.285, .445, .038, 1.691, .046, ticks = 4)
            for (p in listOf(-1, 1)) {
                f.box("band$s-$p", POLISHED_BLACKSTONE, x, 2.285 + p * .573, .442, .634, .159, .065, ticks = 4)
                f.box("stud$s-$p", GOLD_BLOCK, x, 2.285 + p * .573, .49, .086, .086, .052, roll = PI / 4, ticks = 4)
            }
            f.box("seal$s", GOLD_BLOCK, x, 2.285, .489, .419, .419, .081, roll = if (open) 0 else PI / 4, ticks = 5)
            f.box("wax$s", if (open) DIAMOND_BLOCK else REDSTONE_BLOCK, x, 2.285, .537,
                .318, .318, .073, roll = if (open) 0 else PI / 4, lit = open, ticks = 5)
            f.box("latch$s", NETHERITE_BLOCK, x, 2.285, .591, .064, .287, .079,
                roll = if (open) s * PI / 2 else 0, ticks = 5)
        }
        if (slide > .02) {
            val h = .06 + 1.697 * slide
            f.box("beam", LIGHT_BLUE_STAINED_GLASS, 0, 1.447 + h / 2, -.068, .91, h, .217, lit = true, ticks = 4)
            for (s in listOf(-1, 1)) {
                f.box("ray$s", SEA_LANTERN, .494 * s, 1.45 + h / 2, -.104, .03, h, .04, lit = true, ticks = 4)
            }
        }
        if (prize != null && lift > 0) {
            f.item("trophy", prize, 0, 1.62 + .681 * lift + .047 * sin(t * .119) * lift, .185,
                .303 + .386 * lift, yaw = .41 * sin(t * .072), lit = true, ticks = 4)
        }
    }
}
