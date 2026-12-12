package ru.arc.weaving

import dev.lone.itemsadder.api.CustomStack
import dev.lone.itemsadder.api.Events.CustomBlockBreakEvent
import dev.lone.itemsadder.api.Events.CustomBlockInteractEvent
import dev.lone.itemsadder.api.Events.CustomBlockPlaceEvent
import dev.lone.itemsadder.api.Events.ItemsAdderLoadDataEvent
import net.kyori.adventure.text.Component
import net.kyori.adventure.text.format.NamedTextColor
import org.bukkit.GameMode
import org.bukkit.Material
import org.bukkit.Sound
import org.bukkit.block.Block
import org.bukkit.entity.Player
import org.bukkit.event.EventHandler
import org.bukkit.event.EventPriority
import org.bukkit.event.HandlerList
import org.bukkit.event.Listener
import org.bukkit.event.block.Action
import org.bukkit.event.block.BlockMultiPlaceEvent
import org.bukkit.event.block.BlockPistonExtendEvent
import org.bukkit.event.block.BlockPistonRetractEvent
import org.bukkit.event.block.BlockPlaceEvent
import org.bukkit.event.entity.PlayerDeathEvent
import org.bukkit.event.player.PlayerChangedWorldEvent
import org.bukkit.event.player.PlayerInteractEvent
import org.bukkit.event.player.PlayerQuitEvent
import org.bukkit.event.world.ChunkLoadEvent
import org.bukkit.event.world.ChunkUnloadEvent
import org.bukkit.event.world.WorldUnloadEvent
import org.bukkit.inventory.EquipmentSlot
import org.bukkit.inventory.ItemStack
import org.bukkit.plugin.Plugin
import ru.arc.core.BudgetedTaskQueue
import ru.arc.core.LifecycleTaskScope
import ru.arc.itemcatalog.FurnitureRecipe
import java.util.UUID

