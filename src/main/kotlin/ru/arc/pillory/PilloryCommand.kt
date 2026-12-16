package ru.arc.pillory

import com.Zrips.CMI.CMI
import net.kyori.adventure.text.Component
import org.bukkit.Bukkit
import org.bukkit.Server
import org.bukkit.command.Command
import org.bukkit.command.CommandSender
import org.bukkit.command.ConsoleCommandSender
import org.bukkit.command.TabExecutor
import org.bukkit.entity.Player
import org.bukkit.event.EventHandler
import org.bukkit.event.EventPriority
import org.bukkit.event.Listener
import org.bukkit.event.player.PlayerJoinEvent
import ru.arc.ARC
import ru.arc.core.PluginModule
import ru.arc.network.NetworkPlayerName
import ru.arc.origin.api.ArcOriginPillory
import ru.arc.origin.api.ArcOriginPillory.Result
import ru.arc.redis.RedisOperations
import ru.arc.xserver.playerlist.PlayerManager
import java.util.UUID

internal object PilloryModule : PluginModule, Listener {
    override val name = "Pillory"
    override val priority = 85
    private var runtime: PilloryRuntime? = null

    fun supported(server: String?) = server == "spawn" || server == "survival" || server == "parkour"

    override fun init() {
        val backend = ARC.serverName?.takeIf(::supported) ?: return
        runtime = PilloryRuntime(Bukkit.getServer(), backend, ARC.redisManager)
        if (backend != "spawn") Bukkit.getPluginManager().registerEvents(this, ARC.instance)
    }

    // Redis settings are immutable on ARC reload. Retain the replay window and pending requests.
    override fun reload() = Unit

    override fun shutdown() {
        PlayerJoinEvent.getHandlerList().unregister(this)
        runtime?.close()
        runtime = null
    }

    @EventHandler(priority = EventPriority.MONITOR)
    fun onJoin(event: PlayerJoinEvent) {
        runtime?.redirectIfActive(event.player)
    }

    fun execute(sender: CommandSender, args: List<String>, language: String) {
        runtime?.execute(sender, args, language) ?: sender.sendMessage(Component.text(unavailable(language)))
    }
}

internal object PilloryCommand : TabExecutor {
    const val PERMISSION = "arc.origin.pillory.admin"
    const val ANNOUNCE = "--announce"
    val assignments = listOf("stocks", "cage", "hanging", "dunk", "spin")
    private val actions = assignments + listOf("list", "release")

    fun permitted(sender: CommandSender) =
        sender is ConsoleCommandSender || sender is Player && sender.hasPermission(PERMISSION)

    fun shortcut(args: List<String>): NetworkPlayerName? {
        if (args.size !in 1..2 || args.size == 2 && args[1] != ANNOUNCE) return null
        return NetworkPlayerName.parseOrNull(args[0].takeUnless { it.lowercase() in actions })
    }

    override fun onCommand(sender: CommandSender, command: Command, label: String, args: Array<String>): Boolean {
        if (!permitted(sender)) return true
        val language = if ((sender as? Player)?.locale()?.language == "en") "en" else "ru"
        val words = args.filter(String::isNotBlank)
        if (!PilloryWire.validArgs(words)) {
            sender.sendMessage(Component.text(if (language == "en") "Use 1–64 characters for the reason." else "Укажите проступок в 1–64 знаках."))
        } else {
            PilloryModule.execute(sender, words, language)
        }
        return true
    }

    override fun onTabComplete(sender: CommandSender, command: Command, alias: String, args: Array<String>): List<String> {
        if (!permitted(sender)) return emptyList()
        if (args.size == 1) {
            val matches = actions.filter { it.startsWith(args[0], ignoreCase = true) }
            if (sender !is Player) return matches
            return matches + visibleNames(sender, args[0]).filterNot { it.lowercase() in actions }
        }
        if (args.size >= 2 && ANNOUNCE.startsWith(args.last())) {
            val form = args.size == 2 && sender is Player && shortcut(listOf(args[0])) != null
            val direct = args.size >= 3 && args[0].lowercase() in assignments &&
                NetworkPlayerName.parseOrNull(args[1]) != null && ANNOUNCE !in args.dropLast(1)
            if (form || direct) return listOf(ANNOUNCE)
        }
        if (args.size != 2 || args[0].lowercase() !in assignments + "release") return emptyList()
        return visibleNames(sender, args[1])
    }

    // The proxy directory contains no visibility data. Suggest only locally verified names.
    private fun visibleNames(sender: CommandSender, prefix: String): List<String> {
        return sender.server.onlinePlayers.asSequence()
            .filter { it.name.startsWith(prefix, ignoreCase = true) && visible(it, sender as? Player) }
            .map(Player::getName).sorted().toList()
    }
}

