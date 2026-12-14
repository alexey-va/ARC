package ru.arc.weaving

import org.bukkit.Material.*
import org.bukkit.Sound
import org.bukkit.inventory.ItemStack
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt

/** The plate number is also its real barrel slot. Rotating the tray never permutes inventory. */
internal object SalonCarousel {
    const val SIZE = 6
    fun x(index: Int, turn: Double) = 1.497 * cos((index + turn + .316) * PI / 3)
    fun z(index: Int, turn: Double) = .378 * sin((index + turn + .316) * PI / 3)

    fun plate(x: Double, z: Double, turn: Double): Int? {
        var best = 1.0
        var selected: Int? = null
        for (i in 0 until SIZE) {
            val dx = (x - x(i, turn)) / .552
            val dz = (z - z(i, turn)) / .413
            val distance = dx * dx + dz * dz
            if (distance < best) {
                best = distance
                selected = i
            }
        }
        return selected
    }

    fun portionSize(amount: Int) = .173 + sqrt(amount / (amount + 7.0)) * .357
}

internal class SalonBanquet : Exhibit() {
    override val publicUse = true
    override val tableY = 1.319
    override val hint = "ПКМ положить или взять еду · ЛКМ повернуть стол"
    private val plates = arrayOfNulls<ItemStack>(SalonCarousel.SIZE)
    private var position = 0
    private var turn = 0.0
    private var spinningAt: Long? = null

    override fun load(c: ExhibitContext) = inventory(c)

    override fun inventory(c: ExhibitContext) {
        val storage = c.barrel.inventory
        for (i in plates.indices) {
            val stack = storage.householdStack(i)
            val permit = c.read("dish$i")
            val served = sharedSnack(stack, permit)
            if (permit != null && !served) c.write("dish$i", null)
            plates[i] = if (served) stack?.clone() else null
        }
    }

    override fun click(c: ExhibitContext, a: ExhibitClick) {
        if (spinningAt != null) return c.tell(a.player, "Подожди, пока стол остановится")
        if (a.left) {
            spinningAt = c.now
            turn = position + .085
            c.sound(Sound.BLOCK_WOODEN_TRAPDOOR_OPEN, 1.36f, .32f)
            return c.tell(a.player, "ПКМ пустой рукой · Взять одну порцию")
        }
        val owner = c.owner == a.player.uniqueId
        val i = SalonCarousel.plate(a.x, a.z, turn)
            ?: return c.tell(a.player, if (owner) hint else "Наведи на тарелку · ПКМ взять, ЛКМ крутить")
        if (!owner && !a.empty) return c.tell(a.player, "Бери угощение пустой рукой")
        val storage = c.householdDrawer(a, public = true) ?: return
        val key = "dish$i"
        val current = storage.householdStack(i)
        if (a.empty) {
            // Access is opt-in. A matching item in a private drawer alone never opens the plate.
            if (plates[i] == null || !sharedSnack(current, c.read(key)) || current != plates[i]) {
                return c.tell(a.player, if (owner) "ПКМ по тарелке со стопкой обычной еды" else "Эта тарелка пуста")
            }
        } else {
            if (!plainSnack(a.hand)) return c.tell(a.player, "Нужна обычная еда без меток")
            if (current != null) return c.tell(a.player, "Освободи место ${i + 1} в ящике · Shift + ПКМ")
        }
        val count = if (a.empty) 1 else a.hand.amount
        if (!a.moveHousehold(storage, i, count)) return c.tell(a.player, "Освободи руку и проверь блюдо")
        val remaining = storage.householdStack(i)
        c.write(key, remaining?.let { "${it.type.name}.${it.amount}" })
        plates[i] = remaining?.clone()
        c.sound(if (a.empty) Sound.ITEM_BUNDLE_REMOVE_ONE else Sound.BLOCK_DECORATED_POT_INSERT, 1.2f, .42f)
        c.tell(a.player, if (a.empty) "Порция в руке · Осталось ${remaining?.amount ?: 0}" else
            "Для гостей ${count} шт. · ЛКМ передвинуть блюда")
    }

    override fun tick(c: ExhibitContext): Boolean {
        val start = spinningAt ?: return false
        val t = ((c.now - start + 3) / 16.0).coerceIn(0.0, 1.0)
        turn = position + t * t * (3 - 2 * t)
        if (c.now - start >= 18) {
            position = (position + 1) % SalonCarousel.SIZE
            turn = position.toDouble()
            spinningAt = null
            c.sound(Sound.BLOCK_WOODEN_BUTTON_CLICK_OFF, 1.3f, .27f)
        }
        return true
    }

