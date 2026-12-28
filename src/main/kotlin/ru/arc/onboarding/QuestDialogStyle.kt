package ru.arc.onboarding

import net.kyori.adventure.text.Component
import ru.arc.gui.ArcMenus
import ru.arc.paper.menu.DialogDecoration
import ru.arc.paper.menu.DialogTables
import ru.arc.paper.menu.DialogTextLayout
import ru.arc.paper.menu.PaperDialogBody

/** Match the First Home heading supplied by ArcDialogPresentation for the other quest screens. */
internal fun questHeading(title: Component): Component {
    val theme = ArcMenus.dialogDecoration ?: return title
    val width = DialogTextLayout.naturalWidth(title) ?: return title
    if (width !in 1..128) return title
    return theme.headingBody(title, width + 152, DialogDecoration.HeadingStyle.DIAMOND).text
}

internal fun questCard(content: Component, skin: DialogTables.PanelSkin): PaperDialogBody =
    if (ArcMenus.dialogDecoration == null) PaperDialogBody(content, 300)
    else DialogTables.filledBody(listOf(listOf(content)), null, 300, listOf(1), skin)

/** Existing action sheet from the Dialogue library. The caption stays usable without the pack. */
internal enum class QuestButton(private val action: Int) {
    START(40), GO(25), SAVE(26), SETTINGS(30);

    fun label(caption: Component, width: Int): Component {
        val theme = ArcMenus.dialogDecoration ?: return caption
        val base = 0xF9000 + (action - 21) * 4
        val frame = DialogDecoration.ButtonFrame(
            DialogDecoration.Glyph(base, 16), DialogDecoration.Glyph(base + 1, 17), DialogDecoration.Glyph(base + 3, 15),
        )
        val icon = 0xF9060 + action - 21
        return theme.iconButtonLabel(caption, width, icon, frame)
            ?: theme.buttonLabel(caption, width, frame, DialogDecoration.Glyph(icon, if (this == START) 10 else 11))
    }
}
