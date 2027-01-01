package ru.arc.travelanchors

import com.jeff_media.customblockdata.CustomBlockData
import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.shouldBe
import io.kotest.matchers.doubles.plusOrMinus
import io.kotest.matchers.string.shouldContain
import io.papermc.paper.event.player.PlayerPickBlockEvent
import io.mockk.every
import io.mockk.mockk
import io.mockk.mockkConstructor
import io.mockk.mockkObject
import io.mockk.unmockkConstructor
import net.kyori.adventure.text.Component
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer
import org.bukkit.FluidCollisionMode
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
import org.bukkit.event.block.BlockBreakEvent
import org.bukkit.event.block.BlockPlaceEvent
import org.bukkit.event.player.PlayerInteractEvent
import org.bukkit.event.player.PlayerToggleSneakEvent
import org.bukkit.event.world.WorldLoadEvent
import org.bukkit.inventory.EquipmentSlot
import org.bukkit.util.Vector
import org.mockbukkit.mockbukkit.world.WorldMock
import org.mockito.Mockito
import ru.arc.ARC
import ru.arc.config.ConfigManager
import ru.arc.core.Tasks
import ru.arc.core.TestTaskScheduler
import ru.arc.gui.ArcMenus
import ru.arc.paper.display.PacketBlockDisplay
import ru.arc.paper.display.PacketTextDisplay
import ru.arc.paper.display.PaperPacketDisplays
import ru.arc.paper.menu.PaperDialogClickContext
import ru.arc.paper.menu.PaperDialogScreen
import ru.arc.paper.testing.MockBukkitTestRuntime
import ru.arc.paper.testing.failOnUnsupportedMockBukkitOperation

