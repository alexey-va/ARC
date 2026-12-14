package ru.arc.weaving

import org.bukkit.Material
import org.bukkit.Material.*
import org.bukkit.Sound
import java.util.UUID
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.roundToInt
import kotlin.math.sin

internal enum class SalonChime(val title: String) {
    MANUAL("вручную"), SUNRISE("на рассвете"), VISIT("при встрече гостей")
}

/** Admit the leading edge, not every nearby-viewer tick. A sleeping display never owes a midday dawn. */
internal class SalonBellTrigger {
    private var day: Long? = null
    private var guests = emptySet<UUID>()
    private var nextVisit = 0L

    fun sunrise(time: Long): Boolean {
        val today = Math.floorDiv(time, 24000L)
        val before = day
        day = today
        return before != null && today > before && Math.floorMod(time, 24000L) < 120
    }

    fun visit(now: Long, present: Set<UUID>): Boolean {
        val arrived = present.any { it !in guests }
        guests = present
        if (!arrived || now < nextVisit) return false
        nextVisit = now + 160
        return true
    }

    fun clearGuests() { guests = emptySet() }

    fun leave(id: UUID) {
        if (id in guests) guests = guests - id
    }
}

internal class SalonBelfry : SalonPerformance(125) {
    override val metal = true
    override val faceZ = .07
    override val hint = "ПКМ по цепи · Внизу слева режим, справа запись"
    private val tones = intArrayOf(3, 6, 8, 10, 13)
    private val struck = LongArray(5) { -100 }
    private var mode = SalonChime.MANUAL
    private val trigger = SalonBellTrigger()
    private var nextScan = 0L

    override fun load(c: ExhibitContext) {
        super.load(c)
        val chime = c.read("chime")
        mode = SalonChime.entries.firstOrNull { it.name == chime } ?: SalonChime.MANUAL
        val saved = c.read("tones")?.split(',', limit = 6)?.map { it.toIntOrNull() }
        if (saved?.size == 5 && saved.all { it != null && it in 0..24 }) {
            saved.forEachIndexed { index, tone -> tones[index] = requireNotNull(tone) }
        }
        trigger.sunrise(c.base.world.fullTime)
    }

    override fun click(c: ExhibitContext, a: ExhibitClick) {
        val owner = c.owner == a.player.uniqueId
        if (a.y < 1.371) {
            if (a.x >= 0) return control(c, a)
            if (owner) {
                mode = SalonChime.entries[(mode.ordinal + 1) % SalonChime.entries.size]
                c.write("chime", mode.name)
                trigger.sunrise(c.base.world.fullTime)
                c.sound(Sound.BLOCK_CHAIN_PLACE, 1.48f, .34f)
            }
            return c.tell(a.player, "Перезвон ${mode.title}" +
                if (score.hasTake || !owner) "" else " · Справа ЛКМ записать")
        }
        val bell = ((a.x / .478).roundToInt() + 2).coerceIn(tones.indices)
        if (owner && a.left && !score.playing && !score.recording) {
            tones[bell] = (tones[bell] + 1) % 25
            c.write("tones", tones.joinToString(","))
        }
        play(c, a, bell * 25 + tones[bell])
        if (owner && !score.playing && !score.recording) {
            c.tell(a.player, "Тон ${tones[bell] + 1}/25 · ЛКМ по цепи настроить")
        }
    }

    override fun perform(c: ExhibitContext, action: Int) {
        motion(c, 24)
        struck[action / 25] = c.now
        // The performance remembers pitch as well as pull-chain identity, even after re-tuning.
        c.sound(Sound.BLOCK_NOTE_BLOCK_BELL, pitch(action % 25), .75f)
    }

    override fun rest() = trigger.clearGuests()

    override fun leave(id: UUID) {
        super.leave(id)
        trigger.leave(id)
    }

    override fun tick(c: ExhibitContext): Boolean {
        val redraw = super.tick(c)
        if (!score.hasTake || c.now < nextScan || mode == SalonChime.MANUAL) return redraw
        nextScan = c.now + 8
        val due = if (mode == SalonChime.SUNRISE) trigger.sunrise(c.base.world.fullTime) else {
            val center = c.at(0, 1.72, .461)
            val guests = c.nearby.mapNotNullTo(mutableSetOf()) {
                if (it.uniqueId != c.owner && it.eyeLocation.distanceSquared(center) <= 25 && it.hasLineOfSight(center))
                    it.uniqueId else null
            }
            trigger.visit(c.now, guests)
        }
        return due && start(c) || redraw
    }

