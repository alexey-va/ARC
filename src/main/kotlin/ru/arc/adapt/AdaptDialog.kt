package ru.arc.adapt

import org.bukkit.entity.Player
import ru.arc.gui.ArcMenus
import ru.arc.gui.MenuEscapeBehavior

/** Main thread. Reads the loaded profile on each visit, including Back and post-transaction refreshes. */
internal class AdaptDialog(
    private val read: (Player, String?) -> AdaptView?,
    private val learn: (Player, AdaptOffer) -> String?,
    private val refund: ((Player, String, String, Int) -> String?)? = null,
) {
    fun open(player: Player) {
        ArcMenus.beginDialogFlow(player)
        // Beginning an external flow clears history. A nested launch from Help or Selin retains it.
        val back = ArcMenus.hasCurrentDialog(player) && MenuEscapeBehavior.goesBack(player)
        show(player, nested = back)
    }

    private fun guide(player: Player) {
        val layout = AdaptDialogLayout(ArcMenus.dialogDecoration)
        val screen = layout.guide(read(player, "kinetics")) { show(player, it) }
        ArcMenus.openDialog(player, screen, reopen = { guide(player) })
    }

    private fun find(player: Player, initial: String = "") {
        val layout = AdaptDialogLayout(ArcMenus.dialogDecoration)
        var entered = initial
        val screen = layout.find(initial) { request ->
            entered = request.query
            results(player, request)
        }
        ArcMenus.openDialog(player, screen, reopen = { find(player, entered) })
    }

    private fun results(player: Player, search: AdaptSearch, page: Int = 0, notice: String? = null) {
        val reopen = { results(player, search, page) }
        val layout = AdaptDialogLayout(ArcMenus.dialogDecoration)
        // A search needs names and live offers, never all 260 descriptions.
        val view = read(player, null)
        val screen = if (view == null) layout.unavailable(null, null, true, reopen, nested = true, screenId = "adapt.results")
        else layout.results(view, search, page,
            select = { hit, direct ->
                val source = hit.sourcePage
                if (direct) show(player, hit.skill.id, hit.ability.id, source,
                    changed = { results(player, search, page, it) })
                else show(player, hit.skill.id, page = source)
            },
            turn = { results(player, search, it) }, change = { find(player, search.query) }, notice = notice,
        )
        ArcMenus.openDialog(player, screen, reopen = reopen)
    }

    private fun show(
        player: Player, skillId: String? = null, abilityId: String? = null, page: Int = 0, notice: String? = null,
        nested: Boolean = true, changed: ((String) -> Unit)? = null,
    ) {
        val layout = AdaptDialogLayout(ArcMenus.dialogDecoration)
        val view = read(player, skillId)
        val skill = view?.skills?.firstOrNull { it.id == skillId }
        val ability = skill?.abilities?.firstOrNull { it.id == abilityId }
        val reopen = { show(player, skillId, abilityId, page, nested = nested, changed = changed) }
        fun complete(failure: String?, success: String) {
            when {
                failure != null -> show(player, skillId, abilityId, page, failure, changed = changed)
                changed != null -> changed(success)
                else -> show(player, skillId, page = page, notice = success)
            }
        }
        val screen = when {
            view == null || view.skills.isEmpty() ||
                (skillId != null && skill == null) || (abilityId != null && ability == null) ->
                layout.unavailable(skillId, abilityId, view == null, reopen, nested)
            skill == null -> layout.skills(view, page,
                select = { show(player, it) }, turn = { show(player, page = it, nested = nested) },
                guide = { guide(player) }, search = { find(player) }, nested = nested)
            ability == null -> layout.skill(view, skill, page, notice,
                select = { show(player, skill.id, it, page) }, turn = { show(player, skill.id, page = it) })
            else -> layout.ability(view, skill, ability, notice,
                refund = refund?.let { remove ->
                    { complete(remove(player, skill.id, ability.id, ability.level), "Вы вернули 1 очко навыков.") }
                },
                learn = { offer ->
                    complete(learn(player, offer), "Вы изучили «${ability.name}» · ${offer.level}/${ability.maxLevel}")
                },
            )
        }
        ArcMenus.openDialog(player, screen, reopen = reopen)
    }
}
