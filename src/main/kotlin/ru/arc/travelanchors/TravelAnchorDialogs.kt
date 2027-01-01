package ru.arc.travelanchors

import net.kyori.adventure.key.Key
import net.kyori.adventure.text.Component
import net.kyori.adventure.text.JoinConfiguration
import net.kyori.adventure.text.TextReplacementConfig
import net.kyori.adventure.text.format.TextDecoration
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer
import org.bukkit.Material
import ru.arc.adapt.AdaptArt
import ru.arc.adapt.skillPicture
import ru.arc.config.Config
import ru.arc.gui.ArcMenus
import ru.arc.menu.MenuPageState
import ru.arc.paper.menu.DialogDecoration
import ru.arc.paper.menu.DialogHeading
import ru.arc.paper.menu.DialogTextLayout
import ru.arc.paper.menu.PaperDialogActionId
import ru.arc.paper.menu.PaperDialogBody
import ru.arc.paper.menu.PaperDialogButton
import ru.arc.paper.menu.PaperDialogClickContext
import ru.arc.paper.menu.PaperDialogInputId
import ru.arc.paper.menu.PaperDialogNavigation
import ru.arc.paper.menu.PaperDialogScreen
import ru.arc.paper.menu.PaperDialogTextInput
import ru.arc.ui.AtlasControls
import ru.arc.ui.AtlasControls.HALF
import ru.arc.ui.AtlasControls.WIDE
import ru.arc.util.TextUtil
import ru.arc.util.WorldNames

private val NAME_INPUT = PaperDialogInputId.of("anchor_name")
private val GUESTS_INPUT = PaperDialogInputId.of("anchor_guests")
private val ACCESS_INPUT = PaperDialogInputId.of("anchor_access")
private const val NETWORK_PAGE_SIZE = 10
private const val PANEL_WIDTH = 300

