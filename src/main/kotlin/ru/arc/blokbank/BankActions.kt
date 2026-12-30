package ru.arc.blokbank

import net.luckperms.api.LuckPermsProvider
import org.bukkit.entity.Player
import ru.arc.ARC
import ru.arc.board.BoardManager
import ru.arc.hooks.luckperms.hasMasterRank
import java.util.UUID

internal object BankActions {
    fun available() = ARC.serverName.equals("spawn", ignoreCase = true)

    fun request(player: Player, command: BankCommand, valid: () -> Boolean, done: (BankReply) -> Unit) =
        dispatch(player, command, valid, done, ::available)

    /** Answering a call works away from Spawn. This route cannot transfer a single coin. */
    fun phone(player: Player, command: BankCommand, valid: () -> Boolean, done: (BankReply) -> Unit) {
        if (command !is BankCommand.Answer && command !== BankCommand.Read) return done(BankReply(BankStatus.UNAVAILABLE))
        dispatch(player, command, valid, done) { true }
    }

    private fun dispatch(player: Player, command: BankCommand, valid: () -> Boolean, done: (BankReply) -> Unit,
                         allowed: () -> Boolean) {
        val runtime = BoardManager.runtime
        if (!allowed() || runtime == null) return done(BankReply(BankStatus.UNAVAILABLE))
        val id = player.uniqueId
        runtime.request(player, BankReply(BankStatus.BUSY), BankReply(BankStatus.UNAVAILABLE), done,
            readOnly = command === BankCommand.Read) {
            if (!main { allowed() && current(player) && valid() }) return@request BankReply(BankStatus.STALE)
            bank.handle(id, command, { eligible(id) }) { allowed() && current(player) && valid() }
        }
    }

    /** Inspect only the cached user. No rank or unavailable provider never prevents paying an existing debt. */
    private fun eligible(id: UUID): Boolean = try {
        LuckPermsProvider.get().userManager.getUser(id)?.let { hasMasterRank(it.nodes) } == true
    } catch (_: IllegalStateException) {
        false
    } catch (_: LinkageError) {
        false
    }
}
