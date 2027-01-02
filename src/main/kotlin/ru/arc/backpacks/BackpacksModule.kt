package ru.arc.backpacks

import dev.lone.itemsadder.api.Events.ItemsAdderLoadDataEvent
import io.papermc.paper.event.packet.PlayerChunkLoadEvent
import io.papermc.paper.event.player.PlayerArmSwingEvent
import io.papermc.paper.event.player.PrePlayerAttackEntityEvent
import net.kyori.adventure.text.Component
import net.kyori.adventure.text.format.NamedTextColor
import net.kyori.adventure.text.format.TextColor
import org.bukkit.Bukkit
import org.bukkit.GameMode
import org.bukkit.Location
import org.bukkit.Material
import org.bukkit.NamespacedKey
import org.bukkit.block.Block
import org.bukkit.block.BlockFace
import org.bukkit.block.Crafter
import org.bukkit.entity.Entity
import org.bukkit.entity.Player
import org.bukkit.event.Event
import org.bukkit.event.EventHandler
import org.bukkit.event.EventPriority
import org.bukkit.event.HandlerList
import org.bukkit.event.Listener
import org.bukkit.event.block.Action
import org.bukkit.event.block.CrafterCraftEvent
import org.bukkit.event.entity.PlayerDeathEvent
import org.bukkit.event.inventory.InventoryClickEvent
import org.bukkit.event.inventory.InventoryType
import org.bukkit.event.inventory.PrepareItemCraftEvent
import org.bukkit.event.player.PlayerChangedWorldEvent
import org.bukkit.event.player.PlayerDropItemEvent
import org.bukkit.event.player.PlayerGameModeChangeEvent
import org.bukkit.event.player.PlayerInteractEntityEvent
import org.bukkit.event.player.PlayerInteractEvent
import org.bukkit.event.player.PlayerJoinEvent
import org.bukkit.event.player.PlayerQuitEvent
import org.bukkit.event.player.PlayerRespawnEvent
import org.bukkit.event.player.PlayerTeleportEvent
import org.bukkit.event.player.PlayerToggleSneakEvent
import org.bukkit.event.world.ChunkUnloadEvent
import org.bukkit.inventory.EquipmentSlot
import org.bukkit.inventory.ItemStack
import org.bukkit.inventory.RecipeChoice
import org.bukkit.inventory.ShapedRecipe
import org.bukkit.plugin.Plugin
import ru.arc.ARC
import ru.arc.board.BoardManager
import ru.arc.config.ArcRedisConfig
import ru.arc.config.ConfigManager
import ru.arc.core.LifecycleTaskScope
import ru.arc.core.PluginModule
import ru.arc.graves.GravesModule
import ru.arc.gui.ArcMenus
import ru.arc.protection.ContainerProtection
import java.util.UUID
import java.util.concurrent.CancellationException
import java.util.concurrent.CompletableFuture
import java.util.concurrent.ConcurrentHashMap
import java.util.logging.Level

object BackpacksModule : PluginModule {
    override val name = "Backpacks"
    override val priority = 88
    private var runtime: BackpacksRuntime? = null
    private var drain = BackpackDrain()

    override fun init() {
        val plugin = ARC.instance
        if (ARC.serverName.equals("parkour", ignoreCase = true) || !plugin.server.pluginManager.isPluginEnabled("ItemsAdder")) return
        if (ArcRedisConfig.get().enabled && ARC.redisManager == null) {
            plugin.logger.warning("Backpacks unavailable: the configured ARC Redis connection is missing")
            return
        }
        check(runtime == null) { "Backpacks already started" }
        runtime = BackpacksRuntime(plugin)
    }

    override fun reload() {
        // Redis endpoint changes require a restart. Item model reload has its own ItemsAdder event.
        runtime?.reloadModels() ?: init()
    }

    override fun shutdown() {
        runtime?.let { drain = it.close() }
        runtime = null
    }

    fun drained(): CompletableFuture<Void> = drain.displays.copy()
    fun storageDrained(): CompletableFuture<Void> = drain.slots.copy()
    fun isAvailable(): Boolean = runtime != null
    internal fun diagnostics(): String = runtime?.diagnostics() ?: "backpacks=off"
    internal val activeItems: BackpackItems? get() = runtime?.items
    internal val wardrobeRuntime: BackpacksRuntime? get() = runtime?.takeIf { Bukkit.isPrimaryThread() }
    internal fun isStorageOpen(player: Player) = runtime?.isStorageOpen(player) == true
    fun openEquipped(player: Player): Boolean = runtime?.openEquipped(player) ?: false
    fun openManagement(player: Player): Boolean = runtime?.openManagement(player) ?: false
    internal fun placedLocation(player: Player): BackpackPlacement? = runtime?.placedLocation(player)
}

internal data class BackpackDrain(
    val displays: CompletableFuture<Void> = CompletableFuture.completedFuture(null),
    val slots: CompletableFuture<Void> = CompletableFuture.completedFuture(null),
)

