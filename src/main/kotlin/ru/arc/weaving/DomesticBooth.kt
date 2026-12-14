package ru.arc.weaving

import org.bukkit.Material.*
import org.bukkit.Sound
import org.bukkit.entity.Player
import org.bukkit.inventory.ItemStack
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.UUID
import kotlin.math.PI

internal data class DomesticSitter(val skin: DomesticSkin, val suit: DomesticSuit, val pose: DomesticPose)

internal data class DomesticPhoto(val date: LocalDate, val people: List<DomesticSitter>) {
    val label: String get() = date.format(DateTimeFormatter.ofPattern("dd.MM.yyyy"))

    fun encode(): String = "photo1|$date|" + people.joinToString("|") {
        "${it.skin.id},${it.skin.hash},${it.suit.code},${it.pose.ordinal}"
    }

    companion object {
        fun read(raw: String): DomesticPhoto? {
            if (raw.length !in 1..1024) return null
            val parts = raw.split('|', limit = 6)
            if (parts.size !in 3..5 || parts[0] != "photo1") return null
            val date = runCatching { LocalDate.parse(parts[1]) }.getOrNull()?.takeIf { it.year in 2000..9999 } ?: return null
            val people = parts.drop(2).map {
                val fields = it.split(',', limit = 5)
                if (fields.size != 4) return null
                val skin = DomesticSkin.read(fields[0], fields[1]) ?: return null
                val armor = DomesticSuit.read(fields[2]) ?: return null
                val pose = DomesticPose.entries.getOrNull(fields[3].toIntOrNull() ?: return null) ?: return null
                DomesticSitter(skin, armor, pose)
            }
            if (people.distinctBy { it.skin.id }.size != people.size) return null
            return DomesticPhoto(date, people)
        }
    }
}

internal class DomesticBooth : Exhibit() {
    override val publicUse = true
    override val hint = "ПКМ · Войти или сменить позу. ЛКМ хозяина · Снять и напечатать"
    private val guests = linkedMapOf<UUID, DomesticSitter>()
    private val heads = mutableMapOf<UUID, ItemStack>()
    private var mounted = false
    private var photo: DomesticPhoto? = null
    private var shutter: Long? = null
    private var operator: UUID? = null
    private var countdown = 0
    private var flash = false
    private var dirty = false
    override val redrawAfterLeave get() = dirty
    override fun rest() {
        if (!mounted && (guests.isNotEmpty() || operator != null)) clear()
    }

    override fun load(c: ExhibitContext) {
        val raw = c.product ?: return
        mounted = true
        photo = DomesticPhoto.read(raw)
        photo?.people?.forEach { heads[it.skin.id] = it.skin.head() }
    }

    private fun cancel() {
        shutter = null
        operator = null
        countdown = 0
        flash = false
        photo = null
        dirty = true
    }

    override fun leave(id: UUID) {
        if (mounted) return
        if (guests.remove(id) != null || id == operator) {
            heads.remove(id)
            cancel()
        }
    }

    private fun clear() {
        guests.clear()
        heads.clear()
        cancel()
    }

    private fun present(c: ExhibitContext): Boolean {
        // Freeze at the shutter. Friends may step away during printing. Explicit withdrawals
        // still cancel, and an exposure is never revived after a long gap without viewers.
        if (shutter?.let { c.now - it > 1200 } == true) {
            clear()
            return true
        }
        if (photo != null) return true
        val visible = c.nearby.filter { it.uniqueId == operator || it.uniqueId in guests }
            .filter { c.inFront(it) }.mapTo(mutableSetOf()) { it.uniqueId }
        val missing = guests.keys.filterNot { it in visible }
        val absent = operator?.let { it !in visible } == true
        if (absent || missing.isNotEmpty()) {
            missing.forEach(::leave)
            cancel()
            return false
        }
        return true
    }

    private fun join(c: ExhibitContext, p: Player) {
        val id = p.uniqueId
        val old = guests[id]
        if (old == null && guests.size >= 3) return c.tell(p, "Все три места заняты")
        val skin = old?.skin ?: DomesticSkin.from(p)
        val armor = DomesticSuit.from(p.inventory.armorContents.mapNotNull { it?.type })
        val pose = old?.pose?.next() ?: DomesticPose.RELAXED
        heads.getOrPut(id) { skin.head() }
        guests[id] = DomesticSitter(skin, armor, pose)
        c.sound(Sound.BLOCK_NOTE_BLOCK_HAT, 1.65f, .29f)
        val action = if (p.uniqueId == c.owner) "ЛКМ · Таймер" else "ЛКМ · Выйти"
        c.tell(p, "${pose.title} · ПКМ сменить позу · $action")
    }

