package ru.arc.helpcenter

import net.kyori.adventure.text.Component
import net.kyori.adventure.text.format.TextColor
import net.kyori.adventure.text.format.TextDecoration
import net.kyori.adventure.text.minimessage.MiniMessage
import net.kyori.adventure.text.minimessage.tag.resolver.Placeholder
import org.bukkit.entity.Player
import ru.arc.core.LifecycleTaskScope
import ru.arc.core.whenCompleteSync
import ru.arc.paper.menu.DialogDecoration.FieldIcon
import ru.arc.paper.menu.DialogTables.PanelSkin
import ru.arc.paper.menu.DialogTextLayout
import ru.arc.paper.menu.PaperDialogActionId
import ru.arc.paper.menu.PaperDialogBody
import ru.arc.paper.menu.PaperDialogButton
import ru.arc.paper.menu.PaperDialogClickContext
import ru.arc.paper.menu.PaperDialogInputId
import ru.arc.paper.menu.PaperDialogScreen
import ru.arc.paper.menu.PaperDialogTextInput
import java.util.concurrent.CompletableFuture

internal fun canManageHomes(player: Player) = (player.isOp || player.hasPermission("arc.admin")) &&
    player.hasPermission("huskhomes.command.homelist") && player.hasPermission("huskhomes.command.homelist.other")

