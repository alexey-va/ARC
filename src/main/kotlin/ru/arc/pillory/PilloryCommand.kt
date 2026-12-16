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
        start(Bukkit.getServer(), backend, ARC.redisManager)
        if (backend != "spawn") Bukkit.getPluginManager().registerEvents(this, ARC.instance)
    }

    fun start(server: Server, backend: String, redis: RedisOperations?) {
        runtime = PilloryRuntime(server, backend, redis).also { it.directory?.start(server) }
    }

    fun remotePlayers() = runtime?.directory?.players().orEmpty()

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

    private fun visibleNames(sender: CommandSender, prefix: String): List<String> {
        val server = sender.server
        val local = server.onlinePlayers.asSequence()
            .filter { it.name.startsWith(prefix, ignoreCase = true) && visible(it, sender as? Player) }
            .map(Player::getName)
        // A hidden local session supersedes any previous backend's still-live lease.
        val remote = PilloryModule.remotePlayers().asSequence()
            .filter { it.name.startsWith(prefix, ignoreCase = true) }
            .filter { server.getPlayer(it.id) == null && server.getPlayerExact(it.name) == null }
            .map { it.name }
        return (local + remote).distinctBy { it.lowercase() }.sorted().toList()
    }
}

internal fun visible(target: Player, viewer: Player?): Boolean {
    if (!target.isOnline || !(viewer?.canSee(target) ?: target.isVisibleByDefault)) return false
    if (target.getMetadata("vanished").any { it.asBoolean() }) return false
    val cmi = target.server.pluginManager.getPlugin("CMI") ?: return true
    if (!cmi.isEnabled) return false
    val provider = cmi as? CMI ?: return false
    return provider.isFullyLoaded && provider.playerManager?.allUsers?.get(target.uniqueId)?.isVanished == false
}

// An available, empty TARGET reply means this backend found no session and never ran EXECUTE.
// Normal service replies are kept distinct from this acknowledgement, even for empty translations.
private val NO_SESSION = Result(false, "")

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

    val directory = redis?.let { PilloryDirectory(it, backend) }

    private fun find(name: NetworkPlayerName): PilloryTarget? {
        server.getPlayerExact(name.value)?.let { return PilloryTarget(it.uniqueId, it.name, backend) }
        val proxy = PlayerManager.findByName(name.value)
        val current = directory?.players()?.singleOrNull { it.name.equals(name.value, ignoreCase = true) }
        // A fresh backend can precede the proxy's next update. Never substitute a different UUID.
        if (current != null) return current.takeIf { proxy == null || proxy.uuid == it.id }
        return proxy?.takeIf { it.server != backend && PilloryModule.supported(it.server) }
            ?.let { PilloryTarget(it.uuid, it.username, it.server) }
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

    private fun submit(sender: CommandSender, args: List<String>, language: String, candidate: PilloryTarget?) {
        val request = PilloryPacket(
            origin = backend,
            destination = candidate?.server ?: "spawn",
            action = if (candidate == null) PilloryAction.EXECUTE else PilloryAction.TARGET,
            playerId = candidate?.id?.toString(),
            actor = if (sender is Player) sender.name else "CONSOLE",
            language = language,
            args = args,
        )
        val alternate = candidate?.let { target ->
            PlayerManager.getPlayerData(target.id)?.takeIf {
                it.username.equals(target.name, ignoreCase = true) && it.server != target.server && PilloryModule.supported(it.server)
            }?.server
        }
        send(sender, request, alternate)
    }

    private fun send(sender: CommandSender, request: PilloryPacket, alternate: String?) {
        route(request) { result ->
            if (sender is Player && !current(sender) || !PilloryCommand.permitted(sender)) return@route
            if (request.action != PilloryAction.TARGET || result != NO_SESSION) {
                sender.sendMessage(Component.text(result?.message() ?: unavailable(request.language)))
                return@route
            }
            // Only a confirmed miss may consume the second address. Keep the UUID and original
            // deadline. With no address left, ask Spawn for the normal unresolved-player response.
            send(sender, request.copy(
                id = UUID.randomUUID().toString(), destination = alternate ?: "spawn",
                action = if (alternate != null) PilloryAction.TARGET else PilloryAction.EXECUTE,
                playerId = request.playerId.takeIf { alternate != null },
            ), null)
        }
    }

    fun redirectIfActive(player: Player, attempt: Int = 0, pendingTransfer: Boolean = false) {
        val link = network ?: return
        if (backend == "spawn" || !current(player)) return
        val query = PilloryPacket(backend, "spawn", PilloryAction.ACTIVE, playerId = player.uniqueId.toString())
        link.request(query) { result ->
            if (!current(player)) return@request
            if (result != null) {
                if (!result.transfer()) return@request
                ARC.pluginMessenger?.sendPlayerToServer(player, "spawn")
            }
            // Connect acknowledges only the local send. Recheck the same session and ask Spawn
            // for a fresh decision before every retry, including after a rejoin.
            if (pendingTransfer) link.retryTransfer(attempt) { redirectIfActive(player, attempt + 1, true) }
            else link.retryActive(attempt) { redirectIfActive(player, attempt + 1) }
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
            val session = id?.let(server::getPlayer)
            if (session == null && server.getPlayerExact(request.args[1]) == null) {
                complete(NO_SESSION)
                return
            }
            val target = session?.takeIf {
                it.name.equals(request.args[1], ignoreCase = true) && visible(it, server.getPlayerExact(request.actor))
            }
            val args = request.args.toMutableList()
            if (target != null) args[1] = target.name
            val verified = request.copy(
                id = UUID.randomUUID().toString(), origin = backend, destination = "spawn",
                action = PilloryAction.EXECUTE, args = args, playerId = target?.uniqueId?.toString(),
            )
            route(verified) { result ->
                if (target != null && result?.transfer() == true) redirectIfActive(target, pendingTransfer = true)
                complete(result?.let { Result(false, it.message().ifEmpty { unavailable(request.language) }) })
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
        directory?.close()
        network?.close()
    }
}