internal class BackpacksRuntime(private val plugin: ARC) : Listener {
    val items = BackpackItems()
    private val tasks = LifecycleTaskScope()
    private val displays = BackpackDisplays(plugin, items)
    private val storage = BackpackStorage(plugin)
    private val serverName = checkNotNull(ARC.serverName)
    private val slots = BackpackSlotStore(plugin, ARC.redisManager, serverName, ::refreshEquipment)
    private val wornIdentity = mutableMapOf<UUID, UUID>()
    private val pendingPositions = ConcurrentHashMap.newKeySet<UUID>()
    private val screens = BackpackScreens(this, serverName = serverName,
        worldNames = ConfigManager.of(plugin.dataPath, "modules/misc.yml").map("world-names"))
    private val protection = ContainerProtection()
    private val automation = BackpackAutomation(plugin, slots, items, storage, protection, tasks)
    private val placed = mutableMapOf<UUID, BackpackDisplays.Placed>()
    private val waitingForChunk = mutableMapOf<UUID, BackpackPlacement>()
    private val openGesture = WornBackpackGesture()
    private val targets = mutableMapOf<Int, UUID>()
    private val recipeKey = NamespacedKey(plugin, "wearable_backpack")
    private val recipes = listOf(recipeKey) + BackpackCharm.entries.map { it.key } + BackpackModuleType.entries.map { it.key }
    private var closed = false

    init {
        plugin.server.pluginManager.registerEvents(this, plugin)
        plugin.server.pluginManager.registerEvents(automation, plugin)
        reloadModels()
        plugin.server.onlinePlayers.forEach(slots::track)
        tasks.runTimer(20L, 20L) {
            if (placed.isEmpty()) return@runTimer
            val admins = plugin.server.onlinePlayers.filter { it.canCollectOtherBackpacks() }.map { it.uniqueId }.toSet()
            placed.forEach { (owner, anchor) -> anchor.updateCollectors(owner, admins) }
            placed.entries.filterNot { it.value.stillSupported() }.map { it.key }.forEach(::suspendPlacement)
        }
    }

    fun diagnostics() = "backpacks=ready capacity=${BackpackTier.entries.last().size} sockets=${BackpackCharm.SLOTS} " +
        "recipes=${recipes.count { plugin.server.getRecipe(it) != null }}/${recipes.size} placed=${placed.size} waiting=${waitingForChunk.size}"

    fun reloadModels() {
        if (closed) return
        val starter = items.starter() ?: return
        installBackpackRecipes(plugin, recipeKey, starter)
        plugin.server.onlinePlayers.forEach { player ->
            player.discoverRecipes(recipes)
            refreshEquipment(player)
        }
    }

    fun openManagement(player: Player): Boolean {
        if (!canUse(player)) return false
        val current = slots.get(player) ?: run {
            screens.syncing(player)
            return true
        }
        storage.close(player)
        val latest = slots.get(player) ?: current
        restorePlacement(player, latest.ground)
        screens.open(player, latest)
        return true
    }

    fun isStorageOpen(player: Player) = storage.isOpen(player)

    fun openEquipped(player: Player): Boolean {
        if (!canUse(player)) return false
        val current = slots.get(player) ?: return unavailable(player)
        if (current.worn == null) {
            notice(player, "Наденьте рюкзак из руки в меню «Рюкзак».")
            return true
        }
        return openStorage(player)
    }

    internal fun wornKind(state: BackpackSlots): BackpackKind? = items.kind(state.worn)
    internal fun heldKind(player: Player): BackpackKind? = items.kind(player.inventory.itemInMainHand)
    internal fun placedLocation(player: Player): BackpackPlacement? =
        if (canUse(player)) slots.placedLocation(player) else null

    internal fun groundPlaced(player: Player): Boolean = player.uniqueId in placed
    internal fun groundInReach(player: Player): Boolean = placed[player.uniqueId]?.inReach(player) == true
    internal fun availableDesigns(): List<BackpackDesign> = BackpackDesign.entries.filter(items::available)

    internal fun wardrobeSnapshot(player: Player): WardrobeBackpack {
        if (!canUse(player)) return WardrobeBackpack()
        val state = slots.get(player) ?: return WardrobeBackpack()
        val kind = wornKind(state)
        return WardrobeBackpack(
            available = state.worn == null || kind != null,
            design = kind?.design,
            position = BackpackPosition.forPlayer(player),
            designs = availableDesigns(),
            size = kind?.tier?.size ?: 0,
            identity = kind?.let { wornIdentity.getOrPut(player.uniqueId, UUID::randomUUID) },
        )
    }

    private fun matchesWardrobeWorn(player: Player, expected: WardrobeBackpack): Boolean =
        canUse(player) && expected.matchesWorn(items.kind(slots.get(player)?.worn), wornIdentity[player.uniqueId])

    fun setPosition(player: Player, position: BackpackPosition, onSaved: (Boolean) -> Unit) {
        savePosition(player, position).thenAccept { saved -> tasks.runSync { onSaved(saved) } }
    }

    internal fun changeWardrobePosition(
        player: Player, expected: WardrobeBackpack, target: BackpackPosition,
    ): CompletableFuture<Boolean> {
        if (!matchesWardrobeWorn(player, expected) || BackpackPosition.forPlayer(player) != expected.position) {
            return CompletableFuture.completedFuture(false)
        }
        return savePosition(player, target) { matchesWardrobeWorn(player, expected) }
    }

