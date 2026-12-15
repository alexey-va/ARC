package ru.arc.weaving

import org.bukkit.Material.*
import org.bukkit.Sound
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.UUID
import kotlin.math.PI
import kotlin.math.roundToInt
import kotlin.math.sin

internal data class GothicOath(val guest: UUID, val name: String, val date: LocalDate, val vow: Int) {
    fun serialize() = "$guest|$name|$date|$vow"

    companion object {
        val choices = listOf("Храню мир", "Сдержу слово", "Укажу путь", "Разделю хлеб", "Помогу другу")

        fun restore(raw: String): GothicOath? {
            val p = raw.split('|')
            if (p.size != 4) return null
            val id = runCatching { UUID.fromString(p[0]) }.getOrNull() ?: return null
            val name = gothicLine(p[1], 16).takeIf { it.isNotBlank() } ?: return null
            val date = runCatching { LocalDate.parse(p[2]) }.getOrNull() ?: return null
            val vow = p[3].toIntOrNull()?.takeIf { it in choices.indices } ?: return null
            return GothicOath(id, name, date, vow)
        }
    }
}

internal class GothicOaths : Exhibit() {
    override val metal = true
    override val publicUse = true
    override val faceZ = .229
    override val hint = "ЛКМ выберет клятву · ПКМ поставит именную печать"
    private val ribbons = mutableListOf<GothicOath>()
    private val choice = mutableMapOf<UUID, Pair<Int, Long>>()
    private var page = 0
    private var drying: Long? = null
    private var age = 0
    private val stamp = DateTimeFormatter.ofPattern("dd.MM.yy")

    override fun load(c: ExhibitContext) {
        ribbons.clear()
        c.read("vows")?.lineSequence()?.mapNotNull(GothicOath::restore)?.distinctBy { it.guest }
            ?.take(40)?.toCollection(ribbons)
    }

    override fun leave(id: UUID) { choice.remove(id) }

    override fun click(c: ExhibitContext, a: ExhibitClick) {
        val id = a.player.uniqueId
        val old = choice[id]?.takeIf { it.second >= c.now }?.first
        if (a.left && a.y < 1.16 && ribbons.size > 5) {
            val count = (ribbons.size + 4) / 5
            page = (page + 1) % count
            drying = null
            return c.tell(a.player, "Ленты · страница ${page + 1} из $count")
        }
        if (a.left || old == null) {
            val vow = if (old == null) (a.x / .856).roundToInt().coerceIn(-2, 2) + 2 else (old + 1) % 5
            choice[id] = vow to (c.now + 400)
            c.sound(Sound.ITEM_BOOK_PAGE_TURN, 1.12f, .29f)
            return c.tell(a.player, "«${GothicOath.choices[vow]}» · ЛКМ сменить, ПКМ подписать")
        }
        if (drying != null) return c.tell(a.player, "Воск остывает · повтори ПКМ через секунду")
        val today = LocalDate.now(ZoneId.of("Europe/Moscow"))
        val signed = GothicOath(id, gothicLine(a.player.name, 16), today, old)
        choice.remove(id)
        sign(signed)
        c.write("vows", ribbons.joinToString("\n") { it.serialize() })
        page = 0
        drying = c.now
        age = 0
        c.sound(Sound.BLOCK_DECORATED_POT_INSERT, .84f)
        c.tell(a.player, if (ribbons.size > 5) "Лента на стене · ЛКМ по нижней планке листает записи" else "Печать поставлена · лента слева")
    }

    internal fun sign(signed: GothicOath) {
        ribbons.removeIf { it.guest == signed.guest }
        ribbons.add(0, signed)
        if (ribbons.size > 40) ribbons.removeAt(40)
    }

    override fun tick(c: ExhibitContext): Boolean {
        val t = drying ?: return false
        age = (c.now - t).coerceIn(0, 32).toInt()
        if (age >= 32) {
            drying = null
            c.sound(Sound.BLOCK_NOTE_BLOCK_CHIME, 1.19f, .38f)
        }
        return true
    }

    override fun draw(f: ExhibitFrame) = drawPage(f, page, if (drying != null) age else 32)

