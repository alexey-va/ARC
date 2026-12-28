package ru.arc.board.signing

import net.kyori.adventure.text.Component
import net.kyori.adventure.text.event.ClickEvent
import net.kyori.adventure.text.format.NamedTextColor
import net.kyori.adventure.text.format.Style
import net.kyori.adventure.text.format.TextColor
import net.kyori.adventure.text.minimessage.MiniMessage
import ru.arc.paper.menu.DialogTextLayout
import java.util.UUID

/** Match announce.yml's three 9 px rows. The bell occupies a 25 px advance on the bottom row. */
internal fun offerAnnouncement(id: UUID): String {
    // At the root of a chat message the spacing needs no font or decoration overrides on the wire.
    fun padding(width: Int) = DialogTextLayout.spacing.padding(width).style(Style.empty())
    val column = padding(31)
    val bell = padding(1).append(Component.text('\uE532', NamedTextColor.WHITE)).append(padding(5))
    // Older backends receiving this network message may not have the /board alias yet.
    val command = ClickEvent.runCommand("/arc board deal $id")
    fun link(line: Component) = line.clickEvent(command).hoverEvent(Component.text("Открыть договор без подписи"))
    val block = Component.newline().append(column)
        .append(link(Component.text("Вам предложили договор", TextColor.color(0xF0CE75))))
        .appendNewline().append(column)
        .append(link(Component.text("Заказчик внёс оплату в резерв.", TextColor.color(0xE8DFD2))))
        .appendNewline().append(bell)
        .append(link(Component.text("Нажмите, чтобы открыть условия", TextColor.color(0xA0E7DB))))
        .appendNewline()
    return MiniMessage.miniMessage().serialize(block)
}
