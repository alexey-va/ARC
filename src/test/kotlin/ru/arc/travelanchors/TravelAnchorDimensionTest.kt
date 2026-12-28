package ru.arc.travelanchors

import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.shouldBe
import io.kotest.matchers.doubles.plusOrMinus
import io.kotest.matchers.string.shouldContain
import io.papermc.paper.event.player.PlayerPickBlockEvent
import io.mockk.every
import io.mockk.mockk
import io.mockk.mockkObject
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer
import org.bukkit.GameMode
import org.bukkit.Location
import org.bukkit.Material
import org.bukkit.NamespacedKey
import org.bukkit.inventory.ItemStack
import org.bukkit.persistence.PersistentDataType
import org.bukkit.World
import org.bukkit.block.Block
import org.bukkit.block.BlockFace
import org.bukkit.entity.Player
import org.bukkit.event.block.Action
import org.bukkit.event.block.BlockPlaceEvent
import org.bukkit.event.player.PlayerInteractEvent
import org.bukkit.event.player.PlayerToggleSneakEvent
import org.bukkit.inventory.EquipmentSlot
import org.mockito.Mockito
import ru.arc.ARC
import ru.arc.config.ConfigManager
import ru.arc.core.Tasks
import ru.arc.core.TestTaskScheduler
import ru.arc.gui.ArcMenus
import ru.arc.paper.menu.PaperDialogScreen
import ru.arc.paper.display.PaperPacketDisplays
import ru.arc.paper.testing.MockBukkitTestRuntime

