package ru.arc.onboarding

import org.bukkit.Bukkit
import org.bukkit.Location
import org.bukkit.Statistic
import org.bukkit.entity.Player
import org.bukkit.plugin.ServicePriority
import ru.ruscrafting.onboarding.api.OnboardingBuildProgressService
import ru.ruscrafting.onboarding.api.OnboardingBuildStatusService
import java.util.concurrent.CompletionStage
import org.bukkit.configuration.file.YamlConfiguration
import ru.arc.ARC
import ru.arc.config.Config
import ru.arc.config.ConfigManager
import ru.arc.core.LifecycleTaskScope
import ru.arc.core.whenCompleteSync
import ru.arc.gui.ArcMenus
import ru.arc.helpcenter.HelpCenterModule
import ru.arc.helpcenter.HelpCenterPage
import ru.arc.hooks.HookRegistry
import ru.arc.hooks.lands.LandOwnership
import ru.arc.economy.RedisEconomyWallet
import ru.arc.itemcatalog.PhysicalRewardStorageConfig
import ru.arc.sql.onetime.MySqlOneTimeUseLedger
import ru.arc.sql.onetime.MySqlOneTimeUsePartition
import ru.arc.metrics.MetricsModule
import ru.arc.metrics.ProductEntryPoint
import ru.arc.metrics.ProductFeature
import ru.arc.metrics.ProductOutcome
import ru.arc.util.Logging.error
import ru.arc.util.Logging.info
import ru.arc.util.Logging.warn
import ru.arc.util.TextUtil
import java.io.File
import java.util.UUID
import java.util.concurrent.CancellationException
import java.util.concurrent.CompletableFuture
import java.util.concurrent.ConcurrentHashMap

/** Main-thread quest controller. Redis owns durable state; callbacks are lifecycle-fenced. */
object OnboardingService : OnboardingBuildProgressService {
    private class Runtime(val config: OnboardingConfig, val store: OnboardingStore?) {
        val tasks = LifecycleTaskScope()
        val starterInventory = OnboardingStarterInventory(ARC.instance.dataPath, ARC.instance.backgroundOwner(), tasks)
        val ready = CompletableFuture<Void>()
        val players = mutableMapOf<UUID, OnboardingProgress>()
        val loaded = mutableSetOf<UUID>()
        val welcomes = mutableSetOf<UUID>()
        val tails = mutableMapOf<UUID, CompletableFuture<OnboardingProgress?>>()
        val pending = ConcurrentHashMap.newKeySet<CompletableFuture<*>>()
        val requests = mutableMapOf<UUID, Long>()
        val playtime = ARC.redisManager?.let(::OnboardingPlaytimeStore)
        val played = mutableMapOf<UUID, Pair<String, OnboardingPlaytime>>()
        val playtimeTails = ConcurrentHashMap<String, CompletableFuture<OnboardingPlaytime>>()
        val playtimeFailures = mutableSetOf<UUID>()
        val buildLookupFailures = mutableSetOf<UUID>()
        val invalidPlaytimes = mutableMapOf<UUID, String>()
        val expiring = mutableSetOf<String>()
        val hud = OnboardingHud(config)
        var rewardLedger: MySqlOneTimeUseLedger? = null
        var rewards: OnboardingRewards? = null
        var starterBonus: StarterBonus? = null
        lateinit var menu: OnboardingQuestDialog
        var npc: OnboardingQuestNpc? = null
    }

    @Volatile private var runtime: Runtime? = null
    @Volatile private var disabledConfig: OnboardingConfig? = null
    private var drained = CompletableFuture.completedFuture(Unit)

    internal fun closeCompletion(): CompletableFuture<Unit> = drained.copy()
    internal fun readiness(): CompletableFuture<Void> = runtime?.ready?.copy()
        ?: if (disabledConfig != null) CompletableFuture.completedFuture(null)
        else CompletableFuture.failedFuture(IllegalStateException("Onboarding is unavailable"))
    internal fun guideConfig(): OnboardingConfig? = runtime?.config ?: disabledConfig
    fun isEnabled(): Boolean = runtime != null
    fun currentRunId(playerId: UUID): String? = runtime?.players?.get(playerId)?.takeIf { it.status == OnboardingStatus.ACTIVE }?.runId
    fun hasActiveQuest(playerId: UUID): Boolean = runtime?.players?.get(playerId)?.status == OnboardingStatus.ACTIVE

