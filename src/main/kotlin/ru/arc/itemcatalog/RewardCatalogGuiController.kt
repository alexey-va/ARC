package ru.arc.itemcatalog

import dev.lone.itemsadder.api.CustomStack
import net.kyori.adventure.text.Component
import net.kyori.adventure.text.TextReplacementConfig
import net.kyori.adventure.text.format.TextColor
import net.kyori.adventure.text.format.TextDecoration
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer
import org.bukkit.Bukkit
import org.bukkit.Material
import org.bukkit.NamespacedKey
import org.bukkit.entity.Player
import org.bukkit.inventory.ItemStack
import org.bukkit.inventory.meta.BundleMeta
import org.bukkit.persistence.PersistentDataType
import ru.arc.backpacks.BackpacksModule
import ru.arc.core.BudgetedTaskQueue
import ru.arc.gui.ArcMenuSchema
import ru.arc.gui.ArcMenus
import ru.arc.hooks.HookRegistry
import ru.arc.hooks.ManagedCrates
import ru.arc.ops.ItemPresets
import ru.arc.onetime.OneTimeUseFingerprint
import ru.arc.paper.api.ArcItemMaterializationReference
import ru.arc.paper.api.ArcItemMaterializationRequest
import ru.arc.paper.api.ArcItemMaterializerCapabilitySnapshot
import ru.arc.paper.menu.PaperMenuEntry
import ru.arc.paper.menu.PaperMenuItemRenderContext
import ru.arc.treasure.core.Treasure
import ru.arc.treasure.core.AeNativeItems
import ru.arc.treasure.core.Treasures
import ru.arc.treasure.pouch.Pouches
import ru.arc.util.ItemStackFactory
import ru.arc.util.TextUtil
import ru.arc.util.withCustomModelData
import java.util.concurrent.CompletableFuture
import java.util.concurrent.atomic.AtomicBoolean

