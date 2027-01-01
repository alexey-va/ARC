package ru.arc.hooks.elitemobs

import com.magmaguy.elitemobs.config.PartyConfig
import com.magmaguy.elitemobs.parties.PartyManager
import com.magmaguy.elitemobs.parties.PartyOperationResult
import org.bukkit.Bukkit
import org.bukkit.entity.Player

internal data class DungeonPartyView(
    val available: Boolean,
    val inParty: Boolean = false,
    val members: List<DungeonPartyMember> = emptyList(),
    val invitableNames: List<String> = emptyList(),
)

internal data class DungeonPartyMember(val name: String, val leader: Boolean, val online: Boolean)

internal class DungeonParties {
    fun view(player: Player): DungeonPartyView {
        if (!PartyConfig.isEnabled() || !player.hasPermission("elitemobs.party")) return DungeonPartyView(false)
        val party = current(player)
        if (party == null) return DungeonPartyView(
            available = true,
            invitableNames = PartyManager.getInvitablePlayers(player).map(Player::getName),
        )
        return party.copy(invitableNames = PartyManager.getInvitablePlayers(player).map(Player::getName))
    }

    fun current(player: Player): DungeonPartyView? {
        if (!PartyConfig.isEnabled()) return null
        val party = PartyManager.getParty(player.uniqueId) ?: return null
        return DungeonPartyView(
            available = true,
            inParty = true,
            members = party.membersInDisplayOrder.map { id ->
                val online = Bukkit.getPlayer(id)
                // This snapshot also feeds the sidebar. Only consult the local profile cache on the tick thread.
                val name = online?.name ?: Bukkit.createProfile(id).apply { completeFromCache() }.name ?: "Игрок"
                DungeonPartyMember(name, id == party.leader, online != null)
            },
        )
    }

    fun create(player: Player): PartyOperationResult = PartyManager.create(player, false)
    fun invite(player: Player, target: String): PartyOperationResult = PartyManager.invite(player, target.trim(), true)
    fun accept(player: Player): PartyOperationResult = PartyManager.accept(player, true)
    fun leave(player: Player): PartyOperationResult = PartyManager.leave(player, true)
}