    internal fun init(onReady: (Set<Int>) -> Unit) {
        shutdown()
        drained.handle { _, _ -> Unit }.join() // Maintenance only: previous writes must finish before reopening.
        // Plugin startup/manual reload is a maintenance boundary; no gameplay file IO.
        val config = OnboardingConfig.load(Config(ARC.instance.dataPath,
            ConfigManager.moduleYamlRelative(ARC.instance.dataPath, "onboarding.yml")))
        config.validate()
        val storage = PhysicalRewardStorageConfig.load(ARC.instance.dataPath)
        val landsFile = Bukkit.getPluginManager().getPlugin("Lands")?.dataFolder?.let { File(it, "config.yml") }
        val colors = landsFile?.let { claimGuideParticleColors(YamlConfiguration.loadConfiguration(it)) }.orEmpty()
        if (!storage.enabled) {
            // Backends without network rewards still keep the independent claim guide and outcome listeners.
            disabledConfig = config
            onReady(colors)
            info("Initial quest disabled: network reward storage is disabled; claim guide remains available")
            return
        }
        val current = Runtime(config, ARC.redisManager?.let(::OnboardingStore))
        runtime = current
        runCatching {
            val ledger = MySqlOneTimeUseLedger.open(
                storage.sql(), "ARC-onboarding-rewards", "arc_onboarding_rewards",
                listOf(MySqlOneTimeUseLedger.createTableMigration(1)),
                MySqlOneTimeUsePartition("arc.onboarding-reward"),
            )
            current.rewardLedger = ledger
            if (ARC.serverName == "spawn") {
                val bonus = StarterBonus(ledger, current.tasks, available = { player ->
                    runtime === current && !current.starterInventory.isPending(player.uniqueId)
                })
                current.starterBonus = bonus
                info("Starter providers: cmi_auto_kit={}, builder_command={}, lands={}",
                    StarterBonus.cmiAutoKitEnabled(), Bukkit.getPluginCommand("arcbuilder:builder") != null,
                    Bukkit.getPluginManager().isPluginEnabled("Lands"))
                bonus.checkTemplates()
                Bukkit.getOnlinePlayers().forEach { bonus.attach(it, reloaded = true) }
            }
            current.rewards = OnboardingRewards(ledger, RedisEconomyWallet(), current.tasks, valid = { player ->
                runtime === current && player.isOnline && Bukkit.getPlayer(player.uniqueId) === player
            })
        }.onFailure { failure ->
            current.ready.completeExceptionally(failure)
            error("Initial quest reward storage is unavailable", failure)
        }
        Bukkit.getServicesManager().register(OnboardingBuildProgressService::class.java, this, ARC.instance, ServicePriority.Normal)
        current.menu = questDialog(config)
        if (config.publicEnabled && Bukkit.getPluginManager().isPluginEnabled("Citizens")) {
            current.npc = OnboardingQuestNpc(
                plugin = ARC.instance,
                npcId = config.npcId,
                visible = { player -> player.uniqueId in current.welcomes },
                // The guide's normal Citizens command opens the world picker for everyone.
                // Clicking it dismisses the cue; the quest is still opt-in via /quests.
                eligible = { player -> player.uniqueId in current.welcomes && canAccess(player) },
                open = ::dismissWelcome,
                height = 3.10,
                keepNpcCommand = true,
            ).also { it.start() }
        }
        current.tasks.runTimer(20L, 100L) {
            Bukkit.getOnlinePlayers().forEach { player ->
                samplePlaytime(current, player)
                refreshHud(current, player)
                current.players[player.uniqueId]?.let {
                    reconcileBuild(current, player, it)
                    reconcileRewards(current, player, it)
                }
            }
        }
        current.ready.complete(null)
        onReady(colors)
        info("Initial quest ready; public-enabled={}, npc={}", config.publicEnabled, config.npcId)
    }

    internal fun questDialog(config: OnboardingConfig) = OnboardingQuestDialog(
        view = { player ->
            questView(player)?.let { view ->
                if (view.goal != OnboardingQuestGoal.BUILD || !view.inSurvival) view
                else view.copy(hasBuildBook = player.inventory.contents.filterNotNull().any(::isOnboardingBuildBook))
            }
        },
        accept = ::accept,
        openGoal = ::openGoal,
        openProjects = { it.performCommand("builder projects") },
        openWorlds = ::openWorlds,
        text = config::questText,
    )

    fun shutdown() {
        disabledConfig = null
        val previous = runtime ?: return
        Bukkit.getOnlinePlayers().forEach { samplePlaytime(previous, it, force = true) }
        runtime = null
        Bukkit.getServicesManager().unregister(OnboardingBuildProgressService::class.java, this)
        previous.menu.close()
        previous.npc?.close()
        previous.hud.close()
        val rewardsDrained = previous.rewards?.closeAsync() ?: CompletableFuture.completedFuture(null)
        val bonusDrained = previous.starterBonus?.closeAsync() ?: CompletableFuture.completedFuture(null)
        previous.tasks.close()
        drained = CompletableFuture.allOf(*previous.pending.toTypedArray(), rewardsDrained, bonusDrained).handle { _, failure ->
            if (failure != null) error("Could not drain initial quest operations", failure)
            Unit
        }.thenCompose { previous.rewardLedger?.closeAsync() ?: CompletableFuture.completedFuture(Unit) }
        drained.whenComplete { _, failure -> if (failure != null) error("Could not drain initial quest operations", failure) }
    }

    // A saved run is progress, never a permission. In a private test only an administrator
    // can resume a run, and a new one must be explicitly offered with /arc onboarding test.
    private fun Runtime.permits(player: Player): Boolean = config.publicEnabled || canTestFirstHome(player)

    fun canAccess(player: Player): Boolean {
        val current = runtime ?: return false
        if (!current.permits(player)) return false
        val status = current.players[player.uniqueId]?.status
        if (status == OnboardingStatus.ACTIVE && current.invalidPlaytimes[player.uniqueId] == current.players[player.uniqueId]?.runId) return false
        return current.store != null && !current.ready.isCompletedExceptionally && status != OnboardingStatus.STOPPED && (current.config.publicEnabled || status != null)
    }