    override fun draw(f: ExhibitFrame) = with(f) {
        box("sill", POLISHED_BLACKSTONE, 0, 1.069, 0, 2.935, .168, 1.15)
        box("threshold", GOLD_BLOCK, 0, 1.156, .018, 2.861, .024, 1.075)
        box("controls", CHISELED_TUFF_BRICKS, 0, 1.241, .264, 1.338, .194, .555)
        for (s in listOf(-1, 1)) {
            val x = s * 1.305
            box("foundation$s", DEEPSLATE_TILES, x, .615, -.048, .3, .826, .763)
            box("shoe$s", NETHERITE_BLOCK, x, .133, -.048, .373, .266, .946)
            box("post$s", POLISHED_DEEPSLATE, x, 2.287, -.057, .234, 2.364, .466)
            box("pillar$s", POLISHED_BLACKSTONE, x, 2.398, .21, .134, 2.366, .135)
            box("footing$s", GOLD_BLOCK, x, 1.285, -.016, .305, .168, .583)
            box("crown$s", NETHERITE_BLOCK, x, 3.497, -.029, .355, .24, .611)
            box("collar$s", GOLD_BLOCK, x, 3.633, -.026, .284, .067, .533)
            box("spire$s", POLISHED_BLACKSTONE, x, 3.838, -.043, .179, .375, .317)
            box("pike$s", GOLD_BLOCK, x, 4.062, -.044, .124, .165, .135, roll = PI / 4)
            box("garnet$s", REDSTONE_BLOCK, x, 3.51, .29, .145, .145, .066, roll = PI / 4)
            beam("lintel$s", NETHERITE_BLOCK, x, 3.456, -.082, s * .015, 4.58, -.082, .215)
            beam("tracery$s", GOLD_BLOCK, x, 3.465, .039, s * .034, 4.564, .039, .045)
            beam("buttress$s", POLISHED_BLACKSTONE, s * 1.248, 2.868, -.228, s * .079, 4.472, -.228, .128)
            box("switch$s", GOLD_BLOCK, s * .355, 1.246, .553, .153, .153, .069, roll = PI / 4)
        }
        val selection = when (mode) {
            SalonChime.MANUAL -> POLISHED_BLACKSTONE
            SalonChime.SUNRISE -> OCHRE_FROGLIGHT
            SalonChime.VISIT -> EMERALD_BLOCK
        }
        box("mode", selection, -.355, 1.246, .597, .106, .106, .041, roll = PI / 4, lit = mode != SalonChime.MANUAL)
        box("record", if (score.playing) SEA_LANTERN else if (score.recording) REDSTONE_BLOCK else RED_TERRACOTTA,
            .355, 1.246, .597, .106, .106, .041, roll = PI / 4, lit = score.playing || score.recording)
        box("finial", NETHERITE_BLOCK, 0, 4.606, -.052, .421, .421, .371, roll = PI / 4)
        box("halo", GOLD_BLOCK, 0, 4.619, .147, .298, .298, .081, roll = PI / 4)
        box("lens", OCHRE_FROGLIGHT, 0, 4.619, .195, .191, .191, .071, roll = PI / 4, lit = true)
        for (i in tones.indices) bell(f, i)
    }

    private fun bell(f: ExhibitFrame, i: Int) = with(f) {
        val x = (i - 2) * .478
        val size = 1.0 - i * .058
        val y = 3.845 - abs(i - 2) * .365
        val hang = 4.562 - abs(x) * .874
        val age = (clock - struck[i]).coerceIn(0L, 24L).toDouble()
        val wave = sin((age + 4) * PI / 8) * (1 - age / 24)
        val tilt = .188 * wave
        val pull = .149 * (1 - age / 9).coerceAtLeast(0.0)
        val handle = 1.596 + abs(i - 2) * .117 - pull
        val clapperX = x - sin(tilt) * .206
        val clapperY = y - size * .616
        box("hanger$i", IRON_CHAIN, x, (hang + y) / 2, -.073, .423, hang - y, .423)
        box("axle$i", WAXED_EXPOSED_COPPER, x, y, -.073, .221 * size, .127, .212)
        fun hinged(key: String, mat: Material, drop: Double, w: Double, h: Double) {
            box("$key$i", mat, x + sin(tilt) * drop * size, y - cos(tilt) * drop * size, -.073,
                w * size, h * size, w * size, roll = tilt, lit = age < 4, ticks = 4)
        }
        hinged("cap", GOLD_BLOCK, .115, .234, .132)
        hinged("waist", RAW_GOLD_BLOCK, .259, .31, .226)
        hinged("flare", GOLD_BLOCK, .396, .407, .142)
        hinged("lip", WAXED_CUT_COPPER, .471, .454, .054)
        hinged("hem", GOLD_BLOCK, .517, .492, .063)
        box("tongue$i", NETHERITE_BLOCK, clapperX, clapperY, -.073, .104, .19 * size, .104, roll = -tilt, ticks = 3)
        val length = clapperY - handle
        box("chain$i", IRON_CHAIN, (clapperX + x) / 2, (clapperY + handle) / 2, -.073, .408, length, .408,
            roll = (x - clapperX) / length, ticks = 3)
        box("grip$i", GOLD_BLOCK, x, handle, -.073, .179, .179, .164, roll = PI / 4, ticks = 3)
        box("jewel$i", if (age < 7) OCHRE_FROGLIGHT else RED_NETHER_BRICKS, x, handle, .019,
            .12, .12, .055, roll = PI / 4, lit = age < 7, ticks = 3)
    }
}
