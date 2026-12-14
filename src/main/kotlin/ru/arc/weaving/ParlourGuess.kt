package ru.arc.weaving

import org.bukkit.Material.*
import org.bukkit.Sound
import java.util.UUID
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.floor

/** Only voxels and a private prompt live in a round. A selected hotbar slot is a palette index, never a cost. */
internal class ParlourSketch {
    val columns = List(45) { mutableListOf<Int>() }
    var blocks = 0
        private set
    var author: UUID? = null
        private set
    private var word = ""
    var answer: String? = null
        private set
    var deadline = 0L
        private set

    fun start(id: UUID, prompt: String, now: Long) {
        if (author != null || answer != null) return
        word = prompt
        author = id
        deadline = now + 1800
    }

    fun clue(id: UUID) = if (author == id) word else null

    fun edit(id: UUID, x: Double, z: Double, slot: Int, remove: Boolean): Boolean {
        if (author != id || slot !in 0..8 || !x.isFinite() || !z.isFinite()) return false
        val col = floor(x / SIZE + 4.5).toInt()
        val row = floor(z / SIZE + 2.5).toInt()
        if (col !in 0..8 || row !in 0..4) return false
        val stack = columns[row * 9 + col]
        if (remove) {
            if (stack.isEmpty()) return false
            stack.removeAt(stack.lastIndex)
            blocks--
        } else {
            if (stack.size >= 7 || blocks >= LIMIT) return false
            stack.add(slot)
            blocks++
        }
        return true
    }

    fun reveal(id: UUID, now: Long): Boolean {
        if (id != author || (blocks == 0 && now < deadline)) return false
        answer = word
        author = null
        deadline = now + 160
        return true
    }

    companion object {
        const val SIZE = .207
        const val LIMIT = 60
    }
}

internal class ParlourGuess : ParlourGame() {
    override val tableY = 1.14
    override val hint = "ПКМ — строить, ЛКМ — убрать. Цвет — слот 1–9."
    private val colors = listOf(SMOOTH_QUARTZ, BLACK_CONCRETE, STRIPPED_OAK_WOOD,
        RED_CONCRETE, ORANGE_CONCRETE, YELLOW_CONCRETE, LIME_CONCRETE, LIGHT_BLUE_CONCRETE, PURPLE_CONCRETE)
    private val prompts = listOf("Дом", "Башня", "Корабль", "Снеговик", "Маяк", "Торт", "Ёлка", "Крепость",
        "Гриб", "Сердце", "Замок", "Фонтан", "Кактус", "Ракета", "Гора", "Пирамида", "Корона", "Дерево")
    private var sketch = ParlourSketch()
    private var seconds = 90
    private var selected = 0
    private var previous = ""
    private val showcase = List(45) { i ->
        val x = i % 9
        val z = i / 9
        when {
            z == 2 && x == 4 -> listOf(2, 2, 0, 0, 3)
            z == 2 && x in listOf(3, 5) -> listOf(0, 7, 0, 3)
            z == 2 && x in listOf(2, 6) -> listOf(0, 0, 3)
            z == 1 && x == 7 -> listOf(2, 6, 6, 6)
            z == 2 && x == 0 -> listOf(2, 6, 6)
            z == 3 && x in listOf(1, 2, 6, 7) -> listOf(6)
            z >= 3 && x == 4 -> listOf(2)
            else -> emptyList()
        }
    }

    override fun click(c: ExhibitContext, a: ExhibitClick) {
        tick(c)
        val id = a.player.uniqueId
        if (sketch.answer != null) return c.tell(a.player, "Ответ — ${sketch.answer} · скоро новый раунд")
        if (sketch.author == null) {
            if (a.left) return c.tell(a.player, "ПКМ — стать ведущим и получить слово")
            previous = prompts.filterNot { it == previous }.random()
            sketch.start(id, previous, c.now)
            selected = a.slot
            seconds = 90
            c.say("Угадайте постройку за 90 с · отвечайте в чате")
            c.tell(a.player, "Слово — $previous · цвет 1–9, ПКМ — ставить")
            c.sound(Sound.BLOCK_NOTE_BLOCK_BELL, 1.1f, .43f)
            return
        }
        val secret = sketch.clue(id)
            ?: return c.tell(a.player, "Угадайте постройку · скажите ответ в чате")
        if (a.x >= .965 && a.left) {
            if (!sketch.reveal(id, c.now)) return c.tell(a.player, "Сначала поставьте блок · ПКМ по сетке")
            c.say("Ответ — $secret")
            c.sound(Sound.BLOCK_NOTE_BLOCK_CHIME, 1.7f)
            return
        }
        if (abs(a.x) >= .932 || abs(a.z) >= .518) {
            c.tell(a.player, "$secret · угадали? ЛКМ по правой кнопке")
            return
        }
        selected = a.slot
        if (sketch.edit(id, a.x, a.z, selected, a.left)) {
            c.sound(Sound.BLOCK_NOTE_BLOCK_XYLOPHONE, if (a.left) .85f else 1.4f, .28f)
            c.tell(a.player, "$secret · ${sketch.blocks}/${ParlourSketch.LIMIT} · ЛКМ справа — ответ")
        } else when {
            a.left -> c.tell(a.player, "Клетка пуста · ПКМ — поставить блок")
            sketch.blocks >= ParlourSketch.LIMIT -> c.tell(a.player, "Все блоки на поле · ЛКМ — убрать")
            else -> c.tell(a.player, "Предел высоты · выберите другую клетку")
        }
    }