    internal fun questView(player: Player): OnboardingQuestView? {
        if (!canAccess(player)) return null
        val current = runtime ?: return null
        val progress = current.players[player.uniqueId]
        return OnboardingQuestView(
            runId = progress?.runId ?: "new",
            accepted = progress?.status == OnboardingStatus.ACTIVE || progress?.status == OnboardingStatus.COMPLETED,
            milestones = progress?.milestones.orEmpty(),
            buildState = progress?.let { buildSnapshot(current, player.uniqueId, it)?.state() },
            inSurvival = current.config.allowsQuestWorld(player.world.name),
        )
    }

    internal fun guideView(player: Player): OnboardingGuideView? {
        val current = runtime ?: return null
        val progress = current.players[player.uniqueId]?.takeIf { it.status == OnboardingStatus.ACTIVE } ?: return null
        if (current.invalidPlaytimes[player.uniqueId] == progress.runId) return null
        val clock = current.played[player.uniqueId]?.takeIf { it.first == progress.runId }?.second
        val remainingTicks = clock?.remainingTicks(awaitsBuild(progress))
            ?: if (awaitsBuild(progress)) OnboardingPlaytime.BUILD_SUGGESTION_TICKS else OnboardingPlaytime.LIMIT_TICKS
        if (remainingTicks <= 0) return null
        return OnboardingGuideView(
            questView(player) ?: return null,
            remainingTicks,
            OnboardingGuideReward(current.config.coinsPerStep, current.config.tokensPerStep),
        )
    }

    internal fun journalReady(playerId: UUID): Boolean = runtime?.loaded?.contains(playerId) ?: (disabledConfig != null)

    internal fun refreshTracking(player: Player) { runtime?.let { refreshHud(it, player) } }

    private fun refreshHud(current: Runtime, player: Player) {
        if (runtime === current && player.isOnline && Bukkit.getPlayer(player.uniqueId) === player) {
            if (player.uniqueId in current.welcomes) current.hud.welcome(player)
            else current.hud.refresh(player, guideView(player).takeIf { StoryQuestJournal.isTracked(player, "first_home") })
        }
    }

    internal fun starterJoin(player: Player, firstJoin: Boolean) {
        if (firstJoin && ARC.serverName == "spawn") {
            StarterBonus.markFirstJoin(player, "spawn", true, StarterBonus.cmiAutoKitEnabled())
        }
        runtime?.starterBonus?.attach(player)
    }

    /** Never enroll or open a dialog on join. The first Spawn visit has one short, dismissible cue. */
    fun resume(player: Player, firstJoin: Boolean = false) {
        val active = runtime ?: return
        if (!active.permits(player)) {
            // Do not load, expire or overwrite a paused run. Other stories must still be ready.
            val id = player.uniqueId
            active.loaded += id
            active.players.remove(id)
            active.welcomes.remove(id)
            active.requests.remove(id)
            active.menu.forget(id)
            active.npc?.clear(id)
            active.hud.clear(id)
            return
        }
        refreshHud(active, player)
        request(player, { store, id -> store.load(id) }, passive = true) { current, progress ->
            if (firstJoin && current.config.publicEnabled && ARC.serverName == "spawn" && progress == null && canAccess(player)) {
                current.welcomes += player.uniqueId
                refreshHud(current, player)
                current.tasks.runLater(20L * 20L) {
                    if (runtime === current && Bukkit.getPlayer(player.uniqueId) === player) dismissWelcome(player)
                }
            }
            current.npc?.refresh(player)
            confirmArrival(player, progress)
            if (progress != null) reconcileBuild(current, player, progress)
        }
    }

    internal fun dismissWelcome(player: Player) {
        val current = runtime ?: return
        if (!current.welcomes.remove(player.uniqueId)) return
        current.npc?.clear(player.uniqueId)
        refreshHud(current, player)
    }

    /** Read ArcBuilder's local index only. An absent provider or project is not a cancellation. */
    private fun buildSnapshot(current: Runtime, id: UUID, progress: OnboardingProgress): OnboardingBuildStatusService.Snapshot? {
        val operation = progress.buildOperationId ?: return null
        if (progress.status != OnboardingStatus.ACTIVE || current.invalidPlaytimes[id] == progress.runId) return null
        return runCatching {
            val provider = Bukkit.getServicesManager().load(OnboardingBuildStatusService::class.java)
            provider?.lookup(id, UUID.fromString(operation))?.takeIf { project ->
                current.config.allowsQuestWorld(project.world()) &&
                    progress.isFoothold(OnboardingPlace.fromBlock(project.world(), project.blockX(), project.blockZ()))
            }
        }.onSuccess { current.buildLookupFailures.remove(id) }.onFailure { failure ->
            if (current.buildLookupFailures.add(id)) warn("Could not check initial quest build {} for {}", operation, id, failure)
        }.getOrNull()
    }