/** Player-facing and staff flows share immutable targets and the same provider-side checks. */
internal class HelpCenterHomesController(
    private val settings: HelpCenterSettings,
    private val gateway: HelpCenterGateway,
    private val navigation: HelpCenterNavigation,
    private val tasks: LifecycleTaskScope,
    private val show: (Player, PaperDialogScreen) -> Unit,
    private val close: (Player) -> Unit,
    private val travel: (Player) -> Unit,
    private val worldName: (String) -> String,
) {
    private val presentation = HelpCenterPresentation(settings)
    private val mini = MiniMessage.miniMessage()
    private val timeout = settings.loadTimeoutSeconds
    private val homeName = PaperDialogInputId.of("home_name")
    private val description = PaperDialogInputId.of("home_description")
    private val search = PaperDialogInputId.of("home_search")
    private val pageSize = settings.maxHomes.coerceAtMost(4)

    private enum class Source(val screen: String) {
        MINE("help.home"), PUBLIC("help.travel.public-home"), ADMIN("help.home.admin")
    }

    private data class Target(val home: HelpCenterHome, val source: Source, val back: () -> Unit)

    private fun Player.allowed(action: String) = hasPermission("huskhomes.command.$action")

    fun canSetHome(player: Player) = gateway.canPlaceHome && player.allowed("sethome") && gateway.hasSetHomeCommand()

    fun canBrowsePublic(player: Player) = player.allowed("phomelist")

    private fun mayView(player: Player, target: Target) = when (target.source) {
        Source.MINE -> target.home.ownerId == player.uniqueId
        Source.PUBLIC -> target.home.isPublic && canBrowsePublic(player)
        Source.ADMIN -> canManageHomes(player)
    }

    private fun allowed(player: Player, target: Target, action: String): Boolean {
        if (!mayView(player, target)) return false
        if (target.source == Source.PUBLIC) return action == "teleport" && player.allowed("phome") &&
            (!target.home.owner.startsWith('.') || player.allowed("home"))
        val command = when (action) {
            "teleport" -> "home"
            "delete" -> "delhome"
            "privacy", "rename", "description", "relocate" -> "edithome"
            else -> return false
        }
        if (!player.allowed(command)) return false
        if (target.home.ownerId != player.uniqueId && !player.allowed("$command.other")) return false
        if (action == "relocate" && !gateway.canPlaceHome) return false
        return command != "edithome" || player.allowed("edithome.$action")
    }

    fun adminButton(player: Player): PaperDialogButton? = if (!canManageHomes(player)) null else
        button("manage_homes", text("homes-players"), text("homes-players-tooltip")) { openPlayers(player) }

    fun openMine(player: Player, page: Int = 0, create: Boolean = false) {
        val reopen = { openMine(player, page) }
        load(player, "help.homes", text("homes-title"), "travel-loading", "travel-error", reopen, { travel(player) },
            request = { gateway.loadHomes(player, timeout) },
        ) { snapshot ->
            if (create && canCreate(player, snapshot)) create(player)
            else listHomes(player, snapshot.homes.filter { it.ownerId == player.uniqueId }, page, mine = snapshot)
        }
    }

    private fun canCreate(player: Player, snapshot: HelpCenterHomes) =
        canSetHome(player) && snapshot.usedSlots < snapshot.maxSlots

    private fun listHomes(
        player: Player, homes: List<HelpCenterHome>, requested: Int,
        mine: HelpCenterHomes? = null, owner: HelpCenterHomeOwner? = null, back: () -> Unit = { travel(player) },
    ) {
        val sorted = homes.sortedWith(compareBy(String.CASE_INSENSITIVE_ORDER) { it.name })
        val page = Page(sorted, requested, pageSize)
        val isMine = mine != null
        val title = if (isMine) text("homes-title") else text("homes-owner-title", "owner" to requireNotNull(owner).name)
        val reopen = { if (mine != null) openMine(player, page.index) else openOwner(player, requireNotNull(owner), page.index, back) }
        navigation.visit(player, reopen)
        val count = if (mine != null) text("homes-count", "used" to mine.usedSlots.toString(), "maximum" to mine.maxSlots.toString())
            else Component.text(homes.size)
        val body = buildList {
            if (page.pages > 1 && mine != null) return@buildList
            val shared = Component.text(homes.count { it.isPublic })
            if (page.pages > 1 || (mine != null && homes.size == 4)) {
                add(PaperDialogBody(field(FieldIcon.HOMES, "homes-saved").appendSpace().append(count)
                    .append(separator()).append(field(FieldIcon.WORLD, "homes-public")).appendSpace().append(shared), WIDTH))
            } else add(presentation.highlights(listOf(
                field(FieldIcon.HOMES, "homes-saved") to count,
                field(FieldIcon.WORLD, "homes-public") to shared,
            ), WIDTH, 2))
            if (homes.isEmpty()) add(message(when {
                !isMine -> "homes-none"
                canSetHome(player) -> "travel-empty"
                !gateway.canPlaceHome -> "homes-none-here"
                else -> "homes-none"
            }))
        }
        val buttons = buildList {
            page.items.forEachIndexed { index, home ->
                val name = text("home-label", "home" to home.name)
                val tag = visibility(home)
                val label = presentation.homeRow(name, tag, WIDTH, name.append(separator()).append(tag))
                add(button("home_$index", label, tooltip(home)) {
                    val target = Target(home, if (isMine) Source.MINE else Source.ADMIN, reopen)
                    if (isMine) card(player, target) else refreshCard(player, target)
                })
            }
            addAll(paging(page) { next ->
                if (mine != null) openMine(player, next) else openOwner(player, requireNotNull(owner), next, back)
            })
            if (mine != null && canCreate(player, mine)) {
                val label = text("create-home-label")
                add(button("create_home", if (page.pages > 1) label.append(separator()).append(count) else label,
                    text("create-home-tooltip")) { create(player) })
            }
            if (mine != null) {
                if (canBrowsePublic(player)) add(button("public_homes", text("public-homes-label"), text("public-homes-tooltip")) {
                    openPublic(player)
                })
            }
        }
        show(player, PaperDialogScreen(id = if (isMine) "help.homes" else "help.homes.owner", title = pagedTitle(title, page), body = body,
            buttons = buttons, exitButton = backButton(back)))
    }

    fun openOwnCard(player: Player, home: HelpCenterHome) =
        card(player, Target(home, Source.MINE) { openMine(player) })

    private fun card(player: Player, target: Target) {
        if (!mayView(player, target)) return denied(player)
        val home = target.home
        val guest = target.source == Source.PUBLIC
        navigation.visit(player) { refreshCard(player, target) }
        val prefix = if (guest) "public-home" else "home"
        val body = buildList {
            add(facts(home, target.source != Source.MINE))
            home.description?.let { add(PaperDialogBody(text("public-home-description", "description" to it), WIDTH)) }
        }
        val buttons = buildList {
            if (allowed(player, target, "teleport")) {
                add(button("teleport", text("$prefix-teleport-label"), text("$prefix-teleport-tooltip")) {
                    submit(player, target, "teleport") {
                        if (guest) HelpCenterCommands.publicHome(it) else HelpCenterCommands.home(it.id)
                    }
                })
            }
            if (allowed(player, target, "privacy")) {
                val change = if (home.isPublic) "private" else "public"
                add(button("visibility", text("home-$change-label"), text("home-$change-tooltip")) {
                    confirm(player, target, "privacy")
                })
            }
            if (allowed(player, target, "rename")) add(button("rename", text("home-rename")) { edit(player, target, "rename") })
            if (allowed(player, target, "description")) add(button("description", text("home-description")) {
                edit(player, target, "description")
            })
            if (allowed(player, target, "relocate")) add(button("relocate", text("home-relocate-label"), text("home-relocate-tooltip")) {
                confirm(player, target, "relocate")
            })
            if (allowed(player, target, "delete")) add(button("delete", text("home-delete-label"), text("home-delete-tooltip")) {
                confirm(player, target, "delete")
            })
        }
        val columns = if (buttons.size <= 1) 1 else 2
        show(player, PaperDialogScreen(
            id = target.source.screen, title = text("$prefix-title", "home" to home.name), body = body,
            buttons = if (columns == 1) buttons else buttons.map { it.copy(width = 148) },
            columns = columns, exitButton = backButton(target.back),
        ))
    }

    private fun facts(home: HelpCenterHome, showOwner: Boolean) = presentation.compactFacts(buildList {
        if (showOwner) add(field(FieldIcon.PLAYER, "home-owner") to Component.text(home.owner))
        add(field(FieldIcon.HOMES, "table-home-visibility-label") to visibility(home))
        add(field(FieldIcon.COORDINATES, "home-point") to location(home.world, home.coordinates))
    }, WIDTH, PanelSkin.NAVY)

    private fun visibility(home: HelpCenterHome) = text(if (home.isPublic) "home-visibility-public" else "home-visibility-private")

    private fun tooltip(home: HelpCenterHome) = text("home-tooltip",
        "world" to worldName(home.world), "coordinates" to home.coordinates)

    private fun location(world: String, coordinates: String): Component {
        val alias = worldName(world)
        val line = text("home-locations", "world" to alias, "coordinates" to coordinates)
        // Keep XYZ together when a long alias and coordinates exceed the value column.
        return if ((DialogTextLayout.naturalWidth(line) ?: Int.MAX_VALUE) <= WIDTH - 120) line
            else text("home-location-long", "world" to alias, "coordinates" to coordinates)
    }

    fun openPublic(player: Player, page: Int = 0, query: String = "") {
        if (!canBrowsePublic(player)) return denied(player)
        val reopen = { openPublic(player, page, query) }
        val title = text("public-homes-title")
        load(player, "help.travel.public-homes", title, "public-homes-loading", "public-homes-error", reopen, { travel(player) },
            guard = { canBrowsePublic(player) }, request = { gateway.loadPublicHomes(player, timeout) },
        ) { all ->
            val public = all.filter { it.isPublic }
            val results = public.filter { it.name.contains(query, true) || it.owner.contains(query, true) }
            val visible = Page(results, page, pageSize)
            val searchable = public.size > 1 || query.isNotEmpty()
            val buttons = buildList {
                visible.items.forEachIndexed { index, home ->
                    val label = presentation.homeRow(text("home-label", "home" to home.name), text("homes-owner-tag", "owner" to home.owner),
                        WIDTH, text("public-home-label", "home" to home.name, "owner" to home.owner))
                    add(button("public_home_$index", label, tooltip(home)) {
                        refreshCard(player, Target(home, Source.PUBLIC, reopen))
                    })
                }
                addAll(paging(visible) { openPublic(player, it, query) })
                if (searchable) {
                    add(button("search", text("homes-find-public")) { publicSearch(player, query, reopen) })
                    if (query.isNotEmpty()) add(button("clear", text("homes-reset")) { openPublic(player) })
                }
                if (public.isEmpty()) add(button("my_homes", text("my-homes-label")) { openMine(player) })
            }
            show(player, PaperDialogScreen(
                id = "help.travel.public-homes", title = pagedTitle(title, visible),
                body = buildList {
                    if (public.isEmpty()) add(message("public-homes-empty"))
                    else if (results.isEmpty()) add(message("homes-no-match"))
                },
                buttons = buttons, exitButton = backButton { travel(player) },
            ))
        }
    }

    private fun publicSearch(player: Player, query: String, back: () -> Unit) {
        if (!canBrowsePublic(player)) return denied(player)
        navigation.visit(player)
        show(player, PaperDialogScreen(
            id = "help.homes.search", title = text("homes-query-title"), inputs = listOf(queryInput("homes-query", query)),
            buttons = listOf(findButton { openPublic(player, query = it) }), exitButton = backButton(back),
        ))
    }

    private fun openPlayers(player: Player, page: Int = 0, query: String = "", all: Boolean = false) {
        if (!canManageHomes(player)) return denied(player)
        val reopen = { openPlayers(player, page, query, all) }
        val title = text("homes-players-title")
        load(player, "help.homes.players", title, "homes-players-loading", "homes-players-error", reopen, { travel(player) },
            guard = { canManageHomes(player) }, request = { gateway.loadHomeOwners(player, timeout) },
        ) { players ->
            val results = players.filter { (all || it.homes > 0) && it.name.contains(query, true) }
            val visible = Page(results, page, 6)
            val buttons = buildList {
                visible.items.forEachIndexed { index, owner ->
                    val status = text(if (owner.online) "homes-online" else "homes-offline")
                    val dot = Component.text("●", TextColor.color(if (owner.online) 0xa5e3b4 else 0x929ca6))
                    val fallback = dot.appendSpace().append(text("homes-member", "name" to owner.name, "count" to owner.homes.toString()))
                    val label = presentation.homeOwnerRow(owner.name, dot, Component.text(owner.homes, TextColor.color(0x92bed8)), 148, fallback)
                    val active = owner.activeMillis?.let {
                        val minutes = it / 60_000
                        text("homes-activity", "time" to "${minutes / 60} ч ${minutes % 60} мин")
                    } ?: text("homes-activity-unknown")
                    add(button("player_$index", label, Component.text(owner.name).append(separator()).append(status)
                        .appendNewline().append(text("homes-member-count", "count" to owner.homes.toString()))
                        .appendNewline().append(active)) { openOwner(player, owner, 0, reopen) })
                }
                addAll(paging(visible) { openPlayers(player, it, query, all) })
                add(findButton { openPlayers(player, query = it, all = all) })
                add(button("filter", text(if (all) "homes-owners" else "homes-all")) {
                    openPlayers(player, query = query, all = !all)
                })
                if (query.isNotEmpty()) add(button("clear", text("homes-reset")) { openPlayers(player, all = all) })
            }
            show(player, PaperDialogScreen(
                id = "help.homes.players", title = pagedTitle(title, visible), body = buildList {
                    if (results.isEmpty()) add(message("homes-no-match"))
                },
                inputs = listOf(queryInput("homes-player-query", query)), columns = 2,
                buttons = buttons.map { it.copy(width = 148) }, exitButton = backButton { travel(player) },
            ))
        }
    }

    private fun openOwner(player: Player, owner: HelpCenterHomeOwner, page: Int, back: () -> Unit) {
        if (!canManageHomes(player)) return denied(player)
        load(player, "help.homes.owner", text("homes-owner-title", "owner" to owner.name), "travel-loading", "travel-error",
            { openOwner(player, owner, page, back) }, back, guard = { canManageHomes(player) },
            request = { gateway.loadOwnerHomes(owner, timeout) },
        ) { homes -> listHomes(player, homes.filter { it.ownerId == owner.id }, page, owner = owner, back = back) }
    }

    private fun queryInput(key: String, query: String) = PaperDialogTextInput(search, text(key), query, WIDTH, 32)

    private fun findButton(find: (String) -> Unit) = button("search", text("homes-search")) {
        find(it.text(search).orEmpty().trim().take(32))
    }

    private class Page<T>(all: List<T>, requested: Int, size: Int) {
        val pages = maxOf(1, (all.size + size - 1) / size)
        val index = requested.coerceIn(0, pages - 1)
        val items = all.subList(index * size, minOf(all.size, (index + 1) * size))
    }

    private fun pagedTitle(title: Component, page: Page<*>): Component =
        if (page.pages == 1) title else title.append(separator()).append(text("homes-page",
            "page" to (page.index + 1).toString(), "pages" to page.pages.toString()))

    private fun paging(page: Page<*>, open: (Int) -> Unit) = buildList {
        if (page.index > 0) add(button("previous", text("homes-previous")) { open(page.index - 1) })
        if (page.index + 1 < page.pages) add(button("next", text("homes-next")) { open(page.index + 1) })
    }

    private fun create(player: Player, input: String = "", error: String? = null) {
        if (!canSetHome(player)) return denied(player)
        navigation.visit(player) { create(player, input, error) }
        show(player, PaperDialogScreen(
            id = "help.home.create", title = text("home-create-title"),
            body = if (error == null) listOf(message("home-create-body"), message("home-name-rules")) else listOf(message(error)),
            inputs = listOf(nameInput(input)),
            buttons = listOf(button("create_home", text("home-create-submit")) { context ->
                if (!canSetHome(player)) return@button denied(player)
                val name = context.text(homeName).orEmpty().trim()
                val command = runCatching { HelpCenterCommands.createHome(name) }.getOrNull()
                    ?: return@button create(player, name, "invalid-home")
                if (!gateway.acceptsHomeName(name)) return@button create(player, name, "home-name-rejected")
                val token = navigation.visit(player) { create(player, name) }
                val pending = gateway.loadHomes(player, timeout)
                if (!pending.isDone) checking(player, "help.home.create") { openMine(player) }
                pending.whenCompleteSync(tasks) { snapshot, failure ->
                    if (!current(player, token)) return@whenCompleteSync
                    when {
                        !canSetHome(player) -> denied(player)
                        failure != null || snapshot == null -> create(player, name, "travel-error")
                        snapshot.homes.any { it.name.equals(name, ignoreCase = true) } -> create(player, name, "home-exists")
                        !canCreate(player, snapshot) -> listHomes(player, snapshot.homes, 0, mine = snapshot)
                        gateway.execute(player, command) -> close(player)
                        else -> create(player, name, "action-failed")
                    }
                }
            }),
            exitButton = backButton { openMine(player) },
        ))
    }

    private fun nameInput(value: String) = PaperDialogTextInput(homeName, text("home-name-input"),
        value.take(HelpCenterCommands.HOME_NAME_LIMIT), WIDTH, HelpCenterCommands.HOME_NAME_LIMIT)

    private fun edit(player: Player, target: Target, action: String, input: String? = null, error: String? = null) {
        if (!allowed(player, target, action)) return denied(player)
        val home = target.home
        val rename = action == "rename"
        val limit = HelpCenterCommands.HOME_DESCRIPTION_LIMIT
        val field = if (rename) nameInput(input ?: home.name) else PaperDialogTextInput(
            description, text("home-description-input"), (input ?: home.description.orEmpty()).take(limit), WIDTH, limit,
        )
        navigation.visit(player) { edit(player, target, action, input, error) }
        show(player, PaperDialogScreen(
            id = if (rename) "help.home.rename" else "help.home.description", title = text("home-$action"),
            body = listOf(subject(home), message(error ?: if (rename) "home-name-rules" else "home-description-rules")),
            inputs = listOf(field), buttons = listOf(button("save", text("home-save")) {
                val value = it.text(field.id).orEmpty()
                val command = runCatching {
                    if (rename) HelpCenterCommands.renameHome(home.id, value.trim())
                    else HelpCenterCommands.describeHome(home.id, value)
                }.getOrNull() ?: return@button edit(player, target, action, value,
                    if (rename) "invalid-home" else "home-invalid-description")
                if (rename && !gateway.acceptsHomeName(value.trim())) {
                    return@button edit(player, target, action, value, "home-name-rejected")
                }
                submit(player, target, action) { command }
            }), exitButton = backButton { refreshCard(player, target) },
        ))
    }

    private fun subject(home: HelpCenterHome) = PaperDialogBody(
        Component.text(home.name).append(separator()).append(Component.text(home.owner)), WIDTH,
    )

    private data class Point(val server: String?, val world: String, val x: Int, val y: Int, val z: Int)

    private fun here(player: Player) = player.location.let {
        Point(gateway.serverName, it.world.name, it.blockX, it.blockY, it.blockZ)
    }

    private fun confirm(player: Player, target: Target, action: String, moved: Boolean = false) {
        if (!allowed(player, target, action)) return denied(player)
        val home = target.home
        val destination = if (action == "relocate") here(player) else null
        val (title, body, accept) = when (action) {
            "delete" -> Triple("home-delete-title", "home-delete-body", "home-delete-confirm")
            "relocate" -> Triple("home-relocate-title", if (moved) "home-moved" else "home-relocate-body", "home-relocate-confirm")
            "privacy" -> if (home.isPublic) Triple("home-hide-title", "home-visibility-public-body", "home-private-label")
                else Triple("home-share-title", "home-visibility-private-body", "home-public-label")
            else -> error("Unknown home action")
        }
        navigation.visit(player) { confirm(player, target, action) }
        show(player, PaperDialogScreen(
            id = "help.home.$action", title = text(title, "home" to home.name),
            body = listOf(
                presentation.compactFacts(buildList {
                    add(field(FieldIcon.PLAYER, "home-owner") to Component.text(home.owner))
                    add(field(FieldIcon.HOMES, if (destination == null) "home-point" else "home-old-point") to
                        location(home.world, home.coordinates))
                    if (destination != null) add(field(FieldIcon.COORDINATES, "home-new-point") to
                        location(destination.world, "${destination.x}, ${destination.y}, ${destination.z}"))
                }, WIDTH, PanelSkin.NAVY), message(body),
            ),
            buttons = listOf(button("${action}_confirm", text(accept)) {
                submit(player, target, action, destination) { fresh ->
                    when (action) {
                        "delete" -> HelpCenterCommands.deleteHome(fresh.id)
                        "relocate" -> HelpCenterCommands.relocateHome(fresh.id)
                        else -> HelpCenterCommands.setHomePublic(fresh.id, !fresh.isPublic)
                    }
                }
            }),
            exitButton = backButton { refreshCard(player, target) },
        ))
    }

    private fun refreshCard(player: Player, target: Target) {
        if (!mayView(player, target)) return denied(player)
        val reopen = { refreshCard(player, target) }
        load(player, target.source.screen, text("home-title", "home" to target.home.name),
            "home-checking", "home-stale", reopen, target.back, guard = { mayView(player, target) },
            request = { gateway.loadHome(target.home.id, timeout) },
        ) { fresh ->
            val updated = target.copy(home = fresh)
            if (fresh.ownerId != target.home.ownerId || fresh.id != target.home.id || !mayView(player, updated)) {
                problem(player, "home-stale", target.back)
            } else card(player, updated)
        }
    }

    /** Never re-resolve by name or execute from console. Permissions and position can change while I/O is pending. */
    private fun submit(
        player: Player, target: Target, action: String, destination: Point? = null, command: (HelpCenterHome) -> String,
    ) {
        if (!allowed(player, target, action)) return denied(player)
        val token = navigation.visit(player) { refreshCard(player, target) }
        val pending = gateway.loadHome(target.home.id, timeout)
        if (!pending.isDone) {
            val screen = if (action == "teleport") target.source.screen else "help.home.$action"
            checking(player, screen) { if (action == "teleport") target.back() else refreshCard(player, target) }
        }
        pending.whenCompleteSync(tasks) { fresh, failure ->
            if (!current(player, token)) return@whenCompleteSync
            when {
                !allowed(player, target, action) -> denied(player)
                failure != null -> problem(player, "travel-error", target.back)
                fresh == null || fresh != target.home -> problem(player, "home-stale", target.back)
                destination != null && here(player) != destination -> confirm(player, target, action, moved = true)
                else -> {
                    val request = runCatching { command(fresh) }.getOrNull()
                    if (request == null) return@whenCompleteSync problem(player, "action-failed", target.back)
                    // Bukkit may begin another flow on dispatch. End only this dialog before yielding to the provider.
                    close(player)
                    if (!gateway.execute(player, request)) player.sendMessage(text("action-failed"))
                }
            }
        }
    }

    // A native click consumes every button on the old screen. Keep Back usable while a provider read is pending.
    private fun checking(player: Player, id: String, back: () -> Unit) {
        show(player, PaperDialogScreen(id = id, title = text("travel-title"), body = listOf(message("home-checking")),
            buttons = emptyList(), exitButton = backButton(back)))
    }

    private fun <T : Any> load(
        player: Player, id: String, title: Component, loading: String, error: String,
        reopen: () -> Unit, back: () -> Unit, guard: () -> Boolean = { true },
        request: () -> CompletableFuture<out T?>, render: (T) -> Unit,
    ) {
        val token = navigation.visit(player, reopen)
        show(player, PaperDialogScreen(id = id, title = title, body = listOf(message(loading)),
            buttons = emptyList(), exitButton = backButton(back)))
        request().whenCompleteSync(tasks) { snapshot, failure ->
            if (!current(player, token)) return@whenCompleteSync
            when {
                !guard() -> denied(player)
                failure != null || snapshot == null -> show(player, PaperDialogScreen(
                    id = id, title = title, body = listOf(message(error)),
                    buttons = listOf(button("retry", text("homes-retry")) { if (snapshot == null && failure == null) back() else reopen() }),
                    exitButton = backButton(back),
                ))
                else -> render(snapshot)
            }
        }
    }

    private fun current(player: Player, token: Long) = player.isOnline && navigation.isCurrent(player, token)

    private fun denied(player: Player) = problem(player, "action-unavailable") { travel(player) }

    private fun problem(player: Player, key: String, back: () -> Unit) {
        navigation.visit(player, back)
        show(player, PaperDialogScreen(id = "help.homes.notice", title = text("travel-title"),
            body = listOf(message(key)), buttons = listOf(button("retry", text("homes-retry")) { back() }),
            exitButton = backButton(back)))
    }

    private fun field(icon: FieldIcon, key: String) = presentation.fieldLabel(icon, text(key))
    private fun separator() = Component.text("  ·  ", TextColor.color(0x9caab5))
    private fun message(key: String) = PaperDialogBody(text(key), WIDTH)
    private fun text(key: String, vararg values: Pair<String, String>): Component = mini.deserialize(
        settings.text(key), *values.map { (name, value) -> Placeholder.unparsed(name, value) }.toTypedArray(),
    ).decoration(TextDecoration.ITALIC, false)

    private fun backButton(back: () -> Unit) = button("back", text("back-label")) { back() }

    private fun button(
        id: String, label: Component, tooltip: Component = Component.empty(), action: (PaperDialogClickContext) -> Unit,
    ) = PaperDialogButton(PaperDialogActionId.of(id), label, tooltip, width = WIDTH, onClick = action)

    private companion object {
        const val WIDTH = 296
    }
}
