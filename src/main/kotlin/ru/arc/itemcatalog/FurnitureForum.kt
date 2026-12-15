package ru.arc.itemcatalog

import net.kyori.adventure.text.Component
import org.bukkit.entity.Player
import org.bukkit.event.EventHandler
import org.bukkit.event.HandlerList
import org.bukkit.event.Listener
import org.bukkit.event.entity.PlayerDeathEvent
import org.bukkit.event.inventory.InventoryOpenEvent
import org.bukkit.event.player.PlayerChangedWorldEvent
import org.bukkit.event.player.PlayerCommandPreprocessEvent
import org.bukkit.event.player.PlayerQuitEvent
import org.bukkit.inventory.ItemStack
import org.bukkit.plugin.Plugin
import ru.arc.ARC
import ru.arc.commands.arc.subcommands.FurnitureSubCommand
import ru.arc.core.Tasks
import ru.arc.gui.ArcMenus
import ru.arc.itemcatalog.FurnitureForumDialogs.Draft
import ru.arc.itemcatalog.FurnitureForumDialogs.Kind
import ru.arc.itemcatalog.FurnitureForumDialogs as Screens
import ru.arc.paper.menu.PaperDialogScreen
import ru.arc.weaving.FurniturePreview
import java.sql.SQLException
import java.util.UUID
import java.util.concurrent.CompletableFuture