    /** Recover a missed completion with the same run, operation and foothold checks as a live event. */
    private fun reconcileBuild(current: Runtime, player: Player, progress: OnboardingProgress) {
        if (current.tails[player.uniqueId]?.isDone == false) return
        val project = buildSnapshot(current, player.uniqueId, progress) ?: return
        if (project.state() != OnboardingBuildStatusService.State.COMPLETED) return
        val place = OnboardingPlace.fromBlock(project.world(), project.blockX(), project.blockZ())
        if (!ownsPlace(player.uniqueId, place)) return
        request(player, { store, id ->
            store.observe(id, progress.runId, OnboardingMilestone.AUTOBUILD_COMPLETE, place, operationId = progress.buildOperationId)
        }, refreshOnReject = true) { active, _ -> active.npc?.refresh(player) }
    }

    internal fun refreshAfterTeleport(player: Player) {
        val current = runtime ?: return
        // The event fires before the destination is applied; read the actual world on the next tick.
        current.tasks.runLater(1L) { refreshHud(current, player) }
    }

    fun leave(playerId: UUID) {
        val current = runtime ?: return
        current.starterBonus?.leave(playerId)
        Bukkit.getPlayer(playerId)?.let { samplePlaytime(current, it, force = true) }
        current.players.remove(playerId)
        current.welcomes.remove(playerId)
        current.loaded.remove(playerId)
        current.played.remove(playerId)
        current.playtimeFailures.remove(playerId)
        current.buildLookupFailures.remove(playerId)
        current.invalidPlaytimes.remove(playerId)
        current.menu.forget(playerId)
        current.hud.clear(playerId)
        current.requests.remove(playerId)
        current.npc?.clear(playerId)
        // Keep an accepted operation's tail until its Redis write has completed.
        val tail = current.tails[playerId]
        tail?.whenComplete { _, _ -> current.tasks.runSync {
            if (Bukkit.getPlayer(playerId) == null && current.tails[playerId] === tail) current.tails.remove(playerId)
        } }
    }

    fun open(player: Player, beginFlow: Boolean = true) {
        val active = runtime ?: return
        if (!active.permits(player)) return
        dismissWelcome(player)
        OptionalOnboardingService.dismissCasinoEntrance(player.uniqueId)
        if (beginFlow) ArcMenus.beginDialogFlow(player)
        val visit = active.menu.beginPending(player)
        request(player, { store, id -> store.load(id) }, pendingToken = visit) { current, _ ->
            current.menu.finish(player, visit, if (canAccess(player)) null else "Задание недоступно. Другие задания можно выбрать в /quests.")
        }
    }

    /** Enrollment only: the administrator's inventory stays intact. */
    fun enrollSelf(player: Player) {
        if (!canTestFirstHome(player)) { message(player, "<red>Повторный запуск теста доступен администратору."); return }
        val active = runtime ?: return
        ArcMenus.beginDialogFlow(player)
        val visit = active.menu.beginPending(player)
        request(player, { store, id -> store.enroll(id).thenApply { state -> state } }, refreshOnReject = true, pendingToken = visit) { current, _ ->
            current.npc?.refresh(player)
            current.menu.finish(player, visit)
        }
    }

    /** Resets every introduction for the administrator, without opening a dialog. */
    fun restartSelf(player: Player) {
        if (!isTestAdmin(player)) { message(player, "<red>Повторный запуск теста доступен администратору."); return }
        val current = runtime ?: return
        val store = current.store ?: run {
            message(player, "<red>Хранилище начального квеста недоступно. Попробуй позже."); return
        }
        val playerId = player.uniqueId
        if (current.starterInventory.isPending(playerId)) {
            message(player, "<yellow>Повторный запуск уже готовится. Дождись завершения."); return
        }
        current.menu.forget(playerId)
        OptionalOnboardingService.dismissPending(playerId)
        val sequence = (current.requests[playerId] ?: 0L) + 1L
        current.requests[playerId] = sequence
        var expectedRunId = current.players[playerId]?.runId
        fun valid(): Boolean = runtime === current && current.requests[playerId] == sequence &&
            current.players[playerId]?.runId == expectedRunId

        val operation = current.starterInventory.replace(player, ::valid) {
            OptionalOnboardingService.reset(player).thenCompose {
                current.tasks.callSync {
                    if (!valid() || !player.isOnline || Bukkit.getPlayer(playerId) !== player) {
                        throw CancellationException("Onboarding restart was superseded")
                    }
                    StoryQuestJournal.track(playerId, null).toCompletableFuture()
                }.thenCompose { it }
            }.thenCompose {
                current.tasks.callSync {
                    if (!valid() || !player.isOnline || Bukkit.getPlayer(playerId) !== player) {
                        throw CancellationException("Onboarding restart was superseded")
                    }
                    enqueue(current, playerId) { store.enroll(playerId).thenApply { it } }
                }.thenCompose { it }
            }.thenCompose { enrolled ->
                current.tasks.callSync {
                    if (!valid() || !player.isOnline || Bukkit.getPlayer(playerId) !== player) {
                        throw CancellationException("Onboarding restart was superseded")
                    }
                    current.players[playerId] = requireNotNull(enrolled)
                    current.loaded += playerId
                    current.played.remove(playerId)
                    current.playtimeFailures.remove(playerId)
                    current.invalidPlaytimes.remove(playerId)
                    refreshHud(current, player)
                    expectedRunId = enrolled.runId
                    Unit
                }
            }
        }
        current.pending += operation
        operation.whenComplete { _, failure ->
            current.pending.remove(operation)
            if (failure != null && generateSequence(failure) { it.cause }.none {
                it is CancellationException || it is OnboardingStarterInventory.InventoryChanged ||
                    it is OnboardingStarterInventory.CraftingItemsPresent || it is OnboardingStarterInventory.AlreadyReplacing
            }) error("Could not replace initial quest inventory for {}", playerId, failure)
        }
        operation.whenCompleteSync(current.tasks) { backup, failure ->
            if (!valid() || !player.isOnline || Bukkit.getPlayer(playerId) !== player) return@whenCompleteSync
            current.npc?.refresh(player)
            val notice = when {
                failure == null -> {
                    info("All onboarding quests reset and starter inventory applied for {}; backup={}", playerId, backup)
                    "Все вводные квесты сброшены."
                }
                generateSequence(failure) { it.cause }.any { it is OnboardingStarterInventory.CraftingItemsPresent } ->
                    "Освободи ячейки создания предметов и повтори /arc onboarding restart."
                generateSequence(failure) { it.cause }.any { it is OnboardingStarterInventory.InventoryChanged } ->
                    "Инвентарь изменился во время подготовки. Предметы сохранены; повтори /arc onboarding restart."
                else -> "Не удалось полностью перезапустить квесты. Подробности сохранены в журнале сервера; попробуй ещё раз."
            }
            message(player, (if (failure == null) "<green>" else "<red>") + notice)
        }
    }

