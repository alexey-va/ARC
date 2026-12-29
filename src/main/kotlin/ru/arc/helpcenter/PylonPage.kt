package ru.arc.helpcenter

import net.kyori.adventure.text.Component
import net.kyori.adventure.text.format.TextColor
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer
import org.bukkit.entity.Player
import org.bukkit.event.player.PlayerResourcePackStatusEvent.Status
import ru.arc.gui.DialogVillageFiller
import ru.arc.helpcenter.PylonArt.text
import ru.arc.paper.menu.DialogDecoration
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
        half: Boolean = false,
        points: Long? = null,
        click: (PaperDialogClickContext) -> Unit,
    ): PaperDialogButton {
        val width = if (half) PylonArt.HALF else PylonArt.ROW
        val plain = text(PylonArt.fit(if (points == null) label else "$label ${pylonPoints(points)}", width - 9), 0xFFFFFF)
        val face = if (!illustrated) plain else pylonPicture(plain, when {
            points != null -> PylonArt.pointControl(label, points, background, icon, half)
            half -> PylonArt.halfControl(label, background, icon)
            else -> PylonArt.control(label, background, icon)
        })
        return PaperDialogButton(PaperDialogActionId.of(id), face, tip, width, onClick = click)
    }

    fun entry(
        id: String, ref: String, name: String, tip: Component, learned: Boolean = false, price: Long? = null,
        click: () -> Unit,
    ): PaperDialogButton {
        val caption = if (PylonArt.width(name) <= 122) name else PylonArt.listName(ref, name)
        val fallback = text(if (learned) "✔ $caption ›" else "$caption ›", if (learned) PylonArt.MINT else 0xFFFFFF)
        val face = if (illustrated) pylonPicture(fallback, PylonArt.entry(ref, name, learned, price)) else fallback
        return PaperDialogButton(PaperDialogActionId.of(id), face, tip, PylonArt.HALF) { click() }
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
        decorate(PaperDialogScreen(id = id, title = text("Завод"), body = listOf(PaperDialogBody(message, 274)),
            buttons = actions), backTo)

    /** Finish a short row before another section or the pair of page turns. */
    fun finishRow(buttons: MutableList<PaperDialogButton>, section: String) {
        if (buttons.size % 2 == 0) return
        val filler = DialogVillageFiller.compact(if (illustrated) DialogDecoration.library() else null, "fill_$section")
        buttons.add(if (illustrated) filler.copy(label = pylonPicture(Component.empty(), filler.label)) else filler)
    }

    fun decorate(screen: PaperDialogScreen, backTo: (() -> Unit)?): PaperDialogScreen {
        val back = backTo != null
        val exit = if (illustrated) AtlasControls.exit(back, ::pylonPicture) { backTo?.invoke() }
        else backTo?.let { returnTo ->
            PaperDialogButton(PaperDialogActionId.of("back"), text("‹ Назад"), width = 200) { returnTo() }
        }
        val plain = screen.title.color(TextColor.color(PylonArt.CYAN))
        val title = if (illustrated) pylonPicture(plain, PylonArt.title(PlainTextComponentSerializer.plainText().serialize(plain))) else plain
        val buttons = if (screen.columns != 2 || screen.buttons.size % 2 == 0) screen.buttons else buildList {
            val end = screen.buttons.indexOfFirst { it.id.value == "previous" }.takeIf { it >= 0 } ?: screen.buttons.size
            addAll(screen.buttons.take(end))
            finishRow(this, "tail")
            addAll(screen.buttons.drop(end))
        }
        return screen.copy(title = title, externalTitle = plain, exitButton = exit, buttons = buttons)
    }
}
