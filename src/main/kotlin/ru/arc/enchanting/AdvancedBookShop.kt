package ru.arc.enchanting

import net.advancedplugins.ae.api.AEAPI
import net.kyori.adventure.text.Component
import net.kyori.adventure.text.format.NamedTextColor
import net.kyori.adventure.text.format.TextDecoration
import net.kyori.adventure.text.minimessage.tag.resolver.Placeholder
import org.bukkit.Bukkit
import org.bukkit.entity.Player
import org.bukkit.inventory.ItemStack
import ru.arc.ARC
import ru.arc.board.guis.finishBoardRow
import ru.arc.board.guis.gridLink
import ru.arc.board.guis.withBoardHeading
import ru.arc.contracts.api.ArcContractPresentation.formatMoney as formatContractMoney
import ru.arc.core.LifecycleTaskScope
import ru.arc.dungeons.api.ArcBookIdentity.isAdvancedEnchantmentsBook
import ru.arc.gui.ArcMenus
import ru.arc.gui.DialogVillageFiller
import ru.arc.helpcenter.HelpCenterEnchantment
import ru.arc.helpcenter.HelpCenterEnchantmentsCatalog
import ru.arc.paper.menu.DialogDecoration
import ru.arc.paper.menu.DialogHeading
import ru.arc.paper.menu.DialogTables
import ru.arc.paper.menu.DialogTextLayout
import ru.arc.paper.menu.PaperDialogActionId
import ru.arc.paper.menu.PaperDialogBody
import ru.arc.paper.menu.PaperDialogButton
import ru.arc.paper.menu.PaperDialogScreen
import ru.arc.payments.FileItemPaymentJournal
import ru.arc.payments.ItemPaymentOutcome
import ru.arc.payments.ItemPaymentRequest
import ru.arc.payments.ItemPayments
import java.math.BigDecimal
import java.nio.file.Path
import java.util.Locale
import java.util.UUID

/** Match TextUtils' suffixes without rounding a purchase quote or converting it to a Double. */
internal fun bookPrice(minor: Long): String = when {
    minor >= 100_000_000L -> BigDecimal.valueOf(minor, 8).stripTrailingZeros().toPlainString() + "M"
    minor >= 100_000L -> BigDecimal.valueOf(minor, 5).stripTrailingZeros().toPlainString() + "K"
    else -> formatContractMoney(minor)
}

internal data class AdvancedBookLevelOffer(val level: Int, val priceMinor: Long)

/** Pure offer filtering: only provider-configured levels and public, enchanter-enabled groups. */
internal fun advancedBookLevelOffers(
    enchantment: HelpCenterEnchantment,
    configuredLevels: List<Int>,
    priceMinor: (group: String, level: Int) -> Long?,
): List<AdvancedBookLevelOffer> {
    val group = enchantment.group.trim().uppercase(Locale.ROOT)
    if (!enchantment.availableFromEnchanter || group !in AdvancedBookShop.PUBLIC_GROUPS) return emptyList()
    return configuredLevels.asSequence()
        .filter { it > 0 }
        .distinct()
        .sorted()
        .mapNotNull { level ->
            val price = priceMinor(group, level)?.takeIf { it > 0L } ?: return@mapNotNull null
            AdvancedBookLevelOffer(level, price)
        }
        .toList()
}