    fun stopSelf(player: Player) {
        if (runtime?.permits(player) != true) return
        val progress = runtime?.players?.get(player.uniqueId)
        if (progress == null) { message(player, "<yellow>Начальный квест у тебя не включён."); return }
        stop(player, progress.runId)
    }

    private fun accept(player: Player, runId: String) {
        val current = runtime ?: return
        if (!canAccess(player)) return
        if (runId == "new" && !current.config.publicEnabled) return
        val visit = current.menu.beginPending(player)
        val arrival = player.location.takeIf { current.config.allowsQuestWorld(player.world.name) }
            ?.let { place(player, player.world.name, it.blockX, it.blockZ) }
        var acceptedRun: String? = null
        request(player, { store, id ->
            store.accept(id, runId.takeUnless { it == "new" }, arrival).thenApply { accepted ->
                // request() reloads on CAS rejection. A reloaded record is not consent to start another trip.
                acceptedRun = accepted?.runId
                accepted
            }
        }, refreshOnReject = true, pendingToken = visit) { active, progress ->
            active.npc?.refresh(player)
            if (!active.menu.isCurrent(player, visit) || !ArcMenus.ownsCurrentDialog(player) || player.isDead) return@request
            if (progress?.status != OnboardingStatus.ACTIVE || progress.runId != acceptedRun) {
                active.menu.finish(player, visit, "Задание уже изменилось. Проверьте текущий шаг.")
                return@request
            }
            val id = player.uniqueId
            StoryQuestJournal.track(id, "first_home").toCompletableFuture().whenCompleteSync(active.tasks) { _, failure ->
                if (runtime !== active || !player.isOnline || Bukkit.getPlayer(id) !== player ||
                    !active.menu.isCurrent(player, visit) || !ArcMenus.ownsCurrentDialog(player) || player.isDead) return@whenCompleteSync
                if (failure != null || currentRunId(id) != progress.runId) {
                    active.menu.finish(player, visit, if (failure == null) "Задание уже изменилось."
                        else "Задание принято. Не удалось включить подсказки. Их можно включить в /quests.")
                    return@whenCompleteSync
                }
                active.menu.forget(id)
                if (questView(player)?.goal == OnboardingQuestGoal.TRAVEL && !active.config.allowsQuestWorld(player.world.name))
                    openWorlds(player)
                else ArcMenus.closeDialog(player)
            }
        }
    }

    private fun stop(player: Player, runId: String) {
        if (!isTestAdmin(player) && !canAccess(player)) return
        val active = runtime ?: return
        val visit = active.menu.beginPending(player)
        request(player, { store, id -> store.stop(id, runId) }, refreshOnReject = true, pendingToken = visit) { current, stopped ->
            if (stopped?.status != OnboardingStatus.STOPPED) { current.menu.finish(player, visit, "Квест изменился. Открой журнал ещё раз."); return@request }
            current.npc?.refresh(player)
            current.menu.finish(player, visit, "Задание остановлено. Другие задания доступны в /quests.")
        }
    }

    /** The normal first-entry route returns established players to their last location. */
    private fun openWorlds(player: Player) {
        val current = runtime ?: return
        val snapshot = questView(player) ?: return
        if (snapshot.inSurvival) return
        if (OnboardingMilestone.HOME_CREATED in snapshot.milestones) {
            openHomes(player, create = false)
            return
        }
        fun selectors() = current.config.homeSelectors(ru.arc.rtp.currentRtpWorlds())
        fun travel(viewer: Player, world: String) {
            val latest = questView(viewer)
            if (runtime !== current || !viewer.isOnline || Bukkit.getPlayer(viewer.uniqueId) !== viewer ||
                latest == null || latest.runId != snapshot.runId || latest.accepted != snapshot.accepted ||
                latest.goal != snapshot.goal || latest.inSurvival || world !in selectors()) return
            ArcMenus.closeDialog(viewer)
            viewer.performCommand("arc rtp $world --only-if-first")
        }
        val single = selectors().singleOrNull()
        if (single != null) travel(player, single)
        else OnboardingWorldDialog(::selectors, ::travel).open(player)
    }

