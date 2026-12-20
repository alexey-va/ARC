package ru.arc.adapt

import org.bukkit.entity.Player
import ru.arc.gui.ArcMenus

/** Main thread. Reads the loaded profile on each visit, including Back and post-transaction refreshes. */
internal class AdaptDialog(
    private val read: (Player, String?) -> AdaptView?,
    private val learn: (Player, AdaptOffer) -> String?,
    private val details: ((Player, String, String) -> Unit)? = null,
) {
    fun open(player: Player) {
        ArcMenus.beginDialogFlow(player)
        show(player)
    }

    private fun guide(player: Player) {
        val layout = AdaptDialogLayout(ArcMenus.dialogDecoration)
        val screen = layout.guide(read(player, "kinetics")) { show(player, it) }
        ArcMenus.openDialog(player, screen, reopen = { guide(player) })
    }

    private fun show(
        player: Player, skillId: String? = null, abilityId: String? = null, page: Int = 0, notice: String? = null,
    ) {
        val layout = AdaptDialogLayout(ArcMenus.dialogDecoration)
        val view = read(player, skillId)
        val skill = view?.skills?.firstOrNull { it.id == skillId }
        val ability = skill?.abilities?.firstOrNull { it.id == abilityId }
        val reopen = { show(player, skillId, abilityId, page) }
        val screen = when {
            view == null || view.skills.isEmpty() ||
                (skillId != null && skill == null) || (abilityId != null && ability == null) ->
                layout.unavailable(skillId, abilityId, view == null, reopen)
            skill == null -> layout.skills(view, page,
                select = { show(player, it) }, turn = { show(player, page = it) }, guide = { guide(player) })
            ability == null -> layout.skill(view, skill, page, notice,
                select = { show(player, skill.id, it, page) }, turn = { show(player, skill.id, page = it) })
            else -> layout.ability(view, skill, ability, notice,
                learn = { offer ->
                    val failure = learn(player, offer)
                    if (failure == null) {
                        show(player, skill.id, page = page, notice = "Вы изучили «${ability.name}» · ур. ${offer.level}")
                    } else show(player, skill.id, ability.id, page, failure)
                },
                details = details?.let { open -> { open(player, skill.id, ability.id) } },
            )
        }
        ArcMenus.openDialog(player, screen, reopen = reopen)
    }
}
