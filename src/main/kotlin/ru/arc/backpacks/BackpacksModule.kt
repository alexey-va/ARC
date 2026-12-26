package ru.arc.backpacks

import dev.lone.itemsadder.api.Events.ItemsAdderLoadDataEvent
import io.papermc.paper.event.player.PrePlayerAttackEntityEvent
import net.kyori.adventure.text.Component
import net.kyori.adventure.text.format.NamedTextColor
import org.bukkit.Bukkit
import org.bukkit.GameMode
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
import org.bukkit.event.world.ChunkUnloadEvent
import org.bukkit.inventory.EquipmentSlot
import org.bukkit.inventory.ItemStack
import org.bukkit.inventory.RecipeChoice
import org.bukkit.inventory.ShapedRecipe
import ru.arc.ARC
import ru.arc.config.ArcRedisConfig
import ru.arc.core.LifecycleTaskScope
import ru.arc.core.PluginModule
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
    internal val activeItems: BackpackItems? get() = runtime?.items
    internal val wardrobeRuntime: BackpacksRuntime? get() = runtime?.takeIf { Bukkit.isPrimaryThread() }
    fun openEquipped(player: Player): Boolean = runtime?.openEquipped(player) ?: false
    fun openManagement(player: Player): Boolean = runtime?.openManagement(player) ?: false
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
    private val slots = BackpackSlotStore(plugin, ARC.redisManager, checkNotNull(ARC.serverName), ::refreshWorn)
    private val wornIdentity = mutableMapOf<UUID, UUID>()
    private val pendingPositions = ConcurrentHashMap.newKeySet<UUID>()
    private val screens = BackpackScreens(this)
    private val protection = ContainerProtection()
    private val placed = mutableMapOf<UUID, BackpackDisplays.Placed>()
    private val dropTicks = mutableMapOf<UUID, Int>()
    private val targets = mutableMapOf<Int, UUID>()
    private val recipeKey = NamespacedKey(plugin, "wearable_backpack")
    private var closed = false

    init {
        plugin.server.pluginManager.registerEvents(this, plugin)
        reloadModels()
        plugin.server.onlinePlayers.forEach(slots::track)
        tasks.runTimer(20L, 20L) {
            if (placed.isEmpty()) return@runTimer
            val admins = plugin.server.onlinePlayers.filter { it.canCollectOtherBackpacks() }.map { it.uniqueId }.toSet()
            placed.forEach { (owner, anchor) -> anchor.updateCollectors(owner, admins) }
            placed.entries.filterNot { it.value.stillSupported() }.map { it.key }.forEach { owner ->
                plugin.server.getPlayer(owner)?.let(storage::close)
                removePlacement(owner)
            }
        }
    }

    fun reloadModels() {
        if (closed) return
        val starter = items.starter() ?: return
        plugin.server.removeRecipe(recipeKey)
        plugin.server.addRecipe(ShapedRecipe(recipeKey, starter).apply {
            shape("LSL", "LCL", "LLL")
            setIngredient('L', RecipeChoice.ExactChoice(ItemStack(Material.LEATHER)))
            setIngredient('S', RecipeChoice.ExactChoice(ItemStack(Material.STRING)))
            setIngredient('C', RecipeChoice.ExactChoice(ItemStack(Material.CHEST)))
        })
        plugin.server.onlinePlayers.forEach { player ->
            player.discoverRecipe(recipeKey)
            refreshWorn(player)
        }
    }

    fun openManagement(player: Player): Boolean {
        if (!canUse(player)) return false
        val current = slots.get(player) ?: run {
            screens.syncing(player)
            return true
        }
        storage.close(player)
        screens.open(player, slots.get(player) ?: current)
        return true
    }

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
    internal fun groundPlaced(player: Player): Boolean = player.uniqueId in placed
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

    fun equip(player: Player) {
        if (stowFromHand(player, ground = false)) refreshWorn(player)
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
        screens.placed(player, kind, anchor, canWear = current.worn == null)
        return true
    }

    fun openPlacedContents(player: Player, anchor: BackpackDisplays.Placed): Boolean =
        validatePlacement(player, anchor) && openStorage(player, anchor)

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
            val updated = items.create(next, items.contents(stack, kind))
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
                notice(player, "Нужно ${next.leather} кожи и ${next.iron} железных слитков.")
                return@changeWorn
            }
            val updated = items.create(kind.copy(tier = next), items.contents(stack, kind).copyOf(next.size)) ?: return@changeWorn
            slots.replace(player, current.copy(worn = updated))
            player.inventory.storageContents = inventory
            notice(player, "Теперь в рюкзаке ${next.size} ячеек.", NamedTextColor.GREEN)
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

    private fun stowFromHand(player: Player, ground: Boolean): Boolean {
        if (!canUse(player)) return false
        storage.close(player)
        val current = slots.get(player) ?: return unavailable(player).let { false }
        if ((if (ground) current.ground else current.worn) != null) {
            notice(player, if (ground) "Сначала заберите предыдущий рюкзак." else "Сначала снимите надетый рюкзак.")
            return false
        }
        val stack = player.inventory.itemInMainHand
        val kind = items.kind(stack) ?: return false
        try {
            items.contents(stack, kind) // Fail before removing a carried item with malformed data.
            slots.replace(player, if (ground) current.copy(ground = stack) else current.copy(worn = stack))
        } catch (failure: Exception) {
            unreadable(player, failure)
            return false
        }
        player.inventory.setItemInMainHand(null)
        return true
    }

    private fun stowFromWorn(player: Player, kind: BackpackKind): Boolean {
        if (!canUse(player)) return false
        storage.close(player)
        if (!player.inventory.itemInMainHand.isEmpty) return false
        val current = slots.get(player) ?: return false
        val equipped = current.worn ?: return false
        if (current.ground != null || items.kind(equipped) != kind) return false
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
        val surface = BackpackDisplays.groundSurface(block, kind)
        if (surface == null || placed.values.any { it.support == block } ||
            !protection.allows(player, block.getRelative(BlockFace.UP))) {
            notice(player, "Поставьте рюкзак на свободную ровную поверхность, где можно открывать сундуки.")
            return
        }
        val anchor = runCatching { displays.place(block, surface, kind, player.location.yaw, player) }.getOrElse {
            unreadable(player, it)
            return
        } ?: run { notice(player, "Эта модель рюкзака сейчас недоступна."); return }

        var stored = false
        try {
            if (!anchor.stillSupported()) return
            stored = if (fromWorn) stowFromWorn(player, kind) else stowFromHand(player, ground = true)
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

    private fun openStorage(player: Player, anchor: BackpackDisplays.Placed? = null): Boolean {
        val ground = anchor != null
        storage.close(player)
        val current = slots.get(player) ?: return unavailable(player)
        val stack = (if (ground) current.ground else current.worn) ?: return false
        val kind = items.kind(stack)
        if (kind == null) {
            notice(player, "Не удалось прочитать данные рюкзака.")
            return true
        }
        return try {
            val contents = items.contents(stack, kind)
            storage.open(
                player, items.name(kind), kind.tier.size, contents,
                valid = { canUse(player) && (anchor == null || placed[player.uniqueId] === anchor && anchor.inReach(player)) },
                canDeposit = items::canDeposit,
                onView = if (kind.design == BackpackDesign.MIMIC) { open ->
                    displays.showJaw(player, anchor, open)
                } else null,
            ) { edited ->
                val latest = checkNotNull(slots.get(player)) { "Backpack slot departed before chest save" }
                val backing = checkNotNull(if (ground) latest.ground else latest.worn) { "Backpack slot changed during chest save" }
                check(items.kind(backing) == kind) { "Backpack changed during chest save" }
                val updated = items.withContents(backing, edited)
                slots.replace(player, if (ground) latest.copy(ground = updated) else latest.copy(worn = updated))
            }
        } catch (failure: Exception) {
            unreadable(player, failure)
            true
        }
    }

    private fun openHeldStorage(player: Player): Boolean {
        storage.close(player)
        val inventory = player.inventory
        val slot = inventory.heldItemSlot
        val stack = inventory.getItem(slot) ?: return false
        val kind = items.kind(stack) ?: return false
        var saved = stack.clone()
        return try {
            storage.open(
                player, items.name(kind), kind.tier.size, items.contents(stack, kind),
                valid = { canUse(player) && inventory.getItem(slot) == saved },
                canDeposit = items::canDeposit,
                heldSlot = slot,
            ) { edited ->
                val backing = checkNotNull(inventory.getItem(slot)?.takeIf { it == saved }) {
                    "Held backpack changed during chest save"
                }
                // Update Paper's live stack so an already prepared death drop carries the latest contents.
                items.saveContents(backing, edited)
                saved = backing.clone()
            }
        } catch (failure: Exception) {
            unreadable(player, failure)
            true
        }
    }

    // Dropping the last item can send an empty-hand swing before the next tick.
    @EventHandler(priority = EventPriority.MONITOR)
    fun onDrop(event: PlayerDropItemEvent) {
        dropTicks[event.player.uniqueId] = event.player.ticksLived
    }

    @EventHandler(priority = EventPriority.HIGHEST)
    fun onHandUse(event: PlayerInteractEvent) {
        val player = event.player
        if (event.hand != EquipmentSlot.HAND || !canUse(player)) return
        if (event.action == Action.LEFT_CLICK_AIR) {
            if (event.acceptsWornBackpackOpen(dropTicks[player.uniqueId]) && slots.get(player)?.worn != null) {
                openEquipped(player)
            }
            return
        }
        if (event.action == Action.RIGHT_CLICK_AIR) {
            val stack = player.inventory.itemInMainHand
            if (items.kind(stack) == null) return
            if (items.refreshControls(stack)) player.inventory.setItemInMainHand(stack)
            if (player.isSneaking) {
                openHeldStorage(player)
            } else {
                ArcMenus.beginDialogFlow(player)
                openManagement(player)
            }
            event.setUseItemInHand(Event.Result.DENY)
            return
        }
        val fromWorn = player.inventory.itemInMainHand.isEmpty
        if (!event.acceptsBackpackPlacement(fromWorn)) return
        val hasBackpack = if (fromWorn) slots.get(player)?.worn != null else heldKind(player) != null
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
        val player = event.player
        val anchor = clickedPlacement(player, owner, event.rightClicked) ?: return
        openPlacedContents(player, anchor)
    }

    @EventHandler(priority = EventPriority.HIGHEST)
    fun onPlacedAttack(event: PrePlayerAttackEntityEvent) {
        val owner = targets[event.attacked.entityId] ?: return
        val player = event.player
        // Paper supplies an already-cancelled event when the target cannot be damaged.
        if (event.isCancelled && event.willAttack()) return
        event.isCancelled = true
        if (player.isSneaking && player.uniqueId != owner && player.canCollectOtherBackpacks()) {
            val target = plugin.server.getPlayer(owner) ?: return
            val anchor = placed[owner]?.takeIf { it.hitbox === event.attacked } ?: return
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
            return
        }
        val anchor = clickedPlacement(player, owner, event.attacked) ?: return
        if (player.isSneaking) {
            reclaimPlaced(player, anchor, wear = false)
            return
        }
        ArcMenus.beginDialogFlow(player)
        openPlacedSettings(player, anchor)
    }

    private fun clickedPlacement(player: Player, owner: UUID, target: Entity): BackpackDisplays.Placed? {
        if (!canUse(player)) return null
        if (owner != player.uniqueId) {
            notice(player, "Этот рюкзак принадлежит другому игроку.")
            return null
        }
        return placed[owner]?.takeIf { it.hitbox === target }
    }

    private fun validatePlacement(player: Player, anchor: BackpackDisplays.Placed, owner: UUID = player.uniqueId): Boolean {
        if (!canUse(player) || placed[owner] !== anchor) return false
        if (!anchor.stillSupported()) {
            plugin.server.getPlayer(owner)?.let(storage::close)
            removePlacement(owner)
            if (player.uniqueId == owner) notice(player, "Рюкзак можно забрать через меню «Рюкзак».")
            return false
        }
        if (!anchor.inReach(player)) {
            notice(player, "Подойдите ближе к рюкзаку.")
            return false
        }
        return true
    }

    @EventHandler(priority = EventPriority.HIGHEST)
    fun onPrepareCraft(event: PrepareItemCraftEvent) {
        if (event.inventory.matrix.any(items::isBackpack)) event.inventory.result = null
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    fun onAutomaticCraft(event: CrafterCraftEvent) {
        val crafter = event.block.state as? Crafter ?: return
        if (crafter.inventory.contents.any(items::isBackpack)) event.isCancelled = true
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    fun onResultPickup(event: InventoryClickEvent) {
        if (event.slotType == InventoryType.SlotType.RESULT && event.clickedInventory === event.view.topInventory &&
            event.view.topInventory.contents.any(items::isBackpack) && !items.isBackpack(event.currentItem)) {
            event.isCancelled = true
        }
    }

    @EventHandler fun onAssets(event: ItemsAdderLoadDataEvent) { tasks.runSync(::reloadModels) }

    @EventHandler fun onJoin(event: PlayerJoinEvent) {
        slots.track(event.player)
        if (plugin.server.getRecipe(recipeKey) != null) event.player.discoverRecipe(recipeKey)
    }

    @EventHandler(priority = EventPriority.MONITOR)
    fun onQuit(event: PlayerQuitEvent) {
        dropTicks.remove(event.player.uniqueId)
        wornIdentity.remove(event.player.uniqueId)
        storage.close(event.player)
        removePlacement(event.player.uniqueId)
        displays.wear(event.player, null, BackpackPosition.BACK)
        slots.quit(event.player)
    }

    @EventHandler(priority = EventPriority.MONITOR)
    fun onDeath(event: PlayerDeathEvent) {
        wornIdentity.remove(event.entity.uniqueId)
        removePlacement(event.entity.uniqueId)
        displays.wear(event.entity, null, BackpackPosition.BACK)
    }

    @EventHandler fun onRespawn(event: PlayerRespawnEvent) {
        tasks.runLater(1L) { refreshWorn(event.player) }
    }

    @EventHandler fun onWorldChange(event: PlayerChangedWorldEvent) {
        storage.close(event.player)
        removePlacement(event.player.uniqueId)
        refreshWorn(event.player)
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    fun onModeChange(event: PlayerGameModeChangeEvent) {
        storage.close(event.player)
        tasks.runLater(1L) { refreshWorn(event.player) }
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    fun onChunkUnload(event: ChunkUnloadEvent) {
        placed.entries.filter {
            val support = it.value.support
            support.world === event.world && (support.x shr 4) == event.chunk.x && (support.z shr 4) == event.chunk.z
        }.map { it.key }.forEach { owner ->
            plugin.server.getPlayer(owner)?.let(storage::close)
            removePlacement(owner)
        }
    }

    fun close(): BackpackDrain {
        closed = true
        HandlerList.unregisterAll(this)
        tasks.close()
        storage.close()
        placed.keys.toList().forEach(::removePlacement)
        plugin.server.removeRecipe(recipeKey)
        return BackpackDrain(displays.close(), slots.close())
    }

    internal fun refreshWorn(player: Player) {
        val kind = if (canUse(player)) items.kind(slots.get(player)?.worn) else null
        if (kind == null) wornIdentity.remove(player.uniqueId)
        displays.wear(player, kind, if (kind == null) BackpackPosition.BACK else BackpackPosition.forPlayer(player))
    }

    private fun trackPlacement(owner: UUID, anchor: BackpackDisplays.Placed) {
        placed[owner] = anchor
        targets[anchor.hitbox.entityId] = owner
    }

    private fun removePlacement(owner: UUID) {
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

// An empty-hand right click in air need not reach Paper. A swing does, often pre-cancelled.
internal fun PlayerInteractEvent.acceptsWornBackpackOpen(dropTick: Int?): Boolean =
    hand == EquipmentSlot.HAND && action == Action.LEFT_CLICK_AIR && player.isSneaking &&
        item?.isEmpty != false && player.inventory.itemInMainHand.isEmpty && player.gameMode != GameMode.SPECTATOR &&
        !player.isInsideVehicle && !player.hasMetadata("arcbuilder-display-editor") &&
        (dropTick == null || player.ticksLived - dropTick !in 0..1)

internal fun PlayerInteractEvent.acceptsBackpackPlacement(fromWorn: Boolean): Boolean =
    hand == EquipmentSlot.HAND && action == Action.RIGHT_CLICK_BLOCK && (!fromWorn || player.isSneaking) && blockFace == BlockFace.UP &&
        useInteractedBlock() != Event.Result.DENY &&
        // An empty-hand event may already deny item use. Its block-use result still gates placement.
        (if (fromWorn) item?.isEmpty != false else useItemInHand() != Event.Result.DENY)

internal fun Player.canCollectOtherBackpacks(): Boolean =
    gameMode != GameMode.SPECTATOR && hasPermission("arc.admin")
