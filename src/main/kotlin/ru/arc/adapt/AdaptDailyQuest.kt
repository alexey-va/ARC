package ru.arc.adapt

import art.arcane.adapt.Adapt
import art.arcane.adapt.AdaptConfig
import art.arcane.adapt.api.world.PlayerData
import art.arcane.adapt.api.xp.XP
import net.kyori.adventure.text.Component
import net.kyori.adventure.text.format.NamedTextColor
import org.bukkit.GameMode
import org.bukkit.entity.Player
import org.bukkit.plugin.java.JavaPlugin
import ru.arc.ARC
import ru.arc.core.sync
import ru.arc.gui.ArcMenus
import ru.arc.onboarding.OnboardingQuestNpc
import ru.arc.worldcontent.FurnitureDialogs
import kotlin.math.abs

internal enum class Training(val code: Int, val title: String, val x: Int, val y: Int, val z: Int) {
    WORKSHOP(1, "Мастерская мебели", -35, 79, -34),
    FARM(2, "Портал фермы", 39, 72, 28),
    GUILD(3, "Гильдия искателей", 33, 67, 21);

    fun reached(px: Double, py: Double, pz: Double): Boolean {
        val dx = px - x
        val dz = pz - z
        return abs(py - y) <= 5 && dx * dx + dz * dz <= 36
    }
}

// One signed stat in the same serialized profile as masterXp. Negative = accepted route,
// positive = last completion in epoch millis. No second wallet or cross-server claim.
internal const val TRAINING_STAT = "arc.selin.daily"
internal const val TRAINING_DAY = 86_400_000L

internal fun trainingAvailable(state: Long, now: Long) =
    state == 0L || state > 0 && now - state >= TRAINING_DAY

internal fun activeTraining(state: Long) = Training.entries.firstOrNull { state == -it.code.toLong() }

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
) : AutoCloseable {
    private var closed = false
    private val npc = if (ARC.serverName == "spawn" && owner.server.pluginManager.isPluginEnabled("Citizens")) {
        OnboardingQuestNpc(owner, 427, visible = { true }, eligible = ::eligible, open = ::offer)
            .also { it.start() }
    } else null

    private fun eligible(player: Player) = !closed && player.world.name == FurnitureDialogs.ORIGIN_WORLD &&
        player.gameMode != GameMode.SPECTATOR && profile(player)?.let { data ->
            trainingAvailable(data.getStat(TRAINING_STAT).toLong(), System.currentTimeMillis()) && belowCap(data)
        } == true

    private fun belowCap(data: PlayerData): Boolean {
        val config = AdaptConfig.get()
        return data.maxPower - data.regionPowerBonus < (config.experienceMaxLevel * config.powerPerLevel).toInt()
    }

    private fun offer(player: Player) {
        val data = profile(player) ?: return
        val previous = data.getStat(TRAINING_STAT).toLong()
        val route = Training.entries[Math.floorMod(player.uniqueId.hashCode().toLong() +
            System.currentTimeMillis() / TRAINING_DAY, Training.entries.size)]
        ArcMenus.beginDialogFlow(player)
        val screen = AdaptDialogLayout(ArcMenus.dialogDecoration).training(route, { skills(player) }) {
            ArcMenus.closeDialog(player)
            if (profile(player) !== data || !eligible(player) || data.getStat(TRAINING_STAT).toLong() != previous) return@training
            data.addStat(TRAINING_STAT, -route.code.toDouble() - previous)
            npc?.clear(player.uniqueId)
            save(player, data, "Селин › ${route.title} · ${route.x} ${route.y} ${route.z}")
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
            route != null && here -> "&6| &e${route.title} &f${route.x} ${route.y} ${route.z}"
            route != null -> "&6| &eЗадание Селин &f/spawn"
            !trainingAvailable(state, System.currentTimeMillis()) -> null
            here && npc != null -> "&6| &eЗадание дня &f· Селин &743 71 -30"
            !here -> "&6| &eЗадание дня &f· Селин /spawn"
            else -> null
        }
    }

    fun tick(player: Player, data: PlayerData?) {
        val marker = npc ?: return
        if (data == null || !belowCap(data) || player.world.name != FurnitureDialogs.ORIGIN_WORLD ||
            player.gameMode == GameMode.SPECTATOR) {
            marker.clear(player.uniqueId)
            return
        }
        val state = data.getStat(TRAINING_STAT).toLong()
        if (trainingAvailable(state, System.currentTimeMillis())) {
            marker.refresh(player)
            return
        }
        marker.clear(player.uniqueId)
        val route = activeTraining(state) ?: return
        val pos = player.location
        if (!route.reached(pos.x, pos.y, pos.z)) return
        val cfg = AdaptConfig.get()
        val delta = trainingXp(data.masterXp, data.maxPower - data.regionPowerBonus, cfg.powerPerLevel,
            cfg.experienceMaxLevel, XP::getXpForLevel, XP::getLevelForXp) ?: return
        // Both changes happen in the same tick before Adapt captures the checkpoint.
        data.addStat(TRAINING_STAT, System.currentTimeMillis().toDouble() - state)
        data.giveMasterXp(delta)
        save(player, data, "Задание Селин выполнено!")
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
        npc?.close()
    }
}