class TravelAnchorDimensionTest : FunSpec({
    test("an administrator sees the same picker as a player without access to a private anchor") {
        withAnchors {
            val home = addSimpleWorld("vanilla")
            val other = addSimpleWorld("world_the_end")
            val player = addPlayer("AnchorAdmin")
            val start = Location(home, 0.5, 81.0, 0.5, 180f, 0f)
            player.teleport(start)
            place(home.getBlockAt(0, 80, 0), player)
            place(other.getBlockAt(1500, 80, 0), addPlayer("PrivateOwner"))
            val screens = mutableListOf<PaperDialogScreen>()
            mockkObject(ArcMenus) {
                every { ArcMenus.openDialog(player, any(), any(), any(), any()) } answers { screens += secondArg<PaperDialogScreen>() }
                for (admin in listOf(false, true)) {
                    player.addAttachment(ARC.instance, "arc.travelanchors.admin", admin)
                    player.hasPermission("arc.travelanchors.admin") shouldBe admin
                    TravelAnchorsModule.onSneak(PlayerToggleSneakEvent(player, true))
                    screens.last().buttons.isEmpty() shouldBe true
                }
            }
        }
    }

    test("a distant vanilla target has an upper marker even when standing in vanilla") {
        withClearSight {
            val vanilla = addSimpleWorld("vanilla")
            val owner = addPlayer("FarOwner")
            place(vanilla.getBlockAt(0, 80, 0), owner)
            place(vanilla.getBlockAt(4000, 90, 0), owner)
            owner.teleport(Location(vanilla, 0.5, 81.0, 0.5, 0f, -24f))
            mockkObject(ArcMenus) {
                every { ArcMenus.openDialog(owner, any(), any(), any(), any()) } returns Unit
                TravelAnchorsModule.onSneak(PlayerToggleSneakEvent(owner, true))
                owner.location.x shouldBe 4000.5
            }
        }
    }

    test("Shift and staff reach a different overworld even outside local targeting range") {
        withClearSight {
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
                val choice = screens.last().buttons.single { it.id.value == "network_anchor_0_0" }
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

    test("one access form moves a guest between a single anchor and its owner's network") {
        withClearSight {
            val world = addSimpleWorld("vanilla")
            val owner = addPlayer("AnchorOwner")
            val guest = addPlayer("AnchorGuest")
            val start = Location(world, 0.5, 81.0, 0.5, 180f, 0f)
            val invited = world.getBlockAt(12, 80, 0)
            place(world.getBlockAt(0, 80, 0), guest)
            place(invited, owner)
            place(world.getBlockAt(24, 80, 0), owner)
            guest.teleport(start)
            val screens = mutableListOf<PaperDialogScreen>()
            mockkObject(ArcMenus) {
                every { ArcMenus.openDialog(any(), any(), any(), any(), any()) } answers { screens += secondArg<PaperDialogScreen>() }
                fun press(id: String, click: PaperDialogClickContext = mockk()) =
                    screens.last().buttons.single { it.id.value == id }.onClick.handle(click)
                fun interact(player: Player) = TravelAnchorsModule.onInteract(PlayerInteractEvent(
                    player, Action.RIGHT_CLICK_BLOCK, null, invited, BlockFace.UP, EquipmentSlot.HAND,
                ))
                fun save(local: String?, network: String?) {
                    interact(owner)
                    press("edit_access")
                    screens.last().inputs.map { it.id.value }.toSet() shouldBe setOf("anchor_guests", "anchor_access")
                    val click = mockk<PaperDialogClickContext>()
                    every { click.text(any()) } answers {
                        // PaperDialogInputId is an inline class, so MockK receives the underlying string.
                        when (firstArg<String>()) {
                            "anchor_guests" -> local
                            "anchor_access" -> network
                            else -> error("Unexpected anchor input")
                        }
                    }
                    press("save_anchor_access", click)
                }
                fun choices() = run {
                    screens.clear()
                    TravelAnchorsModule.onSneak(PlayerToggleSneakEvent(guest, true))
                    screens.single().id shouldBe "travel-anchors.network"
                    screens.single().buttons.filter { it.id.value.startsWith("network_anchor_") }
                }
                val name = guest.name.lowercase()
                save(name, "")
                val plain = PlainTextComponentSerializer.plainText()
                plain.serialize(choices().single().tooltip) shouldContain "12, 80, 0"
                TravelAnchorsModule.reload()
                save("", null)
                val stale = choices().single()
                plain.serialize(stale.tooltip) shouldContain "12, 80, 0"
                save("", "")
                stale.onClick.handle(mockk())
                guest.location.x shouldBe start.x
                choices().isEmpty() shouldBe true
                save("", name)
                choices().size shouldBe 2
                save(name, "")
                choices().single().onClick.handle(mockk())
                guest.location.x shouldBe 12.5
                interact(owner)
                press("edit_public")
                press("toggle_anchor_public")
                interact(guest)
                // Revoking here would let the public anchor grant the guest the entire network.
                save("", "")
                interact(guest)
                guest.teleport(start)
                choices().size shouldBe 1
                owner.gameMode = GameMode.CREATIVE
                TravelAnchorsModule.onBreak(BlockBreakEvent(invited, owner))
                place(invited, owner)
                choices().isEmpty() shouldBe true
            }
        }
    }

    for (mode in listOf(GameMode.SURVIVAL, GameMode.CREATIVE)) {
        test("directions on one source survive a reload, never grant access and leave the lift usable in $mode") {
            withClearSight {
                val vanilla = addSimpleWorld("vanilla")
                val other = addSimpleWorld("world_the_end")
                val player = addPlayer("RoutePlayer")
                player.gameMode = mode
                val source = vanilla.getBlockAt(0, 80, 0)
                val first = vanilla.getBlockAt(12, 80, 0)
                val second = other.getBlockAt(10, 80, 0)
                val start = Location(vanilla, 0.5, 81.0, 0.5, 180f, 0f)
                player.teleport(start)
                listOf(source, first, second).forEach { place(it, player) }
                place(other.getBlockAt(20, 80, 0), addPlayer("PrivateOwner"))
                player.addAttachment(ARC.instance, "arc.travelanchors.admin", true)
                val screens = mutableListOf<PaperDialogScreen>()
                mockkObject(ArcMenus) {
                    every { ArcMenus.openDialog(player, any(), any(), any(), any()) } answers { screens += secondArg<PaperDialogScreen>() }
                    fun press(id: String) = screens.last().buttons.single { it.id.value == id }.onClick.handle(mockk())
                    fun click(block: Block) = TravelAnchorsModule.onInteract(PlayerInteractEvent(
                        player, Action.RIGHT_CLICK_BLOCK, null, block, BlockFace.UP, EquipmentSlot.HAND,
                    ))
                    fun shift() = TravelAnchorsModule.onSneak(PlayerToggleSneakEvent(player, true))
                    fun choices() = screens.last().buttons.filter { it.id.value.startsWith("network_anchor_") }
                    fun saved() = TravelAnchorRoutes.read(CustomBlockData(source, ARC.instance))
                    saved() shouldBe null
                    shift()
                    choices().size shouldBe 2
                    click(source)
                    press("edit_routes")
                    screens.last().buttons.count { it.id.value.startsWith("route_anchor_") } shouldBe 2
                    press("toggle_anchor_filter")
                    saved()?.active shouldBe emptySet()
                    val before = screens.size
                    shift()
                    screens.size shouldBe before
                    press("route_anchor_0_1")
                    saved()?.active shouldBe setOf(TravelAnchorPosition.of(second).routeKey(other))
                    press("toggle_anchor_filter")
                    saved()?.active shouldBe null
                    shift()
                    choices().size shouldBe 2
                    click(source)
                    press("edit_routes")
                    press("toggle_anchor_filter")
                    TravelAnchorsModule.reload()
                    shift()
                    choices().size shouldBe 1
                    PlainTextComponentSerializer.plainText().serialize(choices().single().tooltip) shouldContain "10, 80, 0"
                    val oldChoice = choices().single()
                    click(source)
                    press("view_network")
                    choices().size shouldBe 1
                    click(first)
                    press("view_network")
                    choices().size shouldBe 2
                    click(source)
                    press("edit_routes")
                    press("route_anchor_0_1")
                    saved()?.active shouldBe emptySet()
                    oldChoice.onClick.handle(mockk())
                    player.world.uid shouldBe vanilla.uid
                    place(vanilla.getBlockAt(0, 70, 0), player)
                    player.teleport(start.clone().also { it.yaw = 0f; it.pitch = -24f })
                    shift()
                    player.location.y shouldBe 71.0
                    player.world.uid shouldBe vanilla.uid
                    player.gameMode shouldBe mode
                }
            }
        }
    }

    test("placing a neighbour before a selected member does not hide it from the route editor") {
        withClearSight {
            val home = addSimpleWorld("vanilla")
            val player = addPlayer("GroupOwner")
            val start = home.getBlockAt(0, 80, 0)
            val chosen = home.getBlockAt(12, 80, 0)
            place(start, player)
            place(chosen, player)
            player.teleport(Location(home, 0.5, 81.0, 0.5, 180f, 0f))
            val screens = mutableListOf<PaperDialogScreen>()
            mockkObject(ArcMenus) {
                every { ArcMenus.openDialog(player, any(), any(), any(), any()) } answers { screens += secondArg<PaperDialogScreen>() }
                fun press(id: String) = screens.last().buttons.single { it.id.value == id }.onClick.handle(mockk())
                fun edit() {
                    TravelAnchorsModule.onInteract(PlayerInteractEvent(player, Action.RIGHT_CLICK_BLOCK, null,
                        start, BlockFace.UP, EquipmentSlot.HAND))
                    press("edit_routes")
                }
                edit()
                press("route_anchor_0_0")
                place(home.getBlockAt(11, 80, 0), player)
                edit()
                val plain = PlainTextComponentSerializer.plainText()
                val selected = screens.last().buttons.single { plain.serialize(it.tooltip).contains("12, 80, 0") }
                plain.serialize(selected.label) shouldContain "✔"
                selected.onClick.handle(mockk())
                TravelAnchorRoutes.read(CustomBlockData(start, ARC.instance))?.active shouldBe emptySet()
            }
        }
    }

    test("a removed destination stays anonymous and can be cleared without disabling the filter") {
        withClearSight {
            val home = addSimpleWorld("vanilla")
            val player = addPlayer("RouteOwner")
            player.gameMode = GameMode.CREATIVE
            val start = home.getBlockAt(0, 80, 0)
            val chosen = home.getBlockAt(12, 80, 0)
            place(start, player)
            place(chosen, player)
            player.teleport(Location(home, 0.5, 81.0, 0.5, 180f, 0f))
            val screens = mutableListOf<PaperDialogScreen>()
            mockkObject(ArcMenus) {
                every { ArcMenus.openDialog(player, any(), any(), any(), any()) } answers { screens += secondArg<PaperDialogScreen>() }
                fun press(id: String) = screens.last().buttons.single { it.id.value == id }.onClick.handle(mockk())
                fun edit() {
                    TravelAnchorsModule.onInteract(PlayerInteractEvent(player, Action.RIGHT_CLICK_BLOCK, null,
                        start, BlockFace.UP, EquipmentSlot.HAND))
                    press("edit_routes")
                }
                edit()
                press("route_anchor_0_0")
                TravelAnchorsModule.onBreak(BlockBreakEvent(chosen, player))
                edit()
                val plain = PlainTextComponentSerializer.plainText()
                screens.last().buttons.none { plain.serialize(it.tooltip).contains("12, 80, 0") } shouldBe true
                val count = screens.size
                TravelAnchorsModule.onSneak(PlayerToggleSneakEvent(player, true))
                screens.size shouldBe count
                press("clear_unavailable")
                TravelAnchorRoutes.read(CustomBlockData(start, ARC.instance))?.active shouldBe emptySet()
                screens.last().buttons.none { it.id.value == "clear_unavailable" } shouldBe true
            }
        }
    }

    test("an empty filter on the lower floor permits jumping and is removed with its source") {
        withClearSight {
            val vanilla = addSimpleWorld("vanilla")
            val player = addPlayer("LiftOwner")
            player.gameMode = GameMode.CREATIVE
            val lower = vanilla.getBlockAt(0, 70, 0)
            val upper = vanilla.getBlockAt(0, 80, 0)
            place(lower, player)
            place(upper, player)
            TravelAnchorRoutes(enabled = true).save(CustomBlockData(lower, ARC.instance))
            TravelAnchorsModule.reload()
            val start = Location(vanilla, 0.5, 71.0, 0.5)
            player.teleport(start)
            val jump = mockk<com.destroystokyo.paper.event.player.PlayerJumpEvent>()
            every { jump.player } returns player
            every { jump.from } returns start
            TravelAnchorsModule.onJump(jump)
            player.location.y shouldBe 81.0
            TravelAnchorsModule.onBreak(BlockBreakEvent(lower, player))
            TravelAnchorRoutes.read(CustomBlockData(lower, ARC.instance)) shouldBe null
            place(lower, player)
            TravelAnchorRoutes.read(CustomBlockData(lower, ARC.instance)) shouldBe null
        }
    }

    test("route identity survives a rename and separates worlds and servers") {
        val anchor = TravelAnchorNetworkEntry("survival", "vanilla", -5, 60, 10, "Owner", "Дом")
        val selected = TravelAnchorRoutes().toggle(anchor)
        selected.active shouldBe setOf(anchor.copy(name = "Домик").routeKey)
        (anchor.copy(server = "spawn").routeKey in selected.selected) shouldBe false
        (anchor.copy(world = "world_the_end").routeKey in selected.selected) shouldBe false
        selected.toggle(anchor).active shouldBe emptySet()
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

    test("museum floor pads use the real Shift route in both directions without claiming or indexing them") {
        withMuseumPads { museum ->
            for (mode in listOf(GameMode.SURVIVAL, GameMode.CREATIVE)) {
                for ((fromZ, toZ) in listOf(-46 to -55, -55 to -46)) {
                    val visitor = addPlayer("Visitor${mode.ordinal}${-fromZ}")
                    visitor.gameMode = mode
                    val yaw = if (toZ < fromZ) 180f else 0f
                    val pitch = if (mode == GameMode.SURVIVAL) 13f else 10f
                    visitor.teleport(Location(museum, -3.5, 71.0, fromZ + 0.5, yaw, pitch))
                    TravelAnchorsModule.onSneak(PlayerToggleSneakEvent(visitor, true))
                    visitor.location.toVector() shouldBe Vector(-3.5, 71.0, toZ + 0.5)
                    visitor.gameMode shouldBe mode
                    visitor.isFlying shouldBe false
                    visitor.location.pitch shouldBe pitch
                }
            }
            museum.persistentDataContainer.has(NamespacedKey("arc", "travel_anchor_index")) shouldBe false
            for (z in listOf(-46, -55)) {
                val block = museum.getBlockAt(-4, 70, z)
                CustomBlockData(block, ARC.instance).has(NamespacedKey("arc", "travel_anchor")) shouldBe false
                CustomBlockData(block, ARC.instance).has(NamespacedKey("arc", "travel_anchor_owner")) shouldBe false
            }
        }
    }

    test("a missed or blocked museum jump cannot select player anchors, a lower floor or the network picker") {
        withMuseumPads { museum ->
            val visitor = addPlayer("Visitor")
            val start = Location(museum, -3.5, 71.0, -45.5, 90f, 13f)
            place(museum.getBlockAt(-10, 70, -46), visitor)
            place(museum.getBlockAt(-4, 60, -46), visitor)
            val target = museum.getBlockAt(-4, 70, -55)
            val screens = mutableListOf<PaperDialogScreen>()
            mockkObject(ArcMenus) {
                every { ArcMenus.openDialog(visitor, any(), any(), any(), any()) } answers { screens += secondArg<PaperDialogScreen>() }
                fun stay() {
                    visitor.teleport(start)
                    TravelAnchorsModule.onSneak(PlayerToggleSneakEvent(visitor, true))
                    visitor.location.toVector() shouldBe start.toVector()
                }
                stay() // A personal anchor is directly under the crosshair.
                start.yaw = 180f
                target.type = Material.STONE
                stay()
                target.type = Material.LODESTONE
                target.getRelative(BlockFace.UP).type = Material.STONE
                stay()
                screens.isEmpty() shouldBe true
            }
        }
    }

    test("museum lodestones resist edits and Creative picking, but matching blocks outside Spawn remain vanilla") {
        for ((server, worldName) in listOf("spawn" to "rc_origin_spawn", "survival" to "rc_origin_spawn",
            "spawn" to "vanilla")) {
            withMuseumPads(server, worldName) { world ->
                val expected = server == "spawn" && worldName == "rc_origin_spawn"
                val visitor = addPlayer("Visitor")
                visitor.gameMode = GameMode.CREATIVE
                val block = world.getBlockAt(-4, 70, -46)
                val neighbor = block.getRelative(BlockFace.EAST).also { it.type = Material.LODESTONE }
                for (testBlock in listOf(block, neighbor)) {
                    val protect = expected && testBlock == block
                    val breakEvent = BlockBreakEvent(testBlock, visitor)
                    TravelAnchorsModule.guardBreak(breakEvent)
                    breakEvent.isCancelled shouldBe protect
                    val pick = PlayerPickBlockEvent(visitor, testBlock, ItemStack.of(Material.LODESTONE), false, 0, -1)
                    TravelAnchorsModule.onPick(pick)
                    pick.isCancelled shouldBe protect
                    visitor.inventory.contents.filterNotNull().isEmpty() shouldBe true
                }
                if (!expected) {
                    visitor.teleport(Location(world, -3.5, 71.0, -45.5, 180f, 13f))
                    TravelAnchorsModule.onSneak(PlayerToggleSneakEvent(visitor, true))
                    visitor.location.z shouldBe -45.5
                }
            }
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

private fun withAnchors(scenario: MockBukkitTestRuntime.() -> Unit) = failOnUnsupportedMockBukkitOperation {
    MockBukkitTestRuntime.open().use { paper ->
        val plugin = paper.loadSimplePlugin(TradeAnchorTestPlugin::class.java)
        val previousPlugin = ARC.plugin
        ARC.plugin = plugin
        try {
            Tasks.withScheduler(TestTaskScheduler()) {
                Mockito.mockConstruction(PaperPacketDisplays::class.java, Mockito.withSettings().defaultAnswer { call ->
                    when (call.method.returnType) {
                        PacketBlockDisplay::class.java -> Mockito.mock(PacketBlockDisplay::class.java).also {
                            Mockito.`when`(it.block).thenReturn(Material.LODESTONE.createBlockData())
                        }
                        PacketTextDisplay::class.java -> Mockito.mock(PacketTextDisplay::class.java).also {
                            Mockito.`when`(it.text()).thenReturn(Component.empty())
                        }
                        else -> Mockito.RETURNS_DEFAULTS.answer(call)
                    }
                }).use {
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

private fun withClearSight(scenario: MockBukkitTestRuntime.() -> Unit) {
    // Paper checks for obstructions again when rendering the return marker after teleport.
    // MockBukkit does not implement this ray trace. Test open sight lines with the real targeting code.
    mockkConstructor(WorldMock::class)
    try {
        every {
            anyConstructed<WorldMock>().rayTraceBlocks(
                any<Location>(), any<Vector>(), any<Double>(), any<FluidCollisionMode>(), any<Boolean>(),
            )
        } returns null
        withAnchors(scenario)
    } finally {
        unmockkConstructor(WorldMock::class)
    }
}

private fun withMuseumPads(
    serverName: String = "spawn",
    worldName: String = "rc_origin_spawn",
    scenario: MockBukkitTestRuntime.(World) -> Unit,
) {
    val previous = ARC.serverName
    try {
        ARC.serverName = serverName
        withClearSight {
            val world = addSimpleWorld(worldName)
            TravelAnchorsModule.onWorldLoad(WorldLoadEvent(world))
            for (z in listOf(-46, -55)) {
                val block = world.getBlockAt(-4, 70, z)
                block.chunk.load()
                block.type = Material.LODESTONE
                block.getRelative(0, 1, 0).type = Material.AIR
                block.getRelative(0, 2, 0).type = Material.AIR
            }
            scenario(world)
        }
    } finally {
        ARC.serverName = previous
    }
}
