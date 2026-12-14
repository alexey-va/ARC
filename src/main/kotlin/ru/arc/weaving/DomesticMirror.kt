package ru.arc.weaving

import org.bukkit.Material.*
import org.bukkit.Sound
import org.bukkit.entity.Player
import org.bukkit.inventory.ItemStack
import java.util.UUID
import kotlin.math.PI
import kotlin.math.atan2
import kotlin.math.round

internal data class DomesticReflection(
    val yaw: Double = 0.0, val pitch: Double = 0.0, val crouched: Boolean = false, val x: Double = 0.0,
)

internal fun domesticReflection(dx: Double, dz: Double, pitch: Float, sneak: Boolean, x: Double): DomesticReflection {
    fun snap(value: Double) = round(value * 64) / 64
    return DomesticReflection(snap(atan2(dx, -dz)), snap(Math.toRadians(pitch.toDouble()).coerceIn(-.53, .53)),
        sneak, snap((x * .16).coerceIn(-.167, .167)))
}

internal class DomesticMirror : Exhibit() {
    override val publicUse = true
    override val hint = "ПКМ · Примерить. Броня на стойке · Первые 4 ячейки ящика"
    private var wearer: UUID? = null
    private var head: ItemStack? = null
    private var look = DomesticReflection()
    private var suit = DomesticSuit()
    private var dirty = false
    override val redrawAfterLeave get() = dirty
    override fun rest() { wearer?.let(::leave) }

    override fun load(c: ExhibitContext) = inventory(c)

    override fun inventory(c: ExhibitContext) {
        val storage = c.barrel.inventory
        suit = DomesticSuit.from((0..3).mapNotNull { storage.getItem(it)?.type })
    }

    private fun update(c: ExhibitContext, player: Player): Boolean {
        val loc = player.location
        val point = c.local(loc)
        val d = c.local(loc.clone().add(loc.direction)).subtract(point)
        val next = domesticReflection(d.x, d.z, loc.pitch, player.isSneaking, point.x)
        if (next == look) return false
        look = next
        return true
    }

    override fun click(c: ExhibitContext, a: ExhibitClick) {
        val player = a.player
        if (wearer == player.uniqueId) {
            leave(player.uniqueId)
            c.tell(player, "Примерка закончена")
            return
        }
        if (player !in c.nearby || !c.inFront(player)) return c.tell(player, "Встань перед зеркалом и нажми ПКМ")
        if (wearer != null && c.nearby.any { it.uniqueId == wearer && c.inFront(it) }) {
            return c.tell(player, "Сейчас здесь примеряют доспехи")
        }
        val profile = DomesticSkin.from(player)
        head = profile.head()
        wearer = player.uniqueId
        update(c, player)
        c.sound(Sound.BLOCK_AMETHYST_BLOCK_CHIME, 1.65f, .43f)
        if (suit.code == "----" && player.uniqueId == c.owner) {
            c.tell(player, "Shift + ПКМ · Положи броню в первые 4 ячейки")
        } else c.tell(player, "Повернись или присядь · ПКМ закончить")
    }

    override fun tick(c: ExhibitContext): Boolean {
        val id = wearer
        if (id != null) {
            val p = c.nearby.firstOrNull { it.uniqueId == id && c.inFront(it) }
            if (p == null) leave(id) else if (update(c, p)) return true
        }
        return dirty.also { dirty = false }
    }

    override fun leave(id: UUID) {
        if (wearer != id) return
        wearer = null
        head = null
        look = DomesticReflection()
        dirty = true
    }