/** One book visit per reader. Core owns dialog history and consumes each button once. */
internal class FurnitureForum(
    private val plugin: Plugin,
    private val store: FurnitureForumStore?,
    private val allowed: (Player, String) -> Boolean,
) : FurnitureDiscussion, Listener, AutoCloseable {
    private val preview = FurniturePreview(plugin)
    private val visits = mutableMapOf<UUID, Visit>()
    @Volatile private var closed = false

    init {
        plugin.server.pluginManager.registerEvents(this, plugin)
    }

    override fun reviews(player: Player, id: String, sample: ItemStack, back: () -> Unit) {
        if (closed || !allowed(player, id)) return
        val meta = sample.itemMeta
        val name = meta.displayName() ?: if (meta.hasItemName()) meta.itemName() else Component.translatable(sample.type.translationKey())
        Visit(player, back, Model(id, name, sample)).start()
    }

    override fun ideas(player: Player, back: () -> Unit) {
        if (!closed) Visit(player, back, null).start()
    }

    private data class Model(val id: String, val name: Component, val sample: ItemStack)

    private inner class Visit(val player: Player, val back: () -> Unit, val model: Model?) {
        val viewer = player.uniqueId
        private val moderator get() = player.hasPermission(FurnitureSubCommand.ADMIN_PERMISSION)
        private var generation = 0
        private var visible = false

        fun retire() {
            if (visible && ArcMenus.ownsCurrentDialog(player)) ArcMenus.closeDialog(player)
            visible = false
        }

        fun start(page: Int = 0) {
            if (closed || !player.isOnline || player.isDead) return
            preview.cancel(player)
            player.closeInventory()
            if (!player.isOnline || player.isDead) return
            ArcMenus.beginDialogFlow(player)
            visits[viewer] = this
            if (model == null) board(page) else reviews(page)
        }

        private fun valid() = !closed && visits[viewer] === this && player.isOnline && !player.isDead &&
            (model == null || allowed(player, model.id))

        private fun show(screen: PaperDialogScreen, reopen: (() -> Unit)? = null) {
            if (!valid()) {
                if (visits.remove(viewer, this)) ArcMenus.closeDialog(player)
                return
            }
            val token = ++generation
            visible = true
            ArcMenus.openDialog(player, screen, reopen = reopen, onDismiss = {
                if (generation == token) generation++
                if (screen.id == Screens.REVIEWS || screen.id == Screens.BOARD) visible = false
            })
        }

        // Register a child during the input callback. The result replaces only that same visit.
        private fun <T> waitFor(
            id: String, future: CompletableFuture<T>?, recover: () -> Unit, write: Boolean = false, finish: (T) -> Unit,
        ) {
            fun unavailable() {
                val error = if (write) "Не удалось подтвердить запись. Обнови страницу перед повтором."
                    else "Сейчас записи недоступны. Попробуй ещё раз."
                val inspect = if (model == null) null else ({ inspect(model, 0) })
                show(Screens.notice(id, error, recover, back, inspect), recover)
            }
            if (future == null) return unavailable()
            show(Screens.notice(id, if (write) "Сохраняем…" else "Загружаем записи…"), recover)
            val token = generation
            future.whenComplete { value, failure ->
                if (closed || !plugin.isEnabled) return@whenComplete
                Tasks.scheduler.runLater(1L, Runnable {
                    if (generation != token || visits[viewer] !== this || !ArcMenus.ownsCurrentDialog(player)) return@Runnable
                    if (!valid()) {
                        retire()
                        player.sendMessage(Screens.text("Чертёж больше недоступен. Открой книгу заново."))
                        return@Runnable
                    }
                    if (failure != null) {
                        val cause = failure.cause ?: failure
                        val sql = generateSequence(cause) { it.cause }.take(8).filterIsInstance<SQLException>().firstOrNull()
                        val detail = sql?.let { " state=${it.sqlState} code=${it.errorCode}" }.orEmpty()
                        plugin.logger.warning("Furniture forum $id failed: ${cause.javaClass.simpleName}$detail")
                        unavailable()
                    } else finish(value)
                })
            }
        }

        private fun inspect(item: Model, page: Int) {
            if (valid()) preview.show(player, item.id, item.sample.clone()) { if (valid()) start(page) }
        }

        private fun reviews(page: Int) {
            val item = requireNotNull(model)
            val reload = { reviews(page) }
            waitFor(Screens.REVIEWS, store?.reviews(item.id, viewer, page), reload) { result ->
                show(Screens.reviews(item.name, result, viewer, moderator, back,
                    preview = { inspect(item, page) },
                    edit = { write(Kind.REVIEW, result.own, null, item.name, reload) },
                    manage = { manage(result.reviews, null, reload) },
                    move = ::reviews,
                ), reload)
            }
        }

        private fun board(page: Int) {
            val reload = { board(page) }
            waitFor(Screens.BOARD, store?.ideas(page), reload) { result ->
                show(Screens.ideas(result, back,
                    new = { write(Kind.IDEA, null, null, null, done = { board(0) }) },
                    read = { thread(it.id, page, 0) }, move = ::board,
                ), reload)
            }
        }

        private fun thread(id: UUID, boardPage: Int, page: Int) {
            val reload = { thread(id, boardPage, page) }
            val list = { board(boardPage) }
            waitFor(Screens.THREAD, store?.thread(id, page), reload) { data ->
                if (data == null) {
                    player.sendMessage(Screens.text("Эту идею уже удалили."))
                    list()
                    return@waitFor
                }
                show(Screens.thread(data, viewer, moderator,
                    reply = { write(Kind.REPLY, null, data.idea, Screens.text(data.idea.text), done = { thread(id, boardPage, 0) }) },
                    edit = { write(Kind.IDEA, data.idea, null, null, reload, list) },
                    remove = { confirm(data.idea, list) },
                    manage = { manage(data.replies, data.idea, reload) },
                    move = { thread(id, boardPage, it) },
                ), reload)
            }
        }

        private fun manage(page: FurniturePage, idea: FurniturePost?, reload: () -> Unit) {
            val choices = page.items.filter { if (model != null) moderator && it.author != viewer else moderator || it.author == viewer }
            if (choices.isEmpty()) return reload()
            show(Screens.posts(choices, viewer) {
                if (it.author == viewer && idea != null) write(Kind.REPLY, it, idea, Screens.text(idea.text), reload)
                else confirm(it, reload)
            })
        }

        private fun write(
            kind: Kind, old: FurniturePost?, parent: FurniturePost?, subject: Component?,
            done: () -> Unit, removed: () -> Unit = done,
            draft: Draft = Draft(old?.text.orEmpty(), old?.rating), error: String? = null,
        ) {
            fun retry(next: Draft, reason: String) = write(kind, old, parent, subject, done, removed, next, reason)
            show(Screens.form(kind, subject, draft, old != null, error,
                save = { next ->
                    if (!valid() || old != null && old.author != viewer) return@form ArcMenus.closeDialog(player)
                    if (next.text.isBlank() && next.rating == null) {
                        return@form retry(next, if (kind == Kind.REVIEW) "Поставь оценку или напиши комментарий." else "Напиши текст сообщения.")
                    }
                    val task = when (kind) {
                        Kind.REVIEW -> store?.review(requireNotNull(model).id, viewer, player.name, next.rating, next.text, old)
                        Kind.IDEA -> store?.post(viewer, player.name, next.text, null, old)
                        Kind.REPLY -> store?.post(viewer, player.name, next.text, requireNotNull(parent).id, old)
                    }
                    waitFor(Screens.EDIT, task, done, write = true) { status ->
                        when (status) {
                            FurnitureWrite.OK -> done()
                            FurnitureWrite.TOO_FAST -> retry(next, "Подожди три секунды и отправь ещё раз.")
                            FurnitureWrite.INVALID -> retry(next, "Оставь обычный текст без разметки и спецсимволов.")
                            else -> changed(done)
                        }
                    }
                },
                remove = { if (old != null) confirm(old, removed) },
            ))
        }

        private fun confirm(post: FurniturePost, done: () -> Unit) {
            show(Screens.confirm(post) confirmClick@{
                if (!valid()) return@confirmClick ArcMenus.closeDialog(player)
                waitFor(Screens.REMOVE, store?.delete(viewer, post, moderator), done, write = true) {
                    if (it == FurnitureWrite.OK) done() else changed(done)
                }
            })
        }

        private fun changed(done: () -> Unit) {
            player.sendMessage(Screens.text("Запись изменилась или недоступна. Страница обновлена."))
            done()
        }
    }

    private fun invalidate(player: Player) {
        val visit = visits.remove(player.uniqueId) ?: return
        visit.retire()
        preview.cancel(player)
    }

    @EventHandler fun inventory(event: InventoryOpenEvent) = (event.player as? Player)?.let(::invalidate) ?: Unit
    @EventHandler fun command(event: PlayerCommandPreprocessEvent) = invalidate(event.player)
    @EventHandler fun quit(event: PlayerQuitEvent) = invalidate(event.player)
    @EventHandler fun world(event: PlayerChangedWorldEvent) = invalidate(event.player)
    @EventHandler fun death(event: PlayerDeathEvent) = invalidate(event.entity)

    override fun close() {
        closed = true
        HandlerList.unregisterAll(this)
        visits.values.toList().forEach { it.retire() }
        visits.clear()
        preview.close()
        val pending = store?.closeAsync() ?: return
        (plugin as? ARC)?.retireInBackground { pending.join() }
    }
}
