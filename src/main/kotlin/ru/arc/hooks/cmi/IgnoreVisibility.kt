package ru.arc.hooks.cmi

import com.Zrips.CMI.CMI
import com.Zrips.CMI.Containers.CMIUser
import com.Zrips.CMI.Modules.Chat.CMIChatBubble
import io.papermc.paper.event.player.AsyncChatEvent
import io.papermc.paper.event.player.PlayerTrackEntityEvent
import org.bukkit.entity.Player
import org.bukkit.event.EventHandler
import org.bukkit.event.EventPriority
import org.bukkit.event.Listener
import org.bukkit.event.player.AsyncPlayerPreLoginEvent
import org.bukkit.event.player.PlayerJoinEvent
import org.bukkit.event.player.PlayerQuitEvent
import org.bukkit.event.player.PlayerRegisterChannelEvent
import org.bukkit.plugin.Plugin
import ru.arc.core.ScheduledTask
import ru.arc.core.Tasks
import ru.arc.util.Logging
import ru.arc.xserver.playerlist.PlayerManager
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap

/** Only the main thread changes visibility and CMI user data. Chat and packets read published rules. */
internal class IgnoreVisibility(
    private val plugin: Plugin,
    private val cmi: CMI,
    private val mirror: IgnoreMirror?,
) : IgnoreSettings, Listener, AutoCloseable {
    private val sessions = mutableMapOf<UUID, Player>()
    private val views = ConcurrentHashMap<UUID, IgnoreView>()
    private val bubbles = ConcurrentHashMap<UUID, CMIChatBubble>()
    private val unlisted = mutableMapOf<UUID, MutableSet<UUID>>()
    private val pending = mutableSetOf<UUID>()
    private var packets: IgnorePacketFilter? = null
    private var maintenance: ScheduledTask? = null
    private var closed = false

    fun start() {
        plugin.server.messenger.registerOutgoingPluginChannel(plugin, CHANNEL)
        if (plugin.server.pluginManager.isPluginEnabled("packetevents")) {
            packets = IgnorePacketFilter(::entityIds, ::ignoresProfile, ::ignoresChat, views::containsKey, ::hiddenBubble).also { it.start() }
        }
        plugin.server.onlinePlayers.forEach(::join)
        var elapsed = 0
        // CMI can replace the cached set after its asynchronous login read.
        maintenance = Tasks.scheduler.runTimer(10, 20, Runnable {
            if (closed) return@Runnable
            sessions.values.forEach { refresh(it) }
            if (++elapsed % 30 == 0) {
                mirror?.retry()
                mirror?.refresh(sessions.keys)
            }
        })
    }

    @EventHandler(priority = EventPriority.MONITOR)
    fun onLogin(event: AsyncPlayerPreLoginEvent) {
        if (event.loginResult == AsyncPlayerPreLoginEvent.Result.ALLOWED) mirror?.refresh(listOf(event.uniqueId))
    }

    @EventHandler(priority = EventPriority.LOWEST)
    fun onJoin(event: PlayerJoinEvent) = join(event.player)

    internal fun join(player: Player) {
        if (closed) return
        val id = player.uniqueId
        sessions[id] = player
        refresh(player, announce = true)
        // A reconnected target is a new entity even when the ignored UUID didn't change.
        for ((viewerId, view) in views) {
            if (viewerId != id && view.rules.effective(id) != IgnoreOptions.NONE) {
                sessions[viewerId]?.let { apply(it, view.rules) }
            }
        }
    }

    @EventHandler(priority = EventPriority.MONITOR)
    fun onQuit(event: PlayerQuitEvent) {
        val player = event.player
        val id = player.uniqueId
        if (sessions[id] !== player) return
        sessions.remove(id)
        bubbles.remove(id)
        views.remove(id)
        pending.remove(id)
        unlisted.remove(id)
        unlisted.values.forEach { it.remove(id) }
        for ((viewerId, view) in views) {
            if (id in view.local) views[viewerId] = IgnoreView(view.rules, view.local - id)
        }
    }

    @EventHandler
    fun onChannel(event: PlayerRegisterChannelEvent) {
        val player = event.player
        if (event.channel == CHANNEL && sessions[player.uniqueId] === player) refresh(player, announce = true)
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    fun onChat(event: AsyncChatEvent) {
        if (views.isEmpty()) return
        val author = event.player.uniqueId
        event.viewers().removeIf { it is Player && ignoresChat(it.uniqueId, author) }
    }

    // CMI builds a separate, packet-only TextDisplay for chat. A world-only rule keeps
    // both chat and the TAB profile, so CMI's canSee check alone cannot exclude this viewer.
    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    fun onBubble(event: AsyncChatEvent) {
        val author = event.player.uniqueId
        if (views.values.none { author in it.bubbleAuthors }) return
        cmi.chatBubbleManager?.getBubble(author)?.let { bubbles[author] = it }
    }

    private fun hiddenBubble(viewer: UUID, entityId: Int): Boolean {
        val view = views[viewer] ?: return false
        // CMI 9.8.12.3 assigns the display asynchronously. These two getters only read
        // fields. Never query the CMI manager, Bukkit or locations on the packet thread.
        return view.bubbleAuthors.any { bubbles[it]?.display?.id == entityId }
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    fun onTrack(event: PlayerTrackEntityEvent) {
        val target = event.entity as? Player ?: return
        val view = views[event.player.uniqueId] ?: return
        if (target.uniqueId in view.local && view.rules.effective(target.uniqueId).world) event.isCancelled = true
    }

    override fun available(viewer: Player) = !closed && mirror != null && sessions[viewer.uniqueId] === viewer &&
        viewer.hasPermission("cmi.command.ignore") && cmi.playerManager.allUsers.containsKey(viewer.uniqueId)

    override fun configured(viewer: Player): Map<UUID, String> {
        if (!available(viewer)) return emptyMap()
        return rules(viewer.uniqueId).keys.associateWith { id ->
            sessions[id]?.name ?: PlayerManager.getPlayerData(id)?.username ?: cmi.playerManager.allUsers[id]?.name
            ?: id.toString().take(8)
        }
    }

    override fun options(viewer: Player, target: UUID) =
        if (available(viewer)) rules(viewer.uniqueId)[target] ?: IgnoreOptions.NONE else IgnoreOptions.NONE

    override fun update(viewer: Player, target: UUID, options: IgnoreOptions): Boolean {
        if (!available(viewer) || viewer.uniqueId == target) return false
        val user = cmi.playerManager.allUsers[viewer.uniqueId] ?: return false
        val current = rules(viewer.uniqueId)
        if (target == IGNORE_ALL) {
            if (options != IgnoreOptions.NONE) return false
        } else if (IGNORE_ALL in current || (target !in current && target !in sessions &&
                PlayerManager.getPlayerData(target) == null)
        ) return false
        val next = if (options == IgnoreOptions.NONE) current - target else current + (target to options)
        if (current == next) return true
        if (syncChat(user, next)) user.addForDelayedSave()
        persist(viewer.uniqueId, next)
        return true
    }

    /** Also used for an offline -p: owner and immediately before a list-confirmation click. */
    fun beforeEdit(user: CMIUser) {
        mirror?.current(user.uniqueId)?.let { syncChat(user, it) }
    }

    /** Native CMI edits change only the toggled target. Preserve unrelated custom choices. */
    fun changed(user: CMIUser) {
        if (closed) return
        val id = user.uniqueId
        val current = mirror?.current(id) ?: views[id]?.rules.orEmpty()
        val native = user.ignores.toSet() - id
        val next = current.filterValues { !it.chat }.toMutableMap()
        native.forEach { target -> next[target] = current[target]?.takeIf { it.chat } ?: IgnoreOptions.FULL }
        persist(id, next)
    }

    private fun persist(id: UUID, next: IgnoreRules) {
        mirror?.changed(id, next)
        sessions[id]?.let { apply(it, next, announce = true) }
    }

    private fun rules(id: UUID) = mirror?.current(id) ?: views[id]?.rules.orEmpty()

    private fun syncChat(user: CMIUser, rules: IgnoreRules): Boolean {
        if (user.ignores.size == rules.values.count { it.chat } && user.ignores.all { rules[it]?.chat == true }) return false
        user.ignores = rules.chatTargets().toMutableSet()
        return true
    }

    private fun refresh(player: Player, announce: Boolean = false) {
        val id = player.uniqueId
        val user = cmi.playerManager.allUsers[id]
        val network = mirror?.current(id)
        val old = views[id]?.rules.orEmpty()
        val current = when {
            network != null -> network.also { if (user != null) syncChat(user, it) }
            user == null -> {
                if (announce) pending.add(id)
                return
            }
            user.ignores.isEmpty() -> emptyMap()
            else -> (user.ignores.toSet() - id).associateWith { IgnoreOptions.FULL }
        }
        if (old != current) apply(player, current, announce = true)
        else if (announce || id in pending) send(player, current)
    }

    private fun apply(viewer: Player, rules: IgnoreRules, announce: Boolean = false) {
        val id = viewer.uniqueId
        val local = buildMap {
            if (rules.isNotEmpty()) for ((targetId, player) in sessions) {
                if (targetId == id) continue
                val choice = rules.effective(targetId)
                if (choice != IgnoreOptions.NONE) put(targetId, player.entityId)
            }
        }
        // Publish the new policy before hide/show emits removal or re-tracking packets.
        val next = IgnoreView(rules, local)
        val previous = if (rules.isEmpty()) views.remove(id) else views.put(id, next)
        for (targetId in local.keys + previous?.local.orEmpty().keys) {
            val target = sessions[targetId] ?: continue
            val old = previous?.takeIf { it.local[targetId] == target.entityId }?.rules?.effective(targetId) ?: IgnoreOptions.NONE
            val choice = rules.effective(targetId)
            if (packets != null && (choice.world || choice.chat) && !old.world && !old.chat) {
                cmi.chatBubbleManager?.getBubble(targetId)?.display?.destroy(viewer)
            }
            if (old.world != choice.world || old.tab != choice.tab) changeVisibility(viewer, target, old, choice)
        }
        if (announce) send(viewer, rules)
    }

    private fun changeVisibility(viewer: Player, target: Player, old: IgnoreOptions, next: IgnoreOptions) {
        val id = target.uniqueId
        val wasHidden = old.world && old.tab
        val hide = next.world && next.tab
        if (target.isVisibleByDefault) {
            when {
                hide && !wasHidden -> viewer.hidePlayer(plugin, target)
                wasHidden && !hide -> viewer.showPlayer(plugin, target)
                !hide && old.world != next.world && viewer.canSee(target) -> {
                    // World only: reset an existing tracker. PlayerTrackEntityEvent suppresses
                    // re-pairing while the normal Paper profile stays available to TAB.
                    viewer.hidePlayer(plugin, target)
                    viewer.showPlayer(plugin, target)
                }
            }
        }
        if (hide || !viewer.canSee(target)) return
        if (next.tab) {
            if (viewer.unlistPlayer(target)) unlisted.getOrPut(viewer.uniqueId) { mutableSetOf() }.add(id)
        } else if (unlisted[viewer.uniqueId]?.remove(id) == true) {
            viewer.listPlayer(target)
        }
    }

    private fun send(viewer: Player, rules: IgnoreRules) {
        if (CHANNEL !in viewer.listeningPluginChannels) return
        try {
            viewer.sendPluginMessage(plugin, CHANNEL, ignorePayload(rules))
            pending.remove(viewer.uniqueId)
        } catch (failure: RuntimeException) {
            if (pending.add(viewer.uniqueId)) Logging.warn("Ignore snapshot delivery failed, will retry", failure)
        }
    }

    internal fun entityIds(viewer: UUID): Set<Int> = views[viewer]?.entities.orEmpty()

    internal fun ignoresProfile(viewer: UUID, target: UUID): Boolean {
        val view = views[viewer] ?: return false
        // A world-visible player needs their skin profile even if unlisted. Exclude synthetic NPCs.
        if (viewer == target || (target !in view.rules && target !in view.local)) return false
        val choice = view.rules.effective(target)
        return choice.world && choice.tab
    }

    internal fun ignoresChat(viewer: UUID, target: UUID) =
        viewer != target && views[viewer]?.rules?.effective(target)?.chat == true

    /** Use the same applied snapshot as entity tracking, including legacy CMI and /ignore all. */
    fun blocksPvp(first: UUID, second: UUID): Boolean =
        first != second && (hidesInWorld(first, second) || hidesInWorld(second, first))

    private fun hidesInWorld(viewer: UUID, target: UUID): Boolean {
        val view = views[viewer] ?: return false
        return target in view.local && view.rules.effective(target).world
    }

    fun diagnostics() = "ignore viewers=${views.size} hidden=${views.values.sumOf { it.entities.size }} " +
        "pvp=mutual-when-hidden mirror=${mirror != null} pending=${pending.size} ${packets?.diagnostics() ?: "packets=off"}"

    override fun close() {
        if (closed) return
        closed = true
        maintenance?.cancel()
        packets?.close()
        views.keys.toList().forEach { id -> sessions[id]?.let { apply(it, emptyMap()) } }
        views.clear()
        sessions.clear()
        bubbles.clear()
        pending.clear()
        unlisted.clear()
        plugin.server.messenger.unregisterOutgoingPluginChannel(plugin, CHANNEL)
    }

    companion object {
        const val CHANNEL = "arc:ignore"
    }
}

private data class IgnoreView(val rules: IgnoreRules, val local: Map<UUID, Int>) {
    val bubbleAuthors = local.keys.filter { rules.effective(it) == WORLD_ONLY }
    val entities = local.filterKeys { rules.effective(it).world }.values.toSet()
    private companion object {
        val WORLD_ONLY = IgnoreOptions(world = true)
    }
}