class TravelAnchorDimensionTest : FunSpec({
    test("Shift and staff reach a different overworld even outside local targeting range") {
        withAnchors {
            val source = addSimpleWorld("vanilla")
            val target = addSimpleWorld("world_iris_survival")
            val owner = addPlayer("PortalOwner")
            val guest = addPlayer("PortalGuest")
            val start = source.getBlockAt(0, 80, 0)
            val end = target.getBlockAt(4000, 90, 0)
            place(start, owner)
            place(end, owner)
            val origin = Location(source, 0.5, 81.0, 0.5, 0f, -24f)
            owner.gameMode = GameMode.SURVIVAL
            owner.teleport(origin)
            TravelAnchorsModule.onSneak(PlayerToggleSneakEvent(owner, true))
            owner.world.uid shouldBe target.uid
            owner.location.x shouldBe 4000.5
            owner.location.y shouldBe 91.0
            guest.gameMode = GameMode.CREATIVE
            guest.teleport(origin.clone().add(10.0, 0.0, 0.0))
            TravelAnchorsModule.giveStaffs(guest, 1)
            fun click() = TravelAnchorsModule.onInteract(PlayerInteractEvent(guest, Action.RIGHT_CLICK_AIR,
                guest.inventory.itemInMainHand, null, BlockFace.SELF, EquipmentSlot.HAND))
            click()
            guest.world.uid shouldBe source.uid
            val own = target.getBlockAt(4500, 90, 0)
            place(own, guest)
            click()
            guest.world.uid shouldBe target.uid
            guest.location.x shouldBe 4500.5
        }
    }

    test("Shift without aim opens the picker, an actual lower floor takes priority") {
        withAnchors {
            val home = addSimpleWorld("vanilla")
            val other = addSimpleWorld("survival")
            val player = addPlayer("PickerOwner")
            val start = Location(home, 0.5, 81.0, 0.5, 180f, 0f)
            player.teleport(start)
            place(home.getBlockAt(0, 80, 0), player)
            place(home.getBlockAt(1, 80, 0), player)
            place(other.getBlockAt(100, 80, 0), addPlayer("PrivateOwner"))
            val screens = mutableListOf<PaperDialogScreen>()
            mockkObject(ArcMenus) {
                every { ArcMenus.openDialog(player, any(), any(), any(), any()) } answers { screens += secondArg<PaperDialogScreen>() }
                fun shift() = TravelAnchorsModule.onSneak(PlayerToggleSneakEvent(player, true))
                shift()
                val plain = PlainTextComponentSerializer.plainText()
                plain.serialize(screens.single().body.single().text) shouldContain "Других доступных якорей"
                screens.single().buttons.isEmpty() shouldBe true
                place(other.getBlockAt(4000, 90, 0), player)
                shift()
                screens.size shouldBe 2
                val choice = screens.last().buttons.single()
                plain.serialize(choice.tooltip) shouldContain "4000, 90, 0"
                choice.onClick.handle(mockk())
                player.world.uid shouldBe other.uid
                player.location.x shouldBe 4000.5
                player.teleport(start)
                place(home.getBlockAt(0, 70, 0), player)
                shift()
                player.location.y shouldBe 71.0
                screens.size shouldBe 2
            }
        }
    }

    test("middle click selects a usable anchor and only Creative can make a new personal one") {
        withAnchors {
            val world = addSimpleWorld("vanilla")
            val player = addPlayer("AnchorPicker")
            val other = addPlayer("OtherOwner")
            val block = world.getBlockAt(0, 80, 0)
            place(block, other)
            player.teleport(Location(world, 0.5, 81.0, 0.5))
            val inventory = player.inventory
            inventory.setItem(0, ItemStack.of(Material.LODESTONE, 8))
            inventory.setItem(1, checkNotNull(TravelAnchorsModule.createPersonalAnchorStacks(other.name, 1)).single())
            fun pick(at: Block = block, source: Int = 0) = PlayerPickBlockEvent(
                player, at, ItemStack.of(Material.LODESTONE), false, 0, source,
            ).also { TravelAnchorsModule.onPick(it) }
            player.gameMode = GameMode.SURVIVAL
            pick().isCancelled shouldBe true
            inventory.getItem(2) shouldBe null
            val vanilla = world.getBlockAt(2, 80, 0)
            vanilla.type = Material.LODESTONE
            pick(vanilla).isCancelled shouldBe false
            val stack = checkNotNull(TravelAnchorsModule.createTradeAnchorPair())
            inventory.setItem(12, stack)
            val survival = pick()
            survival.isCancelled shouldBe false
            survival.sourceSlot shouldBe 12
            survival.targetSlot shouldBe 2
            inventory.getItem(12)?.amount shouldBe 2
            player.gameMode = GameMode.CREATIVE
            pick().sourceSlot shouldBe 12
            inventory.setItem(12, null)
            pick(source = -1).isCancelled shouldBe true
            val created = inventory.itemInMainHand
            created.amount shouldBe 1
            created.persistentDataContainer.get(NamespacedKey("arc", "travel_anchor_item_owner"), PersistentDataType.STRING) shouldBe player.name
            created.persistentDataContainer.has(NamespacedKey("arc", "travel_anchor_shared_item")) shouldBe false
            inventory.getItem(2)?.amount shouldBe 8
            pick().sourceSlot shouldBe 0
            for (slot in 0..35) inventory.setItem(slot, ItemStack.of(Material.STONE, 32))
            val full = inventory.contents.map { it?.clone() }
            pick(source = -1).isCancelled shouldBe true
            inventory.contents.toList() shouldBe full
        }
    }

    test("dimension rows keep their aim angles when the viewer walks or turns") {
        val eye = Location(null, 0.0, 64.0, 0.0)
        val moved = Location(null, -340.0, -16.0, 88.0, 96f, 32f)
        for ((environment, elevation) in listOf(World.Environment.NETHER to -50.0,
            World.Environment.NORMAL to 24.0, World.Environment.THE_END to 50.0)) {
            fun offset(from: Location, index: Int) =
                travelAnchorDimensionMarker(from, environment, index, 2, 16.0).subtract(from).toVector()
            val first = offset(eye, 0)
            first.y shouldBe (16.0 * kotlin.math.sin(Math.toRadians(elevation)) plusOrMinus 1e-8)
            first.distance(offset(moved, 0)) shouldBe (0.0 plusOrMinus 1e-8)
            (first.x * offset(eye, 1).x < 0.0) shouldBe true
        }
    }
})

private fun MockBukkitTestRuntime.place(block: Block, player: Player) {
    val pair = checkNotNull(TravelAnchorsModule.createTradeAnchorPair())
    block.chunk.load()
    block.type = Material.LODESTONE
    callEvent(BlockPlaceEvent(block, block.state, block.getRelative(BlockFace.DOWN),
        pair, player, true, EquipmentSlot.HAND)).isCancelled shouldBe false
}

private fun withAnchors(scenario: MockBukkitTestRuntime.() -> Unit) {
    MockBukkitTestRuntime.open().use { paper ->
        val plugin = paper.loadSimplePlugin(TradeAnchorTestPlugin::class.java)
        val previousPlugin = ARC.plugin
        ARC.plugin = plugin
        try {
            Tasks.withScheduler(TestTaskScheduler()) {
                Mockito.mockConstruction(PaperPacketDisplays::class.java).use {
                    try {
                        TravelAnchorsModule.init()
                        paper.scenario()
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