    private fun savePosition(
        player: Player, position: BackpackPosition, stillCurrent: () -> Boolean = { true },
    ): CompletableFuture<Boolean> {
        val id = player.uniqueId
        if (!canUse(player) || !pendingPositions.add(id)) return CompletableFuture.completedFuture(false)
        // LuckPerms owns this player preference. Keep both menus' writes ordered through acknowledgement.
        val save = runCatching { position.saveFor(player) }.getOrElse { CompletableFuture.failedFuture(it) }
        return save.thenCompose { accepted ->
            tasks.callSync {
                val current = plugin.server.getPlayer(id)
                if (!accepted || current == null || BackpackPosition.forPlayer(current) != position) return@callSync false
                refreshWorn(current)
                current === player && canUse(player) && stillCurrent()
            }
        }.handle { saved, failure ->
            pendingPositions.remove(id)
            if (failure != null && failure !is CancellationException && failure.cause !is CancellationException) {
                plugin.logger.log(Level.WARNING, "Could not save backpack position for $id", failure)
            }
            failure == null && saved == true
        }
    }

    fun changeEquipment(player: Player, expectedWorn: ItemStack?, heldSlot: Int?, expectedHeld: ItemStack?) {
        if (!canUse(player) || GravesModule.inventoryLocked(player)) return
        storage.close(player)
        if (heldSlot == null && expectedHeld == null && expectedWorn != null && slots.get(player)?.worn == expectedWorn) {
            takeToInventory(player, ground = false)
            openManagement(player)
            return
        }
        val changed = try {
            heldSlot != null && expectedHeld != null && slots.wearFromHand(player, heldSlot, expectedHeld, expectedWorn)
        } catch (failure: Exception) {
            unreadable(player, failure)
            openManagement(player)
            return
        }
        if (changed) {
            wornIdentity.remove(player.uniqueId)
            refreshWorn(player)
            notice(player, if (expectedWorn == null) "Рюкзак надет." else "Рюкзаки поменялись местами.", NamedTextColor.GREEN)
        } else {
            notice(player, "Рюкзак изменился. Выберите его ещё раз.")
        }
        openManagement(player)
    }

    fun take(player: Player, ground: Boolean): Boolean {
        if (!canUse(player)) return false
        if (ground && groundPlaced(player)) return false
        return takeToInventory(player, ground)
    }

    fun openCurrentPlacedSettings(player: Player): Boolean =
        placed[player.uniqueId]?.let { openPlacedSettings(player, it) } ?: false

    fun openPlacedSettings(player: Player, anchor: BackpackDisplays.Placed): Boolean {
        if (!validatePlacement(player, anchor)) return false
        storage.close(player)
        val current = slots.get(player) ?: return unavailable(player).let { false }
        val kind = items.kind(current.ground) ?: return false
        screens.placed(player, kind, anchor, canWear = current.worn == null, placement = BackpackPlacement.read(current.ground))
        return true
    }

    fun openPlacedContents(player: Player, anchor: BackpackDisplays.Placed): Boolean =
        validatePlacement(player, anchor) && openStorage(player, anchor)

    fun openCompartment(
        player: Player, viewKind: BackpackView, anchor: BackpackDisplays.Placed? = null,
        heldSlot: Int? = null, expected: ItemStack? = null,
    ): Boolean {
        if (!canUse(player) || (viewKind != BackpackView.CHARMS && viewKind != BackpackView.MODULES)) return false
        if (anchor != null) {
            return placed[player.uniqueId] === anchor && validatePlacement(player, anchor) &&
                openStorage(player, anchor, viewKind)
        }
        if (expected == null) return false
        if (heldSlot != null) {
            if (player.inventory.heldItemSlot != heldSlot || player.inventory.itemInMainHand != expected) return false
            return openHeldStorage(player, viewKind)
        }
        if (slots.get(player)?.worn != expected) return false
        return openStorage(player, viewKind = viewKind)
    }

    fun reclaimPlaced(player: Player, anchor: BackpackDisplays.Placed, wear: Boolean): Boolean {
        if (!validatePlacement(player, anchor)) return false
        if (!wear) return takeToInventory(player, ground = true)
        storage.close(player)
        val current = slots.get(player) ?: return unavailable(player).let { false }
        val stack = current.ground ?: return false
        if (current.worn != null) {
            notice(player, "Снимите надетый рюкзак или заберите этот в инвентарь через настройки.")
            return false
        }
        try {
            BackpackPlacement.clearMark(stack)
            slots.replace(player, current.copy(worn = stack, ground = null))
        } catch (failure: Exception) {
            unreadable(player, failure)
            return false
        }
        removePlacement(player.uniqueId)
        refreshWorn(player)
        notice(player, "Рюкзак надет.", NamedTextColor.GREEN)
        return true
    }

    private fun takeToInventory(player: Player, ground: Boolean): Boolean {
        try {
            if (player.inventory.firstEmpty() !in 0..35) {
                notice(player, "Освободите одну ячейку в инвентаре.")
                return false
            }
            storage.close(player)
            if (!slots.collect(player, ground)) return false
        } catch (failure: Exception) {
            unreadable(player, failure)
            return false
        }
        if (ground) removePlacement(player.uniqueId) else refreshWorn(player)
        notice(player, "Рюкзак в инвентаре.", NamedTextColor.GREEN)
        return true
    }

    fun changeDesign(player: Player, design: BackpackDesign) {
        applyWornDesign(player, design)
    }

    internal fun changeWardrobeDesign(player: Player, expected: WardrobeBackpack, design: BackpackDesign): Boolean =
        matchesWardrobeWorn(player, expected) && applyWornDesign(player, design, expected) == true

