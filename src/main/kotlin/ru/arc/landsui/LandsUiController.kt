package ru.arc.landsui

import net.kyori.adventure.text.Component
import net.kyori.adventure.text.format.TextDecoration
import net.kyori.adventure.text.minimessage.MiniMessage
import net.kyori.adventure.text.minimessage.tag.resolver.Placeholder
import net.kyori.adventure.text.minimessage.tag.resolver.TagResolver
import org.bukkit.entity.Player
import ru.arc.core.LifecycleTaskScope
import ru.arc.gui.ArcMenus
import ru.arc.paper.menu.DialogTables
import ru.arc.paper.menu.DialogTextLayout
import ru.arc.paper.menu.PaperDialogActionId
import ru.arc.paper.menu.PaperDialogBody
import ru.arc.paper.menu.PaperDialogButton
import ru.arc.paper.menu.PaperDialogInputId
import ru.arc.paper.menu.PaperDialogScreen
import ru.arc.paper.menu.PaperDialogTextInput
import java.text.DecimalFormat

class LandsUiController(
    private val settings: LandsUiSettings,
    private val gateway: LandsUiGateway,
) {
    private val miniMessage = MiniMessage.miniMessage()
    private val amountFormat = DecimalFormat("#,##0.##")
    private val tasks = LifecycleTaskScope()

    private val management by lazy {
        LandsManagementMenus(settings, gateway, tasks, ::openRoot)
    }
    private val directory = LandsDirectoryMenus(settings, gateway, ::openRoot)
    private val tools = LandsToolsMenu(settings, gateway, directory)
    private val invitations = lazy { LandsInvitesMenus(settings, gateway, ::openRoot) }

    fun close() {
        tasks.close()
        if (invitations.isInitialized()) invitations.value.close()
    }

    fun openCurrent(player: Player) {
        val landId = gateway.currentLandId(player)
        if (landId != null) openInspection(player, landId) else openRoot(player)
    }

    internal fun openCommand(player: Player, route: LandsUiCommandRoute) {
        when (route.destination) {
            LandsUiDestination.ROOT -> openRoot(player)
            LandsUiDestination.CURRENT -> openCurrent(player)
            LandsUiDestination.INVITES -> invitations.value.open(player)
            LandsUiDestination.CREATE -> openCreate(player)
            LandsUiDestination.GUIDE -> openGuide(player)
            else -> {
                val context = gateway.commandContext(player, route.areaName)
                if (context == null) {
                    player.sendMessage(text("command-target-unavailable"))
                    openRoot(player)
                } else management.openDestination(player, context, route.destination)
            }
        }
    }

    internal fun openArea(player: Player, landId: String, areaId: String) =
        management.open(player, LandsUiContext(landId, LandsUiAccess.MEMBER, areaId))

    fun openRoot(player: Player) = openHome(player, settlementsOpen = true, actionsOpen = true)

    private fun openHome(player: Player, settlementsOpen: Boolean, actionsOpen: Boolean) {
        val lands = gateway.lands(player)
        val grid = LandsHomeLayout(ArcMenus.dialogDecoration)
        if (lands.isNotEmpty()) {
            grid.heading("settlements", text("home-settlements", "count" to lands.size.toString()),
                sectionHint(settlementsOpen), settlementsOpen) { openHome(player, !settlementsOpen, actionsOpen) }
            if (settlementsOpen) {
                lands.forEachIndexed { index, land ->
                    val owner = gateway.playerName(land.ownerId) ?: settings.text("owner-unknown")
                    val name = text(if (land.selected) "land-selected-label" else "land-label",
                        "land" to land.name, "owner" to owner)
                    val tip = text("home-land-info", "land" to land.name, "owner" to owner)
                        .appendNewline().append(text(
                            "land-tooltip",
                            "chunks" to land.chunks.toString(),
                            "max_chunks" to land.maxChunks.toString(),
                            "members" to land.memberIds.size.toString(),
                            "max_members" to land.maxMembers.toString(),
                            "balance" to amountFormat.format(land.balance),
                        ))
                    val entry = button("land_$index", name, tip) { openDetails(player, land.id) }
                    grid.settlement(entry, land.name, owner, land.selected)
                }
                grid.finishSection("lands")
            }
            grid.heading("actions", text("home-actions"), sectionHint(actionsOpen), actionsOpen) {
                openHome(player, settlementsOpen, !actionsOpen)
            }
        }
        // A player with no settlements must always have a path to creation, even after a membership change.
        if (lands.isEmpty() || actionsOpen) {
            grid.action(button("create", text("create-label"), text("create-tooltip")) { openCreate(player) }, 0xF9062)
            grid.action(claimBlockButton(player), 0x10A004)
            gateway.inspectedLand(player)?.let { inspected ->
                grid.action(button("inspect", nearbyLabel(inspected.name), text("inspect-tooltip", "land" to inspected.name)) {
                    val current = gateway.inspectedLand(player)
                    if (current == null) openHome(player, settlementsOpen, actionsOpen) else openInspection(player, current.id)
                }, 0x10A003)
            }
            grid.action(button("guide", text("guide-label"), text("guide-tooltip")) { openGuide(player) }, 0x10A01C)
            if (gateway.invitations(player).isNotEmpty()) {
                grid.action(button("invites", text("invites-root-label")) { invitations.value.open(player) }, 0x10A006)
            }
            if (directory.available(player)) {
                grid.action(button("directory", text("directory-label"), text("directory-tooltip")) {
                    directory.open(player, top = false)
                }, 0x10A003)
                grid.action(button("directory_top", text("directory-top-label"), text("directory-top-tooltip")) {
                    directory.open(player, top = true)
                }, 0x10A001)
            }
            if (tools.available(player, lands.singleOrNull { it.selected })) {
                grid.action(button("native", text("home-native"), text("home-native-tooltip")) {
                    tools.open(player)
                }, 0xF9069)
            }
            if (player.hasPermission("lands.admin.command.edit")) {
                grid.action(button("admin_search", text("admin-search-label"), text("admin-search-tooltip")) {
                    management.openSearch(player)
                }, 0xF9066)
            }
            grid.finishSection("actions")
        }
        val chunks = lands.sumOf { it.chunks }
        val unit = when {
            chunks % 100 in 11..14 -> "home-chunks-many"
            chunks % 10 == 1 -> "home-chunks-one"
            chunks % 10 in 2..4 -> "home-chunks-few"
            else -> "home-chunks-many"
        }
        val summary = DialogTables.filledBody(
            rows = listOf(
                listOf(text("table-settlements-label"), text("table-count-value", "count" to lands.size.toString())),
                listOf(text("table-protected-label"), text("table-protected-value",
                    "chunks" to chunks.toString(), "unit" to settings.text(unit))),
                listOf(text("table-selected-label"), text("table-selected-value",
                    "land" to (lands.firstOrNull { it.selected }?.name ?: settings.text("selected-none")))),
            ),
            headers = null, width = LandsHomeLayout.TOTAL_WIDTH, columnWeights = listOf(2, 3),
        )
        show(
            player,
            PaperDialogScreen(
                id = "lands.home",
                title = text("root-title"),
                body = if (lands.isEmpty()) listOf(summary, PaperDialogBody(text("home-empty"))) else listOf(summary),
                buttons = grid.buttons(),
                columns = 2,
            ),
            reopen = { openHome(player, settlementsOpen, actionsOpen) },
        )
    }

    // A land name can be wider than the text between the icon and the chevron.
    private fun nearbyLabel(name: String): Component {
        val full = text("inspect-label", "land" to name)
        if ((DialogTextLayout.naturalWidth(full) ?: 0) <= 149) return full
        for (end in name.length - 1 downTo 1) {
            if (name[end].isLowSurrogate()) continue
            val short = text("inspect-label", "land" to (name.take(end) + "…"))
            if ((DialogTextLayout.naturalWidth(short) ?: 0) <= 149) return short
        }
        return full
    }

    private fun sectionHint(expanded: Boolean) = text(if (expanded) "home-collapse" else "home-expand")

    private fun openInspection(player: Player, landId: String) =
        management.openCurrent(player, landId)

    private fun claimBlockButton(player: Player) =
        button("claim_get", text("home-claim"), text("claim-get-tooltip")) {
            val message = when (gateway.giveClaimBlock(player)) {
                LandsUiClaimBlockResult.GIVEN -> "claim-get-given"
                LandsUiClaimBlockResult.ALREADY_PRESENT -> "claim-get-already-present"
                LandsUiClaimBlockResult.INVENTORY_FULL -> "claim-get-inventory-full"
                LandsUiClaimBlockResult.UNAVAILABLE -> "claim-get-unavailable"
            }
            player.sendMessage(text(message))
        }.closing()

    fun openInvite(player: Player, target: LandsUiPlayer) {
        val lands = LandsUiPlanner.inviteableLands(target.id, gateway.lands(player))
        if (lands.isEmpty()) {
            player.sendMessage(text("invite-none", "player" to target.name))
            openRoot(player)
            return
        }
        show(
            player,
            PaperDialogScreen(
                id = "lands.invite-picker",
                title = text("invite-picker-title"),
                body = listOf(PaperDialogBody(text("invite-picker-body", "player" to target.name), width = 500)),
                buttons = lands.mapIndexed { index, land ->
                    button("invite_land_$index", text("invite-land-label", "land" to land.name)) {
                        management.execute(player, LandsUiContext(land.id, LandsUiAccess.MEMBER), LandsUiChange.Trust(target.name, target.id))
                    }.closing()
                },
                exitButton = back("back") { openRoot(player) },
                columns = 2,
            ),
            reopen = { openInvite(player, target) },
        )
    }

    fun openDetails(player: Player, landId: String) =
        management.open(player, LandsUiContext(landId, LandsUiAccess.MEMBER))

    fun openPanelAction(player: Player, landId: String, action: LandsUiPanelAction) {
        val current = gateway.currentLandId(player)
        val land = gateway.land(player, landId)
        val target = current ?: land?.takeIf { it.selected }?.id
        if (land == null || target != landId) {
            player.sendMessage(text("land-gone"))
            openRoot(player)
            return
        }
        if (action == LandsUiPanelAction.OVERVIEW && current != null) {
            openInspection(player, landId)
            return
        }
        management.openPanelAction(player, LandsUiContext(landId, LandsUiAccess.MEMBER), action)
    }

    private fun openCreate(player: Player, invalid: Boolean = false, initial: String = "") {
        val details = DialogTables.filledBody(
            rows = listOf(
                listOf(text("creation-place"), text("creation-place-value")),
                listOf(text("creation-chunk"), text("creation-chunk-value")),
                listOf(text("creation-name"), text("creation-name-value")),
            ),
            headers = null, width = LandsHomeLayout.TOTAL_WIDTH, columnWeights = listOf(1, 2),
        )
        show(
            player,
            PaperDialogScreen(
                id = "lands.create",
                title = text("create-title"),
                body = listOf(details, PaperDialogBody(text("create-body"), width = LandsHomeLayout.TOTAL_WIDTH)) +
                    if (invalid) listOf(PaperDialogBody(text("invalid-name"))) else emptyList(),
                inputs = listOf(PaperDialogTextInput(NAME_INPUT, text("name-input"), initial = initial, maxLength = 24)),
                buttons = listOf(
                    LandsHomeLayout(ArcMenus.dialogDecoration).decorated(
                        contextButton("create_submit", text("create-submit-label")) { context ->
                            val name = context.text(NAME_INPUT).orEmpty().trim()
                            val command = runCatching { LandsUiCommands.create(name) }.getOrNull()
                            if (command == null) {
                                openCreate(player, invalid = true, initial = name.take(24))
                            } else {
                                val previousIds = gateway.lands(player).mapTo(linkedSetOf()) { it.id }
                                if (gateway.execute(player, command)) {
                                    awaitCreatedLand(player, previousIds, name)
                                } else {
                                    player.sendMessage(text("action-failed"))
                                    openRoot(player)
                                }
                            }
                        }, 0xF9062, accent = true,
                    ),
                ),
                exitButton = back("back") { openRoot(player) },
            ),
            reopen = { openCreate(player, invalid, initial) },
        )
    }

    fun openAddMember(player: Player, landId: String) =
        management.openAddMember(player, LandsUiContext(landId, LandsUiAccess.MEMBER))

    private fun guideBody(key: String): PaperDialogBody {
        val frame = DialogTables.framedBody(text(key), DialogTables.Frame.UNCOMMON, width = 400)
        // The live dialog loses siblings after the 64th. Merge adjacent tiles into styled runs.
        return frame.copy(text = frame.text.compact())
    }

    private fun openGuide(player: Player) {
        show(
            player,
            PaperDialogScreen(
                id = "lands.guide",
                title = text("guide-title"),
                body = listOf(guideBody("guide-body")),
                buttons = listOf(
                    button("guide_create", text("guide-create-label"), text("guide-create-tooltip")) { openCreationGuide(player) },
                    button("guide_expand", text("guide-expand-label"), text("guide-expand-tooltip")) { openExpansionGuide(player) },
                    button("guide_members", text("guide-members-label"), text("guide-members-tooltip")) { openMembersGuide(player) },
                    button("guide_commands", text("guide-commands-label"), text("guide-commands-tooltip")) { openCommandsGuide(player) },
                ),
                exitButton = back("back") { openRoot(player) },
                columns = 2,
            ),
        )
    }

    private fun openCreationGuide(player: Player) {
        show(
            player,
            PaperDialogScreen(
                id = "lands.guide-create",
                title = text("guide-create-title"),
                body = listOf(guideBody("guide-create-body")),
                buttons = listOf(button("create", text("create-label")) { openCreate(player) }),
                exitButton = back("back") { openGuide(player) },
            ),
        )
    }

    private fun openExpansionGuide(player: Player) {
        show(
            player,
            PaperDialogScreen(
                id = "lands.guide-expand",
                title = text("guide-expand-title"),
                body = listOf(guideBody("guide-expand-body")),
                buttons = listOf(button("lands", text("my-lands-label")) { openRoot(player) }),
                exitButton = back("back") { openGuide(player) },
            ),
        )
    }

    private fun openMembersGuide(player: Player) {
        show(
            player,
            PaperDialogScreen(
                id = "lands.guide-members",
                title = text("guide-members-title"),
                body = listOf(guideBody("guide-members-body")),
                buttons = listOf(button("lands", text("my-lands-label")) { openRoot(player) }),
                exitButton = back("back") { openGuide(player) },
            ),
        )
    }

    private fun openCommandsGuide(player: Player) {
        show(
            player,
            PaperDialogScreen(
                id = "lands.guide-commands",
                title = text("guide-commands-title"),
                body = listOf(guideBody("guide-commands-body")),
                buttons = listOf(button("lands", text("my-lands-label")) { openRoot(player) }),
                exitButton = back("back") { openGuide(player) },
            ),
        )
    }

    private fun awaitCreatedLand(player: Player, previousIds: Set<String>, name: String) {
        // Keep this visit alive across ticks. Back, Escape or another root cancels only this result.
        var active = true
        ArcMenus.openDialog(player, PaperDialogScreen(
            id = "lands.create", title = text("create-title"),
            body = listOf(PaperDialogBody(text("create-pending", "land" to name))),
            buttons = emptyList(), exitButton = back("back") { openRoot(player) },
        ), onDismiss = { active = false })
        fun poll(attempt: Int) {
            tasks.runLater(if (attempt == 0) 2L else 4L) {
                if (!active || !player.isOnline || !ArcMenus.ownsCurrentDialog(player)) return@runLater
                val created = LandsUiPlanner.createdLand(previousIds, gateway.lands(player).filter {
                    it.ownerId == player.uniqueId && it.name.equals(name, ignoreCase = true)
                })
                when {
                    created != null && gateway.select(player, created.id) -> openCreated(player, created.id)
                    attempt < CREATE_POLL_ATTEMPTS -> poll(attempt + 1)
                    else -> {
                        player.sendMessage(text("create-not-found"))
                        openRoot(player)
                    }
                }
            }
        }
        poll(0)
    }

    private fun openCreated(player: Player, landId: String) {
        withLand(player, landId) { land ->
            show(
                player,
                PaperDialogScreen(
                    id = "lands.created",
                    title = text("created-title"),
                    body = listOf(
                        territorySummary(land),
                        PaperDialogBody(text("created-table-help"), width = 468),
                    ),
                    buttons = listOf(
                        button("claim", text("created-claim-label"), text("claim-tooltip")) {
                            management.execute(player, LandsUiContext(land.id, LandsUiAccess.MEMBER), LandsUiChange.Claim)
                        }.closing(),
                        button("details", text("created-details-label")) { openDetails(player, land.id) },
                    ),
                    exitButton = back("back") { openRoot(player) },
                    columns = 2,
                ),
                reopen = { openCreated(player, landId) },
            )
        }
    }

    private fun territorySummary(land: LandsUiLand) = DialogTables.filledBody(
        rows = listOf(
            text("table-land-label") to Component.text(land.name),
            text("table-territory-label") to text("table-territory-value",
                "used" to land.chunks.toString(), "maximum" to land.maxChunks.toString()),
        ).map { (label, value) -> listOf(label, value) },
        headers = null,
        width = 320,
        columnWeights = listOf(1, 1),
    )

    private fun withLand(player: Player, landId: String, action: (LandsUiLand) -> Unit) {
        val land = gateway.land(player, landId)
        if (land == null) {
            player.sendMessage(text("land-gone"))
            openRoot(player)
        } else {
            action(land)
        }
    }

    private fun contextButton(
        id: String,
        label: Component,
        tooltip: Component = Component.empty(),
        action: (ru.arc.paper.menu.PaperDialogClickContext) -> Unit,
    ): PaperDialogButton = PaperDialogButton(
        id = PaperDialogActionId.of(id),
        label = label,
        tooltip = tooltip,
        width = 230,
        onClick = { action(it) },
    )

    private fun PaperDialogButton.closing(): PaperDialogButton = copy(closeDialogBeforeAction = true)

    private fun button(id: String, label: Component, tooltip: Component = Component.empty(), action: () -> Unit): PaperDialogButton =
        contextButton(id, label, tooltip) { _ -> action() }

    private fun back(id: String, action: () -> Unit): PaperDialogButton = button(id, text("back-label"), action = action).copy(width = 200)

    private fun show(player: Player, screen: PaperDialogScreen, reopen: (() -> Unit)? = null) {
        val close = button("close", text("close-label")) {}.copy(width = 200, closeDialogBeforeAction = true)
        ArcMenus.openDialog(player, screen, closeButton = close, reopen = reopen)
    }

    private fun text(key: String, vararg values: Pair<String, String>): Component {
        val resolver = TagResolver.builder()
        values.forEach { (name, value) -> resolver.resolver(Placeholder.component(name, Component.text(value))) }
        return miniMessage.deserialize(settings.text(key), resolver.build()).decoration(TextDecoration.ITALIC, false)
    }

    companion object {
        private const val CREATE_POLL_ATTEMPTS = 10
        private val NAME_INPUT = PaperDialogInputId.of("land_name")
    }
}