/** GUI and final-click guard for the operator-selected reward catalogue. */
class RewardCatalogGuiController internal constructor(
    private val settings: RewardCatalogSettings,
    private val givePermission: String,
    private val sealStack: (String, CatalogIconStyle?) -> ItemStack? = { _, _ -> null },
    private val physicalPreview: (RewardCatalogEntry) -> ItemStack? = { null },
    private val physicalCreate: (RewardCatalogEntry) -> ItemStack? = { null },
    private val physicalSource: (RewardCatalogEntry) -> Boolean = { false },
    private val physicalMaterialization: (RewardCatalogEntry) -> PhysicalRewardMaterialization? = { null },
    private val physicalCreateKey: (String) -> ItemStack? = { null },
    private val physicalCanMaterialize: (RewardCatalogEntry) -> Boolean = { true },
) {
    private val active = AtomicBoolean(true)

    fun shutdown() {
        active.set(false)
    }

    fun isAvailable(): Boolean = active.get() && settings.enabled && settings.visibleEntryCount > 0

    internal fun acquisitionSettings(): RewardCatalogSettings? = settings.takeIf { active.get() && it.enabled }

    /**
     * Returns the current catalogue capability. The configuration fingerprint
     * is a snapshot marker; voucher references additionally bind the provider
     * definition that must still match when a fresh bearer is minted.
     */
    fun materializerCapability(): ArcItemMaterializerCapabilitySnapshot =
        ArcItemMaterializerCapabilitySnapshot(
            available = isAvailable(),
            catalogFingerprint = if (isAvailable()) catalogFingerprint() else null,
        )

    /**
     * Freezes one exact one-roll case outcome without touching a player.
     * Random native item outcomes are stored as detached templates. Voucher
     * sources are archived by CatalogPhysicalRewards; the returned reference
     * carries the content address so every delivery receives a fresh UUID.
     */
    fun prepareCaseReward(categoryId: String, entryId: String): ArcItemMaterializationReference? {
        if (!active.get() || !settings.enabled) return null
        val request = runCatching { ArcItemMaterializationRequest(categoryId, entryId) }.getOrNull() ?: return null
        val (_, entry) = settings.caseEntry(categoryId, entryId) ?: return null
        if (!providersEnabled(entry)) return null
        if (physicalSource(entry)) {
            val physical = physicalMaterialization(entry) ?: return null
            return ArcItemMaterializationReference.FreshVoucher(request, physical.providerFingerprint, physical.sourceKey)
        }
        val resolved = resolve(entry, grant = true) ?: return null
        val templates = resolved.values.map(ItemStack::clone)
        if (templates.any(::containsOneTimeIdentity)) return null
        return ArcItemMaterializationReference.FrozenItems(request, frozenFingerprint(request, templates), templates)
    }

    /**
     * Materializes a previously prepared reference. Frozen stacks are cloned;
     * archived voucher references resolve their content address before minting
     * a new physical identity. Legacy live references still require the source
     * fingerprint to match. A reload never remaps a reference to another entry.
     */
    fun materializeCaseReward(reference: ArcItemMaterializationReference): List<ItemStack>? {
        return when (reference) {
        is ArcItemMaterializationReference.FrozenItems -> {
            val templates = reference.templates.map(ItemStack::clone)
            if (frozenFingerprint(reference.request, templates) != reference.providerFingerprint || templates.any(::containsOneTimeIdentity)) null else templates
        }
        is ArcItemMaterializationReference.FreshVoucher -> {
            if (reference.sourceKey.startsWith("frozen:") || reference.sourceKey.startsWith("set_frozen_")) {
                if (!active.get()) return null
                val fingerprint = reference.sourceKey.removePrefix("frozen:").removePrefix("set_frozen_")
                if (fingerprint != reference.providerFingerprint) return null
                physicalCreateKey(reference.sourceKey)?.let { listOf(it.clone()) }
            } else {
                if (!active.get() || !settings.enabled) return null
                val (_, entry) = settings.caseEntry(reference.request.categoryId, reference.request.entryId) ?: return null
                if (!providersEnabled(entry) || !physicalSource(entry)) return null
                val current = physicalMaterialization(entry) ?: return null
                if (current.sourceKey != reference.sourceKey || current.providerFingerprint != reference.providerFingerprint) return null
                physicalCreate(entry)?.let { listOf(it.clone()) }
            }
        }
        }
    }

    /**
     * Materializes one exact case outcome selected by the crate engine.
     *
     * Redeemable vouchers are minted only here, after every current provider check. A full
     * inventory falls back to player-owned ground items so a consumed crate key cannot lose
     * the selected reward.
     */
    fun issueCaseReward(player: Player, categoryId: String, entryId: String): CaseRewardIssueResult {
        if (!active.get() || !settings.enabled) return CaseRewardIssueResult.UNAVAILABLE
        val (_, entry) = settings.caseEntry(categoryId, entryId) ?: return CaseRewardIssueResult.UNKNOWN_ENTRY
        if (!providersEnabled(entry)) return CaseRewardIssueResult.PROVIDER_UNAVAILABLE
        if (entry.source is RewardCatalogSource.Seal) {
            val seal = physicalCreate(entry) ?: return CaseRewardIssueResult.PROVIDER_UNAVAILABLE
            if (addStacks(player, listOf(seal))) {
                sendConfigured(player, settings.messages.given)
                return CaseRewardIssueResult.INVENTORY
            }
            dropOwned(player, listOf(seal))
            player.sendMessage(TextUtil.mm("<#ffd166>Инвентарь заполнен — награда лежит у ваших ног и доступна только вам.", true))
            return CaseRewardIssueResult.OWNED_DROP
        }
        val resolved = resolve(entry, grant = true) ?: return CaseRewardIssueResult.PROVIDER_UNAVAILABLE
        if (addStacks(player, resolved.values)) {
            sendConfigured(player, settings.messages.given)
            return CaseRewardIssueResult.INVENTORY
        }
        dropOwned(player, resolved.values)
        player.sendMessage(TextUtil.mm("<#ffd166>Инвентарь заполнен — награда лежит у ваших ног и доступна только вам.", true))
        return CaseRewardIssueResult.OWNED_DROP
    }

    // Coverage depends only on this controller's configuration, never on live providers.
    private val uncoveredRewards by lazy(LazyThreadSafetyMode.NONE) { settings.uncoveredRewards() }
    private var pendingHealth: CompletableFuture<Map<String, Any?>>? = null

    /** Main-thread admission. Only concurrent readers share a scan, never a later request or a grant. */
    internal fun healthSnapshot(work: BudgetedTaskQueue): CompletableFuture<Map<String, Any?>> {
        pendingHealth?.let { return it }
        val scan = HealthScan()
        val result = work.submit(active::get, scan::step).thenApply { scan.snapshot() }
        pendingHealth = result
        result.whenComplete { _, _ -> pendingHealth = null }
        return result
    }

    /** Synchronous compatibility path for callers already on the server thread. */
    fun healthSnapshot(): Map<String, Any?> {
        val scan = HealthScan()
        while (!scan.step()) { /* drain the same report */ }
        return scan.snapshot()
    }

    private inner class HealthScan {
        private val categories = ArrayList<Map<String, Any?>>(settings.categories.size)
        private val steps = iterator {
            val available = HashMap<RewardCatalogEntry, Boolean>()
            val plugins = HashMap<String, Boolean>()
            for (category in settings.categories) {
                val planned = mutableListOf<String>()
                val unavailable = mutableListOf<String>()
                val interactive = mutableListOf<Map<String, Any?>>()
                val interactiveEntries = mutableListOf<RewardCatalogEntry>()
                var totalWeight = 0L
                for (entry in category.entries) {
                    totalWeight += entry.weight?.toLong() ?: 0L
                    if (entry.source is RewardCatalogSource.Choice || entry.source is RewardCatalogSource.PersonalMap) {
                        interactiveEntries.add(entry)
                    }
                    if (entry.source is RewardCatalogSource.Planned) {
                        planned.add(entry.id)
                    } else {
                        // The case weight affects the report totals, but never the preview.
                        val key = if (entry.weight == null) entry else entry.copy(weight = null)
                        val ready = available.getOrPut(key) {
                            providersEnabled(entry) { plugins.getOrPut(it) { pluginEnabled(it) } } &&
                                resolve(entry) != null &&
                                (entry.source !is RewardCatalogSource.PersonalMap || physicalCanMaterialize(entry))
                        }
                        if (!ready) unavailable.add(entry.id)
                    }
                    yield(Unit)
                }
                for (entry in interactiveEntries) {
                    val kind = if (entry.source is RewardCatalogSource.Choice) "choice" else "personal-map"
                    val prepared = physicalMaterialization(entry)
                    interactive.add(mapOf(
                        "id" to entry.id,
                        "type" to kind,
                        "options" to (entry.source as? RewardCatalogSource.Choice)?.options?.size,
                        "sourceKey" to prepared?.sourceKey,
                        "fingerprint" to prepared?.providerFingerprint,
                    ))
                    yield(Unit)
                }
                categories.add(mapOf(
                    "id" to category.id,
                    "parent" to category.parentId,
                    "entries" to category.entries.size,
                    "rolls" to category.rolls,
                    "totalWeight" to totalWeight,
                    "planned" to planned,
                    "unavailable" to unavailable,
                    "interactive" to interactive,
                ))
            }
        }

        fun step(): Boolean {
            if (!steps.hasNext()) return true
            steps.next()
            return false
        }

        fun snapshot(): Map<String, Any?> = mapOf(
            "enabled" to isAvailable(),
            "entries" to settings.entryCount,
            "uncoveredRewards" to uncoveredRewards.toList(),
            "categories" to categories,
        )
    }

    fun openRoot(player: Player, back: () -> Unit = player::closeInventory) {
        if (!active.get()) {
            player.closeInventory()
            return
        }
        if (!isAvailable()) {
            sendConfigured(player, settings.messages.unavailable)
            return
        }
        pagedMenu(
            player = player,
            title = titleStrip(settings.title),
            entries = settings.children(null),
            requestedPage = 0,
            back = back,
            reopen = { nextPage -> openRootPage(player, nextPage, back) },
            render = { category, _ -> categoryItem(player, category, back) },
        )
    }

    private fun openRootPage(player: Player, page: Int, back: () -> Unit) {
        if (!active.get()) {
            player.closeInventory()
            return
        }
        if (!isAvailable()) return back()
        pagedMenu(
            player = player,
            title = titleStrip(settings.title),
            entries = settings.children(null),
            requestedPage = page,
            back = back,
            reopen = { nextPage -> openRootPage(player, nextPage, back) },
            render = { category, _ -> categoryItem(player, category, back) },
        )
    }

    /** Item shown as the root tab in the existing `/arc items` catalogue. */
    fun rootEntry(player: Player, open: () -> Unit): PaperMenuEntry {
        val stack =
            rewardPresentation(
                base = styledStack(settings.rootIcon),
                name = authoredComponent("<gold><bold>Награды лутбоксов", NAME_DEFAULT),
                details =
                    buildList {
                        add(body("Предметы и сюрпризы из лутбоксов."))
                        add(Component.empty())
                        add(metadata("Разделов", settings.children(null).size.toString()))
                        add(metadata("Наград", settings.visibleEntryCount.toString()))
                    },
                action = "[▶] ЛКМ — открыть награды",
            )
        return ArcMenus.entry(stack) { open() }
    }

    private fun categoryItem(
        player: Player,
        category: RewardCatalogCategory,
        back: () -> Unit,
    ): PaperMenuEntry {
        val base = styledStack(category.icon)
        val children = settings.children(category.id)
        val details = buildList {
            addAll(category.description.map(::body))
            add(Component.empty())
            if (children.isNotEmpty()) add(metadata("Разделов", children.size.toString()))
            else add(metadata("Наград", category.visibleEntries.size.toString()))
            category.rolls?.let { add(metadata("За открытие", "$it награда")) }
        }
        return ArcMenus.entry(
            rewardPresentation(
                base = base,
                name = authoredComponent(category.name, NAME_DEFAULT),
                details = details,
                action =
                    when {
                        category.rolls != null -> "[▶] ЛКМ — посмотреть состав"
                        category.id.startsWith("set_") -> "[▶] ЛКМ — открыть пак"
                        else -> "[▶] ЛКМ — открыть раздел"
                    },
            ),
        ) {
            openCategory(player, category.id, 0, back)
        }
    }

    private fun openCategory(player: Player, categoryId: String, page: Int, rootBack: () -> Unit) {
        if (!active.get()) {
            player.closeInventory()
            return
        }
        val category = settings.categories.firstOrNull { it.id == categoryId } ?: return rootBack()
        val back = {
            category.parentId?.let { openCategory(player, it, 0, rootBack) } ?: openRoot(player, rootBack)
        }
        val children = settings.children(category.id)
        if (children.isNotEmpty()) {
            pagedMenu(
                player = player,
                title = titleStrip(category.name),
                entries = children,
                requestedPage = page,
                back = back,
                reopen = { nextPage -> openCategory(player, categoryId, nextPage, rootBack) },
                render = { child, _ -> categoryItem(player, child, rootBack) },
            )
            return
        }
        pagedMenu(
            player = player,
            title = titleStrip(category.name),
            entries = category.visibleEntries,
            requestedPage = page,
            back = back,
            reopen = { nextPage -> openCategory(player, categoryId, nextPage, rootBack) },
            render = { entry, _ -> rewardItem(player, entry, category.chance(entry)) },
        )
    }

    private fun rewardItem(player: Player, entry: RewardCatalogEntry, chance: String? = null): PaperMenuEntry {
        val providerReady = providersEnabled(entry)
        val resolved = if (providerReady) resolve(entry) else null
        val preview = previewStack(entry, resolved)
        val capacityReady = resolved?.let { hasCapacity(player, it) } == true
        val canGive =
            entry.source !is RewardCatalogSource.NativeCrateKey &&
                active.get() && player.hasPermission(givePermission) && providerReady && resolved != null && capacityReady
        val action =
            when {
                entry.source is RewardCatalogSource.Planned -> "Награда будущих кейсов"
                !providerReady -> "Сейчас недоступно"
                entry.source is RewardCatalogSource.NativeCrateKey -> "Ключ выдаётся при открытии кейса"
                canGive -> "[▶] ЛКМ — получить"
                !player.hasPermission(givePermission) -> "Получение недоступно"
                resolved == null -> "Сейчас недоступно"
                !capacityReady -> "Нет места в инвентаре"
                else -> "Сейчас недоступно"
            }
        val original = buildList {
            addAll(tooltipLines(entry, resolved, preview))
            if (chance != null) {
                if (isNotEmpty()) add(Component.empty())
                add(metadata("Шанс выпадения", chance))
            }
        }
        val stack = rewardPresentation(preview, displayName(entry, resolved, preview), original, action)
        return if (canGive) {
            ArcMenus.entry(stack) { handleClick(player, entry) }
        } else {
            // A player without the final grant permission gets a genuinely inert entry.
            ArcMenus.entry(stack, enabled = false)
        }
    }

    private fun handleClick(player: Player, entry: RewardCatalogEntry) {
        val resolved = RewardCatalogClickGuard.resolveForGrant(
            active = active.get(),
            hasPermission = { player.hasPermission(givePermission) },
            providersEnabled = { providersEnabled(entry) },
            resolve = { resolve(entry, grant = true) },
        )
        if (resolved == null) {
            if (!active.get()) player.closeInventory()
            sendConfigured(player, settings.messages.unavailable)
            return
        }
        if (addStacks(player, resolved.values)) {
            sendConfigured(player, settings.messages.given)
        } else {
            sendConfigured(player, settings.messages.inventoryFull)
        }
    }

    /** Rendering never mints a redeemable identity; only the guarded final click does. */
    private fun resolve(entry: RewardCatalogEntry, grant: Boolean = false): ResolvedReward? = runCatching {
        val values = when (val source = entry.source) {
            is RewardCatalogSource.Treasure -> {
                val treasure = Treasures.getPool(source.pool)?.findById(source.id) ?: return@runCatching null
                when (treasure) {
                    is Treasure.Item -> RewardItemEnhancer.enrich(treasure.stack, entry.enchantments)
                        ?.let { capacityStacks(it, if (grant) treasure.amount else treasure.max) }
                    is Treasure.Slimefun -> HookRegistry.sfHook?.getSlimefunItemStack(treasure.itemId)
                        ?.let { capacityStacks(it, if (grant) treasure.rolledAmount else treasure.max) }
                    is Treasure.Enchant -> if (grant) List(treasure.amount) { treasure.randomBook() }
                        else List(treasure.max) { ItemStack(Material.ENCHANTED_BOOK) }
                    is Treasure.Potion -> if (grant) List(treasure.amount) { Treasure.Potion.randomPotion() }
                        else List(treasure.max) { ItemStack(Material.POTION) }
                    is Treasure.Ae -> if (AeNativeItems.supports(treasure)) AeNativeItems.create(treasure, preview = !grant)
                        else physical(entry, grant)?.let(::listOf)
                    is Treasure.Preset -> ItemPresets.resolveStacks(treasure.preset, treasure.amount).getOrNull()
                    else -> physical(entry, grant)?.let(::listOf)
                }
            }
            is RewardCatalogSource.Preset -> ItemPresets.resolveStacks(source.id, 1).getOrNull()
            is RewardCatalogSource.DrawerBackpack -> drawerBackpack(source.contents, grant)?.let(::listOf)
            is RewardCatalogSource.Kit -> CatalogKits.resolve(source, grant)
            is RewardCatalogSource.Pouch -> Pouches.createStack(source.id).getOrNull()?.let(::listOf)
            is RewardCatalogSource.Seal -> sealStack(source.categoryId, entry.icon)?.let(::listOf)
            is RewardCatalogSource.ItemsAdder -> CustomStack.getInstance(source.id)?.itemStack
                ?.let { RewardItemEnhancer.enrich(it, entry.enchantments) }?.let { listOf(RewardItemPresentation.apply(it, entry)) }
            is RewardCatalogSource.Mount,
            is RewardCatalogSource.FurniturePackage,
            is RewardCatalogSource.DungeonCase,
            is RewardCatalogSource.TravelAnchors,
            is RewardCatalogSource.ParticlePreset,
            is RewardCatalogSource.VeinMinerAccess,
            is RewardCatalogSource.Choice,
            is RewardCatalogSource.PersonalMap,
            -> physical(entry, grant)?.let(::listOf)
            is RewardCatalogSource.Planned -> null
            is RewardCatalogSource.NativeCrateKey -> if (grant) null
                else listOf(styledStack(entry.icon ?: CatalogIconStyle(Material.TRIPWIRE_HOOK.name)))
        }
        values?.takeIf { it.isNotEmpty() && it.size <= MAX_STACKS }
            ?.map { RewardItemPresentation.tooltip(it, entry) }?.let(::ResolvedReward)
    }.getOrNull()

    /** Read one fixed template, never roll the pool or change an already prepared delivery. */
    private fun drawerBackpack(source: RewardCatalogSource.Treasure, grant: Boolean): ItemStack? {
        val items = BackpacksModule.activeItems ?: return null
        val template = Treasures.getPool(source.pool)?.findById(source.id) as? Treasure.Item ?: return null
        val bundle = template.stack
        if (template.min != 1 || template.max != 1 || bundle.amount != 1 || bundle.type != Material.BROWN_BUNDLE ||
            containsOneTimeIdentity(bundle)) return null
        val contents = (bundle.itemMeta as? BundleMeta)?.items ?: return null
        if (contents.size != DRAWER_KIT.size) return null
        val remaining = DRAWER_KIT.toMutableMap()
        for (stack in contents) {
            val id = stack.persistentDataContainer.get(DRAWER_ITEM, PersistentDataType.STRING) ?: return null
            if (stack.amount != 1 || remaining.remove(id) != stack.type || containsOneTimeIdentity(stack)) return null
        }
        return items.starter(contents, preview = !grant)
    }

    private fun physical(entry: RewardCatalogEntry, grant: Boolean): ItemStack? =
        if (grant) physicalCreate(entry) else physicalPreview(entry)

    /** Never bury an existing ARC bearer identity inside a frozen item template. */
    private fun containsOneTimeIdentity(stack: ItemStack): Boolean =
        PhysicalRewardVoucher.identity(stack) != null || CollectionSealIdentity.categoryId(stack) != null

    private fun frozenFingerprint(request: ArcItemMaterializationRequest, stacks: List<ItemStack>): String =
        OneTimeUseFingerprint.sha256(
            buildString {
                append("arc-item-materialization-v1\n")
                append(request.categoryId).append('\n').append(request.entryId).append('\n')
                stacks.forEach { stack ->
                    append(OneTimeUseFingerprint.sha256(stack.serializeAsBytes()).sha256).append('\n')
                }
            }.toByteArray(),
        ).sha256

    private fun catalogFingerprint(): String =
        OneTimeUseFingerprint.sha256(
            buildString {
                append("arc-reward-catalog-v1\n")
                settings.categories.sortedBy { it.id }.forEach { category ->
                    append(category.id).append('|').append(category.rolls).append('\n')
                    category.entries.sortedBy { it.id }.forEach { entry ->
                        append(entry.id).append('|').append(entry.source).append('|').append(entry.tooltipStyle).append('|')
                        entry.enchantments.toSortedMap().forEach { (id, level) -> append(id).append('=').append(level).append(',') }
                        append('\n')
                    }
                }
            }.toByteArray(),
        ).sha256

    private fun previewStack(entry: RewardCatalogEntry, resolved: ResolvedReward?): ItemStack =
        RewardItemPresentation.tooltip(
            resolved?.values?.firstOrNull() ?: styledStack(entry.icon ?: CatalogIconStyle(Material.PAPER.name)), entry,
        )

    private fun displayName(entry: RewardCatalogEntry, resolved: ResolvedReward?, preview: ItemStack): Component =
        entry.name?.let { authoredComponent(it, NAME_DEFAULT) }
            ?: nativeDisplayName(resolved, preview)

    private fun nativeDisplayName(resolved: ResolvedReward?, preview: ItemStack): Component =
        authoredComponent(preview.itemMeta?.displayName() ?: Component.translatable(preview.type.translationKey()), NAME_DEFAULT)

    private fun tooltipLines(
        entry: RewardCatalogEntry,
        resolved: ResolvedReward?,
        preview: ItemStack,
    ): List<Component> =
        buildList {
            // The first stack of a kit and the redeemable box have their own in-hand controls.
            // Their preview describes the whole reward once, before the catalogue adds its action.
            val authoredPreview = entry.description.isNotEmpty() &&
                (entry.source is RewardCatalogSource.Kit || entry.source is RewardCatalogSource.DungeonCase)
            val native = if (authoredPreview) emptyList() else preview.itemMeta?.lore().orEmpty()
            addAll(trimBlankEdges(native.take(MAX_INTRINSIC_LORE).map(::nonItalic).map(::contextualizeRewardCatalogNativeLore)))
            appendSection(entry.description.map(::descriptionComponent).filter { it !in native })
            appendSection(
                buildList {
                    entry.rarity?.let { add(metadata("Редкость", authoredComponent(it, RARITY_DEFAULT))) }
                    if (entry.source !is RewardCatalogSource.Kit && entry.source !is RewardCatalogSource.DungeonCase) {
                        rewardAmount(resolved)?.let { add(metadata("Количество", authoredComponent(it, VALUE_DEFAULT))) }
                    }
                },
            )
        }

    private fun MutableList<Component>.appendSection(lines: List<Component>) {
        val cleaned = trimBlankEdges(lines)
        if (cleaned.isEmpty()) return
        if (isNotEmpty() && !isBlank(last())) add(Component.empty())
        addAll(cleaned)
    }

    private fun trimBlankEdges(lines: List<Component>): List<Component> =
        lines.dropWhile(::isBlank).dropLastWhile(::isBlank)

    private fun isBlank(component: Component): Boolean =
        PlainTextComponentSerializer.plainText().serialize(component).isBlank()

    private fun rewardAmount(resolved: ResolvedReward?): String? = resolved?.values?.sumOf { it.amount }?.toString()

    private fun pluginEnabled(required: String): Boolean =
        Bukkit.getPluginManager().plugins.any { it.name.equals(required, ignoreCase = true) && it.isEnabled }

    private fun providersEnabled(entry: RewardCatalogEntry, enabled: (String) -> Boolean = ::pluginEnabled): Boolean {
        if (entry.source is RewardCatalogSource.NativeCrateKey && ManagedCrates.service() == null) return false
        if (!entry.requires.all(enabled)) return false
        return when (entry.source) {
            is RewardCatalogSource.ItemsAdder -> enabled("ItemsAdder")
            is RewardCatalogSource.Kit -> enabled(entry.source.provider)
            is RewardCatalogSource.DrawerBackpack -> enabled("ArcDrawers") && enabled("ItemsAdder")
            else -> true
        }
    }

    private fun hasCapacity(player: Player, resolved: ResolvedReward): Boolean = hasCapacity(player, resolved.values)

    private fun capacityStacks(template: ItemStack, quantity: Int): List<ItemStack> {
        var remaining = quantity.coerceAtLeast(1)
        val maxPerStack = template.maxStackSize.coerceAtLeast(1)
        return buildList {
            while (remaining > 0) {
                add(template.clone().also { it.amount = minOf(remaining, maxPerStack) })
                remaining -= maxPerStack
            }
        }
    }

    private fun addStacks(player: Player, values: List<ItemStack>): Boolean {
        if (!hasCapacity(player, values)) return false
        val before = player.inventory.storageContents.map { it?.clone() }.toTypedArray()
        return try {
            val leftovers = player.inventory.addItem(*values.map { it.clone() }.toTypedArray())
            if (leftovers.isEmpty()) true else {
                player.inventory.storageContents = before
                false
            }
        } catch (_: RuntimeException) {
            player.inventory.storageContents = before
            false
        }
    }

    private fun hasCapacity(player: Player, values: List<ItemStack>): Boolean {
        val simulation = Bukkit.createInventory(null, 36)
        simulation.contents = player.inventory.storageContents.map { it?.clone() }.toTypedArray()
        return values.all { simulation.addItem(it.clone()).isEmpty() }
    }

    private fun dropOwned(player: Player, values: List<ItemStack>) {
        values.forEach { stack ->
            player.world.dropItem(player.location, stack.clone()).apply {
                owner = player.uniqueId
                pickupDelay = 0
                isUnlimitedLifetime = true
            }
        }
    }

    private fun styledStack(style: CatalogIconStyle): ItemStack =
        ItemStackFactory.create(Material.valueOf(style.material), 1).also { stack ->
            if (style.customModelData != 0) stack.withCustomModelData(style.customModelData)
        }

    private fun rewardPresentation(
        base: ItemStack,
        name: Component,
        details: List<Component>,
        action: String,
    ): ItemStack =
        base.clone().also { target ->
            target.editMeta { meta ->
                meta.displayName(name)
                val content = trimBlankEdges(details)
                meta.lore(buildList {
                    add(Component.empty())
                    addAll(content)
                    if (content.isNotEmpty()) add(Component.empty())
                    add(actionComponent(action))
                })
                meta.isHideTooltip = false
            }
        }

    private fun actionComponent(action: String): Component =
        if (action.startsWith("[▶]")) Component.text(action, ACTION).decoration(TextDecoration.ITALIC, false)
        else Component.text(action, UNAVAILABLE).decoration(TextDecoration.ITALIC, false)

    private fun sendConfigured(player: Player, template: String) {
        player.sendMessage(TextUtil.mm(template, true))
    }

    private fun descriptionComponent(line: String): Component = authoredComponent(line, BODY)

    private fun <T> pagedMenu(
        player: Player,
        title: Component,
        entries: List<T>,
        requestedPage: Int,
        back: () -> Unit,
        reopen: (Int) -> Unit,
        render: (T, Int) -> PaperMenuEntry,
    ) {
        val model = catalogPage(entries, requestedPage, PAGE_SIZE)
        val page = model.page
        val controls = buildMap {
            put("back", ArcMenus.entry(ArcMenus.item(ArcMenuSchema.ITEM_CATALOG, "back")) { back() })
            put(
                "page",
                ArcMenus.entry(
                    ArcMenus.item(
                        ArcMenuSchema.ITEM_CATALOG,
                        "page",
                        PaperMenuItemRenderContext(
                            values = mapOf(
                                "page" to TextUtil.mm((page + 1).toString(), true),
                                "pages" to TextUtil.mm(model.pages.toString(), true),
                                "shown" to TextUtil.mm(model.entries.size.toString(), true),
                                "total" to TextUtil.mm(model.totalEntries.toString(), true),
                            ),
                        ),
                    ),
                    enabled = false,
                ),
            )
            if (page > 0) put("previous", ArcMenus.entry(ArcMenus.item(ArcMenuSchema.ITEM_CATALOG, "previous")) { reopen(page - 1) })
            if (page + 1 < model.pages) put("next", ArcMenus.entry(ArcMenus.item(ArcMenuSchema.ITEM_CATALOG, "next")) { reopen(page + 1) })
        }
        ArcMenus.open(
            player,
            ArcMenuSchema.ITEM_CATALOG,
            title,
            elements = controls,
            regions = mapOf(ArcMenuSchema.CATALOG_ITEMS to model.entries.map { render(it, page) }),
        )
    }

    private fun titleStrip(raw: String): Component {
        val plain = PlainTextComponentSerializer.plainText().serialize(TextUtil.mm(raw, true))
        return Component.text(plain, TITLE).decoration(TextDecoration.BOLD, true).decoration(TextDecoration.ITALIC, false)
    }

    private fun metadata(label: String, value: String): Component = metadata(label, authoredComponent(value, VALUE_DEFAULT))

    private fun metadata(label: String, value: Component): Component =
        Component.text("$label: ", LABEL).decoration(TextDecoration.ITALIC, false).append(nonItalic(value))

    private fun body(text: String): Component = authoredComponent(text, BODY)

    private fun authoredComponent(text: String, fallback: TextColor): Component =
        authoredComponent(TextUtil.mm(text, true), fallback)

    private fun authoredComponent(component: Component, fallback: TextColor): Component =
        (if (component.color() == null) component.color(fallback) else component)
            .decoration(TextDecoration.ITALIC, false)

    private fun nonItalic(component: Component): Component = component.decoration(TextDecoration.ITALIC, false)

    private data class ResolvedReward(val values: List<ItemStack>)

    companion object {
        private const val PAGE_SIZE = 45
        private const val MAX_INTRINSIC_LORE = 24
        private const val MAX_STACKS = 64
        private val DRAWER_ITEM = NamespacedKey("arcdrawers", "item")
        private val DRAWER_KIT = mapOf(
            "controller" to Material.BLAST_FURNACE, "drawer_1" to Material.BARREL,
            "drawer_2" to Material.BARREL, "drawer_4" to Material.BARREL,
        )
        private val TITLE = TextColor.color(0x20252B)
        private val NAME_DEFAULT = TextColor.color(0xF4BD6A)
        private val BODY = TextColor.color(0xF3EEE6)
        private val LABEL = TextColor.color(0xEAD5B5)
        private val VALUE_DEFAULT = TextColor.color(0xF8F0DC)
        private val RARITY_DEFAULT = TextColor.color(0xFFD166)
        private val ACTION = TextColor.color(0x5FE18B)
        private val UNAVAILABLE = TextColor.color(0xF2C66D)
    }
}

enum class CaseRewardIssueResult {
    INVENTORY,
    OWNED_DROP,
    UNKNOWN_ENTRY,
    PROVIDER_UNAVAILABLE,
    UNAVAILABLE,
}

/**
 * Makes a native right-click hint read as item information inside a reward preview.
 * The source item is never mutated: callers pass the preview lore from a cloned stack.
 */
internal fun contextualizeRewardCatalogNativeLore(line: Component): Component {
    val plain = PlainTextComponentSerializer.plainText().serialize(line)
    if (!plain.trimStart().startsWith("[▶]") || !plain.substringAfter("[▶]").trimStart().startsWith("ПКМ")) return line
    return replaceFirstLiteral(line, "▶", Component.empty())
        .let { replaceFirstLiteral(it, "[", Component.text("После получения:")) }
        .let { replaceFirstLiteral(it, "]", Component.empty()) }
}

private fun replaceFirstLiteral(component: Component, search: String, replacement: Component): Component =
    component.replaceText(
        TextReplacementConfig.builder()
            .matchLiteral(search)
            .once()
            .replacement(replacement)
            .build(),
    )