    private fun openHomes(player: Player, create: Boolean) {
        val opened = if (create) HelpCenterModule.openCreateHome(player)
            else HelpCenterModule.open(player, HelpCenterPage.HOMES)
        if (!opened) runtime?.menu?.open(player, "Меню домов недоступно. Попробуйте позже.")
    }

    private fun openGoal(player: Player, goal: OnboardingQuestGoal) {
        val current = questView(player) ?: return
        if (current.goal != goal) return
        if (!current.inSurvival) return openWorlds(player)
        when (goal) {
            OnboardingQuestGoal.TRAVEL -> confirmArrival(player, runtime?.players?.get(player.uniqueId))
            OnboardingQuestGoal.HOME -> openHomes(player, create = OnboardingMilestone.HOME_CREATED !in current.milestones)
            OnboardingQuestGoal.CLAIM -> ru.arc.landsui.LandsUiModule.open(player)
            OnboardingQuestGoal.BUILD -> { ArcMenus.closeDialog(player); player.performCommand("kit start") }
        }
    }

    // Group administrators can play the private story without acquiring ARC-wide management
    // or the separate restart command that replaces the inventory and resets other stories.
    internal fun canTestFirstHome(player: Player): Boolean = isTestAdmin(player) || player.hasPermission("group.admin")
    private fun isTestAdmin(player: Player): Boolean = player.isOp || player.hasPermission("arc.admin")

    private fun confirmArrival(player: Player, progress: OnboardingProgress?) {
        val current = runtime ?: return
        if (progress?.status == OnboardingStatus.ACTIVE && OnboardingMilestone.FIRST_RTP !in progress.milestones &&
            current.config.allowsQuestWorld(player.world.name)) {
            observe(player, OnboardingMilestone.FIRST_RTP, place(player, player.world.name, player.location.blockX, player.location.blockZ))
        }
    }

    fun recordFirstRtp(
        player: Player,
        location: Location,
    ) {
        MetricsModule.recordProductOutcome(
            player,
            ProductOutcome.FIRST_RTP_COMPLETE,
            ProductFeature.RTP,
            ProductEntryPoint.GAMEPLAY,
        )
        val place = place(player, location.world?.name, location.blockX, location.blockZ) ?: return
        observe(player, OnboardingMilestone.FIRST_RTP, place)
    }

    fun recordHomeSaved(
        player: Player,
        worldName: String,
        blockX: Int,
        blockZ: Int,
        verifiedFoothold: Boolean,
        expectedRunId: String?,
        created: Boolean,
    ) {
        if (created) MetricsModule.recordProductOutcome(
            player,
            ProductOutcome.HOME_CREATED,
            ProductFeature.HOMES,
            ProductEntryPoint.GAMEPLAY,
        )
        val place = place(player, worldName, blockX, blockZ) ?: return
        if (expectedRunId != null && expectedRunId == currentRunId(player.uniqueId)) {
            observe(player, OnboardingMilestone.HOME_CREATED, place, verifiedFoothold)
        }
    }

    fun recordLandClaimed(
        player: Player,
        worldName: String,
        chunkX: Int,
        chunkZ: Int,
    ) {
        MetricsModule.recordProductOutcome(
            player,
            ProductOutcome.LAND_CLAIMED,
            ProductFeature.LANDS,
            ProductEntryPoint.GAMEPLAY,
        )
        val place =
            runCatching { OnboardingPlace.fromChunk(worldName, chunkX, chunkZ) }
                .onFailure { failure -> error("Could not normalize Lands onboarding place for {}", player.name, failure) }
                .getOrNull() ?: return
        if (hasActiveQuest(player.uniqueId) && ownsPlace(player.uniqueId, place)) {
            observe(player, OnboardingMilestone.LAND_CLAIMED, place)
        }
    }

    /** Confirm ownership on Paper even for delayed or offline construction events. Never load a chunk. */
    private fun ownsPlace(playerId: UUID, place: OnboardingPlace): Boolean {
        val world = Bukkit.getWorld(place.world) ?: return false
        return HookRegistry.landsHook?.chunkOwnership(playerId, world, place.chunkX, place.chunkZ) == LandOwnership.OWNED
    }