    override fun advance(c: ExhibitContext): Boolean {
        if (sketch.answer != null) {
            if (c.now < sketch.deadline) return false
            close()
            return true
        }
        val id = sketch.author ?: return false
        val left = sketch.deadline - c.now
        if (left <= 0) {
            if (left <= -160) close() else {
                sketch.reveal(id, c.now)
                c.say("Время вышло · ${sketch.answer}")
                c.sound(Sound.BLOCK_NOTE_BLOCK_BELL, .83f)
            }
            return true
        }
        val next = ((left + 19) / 20).toInt()
        if (next == seconds) return false
        seconds = next
        if (seconds % 7 == 0) {
            c.nearby.firstOrNull { it.uniqueId == id }?.let {
                c.tell(it, "${sketch.clue(id)} · цвет 1–9, ПКМ — ставить, ЛКМ — убрать")
            }
        }
        if (seconds <= 3) c.sound(Sound.BLOCK_NOTE_BLOCK_HAT, 1.2f, .28f)
        return true
    }

    override fun leave(id: UUID) {
        if (id != sketch.author) return
        redrawAfterLeave = true
        close()
    }

    override fun close() {
        sketch = ParlourSketch()
        seconds = 90
        selected = 0
    }

    override fun draw(f: ExhibitFrame) = with(f) {
        parlourTable(2.91, STRIPPED_BIRCH_WOOD, OXIDIZED_COPPER)
        val active = sketch.author != null
        val idle = !active && sketch.answer == null
        val size = ParlourSketch.SIZE
        box("mat", CYAN_TERRACOTTA, 0, 1.121, 0, 1.911, .038, 1.083)
        for (i in 0..9) box("ruleX$i", LIGHT_BLUE_TERRACOTTA,
            (i - 4.5) * size, 1.142, 0, .009, .008, 1.046)
        for (i in 0..5) box("ruleZ$i", LIGHT_BLUE_TERRACOTTA,
            0, 1.145, (i - 2.5) * size, 1.848, .014, .009)
        for (i in colors.indices) {
            val x = (i - 4) * size
            box("swatch$i", colors[i], x, .968, .591, .185, .129, .066)
            if (active && i == selected) box("current", GOLD_BLOCK, x, .883, .61, .184, .032, .046)
        }
        for (s in listOf(-1, 1)) {
            val x = s * 1.212
            box("post$s", WARPED_PLANKS, x, 2.146, -.491, .159, 2.121, .16)
            box("collarTop$s", OXIDIZED_COPPER, x, 3.133, -.491, .225, .18, .228)
            box("knop$s", GOLD_BLOCK, x, 3.373, -.491, .129, .129, .133, roll = PI / 4)
            box("start$s", STRIPPED_DARK_OAK_WOOD, x, 1.112, .015, .352, .035, .568)
            box("button$s", if (s < 0) LIGHT_BLUE_CONCRETE else YELLOW_CONCRETE,
                x, 1.139, .015, .288, .028, .481)
            box("tag$s", STRIPPED_DARK_OAK_WOOD, x, .958, .584, .423, .157, .092)
            text("tagText$s", if (s < 0) "Слово" else "Ответ", x, .906, .64, .364)
        }
        box("lintel", WARPED_PLANKS, 0, 3.24, -.489, 2.805, .137, .246)
        box("gold", GOLD_BLOCK, 0, 3.259, -.361, 2.636, .024, .023)
        box("board", STRIPPED_DARK_OAK_WOOD, 0, 2.965, -.485, 1.93, .419, .096)
        box("blackboard", BLACK_CONCRETE, 0, 2.969, -.431, 1.825, .315, .022)
        val title = sketch.answer ?: if (idle) "Что это?" else "$seconds с"
        text("title", title, 0, 2.866, -.404, .714, if (!idle && seconds <= 10) 0xFFB660 else 0xFFF4C7)
        val model = if (idle) showcase else sketch.columns
        for ((i, stack) in model.withIndex()) for ((floor, slot) in stack.withIndex()) {
            box("cell$i-$floor", colors[slot], (i % 9 - 4) * size, tableY + .106 + floor * size,
                (i / 9 - 2) * size, .203, .204, .203)
        }
    }
}