internal class TravelAnchorDialogs(
    private val source: Config,
    private val worldNames: Map<String, String> = emptyMap(),
) {
    private val illustrated get() = ArcMenus.dialogDecoration != null

    private fun text(key: String, vararg replacements: Pair<String, String>): Component {
        var text = TextUtil.mm(source.string("naming.dialog.$key", ""), true)
        replacements.forEach { (placeholder, value) ->
            text = text.replaceText(TextReplacementConfig.builder().matchLiteral(placeholder).replacement(Component.text(value)).build())
        }
        return text.decoration(TextDecoration.ITALIC, false)
    }

    private fun plain(value: Component) = PlainTextComponentSerializer.plainText().serialize(value)

    fun materialName(material: Material): String =
        source.string("naming.dialog.material-names.${material.name}", material.name.lowercase().replace('_', ' '))

    private fun TravelAnchorNetworkEntry.caption() = name.ifBlank { source.string("naming.default-name", "Путевой якорь") }
    private fun TravelAnchorNetworkEntry.location() = plain(WorldNames.display(world, worldNames))
    private fun TravelAnchorNetworkEntry.coords() = "$x, $y, $z"

    private fun status(count: Int?) = when (count) {
        null -> text("all")
        0 -> text("lift")
        else -> text("restricted", "%count%" to count.toString())
    }

    private fun panel(content: Component): PaperDialogBody =
        if (illustrated) AdaptArt.prose(content) else PaperDialogBody(content, PANEL_WIDTH)

    private fun PaperDialogScreen.banner(): PaperDialogScreen {
        if (!illustrated) return this
        val label = sequenceOf(DialogHeading.H2.apply(title), DialogHeading.H3.apply(title), title)
            .firstOrNull { (DialogTextLayout.naturalWidth(it) ?: Int.MAX_VALUE) <= 180 } ?: return this
        val width = requireNotNull(DialogTextLayout.naturalWidth(label))
        val art = AtlasControls.frame(258) {
            at(0, AtlasControls.glyph(0xF5000, Key.key("arc:skills")), 255)
            at(127 - width / 2, label, width)
        }
        return copy(title = skillPicture(title, art))
    }

    private fun filler(id: String) = AtlasControls.filler("fill_$id", illustrated, ::skillPicture)

    private fun button(
        id: String,
        label: Component,
        width: Int = HALF,
        close: Boolean = false,
        tooltip: Component = Component.empty(),
        action: (PaperDialogClickContext) -> Unit = {},
    ) = PaperDialogButton(PaperDialogActionId.of(id), label, tooltip, width, close, action)

    private fun face(
        label: Component, icon: Int, width: Int, active: Boolean = false, fallback: Component = label,
        base: Int = if (active) 0xF9000 else 0xF9034,
    ): Component {
        val theme = ArcMenus.dialogDecoration ?: return fallback
        val frame = DialogDecoration.ButtonFrame(
            DialogDecoration.Glyph(base, 16), DialogDecoration.Glyph(base + 1, 17), DialogDecoration.Glyph(base + 3, 15),
        )
        val art = theme.iconButtonLabel(label, width, icon, frame) ?: return fallback
        return skillPicture(fallback, art)
    }

    private fun back(page: String): PaperDialogButton {
        val label = text("back")
        val caption = AdaptArt.text(plain(label).removePrefix("‹ "), AdaptArt.WHITE)
        return button("back_from_anchor_$page", face(caption, 0xF9063, 200, fallback = label, base = 0xF9050), 200)
    }

    private fun close(page: String) = button("close_anchor_$page", face(text("close"), 0xF9072, 200), 200, close = true)

    /** The atlas paints the chevron and the icon divider. Keep the native caption clear of both. */
    private fun link(
        id: String,
        key: String,
        icon: Int,
        tooltip: Component = text("$key-tip"),
        value: Component = Component.empty(),
        open: () -> Unit,
    ): PaperDialogButton {
        val label = text("$key-button")
        val caption = if (value == Component.empty()) label else label.appendSpace().append(value)
        val fallback = caption.append(Component.text(" ›"))
        val labelWidth = DialogTextLayout.naturalWidth(label)
        val valueWidth = DialogTextLayout.naturalWidth(value)
        val face = if (!illustrated || labelWidth == null || valueWidth == null || labelWidth + valueWidth > 76) fallback
        else skillPicture(fallback, AtlasControls.frame(HALF) {
            at(-1, AtlasControls.glyph(if (key == "routes") AdaptArt.HALF_GREEN else AdaptArt.HALF_BLUE), HALF - 1)
            buttonIcon(icon)
            at(32, label, labelWidth)
            if (valueWidth > 0) at(109 - valueWidth, value, valueWidth)
        })
        return button(id, face, tooltip = tooltip) { open() }
    }

    fun settings(
        anchor: TravelAnchorNetworkEntry,
        material: Material,
        guests: Int,
        portals: Boolean?,
        rename: () -> Unit,
        appearance: () -> Unit,
        access: () -> Unit,
        sharing: () -> Unit,
        effects: () -> Unit,
        network: () -> Unit,
        selectedCount: Int?,
        routes: () -> Unit,
    ): PaperDialogScreen {
        val coordinates = anchor.coords()
        val world = fit(anchor.location(), 210 - AdaptArt.width(coordinates))
        val lines = listOf(
            text("overview-name", "%name%" to anchor.caption()) to AdaptArt.GOLD,
            AdaptArt.text("$world   $coordinates", AdaptArt.VIOLET) to AdaptArt.VIOLET,
            (if (anchor.shared) text("shared-state") else text("owner", "%owner%" to anchor.owner)) to AdaptArt.WHITE,
            status(selectedCount) to if (selectedCount == 0) AdaptArt.GOLD else AdaptArt.GREEN,
        )
        val plainCard = Component.join(JoinConfiguration.newlines(), lines.map { it.first })
        val card = if (!illustrated || DialogTextLayout.naturalWidth(plainCard) == null) {
            PaperDialogBody(plainCard, PANEL_WIDTH)
        } else {
            AdaptArt.card(plainCard, "rift", lines.map { (line, color) -> plain(line) to color }, hover = plainCard)
        }
        fun mark(enabled: Boolean) = if (enabled) AdaptArt.text("✔", AdaptArt.GREEN) else AdaptArt.text("○", AdaptArt.WHITE)
        return PaperDialogScreen(
            id = "travel-anchors.settings",
            title = text("title"),
            body = listOf(card),
            buttons = buildList {
                add(link("edit_name", "name", 0x10A018, open = rename))
                add(link("edit_material", "material", 0x10A01B,
                    text("material-tip", "%material%" to materialName(material)), open = appearance))
                if (!anchor.shared) {
                    add(link("edit_access", "access", 0x10A012, text("players-tip"), AdaptArt.text(guests, AdaptArt.GOLD), access))
                    add(link("edit_public", "public", 0x10A000, text(if (anchor.public) "auto-on" else "auto-off"),
                        mark(anchor.public), sharing))
                    if (portals != null) add(link("edit_portals", "portals", 0x10A011,
                        text(if (portals) "portals-on" else "portals-off"), mark(portals), effects))
                }
                val directions = link("edit_routes", "routes", 0xE500, open = routes)
                val hasEffects = !anchor.shared && portals != null
                if (!hasEffects) add(directions)
                add(if (selectedCount == 0) filler("network") else link("view_network", "network", 0x10A01D, open = network))
                if (hasEffects) {
                    add(directions)
                    add(filler("settings"))
                }
            },
            exitButton = close("menu"),
            columns = 2,
        ).banner()
    }
    private fun action(id: String, label: Component, icon: Int, active: Boolean, click: (PaperDialogClickContext) -> Unit) =
        button(id, face(label, icon, WIDE, active), WIDE, action = click)

    fun name(value: String, invalid: Boolean, save: (String?) -> Unit): PaperDialogScreen {
        val limit = "%limit%" to MAX_ANCHOR_NAME_LENGTH.toString()
        // The native input counts UTF-16 units. Existing names may contain supplementary characters.
        val draft = value.take(MAX_ANCHOR_NAME_LENGTH * 2).dropLastWhile(Char::isHighSurrogate)
        return PaperDialogScreen(
            id = "travel-anchors.name",
            title = text("name-title"),
            body = listOf(panel(text(if (invalid) "invalid" else "name-body", limit))),
            inputs = listOf(PaperDialogTextInput(NAME_INPUT, text("input"), draft, WIDE, maxOf(MAX_ANCHOR_NAME_LENGTH, draft.length))),
            buttons = listOf(action("save_anchor_name", text("save"), 0xF9065, true) { save(it.text(NAME_INPUT)) }),
            exitButton = back("name"),
        ).banner()
    }

    fun material(
        selected: Material,
        options: List<Material>,
        refresh: () -> Unit,
        change: (Material) -> Unit,
    ) = PaperDialogScreen(
        id = "travel-anchors.material",
        title = text("material-title"),
        body = listOf(panel(text("material-body", "%material%" to materialName(selected)))),
        buttons = buildList {
            for (material in options) {
                val active = material == selected
                val name = materialName(material)
                val short = source.string("naming.dialog.material-short.${material.name}", name)
                val key = if (active) "material-selected" else "material-unselected"
                val label = text(key, "%material%" to fit(short, 124))
                val caption = AdaptArt.text(fit(short, 104), if (active) AdaptArt.GREEN else AdaptArt.WHITE)
                val face = face(caption, if (active) 0xF9060 else 0xE519, HALF, active, label)
                add(button("anchor_material_${material.name.lowercase()}", face, tooltip = text(key, "%material%" to name)) {
                    if (active) refresh() else change(material)
                })
            }
            if (size % 2 != 0) add(filler("material"))
        },
        exitButton = back("material"),
        columns = 2,
    ).banner()

    fun access(
        anchorName: String,
        local: String,
        network: String,
        invalid: Boolean,
        public: Boolean,
        save: (String?, String?) -> Unit,
    ): PaperDialogScreen {
        val editLocal = local.length <= MAX_ACCESS_INPUT_LENGTH
        val editNetwork = network.length <= MAX_ACCESS_INPUT_LENGTH
        val fields = buildList {
            if (editLocal) add(PaperDialogTextInput(GUESTS_INPUT, text("players-local"), local, WIDE, MAX_ACCESS_INPUT_LENGTH))
            if (editNetwork) add(PaperDialogTextInput(ACCESS_INPUT, text("players-network"), network, WIDE, MAX_ACCESS_INPUT_LENGTH))
        }
        val lines = buildList {
            add(text("overview-name", "%name%" to anchorName.ifBlank { source.string("naming.default-name", "Путевой якорь") }))
            if (fields.isNotEmpty()) add(text(if (editLocal && editNetwork && !invalid) "players-guide" else "access"))
            if (public) add(text("players-auto"))
            if (!editLocal) add(text("players-local-locked"))
            if (!editNetwork) add(text("players-network-locked"))
            if (invalid) add(text("players-invalid"))
        }
        return PaperDialogScreen(
            id = "travel-anchors.access",
            title = text("players-title"),
            body = listOf(panel(Component.join(JoinConfiguration.newlines(), lines))),
            inputs = fields,
            buttons = if (fields.isEmpty()) emptyList() else listOf(action("save_anchor_access", text("players-save"), 0xF9065, true) {
                // Null signals an incomplete response. Only intentionally hidden fields keep their saved value.
                val guests = if (editLocal) it.text(GUESTS_INPUT) else local
                val members = if (editNetwork) it.text(ACCESS_INPUT) else network
                save(guests, members)
            }),
            exitButton = back("access"),
        ).banner()
    }

    fun sharing(enabled: Boolean, toggle: () -> Unit) = PaperDialogScreen(
        id = "travel-anchors.public",
        title = text("auto-title"),
        body = listOf(panel(text(if (enabled) "auto-body-on" else "auto-body-off"))),
        buttons = listOf(action("toggle_anchor_public", text(if (enabled) "make-private" else "make-public"),
            0x10A000, !enabled) { toggle() }),
        exitButton = back("public"),
    ).banner()

    fun portals(enabled: Boolean, toggle: () -> Unit) = PaperDialogScreen(
        id = "travel-anchors.portals",
        title = text("portals-title"),
        body = listOf(panel(text(if (enabled) "portals-body-on" else "portals-body-off"))),
        buttons = listOf(action("toggle_anchor_portals", text(if (enabled) "portals-enabled" else "portals-disabled"),
            0x10A011, enabled) { toggle() }),
        exitButton = back("portals"),
    ).banner()

    fun saving(screen: PaperDialogScreen) =
        screen.copy(body = listOf(panel(text("saving"))), inputs = emptyList(), buttons = emptyList())

    private fun fit(value: String, width: Int): String {
        if (DialogTextLayout.naturalWidth(Component.text(value)) != null) return AdaptArt.fit(value, width)
        // Keep unknown glyphs readable in the native fallback, including surrogate pairs at the cut.
        val limit = (width - 8) / 9
        return if (value.codePointCount(0, value.length) <= limit) value else value.take(value.offsetByCodePoints(0, limit)) + "…"
    }

    private fun tooltip(entry: TravelAnchorNetworkEntry) = text(
        "network-tooltip", "%server%" to entry.server, "%world%" to entry.location(),
        "%coords%" to entry.coords(), "%name%" to entry.caption(),
    )

    private fun PaperDialogScreen.paged(page: MenuPageState, prefix: String, navigate: (Int) -> Unit): PaperDialogScreen {
        if (page.pageCount == 1) return banner()
        val turns = AtlasControls.turns(page.pageIndex, page.pageCount, illustrated, ::skillPicture, navigate).map { button ->
            val id = button.id.value
            val key = if (id.startsWith("fill_")) "fill_${prefix}_${id.removePrefix("fill_")}" else "${prefix}_$id"
            button.copy(id = PaperDialogActionId.of(key))
        }
        val heading = title.append(Component.text("   ${page.displayPage}/${page.pageCount}"))
        return PaperDialogNavigation.bottom(copy(title = heading), turns.first(), turns.last()).banner()
    }

    fun network(
        owner: String?,
        entries: List<TravelAnchorNetworkEntry>,
        page: Int,
        fromSettings: Boolean,
        navigate: (Int) -> Unit,
        teleport: (TravelAnchorNetworkEntry) -> Unit,
    ): PaperDialogScreen {
        val current = MenuPageState.of(entries.size, NETWORK_PAGE_SIZE, page)
        val type = if (owner == null) "destination" else "network"
        val body = text(type + if (entries.isEmpty()) "-empty" else "-body",
            "%owner%" to owner.orEmpty(), "%count%" to entries.size.toString())
        return PaperDialogScreen(
            id = "travel-anchors.network",
            title = text("$type-title"),
            body = listOf(panel(body)),
            buttons = buildList {
                current.slice(entries).forEachIndexed { index, entry ->
                    val label = AdaptArt.text(fit(entry.caption(), 104), AdaptArt.WHITE)
                    add(button("network_anchor_${current.pageIndex}_$index", face(label, 0x10A01D, HALF),
                        close = true, tooltip = tooltip(entry)) { teleport(entry) })
                }
                if (size % 2 != 0) add(filler("network"))
            },
            exitButton = if (fromSettings) back("network") else close("network"),
            columns = 2,
        ).paged(current, "network", navigate)
    }

    fun routes(
        source: TravelAnchorNetworkEntry,
        entries: List<TravelAnchorNetworkEntry>,
        selected: Set<TravelAnchorNetworkEntry>?,
        page: Int,
        navigate: (Int) -> Unit,
        toggleFilter: () -> Unit,
        toggleEntry: (TravelAnchorNetworkEntry) -> Unit,
        unavailable: Int = 0,
        clearUnavailable: () -> Unit = {},
    ): PaperDialogScreen {
        // A missing destination has no visible identity. All missing choices share one final action.
        val missing = if (selected == null) 0 else unavailable.coerceAtLeast(0)
        val count = selected?.size?.plus(missing)
        val cells = entries.size + if (missing > 0) 1 else 0
        val current = MenuPageState.of(cells, NETWORK_PAGE_SIZE - 2, page)
        val state = if (count == null || count == 0) status(count) else text("routes-count",
            "%count%" to count.toString(), "%total%" to (entries.size + missing).toString())
        val hint = when {
            missing > 0 -> "routes-missing"
            entries.isEmpty() -> "routes-empty"
            selected == null -> "routes-all"
            count == 0 -> "routes-none"
            else -> "routes-list"
        }
        val room = (252 - (DialogTextLayout.naturalWidth(state) ?: 100)).coerceAtLeast(32)
        val name = text("overview-name", "%name%" to fit(source.caption(), room))
        val summary = name.append(Component.text("   ")).append(state).appendNewline()
            .append(text(hint, "%count%" to missing.toString()))
        fun mode(key: String, active: Boolean, icon: Int): PaperDialogButton {
            val label = AdaptArt.text(if (active) "✔ " else "○ ", if (active) AdaptArt.GREEN else AdaptArt.WHITE)
                .append(text(key))
            val id = if (active) "anchor_filter_selected" else "toggle_anchor_filter"
            return button(id, face(label, icon, HALF, active), tooltip = text("$key-tip")) {
                if (active) navigate(current.pageIndex) else toggleFilter()
            }
        }
        return PaperDialogScreen(
            id = "travel-anchors.routes",
            title = text("routes-title"),
            body = listOf(panel(summary)),
            buttons = buildList {
                add(mode("mode-all", selected == null, 0x10A004))
                add(mode("mode-list", selected != null, 0x10A018))
                val start = current.pageIndex * current.pageSize
                entries.subList(start, minOf(start + current.pageSize, entries.size)).forEachIndexed { index, entry ->
                    val active = selected?.contains(entry)
                    val mark = when (active) { true -> "✔ "; false -> "○ "; null -> "" }
                    val label = AdaptArt.text(mark + fit(entry.caption(), if (active == null) 104 else 92),
                        if (active == true) AdaptArt.GREEN else AdaptArt.WHITE)
                    val tip = tooltip(entry).appendNewline().append(text(when (active) {
                        true -> "remove-route"
                        false -> "choose-more"
                        null -> "choose-only"
                    })).appendNewline()
                    add(button("route_anchor_${current.pageIndex}_$index", face(label, 0x10A01D, HALF, active == true),
                        tooltip = tip) { toggleEntry(entry) })
                }
                if (missing > 0 && !current.hasNext) {
                    val label = text("clear-unavailable")
                    // A two-pixel word space keeps the caption clear of the right border on a 143px card.
                    val compact = label.replaceText(TextReplacementConfig.builder().matchLiteral(" ")
                        .replacement(DialogTextLayout.spacing.padding(2)).build())
                    add(button("clear_unavailable", face(compact, 0xF9071, HALF, fallback = label),
                        tooltip = text("clear-unavailable-tip", "%count%" to missing.toString())) { clearUnavailable() })
                }
                if (size % 2 != 0) add(filler("routes"))
            },
            exitButton = back("routes"),
            columns = 2,
        ).paged(current, "routes", navigate)
    }
}
