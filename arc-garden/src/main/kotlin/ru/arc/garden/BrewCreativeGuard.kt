package ru.arc.garden

import io.papermc.paper.event.player.PlayerPickBlockEvent
import io.papermc.paper.event.player.PlayerPickEntityEvent
import io.papermc.paper.event.player.PlayerPickItemEvent
import net.kyori.adventure.nbt.BinaryTag
import net.kyori.adventure.nbt.ByteBinaryTag
import net.kyori.adventure.nbt.CompoundBinaryTag
import net.kyori.adventure.nbt.ListBinaryTag
import net.kyori.adventure.nbt.TagStringIO
import net.kyori.adventure.text.Component
import net.kyori.adventure.text.format.NamedTextColor
import org.bukkit.GameMode
import org.bukkit.Material
import org.bukkit.NamespacedKey
import org.bukkit.block.Container
import org.bukkit.block.TileState
import org.bukkit.entity.ItemFrame
import org.bukkit.entity.LivingEntity
import org.bukkit.entity.Player
import org.bukkit.event.Cancellable
import org.bukkit.event.EventHandler
import org.bukkit.event.EventPriority
import org.bukkit.event.Listener
import org.bukkit.event.block.BlockPlaceEvent
import org.bukkit.event.inventory.ClickType
import org.bukkit.event.inventory.InventoryClickEvent
import org.bukkit.event.inventory.InventoryCreativeEvent
import org.bukkit.event.inventory.InventoryDragEvent
import org.bukkit.event.player.PlayerArmorStandManipulateEvent
import org.bukkit.event.player.PlayerDropItemEvent
import org.bukkit.event.player.PlayerInteractEntityEvent
import org.bukkit.inventory.InventoryHolder
import org.bukkit.inventory.ItemStack
import org.bukkit.inventory.meta.BlockStateMeta
import org.bukkit.inventory.meta.BundleMeta
import org.bukkit.inventory.meta.CrossbowMeta
import org.bukkit.persistence.PersistentDataContainer
import org.bukkit.persistence.PersistentDataType
import java.io.IOException

/** Creative sends the proposed replacement stack, even on an outside drop. Deny the packet without
 * clearing a slot, replacing its cursor, issuing a refund or changing the server's original stack. */
internal object BrewCreativeGuard : Listener {
    private val station = NamespacedKey("arcgarden", "brew_station")
    private val demo = NamespacedKey("arcgarden", "brew_demo")
    private val protected = setOf(
        NamespacedKey("arcgarden", "brew"), NamespacedKey("arcgarden", "brew_sample"),
        NamespacedKey("breweryx", "brewdata"), NamespacedKey("brewery", "brewdata"),
        NamespacedKey("arcgarden", "dish"), NamespacedKey("arcgarden", "brew_batch"),
        NamespacedKey("arcgarden", "brew_owner"), NamespacedKey("arcgarden", "meal"),
    )
    private val markers = protected.mapTo(mutableSetOf()) { it.toString() }
    private val patchReader = TagStringIO.builder().acceptHeterogeneousLists(true).build()
    private val hint = Component.text("Для этого предмета нужен режим выживания.", NamedTextColor.GOLD)

    @EventHandler(priority = EventPriority.LOWEST, ignoreCancelled = true)
    fun creative(event: InventoryCreativeEvent) {
        deny(event, event.whoClicked as? Player) {
            sequenceOf(event.cursor, if (event.rawSlot >= 0) event.currentItem else null)
        }
    }

    @EventHandler(priority = EventPriority.LOWEST, ignoreCancelled = true)
    fun click(event: InventoryClickEvent) {
        if (event is InventoryCreativeEvent) return
        val player = event.whoClicked as? Player ?: return
        deny(event, player) {
            sequence {
                yield(event.currentItem)
                yield(event.cursor)
                if (event.click == ClickType.NUMBER_KEY && event.hotbarButton in 0..8) {
                    yield(player.inventory.getItem(event.hotbarButton))
                }
                if (event.click == ClickType.SWAP_OFFHAND) yield(player.inventory.itemInOffHand)
            }
        }
    }

    @EventHandler(priority = EventPriority.LOWEST, ignoreCancelled = true)
    fun drag(event: InventoryDragEvent) {
        deny(event, event.whoClicked as? Player) {
            sequenceOf(event.oldCursor) + event.newItems.values.asSequence()
        }
    }

    @EventHandler(priority = EventPriority.LOWEST, ignoreCancelled = true)
    fun drop(event: PlayerDropItemEvent) = deny(event, event.player) { sequenceOf(event.itemDrop.itemStack) }

    @EventHandler(priority = EventPriority.LOWEST, ignoreCancelled = true)
    fun place(event: BlockPlaceEvent) = deny(event, event.player) { sequenceOf(event.itemInHand) }

    @EventHandler(priority = EventPriority.LOWEST, ignoreCancelled = true)
    fun frame(event: PlayerInteractEntityEvent) {
        if (event.rightClicked !is ItemFrame) return
        // Creative puts a copy in the frame and leaves the original in the player's hand.
        deny(event, event.player) { sequenceOf(event.player.inventory.getItem(event.hand)) }
    }

