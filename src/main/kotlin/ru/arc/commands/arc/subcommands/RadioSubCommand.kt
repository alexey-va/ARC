package ru.arc.commands.arc.subcommands

import net.kyori.adventure.text.Component
import net.kyori.adventure.text.format.NamedTextColor
import net.kyori.adventure.text.minimessage.tag.resolver.Placeholder
import org.bukkit.Bukkit
import org.bukkit.command.CommandSender
import org.bukkit.entity.Player
import ru.arc.ARC
import ru.arc.commands.arc.CommandConfig
import ru.arc.commands.arc.SubCommand
import ru.arc.commands.arc.tabComplete
import ru.arc.radio.ArcRadioModule
import ru.arc.radio.RadioDialog
import ru.arc.radio.RadioScope

internal object RadioSubCommand : SubCommand {
    override val configKey = "radio"
    override val defaultDescription = "Слушать радио через Simple Voice Chat"
    override val defaultUsage = "/arc radio"

    const val CONTROL = "arc.radio.control"
    private val controls = listOf("play", "stop", "list")
    private val playerActions = listOf("mute", "unmute")

    override fun isAvailable(): Boolean = ArcRadioModule.isAvailable()

    override fun execute(sender: CommandSender, args: Array<String>): Boolean {
        val action = args.firstOrNull()?.lowercase()
        if (args.isEmpty() && sender is Player && sender.hasPermission(CONTROL)) {
            RadioDialog.open(sender)
        } else if (action in controls && !sender.hasPermission(CONTROL)) {
            sender.sendMessage(CommandConfig.noPermission())
        } else if (action == "play") {
            play(sender, args)
        } else if (args.size != 1) {
            if (action in controls || action in playerActions || action == "status") {
                sender.sendMessage(CommandConfig.usage("/arc $name $action"))
            } else showHelp(sender)
        } else when (action) {
            "status" -> {
                val lines = ArcRadioModule.status()
                sender.reply(lines.firstOrNull() ?: "Сейчас в эфире тихо.", lines.drop(1))
            }
            "mute", "unmute" -> {
                val player = requirePlayer(sender) ?: return true
                val muted = action == "mute"
                ArcRadioModule.setMuted(player.uniqueId, muted)
                sender.reply(if (muted) "Вы выключили звук радио." else "Вы включили звук радио.")
            }
            "list" -> {
                val tracks = ArcRadioModule.trackIds()
                if (tracks.isEmpty()) sender.reply("Каталог треков пуст.", listOf("Папка — plugins/ARC/radio-tracks/"))
                else sender.reply("Треки этого сервера", tracks)
            }
            "stop" -> sender.reply(if (ArcRadioModule.stop()) "Эфир остановлен." else "Этот сервер сейчас не ведёт эфир.")
            else -> showHelp(sender)
        }
        return true
    }

    private fun play(sender: CommandSender, args: Array<String>) {
        if (args.size !in 3..4 || args[1].isBlank()) return showPlayUsage(sender)
        val scope = resolveRadioScope(sender, args[2], args.getOrNull(3)) { sender.reply(it) } ?: return
        ArcRadioModule.play(args[1], scope) { sender.reply(it) }
    }

    private fun showHelp(sender: CommandSender) {
        val lines = buildList {
            add("/arc $name status — что в эфире")
            if (sender is Player) {
                add("/arc $name mute — выключить звук")
                add("/arc $name unmute — включить звук")
                add("Громкость — в категории «Радио».")
            }
            if (sender.hasPermission(CONTROL)) {
                add("/arc $name list | stop")
                add("/arc $name play <трек> <охват>")
            }
        }
        sender.reply("Для звука нужен мод Simple Voice Chat.", lines)
    }

    private fun showPlayUsage(sender: CommandSender) {
        val scopes = buildList {
            add("network — вся сеть")
            add("server [id] — один сервер")
            add("world [имя] — один мир")
            if (sender is Player) add("radius <блоки> — вокруг вас")
        }
        sender.reply("/arc $name play <трек> <охват>", scopes)
    }

    private fun CommandSender.reply(message: String, lines: List<String> = emptyList()) {
        val header = CommandConfig.get(
            "radio.feedback", "<#92bed8>Радио <dark_gray>· <white><message>", Placeholder.unparsed("message", message),
        )
        val text = Component.text().append(header)
        for (line in lines) text.appendNewline().append(Component.text("  $line", NamedTextColor.GRAY))
        sendMessage(text.build())
    }

    override fun tabComplete(sender: CommandSender, args: Array<String>): List<String> {
        if (args.isEmpty()) return emptyList()
        val choices = if (args.size == 1) buildList {
            add("status")
            if (sender is Player) addAll(playerActions)
            if (sender.hasPermission(CONTROL)) addAll(controls)
        } else if (args[0].equals("play", ignoreCase = true) && sender.hasPermission(CONTROL)) {
            when (args.size) {
                2 -> ArcRadioModule.trackIds()
                3 -> if (sender is Player) listOf("network", "server", "world", "radius") else listOf("network", "server", "world")
                4 -> when (args[2].lowercase()) {
                    "server" -> radioServerIds()
                    "world" -> Bukkit.getWorlds().map { it.name }
                    "radius" -> if (sender is Player) {
                        val max = ArcRadioModule.maxRadius()
                        listOf(16, 32, 64, max).distinct().filter { it in 1..max }.map { it.toString() }
                    } else emptyList()
                    else -> emptyList()
                }
                else -> emptyList()
            }
        } else emptyList()
        return choices.tabComplete(args.last())
    }
}

internal fun radioServerIds(): List<String> =
    (ArcRadioModule.serverIds() + listOfNotNull(ARC.serverName?.takeIf(String::isNotBlank))).sorted()

internal fun resolveRadioScope(sender: CommandSender, kind: String, target: String?, onError: (String) -> Unit): RadioScope? {
    fun reject(message: String): Nothing? { onError(message); return null }

    return when (kind.lowercase()) {
        "network" -> if (target == null) RadioScope.Network else reject("После network не нужны аргументы.")
        "server" -> {
            val id = if (target == null) {
                ARC.serverName?.takeIf(String::isNotBlank) ?: return reject("Имя этого сервера не настроено.")
            } else {
                radioServerIds().firstOrNull { it.equals(target, ignoreCase = true) }
                    ?: return reject("Такого сервера нет в списке радио.")
            }
            RadioScope.Server(id)
        }
        "world" -> {
            val world = if (target == null) {
                (sender as? Player)?.world ?: return reject("Укажите имя мира после world.")
            } else {
                Bukkit.getWorld(target) ?: return reject("Мир с таким именем здесь не загружен.")
            }
            RadioScope.World(world.uid, world.name)
        }
        "radius" -> {
            val player = sender as? Player ?: return reject("Радиус отсчитывается от игрока.")
            val max = ArcRadioModule.maxRadius()
            val blocks = target?.toIntOrNull()
            if (blocks == null || blocks !in 1..max) return reject("Укажите радиус от 1 до $max бл.")
            RadioScope.Radius(player.uniqueId, blocks)
        }
        else -> reject("Выберите network, server, world или radius.")
    }
}
