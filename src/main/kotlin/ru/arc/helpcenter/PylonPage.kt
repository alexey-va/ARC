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
import ru.arc.ui.AtlasControls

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
        half: Boolean = false,
        click: (PaperDialogClickContext) -> Unit,
    ) = PaperDialogButton(PaperDialogActionId.of(id),
        when {
            !illustrated -> text(label, 0xFFFFFF)
            half -> pylonPicture(text(PylonArt.fit(label, 134)), PylonArt.halfControl(label, background, icon))
            else -> pylonPicture(text(PylonArt.fit(label, 240)), PylonArt.control(label, background, icon))
        },
        tip, if (half) PylonArt.HALF else PylonArt.ROW, closeDialogBeforeAction = close, onClick = click)

    fun entry(id: String, ref: String, name: String, tip: Component, learned: Boolean = false,
              click: () -> Unit): PaperDialogButton {
        val fallback = text(PylonArt.listName(ref, name) + " ›")
        return PaperDialogButton(PaperDialogActionId.of(id),
            pylonPicture(fallback, PylonArt.entry(ref, name, learned)), tip, PylonArt.HALF) { click() }
    }

    fun facts(id: String, status: String, count: Int, learned: Boolean, click: () -> Unit): PaperDialogButton {
        val tip = text("Открыть в сундуке · $count ${pylonItemUnit(count)}")
        return PaperDialogButton(PaperDialogActionId.of(id),
            pylonPicture(text("$status · $count ${pylonItemUnit(count)}"), PylonArt.facts(status, count, learned)),
            tip, PylonArt.HALF, closeDialogBeforeAction = true) { click() }
    }

    fun row(id: String, ref: String, name: String, status: String, tip: Component, learned: Boolean = false,
            click: () -> Unit): PaperDialogButton {
        val fallback = text(PylonArt.fit(listOf(name, status).filter(String::isNotBlank).joinToString(" · ") + " ›", 240))
        return PaperDialogButton(PaperDialogActionId.of(id),
            if (illustrated) pylonPicture(fallback, PylonArt.row(ref, name, status, learned)) else fallback,
            tip, PylonArt.ROW) { click() }
    }

    fun turns(page: Int, pages: Int, click: (Int) -> Unit) =
        AtlasControls.turns(page, pages, illustrated, ::pylonPicture, click)

    fun message(id: String, message: Component, backTo: (() -> Unit)?, actions: List<PaperDialogButton>) =
        decorate(PaperDialogScreen(id = id, title = text("Атлас Pylon"), body = listOf(PaperDialogBody(message, 274)),
            buttons = actions), backTo)

    fun decorate(screen: PaperDialogScreen, backTo: (() -> Unit)?): PaperDialogScreen {
        val back = backTo != null
        val exit = if (illustrated) AtlasControls.exit(back, ::pylonPicture) { backTo?.invoke() }
        else backTo?.let { returnTo ->
            PaperDialogButton(PaperDialogActionId.of("back"), text("‹ Назад"), width = 200) { returnTo() }
        }
        val plain = screen.title.color(TextColor.color(PylonArt.CYAN))
        val title = if (illustrated) pylonPicture(plain, PylonArt.title(PlainTextComponentSerializer.plainText().serialize(plain))) else plain
        return screen.copy(title = title, externalTitle = plain, exitButton = exit)
    }
}
