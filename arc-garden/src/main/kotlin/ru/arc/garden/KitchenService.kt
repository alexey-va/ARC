package ru.arc.garden

import dev.lone.itemsadder.api.Events.FurnitureBreakEvent
import dev.lone.itemsadder.api.Events.FurnitureInteractEvent
import io.papermc.paper.event.player.PrePlayerAttackEntityEvent
import net.kyori.adventure.text.Component
import net.kyori.adventure.text.format.TextColor
import org.bukkit.Bukkit
import org.bukkit.GameMode
import org.bukkit.Location
import org.bukkit.Material
import org.bukkit.Sound
import org.bukkit.World
import org.bukkit.attribute.Attribute
import org.bukkit.entity.Entity
import org.bukkit.entity.Interaction
import org.bukkit.entity.ItemDisplay
import org.bukkit.entity.Player
import org.bukkit.event.EventHandler
import org.bukkit.event.EventPriority
import org.bukkit.event.Listener
import org.bukkit.event.player.PlayerChangedWorldEvent
import org.bukkit.event.player.PlayerInteractAtEntityEvent
import org.bukkit.event.player.PlayerInteractEntityEvent
import org.bukkit.event.player.PlayerQuitEvent
import org.bukkit.event.world.EntitiesLoadEvent
import org.bukkit.event.world.EntitiesUnloadEvent
import org.bukkit.inventory.EquipmentSlot
import org.bukkit.inventory.ItemStack
import ru.arc.core.BudgetedTaskQueue
import ru.arc.paper.display.PaperPacketDisplays
import java.util.UUID

private const val GREEN = 0xA7E591
private const val GOLD = 0xFFDB87
private const val WARM = 0xF9E8D0

