package ru.arc.travelanchors

import net.kyori.adventure.text.Component
import net.kyori.adventure.text.format.TextColor
import net.kyori.adventure.text.format.TextDecoration
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer
import org.bukkit.Location
import ru.arc.adapt.AdaptArt
import ru.arc.config.Config
import ru.arc.paper.menu.DialogTextLayout
import ru.arc.ui.ControlIcons
import ru.arc.util.TextUtil
import ru.arc.util.WorldNames
import java.util.UUID
import kotlin.math.abs

internal fun fitAnchorText(value: String, width: Int): String {
    if (DialogTextLayout.naturalWidth(Component.text(value)) != null) return AdaptArt.fit(value, width)
    // An unsupported glyph can be a surrogate pair. Never cut it in half.
    val limit = (width - 8) / 9
    return if (value.codePointCount(0, value.length) <= limit) value else value.take(value.offsetByCodePoints(0, limit)) + "…"
}

/** Move up in the player's view even when looking straight up or down a lift shaft. */
internal fun travelAnchorLabelLocation(
    eye: Location, marker: Location, scale: Float, distance: Double,
    members: List<TravelAnchorPosition>, center: Location, cameraFacing: Boolean,
): Location {
    val up = eye.clone().apply { pitch -= 90f }.direction
    val top = if (members.size <= 1) 0.0 else members.maxOf { member ->
        val offset = travelAnchorDisplayOffset(member, center.x, center.y, center.z, scale)
        offset.x * up.x + offset.y * up.y + offset.z * up.z
    }
    val half = scale / 2.0 * if (cameraFacing) 1.0 else abs(up.x) + abs(up.y) + abs(up.z)
    return marker.clone().add(up.multiply(top + half + minOf(0.55, distance * 0.035)))
}

internal class TravelAnchorHud(private val source: Config, private val aliases: Map<String, String>) {
    private fun text(key: String, vararg fields: Pair<String, String>): Component {
        var line = ControlIcons.render(TextUtil.mm(source.string("messages.$key", ""), true))
        for ((token, value) in fields) {
            line = line.replaceText { it.matchLiteral(token).replacement(Component.text(value)) }
        }
        return line
    }

    private fun worldTitle(world: String): String {
        val alias = WorldNames.configured(world, aliases) ?: return fitAnchorText(world, 104)
        return fitAnchorText(PlainTextComponentSerializer.plainText().serialize(TextUtil.legacy(alias)), 104)
    }

    fun unnamed(position: TravelAnchorPosition, lift: Boolean) = with(position) {
        if (lift) source.string("naming.unnamed-floor", "Высота %y%").replace("%y%", (y + 1).toString())
        else source.string("naming.unnamed-marker", "Якорь  %coords%").replace("%coords%", "$x, $y, $z")
    }

    fun marker(name: String, foreignOwner: String?): Component {
        val title = Component.text(fitAnchorText(name, 168), TextColor.color(0xFFD166))
        val ownerLine = foreignOwner?.let { owner ->
            TextUtil.mm(source.string("visual.foreign-owner-line", "<#e8dfd2>Владелец   <#ffffff>%owner%"), true)
                .replaceText { it.matchLiteral("%owner%").replacement(Component.text(owner)) }
        }
        return (ownerLine?.let { title.appendNewline().append(it) } ?: title)
            .decoration(TextDecoration.ITALIC, false)
    }

    // Older server templates also included the name. Never leave a literal placeholder after an upgrade.
    fun aim(aim: TravelAnchorAim): Component = with(aim) {
        if (world == null) text(key, "%distance%" to distance.toString(), "%name%" to name)
        else text("$key-world", "%world%" to worldTitle(world), "%name%" to name)
    }

    fun idle(up: Boolean, down: Boolean, picker: Boolean): Component? {
        val actions = buildList {
            if (up) add(text("hint-up"))
            if (down) add(text("hint-down"))
            else if (picker) add(text("hint-picker"))
        }
        return actions.reduceOrNull { a, b -> a.append(Component.text("   ·   ", TextColor.color(0xA6B7C7))).append(b) }
    }

    fun loading(name: String) = text("loading", "%name%" to fitAnchorText(name, 168))

    fun arrival(name: String, otherWorld: String?, liftDelta: Int?): Component = when {
        liftDelta != null -> text(if (liftDelta > 0) "lift-up" else "lift-down",
            "%distance%" to abs(liftDelta).toString(), "%name%" to fitAnchorText(name, 168))
        otherWorld != null -> text("arrived-world", "%world%" to worldTitle(otherWorld), "%name%" to fitAnchorText(name, 114))
        else -> text("arrived", "%name%" to fitAnchorText(name, 168))
    }
}

internal data class TravelAnchorAim(val key: String, val distance: Int, val world: String?, val name: String)

/** Only the last anchor prompt may be retired. Let one-shot results fade naturally on the client. */
internal class TravelAnchorPrompts {
    private data class Line(val key: Any?, val text: Component?, val sent: Long, var checked: Long = sent)
    private val lines = mutableMapOf<UUID, Line>()

    fun forget(id: UUID) { lines.remove(id) }

    fun notice(id: UUID, now: Long) {
        lines[id] = Line(null, null, now)
    }

    private fun Line.holdsResult(now: Long) = key == null && now - sent < 1250
    private fun Line.retire(now: Long) = Component.empty().takeIf { text != null && now - sent < 1500 }

    fun leave(id: UUID, now: Long): Component? {
        val old = lines[id] ?: return null
        if (old.holdsResult(now)) return null
        forget(id)
        return old.retire(now)
    }

    fun prompt(id: UUID, now: Long, key: Any, repeat: Boolean, render: () -> Component?): Component? {
        val old = lines[id]
        if (old != null && (old.holdsResult(now) || old.key == key && now - old.checked < 1400)) return null
        val text = render()
        // Check for new floors or permissions while standing still without repeating a passive hint.
        if (!repeat && old != null && old.key == key && old.text == text) {
            old.checked = now
            return null
        }
        lines[id] = Line(key, text, now)
        return text ?: old?.retire(now)
    }
}
