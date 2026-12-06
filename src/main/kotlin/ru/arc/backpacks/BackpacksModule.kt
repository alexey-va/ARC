package ru.arc.backpacks

import dev.lone.itemsadder.api.Events.ItemsAdderLoadDataEvent
import net.kyori.adventure.text.Component
import net.kyori.adventure.text.format.NamedTextColor
import org.bukkit.Material
import org.bukkit.NamespacedKey
import org.bukkit.block.Block
import org.bukkit.block.BlockFace
import org.bukkit.block.Crafter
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
import ru.arc.core.whenCompleteSync
import ru.arc.gui.ArcMenus
import ru.arc.protection.ContainerProtection
import java.util.UUID
import java.util.concurrent.CompletableFuture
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
    fun openEquipped(player: Player): Boolean = runtime?.openEquipped(player) ?: false
    fun openManagement(player: Player): Boolean = runtime?.openManagement(player) ?: false
}

internal data class BackpackDrain(
    val displays: CompletableFuture<Void> = CompletableFuture.completedFuture(null),
    val slots: CompletableFuture<Void> = CompletableFuture.completedFuture(null),
)

internal class BackpacksRuntime(private val plugin: ARC) : Listener {
    private val items = BackpackItems()
    private val tasks = LifecycleTaskScope()
    private val displays = BackpackDisplays(plugin, items)
    private val storage = BackpackStorage(plugin)
    private val slots = BackpackSlotStore(plugin, ARC.redisManager, checkNotNull(ARC.serverName), ::refreshWorn)
    private val screens = BackpackScreens(this)
    private val protection = ContainerProtection()
    private val placed = mutableMapOf<UUID, BackpackDisplays.Placed>()
    private val targets = mutableMapOf<Int, UUID>()
    private val recipeKey = NamespacedKey(plugin, "wearable_backpack")
    private var closed = false

    init {
        plugin.server.pluginManager.registerEvents(this, plugin)
        reloadModels()
        plugin.server.onlinePlayers.forEach(slots::track)
        tasks.runTimer(20L, 20L) {
            placed.entries.filterNot { it.value.stillSupported() }.map { it.key }.forEach { owner ->
                plugin.server.getPlayer(owner)?.let(storage::close)
                removePlacement(owner)
            }
        }
    }

    fun reloadModels() {
        if (closed) return
        val starter = items.create(BackpackKind(BackpackDesign.BEAR, BackpackTier.ONE)) ?: return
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
        return openStorage(player, ground = false)
    }

    internal fun wornKind(state: BackpackSlots): BackpackKind? = items.kind(state.worn)
    internal fun heldKind(player: Player): BackpackKind? = items.kind(player.inventory.itemInMainHand)
    internal fun groundPlaced(player: Player): Boolean = player.uniqueId in placed
    internal fun availableDesigns(): List<BackpackDesign> = BackpackDesign.entries.filter { items.model(it) != null }

    fun setPosition(player: Player, position: BackpackPosition, onSaved: (Boolean) -> Unit) {
        val id = player.uniqueId
        val save = runCatching { position.saveFor(player) }.getOrElse { CompletableFuture.failedFuture(it) }
        save.whenCompleteSync(tasks) { accepted, failure ->
            if (failure != null) plugin.logger.log(Level.WARNING, "Could not save backpack position for $id", failure)
            val saved = failure == null && accepted == true
            if (saved) plugin.server.getPlayer(id)?.let(::refreshWorn)
            onSaved(saved)
        }
    }

    fun equip(player: Player) {
        if (stowFromHand(player, ground = false)) refreshWorn(player)
        openManagement(player)
    }

    fun take(player: Player, ground: Boolean): Boolean {
        if (!canUse(player)) return false
        storage.close(player)
        val current = slots.get(player) ?: return unavailable(player).let { false }
        val stack = (if (ground) current.ground else current.worn) ?: return false
        val active = if (ground) placed[player.uniqueId] else null
        if (active != null && !active.inReach(player)) {
            notice(player, "Подойдите к рюкзаку, чтобы забрать его.")
            return false
        }
        val slot = player.inventory.firstEmpty()
        if (slot < 0) {
            notice(player, "Освободите одну ячейку в инвентаре.")
            return false
        }
        try {
            slots.replace(player, if (ground) current.copy(ground = null) else current.copy(worn = null))
        } catch (failure: Exception) {
            unreadable(player, failure)
            return false
        }
        player.inventory.setItem(slot, stack)
        if (ground) removePlacement(player.uniqueId) else refreshWorn(player)
        notice(player, "Рюкзак в инвентаре.", NamedTextColor.GREEN)
        return true
    }

