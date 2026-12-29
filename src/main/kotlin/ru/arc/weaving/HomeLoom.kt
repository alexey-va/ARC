package ru.arc.weaving

import dev.lone.itemsadder.api.CustomStack
import dev.lone.itemsadder.api.Events.CustomBlockBreakEvent
import dev.lone.itemsadder.api.Events.CustomBlockInteractEvent
import dev.lone.itemsadder.api.Events.CustomBlockPlaceEvent
import dev.lone.itemsadder.api.Events.ItemsAdderLoadDataEvent
import net.kyori.adventure.text.Component
import net.kyori.adventure.text.format.NamedTextColor
import org.bukkit.DyeColor
import org.bukkit.GameMode
import org.bukkit.Location
import org.bukkit.Material
import org.bukkit.Sound
import org.bukkit.block.Block
import org.bukkit.entity.Player
import org.bukkit.event.EventHandler
import org.bukkit.event.EventPriority
import org.bukkit.event.HandlerList
import org.bukkit.event.Listener
import org.bukkit.event.block.Action
import org.bukkit.event.block.BlockBreakEvent
import org.bukkit.event.block.BlockMultiPlaceEvent
import org.bukkit.event.block.BlockPistonExtendEvent
import org.bukkit.event.block.BlockPistonRetractEvent
import org.bukkit.event.block.BlockPlaceEvent
import org.bukkit.event.entity.PlayerDeathEvent
import org.bukkit.event.player.PlayerChangedWorldEvent
import org.bukkit.event.player.PlayerGameModeChangeEvent
import org.bukkit.event.player.PlayerInteractEvent
import org.bukkit.event.player.PlayerQuitEvent
import org.bukkit.event.world.ChunkLoadEvent
import org.bukkit.event.world.ChunkUnloadEvent
import org.bukkit.event.world.WorldUnloadEvent
import org.bukkit.inventory.EquipmentSlot
import org.bukkit.inventory.ItemStack
import org.bukkit.plugin.Plugin
import ru.arc.core.BudgetedTaskQueue
import ru.arc.paper.protection.PaperBlockProtection
import ru.arc.core.LifecycleTaskScope
import ru.arc.gui.ArcMenus
import ru.arc.itemcatalog.FurnitureRecipe
import ru.arc.itemcatalog.FurnitureRecipeBook
import ru.arc.itemcatalog.allowed
import ru.arc.onetime.OneTimeUseLedger
import ru.arc.onetime.UnavailableOneTimeUseLedger
import java.util.UUID

