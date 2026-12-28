package ru.arc.helpcenter

import io.github.pylonmc.pylon.api.event.LoupeCompleteScanningEvent
import io.github.pylonmc.pylon.content.science.Loupe
import io.github.pylonmc.rebar.block.BlockStorage
import io.github.pylonmc.rebar.block.RebarBlock
import io.github.pylonmc.rebar.item.RebarItem
import io.papermc.paper.event.player.PlayerStopUsingItemEvent
import net.kyori.adventure.bossbar.BossBar
import net.kyori.adventure.text.Component
import net.kyori.adventure.text.ComponentLike
import net.kyori.adventure.text.format.NamedTextColor
import org.bukkit.Particle
import org.bukkit.FluidCollisionMode
import org.bukkit.Material
import org.bukkit.NamespacedKey
import org.bukkit.block.Block
import org.bukkit.entity.EntityType
import org.bukkit.entity.Item
import org.bukkit.entity.LivingEntity
import org.bukkit.entity.Player
import org.bukkit.event.Event
import org.bukkit.event.EventHandler
import org.bukkit.event.EventPriority
import org.bukkit.event.HandlerList
import org.bukkit.event.Listener
import org.bukkit.event.player.PlayerInteractEvent
import org.bukkit.event.player.PlayerItemConsumeEvent
import org.bukkit.event.player.PlayerQuitEvent
import org.bukkit.inventory.EquipmentSlot
import org.bukkit.inventory.ItemStack
import org.bukkit.plugin.Plugin
import org.bukkit.potion.PotionEffectType
import org.bukkit.util.RayTraceResult
import ru.arc.core.LifecycleTaskScope
import java.lang.invoke.MethodHandles
import java.lang.invoke.MethodType.methodType

/** Observe real item use only. Pylon owns the scan, eligibility, rewards and cooldown. */
internal class PylonLoupe(private val plugin: Plugin) : Listener, AutoCloseable {
    private class Scan(val hand: EquipmentSlot, hit: RayTraceResult, val bar: BossBar) {
        private val block = hit.hitBlock
        private val original = block?.type
        private val entityId = hit.hitEntity?.uniqueId
        private val dropped = (hit.hitEntity as? Item)?.itemStack?.type

        fun matches(hit: RayTraceResult) = block == hit.hitBlock && original == hit.hitBlock?.type &&
            entityId == hit.hitEntity?.uniqueId && dropped == (hit.hitEntity as? Item)?.itemStack?.type
    }

    private val scans = mutableMapOf<Player, Scan>()
    private val tasks = LifecycleTaskScope()

    init {
        // Link before registering any callbacks. In particular, addEntry must be callable
        // before onScan can consume a crop. Never perform a trial grant or break a block.
        verifyLoupeApi()
        plugin.server.pluginManager.registerEvents(this, plugin)
    }

    // Pylon denies use of the clicked block even for a valid interaction. An interrupted scan
    // of the same block can resume without another LoupeStartScanningEvent.
    @EventHandler(priority = EventPriority.MONITOR)
    fun onUse(event: PlayerInteractEvent) {
        if (!event.action.isRightClick || event.material != Material.CLAY_BALL ||
            event.useItemInHand() == Event.Result.DENY) return
        val player = event.player
        val hand = event.hand ?: return
        val stack = event.item ?: return
        if (player.hasCooldown(stack) || RebarItem.fromStack(stack) !is Loupe) return
        stop(player)
        val eye = player.eyeLocation
        val fluid = if (player.isUnderWater || player.isInLava) FluidCollisionMode.NEVER else FluidCollisionMode.SOURCE_ONLY
        val hit = player.world.rayTrace(eye, eye.direction, 5.0, fluid, false, 0.25) { it != player }
        if (hit == null) {
            hint(player, "Наведите лупу на блок или предмет в пределах 5 блоков")
            return
        }
        val name = target(player, hit) ?: return
        val title = name.color(NamedTextColor.AQUA)
            .append(Component.text("  ·  Держите ПКМ", NamedTextColor.WHITE))
        val scan = Scan(hand, hit, BossBar.bossBar(title, 0f, BossBar.Color.BLUE, BossBar.Overlay.NOTCHED_10))
        scans[player] = scan
        tasks.runLater(1) { update(player, scan, first = true) }
    }

    // Leave Pylon's own rejection messages in place for plugin items, players and hidden mobs.
    private fun target(player: Player, hit: RayTraceResult): Component? {
        val entity = hit.hitEntity
        if (entity is LivingEntity) {
            if (entity is Player || !player.canSee(entity) || entity.isInvisible ||
                entity.hasPotionEffect(PotionEffectType.INVISIBILITY) || Loupe.alreadyExamined(player, entity) ||
                entity.persistentDataContainer.keys.any { it != Loupe.EXAMINED_KEY } ||
                !Loupe.hasUses(player, entity.type)) return null
            return Component.translatable(entity.type.translationKey())
        }
        val material = when {
            entity is Item && entity.itemStack.persistentDataContainer.isEmpty -> entity.itemStack.type
            hit.hitBlock != null -> {
                val block = requireNotNull(hit.hitBlock)
                if (BlockStorage.get(block) != null || Loupe.alreadyExamined(player, block)) return null
                block.blockData.placementMaterial
            }
            else -> return null
        }
        if (material.isAir) return null
        if (!Loupe.hasUses(player, material)) {
            val suggestion = listOf(Material.DIRT, Material.STONE, Material.OAK_PLANKS, Material.SAND)
                .firstOrNull { Loupe.hasUses(player, it) }
            val tip = Component.text("Уже изучено  ·  ", NamedTextColor.GOLD)
            player.sendActionBar(tip.append(if (suggestion == null) Component.text("Возьмите другой вид блока")
                else Component.text("Попробуйте ").append(Component.translatable(suggestion))))
            return null
        }
        return Component.translatable(hit.hitBlock?.type ?: material)
    }

