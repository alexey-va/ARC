package ru.arc.weaving

import net.kyori.adventure.text.Component
import net.kyori.adventure.text.format.NamedTextColor
import org.bukkit.Bukkit
import org.bukkit.GameMode
import org.bukkit.Material
import org.bukkit.block.Barrel
import org.bukkit.block.Block
import org.bukkit.block.BlockFace
import org.bukkit.block.BlockSupport
import org.bukkit.block.Crafter
import org.bukkit.entity.Player
import org.bukkit.event.EventHandler
import org.bukkit.event.EventPriority
import org.bukkit.event.HandlerList
import org.bukkit.event.Listener
import org.bukkit.event.block.Action
import org.bukkit.event.block.BlockBreakEvent
import org.bukkit.event.block.BlockBurnEvent
import org.bukkit.event.block.BlockDropItemEvent
import org.bukkit.event.block.BlockExplodeEvent
import org.bukkit.event.block.BlockMultiPlaceEvent
import org.bukkit.event.block.BlockPistonExtendEvent
import org.bukkit.event.block.BlockPistonRetractEvent
import org.bukkit.event.block.BlockPlaceEvent
import org.bukkit.event.block.CrafterCraftEvent
import org.bukkit.event.entity.EntityChangeBlockEvent
import org.bukkit.event.entity.EntityExplodeEvent
import org.bukkit.event.inventory.CraftItemEvent
import org.bukkit.event.inventory.FurnaceBurnEvent
import org.bukkit.event.inventory.InventoryCloseEvent
import org.bukkit.event.inventory.InventoryMoveItemEvent
import org.bukkit.event.inventory.InventoryOpenEvent
import org.bukkit.event.inventory.InventoryType
import org.bukkit.event.inventory.PrepareItemCraftEvent
import org.bukkit.event.player.PlayerInteractEvent
import org.bukkit.event.world.ChunkLoadEvent
import org.bukkit.event.world.ChunkUnloadEvent
import org.bukkit.event.world.WorldUnloadEvent
import org.bukkit.inventory.EquipmentSlot
import org.bukkit.inventory.Inventory
import org.bukkit.plugin.Plugin
import org.bukkit.plugin.ServicePriority
import ru.arc.core.BudgetedTaskQueue
import ru.arc.core.LifecycleTaskScope
import ru.arc.paper.api.ArcBlockProtectionService
import ru.arc.protection.ContainerProtection
import ru.arc.ui.ControlIcons