/** Main-thread gameplay. ItemsAdder alone owns the real block, placement cost and native drops. */
internal class HomeLoom(
    private val plugin: Plugin,
    private val book: () -> FurnitureRecipeBook,
    private val take: ((Player, String) -> Unit)? = null,
    museumLedger: OneTimeUseLedger = UnavailableOneTimeUseLedger,
    private val recipes: () -> Map<String, FurnitureRecipe>,
) : Listener, AutoCloseable {
    private class Session(
        val owner: UUID, val pattern: WorkshopPattern, val game: WorkshopMotion, val creative: Boolean,
        val skill: FurnitureSkill, val demonstration: Boolean,
    ) {
        val type get() = game.type
        var shown: WorkshopPose? = null
        var marked: WorkshopTarget? = null
        val glint = WorkshopGlint(workbench = true)
        var guidePoint: Location? = null
        var collecting = false
        var paid = false
        var offer: ItemStack? = null
        var lastRefusal: Int? = null
    }

    private var active = false
    private var generation = 0
    private val sessions = mutableMapOf<Block, Session>()
    private val inputs = mutableSetOf<UUID>()
    private val tasks = LifecycleTaskScope()
    private val work = BudgetedTaskQueue(tasks)
    private val museumRewards = MuseumRewards(museumLedger, tasks, plugin.logger)
    private val pendingRods = mutableSetOf<UUID>()
    private val display = LoomDisplay(plugin, work)
    private var pottery: PotteryStudio? = null
    private val sites = LoomSites(plugin, work, display, ::stop)

    fun pendingMuseumRewards() = museumRewards.drained()

    fun giveMuseumRod(player: Player, valid: () -> Boolean) {
        val owner = player.uniqueId
        if (!active || !valid() || !pendingRods.add(owner)) return
        museumRewards.collectRod(player) { active && valid() }.whenComplete { result, _ ->
            tasks.runSync {
                pendingRods.remove(owner)
                if (!active || !player.isOnline || result == MuseumRewards.Result.CANCELLED) return@runSync
                when (result) {
                    MuseumRewards.Result.RECEIVED -> {
                        player.hint("Удочка получена · К пруду — Shift + ПКМ по ведру", NamedTextColor.GREEN)
                        player.playSound(player.location, Sound.ENTITY_ITEM_PICKUP, .7f, 1.15f)
                    }
                    MuseumRewards.Result.FULL -> player.hint("Освободи место и нажми на удочку ещё раз")
                    MuseumRewards.Result.PRACTICE -> player.hint("Удочка уже получена · К пруду — Shift + ПКМ по ведру")
                    else -> player.hint("Не удалось подтвердить выдачу удочки")
                }
            }
        }
    }

    fun cabinetSpace(player: Player, cells: List<Block>) = sites.cabinetSpace(player, cells)

    fun start() {
        active = true
        display.listen(plugin, ::touch)
        plugin.server.pluginManager.registerEvents(this, plugin)
        plugin.server.worlds.forEach { world -> world.loadedChunks.forEach(sites::discover) }
        tasks.runTimer(2L, 2L) {
            inputs.clear()
            sites.inspectOne()
            if (sessions.isNotEmpty()) tick(plugin.server.currentTick)
        }
        PotteryStudio.prepare(plugin, work, tasks) { pottery = it }
    }

    override fun close() {
        active = false
        sessions.keys.toList().forEach(::stop)
        HandlerList.unregisterAll(this)
        pottery?.close()
        pottery = null
        display.close()
        work.close()
        tasks.close()
        sessions.clear()
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    fun check(event: CustomBlockPlaceEvent) {
        val type = LoomType.byId(event.namespacedID)
        if (type == null) {
            if (sites.occupied(event.block) || PaperBlockProtection.isProtected(event.block)) event.isCancelled = true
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
                if (visible) player.hint("ПКМ по основанию · Рецепты и материалы")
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
            event.player.hint("Здесь стоит станок")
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

    // A public practice control can sit inside the protected spawn. Never open the vanilla
    // crafting inventory or let a Creative left click break its single world-scene anchor.
    @EventHandler(priority = EventPriority.HIGHEST)
    fun museum(event: PlayerInteractEvent) {
        if (event.action != Action.RIGHT_CLICK_BLOCK && event.action != Action.LEFT_CLICK_BLOCK) return
        val base = event.clickedBlock ?: return
        if (!sites.restoreMuseum(base)) return
        event.isCancelled = true
        if (event.hand != EquipmentSlot.HAND) return
        interact(event.player, base, LoomType.ASSEMBLY)
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    fun protectMuseum(event: BlockBreakEvent) {
        if (MuseumBench.matches(event.block)) event.isCancelled = true
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    fun interact(event: PlayerInteractEvent) {
        if (event.action != Action.RIGHT_CLICK_BLOCK) return
        val base = event.clickedBlock ?: return
        if (sites.museum(base)) return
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
        val session = sessions[base]
        if (session != null && session.owner != id) return player.hint("Станок занят")
        if (session?.paid == true || session?.collecting == true) return
        if (player.isSneaking && session != null) {
            stop(base)
            return player.hint("Работа отменена. Материалы сохранены")
        }
        if (!player.inReach(base)) return stop(base)
        if (base !in sites) {
            sites.recover(player, base, type)?.let { return player.hint(it) }
        }
        if (!usable(player, base, type)) return
        if (session == null) {
            if (sessions.values.any { it.owner == id }) return player.hint("Заверши работу за другим станком")
            if (sites.museum(base)) {
                val skill = FurnitureSkills.read(player) ?: return player.hint("Мебельное дело загружается")
                val unit = recipes()[MuseumBench.CHAIR] ?: return player.hint("Чертёж загружается")
                val pattern = AssemblyPattern.create(MuseumBench.CHAIR, unit, ::registered)
                    ?: return player.hint("Чертёж пока недоступен")
                return startGame(player, base, type, pattern, skill)
            }
            return browse(player, base, type)
        }
        if (sessions[base] !== session) return
        if (session.offer != null) player.pickupHint(base)
        else if (session.game.hint.isNotEmpty()) player.progress(base, session.game)
    }

    private fun usable(player: Player, base: Block, type: LoomType): Boolean {
        if (!active || !player.inReach(base)) return false
        if (sites.type(base) != type || !sites.usable(player, base)) {
            player.hint(sites.obstruction(base) ?: "Станок здесь недоступен")
            return false
        }
        return true
    }

    /** Browsing never reserves a machine. Revalidate the visit when the player starts work. */
    private fun browse(player: Player, base: Block, type: LoomType) {
        val skill = FurnitureSkills.read(player) ?: return player.hint("Мебельное дело загружается. Попробуй чуть позже")
        val opened = generation
        val sameSite = sites.visit(base)
        fun valid(viewer: Player) = viewer === player && opened == generation && sameSite() && usable(viewer, base, type)
        if (type == LoomType.ASSEMBLY) {
            val creative = player.gameMode == GameMode.CREATIVE
            var selected = false
            val quickTake = take?.let { give ->
                { viewer: Player, id: String -> if (!selected && valid(viewer)) give(viewer, id) }
            }
            book().openAssembly(player, quickTake) { viewer, id, unit ->
                if (selected || !valid(viewer)) return@openAssembly
                selected = true
                viewer.closeInventory()
                // Inventory close listeners can modify the inventory, player, or station.
                if (!valid(viewer)) return@openAssembly
                if (creative != (viewer.gameMode == GameMode.CREATIVE)) {
                    return@openAssembly viewer.hint("Режим изменился. Открой верстак заново")
                }
                val pattern = AssemblyPattern.create(id, unit, ::registered)
                    ?: return@openAssembly viewer.hint("Чертёж пока недоступен")
                startGame(viewer, base, type, pattern, skill)
            }
            return
        }
        fun detail(viewer: Player, pattern: LoomPattern) {
            if (!valid(viewer)) return
            val creative = viewer.gameMode == GameMode.CREATIVE
            val screen = WorkshopDialogs.recipe(
                type, pattern, viewer.inventory.storageContents, output(pattern), creative, skill,
            ) { clicker ->
                if (!valid(clicker)) return@recipe
                if (creative != (clicker.gameMode == GameMode.CREATIVE)) detail(clicker, pattern)
                else startGame(clicker, base, type, pattern, skill)
            }
            ArcMenus.openDialog(viewer, screen, preferBackFooter = type.isTextile,
                closeButton = null, reopen = null, onDismiss = {})
        }
        fun catalog() {
            if (!valid(player)) return
            val patterns = LoomPattern.available(recipes(), type).filter { it.allowed(player) }
            if (patterns.isEmpty()) return player.hint("Рецепты пока недоступны. Попробуй чуть позже")
            if (!type.isTextile) return detail(player, patterns.single())
            val screen = WorkshopDialogs.fabrics(
                type, patterns, player.inventory.storageContents, player.gameMode == GameMode.CREATIVE, skill, ::detail,
            )
            ArcMenus.openDialog(player, screen, reopen = ::catalog)
        }
        ArcMenus.beginDialogFlow(player)
        catalog()
    }

    private fun startGame(player: Player, base: Block, type: LoomType, pattern: WorkshopPattern, skill: FurnitureSkill) {
        val id = player.uniqueId
        if (base in sessions || sessions.values.any { it.owner == id }) return player.hint("Станок уже занят")
        val item = output(pattern) ?: return player.hint("Изделие пока недоступно")
        val demonstration = sites.museum(base)
        if (!demonstration) plan(player, pattern, item, skill) ?: return
        else if (pattern !is AssemblyPattern || pattern.id != MuseumBench.CHAIR || !MuseumBench.matches(base)) return
        val motion = WorkshopMotion(type, plugin.server.currentTick, assemblyId = (pattern as? AssemblyPattern)?.id)
        val session = Session(id, pattern, motion, player.gameMode == GameMode.CREATIVE, skill, demonstration)
        sessions[base] = session
        render(player, base, session, forceHint = true)
        player.playSound(base.location, Sound.UI_LOOM_SELECT_PATTERN, 0.6f, 0.9f)
    }

    private fun touch(player: Player, base: Block, point: WorkshopTarget) {
        val session = sessions[base] ?: return
        if (session.owner != player.uniqueId || session.paid || session.collecting) return
        if (player.isSneaking || !usable(player, base, session.type)) {
            stop(base)
            return player.hint("Работа отменена. Материалы сохранены")
        }
        if (sessions[base] !== session) return
        if (point == AssemblyBench.pickup) {
            if (session.offer == null || !session.game.finished || session.game.expired(plugin.server.currentTick)) return
            complete(player, base, session)
            return
        }
        val sound = when (session.game.touch(point, plugin.server.currentTick) ?: return) {
            WorkshopMotion.Sound.THREAD -> Sound.UI_LOOM_SELECT_PATTERN
            WorkshopMotion.Sound.SHUTTLE -> Sound.BLOCK_BAMBOO_WOOD_STEP
            WorkshopMotion.Sound.BEAT -> Sound.BLOCK_WOOD_PLACE
            WorkshopMotion.Sound.PEDAL -> Sound.BLOCK_WOODEN_PRESSURE_PLATE_CLICK_ON
            WorkshopMotion.Sound.PUNCH -> Sound.BLOCK_TRIPWIRE_CLICK_ON
            WorkshopMotion.Sound.TURN -> Sound.BLOCK_GRINDSTONE_USE
            WorkshopMotion.Sound.SLIP -> Sound.BLOCK_NOTE_BLOCK_BASS
            WorkshopMotion.Sound.CLAMP -> Sound.BLOCK_WOODEN_TRAPDOOR_CLOSE
            WorkshopMotion.Sound.PLANE -> Sound.ITEM_AXE_STRIP
            WorkshopMotion.Sound.PRESS -> if (session.game.pose.progress == 0) Sound.BLOCK_PISTON_EXTEND else Sound.BLOCK_PISTON_CONTRACT
        }
        player.playSound(base.location, sound, 0.55f, 1.15f)
        render(player, base, session, forceHint = true)
    }

    private fun WorkshopPattern.allowed(player: Player) = recipe.allowed(player)

    private fun registered(id: String): ItemStack? =
        Cabinet.byId(id)?.item()
            ?: CustomStack.getInstance(id)?.takeIf { it.namespacedID == id }?.itemStack?.takeUnless { it.isEmpty }

    private fun output(pattern: WorkshopPattern) = registered(pattern.id)

    private fun ItemStack.label(): Component = itemMeta?.let { meta ->
        meta.displayName() ?: if (meta.hasItemName()) meta.itemName() else null
    } ?: Component.translatable(type.translationKey())

    /** Recheck after the final move. The only inventory write in the whole production flow is here. */
    private fun finish(player: Player, base: Block, session: Session): Boolean {
        if (sessions[base] !== session || session.paid || session.demonstration || session.owner != player.uniqueId) return false
        val pattern = session.pattern
        val result = output(pattern)
        val sameMode = session.creative == (player.gameMode == GameMode.CREATIVE)
        val storage = if (sameMode && usable(player, base, session.type)) plan(player, pattern, result, session.skill) else null
        if (sessions[base] !== session) return false
        if (storage == null) {
            val offer = session.offer
            if (offer == null || !sameMode || result == null || FurnitureSkills.read(player) != session.skill ||
                !pattern.allowed(player) || recipes()[pattern.id] != pattern.unit || !usable(player, base, session.type)
            ) stop(base)
            else {
                // The old physical click has been consumed. Re-arm only this player's offer after a full bag
                // or missing material. No input, XP or output has been committed yet.
                display.clearFocus(base)
                session.lastRefusal = plugin.server.currentTick
                display.pickup(base, session.owner, AssemblyBench.pickup, offer, session.pattern.id)
            }
            return false
        }
        val skill = session.skill
        val after = skill.completed(pattern)
        val completed = FurnitureSkills.commit(player, skill, after) { player.inventory.storageContents = storage }
        if (!completed) {
            stop(base)
            player.hint("Прогресс изменился. Открой станок заново")
            return false
        }
        session.paid = true
        val xp = after.xp - skill.xp
        if (pattern is LoomPattern) {
            val progress = if (xp > 0) "  ·  +$xp опыта" else ""
            player.sendActionBar(Component.text("Готово  ·  ", NamedTextColor.GREEN)
                .append(Component.text("${pattern.product.label} × ${pattern.quantity(skill)}"))
                .append(Component.text(progress, NamedTextColor.GOLD)))
            player.playSound(base.location, Sound.UI_LOOM_TAKE_RESULT, 0.9f, 1.15f)
        } else {
            // Clear the pickup prompt. Successful furniture collection never adds a chat line.
            player.sendActionBar(if (xp > 0) Component.text("Мебельное дело  ·  +$xp опыта", NamedTextColor.GOLD)
                else Component.empty())
            player.playSound(player.location, Sound.ENTITY_ITEM_PICKUP, .8f, 1.27f)
        }
        if (after.level > skill.level) {
            val unlocked = recipes().filter { (id, unit) ->
                unit.machine == ASSEMBLY_ID && FurnitureSkill.requiredLevel(id) in (skill.level + 1)..after.level &&
                    unit.allowed(player)
            }.keys.mapNotNull { registered(it)?.label() }
            FurnitureLevelUp.show(player, base.location.toCenterLocation(), after, unlocked, tasks)
        }
        return true
    }

    private fun plan(
        player: Player, pattern: WorkshopPattern, item: ItemStack?, skill: FurnitureSkill,
    ): Array<ItemStack?>? {
        if (FurnitureSkills.read(player) != skill) {
            player.hint("Прогресс изменился. Открой станок заново")
            return null
        }
        val creative = player.gameMode == GameMode.CREATIVE
        if (pattern is AssemblyPattern && !skill.canAssemble(pattern.id, creative)) {
            player.hint("Мебельное дело  ·  Нужен уровень ${FurnitureSkill.requiredLevel(pattern.id)}")
            return null
        }
        if (!pattern.allowed(player) || recipes()[pattern.id] != pattern.unit || item == null) {
            player.hint("Рецепт недоступен")
            return null
        }
        val storage = player.inventory.storageContents
        when (val exchange = pattern.exchange(storage, item, creative, skill, player.inventory.heldItemSlot)) {
            is LoomPattern.Exchange.Ready -> return exchange.storage
            LoomPattern.Exchange.Missing -> {
                var message: Component = Component.text("Не хватает", NamedTextColor.GOLD)
                for (material in pattern.materials) {
                    val missing = material.need - material.count(storage)
                    if (missing > 0) message = message.append(Component.text("  ·  "))
                        .append(material.sample.label()).append(Component.text(" × $missing"))
                }
                player.sendActionBar(message)
            }
            LoomPattern.Exchange.Full -> player.hint("Освободи место в инвентаре")
        }
        return null
    }

    private fun tick(now: Int) {
        for ((base, session) in sessions.toMap()) {
            if (session.paid) continue
            val player = plugin.server.getPlayer(session.owner)
            if (player == null || !player.inReach(base) || sites.type(base) != session.type) {
                stop(base)
                continue
            }
            val game = session.game
            if (game.expired(now)) {
                stop(base)
                player.hint("Время вышло. Материалы сохранены")
                continue
            }
            if (session.collecting) continue
            if (session.offer != null) {
                // Paper clears viewer-scoped interactions even on a cancelled teleport.
                // Keep the existing projection and only re-arm a missing click target.
                if (now % 10 < 2) display.refreshPickup(base, session.owner)
                if (now % 20 < 2 && session.lastRefusal?.let { now - it < 40 } != true) player.pickupHint(base)
                continue
            }
            val x = if (game.followPlane) aimOnBoard(player, base) else null
            game.tick(now, x)
            render(player, base, session, forceHint = now % 20 < 2)
            if (!game.finished) continue
            if (session.pattern is AssemblyPattern) offer(player, base, session)
            else complete(player, base, session)
        }
    }

    /** A private projection, never a dropped item. Losing the scene before pickup costs nothing. */
    private fun offer(player: Player, base: Block, session: Session) {
        try {
            val sample = output(session.pattern)
            if (sample == null) {
                stop(base)
                return player.hint("Изделие пока недоступно")
            }
            session.offer = sample
            display.update(base, null, WorkshopPose())
            display.pickup(base, session.owner, AssemblyBench.pickup, sample, session.pattern.id)
            player.pickupHint(base)
            player.playSound(base.location, Sound.UI_LOOM_TAKE_RESULT, .55f, 1.05f)
        } catch (failure: Exception) {
            failed(player, base, session, failure)
        }
    }

    private fun Player.pickupHint(base: Block) {
        val facing = display.facing(base) ?: return
        val message = if (AssemblyBench.pickup.outOfReach(this, base, facing)) "Подойди ближе к изделию"
            else if (sessions[base]?.demonstration == true) "ЛКМ или ПКМ по стулу · завершить сборку"
            else "ЛКМ или ПКМ по изделию · забрать в руку"
        sendActionBar(ru.arc.ui.ControlIcons.render(Component.text(message, NamedTextColor.GOLD)))
    }

    private fun complete(player: Player, base: Block, session: Session) {
        try {
            if (session.demonstration) return collectChair(player, base, session)
            if (!finish(player, base, session)) return
            if (session.offer != null) stop(base)
            else tasks.runLater(16) { if (sessions[base] === session) stop(base) }
        } catch (failure: Exception) {
            failed(player, base, session, failure)
        }
    }

    /** Revalidate after the asynchronous reservation. A departed player leaves the sample unclaimed. */
    private fun collectChair(player: Player, base: Block, session: Session) {
        val chair = session.offer ?: return
        if (session.collecting || session.paid || !session.game.finished || session.owner != player.uniqueId) return
        session.collecting = true
        display.clearFocus(base)
        museumRewards.collectChair(player) {
            if (sessions[base] !== session || !sites.museum(base) || session.game.expired(plugin.server.currentTick) ||
                session.creative != (player.gameMode == GameMode.CREATIVE) || !usable(player, base, LoomType.ASSEMBLY) ||
                session.offer !== chair || session.pattern.id != MuseumBench.CHAIR ||
                FurnitureSkills.read(player) == null || recipes()[session.pattern.id] != session.pattern.unit
            ) null else output(session.pattern)?.takeIf { it.isSimilar(chair) }
        }.whenComplete { result, failure ->
            tasks.runSync {
                if (sessions[base] !== session) return@runSync
                session.collecting = false
                if (failure == null && result == MuseumRewards.Result.FULL) {
                    session.lastRefusal = plugin.server.currentTick
                    display.pickup(base, session.owner, AssemblyBench.pickup, chair, session.pattern.id)
                    player.hint("Освободи место и нажми на стул ещё раз")
                    return@runSync
                }
                stop(base)
                when (result) {
                    MuseumRewards.Result.RECEIVED -> {
                        player.hint("Красный деревянный стул × 1  ·  В инвентаре", NamedTextColor.GREEN)
                        player.playSound(base.location, Sound.UI_LOOM_TAKE_RESULT, .9f, 1.15f)
                    }
                    MuseumRewards.Result.PRACTICE -> player.hint("Стул собран  ·  Первый стул ты уже забрал")
                    else -> player.hint("Не удалось подтвердить выдачу стула")
                }
            }
        }
    }

    private fun failed(player: Player, base: Block, session: Session, failure: Exception) {
        if (sessions[base] === session) stop(base)
        plugin.logger.log(java.util.logging.Level.WARNING, "Could not finish workshop order ${session.pattern.id}", failure)
        if (!session.paid) player.hint("Не удалось завершить работу. Открой станок ещё раз")
    }

    /** Project the crosshair onto the plane of the carpenter's workpiece in its own coordinates. */
    private fun aimOnBoard(player: Player, base: Block): Double? {
        val facing = display.facing(base) ?: return null
        val eye = player.eyeLocation
        val ray = eye.direction
        val normal = facing.direction
        val origin = eye.toVector().subtract(base.location.toVector()).subtract(org.bukkit.util.Vector(.5, 0.0, .5))
        val dot = ray.dot(normal)
        if (kotlin.math.abs(dot) < 1e-6) return null
        val t = (WorkshopParts.plane.z - origin.dot(normal)) / dot
        if (t !in 0.0..5.0) return null
        val point = origin.add(ray.multiply(t))
        if (kotlin.math.abs(point.y - WorkshopParts.plane.y) > .52) return null
        return point.x * facing.modZ - point.z * facing.modX
    }

    private fun render(player: Player, base: Block, session: Session, forceHint: Boolean) {
        val game = session.game
        if (session.shown != game.pose) {
            if (session.type == LoomType.PRESS && session.shown?.progress == 0 && game.pose.progress == 1) {
                player.playSound(base.location, Sound.BLOCK_ANVIL_USE, 0.4f, 0.8f)
            }
            display.update(base, session.pattern.color ?: DyeColor.WHITE, game.pose)
            session.shown = game.pose
        }
        val point = game.target
        val changed = session.marked != point
        if (changed) {
            if (point == null) display.clearFocus(base)
            session.marked = point
            session.glint.clear()
            session.guidePoint = point?.let { target -> display.facing(base)?.let { target.center(base, it) } }
        }
        if (!game.finished) session.guidePoint?.let { session.glint.guide(player, it) }
        if (!game.finished && (changed || forceHint && game.hint.isNotEmpty())) player.progress(base, game)
    }

    private fun Player.inReach(base: Block) = isOnline && !isDead && gameMode != GameMode.SPECTATOR &&
        world == base.world && eyeLocation.distanceSquared(base.location.toCenterLocation()) <= 36.0

    private fun Player.hint(text: String, color: NamedTextColor = NamedTextColor.GOLD) = sendActionBar(Component.text(text, color))

    private fun Player.progress(base: Block, game: WorkshopMotion) {
        val target = game.target
        val facing = display.facing(base)
        val tooFar = target != null && facing != null && target.outOfReach(this, base, facing)
        if (target != null) display.focus(base, uniqueId, game)
        if (tooFar) return hint("Подойди ближе · ${game.hint}")
        val message = when {
            target?.step == 0 -> "ЛКМ или ПКМ · ${game.hint}"
            target != null -> "${game.count} · ${game.hint}"
            game.followPlane || game.pose.gauge?.slipped == true -> game.hint
            else -> "Шаг ${game.count}"
        }
        sendActionBar(ru.arc.ui.ControlIcons.render(Component.text(message, NamedTextColor.GOLD)
            .append(Component.text("  ·  Shift+ПКМ — выход", NamedTextColor.GRAY))))
    }

    private fun stop(base: Block) {
        sessions.remove(base) ?: return
        display.clearFocus(base)
        display.update(base, null, WorkshopPose())
    }

    private fun leave(player: Player) {
        sessions.entries.firstOrNull { it.value.owner == player.uniqueId }?.key?.let(::stop)
        inputs.remove(player.uniqueId)
    }

    // Never charge a player for a job they began in Creative, or carry a paid job across modes.
    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    fun modeChanged(event: PlayerGameModeChangeEvent) {
        if (event.player.gameMode == GameMode.CREATIVE || event.newGameMode == GameMode.CREATIVE) leave(event.player)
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
        tasks.runSync {
            generation++
            sessions.keys.toList().forEach(::stop)
        }
    }
}