/** Native AE book seller with a durable Vault debit and exact-slot replacement. */
internal class AdvancedBookShop(
    private val config: EnchantingConfig,
    private val payments: ItemPayments = productionPayments(),
    private val catalog: () -> HelpCenterEnchantmentsCatalog = HelpCenterEnchantmentsCatalog::fromAeApi,
    private val configuredLevels: (String) -> List<Int> = ::configuredAdvancedBookLevels,
    private val isAvailableFromEnchanter: (String) -> Boolean = ::isAdvancedBookAvailableFromEnchanter,
    private val createBook: (String, Int, Player) -> ItemStack = ::createFreshAdvancedBook,
    private val serverName: () -> String = { ARC.serverName.orEmpty() },
    private val taskScope: LifecycleTaskScope = LifecycleTaskScope(),
    private val openDialog: (Player, PaperDialogScreen, (() -> Unit)?, () -> Unit) -> Unit =
        { player, screen, reopen, onDismiss -> ArcMenus.openDialog(player, screen, reopen = reopen, onDismiss = onDismiss) },
    private val nativeOffers: NativeEnchanterOffers? = NativeEnchanterOffers.bind(),
) : AutoCloseable {
    private enum class Stage { SELECTING, CONFIRMING, PAYMENT, RESULT, RETIRED }

    /** A random offer has no hidden enchantment or level. AE rolls both when the player opens it. */
    private data class Exact(val enchantment: HelpCenterEnchantment, val level: Int)
    private data class Offer(val group: String, val priceMinor: Long, val exact: Exact? = null)

    private data class Flow(
        val playerId: UUID,
        val offers: List<Offer>,
        val returnTo: () -> Unit,
        var stage: Stage = Stage.SELECTING,
        var selected: Offer? = null,
        var paymentOperationId: UUID? = null,
        var page: Int = 0,
    )

    private data class ResultView(
        val key: String,
        val offer: Offer,
        val chances: BookApplicationChances?,
    )

    private val flows = mutableMapOf<UUID, Flow>()
    private var active = true

    fun start() {
        if (active) payments.start()
    }

    fun canPurchase(player: Player, enchantmentId: String): Boolean {
        if (!active || !player.isOnline || !atShop(player) ||
            !Bukkit.getPluginManager().isPluginEnabled("AdvancedEnchantments")
        ) return false

        val group = runCatching { AEAPI.getGroup(enchantmentId).orEmpty().uppercase(Locale.ROOT) }.getOrDefault("")
        if (group !in PUBLIC_GROUPS || !runCatching { isAvailableFromEnchanter(enchantmentId) }.getOrDefault(false)) return false
        val levels = runCatching { configuredLevels(enchantmentId) }.getOrDefault(emptyList())
        return levels.any { config.shopPriceMinor(group, it) != null }
    }

    /** Opens a child of the caller's native dialog flow; it deliberately does not reset shared history. */
    fun openPurchase(player: Player, enchantmentId: String, returnTo: () -> Unit): Boolean {
        if (!canPurchase(player, enchantmentId)) {
            if (player.isOnline && !atShop(player)) player.sendMessage(config.text("shop.messages.spawn-only"))
            return false
        }
        val snapshot = runCatching(catalog).getOrNull()?.takeIf { it.available } ?: run {
            player.sendMessage(config.text("shop.result.failed"))
            return false
        }
        val enchantment = snapshot.entries.firstOrNull { it.id.equals(enchantmentId, ignoreCase = true) }
            ?.takeIf { it.availableFromEnchanter && it.group.trim().uppercase(Locale.ROOT) in PUBLIC_GROUPS }
            ?: return false
        val group = enchantment.group.trim().uppercase(Locale.ROOT)
        val levels = runCatching { configuredLevels(enchantment.id) }.getOrDefault(emptyList())
        val offers = advancedBookLevelOffers(enchantment, levels, config::shopPriceMinor)
            .map { Offer(group, it.priceMinor, Exact(enchantment, it.level)) }
        if (offers.isEmpty()) return false
        return openOffers(player, offers, returnTo)
    }

    fun openRandomShop(player: Player, returnTo: () -> Unit): Boolean {
        if (!active || !player.isOnline) return false
        if (!atShop(player)) {
            player.sendMessage(config.text("shop.messages.spawn-only"))
            return false
        }
        val offers = randomOffers(player)
        if (offers.isEmpty()) {
            player.sendMessage(config.text("shop.messages.unavailable"))
            return false
        }
        return openOffers(player, offers, returnTo)
    }

    private fun randomOffers(player: Player, onlyGroup: String? = null): List<Offer> {
        if (!Bukkit.getPluginManager().isPluginEnabled("AdvancedEnchantments")) return emptyList()
        val prices = runCatching { nativeOffers?.prices(player) }.getOrNull() ?: return emptyList()
        val groups = runCatching { AEAPI.getGroups().orEmpty() }.getOrNull() ?: return emptyList()
        return PUBLIC_GROUPS.mapNotNull { group ->
            if (onlyGroup != null && group != onlyGroup || group !in groups) return@mapNotNull null
            val price = config.randomBookPriceMinor(group) ?: return@mapNotNull null
            if (price != prices[group]) return@mapNotNull null
            // InteractEvent uses the same group list and filters it by isAvailableFromEnchanter.
            val available = runCatching {
                AEAPI.getEnchantmentsByGroup(group).orEmpty().any { id ->
                    isAvailableFromEnchanter(id) && AEAPI.getGroup(id).equals(group, ignoreCase = true)
                }
            }.getOrDefault(false)
            if (available) Offer(group, price) else null
        }
    }

    private fun openOffers(player: Player, offers: List<Offer>, returnTo: () -> Unit): Boolean {
        flows.remove(player.uniqueId)?.let(::retire)
        val flow = Flow(player.uniqueId, offers, returnTo)
        flows[player.uniqueId] = flow
        showSelection(player, flow, 0)
        return true
    }

    override fun close() {
        if (!active) return
        active = false
        flows.values.toList().forEach(::retire)
        flows.clear()
        taskScope.close()
        payments.close()
    }

    private fun showSelection(player: Player, flow: Flow, requestedPage: Int) {
        if (!owns(flow, Stage.SELECTING) || !player.isOnline) return
        if (!atShop(player)) return returnToCaller(player, flow, "shop.messages.spawn-only")
        val first = flow.offers.first()
        val exact = first.exact
        val pageCount = (flow.offers.size + LEVELS_PER_PAGE - 1) / LEVELS_PER_PAGE
        val page = requestedPage.coerceIn(0, pageCount - 1)
        flow.page = page
        val theme = ArcMenus.dialogDecoration
        val body = if (exact == null) config.text("shop.random.guide") else config.text(
            "shop.select-body", Placeholder.unparsed("name", exact.enchantment.catalogName),
            Placeholder.component("group", groupLabel(first)),
        )
        val buttons = buildList {
            flow.offers.drop(page * LEVELS_PER_PAGE).take(LEVELS_PER_PAGE).forEachIndexed { index, offer ->
                val level = offer.exact?.level
                val id = level?.let { "level_${page * LEVELS_PER_PAGE + index}" } ?: "group_${offer.group.lowercase(Locale.ROOT)}"
                val title = level?.let { config.text("shop.level.label", Placeholder.unparsed("level", it.toString())) }
                    ?: groupLabel(offer)
                val hint = config.text(if (level == null) "shop.random.tooltip" else "shop.level.tooltip",
                    Placeholder.unparsed("price", bookPrice(offer.priceMinor)))
                add(offerButton(id, title, offer, hint) { selectOffer(player, flow, offer) })
            }
            if (exact == null) {
                finishBoardRow(theme, "groups")
                add(gridLink(theme, "catalog", config.text("shop.random.catalog"), BOOK_ICON) {
                    if (owns(flow, Stage.SELECTING)) returnToCaller(player, flow)
                })
            }
            if (page > 0) add(action("previous_levels", config.text("shop.level.previous"), PREVIOUS_ICON, GROUP_WIDTH) {
                showSelection(player, flow, page - 1)
            })
            if (page + 1 < pageCount) add(action("next_levels", config.text("shop.level.next"), NEXT_ICON, GROUP_WIDTH) {
                showSelection(player, flow, page + 1)
            })
            finishBoardRow(theme, "offers")
        }
        val screen = PaperDialogScreen(
            id = if (exact == null) RANDOM_SCREEN else SELECT_SCREEN,
            title = config.text(if (exact == null) "shop.random.title" else "shop.title"),
            body = listOf(panel(body)), buttons = buttons, columns = 2,
            exitButton = if (exact == null) null else back("return_to_caller") { returnToCaller(player, flow) },
        )
        // 131px in H2 needs a wider frame. 252px still fits the warning control at 320px.
        val decorated = if (exact == null && theme != null) {
            val heading = theme.headingBody(DialogHeading.H2.apply(screen.title), 252, DialogDecoration.HeadingStyle.DIAMOND)
            screen.copy(title = DialogTextLayout.spacing.padding(30).append(heading.text))
        } else screen.withBoardHeading()
        openDialog(player, decorated, {
            // From /enchanter the catalogue is a child. Back needs new offers and handlers,
            // never the retired session or a confirmation that was already used.
            if (exact == null && flow.stage == Stage.RETIRED) {
                if (active && player.isOnline && !openRandomShop(player, flow.returnTo)) flow.returnTo()
            } else showSelection(player, flow, page)
        }, { retire(flow) })
    }

    private fun selectOffer(player: Player, flow: Flow, offer: Offer) {
        if (!owns(flow, Stage.SELECTING)) return
        if (!isCurrentOffer(player, flow, offer)) return refreshStale(player, flow)
        flow.selected = offer
        flow.stage = Stage.CONFIRMING
        showConfirmation(player, flow)
    }

    private fun showConfirmation(player: Player, flow: Flow, error: String? = null) {
        val selected = flow.selected ?: return
        if (!owns(flow, Stage.CONFIRMING) || !player.isOnline) return
        if (!atShop(player)) return returnToCaller(player, flow, "shop.messages.spawn-only")
        val exact = selected.exact
        val price = Placeholder.unparsed("price", bookPrice(selected.priceMinor))
        val group = Placeholder.component("group", groupLabel(selected))
        val summary = if (exact == null) config.text("shop.random.confirm", group, price)
            else config.text("shop.confirm-body", group, price, Placeholder.unparsed("name", exact.enchantment.catalogName),
                Placeholder.unparsed("level", exact.level.toString()))
        val screen = PaperDialogScreen(
            id = CONFIRM_SCREEN,
            title = config.text("shop.confirm-title"),
            body = buildList {
                add(panel(summary.appendNewline().append(config.text("shop.chances"))))
                if (error != null) add(PaperDialogBody(config.text(error), WIDTH))
            },
            buttons = listOf(action(if (exact == null) "buy_random_book" else "buy_book",
                config.text("shop.buy.label", price), ACCEPT_ICON, 200,
                config.text(if (exact == null) "shop.random.buy-tooltip" else "shop.buy.tooltip"), ACCEPT_FRAME) {
                submitPurchase(player, flow, selected)
            }),
            exitButton = back("back_to_levels") { backToLevels(player, flow) },
            columns = 1,
        ).withBoardHeading()
        openDialog(player, screen, { showConfirmation(player, flow) }, {
            if (flow.stage == Stage.CONFIRMING) resumeSelection(flow)
        })
    }

    private fun backToLevels(player: Player, flow: Flow) {
        if (!owns(flow, Stage.CONFIRMING)) return
        resumeSelection(flow)
        showSelection(player, flow, flow.page)
    }

    private fun refreshStale(player: Player, flow: Flow) {
        if (!player.isOnline) return retire(flow)
        player.sendMessage(config.text("shop.result.stale"))
        retire(flow)
        val id = flow.offers.first().exact?.enchantment?.id
        val opened = if (id == null) openRandomShop(player, flow.returnTo) else openPurchase(player, id, flow.returnTo)
        if (!opened) flow.returnTo()
    }

    private fun submitPurchase(player: Player, flow: Flow, selected: Offer) {
        if (!owns(flow, Stage.CONFIRMING) || flow.selected != selected || !player.isOnline) return
        if (flow.paymentOperationId != null) return showConfirmation(player, flow, "shop.processing-body")
        if (!isCurrentOffer(player, flow, selected)) return refreshStale(player, flow)
        if (!payments.isReady) return showConfirmation(player, flow, "shop.result.failed")

        val exact = selected.exact
        val (book, chances) = runCatching {
            if (exact == null) {
                // Same closed book as AE's PaymentHandler. Never pre-roll or disclose its contents.
                val closed = AEAPI.getRightClickBook(selected.group)
                check(closed.amount == 1 && !closed.type.isAir)
                check(AEAPI.getEnchantGroupFromRightClickableBook(closed).equals(selected.group, ignoreCase = true))
                closed to null
            } else {
                val fresh = createBook(exact.enchantment.id, exact.level, player)
                check(fresh.amount == 1 && isAdvancedEnchantmentsBook(fresh) && isAdvancedBookRiskSafe(fresh))
                fresh to advancedBookChances(fresh)
            }
        }.getOrElse { return showConfirmation(player, flow, "shop.result.failed") }

        val inventory = player.inventory
        val stack = if (exact != null || book.maxStackSize <= 1) null else (0..35).firstOrNull { index ->
            val current = inventory.getItem(index) ?: return@firstOrNull false
            current.amount in 1 until minOf(inventory.maxStackSize, book.maxStackSize) && current.isSimilar(book)
        }
        val slot = stack ?: (0..35).firstOrNull { isEmpty(inventory.getItem(it)) }
            ?: return showConfirmation(player, flow, "shop.result.no-space")
        val original = stack?.let { inventory.getItem(it)?.clone() }
        val replacement = book.clone().apply { amount = (original?.amount ?: 0) + 1 }
        val replacementBytes = replacement.serializeAsBytes()
        // Bukkit rejects serialized AIR, so use the established versioned marker for empty slots.
        val before = original?.serializeAsBytes() ?: EMPTY_SLOT_SNAPSHOT.copyOf()
        fun slotUnchanged(): Boolean {
            val current = inventory.getItem(slot)
            return if (original == null) isEmpty(current) else current == original
        }
        val operationId = UUID.randomUUID()
        flow.stage = Stage.PAYMENT
        flow.paymentOperationId = operationId
        showProcessing(player, flow, operationId)
        payments.submit(
            ItemPaymentRequest(
                operationId = operationId, playerId = flow.playerId, slot = slot,
                originalItemBytes = before, replacementItemBytes = replacementBytes,
                priceMinor = selected.priceMinor,
            ),
            validate = {
                ownsPayment(flow, operationId) && isCurrentOffer(player, flow, selected) && slotUnchanged()
            },
            apply = {
                check(slotUnchanged()) { "Advanced book slot changed during payment" }
                inventory.setItem(slot, replacement.clone())
                check(inventory.getItem(slot)?.serializeAsBytes()?.contentEquals(replacementBytes) == true) {
                    "Advanced book payment succeeded but the reserved slot did not retain its exact item"
                }
            },
            completion = { outcome -> completePayment(player, flow, selected, chances, operationId, outcome) },
        )
    }

    private fun showProcessing(player: Player, flow: Flow, operationId: UUID) {
        openDialog(
            player,
            PaperDialogScreen(
                // Replace the spent confirmation in place. Back must never replay its debit button.
                id = CONFIRM_SCREEN,
                title = config.text("shop.processing-title"),
                body = listOf(panel(config.text("shop.processing-body"))),
                buttons = emptyList(),
                columns = 1,
            ).withBoardHeading(),
            { if (ownsPayment(flow, operationId)) showProcessing(player, flow, operationId) },
            {
                // Back invalidates pre-debit work and pending result presentation, even after apply.
                if (ownsPayment(flow, operationId) || owns(flow, Stage.RESULT)) resumeSelection(flow)
            },
        )
    }

    private fun completePayment(
        player: Player,
        flow: Flow,
        selected: Offer,
        chances: BookApplicationChances?,
        operationId: UUID,
        outcome: ItemPaymentOutcome,
    ) {
        if (flow.paymentOperationId != operationId) return
        if (flow.stage != Stage.PAYMENT) {
            // The player left processing while the journal was settling. Never reopen over Back.
            flow.paymentOperationId = null
            if (outcome == ItemPaymentOutcome.OUTCOME_UNKNOWN && player.isOnline) {
                player.sendMessage(config.text("shop.result.unknown"))
            }
            return
        }
        if (!ownsPayment(flow, operationId)) return
        val key = when (outcome) {
            ItemPaymentOutcome.SUCCESS -> if (selected.exact == null) "shop.random.success" else "shop.result.success"
            ItemPaymentOutcome.INSUFFICIENT_FUNDS -> "shop.result.insufficient"
            ItemPaymentOutcome.CANCELLED -> "shop.result.stale"
            ItemPaymentOutcome.BUSY_OR_DUPLICATE, ItemPaymentOutcome.UNAVAILABLE, ItemPaymentOutcome.FAILED_UNCHARGED -> "shop.result.failed"
            ItemPaymentOutcome.OUTCOME_UNKNOWN -> "shop.result.unknown"
        }
        flow.stage = Stage.RESULT
        flow.paymentOperationId = null
        val result = ResultView(key, selected, chances.takeIf { outcome == ItemPaymentOutcome.SUCCESS })
        // Outside the click callback this replaces the processing visit, retaining the actual parent.
        taskScope.runLater(1) { openResult(player, flow, result) }
    }

    private fun openResult(player: Player, flow: Flow, result: ResultView) {
        if (!owns(flow, Stage.RESULT) || !player.isOnline) return
        val offer = result.offer
        val exact = offer.exact
        val tags = buildList {
            add(Placeholder.unparsed("price", bookPrice(offer.priceMinor)))
            add(Placeholder.component("group", groupLabel(offer)))
            if (exact != null) {
                add(Placeholder.unparsed("name", exact.enchantment.catalogName))
                add(Placeholder.unparsed("level", exact.level.toString()))
            }
            result.chances?.let {
                add(Placeholder.unparsed("success", it.success.toString()))
                add(Placeholder.unparsed("failure", it.destroyOnFailure.toString()))
            }
        }
        val screen = PaperDialogScreen(
            id = RESULT_SCREEN, title = config.text("shop.result-title"),
            body = listOf(panel(config.text(result.key, *tags.toTypedArray()))),
            buttons = listOf(action("return_from_result",
                config.text(if (exact == null) "shop.random.return" else "shop.return.label"), BOOK_ICON, 200) {
                if (owns(flow, Stage.RESULT)) {
                    if (exact != null || !openRandomShop(player, flow.returnTo)) returnToCaller(player, flow)
                }
            }),
            columns = 1,
        ).withBoardHeading()
        openDialog(player, screen, { openResult(player, flow, result) }, {
            if (owns(flow, Stage.RESULT)) resumeSelection(flow)
        })
    }

    private fun resumeSelection(flow: Flow) {
        flow.stage = Stage.SELECTING
        flow.selected = null
    }

    private fun isCurrentOffer(player: Player, flow: Flow, offer: Offer): Boolean {
        if (!active || flows[flow.playerId] !== flow || !player.isOnline || !atShop(player) ||
            !Bukkit.getPluginManager().isPluginEnabled("AdvancedEnchantments") || offer !in flow.offers
        ) return false
        val exact = offer.exact ?: return offer in randomOffers(player, offer.group)
        val enchantment = exact.enchantment
        return runCatching {
            enchantment.availableFromEnchanter && isAvailableFromEnchanter(enchantment.id) &&
                AEAPI.getGroup(enchantment.id).equals(offer.group, ignoreCase = true) &&
                exact.level in configuredLevels(enchantment.id) &&
                config.shopPriceMinor(offer.group, exact.level) == offer.priceMinor
        }.getOrDefault(false)
    }

    private fun owns(flow: Flow, stage: Stage): Boolean =
        active && flows[flow.playerId] === flow && flow.stage == stage

    private fun ownsPayment(flow: Flow, operationId: UUID): Boolean =
        owns(flow, Stage.PAYMENT) && flow.paymentOperationId == operationId

    private fun atShop(player: Player): Boolean =
        serverName() == config.shopServerName && player.world.name == config.shopWorldName

    private fun returnToCaller(player: Player, flow: Flow, messageKey: String? = null) {
        messageKey?.let { player.sendMessage(config.text(it)) }
        retire(flow)
        flow.returnTo()
    }

    private fun retire(flow: Flow) {
        if (flow.stage == Stage.RETIRED) return
        flow.stage = Stage.RETIRED
        flow.paymentOperationId = null
        flows.remove(flow.playerId, flow)
    }

    private fun panel(content: Component): PaperDialogBody =
        if (ArcMenus.dialogDecoration == null) PaperDialogBody(content, WIDTH)
        else DialogTables.filledBody(listOf(listOf(content)), null, WIDTH, listOf(1), DialogTables.PanelSkin.ORNATE)

    private fun groupLabel(offer: Offer) = config.text("shop.groups.${offer.group}")

    private fun back(id: String, click: () -> Unit) =
        PaperDialogButton(PaperDialogActionId.of(id), config.text("shop.back.label"), width = 200) { click() }

    private fun action(
        id: String, label: Component, icon: Int, width: Int, hint: Component = Component.empty(),
        frame: DialogDecoration.ButtonFrame? = null, click: () -> Unit,
    ): PaperDialogButton {
        val face = ArcMenus.dialogDecoration?.iconButtonLabel(label, width, icon, frame) ?: label
        return PaperDialogButton(PaperDialogActionId.of(id), face, hint, width) { click() }
    }

    private fun offerButton(
        id: String, title: Component, offer: Offer, hint: Component, click: () -> Unit,
    ): PaperDialogButton {
        val theme = ArcMenus.dialogDecoration
        val price = config.text("shop.price", Placeholder.unparsed("price", bookPrice(offer.priceMinor)))
        if (offer.exact != null) return gridLink(theme, id, title, ENCHANT_ICON, price, hint) { click() }

        // Match the catalogue link and village filler below. Align every coin before its chevron.
        val left = DialogTextLayout.naturalWidth(title)
        val right = DialogTextLayout.naturalWidth(price)
        val end = GROUP_WIDTH - 10
        val arrow = Component.text("›", NamedTextColor.WHITE).decoration(TextDecoration.ITALIC, false)
        val plain = title.appendSpace().append(price).appendSpace().append(arrow)
        val face = if (theme == null || left == null || right == null ||
            DialogDecoration.BUTTON_TEXT_X + left + 3 > end - right) plain else theme.buttonLabel(GROUP_WIDTH) {
            buttonIcon(ENCHANT_ICON)
            at(DialogDecoration.BUTTON_TEXT_X, title, left)
            at(end - right, price, right)
            at(end + 2, arrow, 4)
        }
        return PaperDialogButton(PaperDialogActionId.of(id), face, hint, GROUP_WIDTH) { click() }
    }

    companion object {
        internal val PUBLIC_GROUPS = setOf("SIMPLE", "UNIQUE", "ELITE", "ULTIMATE", "LEGENDARY", "FABLED")

        private const val WIDTH = 300
        private const val LEVELS_PER_PAGE = 10
        private const val GROUP_WIDTH = DialogVillageFiller.COMPACT
        private const val ENCHANT_ICON = 0x10A01A
        private const val BOOK_ICON = 0x10A01C
        private const val PREVIOUS_ICON = 0xF9063
        private const val NEXT_ICON = 0xF9064
        private const val ACCEPT_ICON = 0xF9060
        private val ACCEPT_FRAME = DialogDecoration.ButtonFrame(
            DialogDecoration.Glyph(0xF9000, 16), DialogDecoration.Glyph(0xF9001, 17), DialogDecoration.Glyph(0xF9003, 15),
        )
        private const val RANDOM_SCREEN = "enchanting.book.shop.random"
        private const val SELECT_SCREEN = "enchanting.book.shop.select"
        private const val CONFIRM_SCREEN = "enchanting.book.shop.confirm"
        private const val RESULT_SCREEN = "enchanting.book.shop.result"
        private val EMPTY_SLOT_SNAPSHOT = "arc:empty-inventory-slot:v1".toByteArray(Charsets.UTF_8)

        private fun productionPayments(): ItemPayments = ItemPayments(
            journalFactory = {
                FileItemPaymentJournal(
                    ARC.instance.dataPath,
                    Path.of("data", "enchanting", "purchases"),
                )
            },
        )

        private fun isEmpty(item: ItemStack?): Boolean = item == null || item.type.isAir
    }
}