    override fun click(c: ExhibitContext, a: ExhibitClick) {
        val p = a.player
        if (mounted) return c.tell(p, photo?.let { "На память · ${it.label}" } ?: "Снимок повреждён")
        if (p !in c.nearby || !c.inFront(p)) return c.tell(p, "Встань перед объективом и нажми ПКМ")
        present(c)
        val owner = p.uniqueId == c.owner
        if (!owner && a.left) {
            if (p.uniqueId !in guests) return c.tell(p, "ПКМ · Войти в кадр")
            leave(p.uniqueId)
            return c.tell(p, "Ты вышел из кадра")
        }
        val ready = photo
        if (ready != null) {
            if (!owner) return c.tell(p, "Снимок готов · ЛКМ выйти из кадра")
            if (!a.left) {
                cancel()
                return c.tell(p, "Готовы к новому снимку · ЛКМ запустить таймер")
            }
            if (!c.allows(p, c.base)) return c.tell(p, "Нет доступа к фотобудке")
            if (c.finish(p, ready.encode(), "На память · ${ready.label}",
                    mapOf(PAPER to 1, BLACK_DYE to 1, ITEM_FRAME to 1))) {
                clear()
                c.sound(Sound.ITEM_BOOK_PAGE_TURN, 1.46f, .55f)
            }
            return
        }
        if (shutter != null) {
            if (owner && a.left) {
                cancel()
                c.say("Съёмка остановлена")
            } else c.tell(p, "Смотрим в объектив · $countdown")
            return
        }
        if (!a.left) return join(c, p)
        if (!owner || !c.allows(p, c.base)) return
        if (guests.isEmpty()) return c.tell(p, "ПКМ · Войди в кадр или позови друзей")
        operator = p.uniqueId
        shutter = c.now + 60
        countdown = 3
        c.say("Смотрим в объектив · 3")
        c.sound(Sound.BLOCK_NOTE_BLOCK_PLING, 1.14f, .43f)
    }

    override fun tick(c: ExhibitContext): Boolean {
        if (mounted) return false
        if (guests.isNotEmpty() && !present(c)) {
            c.say("Кто-то вышел из кадра · Соберитесь у объектива")
            return true
        }
        val trigger = shutter ?: return dirty.also { dirty = false }
        val left = trigger - c.now
        if (photo != null) {
            if (flash && left <= -6) {
                flash = false
                return true
            }
            return false
        }
        if (left > 0) {
            val value = ((left + 19) / 20).toInt()
            if (value == countdown) return false
            countdown = value
            c.say("Смотрим в объектив · $countdown")
            c.sound(Sound.BLOCK_NOTE_BLOCK_PLING, 1.59f - value * .15f, .43f)
        } else {
            // Frozen only after checking every participant at exposure. Printing is a separate owner click.
            countdown = 0
            flash = true
            photo = DomesticPhoto(LocalDate.now(ZoneId.of("Europe/Moscow")), guests.values.toList())
            c.sound(Sound.BLOCK_PISTON_CONTRACT, 1.96f, .51f)
            c.nearby.firstOrNull { it.uniqueId == c.owner }?.let {
                c.tell(it, "ЛКМ · Печать за бумагу, чёрный краситель и рамку")
            }
        }
        return true
    }

    override fun draw(f: ExhibitFrame) {
        if (mounted) {
            f.mantel(photo?.label ?: "Снимок повреждён")
            figures(f, photo?.people.orEmpty(), true)
        } else {
            f.curtains(countdown, flash, photo != null)
            figures(f, guests.values.toList(), false)
        }
    }

    private fun figures(f: ExhibitFrame, people: List<DomesticSitter>, framed: Boolean) {
        if (framed && people.isEmpty()) return
        val count = people.size.takeIf { it > 0 } ?: 2
        val height = if (framed) {
            when (count) { 1 -> .998; 2 -> .929; else -> .842 }
        } else {
            when (count) { 1 -> 1.529; 2 -> 1.244; else -> .934 }
        }
        val spacing = if (count == 2) .857 else .732
        for (i in 0 until count) {
            val actor = people.getOrNull(i)
            val index = i - (count - 1) / 2.0
            val cloth = when (i) { 0 -> CYAN_WOOL; 1 -> ORANGE_WOOL; else -> PURPLE_WOOL }
            val pose = actor?.pose ?: if (i == 0) DomesticPose.WAVE else DomesticPose.RELAXED
            f.domesticFigure("sitter-$i", index * spacing, if (framed) 1.321 else 1.438, if (framed) .066 else .105,
                height, actor?.skin?.id?.let { heads[it] }, actor?.suit ?: DomesticSuit(), cloth, pose, yaw = -.155 * index)
        }
    }
}