    override fun record(
        playerId: UUID,
        stage: OnboardingBuildProgressService.Stage,
        world: String,
        blockX: Int,
        blockZ: Int,
        operationId: String?,
    ): CompletionStage<Void> {
        check(Bukkit.isPrimaryThread()) { "Book progress must be captured on the Paper thread" }
        val current = runtime ?: return CompletableFuture.completedFuture(null)
        val player = Bukkit.getPlayer(playerId)?.takeIf(Player::isOnline)
        // A private run can reconcile a completed construction when the admin returns.
        if (!current.config.publicEnabled && (player == null || !canTestFirstHome(player))) return CompletableFuture.completedFuture(null)
        val store = current.store ?: return CompletableFuture.failedFuture(IllegalStateException("Quest storage unavailable"))
        if (!current.config.allowsQuestWorld(world)) return CompletableFuture.completedFuture(null)
        val place = OnboardingPlace.fromBlock(world, blockX, blockZ)
        if (!ownsPlace(playerId, place)) return CompletableFuture.completedFuture(null)
        val milestone = when (stage) {
            OnboardingBuildProgressService.Stage.BOOK_OPENED -> OnboardingMilestone.BUILD_BOOK_OPENED
            OnboardingBuildProgressService.Stage.BUILD_STARTED -> OnboardingMilestone.AUTOBUILD_STARTED
            OnboardingBuildProgressService.Stage.BUILD_COMPLETED -> OnboardingMilestone.AUTOBUILD_COMPLETE
        }
        val operation: (OnboardingStore, UUID) -> CompletableFuture<OnboardingProgress?> = { repository, id ->
            repository.load(id).thenCompose { state ->
                if (state?.status != OnboardingStatus.ACTIVE) CompletableFuture.completedFuture(state)
                else repository.observe(id, state.runId, milestone, place, operationId = operationId)
            }
        }
        if (player == null) {
            val pending = enqueue(current, playerId) { operation(store, playerId) }
            pending.whenComplete { _, _ -> current.tasks.runSync {
                if (Bukkit.getPlayer(playerId) == null && current.tails[playerId] === pending) current.tails.remove(playerId)
            } }
            return pending.thenApply { null }
        }
        return request(player, operation, refreshOnReject = true) { active, _ ->
            active.npc?.refresh(player)
        }.thenApply { null }
    }

    private fun observe(
        player: Player,
        milestone: OnboardingMilestone,
        place: OnboardingPlace?,
        verifiedFoothold: Boolean = false,
    ) {
        val current = runtime ?: return
        val progress = current.players[player.uniqueId] ?: return
        if (current.invalidPlaytimes[player.uniqueId] == progress.runId) return
        if (progress.status != OnboardingStatus.ACTIVE || !current.config.allowsQuestWorld(place?.world ?: player.world.name)) return
        val before = progress.milestones
        request(player, { store, id -> store.observe(id, progress.runId, milestone, place, verifiedFoothold) }, refreshOnReject = true) { active, updated ->
            if (updated == null || updated.runId != progress.runId) { active.npc?.refresh(player); return@request }
            active.npc?.refresh(player)
            if (OnboardingMilestone.FOOTHOLD_COMPLETE in updated.milestones && OnboardingMilestone.FOOTHOLD_COMPLETE !in before) {
                MetricsModule.recordProductOutcome(player, ProductOutcome.FOOTHOLD_COMPLETE, ProductFeature.LANDS, ProductEntryPoint.GAMEPLAY)
            }
        }
    }

    /** Serializes this player's Redis requests without blocking the gameplay thread. */
    private fun request(
        player: Player,
        operation: (OnboardingStore, UUID) -> CompletableFuture<OnboardingProgress?>,
        refreshOnReject: Boolean = false,
        pendingToken: Long? = null,
        passive: Boolean = false,
        complete: (Runtime, OnboardingProgress?) -> Unit,
    ): CompletableFuture<OnboardingProgress?> {
        val current = runtime ?: return CompletableFuture.completedFuture(null)
        if (!current.permits(player)) return CompletableFuture.completedFuture(null)
        val store = current.store
        if (store == null) {
            if (pendingToken != null) current.menu.finish(player, pendingToken, "Хранилище квеста недоступно. Попробуй позже.")
            else if (!passive) message(player, "<red>Хранилище начального квеста недоступно. Попробуй позже.")
            return CompletableFuture.failedFuture(IllegalStateException("Quest storage unavailable"))
        }
        val playerId = player.uniqueId
        val sequence = (current.requests[playerId] ?: 0L) + 1L
        current.requests[playerId] = sequence
        val pending = enqueue(current, playerId) {
            operation(store, playerId).thenCompose { result ->
                if (result == null && refreshOnReject) store.load(playerId) else CompletableFuture.completedFuture(result)
            }
        }
        pending.whenCompleteSync(current.tasks) { progress, failure ->
            if (runtime !== current || !player.isOnline || Bukkit.getPlayer(playerId) !== player || !current.permits(player)) return@whenCompleteSync
            if (current.requests[playerId] != sequence) {
                if (pendingToken != null && current.menu.isCurrent(player, pendingToken)) open(player)
                return@whenCompleteSync
            }
            if (failure != null) {
                if (pendingToken != null) current.menu.finish(player, pendingToken, "Не удалось сохранить квест. Попробуй ещё раз.")
                else if (!passive) message(player, "<red>Не удалось сохранить квест. Прогресс не подтверждён, попробуй ещё раз.")
                return@whenCompleteSync
            }
            current.loaded += playerId
            val previousProgress = current.players[playerId]
            if (progress == null) current.players.remove(playerId) else current.players[playerId] = progress
            refreshHud(current, player)
            complete(current, progress)
            current.players[playerId]?.let { updated ->
                val enteredBuild = awaitsBuild(updated) &&
                    (previousProgress == null || previousProgress.runId != updated.runId || !awaitsBuild(previousProgress))
                samplePlaytime(current, player, force = enteredBuild)
                reconcileRewards(current, player, updated)
            }
        }
        return pending
    }

