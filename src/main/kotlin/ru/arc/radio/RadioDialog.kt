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
import java.util.UUID

internal object RadioDialog {
    private val urlInput = PaperDialogInputId.of("audio_url")
    private val nameInput = PaperDialogInputId.of("station_name")
    private val radiusInput = PaperDialogInputId.of("radius")
    private const val FORM = "radio.control"
    private const val ADD = "radio.station_add"
    private const val REMOVE = "radio.station_remove"
    private const val WIDTH = 320
    private const val PAGE_SIZE = 10
    private const val MAX_URL = 1024
    private const val MAX_NAME = 32
    private const val VIOLET = 0xc4a7e7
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
        private var station: RadioStation? = null
        private var stationPickedAt: Int? = null
        private var revision = 0L
        private var visibleBroadcast: UUID? = null

        fun form(notice: Component? = null) {
            val broadcast = ArcRadioModule.broadcastId()
            visibleBroadcast = broadcast
            val active = broadcast != null
            val statusLines = ArcRadioModule.status()
            val max = ArcRadioModule.maxRadius()
            radius = radius.coerceIn(1, max)
            val body = buildList {
                val status = statusLines.firstOrNull()?.let { line ->
                    line + if (statusLines.size > 1) "  (+${statusLines.size - 1})" else ""
                } ?: "Сейчас в эфире тихо."
                var summary = when {
                    notice == null -> text(status)
                    statusLines.isEmpty() -> notice
                    else -> notice.appendNewline().append(text(status))
                }
                if (!active) {
                    val listeners = when (kind) {
                        "server" -> "сервер $server"
                        "world" -> "мир $world"
                        "radius" -> "вокруг вас"
                        else -> "вся сеть"
                    }
                    summary = summary.appendNewline().append(text("Слушатели · ")).append(text(listeners, BLUE))
                    station?.let { summary = summary.appendNewline().append(text("Станция · ${it.name}")) }
                    track?.let { summary = summary.appendNewline().append(text("Выбранный трек · $it")) }
                }
                add(PaperDialogBody(summary, WIDTH))
            }

            fun control(id: String, label: String, color: Int = WHITE, action: () -> Unit) = button(id, label, color) { context ->
                val input = context.text(urlInput)
                if (input == null || input.length > MAX_URL) return@button form(text("Проверьте ссылку.", RED))
                url = input
                if (url.trim() != station?.url) station = null
                if (kind == "radius" && max > 1) {
                    val blocks = context.number(radiusInput)
                    if (blocks == null || !blocks.isFinite() || blocks !in 1f..max.toFloat()) {
                        return@button form(text("Проверьте радиус эфира.", RED))
                    }
                    radius = blocks.toInt()
                }
                // The next dialog can appear under the second click on a station row.
                val pickedAt = stationPickedAt
                stationPickedAt = null
                if (pickedAt != null && player.ticksLived - pickedAt in 0..4 &&
                    (id == "stream" || id == "upload" || id == "play" || id == "network")
                ) return@button form()
                action()
            }
            fun scope(id: String, label: String, action: () -> Unit): PaperDialogButton {
                val selected = kind == id
                return control(id, (if (selected) "✔ " else "○ ") + label, if (selected) GREEN else WHITE, action)
            }

            val buttons = if (broadcast != null) listOf(
                button("stop", "Остановить эфир", RED) {
                    if (broadcast != ArcRadioModule.broadcastId()) return@button form(text("Эфир сменился или закончился."))
                    val stopped = ArcRadioModule.stop()
                    form(text(if (stopped) "Эфир остановлен." else "Эфир уже закончился."))
                },
                button("refresh", "Обновить статус") { form() },
            ) else buildList {
                add(control("stream", "Включить стрим", GREEN) { startStream() })
                add(control("upload", "Включить файл", GREEN) { start(fromUrl = true) })
                add(control("stations", "Избранные станции ›") { favorites() })
                add(control("add_station", "Сохранить станцию ›", VIOLET) { addStation("", url) })
                add(scope("network", "Вся сеть") { kind = "network"; form() })
                add(scope("server", "Один сервер ›") { picker(Picker.SERVER) })
                add(scope("world", "Один мир ›") { picker(Picker.WORLD) })
                add(scope("radius", "Вокруг меня") { kind = "radius"; form() })
                if (ArcRadioModule.trackIds().isNotEmpty()) add(control("tracks", "Выбрать трек ›") { picker(Picker.TRACK) })
                if (track != null) add(control("play", "Включить трек", GREEN) { start(fromUrl = false) })
            }
            val screen = PaperDialogScreen(
                id = FORM, title = text("Радио", BLUE), body = body, columns = 2, buttons = buttons,
                inputs = if (active) emptyList() else listOf(PaperDialogTextInput(
                    urlInput, text("Прямая HTTPS-ссылка на MP3-стрим или файл MP3/WAV"), url, width = WIDTH, maxLength = MAX_URL,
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
            paged(screen, page, pages) { picker(picker, it) }
        }

        private fun paged(screen: PaperDialogScreen, page: Int, pages: Int, open: (Int) -> Unit) {
            val previous = if (page > 0) PaperDialogNavigation.previous(
                button("previous", "Предыдущая страница") { open(page - 1) }, text("Предыдущая страница"),
            ) else null
            val next = if (page + 1 < pages) PaperDialogNavigation.next(
                button("next", "Следующая страница") { open(page + 1) }, text("Следующая страница"),
            ) else null
            show(PaperDialogNavigation.bottom(screen, previous, next)) { open(page) }
        }

        private fun favorites(requestedPage: Int = 0, notice: Component? = null) {
            val stations = ArcRadioModule.stations()
            val perPage = PAGE_SIZE / 2
            val pages = maxOf(1, (stations.size + perPage - 1) / perPage)
            val page = requestedPage.coerceIn(0, pages - 1)
            val body = when {
                stations.isEmpty() -> "В избранном пока нет станций."
                pages > 1 -> "Выберите станцию для пульта · ${page + 1} из $pages"
                else -> "Выберите станцию для пульта."
            }
            val buttons = buildList {
                if (stations.isEmpty()) add(button("add_station", "Добавить станцию ›", VIOLET) { addStation("", url) })
                stations.drop(page * perPage).take(perPage).forEachIndexed { index, item ->
                    val selected = station == item
                    val label = (if (selected) "✔ " else "") + item.name
                    add(button("station_$index", label, if (selected) GREEN else WHITE, item.name, width = 242) {
                        if (item !in ArcRadioModule.stations()) return@button changed(page)
                        station = item
                        url = item.url
                        stationPickedAt = player.ticksLived
                        form()
                    })
                    add(button("remove_$index", "Удалить ›", RED, "Удалить «${item.name}» из избранного", width = 96) {
                        if (item !in ArcRadioModule.stations()) return@button changed(page)
                        confirmRemoval(item, page)
                    })
                }
            }
            val screen = PaperDialogScreen(
                id = "radio.stations", title = text("Избранные станции", BLUE),
                body = listOf(PaperDialogBody(notice?.appendNewline()?.append(text(body)) ?: text(body), WIDTH)),
                buttons = buttons, columns = 2,
            )
            paged(screen, page, pages) { favorites(it) }
        }

        private fun changed(page: Int) = favorites(page, text("Список изменился. Выберите станцию заново.", RED))

        private fun addStation(name: String, link: String, error: String? = null) {
            val title = text("Добавить в избранное", BLUE)
            val hint = text("Название и ссылку увидят все ведущие сети.")
            val screen = PaperDialogScreen(
                id = ADD, title = title,
                body = listOf(PaperDialogBody(error?.let { text(it, RED).appendNewline().append(hint) } ?: hint, WIDTH)),
                inputs = listOf(
                    PaperDialogTextInput(nameInput, text("Название станции"), name, width = WIDTH, maxLength = MAX_NAME),
                    PaperDialogTextInput(urlInput, text("Прямая HTTPS-ссылка на MP3-стрим"), link, width = WIDTH, maxLength = MAX_URL),
                ),
                buttons = listOf(button("save_station", "Сохранить станцию", GREEN) { context ->
                    val enteredName = context.text(nameInput)
                    val enteredLink = context.text(urlInput)
                    if (enteredName == null || enteredName.length > MAX_NAME || enteredLink == null || enteredLink.length > MAX_URL) {
                        return@button addStation(name, link, "Проверьте название и ссылку.")
                    }
                    if (enteredName.isBlank()) return@button addStation(enteredName, enteredLink, "Введите название станции.")
                    if (enteredLink.isBlank()) return@button addStation(enteredName, enteredLink, "Вставьте ссылку на стрим.")
                    val item = RadioStation(enteredName.trim(), enteredLink.trim())
                    val ticket = saving(ADD, title, "Сохраняем станцию…")
                    ArcRadioModule.saveStation(item) { result ->
                        if (!current(ticket)) return@saveStation
                        val failure = result.exceptionOrNull()
                        if (failure != null) {
                            val reason = (failure as? RadioImportException)?.message ?: "Не удалось сохранить станцию."
                            addStation(enteredName, enteredLink, reason)
                        } else {
                            station = item
                            url = item.url
                            form(text("Станция добавлена в избранное.", GREEN))
                        }
                    }
                }),
            )
            show(screen)
        }

        private fun confirmRemoval(item: RadioStation, page: Int) {
            val title = text("Удалить станцию?", BLUE)
            val message = text("«${item.name}»", WHITE).appendNewline().append(text("Станция исчезнет из избранного у всех ведущих."))
            show(PaperDialogScreen(
                id = REMOVE, title = title, body = listOf(PaperDialogBody(message, WIDTH)),
                buttons = listOf(button("remove_station", "Удалить станцию", RED) {
                    if (item !in ArcRadioModule.stations()) return@button changed(page)
                    val ticket = saving(REMOVE, title, "Удаляем станцию…")
                    ArcRadioModule.removeStation(item) { result ->
                        if (!current(ticket)) return@removeStation
                        val failure = result.exceptionOrNull()
                        if (failure != null) {
                            favorites(page, text((failure as? RadioImportException)?.message ?: "Не удалось удалить станцию.", RED))
                        } else {
                            if (station == item) station = null
                            favorites(page, text("Станция удалена из избранного.", GREEN))
                        }
                    }
                }),
            ))
        }

        private fun saving(id: String, title: Component, message: String): Long = show(PaperDialogScreen(
            id = id, title = title, body = listOf(PaperDialogBody(text(message), WIDTH)), buttons = emptyList(),
        ))

        private fun startStream() {
            if (ArcRadioModule.isBroadcasting()) return form(text("Этот сервер уже ведёт эфир.", RED))
            if (url.isBlank()) return form(text("Вставьте прямую HTTPS-ссылку на MP3-стрим.", RED))
            val audience = target() ?: return
            val selected = station
            if (selected != null && selected !in ArcRadioModule.stations()) {
                station = null
                return form(text("Станция изменилась. Проверьте ссылку.", RED))
            }
            launch { result -> ArcRadioModule.stream(url.trim(), selected?.name, audience, result) }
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
            val ticket = show(PaperDialogScreen(
                id = FORM, title = text("Радио", BLUE),
                body = listOf(PaperDialogBody(text("Загружаем аудио. После загрузки начнётся эфир."), WIDTH)),
                buttons = listOf(button("cancel", "Отменить запуск") { form(text("Запуск отменён.")) }),
            ))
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
            launch { result -> ArcRadioModule.play(id, audience, result) }
        }

        private fun launch(start: ((String) -> Unit) -> Unit) {
            val opening = revision
            var id: UUID? = null
            var announced = false
            start { message ->
                val active = ArcRadioModule.broadcastId()
                val visible = revision == opening || (id != null && id == visibleBroadcast)
                if (visible && current(revision)) {
                    form(if (active == null) text(message, RED) else null)
                } else if (announced && active == null && player.isOnline && player.hasPermission(RadioSubCommand.CONTROL)) {
                    player.sendMessage(text("Радио · ", BLUE).append(text(message, RED)))
                }
                id = active
                announced = active != null
            }
            // The channel is reserved immediately, unless validation already replaced the form.
            if (revision == opening) {
                id = ArcRadioModule.broadcastId()
                form()
            }
        }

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
            val restore = reopen?.let { action -> { if (current(revision)) action() } }
            ArcMenus.openDialog(player, guarded, reopen = restore, onDismiss = {
                if (revision == ticket) {
                    revision++
                    visibleBroadcast = null
                }
            })
            return ticket
        }
    }

    private fun text(value: String, color: Int = BODY): Component =
        Component.text(value, TextColor.color(color)).decoration(TextDecoration.ITALIC, false)

    private fun button(id: String, label: String, color: Int = WHITE, tooltip: String = "", width: Int = 158, click: (PaperDialogClickContext) -> Unit) =
        PaperDialogButton(PaperDialogActionId.of(id), text(label, color), text(tooltip), width = width, onClick = click)
}