    fun changeDesign(player: Player, design: BackpackDesign) {
        changeWorn(player) { stack, kind, current ->
            val updated = items.create(kind.copy(design = design), items.contents(stack, kind)) ?: return@changeWorn
            slots.replace(player, current.copy(worn = updated))
        }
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

    private fun changeWorn(player: Player, action: (ItemStack, BackpackKind, BackpackSlots) -> Unit) {
        if (!canUse(player)) return
        storage.close(player)
        val current = slots.get(player) ?: run { unavailable(player); return }
        val stack = current.worn ?: return
        val kind = items.kind(stack) ?: run { notice(player, "Не удалось прочитать данные рюкзака."); return }
        try {
            action(stack, kind, current)
        } catch (failure: Exception) {
            unreadable(player, failure)
            return
        }
        refreshWorn(player)
        openManagement(player)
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
        val anchor = runCatching { displays.place(block, surface, kind, player.location.yaw) }.getOrElse {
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
        placed[player.uniqueId] = anchor
        targets[anchor.hitbox.entityId] = player.uniqueId
        if (fromWorn) refreshWorn(player)
        notice(player, "ПКМ — открыть · Shift + ПКМ — забрать", NamedTextColor.GRAY)
    }

    private fun openStorage(player: Player, ground: Boolean): Boolean {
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
                valid = { canUse(player) && (!ground || placed[player.uniqueId]?.inReach(player) == true) },
                canDeposit = items::canDeposit,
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

    @EventHandler(priority = EventPriority.HIGHEST)
    fun onHandUse(event: PlayerInteractEvent) {
        val player = event.player
        if (event.hand != EquipmentSlot.HAND || !canUse(player)) return
        if (event.action == Action.RIGHT_CLICK_AIR) {
            if (heldKind(player) == null) return
            event.setUseItemInHand(Event.Result.DENY)
            ArcMenus.beginDialogFlow(player)
            openManagement(player)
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
        if (event.hand != EquipmentSlot.HAND || !canUse(event.player)) return
        if (owner != event.player.uniqueId) {
            notice(event.player, "Этот рюкзак принадлежит другому игроку.")
            return
        }
        val anchor = placed[owner]?.takeIf { it.hitbox === event.rightClicked && it.inReach(event.player) } ?: return
        if (!anchor.stillSupported()) {
            storage.close(event.player)
            removePlacement(owner)
            notice(event.player, "Рюкзак можно забрать через меню «Рюкзак».")
        } else if (event.player.isSneaking) take(event.player, ground = true)
        else openStorage(event.player, ground = true)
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
        storage.close(event.player)
        removePlacement(event.player.uniqueId)
        displays.wear(event.player, null, BackpackPosition.BACK)
        slots.quit(event.player)
    }

    @EventHandler(priority = EventPriority.MONITOR)
    fun onDeath(event: PlayerDeathEvent) {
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

    private fun refreshWorn(player: Player) {
        val kind = if (canUse(player)) items.kind(slots.get(player)?.worn) else null
        displays.wear(player, kind, if (kind == null) BackpackPosition.BACK else BackpackPosition.forPlayer(player))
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

internal fun PlayerInteractEvent.acceptsBackpackPlacement(fromWorn: Boolean): Boolean =
    hand == EquipmentSlot.HAND && action == Action.RIGHT_CLICK_BLOCK && player.isSneaking && blockFace == BlockFace.UP &&
        useInteractedBlock() != Event.Result.DENY &&
        // An empty-hand event may already deny item use. Its block-use result still gates placement.
        (if (fromWorn) item?.isEmpty != false else useItemInHand() != Event.Result.DENY)
