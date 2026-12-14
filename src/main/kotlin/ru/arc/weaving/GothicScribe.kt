package ru.arc.weaving

import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer
import org.bukkit.Material
import org.bukkit.Material.*
import org.bukkit.Sound
import org.bukkit.inventory.meta.BookMeta
import java.util.UUID
import kotlin.math.PI
import kotlin.math.sin

private val inscriptionSpace = Regex("\\s+")
private val inscriptionFormat = Regex("§.")
internal fun gothicLine(raw: String, limit: Int): String = inscriptionFormat.replace(raw.take(512), "")
    .replace(inscriptionSpace, " ")
    .filter { it.isLetterOrDigit() || it in " .,!?:#'’«»()-—+_/" }
    .trim().take(limit).trimEnd()

internal fun gothicItemName(a: ExhibitClick, max: Int): String? {
    if (a.empty) return null
    val custom = a.hand.itemMeta.customName() ?: return null
    return gothicLine(PlainTextComponentSerializer.plainText().serialize(custom), max).ifEmpty { null }
}

internal class GothicScribe : Exhibit() {
    override val metal = true
    override val publicUse = true
    override val hint = "ПКМ позовёт череп · ЛКМ с книгой опубликует запись хозяина"
    private var note = ""
    private var viewer: UUID? = null
    private var target = 0.0
    private var age = 0
    private var started = 0L

    override fun load(c: ExhibitContext) {
        note = gothicLine(c.read("chronicle").orEmpty(), 54)
    }

    override fun click(c: ExhibitContext, a: ExhibitClick) {
        if (a.left) {
            if (a.player.uniqueId != c.owner) return c.tell(a.player, "ПКМ позовёт летописца")
            val text = when (a.hand.type) {
                WRITTEN_BOOK -> {
                    val book = a.hand.itemMeta as? BookMeta
                    if (book == null || !book.hasPages()) null
                    else gothicLine(PlainTextComponentSerializer.plainText().serialize(book.page(book.pageCount)), 54)
                }
                PAPER -> gothicItemName(a, 54)
                else -> null
            }
            if (text.isNullOrBlank()) {
                return c.tell(a.player, "ЛКМ с подписанной книгой или именной бумагой")
            }
            note = text
            c.write("chronicle", note)
            c.tell(a.player, "На свитке видны первые 54 знака записи")
        } else if (note.isBlank()) {
            c.tell(a.player, if (c.owner == a.player.uniqueId) "ЛКМ с книгой опубликует последнюю страницу" else "Летописец ждёт запись хозяина")
        }
        if (viewer == null) {
            started = c.now
            age = 0
            viewer = a.player.uniqueId
            target = c.local(a.player.location).x.coerceIn(-.33, .33)
            c.sound(Sound.BLOCK_CHAIN_PLACE, 1.48f)
        }
    }

    override fun leave(id: UUID) {
        if (viewer == id) viewer = null
    }

    override fun tick(c: ExhibitContext): Boolean {
        if (viewer == null && age == 0) return false
        val before = age
        age = (c.now - started).coerceIn(0, 172).toInt()
        val p = c.nearby.firstOrNull { it.uniqueId == viewer }
        if (p == null) viewer = null
        else if (age <= 24) target = c.local(p.location).x.coerceIn(-.33, .33)
        if (age >= 172) {
            viewer = null
            age = 0
        } else if (before < 20 && age >= 20) c.sound(Sound.ITEM_BOOK_PAGE_TURN, .85f)
        return true
    }

    override fun draw(f: ExhibitFrame) = drawStage(f, age, target, note)

    /** Prefer whole words, reserving room for all 54 published characters on four lines. */
    internal fun wrap(note: String): List<String> = buildList {
        var rest = note.take(54).trim()
        while (rest.length > 18) {
            val space = rest.lastIndexOf(' ', 18)
            val cut = if (space > 0 && rest.length - space - 1 <= (3 - size) * 18) space else 18
            add(rest.take(cut))
            rest = rest.drop(cut).trimStart()
        }
        if (rest.isNotEmpty()) add(rest)
    }