/** Main-thread gameplay. ItemsAdder alone owns the real block, placement cost and native drops. */
internal class HomeLoom(
    private val plugin: Plugin,
    private val recipes: () -> Map<String, FurnitureRecipe>,
) : Listener, AutoCloseable {
    private class Session(val owner: UUID, val pattern: LoomPattern, val game: Weaving)
    private val sessions = mutableMapOf<Block, Session>()
    private val inputs = mutableSetOf<UUID>()
    private val tasks = LifecycleTaskScope()
    private val work = BudgetedTaskQueue(tasks)
    private val display = LoomDisplay(plugin, work)
    private val sites = LoomSites(plugin, work, display, ::stop)

    fun start() {
        plugin.server.pluginManager.registerEvents(this, plugin)
        plugin.server.worlds.forEach { world -> world.loadedChunks.forEach(sites::discover) }
        tasks.runTimer(2L, 2L) {
            inputs.clear()
            sites.inspectOne()
            if (sessions.isNotEmpty()) tick(plugin.server.currentTick)
        }
    }

    override fun close() {
        HandlerList.unregisterAll(this)
        display.close()
        work.close()
        tasks.close()
        sessions.clear()
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    fun check(event: CustomBlockPlaceEvent) {
        val type = LoomType.byId(event.namespacedID)
        if (type == null) {
            if (sites.occupied(event.block)) event.isCancelled = true
            return
        }
        val player = event.player
        val issue = if (!event.isCanBuild) "Здесь нельзя поставить станок"
            else sites.issue(player, event.block, player.facing.oppositeFace, type)
        if (issue != null) {
            event.isCancelled = true
            player.hint(issue)
        }
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    fun placed(event: CustomBlockPlaceEvent) {
        val type = LoomType.byId(event.namespacedID) ?: return
        if (!event.isCanBuild) return
        val base = event.block
        val player = event.player
        sites.place(base, player.facing.oppositeFace, type)
        // The enclosing native placement can still be rolled back by another listener.
        tasks.runLater(1) {
            val visible = sites.refresh(base)
            if (player.isOnline) {
                if (visible) player.hint("Нажми ПКМ по основанию станка с красителем")
                else sites.obstruction(base)?.let { player.hint(it) }
            }
        }
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    fun broken(event: CustomBlockBreakEvent) {
        val base = event.block
        if (base !in sites) return
        stop(base)
        tasks.runLater(1) { sites.refresh(base) }
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    fun protectSpace(event: BlockPlaceEvent) {
        val block = event.blockPlaced
        // ItemsAdder can also issue a native placement event for the anchor itself.
        if (sites.occupied(block) && block !in sites ||
            event is BlockMultiPlaceEvent && event.replacedBlockStates.any { sites.occupied(it.block) }
        ) {
            event.isCancelled = true
            event.player.hint("Здесь стоит ткацкий станок")
        }
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    fun extend(event: BlockPistonExtendEvent) {
        if (sites.occupied(event.block.getRelative(event.direction)) ||
            event.blocks.any { sites.occupied(it) || sites.occupied(it.getRelative(event.direction)) }
        ) event.isCancelled = true
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    fun retract(event: BlockPistonRetractEvent) {
        if (event.blocks.any { sites.occupied(it) || sites.occupied(it.getRelative(event.direction)) }) event.isCancelled = true
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    fun interact(event: CustomBlockInteractEvent) {
        if (event.action != Action.RIGHT_CLICK_BLOCK) return
        val type = LoomType.byId(event.namespacedID) ?: return
        event.isCancelled = true
        if (event.hand != EquipmentSlot.HAND) return
        val base = event.blockClicked
        interact(event.player, base, type)
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    fun interact(event: PlayerInteractEvent) {
        if (event.action != Action.RIGHT_CLICK_BLOCK) return
        val base = event.clickedBlock ?: return
        // IA's REAL placement uses mushroom block states. Avoid an IA lookup on unrelated clicks.
        val type = sites.type(base) ?: when (base.type) {
            Material.BROWN_MUSHROOM_BLOCK, Material.RED_MUSHROOM_BLOCK, Material.MUSHROOM_STEM ->
                sites.anchorType(base) ?: return
            else -> return
        }
        event.isCancelled = true
        if (event.hand == EquipmentSlot.HAND) interact(event.player, base, type)
    }

    private fun interact(player: Player, base: Block, type: LoomType) {
        // ItemsAdder can forward the native right-click as a second event.
        val id = player.uniqueId
        if (!inputs.add(id)) return
        val now = plugin.server.currentTick
        val session = sessions[base]
        if (session != null && session.owner != id) return player.hint("Станок занят")
        if (session?.game?.finished == true) return
        if (player.isSneaking && session != null) {
            stop(base)
            return player.hint("Ткачество отменено")
        }
        if (!player.inReach(base)) return stop(base)
        if (base !in sites) {
            sites.recover(player, base, type)?.let { return player.hint(it) }
        }
        if (!sites.usable(player, base) || sites.type(base) != type) {
            stop(base)
            return player.hint(sites.obstruction(base) ?: "Станок здесь недоступен")
        }
        if (session != null && (sessions[base] !== session || session.game.type != type)) return stop(base)
        if (session == null) {
            if (sessions.values.any { it.owner == id }) return player.hint("Заверши работу за другим станком")
            val pattern = LoomPattern.select(recipes(), player.inventory.itemInMainHand, type)
                ?: return player.hint("Возьми краситель или осколок аметиста")
            plan(player, pattern) ?: return
            val started = Session(id, pattern, Weaving(now, type))
            sessions[base] = started
            render(base, started, now)
            player.progress(started.game)
            player.playSound(base.location, Sound.UI_LOOM_SELECT_PATTERN, 0.6f, 0.9f)
            return
        }
        if (session.game.expired(now)) {
            stop(base)
            return player.hint("Начни плести заново")
        }
        val stroke = session.game.click(now, player.ping)
        when (stroke) {
            Weaving.Stroke.IGNORED -> return
            Weaving.Stroke.MISSED -> player.playSound(base.location, Sound.BLOCK_NOTE_BLOCK_BASS, 0.6f, 0.7f)
            Weaving.Stroke.HIT -> player.playSound(base.location, Sound.UI_LOOM_SELECT_PATTERN, 0.8f, 1f + session.game.progress * 0.1f)
            Weaving.Stroke.FINISHED -> {
                // All access, recipe and inventory checks and the sole swap run in this one Paper callback.
                val storage = plan(player, session.pattern) ?: return stop(base)
                if (sessions[base] !== session) return
                tasks.runLater(12) { if (sessions[base] === session) stop(base) }
                player.inventory.storageContents = storage
                player.hint("Ткань готова  × ${session.pattern.recipe.amount}", NamedTextColor.GREEN)
                player.playSound(base.location, Sound.UI_LOOM_TAKE_RESULT, 0.9f, 1.15f)
            }
        }
        render(base, session, now)
        if (!session.game.finished) player.progress(session.game, stroke == Weaving.Stroke.MISSED)
    }

    private fun plan(player: Player, pattern: LoomPattern): Array<ItemStack?>? {
        val recipe = pattern.recipe
        if (recipe.permission?.let { !player.hasPermission(it) } == true || recipes()[pattern.id] != pattern.unit) {
            player.hint("Рецепт недоступен")
            return null
        }
        val output = CustomStack.getInstance(pattern.id)?.itemStack
        if (output == null || output.isEmpty) {
            player.hint("Эта ткань пока недоступна")
            return null
        }
        when (val exchange = pattern.exchange(player.inventory.storageContents, output)) {
            is LoomPattern.Exchange.Ready -> return exchange.storage
            LoomPattern.Exchange.Missing -> {
                val pigment = if (pattern.pigment == Material.AMETHYST_SHARD) "Осколки аметиста" else "Краситель"
                player.hint("Нить × ${recipe.costs[0]}  ·  $pigment × ${recipe.costs[1]}")
            }
            LoomPattern.Exchange.Full -> player.hint("Освободи место для ткани")
        }
        return null
    }

    private fun tick(now: Int) {
        for ((base, session) in sessions.toMap()) {
            if (session.game.finished) continue
            val player = plugin.server.getPlayer(session.owner)
            if (player == null || !player.inReach(base) || session.game.expired(now) || sites.type(base) != session.game.type) {
                stop(base)
                continue
            }
            render(base, session, now)
            if (now % 20 < 2) player.progress(session.game)
        }
    }

    private fun render(base: Block, session: Session, now: Int) {
        val game = session.game
        display.update(base, session.pattern.color, game.progress, game.shuttle(now), game.target, game.type.radius, session.owner)
    }

    private fun Player.inReach(base: Block) = isOnline && !isDead && gameMode != GameMode.SPECTATOR &&
        world == base.world && eyeLocation.distanceSquared(base.location.toCenterLocation()) <= 36.0

    private fun Player.hint(text: String, color: NamedTextColor = NamedTextColor.GOLD) = sendActionBar(Component.text(text, color))

    private fun Player.progress(game: Weaving, missed: Boolean = false) = sendActionBar(
        Component.text(if (missed) "Мимо!  " else "", NamedTextColor.RED)
            .append(Component.text("${game.progress}/${game.type.goal}  ", NamedTextColor.GOLD))
            .append(Component.text("Челнок в зоне → ПКМ  ", NamedTextColor.WHITE))
            .append(Component.text("Shift+ПКМ — отмена", NamedTextColor.GRAY)),
    )

    private fun stop(base: Block) {
        val session = sessions.remove(base) ?: return
        display.update(base, null, 0, 0.0, 0.0, session.game.type.radius)
    }

    private fun leave(player: Player) {
        sessions.entries.firstOrNull { it.value.owner == player.uniqueId }?.key?.let(::stop)
        inputs.remove(player.uniqueId)
    }

    @EventHandler fun quit(event: PlayerQuitEvent) = leave(event.player)
    @EventHandler fun died(event: PlayerDeathEvent) = leave(event.entity)
    @EventHandler fun moved(event: PlayerChangedWorldEvent) = leave(event.player)
    @EventHandler fun load(event: ChunkLoadEvent) = sites.discover(event.chunk)
    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    fun unload(event: ChunkUnloadEvent) = sites.unload(event.chunk)
    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    fun unload(event: WorldUnloadEvent) = sites.unloadWorld(event.world)
    @EventHandler fun reload(event: ItemsAdderLoadDataEvent) {
        tasks.runSync { sessions.keys.toList().forEach(::stop) }
    }
}
