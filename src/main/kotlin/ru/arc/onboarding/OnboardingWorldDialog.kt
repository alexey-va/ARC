package ru.arc.onboarding

import net.kyori.adventure.text.format.TextColor
import net.kyori.adventure.text.format.TextDecoration
import net.kyori.adventure.text.minimessage.MiniMessage
import org.bukkit.entity.Player
import ru.arc.gui.ArcMenus
import ru.arc.paper.menu.DialogTables
import ru.arc.paper.menu.PaperDialogActionId
import ru.arc.paper.menu.PaperDialogButton
import ru.arc.paper.menu.PaperDialogScreen

/** Home destinations only; the service keeps ownership of progress checks and the existing RTP action. */
internal class OnboardingWorldDialog(
    private val homeSelectors: () -> List<String> = { listOf("vanilla", "survival") },
    private val travel: (Player, String) -> Unit,
) {
    fun open(player: Player) {
        ArcMenus.openDialog(player, screen(), reopen = { open(player) })
    }

    internal fun screen(): PaperDialogScreen {
        val worlds = homeSelectors().distinct()
        val title = text("title")
        return PaperDialogScreen(
            id = "onboarding.world",
            title = questHeading(title),
            externalTitle = title,
            body = listOf(questCard(when (worlds.size) {
                0 -> text("unavailable")
                1 -> text("${worlds.single()}-tooltip")
                else -> worlds.fold(text("intro").appendNewline()) { body, world ->
                    body.appendNewline().append(text("$world-label")).append(text("$world-description"))
                }
            }, DialogTables.PanelSkin.NAVY)),
            buttons = worlds.map { destination(it, worlds.size == 1) },
            columns = worlds.size.coerceAtLeast(1),
        )
    }

    private fun destination(world: String, single: Boolean) = PaperDialogButton(
        id = PaperDialogActionId.of(world),
        label = if (single) QuestButton.GO.label(text("$world-action"), WIDTH) else text("$world-label"),
        tooltip = text("$world-tooltip"),
        width = if (single) WIDTH else 144,
        closeDialogBeforeAction = true,
        onClick = { context -> travel(context.player, world) },
    )

    private fun text(key: String) = MiniMessage.miniMessage().deserialize(DEFAULT_TEXT.getValue(key))
        .colorIfAbsent(TextColor.color(0xE8DFD2)).decoration(TextDecoration.ITALIC, false)

    companion object {
        private const val WIDTH = 270

        internal val DEFAULT_TEXT = linkedMapOf(
            "title" to "<#92bed8>Выживание",
            "unavailable" to "<#e8dfd2>Сейчас перейти в Выживание нельзя. Попробуйте позже.",
            "intro" to "<#e8dfd2>Выберите, где искать место для дома.",
            "vanilla-label" to "<#9bd48d>Выживание",
            "vanilla-description" to "<#e8dfd2> — знакомые биомы",
            "vanilla-action" to "<#92bed8>Перейти в Выживание",
            "vanilla-tooltip" to "<#e8dfd2>Найдём безопасное место в Выживании.",
            "survival-label" to "<#6de4f2>Новые биомы",
            "survival-description" to "<#e8dfd2> — необычные ландшафты",
            "survival-action" to "<#92bed8>Перейти в новые биомы",
            "survival-tooltip" to "<#e8dfd2>Найдём безопасное место среди новых биомов.",
        )
    }
}
