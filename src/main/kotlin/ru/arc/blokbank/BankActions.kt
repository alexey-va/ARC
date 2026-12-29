package ru.arc.blokbank

import org.bukkit.entity.Player
import ru.arc.ARC
import ru.arc.board.BoardManager

internal object BankActions {
    fun available() = ARC.serverName.equals("spawn", ignoreCase = true)

    fun request(player: Player, command: BankCommand, valid: () -> Boolean, done: (BankReply) -> Unit) {
        val runtime = BoardManager.runtime
        if (!available() || runtime == null) return done(BankReply(BankStatus.UNAVAILABLE))
        val id = player.uniqueId
        runtime.request(player, BankReply(BankStatus.BUSY), BankReply(BankStatus.UNAVAILABLE), done,
            readOnly = command === BankCommand.Read) {
            if (!main { available() && current(player) && valid() }) return@request BankReply(BankStatus.STALE)
            bank.handle(id, command) { available() && current(player) && valid() }
        }
    }
}
