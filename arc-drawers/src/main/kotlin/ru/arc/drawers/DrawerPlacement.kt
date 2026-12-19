package ru.arc.drawers

import org.bukkit.Bukkit
import org.bukkit.GameMode
import org.bukkit.Material
import org.bukkit.block.Block
import org.bukkit.block.BlockFace
import org.bukkit.entity.Player
import org.bukkit.event.Event
import org.bukkit.event.player.PlayerInteractEvent
import org.bukkit.inventory.EquipmentSlot
import org.bukkit.plugin.Plugin
import org.bukkit.util.Vector
import java.lang.reflect.InvocationTargetException
import java.util.logging.Level

/** Use the native item placement path when a storage block would consume a building click. */
internal class DrawerPlacement(private val plugin: Plugin, private val items: DrawerItems) {
    private val binding by lazy { runCatching(::NativePlacement) }
    private var reportedFailure = false

    fun handle(event: PlayerInteractEvent, block: Block, isFront: Boolean): Boolean {
        val hand = event.hand ?: return false
        val player = event.player
        val held = player.inventory.getItem(hand)
        when (held.type) {
            Material.BARREL -> if (isFront && !player.isSneaking && items.identify(held)?.layout == null) return false
            Material.DROPPER -> if (items.identify(held) != DrawerItem.RACK) return false
            Material.BLAST_FURNACE -> if (items.identify(held) != DrawerItem.CONTROLLER) return false
            else -> return false
        }

        if (event.useItemInHand() == Event.Result.DENY || player.isSneaking || player.gameMode == GameMode.SPECTATOR) return true
        val point = event.interactionPoint?.toVector() ?: return true
        event.isCancelled = true
        place(player, block, event.blockFace, point, hand)
        return true
    }

    private fun place(player: Player, block: Block, face: BlockFace, point: Vector, hand: EquipmentSlot) {
        runCatching { binding.getOrThrow().place(player, block, face, point, hand) }.onFailure { error ->
            if (!reportedFailure) {
                reportedFailure = true
                val cause = (error as? InvocationTargetException)?.targetException ?: error
                plugin.logger.log(Level.WARNING, "Native drawer placement failed", cause)
            }
            player.tell("place_sneak")
        }
    }

    private class NativePlacement {
        init {
            val version = Bukkit.getMinecraftVersion()
            check(version == "1.21.11" || version == "26.3") { "Unsupported Paper version for drawer placement: $version" }
        }

        private val nativePlayer = Class.forName("net.minecraft.world.entity.player.Player")
        private val nativeHand = Class.forName("net.minecraft.world.InteractionHand")
        private val nativeFace = Class.forName("net.minecraft.core.Direction")
        private val blockPos = Class.forName("net.minecraft.core.BlockPos")
        private val vec3 = Class.forName("net.minecraft.world.phys.Vec3")
        private val hitResult = Class.forName("net.minecraft.world.phys.BlockHitResult")
        private val useContext = Class.forName("net.minecraft.world.item.context.UseOnContext")
        private val itemStack = Class.forName("net.minecraft.world.item.ItemStack")

        private val getHandle = Class.forName("org.bukkit.craftbukkit.entity.CraftPlayer").getMethod("getHandle")
        private val getItemInHand = nativePlayer.getMethod("getItemInHand", nativeHand)
        private val handValues = mapOf(
            EquipmentSlot.HAND to nativeHand.getField("MAIN_HAND").get(null),
            EquipmentSlot.OFF_HAND to nativeHand.getField("OFF_HAND").get(null),
        )
        private val directions = nativeFace.enumConstants.associateBy { (it as Enum<*>).name }
        private val newPos = blockPos.getConstructor(Int::class.java, Int::class.java, Int::class.java)
        private val newVec = vec3.getConstructor(Double::class.java, Double::class.java, Double::class.java)
        private val newHit = hitResult.getConstructor(vec3, nativeFace, blockPos, Boolean::class.java)
        private val newContext = useContext.getConstructor(nativePlayer, nativeHand, hitResult)
        private val useOn = itemStack.getMethod("useOn", useContext)
        private val getCount = itemStack.getMethod("getCount")
        private val setCount = itemStack.getMethod("setCount", Int::class.java)

        fun place(player: Player, block: Block, face: BlockFace, point: Vector, hand: EquipmentSlot) {
            val handle = getHandle.invoke(player)
            val heldHand = handValues.getValue(hand)
            val held = getItemInHand.invoke(handle, heldHand)
            val hit = newHit.newInstance(
                newVec.newInstance(point.x, point.y, point.z),
                directions.getValue(face.name),
                newPos.newInstance(block.x, block.y, block.z),
                false,
            )
            val context = newContext.newInstance(handle, heldHand, hit)
            // Paper's useOn handles BlockCanBuildEvent, BlockPlaceEvent, inventory and rollback.
            val creativeCount = if (player.gameMode == GameMode.CREATIVE) getCount.invoke(held) else null
            try {
                useOn.invoke(held, context)
            } finally {
                if (creativeCount != null) setCount.invoke(held, creativeCount)
            }
        }
    }
}
