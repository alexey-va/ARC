package ru.arc.adapt

import art.arcane.adapt.Adapt
import art.arcane.adapt.AdaptConfig
import art.arcane.adapt.api.world.PlayerData
import art.arcane.adapt.api.xp.XP
import net.kyori.adventure.text.Component
import net.kyori.adventure.text.format.NamedTextColor
import org.bukkit.GameMode
import org.bukkit.Location
import org.bukkit.Material
import org.bukkit.Statistic
import org.bukkit.entity.Enemy
import org.bukkit.entity.Player
import org.bukkit.event.EventHandler
import org.bukkit.event.EventPriority
import org.bukkit.event.HandlerList
import org.bukkit.event.Listener
import org.bukkit.event.block.BlockBreakEvent
import org.bukkit.event.entity.CreatureSpawnEvent
import org.bukkit.event.entity.EntityDeathEvent
import org.bukkit.event.player.PlayerStatisticIncrementEvent
import org.bukkit.plugin.java.JavaPlugin
import ru.arc.ARC
import ru.arc.core.sync
import ru.arc.gui.ArcMenus
import ru.arc.onboarding.OnboardingQuestNpc
import ru.arc.worldcontent.FurnitureDialogs
import kotlin.math.abs

internal data class TrainingPlace(val x: Int, val y: Int, val z: Int) {
    companion object {
        const val HORIZONTAL_RADIUS = 15
        const val VERTICAL_RADIUS = 10
    }

    fun reached(px: Double, py: Double, pz: Double): Boolean {
        val dx = px - x
        val dz = pz - z
        return abs(py - y) <= VERTICAL_RADIUS && dx * dx + dz * dz <= HORIZONTAL_RADIUS * HORIZONTAL_RADIUS
    }
}

internal enum class Training(
    val code: Int, val title: String, val objective: String,
    val hint: String = "На спавне следуйте за компасом", val goal: Int = 1, val place: TrainingPlace? = null,
) {
    WORKSHOP(1, "Мастерская мебели", "Найдите мастерскую мебели", place = TrainingPlace(-35, 79, -34)),
    FARM(2, "Портал фермы", "Найдите портал фермы", place = TrainingPlace(39, 72, 28)),
    GUILD(3, "Гильдия искателей", "Найдите гильдию искателей", place = TrainingPlace(33, 67, 21)),
    CRAFT(4, "Сделайте факелы", "Сделайте 8 факелов", "Подойдёт уголь или древесный уголь", 8),
    MINE(5, "Добудьте камень", "Добудьте 16 блоков камня", "Глубинный сланец тоже подходит", 16),
    KILL(6, "Убейте монстров", "Убейте 3 монстров", "Только те, что появились сами", 3);

    // Keep the original three accepted routes (-1, -2, -3). The tens store completed actions.
    fun state(done: Int = 0): Long = -code - 10L * done
    fun visited(mask: Int) = mask and (1 shl code) != 0
}

internal const val TRAINING_STAT = "arc.selin.daily"
internal const val TRAINING_DAY = 86_400_000L
internal const val VISITS_STAT = "arc.selin.visits"
private val visits = Training.entries.filter { it.place != null }
private val actions = Training.entries.filter { it.place == null }

internal fun trainingAvailable(state: Long, now: Long) =
    state == 0L || state > 0 && now - state >= TRAINING_DAY

internal fun activeTraining(state: Long) = Training.entries.firstOrNull {
    state in it.state(it.goal - 1)..it.state() && -state % 10 == it.code.toLong()
}

internal fun trainingCount(state: Long) = (-state / 10).toInt()

// Bit 0 means visits have been observed since the first Spawn session. Missing history is unknown.
internal fun dailyTraining(seed: Long, visitsMask: Int): Training {
    if (visitsMask and 1 != 0 && Math.floorMod(seed, 4) == 0) {
        visits.firstOrNull { !it.visited(visitsMask) }?.let { return it }
    }
    return actions[Math.floorMod(seed, actions.size)]
}

internal fun acceptTraining(data: PlayerData, previous: Long, route: Training, now: Long): Boolean {
    if (!trainingAvailable(previous, now) || data.getStat(TRAINING_STAT) != previous.toDouble()) return false
    if (route.place != null) {
        val mask = data.getStat(VISITS_STAT).toInt()
        if (mask and 1 == 0 || route.visited(mask)) return false
    }
    data.addStat(TRAINING_STAT, (route.state() - previous).toDouble())
    return true
}