/** Only an active station owns a scene. Inventory is never escrowed in a task or an unloaded entity. */
internal class KitchenService(
    private val book: GardenJournal, private val displays: PaperPacketDisplays?,
    private val clock: () -> Long = System::currentTimeMillis,
) : Listener, AutoCloseable {
    // A use packet and its follow-up swing may straddle a tick boundary above an IA hitbox.
    private val clicks = GardenClicks(guardTicks = 3)
    private val active = mutableMapOf<UUID, Counter>()
    private val worktops = mutableMapOf<BrewCell, KitchenWorktop>()
    private val surfaces = mutableMapOf<UUID, Counter>()

    private inner class Counter(val root: KitchenRoot, val order: KitchenOrder) {
        private var surface: Interaction? = null
        var scene: KitchenScene? = null
        var batch: KitchenBatch? = null
        var touched = clock()
        var items = emptyList<ItemStack>()
        var announced = false

        fun save(next: KitchenBatch): Boolean {
            if (!order.creative && !root.write(next)) return false
            batch = next
            return true
        }

        fun accent() {
            if (root is KitchenWorktop) root.module.accent() else scene?.accent()
        }

        // The client sends no use packet for an empty hand pointed at air above a barrier.
        // Expose a temporary target at the food, without modifying IA or persisting extra entities.
        fun showSurface() {
            if (surface?.isValid == true) return
            surface?.let { surfaces.remove(it.uniqueId) }
            val station = order.station
            val top = root.location.add(0.0, .98, 0.0)
            surface = top.world.spawn(top, Interaction::class.java) {
                it.isPersistent = false
                it.interactionWidth = if (station == KitchenStation.GRILL) 1.15f else .98f
                it.interactionHeight = when (station) {
                    KitchenStation.POT -> .70f
                    KitchenStation.GRILL -> 1.15f
                    KitchenStation.TABLE -> .32f
                }
                it.isResponsive = true
            }.takeIf { it.isValid }?.also { surfaces[it.uniqueId] = this }
        }

        fun hide() {
            surface?.let { surfaces.remove(it.uniqueId); it.remove() }
            surface = null
            scene?.close()
            scene = null
        }
    }

    fun attach(module: BrewModule) {
        val station = module.type.kitchen ?: return
        val current = worktops[module.cell]
        if (current?.module === module) return
        if (current != null) detach(current.module)
        val root = KitchenWorktop(module)
        worktops[module.cell] = root
        if (root.uniqueId !in active) restore(root, station)
    }

    fun detach(module: BrewModule) {
        val root = worktop(module) ?: return
        worktops.remove(module.cell)
        if (active[root.uniqueId]?.root === root) release(root)
    }

    private fun worktop(module: BrewModule) = worktops[module.cell]?.takeIf { it.module === module }

    fun occupied(module: BrewModule): Boolean {
        val root = worktop(module) ?: return false
        return root.uniqueId in active || root.stored() != null
    }

    fun useBuiltIn(player: Player, module: BrewModule) {
        val station = module.type.kitchen ?: return
        val root = worktop(module) ?: return
        val current = active[root.uniqueId]
        if (current != null && current.root !== root) return hint(player, "Проверьте установку модуля.")
        use(player, root, station)
    }

    fun view(module: BrewModule, now: Long): BrewDishView? {
        val root = worktop(module) ?: return null
        val counter = active[root.uniqueId]?.takeIf { it.root === root } ?: return null
        val batch = counter.batch
        return BrewDishView(
            batch?.recipe?.ingredients ?: counter.order.ids, batch?.recipe ?: counter.order.recipe,
            batch?.progress(now) ?: -1.0, batch?.beat(now)?.side?.toInt(),
        )
    }

    // A restart can leave some chunks loaded before our listener was registered.
    fun open(world: World, work: BudgetedTaskQueue) {
        val chunks = world.loadedChunks.iterator()
        if (chunks.hasNext()) work.submit({ Bukkit.getWorld(world.uid) === world }) {
            val chunk = chunks.next()
            if (chunk.isLoaded && chunk.isEntitiesLoaded) {
                for (root in chunk.entities) if (root is ItemDisplay && root.uniqueId !in active) restore(KitchenFurniture(root))
            }
            !chunks.hasNext()
        }
    }

    private fun restore(root: KitchenRoot, station: KitchenStation? = null): Counter? {
        val paid = root.stored()?.let(KitchenBatch::read) ?: return null
        if (station != null && paid.recipe.station != station) return null
        val counter = Counter(root, KitchenOrder(paid.owner, paid.recipe.station, false))
        counter.batch = paid
        counter.announced = paid.left(clock()) == 0L
        active[root.uniqueId] = counter
        return counter
    }

    @EventHandler(priority = EventPriority.MONITOR)
    fun loaded(event: EntitiesLoadEvent) {
        if (!gardenWorld(event.world)) return
        for (root in event.entities) if (root is ItemDisplay && root.uniqueId !in active) restore(KitchenFurniture(root))
    }

    @EventHandler
    fun unloaded(event: EntitiesUnloadEvent) {
        if (active.isEmpty()) return
        for (root in event.entities) active.remove(root.uniqueId)?.hide()
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    fun touch(event: PlayerInteractEntityEvent) = touchSurface(event)

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    fun touchAt(event: PlayerInteractAtEntityEvent) = touchSurface(event)

    private fun touchSurface(event: PlayerInteractEntityEvent) {
        if (event.rightClicked !is Interaction) return
        val counter = surfaces[event.rightClicked.uniqueId] ?: return
        event.isCancelled = true
        if (event.hand == EquipmentSlot.HAND) use(event.player, counter.root, counter.order.station)
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    fun hit(event: PrePlayerAttackEntityEvent) {
        if (event.attacked !is Interaction) return
        val counter = surfaces[event.attacked.uniqueId] ?: return
        event.isCancelled = true
        use(event.player, counter.root, counter.order.station)
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    fun interact(event: FurnitureInteractEvent) {
        val station = KitchenStation.entries.find { it.furnitureId == event.namespacedID } ?: return
        val root = event.furniture?.entity ?: return
        val player = event.player
        if (!gardenWorld(root.world)) return
        event.isCancelled = true
        use(player, KitchenFurniture(root), station)
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    fun strike(event: FurnitureBreakEvent) {
        val station = KitchenStation.entries.find { it.furnitureId == event.namespacedID } ?: return
        val root = event.furniture?.entity ?: return
        val player = event.player
        if (!gardenWorld(root.world)) return
        if (aim(player, root, station, true)) event.isCancelled = true
    }

    fun aim(player: Player, root: Entity, station: KitchenStation, left: Boolean): Boolean {
        if (clicks.recent(player.uniqueId, Bukkit.getCurrentTick())) return true
        // Idle decorations still break normally. A serving cannot be destroyed by attacking the model.
        val furniture = KitchenFurniture(root)
        if (left && root.uniqueId !in active && furniture.stored() == null &&
            KitchenReceipt.read(player, root.uniqueId) == null && KitchenFood.read(player.inventory.itemInMainHand) == null) return false
        use(player, furniture, station)
        return true
    }

    private fun allowed(player: Player, root: KitchenRoot): Boolean {
        val at = root.location
        if (!player.isOnline || player.isDead || !root.isValid || player.world !== at.world || !gardenWorld(player.world) ||
            player.gameMode != GameMode.SURVIVAL && player.gameMode != GameMode.CREATIVE ||
            player.location.distanceSquared(at) > 36.0 || !GardenAccess.allowed(player, at)) return false
        return root !is KitchenWorktop || worktop(root.module) === root && !root.module.corrupt &&
            (!root.module.demo || player.gameMode == GameMode.CREATIVE) && player.world.worldBorder.isInside(at) &&
            GardenAccess.allowed(player, at.clone().add(.0, 1.0, .0))
    }

    fun neighbours(player: Player, at: Location) = kitchenNeighbours(player, at,
        installed = { worktops[it]?.uniqueId }, cooking = { active[it]?.batch })

    private fun use(player: Player, root: KitchenRoot, station: KitchenStation) {
        if (!clicks.begin(player.uniqueId, Bukkit.getCurrentTick())) return
        if (!allowed(player, root)) return hint(player, "Проверьте расстояние и право строить здесь.")
        var current = active[root.uniqueId] ?: restore(root, station)
        // The entity and the inventory can be checkpointed in either order. The chef's receipt
        // accompanies the inventory and authorizes exactly one serving at this particular station.
        val paid = current?.batch
        if (current?.order?.creative != true && (current == null || paid?.owner == player.uniqueId)) {
            val receipt = KitchenReceipt.read(player, root.uniqueId)
            if (paid != null && receipt == null) {
                if (!root.write(null)) return storageFailure(player)
                release(root)
                return hint(player, "У этой порции уже нет заказа.")
            }
            if (receipt != null && receipt.recipe.station == station &&
                (paid == null || receipt.start != paid.start || receipt.recipe != paid.recipe)) {
                if (!root.write(receipt)) return storageFailure(player)
                release(root)
                current = restore(root, station)
            } else if (receipt != null && paid != null && paid != receipt &&
                receipt.start == paid.start && receipt.recipe == paid.recipe) {
                // A restart may have saved the inventory and the matching root on different beats.
                val latest = paid.copy(stirred = paid.stirred || receipt.stirred, hits = paid.hits or receipt.hits)
                if (paid != latest && !current.save(latest)) return storageFailure(player)
                if (receipt != latest) KitchenReceipt.save(player, root.uniqueId, latest)
            }
        }
        if (current == null && root.stored() != null)
            return hint(player, "Не удалось прочитать заказ. Позовите администратора.")
        if (current?.batch != null) return cook(player, current)
        if (current != null && current.order.owner != player.uniqueId)
            return hint(player, "Здесь уже выбирают продукты.")
        val inventory = player.inventory
        val hand = inventory.itemInMainHand
        val creative = player.gameMode == GameMode.CREATIVE
        if (current != null && (creative != current.order.creative || (hand.type.isAir && player.isSneaking))) {
            release(root)
            return hint(player, "Выбор сброшен · Продукты остались у вас", GREEN)
        }
        if (hand.type.isAir) {
            if (current == null && player.isSneaking && neighbours(player, root.location)) return
            if (current?.order?.recipe == null)
                return book.kitchen(player, station, current?.order?.ids.orEmpty(), builtIn = root is KitchenWorktop)
            return start(player, current)
        }
        val ingredient = KitchenFood.read(hand)
            ?: return hint(player, "Возьмите продукт или откройте рецепты пустой рукой.")
        val counter = current ?: Counter(root, KitchenOrder(player.uniqueId, station, creative))
        val choice = KitchenChoice(ingredient.id, inventory.heldItemSlot, hand.asOne())
        if (station.matches(counter.order.ids + choice.id).isEmpty()) {
            val other = KitchenRecipe.entries.filter { choice.id in it.ingredients }.map { it.station.title }.distinct()
            val message = if (station.title in other) "Не подходит к выбранным продуктам"
            else if (other.isEmpty()) "Пока нет рецепта" else other.joinToString(" или ")
            return hint(player, "${kitchenLabel(choice.id)} · $message")
        }
        if (ingredient.trophyMm == null) return add(player, counter, choice)
        book.trophy(player, ingredient) {
            val live = active[root.uniqueId]
            if (!allowed(player, root) || live !== current || counter.batch != null ||
                root.stored() != null || creative != (player.gameMode == GameMode.CREATIVE) ||
                inventory.heldItemSlot != choice.slot || !inventory.itemInMainHand.isSimilar(choice.item)) {
                hint(player, "Выбор изменился · Снова укажите рыбу.")
            } else add(player, counter, choice)
        }
    }

    private fun add(player: Player, counter: Counter, choice: KitchenChoice) {
        val order = counter.order
        if (!order.add(choice)) return hint(player, "Оставьте каждый продукт в своей ячейке.")
        // One unpaid preview per cook. Bringing the same tomato to the neighbouring table frees the first.
        active.values.firstOrNull {
            it !== counter && it.order.owner == order.owner && (it.batch == null || it.order.creative)
        }?.let { release(it.root) }
        active[counter.root.uniqueId] = counter
        counter.touched = clock()
        counter.items = order.choices.map { it.item }
        player.playSound(player.location, Sound.ITEM_BUNDLE_INSERT, .6f, .8f + order.choices.size * .15f)
        val ready = order.recipe
        if (ready != null) return hint(player, "${ready.title} · Начать пустой рукой", GREEN, action = true)
        val missing = order.matches.map { recipe ->
            (recipe.ingredients - order.ids.toSet()).joinToString(" + ", transform = ::kitchenLabel)
        }.joinToString(" или ")
        hint(player, "Добавьте · $missing", GOLD)
    }

    private fun start(player: Player, counter: Counter) {
        val order = counter.order
        val recipe = order.recipe ?: return
        val inventory = player.inventory
        val after = order.debit(inventory.storageContents)
        if (after == null) {
            release(counter.root)
            return hint(player, "Состав изменился · Выберите продукты заново.")
        }
        val next = KitchenBatch(order.owner, recipe, clock())
        if (!counter.save(next)) return storageFailure(player)
        if (!order.creative) {
            try {
                KitchenReceipt.save(player, counter.root.uniqueId, next)
                inventory.storageContents = after
            } catch (failure: RuntimeException) {
                KitchenReceipt.remove(player, counter.root.uniqueId)
                counter.root.write(null)
                counter.batch = null
                throw failure
            }
        }
        counter.accent()
        val mode = if (order.creative) " · Проба без выдачи" else ""
        hint(player, "${recipe.title} · ${recipe.station.seconds} с$mode", GOLD)
    }

    private fun cook(player: Player, counter: Counter) {
        val batch = counter.batch ?: return
        val now = clock()
        val station = batch.recipe.station
        val inventory = player.inventory
        val hand = inventory.itemInMainHand
        if (batch.left(now) > 0) {
            val beat = if (hand.type.isAir && batch.owner == player.uniqueId) batch.beat(now) else null
            val target = beat?.let { counter.scene?.target(it) }
            val hit = target != null && kitchenOnTarget(player.eyeLocation, target,
                player.getAttribute(Attribute.BLOCK_INTERACTION_RANGE)?.value ?: .0) &&
                GardenAccess.allowed(player, target) && kitchenClear(player.eyeLocation, target)
            val stirred = if (hand.type.isAir) batch.stir(now) else batch
            val next = if (hit) stirred.hit(player.uniqueId, now, requireNotNull(beat)) else stirred
            if (next != batch) {
                if (!counter.save(next)) return storageFailure(player)
                if (!counter.order.creative && player.uniqueId == batch.owner)
                    KitchenReceipt.save(player, counter.root.uniqueId, next)
                if (hit) {
                    counter.scene?.clearMark()
                    player.playSound(requireNotNull(target), Sound.BLOCK_NOTE_BLOCK_CHIME, .65f, if (next.mastered) 1.8f else 1.35f)
                }
                counter.accent()
                val result = when {
                    next.mastered -> "★ Мастерская подача"
                    hit -> "Точно · 1 из 2"
                    else -> "Быстрее"
                }
                hint(player, "$result · Осталось ${next.left(now)} с", if (next.mastered) GOLD else GREEN)
            } else if (target != null) {
                hint(player, "Наведите на ромб · ${station.action}", GOLD, action = true)
            } else if (batch.canStir(now)) hint(player, "${station.action} пустой рукой", GOLD, action = true)
            else hint(player, "${batch.recipe.title} · ${batch.left(now)} с")
            return
        }
        if (!batch.canServe(player.uniqueId, now)) {
            if (batch.abandoned(now) && GardenAccess.allowedBreak(player, counter.root.location)) {
                if (!player.isSneaking || !hand.type.isAir) return hint(player, "Присядьте и нажмите пустой рукой, чтобы освободить место.")
                if (!counter.root.write(null)) return storageFailure(player)
                release(counter.root)
                return hint(player, "Место свободно · Заказ остался у повара.")
            }
            return hint(player, "Порцию заберёт повар.")
        }
        if (counter.order.creative) {
            release(counter.root)
            return hint(player, "Проба завершена · Продукты остались у вас", GREEN)
        }
        if (player.gameMode != GameMode.SURVIVAL) return hint(player, "Заберите порцию в режиме выживания.")
        val bowl = station == KitchenStation.POT
        if (bowl && hand.type != Material.BOWL) return hint(player, "Возьмите пустую миску", GOLD)
        if (!bowl && !hand.type.isAir) return hint(player, "Заберите пустой рукой", GOLD)
        val after = kitchenPortion(inventory.storageContents, inventory.heldItemSlot, bowl, batch.dish())
            ?: return hint(player, if (bowl && hand.hasItemMeta()) "Нужна обычная миска." else "Освободите ячейку · Порция подождёт.")
        if (!counter.root.write(null)) return storageFailure(player)
        inventory.storageContents = after
        KitchenReceipt.remove(player, counter.root.uniqueId)
        release(counter.root)
        KitchenReceipt.record(player, batch.recipe)
        player.playSound(player.location, Sound.ENTITY_ITEM_PICKUP, .8f, 1.15f)
        hint(player, "${batch.recipe.title} · Приятного аппетита!", GREEN)
    }

    fun tick() {
        val now = clock()
        val iterator = active.values.iterator()
        while (iterator.hasNext()) {
            val counter = iterator.next()
            val root = counter.root
            val batch = counter.batch
            val preview = batch == null || counter.order.creative
            if (!root.isValid || (preview && (now - counter.touched > 60_000L ||
                    Bukkit.getPlayer(counter.order.owner)?.let { it.world === root.location.world && it.location.distanceSquared(root.location) <= 64 } != true))) {
                counter.hide()
                iterator.remove()
                continue
            }
            val at = root.location
            if (at.getNearbyPlayers(22.0).isEmpty()) {
                counter.hide()
                continue
            }
            if (batch != null && !counter.announced && batch.left(now) == 0L) {
                counter.announced = true
                if (displays == null) at.world.playSound(at, Sound.BLOCK_NOTE_BLOCK_BELL, .7f, 1.4f)
            }
            if (root is KitchenFurniture) counter.showSurface()
            if (displays == null) continue
            val scene = counter.scene ?: KitchenScene(displays, root, counter.order.station).also { counter.scene = it }
            if (root is KitchenFurniture) {
                if (counter.items.isEmpty() && batch != null) counter.items = batch.recipe.ingredients.mapNotNull(KitchenFood::example)
                scene.update(counter.items, batch?.recipe ?: counter.order.recipe, batch?.progress(now) ?: -1.0, batch?.stirred == true)
            }
            val beat = batch?.beat(now)
            val chef = if (beat != null) Bukkit.getPlayer(counter.order.owner) else null
            if (beat != null && chef != null && allowed(chef, root)) scene.mark(chef, beat)
            else scene.clearMark()
        }
    }

    private fun hint(player: Player, text: String, rgb: Int = WARM, action: Boolean = false) {
        val prefix = if (action) GardenWaterCan.RMB.append(Component.space()) else Component.empty()
        player.sendActionBar(prefix.append(Component.text(text, TextColor.color(rgb))))
    }

    private fun storageFailure(player: Player) = hint(player, "Не удалось сохранить заказ · Попробуйте ещё раз.")

    private fun release(root: KitchenRoot) { active.remove(root.uniqueId)?.hide() }

    @EventHandler
    fun quit(event: PlayerQuitEvent) = leave(event.player)

    @EventHandler
    fun changed(event: PlayerChangedWorldEvent) = leave(event.player)

    private fun leave(player: Player) {
        clicks.forget(player.uniqueId)
        active.values.filter { it.order.owner == player.uniqueId && (it.batch == null || it.order.creative) }
            .forEach { release(it.root) }
    }

    override fun close() {
        active.values.forEach { it.hide() }
        active.clear()
        worktops.clear()
    }
}
