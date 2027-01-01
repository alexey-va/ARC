package ru.arc.hooks.elitemobs

import com.magmaguy.elitemobs.api.DungeonCompleteEvent
import com.magmaguy.elitemobs.instanced.MatchInstance
import com.magmaguy.elitemobs.api.DungeonStartEvent
import com.magmaguy.elitemobs.api.EliteMobDeathEvent
import com.magmaguy.elitemobs.mobconstructor.custombosses.CustomBossEntity
import net.kyori.adventure.title.Title
import org.bukkit.Bukkit
import org.bukkit.GameMode
import org.bukkit.Location
import org.bukkit.Material
import org.bukkit.NamespacedKey
import org.bukkit.persistence.PersistentDataType
import org.bukkit.World
import org.bukkit.entity.Player
import org.bukkit.event.EventHandler
import org.bukkit.event.EventPriority
import org.bukkit.event.Listener
import org.bukkit.event.entity.PlayerDeathEvent
import org.bukkit.event.entity.EntityDamageByEntityEvent
import org.bukkit.entity.Projectile
import net.kyori.adventure.text.Component
import net.kyori.adventure.text.format.TextDecoration
import ru.arc.paper.playerstate.NativePaperPlayerDataPersistence
import ru.arc.paper.playerstate.PaperPlayerDataPersistence
import ru.arc.logging.ArcLogging as Logging
import org.bukkit.event.player.PlayerChangedWorldEvent
import org.bukkit.event.player.PlayerJoinEvent
import org.bukkit.event.player.PlayerQuitEvent
import org.bukkit.event.player.PlayerTeleportEvent
import org.bukkit.event.player.PlayerCommandPreprocessEvent
import ru.arc.config.Config
import ru.arc.config.ConfigManager
import ru.arc.core.LifecycleTaskScope
import ru.arc.paper.audience.NativePaperAudienceEffects
import ru.arc.paper.audience.PaperAudienceEffects
import ru.arc.paper.api.ArcSidebarHandle
import ru.arc.dungeons.api.ArcDungeonNavigation
import ru.arc.dungeons.menu.DungeonsMenus
import java.time.Duration
import java.util.UUID

internal const val OPEN_EXIT_COMMAND = "elitemobs:em spawntp"

/**
 * Voluntary continuation stays in an existing world/run. Native EliteMobs owns arrival,
 * match progress and exits. PDC survives ordinary-world reloads; an instance token does not.
 */