    internal fun drawStage(f: ExhibitFrame, t: Int, aim: Double, note: String) {
        val flight = gothicEase(t / 23.0) * gothicEase((172 - t) / 24.0)
        val paper = gothicEase((t - 17) / 17.0) * gothicEase((151 - t) / 17.0)
        val x = flight * aim
        val y = 2.094 + .185 * flight + .032 * flight * sin(t * .134)
        val z = -.144 + .472 * flight
        f.box("mount", POLISHED_BLACKSTONE_BRICKS, 0, 1.84, -.458, .869, 1.71, .291)
        f.box("socket", GILDED_BLACKSTONE, 0, 2.43, -.327, .717, .717, .134, roll = PI / 4)
        f.box("winch", OXIDIZED_COPPER, 0, 1.387, -.163, .506, .65, .494)
        f.box("dial", GOLD_BLOCK, 0, 1.331, .102, .311, .311, .094, roll = PI / 4)
        f.box("stud", REDSTONE_BLOCK, 0, 1.331, .16, .168, .168, .073, roll = PI / 4, lit = true)
        for (s in listOf(-1, 1)) {
            f.box("mount-edge$s", GOLD_BLOCK, s * .404, 1.865, -.291, .063, 1.679, .094)
            f.beam("stud-bar$s", NETHERITE_BLOCK, 0, 1.071, -.438, s * .792, 1.772, -.438, .144)
            f.box("finial$s", GOLD_BLOCK, s * .807, 1.79, -.438, .146, .146, .17, roll = PI / 4)
        }
        fun bone(k: String, m: Material, u: Double, v: Double, d: Double, w: Double, h: Double, l: Double,
                 angle: Double = 0.0, lit: Boolean = false) {
            f.box(k, m, x + u, y + v, z + d, w, h, l, roll = angle, lit = lit, ticks = 4)
        }
        // Rounded bone crown, a brass ocular with a scarlet lens and the dark natural socket.
        bone("crown", BONE_BLOCK, .0, .224, -.008, .487, .141, .369)
        bone("skull", BONE_BLOCK, .0, .087, .0, .629, .324, .449)
        bone("cheek", SMOOTH_SANDSTONE, .0, -.065, .035, .491, .171, .337)
        bone("jaw", BONE_BLOCK, .0, -.177, .072, .343, .143, .239)
        bone("nasal", POLISHED_BLACKSTONE, .0, -.051, .217, .075, .075, .05, PI / 4)
        bone("orbit", POLISHED_BLACKSTONE, -.148, .06, .226, .152, .158, .068, -.128)
        bone("lens-hoop", GOLD_BLOCK, .157, .067, .224, .204, .204, .071, PI / 4)
        bone("lens-rim", NETHERITE_BLOCK, .157, .067, .257, .171, .171, .043)
        bone("lens", REDSTONE_BLOCK, .157, .067, .288, .133, .133, .043, lit = true)
        bone("spark", SHROOMLIGHT, .189, .098, .309, .034, .034, .016, lit = true)
        for (i in -2..2) bone("tooth$i", QUARTZ_BLOCK, i * .064, -.182, .209, .052, .10, .069)
        for (s in listOf(-1, 1)) {
            bone("ear$s", EXPOSED_COPPER, .328 * s, .072, -.035, .119, .231, .197)
            bone("arm$s", NETHERITE_BLOCK, .463 * s, .101, -.059, .233, .098, .124, .298 * s)
            bone("fin$s", GOLD_BLOCK, .74 * s, .215, -.062, .499, .065, .101, .356 * s)
            for (j in 0..2) {
                bone("feather$s-$j", if (j == 0) OXIDIZED_COPPER else DARK_PRISMARINE,
                    (.601 + j * .137) * s, .082 + j * .022, -.087,
                    .103, .22 + j * .067, .094, .471 * s)
            }
            f.beam("tube$s", POLISHED_BLACKSTONE, s * .316, 1.60, -.304,
                x + s * .448, y - .255, z - .148, .057, ticks = 4)
            f.beam("cable$s", COPPER_BLOCK, x + s * .448, y - .255, z - .148,
                x + s * .318, y, z - .112, .046, ticks = 4)
        }
        val span = .567 + 1.49 * flight
        val drop = .088 + .656 * paper
        for (i in 0..1) {
            bone("spindle$i", if (i == 0) EXPOSED_COPPER else GOLD_BLOCK, .0, -.307 - i * drop,
                .083, span - i * .012, .085, .109)
        }
        if (paper > 0) {
            bone("scroll", SMOOTH_SANDSTONE, .0, -.307 - drop / 2, .073, span - .114, drop, .052)
            for (s in listOf(-1, 1)) {
                bone("rule$s", RED_TERRACOTTA, s * (span / 2 - .114), -.307 - drop / 2,
                    .107, .026, drop, .018)
            }
        }
        if (paper > .85) {
            val lines = wrap(note.ifBlank { "Свиток пока пуст" })
            val compact = lines.size == 4
            for ((i, line) in lines.withIndex()) {
                f.text("word$i", line.trim(), x, y - .681 + (lines.lastIndex * .5 - i) * (if (compact) .149 else .193),
                    z + .147, if (compact || line.length > 15) .492 else .572, 0x542B1C, ticks = 4)
            }
        }
    }
}