    override fun draw(f: ExhibitFrame) = with(f) {
        val cx = -.32
        box("mirror-table", DARK_OAK_PLANKS, 0, 1.04, 0, 2.92, .125, 1.108)
        box("mirror-lace", GOLD_BLOCK, 0, 1.129, 0, 2.804, .057, 1.031)
        box("mirror-felt", WARPED_PLANKS, 0, 1.181, 0, 2.72, .056, .974)
        for (s in listOf(-1, 1)) {
            val sx = s * 1.151
            box("mirror-foot-$s", DARK_OAK_PLANKS, sx, .081, 0, .35, .162, 1.012)
            box("mirror-foot-band-$s", GOLD_BLOCK, sx, .193, 0, .279, .062, .797)
            box("mirror-leg-$s", STRIPPED_DARK_OAK_WOOD, sx, .604, 0, .183, .784, .65)
            beam("mirror-strut-$s", SPRUCE_PLANKS, sx, .402, .1, s * .727, .943, .1, .152)
        }
        box("mirror-plate", LIGHT_BLUE_TERRACOTTA, cx, 2.347, -.593, 1.938, 2.377, .096)
        box("mirror-silver", LIGHT_BLUE_CONCRETE, cx, 2.377, -.534, 1.673, 2.217, .044)
        for (s in listOf(-1, 1)) {
            val sx = cx + s * .939
            box("mirror-stile-$s", STRIPPED_DARK_OAK_WOOD, sx, 2.345, -.27, .165, 2.293, .659)
            box("mirror-mould-$s", CUT_COPPER, sx, 2.353, .075, .101, 2.12, .051)
            box("mirror-gilt-$s", GOLD_BLOCK, cx + s * .825, 2.372, -.35, .052, 2.238, .203)
            for (i in 0..1) {
                val y = 1.312 + i * 2.076
                box("capital-$s-$i", STRIPPED_SPRUCE_WOOD, sx, y, -.21, .235, .167, .758)
                box("rosette-$s-$i", GOLD_BLOCK, sx, y, .199, .112, .112, .077, roll = PI / 4)
            }
            beam("arch-$s", DARK_OAK_WOOD, sx, 3.415, -.257, cx + s * .489, 3.795, -.257, .158)
            beam("arch-line-$s", GOLD_BLOCK, sx, 3.415, -.143, cx + s * .481, 3.795, -.143, .054)
            box("glint-$s", PACKED_ICE, cx + .624 * s, 2.368 - s * .587, -.494, .052, .677, .028, roll = -.41)
            box("thin-$s", LIGHT_BLUE_WOOL, cx + .512 * s, 2.367 - s * .606, -.489, .034, .484, .031, roll = -.41)
        }
        box("arch-back", LIGHT_BLUE_TERRACOTTA, cx, 3.541, -.588, 1.269, .423, .091)
        box("mirror-bead", DARK_OAK_PLANKS, cx, 3.459, -.217, 1.825, .116, .567)
        box("mirror-crest", STRIPPED_DARK_OAK_WOOD, cx, 3.788, -.276, 1.13, .157, .386)
        box("mirror-shell", GOLD_BLOCK, cx, 3.763, -.042, .295, .295, .151, roll = PI / 4)
        box("mirror-jewel", DIAMOND_BLOCK, cx, 3.763, .043, .179, .179, .049, roll = PI / 4, lit = true)
        box("mirror-stand", DARK_PRISMARINE, cx, 1.245, .006, 1.534, .076, .934)
        domesticFigure("reflection", cx + look.x, 1.283, .077, 1.984, head, suit, CYAN_WOOL,
            yaw = look.yaw, pitch = look.pitch, sneaking = look.crouched)

        // The small side valet echoes the four real pieces, with no private item metadata.
        val rx = 1.023
        box("valet-base", STRIPPED_SPRUCE_WOOD, rx, 1.286, -.021, .746, .161, .733)
        box("valet-rod", STRIPPED_DARK_OAK_WOOD, rx, 2.136, -.155, .112, 1.604, .115)
        box("valet-finial", GOLD_BLOCK, rx, 2.991, -.15, .137, .137, .137, roll = PI / 4)
        for (i in 0..3) {
            val y = 1.414 + i * .396
            box("hanger-$i", CUT_COPPER, rx, y, -.017, .685, .048, .484)
            box("hanger-trim-$i", GOLD_BLOCK, rx, y, .238, .508, .029, .028)
        }
        suit.helm?.let {
            box("hood", it, rx, 2.806, .043, .365, .315, .343)
            box("visor", POLISHED_BLACKSTONE, rx, 2.799, .22, .237, .115, .024)
        }
        suit.coat?.let {
            box("cuirass", it, rx, 2.385, .044, .344, .315, .252)
            for (s in listOf(-1, 1)) box("epaulette-$s", it, rx + s * .206, 2.48, .046, .114, .151, .299)
        }
        for (s in listOf(-1, 1)) {
            suit.legs?.let { box("greave-$s", it, rx + s * .086, 1.982, .047, .152, .287, .235) }
            suit.boots?.let { box("shoe-$s", it, rx + s * .111, 1.558, .047, .198, .224, .315) }
        }
        Unit
    }
}