    internal fun drawPage(f: ExhibitFrame, pageIndex: Int, stage: Int) {
        f.box("back", POLISHED_BLACKSTONE_BRICKS, 0, 2.094, -.281, 4.531, 2.18, .337)
        f.box("felt", RED_NETHER_BRICKS, 0, 2.107, -.086, 4.346, 2.035, .066)
        f.box("base", NETHERITE_BLOCK, 0, 1.027, -.015, 4.91, .158, .793)
        f.box("edge", GOLD_BLOCK, 0, 1.055, .378, 4.824, .043, .048)
        f.box("lintel", CHISELED_DEEPSLATE, 0, 3.246, -.141, 4.641, .248, .669)
        f.box("cornice", NETHERITE_BLOCK, 0, 3.405, -.135, 4.883, .111, .742)
        f.box("cord", GOLD_BLOCK, 0, 3.073, .174, 4.509, .054, .112)
        for (s in listOf(-1, 1)) {
            f.box("column$s", POLISHED_DEEPSLATE, 2.269 * s, 1.642, -.122, .237, 2.968, .696)
            f.box("stripe$s", GOLD_BLOCK, 2.269 * s, 1.658, .237, .056, 2.847, .051)
            f.box("foot$s", POLISHED_BLACKSTONE, 2.269 * s, .119, -.127, .436, .238, .872)
            f.box("pinnacle$s", NETHERITE_BLOCK, 2.269 * s, 3.589, -.063, .193, .292, .287)
            f.box("flame$s", OCHRE_FROGLIGHT, 2.269 * s, 3.790, -.063, .173, .173, .162, roll = PI / 4, lit = true)
            f.beam("scrollwork$s", GOLD_BLOCK, s * .109, 3.672, -.061, s * 1.882, 3.468, -.061, .051)
        }
        f.box("crest", GILDED_BLACKSTONE, 0, 3.573, .092, .509, .509, .169, roll = PI / 4)
        f.box("jewel", REDSTONE_BLOCK, 0, 3.574, .198, .246, .246, .087, roll = PI / 4, lit = true)
        for (i in 0..4) {
            val x = (i - 2) * .856
            val record = ribbons.getOrNull(pageIndex * 5 + i)
            val s = if (i == 0 && record != null) stage else 32
            val down = gothicEase(s / 21.0)
            val pressed = gothicEase((s - 17) / 13.0)
            val height = .179 + (1.223 + if (i % 2 == 0) .157 else .0) * down
            val end = 2.996 - height
            val material = if (record == null) RED_WOOL else SMOOTH_SANDSTONE
            f.box("hanger$i", GOLD_BLOCK, x, 3.102, .245, .148, .292, .088)
            f.box("silk$i", material, x, end + height * .5, .152, .714, height, .091, ticks = 4)
            f.box("rod$i", EXPOSED_COPPER, x, 3.013, .213, .794, .131, .169)
            f.box("rim$i", GOLD_BLOCK, x, end, .156, .777, .066, .116, ticks = 4)
            for (p in listOf(-1, 1)) {
                f.box("band$i-$p", if (record == null) ORANGE_TERRACOTTA else RED_TERRACOTTA,
                    x + p * .321, end + height / 2, .215, .029, height, .039, ticks = 4)
                f.box("tail$i-$p", if (record == null) RED_WOOL else CRIMSON_PLANKS, x + p * .074,
                    end - .039, .261, .098, .321, p * .01 + .046, roll = p * .274, ticks = 4)
            }
            val z = .297 + .174 * sin(PI * pressed)
            f.box("seal$i", GOLD_BLOCK, x, end + .119, z, .227, .227, .115, roll = PI / 4, ticks = 4)
            f.box("wax$i", if (record == null) POLISHED_BLACKSTONE else REDSTONE_BLOCK, x, end + .119, z + .057,
                .17, .17, .089, roll = PI / 4 + .44 * (1 - pressed), ticks = 4)
            if (record == null) {
                f.box("mark$i", GOLD_BLOCK, x, 2.44, .237, .234, .234, .051, roll = PI / 4)
                f.box("mark-in$i", REDSTONE_BLOCK, x, 2.44, .271, .13, .13, .042, roll = PI / 4)
                f.text("vow$i", GothicOath.choices[i], x, 2.081, .275, .311)
            } else if (down > .85) {
                if (record.name.length <= 10) {
                    f.text("name$i", record.name, x, 2.669, .236, .35, 0x401D16)
                } else {
                    val cut = (record.name.length + 1) / 2
                    f.text("name$i", record.name.take(cut), x, 2.762, .236, .369, 0x401D16)
                    f.text("name-rest$i", record.name.drop(cut), x, 2.625, .236, .369, 0x401D16)
                }
                f.text("vow$i", GothicOath.choices[record.vow], x, 2.417, .236, .306, 0x7B2814)
                f.text("date$i", record.date.format(stamp), x, 2.215, .236, .392, 0x563124)
            }
        }
    }
}
