package ru.arc.ui

import org.bukkit.entity.Player
import org.bukkit.inventory.ItemStack

/**
 * Mojang-mapped Paper 26.3. PacketEvents normally sees an already encoded buffer. Bind only the
 * four inventory packet layouts here so the native encoder never visits the nested item payload.
 * Never replace an entry in the menu's own list or in a packet shared with another recipient.
 */
internal class ShulkerPackets {
    private val playerHandle = Class.forName("org.bukkit.craftbukkit.entity.CraftPlayer").getMethod("getHandle")
    private val playerType = Class.forName("net.minecraft.world.entity.player.Player")
    private val personal = playerType.getField("inventoryMenu")
    private val active = playerType.getField("containerMenu")
    private val sync = Class.forName("net.minecraft.world.inventory.AbstractContainerMenu").getMethod("sendAllDataToRemote")

    // Bukkit updateInventory only syncs the current menu. A lectern has no backpack slots.
    fun refreshPersonal(viewer: Player) {
        sync.invoke(personal.get(playerHandle.invoke(viewer)))
    }

    fun refresh(viewer: Player) {
        val owner = playerHandle.invoke(viewer)
        val inventory = personal.get(owner)
        if (inventory !== active.get(owner)) sync.invoke(inventory)
        viewer.updateInventory()
    }

    private val stack = Class.forName("net.minecraft.world.item.ItemStack")
    private val craft = Class.forName("org.bukkit.craftbukkit.inventory.CraftItemStack")
    private val mirror = craft.getMethod("asBukkitMirror", stack)
    private val handle = craft.getField("handle")
    private val component = Class.forName("net.minecraft.core.component.DataComponentType")
    private val container = Class.forName("net.minecraft.core.component.DataComponents").getField("CONTAINER").get(null)
    private val get = stack.getMethod("get", component)
    private val entries = Class.forName("net.minecraft.world.item.component.ItemContainerContents").getMethod("nonEmptyItems")

    private fun packet(name: String) = Class.forName("net.minecraft.network.protocol.game.Clientbound" + name + "Packet")
    private val abilities = packet("PlayerAbilities")
    private val instantBuild = abilities.getMethod("canInstabuild")
    private val content = packet("ContainerSetContent")
    private val items = content.getMethod("items")
    private val carried = content.getMethod("carriedItem")
    private val contentId = content.getMethod("containerId")
    private val revision = content.getMethod("stateId")
    private val newContent = content.getConstructor(Int::class.java, Int::class.java, List::class.java, stack)
    private val slot = packet("ContainerSetSlot")
    private val item = slot.getMethod("getItem")
    private val slotId = slot.getMethod("getContainerId")
    private val slotRevision = slot.getMethod("getStateId")
    private val index = slot.getMethod("getSlot")
    private val newSlot = slot.getConstructor(Int::class.java, Int::class.java, Int::class.java, stack)
    private val cursor = packet("SetCursorItem")
    private val cursorItem = cursor.getMethod("contents")
    private val newCursor = cursor.getConstructor(stack)
    private val inventory = packet("SetPlayerInventory")
    private val inventoryItem = inventory.getMethod("contents")
    private val inventorySlot = inventory.getMethod("slot")
    private val newInventory = inventory.getConstructor(Int::class.java, stack)

    // In Creative the lower 36 inventory slots and the cursor must remain authoritative:
    // the client may submit their entire stack when switching back to the creative inventory.
    internal inner class View {
        var creative = false
        private var window = 0
        private var topSize = 0

        fun project(packet: Any): Any = when (packet.javaClass) {
            abilities -> {
                creative = instantBuild.invoke(packet) as Boolean
                null
            }
            content -> content(packet)
            slot -> if (creative && (window == 0 || slotId.invoke(packet) != window ||
                    index.invoke(packet) as Int !in 0 until topSize)) null else preview(item.invoke(packet))?.let {
                newSlot.newInstance(slotId.invoke(packet), slotRevision.invoke(packet), index.invoke(packet), it)
            }
            cursor -> if (creative) null else preview(cursorItem.invoke(packet))?.let { newCursor.newInstance(it) }
            inventory -> if (creative) null else preview(inventoryItem.invoke(packet))?.let { newInventory.newInstance(inventorySlot.invoke(packet), it) }
            else -> null
        } ?: packet

        @Suppress("UNCHECKED_CAST")
        private fun content(packet: Any): Any? {
            val original = items.invoke(packet) as List<Any>
            if (creative) {
                window = contentId.invoke(packet) as Int
                if (window == 0) return null
                topSize = (original.size - 36).coerceAtLeast(0)
            }
            var copy: MutableList<Any>? = null
            for (i in 0 until (if (creative) topSize else original.size)) {
                val icon = preview(original[i]) ?: continue
                if (copy == null) copy = ArrayList(original)
                copy[i] = icon
            }
            val originalCursor = carried.invoke(packet)
            val iconCursor = if (creative) null else preview(originalCursor)
            if (copy == null && iconCursor == null) return null
            return newContent.newInstance(
                contentId.invoke(packet), revision.invoke(packet), copy ?: original, iconCursor ?: originalCursor,
            )
        }
    }

    private fun preview(original: Any): Any? {
        val contents = get.invoke(original, container) ?: return null
        val source = mirror.invoke(null, original) as ItemStack
        // Count immutable templates. Paper's contents() creates and validates every nested stack.
        val occupied = (entries.invoke(contents) as Iterable<*>).count()
        val preview = ShulkerTooltip.project(source, occupied) ?: return null
        return handle.get(preview)
    }
}
