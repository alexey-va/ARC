package ru.arc.adapt

import art.arcane.adapt.Adapt
import art.arcane.adapt.AdaptConfig
import art.arcane.adapt.api.adaptation.Adaptation
import art.arcane.adapt.api.adaptation.AdaptationLearningTransaction.Result
import art.arcane.adapt.api.adaptation.AdaptationRequirements
import art.arcane.adapt.api.skill.Skill
import art.arcane.adapt.api.world.PlayerData
import art.arcane.adapt.api.world.PlayerSkillLine
import art.arcane.adapt.api.xp.XP
import net.kyori.adventure.text.serializer.legacy.LegacyComponentSerializer
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer
import org.bukkit.entity.Player
import org.bukkit.plugin.Plugin
import org.bukkit.plugin.java.JavaPlugin
import ru.arc.core.repeating
import ru.arc.core.ticks
import ru.arc.sidebar.SidebarSkillChoice
import java.util.IdentityHashMap

/** Bukkit thread only. A menu visit must never create a profile, a skill line or a learned level. */
internal class AdaptHook(owner: JavaPlugin, plugin: Plugin, lands: Plugin?) : AutoCloseable {
    private val adapt = plugin as Adapt
    private val guard = bindAdaptLandsProtection(owner, adapt, lands)
    private val dialog = AdaptDialog(::read, ::learn, ::details)
    private var closed = false
    val active: Boolean get() = !closed && adapt.isEnabled && adapt.adaptServer != null
    private val progress = IdentityHashMap<Player, AdaptProgress>()
    // Adapt 2.2.7 batches XP and exposes no level-up event. Read only online, settled profiles.
    private val notices = repeating(period = 20.ticks, delay = 5.ticks) { notifyProgress() }

    override fun close() {
        closed = true
        notices.cancel()
        progress.clear()
        guard?.close()
    }

    fun diagnostics(): String {
        if (!active) return "Adapt offline"
        val cfg = AdaptConfig.get()
        return "Adapt ${adapt.pluginMeta.version} skills=${skills().size} language=${cfg.language} " +
            "sql=${cfg.sql.isEnabled} redis=${cfg.redis.isEnabled} lands=${guard != null} " +
            "vault=${cfg.learningEconomy.isEnabled} creativeXp=${cfg.isXpInCreative}"
    }

    fun open(player: Player) = dialog.open(player)

    private fun profile(player: Player): PlayerData? {
        if (!active || !player.isOnline) return null
        val online = adapt.adaptServer.getOnlineAdaptPlayer(player.uniqueId) ?: return null
        return online.data.takeIf { online.player === player && online.isRuntimeReady }
    }

    private fun skills() = adapt.adaptServer.skillRegistry.skills.filter { it.isEnabled }

    private fun notifyProgress() {
        if (!active) {
            progress.clear()
            return
        }
        progress.keys.removeIf { !it.isOnline }
        for (player in adapt.server.onlinePlayers) {
            val data = profile(player)
            if (data == null) {
                progress.remove(player)
                continue
            }
            val session = progress[player]?.takeIf { it.data === data }
                ?: AdaptProgress(data).also { progress[player] = it }
            val points = session.newPoints()
            if (points > 0) player.sendMessage(adaptNoticeText(points))
        }
    }

    private fun read(player: Player, selected: String?): AdaptView? {
        val data = profile(player) ?: return null
        val maxLevel = AdaptConfig.get().experienceMaxLevel
        val visible = skills().filter { it.hasUsePermission(player, it) }.map { skill ->
            val line = data.getSkillLineNullable(skill.name)
            val level = line?.level ?: 0
            val maxed = level >= maxLevel
            val abilities = if (selected == null || selected == skill.name) skill.adaptations
                .filter { it.isEnabled && it.hasUsePermission(player, it) }
                .map { abilityView(it, line, data, includeDescription = selected != null) } else emptyList()
            AdaptSkillView(
                skill.name, plain(skill.localizedName), plain(skill.description), level,
                if (line == null) 0.0 else if (maxed) line.xp else (line.xp - line.minimumXPForLevel).coerceAtLeast(0.0),
                if (maxed) null else line?.getXPForLevelUp() ?: XP.getXpForLevel(1.0), abilities, line?.knowledge ?: 0L,
            )
        }.sortedWith(compareBy<AdaptSkillView> { SKILL_ORDER[it.id] ?: Int.MAX_VALUE }.thenBy { it.id })
        val maxPower = data.maxPower
        val remaining = xpToNextPower(
            data.masterXp, maxPower - data.regionPowerBonus, AdaptConfig.get().powerPerLevel, maxLevel, XP::getXpForLevel,
        )
        return AdaptView(data.level, data.availablePower, visible, maxPower, remaining)
    }

    private fun abilityView(
        ability: Adaptation<*>, line: PlayerSkillLine?, data: PlayerData, includeDescription: Boolean = false,
    ): AdaptAbilityView {
        val level = line?.adaptations?.get(ability.name)?.takeUnless { it.isRegionGranted }?.level?.coerceAtLeast(0) ?: 0
        val maxed = level >= ability.maxLevel
        val missing = AdaptationRequirements.missing(ability, data)
        val blocked = when {
            AdaptConfig.get().learningEconomy.isEnabled -> "Изучение за деньги в этом меню недоступно."
            missing.isNotEmpty() -> missing.joinToString(", ", prefix = "Требуется ") {
                val name = AdaptationRequirements.find(it.adaptationId())?.displayName
                "«${plain(name).ifEmpty { "Другая способность" }}» ур. ${it.level()}"
            }
            else -> null
        }
        return AdaptAbilityView(
            ability.name, plain(ability.displayName), if (includeDescription) plain(ability.description) else "",
            level, ability.maxLevel,
            if (maxed) null else ability.getCostFor(level + 1, level), blocked,
            if (maxed) 0 else ability.getPowerCostFor(level + 1, level), ability.isPermanent,
        )
    }

