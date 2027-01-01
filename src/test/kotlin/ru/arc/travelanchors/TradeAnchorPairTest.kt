package ru.arc.travelanchors

import com.jeff_media.customblockdata.CustomBlockData
import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldContain
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer
import org.bukkit.Material
import org.bukkit.NamespacedKey
import org.bukkit.block.Block
import org.bukkit.block.BlockFace
import org.bukkit.entity.Player
import org.bukkit.event.EventHandler
import org.bukkit.event.EventPriority
import org.bukkit.event.Listener
import org.bukkit.event.block.BlockPlaceEvent
import org.bukkit.inventory.EquipmentSlot
import org.bukkit.inventory.ItemStack
import org.bukkit.persistence.PersistentDataType
import org.mockito.Mockito
import ru.arc.ARC
import ru.arc.config.ConfigManager
import ru.arc.core.Tasks
import ru.arc.core.TestTaskScheduler
import ru.arc.paper.display.PaperPacketDisplays
import ru.arc.paper.testing.MockBukkitTestRuntime

class TradeAnchorPairTest : FunSpec({
    test("trade anchors remain unbound in hand and bind each block to the player who placed it") {
        MockBukkitTestRuntime.open().use { paper ->
            val plugin = paper.loadSimplePlugin(TradeAnchorTestPlugin::class.java)
            val previousPlugin = ARC.plugin
            ARC.plugin = plugin
            try {
                Tasks.withScheduler(TestTaskScheduler()) {
                    Mockito.mockConstruction(PaperPacketDisplays::class.java).use {
                        try {
                            TravelAnchorsModule.init()
                            val pair = checkNotNull(TravelAnchorsModule.createTradeAnchorPair())
                            val itemMarker = NamespacedKey("arc", "travel_anchor_item")
                            val itemOwner = NamespacedKey("arc", "travel_anchor_item_owner")
                            val blockMarker = NamespacedKey("arc", "travel_anchor")
                            val blockOwner = NamespacedKey("arc", "travel_anchor_owner")

                            pair.type shouldBe Material.LODESTONE
                            pair.amount shouldBe 2
                            pair.persistentDataContainer.keys shouldBe setOf(itemMarker)
                            pair.persistentDataContainer.get(itemMarker, PersistentDataType.BYTE) shouldBe 1.toByte()
                            val plain = PlainTextComponentSerializer.plainText()
                            pair.itemMeta.lore().orEmpty().joinToString("\n", transform = plain::serialize) shouldContain
                                "Владелец   тот, кто установит"

                            val world = paper.addSimpleWorld("trade-anchors")
                            val first = paper.addPlayer("FirstOwner")
                            val second = paper.addPlayer("SecondOwner")
                            val protectedBlock = world.getBlockAt(1, 64, 1)
                            val listener = object : Listener {
                                @EventHandler(priority = EventPriority.HIGHEST)
                                fun guard(event: BlockPlaceEvent) {
                                    if (event.blockPlaced == protectedBlock) event.isCancelled = true
                                }
                            }
                            paper.server.pluginManager.registerEvents(listener, plugin)
                            fun place(block: Block, player: Player, stack: ItemStack, canBuild: Boolean = true) =
                                paper.callEvent(BlockPlaceEvent(block, block.state, block.getRelative(BlockFace.DOWN),
                                    stack, player, canBuild, EquipmentSlot.HAND))
                            fun data(block: Block) = CustomBlockData(block, plugin)

                            place(protectedBlock, first, pair).isCancelled shouldBe true
                            data(protectedBlock).has(blockMarker, PersistentDataType.BYTE) shouldBe false
                            val denied = world.getBlockAt(2, 64, 1)
                            place(denied, first, pair, canBuild = false)
                            data(denied).has(blockMarker, PersistentDataType.BYTE) shouldBe false
                            pair.persistentDataContainer.get(itemOwner, PersistentDataType.STRING) shouldBe null

                            val firstBlock = world.getBlockAt(3, 64, 1)
                            place(firstBlock, first, pair).isCancelled shouldBe false
                            data(firstBlock).get(blockOwner, PersistentDataType.STRING) shouldBe first.name
                            pair.persistentDataContainer.get(itemOwner, PersistentDataType.STRING) shouldBe null
                            val secondBlock = world.getBlockAt(4, 64, 1)
                            place(secondBlock, second, pair.asQuantity(1)).isCancelled shouldBe false
                            data(secondBlock).get(blockOwner, PersistentDataType.STRING) shouldBe second.name

                            val personal = checkNotNull(TravelAnchorsModule.createPersonalAnchorStacks(first.name, 1)).single()
                            place(denied, second, personal).isCancelled shouldBe true
                            place(denied, first, personal).isCancelled shouldBe false
                            data(denied).get(blockOwner, PersistentDataType.STRING) shouldBe first.name

                            TravelAnchorsModule.giveSharedAnchors(first, 1) shouldBe 1
                            val shared = first.inventory.contents.filterNotNull().single()
                            val sharedBlock = world.getBlockAt(5, 64, 1)
                            place(sharedBlock, second, shared).isCancelled shouldBe false
                            data(sharedBlock).has(NamespacedKey("arc", "travel_anchor_shared"), PersistentDataType.BYTE) shouldBe true
                            data(sharedBlock).get(blockOwner, PersistentDataType.STRING) shouldBe null
                        } finally {
                            TravelAnchorsModule.shutdown()
                        }
                    }
                }
            } finally {
                ARC.plugin = previousPlugin
                ConfigManager.clear()
            }
        }
    }
})

internal open class TradeAnchorTestPlugin : ARC() {
    override fun onLoad() = Unit
    override fun onEnable() = Unit
    override fun onDisable() = Unit
}
