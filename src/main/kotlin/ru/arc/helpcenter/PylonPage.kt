package ru.arc.helpcenter

import net.kyori.adventure.text.Component
import net.kyori.adventure.text.format.TextColor
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer
import org.bukkit.entity.Player
import org.bukkit.event.player.PlayerResourcePackStatusEvent.Status
import ru.arc.helpcenter.PylonArt.text
import ru.arc.paper.menu.PaperDialogActionId
import ru.arc.paper.menu.PaperDialogBody
import ru.arc.paper.menu.PaperDialogButton
import ru.arc.paper.menu.PaperDialogClickContext
import ru.arc.paper.menu.PaperDialogScreen

/**
 * The proxy owns the pack. A backend can see a null status while it is still downloading
 * or after it was applied. Only a client with this atlas's translation selects argument 2.
 * An unmodified client formats the fixed "%s" with argument 1, even for a query containing %.
 */
internal fun pylonPicture(fallback: Component, artwork: Component): Component =
    Component.translatable("arc.ui.pylon.atlas", "%s", fallback, artwork)

internal fun Player.pylonArtwork(configured: Boolean): Boolean = configured && when (resourcePackStatus) {
    Status.SUCCESSFULLY_LOADED -> true
    null -> hasPermission("arc.apply-rp")
    else -> false
}

internal class PylonPage(val illustrated: Boolean) {
    fun action(
        id: String,
        label: String,
        background: Int = PylonArt.BLUE,
        icon: String? = null,
        tip: Component = Component.empty(),
        close: Boolean = false,
        click: (PaperDialogClickContext) -> Unit,
    ) = PaperDialogButton(PaperDialogActionId.of(id),
        if (illustrated) pylonPicture(text(PylonArt.fit(label, 240)), PylonArt.control(label, background, icon))
        else text(label, 0xFFFFFF),
        tip, PylonArt.ROW, closeDialogBeforeAction = close, onClick = click)

    fun row(id: String, ref: String, name: String, status: String, tip: Component, learned: Boolean = false,
            click: () -> Unit): PaperDialogButton {
        val fallback = text(PylonArt.fit(listOf(name, status).filter(String::isNotBlank).joinToString(" · ") + " ›", 240))
        return PaperDialogButton(PaperDialogActionId.of(id),
            if (illustrated) pylonPicture(fallback, PylonArt.row(ref, name, status, learned)) else fallback,
            tip, PylonArt.ROW) { click() }
    }

    fun tab(id: String, icon: String, tip: String, number: Int? = null, close: Boolean = false, click: () -> Unit): PaperDialogButton {
        val label = when (icon) {
            "blueprint" -> "Крафт"
            "funnel" -> "Сброс"
            "book" -> "?"
            else -> if (number == null) "Вещи" else "× $number"
        }
        return PaperDialogButton(PaperDialogActionId.of(id), pylonPicture(text(label), PylonArt.tab(icon, number)),
            text(tip), PylonArt.TAB, closeDialogBeforeAction = close) { click() }
    }

    fun turn(page: Int, pages: Int, previous: Boolean, click: (Int) -> Unit): PaperDialogButton {
        val to = (page + if (previous) -1 else 1).mod(pages)
        val label = when {
            previous && to == pages - 1 -> "На последнюю страницу"
            !previous && to == 0 -> "На первую страницу"
            previous -> "Предыдущая страница"
            else -> "Следующая страница"
        }
        val id = if (previous) "previous" else "next"
        return PaperDialogButton(PaperDialogActionId.of(id),
            pylonPicture(text(if (previous) "‹ ${to + 1}" else "${to + 1} ›"), PylonArt.turn(previous, to + 1)), text(label),
            PylonArt.TAB) { click(to) }
    }

    fun message(id: String, message: Component, backTo: (() -> Unit)?, actions: List<PaperDialogButton>) =
        decorate(PaperDialogScreen(id = id, title = text("Атлас Pylon"), body = listOf(PaperDialogBody(message, 274)),
            buttons = actions), backTo)

    fun decorate(screen: PaperDialogScreen, backTo: (() -> Unit)?): PaperDialogScreen {
        val back = backTo != null
        val exit = if (illustrated) PaperDialogButton(
            PaperDialogActionId.of(if (back) "back" else "close_menu"),
            pylonPicture(text(if (back) "Назад" else "Закрыть"), PylonArt.exit(back)), Component.empty(),
            PylonArt.EXIT, closeDialogBeforeAction = !back,
        ) { backTo?.invoke() }
        else backTo?.let { returnTo ->
            PaperDialogButton(PaperDialogActionId.of("back"), text("‹ Назад"), width = 200) { returnTo() }
        }
        val plain = screen.title.color(TextColor.color(PylonArt.CYAN))
        val title = if (illustrated) pylonPicture(plain, PylonArt.title(PlainTextComponentSerializer.plainText().serialize(plain))) else plain
        return screen.copy(title = title, externalTitle = plain, exitButton = exit)
    }
}