    private fun resolve(player: Player, skillId: String, abilityId: String): Adaptation<*>? {
        val skill = adapt.adaptServer.skillRegistry.getSkill(skillId) ?: return null
        if (!skill.isEnabled || skill.name != skillId || !skill.hasUsePermission(player, skill)) return null
        return skill.adaptations.firstOrNull {
            it.name == abilityId && it.skill === skill && it.isEnabled && it.hasUsePermission(player, it)
        }
    }

    private fun learn(player: Player, offer: AdaptOffer): String? {
        val data = profile(player) ?: return "Данные навыков ещё загружаются."
        val ability = resolve(player, offer.skillId, offer.abilityId) ?: return "Способность недоступна."
        val line = data.getSkillLineNullable(offer.skillId)
        val current = abilityView(ability, line, data)
        validateOffer(offer, current, line?.knowledge ?: 0L, data.availablePower)?.let { return it }
        // Adapt owns the transaction, including requirements, persistence, dispatch and cost accounting.
        return when (ability.learn(player, offer.level, false)) {
            Result.LEARNED -> null
            Result.INSUFFICIENT_POWER -> "Не хватает очков навыков. Повышайте уровни любых навыков."
            Result.INSUFFICIENT_KNOWLEDGE -> "Не хватает знаний."
            else -> "Не удалось изучить способность. Проверьте условия и попробуйте снова."
        }
    }

    private fun details(player: Player, skillId: String, abilityId: String) {
        val ability = profile(player)?.let { resolve(player, skillId, abilityId) }
        if (ability == null || AdaptConfig.get().learningEconomy.isEnabled || !ability.openGui(player, true)) {
            player.sendMessage("Сведения о способности пока недоступны.")
        }
    }

    fun choices(): List<SidebarSkillChoice> = if (!active) emptyList() else skills()
        .map { SidebarSkillChoice("adapt:${it.name}", plain(it.localizedName)) }
        .sortedBy { it.name }

    fun sidebar(player: Player, selected: List<String>): Map<String, String> {
        val data = profile(player) ?: return emptyMap()
        val pinned = selected.mapNotNull { id ->
            if (!id.startsWith("adapt:")) return@mapNotNull null
            adapt.adaptServer.skillRegistry.getSkill(id.removePrefix("adapt:"))
                ?.takeIf { id == "adapt:${it.name}" && it.isEnabled && it.hasUsePermission(player, it) }
        }
        // An old AuraSkills selection remains valid on rollback. Ignore stale keys here.
        val rows = pinned.ifEmpty {
            skills().filter { it.hasUsePermission(player, it) }.sortedWith(compareByDescending<Skill<*>> { data.getSkillLineNullable(it.name)?.xp ?: 0.0 }
                .thenBy { SKILL_ORDER[it.name] ?: Int.MAX_VALUE }.thenBy { it.name })
        }
        return rows.take(2).mapIndexed { index, skill ->
            val line = data.getSkillLineNullable(skill.name)
            val level = line?.level ?: 0
            val percent = when {
                level >= AdaptConfig.get().experienceMaxLevel -> 100
                line == null -> 0
                else -> adaptProgressPercent(line.xp - line.minimumXPForLevel, line.getXPForLevelUp())
            }
            "%arc_sidebar_skill_${index + 1}%" to "${plain(skill.localizedName)} &e$level &fур. &7• &a$percent%"
        }.toMap()
    }

    private companion object {
        val SKILL_ORDER = listOf(
            "pickaxe", "axes", "excavation", "herbalism", "crafting", "architect", "swords", "ranged",
            "blocking", "hunter", "taming", "agility", "brewing", "enchanting", "seaborne", "discovery",
            "nether", "rift", "chronos", "stealth", "unarmed", "kinetics", "golemancy", "tragoul",
        ).withIndex().associate { it.value to it.index }

        fun plain(value: String?): String = PlainTextComponentSerializer.plainText()
            .serialize(LegacyComponentSerializer.legacySection().deserialize(value.orEmpty().replace('&', '§'))).trim()
    }
}

/** Match the XP bar in the dialog, even when the level curve is nonlinear. */
internal fun adaptProgressPercent(xp: Double, required: Double): Int =
    if (!xp.isFinite() || !required.isFinite() || required <= 0.0) 0
    else (100.0 * xp / required).toInt().coerceIn(0, 100)

/** The quoted target, price and permanence must still match at the time of the click. */
internal fun validateOffer(offer: AdaptOffer, current: AdaptAbilityView, knowledge: Long, power: Int): String? = when {
    current.blockedReason != null -> current.blockedReason
    current.id != offer.abilityId || current.level >= current.maxLevel || current.level + 1 != offer.level ||
        current.permanent != offer.permanent || current.cost != offer.cost || current.power != offer.power ||
        offer.cost < 0 || offer.power < 0 -> "Условия изменились. Проверьте стоимость и уровень."
    knowledge < offer.cost -> "Не хватает знаний."
    power < offer.power -> "Не хватает очков навыков. Повышайте уровни любых навыков."
    else -> null
}