    private fun update(player: Player, scan: Scan, first: Boolean) {
        if (scans[player] !== scan) return
        if (!player.isOnline || !player.hasActiveItem() || player.activeItemHand != scan.hand ||
            player.activeItem.type != Material.CLAY_BALL) {
            stop(player)
            if (player.isOnline) hint(player, "Удерживайте ПКМ на одной цели 3 секунды")
            return
        }
        val used = player.activeItemUsedTime
        val total = used + player.activeItemRemainingTime
        if (total <= 0) return stop(player)
        scan.bar.progress((used.toFloat() / total).coerceIn(0f, 1f))
        if (first) player.showBossBar(scan.bar)
        tasks.runLater(2) { update(player, scan, first = false) }
    }

    @EventHandler(priority = EventPriority.MONITOR)
    fun onRelease(event: PlayerStopUsingItemEvent) {
        if (event.player !in scans) return
        stop(event.player)
        hint(event.player, "Держите ПКМ до конца шкалы")
    }

    @EventHandler(priority = EventPriority.MONITOR)
    fun onConsume(event: PlayerItemConsumeEvent) {
        if (scans[event.player]?.hand != event.hand) return
        // Rebar cancels item consumption even on success. A matching scan has already closed.
        stop(event.player)
        hint(event.player, "Прицел сбился  ·  Держите ПКМ на одной цели")
    }

    @EventHandler(priority = EventPriority.MONITOR)
    fun onComplete(event: LoupeCompleteScanningEvent) = stop(event.player)

    @EventHandler(priority = EventPriority.MONITOR)
    fun onQuit(event: PlayerQuitEvent) = stop(event.player)

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    fun onScan(event: LoupeCompleteScanningEvent) {
        if (event.isCustomHandled) return
        val player = event.player
        val scan = scans[player]
        // Pylon keeps its previous target after release. A new click into empty air must
        // not consume that stale target if it is under the crosshair at completion.
        if (scan == null || !scan.matches(event.scanTarget)) {
            event.isCancelled = true
            hint(player, "Цель изменилась  ·  Наведите лупу заново")
            return
        }
        val block = event.scanTarget.hitBlock ?: return
        val item = block.blockData.placementMaterial
        if (item.isBlock || item.isAir) return

        // Pylon can call getHardness() on the *placement item* (e.g. wheat seeds).
        // Keep the placement item as the shared quota key. Only the plant can be broken.
        if (!PylonCrops.supports(block.type, item)) {
            event.isCancelled = true
            hint(player, "Бросьте этот предмет на землю и наведите лупу")
            return
        }
        if (BlockStorage.get(block) != null || Loupe.alreadyExamined(player, block) || !Loupe.hasUses(player, item) ||
            !PylonCrops.canRemove(plugin, player, block, item) || block.blockData.placementMaterial != item ||
            BlockStorage.get(block) != null) {
            event.isCancelled = true
            hint(player, "Нельзя изучить этот блок здесь")
            return
        }
        val config = Loupe.getEntryConfig(item)
        val center = block.location.add(0.5, 0.5, 0.5)
        block.world.spawnParticle(Particle.BLOCK, center, 16, 0.22, 0.24, 0.22, block.blockData)
        block.world.playSound(center, block.blockData.soundGroup.breakSound, 1f, 1f)
        block.setType(Material.AIR, true)
        event.isCustomHandled = true
        Loupe.addEntry(player, Component.translatable(item), item.key, config)
    }

    private fun hint(player: Player, message: String) {
        player.sendActionBar(Component.text(message, NamedTextColor.GOLD))
    }

    private fun stop(player: Player) {
        scans.remove(player)?.let { player.hideBossBar(it.bar) }
    }

    override fun close() {
        HandlerList.unregisterAll(this)
        tasks.close()
        scans.keys.toList().forEach(::stop)
    }
}

/** Resolve the same JVM descriptors as the typed listener calls, once per installation. */
private fun verifyLoupeApi() {
    val api = MethodHandles.publicLookup()
    val event = LoupeCompleteScanningEvent::class.java
    val loupe = Loupe::class.java
    val player = Player::class.java
    val entry = Loupe.EntryConfig::class.java
    api.findVirtual(event, "getScanTarget", methodType(RayTraceResult::class.java))
    api.findVirtual(event, "isCustomHandled", methodType(Boolean::class.java))
    api.findVirtual(event, "setCustomHandled", methodType(Void.TYPE, Boolean::class.java))
    api.findVirtual(event, "setCancelled", methodType(Void.TYPE, Boolean::class.java))
    api.findStaticGetter(loupe, "EXAMINED_KEY", NamespacedKey::class.java)
    for (target in listOf(Block::class.java, LivingEntity::class.java)) {
        api.findStatic(loupe, "alreadyExamined", methodType(Boolean::class.java, player, target))
    }
    for (target in listOf(Material::class.java, EntityType::class.java)) {
        api.findStatic(loupe, "hasUses", methodType(Boolean::class.java, player, target))
    }
    api.findStatic(loupe, "getEntryConfig", methodType(entry, Material::class.java))
    api.findStatic(loupe, "addEntry", methodType(Void.TYPE, player, ComponentLike::class.java, NamespacedKey::class.java, entry))
    api.findStatic(BlockStorage::class.java, "get", methodType(RebarBlock::class.java, Block::class.java))
    api.findVirtual(RebarItem.Companion::class.java, "fromStack", methodType(RebarItem::class.java, ItemStack::class.java))
}