    override fun draw(f: ExhibitFrame) = with(f) {
        box("apron", STRIPPED_DARK_OAK_WOOD, 0, .867, 0, 4.525, .225, 1.03)
        box("edge", GOLD_BLOCK, 0, .954, 0, 4.754, .038, 1.146)
        box("table", STRIPPED_MANGROVE_WOOD, 0, 1.04, 0, 4.854, .137, 1.235)
        box("cloth", RED_WOOL, 0, 1.118, 0, 4.87, .028, 1.053)
        for (s in listOf(-1, 1)) {
            for (p in listOf(-1, 1)) {
                val x = s * 2.119
                val z = p * .405
                box("foot$s-$p", DARK_OAK_PLANKS, x, .081, z, .252, .162, .225)
                box("leg$s-$p", STRIPPED_SPRUCE_WOOD, x, .423, z, .163, .572, .17)
                box("ring$s-$p", GOLD_BLOCK, x, .21, z, .187, .063, .193)
                box("knee$s-$p", STRIPPED_DARK_OAK_WOOD, x, .713, z, .229, .178, .241)
                beam("brace$s-$p", DARK_OAK_PLANKS, s * 1.591, .81, z, s * 2.076, .436, z, .117)
            }
            box("drop$s", RED_WOOL, s * 2.437, .846, 0, .058, .55, 1.05)
            box("braid$s", GOLD_BLOCK, s * 2.437, .584, 0, .072, .043, 1.064)
            box("damask$s", GOLD_BLOCK, 0, 1.132, s * .499, 4.816, .015, .032)
            val x = s * 2.115
            box("candelabrum$s", GOLD_BLOCK, x, 1.186, .006, .385, .097, .365)
            box("stem$s", WAXED_EXPOSED_COPPER, x, 1.49, .006, .096, .555, .097)
            box("boss$s", GOLD_BLOCK, x, 1.475, .006, .166, .166, .174, roll = PI / 4)
            for (i in -1..1) {
                val wick = x + i * .25
                val y = if (i == 0) 1.79 else 1.635
                if (i != 0) beam("arm$s-$i", GOLD_BLOCK, x, 1.457, .006, wick, y, .006, .06)
                box("bobeche$s-$i", GOLD_BLOCK, wick, y, .006, .17, .059, .17)
                box("wax$s-$i", BONE_BLOCK, wick, y + .17, .006, .083, .286, .086)
                box("fire$s-$i", OCHRE_FROGLIGHT, wick, y + .375, .006, .061, .139, .069, roll = i * .147, lit = true)
            }
        }
        box("platter", STRIPPED_DARK_OAK_WOOD, 0, 1.159, 0, 3.335, .055, .96)
        box("platter-gold", GOLD_BLOCK, 0, 1.189, 0, 3.417, .018, .984)
        box("platter-inlay", DARK_OAK_PLANKS, 0, 1.201, 0, 3.359, .023, .944)
        box("pivot", GOLD_BLOCK, 0, 1.247, 0, .207, .083, .207, yaw = turn * PI / 3, ticks = 4)
        box("finial", WAXED_OXIDIZED_COPPER, 0, 1.332, 0, .107, .107, .146, roll = PI / 4, yaw = turn * PI / 3, ticks = 4)
        for (i in plates.indices) {
            val x = SalonCarousel.x(i, turn)
            val z = SalonCarousel.z(i, turn)
            val trim = when (i % 3) { 0 -> WAXED_OXIDIZED_COPPER; 1 -> BLUE_TERRACOTTA; else -> RED_TERRACOTTA }
            box("salver$i", GOLD_BLOCK, x, 1.223, z, .458, .025, .302, ticks = 4)
            box("border$i", trim, x, 1.239, z, .421, .024, .274, ticks = 4)
            box("plate$i", SMOOTH_QUARTZ, x, 1.257, z, .357, .019, .236, ticks = 4)
            val stack = plates[i]
            if (stack == null) {
                box("cover$i", IRON_BLOCK, x, 1.304, z, .296, .081, .198, ticks = 4)
                box("dome$i", SMOOTH_QUARTZ, x, 1.357, z, .207, .046, .146, ticks = 4)
                box("knob$i", GOLD_BLOCK, x, 1.405, z, .067, .055, .064, ticks = 4)
            } else {
                val size = SalonCarousel.portionSize(stack.amount)
                item("dish$i", stack.asQuantity(1), x, 1.263 + size * .437, z, size, ticks = 4)
            }
        }
    }
}
