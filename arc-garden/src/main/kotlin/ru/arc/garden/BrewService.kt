package ru.arc.garden

import net.kyori.adventure.text.Component
import net.kyori.adventure.text.format.TextColor
import org.bukkit.Bukkit
import org.bukkit.Color
import org.bukkit.GameMode
import org.bukkit.Material
import org.bukkit.Particle
import org.bukkit.Sound
import org.bukkit.block.Block
import org.bukkit.entity.Interaction
import org.bukkit.entity.Player
import org.bukkit.event.EventHandler
import org.bukkit.event.EventPriority
import org.bukkit.event.Listener
import org.bukkit.event.player.PlayerChangedWorldEvent
import org.bukkit.event.player.PlayerInteractAtEntityEvent
import org.bukkit.event.player.PlayerInteractEntityEvent
import org.bukkit.event.player.PlayerQuitEvent
import org.bukkit.inventory.EquipmentSlot
import ru.arc.paper.display.PaperPacketDisplays
import java.util.UUID

private const val CREAM = 0xFFEACD
private const val AMBER = 0xFFCE55
private const val MINT = 0x99EDC5

/** One continuous paid batch per cook. No chunk ticket, background inventory access or offline payout. */
internal class BrewService(
    private val book: GardenJournal, private val kitchen: KitchenService, private val displays: PaperPacketDisplays?,
    private val clock: () -> Long = System::currentTimeMillis,
) : Listener, AutoCloseable {
    private val modules = mutableMapOf<BrewCell, BrewModule>()
    private val targets = mutableMapOf<UUID, BrewModule>()
    private val previews = mutableMapOf<UUID, BrewBatch>()
    private val clicks = GardenClicks(guardTicks = 3)
    private var frame = 0
    val blocks = BrewBlocks(::add, ::remove, ::busy, ::use).apply { decorate = ::openFittings }

    private fun add(block: Block, station: BrewStation) {
        val key = BrewCell(block.location)
        if (modules[key]?.type == station && modules[key]?.valid() == true) return
        remove(block)
        val module = BrewModule(block, station, targets)
        modules[key] = module
        if (station.kitchen != null) kitchen.attach(module)
    }

    private fun remove(block: Block) {
        val module = modules.remove(BrewCell(block.location)) ?: return
        if (module.type.kitchen != null) kitchen.detach(module)
        if (module.preview) module.batch?.let { previews.remove(it.owner, it) }
        module.close()
    }

    private fun busy(block: Block) = modules[BrewCell(block.location)]?.let { it.batch != null || it.corrupt || it.type.kitchen != null && kitchen.occupied(it) } == true

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    fun touch(event: PlayerInteractEntityEvent) = interact(event)

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    fun touchAt(event: PlayerInteractAtEntityEvent) = interact(event)

    private fun interact(event: PlayerInteractEntityEvent) {
        if (event.rightClicked !is Interaction) return
        val module = targets[event.rightClicked.uniqueId] ?: return
        event.isCancelled = true
        if (event.hand == EquipmentSlot.HAND) use(event.player, module.block)
    }

    private fun access(player: Player, module: BrewModule): Boolean {
        val base = module.base
        return player.isOnline && !player.isDead && player.world === base.world && gardenWorld(player.world) &&
            (player.gameMode == GameMode.CREATIVE || player.gameMode == GameMode.SURVIVAL && !module.demo) &&
            player.world.worldBorder.isInside(base) && module.valid() && GardenAccess.allowed(player, base) &&
            GardenAccess.allowed(player, base.clone().add(0.0, 1.0, 0.0))
    }

    private fun near(player: Player, module: BrewModule) =
        modules[module.cell] === module && access(player, module) && player.location.distanceSquared(module.base) <= 36

    private fun line(player: Player, origin: BrewModule) = brewLine(origin.cell) { key ->
        val module = modules[key]
        module != null && !module.corrupt && access(player, module)
    }

    private fun current(player: Player) = if (player.gameMode == GameMode.CREATIVE) previews[player.uniqueId]
        else BrewReceipt.read(player)

    /** A covered corner can be reached from the section immediately in front of it. */
    private fun corners(player: Player, module: BrewModule): Map<String, () -> Unit> = buildMap {
        val mode = player.gameMode
        for (face in brewFaces) {
            val side = wallReturnSide(module.front, face)
            if (side == 0) continue
            val corner = modules[module.cell.adjacent(face)] ?: continue
            if (corner.front != face.oppositeFace || !near(player, corner) || !BrewBlocks.owns(player, corner.block)) continue
            put(if (side > 0) "Угол слева" else "Угол справа") {
                if (player.gameMode == mode && near(player, module) && BrewBlocks.owns(player, module.block) &&
                    near(player, corner) && BrewBlocks.owns(player, corner.block) &&
                    kitchenClear(player.eyeLocation, corner.base.clone().add(0.0, 1.08, 0.0))) {
                    showFittings(player, corner, fromCorner = true)
                } else hint(player, "Угол недоступен · Подойдите к секции заново.")
            }
        }
    }

    /** The base opens the editor. The work surface keeps the order controls. */
    private fun openFittings(player: Player, block: Block) {
        val module = modules[BrewCell(block.location)] ?: return
        if (!clicks.begin(player.uniqueId, Bukkit.getCurrentTick()) || !near(player, module) ||
            !BrewBlocks.owns(player, block)) return
        showFittings(player, module)
    }

    private fun showFittings(player: Player, module: BrewModule, fromCorner: Boolean = false) {
        val block = module.block
        if (busy(block)) return hint(player, "Сначала завершите работу и заберите заказ.", AMBER)
        val before = module.fittings
        val mode = player.gameMode
        fun usable(): Boolean {
            if (mode == player.gameMode && near(player, module) && BrewBlocks.owns(player, block) &&
                module.fittings == before && !busy(block) &&
                kitchenClear(player.eyeLocation, module.base.clone().add(0.0, 1.08, 0.0))) return true
            hint(player, "Условия изменились · Откройте свободную тумбу заново.")
            return false
        }
        // The adjacent worktop targets can screen the entire basin when viewed from the floor.
        val tap: (() -> Unit)? = if (fromCorner && before.sink) {
            { if (usable() && player.inventory.itemInMainHand.type.isAir) toggleTap(module) }
        } else null
        book.fittings(player, module.type, before, corners(player, module), tap) { next ->
            if (!usable()) return@fittings
            if (before.wall != next.wall) {
                if (block.y >= block.world.maxHeight - 2) return@fittings hint(player, "Здесь слишком высоко для полки.")
                val above = block.getRelative(0, 2, 0)
                if (!GardenAccess.allowed(player, above.location) ||
                    before.wall != KitchenWall.NONE && !GardenAccess.allowedBreak(player, above.location)) {
                    return@fittings hint(player, "Здесь нельзя менять верхний ряд.")
                }
                if (next.wall != KitchenWall.NONE && !above.type.isAir) {
                    return@fittings hint(player, "Освободите место для полки над рабочей поверхностью.", AMBER)
                }
            }
            if (next == before) return@fittings
            if (!module.fit(next)) return@fittings hint(player, "Не удалось изменить секцию.")
            player.world.playSound(module.base, Sound.BLOCK_WOOD_PLACE, .5f, 1.22f)
            hint(player, when {
                next.wall != before.wall -> next.wall.title
                next.sink -> "Мойка · Нажмите пустой рукой, чтобы открыть кран"
                else -> "Столешница"
            }, MINT)
        }
    }

    private fun toggleTap(module: BrewModule) {
        val opened = module.toggleTap(clock())
        val sound = if (opened) Sound.ITEM_BOTTLE_FILL else Sound.BLOCK_LEVER_CLICK
        module.base.world.playSound(module.base.clone().add(0.0, 1.3, 0.0), sound, .6f, if (opened) 1.15f else .85f)
    }

    private fun use(player: Player, block: Block) {
        val module = modules[BrewCell(block.location)] ?: return
        if (!clicks.begin(player.uniqueId, Bukkit.getCurrentTick()) || !near(player, module)) return
        if (module.type.kitchen != null) return kitchen.useBuiltIn(player, module)
        if (module.type == BrewStation.COUNTER) {
            if (player.isSneaking && kitchen.neighbours(player, module.base)) return
            if (module.fittings.sink && player.inventory.itemInMainHand.type.isAir && !player.isSneaking) {
                return toggleTap(module)
            }
            val order = current(player)
            if (order != null && order.cell in line(player, module)) return hint(player, order.note(clock()), AMBER)
            return book.kitchen(player)
        }
        val creative = player.gameMode == GameMode.CREATIVE
        if (module.corrupt) return hint(player, "Партия требует проверки. Обратитесь к администратору.")
        val mine = current(player)
        if (!creative && mine == null && BrewReceipt.present(player)) return hint(player, "Не удалось прочитать заказ.")
        val held = player.inventory.itemInMainHand
        val now = clock()
        val active = module.batch
        if (active != null && (active.owner != player.uniqueId || module.preview != creative)) {
            if (!module.preview && active.stale(now) && player.isSneaking && held.type.isAir &&
                GardenAccess.allowedBreak(player, module.base) && module.set(null, false)) {
                return hint(player, "Место свободно · Партия осталась у хозяина", MINT)
            }
            return hint(player, if (active.stale(now)) "Присядьте и нажмите пустой рукой, чтобы освободить место."
                else "Здесь готовит другой повар · ${active.left(now)} с")
        }
        // The inventory is authoritative after an unclean shutdown or interrupted transfer.
        if (active != null && mine?.cell != module.cell && !module.set(null, creative)) return
        if (mine != null && mine.cell == module.cell && mine.station == module.type) {
            if (active != mine && !module.set(mine, creative)) return
            return work(player, module, mine, now, creative)
        }
        if (held.type.isAir && player.isSneaking && kitchen.neighbours(player, module.base)) return
        if (mine != null) {
            if (!held.type.isAir) return hint(player, "Для переноса нужна пустая рука.")
            return transfer(player, module, mine, now, creative)
        }
        if (module.type != BrewStation.KETTLE) {
            val connected = line(player, module).keys.mapNotNull { modules[it]?.type?.title }
            return hint(player, if (connected.size < 2) "Поставьте модули вплотную · Начните у котла"
                else "Соединено · ${connected.size} · Начните у котла", AMBER)
        }
        if (!held.type.isAir) return hint(player, "Откройте рецепты пустой рукой.")
        book.brew(player) { recipe -> start(player, module, recipe, creative) }
    }

    private fun start(player: Player, module: BrewModule, recipe: BrewRecipe, creative: Boolean) {
        if (!near(player, module) || module.type != BrewStation.KETTLE || module.batch != null ||
            creative != (player.gameMode == GameMode.CREATIVE) || current(player) != null ||
            !creative && BrewReceipt.present(player)) return hint(player, "Условия изменились · Откройте котёл заново.")
        val connected = line(player, module)
        if (connected.size > MAX_RUN) return hint(player, "Оставьте в одной кухне до $MAX_RUN секций.")
        val equipment = connected.keys.mapNotNull { modules[it]?.type }.toSet()
        val missing = recipe.stages.firstOrNull { it !in equipment }
        if (missing != null) return hint(player, "Подсоедините модуль «${missing.title}» к кухне.", AMBER)
        val inventory = player.inventory
        val after = if (creative) null else BrewSupplies.debit(inventory.storageContents, recipe)
            ?: return hint(player, "Нужно · " + recipe.ingredients.groupingBy { it }.eachCount().entries.joinToString(" · ") {
                (id, n) -> "${brewLabel(id)} ×$n"
            })
        val batch = BrewBatch(player.uniqueId, recipe, module.cell, clock())
        if (!module.set(batch, creative)) return hint(player, "Не удалось занять котёл.")
        if (creative) previews[player.uniqueId] = batch
        else try {
            BrewReceipt.put(player, batch)
            inventory.storageContents = checkNotNull(after)
        } catch (failure: RuntimeException) {
            BrewReceipt.put(player, null)
            module.set(null, false)
            throw failure
        }
        player.playSound(module.base, Sound.ITEM_BUCKET_EMPTY, .65f, 1.1f)
        hint(player, if (creative) "Проба без выдачи · ${recipe.title}" else "${recipe.title} · Ловите золотую зону!", AMBER)
    }

    private fun canRecover(player: Player, order: BrewBatch, source: BrewModule?, now: Long): Boolean {
        if (order.stale(now)) return true
        val world = player.world
        val pos = order.cell.pos
        if (order.cell.world != world.uid || !world.isChunkLoaded(pos.x shr 4, pos.z shr 4)) return false
        // A live chunk may still be queued for its first scan after startup.
        if (source == null) return BrewBlocks.station(pos.at(world).block) != order.station
        return source.type != order.station || source.batch?.let { it.owner != order.owner } == true
    }

    private fun transfer(player: Player, target: BrewModule, mine: BrewBatch, now: Long, creative: Boolean) {
        val source = modules[mine.cell]
        if (target.type == mine.station && !creative && canRecover(player, mine, source, now)) {
            val previous = source?.takeIf { it.batch == mine && !it.preview && access(player, it) }
            move(player, previous, target, mine.copy(cell = target.cell), false)
            return
        }
        if (mine.next != target.type || mine.left(now) > 0) return hint(player, "${mine.note(now)} · ${mine.cell.coords}")
        if (source == null || !access(player, source) || source.type != mine.station ||
            source.batch != null && source.batch != mine) return hint(player, "Вернитесь к модулю · ${mine.cell.coords}")
        val path = line(player, source).pipePath(target.cell)
        if (path.isEmpty()) return hint(player, "Соедините станки сторонами на одном уровне.")
        val next = mine.advance(target.cell, target.type, now) ?: return
        if (!move(player, source, target, next, creative)) return
        val dust = Particle.DustOptions(Color.fromRGB(mine.recipe.color), .72f)
        for ((a, b) in path.zipWithNext()) {
            val from = modules.getValue(a).base.clone().add(0.0, 1.23, 0.0)
            val delta = modules.getValue(b).base.toVector().subtract(modules.getValue(a).base.toVector()).multiply(.2)
            repeat(5) { player.spawnParticle(Particle.DUST, from.add(delta), 1, dust) }
        }
    }

    private fun move(player: Player, from: BrewModule?, to: BrewModule, next: BrewBatch, creative: Boolean): Boolean {
        if (!to.set(next, creative)) return false
        if (from != null && !from.set(null, creative)) {
            to.set(null, creative)
            return false
        }
        if (creative) previews[player.uniqueId] = next else BrewReceipt.put(player, next)
        player.playSound(to.base, Sound.BLOCK_BUBBLE_COLUMN_WHIRLPOOL_INSIDE, .65f, 1.3f)
        hint(player, next.note(clock()), AMBER)
        return true
    }

    private fun work(player: Player, module: BrewModule, batch: BrewBatch, now: Long, creative: Boolean) {
        val inventory = player.inventory
        if (batch.left(now) > 0) {
            if (!inventory.itemInMainHand.type.isAir) return hint(player, "Для работы нужна пустая рука.")
            val changed = batch.tap(now)
            if (changed == batch) return hint(player, batch.note(now))
            if (!module.set(changed, creative)) return
            if (creative) previews[player.uniqueId] = changed else BrewReceipt.put(player, changed)
            if (changed.hits > batch.hits) {
                module.accent()
                hint(player, "Точно! · Качество ${changed.quality}/10", MINT)
            } else {
                player.playSound(module.base, Sound.BLOCK_NOTE_BLOCK_BASS, .45f, .8f)
                hint(player, "Мимо · Ждите совпадения с золотой зоной")
            }
            return
        }
        if (batch.next != null) return hint(player, "${batch.note(now)} · Нажмите пустой рукой", AMBER)
        if (creative) {
            if (module.set(null, true)) previews.remove(player.uniqueId)
            return hint(player, "Проба · ${batch.recipe.title} · Качество ${batch.quality}/10", MINT)
        }
        if (inventory.itemInMainHand.type != Material.GLASS_BOTTLE) return hint(player, "Возьмите пустую бутылку", AMBER)
        val drink = BrewDrink(batch.recipe, batch.quality)
        val after = BrewSupplies.fill(inventory.storageContents, inventory.heldItemSlot, drink)
            ?: return hint(player, "Нужны обычная бутылка и свободная ячейка.")
        if (!module.set(null, false)) return
        inventory.storageContents = after
        BrewReceipt.put(player, null)
        player.playSound(module.base, Sound.ITEM_BOTTLE_FILL, .85f, 1.04f)
        hint(player, "${batch.recipe.title} · Качество ${batch.quality}/10", MINT)
    }

    private fun hint(player: Player, text: String, rgb: Int = CREAM) =
        player.sendActionBar(Component.text(text, TextColor.color(rgb)))

    private fun pulse(module: BrewModule, batch: BrewBatch, now: Long) {
        val player = Bukkit.getPlayer(batch.owner)
        val close = player != null && player.world === module.base.world && player.location.distanceSquared(module.base) < 36
        if (module.preview && (!close || player.gameMode != GameMode.CREATIVE || now - batch.start > 360_000L)) {
            module.set(null, true)
            previews.remove(batch.owner, batch)
            return
        }
        if (!close || !module.visible) return
        val beat = batch.beat(now)
        if (beat == null) {
            if (frame % 10 == 0 && batch.left(now) == 0L && player.location.distanceSquared(module.base) < 12)
                hint(player, if (module.preview && batch.next == null) "Проба готова · Нажмите пустой рукой"
                    else batch.note(now), AMBER)
            return
        }
        if (beat.pressed) return
        val meter = Component.text()
        for (i in 0..12) {
            val color = when {
                i == beat.cursor -> if (beat.cue) MINT else 0xFFFFFF
                i in beat.target -> AMBER
                else -> 0x7C746D
            }
            meter.append(Component.text(if (i == beat.cursor) "◆" else "▮", TextColor.color(color)))
        }
        player.sendActionBar(GardenWaterCan.RMB.append(Component.text(" ${batch.station.action}  ", TextColor.color(CREAM)))
            .append(meter.build()).append(Component.text("  ${batch.quality}/10", TextColor.color(AMBER))))
    }

    fun tick() {
        frame++
        val now = clock()
        for (module in modules.values) {
            if ((module.cell.hashCode() xor frame) and 3 == 0) module.visibility()
            if (module.visible && displays != null) {
                val faces = brewFaces.filterTo(mutableSetOf()) { module.cell.adjacent(it) in modules }
                val dish = if (module.type.kitchen == null) null else kitchen.view(module, now)
                val next = if (module.fittings.wall != KitchenWall.NONE && module.front in faces)
                    modules[module.cell.adjacent(module.front)] else null
                module.draw(displays, faces, now, dish, module.wallReturnTo(next))
            }
            module.batch?.let { pulse(module, it, now) }
        }
    }

    @EventHandler fun quit(event: PlayerQuitEvent) = leave(event.player)
    @EventHandler fun change(event: PlayerChangedWorldEvent) = leave(event.player)

    private fun leave(player: Player) {
        clicks.forget(player.uniqueId)
        previews.remove(player.uniqueId)?.let { modules[it.cell]?.set(null, true) }
    }

    override fun close() {
        for (module in modules.values) {
            if (module.type.kitchen != null) kitchen.detach(module)
            module.close()
        }
        modules.clear()
        targets.clear()
        previews.clear()
    }
}