    /** Native counters advance only while playing; absolute high-water samples are safe to repeat. */
    private fun samplePlaytime(current: Runtime, player: Player, force: Boolean = false) {
        val store = current.playtime ?: return
        val progress = current.players[player.uniqueId]?.takeIf { it.status == OnboardingStatus.ACTIVE } ?: return
        if (!current.permits(player)) return
        if (current.invalidPlaytimes[player.uniqueId] == progress.runId) {
            expireActiveRun(current, player, progress.runId)
            return
        }
        val server = ARC.serverName?.takeIf(String::isNotBlank) ?: return
        val key = "${player.uniqueId}:${progress.runId}"
        val previous = current.playtimeTails[key]
        if (!force && previous?.isDone == false) return
        val counter = runCatching { player.getStatistic(Statistic.PLAY_ONE_MINUTE) }.getOrElse { failure ->
            if (current.playtimeFailures.add(player.uniqueId)) warn("Initial quest native playtime unavailable for {}", player.uniqueId, failure)
            return
        }
        val pending = (previous?.handle { _, _ -> Unit } ?: CompletableFuture.completedFuture(Unit))
            .thenCompose { store.sample(player.uniqueId, progress.runId, server, counter,
                suggestBuild = OnboardingMilestone.FOOTHOLD_COMPLETE in progress.milestones) }
        current.playtimeTails[key] = pending
        current.pending += pending
        pending.whenComplete { _, _ ->
            current.pending.remove(pending)
        }
        pending.whenCompleteSync(current.tasks) { state, failure ->
            // A queued transition sample supersedes its predecessor, including its cached deadline.
            if (!current.playtimeTails.remove(key, pending) || runtime !== current) return@whenCompleteSync
            val latest = current.players[player.uniqueId]?.takeIf { it.runId == progress.runId && it.status == OnboardingStatus.ACTIVE }
                ?: return@whenCompleteSync
            if (failure != null || state == null) {
                if (current.playtimeFailures.add(player.uniqueId)) warn("Initial quest playtime was not confirmed for {}", player.uniqueId, failure)
                if (current.players[player.uniqueId]?.status == OnboardingStatus.ACTIVE &&
                    generateSequence(failure) { it.cause }.any { it is OnboardingPlaytime.CounterMovedBackwards }) {
                    current.invalidPlaytimes[player.uniqueId] = progress.runId
                    refreshHud(current, player)
                    expireActiveRun(current, player, progress.runId)
                }
                return@whenCompleteSync
            }
            current.playtimeFailures.remove(player.uniqueId)
            current.played[player.uniqueId] = progress.runId to state
            refreshHud(current, player)
            if (state.remainingTicks(awaitsBuild(latest)) <= 0) {
                expireActiveRun(current, player, progress.runId, awaitingBuildOnly = !state.expired)
            }
        }
    }

    private fun expireActiveRun(current: Runtime, player: Player, runId: String, awaitingBuildOnly: Boolean = false) {
        val key = "${player.uniqueId}:$runId"
        if (!current.expiring.add(key)) return
        enqueue(current, player.uniqueId) { requireNotNull(current.store).expireActive(player.uniqueId, runId, awaitingBuildOnly) }
            .whenCompleteSync(current.tasks) { updated, failure ->
                current.expiring.remove(key)
                if (failure == null && runtime === current && updated != null && current.players[player.uniqueId]?.runId == runId) {
                    current.players[player.uniqueId] = updated
                    refreshHud(current, player)
                    current.npc?.refresh(player)
                }
            }
    }

    private fun awaitsBuild(progress: OnboardingProgress): Boolean =
        OnboardingMilestone.FOOTHOLD_COMPLETE in progress.milestones && OnboardingMilestone.AUTOBUILD_STARTED !in progress.milestones

    private fun reconcileRewards(current: Runtime, player: Player, progress: OnboardingProgress) {
        if (!current.permits(player)) return
        val rewards = current.rewards ?: return
        val pending = rewards.reconcile(player, progress,
            Math.multiplyExact(current.config.coinsPerStep, 100L), Math.multiplyExact(current.config.tokensPerStep, 100L))
        current.pending += pending
        pending.whenComplete { _, failure ->
            current.pending.remove(pending)
            if (failure != null) error("Initial quest reward settlement failed for {}", player.uniqueId, failure)
        }
    }

    /** One durable FIFO shared by online actions and construction callbacks for offline owners. */
    private fun enqueue(
        current: Runtime,
        playerId: UUID,
        operation: () -> CompletableFuture<OnboardingProgress?>,
    ): CompletableFuture<OnboardingProgress?> {
        val previous = current.tails[playerId] ?: CompletableFuture.completedFuture(null)
        val pending = previous.handle { _, _ -> Unit }.thenCompose { operation() }
        current.tails[playerId] = pending
        current.pending += pending
        pending.whenComplete { _, failure ->
            current.pending.remove(pending)
            if (failure != null) error("Initial quest operation failed for {}", playerId, failure)
        }
        return pending
    }

    private fun place(player: Player, worldName: String?, blockX: Int, blockZ: Int): OnboardingPlace? =
        runCatching { OnboardingPlace.fromBlock(requireNotNull(worldName), blockX, blockZ) }
            .onFailure { failure -> error("Could not normalize initial quest place for {}", player.name, failure) }.getOrNull()

    private fun message(player: Player, text: String) = player.sendMessage(TextUtil.mm(text))
}