/** Apply the counter and, once, the reward to the same fenced profile. Only completion needs a receipt. */
internal fun advanceTraining(
    data: PlayerData, route: Training, amount: Int, now: Long, rewardXp: () -> Double?,
): Boolean {
    val state = data.getStat(TRAINING_STAT).toLong()
    if (amount <= 0 || activeTraining(state) != route) return false
    val done = trainingCount(state)
    if (amount < route.goal - done) {
        data.addStat(TRAINING_STAT, (route.state(done + amount) - state).toDouble())
        return false
    }
    val delta = rewardXp() ?: return false
    data.addStat(TRAINING_STAT, (now - state).toDouble())
    data.giveMasterXp(delta)
    return true
}

internal fun trainingXp(
    xp: Double, earned: Int, rate: Double, cap: Int,
    xpFor: (Double) -> Double, levelFor: (Double) -> Double,
): Double? {
    if (!xp.isFinite() || xp < 0 || !rate.isFinite() || rate <= 0 || earned < 0) return null
    val level = (earned + 1.0) / rate
    if (level > cap) return null
    // The provider numerically inverts its curve at 1e-6 level precision.
    val delta = xpFor((level + 0.00001).coerceAtMost(cap.toDouble())) - xp
    return delta.takeIf { it.isFinite() && it > 0 && (levelFor(xp + it) * rate).toInt() == earned + 1 }
}

