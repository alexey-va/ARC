package ru.arc.garden

import io.papermc.paper.event.player.PlayerPickBlockEvent
import net.kyori.adventure.text.Component
import net.kyori.adventure.text.format.NamedTextColor
import net.kyori.adventure.text.format.TextDecoration
import org.bukkit.Bukkit
import org.bukkit.Chunk
import org.bukkit.GameMode
import org.bukkit.GameRules
import org.bukkit.Material
import org.bukkit.NamespacedKey
import org.bukkit.World
import org.bukkit.block.Barrel
import org.bukkit.block.Block
import org.bukkit.block.BlockFace
import org.bukkit.block.data.Directional
import org.bukkit.entity.Player
import org.bukkit.event.EventHandler
import org.bukkit.event.EventPriority
import org.bukkit.event.Listener
import org.bukkit.event.block.Action
import org.bukkit.event.block.BlockBreakEvent
import org.bukkit.event.block.BlockBurnEvent
import org.bukkit.event.block.BlockDropItemEvent
import org.bukkit.event.block.BlockExplodeEvent
import org.bukkit.event.block.BlockFertilizeEvent
import org.bukkit.event.block.BlockFormEvent
import org.bukkit.event.block.BlockFromToEvent
import org.bukkit.event.block.BlockGrowEvent
import org.bukkit.event.block.BlockIgniteEvent
import org.bukkit.event.block.BlockMultiPlaceEvent
import org.bukkit.event.block.BlockPistonExtendEvent
import org.bukkit.event.block.BlockPistonRetractEvent
import org.bukkit.event.block.BlockPlaceEvent
import org.bukkit.event.block.BlockSpreadEvent
import org.bukkit.event.entity.EntityChangeBlockEvent
import org.bukkit.event.entity.EntityExplodeEvent
import org.bukkit.event.inventory.InventoryClickEvent
import org.bukkit.event.inventory.InventoryDragEvent
import org.bukkit.event.inventory.InventoryMoveItemEvent
import org.bukkit.event.inventory.InventoryOpenEvent
import org.bukkit.event.inventory.InventoryType
import org.bukkit.event.player.PlayerBucketEmptyEvent
import org.bukkit.event.player.PlayerInteractEvent
import org.bukkit.event.world.ChunkLoadEvent
import org.bukkit.event.world.ChunkUnloadEvent
import org.bukkit.event.world.StructureGrowEvent
import org.bukkit.event.world.WorldUnloadEvent
import org.bukkit.inventory.EquipmentSlot
import org.bukkit.inventory.Inventory
import org.bukkit.inventory.ItemStack
import org.bukkit.persistence.PersistentDataContainer
import org.bukkit.persistence.PersistentDataType
import ru.arc.core.BudgetedTaskQueue
import java.util.UUID
import kotlin.math.roundToInt

