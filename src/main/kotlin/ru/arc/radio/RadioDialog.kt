package ru.arc.radio

import net.kyori.adventure.text.Component
import net.kyori.adventure.text.format.TextColor
import net.kyori.adventure.text.format.TextDecoration
import org.bukkit.Bukkit
import org.bukkit.entity.Player
import ru.arc.ARC
import ru.arc.commands.arc.CommandConfig
import ru.arc.commands.arc.subcommands.RadioSubCommand
import ru.arc.commands.arc.subcommands.radioServerIds
import ru.arc.commands.arc.subcommands.resolveRadioScope
import ru.arc.gui.ArcMenus
import ru.arc.paper.menu.PaperDialogActionId
import ru.arc.paper.menu.PaperDialogBody
import ru.arc.paper.menu.PaperDialogButton
import ru.arc.paper.menu.PaperDialogClickContext
import ru.arc.paper.menu.PaperDialogInputId
import ru.arc.paper.menu.PaperDialogNavigation
import ru.arc.paper.menu.PaperDialogNumberRangeInput
import ru.arc.paper.menu.PaperDialogScreen
import ru.arc.paper.menu.PaperDialogTextInput

internal object RadioDialog {
    private val urlInput = PaperDialogInputId.of("audio_url")
    private val radiusInput = PaperDialogInputId.of("radius")
    private const val FORM = "radio.control"
    private const val WIDTH = 320
    private const val PAGE_SIZE = 10
    private const val WHITE = 0xffffff
    private const val BODY = 0xe8dfd2
    private const val BLUE = 0x92bed8
    private const val GREEN = 0x9bd48d
    private const val RED = 0xff6b61

    fun open(player: Player) {
        if (!player.hasPermission(RadioSubCommand.CONTROL)) return player.sendMessage(CommandConfig.noPermission())
        if (!ArcRadioModule.isAvailable()) return player.sendMessage(text("Радио сейчас недоступно."))
        ArcMenus.beginDialogFlow(player)
        Studio(player).form()
    }

    private enum class Picker(val screen: String, val title: String) {
        TRACK("radio.tracks", "Треки"), SERVER("radio.servers", "Сервер для эфира"), WORLD("radio.worlds", "Мир для эфира"),
    }

    private class Studio(val player: Player) {
        private var server = ARC.serverName?.takeIf(String::isNotBlank)
        private var world = player.world.name
        private var kind = if (server != null) "server" else "world"
        private var radius = minOf(32, ArcRadioModule.maxRadius())
        private var track: String? = null
        private var url = ""
        private var revision = 0L

        fun form(notice: Component? = null) {
            val active = ArcRadioModule.isBroadcasting()
            val stations = ArcRadioModule.status()
            val max = ArcRadioModule.maxRadius()
            radius = radius.coerceIn(1, max)
            val body = buildList {
                if (notice != null) add(PaperDialogBody(notice, WIDTH))
                val station = stations.firstOrNull()
                val status = if (station == null) "Сейчас в эфире тихо." else "В эфире · $station" +
                    if (stations.size > 1) "  (+${stations.size - 1})" else ""
                var summary = text(status)
                if (!active) {
                    val listeners = when (kind) {
                        "server" -> "сервер $server"
                        "world" -> "мир $world"
                        "radius" -> "вокруг вас"
                        else -> "вся сеть"
                    }
                    summary = summary.appendNewline().append(text("Слушатели · $listeners"))
                    track?.let { summary = summary.appendNewline().append(text("Выбранный трек · $it")) }
                }
                add(PaperDialogBody(summary, WIDTH))
            }

            fun control(id: String, label: String, color: Int = WHITE, action: () -> Unit) = button(id, label, color) { context ->
                url = context.text(urlInput)?.take(1024) ?: url
                context.number(radiusInput)?.takeIf { it.isFinite() }?.let { radius = it.toInt().coerceIn(1, max) }
                action()
            }
            fun scope(id: String, label: String, action: () -> Unit): PaperDialogButton {
                val selected = kind == id
                return control(id, (if (selected) "✔ " else "○ ") + label, if (selected) GREEN else WHITE, action)
            }

            val buttons = if (active) listOf(
                button("stop", "Остановить эфир", RED) {
                    val stopped = ArcRadioModule.stop()
                    form(text(if (stopped) "Эфир остановлен." else "Эфир уже закончился."))
                },
                button("refresh", "Обновить статус") { form() },
            ) else buildList {
                add(scope("network", "Вся сеть") { kind = "network"; form() })
                add(scope("server", "Один сервер ›") { picker(Picker.SERVER) })
                add(scope("world", "Один мир ›") { picker(Picker.WORLD) })
                add(scope("radius", "Вокруг меня") { kind = "radius"; form() })
                add(control("upload", "Загрузить и включить", GREEN) { start(fromUrl = true) })
                if (ArcRadioModule.trackIds().isNotEmpty()) add(control("tracks", "Выбрать трек ›") { picker(Picker.TRACK) })
                if (track != null) add(control("play", "Включить трек", GREEN) { start(fromUrl = false) })
            }
            val screen = PaperDialogScreen(
                id = FORM, title = text("Радио", BLUE), body = body, columns = 2, buttons = buttons,
                inputs = if (active) emptyList() else listOf(PaperDialogTextInput(
                    urlInput, text("Прямая HTTPS-ссылка на MP3 или WAV"), url, width = WIDTH, maxLength = 1024,
                )),
                numberInputs = if (!active && kind == "radius" && max > 1) listOf(PaperDialogNumberRangeInput(
                    radiusInput, text("Радиус в блоках"), 1f, max.toFloat(), radius.toFloat(), step = 1f, width = WIDTH,
                )) else emptyList(),
            )
            show(screen) { form() }
        }