    @EventHandler(priority = EventPriority.LOWEST, ignoreCancelled = true)
    fun equip(event: PlayerArmorStandManipulateEvent) =
        deny(event, event.player) { sequenceOf(event.playerItem, event.armorStandItem) }

    @EventHandler(priority = EventPriority.LOWEST, ignoreCancelled = true)
    fun pick(event: PlayerPickItemEvent) {
        deny(event, event.player) {
            sequence {
                when (event) {
                    is PlayerPickBlockEvent -> if (event.isIncludeData) {
                        val state = event.block.state
                        if (state is TileState && marked(state.persistentDataContainer)) {
                            event.isCancelled = true
                            return@sequence
                        }
                        if (state is Container) yieldAll(state.snapshotInventory.contents.asSequence())
                    }
                    is PlayerPickEntityEvent -> {
                        val target = event.entity
                        if (target is ItemFrame) yield(target.item)
                        yield(target.pickItemStack)
                        if (event.isIncludeData) {
                            if (target is InventoryHolder) yieldAll(target.inventory.contents.asSequence())
                            if (target is LivingEntity) target.equipment?.let { equipment ->
                                yield(equipment.itemInMainHand)
                                yield(equipment.itemInOffHand)
                                yieldAll(equipment.armorContents.asSequence())
                            }
                        }
                    }
                }
            }
        }
    }

    private fun deny(event: Cancellable, player: Player?, sources: () -> Sequence<ItemStack?>) {
        if (player == null || player.gameMode != GameMode.CREATIVE) return
        if (!containsProtected(sources())) return
        event.isCancelled = true
        player.sendActionBar(hint)
    }

    private fun marked(data: PersistentDataContainer): Boolean {
        if (data.keys.any { it in protected }) return true
        if (!data.has(station)) return false
        if (!data.has(station, PersistentDataType.STRING) || !data.has(demo, PersistentDataType.BYTE)) return true
        val name = data.get(station, PersistentDataType.STRING)
        return data.get(demo, PersistentDataType.BYTE) != 1.toByte() || BrewStation.entries.none { it.name == name }
    }

    internal fun containsProtected(items: Sequence<ItemStack?>): Boolean {
        var left = 256
        fun visit(item: ItemStack?, depth: Int): Boolean {
            if (item == null || item.type.isAir) return false
            if (depth > 8 || --left < 0) return true
            val meta = item.itemMeta ?: return false
            if (marked(meta.persistentDataContainer)) return true
            if (meta.hasUseRemainder() && visit(meta.useRemainder, depth + 1)) return true
            when (meta) {
                is BundleMeta -> return meta.items.any { visit(it, depth + 1) }
                is CrossbowMeta -> return meta.chargedProjectiles.any { visit(it, depth + 1) }
                is BlockStateMeta -> if (meta.hasBlockState()) {
                    val state = meta.blockState
                    if (state is TileState && marked(state.persistentDataContainer)) return true
                    if (state is Container && state.snapshotInventory.contents.any { visit(it, depth + 1) }) return true
                    return embedded(meta.asString)
                }
            }
            val material = item.type
            if (!item.hasItemMeta()) return false
            if (material == Material.ARMOR_STAND || material == Material.ITEM_FRAME || material == Material.GLOW_ITEM_FRAME ||
                material.name.endsWith("_SPAWN_EGG") || material.name.endsWith("_BUCKET") ||
                material.name.endsWith("MINECART") || material.name.endsWith("_BOAT") || material.name.endsWith("_RAFT")) {
                return embedded(meta.asString)
            }
            return false
        }
        // A malformed client component must not interrupt later clicks or bypass a blocked transfer.
        return try {
            items.any { visit(it, 0) }
        } catch (_: RuntimeException) {
            true
        }
    }

    /** Bukkit does not expose nested inventory stacks in a spawn egg's entity data. Never match lore. */
    internal fun embedded(components: String): Boolean {
        if (markers.none { it in components } && station.toString() !in components) return false
        val root = try {
            patchReader.asCompound(components)
        } catch (_: IOException) {
            return true
        } catch (_: IndexOutOfBoundsException) {
            // Adventure 4.26's token reader can run past a truncated value before reporting an IOException.
            return true
        }
        var remaining = 4096
        fun visit(tag: BinaryTag, depth: Int): Boolean {
            if (depth > 32 || --remaining < 0) return true
            return when (tag) {
                is CompoundBinaryTag -> {
                    val keys = tag.keySet()
                    if (keys.any { it in markers }) return true
                    if (station.toString() in keys && (tag[demo.toString()] as? ByteBinaryTag)?.value() != 1.toByte()) return true
                    keys.any { visit(checkNotNull(tag[it]), depth + 1) }
                }
                is ListBinaryTag -> tag.any { visit(it, depth + 1) }
                else -> false
            }
        }
        return visit(root, 0)
    }
}