private fun ExhibitFrame.curtains(count: Int, flash: Boolean, ready: Boolean) {
    box("booth-skirt", DARK_OAK_PLANKS, 0, 1.05, 0, 2.913, .16, 1.131)
    box("booth-trim", GOLD_BLOCK, 0, 1.166, 0, 2.82, .064, 1.056)
    box("stage", STRIPPED_DARK_OAK_WOOD, 0, 1.286, 0, 2.765, .182, .968)
    box("velvet", RED_WOOL, 0, 1.407, .012, 2.466, .062, .917)
    box("booth-wall", DARK_OAK_PLANKS, 0, 2.321, -.476, 2.614, 2.348, .146)
    box("night", if (flash) SMOOTH_QUARTZ else BLUE_TERRACOTTA, 0, 2.372, -.375, 2.484, 2.06, .074, lit = flash)
    for (s in listOf(-1, 1)) {
        val side = 1.256 * s
        box("booth-leg-$s", STRIPPED_DARK_OAK_WOOD, side, .526, 0, .262, .967, .832)
        box("booth-toe-$s", CUT_COPPER, side, .083, 0, .385, .166, .998)
        box("booth-gold-$s", GOLD_BLOCK, side, .876, 0, .292, .087, .901)
        box("post-$s", DARK_OAK_PLANKS, side, 2.368, -.035, .223, 2.359, .865)
        // Each curtain narrows into a brass tie and fans back out onto the stage.
        for (i in 0..2) {
            val dx = (1.066 + i * .109) * s
            val front = .298 + i * .069
            val cloth = if (i % 2 == 0) RED_WOOL else RED_TERRACOTTA
            box("drape-$s-$i", cloth, dx, 2.77, front, .157, 1.26, .163, roll = s * .18)
            box("swag-$s-$i", cloth, dx + .086 * s, 1.782, front, .159, .809, .166, roll = s * -.105)
        }
        box("tie-$s", GOLD_BLOCK, side, 2.174, .38, .384, .134, .365, roll = s * -.089)
        box("tassel-$s", RAW_GOLD_BLOCK, side - .077 * s, 2.037, .544, .097, .226, .068)
        for (i in 0..2) box("spark-$s-$i", if (i == 1) SMOOTH_QUARTZ else GOLD_BLOCK,
            s * (.351 + i * .241), 3.072 - i * .183, -.298, .081, .081, .041, roll = PI / 4, lit = true)
    }
    box("canopy", DARK_OAK_PLANKS, 0, 3.469, 0, 2.93, .26, 1.094)
    box("topline", GOLD_BLOCK, 0, 3.636, 0, 2.846, .082, 1.015)
    box("pelmet", RED_WOOL, 0, 3.347, .396, 2.513, .312, .21)
    box("camera", STRIPPED_DARK_OAK_WOOD, 0, 3.703, .076, .932, .503, .702)
    box("camera-face", CUT_COPPER, 0, 3.679, .443, .754, .483, .067)
    box("lens-ring", POLISHED_BLACKSTONE, 0, 3.695, .497, .386, .386, .095, roll = PI / 4)
    box("lens", if (flash) SEA_LANTERN else CYAN_TERRACOTTA, 0, 3.696, .555, .263, .263, .083, roll = PI / 4, lit = flash)
    box("lens-glint", SEA_LANTERN, -.032, 3.74, .604, .059, .059, .028, lit = true)
    for (s in listOf(-1, 1)) for (i in 0..2) {
        val on = flash || i < count
        box("lamp-$s-$i", if (on) SEA_LANTERN else SMOOTH_SANDSTONE, s * (.643 + i * .271), 3.471, .567,
            .152, .153, .123, roll = PI / 4, lit = on)
    }
    if (count != 0) text("seconds", count.toString(), 0, 3.142, .47, .883, 0xFFECCC)
    if (ready && !flash) text("print", "Снимок готов", 0, 1.277, .51, .554)
}

private fun ExhibitFrame.mantel(label: String) {
    // A small glazed theatre clearly distinct from its parent booth, sized for a mantel.
    box("photo-shelf", DARK_OAK_PLANKS, 0, 1.045, 0, 2.618, .114, 1.038)
    box("photo-gilding", GOLD_BLOCK, 0, 1.128, 0, 2.459, .059, .916)
    box("photo-sill", STRIPPED_DARK_OAK_WOOD, 0, 1.205, 0, 2.356, .107, .855)
    box("photo-step", CUT_COPPER, 0, 1.285, 0, 2.21, .072, .733)
    box("photo-panel", DARK_OAK_PLANKS, 0, 1.881, -.333, 2.369, 1.281, .123)
    box("photo-night", BLUE_TERRACOTTA, 0, 1.879, -.245, 2.177, 1.12, .066)
    for (s in listOf(-1, 1)) {
        box("photo-stile-$s", STRIPPED_SPRUCE_WOOD, s * 1.14, 1.871, -.047, .129, 1.219, .613)
        box("photo-trim-$s", GOLD_BLOCK, s * 1.139, 1.875, .274, .046, 1.125, .033)
        beam("photo-bracket-$s", DARK_OAK_PLANKS, .469 * s, .559, .03, 1.057 * s, .994, .03, .133)
        box("photo-star-$s", GOLD_BLOCK, s * .819, 2.231, -.193, .098, .098, .047, roll = PI / 4, lit = true)
    }
    box("photo-top", STRIPPED_DARK_OAK_WOOD, 0, 2.479, -.025, 2.524, .144, .852)
    box("photo-rim", CUT_COPPER, 0, 2.575, -.025, 2.385, .058, .771)
    box("photo-cartouche", GOLD_BLOCK, 0, 1.187, .482, 1.326, .247, .092)
    box("photo-label", DARK_OAK_PLANKS, 0, 1.186, .541, 1.247, .184, .045)
    text("photo-date", label, 0, 1.185, .569, .547)
}