        private fun picker(picker: Picker, requestedPage: Int = 0) {
            val options = when (picker) {
                Picker.TRACK -> ArcRadioModule.trackIds()
                Picker.SERVER -> radioServerIds().sortedBy { it != ARC.serverName }
                Picker.WORLD -> Bukkit.getWorlds().map { it.name }.sortedWith(compareBy({ it != player.world.name }, { it }))
            }
            val selected = when (picker) {
                Picker.TRACK -> track
                Picker.SERVER -> server.takeIf { kind == "server" }
                Picker.WORLD -> world.takeIf { kind == "world" }
            }
            val pages = maxOf(1, (options.size + PAGE_SIZE - 1) / PAGE_SIZE)
            val page = requestedPage.coerceIn(0, pages - 1)
            val entries = options.drop(page * PAGE_SIZE).take(PAGE_SIZE).mapIndexed { index, value ->
                val short = if (value.length <= 21) value else value.take(20) + "…"
                val label = (if (value == selected) "✔ " else "") + short
                button("choice_$index", label, if (value == selected) GREEN else WHITE, tooltip = value) {
                    when (picker) {
                        Picker.TRACK -> track = value
                        Picker.SERVER -> { kind = "server"; server = value }
                        Picker.WORLD -> { kind = "world"; world = value }
                    }
                    form()
                }
            }
            val body = when {
                entries.isEmpty() -> listOf(PaperDialogBody(text("Список пока пуст."), WIDTH))
                pages > 1 -> listOf(PaperDialogBody(text("Страница ${page + 1} из $pages"), WIDTH))
                else -> emptyList()
            }
            val screen = PaperDialogScreen(id = picker.screen, title = text(picker.title, BLUE), body = body, buttons = entries, columns = 2)
            val previous = if (page > 0) PaperDialogNavigation.previous(
                button("previous", "Предыдущая страница") { picker(picker, page - 1) }, text("Предыдущая страница"),
            ) else null
            val next = if (page + 1 < pages) PaperDialogNavigation.next(
                button("next", "Следующая страница") { picker(picker, page + 1) }, text("Следующая страница"),
            ) else null
            show(PaperDialogNavigation.bottom(screen, previous, next)) { picker(picker, page) }
        }

        private fun target(): RadioScope? {
            val argument = when (kind) { "server" -> server; "world" -> world; "radius" -> radius.toString(); else -> null }
            return resolveRadioScope(player, kind, argument) { form(text(it, RED)) }
        }

        private fun start(fromUrl: Boolean) {
            if (ArcRadioModule.isBroadcasting()) return form(text("Этот сервер уже ведёт эфир.", RED))
            val audience = target() ?: return
            if (!fromUrl) {
                val selected = track ?: return form(text("Выберите трек из каталога.", RED))
                return play(selected, audience)
            }
            if (url.isBlank()) return form(text("Вставьте прямую HTTPS-ссылку на MP3 или WAV.", RED))
            val ticket = pending("Загружаем аудио. После загрузки начнётся эфир.", cancelStart = true)
            ArcRadioModule.download(url.trim()) { result ->
                if (!current(ticket)) return@download
                result.fold(onSuccess = { id ->
                    track = id
                    val currentAudience = target() ?: return@fold
                    if (currentAudience != audience) form(text("Слушатели изменились. Проверьте охват эфира.", RED))
                    else play(id, audience)
                }, onFailure = { error -> form(text(error.message ?: "Не удалось загрузить аудио.", RED)) })
            }
        }

        private fun play(id: String, audience: RadioScope) {
            if (id !in ArcRadioModule.trackIds()) return form(text("Трек больше не доступен. Выберите другой.", RED))
            if (ArcRadioModule.isBroadcasting()) return form(text("Этот сервер уже ведёт эфир.", RED))
            val ticket = pending("Открываем трек для эфира…", cancelStart = false)
            ArcRadioModule.play(id, audience) { message -> if (current(ticket)) form(text(message)) }
        }

        private fun pending(message: String, cancelStart: Boolean): Long = show(PaperDialogScreen(
            id = FORM, title = text("Радио", BLUE), body = listOf(PaperDialogBody(text(message), WIDTH)),
            buttons = listOf(if (cancelStart) button("cancel", "Отменить запуск") { form(text("Запуск отменён.")) }
                else button("settings", "К настройкам") { form() }),
        ))

        private fun current(ticket: Long): Boolean {
            if (ticket != revision || !player.isOnline) return false
            if (player.hasPermission(RadioSubCommand.CONTROL) && ArcRadioModule.isAvailable()) return true
            ArcMenus.closeDialog(player)
            player.sendMessage(if (!player.hasPermission(RadioSubCommand.CONTROL)) CommandConfig.noPermission() else text("Радио сейчас недоступно."))
            return false
        }

        private fun show(screen: PaperDialogScreen, reopen: (() -> Unit)? = null): Long {
            val ticket = ++revision
            val guarded = screen.copy(buttons = screen.buttons.map { button ->
                button.copy(onClick = { context -> if (context.player === player && current(ticket)) button.onClick.handle(context) })
            })
            ArcMenus.openDialog(player, guarded, reopen = reopen, onDismiss = { if (revision == ticket) revision++ })
            return ticket
        }
    }

    private fun text(value: String, color: Int = BODY): Component =
        Component.text(value, TextColor.color(color)).decoration(TextDecoration.ITALIC, false)

    private fun button(id: String, label: String, color: Int = WHITE, tooltip: String = "", click: (PaperDialogClickContext) -> Unit) =
        PaperDialogButton(PaperDialogActionId.of(id), text(label, color), text(tooltip), width = 158, onClick = click)
}