internal class AdaptDailyQuest(
    private val owner: JavaPlugin,
    private val adapt: Adapt,
    private val profile: (Player) -> PlayerData?,
    private val skills: (Player) -> Unit,
    private val settings: () -> AdaptConfig = AdaptConfig::get,
) : Listener, AutoCloseable {
    private var closed = false
    private val npc = if (ARC.serverName == "spawn" && owner.server.pluginManager.isPluginEnabled("Citizens")) {
        OnboardingQuestNpc(owner, 427, visible = { true }, eligible = ::eligible, open = ::offer)
            .also { it.start() }
    } else null

    init {
        owner.server.pluginManager.registerEvents(this, owner)
    }

    private fun eligible(player: Player) = !closed && player.world.name == FurnitureDialogs.ORIGIN_WORLD &&
        player.gameMode != GameMode.SPECTATOR && profile(player)?.let { data ->
            trainingAvailable(data.getStat(TRAINING_STAT).toLong(), System.currentTimeMillis()) && belowCap(data)
        } == true

    private fun belowCap(data: PlayerData): Boolean {
        val config = settings()
        return data.maxPower - data.regionPowerBonus < (config.experienceMaxLevel * config.powerPerLevel).toInt()
    }

    private fun offer(player: Player) {
        val data = profile(player) ?: return
        val previous = data.getStat(TRAINING_STAT).toLong()
        val route = dailyTraining(player.uniqueId.hashCode().toLong() + System.currentTimeMillis() / TRAINING_DAY,
            data.getStat(VISITS_STAT).toInt())
        ArcMenus.beginDialogFlow(player)
        val screen = AdaptDialogLayout(ArcMenus.dialogDecoration).training(route, { skills(player) },
            nested = ArcMenus.hasCurrentDialog(player)) {
            ArcMenus.closeDialog(player)
            if (profile(player) !== data || !eligible(player) ||
                !acceptTraining(data, previous, route, System.currentTimeMillis())) return@training
            npc?.clear(player.uniqueId)
            save(player, data, "Селин › ${route.objective}")
        }
        ArcMenus.openDialog(player, screen)
    }

    fun line(player: Player): String? {
        val data = profile(player) ?: return null
        if (closed || !belowCap(data) || player.gameMode == GameMode.SPECTATOR) return null
        val state = data.getStat(TRAINING_STAT).toLong()
        val route = activeTraining(state)
        val here = player.world.name == FurnitureDialogs.ORIGIN_WORLD
        return when {
            route != null && route.place == null -> "&6| &e${route.title} &f${trainingCount(state)}/${route.goal}"
            route != null && here -> "&6| &e${route.title}"
            route != null -> "&6| &eЗадание Селин &f/spawn"
            !trainingAvailable(state, System.currentTimeMillis()) -> null
            here && npc != null -> "&6| &eЗадание дня &f· Селин"
            !here -> "&6| &eЗадание дня &f· Селин /spawn"
            else -> null
        }
    }

    fun activeVisitTarget(player: Player): Location? {
        if (closed || player.gameMode == GameMode.SPECTATOR || player.world.name != FurnitureDialogs.ORIGIN_WORLD) return null
        val data = profile(player) ?: return null
        val place = activeTraining(data.getStat(TRAINING_STAT).toLong())?.place ?: return null
        if (!belowCap(data)) return null
        return Location(player.world, place.x.toDouble(), place.y.toDouble(), place.z.toDouble())
    }

    fun tick(player: Player, data: PlayerData?) {
        if (ARC.serverName != "spawn") return
        if (data == null || !belowCap(data) || player.world.name != FurnitureDialogs.ORIGIN_WORLD ||
            player.gameMode == GameMode.SPECTATOR) {
            npc?.clear(player.uniqueId)
            return
        }
        val state = data.getStat(TRAINING_STAT).toLong()
        val route = activeTraining(state)
        val pos = player.location
        val previous = data.getStat(VISITS_STAT).toInt()
        var mask = if (player.hasPlayedBefore()) previous else previous or 1
        var reached = false
        for (visit in visits) {
            if (visit.place!!.reached(pos.x, pos.y, pos.z)) {
                mask = mask or (1 shl visit.code)
                if (visit == route) reached = true
            }
        }
        if (mask != previous) data.addStat(VISITS_STAT, (mask - previous).toDouble())
        if (trainingAvailable(state, System.currentTimeMillis())) npc?.refresh(player)
        else npc?.clear(player.uniqueId)
        if (reached && route != null) advance(player, data, route, 1)
    }

    // Vanilla counts the output actually taken, including shift-crafts, and successful tool harvests.
    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    fun onStatistic(event: PlayerStatisticIncrementEvent) {
        val route = when (event.statistic) {
            Statistic.CRAFT_ITEM -> if (event.material == Material.TORCH) Training.CRAFT else return
            Statistic.MINE_BLOCK -> if (event.player.gameMode != GameMode.CREATIVE && stone(event.material)) Training.MINE else return
            else -> return
        }
        record(event.player, route, event.newValue - event.previousValue)
    }

    // Creative has no harvested drops or mining statistic. Count the accepted break once instead.
    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    fun onCreativeBreak(event: BlockBreakEvent) {
        if (event.player.gameMode == GameMode.CREATIVE && stone(event.block.type) && event.block.world == event.player.world) {
            record(event.player, Training.MINE, 1)
        }
    }

    private fun stone(type: Material?) = type == Material.STONE || type == Material.DEEPSLATE

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    fun onDeath(event: EntityDeathEvent) {
        val mob = event.entity
        if (mob !is Enemy || mob.entitySpawnReason != CreatureSpawnEvent.SpawnReason.NATURAL) return
        val player = mob.killer ?: return
        if (event.damageSource.causingEntity === player && mob.world == player.world) record(player, Training.KILL, 1)
    }

    private fun record(player: Player, route: Training, amount: Int) {
        if (closed || player.gameMode == GameMode.SPECTATOR || amount <= 0 ||
            settings().isWorldBlacklisted(player.world)) return
        val data = profile(player) ?: return
        if (activeTraining(data.getStat(TRAINING_STAT).toLong()) == route && belowCap(data)) {
            advance(player, data, route, amount)
        }
    }

    private fun advance(player: Player, data: PlayerData, route: Training, amount: Int) {
        val completed = advanceTraining(data, route, amount, System.currentTimeMillis()) {
            val cfg = settings()
            trainingXp(data.masterXp, data.maxPower - data.regionPowerBonus, cfg.powerPerLevel,
                cfg.experienceMaxLevel, XP::getXpForLevel, XP::getLevelForXp)
        }
        if (completed) save(player, data, "Задание Селин выполнено!")
    }

    private fun save(player: Player, data: PlayerData, message: String) {
        val id = player.uniqueId
        val online = adapt.adaptServer.getOnlineAdaptPlayer(id) ?: return
        val state = data.getStat(TRAINING_STAT)
        online.checkpoint().whenComplete { _, error ->
            if (error != null) owner.logger.warning("Adapt training checkpoint for $id: ${error.javaClass.simpleName}")
            sync {
                if (!closed && profile(player) === data && data.getStat(TRAINING_STAT) == state) {
                    player.sendMessage(if (error == null) Component.text(message, NamedTextColor.GREEN)
                        else Component.text("Селин · Сохранение задания не подтверждено.", NamedTextColor.YELLOW))
                }
            }
        }
    }

    override fun close() {
        closed = true
        HandlerList.unregisterAll(this)
        npc?.close()
    }
}
