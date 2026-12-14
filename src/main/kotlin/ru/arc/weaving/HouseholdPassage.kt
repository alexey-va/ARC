package ru.arc.weaving

import org.bukkit.Sound
import java.util.UUID
import kotlin.math.floor

internal fun secretBook(x: Double, y: Double): Int? {
    if (y !in 2.12..3.22 || x !in -2.135..2.135) return null
    return floor((x + 2.135) / .61).toInt().coerceIn(0, 6)
}

internal fun validBookCode(code: String?): Boolean =
    code != null && code.length == 3 && code.all { it in '0'..'6' } && code.toSet().size == 3

internal class SecretShelves : Exhibit() {
    override val hint = "ПКМ по трём книгам · ЛКМ хозяина задаёт код"
    override val publicUse = true
    override val faceZ = .39
    private data class Attempt(val order: String, val setting: Boolean, val expires: Long)
    private val attempts = mutableMapOf<UUID, Attempt>()
    private var code: String? = null
    private var closeAt: Long? = null
    private var angle = 0.0
    private var pulled = -1
    private var releaseAt = 0L

    override fun load(c: ExhibitContext) {
        code = c.read("spines")?.takeIf(::validBookCode)
        if (!c.passage(false)) {
            closeAt = c.now + 20
            angle = 1.0
        }
    }

    override fun click(c: ExhibitContext, a: ExhibitClick) {
        val id = a.player.uniqueId
        val owner = id == c.owner
        if (closeAt != null) return c.tell(a.player, "Проход слева · Створки закроются сами")
        val prior = attempts[id]?.takeIf { c.now < it.expires }
        if (a.left) {
            if (!owner || !c.allows(a.player, c.base)) return c.tell(a.player, "ПКМ по трём книгам с золотом")
            if (prior?.setting == true) {
                attempts.remove(id)
                return c.tell(a.player, "Настройка отменена")
            }
            attempts[id] = Attempt("", true, c.now + 400)
            return c.tell(a.player, "Выбери три разные книги через ПКМ · ЛКМ отмена")
        }
        val setting = owner && prior?.setting == true
        if (setting && !c.allows(a.player, c.base)) return leave(id)
        if (!setting && code == null) {
            return c.tell(a.player, if (owner) "Нажми ЛКМ, чтобы задать порядок книг" else "Хозяин ещё не выбрал книги")
        }
        val book = secretBook(a.x, a.y) ?: return c.tell(a.player, "ПКМ по большим книгам с золотом")
        val attempt = prior?.order.orEmpty()
        val key = '0' + book
        if (key in attempt) return c.tell(a.player, "Выбери другую книгу")
        val order = attempt + key
        // Setting the lock is private. Do not broadcast the owner's new combination.
        if (!setting) {
            pulled = book
            releaseAt = c.now + 7
            c.sound(Sound.BLOCK_CHISELED_BOOKSHELF_PICKUP, 1.13f)
        }
        val selected = if (setting) order.map { it.digitToInt() + 1 }.joinToString(" · ") else ""
        if (order.length < 3) {
            attempts[id] = Attempt(order, setting, c.now + 400)
            return c.tell(a.player, if (setting) "Новый порядок · $selected" else "Выбрано книг · ${order.length}/3")
        }
        attempts.remove(id)
        if (setting) {
            c.write("spines", order)
            code = order
            attempts.clear()
            c.sound(Sound.BLOCK_CHISELED_BOOKSHELF_INSERT_ENCHANTED)
            return c.tell(a.player, "Код $selected · Повтори через ПКМ")
        }
        if (order != code) return c.tell(a.player, "Книги вернулись на место · Попробуй снова")
        if (!c.passage(true)) return c.tell(a.player, "Что-то мешает открыть проход")
        attempts.clear()
        closeAt = c.now + 140
        c.sound(Sound.BLOCK_WOODEN_DOOR_OPEN, .73f)
        c.tell(a.player, "Проход открылся слева")
    }

    override fun tick(c: ExhibitContext): Boolean {
        if (attempts.isNotEmpty()) attempts.entries.removeIf { c.now >= it.value.expires }
        var changed = false
        if (pulled >= 0 && c.now >= releaseAt) {
            pulled = -1
            changed = true
        }
        val close = closeAt
        if (close != null && c.now >= close) {
            // The common passage owner checks both blocks and occupants before replacing the door.
            if (c.passage(false)) {
                closeAt = null
                c.sound(Sound.BLOCK_WOODEN_DOOR_CLOSE, .78f)
            } else closeAt = c.now + 10
        }
        val last = angle
        angle = (angle + if (closeAt != null) .25 else -.25).coerceIn(0.0, 1.0)
        return changed || angle != last
    }

    override fun leave(id: UUID) {
        attempts.remove(id)
    }

    override fun close() = attempts.clear()
    override fun draw(f: ExhibitFrame) = f.secretShelves(angle, pulled)
}