internal class EMDungeonQol(
    private val config: Config = ConfigManager.of(ru.arc.dungeons.ArcDungeonsPlugin.instance.legacyDataPath, "modules/elitemobs.yml"),
    private val resolve: (World) -> DungeonVisit? = NativeDungeonVisits()::resolve,
    private val safe: (Location) -> Boolean = ::safeDungeonCheckpoint,
    private val audience: PaperAudienceEffects = NativePaperAudienceEffects,
    private val clock: () -> Long = System::currentTimeMillis,
    internal val teleporter: EMCheckpointTeleporter = EMCheckpointTeleporter(),
    private val move: (Player, Location, Boolean) -> Boolean = teleporter::teleport,
    private val persistence: PaperPlayerDataPersistence = NativePaperPlayerDataPersistence,
    private val openPortal: (Player, () -> Unit) -> Unit = { player, action ->
        val navigation = requireNotNull(Bukkit.getServicesManager().load(ArcDungeonNavigation::class.java)) {
            "ARC dungeon navigation service is unavailable"
        }
        navigation.openPortal(player, Runnable { action() })
    },
    private val returnMove: (Player, Location) -> Unit = { player, destination ->
        com.magmaguy.elitemobs.api.PlayerTeleportEvent.teleportPlayer(player, destination)
    },
    private val travelToShops: (Player, DungeonDestination) -> Boolean = { player, destination ->
        Bukkit.getServicesManager().load(ArcDungeonNavigation::class.java)?.teleport(
            player,
            destination.server,
            destination.world,
            destination.x,
            destination.y,
            destination.z,
            destination.yaw,
            destination.pitch,
        ) == true
    },
    private val leaveWormholeWorld: (Player, World) -> Unit = NativeWormholeCooldowns()::leftWorld,
    private val inMatch: (Player) -> Boolean = { MatchInstance.getAnyPlayerInstance(it) != null },
    sidebar: ArcSidebarHandle? = null,
    internal val portable: Boolean = false,
) : Listener, AutoCloseable {
    private val scoreboardPreferenceKey = NamespacedKey("arc", "dungeon_scoreboard_enabled")
    internal val scoreboard = DungeonScoreboard(this, sidebar, enabled = ::scoreboardEnabled)
    private val actionBarLocalization = EliteMobsActionBarPackets.create()
    private var questCompass: QuestCompass? = null
    private val checkpoints = DungeonCheckpointStore()
    private val tasks = LifecycleTaskScope()
    private val combatUntil = mutableMapOf<UUID, Long>()
    private val lastHint = mutableMapOf<UUID, Long>()
    private val lastSave = mutableMapOf<UUID, Long>()
    private val pending = mutableMapOf<UUID, UUID>()
    internal val pendingPortals get() = pending.size
    internal val supplies by lazy { DungeonSupplyShop(
        offers = { DEFAULT_SUPPLY_OFFERS.filter { config.bool("dungeon-qol.shop.stock.${it.id}.enabled", true) }.map {
            it.copy(amount = config.integer("dungeon-qol.shop.stock.${it.id}.amount", it.amount),
                price = config.double("dungeon-qol.shop.stock.${it.id}.price", it.price))
        } }, current = ::supplyView,
    ) }
    internal val parties = DungeonParties()
    internal val skillBoosts by lazy { DungeonSkillXpBoosts(offers = {
        DEFAULT_SKILL_XP_BOOSTS.filter { config.bool("dungeon-qol.skill-xp-boosts.${it.id}.enabled", true) }.map {
            it.copy(
                duration = Duration.ofMinutes(config.integer("dungeon-qol.skill-xp-boosts.${it.id}.minutes", it.duration.toMinutes().toInt()).toLong()),
                price = config.double("dungeon-qol.skill-xp-boosts.${it.id}.price", it.price),
            )
        }
    }) }
    private val menus by lazy { DungeonSaveMenus(this) }
    internal val progression get() = ru.arc.dungeons.ArcDungeonsPlugin.instance.progression
    private val bestiaryRuntime = lazy { DungeonBestiary(this) }
    internal val bestiary get() = bestiaryRuntime.value
    private var closed = false
    private var autosavesStarted = false
    private val autosaveIntervalKey = NamespacedKey("arc", "dungeon_autosave_seconds")

    private val enabled get() = config.bool("dungeon-qol.enabled", true)
    private val ttl get() = config.integer("dungeon-qol.resume-hours", 72).coerceIn(1, 720) * 3_600_000L

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    fun rememberDeparture(event: PlayerTeleportEvent) {
        if (!enabled || event.isCancelled || event.player.isDead || event.from.world.uid == event.to.world.uid) return
        remember(event.player, event.from)
    }

    @EventHandler(priority = EventPriority.MONITOR)
    fun rememberLogout(event: PlayerQuitEvent) {
        if (bestiaryRuntime.isInitialized()) bestiary.forget(event.player.uniqueId)
        scoreboard.remove(event.player.uniqueId)
        if (enabled) remember(event.player, event.player.location)
        combatUntil.remove(event.player.uniqueId)
        lastHint.remove(event.player.uniqueId)
        lastSave.remove(event.player.uniqueId)
        pending.remove(event.player.uniqueId)
    }

    @EventHandler(priority = EventPriority.MONITOR)
    fun cancelTravelOnDeath(event: PlayerDeathEvent) {
        pending.remove(event.entity.uniqueId)
    }

    @EventHandler(priority = EventPriority.MONITOR)
    fun recordBestiaryVictory(event: EliteMobDeathEvent) {
        if (!enabled || closed) return
        val boss = event.eliteEntity as? CustomBossEntity ?: return
        if (boss.damagers.isEmpty()) return
        val world = boss.location?.world ?: return
        val visit = resolve(world) ?: run {
            if (portable) return
            val secondary = nativeSecondaryDungeonVisit(world) ?: return
            // Primis also hosts an arena in its story world. Keep match players out of adventure credit.
            val members = boss.damagers.keys.filterNot { inMatch(it) }.mapTo(mutableSetOf()) { it.uniqueId }
            if (members.isEmpty()) return
            secondary.copy(members = members)
        }
        bestiary.defeated(boss, visit)
    }

    @EventHandler(priority = EventPriority.MONITOR)
    fun entered(event: PlayerChangedWorldEvent) {
        scoreboard.remove(event.player.uniqueId)
        if (!enabled) return
        val player = event.player
        val world = player.world
        pending.remove(player.uniqueId)
        if (resolve(event.from)?.instanced == false) leaveWormholeWorld(player, event.from)
        // Native admission owns the arrival point. Offer continuation only after entry.
        tasks.runLater(30L) {
            if (!enabled || !player.isOnline || player.world.uid != world.uid) return@runLater
            val visit = resolve(world) ?: return@runLater
            if (!member(player, visit)) return@runLater
            if (visit.contentId != null) bestiary.preload(player.uniqueId)
            if (visit.waiting) show(player, "entry", "<gold>Готовы к данжу?", "<white>Shift + F <gray>— меню данжа")
            else if (continuation(player) != null) show(player, "continue-entry", "<gold>Вы в данже", "<white>Shift + F <gray>→</gray> <green>Продолжить с места выхода")
            else show(player, "open-entry", "<gold>Вы в данже", "<white>Shift + F <gray>— меню данжа")
        }
    }

    @EventHandler(priority = EventPriority.MONITOR)
    fun joined(event: PlayerJoinEvent) {
        if (!enabled || closed) return
        val player = event.player
        val worldId = player.world.uid
        tasks.runLater(1L) {
            if (!enabled || closed || !player.isOnline || player.world.uid != worldId) return@runLater
            val visit = resolve(player.world) ?: return@runLater
            if (visit.contentId != null && member(player, visit)) bestiary.preload(player.uniqueId)
        }
    }

    @EventHandler(priority = EventPriority.MONITOR)
    fun started(event: DungeonStartEvent) {
        if (!enabled) return
        event.dungeonInstance.players.forEach { player ->
            val visit = resolve(player.world)
            if (visit?.contentId != null && member(player, visit)) bestiary.preload(player.uniqueId)
            show(player, "started", "<gold>Данж начался", "<white>Shift + F <gray>— меню данжа")
        }
    }

    @EventHandler(priority = EventPriority.MONITOR)
    fun completed(event: DungeonCompleteEvent) {
        val instance = event.dungeonInstance
        val players = instance.participants.toList()
        players.forEach { checkpoints.forget(it.persistentDataContainer, instance.world.uid) }
        if (!enabled) return
        tasks.runLater(60L) {
            players.filter { it.isOnline && it.world == instance.world }.forEach { player ->
                show(player, "complete", "<green>Данж пройден", "<white>Заберите добычу <gray>·</gray> <white>Shift + F <gray>— меню")
                audience.sendMessage(player, config.component("dungeon-qol.messages.complete",
                    "<gold>Данж</gold> <gray>·</gray> <white>Заберите добычу.</white> <click:run_command:'/dungeon quit'><green>[Выйти из данжа]</green></click>"))
            }
        }
    }

    private fun remember(player: Player, location: Location) {
        if (!config.bool("dungeon-qol.resume-enabled", true) || player.isDead || player.gameMode == GameMode.SPECTATOR) return
        val visit = resolve(location.world) ?: return
        // Native quit removes membership before emitting its departure teleport.
        // Recording that position grants no admission: resume/travel recheck membership.
        // A successful open-world exit must replace the old point even just after combat.
        if (!visit.canResume || (visit.instanced && inCombat(player)) || !safe(location)) return
        checkpoints.remember(player.persistentDataContainer, location, visit.run, clock(), ttl)
    }

    private fun show(player: Player, key: String, title: String, subtitle: String) {
        if (!config.bool("dungeon-qol.titles-enabled", true)) return
        audience.showTitle(player, Title.title(config.component("dungeon-qol.titles.$key.title", title),
            config.component("dungeon-qol.titles.$key.subtitle", subtitle),
            Title.Times.times(Duration.ofMillis(250), Duration.ofSeconds(4), Duration.ofMillis(500))))
    }

    internal fun text(key: String, fallback: String, vararg values: Pair<String, Component>): Component =
        config.component("dungeon-qol.$key", fallback) { values.forEach { (name, value) -> tag(name, value) } }
            .decoration(TextDecoration.ITALIC, false)

    internal fun context(player: Player): Component {
        val visit = current(player, includeSecondary = true) ?: return outside()
        val lore = visit.lore.filter { it.isNotBlank() }.take(8).joinToString("\n")
        val description = if (lore.isBlank()) text("context.fallback", "<#e8dfd2>Продвигайтесь осторожно, проверяйте боковые проходы и пополняйте припасы перед сильными противниками.")
            else net.kyori.adventure.text.serializer.legacy.LegacyComponentSerializer.legacyAmpersand().deserialize(lore.replace('§', '&'))
        val key = visit.contentId?.takeIf { it.matches(Regex("[a-zA-Z0-9_-]+")) } ?: "unknown"
        return text("context.$key.body", "<description>", "description" to description)
    }

    internal fun canConfigureAutosaves(): Boolean = config.bool("dungeon-qol.saves.autosave-enabled", true)

    internal fun autosaveSeconds(player: Player): Int {
        if (!canConfigureAutosaves()) return 0
        return player.persistentDataContainer.get(autosaveIntervalKey, PersistentDataType.INTEGER)
            ?.takeIf { it in DUNGEON_AUTOSAVE_INTERVALS }
            ?: config.integer("dungeon-qol.saves.autosave-seconds", 120).coerceIn(30, 600)
    }

    internal fun setAutosaveSeconds(player: Player, seconds: Int): DungeonSaveEdit {
        if (seconds !in DUNGEON_AUTOSAVE_INTERVALS || !canConfigureAutosaves())
            return DungeonSaveEdit(false, text("saves.settings.unavailable", "<#e8dfd2>Настройка автосохранения сейчас недоступна."))
        val data = player.persistentDataContainer
        val previous = data.get(autosaveIntervalKey, PersistentDataType.INTEGER)
        if (previous == seconds) return DungeonSaveEdit(true, Component.empty())
        data.set(autosaveIntervalKey, PersistentDataType.INTEGER, seconds)
        if (persist(player)) return DungeonSaveEdit(true, Component.empty())
        if (previous == null) data.remove(autosaveIntervalKey) else data.set(autosaveIntervalKey, PersistentDataType.INTEGER, previous)
        return DungeonSaveEdit(false, text("saves.messages.write-failed", "<red>Не удалось сохранить настройку. Повторите попытку позже."))
    }

    internal fun scoreboardEnabled(player: Player): Boolean =
        player.persistentDataContainer.get(scoreboardPreferenceKey, PersistentDataType.BYTE)?.toInt() != 0

    internal fun setScoreboardEnabled(player: Player, enabled: Boolean): DungeonSaveEdit {
        val data = player.persistentDataContainer
        val previous = data.get(scoreboardPreferenceKey, PersistentDataType.BYTE)
        val value = if (enabled) 1.toByte() else 0.toByte()
        if (previous == value || (previous == null && enabled)) return DungeonSaveEdit(true, Component.empty())
        data.set(scoreboardPreferenceKey, PersistentDataType.BYTE, value)
        if (persist(player)) {
            if (enabled) scoreboard.refresh(listOf(player)) else scoreboard.remove(player.uniqueId)
            return DungeonSaveEdit(true, Component.empty())
        }
        if (previous == null) data.remove(scoreboardPreferenceKey) else data.set(scoreboardPreferenceKey, PersistentDataType.BYTE, previous)
        return DungeonSaveEdit(false, text("saves.messages.write-failed", "<red>Не удалось сохранить настройку. Повторите попытку позже."))
    }

    internal fun autosaveDescription(player: Player): Component {
        if (autosaveSeconds(player) == 0) return text("saves.dialog.autosaves-disabled", "<#e8dfd2>Автосохранения отключены. Ручные точки доступны через «Сохранить здесь».")
        return text("saves.dialog.autosaves", "<#e8dfd2>Автосохранение запоминает вашу позицию, а не добычу или состояние монстров.<newline><#e8dfd2>Проверка каждые 20 секунд: первая безопасная точка, затем не чаще раза в <seconds> секунд и после перемещения хотя бы на 8 блоков. Нужно стоять на безопасной поверхности, без полёта и транспорта, не гореть и 15 секунд не участвовать в бою.<newline>Хранятся 3 последние автоточки и до 5 ручных. Смерть их не удаляет. Точки действуют <hours> ч.; в новом инстансе места прошлого прохождения недоступны.",
            "seconds" to Component.text(autosaveSeconds(player)),
            "hours" to Component.text(ttl / 3_600_000))
    }

    private fun member(player: Player, visit: DungeonVisit): Boolean =
        visit.members?.contains(player.uniqueId) != false

    private fun secondaryVisit(player: Player): DungeonVisit? {
        if (portable || player.gameMode == GameMode.SPECTATOR) return null
        return nativeSecondaryDungeonVisit(player.world)?.takeUnless { inMatch(player) }
    }

    private fun current(player: Player, includeSecondary: Boolean = false): DungeonVisit? {
        if (!enabled || closed || !player.isOnline || player.isDead || player.gameMode == GameMode.SPECTATOR) return null
        val visit = resolve(player.world) ?: return if (includeSecondary) secondaryVisit(player) else null
        return visit.takeIf { member(player, it) }
    }

    internal fun panelView(player: Player): DungeonPanelView? = current(player, includeSecondary = true)?.let {
        DungeonPanelView(player.world.uid, it, if (it.secondaryWorld) null else view(player))
    }

    internal fun supplyView(player: Player): DungeonPanelView? = current(player)?.let {
        DungeonPanelView(player.world.uid, it, null)
    }

    internal fun masteryArea(player: Player): Boolean {
        if (!enabled || closed) return false
        return nativeDungeonSkillArea(player)
    }

    internal fun usesMenuShortcut(player: Player): Boolean {
        if (!enabled || closed || !player.isOnline || player.isDead || player.gameMode == GameMode.SPECTATOR) return false
        return current(player, includeSecondary = true) != null || player.world.name == shopsLocation().world
    }

    /** A league match can occupy an open map. Dungeon clones also restrict non-roster visitors. */
    internal fun insideInstance(player: Player): Boolean = inMatch(player) || resolve(player.world)?.instanced == true

    internal fun scoreboardView(player: Player): DungeonScoreboardView? {
        if (!enabled || closed || !player.isOnline || player.isDead) return null
        val visit = resolve(player.world) ?: secondaryVisit(player) ?: return null
        val participant = member(player, visit)
        if (!participant && !visit.instanced) return null
        return DungeonScoreboardView(visit, participant)
    }

    internal fun partiesAvailable(): Boolean = com.magmaguy.elitemobs.config.PartyConfig.isEnabled()

    internal fun spawnTeleportBlockReason(player: Player): Component? = when {
        !player.hasPermission("elitemobs.teleport.spawn") ->
            text("messages.spawn-no-permission", "<#e8dfd2>У вас нет доступа к этому переходу на спавн.")
        com.magmaguy.elitemobs.config.DefaultConfig.getDefaultSpawnLocation()?.world == null ->
            text("messages.spawn-unavailable", "<#e8dfd2>Переход на спавн здесь не настроен. В Гильдию можно перейти кнопкой «Гильдия».")
        else -> null
    }

    /** Dialog callbacks must still belong to the exact world and native run shown. */
    internal fun panelAction(player: Player, expected: DungeonPanelView, action: String) {
        if (player.world.uid != expected.worldId || current(player)?.run != expected.visit.run) {
            audience.sendMessage(player, changed().message)
            return
        }
        action(player, action)
    }

    internal fun view(player: Player): DungeonSaveView? {
        val visit = current(player) ?: return null
        if (!visit.canResume || (!visit.instanced && inMatch(player))) return null
        return DungeonSaveView(player.world.uid, visit.run,
            checkpoints.list(player.persistentDataContainer, player.world.uid, visit.run, clock(), ttl),
            visit.entry?.clone(), checkpoints.destination(player.persistentDataContainer, player.world, visit.run, clock(), ttl))
    }

    internal fun continuation(player: Player): DungeonSaveView? =
        if (!config.bool("dungeon-qol.resume-enabled", true)) null
        else view(player)?.takeIf { saved -> saved.exit?.let(safe) == true }

    internal fun lastReturn(player: Player): DungeonDeparture? {
        if (!enabled || closed || !config.bool("dungeon-qol.resume-enabled", true) || !player.isOnline ||
            player.isDead || player.gameMode == GameMode.SPECTATOR || resolve(player.world) != null) return null
        val point = checkpoints.latestDeparture(player.persistentDataContainer, clock(), ttl) ?: return null
        val visit = resolve(point.location.world) ?: return null
        if (visit.instanced || !visit.canResume || visit.run != point.run ||
            visit.permission?.takeIf { it.isNotBlank() }?.let { !player.hasPermission(it) } == true) return null
        return point
    }

    internal fun returnToLast(player: Player, expected: DungeonDeparture? = lastReturn(player)) {
        val unavailable = text("panel.return-unavailable", "<white></white> <#e8dfd2>Нет доступного места выхода из обычного данжа. Сначала посетите данж и выйдите из него.")
        if (expected == null || lastReturn(player) != expected) { audience.sendMessage(player, unavailable); return }
        if (inCombat(player)) { audience.sendMessage(player, combatMessage()); return }
        val origin = player.world.uid
        val token = UUID.randomUUID()
        if (pending.putIfAbsent(player.uniqueId, token) != null) {
            audience.sendMessage(player, text("saves.messages.travel-pending", "<white></white> <#e8dfd2>Сначала войдите в открытый портал или дождитесь его закрытия.")); return
        }
        tasks.runLater(420) { pending.remove(player.uniqueId, token) }
        runCatching { openPortal(player) portal@{
            if (!pending.remove(player.uniqueId, token)) return@portal
            if (player.world.uid != origin || lastReturn(player) != expected) {
                if (player.isOnline) audience.sendMessage(player, unavailable)
                return@portal
            }
            if (inCombat(player)) { audience.sendMessage(player, combatMessage()); return@portal }
            if (player.isInsideVehicle || player.isFlying || player.isGliding) {
                audience.sendMessage(player, text("saves.messages.travel-ground", "<white></white> <#e8dfd2>Войдите в портал пешком, без транспорта и полёта.")); return@portal
            }
            if (!safe(expected.location)) {
                audience.sendMessage(player, text("saves.messages.unavailable-point", "<white></white> <red>Эта точка больше не подходит для безопасного перехода. Выберите другую или выйдите через меню: Shift + F → «Выйти из данжа».")); return@portal
            }
            returnMove(player, expected.location.clone())
        } }.onFailure {
            pending.remove(player.uniqueId, token)
            Logging.error("Unable to return to last dungeon", it)
            audience.sendMessage(player, text("saves.messages.blocked", "<white></white> <red>Перемещение отменено защитой. Для выхода нажмите Shift + F → «Выйти из данжа»."))
        }
    }

    internal fun openClasses(player: Player) {
        DungeonsMenus.beginDialogFlow(player)
        menus.classes(player)
    }

    internal fun openClass(player: Player, formId: String, atTrainer: Boolean = false) {
        DungeonsMenus.beginDialogFlow(player)
        menus.classDetail(player, formId, atTrainer = atTrainer)
    }

    internal fun action(player: Player, action: String, args: List<String> = emptyList()) {
        if (portable && action !in portableDungeonActions) {
            menus.main(player)
            return
        }
        when (action) {
            "menu", "меню" -> if (!portable && panelView(player) != null) menus.panel(player) else menus.main(player)
            "global", "общее" -> menus.main(player)
            "list", "список" -> menus.catalog(player)
            "stats", "статистика" -> menus.statistics(player)
            "gear", "снаряжение" -> menus.gear(player)
            "skills", "навыки" -> menus.skills(player)
            "bosses", "боссы" -> menus.bosses(player)
            "travel", "телепорты" -> menus.travelMenu(player)
            "classes", "классы" -> menus.classes(player)
            "quests", "задания", "journal" -> menus.quests(player)
            "return", "вернуться" -> returnToLast(player)
            "resume", "продолжить" -> {
                val expected = continuation(player)
                if (expected == null) audience.sendMessage(player, text("saves.messages.resume-unavailable", "<white></white> <#e8dfd2>В этом данже нет безопасного места прошлого выхода. Начало и другие точки доступны в меню: Shift + F → «Сохранения»."))
                else travel(player, expected, "exit")
            }
            "main" -> if (Bukkit.getServicesManager().load(ArcDungeonNavigation::class.java)?.openMain(player) != true)
                audience.sendMessage(player, text("panel.main-unavailable", "<#d7b486>Главное меню сейчас недоступно. Попробуйте позже."))
            "party" -> menus.party(player)
            "shops", "магазины" -> {
                if (insideInstance(player)) audience.sendMessage(player, text("messages.leave-first", "<#d7b486>Сначала выйдите из текущего данжа: Shift + F → «Выйти из данжа»."))
                else if (!travelToShops(player, shopsLocation())) audience.sendMessage(player, text("messages.shops-unavailable", "<#aaa49a>Магазины сейчас недоступны. Попробуйте позже."))
            }
            "tp", "тп", "порталы" -> {
                if (insideInstance(player)) audience.sendMessage(player, text("messages.leave-first", "<#d7b486>Сначала выйдите из текущего данжа: Shift + F → «Выйти из данжа»."))
                else player.performCommand("pw aguild")
            }
            "start", "начать" -> {
                val visit = current(player)
                when {
                    visit == null -> audience.sendMessage(player, outside())
                    !visit.waiting -> audience.sendMessage(player, text("messages.already-started", "<gray>Этот данж уже идёт или не требует запуска. <white>Shift + F</white> → «Сохранения» — ваши места."))
                    else -> player.performCommand("elitemobs:elitemobs start")
                }
            }
            "quit", "leave", "выйти" -> quit(player)
            "save", "сохраниться" -> {
                val expected = view(player)
                if (expected == null) audience.sendMessage(player, outside())
                else audience.sendMessage(player, save(player, args.joinToString(" "), expected).message)
            }
            "entry", "вход" -> {
                val expected = view(player)
                if (expected == null) audience.sendMessage(player, outside()) else travel(player, expected, "entry")
            }
            "saves", "сохранения" -> menus.open(player)
            else -> audience.sendMessage(player, text("messages.help", "<gold>Shift + F</gold> <gray>— меню данжа: старт, сохранения и выход.</gray>"))
        }
    }

    /** Both roles handle bare roots. Only the host registers the run listeners on the outer class. */
    internal inner class MenuShortcut : Listener {
        // Survival's CMI guild aliases run at LOW. Leave every subcommand and denied root to them.
        @EventHandler(priority = EventPriority.LOWEST, ignoreCancelled = true)
        fun openEliteMobsMenu(event: PlayerCommandPreprocessEvent) {
            val command = event.message.trim()
            if (!command.equals("/em", true) && !command.equals("/elitemobs", true)) return
            if (!enabled || closed || !event.player.hasPermission("elitemobs.command")) return
            event.isCancelled = true
            DungeonsMenus.beginDialogFlow(event.player)
            action(event.player, "menu")
        }
    }

    private fun shopsLocation(): DungeonDestination = DungeonDestination(
        server = config.string("dungeon-qol.shops-location.server", "spawn"),
        world = config.string("dungeon-qol.shops-location.world", "em_adventurers_guild"),
        x = config.double("dungeon-qol.shops-location.x", 292.5),
        y = config.double("dungeon-qol.shops-location.y", 78.0),
        z = config.double("dungeon-qol.shops-location.z", 267.5),
    )

    internal fun quit(player: Player) {
        pending.remove(player.uniqueId)
        val visit = resolve(player.world)
        val match = inMatch(player)
        if (!enabled || (visit == null && !match)) { audience.sendMessage(player, outside()); return }
        // Native quit also removes league participants and spectators from an open arena.
        val command = if (match || visit?.instanced == true) "elitemobs:elitemobs quit"
            else config.string("dungeon-qol.open-exit-command", OPEN_EXIT_COMMAND)
        if (command == OPEN_EXIT_COMMAND) spawnTeleportBlockReason(player)?.let {
            audience.sendMessage(player, it)
            return
        }
        if (!player.performCommand(command)) {
            audience.sendMessage(player, text("messages.exit-failed", "<red>Не удалось выйти из данжа. Попробуйте ещё раз через Shift + F."))
        }
    }

    private fun outside() = text("messages.outside", "<gray>Сохранения доступны во время прохождения данжа. Нажмите <white>Shift + F</white> — в меню есть старт, сохранения и выход.")
    private fun changed() = DungeonSaveEdit(false, text("saves.messages.changed", "<red>Данж или сохранение изменились. Нажмите Shift + F и откройте «Сохранения» заново."))
    private fun matches(player: Player, expected: DungeonSaveView): Boolean =
        player.world.uid == expected.worldId && current(player)?.let { it.run == expected.run && it.canResume } == true
    private fun inCombat(player: Player): Boolean = clock() < (combatUntil[player.uniqueId] ?: 0L)
    private fun combatMessage() = text("saves.messages.combat", "<red>Во время боя сохраняться и перемещаться нельзя. Подождите 15 секунд без боя. <#e8dfd2>Для выхода: Shift + F → «Выйти из данжа».")

    /** Shared, non-mutating preflight for the panel, form, and authoritative save action. */
    internal fun saveBlockReason(player: Player, expected: DungeonSaveView?): Component? {
        if (expected == null) return text("panel.save-inactive", "<#e8dfd2>Сохранения доступны только во время прохождения.")
        if (!matches(player, expected)) return changed().message
        if (inCombat(player)) return combatMessage()
        if (pending.containsKey(player.uniqueId)) return text("saves.messages.pending", "<#e8dfd2>Сначала войдите в открытый портал или дождитесь его закрытия.")
        if (lastSave[player.uniqueId]?.let { clock() - it < 5_000 } == true)
            return text("saves.messages.cooldown", "<#e8dfd2>Подождите 5 секунд между сохранениями.")
        if (player.isInsideVehicle) return text("saves.messages.vehicle", "<#e8dfd2>Чтобы сохраниться, выйдите из транспорта или слезьте с ездового животного.")
        if (player.isFlying || player.isGliding) return text("saves.messages.flying", "<#e8dfd2>Чтобы сохраниться, приземлитесь и выключите полёт.")
        if (!stable(player)) return text("saves.messages.unsafe", "<red>Встаньте на безопасную твёрдую поверхность, вдали от огня, воды и обрыва.")
        return null
    }

    internal fun save(player: Player, name: String, expected: DungeonSaveView): DungeonSaveEdit {
        saveBlockReason(player, expected)?.let { return DungeonSaveEdit(false, it) }
        val now = clock()
        val points = checkpoints.list(player.persistentDataContainer, expected.worldId, expected.run, now, ttl)
        val label = name.trim().ifEmpty {
            (1..5).map { "Место $it" }.firstOrNull { candidate -> points.none { it.kind == DungeonSaveKind.MANUAL && it.name.equals(candidate, true) } } ?: ""
        }
        if (label.isNotEmpty() && (label.length > 32 || label.any(Char::isISOControl))) return DungeonSaveEdit(false, text("saves.messages.invalid-name", "<red>Название должно содержать от 1 до 32 символов."))
        val snapshot = checkpoints.snapshotSaves(player.persistentDataContainer)
        val saved = checkpoints.save(player.persistentDataContainer, player.location, expected.run, label, DungeonSaveKind.MANUAL, now, ttl)
            ?: return DungeonSaveEdit(false, text("saves.messages.full", "<red>Уже есть 5 ручных мест. Удалите ненужное в меню «Сохранения» (Shift + F) или сохранитесь с тем же названием, чтобы заменить его."))
        if (!persist(player)) {
            checkpoints.restoreSaves(player.persistentDataContainer, snapshot)
            return DungeonSaveEdit(false, text("saves.messages.write-failed", "<red>Не удалось записать сохранение на диск. Повторите попытку позже."))
        }
        lastSave[player.uniqueId] = now
        return DungeonSaveEdit(true, text("saves.messages.saved", "<green>Место «<name>» сохранено. <white>Shift + F</white> → «Сохранения» — открыть список.", "name" to Component.text(saved.name)))
    }

    internal fun remove(player: Player, point: DungeonSavePoint, expected: DungeonSaveView): DungeonSaveEdit {
        if (!matches(player, expected)) return changed()
        val actual = checkpoints.list(player.persistentDataContainer, expected.worldId, expected.run, clock(), ttl).firstOrNull { it.id == point.id }
        val snapshot = checkpoints.snapshotSaves(player.persistentDataContainer)
        if (actual != point || !checkpoints.remove(player.persistentDataContainer, expected.worldId, expected.run, point.id)) return changed()
        if (!persist(player)) {
            checkpoints.restoreSaves(player.persistentDataContainer, snapshot)
            return DungeonSaveEdit(false, text("saves.messages.write-failed", "<red>Не удалось записать сохранение на диск. Повторите попытку позже."))
        }
        return DungeonSaveEdit(true, text("saves.messages.removed", "<#e8dfd2>Сохранение удалено."))
    }

    internal fun travel(player: Player, expected: DungeonSaveView, id: String) {
        if (!matches(player, expected)) { audience.sendMessage(player, changed().message); return }
        if (inCombat(player)) { audience.sendMessage(player, combatMessage()); return }
        val token = UUID.randomUUID()
        if (pending.putIfAbsent(player.uniqueId, token) != null) { audience.sendMessage(player, text("saves.messages.travel-pending", "<white></white> <#e8dfd2>Сначала войдите в открытый портал или дождитесь его закрытия.")); return }
        // Expire only this request; an old portal must not consume a later one.
        tasks.runLater(420) { pending.remove(player.uniqueId, token) }
        runCatching { openPortal(player) portal@{
            if (!pending.remove(player.uniqueId, token)) return@portal
            if (!matches(player, expected)) { if (player.isOnline) audience.sendMessage(player, changed().message); return@portal }
            if (inCombat(player)) { audience.sendMessage(player, combatMessage()); return@portal }
            if (player.isInsideVehicle || player.isFlying || player.isGliding) {
                audience.sendMessage(player, text("saves.messages.travel-ground", "<white></white> <#e8dfd2>Войдите в портал пешком, без транспорта и полёта.")); return@portal
            }
            val visit = current(player) ?: return@portal
            val destination = when (id) {
                "entry" -> visit.entry?.takeIf { it == expected.entry }
                "exit" -> checkpoints.destination(player.persistentDataContainer, player.world, expected.run, clock(), ttl)?.takeIf { it == expected.exit }
                else -> checkpoints.list(player.persistentDataContainer, expected.worldId, expected.run, clock(), ttl)
                    .firstOrNull { it.id == id && it == expected.points.firstOrNull { point -> point.id == id } }?.location
            }
            if (destination == null || destination.world.uid != player.world.uid || !safe(destination)) {
                audience.sendMessage(player, text("saves.messages.unavailable-point", "<white></white> <red>Эта точка больше не подходит для безопасного перехода. Выберите другую или выйдите через меню: Shift + F → «Выйти из данжа».")); return@portal
            }
            val moved = runCatching { move(player, destination.clone(), visit.instanced) }.getOrElse {
                Logging.error("Dungeon checkpoint teleport failed", it); false
            }
            if (!moved) audience.sendMessage(player, text("saves.messages.blocked", "<white></white> <red>Перемещение отменено защитой. Для выхода нажмите Shift + F → «Выйти из данжа»."))
            else if (id == "exit") show(player, "resumed", "<green>Продолжаем", "<white>Shift + F <gray>— меню данжа")
        } }.onFailure {
            pending.remove(player.uniqueId, token)
            Logging.error("Unable to open dungeon checkpoint portal", it)
            audience.sendMessage(player, text("saves.messages.blocked", "<white></white> <red>Перемещение отменено защитой. Для выхода нажмите Shift + F → «Выйти из данжа»."))
        }
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = false)
    fun explainCancelledTeleport(event: PlayerTeleportEvent) {
        if (!enabled || !event.isCancelled || teleporter.owns(event)) return
        val visit = resolve(event.from.world) ?: return
        if (!visit.instanced || event.cause !in setOf(PlayerTeleportEvent.TeleportCause.COMMAND, PlayerTeleportEvent.TeleportCause.PLUGIN)) return
        val now = clock()
        if (lastHint[event.player.uniqueId]?.let { now - it < 3_000 } == true) return
        lastHint[event.player.uniqueId] = now
        audience.sendMessage(event.player, text("messages.teleport-blocked", "<white></white> <gold>Вы внутри данжа.</gold> <gray>Для выхода:</gray> <click:run_command:'/dungeon quit'><green>[Выйти из данжа]</green></click><gray>. Начало данжа и сохранения:</gray> <click:run_command:'/данж'><white>[Shift + F — меню]</white></click>"))
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    fun combat(event: EntityDamageByEntityEvent) {
        val attacker = (event.damager as? Player) ?: (event.damager as? Projectile)?.shooter as? Player
        listOfNotNull(event.entity as? Player, attacker).forEach { player ->
            if (resolve(player.world) != null) combatUntil[player.uniqueId] = clock() + 15_000
        }
    }

    internal fun startAutosaves() {
        if (autosavesStarted) return
        autosavesStarted = true
        questCompass = QuestCompass.create()
        tasks.runTimer(1, 1) { questCompass?.refresh() }
        tasks.runTimer(20, 20) { scoreboard.refresh(Bukkit.getOnlinePlayers()) }
        tasks.runTimer(400, 400) {
            // Native player persistence must stay on the server thread; stagger its disk writes.
            Bukkit.getOnlinePlayers().toList().forEachIndexed { index, player ->
                tasks.runLater(index.toLong() + 1) {
                    if (player.isOnline) autoSave(player)
                }
            }
        }
    }

    internal fun autoSave(player: Player) {
        val seconds = autosaveSeconds(player)
        if (seconds == 0 || inCombat(player) || pending.containsKey(player.uniqueId)) return
        val visit = current(player)?.takeIf { it.canResume } ?: return
        val now = clock()
        val latest = checkpoints.list(player.persistentDataContainer, player.world.uid, visit.run, now, ttl)
            .filter { it.kind == DungeonSaveKind.AUTO }.maxByOrNull { it.savedAt }
        val interval = seconds * 1_000L
        if (latest != null && (now - latest.savedAt < interval || latest.location.distanceSquared(player.location) < 64)) return
        if (!stable(player)) return
        val snapshot = checkpoints.snapshotSaves(player.persistentDataContainer)
        checkpoints.save(player.persistentDataContainer, player.location, visit.run, "Автосохранение", DungeonSaveKind.AUTO, now, ttl) ?: return
        if (persist(player)) audience.sendActionBar(player, text("saves.messages.auto-saved", "<#e8dfd2>Место сохранено автоматически · Shift + F"))
        else checkpoints.restoreSaves(player.persistentDataContainer, snapshot)
    }

    private fun stable(player: Player): Boolean = !player.isInsideVehicle && !player.isGliding && !player.isFlying &&
        player.fallDistance <= 0f && player.fireTicks <= 0 && safe(player.location)

    private fun persist(player: Player): Boolean = runCatching { persistence.persist(player) }.fold({ true }, {
        Logging.error("Unable to persist dungeon player data for {}", player.uniqueId, it); false
    })

    override fun close() {
        closed = true
        if (bestiaryRuntime.isInitialized()) bestiary.close()
        actionBarLocalization?.close()
        questCompass?.close()
        questCompass = null
        scoreboard.clear()
        pending.clear()
        combatUntil.clear()
        lastSave.clear()
        lastHint.clear()
        tasks.close()
    }
}

internal data class DungeonPanelView(val worldId: UUID, val visit: DungeonVisit, val saves: DungeonSaveView?)
internal data class DungeonScoreboardView(val visit: DungeonVisit, val participant: Boolean)
internal data class DungeonSaveView(val worldId: UUID, val run: String, val points: List<DungeonSavePoint>, val entry: Location?, val exit: Location?)
internal data class DungeonSaveEdit(val success: Boolean, val message: Component)
internal data class DungeonDestination(
    val server: String,
    val world: String,
    val x: Double,
    val y: Double,
    val z: Double,
    val yaw: Float = 0f,
    val pitch: Float = 0f,
)

internal val DUNGEON_AUTOSAVE_INTERVALS = listOf(60, 120, 300, 0)

internal fun safeDungeonCheckpoint(location: Location): Boolean {
    return !isNativeWormholeTrigger(location) && safeDungeonTerrain(location)
}

internal fun safeDungeonTerrain(location: Location): Boolean {
    val world = location.world
    if (!location.x.isFinite() || !location.y.isFinite() || !location.z.isFinite() || !location.yaw.isFinite() || !location.pitch.isFinite()) return false
    if (location.y < world.minHeight + 1 || location.y >= world.maxHeight - 2 || !world.worldBorder.isInside(location)) return false
    val xs = kotlin.math.floor(location.x - 0.3).toInt()..kotlin.math.floor(location.x + 0.3).toInt()
    val zs = kotlin.math.floor(location.z - 0.3).toInt()..kotlin.math.floor(location.z + 0.3).toInt()
    // Check the standing player's whole body, including adjacent chunks at an edge.
    // Load only already-generated chunks (at most four), never generate terrain.
    for (chunkX in (xs.first shr 4)..(xs.last shr 4)) for (chunkZ in (zs.first shr 4)..(zs.last shr 4)) {
        if (!world.isChunkLoaded(chunkX, chunkZ) &&
            (!world.isChunkGenerated(chunkX, chunkZ) || !world.getChunkAt(chunkX, chunkZ, false).load(false))) return false
    }
    val floor = location.block.getRelative(0, -1, 0)
    val hazards = setOf(Material.LAVA, Material.FIRE, Material.SOUL_FIRE, Material.CACTUS, Material.MAGMA_BLOCK,
        Material.CAMPFIRE, Material.SOUL_CAMPFIRE, Material.POWDER_SNOW, Material.END_PORTAL, Material.NETHER_PORTAL,
        Material.SWEET_BERRY_BUSH, Material.WITHER_ROSE, Material.COBWEB)
    if (!floor.type.isSolid || floor.type in hazards) return false
    for (x in xs) for (z in zs) for (y in location.blockY..kotlin.math.floor(location.y + 1.8).toInt()) {
        val block = world.getBlockAt(x, y, z)
        if (!block.isPassable || block.isLiquid || block.type in hazards) return false
    }
    return true
}