/** Placement, inventory, saves and break drops are native. No virtual copy of a player's items exists. */
internal class CabinetStorage(
    private val plugin: Plugin,
    private val buildable: (Player, List<Block>) -> Boolean,
) : Listener, AutoCloseable {
    private val access = ContainerProtection()
    private val tasks = LifecycleTaskScope()
    private val work = BudgetedTaskQueue(tasks)
    private val areas = CabinetAreas()
    private data class Removal(val block: Block, val warning: String, val until: Long)
    private val removals = mutableMapOf<java.util.UUID, Removal>()
    private val seats = ThroneSeats(plugin, ::seatChanged)
    private fun seatChanged(base: Block) = views.seatChanged(base)
    private val music = CabinetMusic(plugin, tasks)
    private val organ = CabinetOrgan(tasks)
    private val views: CabinetViews = CabinetViews(plugin, work, areas, seats, access, buildable, ::clickRegent) { base ->
        music.stop(base)
        organ.stop(base)
        seats.remove(base)
    }

    fun start(giveRod: (Player, () -> Boolean) -> Unit) {
        seats.start()
        views.exhibits.start(giveRod)
        tasks.runTimer(1, 1, views.exhibits::tick)
        plugin.server.servicesManager.register(ArcBlockProtectionService::class.java, areas, plugin, ServicePriority.Normal)
        plugin.server.pluginManager.registerEvents(this, plugin)
        plugin.server.worlds.forEach { world -> world.loadedChunks.forEach(views::discover) }
        tasks.runTimer(10, 10, views::inspectOne)
        tasks.runTimer(5, 5, views::tickClocks)
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    fun place(event: BlockPlaceEvent) {
        if (!event.canBuild()) return
        val base = event.blockPlaced
        val player = event.player
        if (areas.overlaps(base) ||
            event is BlockMultiPlaceEvent && event.replacedBlockStates.any { areas.overlaps(it.block) }
        ) {
            event.isCancelled = true
            return player.hint("Здесь стоит мебель")
        }
        val design = Cabinet.from(event.itemInHand) ?: return
        val data = event.itemInHand.persistentDataContainer
        val product = ExhibitProduct.read(data)
        if (ExhibitProduct.marked(data) && (product == null || !design.makesProducts)) {
            event.isCancelled = true
            return player.hint("Не удалось прочитать чертёж изделия")
        }
        val site = CabinetSite(design, player.uniqueId, player.facing.oppositeFace, product)
        val barrel = base.getState(false) as? Barrel
        val issue = when {
            barrel == null || barrel.lootTable != null || !barrel.inventory.isEmpty -> "Нужна пустая бочка"
            base.y <= base.world.minHeight || base.y + site.height > base.world.maxHeight -> "Нужно место · ${design.space(product)}"
            else -> {
                val cells = site.area(base)
                when {
                    cells.any { !base.world.isChunkLoaded(it.x shr 4, it.z shr 4) } -> "Дождись загрузки площадки"
                    cells.any { !base.world.worldBorder.isInside(it.location.toCenterLocation()) } -> "Здесь проходит граница мира"
                    site.isVessel && !base.getRelative(BlockFace.DOWN).blockData.isFaceSturdy(BlockFace.UP, BlockSupport.FULL) ->
                        "Поставь сосуд на ровную поверхность"
                    cells.any { it.y == base.y && !it.getRelative(BlockFace.DOWN).isSolid } -> "Нужен сплошной пол по всей ширине"
                    cells.any { it != base && !it.type.isAir || areas.overlaps(it) } -> "Освободи место · ${design.space(product)}"
                    !buildable(player, cells) -> "Здесь нельзя поставить мебель"
                    else -> null
                }
            }
        }
        if (issue != null || barrel == null) {
            event.isCancelled = true
            return player.hint(issue ?: "Не удалось поставить мебель")
        }
        // getState(false) refers to the live tile in Paper's placement transaction. If a later
        // listener cancels, Paper discards that tile; next tick also removes the stale visual hint.
        site.mark(barrel)
        if (product == null) ExhibitSettings.copy(design, data, barrel.persistentDataContainer)
        barrel.customName(Component.text(product?.title ?: design.title))
        views.remember(base, site)
        tasks.runLater(1) {
            views.refresh(base)
            if (player.isOnline && base.world.isChunkLoaded(base.x shr 4, base.z shr 4) &&
                base.cabinetBarrel()?.let(CabinetSite::read) == site
            ) {
                if (product != null) return@runLater player.hint(product.title)
                val hint = design.prototype?.hint ?: when (design) {
                    Cabinet.GRAMOPHONE, Cabinet.ORGAN, Cabinet.LIBRARY, Cabinet.CLOCK ->
                        "ПКМ · Ящик   Shift + ПКМ пустой рукой · ${design.secondaryAction}"
                    Cabinet.THRONE -> "ПКМ по ящику · Открыть   По императору · Сесть"
                    else -> "ПКМ по ящику · Личное хранилище на 27 мест"
                }
                player.sendActionBar(ControlIcons.render(Component.text(hint, NamedTextColor.GOLD)))
            }
        }
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    fun use(event: PlayerInteractEvent) {
        val left = event.action == Action.LEFT_CLICK_BLOCK
        if (!left && event.action != Action.RIGHT_CLICK_BLOCK) return
        val base = event.clickedBlock ?: return
        val barrel = base.cabinetBarrel() ?: return
        val player = event.player
        val site = CabinetSite.read(barrel)
        if (site?.design?.exhibit != null) {
            if (left && player.isSneaking && player.uniqueId == site.owner) return
            event.isCancelled = true
            if (event.hand == EquipmentSlot.HAND) {
                views.refresh(base)
                views.exhibits.use(base, player, left)
            }
            return
        }
        if (left) return
        if (site == null || !allowed(player, base, site)) {
            event.isCancelled = true
            if (event.hand == EquipmentSlot.HAND) player.hint("Это личное хранилище")
            return
        }
        if (event.hand != EquipmentSlot.HAND || !player.inventory.itemInMainHand.isEmpty) return
        when {
            player.isSneaking && site.design.secondaryAction != null -> {
                event.isCancelled = true
                when (site.design) {
                    Cabinet.GRAMOPHONE -> music.toggle(player, barrel)
                    Cabinet.ORGAN -> player.hint(if (organ.toggle(base)) "Орган · Вечерний перезвон" else "Орган остановлен")
                    Cabinet.CLOCK -> player.hint("Время мира · " + dialTime(base.world.time))
                    Cabinet.LIBRARY -> {
                        val book = barrel.inventory.contents.firstOrNull { it?.type == Material.WRITTEN_BOOK }
                        if (book == null) player.hint("Положи подписанную книгу в ящик шкафа")
                        else player.openBook(book.clone())
                    }
                    else -> Unit
                }
            }
            site.design == Cabinet.THRONE && !player.isSneaking && event.blockFace == BlockFace.UP -> {
                event.isCancelled = true
                if (!seats.sit(player, base, site.facing)) player.hint("Сейчас сесть не получится")
            }
        }
    }

    // ArcCore already checked the live audience, reach and line of sight against the NPC.
    private fun clickRegent(player: Player, base: Block) {
        if (!base.world.isChunkLoaded(base.x shr 4, base.z shr 4)) return
        val site = base.cabinetBarrel()?.let(CabinetSite::read) ?: return
        if (site.design != Cabinet.THRONE) return
        if (!allowed(player, base, site)) return player.hint("Сесть может только владелец")
        if (!player.inventory.itemInMainHand.isEmpty || player.isSneaking) {
            return player.hint("Нажми ПКМ пустой рукой без Shift")
        }
        if (!seats.sit(player, base, site.facing)) player.hint("Сейчас сесть не получится")
    }

    private fun allowed(player: Player, base: Block, site: CabinetSite) =
        player.uniqueId == site.owner && player.isOnline && !player.isDead && player.gameMode != GameMode.SPECTATOR &&
            player.world == base.world && player.eyeLocation.distanceSquared(base.location.toCenterLocation()) <= 36.0 &&
            access.allows(player, base)

    private fun Inventory.cabinet(): Barrel? {
        if (type != InventoryType.BARREL) return null
        return (getHolder(false) as? Barrel)?.takeIf(CabinetSite::marked)
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    fun open(event: InventoryOpenEvent) {
        val barrel = event.inventory.cabinet() ?: return
        val player = event.player as? Player
        val site = CabinetSite.read(barrel)
        if (player == null || site == null || site.product != null || !allowed(player, barrel.block, site)) {
            event.isCancelled = true
            return
        }
        val base = barrel.block
        tasks.runLater(1) {
            if (!event.isCancelled) {
                music.stop(base)
                organ.stop(base)
                views.refresh(base)
            }
        }
    }

    @EventHandler(priority = EventPriority.MONITOR)
    fun close(event: InventoryCloseEvent) {
        val base = event.inventory.cabinet()?.block ?: return
        tasks.runLater(1) {
            views.refresh(base)
            views.exhibits.inventory(base)
        }
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    fun move(event: InventoryMoveItemEvent) {
        if (event.source.cabinet() != null || event.destination.cabinet() != null) event.isCancelled = true
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    fun protect(event: BlockBreakEvent) {
        val base = event.block
        val barrel = base.cabinetBarrel() ?: return
        val site = CabinetSite.read(barrel)
        val reason = when {
            site == null || !allowed(event.player, base, site) -> "Это личное хранилище"
            site.design.exhibit != null && !event.player.isSneaking -> "Чтобы снять, зажми Shift"
            seats.occupied(base) -> if (site.design == Cabinet.THRONE) "Сначала встань с трона" else "Место ещё занято"
            barrel.inventory.viewers.isNotEmpty() -> "Сначала закрой ящик"
            barrel.lootTable != null || !barrel.inventory.isEmpty -> "Сначала забери вещи из ящика"
            else -> {
                val warning = ExhibitSettings.resetWarning(site.design, barrel.persistentDataContainer,
                    event.isDropItems && event.player.gameMode != GameMode.CREATIVE) ?: return
                val id = event.player.uniqueId
                val now = Bukkit.getCurrentTick().toLong()
                val prior = removals.remove(id)
                if (prior?.block == base && prior.warning == warning && now <= prior.until) return
                val confirm = Removal(base, warning, now + 160)
                removals[id] = confirm
                tasks.runLater(161) { removals.remove(id, confirm) }
                "$warning · Сломай ещё раз с Shift для подтверждения"
            }
        }
        event.isCancelled = true
        event.player.hint(reason)
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    fun broken(event: BlockBreakEvent) {
        val base = event.block
        if (base.cabinetBarrel() != null) tasks.runLater(1) { views.refresh(base) }
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    fun drop(event: BlockDropItemEvent) {
        val barrel = event.blockState as? Barrel ?: return
        val site = CabinetSite.read(barrel) ?: return
        // Replace the single native drop. Never generate an extra drop on a suppressed or cancelled break.
        val drop = event.items.firstOrNull { it.itemStack.type == Material.BARREL } ?: return
        val kit = site.design.item(site.product)
        if (site.product == null && site.design.exhibit != null) {
            kit.editMeta { ExhibitSettings.copy(site.design, barrel.persistentDataContainer, it.persistentDataContainer) }
        }
        drop.itemStack = kit
    }

    // A cabinet kit still has the barrel material. Never spend one as fuel or a vanilla ingredient.
    @EventHandler(priority = EventPriority.HIGHEST)
    fun prepare(event: PrepareItemCraftEvent) {
        if (event.inventory.matrix.any { Cabinet.from(it) != null }) event.inventory.result = null
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    fun craft(event: CraftItemEvent) {
        if (event.inventory.matrix.any { Cabinet.from(it) != null }) event.isCancelled = true
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    fun automate(event: CrafterCraftEvent) {
        val crafter = event.block.getState(false) as? Crafter ?: return
        if (crafter.inventory.contents.any { Cabinet.from(it) != null }) event.isCancelled = true
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    fun fuel(event: FurnaceBurnEvent) {
        if (Cabinet.from(event.fuel) != null) event.isCancelled = true
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    fun burn(event: BlockBurnEvent) {
        if (event.block.cabinetBarrel() != null) event.isCancelled = true
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    fun replace(event: EntityChangeBlockEvent) {
        if (event.block.cabinetBarrel() != null || !event.to.isAir && areas.overlaps(event.block)) {
            event.isCancelled = true
        }
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    fun explode(event: EntityExplodeEvent) {
        event.blockList().removeIf { it.cabinetBarrel() != null }
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    fun explode(event: BlockExplodeEvent) {
        event.blockList().removeIf { it.cabinetBarrel() != null }
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    fun extend(event: BlockPistonExtendEvent) {
        if (areas.overlaps(event.block.getRelative(event.direction)) ||
            event.blocks.any { areas.overlaps(it.getRelative(event.direction)) }
        ) event.isCancelled = true
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    fun retract(event: BlockPistonRetractEvent) {
        if (event.blocks.any { areas.overlaps(it.getRelative(event.direction)) }) event.isCancelled = true
    }

    @EventHandler fun load(event: ChunkLoadEvent) = views.discover(event.chunk)

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    fun unload(event: ChunkUnloadEvent) = views.unload(event.chunk)

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    fun unload(event: WorldUnloadEvent) = views.unload(event.world)

    private fun Player.hint(message: String) = sendActionBar(Component.text(message, NamedTextColor.GOLD))

    override fun close() {
        plugin.server.servicesManager.unregister(ArcBlockProtectionService::class.java, areas)
        HandlerList.unregisterAll(this)
        seats.close()
        music.close()
        organ.close()
        views.close()
        removals.clear()
        work.close()
        tasks.close()
    }
}