/** Paper owns placement, item consumption and cancellation. The barrel is the durable station, not an inventory. */
internal class BrewBlocks(
    val added: (Block, BrewStation) -> Unit,
    val removed: (Block) -> Unit,
    val busy: (Block) -> Boolean,
    val use: (Player, Block) -> Unit,
) : Listener {
    var decorate: ((Player, Block) -> Unit)? = null

    private val known = mutableMapOf<Pair<UUID, Long>, MutableSet<Block>>()
    private val scanning = mutableSetOf<UUID>()
    private val scanned = mutableSetOf<UUID>()

    // Until the last loaded chunk has been indexed, use the tile itself even on an index miss.
    private fun idle() = known.isEmpty() && scanning.isEmpty() && scanned.isNotEmpty()

    private fun indexed(block: Block): Boolean {
        if (idle()) return false
        val world = block.world
        if (!gardenWorld(world)) return false
        val id = Chunk.getChunkKey(block.x shr 4, block.z shr 4)
        return world.uid !in scanned || (world.uid to id) in known
    }

    fun open(world: World, work: BudgetedTaskQueue) {
        if (!gardenWorld(world)) return
        if (!scanning.add(world.uid)) return
        scanned.remove(world.uid)
        val chunks = world.loadedChunks.iterator()
        if (!chunks.hasNext()) {
            scanning.remove(world.uid)
            scanned.add(world.uid)
            return
        }
        work.submit({ Bukkit.getWorld(world.uid) === world }) {
            val chunk = chunks.next()
            if (chunk.isLoaded) scan(chunk)
            val complete = !chunks.hasNext()
            if (complete) {
                scanning.remove(world.uid)
                scanned.add(world.uid)
            }
            complete
        }
    }

    private fun scan(chunk: Chunk) {
        if (!gardenWorld(chunk.world)) return
        for (tile in chunk.getTileEntities({ it.type == Material.BARREL }, false)) {
            if (tile is Barrel && marked(tile.persistentDataContainer)) register(tile.block, identify(tile.persistentDataContainer))
        }
    }

    private fun register(block: Block, station: BrewStation?) {
        val key = block.world.uid to block.chunk.chunkKey
        if (known.getOrPut(key) { mutableSetOf() }.add(block) && station != null) added(block, station)
    }

    @EventHandler(priority = EventPriority.MONITOR)
    fun loaded(event: ChunkLoadEvent) = scan(event.chunk)

    @EventHandler(priority = EventPriority.MONITOR)
    fun unload(event: ChunkUnloadEvent) {
        known.remove(event.world.uid to event.chunk.chunkKey)?.forEach(removed)
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    fun worldUnload(event: WorldUnloadEvent) {
        val world = event.world.uid
        scanning.remove(world)
        scanned.remove(world)
        for (key in known.keys.filter { it.first == world }) known.remove(key)?.forEach(removed)
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    fun place(event: BlockPlaceEvent) {
        val root = event.blockPlaced
        if (overStation(root) || event is BlockMultiPlaceEvent && event.replacedBlockStates.any { overStation(it.block) }) {
            event.isCancelled = true
            return hint(event.player, "Оставьте место над станком свободным.")
        }
        if (event.itemInHand.type != Material.BARREL) return
        val item = event.itemInHand.itemMeta.persistentDataContainer
        if (!marked(item) && !indexed(root)) return
        val barrel = root.state as? Barrel
        if (!marked(item) && barrel?.let { marked(it.persistentDataContainer) } != true) return
        val player = event.player
        val station = identify(item)
        val trial = player.gameMode == GameMode.CREATIVE
        val reason = when {
            !event.canBuild() || !allowed(player, root) || !GardenAccess.allowed(player, root.getRelative(BlockFace.DOWN).location) ->
                "Здесь нельзя поставить станок."
            station == null || barrel == null || marked(barrel.persistentDataContainer) || reservedBatch(item) ||
                !barrel.inventory.isEmpty -> "Проверьте предмет станка."
            item.has(DEMO) && !trial -> "Пробный станок доступен только в творческом режиме."
            !root.getRelative(BlockFace.DOWN).type.isSolid -> "Под станком нужна твёрдая опора."
            else -> null
        }
        if (reason != null) {
            event.isCancelled = true
            return hint(player, reason)
        }
        val tile = checkNotNull(barrel)
        val kind = checkNotNull(station)
        val fittings = KitchenFittings.read(item, kind)
        val wall = fittings.wall != KitchenWall.NONE
        if (wall && root.y >= root.world.maxHeight - 2) {
            event.isCancelled = true
            return hint(player, "Навесной модуль выше границы мира. Поставьте тумбу ниже.")
        }
        val above = root.getRelative(BlockFace.UP)
        val top = if (wall) above.getRelative(BlockFace.UP) else above
        if (wall && !GardenAccess.allowed(player, top.location)) {
            event.isCancelled = true
            return hint(player, "Здесь нет права поставить навесной модуль над тумбой.")
        }
        val occupied = if (!above.type.isAir) above else top
        if (!occupied.type.isAir) {
            event.isCancelled = true
            return player.sendActionBar(Component.text("Место над тумбой занято · ", NamedTextColor.GOLD)
                .append(Component.translatable(occupied.type.translationKey(), NamedTextColor.WHITE)))
        }
        // Looking straight up or down must not rotate the entire assembly onto its side.
        val direction = tile.blockData as Directional
        direction.facing = FACINGS[(player.location.yaw / 90f).roundToInt().mod(4)]
        tile.blockData = direction
        tile.persistentDataContainer.apply {
            set(KIND, PersistentDataType.STRING, kind.name)
            set(OWNER, PersistentDataType.STRING, player.uniqueId.toString())
            if (trial) set(DEMO, PersistentDataType.BYTE, 1.toByte())
            fittings.write(this)
        }
        if (!tile.update(false, false)) {
            event.isCancelled = true
            hint(player, "Не удалось поставить станок. Место уже занято.")
        }
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    fun placed(event: BlockPlaceEvent) {
        if (!event.canBuild() || event.itemInHand.type != Material.BARREL || !gardenWorld(event.blockPlaced.world)) return
        val station = station(event.blockPlaced) ?: return
        register(event.blockPlaced, station)
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    fun interact(event: PlayerInteractEvent) {
        if (event.action != Action.RIGHT_CLICK_BLOCK) return
        val block = event.clickedBlock ?: return
        val barrel = markedBarrel(block) ?: return
        val player = event.player
        val held = event.item?.type
        // Sneaking bypasses a container natively. Keep Paper's normal placement and rollback on a free face.
        if (player.isSneaking && held != null && !held.isAir && held.isBlock) return
        event.isCancelled = true
        if (event.hand != EquipmentSlot.HAND) return
        val data = barrel.persistentDataContainer
        val edit = decorate
        when {
            identify(data) == null -> hint(player, "Запись станка повреждена. Обратитесь к администратору.")
            !allowed(player, block) -> hint(player, "Проверьте расстояние и право строить здесь.")
            data.has(DEMO) && player.gameMode != GameMode.CREATIVE -> hint(player, "Это пробный станок для творческого режима.")
            edit != null && player.isSneaking && (held == null || held.isAir) &&
                player.inventory.itemInMainHand.type.isAir && owns(player, data) -> edit(player, block)
            else -> use(player, block)
        }
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    fun pick(event: PlayerPickBlockEvent) {
        if (markedBarrel(event.block) != null) event.isCancelled = true
    }

    private fun allowed(player: Player, root: Block, breaking: Boolean = false): Boolean {
        val world = root.world
        if (!gardenWorld(world) || world !== player.world || !player.isOnline || player.isDead ||
            player.gameMode != GameMode.SURVIVAL && player.gameMode != GameMode.CREATIVE ||
            root.y <= world.minHeight || root.y >= world.maxHeight - 1 ||
            player.location.distanceSquared(root.location.toCenterLocation()) > 36.0 ||
            !world.worldBorder.isInside(root.location.toCenterLocation())) return false
        fun cell(at: Block) = if (breaking) GardenAccess.allowedBreak(player, at.location) else GardenAccess.allowed(player, at.location)
        return cell(root) && cell(root.getRelative(BlockFace.UP))
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    fun breaking(event: BlockBreakEvent) {
        val block = event.block
        val player = event.player
        if (indexed(block) && support(block)) {
            event.isCancelled = true
            return hint(player, "Сперва уберите станок над этим блоком.")
        }
        val tile = markedBarrel(block) ?: return
        val data = tile.persistentDataContainer
        val trial = data.has(DEMO)
        val station = identify(data)
        val reason = when {
            station == null -> "Запись станка повреждена. Обратитесь к администратору."
            !allowed(player, block, breaking = true) -> "Здесь нельзя разобрать станок."
            !owns(player, data) -> "Разобрать станок может только его хозяин."
            KitchenFittings.read(data, station).wall != KitchenWall.NONE &&
                (block.y >= block.world.maxHeight - 2 || !GardenAccess.allowedBreak(player, block.getRelative(BlockFace.UP, 2).location)) ->
                "Нет права разобрать навесной модуль."
            reservedBatch(data) || busy(block) -> "Сначала завершите работу и заберите заказ."
            !tile.inventory.isEmpty -> "Внутри остались предметы. Обратитесь к администратору."
            !trial && player.gameMode != GameMode.SURVIVAL -> "Оплаченный станок можно забрать в режиме выживания."
            !trial && (!event.isDropItems || block.world.getGameRuleValue(GameRules.BLOCK_DROPS) != true) ->
                "Выпадение предметов отключено. Станок остался на месте."
            else -> null
        }
        if (reason != null) {
            event.isCancelled = true
            return hint(player, reason)
        }
        if (trial) event.isDropItems = false
        event.expToDrop = 0
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    fun broken(event: BlockBreakEvent) {
        val block = event.block
        if (markedBarrel(block) == null) return
        val key = block.world.uid to block.chunk.chunkKey
        val entries = known[key]
        entries?.remove(block)
        if (entries.isNullOrEmpty()) known.remove(key)
        removed(block)
    }

    /** Paper has already removed the block. Replace its one vanilla drop in place, never issue a second item. */
    @EventHandler(priority = EventPriority.HIGHEST)
    fun dropped(event: BlockDropItemEvent) {
        val data = (event.blockState as? Barrel)?.persistentDataContainer ?: return
        if (!marked(data)) return
        val kind = identify(data)
        val player = event.player
        val canReturn = !event.isCancelled && kind != null && !data.has(DEMO) && !reservedBatch(data) &&
            player.gameMode == GameMode.SURVIVAL && owns(player, data)
        var returned = false
        event.items.removeIf { entity ->
            if (entity.itemStack.type != Material.BARREL) return@removeIf false
            if (returned || !canReturn) return@removeIf true
            val station = checkNotNull(kind)
            entity.itemStack = create(station, false, KitchenFittings.read(data, station))
            entity.owner = player.uniqueId
            returned = true
            false
        }
    }

    private fun sealed(inventory: Inventory): Boolean {
        if (idle() || inventory.type != InventoryType.BARREL) return false
        val at = inventory.location ?: return false
        val world = at.world ?: return false
        if (!gardenWorld(world) || !world.isChunkLoaded(at.blockX shr 4, at.blockZ shr 4)) return false
        val block = at.block
        val entries = known[world.uid to Chunk.getChunkKey(at.blockX shr 4, at.blockZ shr 4)]
        if (entries?.contains(block) == true) return markedBarrel(block) != null
        return world.uid !in scanned && markedBarrel(block) != null
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    fun openInventory(event: InventoryOpenEvent) {
        if (sealed(event.inventory)) event.isCancelled = true
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    fun click(event: InventoryClickEvent) {
        if (sealed(event.view.topInventory)) event.isCancelled = true
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    fun drag(event: InventoryDragEvent) {
        if (sealed(event.view.topInventory)) event.isCancelled = true
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    fun move(event: InventoryMoveItemEvent) {
        if (idle()) return
        if (sealed(event.source) || sealed(event.destination)) event.isCancelled = true
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    fun piston(event: BlockPistonExtendEvent) {
        if (protected(event.block.getRelative(event.direction)) ||
            event.blocks.any { protected(it) || protected(it.getRelative(event.direction)) }) event.isCancelled = true
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    fun retract(event: BlockPistonRetractEvent) {
        if (event.blocks.any { protected(it) || protected(it.getRelative(event.direction)) }) event.isCancelled = true
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    fun explosion(event: EntityExplodeEvent) {
        if (!idle() && gardenWorld(event.location.world)) event.blockList().removeIf(::protected)
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    fun explosion(event: BlockExplodeEvent) {
        if (!idle() && gardenWorld(event.block.world)) event.blockList().removeIf(::protected)
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    fun burn(event: BlockBurnEvent) { if (protected(event.block)) event.isCancelled = true }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    fun entity(event: EntityChangeBlockEvent) { if (protected(event.block)) event.isCancelled = true }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    fun flow(event: BlockFromToEvent) {
        if (idle() || !gardenWorld(event.block.world)) return
        val to = event.toBlock
        if (overStation(to)) event.isCancelled = true
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    fun grow(event: BlockGrowEvent) { if (overStation(event.block)) event.isCancelled = true }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    fun form(event: BlockFormEvent) { if (overStation(event.block)) event.isCancelled = true }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    fun spread(event: BlockSpreadEvent) { if (overStation(event.block)) event.isCancelled = true }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    fun ignite(event: BlockIgniteEvent) { if (overStation(event.block)) event.isCancelled = true }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    fun empty(event: PlayerBucketEmptyEvent) { if (reserved(event.block)) event.isCancelled = true }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    fun grow(event: StructureGrowEvent) {
        if (!idle() && gardenWorld(event.world) && event.blocks.any { reserved(it.block) }) event.isCancelled = true
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    fun fertilize(event: BlockFertilizeEvent) {
        if (!idle() && gardenWorld(event.block.world) && event.blocks.any { reserved(it.block) }) event.isCancelled = true
    }

    private fun overStation(block: Block) = indexed(block) && upper(block)

    private fun reserved(block: Block) = indexed(block) && (markedBarrel(block) != null || upper(block))
    private fun protected(block: Block) = indexed(block) && (markedBarrel(block) != null || upper(block) || support(block))
    private fun support(block: Block) = block.y < block.world.maxHeight - 1 && markedBarrel(block.getRelative(BlockFace.UP)) != null
    private fun upper(block: Block): Boolean {
        if (block.y <= block.world.minHeight) return false
        if (markedBarrel(block.getRelative(BlockFace.DOWN)) != null) return true
        if (block.y <= block.world.minHeight + 1) return false
        // The owner can change a fitting in place. Resolve the third cell from live PDC, not the startup scan.
        val data = markedBarrel(block.getRelative(BlockFace.DOWN, 2))?.persistentDataContainer ?: return false
        val station = identify(data) ?: return false
        return KitchenFittings.read(data, station).wall != KitchenWall.NONE
    }

    private fun hint(player: Player, text: String) = player.sendActionBar(Component.text(text, NamedTextColor.GOLD))

    internal companion object {
        private val FACINGS = listOf(BlockFace.NORTH, BlockFace.EAST, BlockFace.SOUTH, BlockFace.WEST)
        private val KIND = NamespacedKey("arcgarden", "brew_station")
        private val OWNER = NamespacedKey("arcgarden", "brew_owner")
        private val DEMO = NamespacedKey("arcgarden", "brew_demo")
        private val MEAL = NamespacedKey("arcgarden", "meal")

        private fun reservedBatch(data: PersistentDataContainer) = data.has(brewBatchKey) || data.has(MEAL)
        private fun marked(data: PersistentDataContainer) = data.has(KIND) || reservedBatch(data)
        private fun owns(player: Player, data: PersistentDataContainer) = data.has(OWNER, PersistentDataType.STRING) &&
            data.get(OWNER, PersistentDataType.STRING) == player.uniqueId.toString()

        private fun markedBarrel(block: Block): Barrel? {
            if (!gardenWorld(block.world) || !block.world.isChunkLoaded(block.x shr 4, block.z shr 4) ||
                block.type != Material.BARREL) return null
            return (block.getState(false) as? Barrel)?.takeIf { marked(it.persistentDataContainer) }
        }

        private fun identify(data: PersistentDataContainer): BrewStation? {
            if (!data.has(KIND, PersistentDataType.STRING)) return null
            val name = data.get(KIND, PersistentDataType.STRING)
            return BrewStation.entries.firstOrNull { it.name == name }
        }

        fun station(block: Block): BrewStation? = markedBarrel(block)?.persistentDataContainer?.let(::identify)
        fun owns(player: Player, block: Block) = markedBarrel(block)?.persistentDataContainer?.let {
            identify(it) != null && owns(player, it)
        } == true
        fun demo(block: Block): Boolean = markedBarrel(block)?.persistentDataContainer?.has(DEMO) == true
        fun item(station: BrewStation) = create(station, false)
        fun demoItem(station: BrewStation) = create(station, true)

        private fun create(station: BrewStation, demo: Boolean, fittings: KitchenFittings = KitchenFittings()): ItemStack {
            val (icon, accent) = when (station) {
                BrewStation.KETTLE -> Material.CAULDRON to 0xffac69
                BrewStation.VAT -> Material.COMPOSTER to 0xb9d97a
                BrewStation.STILL -> Material.BREWING_STAND to 0x7adce6
                BrewStation.CASK -> Material.BARREL to 0xefc288
                BrewStation.HOB -> Material.SMOKER to 0xf6a778
                BrewStation.GRILL -> Material.CAMPFIRE to 0xff9560
                BrewStation.PREP -> Material.CRAFTING_TABLE to 0xb9d97a
                BrewStation.COUNTER -> Material.SPRUCE_SLAB to 0xe9c296
            }
            fun text(value: String, rgb: Int) = Component.text(value, net.kyori.adventure.text.format.TextColor.color(rgb))
                .decoration(TextDecoration.ITALIC, false)
            return ItemStack(Material.BARREL).apply {
                editMeta { meta ->
                    meta.itemModel = icon.key
                    meta.itemName(text(station.title, accent))
                    meta.lore(buildList {
                        if (demo) add(text("Пробная модель · Только в творческом режиме", 0xffbf72))
                        if (station.seconds > 0) add(text("${station.action} · ${station.seconds} с", 0xd7d8d1))
                        if (fittings.sink) add(text("Встроенная мойка", 0x7adce6))
                        if (fittings.wall != KitchenWall.NONE) add(text(fittings.wall.title, 0xefc288))
                        val height = if (fittings.wall == KitchenWall.NONE) "два" else "три"
                        add(text("Над полом нужны $height свободных блока.", 0xb9c4c6))
                        add(GardenWaterCan.RMB.append(text(when {
                            fittings.sink -> "  Открыть или закрыть кран"
                            station == BrewStation.COUNTER -> "  Осмотреть кухню"
                            else -> "  Работать у станка"
                        }, 0x9fe5bc)))
                        add(text("Присядьте и нажмите на тумбу пустой рукой.", 0xb9c4c6))
                    })
                    val data = meta.persistentDataContainer
                    data.set(KIND, PersistentDataType.STRING, station.name)
                    if (demo) data.set(DEMO, PersistentDataType.BYTE, 1.toByte())
                    fittings.write(data)
                }
            }
        }
    }
}