    private fun applyWornDesign(player: Player, design: BackpackDesign, expected: WardrobeBackpack? = null): Boolean? =
        changeWorn(player, reopen = expected == null) { _, _, current ->
            val updated = items.redesignWorn(current, design, expected, wornIdentity[player.uniqueId]) ?: return@changeWorn false
            if (updated === current) return@changeWorn true
            slots.replace(player, updated)
            slots.get(player) == updated
        }

    fun changeHeldDesign(player: Player, slot: Int, expected: ItemStack, design: BackpackDesign) {
        if (!canUse(player)) return
        storage.close(player)
        val current = slots.get(player) ?: run { unavailable(player); return }
        try {
            if (current.worn != null || !items.redesignHeld(player.inventory, slot, expected, design)) {
                notice(player, "Не удалось сменить модель. Проверьте рюкзак в руке.")
            }
        } catch (failure: Exception) {
            unreadable(player, failure)
            return
        }
        openManagement(player)
    }

    fun changePlacedDesign(player: Player, anchor: BackpackDisplays.Placed, design: BackpackDesign) {
        fun keepCurrent(message: String) {
            notice(player, message)
            if (!openPlacedSettings(player, anchor)) openManagement(player)
        }
        if (!validatePlacement(player, anchor)) {
            if (canUse(player)) openManagement(player)
            return
        }
        storage.close(player)
        val current = slots.get(player) ?: run { unavailable(player); return }
        val stack = current.ground ?: return
        val kind = items.kind(stack) ?: return
        val next = kind.copy(design = design)
        val surface = BackpackDisplays.groundSurface(anchor.support, next)
            ?: return keepCurrent("Для этой модели здесь мало места.")
        var staged: BackpackDisplays.Placed? = null
        try {
            val updated = items.remodel(stack, next)
                ?: return keepCurrent("Эта модель рюкзака сейчас недоступна.")
            val replacement = displays.place(anchor.support, surface, next, anchor.facing, player)
                ?: return keepCurrent("Эта модель рюкзака сейчас недоступна.")
            staged = replacement
            slots.replace(player, current.copy(ground = updated))
        } catch (failure: Exception) {
            staged?.remove()
            unreadable(player, failure)
            openManagement(player)
            return
        }
        val replacement = checkNotNull(staged)
        removePlacement(player.uniqueId)
        trackPlacement(player.uniqueId, replacement)
        openPlacedSettings(player, replacement)
    }

    fun upgrade(player: Player, expectedTier: BackpackTier) {
        changeWorn(player) { stack, kind, current ->
            if (kind.tier != expectedTier) return@changeWorn
            val next = kind.tier.next() ?: return@changeWorn
            val inventory = BackpackUpgrade.consume(player.inventory.storageContents, next)
            if (inventory == null) {
                notice(player, "Для улучшения нужны кожа ×${next.leather} и железные слитки ×${next.iron}.")
                return@changeWorn
            }
            val updated = items.remodel(stack, kind.copy(tier = next)) ?: return@changeWorn
            slots.replace(player, current.copy(worn = updated))
            player.inventory.storageContents = inventory
            notice(player, "Теперь в рюкзаке ${next.capacity}.", NamedTextColor.GREEN)
        }
    }

    private fun <T> changeWorn(
        player: Player, reopen: Boolean = true, action: (ItemStack, BackpackKind, BackpackSlots) -> T,
    ): T? {
        if (!canUse(player)) return null
        val applied = try {
            storage.close(player)
            val current = slots.get(player) ?: run { unavailable(player); return null }
            val stack = current.worn ?: return null
            val kind = items.kind(stack) ?: run { notice(player, "Не удалось прочитать данные рюкзака."); return null }
            action(stack, kind, current)
        } catch (failure: Exception) {
            unreadable(player, failure)
            return null
        }
        refreshWorn(player)
        if (reopen) openManagement(player)
        return applied
    }

    private fun stowFromHand(player: Player, placement: BackpackPlacement): Boolean {
        if (!canUse(player)) return false
        storage.close(player)
        val current = slots.get(player) ?: return unavailable(player).let { false }
        if (current.ground != null) {
            notice(player, "Сначала заберите предыдущий рюкзак.")
            return false
        }
        val stack = player.inventory.itemInMainHand.clone()
        val kind = items.kind(stack) ?: return false
        try {
            items.loadout(stack, kind) // Fail before removing a carried item with malformed data.
            placement.mark(stack)
            slots.replace(player, current.copy(ground = stack))
        } catch (failure: Exception) {
            unreadable(player, failure)
            return false
        }
        player.inventory.setItemInMainHand(null)
        return true
    }

    private fun stowFromWorn(player: Player, kind: BackpackKind, placement: BackpackPlacement): Boolean {
        if (!canUse(player)) return false
        storage.close(player)
        if (!player.inventory.itemInMainHand.isEmpty) return false
        val current = slots.get(player) ?: return false
        val equipped = current.worn ?: return false
        if (current.ground != null || items.kind(equipped) != kind) return false
        placement.mark(equipped)
        slots.replace(player, current.copy(worn = null, ground = equipped))
        return true
    }

