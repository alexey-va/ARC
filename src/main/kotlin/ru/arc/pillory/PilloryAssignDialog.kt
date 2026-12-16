package ru.arc.pillory

import net.kyori.adventure.text.Component
import net.kyori.adventure.text.format.TextColor
import net.kyori.adventure.text.format.TextDecoration
import org.bukkit.entity.Player
import ru.arc.gui.ArcMenus
import ru.arc.network.NetworkPlayerName
import ru.arc.paper.menu.PaperDialogActionId
import ru.arc.paper.menu.PaperDialogBody
import ru.arc.paper.menu.PaperDialogButton
import ru.arc.paper.menu.PaperDialogClickContext
import ru.arc.paper.menu.PaperDialogInputId
import ru.arc.paper.menu.PaperDialogNumberRangeInput
import ru.arc.paper.menu.PaperDialogScreen
import ru.arc.paper.menu.PaperDialogTextInput

/** The target and the available actions come from the server. The chat announcement is opt-in. */
internal class PilloryAssignDialog(
    private val admin: Player,
    private val target: NetworkPlayerName,
    private val language: String,
    private val submit: (List<String>) -> Unit,
) {
    fun open(announce: Boolean = false) {
        if (!allowed()) return
        ArcMenus.beginDialogFlow(admin)
        show(announce = announce)
    }

    private fun allowed() = admin.isOnline && admin.server.getPlayer(admin.uniqueId) === admin && PilloryCommand.permitted(admin)

    private fun label(ru: String, en: String, color: Int = 0xFFFFFF) =
        Component.text(if (language == "en") en else ru, TextColor.color(color)).decoration(TextDecoration.ITALIC, false)

    private fun show(reason: String = "", minutes: Float = 5f, announce: Boolean, error: Component? = null) {
        fun place(kind: String, ru: String, en: String) = PaperDialogButton(
            PaperDialogActionId.of(kind), label(ru, en, 0x9BD48D), width = BUTTON_WIDTH,
            onClick = { click -> choose(click, kind, announce) },
        )
        ArcMenus.openDialog(admin, PaperDialogScreen(
            id = "pillory.assign",
            title = label("Наказать · ", "Sentence · ", 0xF3A2C9).append(Component.text(target.value, TextColor.color(0xFFFFFF))),
            body = listOfNotNull(error?.let { PaperDialogBody(it, WIDTH) }),
            inputs = listOf(PaperDialogTextInput(REASON,
                label("Проступок · виден всем, до 64 знаков", "Public offence · up to 64 characters"),
                initial = reason, width = WIDTH, maxLength = 64)),
            numberInputs = listOf(PaperDialogNumberRangeInput(MINUTES,
                label("Срок в минутах", "Minutes"), 1f, 60f, minutes, step = 1f, width = WIDTH)),
            columns = 2,
            buttons = listOf(
                PaperDialogButton(PaperDialogActionId.of("announce"),
                    if (announce) label("Анонс в чат · Вкл", "Chat announcement · On", 0x9BD48D)
                    else label("Анонс в чат · Выкл", "Chat announcement · Off"),
                    width = BUTTON_WIDTH, onClick = { click -> choose(click, null, announce) }),
                place("stocks", "Колодки", "Stocks"),
                place("cage", "Позорная клетка", "Cage of shame"),
                place("hanging", "Подвесная клетка", "Hanging cage"),
                place("dunk", "Стул над чаном", "Dunk tank"),
                place("spin", "Вертушка", "Spinning chair"),
            ),
            exitButton = PaperDialogButton(PaperDialogActionId.of("close"), label("Закрыть", "Close"),
                width = 200, closeDialogBeforeAction = true, onClick = {}),
        ))
    }

    private fun choose(click: PaperDialogClickContext, kind: String?, announce: Boolean) {
        if (click.player !== admin) return
        if (!allowed()) {
            ArcMenus.closeDialog(admin)
            return
        }
        val minutes = click.number(MINUTES)?.takeIf { it in 1f..60f && it % 1f == 0f }
        val input = click.text(REASON)?.takeIf { text ->
            text.length <= 64 && text.none { it.isISOControl() || it == '§' || it == '\u2028' || it == '\u2029' || it.category == CharCategory.FORMAT }
        }.orEmpty()
        if (kind == null) {
            show(input, minutes ?: 5f, !announce)
            return
        }
        val reason = input.trim()
        if (reason.isEmpty() || reason == PilloryCommand.ANNOUNCE || minutes == null) {
            val error = when {
                reason.isEmpty() -> label("Укажите проступок в 1–64 знаках.", "Enter a public offence (1–64 characters).", 0xFF6B61)
                reason == PilloryCommand.ANNOUNCE -> label("Укажите проступок вместо --announce.", "Enter an offence instead of --announce.", 0xFF6B61)
                else -> label("Укажите срок от 1 до 60 минут.", "Choose 1 to 60 minutes.", 0xFF6B61)
            }
            show(reason, minutes ?: 5f, announce, error)
            return
        }
        ArcMenus.closeDialog(admin)
        submit(listOfNotNull(kind, target.value, minutes.toInt().toString(), PilloryCommand.ANNOUNCE.takeIf { announce }, reason))
    }

    private companion object {
        const val WIDTH = 248
        const val BUTTON_WIDTH = 140
        val REASON = PaperDialogInputId.of("reason")
        val MINUTES = PaperDialogInputId.of("minutes")
    }
}