private fun visible(target: Player, viewer: Player?): Boolean {
    if (!target.isOnline || !(viewer?.canSee(target) ?: target.isVisibleByDefault)) return false
    if (target.getMetadata("vanished").any { it.asBoolean() }) return false
    val cmi = target.server.pluginManager.getPlugin("CMI") ?: return true
    if (!cmi.isEnabled) return false
    val provider = cmi as? CMI ?: return false
    return provider.isFullyLoaded && provider.playerManager?.allUsers?.get(target.uniqueId)?.isVanished == false
}

private fun unavailable(language: String) =
    if (language == "en") "No response. Check /pillory list." else "Нет ответа. Проверьте /pillory list."

/**
 * Main-thread routing. The proxy snapshot is only a hint. The target's own backend must
 * verify its current native session before Spawn receives a UUID. Only Spawn can reserve a
 * place or authorize a transfer, including when a player rejoins through a different backend.
 */
internal class PilloryRuntime(
    private val server: Server,
    private val backend: String,
    redis: RedisOperations?,
) : AutoCloseable {
    private val network = redis?.let { PilloryNetwork(it, backend, ::receive) }

    private data class Target(val id: UUID, val server: String)

    private fun find(name: NetworkPlayerName): Target? {
        server.getPlayerExact(name.value)?.let { return Target(it.uniqueId, backend) }
        return PlayerManager.findByName(name.value)
            ?.takeIf { it.server != backend && PilloryModule.supported(it.server) }
            ?.let { Target(it.uuid, it.server) }
    }

    fun execute(sender: CommandSender, args: List<String>, language: String) {
        val shortcut = PilloryCommand.shortcut(args)
        if (sender is Player && shortcut != null) {
            // Show the typed name even for absent or hidden players. Never reveal a directory match.
            val original = find(shortcut)?.id
            PilloryAssignDialog(sender, shortcut, language) { submitted ->
                submit(sender, submitted, language, find(shortcut)?.takeIf { it.id == original })
            }.open(announce = args.size == 2)
            return
        }
        val name = NetworkPlayerName.parseOrNull(args.getOrNull(1))
            ?.takeIf { args.first().lowercase() in PilloryCommand.assignments }
        submit(sender, args, language, name?.let(::find))
    }

    private fun submit(sender: CommandSender, args: List<String>, language: String, candidate: Target?) {
        val request = PilloryPacket(
            origin = backend,
            destination = candidate?.server ?: "spawn",
            action = if (candidate == null) PilloryAction.EXECUTE else PilloryAction.TARGET,
            playerId = candidate?.id?.toString(),
            actor = if (sender is Player) sender.name else "CONSOLE",
            language = language,
            args = args,
        )
        route(request) { result ->
            if (sender is Player && !current(sender)) return@route
            if (PilloryCommand.permitted(sender)) sender.sendMessage(Component.text(result?.message() ?: unavailable(language)))
        }
    }

    fun redirectIfActive(player: Player, attempt: Int = 0) {
        val link = network ?: return
        if (backend == "spawn" || !current(player)) return
        val query = PilloryPacket(backend, "spawn", PilloryAction.ACTIVE, playerId = player.uniqueId.toString())
        link.request(query) { result ->
            if (!current(player)) return@request
            if (result != null) {
                if (!result.transfer()) return@request
                if (ARC.pluginMessenger?.sendPlayerToServer(player, "spawn") == true) return@request
            }
            // Never reuse a previous reservation: the sentence can expire or be released during backoff.
            link.retryActive(attempt) { redirectIfActive(player, attempt + 1) }
        }
    }

    private fun current(player: Player) = player.isOnline && server.getPlayer(player.uniqueId) === player

    private fun route(request: PilloryPacket, complete: (Result?) -> Unit) {
        if (request.destination == backend) receive(request, complete)
        else network?.request(request, complete) ?: complete(null)
    }

    private fun receive(request: PilloryPacket, complete: (Result?) -> Unit) {
        val id = request.playerId?.let(UUID::fromString)
        if (request.action == PilloryAction.TARGET) {
            val target = id?.let(server::getPlayer)?.takeIf {
                it.name.equals(request.args[1], ignoreCase = true) && visible(it, server.getPlayerExact(request.actor))
            }
            val args = request.args.toMutableList()
            if (target != null) args[1] = target.name
            val verified = request.copy(
                id = UUID.randomUUID().toString(), origin = backend, destination = "spawn",
                action = PilloryAction.EXECUTE, args = args, playerId = target?.uniqueId?.toString(),
            )
            route(verified) { result ->
                if (target != null && result?.transfer() == true) redirectIfActive(target)
                complete(result?.let { Result(false, it.message()) })
            }
            return
        }
        check(backend == "spawn")
        val service = server.servicesManager.load(ArcOriginPillory::class.java)
        complete(when {
            service == null -> null
            request.action == PilloryAction.ACTIVE -> Result(service.active(requireNotNull(id)), "")
            else -> service.execute(request.actor, request.language, request.args.toTypedArray(), id)
        })
    }

    override fun close() {
        network?.close()
    }
}