    private fun place(player: Player, block: Block, fromWorn: Boolean) {
        val current = slots.get(player) ?: run { unavailable(player); return }
        if (current.ground != null) {
            notice(player, "Сначала заберите предыдущий рюкзак.")
            return
        }
        val kind = (if (fromWorn) items.kind(current.worn) else heldKind(player)) ?: return
        val surface = placementSurface(player, block, kind)
        if (surface == null) {
            notice(player, "Поставьте рюкзак на свободную ровную поверхность, где можно открывать сундуки.")
            return
        }
        val anchor = runCatching { displays.place(block, surface, kind, player.location.yaw, player) }.getOrElse {
            unreadable(player, it)
            return
        } ?: run { notice(player, "Эта модель рюкзака сейчас недоступна."); return }

        var stored = false
        try {
            if (!anchor.stillSupported() || player.world !== block.world || placed.values.any { it.support == block } ||
                (!fromWorn && heldKind(player) != kind)) return
            val point = BackpackPlacement.capture(serverName, block, surface, anchor.facing)
            stored = if (fromWorn) stowFromWorn(player, kind, point) else stowFromHand(player, point)
        } catch (failure: Exception) {
            unreadable(player, failure)
            return
        } finally {
            if (!stored) anchor.remove()
        }
        if (!stored) return
        trackPlacement(player.uniqueId, anchor)
        if (fromWorn) refreshWorn(player)
    }

    private fun placementSurface(player: Player, block: Block, kind: BackpackKind): Location? {
        if (placed.values.any { it.support == block }) return null
        val surface = BackpackDisplays.groundSurface(block, kind) ?: return null
        return surface.takeIf { protection.allows(player, block.getRelative(BlockFace.UP)) }
    }

    /** Rebuild only the model and its hitbox. The ground slot stays authoritative even if this fails. */
    private fun restorePlacement(player: Player, stack: ItemStack?) {
        val owner = player.uniqueId
        if (!canUse(player) || owner in placed) return
        waitingForChunk.remove(owner)
        val point = BackpackPlacement.read(stack) ?: return
        if (!point.matches(serverName, player.world) || player.gameMode == GameMode.SPECTATOR) return
        waitingForChunk[owner] = point
        try {
            val block = point.loadedSupport(serverName, player.world) ?: return
            val kind = items.kind(stack) ?: return
            val surface = placementSurface(player, block, kind)?.takeIf { it.blockY == point.y } ?: return
            val anchor = displays.place(block, surface, kind, point.facing, player) ?: return
            try {
                // Native interaction spawn can invoke other plugins. A stale event must never resurrect a pickup.
                if (!canUse(player) || waitingForChunk[owner] !== point || slots.get(player)?.ground != stack || owner in placed ||
                    placed.values.any { it.support == block } || !anchor.stillSupported()) return
                trackPlacement(owner, anchor)
            } finally {
                if (placed[owner] !== anchor) anchor.remove()
            }
        } catch (failure: Exception) {
            plugin.logger.log(Level.WARNING, "Could not restore the placed backpack for $owner", failure)
        }
    }

    private fun title(kind: BackpackKind, view: BackpackView) = when (view) {
        BackpackView.CARGO -> items.inventoryTitle(kind)
        BackpackView.CHARMS -> Component.text("Чармы · рецепты сверху", TextColor.color(0x20252b))
        else -> Component.text("Улучшения · рецепты сверху", TextColor.color(0x20252b))
    }

    private fun openStorage(
        player: Player, anchor: BackpackDisplays.Placed? = null, viewKind: BackpackView = BackpackView.CARGO,
    ): Boolean {
        val ground = anchor != null
        storage.close(player)
        val current = slots.get(player) ?: return unavailable(player)
        val stack = (if (ground) current.ground else current.worn) ?: return false
        val kind = items.kind(stack)
        if (kind == null) {
            notice(player, "Не удалось прочитать данные рюкзака.")
            return true
        }
        val wornId = if (!ground && viewKind != BackpackView.CARGO) wornIdentity.getOrPut(player.uniqueId, UUID::randomUUID) else null
        return try {
            storage.open(
                player, title(kind, viewKind), items.loadout(stack, kind), viewKind = viewKind,
                worn = !ground,
                valid = { canUse(player) && (anchor == null || placed[player.uniqueId] === anchor && anchor.inReach(player)) },
                canDeposit = items::canDeposit,
                returnFromGuide = {
                    // Closing can save the last socket edit or compact cargo. Resolve the same bag again, never replay its contents.
                    val expected = if (wornId != null && wornIdentity[player.uniqueId] == wornId) slots.get(player)?.worn else null
                    if (!openCompartment(player, viewKind, anchor = anchor, expected = expected)) openManagement(player)
                },
                onView = { open ->
                    if (!open && !ground && canUse(player)) automation.refresh(player, slots.get(player)?.worn)
                    if (kind.design == BackpackDesign.MIMIC) displays.showJaw(player, anchor, open)
                },
            ) { edited ->
                val latest = checkNotNull(slots.get(player)) { "Backpack slot departed before chest save" }
                val backing = checkNotNull(if (ground) latest.ground else latest.worn) { "Backpack slot changed during chest save" }
                check(items.kind(backing) == kind) { "Backpack changed during chest save" }
                // slots.get returns a detached copy. Commit before publishing any attribute change.
                edited.write(items, backing)
                slots.replace(player, latest)
                if (edited.charms && !ground) syncCharms(player, backing)
            }
        } catch (failure: Exception) {
            unreadable(player, failure)
            true
        }
    }

    private fun openHeldStorage(player: Player, viewKind: BackpackView = BackpackView.CARGO): Boolean {
        storage.close(player)
        val inventory = player.inventory
        val slot = inventory.heldItemSlot
        val stack = inventory.getItem(slot) ?: return false
        val kind = items.kind(stack) ?: return false
        var saved = stack.clone()
        return try {
            storage.open(
                player, title(kind, viewKind), items.loadout(stack, kind), viewKind = viewKind,
                valid = { canUse(player) && inventory.getItem(slot) == saved },
                canDeposit = items::canDeposit,
                heldSlot = slot,
                returnFromGuide = {
                    if (!openCompartment(player, viewKind, heldSlot = slot, expected = saved)) openManagement(player)
                },
            ) { edited ->
                val backing = checkNotNull(inventory.getItem(slot)?.takeIf { it == saved }) {
                    "Held backpack changed during chest save"
                }
                // Update Paper's live stack so an already prepared death drop carries the latest contents.
                edited.write(items, backing)
                saved = backing.clone()
            }
        } catch (failure: Exception) {
            unreadable(player, failure)
            true
        }
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    fun onSwing(event: PlayerArmSwingEvent) {
        displays.swing(event.player)
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    fun onSneak(event: PlayerToggleSneakEvent) {
        if (event.isSneaking) openGesture.press(event.player)
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    fun onTeleport(event: PlayerTeleportEvent) {
        openGesture.reset(event.player)
        displays.resetMotion(event.player)
    }

    // Dropping an item can also send a swing. Discard both halves of the gesture.
    @EventHandler(priority = EventPriority.MONITOR)
    fun onDrop(event: PlayerDropItemEvent) {
        openGesture.reset(event.player)
    }

    // Paper pre-cancels air swings. Handle the explicit gesture before HIGHEST tool listeners
    // so the same click cannot also edit a region or activate a claim panel.
    @EventHandler(priority = EventPriority.HIGH)
    fun onOpenGesture(event: PlayerInteractEvent) {
        if (!openGesture.consume(event)) return
        val player = event.player
        if (!canUse(player) || BoardManager.isSigning(player.uniqueId) || slots.get(player)?.worn == null) return
        openEquipped(player)
    }

    @EventHandler(priority = EventPriority.HIGHEST)
    fun onHandUse(event: PlayerInteractEvent) {
        val player = event.player
        if (event.hand != EquipmentSlot.HAND || !canUse(player) || BoardManager.isSigning(player.uniqueId)) return
        if (event.action != Action.RIGHT_CLICK_AIR && event.action != Action.RIGHT_CLICK_BLOCK) return
        val stack = player.inventory.itemInMainHand
        val held = items.kind(stack) != null
        if (held) items.refreshPlacementHint(stack)
        if (event.action == Action.RIGHT_CLICK_AIR) {
            if (!held) return
            if (player.isSneaking) {
                openHeldStorage(player)
            } else {
                ArcMenus.beginDialogFlow(player)
                openManagement(player)
            }
            event.setUseItemInHand(Event.Result.DENY)
            return
        }
        val fromWorn = stack.isEmpty
        if (!event.acceptsBackpackPlacement(fromWorn)) return
        val hasBackpack = if (fromWorn) slots.get(player)?.worn != null else held
        if (!hasBackpack) return
        event.setUseItemInHand(Event.Result.DENY)
        event.setUseInteractedBlock(Event.Result.DENY)
        place(player, requireNotNull(event.clickedBlock), fromWorn)
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    fun onPlacedUse(event: PlayerInteractEntityEvent) {
        val owner = targets[event.rightClicked.entityId] ?: return
        event.isCancelled = true
        if (event.hand != EquipmentSlot.HAND) return
        interactPlaced(event.player, owner, event.rightClicked, rightClick = true)
    }

    @EventHandler(priority = EventPriority.HIGHEST)
    fun onPlacedAttack(event: PrePlayerAttackEntityEvent) {
        openGesture.reset(event.player)
        val owner = targets[event.attacked.entityId] ?: return
        // Paper supplies an already-cancelled event when the target cannot be damaged.
        if (event.isCancelled && event.willAttack()) return
        event.isCancelled = true
        interactPlaced(event.player, owner, event.attacked, rightClick = false)
    }

    private fun interactPlaced(player: Player, owner: UUID, target: Entity, rightClick: Boolean) {
        if (BoardManager.isSigning(player.uniqueId) || !canUse(player)) return
        val anchor = placed[owner]?.takeIf { it.hitbox === target } ?: return
        when (player.placedBackpackAction(owner, rightClick)) {
            PlacedBackpackAction.OPEN -> openPlacedContents(player, anchor)
            PlacedBackpackAction.SETTINGS -> {
                ArcMenus.beginDialogFlow(player)
                openPlacedSettings(player, anchor)
            }
            PlacedBackpackAction.WEAR -> reclaimPlaced(player, anchor, wear = true)
            PlacedBackpackAction.ADMIN_PICK_UP -> collectOtherBackpack(player, owner, anchor)
            null -> notice(player, "Этот рюкзак принадлежит другому игроку.")
        }
    }

    private fun collectOtherBackpack(player: Player, owner: UUID, anchor: BackpackDisplays.Placed) {
        val target = plugin.server.getPlayer(owner) ?: return
        if (!canUse(target) || !validatePlacement(player, anchor, owner)) return
        if (player.inventory.firstEmpty() !in 0..35) {
            notice(player, "Освободите одну ячейку в инвентаре.")
            return
        }
        try {
            storage.close(target)
            slots.collectAsAdmin(target, player, recheck = {
                if (!canUse(target) || !validatePlacement(player, anchor, owner)) false
                else {
                    storage.close(target)
                    placed[owner] === anchor
                }
            }) { moved ->
                if (moved) {
                    removePlacement(owner)
                    notice(target, "Рюкзак забрал администратор ${player.name}.", NamedTextColor.GOLD)
                    notice(player, "Рюкзак в инвентаре.", NamedTextColor.GREEN)
                } else if (player.isOnline) notice(player, "Не удалось забрать рюкзак. Повторите попытку.")
            }
        } catch (failure: Exception) {
            unreadable(player, failure)
        }
    }

    private fun validatePlacement(player: Player, anchor: BackpackDisplays.Placed, owner: UUID = player.uniqueId): Boolean {
        if (!canUse(player) || placed[owner] !== anchor) return false
        if (!anchor.stillSupported()) {
            suspendPlacement(owner)
            if (player.uniqueId == owner) notice(player, "Рюкзак можно забрать через меню «Рюкзак».")
            return false
        }
        if (!anchor.inReach(player)) {
            notice(player, "Подойдите ближе к рюкзаку.")
            return false
        }
        return true
    }

    private fun isEquipment(item: ItemStack?) =
        items.isBackpack(item) || BackpackCharm.of(item) != null || BackpackModuleType.of(item) != null

    @EventHandler(priority = EventPriority.HIGHEST)
    fun onPrepareCraft(event: PrepareItemCraftEvent) {
        if (event.inventory.matrix.any(::isEquipment)) event.inventory.result = null
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    fun onAutomaticCraft(event: CrafterCraftEvent) {
        val crafter = event.block.state as? Crafter ?: return
        if (crafter.inventory.contents.any(::isEquipment)) event.isCancelled = true
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    fun onResultPickup(event: InventoryClickEvent) {
        if (event.slotType == InventoryType.SlotType.RESULT && event.clickedInventory === event.view.topInventory &&
            event.view.topInventory.contents.any(::isEquipment) && !isEquipment(event.currentItem)) {
            event.isCancelled = true
        }
    }

    @EventHandler fun onAssets(event: ItemsAdderLoadDataEvent) { tasks.runSync(::reloadModels) }

    @EventHandler fun onJoin(event: PlayerJoinEvent) {
        slots.track(event.player)
        if (plugin.server.getRecipe(recipeKey) != null) event.player.discoverRecipes(recipes)
    }

    @EventHandler(priority = EventPriority.MONITOR)
    fun onQuit(event: PlayerQuitEvent) {
        openGesture.reset(event.player)
        wornIdentity.remove(event.player.uniqueId)
        storage.close(event.player)
        removePlacement(event.player.uniqueId)
        automation.refresh(event.player, null)
        syncCharms(event.player, null)
        displays.wear(event.player, null, BackpackPosition.BACK)
        slots.quit(event.player)
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    fun onDeath(event: PlayerDeathEvent) {
        openGesture.reset(event.entity)
        wornIdentity.remove(event.entity.uniqueId)
        removePlacement(event.entity.uniqueId)
        automation.refresh(event.entity, null)
        syncCharms(event.entity, null)
        displays.wear(event.entity, null, BackpackPosition.BACK)
    }

    @EventHandler fun onRespawn(event: PlayerRespawnEvent) {
        tasks.runLater(1L) { refreshEquipment(event.player) }
    }

    @EventHandler fun onWorldChange(event: PlayerChangedWorldEvent) {
        storage.close(event.player)
        removePlacement(event.player.uniqueId)
        refreshEquipment(event.player)
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    fun onModeChange(event: PlayerGameModeChangeEvent) {
        openGesture.reset(event.player)
        storage.close(event.player)
        tasks.runLater(1L) { refreshEquipment(event.player) }
    }

    @EventHandler(priority = EventPriority.MONITOR)
    fun onChunkSent(event: PlayerChunkLoadEvent) {
        val player = event.player
        val point = waitingForChunk[player.uniqueId] ?: return
        if (!point.touchesChunk(event.chunk.x, event.chunk.z)) return
        tasks.runLater(1L) {
            // All chunks sent together share one attempt. Re-reading the mark also fences a pickup or a new session.
            if (canUse(player) && waitingForChunk[player.uniqueId] === point) restorePlacement(player, slots.get(player)?.ground)
        }
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    fun onChunkUnload(event: ChunkUnloadEvent) {
        placed.entries.filter {
            val support = it.value.support
            support.world === event.world && (support.x shr 4) == event.chunk.x && (support.z shr 4) == event.chunk.z
        }.map { it.key }.forEach(::suspendPlacement)
    }

    fun close(): BackpackDrain {
        closed = true
        HandlerList.unregisterAll(this)
        HandlerList.unregisterAll(automation)
        tasks.close()
        storage.close()
        placed.keys.toList().forEach(::removePlacement)
        waitingForChunk.clear()
        plugin.server.onlinePlayers.forEach { syncCharms(it, null) }
        recipes.forEach { plugin.server.removeRecipe(it) }
        return BackpackDrain(displays.close(), slots.close())
    }

    private fun refreshEquipment(player: Player) {
        refreshWorn(player)
        if (canUse(player) && player.uniqueId !in placed) restorePlacement(player, slots.get(player)?.ground)
    }

    internal fun refreshWorn(player: Player) {
        val worn = if (canUse(player)) slots.get(player)?.worn else null
        val kind = items.kind(worn)
        syncCharms(player, worn)
        automation.refresh(player, worn)
        if (kind == null) {
            wornIdentity.remove(player.uniqueId)
            openGesture.reset(player)
        }
        displays.wear(player, kind, if (kind == null) BackpackPosition.BACK else BackpackPosition.forPlayer(player))
    }

    private fun syncCharms(player: Player, worn: ItemStack?) {
        try {
            val active = if (worn != null && canUse(player) && player.gameMode != GameMode.SPECTATOR)
                items.charms(worn).mapNotNull(BackpackCharm::of).toSet() else emptySet()
            BackpackCharm.applyTo(player, active)
        } catch (failure: Exception) {
            plugin.logger.log(Level.WARNING, "Cannot refresh backpack charms for ${player.uniqueId}", failure)
        }
    }

    private fun trackPlacement(owner: UUID, anchor: BackpackDisplays.Placed) {
        waitingForChunk.remove(owner)
        placed[owner] = anchor
        targets[anchor.hitbox.entityId] = owner
    }

    private fun suspendPlacement(owner: UUID) {
        val player = plugin.server.getPlayer(owner)
        if (player != null) storage.close(player)
        removePlacement(owner)
        if (player != null && canUse(player)) {
            BackpackPlacement.read(slots.get(player)?.ground)?.let { waitingForChunk[owner] = it }
        }
    }

    private fun removePlacement(owner: UUID) {
        waitingForChunk.remove(owner)
        val anchor = placed.remove(owner) ?: return
        targets.remove(anchor.hitbox.entityId)
        anchor.remove()
    }

    private fun canUse(player: Player): Boolean =
        !closed && player.isOnline && !player.isDead

    private fun unavailable(player: Player): Boolean {
        notice(player, "Рюкзак ещё синхронизируется. Повторите через несколько секунд.")
        return true
    }

    private fun unreadable(player: Player, failure: Throwable) {
        plugin.logger.log(Level.WARNING, "Cannot read or store backpack for ${player.uniqueId}", failure)
        notice(player, "Не удалось прочитать или сохранить рюкзак. Попробуйте позже.")
    }

    private fun notice(player: Player, text: String, color: NamedTextColor = NamedTextColor.RED) {
        player.sendActionBar(Component.text(text, color))
    }
}

internal fun PlayerInteractEvent.acceptsBackpackPlacement(fromWorn: Boolean): Boolean =
    hand == EquipmentSlot.HAND && action == Action.RIGHT_CLICK_BLOCK && player.isSneaking && blockFace == BlockFace.UP &&
        useInteractedBlock() != Event.Result.DENY &&
        // An empty-hand event may already deny item use. Its block-use result still gates placement.
        (if (fromWorn) item?.isEmpty != false else useItemInHand() != Event.Result.DENY)

internal enum class PlacedBackpackAction { OPEN, SETTINGS, WEAR, ADMIN_PICK_UP }

internal fun Player.placedBackpackAction(owner: UUID, rightClick: Boolean): PlacedBackpackAction? {
    val sneakUse = rightClick && isSneaking
    return when {
        uniqueId != owner -> if (sneakUse && canCollectOtherBackpacks()) PlacedBackpackAction.ADMIN_PICK_UP else null
        sneakUse -> PlacedBackpackAction.WEAR
        rightClick -> PlacedBackpackAction.OPEN
        else -> PlacedBackpackAction.SETTINGS
    }
}

internal fun Player.canCollectOtherBackpacks(): Boolean =
    gameMode != GameMode.SPECTATOR && hasPermission("arc.admin")

/** Paper rebuilds the global recipe index after each successful removal or addition. */
internal fun installBackpackRecipes(plugin: Plugin, key: NamespacedKey, starter: ItemStack) {
    val server = plugin.server
    fun install(recipe: ShapedRecipe) {
        val current = server.getRecipe(recipe.key)
        if (current is ShapedRecipe && current.result == recipe.result &&
            current.group == recipe.group && current.category == recipe.category &&
            current.craftingGrid() == recipe.craftingGrid()
        ) return
        if (current != null) server.removeRecipe(recipe.key)
        if (!server.addRecipe(recipe)) plugin.logger.warning("Cannot register ${recipe.key}")
    }

    install(backpackRecipe(key, starter))
    for (charm in BackpackCharm.entries) install(charm.recipe())
    for (module in BackpackModuleType.entries) install(module.recipe())
}

// Paper gives each slot its own letter on readback, including empty slots.
private fun ShapedRecipe.craftingGrid(): List<List<RecipeChoice?>> {
    val choices = choiceMap
    return shape.map { row -> row.map { choices[it] } }
}

internal fun backpackRecipe(key: NamespacedKey, starter: ItemStack) = ShapedRecipe(key, starter).apply {
    shape("LGL", "ICI", "LBL")
    setIngredient('L', RecipeChoice.ExactChoice(ItemStack(Material.LEATHER)))
    setIngredient('G', RecipeChoice.ExactChoice(ItemStack(Material.GOLD_INGOT)))
    setIngredient('I', RecipeChoice.ExactChoice(ItemStack(Material.IRON_INGOT)))
    setIngredient('C', RecipeChoice.ExactChoice(ItemStack(Material.CHEST)))
    setIngredient('B', RecipeChoice.ExactChoice(ItemStack(Material.IRON_BLOCK)))
}
